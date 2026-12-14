package dev.fyre.jetpack.core

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.fyre.bridge.FyreNodeID
import dev.fyre.bridge.FyreScrollAnchor
import dev.fyre.bridge.FyreSubtreeNode
import dev.fyre.bridge.GeometrySnapshot
import dev.fyre.bridge.RenderCommit
import dev.fyre.bridge.RenderOp
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** Pending programmatic scroll command published by [FyreNodeStore] for scrollable composables. */
sealed class FyreScrollCommand {
    abstract val requestID: Long
    abstract val nodeID: FyreNodeID
    abstract val animated: Boolean

    data class ScrollTo(
        override val requestID: Long,
        override val nodeID: FyreNodeID,
        val x: Double,
        val y: Double,
        override val animated: Boolean,
    ) : FyreScrollCommand()

    data class ScrollIntoView(
        override val requestID: Long,
        override val nodeID: FyreNodeID,
        val anchor: FyreScrollAnchor,
        override val animated: Boolean,
    ) : FyreScrollCommand()
}

/**
 * Atomic [RenderCommit] applier and live document tree store for a single Fyre tab.
 *
 * Enforces `client-spec v1.2.0` §4.3 invariants:
 * - Unsigned 64-bit monotonic sequence validation (`ULong.MAX_VALUE -> 1UL` wraparound, sequence `0` rejected).
 * - Duplicate sequences (`seq == last`) ignored idempotently with zero mutation.
 * - Sequence gaps & out-of-order commits REJECTED with zero mutation, emitting `FYRE-BRIDGE-001`
 *   and invoking [onSequenceGap] (`requestResync`).
 * - Atomic batch pre-validation rejecting missing parents, intra-subtree duplicate IDs, live-tree
 *   ID collisions, and ancestor cycles with full rollback (zero mutation) before touching live state.
 * - Authoritative `SetControlState` reconciliation using `acknowledgedEditRevision`.
 */
class FyreNodeStore(
    val geometry: GeometrySnapshot? = null,
    var onSequenceGap: ((expected: Long, actual: Long) -> Unit)? = null,
) {
    private var nodesByID = ConcurrentHashMap<FyreNodeID, FyreNode>()
    private var paintOrderByID = ConcurrentHashMap<FyreNodeID, Int>()
    private val scrollRequestCounter = AtomicLong(0L)
    private var resyncPending: Boolean = false

    var rootNode: FyreNode? by mutableStateOf(null)
        private set

    var lastSequence: Long by mutableLongStateOf(0L)
        private set

    /** Unsigned 64-bit view of [lastSequence] (`0UL..ULong.MAX_VALUE`). */
    val lastSequenceULong: ULong
        get() = lastSequence.toULong()

    var focusedNodeID: FyreNodeID? by mutableStateOf(null)
        private set

    /** Monotonically incremented on every [RenderOp.SetFocus] commit (including `SetFocus(null)`). */
    var focusChangeRevision: Long by mutableLongStateOf(0L)
        private set

    var pendingScrollCommands: Map<FyreNodeID, FyreScrollCommand> by mutableStateOf(emptyMap())
        private set

    /** Pre-order DFS paint order computed iteratively on every tree structure mutation. */
    val treePaintOrder: Map<FyreNodeID, Int>
        get() = paintOrderByID

    /** Returns the deterministic pre-order paint order for [nodeID], or `0` if unknown. */
    fun paintOrder(nodeID: FyreNodeID): Int = paintOrderByID[nodeID] ?: 0

    /** Total number of live indexed nodes in this document tree. */
    val nodeCount: Int
        get() = nodesByID.size

    fun node(id: FyreNodeID): FyreNode? = nodesByID[id]

    /** Looks up the first live node matching the given HTML/VML `id` attribute. */
    fun nodeByExplicitID(explicitID: String): FyreNode? {
        if (explicitID.isEmpty()) return null
        return nodesByID.values.firstOrNull { it.explicitID == explicitID }
    }

    /**
     * Applies [commit] atomically. Returns `true` if accepted and applied, or `false` if ignored
     * (duplicate sequence) or rejected (sequence 0, sequence gap/out-of-order, duplicate IDs,
     * cycle, or missing parent) with zero live state mutation.
     */
    fun apply(commit: RenderCommit): Boolean {
        val seq: ULong = commit.sequence.toULong()
        val last: ULong = lastSequence.toULong()
        val expected: ULong = nextExpectedSequence(last)
        val startsWithReset = commit.ops.firstOrNull() is RenderOp.ResetDocument

        // 1. Sequence 0 is always reserved/invalid.
        if (seq == 0UL) {
            FyreDiagnostics.bridgeError(
                detail = "Rejected invalid RenderCommit sequence=0 (expected=$expected).",
                hint = "Commit sequences MUST be non-zero u64 values wrapping u64::MAX -> 1.",
            )
            resyncPending = true
            onSequenceGap?.invoke(expected.toLong(), 0L)
            return false
        }

        // 2. Duplicate commit (seq == last) is an idempotent no-op with zero mutation & no resync.
        if (last != 0UL && seq == last) {
            return false
        }

        // 3. Enforce strict unsigned continuity (last -> last+1, ULong.MAX_VALUE -> 1UL).
        //    When a prior gap triggered requestResync, accept the recovery ResetDocument at any non-zero seq.
        if (last != 0UL && seq != expected) {
            if (!(resyncPending && startsWithReset)) {
                FyreDiagnostics.bridgeError(
                    detail = "Sequence mismatch: expected=$expected, received=$seq (last=$last); rejecting commit and requesting resync.",
                    hint = "A RenderCommit was skipped or arrived out of order; host resync will reconcile the tree.",
                )
                resyncPending = true
                onSequenceGap?.invoke(expected.toLong(), commit.sequence)
                return false
            }
        }

        // 4. Atomic batch pre-validation (missing parent, intra-subtree/live duplicate IDs, cycles, budget)
        //    BEFORE mutating any live SnapshotState!
        if (!prevalidateCommit(commit)) {
            resyncPending = true
            onSequenceGap?.invoke(expected.toLong(), commit.sequence)
            return false
        }

        // 5. Commit is fully validated — apply all ops atomically.
        var structureChanged = false
        for (op in commit.ops) {
            if (op is RenderOp.ResetDocument || op is RenderOp.InsertSubtree || op is RenderOp.RemoveNode) {
                structureChanged = true
            }
            applyOp(op, commit.styleTable)
        }
        if (structureChanged) {
            recomputeTreePaintOrder()
        }
        lastSequence = commit.sequence
        resyncPending = false
        return true
    }

    /** Reclaims excess HashMap bucket capacity after large subtree removals or memory pressure. */
    fun shrinkIfNeeded() {
        val currentSize = nodesByID.size
        if (currentSize == 0) {
            nodesByID = ConcurrentHashMap()
            paintOrderByID = ConcurrentHashMap()
            return
        }
        val compactedNodes = ConcurrentHashMap<FyreNodeID, FyreNode>(currentSize + 4)
        compactedNodes.putAll(nodesByID)
        nodesByID = compactedNodes

        val compactedOrder = ConcurrentHashMap<FyreNodeID, Int>(currentSize + 4)
        compactedOrder.putAll(paintOrderByID)
        paintOrderByID = compactedOrder
    }

    /** Clears a consumed scroll command so the target container does not re-scroll on recomposition. */
    fun consumeScrollCommand(nodeID: FyreNodeID, requestID: Long) {
        val current = pendingScrollCommands[nodeID] ?: return
        if (current.requestID != requestID) return
        val updated = LinkedHashMap(pendingScrollCommands)
        updated.remove(nodeID)
        pendingScrollCommands = updated
    }

    /** Resets all state in the store and associated geometry snapshot. */
    fun clear() {
        nodesByID.clear()
        paintOrderByID.clear()
        rootNode = null
        focusedNodeID = null
        focusChangeRevision = 0L
        pendingScrollCommands = emptyMap()
        lastSequence = 0L
        resyncPending = false
        geometry?.reset()
    }

    private fun recomputeTreePaintOrder() {
        val root = rootNode
        if (root == null) {
            paintOrderByID = ConcurrentHashMap()
            return
        }
        val orderMap = ConcurrentHashMap<FyreNodeID, Int>(nodesByID.size + 4)
        val stack = ArrayDeque<FyreNode>()
        stack.addLast(root)
        var order = 0
        while (stack.isNotEmpty()) {
            val cur = stack.removeLast()
            orderMap[cur.id] = order++
            val kids = cur.children
            for (i in kids.lastIndex downTo 0) {
                stack.addLast(kids[i])
            }
        }
        paintOrderByID = orderMap
    }

    private fun prevalidateCommit(commit: RenderCommit): Boolean {
        val simulatedParentByID = HashMap<FyreNodeID, FyreNodeID?>(nodesByID.size + 16)
        val simulatedChildrenByID = HashMap<FyreNodeID, MutableList<FyreNodeID>>(nodesByID.size + 16)

        val currentRoot = rootNode
        if (currentRoot != null) {
            val stack = ArrayDeque<FyreNode>()
            stack.addLast(currentRoot)
            while (stack.isNotEmpty()) {
                val cur = stack.removeLast()
                simulatedParentByID[cur.id] = cur.parent?.id
                val kids = cur.children
                if (kids.isNotEmpty()) {
                    val childIDs = ArrayList<FyreNodeID>(kids.size)
                    for (child in kids) {
                        childIDs.add(child.id)
                        stack.addLast(child)
                    }
                    simulatedChildrenByID[cur.id] = childIDs
                }
            }
        }

        for (op in commit.ops) {
            when (op) {
                is RenderOp.ResetDocument -> {
                    val freshIDs = collectUniqueSubtreeIDs(op.root)
                    if (freshIDs == null) {
                        FyreDiagnostics.bridgeError(
                            detail = "Rejected ResetDocument containing duplicate node IDs or cycle.",
                            nodeID = op.root.id,
                        )
                        return false
                    }
                    if (freshIDs.size > MAX_TREE_NODES) {
                        FyreDiagnostics.bridgeError(
                            detail = "Rejected ResetDocument exceeding MAX_TREE_NODES ($MAX_TREE_NODES).",
                            nodeID = op.root.id,
                        )
                        return false
                    }
                    simulatedParentByID.clear()
                    simulatedChildrenByID.clear()
                    addSubtreeToSimulation(op.root, parentID = null, simulatedParentByID, simulatedChildrenByID)
                }

                is RenderOp.InsertSubtree -> {
                    if (!simulatedParentByID.containsKey(op.parentID)) {
                        FyreDiagnostics.bridgeError(
                            detail = "Rejected InsertSubtree: target parent ${op.parentID} does not exist.",
                            nodeID = op.parentID,
                        )
                        return false
                    }
                    val insertedIDs = collectUniqueSubtreeIDs(op.node)
                    if (insertedIDs == null) {
                        FyreDiagnostics.bridgeError(
                            detail = "Rejected InsertSubtree containing intra-subtree duplicate node IDs or cycle.",
                            nodeID = op.node.id,
                        )
                        return false
                    }
                    if (simulatedParentByID.size + insertedIDs.size > MAX_TREE_NODES) {
                        FyreDiagnostics.bridgeError(
                            detail = "Rejected InsertSubtree exceeding MAX_TREE_NODES ($MAX_TREE_NODES).",
                            nodeID = op.node.id,
                        )
                        return false
                    }
                    for (id in insertedIDs) {
                        if (simulatedParentByID.containsKey(id)) {
                            FyreDiagnostics.bridgeError(
                                detail = "Rejected InsertSubtree with colliding/ancestor node ID $id.",
                                nodeID = id,
                            )
                            return false
                        }
                    }
                    addSubtreeToSimulation(op.node, parentID = op.parentID, simulatedParentByID, simulatedChildrenByID)
                    simulatedChildrenByID.getOrPut(op.parentID) { ArrayList() }.add(op.node.id)
                }

                is RenderOp.RemoveNode -> {
                    if (simulatedParentByID.containsKey(op.nodeID)) {
                        val parentID = simulatedParentByID[op.nodeID]
                        if (parentID != null) {
                            simulatedChildrenByID[parentID]?.remove(op.nodeID)
                        }
                        val stack = ArrayDeque<FyreNodeID>()
                        stack.addLast(op.nodeID)
                        while (stack.isNotEmpty()) {
                            val curID = stack.removeLast()
                            simulatedParentByID.remove(curID)
                            val kids = simulatedChildrenByID.remove(curID)
                            if (kids != null) {
                                for (childID in kids) {
                                    stack.addLast(childID)
                                }
                            }
                        }
                    }
                }

                else -> Unit
            }
        }
        return true
    }

    private fun addSubtreeToSimulation(
        root: FyreSubtreeNode,
        parentID: FyreNodeID?,
        parentByID: HashMap<FyreNodeID, FyreNodeID?>,
        childrenByID: HashMap<FyreNodeID, MutableList<FyreNodeID>>,
    ) {
        val stack = ArrayDeque<Pair<FyreSubtreeNode, FyreNodeID?>>()
        stack.addLast(root to parentID)
        while (stack.isNotEmpty()) {
            val (cur, pID) = stack.removeLast()
            parentByID[cur.id] = pID
            val kids = cur.children
            if (kids.isNotEmpty()) {
                val childIDs = ArrayList<FyreNodeID>(kids.size)
                for (child in kids) {
                    childIDs.add(child.id)
                    stack.addLast(child to cur.id)
                }
                childrenByID[cur.id] = childIDs
            }
        }
    }

    private fun applyOp(op: RenderOp, styleTable: List<String>) {
        when (op) {
            is RenderOp.ResetDocument -> {
                nodesByID.clear()
                focusedNodeID = null
                pendingScrollCommands = emptyMap()
                geometry?.reset()

                val liveRoot = FyreNode.fromSubtree(op.root, parent = null)
                indexSubtreeIteratively(liveRoot)
                rootNode = liveRoot
            }

            is RenderOp.InsertSubtree -> {
                val parent = nodesByID[op.parentID] ?: return
                val newNode = FyreNode.fromSubtree(op.node, parent = parent)
                indexSubtreeIteratively(newNode)

                val currentChildren = parent.children.toMutableList()
                val prevID = op.previousSiblingID
                if (prevID == null) {
                    currentChildren.add(0, newNode)
                } else {
                    val idx = currentChildren.indexOfFirst { it.id == prevID }
                    if (idx >= 0) {
                        currentChildren.add(idx + 1, newNode)
                    } else {
                        currentChildren.add(newNode)
                    }
                }
                parent.children = currentChildren
            }

            is RenderOp.RemoveNode -> {
                val target = nodesByID[op.nodeID] ?: return
                val parent = target.parent
                if (parent != null) {
                    parent.children = parent.children.filter { it.id != target.id }
                    target.parent = null
                } else if (rootNode?.id == target.id) {
                    rootNode = null
                }

                val evicted = evictSubtreeIteratively(target)
                if (focusedNodeID != null && focusedNodeID in evicted) {
                    focusedNodeID = null
                }
                if (pendingScrollCommands.isNotEmpty()) {
                    val remaining = pendingScrollCommands.filterKeys { it !in evicted }
                    if (remaining.size != pendingScrollCommands.size) {
                        pendingScrollCommands = remaining
                    }
                }
                geometry?.removeNodes(evicted)
            }

            is RenderOp.SetAttribute -> {
                val node = nodesByID[op.nodeID] ?: return
                node.setAttribute(op.name, op.value)
            }

            is RenderOp.RemoveAttribute -> {
                val node = nodesByID[op.nodeID] ?: return
                node.removeAttribute(op.name)
            }

            is RenderOp.SetText -> {
                val node = nodesByID[op.nodeID] ?: return
                if (node.textValue != op.text) {
                    node.textValue = op.text
                }
            }

            is RenderOp.SetControlState -> {
                val node = nodesByID[op.nodeID] ?: return
                node.applyServerControlState(op.state, op.acknowledgedEditRevision)
            }

            is RenderOp.SetFocus -> {
                val targetID = op.nodeID
                focusedNodeID = if (targetID == null || nodesByID.containsKey(targetID)) targetID else null
                focusChangeRevision += 1L
            }

            is RenderOp.SetInteractionStates -> {
                val node = nodesByID[op.nodeID] ?: return
                if (node.interactionStates != op.states) {
                    node.interactionStates = op.states
                }
            }

            is RenderOp.ScrollTo -> {
                if (!nodesByID.containsKey(op.nodeID)) return
                val cmd = FyreScrollCommand.ScrollTo(
                    requestID = scrollRequestCounter.incrementAndGet(),
                    nodeID = op.nodeID,
                    x = if (op.x.isFinite()) maxOf(0.0, op.x) else 0.0,
                    y = if (op.y.isFinite()) maxOf(0.0, op.y) else 0.0,
                    animated = op.animated,
                )
                val updated = LinkedHashMap(pendingScrollCommands)
                updated[op.nodeID] = cmd
                pendingScrollCommands = updated
            }

            is RenderOp.ScrollIntoView -> {
                if (!nodesByID.containsKey(op.nodeID)) return
                val cmd = FyreScrollCommand.ScrollIntoView(
                    requestID = scrollRequestCounter.incrementAndGet(),
                    nodeID = op.nodeID,
                    anchor = op.anchor,
                    animated = op.animated,
                )
                val updated = LinkedHashMap(pendingScrollCommands)
                updated[op.nodeID] = cmd
                pendingScrollCommands = updated
            }

            is RenderOp.SetResolvedStyles -> {
                val node = nodesByID[op.nodeID] ?: return
                val normalized = op.statements?.takeIf { it.isNotEmpty() }
                if (node.resolvedStyleStatements != normalized) {
                    node.resolvedStyleStatements = normalized
                }
            }

            is RenderOp.SetInternedStyles -> {
                val node = nodesByID[op.nodeID] ?: return
                val resolved = ArrayList<String>(op.indices.size)
                for (index in op.indices) {
                    if (index in styleTable.indices) {
                        resolved.add(styleTable[index])
                    } else {
                        FyreDiagnostics.bridgeError(
                            detail = "SetInternedStyles index $index out of bounds for styleTable size ${styleTable.size}.",
                            nodeID = node.id,
                        )
                    }
                }
                val normalized = resolved.takeIf { it.isNotEmpty() }
                if (node.resolvedStyleStatements != normalized) {
                    node.resolvedStyleStatements = normalized
                }
            }
        }
    }

    private fun indexSubtreeIteratively(root: FyreNode) {
        val stack = ArrayDeque<FyreNode>()
        stack.addLast(root)
        while (stack.isNotEmpty()) {
            val cur = stack.removeLast()
            nodesByID[cur.id] = cur
            val kids = cur.children
            for (i in kids.lastIndex downTo 0) {
                stack.addLast(kids[i])
            }
        }
    }

    private fun evictSubtreeIteratively(root: FyreNode): List<FyreNodeID> {
        val evicted = mutableListOf<FyreNodeID>()
        val stack = ArrayDeque<FyreNode>()
        stack.addLast(root)
        while (stack.isNotEmpty()) {
            val cur = stack.removeLast()
            nodesByID.remove(cur.id)
            evicted.add(cur.id)
            val kids = cur.children
            for (i in kids.lastIndex downTo 0) {
                stack.addLast(kids[i])
            }
        }
        return evicted
    }

    private fun collectUniqueSubtreeIDs(root: FyreSubtreeNode): Set<FyreNodeID>? {
        val seen = HashSet<FyreNodeID>()
        val stack = ArrayDeque<FyreSubtreeNode>()
        stack.addLast(root)
        while (stack.isNotEmpty()) {
            val cur = stack.removeLast()
            if (!seen.add(cur.id)) {
                return null
            }
            if (seen.size > MAX_TREE_NODES) {
                return null
            }
            val kids = cur.children
            for (i in kids.lastIndex downTo 0) {
                stack.addLast(kids[i])
            }
        }
        return seen
    }

    companion object {
        const val MAX_TREE_NODES: Int = 500_000

        /** Next valid unsigned 64-bit sequence (`ULong.MAX_VALUE` wraps to `1UL`, never `0UL`). */
        fun nextExpectedSequence(last: ULong): ULong =
            if (last == 0UL || last == ULong.MAX_VALUE) 1UL else last + 1UL
    }
}
