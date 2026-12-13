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
 * Enforces monotonic non-zero commit sequences (including `Long.MAX_VALUE -> 1` wraparound and
 * fresh [RenderOp.ResetDocument] restarts), iterative duplicate-ID validation, interned VSS
 * style table resolution, and [GeometrySnapshot] eviction synchronization.
 */
class FyreNodeStore(
    val geometry: GeometrySnapshot? = null,
) {
    private val nodesByID = HashMap<FyreNodeID, FyreNode>()
    private val scrollRequestCounter = AtomicLong(0L)

    var rootNode: FyreNode? by mutableStateOf(null)
        private set

    var lastSequence: Long by mutableLongStateOf(0L)
        private set

    var focusedNodeID: FyreNodeID? by mutableStateOf(null)
        private set

    var pendingScrollCommands: Map<FyreNodeID, FyreScrollCommand> by mutableStateOf(emptyMap())
        private set

    /** Total number of live indexed nodes in this document tree. */
    val nodeCount: Int
        get() = nodesByID.size

    fun node(id: FyreNodeID): FyreNode? = nodesByID[id]

    /**
     * Applies [commit] atomically. Returns `true` if accepted and applied, or `false` if rejected
     * due to an invalid/stale sequence or structural integrity error (such as duplicate node IDs).
     */
    fun apply(commit: RenderCommit): Boolean {
        if (!validateSequence(commit)) {
            FyreDiagnostics.emit(
                severity = FyreDiagnosticSeverity.WARNING,
                category = FyreDiagnosticCategory.BRIDGE,
                code = FyreDiagnosticCode.BRIDGE_ERROR,
                message = "Rejected out-of-order RenderCommit sequence=${commit.sequence} (last=$lastSequence).",
            )
            return false
        }

        // Pre-validate structural invariants (unique IDs across all ResetDocument / InsertSubtree ops)
        // before mutating live SnapshotState.
        if (!prevalidateCommit(commit)) {
            return false
        }

        for (op in commit.ops) {
            applyOp(op, commit.styleTable)
        }
        lastSequence = commit.sequence
        return true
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
        rootNode = null
        focusedNodeID = null
        pendingScrollCommands = emptyMap()
        lastSequence = 0L
        geometry?.reset()
    }

    private fun validateSequence(commit: RenderCommit): Boolean {
        val seq = commit.sequence
        if (seq <= 0L) return false
        val last = lastSequence
        if (last == 0L) return true
        if (seq > last) return true
        if (last == Long.MAX_VALUE && seq == 1L) return true
        // Allow fresh ResetDocument restarts (e.g., navigation to a new document starting at sequence 1).
        val startsWithReset = commit.ops.firstOrNull() is RenderOp.ResetDocument
        if (startsWithReset && seq == 1L) return true
        return false
    }

    private fun prevalidateCommit(commit: RenderCommit): Boolean {
        val simulatedIDs = HashSet<FyreNodeID>(nodesByID.keys)
        for (op in commit.ops) {
            when (op) {
                is RenderOp.ResetDocument -> {
                    val freshIDs = collectUniqueSubtreeIDs(op.root)
                    if (freshIDs == null) {
                        FyreDiagnostics.emit(
                            severity = FyreDiagnosticSeverity.ERROR,
                            category = FyreDiagnosticCategory.BRIDGE,
                            code = FyreDiagnosticCode.BRIDGE_ERROR,
                            message = "Rejected ResetDocument containing duplicate node IDs.",
                        )
                        return false
                    }
                    simulatedIDs.clear()
                    simulatedIDs.addAll(freshIDs)
                }

                is RenderOp.InsertSubtree -> {
                    val insertedIDs = collectUniqueSubtreeIDs(op.node)
                    if (insertedIDs == null) {
                        FyreDiagnostics.emit(
                            severity = FyreDiagnosticSeverity.ERROR,
                            category = FyreDiagnosticCategory.BRIDGE,
                            code = FyreDiagnosticCode.BRIDGE_ERROR,
                            message = "Rejected InsertSubtree containing duplicate node IDs.",
                            nodeID = op.node.id,
                        )
                        return false
                    }
                    for (id in insertedIDs) {
                        if (id in simulatedIDs) {
                            FyreDiagnostics.emit(
                                severity = FyreDiagnosticSeverity.ERROR,
                                category = FyreDiagnosticCategory.BRIDGE,
                                code = FyreDiagnosticCode.BRIDGE_ERROR,
                                message = "Rejected InsertSubtree with colliding node ID $id.",
                                nodeID = id,
                            )
                            return false
                        }
                    }
                    simulatedIDs.addAll(insertedIDs)
                }

                is RenderOp.RemoveNode -> {
                    val existing = nodesByID[op.nodeID]
                    if (existing != null) {
                        val stack = ArrayDeque<FyreNode>()
                        stack.addLast(existing)
                        while (stack.isNotEmpty()) {
                            val cur = stack.removeLast()
                            simulatedIDs.remove(cur.id)
                            for (child in cur.children) {
                                stack.addLast(child)
                            }
                        }
                    } else {
                        simulatedIDs.remove(op.nodeID)
                    }
                }

                else -> Unit
            }
        }
        return true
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
                val parent = nodesByID[op.parentID]
                if (parent == null) {
                    FyreDiagnostics.emit(
                        severity = FyreDiagnosticSeverity.WARNING,
                        category = FyreDiagnosticCategory.BRIDGE,
                        code = FyreDiagnosticCode.BRIDGE_ERROR,
                        message = "InsertSubtree target parent ${op.parentID} not found.",
                        nodeID = op.parentID,
                    )
                    return
                }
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
                node.applyServerControlState(op.state)
            }

            is RenderOp.SetFocus -> {
                val targetID = op.nodeID
                focusedNodeID = if (targetID == null || nodesByID.containsKey(targetID)) targetID else null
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
                        FyreDiagnostics.emit(
                            severity = FyreDiagnosticSeverity.WARNING,
                            category = FyreDiagnosticCategory.MODIFIER,
                            code = FyreDiagnosticCode.MODIFIER_SYNTAX_ERROR,
                            message = "SetInternedStyles index $index out of bounds for styleTable size ${styleTable.size}.",
                            tagName = node.tagName.ifEmpty { null },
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
            val kids = cur.children
            for (i in kids.lastIndex downTo 0) {
                stack.addLast(kids[i])
            }
        }
        return seen
    }
}
