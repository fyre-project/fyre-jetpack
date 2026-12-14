package dev.fyre.jetpack.core

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.fyre.bridge.FyreControlState
import dev.fyre.bridge.FyreInteractionStates
import dev.fyre.bridge.FyreNodeID
import dev.fyre.bridge.FyreNodeKind
import dev.fyre.bridge.FyreSubtreeNode
import dev.fyre.bridge.LocalVMLParser

/**
 * SnapshotState-backed reactive VML DOM node observed directly by Jetpack Compose composables.
 *
 * All tree construction and traversal helpers are strictly iterative to guarantee stack safety
 * on deeply nested documents (2,000+ levels).
 */
@Stable
class FyreNode(
    val id: FyreNodeID,
    val kind: FyreNodeKind,
    val tagName: String = "",
    initialTextValue: String = "",
    initialAttributes: Map<String, String> = emptyMap(),
    initialControlState: FyreControlState = FyreControlState.None,
    initialInteractionStates: FyreInteractionStates = FyreInteractionStates.NONE,
    initialResolvedStyleStatements: List<String>? = null,
    initialChildren: List<FyreNode> = emptyList(),
    parent: FyreNode? = null,
) {
    var parent: FyreNode? = parent
        internal set

    var textValue: String by mutableStateOf(initialTextValue)
    var attributes: Map<String, String> by mutableStateOf(initialAttributes.toMap())
        private set
    var style: String? by mutableStateOf(initialAttributes["style"])
        private set
    var resolvedStyleStatements: List<String>? by mutableStateOf(initialResolvedStyleStatements)
    var templateName: String? by mutableStateOf(initialAttributes["template"]?.takeIf { it.isNotEmpty() })
        private set
    var explicitID: String? by mutableStateOf(initialAttributes["id"]?.takeIf { it.isNotEmpty() })
        private set
    var isDisabledAttribute: Boolean by mutableStateOf(computeDisabledAttribute(initialAttributes))
        private set
    var accessibilitySpec: FyreAccessibilitySpec by mutableStateOf(FyreAccessibility.parse(initialAttributes))
        private set
    var controlState: FyreControlState by mutableStateOf(initialControlState)
    var interactionStates: FyreInteractionStates by mutableStateOf(initialInteractionStates)
    var children: List<FyreNode> by mutableStateOf(initialChildren)
    var outboundEditRevision: Long by mutableLongStateOf(0L)
        private set
    var serverControlSyncRevision: Long by mutableLongStateOf(0L)
        private set

    /** True if this node has either engine-resolved VSS statements or an inline `style` attribute. */
    val hasEffectiveStyle: Boolean
        get() = !resolvedStyleStatements.isNullOrEmpty() || !style.isNullOrBlank()

    /** Human-readable effective style string for diagnostics and DevTools inspection. */
    val effectiveStyleDescription: String
        get() {
            val resolved = resolvedStyleStatements
            if (!resolved.isNullOrEmpty()) {
                return resolved.joinToString("; ")
            }
            return style.orEmpty()
        }

    /** True if disabled via attributes, interaction pseudo-state, or `aria-disabled`. */
    val isDisabled: Boolean
        get() = isDisabledAttribute ||
            (FyreInteractionStates.DISABLED in interactionStates) ||
            accessibilitySpec.disabled

    /**
     * Concatenated textual content of this node and its descendant text nodes (iterative).
     */
    val textContent: String
        get() {
            if (kind == FyreNodeKind.TEXT) return textValue
            if (children.isEmpty()) return ""
            val sb = StringBuilder()
            val stack = ArrayDeque<FyreNode>()
            for (i in children.lastIndex downTo 0) {
                stack.addLast(children[i])
            }
            while (stack.isNotEmpty()) {
                val cur = stack.removeLast()
                when (cur.kind) {
                    FyreNodeKind.TEXT -> sb.append(cur.textValue)
                    FyreNodeKind.COMMENT, FyreNodeKind.DOCUMENT_TYPE, FyreNodeKind.TEMPLATE -> Unit
                    else -> {
                        if (cur.templateName == null) {
                            val kids = cur.children
                            for (i in kids.lastIndex downTo 0) {
                                stack.addLast(kids[i])
                            }
                        }
                    }
                }
            }
            return sb.toString()
        }

    /** Direct children eligible for default flow rendering (excluding named template slots and comments). */
    fun renderableNonTemplateChildren(): List<FyreNode> = children.filter { child ->
        child.templateName == null &&
            child.kind != FyreNodeKind.COMMENT &&
            child.kind != FyreNodeKind.DOCUMENT_TYPE &&
            child.kind != FyreNodeKind.TEMPLATE
    }

    /** Returns the first direct child carrying `template="<name>"`, scoped strictly to direct children. */
    fun templateChild(name: String): FyreNode? = children.firstOrNull { it.templateName == name }

    /** Returns all direct children carrying `template="<name>"` in document order. */
    fun templateChildren(name: String): List<FyreNode> = children.filter { it.templateName == name }

    fun attributeValue(name: String): String? = attributes[name]

    fun boolAttribute(name: String, default: Boolean = false): Boolean {
        val raw = attributes[name] ?: return default
        return LocalVMLParser.boolAttributeValue(raw)
    }

    fun doubleAttribute(name: String): Double? = LocalVMLParser.parseFiniteDouble(attributes[name])

    fun intAttribute(name: String): Int? = attributes[name]?.trim()?.toIntOrNull()

    fun setAttribute(name: String, value: String) {
        if (attributes[name] == value) return
        val updated = LinkedHashMap(attributes)
        updated[name] = value
        applyAttributes(updated)
    }

    fun removeAttribute(name: String) {
        if (!attributes.containsKey(name)) return
        val updated = LinkedHashMap(attributes)
        updated.remove(name)
        applyAttributes(updated)
    }

    fun replaceAttributes(newAttributes: Map<String, String>) {
        applyAttributes(newAttributes.toMap())
    }

    /** Strictly monotonic per-node client edit revision (`1UL, 2UL, ...`), echoed by server acks. */
    val outboundEditRevisionULong: ULong
        get() = outboundEditRevision.toULong()

    internal fun applyServerControlState(
        state: FyreControlState,
        acknowledgedEditRevision: ULong = 0UL,
    ): Boolean {
        val localRev = outboundEditRevision.toULong()
        // Per client-spec v1.2.0 §4.4:
        // - acknowledgedEditRevision == 0UL: authoritative server-initiated override (ALWAYS apply).
        // - 0UL < acknowledgedEditRevision < localRev: stale echo superseded by newer local edits (IGNORE).
        // - acknowledgedEditRevision >= localRev: acknowledged; preserve cursor/draft if unchanged,
        //   or apply server transformation if different.
        if (acknowledgedEditRevision == 0UL) {
            controlState = state
            serverControlSyncRevision += 1L
            return true
        }
        if (acknowledgedEditRevision < localRev) {
            return false
        }
        if (controlState != state) {
            controlState = state
            serverControlSyncRevision += 1L
        }
        return true
    }

    internal fun recordOutboundEdit(state: FyreControlState): ULong {
        controlState = state
        val next = outboundEditRevision.toULong() + 1UL
        outboundEditRevision = next.toLong()
        return next
    }

    /** Produces an immutable, deeply-detached [FyreNodeSnapshot] iteratively. */
    fun frozenSnapshot(): FyreNodeSnapshot = FyreNodeSnapshot.fromNode(this)

    private fun applyAttributes(updated: Map<String, String>) {
        attributes = updated
        style = updated["style"]
        templateName = updated["template"]?.takeIf { it.isNotEmpty() }
        explicitID = updated["id"]?.takeIf { it.isNotEmpty() }
        isDisabledAttribute = computeDisabledAttribute(updated)
        accessibilitySpec = FyreAccessibility.parse(updated)
    }

    override fun toString(): String =
        "FyreNode(id=$id, kind=$kind, tagName='$tagName', children=${children.size})"

    companion object {
        private fun computeDisabledAttribute(attrs: Map<String, String>): Boolean {
            val explicitlyDisabled = attrs.containsKey("disabled") && LocalVMLParser.boolAttributeValue(attrs["disabled"])
            val explicitlyNotEnabled = attrs.containsKey("enabled") && !LocalVMLParser.boolAttributeValue(attrs["enabled"])
            return explicitlyDisabled || explicitlyNotEnabled
        }

        /**
         * Iteratively converts an immutable [FyreSubtreeNode] tree into a live [FyreNode] tree.
         * Safe on arbitrarily deep documents (2,000+ levels).
         */
        fun fromSubtree(subtree: FyreSubtreeNode, parent: FyreNode? = null): FyreNode {
            class BuildFrame(
                val source: FyreSubtreeNode,
                val node: FyreNode,
                val childNodes: MutableList<FyreNode>,
                var nextChildIndex: Int = 0,
            )

            fun instantiate(src: FyreSubtreeNode, p: FyreNode?): FyreNode = FyreNode(
                id = src.id,
                kind = src.kind,
                tagName = src.tagName,
                initialTextValue = src.textValue,
                initialAttributes = src.attributes,
                initialControlState = src.controlState,
                initialInteractionStates = src.interactionStates,
                initialResolvedStyleStatements = src.resolvedStyleStatements,
                parent = p,
            )

            val rootNode = instantiate(subtree, parent)
            if (subtree.children.isEmpty()) return rootNode

            val stack = ArrayDeque<BuildFrame>()
            stack.addLast(BuildFrame(subtree, rootNode, ArrayList(subtree.children.size)))

            while (stack.isNotEmpty()) {
                val frame = stack.last()
                if (frame.nextChildIndex < frame.source.children.size) {
                    val childSrc = frame.source.children[frame.nextChildIndex]
                    frame.nextChildIndex += 1
                    val childNode = instantiate(childSrc, frame.node)
                    frame.childNodes.add(childNode)
                    if (childSrc.children.isNotEmpty()) {
                        stack.addLast(BuildFrame(childSrc, childNode, ArrayList(childSrc.children.size)))
                    }
                } else {
                    frame.node.children = frame.childNodes
                    stack.removeLast()
                }
            }

            return rootNode
        }
    }
}

/**
 * Immutable detached snapshot of a [FyreNode] subtree with iterative conversion and equality.
 */
@Immutable
class FyreNodeSnapshot(
    val id: FyreNodeID,
    val kind: FyreNodeKind,
    val tagName: String = "",
    val textValue: String = "",
    val attributes: Map<String, String> = emptyMap(),
    val controlState: FyreControlState = FyreControlState.None,
    val interactionStates: FyreInteractionStates = FyreInteractionStates.NONE,
    val resolvedStyleStatements: List<String>? = null,
    val children: List<FyreNodeSnapshot> = emptyList(),
) {
    /** Iteratively converts this snapshot into a live reactive [FyreNode]. */
    fun toFyreNode(parent: FyreNode? = null): FyreNode = FyreNode.fromSubtree(toSubtreeNode(), parent)

    /** Iteratively converts this snapshot into a bridge [FyreSubtreeNode]. */
    fun toSubtreeNode(): FyreSubtreeNode {
        class Frame(
            val source: FyreNodeSnapshot,
            val builtChildren: MutableList<FyreSubtreeNode>,
            var nextIndex: Int = 0,
        )

        if (children.isEmpty()) {
            return FyreSubtreeNode(
                id = id,
                kind = kind,
                tagName = tagName,
                textValue = textValue,
                attributes = attributes,
                controlState = controlState,
                interactionStates = interactionStates,
                resolvedStyleStatements = resolvedStyleStatements,
            )
        }

        val stack = ArrayDeque<Frame>()
        stack.addLast(Frame(this, ArrayList(children.size)))
        var result: FyreSubtreeNode? = null

        while (stack.isNotEmpty()) {
            val frame = stack.last()
            if (frame.nextIndex < frame.source.children.size) {
                val child = frame.source.children[frame.nextIndex]
                frame.nextIndex += 1
                if (child.children.isEmpty()) {
                    frame.builtChildren.add(
                        FyreSubtreeNode(
                            id = child.id,
                            kind = child.kind,
                            tagName = child.tagName,
                            textValue = child.textValue,
                            attributes = child.attributes,
                            controlState = child.controlState,
                            interactionStates = child.interactionStates,
                            resolvedStyleStatements = child.resolvedStyleStatements,
                        ),
                    )
                } else {
                    stack.addLast(Frame(child, ArrayList(child.children.size)))
                }
            } else {
                stack.removeLast()
                val built = FyreSubtreeNode(
                    id = frame.source.id,
                    kind = frame.source.kind,
                    tagName = frame.source.tagName,
                    textValue = frame.source.textValue,
                    attributes = frame.source.attributes,
                    controlState = frame.source.controlState,
                    interactionStates = frame.source.interactionStates,
                    resolvedStyleStatements = frame.source.resolvedStyleStatements,
                    children = frame.builtChildren,
                )
                val parentFrame = stack.lastOrNull()
                if (parentFrame != null) {
                    parentFrame.builtChildren.add(built)
                } else {
                    result = built
                }
            }
        }
        return result!!
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is FyreNodeSnapshot) return false
        val stack = ArrayDeque<Pair<FyreNodeSnapshot, FyreNodeSnapshot>>()
        stack.addLast(this to other)
        while (stack.isNotEmpty()) {
            val (a, b) = stack.removeLast()
            if (a === b) continue
            if (a.id != b.id ||
                a.kind != b.kind ||
                a.tagName != b.tagName ||
                a.textValue != b.textValue ||
                a.attributes != b.attributes ||
                a.controlState != b.controlState ||
                a.interactionStates != b.interactionStates ||
                a.resolvedStyleStatements != b.resolvedStyleStatements ||
                a.children.size != b.children.size
            ) {
                return false
            }
            for (i in a.children.lastIndex downTo 0) {
                stack.addLast(a.children[i] to b.children[i])
            }
        }
        return true
    }

    override fun hashCode(): Int {
        var result = 1
        val stack = ArrayDeque<FyreNodeSnapshot>()
        stack.addLast(this)
        while (stack.isNotEmpty()) {
            val cur = stack.removeLast()
            result = 31 * result + cur.id.hashCode()
            result = 31 * result + cur.kind.hashCode()
            result = 31 * result + cur.tagName.hashCode()
            result = 31 * result + cur.textValue.hashCode()
            result = 31 * result + cur.attributes.hashCode()
            result = 31 * result + cur.controlState.hashCode()
            result = 31 * result + cur.interactionStates.hashCode()
            result = 31 * result + (cur.resolvedStyleStatements?.hashCode() ?: 0)
            result = 31 * result + cur.children.size
            for (i in cur.children.lastIndex downTo 0) {
                stack.addLast(cur.children[i])
            }
        }
        return result
    }

    companion object {
        fun fromNode(root: FyreNode): FyreNodeSnapshot {
            class Frame(
                val source: FyreNode,
                val childrenSnapshot: List<FyreNode>,
                val builtChildren: MutableList<FyreNodeSnapshot>,
                var nextIndex: Int = 0,
            )

            val rootKids = root.children
            if (rootKids.isEmpty()) {
                return FyreNodeSnapshot(
                    id = root.id,
                    kind = root.kind,
                    tagName = root.tagName,
                    textValue = root.textValue,
                    attributes = root.attributes.toMap(),
                    controlState = root.controlState,
                    interactionStates = root.interactionStates,
                    resolvedStyleStatements = root.resolvedStyleStatements?.toList(),
                )
            }

            val stack = ArrayDeque<Frame>()
            stack.addLast(Frame(root, rootKids, ArrayList(rootKids.size)))
            var result: FyreNodeSnapshot? = null

            while (stack.isNotEmpty()) {
                val frame = stack.last()
                if (frame.nextIndex < frame.childrenSnapshot.size) {
                    val child = frame.childrenSnapshot[frame.nextIndex]
                    frame.nextIndex += 1
                    val grandKids = child.children
                    if (grandKids.isEmpty()) {
                        frame.builtChildren.add(
                            FyreNodeSnapshot(
                                id = child.id,
                                kind = child.kind,
                                tagName = child.tagName,
                                textValue = child.textValue,
                                attributes = child.attributes.toMap(),
                                controlState = child.controlState,
                                interactionStates = child.interactionStates,
                                resolvedStyleStatements = child.resolvedStyleStatements?.toList(),
                            ),
                        )
                    } else {
                        stack.addLast(Frame(child, grandKids, ArrayList(grandKids.size)))
                    }
                } else {
                    stack.removeLast()
                    val src = frame.source
                    val built = FyreNodeSnapshot(
                        id = src.id,
                        kind = src.kind,
                        tagName = src.tagName,
                        textValue = src.textValue,
                        attributes = src.attributes.toMap(),
                        controlState = src.controlState,
                        interactionStates = src.interactionStates,
                        resolvedStyleStatements = src.resolvedStyleStatements?.toList(),
                        children = frame.builtChildren,
                    )
                    val parentFrame = stack.lastOrNull()
                    if (parentFrame != null) {
                        parentFrame.builtChildren.add(built)
                    } else {
                        result = built
                    }
                }
            }
            return result!!
        }
    }
}
