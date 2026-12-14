package dev.fyre.bridge

/** Unique identifier for a browser tab managed by a [FyreEngineHost]. */
typealias FyreTabID = Long

/** Unique identifier for a DOM/VML node within a tab's document tree. */
typealias FyreNodeID = Long

/** Structural kind of a node in a [FyreSubtreeNode] tree. */
enum class FyreNodeKind {
    DOCUMENT,
    ELEMENT,
    TEXT,
    COMMENT,
    DOCUMENT_TYPE,
    DOCUMENT_FRAGMENT,
    TEMPLATE,
}

/** Bitmask of interactive and pseudo-class states currently active on a node. */
@JvmInline
value class FyreInteractionStates(val rawValue: Int) {
    operator fun plus(other: FyreInteractionStates): FyreInteractionStates =
        FyreInteractionStates(rawValue or other.rawValue)

    operator fun minus(other: FyreInteractionStates): FyreInteractionStates =
        FyreInteractionStates(rawValue and other.rawValue.inv())

    operator fun contains(flag: FyreInteractionStates): Boolean =
        (rawValue and flag.rawValue) == flag.rawValue

    val isEmpty: Boolean get() = rawValue == 0

    companion object {
        val NONE = FyreInteractionStates(0)
        val HOVER = FyreInteractionStates(1 shl 0)
        val ACTIVE = FyreInteractionStates(1 shl 1)
        val FOCUS = FyreInteractionStates(1 shl 2)
        val FOCUS_VISIBLE = FyreInteractionStates(1 shl 3)
        val DISABLED = FyreInteractionStates(1 shl 4)
        val CHECKED = FyreInteractionStates(1 shl 5)
    }
}

/** Typed live control state synchronized between the engine and native UI controls. */
sealed class FyreControlState {
    data object None : FyreControlState()

    data class Text(
        val value: String,
        val selectionStart: Int? = null,
        val selectionEnd: Int? = null,
    ) : FyreControlState()

    data class Checked(val isChecked: Boolean) : FyreControlState()

    data class Selection(val values: List<String>) : FyreControlState()

    data class Numeric(
        val value: Double,
        val min: Double? = null,
        val max: Double? = null,
        val step: Double? = null,
    ) : FyreControlState()

    data class Date(val iso8601: String) : FyreControlState()

    data class MultiDate(val iso8601Values: List<String>) : FyreControlState()

    data class Color(val cssValue: String) : FyreControlState()
}

/**
 * Immutable snapshot of a node and its descendant subtree emitted in a [RenderCommit].
 *
 * Implements iterative [equals] and [hashCode] so deeply nested trees (depth 2,000+)
 * never trigger JVM stack overflow.
 */
class FyreSubtreeNode(
    val id: FyreNodeID,
    val kind: FyreNodeKind,
    val tagName: String = "",
    val textValue: String = "",
    val attributes: Map<String, String> = emptyMap(),
    val controlState: FyreControlState = FyreControlState.None,
    val interactionStates: FyreInteractionStates = FyreInteractionStates.NONE,
    val resolvedStyleStatements: List<String>? = null,
    val children: List<FyreSubtreeNode> = emptyList(),
) {
    fun copy(
        id: FyreNodeID = this.id,
        kind: FyreNodeKind = this.kind,
        tagName: String = this.tagName,
        textValue: String = this.textValue,
        attributes: Map<String, String> = this.attributes,
        controlState: FyreControlState = this.controlState,
        interactionStates: FyreInteractionStates = this.interactionStates,
        resolvedStyleStatements: List<String>? = this.resolvedStyleStatements,
        children: List<FyreSubtreeNode> = this.children,
    ): FyreSubtreeNode = FyreSubtreeNode(
        id = id,
        kind = kind,
        tagName = tagName,
        textValue = textValue,
        attributes = attributes,
        controlState = controlState,
        interactionStates = interactionStates,
        resolvedStyleStatements = resolvedStyleStatements,
        children = children,
    )

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is FyreSubtreeNode) return false
        val stack = ArrayDeque<Pair<FyreSubtreeNode, FyreSubtreeNode>>()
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
        val stack = ArrayDeque<FyreSubtreeNode>()
        stack.addLast(this)
        while (stack.isNotEmpty()) {
            val node = stack.removeLast()
            result = 31 * result + node.id.hashCode()
            result = 31 * result + node.kind.hashCode()
            result = 31 * result + node.tagName.hashCode()
            result = 31 * result + node.textValue.hashCode()
            result = 31 * result + node.attributes.hashCode()
            result = 31 * result + node.controlState.hashCode()
            result = 31 * result + node.interactionStates.hashCode()
            result = 31 * result + (node.resolvedStyleStatements?.hashCode() ?: 0)
            result = 31 * result + node.children.size
            for (i in node.children.lastIndex downTo 0) {
                stack.addLast(node.children[i])
            }
        }
        return result
    }

    override fun toString(): String =
        "FyreSubtreeNode(id=$id, kind=$kind, tagName=$tagName, children=${children.size})"
}

/** Target alignment anchor for programmatic `element.scrollIntoView(...)` commands. */
enum class FyreScrollAnchor(val wireValue: String) {
    TOP("top"),
    CENTER("center"),
    BOTTOM("bottom"),
    LEADING("leading"),
    TRAILING("trailing"),
    NEAREST("nearest"),
}

/** Atomic mutation operation applied to a tab's rendered document tree. */
sealed class RenderOp {
    data class ResetDocument(val root: FyreSubtreeNode) : RenderOp()
    data class InsertSubtree(
        val parentID: FyreNodeID,
        val previousSiblingID: FyreNodeID?,
        val node: FyreSubtreeNode,
    ) : RenderOp()

    data class RemoveNode(val nodeID: FyreNodeID) : RenderOp()
    data class SetAttribute(val nodeID: FyreNodeID, val name: String, val value: String) : RenderOp()
    data class RemoveAttribute(val nodeID: FyreNodeID, val name: String) : RenderOp()
    data class SetText(val nodeID: FyreNodeID, val text: String) : RenderOp()
    data class SetControlState(
        val nodeID: FyreNodeID,
        val state: FyreControlState,
        val acknowledgedEditRevision: ULong = 0UL,
    ) : RenderOp()
    data class SetFocus(val nodeID: FyreNodeID?) : RenderOp()
    data class SetInteractionStates(val nodeID: FyreNodeID, val states: FyreInteractionStates) : RenderOp()
    data class ScrollTo(
        val nodeID: FyreNodeID,
        val x: Double,
        val y: Double,
        val animated: Boolean = false,
    ) : RenderOp()

    data class ScrollIntoView(
        val nodeID: FyreNodeID,
        val anchor: FyreScrollAnchor = FyreScrollAnchor.CENTER,
        val animated: Boolean = false,
    ) : RenderOp()

    /** Sets pre-split, `var()`/`attr()`-resolved VSS modifier statements on [nodeID] (VSS 1.0 §12.1). */
    data class SetResolvedStyles(val nodeID: FyreNodeID, val statements: List<String>?) : RenderOp()

    /** Sets resolved VSS modifier statements on [nodeID] by indexing into [RenderCommit.styleTable]. */
    data class SetInternedStyles(val nodeID: FyreNodeID, val indices: List<Int>) : RenderOp()
}

/** Ordered, atomic batch of [RenderOp] mutations emitted for a tab. */
data class RenderCommit(
    val tabID: FyreTabID,
    val sequence: Long,
    val timestampNanoseconds: Long = System.nanoTime(),
    val ops: List<RenderOp>,
    val styleTable: List<String> = emptyList(),
)

/** Native presentation transition hint attached to a navigation event. */
enum class FyrePresentationHint(val wireValue: String) {
    PUSH("push"),
    REPLACE("replace"),
    SHEET("sheet"),
    FULL_SCREEN_COVER("fullScreenCover"),
    POP_TO_ROOT("popToRoot"),
}

/** Classification of a navigation lifecycle transition. */
enum class FyreNavigationKind(val wireValue: String) {
    COMMITTED("committed"),
    SAME_DOCUMENT_PUSH("sameDocumentPush"),
    SAME_DOCUMENT_REPLACE("sameDocumentReplace"),
    SAME_DOCUMENT_TRAVERSE("sameDocumentTraverse"),
}

/** Navigation state update emitted by a [FyreEngineHost]. */
data class FyreNavigationEvent(
    val tabID: FyreTabID,
    val kind: FyreNavigationKind,
    val url: String,
    val title: String? = null,
    val entryIndex: Int = 0,
    val entryKey: String = "",
    val presentationHint: FyrePresentationHint? = null,
)

/** Kind of modal dialog requested by the engine. */
sealed class FyreDialogKind {
    data class Alert(val message: String) : FyreDialogKind()
    data class Confirm(val message: String) : FyreDialogKind()
    data class Prompt(val message: String, val defaultText: String = "") : FyreDialogKind()
}

/** Modal dialog request awaiting a [FyreDialogResponse] from the UI layer. */
data class FyreDialogRequest(
    val id: Long,
    val tabID: FyreTabID,
    val kind: FyreDialogKind,
)

/** User response to a [FyreDialogRequest]. */
sealed class FyreDialogResponse {
    data class Accepted(val text: String? = null) : FyreDialogResponse()
    data object Dismissed : FyreDialogResponse()
}

/** Severity level for console messages emitted by a [FyreEngineHost]. */
enum class FyreConsoleLevel(val wireValue: String) {
    DEBUG("debug"),
    LOG("log"),
    INFO("info"),
    WARNING("warning"),
    ERROR("error"),
}

/** Keyboard modifier flags for [FyreInputEvent.Key]. */
@JvmInline
value class FyreKeyModifiers(val rawValue: Int) {
    operator fun plus(other: FyreKeyModifiers): FyreKeyModifiers =
        FyreKeyModifiers(rawValue or other.rawValue)

    operator fun contains(flag: FyreKeyModifiers): Boolean =
        (rawValue and flag.rawValue) == flag.rawValue

    companion object {
        val NONE = FyreKeyModifiers(0)
        val SHIFT = FyreKeyModifiers(1 shl 0)
        val CONTROL = FyreKeyModifiers(1 shl 1)
        val ALT = FyreKeyModifiers(1 shl 2)
        val META = FyreKeyModifiers(1 shl 3)
        val REPEAT = FyreKeyModifiers(1 shl 4)
    }
}

/** Composition lifecycle phase for IME text input events. */
enum class FyreIMEPhase(val wireValue: String) {
    START("start"),
    UPDATE("update"),
    END("end"),
    CANCEL("cancel"),
}

/**
 * Strictly unidirectional user interaction event dispatched from the UI layer to a [FyreEngineHost].
 *
 * Wire tags are strictly `0..6` (`client-spec v1.2.0` §4.2); two-way client-side DOM attribute
 * mutations are forbidden.
 */
sealed class FyreInputEvent {
    data class Activate(val nodeID: FyreNodeID) : FyreInputEvent()
    data class EditControl(
        val nodeID: FyreNodeID,
        val state: FyreControlState,
        val editRevision: ULong = 0UL,
    ) : FyreInputEvent()

    data class Key(
        val nodeID: FyreNodeID?,
        val key: String,
        val code: String,
        val isDown: Boolean,
        val modifiers: FyreKeyModifiers = FyreKeyModifiers.NONE,
    ) : FyreInputEvent()

    data class IME(val nodeID: FyreNodeID, val phase: FyreIMEPhase, val text: String) : FyreInputEvent()
    data class Focus(val nodeID: FyreNodeID?) : FyreInputEvent()
    data class Hover(val nodeID: FyreNodeID, val isHovering: Boolean) : FyreInputEvent()
    data class CustomEvent(
        val nodeID: FyreNodeID,
        val name: String,
        val detailJSON: String? = null,
    ) : FyreInputEvent()
}

/** Preferred appearance color scheme reported to the engine. */
enum class FyreColorScheme(val wireValue: String) {
    LIGHT("light"),
    DARK("dark"),
}

/** User preference snapshot synchronized to the engine. */
data class FyreUserPreferences(
    val colorScheme: FyreColorScheme = FyreColorScheme.LIGHT,
    val reducedMotion: Boolean = false,
    val highContrast: Boolean = false,
    val fontScale: Double = 1.0,
)

/** Logical viewport dimensions, density scale factor, and display refresh rate. */
data class FyreViewportMetrics(
    val width: Double,
    val height: Double,
    val scale: Double = 1.0,
    val refreshRateHz: Double = 60.0,
)

/**
 * Physical CSS Environment Variables Level 1 safe-area insets (clockwise TRBL, RTL-safe)
 * and software keyboard height synchronized over `FYRE_WIRE_V1` (`client-spec v1.2.0` §4.2).
 */
data class FyreCSSEnv(
    val safeAreaTop: Double = 0.0,
    val safeAreaRight: Double = 0.0,
    val safeAreaBottom: Double = 0.0,
    val safeAreaLeft: Double = 0.0,
    val keyboardHeight: Double = 0.0,
    val preferredTextScale: Double = 1.0,
)

/** System memory pressure notification level. */
enum class FyreMemoryPressureLevel(val wireValue: String) {
    MODERATE("moderate"),
    CRITICAL("critical"),
}

// MARK: - Font Face Descriptors (CSS Fonts Level 4 / VML <FontFace> / VSS @font-face)

enum class FyreFontWeight(val numericValue: Int) {
    THIN(100),
    EXTRA_LIGHT(200),
    LIGHT(300),
    REGULAR(400),
    MEDIUM(500),
    SEMI_BOLD(600),
    BOLD(700),
    EXTRA_BOLD(800),
    BLACK(900);

    companion object {
        fun parse(raw: String?): FyreFontWeight {
            val trimmed = raw?.trim()?.lowercase() ?: return REGULAR
            return when (trimmed) {
                "normal", "regular" -> REGULAR
                "bold" -> BOLD
                "thin", "ultralight" -> THIN
                "extralight", "extra-light" -> EXTRA_LIGHT
                "light" -> LIGHT
                "medium" -> MEDIUM
                "semibold", "semi-bold", "demibold" -> SEMI_BOLD
                "extrabold", "extra-bold", "heavy" -> EXTRA_BOLD
                "black" -> BLACK
                else -> {
                    val num = trimmed.split(Regex("\\s+")).firstOrNull()?.toIntOrNull()
                    if (num != null) entries.minByOrNull { kotlin.math.abs(it.numericValue - num) } ?: REGULAR
                    else REGULAR
                }
            }
        }
    }
}

enum class FyreFontStyle(val wireValue: String) {
    NORMAL("normal"),
    ITALIC("italic"),
    OBLIQUE("oblique");

    companion object {
        fun parse(raw: String?): FyreFontStyle = when (raw?.trim()?.lowercase()) {
            "italic" -> ITALIC
            "oblique" -> OBLIQUE
            else -> NORMAL
        }
    }
}

enum class FyreFontDisplay(val wireValue: String) {
    AUTO("auto"),
    BLOCK("block"),
    SWAP("swap"),
    FALLBACK("fallback"),
    OPTIONAL("optional");

    companion object {
        fun parse(raw: String?): FyreFontDisplay = when (raw?.trim()?.lowercase()) {
            "auto" -> AUTO
            "block" -> BLOCK
            "fallback" -> FALLBACK
            "optional" -> OPTIONAL
            else -> SWAP
        }
    }
}

data class FyreFontFaceDescriptor(
    val family: String,
    val sourceURL: String? = null,
    val weight: FyreFontWeight = FyreFontWeight.REGULAR,
    val style: FyreFontStyle = FyreFontStyle.NORMAL,
    val display: FyreFontDisplay = FyreFontDisplay.SWAP,
)

data class FyreFontFacePayload(
    val descriptor: FyreFontFaceDescriptor,
    val data: ByteArray? = null,
    val fileExtension: String? = null,
    val nodeID: FyreNodeID = 0L,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is FyreFontFacePayload) return false
        return nodeID == other.nodeID &&
            descriptor == other.descriptor &&
            fileExtension == other.fileExtension &&
            ((data == null && other.data == null) || (data != null && other.data != null && data.contentEquals(other.data)))
    }

    override fun hashCode(): Int {
        var result = nodeID.hashCode()
        result = 31 * result + descriptor.hashCode()
        result = 31 * result + (data?.contentHashCode() ?: 0)
        result = 31 * result + (fileExtension?.hashCode() ?: 0)
        return result
    }
}

// MARK: - VML §5 Head Lifecycle Templates & PWA Connection State

enum class FyreLifecycleTemplateKind(val wireValue: String) {
    LAUNCH("launch"),
    CONNECTING("connecting"),
    DISCONNECTED("disconnected"),
    ERROR("error");

    companion object {
        fun fromWireValue(raw: String?): FyreLifecycleTemplateKind? {
            val trimmed = raw?.trim() ?: return null
            return entries.firstOrNull { it.wireValue == trimmed }
        }
    }
}

enum class FyreLifecyclePresentation(val wireValue: String) {
    AUTOMATIC("automatic"),
    OVERLAY("overlay"),
    REPLACE("replace");

    companion object {
        fun fromWireValue(raw: String?): FyreLifecyclePresentation = when (raw?.trim()?.lowercase()) {
            "overlay" -> OVERLAY
            "replace" -> REPLACE
            else -> AUTOMATIC
        }
    }
}

data class FyreEnvelopeStylesheetLink(
    val href: String,
    val mediaType: String? = null,
    val mediaQuery: String? = null,
)

data class FyreEnvelopeInlineStyle(
    val mediaType: String? = null,
    val body: String,
)

data class FyreEnvelopeLifecycleTemplate(
    val kind: FyreLifecycleTemplateKind,
    val presentation: FyreLifecyclePresentation,
    val root: FyreSubtreeNode,
)

data class FyreEnvelopeResult(
    val root: FyreSubtreeNode,
    val title: String? = null,
    val stylesheetLinks: List<FyreEnvelopeStylesheetLink> = emptyList(),
    val inlineStyles: List<FyreEnvelopeInlineStyle> = emptyList(),
    val fontFaces: List<FyreFontFacePayload> = emptyList(),
    val lifecycleTemplates: List<FyreEnvelopeLifecycleTemplate> = emptyList(),
    val nextNodeID: FyreNodeID = 1L,
)

data class FyreNavigationFailure(
    val url: String,
    val message: String,
    val statusCode: Int? = null,
    val isOffline: Boolean = false,
)

sealed class FyreConnectionState {
    data object Launch : FyreConnectionState()
    data object Connecting : FyreConnectionState()
    data object Connected : FyreConnectionState()
    data class Disconnected(val reason: String? = null) : FyreConnectionState()
    data class Error(val failure: FyreNavigationFailure) : FyreConnectionState()

    val lifecycleTemplateKind: FyreLifecycleTemplateKind?
        get() = when (this) {
            Launch -> FyreLifecycleTemplateKind.LAUNCH
            Connecting -> FyreLifecycleTemplateKind.CONNECTING
            Connected -> null
            is Disconnected -> FyreLifecycleTemplateKind.DISCONNECTED
            is Error -> FyreLifecycleTemplateKind.ERROR
        }
}

data class FyreReachabilityState(
    val isConnected: Boolean,
    val isExpensive: Boolean = false,
    val isConstrained: Boolean = false,
    val interfaceKind: String = "other",
)

// MARK: - VSS 1.0 Dialect Capabilities (§9.3)

/**
 * Dialect capability manifest published by a native UI renderer to the VSS engine
 * (e.g., Crane) at session initialization for O(1) local `@supports (...)` evaluation
 * plus optional memoized signature-level probes (VSS 1.0 §9.3).
 */
class FyreDialectCapabilities(
    val dialect: String = "jetpack",
    val supportedElements: Set<String> = emptySet(),
    val supportedModifiers: Set<String> = emptySet(),
    val supportsModifierSignature: ((String) -> Boolean)? = null,
)

// MARK: - Boot-Time Dialect Manifest (crane-mock v0.2.0 / Custom Elements v2)

/** Wire schema tag identifying the [FyreControlState] payload expected by a custom VML element. */
enum class FyreControlStateSchema(val wireValue: Int) {
    NONE(0),
    TEXT(1),
    CHECKED(2),
    SELECTION(3),
    NUMERIC(4),
    DATE(5),
    MULTI_DATE(6),
    COLOR(7);

    companion object {
        fun fromWireValue(raw: Int): FyreControlStateSchema =
            entries.firstOrNull { it.wireValue == raw } ?: NONE
    }
}

/** Declarative specification of a single VML element published in a [FyreDialectManifest]. */
data class FyreElementDefinitionSpec(
    val tagName: String,
    val observedAttributes: List<String> = emptyList(),
    val formAssociated: Boolean = false,
    val controlStateSchema: FyreControlStateSchema = FyreControlStateSchema.NONE,
    val defaultAriaRole: String = "",
    val templateSlots: List<String> = emptyList(),
    val contextSpecificModifiers: Boolean = false,
    val jsProperties: List<String> = emptyList(),
    val jsMethods: List<String> = emptyList(),
    val dispatchedEvents: List<String> = emptyList(),
)

/** Boot-time dialect manifest published by a native Fyre client to Crane / `crane-mock`. */
data class FyreDialectManifest(
    val dialect: String = FyreClientProfile.DIALECT,
    val contentType: String = FyreClientProfile.MEDIA_TYPE,
    val vssMediaType: String = "text/jetpack+vss",
    val elements: List<FyreElementDefinitionSpec> = emptyList(),
    val modifiers: List<String> = emptyList(),
    val nativeFunctions: List<String> = emptyList(),
    val capabilityIds: List<String> = emptyList(),
)
