package dev.fyre.bridge

import java.net.URI
import java.util.UUID
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** Errors raised by [LocalVMLMockHost] lifecycle operations. */
sealed class LocalVMLHostException(message: String) : IllegalStateException(message) {
    class HostShutDown :
        LocalVMLHostException("LocalVMLMockHost has been shut down; call start() before creating new tabs.")
}

/**
 * Tier 2 local VML mock host implementing [FyreEngineHost] with strict XML parsing,
 * VSS 1.0 Core stylesheet compilation/resolution/reactivity, route dispatch, per-tab
 * session history, live mutation commits, and input reflection.
 *
 * Thread-safe via [ReentrantLock]; NEVER holds the lock while invoking [delegate],
 * [FyreDialectCapabilities.supportsModifierSignature], route/input/dialog/profile handlers,
 * or VML/VSS parsing and evaluation.
 */
class LocalVMLMockHost : FyreEngineHost {
    companion object {
        private const val FALLBACK_URL = "about:blank"
        private const val OFFLINE_ERROR_MESSAGE = "The Internet connection appears to be offline."
        private const val MAX_HISTORY_ENTRIES = 100
        private const val DEFAULT_DIALECT = "jetpack"
        private const val DEFAULT_STYLESHEET_CONTENT_TYPE = "text/jetpack+vss"

        private fun preservedModalHint(hint: FyrePresentationHint?): FyrePresentationHint? = when (hint) {
            FyrePresentationHint.SHEET, FyrePresentationHint.FULL_SCREEN_COVER -> hint
            FyrePresentationHint.PUSH, FyrePresentationHint.REPLACE, FyrePresentationHint.POP_TO_ROOT, null -> null
        }

        private fun advanceNextNodeID(currentNext: FyreNodeID, scan: NodeIDScan): FyreNodeID {
            var next = currentNext
            val maxFinite = scan.maxFiniteID
            if (maxFinite != null) {
                val candidate = maxFinite + 1L
                if (candidate > next) next = candidate
            }
            if (scan.sawMaxValue && (next <= 0L || next == Long.MAX_VALUE)) {
                next = 1L
            }
            if (next <= 0L) next = 1L
            return next
        }
    }

    private sealed class DeliveryEvent {
        abstract val tabID: FyreTabID?

        data class Commit(val commit: RenderCommit) : DeliveryEvent() {
            override val tabID: FyreTabID get() = commit.tabID
        }

        data class Navigation(val event: FyreNavigationEvent) : DeliveryEvent() {
            override val tabID: FyreTabID get() = event.tabID
        }

        data class Dialog(val request: FyreDialogRequest) : DeliveryEvent() {
            override val tabID: FyreTabID get() = request.tabID
        }

        data class Console(val level: FyreConsoleLevel, val message: String) : DeliveryEvent() {
            override val tabID: FyreTabID? get() = null
        }

        data class NavigationFailure(override val tabID: FyreTabID, val failure: FyreNavigationFailure) : DeliveryEvent()
        data class ConnectionState(override val tabID: FyreTabID, val state: FyreConnectionState) : DeliveryEvent()
        data class FontFace(val payload: FyreFontFacePayload) : DeliveryEvent() {
            override val tabID: FyreTabID? get() = null
        }
    }

    private data class NodeIDScan(
        var maxFiniteID: FyreNodeID? = null,
        var sawMaxValue: Boolean = false,
    )

    private data class HistoryEntry(
        val url: String,
        var vml: String,
        val key: String,
        var title: String?,
        val presentationHint: FyrePresentationHint?,
    )

    private data class TreeNodeEntry(
        val id: FyreNodeID,
        val parentID: FyreNodeID?,
        val kind: FyreNodeKind,
        val tagName: String,
        val textValue: String,
        val attributes: Map<String, String>,
        val controlState: FyreControlState,
        val interactionStates: FyreInteractionStates,
        val resolvedStyleStatements: List<String>?,
        val childIDs: List<FyreNodeID>,
    ) {
        fun withControlState(nextState: FyreControlState): TreeNodeEntry {
            val nextInteraction = if (nextState is FyreControlState.Checked) {
                if (nextState.isChecked) {
                    interactionStates + FyreInteractionStates.CHECKED
                } else {
                    interactionStates - FyreInteractionStates.CHECKED
                }
            } else {
                interactionStates
            }
            return copy(controlState = nextState, interactionStates = nextInteraction)
        }

        fun withAttribute(name: String, value: String): TreeNodeEntry {
            val nextAttrs = LinkedHashMap(attributes).apply { put(name, value) }
            return copy(attributes = nextAttrs).syncDerivedState(name, isRemoval = false)
        }

        fun withoutAttribute(name: String): TreeNodeEntry {
            if (!attributes.containsKey(name)) return this
            val nextAttrs = LinkedHashMap(attributes).apply { remove(name) }
            return copy(attributes = nextAttrs).syncDerivedState(name, isRemoval = true)
        }

        private fun syncDerivedState(mutatedAttribute: String, isRemoval: Boolean): TreeNodeEntry {
            var nextInteraction = interactionStates
            if (mutatedAttribute == "disabled" || mutatedAttribute == "enabled") {
                val disabled = (attributes.containsKey("disabled") && LocalVMLParser.boolAttributeValue(attributes["disabled"])) ||
                    (attributes.containsKey("enabled") && !LocalVMLParser.boolAttributeValue(attributes["enabled"]))
                nextInteraction = if (disabled) {
                    nextInteraction + FyreInteractionStates.DISABLED
                } else {
                    nextInteraction - FyreInteractionStates.DISABLED
                }
            }

            return when (val cs = controlState) {
                FyreControlState.None -> {
                    if (tagName == "Tab" && mutatedAttribute == "selected") {
                        val selected = !isRemoval && LocalVMLParser.boolAttributeValue(attributes["selected"])
                        nextInteraction = if (selected) {
                            nextInteraction + FyreInteractionStates.CHECKED
                        } else {
                            nextInteraction - FyreInteractionStates.CHECKED
                        }
                    }
                    copy(interactionStates = nextInteraction)
                }

                is FyreControlState.Text -> {
                    if (mutatedAttribute == "value" || mutatedAttribute == "text") {
                        val nextText = if (!isRemoval) {
                            attributes[mutatedAttribute] ?: attributes["value"] ?: attributes["text"] ?: ""
                        } else {
                            attributes["value"] ?: attributes["text"] ?: ""
                        }
                        val clampedStart = cs.selectionStart?.takeIf { it in 0..nextText.length }
                        val clampedEnd = cs.selectionEnd?.takeIf { it in 0..nextText.length }
                        copy(
                            controlState = FyreControlState.Text(nextText, clampedStart, clampedEnd),
                            interactionStates = nextInteraction,
                        )
                    } else if (mutatedAttribute == "selectionStart" || mutatedAttribute == "selectionEnd") {
                        val nextStart = attributes["selectionStart"]?.toIntOrNull()?.takeIf { it in 0..cs.value.length }
                        val nextEnd = attributes["selectionEnd"]?.toIntOrNull()?.takeIf { it in 0..cs.value.length }
                        copy(
                            controlState = FyreControlState.Text(cs.value, nextStart, nextEnd),
                            interactionStates = nextInteraction,
                        )
                    } else {
                        copy(interactionStates = nextInteraction)
                    }
                }

                is FyreControlState.Checked -> {
                    if (mutatedAttribute !in setOf("checked", "selected", "isOn", "isExpanded")) {
                        return copy(interactionStates = nextInteraction)
                    }
                    val nextChecked = when {
                        !isRemoval && attributes.containsKey(mutatedAttribute) ->
                            LocalVMLParser.boolAttributeValue(attributes[mutatedAttribute])

                        attributes.containsKey("checked") -> LocalVMLParser.boolAttributeValue(attributes["checked"])
                        attributes.containsKey("selected") -> LocalVMLParser.boolAttributeValue(attributes["selected"])
                        attributes.containsKey("isOn") -> LocalVMLParser.boolAttributeValue(attributes["isOn"])
                        attributes.containsKey("isExpanded") -> LocalVMLParser.boolAttributeValue(attributes["isExpanded"])
                        else -> false
                    }
                    copy(interactionStates = nextInteraction).withControlState(FyreControlState.Checked(nextChecked))
                }

                is FyreControlState.Numeric -> {
                    val nextCs = when (mutatedAttribute) {
                        "value" -> {
                            val nextVal = if (isRemoval) {
                                cs.min ?: 0.0
                            } else {
                                LocalVMLParser.parseFiniteDouble(attributes["value"]) ?: return copy(interactionStates = nextInteraction)
                            }
                            cs.copy(value = nextVal)
                        }

                        "min", "lowerBound" -> {
                            val raw = (if (!isRemoval) attributes[mutatedAttribute] else null)
                                ?: attributes["min"] ?: attributes["lowerBound"]
                            cs.copy(min = LocalVMLParser.parseFiniteDouble(raw))
                        }

                        "max", "upperBound" -> {
                            val raw = (if (!isRemoval) attributes[mutatedAttribute] else null)
                                ?: attributes["max"] ?: attributes["upperBound"]
                            cs.copy(max = LocalVMLParser.parseFiniteDouble(raw))
                        }

                        "step" -> cs.copy(step = LocalVMLParser.parseFiniteDouble(attributes["step"]))
                        "valueRange", "in" -> {
                            val bounds = LocalVMLParser.parseRangeBounds(attributes["valueRange"] ?: attributes["in"])
                            cs.copy(min = bounds?.first ?: cs.min, max = bounds?.second ?: cs.max)
                        }

                        else -> cs
                    }
                    copy(controlState = nextCs, interactionStates = nextInteraction)
                }

                is FyreControlState.Selection -> {
                    if (mutatedAttribute !in setOf("selection", "selectedTabIndex", "value", "values", "multiple")) {
                        return copy(interactionStates = nextInteraction)
                    }
                    val isMultiple = tagName == "MultiChoiceSegmentedButtonRow" ||
                        (attributes.containsKey("multiple") && LocalVMLParser.boolAttributeValue(attributes["multiple"]))
                    val nextValues = when {
                        mutatedAttribute == "values" && attributes["values"] != null ->
                            LocalVMLParser.parseCommaSeparatedList(attributes["values"].orEmpty())

                        !isRemoval && mutatedAttribute != "multiple" && attributes[mutatedAttribute] != null -> {
                            val raw = attributes[mutatedAttribute].orEmpty()
                            when {
                                raw.isEmpty() -> emptyList()
                                isMultiple -> LocalVMLParser.parseCommaSeparatedList(raw)
                                else -> listOf(raw)
                            }
                        }

                        attributes["values"] != null ->
                            LocalVMLParser.parseCommaSeparatedList(attributes["values"].orEmpty())

                        else -> {
                            val single = attributes["selection"] ?: attributes["selectedTabIndex"] ?: attributes["value"]
                            when {
                                single.isNullOrEmpty() -> emptyList()
                                isMultiple -> LocalVMLParser.parseCommaSeparatedList(single)
                                else -> listOf(single)
                            }
                        }
                    }
                    copy(controlState = FyreControlState.Selection(nextValues), interactionStates = nextInteraction)
                }

                is FyreControlState.Date -> {
                    if (mutatedAttribute !in setOf("selection", "value", "date")) {
                        return copy(interactionStates = nextInteraction)
                    }
                    val nextIso = (if (!isRemoval) attributes[mutatedAttribute] else null)
                        ?: attributes["selection"] ?: attributes["value"] ?: attributes["date"] ?: ""
                    copy(controlState = FyreControlState.Date(nextIso), interactionStates = nextInteraction)
                }

                is FyreControlState.MultiDate -> {
                    if (mutatedAttribute !in setOf("selection", "value", "values", "dates")) {
                        return copy(interactionStates = nextInteraction)
                    }
                    val raw = (if (!isRemoval) attributes[mutatedAttribute] else null)
                        ?: attributes["selection"] ?: attributes["values"] ?: attributes["value"] ?: attributes["dates"] ?: ""
                    copy(
                        controlState = FyreControlState.MultiDate(LocalVMLParser.parseCommaSeparatedList(raw)),
                        interactionStates = nextInteraction,
                    )
                }

                is FyreControlState.Color -> {
                    if (mutatedAttribute !in setOf("selection", "value", "color")) {
                        return copy(interactionStates = nextInteraction)
                    }
                    val nextCss = (if (!isRemoval) attributes[mutatedAttribute] else null)
                        ?: attributes["selection"] ?: attributes["value"] ?: attributes["color"] ?: ""
                    copy(controlState = FyreControlState.Color(nextCss), interactionStates = nextInteraction)
                }
            }
        }
    }

    /** Immutable O(1)-isolated snapshot of a [MutableTree] safe for lock-free materialization. */
    private class TreeSnapshot(
        val rootID: FyreNodeID?,
        val nodes: Map<FyreNodeID, TreeNodeEntry>,
    ) {
        fun resolvedStylesSnapshot(): Map<FyreNodeID, List<String>?> {
            val out = HashMap<FyreNodeID, List<String>?>(nodes.size)
            for ((id, node) in nodes) {
                out[id] = node.resolvedStyleStatements
            }
            return out
        }

        fun materialize(): FyreSubtreeNode? {
            val rID = rootID ?: return null
            if (rID !in nodes) return null
            val visited = HashSet<FyreNodeID>(nodes.size).apply { add(rID) }
            val stack = ArrayDeque<Pair<FyreNodeID, Int>>()
            val results = ArrayList<FyreSubtreeNode>()
            stack.addLast(rID to -1)

            while (stack.isNotEmpty()) {
                val (id, childCount) = stack.removeLast()
                val entry = nodes[id] ?: continue
                if (childCount < 0) {
                    val validChildren = ArrayList<FyreNodeID>(entry.childIDs.size)
                    for (childID in entry.childIDs) {
                        if (childID in nodes && visited.add(childID)) {
                            validChildren.add(childID)
                        }
                    }
                    stack.addLast(id to validChildren.size)
                    for (i in validChildren.lastIndex downTo 0) {
                        stack.addLast(validChildren[i] to -1)
                    }
                } else {
                    val children = if (childCount == 0) {
                        emptyList()
                    } else {
                        val start = results.size - childCount
                        val list = ArrayList<FyreSubtreeNode>(childCount)
                        for (i in start until results.size) {
                            list.add(results[i])
                        }
                        repeat(childCount) { results.removeAt(results.lastIndex) }
                        list
                    }
                    results.add(
                        FyreSubtreeNode(
                            id = entry.id,
                            kind = entry.kind,
                            tagName = entry.tagName,
                            textValue = entry.textValue,
                            attributes = entry.attributes,
                            controlState = entry.controlState,
                            interactionStates = entry.interactionStates,
                            resolvedStyleStatements = entry.resolvedStyleStatements,
                            children = children,
                        ),
                    )
                }
            }
            return results.lastOrNull()
        }
    }

    private class MutableTree {
        private sealed class InsertPosition {
            data object Prepend : InsertPosition()
            data class AfterSibling(val siblingID: FyreNodeID) : InsertPosition()
            data object Append : InsertPosition()
        }

        var rootID: FyreNodeID? = null
        val nodes = HashMap<FyreNodeID, TreeNodeEntry>()
        val focusedNodeIDs = HashSet<FyreNodeID>()

        fun snapshot(): TreeSnapshot = TreeSnapshot(rootID, HashMap(nodes))

        fun reset(root: FyreSubtreeNode): Boolean {
            if (collectUniqueSubtreeIDs(root) == null) return false
            nodes.clear()
            focusedNodeIDs.clear()
            rootID = root.id
            insertSubtreeNodes(root, parentID = null)
            return true
        }

        fun apply(ops: List<RenderOp>, styleTable: List<String> = emptyList()) {
            for (op in ops) {
                when (op) {
                    is RenderOp.ResetDocument -> reset(op.root)
                    is RenderOp.InsertSubtree -> applyInsertSubtree(op.parentID, op.previousSiblingID, op.node)
                    is RenderOp.RemoveNode -> detachAndEvict(op.nodeID)
                    is RenderOp.SetAttribute -> nodes[op.nodeID]?.let { nodes[op.nodeID] = it.withAttribute(op.name, op.value) }
                    is RenderOp.RemoveAttribute -> nodes[op.nodeID]?.let { nodes[op.nodeID] = it.withoutAttribute(op.name) }
                    is RenderOp.SetText -> nodes[op.nodeID]?.let { nodes[op.nodeID] = it.copy(textValue = op.text) }
                    is RenderOp.SetControlState -> nodes[op.nodeID]?.let { nodes[op.nodeID] = it.withControlState(op.state) }
                    is RenderOp.SetFocus -> setFocusTarget(op.nodeID)
                    is RenderOp.SetInteractionStates -> {
                        val existing = nodes[op.nodeID] ?: continue
                        nodes[op.nodeID] = existing.copy(interactionStates = op.states)
                        if (FyreInteractionStates.FOCUS in op.states) {
                            focusedNodeIDs.add(op.nodeID)
                        } else {
                            focusedNodeIDs.remove(op.nodeID)
                        }
                    }

                    is RenderOp.SetResolvedStyles -> {
                        nodes[op.nodeID]?.let { nodes[op.nodeID] = it.copy(resolvedStyleStatements = op.statements) }
                    }

                    is RenderOp.SetInternedStyles -> {
                        val existing = nodes[op.nodeID] ?: continue
                        val resolved = ArrayList<String>(op.indices.size)
                        for (idx in op.indices) {
                            if (idx in styleTable.indices) resolved.add(styleTable[idx])
                        }
                        nodes[op.nodeID] = existing.copy(resolvedStyleStatements = resolved)
                    }

                    is RenderOp.ScrollTo, is RenderOp.ScrollIntoView -> Unit
                }
            }
        }

        fun setHoverState(nodeID: FyreNodeID, isHovering: Boolean): Boolean {
            val node = nodes[nodeID] ?: return false
            val wasHovering = FyreInteractionStates.HOVER in node.interactionStates
            if (wasHovering == isHovering) return false
            val nextStates = if (isHovering) {
                node.interactionStates + FyreInteractionStates.HOVER
            } else {
                node.interactionStates - FyreInteractionStates.HOVER
            }
            nodes[nodeID] = node.copy(interactionStates = nextStates)
            return true
        }

        fun setFocusTarget(targetID: FyreNodeID?): Boolean {
            val effectiveTarget = targetID?.takeIf { it in nodes }
            val previousFocused = HashSet(focusedNodeIDs)
            val nextFocused = if (effectiveTarget != null) setOf(effectiveTarget) else emptySet()
            for (focusedID in focusedNodeIDs) {
                if (focusedID != effectiveTarget) {
                    nodes[focusedID]?.let {
                        nodes[focusedID] = it.copy(interactionStates = it.interactionStates - FyreInteractionStates.FOCUS)
                    }
                }
            }
            focusedNodeIDs.clear()
            if (effectiveTarget != null) {
                nodes[effectiveTarget]?.let {
                    nodes[effectiveTarget] = it.copy(interactionStates = it.interactionStates + FyreInteractionStates.FOCUS)
                }
                focusedNodeIDs.add(effectiveTarget)
            }
            return previousFocused != nextFocused
        }

        private fun applyInsertSubtree(
            parentID: FyreNodeID,
            previousSiblingID: FyreNodeID?,
            newNode: FyreSubtreeNode,
        ) {
            if (parentID !in nodes) return
            val subtreeIDs = collectUniqueSubtreeIDs(newNode) ?: return

            val existingConflicts = subtreeIDs.filter { it in nodes }
            if (existingConflicts.isNotEmpty()) {
                var ancestor: FyreNodeID? = parentID
                var slowAncestor: FyreNodeID? = parentID
                var advanceSlow = false
                var remainingHops = nodes.size
                while (ancestor != null) {
                    if (ancestor in subtreeIDs) return
                    if (remainingHops <= 0) return
                    remainingHops -= 1
                    ancestor = nodes[ancestor]?.parentID
                    if (advanceSlow) {
                        slowAncestor = slowAncestor?.let { nodes[it]?.parentID }
                        if (ancestor != null && ancestor == slowAncestor) return
                    }
                    advanceSlow = !advanceSlow
                }
            }

            val insertPosition = if (previousSiblingID != null) {
                val parentChildIDs = nodes[parentID]?.childIDs.orEmpty()
                val siblingIdx = parentChildIDs.indexOf(previousSiblingID)
                if (siblingIdx >= 0) {
                    var survivingAnchor: FyreNodeID? = null
                    var i = siblingIdx
                    while (i >= 0) {
                        val candidate = parentChildIDs[i]
                        if (candidate !in subtreeIDs) {
                            survivingAnchor = candidate
                            break
                        }
                        i -= 1
                    }
                    if (survivingAnchor != null) InsertPosition.AfterSibling(survivingAnchor) else InsertPosition.Prepend
                } else {
                    InsertPosition.Append
                }
            } else {
                InsertPosition.Prepend
            }

            for (conflictID in existingConflicts) {
                detachAndEvict(conflictID)
            }

            val parentEntry = nodes[parentID] ?: return
            insertSubtreeNodes(newNode, parentID = parentID)

            val nextChildIDs = ArrayList<FyreNodeID>(parentEntry.childIDs.size + 1)
            nextChildIDs.addAll(parentEntry.childIDs)
            when (insertPosition) {
                InsertPosition.Prepend -> nextChildIDs.add(0, newNode.id)
                is InsertPosition.AfterSibling -> {
                    val idx = nextChildIDs.indexOf(insertPosition.siblingID)
                    if (idx >= 0) nextChildIDs.add(idx + 1, newNode.id) else nextChildIDs.add(newNode.id)
                }

                InsertPosition.Append -> nextChildIDs.add(newNode.id)
            }
            nodes[parentID] = parentEntry.copy(childIDs = nextChildIDs)
        }

        private fun insertSubtreeNodes(subtree: FyreSubtreeNode, parentID: FyreNodeID?) {
            val stack = ArrayDeque<Pair<FyreSubtreeNode, FyreNodeID?>>()
            stack.addLast(subtree to parentID)
            while (stack.isNotEmpty()) {
                val (node, parent) = stack.removeLast()
                if (FyreInteractionStates.FOCUS in node.interactionStates) {
                    focusedNodeIDs.add(node.id)
                }
                nodes[node.id] = TreeNodeEntry(
                    id = node.id,
                    parentID = parent,
                    kind = node.kind,
                    tagName = node.tagName,
                    textValue = node.textValue,
                    attributes = node.attributes,
                    controlState = node.controlState,
                    interactionStates = node.interactionStates,
                    resolvedStyleStatements = node.resolvedStyleStatements,
                    childIDs = node.children.map { it.id },
                )
                for (i in node.children.lastIndex downTo 0) {
                    stack.addLast(node.children[i] to node.id)
                }
            }
        }

        private fun detachAndEvict(nodeID: FyreNodeID) {
            val existing = nodes[nodeID] ?: return
            val parentID = existing.parentID
            if (parentID != null) {
                nodes[parentID]?.let { parent ->
                    nodes[parentID] = parent.copy(childIDs = parent.childIDs.filter { it != nodeID })
                }
            } else if (rootID == nodeID) {
                rootID = null
            }

            val stack = ArrayDeque<FyreNodeID>()
            stack.addLast(nodeID)
            while (stack.isNotEmpty()) {
                val currentID = stack.removeLast()
                val removed = nodes.remove(currentID) ?: continue
                focusedNodeIDs.remove(currentID)
                for (childID in removed.childIDs) {
                    stack.addLast(childID)
                }
            }
        }

        companion object {
            private fun collectUniqueSubtreeIDs(root: FyreSubtreeNode): Set<FyreNodeID>? {
                val ids = HashSet<FyreNodeID>()
                val stack = ArrayDeque<FyreSubtreeNode>()
                stack.addLast(root)
                while (stack.isNotEmpty()) {
                    val current = stack.removeLast()
                    if (!ids.add(current.id)) return null
                    for (child in current.children) stack.addLast(child)
                }
                return ids
            }
        }
    }

    private sealed class HistoryMode {
        data class Push(val expectedGeneration: Long) : HistoryMode()
        data object PushOrHint : HistoryMode()
        data class ReloadCurrent(val expectedGeneration: Long, val expectedEntryKey: String) : HistoryMode()
        data class Traverse(val targetIndex: Int, val expectedGeneration: Long, val expectedEntryKey: String) : HistoryMode()
    }

    private class TabState(val geometry: GeometrySnapshot) {
        var nextSequence: Long = 1L
        var nextNodeID: FyreNodeID = 1L
        val history = mutableListOf<HistoryEntry>()
        var historyBaseIndex: Int = 0
        var currentIndex: Int = -1
        var pendingIndex: Int = -1
        var historyGeneration: Long = 0L
        var tree: MutableTree = MutableTree()
        var treeVersion: Long = 0L
        var isVisible: Boolean = true
        var viewport: FyreViewportMetrics = FyreViewportMetrics(0.0, 0.0, 1.0)
        var hasExplicitViewport: Boolean = false
        var cssEnv: FyreCSSEnv = FyreCSSEnv()
        var lastRequestAcceptHeader: String? = null
        var isVSSActive: Boolean = false
        var vssCompiledStylesheets: VSSCompiledStylesheetSet = VSSCompiledStylesheetSet.EMPTY
        var vssDocumentURL: String = FALLBACK_URL
        var vssGeneration: Long = 0L
        var emittedFontFaces: MutableSet<FyreFontFaceDescriptor> = HashSet()

        val effectiveViewport: FyreViewportMetrics?
            get() = when {
                hasExplicitViewport -> viewport
                viewport.width > 0.0 || viewport.height > 0.0 -> viewport
                else -> null
            }

        fun allocateSequence(): Long {
            val seq = if (nextSequence <= 0L) 1L else nextSequence
            nextSequence = if (seq == Long.MAX_VALUE) 1L else seq + 1L
            return seq
        }

        fun canCommit(historyMode: HistoryMode): Boolean = when (historyMode) {
            is HistoryMode.Push -> historyGeneration == historyMode.expectedGeneration
            HistoryMode.PushOrHint -> true
            is HistoryMode.ReloadCurrent ->
                historyGeneration == historyMode.expectedGeneration &&
                    pendingIndex == currentIndex &&
                    currentIndex in history.indices &&
                    history[currentIndex].key == historyMode.expectedEntryKey

            is HistoryMode.Traverse ->
                historyGeneration == historyMode.expectedGeneration &&
                    historyMode.targetIndex in history.indices &&
                    history[historyMode.targetIndex].key == historyMode.expectedEntryKey
        }

        fun applyEmitOps(
            tabID: FyreTabID,
            ops: List<RenderOp>,
            nodeIDScan: NodeIDScan,
            styleTable: List<String> = emptyList(),
        ): RenderCommit {
            val seq = allocateSequence()
            nextNodeID = advanceNextNodeID(nextNodeID, nodeIDScan)
            tree.apply(ops, styleTable)
            treeVersion += 1L
            return RenderCommit(tabID = tabID, sequence = seq, ops = ops, styleTable = styleTable)
        }

        fun makeResyncCommit(tabID: FyreTabID): RenderCommit? {
            val root = tree.snapshot().materialize() ?: return null
            val seq = allocateSequence()
            return RenderCommit(tabID = tabID, sequence = seq, ops = listOf(RenderOp.ResetDocument(root)))
        }

        fun reserveTraversal(delta: Int): Triple<Int, HistoryEntry, Long>? {
            if (pendingIndex < 0) return null
            val nextLong = pendingIndex.toLong() + delta.toLong()
            if (nextLong < 0L || nextLong >= history.size.toLong()) return null
            val nextIndex = nextLong.toInt()
            pendingIndex = nextIndex
            historyGeneration += 1L
            return Triple(nextIndex, history[nextIndex], historyGeneration)
        }

        fun rollbackPendingTraversal(expectedGeneration: Long): Boolean {
            if (historyGeneration != expectedGeneration) return false
            pendingIndex = currentIndex
            historyGeneration += 1L
            return true
        }

        private fun appendHistoryEntry(entry: HistoryEntry): Int {
            if (currentIndex + 1 < history.size) {
                history.subList(currentIndex + 1, history.size).clear()
            }
            history.add(entry)
            if (history.size > MAX_HISTORY_ENTRIES) {
                val overflowCount = history.size - MAX_HISTORY_ENTRIES
                history.subList(0, overflowCount).clear()
                val nextBaseLong = historyBaseIndex.toLong() + overflowCount.toLong()
                historyBaseIndex = if (nextBaseLong > (Int.MAX_VALUE - MAX_HISTORY_ENTRIES).toLong()) {
                    Int.MAX_VALUE - MAX_HISTORY_ENTRIES
                } else {
                    nextBaseLong.toInt()
                }
            }
            currentIndex = history.lastIndex
            pendingIndex = currentIndex
            historyGeneration += 1L
            return historyBaseIndex + currentIndex
        }

        fun commitPreparedTree(
            tabID: FyreTabID,
            remappedRoot: FyreSubtreeNode,
            builtTree: MutableTree,
            vml: String,
            url: String,
            extractedTitle: String?,
            presentationHint: FyrePresentationHint?,
            historyMode: HistoryMode,
            isVSSActive: Boolean,
            vssCompiledStylesheets: VSSCompiledStylesheetSet,
            emittedFontFaces: MutableSet<FyreFontFaceDescriptor>,
        ): Pair<RenderCommit, FyreNavigationEvent>? {
            if (!canCommit(historyMode)) return null

            tree = builtTree
            treeVersion += 1L
            this.isVSSActive = isVSSActive
            this.vssCompiledStylesheets = vssCompiledStylesheets
            this.vssDocumentURL = url
            this.vssGeneration += 1L
            this.emittedFontFaces = emittedFontFaces
            val seq = allocateSequence()

            val entryIndex: Int
            val entryKey: String
            val navTitle: String?

            when (historyMode) {
                is HistoryMode.Push -> {
                    val key = UUID.randomUUID().toString()
                    val entry = HistoryEntry(url, vml, key, extractedTitle, presentationHint)
                    entryIndex = appendHistoryEntry(entry)
                    entryKey = key
                    navTitle = extractedTitle
                }

                HistoryMode.PushOrHint -> {
                    when {
                        presentationHint == FyrePresentationHint.REPLACE && currentIndex in history.indices -> {
                            val preservedHint = preservedModalHint(history[currentIndex].presentationHint) ?: presentationHint
                            val key = UUID.randomUUID().toString()
                            history[currentIndex] = HistoryEntry(url, vml, key, extractedTitle, preservedHint)
                            pendingIndex = currentIndex
                            historyGeneration += 1L
                            entryIndex = historyBaseIndex + currentIndex
                            entryKey = key
                            navTitle = extractedTitle
                        }

                        presentationHint == FyrePresentationHint.POP_TO_ROOT -> {
                            val key = UUID.randomUUID().toString()
                            history.clear()
                            history.add(HistoryEntry(url, vml, key, extractedTitle, null))
                            historyBaseIndex = 0
                            currentIndex = 0
                            pendingIndex = 0
                            historyGeneration += 1L
                            entryIndex = 0
                            entryKey = key
                            navTitle = extractedTitle
                        }

                        else -> {
                            val key = UUID.randomUUID().toString()
                            val entry = HistoryEntry(url, vml, key, extractedTitle, presentationHint)
                            entryIndex = appendHistoryEntry(entry)
                            entryKey = key
                            navTitle = extractedTitle
                        }
                    }
                }

                is HistoryMode.ReloadCurrent -> {
                    history[currentIndex].vml = vml
                    history[currentIndex].title = extractedTitle
                    pendingIndex = currentIndex
                    historyGeneration += 1L
                    entryIndex = historyBaseIndex + currentIndex
                    entryKey = history[currentIndex].key
                    navTitle = extractedTitle
                }

                is HistoryMode.Traverse -> {
                    currentIndex = historyMode.targetIndex
                    pendingIndex = historyMode.targetIndex
                    historyGeneration += 1L
                    entryIndex = historyBaseIndex + historyMode.targetIndex
                    entryKey = history[historyMode.targetIndex].key
                    navTitle = history[historyMode.targetIndex].title ?: extractedTitle
                }
            }

            val commit = RenderCommit(tabID = tabID, sequence = seq, ops = listOf(RenderOp.ResetDocument(remappedRoot)))
            val navEvent = FyreNavigationEvent(
                tabID = tabID,
                kind = FyreNavigationKind.COMMITTED,
                url = url,
                title = navTitle,
                entryIndex = entryIndex,
                entryKey = entryKey,
                presentationHint = presentationHint,
            )
            return commit to navEvent
        }
    }

    private data class RouteFailureSpec(
        val statusCode: Int?,
        val message: String,
        val isOffline: Boolean,
    )

    private data class RegisteredStylesheet(
        val vss: String,
        val contentType: String,
    )

    private data class StylesheetFailureSpec(
        val statusCode: Int?,
        val message: String,
    )

    private sealed class StylesheetLookup {
        data class Loaded(val sheet: RegisteredStylesheet) : StylesheetLookup()
        data class Failed(val statusCode: Int?, val message: String) : StylesheetLookup()
        data object OfflineMiss : StylesheetLookup()
        data object Unregistered : StylesheetLookup()
    }

    private sealed class RouteResolution {
        data class VML(val vml: String) : RouteResolution()
        data class Failure(val failure: FyreNavigationFailure) : RouteResolution()
        data object NotFound : RouteResolution()
    }

    private val lock = ReentrantLock()
    private var hostDelegate: FyreHostDelegate? = null
    private var customImageFetcher: FyreImageResourceFetcher? = null
    private var customFontFetcher: FyreFontResourceFetcher? = null
    private var started: Boolean = false
    private var shutDown: Boolean = false
    private var nextTabID: FyreTabID = 1L
    private val tabs = HashMap<FyreTabID, TabState>()
    private val staticRoutes = HashMap<String, String>()
    private val dynamicRoutes = HashMap<String, (String, FyreClientProfile, String) -> String>()
    private val staticOfflineCachedRoutes = HashMap<String, String>()
    private val dynamicOfflineCachedRoutes = HashMap<String, (String, FyreClientProfile, String) -> String>()
    private val failingRoutes = HashMap<String, RouteFailureSpec>()
    private val staticStylesheets = HashMap<String, RegisteredStylesheet>()
    private val offlineCachedStylesheets = HashMap<String, RegisteredStylesheet>()
    private val failingStylesheets = HashMap<String, StylesheetFailureSpec>()
    private var simulatedOffline: Boolean = false
    private val reachabilityHistory = mutableListOf<FyreReachabilityState>()
    private val inputHandlers = mutableListOf<(LocalVMLMockHost, FyreTabID, FyreInputEvent) -> Unit>()
    private val dialogResponseHandlers = mutableListOf<(LocalVMLMockHost, Long, FyreDialogResponse) -> Unit>()
    private val clientProfileHandlers = mutableListOf<(LocalVMLMockHost, FyreClientProfile) -> Unit>()
    private val capabilities = HashMap<String, FyreCapabilityProvider>()
    private var activeDialectCapabilities: FyreDialectCapabilities? = null
    private var capabilitiesVersion: Long = 0L
    private var supportsCache: VSSSupportsCache = VSSSupportsCache()
    private var userPreferences: FyreUserPreferences = FyreUserPreferences()
    private var clientProfile: FyreClientProfile = FyreClientProfile.currentSystemDefault()
    private var profileVersion: Long = 0L
    private val dialogResponses = HashMap<Long, FyreDialogResponse>()
    private val memoryPressureHistory = mutableListOf<FyreMemoryPressureLevel>()
    private var storageFlushCount: Int = 0
    private var layoutUpdates: Int = 0
    private val pendingDeliveries = ArrayDeque<DeliveryEvent>()
    private var isDelivering: Boolean = false

    // MARK: - Route, Stylesheet & Handler Registration

    /** Registers static VML content for [pathOrURL] (e.g. `"/home"` or a full URL string). */
    fun registerRoute(pathOrURL: String, vml: String) {
        lock.withLock {
            if (shutDown) return
            staticRoutes[pathOrURL] = vml
            failingRoutes.remove(pathOrURL)
            dynamicRoutes.remove(pathOrURL)
        }
    }

    /** Registers a dynamic VML route generator receiving `(url, profile, acceptHeader)`. */
    fun registerDynamicRoute(
        pathOrURL: String,
        handler: (url: String, profile: FyreClientProfile, acceptHeader: String) -> String,
    ) {
        lock.withLock {
            if (shutDown) return
            staticRoutes.remove(pathOrURL)
            failingRoutes.remove(pathOrURL)
            dynamicRoutes[pathOrURL] = handler
        }
    }

    /** Registers a simple dynamic VML route generator receiving only `url`. */
    fun registerDynamicRoute(pathOrURL: String, handler: (url: String) -> String) {
        registerDynamicRoute(pathOrURL) { url, _, _ -> handler(url) }
    }

    /** Registers static VML content served even while [isSimulatedOffline] is `true`. */
    fun registerOfflineCachedRoute(pathOrURL: String, vml: String) {
        lock.withLock {
            if (shutDown) return
            staticOfflineCachedRoutes[pathOrURL] = vml
            dynamicOfflineCachedRoutes.remove(pathOrURL)
        }
    }

    /** Registers a dynamic VML route served even while [isSimulatedOffline] is `true`. */
    fun registerDynamicOfflineCachedRoute(
        pathOrURL: String,
        handler: (url: String, profile: FyreClientProfile, acceptHeader: String) -> String,
    ) {
        lock.withLock {
            if (shutDown) return
            staticOfflineCachedRoutes.remove(pathOrURL)
            dynamicOfflineCachedRoutes[pathOrURL] = handler
        }
    }

    /** Registers a simple dynamic offline-cached VML route receiving only `url`. */
    fun registerDynamicOfflineCachedRoute(pathOrURL: String, handler: (url: String) -> String) {
        registerDynamicOfflineCachedRoute(pathOrURL) { url, _, _ -> handler(url) }
    }

    /** Registers a deterministic failing route for [pathOrURL]. */
    fun registerFailingRoute(
        pathOrURL: String,
        statusCode: Int? = null,
        message: String,
        isOffline: Boolean = false,
    ) {
        lock.withLock {
            if (shutDown) return
            staticRoutes.remove(pathOrURL)
            dynamicRoutes.remove(pathOrURL)
            failingRoutes[pathOrURL] = RouteFailureSpec(statusCode, message, isOffline)
        }
    }

    /** Registers a static VSS stylesheet for [pathOrURL]. */
    fun registerStylesheet(
        pathOrURL: String,
        vss: String,
        contentType: String = DEFAULT_STYLESHEET_CONTENT_TYPE,
    ) {
        lock.withLock {
            if (shutDown) return
            staticStylesheets[pathOrURL] = RegisteredStylesheet(vss, contentType)
            failingStylesheets.remove(pathOrURL)
        }
    }

    /** Registers an offline-cached VSS stylesheet served even while [isSimulatedOffline] is `true`. */
    fun registerOfflineCachedStylesheet(
        pathOrURL: String,
        vss: String,
        contentType: String = DEFAULT_STYLESHEET_CONTENT_TYPE,
    ) {
        lock.withLock {
            if (shutDown) return
            offlineCachedStylesheets[pathOrURL] = RegisteredStylesheet(vss, contentType)
        }
    }

    /** Registers a deterministic failing VSS stylesheet for [pathOrURL]. */
    fun registerFailingStylesheet(
        pathOrURL: String,
        statusCode: Int? = null,
        message: String,
    ) {
        lock.withLock {
            if (shutDown) return
            staticStylesheets.remove(pathOrURL)
            failingStylesheets[pathOrURL] = StylesheetFailureSpec(statusCode, message)
        }
    }

    /** Unregisters any online, offline-cached, or failing VSS stylesheet for [pathOrURL]. */
    fun unregisterStylesheet(pathOrURL: String) {
        lock.withLock {
            if (shutDown) return
            staticStylesheets.remove(pathOrURL)
            offlineCachedStylesheets.remove(pathOrURL)
            failingStylesheets.remove(pathOrURL)
        }
    }

    /** Toggles simulated network offline mode on this mock host. */
    fun setSimulatedOffline(offline: Boolean) {
        lock.withLock {
            if (shutDown) return
            simulatedOffline = offline
        }
    }

    val isSimulatedOffline: Boolean
        get() = lock.withLock { simulatedOffline }

    val recordedReachabilityStates: List<FyreReachabilityState>
        get() = lock.withLock { reachabilityHistory.toList() }

    /** Registers an interactive input handler notified outside the host lock. */
    fun onInput(handler: (LocalVMLMockHost, FyreTabID, FyreInputEvent) -> Unit) {
        lock.withLock {
            if (shutDown) return
            inputHandlers.add(handler)
        }
    }

    /** Registers a dialog response handler notified outside the host lock. */
    fun onDialogResponse(handler: (LocalVMLMockHost, Long, FyreDialogResponse) -> Unit) {
        lock.withLock {
            if (shutDown) return
            dialogResponseHandlers.add(handler)
        }
    }

    /** Registers a client profile change handler notified outside the host lock. */
    fun onClientProfileChanged(handler: (LocalVMLMockHost, FyreClientProfile) -> Unit) {
        lock.withLock {
            if (shutDown) return
            clientProfileHandlers.add(handler)
        }
    }

    // MARK: - Live Mutations & Direct VML Loading

    /** Emits a [RenderCommit] containing [ops] for [tabID] and recomputes VSS styles if active. */
    fun emitOps(tabID: FyreTabID, ops: List<RenderOp>): RenderCommit {
        val nodeIDScan = scanNodeIDs(ops)
        val shouldCheckVSS = opsRequireVSSRecompute(ops)
        val preScannedSubtreeTouchesStylesheet = shouldCheckVSS && opsSubtreesContainStylesheetElement(ops)
        val preScannedIntroducesInlineVSS = shouldCheckVSS && opsIntroduceInlineVSS(ops)

        var commit = RenderCommit(tabID = tabID, sequence = 0L, ops = emptyList())
        var shouldDrain = false
        var shouldRecomputeVSS = false
        var needsRecompile = false

        lock.withLock {
            val tab = tabs[tabID]
            if (!shutDown && tab != null) {
                val preTouched = shouldCheckVSS && (
                    preScannedSubtreeTouchesStylesheet || opsMutateExistingStylesheetNode(ops, tab.tree)
                    )
                commit = tab.applyEmitOps(tabID, ops, nodeIDScan)
                val postTouched = shouldCheckVSS && !preTouched && opsMutateExistingStylesheetNode(ops, tab.tree)
                val touchedStyleOrLink = preTouched || postTouched
                if (preScannedIntroducesInlineVSS && !tab.isVSSActive) {
                    tab.isVSSActive = true
                }
                shouldRecomputeVSS = shouldCheckVSS && (tab.isVSSActive || touchedStyleOrLink)
                needsRecompile = touchedStyleOrLink
                shouldDrain = enqueueDeliveryLocked(DeliveryEvent.Commit(commit))
            }
        }

        if (shouldDrain) drainDeliveriesLoop()
        if (shouldRecomputeVSS) recomputeStylesIfNeeded(tabID, forceRecompile = needsRecompile)
        return commit
    }

    /** Parses [vml], records history, resolves VSS, and emits commit + navigation events. */
    fun loadVML(
        vml: String,
        tabID: FyreTabID,
        url: String? = null,
        presentationHint: FyrePresentationHint? = null,
    ): RenderCommit? {
        val targetURL = url ?: FALLBACK_URL
        val (isOpen, isOffline) = lock.withLock {
            if (shutDown || tabID !in tabs) false to false else true to simulatedOffline
        }
        if (!isOpen) return null

        if (isOffline) {
            val cachedVML = resolveOfflineCachedRoute(targetURL, tabID)
            if (cachedVML != null) {
                return commitVML(cachedVML, tabID, targetURL, presentationHint, HistoryMode.PushOrHint)
            }
            val failure = FyreNavigationFailure(
                url = targetURL,
                message = OFFLINE_ERROR_MESSAGE,
                statusCode = null,
                isOffline = true,
            )
            val shouldDrain = lock.withLock {
                if (shutDown || tabID !in tabs) {
                    false
                } else {
                    enqueueDeliveryLocked(DeliveryEvent.NavigationFailure(tabID, failure))
                }
            }
            if (shouldDrain) drainDeliveriesLoop()
            return null
        }

        return commitVML(vml, tabID, targetURL, presentationHint, HistoryMode.PushOrHint)
    }

    fun emitDialog(request: FyreDialogRequest) {
        val shouldDrain = lock.withLock {
            if (shutDown || request.tabID !in tabs) false else enqueueDeliveryLocked(DeliveryEvent.Dialog(request))
        }
        if (shouldDrain) drainDeliveriesLoop()
    }

    fun emitConsole(level: FyreConsoleLevel, message: String) {
        val shouldDrain = lock.withLock {
            if (shutDown) false else enqueueDeliveryLocked(DeliveryEvent.Console(level, message))
        }
        if (shouldDrain) drainDeliveriesLoop()
    }

    fun emitFontFace(payload: FyreFontFacePayload) {
        val shouldDrain = lock.withLock {
            if (shutDown) false else enqueueDeliveryLocked(DeliveryEvent.FontFace(payload))
        }
        if (shouldDrain) drainDeliveriesLoop()
    }

    fun simulateConnectionState(tabID: FyreTabID, state: FyreConnectionState) {
        val shouldDrain = lock.withLock {
            if (shutDown || tabID !in tabs) false else enqueueDeliveryLocked(DeliveryEvent.ConnectionState(tabID, state))
        }
        if (shouldDrain) drainDeliveriesLoop()
    }

    fun emitNavigationFailure(tabID: FyreTabID, failure: FyreNavigationFailure) {
        val shouldDrain = lock.withLock {
            if (shutDown || tabID !in tabs) false else enqueueDeliveryLocked(DeliveryEvent.NavigationFailure(tabID, failure))
        }
        if (shouldDrain) drainDeliveriesLoop()
    }

    /** Reserves [count] unique positive [FyreNodeID]s from [tabID]'s monotonic cursor. */
    fun allocateNodeIDs(count: Long = 1L, tabID: FyreTabID): FyreNodeID? {
        if (count <= 0L) return null
        return lock.withLock {
            val tab = tabs[tabID]
            if (shutDown || tab == null) {
                null
            } else {
                val (base, next) = reserveNodeIDRange(tab.nextNodeID, count)
                tab.nextNodeID = next
                base
            }
        }
    }

    /** Reserves a single unique positive [FyreNodeID] from [tabID]'s monotonic cursor. */
    fun allocateNodeID(tabID: FyreTabID): FyreNodeID? = allocateNodeIDs(count = 1L, tabID = tabID)

    // MARK: - FyreEngineHost

    override var delegate: FyreHostDelegate?
        get() = lock.withLock { hostDelegate }
        set(value) {
            lock.withLock { hostDelegate = value }
        }

    override var imageResourceFetcher: FyreImageResourceFetcher?
        get() = lock.withLock { customImageFetcher }
        set(value) {
            lock.withLock { customImageFetcher = value }
        }

    override var fontResourceFetcher: FyreFontResourceFetcher?
        get() = lock.withLock { customFontFetcher }
        set(value) {
            lock.withLock { customFontFetcher = value }
        }

    val isStarted: Boolean get() = lock.withLock { started }
    val isShutdown: Boolean get() = lock.withLock { shutDown }
    val memoryPressureEvents: List<FyreMemoryPressureLevel> get() = lock.withLock { memoryPressureHistory.toList() }
    val flushStorageCount: Int get() = lock.withLock { storageFlushCount }
    val layoutUpdateCount: Int get() = lock.withLock { layoutUpdates }
    val registeredCapabilities: Map<String, FyreCapabilityProvider> get() = lock.withLock { capabilities.toMap() }
    val dialectCapabilities: FyreDialectCapabilities? get() = lock.withLock { activeDialectCapabilities }

    override suspend fun start() {
        lock.withLock {
            started = true
            shutDown = false
        }
    }

    override suspend fun shutdown() {
        lock.withLock {
            started = false
            shutDown = true
            tabs.clear()
            inputHandlers.clear()
            dialogResponseHandlers.clear()
            clientProfileHandlers.clear()
            capabilities.clear()
            activeDialectCapabilities = null
            supportsCache = VSSSupportsCache()
            dialogResponses.clear()
            pendingDeliveries.clear()
        }
    }

    override suspend fun createTab(initialURL: String?, geometry: GeometrySnapshot): FyreTabID {
        val tabID = lock.withLock {
            if (shutDown) throw LocalVMLHostException.HostShutDown()
            var candidate = if (nextTabID <= 0L) 1L else nextTabID
            while (candidate in tabs) {
                candidate = if (candidate == Long.MAX_VALUE) 1L else candidate + 1L
            }
            nextTabID = if (candidate == Long.MAX_VALUE) 1L else candidate + 1L
            tabs[candidate] = TabState(geometry)
            candidate
        }
        if (initialURL != null) {
            navigate(tabID, initialURL)
        }
        return tabID
    }

    override suspend fun closeTab(tabID: FyreTabID) {
        lock.withLock {
            tabs.remove(tabID)
            if (pendingDeliveries.isNotEmpty()) {
                val kept = ArrayDeque<DeliveryEvent>(pendingDeliveries.size)
                while (pendingDeliveries.isNotEmpty()) {
                    val item = pendingDeliveries.removeFirst()
                    if (item.tabID != tabID) kept.addLast(item)
                }
                pendingDeliveries.addAll(kept)
            }
        }
    }

    override suspend fun navigate(tabID: FyreTabID, url: String) {
        val expectedGeneration = lock.withLock {
            val tab = tabs[tabID]
            if (shutDown || tab == null) null else tab.historyGeneration
        } ?: return

        when (val resolution = resolveRoute(url, tabID)) {
            is RouteResolution.VML -> {
                commitVML(resolution.vml, tabID, url, null, HistoryMode.Push(expectedGeneration))
            }

            is RouteResolution.Failure -> {
                val shouldDrain = lock.withLock {
                    val tab = tabs[tabID]
                    if (shutDown || tab == null || tab.historyGeneration != expectedGeneration) {
                        false
                    } else {
                        enqueueDeliveryLocked(DeliveryEvent.NavigationFailure(tabID, resolution.failure))
                    }
                }
                if (shouldDrain) drainDeliveriesLoop()
            }

            RouteResolution.NotFound -> {
                val failure = FyreNavigationFailure(
                    url = url,
                    message = "No VML route registered for $url",
                    statusCode = null,
                    isOffline = false,
                )
                val shouldDrain = lock.withLock {
                    val tab = tabs[tabID]
                    if (shutDown || tab == null || tab.historyGeneration != expectedGeneration) {
                        false
                    } else {
                        enqueueDeliveryLocked(DeliveryEvent.NavigationFailure(tabID, failure))
                    }
                }
                if (shouldDrain) drainDeliveriesLoop()
            }
        }
    }

    override suspend fun reload(tabID: FyreTabID) {
        val target = lock.withLock {
            val tab = tabs[tabID]
            if (shutDown || tab == null || tab.currentIndex !in tab.history.indices || tab.pendingIndex != tab.currentIndex) {
                null
            } else {
                tab.history[tab.currentIndex] to tab.historyGeneration
            }
        } ?: return

        val (entry, expectedGen) = target
        val reloadMode = HistoryMode.ReloadCurrent(expectedGen, entry.key)
        when (val resolution = resolveRoute(entry.url, tabID)) {
            is RouteResolution.VML -> {
                commitVML(resolution.vml, tabID, entry.url, preservedModalHint(entry.presentationHint), reloadMode)
            }

            is RouteResolution.Failure -> {
                val shouldDrain = lock.withLock {
                    val tab = tabs[tabID]
                    if (shutDown || tab == null || !tab.canCommit(reloadMode)) {
                        false
                    } else {
                        enqueueDeliveryLocked(DeliveryEvent.NavigationFailure(tabID, resolution.failure))
                    }
                }
                if (shouldDrain) drainDeliveriesLoop()
            }

            RouteResolution.NotFound -> {
                commitVML(entry.vml, tabID, entry.url, preservedModalHint(entry.presentationHint), reloadMode)
            }
        }
    }

    override suspend fun goBack(tabID: FyreTabID) {
        traverseHistory(tabID, delta = -1)
    }

    override suspend fun goForward(tabID: FyreTabID) {
        traverseHistory(tabID, delta = 1)
    }

    override suspend fun goHistory(tabID: FyreTabID, delta: Int) {
        traverseHistory(tabID, delta = delta)
    }

    override suspend fun requestResync(tabID: FyreTabID) {
        for (attempt in 0 until 3) {
            val snap = lock.withLock {
                val tab = tabs[tabID]
                if (shutDown || tab == null) null else tab.tree.snapshot() to tab.treeVersion
            } ?: return
            val root = snap.first.materialize() ?: return

            var committed = false
            var shouldDrain = false
            var unavailable = false
            lock.withLock {
                val tab = tabs[tabID]
                if (shutDown || tab == null) {
                    unavailable = true
                } else if (tab.treeVersion == snap.second) {
                    val seq = tab.allocateSequence()
                    val commit = RenderCommit(tabID = tabID, sequence = seq, ops = listOf(RenderOp.ResetDocument(root)))
                    shouldDrain = enqueueDeliveryLocked(DeliveryEvent.Commit(commit))
                    committed = true
                }
            }
            if (committed) {
                if (shouldDrain) drainDeliveriesLoop()
                return
            }
            if (unavailable) return
        }

        // Contended fallback.
        val shouldDrain = lock.withLock {
            val tab = tabs[tabID]
            val commit = if (!shutDown && tab != null) tab.makeResyncCommit(tabID) else null
            if (commit != null) enqueueDeliveryLocked(DeliveryEvent.Commit(commit)) else false
        }
        if (shouldDrain) drainDeliveriesLoop()
    }

    override suspend fun dispatchInput(tabID: FyreTabID, event: FyreInputEvent) {
        val isOpen = lock.withLock { !shutDown && tabID in tabs }
        if (!isOpen) return

        when (event) {
            is FyreInputEvent.EditControl -> {
                emitOps(tabID, listOf(RenderOp.SetControlState(event.nodeID, event.state)))
            }

            is FyreInputEvent.AttributeMutation -> {
                val op = if (event.value != null) {
                    RenderOp.SetAttribute(event.nodeID, event.name, event.value)
                } else {
                    RenderOp.RemoveAttribute(event.nodeID, event.name)
                }
                emitOps(tabID, listOf(op))
            }

            is FyreInputEvent.Hover -> {
                val shouldRecompute = lock.withLock {
                    val tab = tabs[tabID]
                    if (shutDown || tab == null) {
                        false
                    } else if (tab.tree.setHoverState(event.nodeID, event.isHovering)) {
                        tab.treeVersion += 1L
                        tab.isVSSActive
                    } else {
                        false
                    }
                }
                if (shouldRecompute) recomputeStylesIfNeeded(tabID, forceRecompile = false)
            }

            is FyreInputEvent.Focus -> {
                val shouldRecompute = lock.withLock {
                    val tab = tabs[tabID]
                    if (shutDown || tab == null) {
                        false
                    } else if (tab.tree.setFocusTarget(event.nodeID)) {
                        tab.treeVersion += 1L
                        tab.isVSSActive
                    } else {
                        false
                    }
                }
                if (shouldRecompute) recomputeStylesIfNeeded(tabID, forceRecompile = false)
            }

            is FyreInputEvent.Activate,
            is FyreInputEvent.Key,
            is FyreInputEvent.IME,
            is FyreInputEvent.CustomEvent,
            -> Unit
        }

        val handlers = lock.withLock {
            if (shutDown || tabID !in tabs) emptyList() else inputHandlers.toList()
        }
        for (handler in handlers) {
            val isAlive = lock.withLock { !shutDown && tabID in tabs }
            if (!isAlive) break
            handler(this, tabID, event)
        }
    }

    override suspend fun respondToDialog(requestID: Long, response: FyreDialogResponse) {
        val handlers = lock.withLock {
            if (shutDown) return
            dialogResponses[requestID] = response
            dialogResponseHandlers.toList()
        }
        for (handler in handlers) {
            if (lock.withLock { shutDown }) break
            handler(this, requestID, response)
        }
    }

    override suspend fun notifyLayoutUpdated(tabID: FyreTabID) {
        lock.withLock {
            if (!shutDown && tabID in tabs) layoutUpdates += 1
        }
    }

    override suspend fun setVisibility(tabID: FyreTabID, visible: Boolean) {
        lock.withLock {
            if (!shutDown) tabs[tabID]?.isVisible = visible
        }
    }

    override suspend fun setViewport(tabID: FyreTabID, metrics: FyreViewportMetrics) {
        val shouldRecompute = lock.withLock {
            val tab = tabs[tabID]
            if (shutDown || tab == null) {
                false
            } else {
                val changed = !tab.hasExplicitViewport || tab.viewport != metrics
                tab.viewport = metrics
                tab.hasExplicitViewport = true
                changed && tab.isVSSActive
            }
        }
        if (shouldRecompute) recomputeStylesIfNeeded(tabID, forceRecompile = false)
    }

    override suspend fun setCSSEnv(tabID: FyreTabID, env: FyreCSSEnv) {
        lock.withLock {
            if (!shutDown) tabs[tabID]?.cssEnv = env
        }
    }

    override suspend fun setPreferences(preferences: FyreUserPreferences) {
        lock.withLock {
            if (!shutDown) userPreferences = preferences
        }
    }

    override suspend fun setClientProfile(profile: FyreClientProfile) {
        val (handlers, activeVSSTabIDs) = lock.withLock {
            if (shutDown || clientProfile == profile) {
                emptyList<(LocalVMLMockHost, FyreClientProfile) -> Unit>() to emptyList<FyreTabID>()
            } else {
                clientProfile = profile
                profileVersion += 1L
                val tabIDs = tabs.entries.filter { it.value.isVSSActive }.map { it.key }.sorted()
                clientProfileHandlers.toList() to tabIDs
            }
        }
        for (tabID in activeVSSTabIDs) {
            recomputeStylesIfNeeded(tabID, forceRecompile = false)
        }
        for (handler in handlers) {
            if (lock.withLock { shutDown }) break
            handler(this, profile)
        }
    }

    override suspend fun setDialectCapabilities(capabilities: FyreDialectCapabilities) {
        val (tabIDs, dialectChanged) = lock.withLock {
            if (shutDown) return
            val oldDialect = activeDialectCapabilities?.dialect?.lowercase() ?: DEFAULT_DIALECT
            val newDialect = capabilities.dialect.lowercase()
            val changed = oldDialect != newDialect
            activeDialectCapabilities = capabilities
            capabilitiesVersion += 1L
            supportsCache = VSSSupportsCache()
            val targetTabs = tabs.entries
                .filter { it.value.isVSSActive || changed }
                .map { it.key }
                .sorted()
            targetTabs to changed
        }
        for (tabID in tabIDs) {
            recomputeStylesIfNeeded(tabID, forceRecompile = dialectChanged)
        }
    }

    override suspend fun setNetworkReachability(reachability: FyreReachabilityState) {
        lock.withLock {
            if (!shutDown) reachabilityHistory.add(reachability)
        }
    }

    override suspend fun notifyMemoryPressure(level: FyreMemoryPressureLevel) {
        lock.withLock {
            if (!shutDown) memoryPressureHistory.add(level)
        }
    }

    override suspend fun flushStorage() {
        lock.withLock {
            if (!shutDown) storageFlushCount += 1
        }
    }

    override suspend fun registerCapability(provider: FyreCapabilityProvider) {
        lock.withLock {
            if (!shutDown) capabilities[provider.capabilityID] = provider
        }
    }

    override suspend fun unregisterCapability(id: String) {
        lock.withLock {
            if (!shutDown) capabilities.remove(id)
        }
    }

    // MARK: - Inspection Helpers

    fun geometrySnapshot(tabID: FyreTabID): GeometrySnapshot? = lock.withLock { tabs[tabID]?.geometry }

    /** Materializes an immutable snapshot of [tabID]'s current document tree outside the lock. */
    fun nodeSnapshot(tabID: FyreTabID): FyreSubtreeNode? {
        val snap = lock.withLock { tabs[tabID]?.tree?.snapshot() } ?: return null
        return snap.materialize()
    }

    /** Alias for [nodeSnapshot] matching Swift's `currentRoot(for:)`. */
    fun currentRoot(tabID: FyreTabID): FyreSubtreeNode? = nodeSnapshot(tabID)

    fun currentURL(tabID: FyreTabID): String? = lock.withLock {
        val tab = tabs[tabID] ?: return@withLock null
        if (tab.currentIndex in tab.history.indices) tab.history[tab.currentIndex].url else null
    }

    fun canGoBack(tabID: FyreTabID): Boolean = lock.withLock {
        val tab = tabs[tabID] ?: return@withLock false
        tab.currentIndex > 0
    }

    fun canGoForward(tabID: FyreTabID): Boolean = lock.withLock {
        val tab = tabs[tabID] ?: return@withLock false
        tab.currentIndex >= 0 && tab.currentIndex + 1 < tab.history.size
    }

    fun dialogResponse(requestID: Long): FyreDialogResponse? = lock.withLock { dialogResponses[requestID] }

    val currentClientProfile: FyreClientProfile get() = lock.withLock { clientProfile }

    val currentPreferences: FyreUserPreferences get() = lock.withLock { userPreferences }

    fun lastRequestAcceptHeader(tabID: FyreTabID): String? = lock.withLock { tabs[tabID]?.lastRequestAcceptHeader }

    // MARK: - Internal Routing & History

    private fun candidateRouteKeys(urlString: String): List<String> {
        val keys = LinkedHashSet<String>(4)
        keys.add(urlString)
        val uri = runCatching { URI(urlString) }.getOrNull()
        val rawPath = uri?.path?.takeIf { it.isNotEmpty() }
            ?: if (uri?.scheme != null && uri.rawAuthority != null) "/" else null
        if (rawPath != null) {
            keys.add(rawPath)
            if (rawPath.length > 1 && rawPath.endsWith("/")) {
                keys.add(rawPath.dropLast(1))
            }
        }
        return keys.toList()
    }

    private fun resolveOfflineCachedRoute(url: String, tabID: FyreTabID? = null): String? {
        val candidateKeys = candidateRouteKeys(url)
        var dynamicHandler: ((String, FyreClientProfile, String) -> String)? = null
        var staticVML: String? = null
        val profile: FyreClientProfile

        lock.withLock {
            profile = clientProfile
            if (!shutDown) {
                for (key in candidateKeys) {
                    val dh = dynamicOfflineCachedRoutes[key]
                    if (dh != null) {
                        dynamicHandler = dh
                        break
                    }
                    val sv = staticOfflineCachedRoutes[key]
                    if (sv != null) {
                        staticVML = sv
                        break
                    }
                }
            }
        }

        val acceptHeader = profile.acceptHeaderValue
        if (tabID != null) {
            lock.withLock {
                if (!shutDown) tabs[tabID]?.lastRequestAcceptHeader = acceptHeader
            }
        }

        val handler = dynamicHandler
        if (handler != null) {
            return handler(url, profile, acceptHeader)
        }
        return staticVML
    }

    private fun resolveRoute(url: String, tabID: FyreTabID? = null): RouteResolution {
        val candidateKeys = candidateRouteKeys(url)
        var dynamicHandler: ((String, FyreClientProfile, String) -> String)? = null
        var staticVML: String? = null
        var failureSpec: RouteFailureSpec? = null
        var isOffline = false
        val profile: FyreClientProfile

        lock.withLock {
            profile = clientProfile
            if (!shutDown) {
                isOffline = simulatedOffline
                if (isOffline) {
                    for (key in candidateKeys) {
                        val dh = dynamicOfflineCachedRoutes[key]
                        if (dh != null) {
                            dynamicHandler = dh
                            break
                        }
                        val sv = staticOfflineCachedRoutes[key]
                        if (sv != null) {
                            staticVML = sv
                            break
                        }
                    }
                } else {
                    for (key in candidateKeys) {
                        val fail = failingRoutes[key]
                        if (fail != null) {
                            failureSpec = fail
                            break
                        }
                        val dh = dynamicRoutes[key]
                        if (dh != null) {
                            dynamicHandler = dh
                            break
                        }
                        val sv = staticRoutes[key]
                        if (sv != null) {
                            staticVML = sv
                            break
                        }
                    }
                    if (failureSpec == null && dynamicHandler == null && staticVML == null) {
                        for (key in candidateKeys) {
                            val dh = dynamicOfflineCachedRoutes[key]
                            if (dh != null) {
                                dynamicHandler = dh
                                break
                            }
                            val sv = staticOfflineCachedRoutes[key]
                            if (sv != null) {
                                staticVML = sv
                                break
                            }
                        }
                    }
                }
            }
        }

        val acceptHeader = profile.acceptHeaderValue
        if (tabID != null) {
            lock.withLock {
                if (!shutDown) tabs[tabID]?.lastRequestAcceptHeader = acceptHeader
            }
        }

        val fail = failureSpec
        if (fail != null) {
            return RouteResolution.Failure(
                FyreNavigationFailure(
                    url = url,
                    message = fail.message,
                    statusCode = fail.statusCode,
                    isOffline = fail.isOffline,
                ),
            )
        }
        val handler = dynamicHandler
        if (handler != null) {
            return RouteResolution.VML(handler(url, profile, acceptHeader))
        }
        val vml = staticVML
        if (vml != null) {
            return RouteResolution.VML(vml)
        }
        if (isOffline) {
            return RouteResolution.Failure(
                FyreNavigationFailure(
                    url = url,
                    message = OFFLINE_ERROR_MESSAGE,
                    statusCode = null,
                    isOffline = true,
                ),
            )
        }
        return RouteResolution.NotFound
    }

    private fun traverseHistory(tabID: FyreTabID, delta: Int) {
        if (delta == 0) return
        val target = lock.withLock {
            if (shutDown) null else tabs[tabID]?.reserveTraversal(delta)
        } ?: return

        val (targetIdx, entry, expectedGen) = target
        commitVML(
            vml = entry.vml,
            tabID = tabID,
            url = entry.url,
            presentationHint = preservedModalHint(entry.presentationHint),
            historyMode = HistoryMode.Traverse(targetIdx, expectedGen, entry.key),
        )
    }

    private data class VSSCommitSnapshot(
        val baseID: FyreNodeID,
        val profile: FyreClientProfile,
        val profileVersion: Long,
        val viewport: FyreViewportMetrics?,
        val capabilities: FyreDialectCapabilities?,
        val capabilitiesVersion: Long,
        val supportsCache: VSSSupportsCache,
    )

    private fun commitVML(
        vml: String,
        tabID: FyreTabID,
        url: String,
        presentationHint: FyrePresentationHint?,
        historyMode: HistoryMode,
    ): RenderCommit? {
        if (historyMode is HistoryMode.Push || historyMode is HistoryMode.PushOrHint) {
            val canProceed = lock.withLock {
                val tab = tabs[tabID]
                !shutDown && tab != null && tab.canCommit(historyMode)
            }
            if (!canProceed) return null
        }

        // Parse VML completely outside the lock starting at 1L.
        val parsedResult = try {
            LocalVMLParser.parse(vml, startingNodeID = 1L)
        } catch (e: Exception) {
            val description = e.message ?: e::class.simpleName ?: "VML parse error"
            val shouldDrain = lock.withLock {
                val tab = tabs[tabID]
                if (shutDown || tab == null) return@withLock false
                when (historyMode) {
                    HistoryMode.PushOrHint -> Unit
                    is HistoryMode.Push, is HistoryMode.ReloadCurrent -> {
                        if (!tab.canCommit(historyMode)) return@withLock false
                    }

                    is HistoryMode.Traverse -> {
                        if (!tab.rollbackPendingTraversal(historyMode.expectedGeneration)) return@withLock false
                    }
                }
                val d1 = enqueueDeliveryLocked(DeliveryEvent.Console(FyreConsoleLevel.ERROR, description))
                val d2 = enqueueDeliveryLocked(
                    DeliveryEvent.NavigationFailure(
                        tabID,
                        FyreNavigationFailure(url = url, message = description, statusCode = null, isOffline = false),
                    ),
                )
                d1 || d2
            }
            if (shouldDrain) drainDeliveriesLoop()
            return null
        }

        val extractedTitle = extractTitle(parsedResult.root)

        val vssSnapshot = lock.withLock {
            val tab = tabs[tabID]
            if (shutDown || tab == null || !tab.canCommit(historyMode)) {
                null
            } else {
                val (baseID, nextID) = reserveNodeIDRange(tab.nextNodeID, parsedResult.nodeCount)
                tab.nextNodeID = nextID
                VSSCommitSnapshot(
                    baseID = baseID,
                    profile = clientProfile,
                    profileVersion = profileVersion,
                    viewport = tab.effectiveViewport,
                    capabilities = activeDialectCapabilities,
                    capabilitiesVersion = capabilitiesVersion,
                    supportsCache = supportsCache,
                )
            }
        } ?: return null

        // Remap parsed IDs (1..nodeCount) into (baseID..baseID+nodeCount-1) outside the lock.
        val remappedUnstyledRoot = remapNodeIDs(parsedResult.root, offset = vssSnapshot.baseID - 1L)
        val vssPrepared = prepareVSSForDocument(
            root = remappedUnstyledRoot,
            documentURL = url,
            profile = vssSnapshot.profile,
            viewport = vssSnapshot.viewport,
            capabilities = vssSnapshot.capabilities,
            supportsCache = vssSnapshot.supportsCache,
        )
        val remappedRoot = vssPrepared.styledRoot

        val builtTree = MutableTree()
        if (!builtTree.reset(remappedRoot)) return null

        val emittedFontFaceSet = vssPrepared.activeFontFaces.mapTo(HashSet()) { it.descriptor }

        var committed: RenderCommit? = null
        var shouldDrain = false
        var needsPostCommitRecompute = false

        lock.withLock {
            val tab = tabs[tabID]
            if (!shutDown && tab != null) {
                val pair = tab.commitPreparedTree(
                    tabID = tabID,
                    remappedRoot = remappedRoot,
                    builtTree = builtTree,
                    vml = vml,
                    url = url,
                    extractedTitle = extractedTitle,
                    presentationHint = presentationHint,
                    historyMode = historyMode,
                    isVSSActive = vssPrepared.isVSSActive,
                    vssCompiledStylesheets = vssPrepared.compiled,
                    emittedFontFaces = emittedFontFaceSet,
                )
                if (pair != null) {
                    val (commit, navEvent) = pair
                    committed = commit
                    for (diag in vssPrepared.diagnostics) {
                        val level = if (diag.severity == VSSDiagnostic.Severity.WARNING) {
                            FyreConsoleLevel.WARNING
                        } else {
                            FyreConsoleLevel.INFO
                        }
                        if (enqueueDeliveryLocked(DeliveryEvent.Console(level, diag.message))) {
                            shouldDrain = true
                        }
                    }
                    for (fontFace in vssPrepared.activeFontFaces) {
                        if (enqueueDeliveryLocked(DeliveryEvent.FontFace(fontFace))) {
                            shouldDrain = true
                        }
                    }
                    if (enqueueDeliveryLocked(DeliveryEvent.Commit(commit))) shouldDrain = true
                    if (enqueueDeliveryLocked(DeliveryEvent.Navigation(navEvent))) shouldDrain = true

                    needsPostCommitRecompute = vssPrepared.isVSSActive && (
                        profileVersion != vssSnapshot.profileVersion ||
                            capabilitiesVersion != vssSnapshot.capabilitiesVersion ||
                            tab.effectiveViewport != vssSnapshot.viewport
                        )
                }
            }
        }

        if (shouldDrain) drainDeliveriesLoop()
        if (needsPostCommitRecompute) recomputeStylesIfNeeded(tabID, forceRecompile = false)
        return committed
    }

    // MARK: - VSS 1.0 Document Resolution & Incremental Reactivity

    private data class PreparedDocumentVSS(
        val isVSSActive: Boolean,
        val styledRoot: FyreSubtreeNode,
        val compiled: VSSCompiledStylesheetSet,
        val activeFontFaces: List<FyreFontFacePayload>,
        val diagnostics: List<VSSDiagnostic>,
    )

    private fun lookupStylesheet(url: String, rawHref: String?): StylesheetLookup {
        val keys = ArrayList(candidateRouteKeys(url))
        if (!rawHref.isNullOrEmpty() && rawHref !in keys) {
            keys.add(rawHref)
        }
        return lock.withLock {
            if (shutDown) return@withLock StylesheetLookup.Unregistered
            if (simulatedOffline) {
                for (key in keys) {
                    offlineCachedStylesheets[key]?.let { return@withLock StylesheetLookup.Loaded(it) }
                }
                return@withLock StylesheetLookup.OfflineMiss
            }
            for (key in keys) {
                failingStylesheets[key]?.let { return@withLock StylesheetLookup.Failed(it.statusCode, it.message) }
                staticStylesheets[key]?.let { return@withLock StylesheetLookup.Loaded(it) }
            }
            for (key in keys) {
                offlineCachedStylesheets[key]?.let { return@withLock StylesheetLookup.Loaded(it) }
            }
            StylesheetLookup.Unregistered
        }
    }

    private fun makeImportLoader(): (String) -> VSSImportLoadResult = { importURL ->
        when (val lookup = lookupStylesheet(importURL, rawHref = null)) {
            is StylesheetLookup.Loaded -> VSSImportLoadResult.Loaded(lookup.sheet.vss, lookup.sheet.contentType)
            is StylesheetLookup.Failed -> {
                val statusDesc = lookup.statusCode?.let { "HTTP $it: " } ?: ""
                VSSImportLoadResult.Failed("$statusDesc${lookup.message}")
            }

            StylesheetLookup.OfflineMiss -> VSSImportLoadResult.Failed(OFFLINE_ERROR_MESSAGE)
            StylesheetLookup.Unregistered -> VSSImportLoadResult.NotFound
        }
    }

    private fun prepareVSSForDocument(
        root: FyreSubtreeNode,
        documentURL: String,
        profile: FyreClientProfile,
        viewport: FyreViewportMetrics?,
        capabilities: FyreDialectCapabilities?,
        supportsCache: VSSSupportsCache,
    ): PreparedDocumentVSS {
        val activeDialect = capabilities?.dialect?.lowercase() ?: DEFAULT_DIALECT
        val extraction = extractStylesheetSources(root, documentURL, activeDialect)

        val isVSSActive = extraction.loadedAnyStylesheet || extraction.hasInlineVSSFeature
        if (!isVSSActive) {
            return PreparedDocumentVSS(
                isVSSActive = false,
                styledRoot = root,
                compiled = VSSCompiledStylesheetSet.EMPTY,
                activeFontFaces = emptyList(),
                diagnostics = extraction.diagnostics,
            )
        }

        val compiled = LocalVSSEngine.compile(
            sources = extraction.sources,
            activeDialect = activeDialect,
            importLoader = makeImportLoader(),
        )

        val resolution = LocalVSSEngine.resolve(
            root = root,
            compiled = compiled,
            profile = profile,
            viewport = viewport,
            capabilities = capabilities,
            supportsCache = supportsCache,
        )

        val styledRoot = LocalVSSEngine.attachResolvedStyles(root, resolution.statementsByNodeID)
        val allDiagnostics = buildList {
            addAll(extraction.diagnostics)
            addAll(compiled.diagnostics)
            addAll(resolution.diagnostics)
        }

        return PreparedDocumentVSS(
            isVSSActive = true,
            styledRoot = styledRoot,
            compiled = compiled,
            activeFontFaces = resolution.activeFontFaces,
            diagnostics = allDiagnostics,
        )
    }

    private class StylesheetExtraction {
        val sources = mutableListOf<VSSStylesheetSource>()
        var loadedAnyStylesheet: Boolean = false
        var hasInlineVSSFeature: Boolean = false
        val diagnostics = mutableListOf<VSSDiagnostic>()
    }

    private fun extractStylesheetSources(
        root: FyreSubtreeNode,
        documentURL: String,
        activeDialect: String,
    ): StylesheetExtraction {
        val result = StylesheetExtraction()
        val baseURLForRelative = if (documentURL.startsWith("about:", ignoreCase = true)) null else documentURL

        val stack = ArrayDeque<Pair<FyreSubtreeNode, Boolean>>()
        stack.addLast(root to false)

        while (stack.isNotEmpty()) {
            val (node, inHead) = stack.removeLast()
            if (node.kind == FyreNodeKind.TEMPLATE) continue

            val lowerTag = if (node.kind == FyreNodeKind.ELEMENT) node.tagName.lowercase() else ""
            val nextInHead = inHead || lowerTag == "head"

            if (node.kind == FyreNodeKind.ELEMENT) {
                if (lowerTag == "link") {
                    val relTokens = (node.attributes["rel"] ?: "").lowercase().split(Regex("\\s+"))
                    val rawHref = node.attributes["href"]?.trim()
                    if ("stylesheet" in relTokens && "alternate" !in relTokens && !rawHref.isNullOrEmpty()) {
                        val typeAttr = node.attributes["type"]
                        if (LocalVSSEngine.isContentTypeCompatible(typeAttr, activeDialect = activeDialect)) {
                            val resolvedURL = LocalVSSParser.resolveAndSanitizeURL(
                                rawHref,
                                baseURL = baseURLForRelative,
                                allowDataScheme = false,
                            )
                            if (resolvedURL != null) {
                                when (val lookup = lookupStylesheet(resolvedURL, rawHref)) {
                                    is StylesheetLookup.Loaded -> {
                                        val sheet = lookup.sheet
                                        if (LocalVSSEngine.isContentTypeCompatible(sheet.contentType, activeDialect = activeDialect)) {
                                            result.sources.add(
                                                VSSStylesheetSource(
                                                    vss = sheet.vss,
                                                    url = resolvedURL,
                                                    contentType = sheet.contentType,
                                                ),
                                            )
                                            result.loadedAnyStylesheet = true
                                        } else {
                                            result.diagnostics.add(
                                                VSSDiagnostic(
                                                    severity = VSSDiagnostic.Severity.INFO,
                                                    message = "Skipped VSS stylesheet '$rawHref' with foreign dialect Content-Type '${sheet.contentType}'.",
                                                ),
                                            )
                                        }
                                    }

                                    is StylesheetLookup.Failed -> {
                                        val statusDesc = lookup.statusCode?.let { " (HTTP $it)" } ?: ""
                                        result.diagnostics.add(
                                            VSSDiagnostic(
                                                severity = VSSDiagnostic.Severity.WARNING,
                                                message = "Failed to load VSS stylesheet '$rawHref'$statusDesc: ${lookup.message}",
                                            ),
                                        )
                                    }

                                    StylesheetLookup.OfflineMiss -> {
                                        result.diagnostics.add(
                                            VSSDiagnostic(
                                                severity = VSSDiagnostic.Severity.WARNING,
                                                message = "Failed to load VSS stylesheet '$rawHref': $OFFLINE_ERROR_MESSAGE",
                                            ),
                                        )
                                    }

                                    StylesheetLookup.Unregistered -> Unit
                                }
                            } else {
                                result.diagnostics.add(
                                    VSSDiagnostic(
                                        severity = VSSDiagnostic.Severity.WARNING,
                                        message = "Rejected unsafe or invalid VSS stylesheet href '$rawHref'.",
                                    ),
                                )
                            }
                        }
                    }
                    continue
                }

                if (lowerTag == "style") {
                    val typeAttr = node.attributes["type"]
                    if (LocalVSSEngine.isContentTypeCompatible(typeAttr, activeDialect = activeDialect)) {
                        val inlineCSS = node.children
                            .filter { it.kind == FyreNodeKind.TEXT }
                            .joinToString("") { it.textValue }
                        result.sources.add(
                            VSSStylesheetSource(
                                vss = inlineCSS,
                                url = baseURLForRelative,
                                contentType = typeAttr,
                            ),
                        )
                        result.loadedAnyStylesheet = true
                    }
                    continue
                }

                if (!nextInHead && !result.hasInlineVSSFeature) {
                    val inlineStyle = node.attributes["style"]
                    if (inlineStyle != null && containsInlineVSSFeature(inlineStyle)) {
                        result.hasInlineVSSFeature = true
                    }
                }
            }

            for (i in node.children.lastIndex downTo 0) {
                stack.addLast(node.children[i] to nextInHead)
            }
        }

        return result
    }

    private data class RecomputeSnapshot(
        val treeSnapshot: TreeSnapshot,
        val treeVersion: Long,
        val vssGeneration: Long,
        val isVSSActive: Boolean,
        val compiled: VSSCompiledStylesheetSet,
        val documentURL: String,
        val profile: FyreClientProfile,
        val viewport: FyreViewportMetrics?,
        val capabilities: FyreDialectCapabilities?,
        val supportsCache: VSSSupportsCache,
    )

    private fun recomputeStylesIfNeeded(tabID: FyreTabID, forceRecompile: Boolean) {
        var needsRecompile = forceRecompile

        for (attempt in 0 until 3) {
            val snapshot = lock.withLock {
                val tab = tabs[tabID]
                if (shutDown || tab == null || (!tab.isVSSActive && !needsRecompile)) {
                    null
                } else {
                    RecomputeSnapshot(
                        treeSnapshot = tab.tree.snapshot(),
                        treeVersion = tab.treeVersion,
                        vssGeneration = tab.vssGeneration,
                        isVSSActive = tab.isVSSActive,
                        compiled = tab.vssCompiledStylesheets,
                        documentURL = tab.vssDocumentURL,
                        profile = clientProfile,
                        viewport = tab.effectiveViewport,
                        capabilities = activeDialectCapabilities,
                        supportsCache = supportsCache,
                    )
                }
            } ?: return

            val root = snapshot.treeSnapshot.materialize() ?: return

            // Compute styles completely outside the global host lock.
            val activeDialect = snapshot.capabilities?.dialect?.lowercase() ?: DEFAULT_DIALECT
            var nextCompiled = snapshot.compiled
            var nextIsVSSActive = snapshot.isVSSActive
            val extraDiagnostics = mutableListOf<VSSDiagnostic>()

            if (needsRecompile || nextCompiled.activeDialect != activeDialect) {
                val extraction = extractStylesheetSources(root, snapshot.documentURL, activeDialect)
                extraDiagnostics.addAll(extraction.diagnostics)
                nextIsVSSActive = extraction.loadedAnyStylesheet || extraction.hasInlineVSSFeature
                if (nextIsVSSActive) {
                    nextCompiled = LocalVSSEngine.compile(
                        sources = extraction.sources,
                        activeDialect = activeDialect,
                        importLoader = makeImportLoader(),
                    )
                    extraDiagnostics.addAll(nextCompiled.diagnostics)
                } else {
                    nextCompiled = VSSCompiledStylesheetSet.EMPTY
                }
            }

            if (!nextIsVSSActive && !snapshot.isVSSActive) return

            val resolution = if (nextIsVSSActive) {
                LocalVSSEngine.resolve(
                    root = root,
                    compiled = nextCompiled,
                    profile = snapshot.profile,
                    viewport = snapshot.viewport,
                    capabilities = snapshot.capabilities,
                    supportsCache = snapshot.supportsCache,
                )
            } else {
                // Stylesheets were removed; clear previously resolved styles.
                val cleared = snapshot.treeSnapshot.nodes.keys.map { VSSResolvedNodeStyle(it, null) }
                VSSResolutionResult(cleared, emptyList(), emptyList())
            }

            val previousStyles = snapshot.treeSnapshot.resolvedStylesSnapshot()
            val diff = LocalVSSEngine.buildInternedStyleDiff(previousStyles, resolution.resolvedStyles)

            var done = false
            var unavailable = false
            var shouldDrain = false

            lock.withLock {
                val tab = tabs[tabID]
                if (shutDown || tab == null) {
                    unavailable = true
                } else if (tab.treeVersion == snapshot.treeVersion && tab.vssGeneration == snapshot.vssGeneration) {
                    if (needsRecompile || tab.vssCompiledStylesheets.activeDialect != activeDialect) {
                        tab.vssCompiledStylesheets = nextCompiled
                        tab.isVSSActive = nextIsVSSActive
                        tab.vssGeneration += 1L
                    }

                    for (diag in extraDiagnostics) {
                        val level = if (diag.severity == VSSDiagnostic.Severity.WARNING) {
                            FyreConsoleLevel.WARNING
                        } else {
                            FyreConsoleLevel.INFO
                        }
                        if (enqueueDeliveryLocked(DeliveryEvent.Console(level, diag.message))) shouldDrain = true
                    }
                    for (diag in resolution.diagnostics) {
                        val level = if (diag.severity == VSSDiagnostic.Severity.WARNING) {
                            FyreConsoleLevel.WARNING
                        } else {
                            FyreConsoleLevel.INFO
                        }
                        if (enqueueDeliveryLocked(DeliveryEvent.Console(level, diag.message))) shouldDrain = true
                    }
                    for (fontFace in resolution.activeFontFaces) {
                        if (tab.emittedFontFaces.add(fontFace.descriptor)) {
                            if (enqueueDeliveryLocked(DeliveryEvent.FontFace(fontFace))) shouldDrain = true
                        }
                    }

                    if (!diff.isEmpty) {
                        val seq = tab.allocateSequence()
                        tab.tree.apply(diff.ops, diff.styleTable)
                        tab.treeVersion += 1L
                        val commit = RenderCommit(
                            tabID = tabID,
                            sequence = seq,
                            ops = diff.ops,
                            styleTable = diff.styleTable,
                        )
                        if (enqueueDeliveryLocked(DeliveryEvent.Commit(commit))) shouldDrain = true
                    }
                    done = true
                }
            }

            if (done) {
                if (shouldDrain) drainDeliveriesLoop()
                return
            }
            if (unavailable) return
            needsRecompile = forceRecompile
        }
    }

    private fun opsRequireVSSRecompute(ops: List<RenderOp>): Boolean = ops.any { op ->
        when (op) {
            is RenderOp.ResetDocument,
            is RenderOp.InsertSubtree,
            is RenderOp.RemoveNode,
            is RenderOp.SetAttribute,
            is RenderOp.RemoveAttribute,
            is RenderOp.SetText,
            is RenderOp.SetControlState,
            is RenderOp.SetFocus,
            is RenderOp.SetInteractionStates,
            -> true

            is RenderOp.ScrollTo,
            is RenderOp.ScrollIntoView,
            is RenderOp.SetResolvedStyles,
            is RenderOp.SetInternedStyles,
            -> false
        }
    }

    private fun opsSubtreesContainStylesheetElement(ops: List<RenderOp>): Boolean {
        fun subtreeContainsStylesheet(root: FyreSubtreeNode): Boolean {
            val stack = ArrayDeque<FyreSubtreeNode>()
            val seen = HashSet<FyreNodeID>()
            stack.addLast(root)
            while (stack.isNotEmpty()) {
                val cur = stack.removeLast()
                if (!seen.add(cur.id)) return false
                if (cur.kind == FyreNodeKind.ELEMENT) {
                    val lower = cur.tagName.lowercase()
                    if (lower == "style" || lower == "link") return true
                }
                for (child in cur.children) stack.addLast(child)
            }
            return false
        }

        for (op in ops) {
            when (op) {
                is RenderOp.ResetDocument -> if (subtreeContainsStylesheet(op.root)) return true
                is RenderOp.InsertSubtree -> if (subtreeContainsStylesheet(op.node)) return true
                else -> Unit
            }
        }
        return false
    }

    private fun opsMutateExistingStylesheetNode(ops: List<RenderOp>, tree: MutableTree): Boolean {
        fun isStylesheetNode(id: FyreNodeID): Boolean {
            val node = tree.nodes[id] ?: return false
            if (node.kind == FyreNodeKind.ELEMENT) {
                val lower = node.tagName.lowercase()
                return lower == "style" || lower == "link"
            }
            if (node.kind == FyreNodeKind.TEXT) {
                val parent = node.parentID?.let { tree.nodes[it] }
                return parent != null && parent.kind == FyreNodeKind.ELEMENT && parent.tagName.lowercase() == "style"
            }
            return false
        }

        for (op in ops) {
            when (op) {
                is RenderOp.InsertSubtree -> if (isStylesheetNode(op.parentID)) return true
                is RenderOp.RemoveNode -> if (isStylesheetNode(op.nodeID)) return true
                is RenderOp.SetAttribute -> if (isStylesheetNode(op.nodeID)) return true
                is RenderOp.RemoveAttribute -> if (isStylesheetNode(op.nodeID)) return true
                is RenderOp.SetText -> if (isStylesheetNode(op.nodeID)) return true
                else -> Unit
            }
        }
        return false
    }

    private fun opsIntroduceInlineVSS(ops: List<RenderOp>): Boolean {
        for (op in ops) {
            when (op) {
                is RenderOp.SetAttribute -> if (op.name == "style" && containsInlineVSSFeature(op.value)) return true
                is RenderOp.InsertSubtree -> if (subtreeHasInlineVSS(op.node)) return true
                is RenderOp.ResetDocument -> if (subtreeHasInlineVSS(op.root)) return true
                else -> Unit
            }
        }
        return false
    }

    private fun subtreeHasInlineVSS(root: FyreSubtreeNode): Boolean {
        val stack = ArrayDeque<FyreSubtreeNode>()
        val seen = HashSet<FyreNodeID>()
        stack.addLast(root)
        while (stack.isNotEmpty()) {
            val node = stack.removeLast()
            if (!seen.add(node.id)) break
            if (node.kind == FyreNodeKind.TEMPLATE) continue
            if (node.kind == FyreNodeKind.ELEMENT) {
                val style = node.attributes["style"]
                if (style != null && containsInlineVSSFeature(style)) return true
            }
            for (child in node.children) stack.addLast(child)
        }
        return false
    }

    private fun containsInlineVSSFeature(rawStyle: String): Boolean {
        if (rawStyle.isEmpty()) return false
        val lower = rawStyle.lowercase()
        if (lower.contains("var(") || lower.contains("attr(") || rawStyle.contains("--")) return true
        val parsed = LocalVSSParser.parseInlineStyle(rawStyle)
        return parsed.statements.any { it == VSSRuleStatement.Reset }
    }

    private fun extractTitle(root: FyreSubtreeNode): String? {
        val stack = ArrayDeque<FyreSubtreeNode>()
        stack.addLast(root)
        while (stack.isNotEmpty()) {
            val node = stack.removeLast()
            if (node.kind == FyreNodeKind.TEMPLATE) continue
            val navTitle = node.attributes["navigationTitle"]
            if (!navTitle.isNullOrEmpty()) return navTitle
            if (node.kind == FyreNodeKind.ELEMENT && node.tagName.lowercase() == "title") {
                val text = node.children
                    .filter { it.kind == FyreNodeKind.TEXT }
                    .joinToString("") { it.textValue }
                    .trim()
                if (text.isNotEmpty()) return text
            }
            for (i in node.children.lastIndex downTo 0) {
                stack.addLast(node.children[i])
            }
        }
        return null
    }

    // MARK: - Node ID Helpers

    private fun reserveNodeIDRange(currentNext: FyreNodeID, count: Long): Pair<FyreNodeID, FyreNodeID> {
        val start = if (currentNext <= 0L) 1L else currentNext
        return if (start > Long.MAX_VALUE - count) {
            val wrappedEnd = if (1L > Long.MAX_VALUE - count) 1L else 1L + count
            1L to wrappedEnd
        } else {
            start to (start + count)
        }
    }

    private fun scanNodeIDs(ops: List<RenderOp>): NodeIDScan {
        val scan = NodeIDScan()
        val stack = ArrayDeque<FyreSubtreeNode>()
        val seen = HashSet<FyreNodeID>()

        for (op in ops) {
            stack.clear()
            seen.clear()
            when (op) {
                is RenderOp.ResetDocument -> stack.addLast(op.root)
                is RenderOp.InsertSubtree -> stack.addLast(op.node)
                else -> continue
            }
            val opScan = NodeIDScan()
            var hasDuplicate = false
            while (stack.isNotEmpty()) {
                val node = stack.removeLast()
                if (!seen.add(node.id)) {
                    hasDuplicate = true
                    break
                }
                if (node.id == Long.MAX_VALUE) {
                    opScan.sawMaxValue = true
                } else {
                    val cur = opScan.maxFiniteID
                    if (cur == null || node.id > cur) opScan.maxFiniteID = node.id
                }
                for (child in node.children) stack.addLast(child)
            }
            if (!hasDuplicate) {
                if (opScan.sawMaxValue) scan.sawMaxValue = true
                val candidate = opScan.maxFiniteID
                if (candidate != null) {
                    val existing = scan.maxFiniteID
                    if (existing == null || candidate > existing) scan.maxFiniteID = candidate
                }
            }
        }
        return scan
    }

    private fun remapNodeIDs(root: FyreSubtreeNode, offset: FyreNodeID): FyreSubtreeNode {
        if (offset == 0L) return root
        val stack = ArrayDeque<Pair<FyreSubtreeNode, Boolean>>()
        val results = ArrayList<FyreSubtreeNode>()
        stack.addLast(root to false)

        while (stack.isNotEmpty()) {
            val (node, expanded) = stack.removeLast()
            if (!expanded) {
                stack.addLast(node to true)
                for (i in node.children.lastIndex downTo 0) {
                    stack.addLast(node.children[i] to false)
                }
            } else {
                val count = node.children.size
                val remappedChildren = if (count == 0) {
                    emptyList()
                } else {
                    val start = results.size - count
                    val list = ArrayList<FyreSubtreeNode>(count)
                    for (i in start until results.size) list.add(results[i])
                    repeat(count) { results.removeAt(results.lastIndex) }
                    list
                }
                results.add(
                    FyreSubtreeNode(
                        id = node.id + offset,
                        kind = node.kind,
                        tagName = node.tagName,
                        textValue = node.textValue,
                        attributes = node.attributes,
                        controlState = node.controlState,
                        interactionStates = node.interactionStates,
                        resolvedStyleStatements = node.resolvedStyleStatements,
                        children = remappedChildren,
                    ),
                )
            }
        }
        return results.lastOrNull() ?: root
    }

    // MARK: - FIFO Delivery Queue

    private fun enqueueDeliveryLocked(event: DeliveryEvent): Boolean {
        if (hostDelegate == null) return false
        pendingDeliveries.addLast(event)
        if (!isDelivering) {
            isDelivering = true
            return true
        }
        return false
    }

    private fun drainDeliveriesLoop() {
        while (true) {
            val next: Pair<DeliveryEvent, FyreHostDelegate?>? = lock.withLock {
                if (pendingDeliveries.isEmpty()) {
                    isDelivering = false
                    null
                } else {
                    pendingDeliveries.removeFirst() to hostDelegate
                }
            }

            if (next == null) return
            val (event, currentDelegate) = next
            if (currentDelegate == null) continue

            when (event) {
                is DeliveryEvent.Commit -> currentDelegate.hostDidEmitCommit(event.commit)
                is DeliveryEvent.Navigation -> currentDelegate.hostDidEmitNavigation(event.event)
                is DeliveryEvent.Dialog -> currentDelegate.hostDidRequestDialog(event.request)
                is DeliveryEvent.Console -> currentDelegate.hostDidEmitConsole(event.level, event.message)
                is DeliveryEvent.NavigationFailure -> currentDelegate.hostDidFailNavigation(event.tabID, event.failure)
                is DeliveryEvent.ConnectionState -> currentDelegate.hostDidChangeConnectionState(event.tabID, event.state)
                is DeliveryEvent.FontFace -> currentDelegate.hostDidDeclareFontFace(event.payload)
            }
        }
    }
}
