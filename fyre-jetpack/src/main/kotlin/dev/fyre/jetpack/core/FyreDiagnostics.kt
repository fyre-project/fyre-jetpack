package dev.fyre.jetpack.core

import android.util.Log
import dev.fyre.bridge.FyreNodeID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

/** Severity level for structured Fyre runtime diagnostics. */
enum class FyreDiagnosticSeverity {
    INFO,
    WARNING,
    ERROR,
}

/** Subsystem category for structured Fyre runtime diagnostics. */
enum class FyreDiagnosticCategory {
    TAG,
    MODIFIER,
    ATTRIBUTE,
    FONT,
    LIFECYCLE,
    BRIDGE,
    CONSOLE,
    EVENT,
    NAVIGATION,
    ENVIRONMENT,
    VIEW,
}

/** Standard browser-grade diagnostic codes emitted by `:fyre-jetpack`. */
object FyreDiagnosticCode {
    const val UNKNOWN_TAG = "FYRE-TAG-001"
    const val TAG_CASING_MISMATCH = "FYRE-TAG-002"
    const val MISSING_TEMPLATE_SLOT = "FYRE-TAG-003"
    const val RESERVED_TAG = "FYRE-TAG-004"
    const val UNKNOWN_MODIFIER = "FYRE-MOD-001"
    const val INVALID_MODIFIER_ARGS = "FYRE-MOD-002"
    const val MODIFIER_ORDER_VIOLATION = "FYRE-MOD-003"
    const val MODIFIER_SYNTAX_ERROR = "FYRE-MOD-004"
    const val INVALID_ATTRIBUTE = "FYRE-ATTR-001"
    const val FONT_LOAD_FAILURE = "FYRE-FONT-001"
    const val UNSUPPORTED_FONT_FORMAT = "FYRE-FONT-002"
    const val VIEW_BUILD_ERROR = "FYRE-VIEW-001"
    const val VIEW_CONSTRAINT_WARNING = "FYRE-VIEW-002"
    const val CONSOLE_ERROR = "FYRE-CONSOLE-001"
    const val BRIDGE_ERROR = "FYRE-BRIDGE-001"
    const val LIFECYCLE_WARNING = "FYRE-LIFECYCLE-001"
    const val INVALID_EVENT_PAYLOAD = "FYRE-EVT-001"
    const val EVENT_DISPATCH_DROPPED = "FYRE-EVT-002"
    const val NAVIGATION_MODAL_STALL = "FYRE-NAV-001"
    const val NAVIGATION_STACK_DESYNC = "FYRE-NAV-002"
    const val NAVIGATION_FAILURE = "FYRE-NAV-003"
    const val MISSING_ENVIRONMENT = "FYRE-ENV-001"
    const val DEVTOOLS_ERROR = "FYRE-DEVTOOLS-001"

    /** All 23 canonical `FYRE-*` diagnostic codes defined by `client-spec v1.2.0 §11.1`. */
    val ALL_CANONICAL_CODES: Set<String> = setOf(
        UNKNOWN_TAG,
        TAG_CASING_MISMATCH,
        MISSING_TEMPLATE_SLOT,
        RESERVED_TAG,
        UNKNOWN_MODIFIER,
        INVALID_MODIFIER_ARGS,
        MODIFIER_ORDER_VIOLATION,
        MODIFIER_SYNTAX_ERROR,
        INVALID_ATTRIBUTE,
        FONT_LOAD_FAILURE,
        UNSUPPORTED_FONT_FORMAT,
        VIEW_BUILD_ERROR,
        VIEW_CONSTRAINT_WARNING,
        CONSOLE_ERROR,
        BRIDGE_ERROR,
        LIFECYCLE_WARNING,
        INVALID_EVENT_PAYLOAD,
        EVENT_DISPATCH_DROPPED,
        NAVIGATION_MODAL_STALL,
        NAVIGATION_STACK_DESYNC,
        NAVIGATION_FAILURE,
        MISSING_ENVIRONMENT,
        DEVTOOLS_ERROR,
    )
}

/** Structured diagnostic record surfaced to logs, DevTools, and debug overlays. */
data class FyreDebugDiagnostic(
    val id: Long,
    val severity: FyreDiagnosticSeverity,
    val category: FyreDiagnosticCategory,
    val code: String,
    val message: String,
    val hint: String? = null,
    val tagName: String? = null,
    val nodeID: FyreNodeID? = null,
    val timestampMs: Long = System.currentTimeMillis(),
)

/** Listener notified whenever a diagnostic is recorded. */
fun interface FyreDiagnosticsListener {
    fun onDiagnostic(diagnostic: FyreDebugDiagnostic)
}

/**
 * Browser-grade structured diagnostics bus with bounded deduplicated ring storage,
 * JVM/Robolectric-safe Android [Log] bridging, and thread-local test capture isolation.
 */
object FyreDiagnostics {
    private const val LOG_TAG = "FyreCompose"
    private const val MAX_RING_SIZE = 256
    private const val MAX_DEDUP_KEYS = 1_024
    private const val DEDUP_WINDOW_MS = 2_000L

    private val idGenerator = AtomicLong(0L)
    private val lock = Any()
    private val ring = ArrayDeque<FyreDebugDiagnostic>(MAX_RING_SIZE)
    private val dedupTimestamps = HashMap<DeduplicationKey, Long>()
    private val listeners = CopyOnWriteArrayList<FyreDiagnosticsListener>()
    private val threadCaptureSink = ThreadLocal<MutableList<FyreDebugDiagnostic>?>()

    private data class DeduplicationKey(
        val code: String,
        val message: String,
        val tagName: String?,
        val nodeID: FyreNodeID?,
    )

    /** Records a structured diagnostic, deduplicating rapid identical emissions in the global ring. */
    fun emit(
        severity: FyreDiagnosticSeverity,
        category: FyreDiagnosticCategory,
        code: String,
        message: String,
        hint: String? = null,
        tagName: String? = null,
        nodeID: FyreNodeID? = null,
    ): FyreDebugDiagnostic {
        val now = System.currentTimeMillis()
        val entry = FyreDebugDiagnostic(
            id = idGenerator.incrementAndGet(),
            severity = severity,
            category = category,
            code = code,
            message = message,
            hint = hint,
            tagName = tagName,
            nodeID = nodeID,
            timestampMs = now,
        )

        // If inside a scoped test capture, record directly into the isolated capture buffer.
        val captureBuffer = threadCaptureSink.get()
        if (captureBuffer != null) {
            captureBuffer.add(entry)
            return entry
        }

        val shouldEmit = synchronized(lock) {
            val key = DeduplicationKey(code, message, tagName, nodeID)
            val previousTime = dedupTimestamps[key]
            if (previousTime != null && (now - previousTime) < DEDUP_WINDOW_MS) {
                false
            } else {
                dedupTimestamps[key] = now
                if (dedupTimestamps.size > MAX_DEDUP_KEYS) {
                    val cutoff = now - DEDUP_WINDOW_MS
                    dedupTimestamps.entries.removeIf { it.value < cutoff }
                    while (dedupTimestamps.size > MAX_DEDUP_KEYS) {
                        val oldest = dedupTimestamps.entries.minByOrNull { it.value }?.key ?: break
                        dedupTimestamps.remove(oldest)
                    }
                }
                if (ring.size >= MAX_RING_SIZE) {
                    ring.removeFirst()
                }
                ring.addLast(entry)
                true
            }
        }

        if (shouldEmit) {
            logToAndroid(entry)
            for (listener in listeners) {
                try {
                    listener.onDiagnostic(entry)
                } catch (_: Throwable) {
                }
            }
        }
        return entry
    }

    /** Executes [block] with an isolated diagnostics sink and returns both its result and captured entries. */
    fun <T> withDiagnosticsCapture(block: () -> T): Pair<T, List<FyreDebugDiagnostic>> {
        val previous = threadCaptureSink.get()
        val buffer = mutableListOf<FyreDebugDiagnostic>()
        threadCaptureSink.set(buffer)
        return try {
            val result = block()
            result to buffer.toList()
        } finally {
            if (previous == null) {
                threadCaptureSink.remove()
            } else {
                threadCaptureSink.set(previous)
            }
        }
    }

    /** Returns a snapshot of recent global diagnostics in chronological order. */
    fun recentDiagnostics(): List<FyreDebugDiagnostic> = synchronized(lock) { ring.toList() }

    /** Clears the global diagnostics ring and deduplication window. */
    fun clear() {
        synchronized(lock) {
            ring.clear()
            dedupTimestamps.clear()
        }
    }

    fun addListener(listener: FyreDiagnosticsListener) {
        listeners.add(listener)
    }

    fun removeListener(listener: FyreDiagnosticsListener) {
        listeners.remove(listener)
    }

    // Convenience typed emitters

    fun unknownTag(tagName: String, suggestion: String? = null, nodeID: FyreNodeID? = null): FyreDebugDiagnostic {
        return if (suggestion != null) {
            emit(
                severity = FyreDiagnosticSeverity.WARNING,
                category = FyreDiagnosticCategory.TAG,
                code = FyreDiagnosticCode.TAG_CASING_MISMATCH,
                message = "Unknown element <$tagName>; VML tags are case-sensitive.",
                hint = "Did you mean <$suggestion>?",
                tagName = tagName,
                nodeID = nodeID,
            )
        } else {
            emit(
                severity = FyreDiagnosticSeverity.WARNING,
                category = FyreDiagnosticCategory.TAG,
                code = FyreDiagnosticCode.UNKNOWN_TAG,
                message = "Unknown element <$tagName>; rendering children transparently.",
                hint = "Register <$tagName> in FyreElementRegistry or check the Jetpack Compose VML catalog.",
                tagName = tagName,
                nodeID = nodeID,
            )
        }
    }

    fun unknownModifier(
        modifierName: String,
        suggestion: String? = null,
        tagName: String? = null,
        nodeID: FyreNodeID? = null,
    ): FyreDebugDiagnostic = emit(
        severity = FyreDiagnosticSeverity.WARNING,
        category = FyreDiagnosticCategory.MODIFIER,
        code = FyreDiagnosticCode.UNKNOWN_MODIFIER,
        message = "Unknown Compose modifier '$modifierName'.",
        hint = suggestion?.let { "Did you mean '$it'?" },
        tagName = tagName,
        nodeID = nodeID,
    )

    fun invalidModifierArgs(
        modifierName: String,
        detail: String,
        tagName: String? = null,
        nodeID: FyreNodeID? = null,
    ): FyreDebugDiagnostic = emit(
        severity = FyreDiagnosticSeverity.WARNING,
        category = FyreDiagnosticCategory.MODIFIER,
        code = FyreDiagnosticCode.INVALID_MODIFIER_ARGS,
        message = "Invalid arguments for modifier '$modifierName': $detail",
        tagName = tagName,
        nodeID = nodeID,
    )

    fun modifierSyntaxError(
        detail: String,
        hint: String? = null,
        tagName: String? = null,
        nodeID: FyreNodeID? = null,
    ): FyreDebugDiagnostic = emit(
        severity = FyreDiagnosticSeverity.WARNING,
        category = FyreDiagnosticCategory.MODIFIER,
        code = FyreDiagnosticCode.MODIFIER_SYNTAX_ERROR,
        message = "Modifier syntax error: $detail",
        hint = hint,
        tagName = tagName,
        nodeID = nodeID,
    )

    fun invalidAttribute(
        attributeName: String,
        rawValue: String?,
        detail: String,
        tagName: String? = null,
        nodeID: FyreNodeID? = null,
    ): FyreDebugDiagnostic = emit(
        severity = FyreDiagnosticSeverity.WARNING,
        category = FyreDiagnosticCategory.ATTRIBUTE,
        code = FyreDiagnosticCode.INVALID_ATTRIBUTE,
        message = "Invalid value '$rawValue' for attribute '$attributeName': $detail",
        tagName = tagName,
        nodeID = nodeID,
    )

    fun fontLoadFailure(
        family: String,
        detail: String,
        hint: String? = null,
    ): FyreDebugDiagnostic = emit(
        severity = FyreDiagnosticSeverity.WARNING,
        category = FyreDiagnosticCategory.FONT,
        code = FyreDiagnosticCode.FONT_LOAD_FAILURE,
        message = "Failed to load font '$family': $detail",
        hint = hint,
    )

    fun consoleError(message: String): FyreDebugDiagnostic = emit(
        severity = FyreDiagnosticSeverity.ERROR,
        category = FyreDiagnosticCategory.CONSOLE,
        code = FyreDiagnosticCode.CONSOLE_ERROR,
        message = message,
    )

    fun missingTemplateSlot(
        slotName: String,
        tagName: String? = null,
        nodeID: FyreNodeID? = null,
    ): FyreDebugDiagnostic = emit(
        severity = FyreDiagnosticSeverity.WARNING,
        category = FyreDiagnosticCategory.TAG,
        code = FyreDiagnosticCode.MISSING_TEMPLATE_SLOT,
        message = "Referenced template slot ':$slotName' was not found on <${tagName ?: "element"}>.",
        hint = "Add a direct child carrying template=\"$slotName\".",
        tagName = tagName,
        nodeID = nodeID,
    )

    fun modifierOrderViolation(
        modifierName: String,
        detail: String,
        hint: String? = null,
        tagName: String? = null,
        nodeID: FyreNodeID? = null,
    ): FyreDebugDiagnostic = emit(
        severity = FyreDiagnosticSeverity.WARNING,
        category = FyreDiagnosticCategory.MODIFIER,
        code = FyreDiagnosticCode.MODIFIER_ORDER_VIOLATION,
        message = "Modifier context/order violation for '$modifierName': $detail",
        hint = hint,
        tagName = tagName,
        nodeID = nodeID,
    )

    fun invalidEventPayload(
        eventName: String,
        detail: String,
        tagName: String? = null,
        nodeID: FyreNodeID? = null,
    ): FyreDebugDiagnostic = emit(
        severity = FyreDiagnosticSeverity.ERROR,
        category = FyreDiagnosticCategory.EVENT,
        code = FyreDiagnosticCode.INVALID_EVENT_PAYLOAD,
        message = "Invalid JSON payload for event '$eventName': $detail",
        hint = "Pass valid UTF-8 JSON (or finite primitive/map/list values) as event detail.",
        tagName = tagName,
        nodeID = nodeID,
    )

    fun eventDispatchDropped(
        eventName: String,
        reason: String,
        tagName: String? = null,
        nodeID: FyreNodeID? = null,
    ): FyreDebugDiagnostic = emit(
        severity = FyreDiagnosticSeverity.WARNING,
        category = FyreDiagnosticCategory.EVENT,
        code = FyreDiagnosticCode.EVENT_DISPATCH_DROPPED,
        message = "Event '$eventName' dropped: $reason",
        tagName = tagName,
        nodeID = nodeID,
    )

    fun missingEnvironment(
        requirement: String,
        hint: String? = null,
        tagName: String? = null,
        nodeID: FyreNodeID? = null,
    ): FyreDebugDiagnostic = emit(
        severity = FyreDiagnosticSeverity.WARNING,
        category = FyreDiagnosticCategory.ENVIRONMENT,
        code = FyreDiagnosticCode.MISSING_ENVIRONMENT,
        message = "Missing Compose environment requirement: $requirement",
        hint = hint,
        tagName = tagName,
        nodeID = nodeID,
    )

    fun viewBuildError(
        detail: String,
        tagName: String? = null,
        nodeID: FyreNodeID? = null,
    ): FyreDebugDiagnostic = emit(
        severity = FyreDiagnosticSeverity.ERROR,
        category = FyreDiagnosticCategory.VIEW,
        code = FyreDiagnosticCode.VIEW_BUILD_ERROR,
        message = "View preparation failed for <${tagName ?: "element"}>: $detail",
        hint = "Falling back to rendering children transparently so sibling views stay interactive.",
        tagName = tagName,
        nodeID = nodeID,
    )

    fun reservedTag(tagName: String): FyreDebugDiagnostic = emit(
        severity = FyreDiagnosticSeverity.ERROR,
        category = FyreDiagnosticCategory.TAG,
        code = FyreDiagnosticCode.RESERVED_TAG,
        message = "Cannot register reserved lowercase VML envelope tag <$tagName>.",
        hint = "Use a PascalCase custom element tag name (e.g., <Link>, <Title>, <Template>).",
        tagName = tagName,
    )

    fun unsupportedFontFormat(
        family: String,
        format: String,
        hint: String? = "Serve raw SFNT (.ttf, .otf, or .ttc) bytes or decode WOFF/WOFF2 in Crane.",
    ): FyreDebugDiagnostic = emit(
        severity = FyreDiagnosticSeverity.WARNING,
        category = FyreDiagnosticCategory.FONT,
        code = FyreDiagnosticCode.UNSUPPORTED_FONT_FORMAT,
        message = "Unsupported font container '$format' for font '$family'.",
        hint = hint,
    )

    fun viewConstraintWarning(
        detail: String,
        tagName: String? = null,
        nodeID: FyreNodeID? = null,
    ): FyreDebugDiagnostic = emit(
        severity = FyreDiagnosticSeverity.WARNING,
        category = FyreDiagnosticCategory.VIEW,
        code = FyreDiagnosticCode.VIEW_CONSTRAINT_WARNING,
        message = "View structural constraint exceeded: $detail",
        tagName = tagName,
        nodeID = nodeID,
    )

    fun devToolsError(detail: String, hint: String? = null): FyreDebugDiagnostic = emit(
        severity = FyreDiagnosticSeverity.WARNING,
        category = FyreDiagnosticCategory.BRIDGE,
        code = FyreDiagnosticCode.DEVTOOLS_ERROR,
        message = "DevTools error: $detail",
        hint = hint,
    )

    fun bridgeError(
        detail: String,
        hint: String? = null,
        nodeID: FyreNodeID? = null,
    ): FyreDebugDiagnostic = emit(
        severity = FyreDiagnosticSeverity.ERROR,
        category = FyreDiagnosticCategory.BRIDGE,
        code = FyreDiagnosticCode.BRIDGE_ERROR,
        message = detail,
        hint = hint,
        nodeID = nodeID,
    )

    @JvmStatic
    private fun logToAndroid(entry: FyreDebugDiagnostic) {
        val text = buildString {
            append('[').append(entry.code).append("] ")
            if (entry.tagName != null) append('<').append(entry.tagName).append("> ")
            append(entry.message)
            if (entry.hint != null) append(" (").append(entry.hint).append(')')
        }
        try {
            when (entry.severity) {
                FyreDiagnosticSeverity.INFO -> Log.i(LOG_TAG, text)
                FyreDiagnosticSeverity.WARNING -> Log.w(LOG_TAG, text)
                FyreDiagnosticSeverity.ERROR -> Log.e(LOG_TAG, text)
            }
        } catch (_: Throwable) {
        }
    }
}
