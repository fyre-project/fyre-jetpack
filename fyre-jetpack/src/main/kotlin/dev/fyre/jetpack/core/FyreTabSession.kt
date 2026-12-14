package dev.fyre.jetpack.core

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.fyre.bridge.FyreCSSEnv
import dev.fyre.bridge.FyreConnectionState
import dev.fyre.bridge.FyreConsoleLevel
import dev.fyre.bridge.FyreControlState
import dev.fyre.bridge.FyreDialogRequest
import dev.fyre.bridge.FyreDialogResponse
import dev.fyre.bridge.FyreIMEPhase
import dev.fyre.bridge.FyreInputEvent
import dev.fyre.bridge.FyreKeyModifiers
import dev.fyre.bridge.FyreNavigationEvent
import dev.fyre.bridge.FyreNavigationFailure
import dev.fyre.bridge.FyreNavigationKind
import dev.fyre.bridge.FyreNodeID
import dev.fyre.bridge.FyreNodeKind
import dev.fyre.bridge.FyreTabID
import dev.fyre.bridge.FyreViewportMetrics
import dev.fyre.bridge.GeometrySnapshot
import dev.fyre.bridge.RenderCommit
import dev.fyre.bridge.RenderOp
import dev.fyre.jetpack.navigation.NavigationCoordinator
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** Console log entry captured for a tab session. */
data class FyreConsoleEntry(
    val level: FyreConsoleLevel,
    val message: String,
    val timestampMs: Long = System.currentTimeMillis(),
)

/**
 * Live observable browser tab session bridging Jetpack Compose UI state and [FyreEngineHost].
 *
 * All UI-observed properties are Compose SnapshotState-backed so recompositions trigger cleanly
 * and deterministically on every [RenderCommit], navigation event, connection state change, or
 * dialog request.
 */
class FyreTabSession(
    val tabID: FyreTabID,
    val engine: FyreEngine,
    val geometry: GeometrySnapshot = GeometrySnapshot(),
    initialURL: String? = null,
) {
    val store: FyreNodeStore = FyreNodeStore(
        geometry = geometry,
        onSequenceGap = { _, _ -> requestResync() },
    )

    val navigation: NavigationCoordinator = NavigationCoordinator().apply {
        onUserPop = { steps -> goHistory(-steps) }
        onUserDismissSheet = { goBack() }
        onUserDismissFullScreenCover = { goBack() }
    }

    var connectionState: FyreConnectionState by mutableStateOf(
        if (initialURL.isNullOrBlank()) FyreConnectionState.Launch else FyreConnectionState.Connecting,
    )
        private set

    var currentURL: String? by mutableStateOf(initialURL)
        private set

    var currentTitle: String? by mutableStateOf(null)
        private set

    var canGoBack: Boolean by mutableStateOf(false)
        private set

    var canGoForward: Boolean by mutableStateOf(false)
        private set

    var historyDepth: Int by mutableIntStateOf(0)
        private set

    var hasRenderedBody: Boolean by mutableStateOf(false)
        private set

    var headStyleURLs: List<String> by mutableStateOf(emptyList())
        private set

    /** True when the active document `<head>` includes inline `:hover` rules or external stylesheets. */
    var hasHoverStyles: Boolean by mutableStateOf(false)
        private set

    /** FIFO queue of pending modal dialog requests (`alert`, `confirm`, `prompt`). */
    var pendingDialogs: List<FyreDialogRequest> by mutableStateOf(emptyList())
        private set

    /** Currently active dialog at the front of [pendingDialogs], or `null` when idle. */
    val activeDialog: FyreDialogRequest?
        get() = pendingDialogs.firstOrNull()

    var lastNavigationFailure: FyreNavigationFailure? by mutableStateOf(null)
        private set

    var debugDiagnostics: List<FyreDebugDiagnostic> by mutableStateOf(emptyList())
        private set

    var consoleEntries: List<FyreConsoleEntry> by mutableStateOf(emptyList())
        private set

    /** Active DevTools highlight node ID (used by `FyreNodeHighlightOverlay` in DEBUG builds). */
    var highlightedNodeID: FyreNodeID? by mutableStateOf(null)
        private set

    /** Whether this tab session is currently visible in the foreground Activity lifecycle. */
    var isVisible: Boolean by mutableStateOf(true)
        private set

    private var historyEntriesCount = 0
    private var currentHistoryIndex = -1
    private var lastCommittedURL: String? = initialURL
    private var lastViewport: FyreViewportMetrics? = null
    private var lastCSSEnv: FyreCSSEnv? = null
    private var lastReportedVisibility: Boolean? = null
    private var preResetSnapshot: FyreNodeSnapshot? = null
    private var preResetEntryKey: String? = null
    private var layoutNotifyJob: Job? = null
    private val dispatchedHeadFontFaceKeys = HashSet<String>()
    private var pendingRestoredScrollOffsets: Map<String, FyreSavedScrollOffset> = emptyMap()

    private val diagnosticsListener = FyreDiagnosticsListener { entry ->
        engine.dispatchOnMain {
            val updated = if (debugDiagnostics.size >= MAX_SESSION_DIAGNOSTICS) {
                debugDiagnostics.drop(1) + entry
            } else {
                debugDiagnostics + entry
            }
            debugDiagnostics = updated
        }
    }

    init {
        FyreDiagnostics.addListener(diagnosticsListener)
    }

    internal fun dispose() {
        layoutNotifyJob?.cancel()
        layoutNotifyJob = null
        dispatchedHeadFontFaceKeys.clear()
        pendingRestoredScrollOffsets = emptyMap()
        val dialogsToDismiss = pendingDialogs
        if (dialogsToDismiss.isNotEmpty()) {
            pendingDialogs = emptyList()
            for (req in dialogsToDismiss) {
                launchHostCall { engine.host.respondToDialog(req.id, FyreDialogResponse.Dismissed) }
            }
        }
        FyreDiagnostics.removeListener(diagnosticsListener)
        geometry.close()
    }

    private fun launchHostCall(block: suspend () -> Unit) {
        engine.scope.launch(engine.hostCallDispatcher) {
            try {
                block()
            } catch (_: Throwable) {
            }
        }
    }

    // ============================================================
    // Navigation, State Restoration & Lifecycle Actions
    // ============================================================

    fun navigate(url: String) {
        val safeUrl = SafeAttributes.sanitizeUrl(
            raw = url,
            context = FyreUrlContext.NAVIGATION,
            emitDiagnostic = true,
            attributeName = "url",
        )
        if (safeUrl == null) {
            FyreDiagnostics.emit(
                severity = FyreDiagnosticSeverity.WARNING,
                category = FyreDiagnosticCategory.NAVIGATION,
                code = FyreDiagnosticCode.NAVIGATION_FAILURE,
                message = "Rejected unsafe navigation URL '$url'.",
                hint = "Only http://, https://, relative paths, and registered app custom schemes without traversal or control characters are permitted.",
            )
            return
        }
        currentURL = safeUrl
        lastNavigationFailure = null
        connectionState = FyreConnectionState.Connecting
        launchHostCall { engine.host.navigate(tabID, safeUrl) }
    }

    fun reload() {
        lastNavigationFailure = null
        connectionState = FyreConnectionState.Connecting
        launchHostCall { engine.host.reload(tabID) }
    }

    fun goBack() {
        launchHostCall { engine.host.goBack(tabID) }
    }

    fun goForward() {
        launchHostCall { engine.host.goForward(tabID) }
    }

    fun goHistory(delta: Int) {
        launchHostCall { engine.host.goHistory(tabID, delta) }
    }

    fun popToRoot() {
        if (historyDepth > 0) {
            goHistory(-historyDepth)
        }
    }

    /** Requests a full tree resynchronization from the host (e.g. after `FYRE-BRIDGE-001` sequence gap). */
    fun requestResync() {
        launchHostCall { engine.host.requestResync(tabID) }
    }

    /** Synchronizes foreground/background visibility to the engine host (`document.visibilityState`). */
    fun setVisibility(visible: Boolean) {
        isVisible = visible
        if (lastReportedVisibility == visible) return
        lastReportedVisibility = visible
        launchHostCall { engine.host.setVisibility(tabID, visible) }
    }

    /** Sets the highlighted node ID for [FyreNodeHighlightOverlay]. */
    fun setHighlightedNode(nodeID: FyreNodeID?) {
        highlightedNodeID = nodeID
    }

    /** Captures a bounded 64 KB restorable snapshot of this tab's URL, title, and scroll offsets. */
    fun captureRestorableState(): FyreRestorableSessionState? =
        FyreRestorableSessionState.capture(this)

    /** Restores a previously captured [FyreRestorableSessionState] by navigating to its URL and scheduling scroll restoration. */
    fun restoreState(state: FyreRestorableSessionState) {
        val safeUrl = SafeAttributes.sanitizeUrl(state.currentURL, FyreUrlContext.NAVIGATION) ?: return
        state.title?.let { currentTitle = it }
        pendingRestoredScrollOffsets = state.scrollOffsets
        navigate(safeUrl)
    }

    /**
     * Dismisses an uncommitted navigation failure cover when a live `<body>` is still intact
     * underneath, or traverses history backward when no body is rendered.
     */
    fun clearNavigationError() {
        lastNavigationFailure = null
        if (hasRenderedBody) {
            lastCommittedURL?.let { currentURL = it }
            connectionState = FyreConnectionState.Connected
        } else if (canGoBack) {
            goBack()
        }
    }

    /** Retries the most recently failed navigation URL, or reloads the active session. */
    fun retryLastNavigation() {
        val failedURL = lastNavigationFailure?.url
        if (!failedURL.isNullOrBlank()) {
            navigate(failedURL)
        } else {
            val activeURL = currentURL
            if (!activeURL.isNullOrBlank()) {
                navigate(activeURL)
            } else {
                reload()
            }
        }
    }

    // ============================================================
    // Input, Binding, Key, IME & Control Dispatch
    // ============================================================

    fun activate(node: FyreNode) {
        if (node.isDisabled) {
            FyreDiagnostics.eventDispatchDropped(
                eventName = "activate",
                reason = "target node <${node.tagName}> is disabled",
                tagName = node.tagName.ifEmpty { null },
                nodeID = node.id,
            )
            return
        }
        launchHostCall {
            engine.host.dispatchInput(tabID, FyreInputEvent.Activate(node.id))
        }
    }

    fun editControl(node: FyreNode, state: FyreControlState) {
        if (node.isDisabled) {
            FyreDiagnostics.eventDispatchDropped(
                eventName = "editControl",
                reason = "target node <${node.tagName}> is disabled",
                tagName = node.tagName.ifEmpty { null },
                nodeID = node.id,
            )
            return
        }
        val editRev = node.recordOutboundEdit(state)
        launchHostCall {
            engine.host.dispatchInput(
                tabID,
                FyreInputEvent.EditControl(nodeID = node.id, state = state, editRevision = editRev),
            )
        }
    }

    fun dispatchCustomEvent(node: FyreNode, name: String, detailJSON: String? = null) {
        val trimmedName = name.trim()
        if (trimmedName.isEmpty()) {
            FyreDiagnostics.eventDispatchDropped(
                eventName = name,
                reason = "custom event name must not be empty",
                tagName = node.tagName.ifEmpty { null },
                nodeID = node.id,
            )
            return
        }
        if (detailJSON != null && !isValidJsonPayload(detailJSON)) {
            FyreDiagnostics.invalidEventPayload(
                eventName = trimmedName,
                detail = "malformed JSON string",
                tagName = node.tagName.ifEmpty { null },
                nodeID = node.id,
            )
            return
        }
        launchHostCall {
            engine.host.dispatchInput(
                tabID,
                FyreInputEvent.CustomEvent(nodeID = node.id, name = trimmedName, detailJSON = detailJSON),
            )
        }
    }

    /** Serializes [detail] to strict JSON (rejecting NaN/Infinity with `FYRE-EVT-001`) and dispatches. */
    fun dispatchCustomEvent(node: FyreNode, name: String, detail: Map<String, Any?>) {
        val serialized = serializeDetailMapStrictly(detail)
        if (serialized == null) {
            FyreDiagnostics.invalidEventPayload(
                eventName = name,
                detail = "detail map contains non-finite numbers or non-JSON values",
                tagName = node.tagName.ifEmpty { null },
                nodeID = node.id,
            )
            return
        }
        dispatchCustomEvent(node = node, name = name, detailJSON = serialized)
    }

    fun dispatchKey(
        node: FyreNode?,
        key: String,
        code: String = key,
        isDown: Boolean = true,
        modifiers: FyreKeyModifiers = FyreKeyModifiers.NONE,
    ) {
        if (node?.isDisabled == true) {
            FyreDiagnostics.eventDispatchDropped(
                eventName = "key",
                reason = "target node <${node.tagName}> is disabled",
                tagName = node.tagName.ifEmpty { null },
                nodeID = node.id,
            )
            return
        }
        launchHostCall {
            engine.host.dispatchInput(
                tabID,
                FyreInputEvent.Key(
                    nodeID = node?.id,
                    key = key,
                    code = code,
                    isDown = isDown,
                    modifiers = modifiers,
                ),
            )
        }
    }

    fun dispatchIME(node: FyreNode, phase: FyreIMEPhase, text: String) {
        if (node.isDisabled) {
            FyreDiagnostics.eventDispatchDropped(
                eventName = "ime",
                reason = "target node <${node.tagName}> is disabled",
                tagName = node.tagName.ifEmpty { null },
                nodeID = node.id,
            )
            return
        }
        launchHostCall {
            engine.host.dispatchInput(tabID, FyreInputEvent.IME(nodeID = node.id, phase = phase, text = text))
        }
    }

    fun dispatchHover(node: FyreNode, isHovering: Boolean) {
        launchHostCall {
            engine.host.dispatchInput(tabID, FyreInputEvent.Hover(node.id, isHovering))
        }
    }

    fun dispatchFocus(node: FyreNode?) {
        launchHostCall {
            engine.host.dispatchInput(tabID, FyreInputEvent.Focus(node?.id))
        }
    }

    fun respondToDialog(response: FyreDialogResponse) {
        val pending = pendingDialogs.firstOrNull() ?: return
        pendingDialogs = pendingDialogs.drop(1)
        launchHostCall { engine.host.respondToDialog(pending.id, response) }
    }

    fun setViewport(metrics: FyreViewportMetrics) {
        if (lastViewport == metrics) return
        lastViewport = metrics
        geometry.updateViewport(metrics)
        launchHostCall { engine.host.setViewport(tabID, metrics) }
    }

    fun setCSSEnv(env: FyreCSSEnv) {
        if (lastCSSEnv == env) return
        lastCSSEnv = env
        launchHostCall { engine.host.setCSSEnv(tabID, env) }
    }

    fun notifyLayoutUpdated() {
        launchHostCall { engine.host.notifyLayoutUpdated(tabID) }
    }

    /** Coalesces rapid `onGloballyPositioned` geometry updates into a single batched layout notification. */
    fun scheduleLayoutUpdatedNotification() {
        if (layoutNotifyJob?.isActive == true) return
        layoutNotifyJob = engine.scope.launch(engine.hostCallDispatcher) {
            delay(LAYOUT_BATCH_DEBOUNCE_MS)
            try {
                engine.host.notifyLayoutUpdated(tabID)
            } catch (_: Throwable) {
            }
        }
    }

    // ============================================================
    // Host Delegate Handlers (invoked on engine.mainDispatcher)
    // ============================================================

    internal fun onHostCommit(commit: RenderCommit) {
        // Capture outgoing snapshot immediately before ResetDocument replaces the live tree.
        val isDocumentReset = commit.ops.any { it is RenderOp.ResetDocument }
        if (isDocumentReset) {
            dispatchedHeadFontFaceKeys.clear()
            if (navigation.maxSnapshots > 0) {
                val currentRoot = store.rootNode
                if (currentRoot != null) {
                    preResetSnapshot = currentRoot.frozenSnapshot()
                    preResetEntryKey = navigation.activeCommittedEntryKey ?: navigation.activeEntryKey
                }
            }
        }

        val applied = store.apply(commit)
        if (!applied) {
            preResetSnapshot = null
            preResetEntryKey = null
            return
        }

        val root = store.rootNode
        if (root != null) {
            val extractedHead = FyreHeadExtractor.extractHead(root, baseURL = currentURL)
            if (extractedHead.title != null) {
                currentTitle = extractedHead.title
            }
            if (extractedHead.lifecycleTemplates.isNotEmpty()) {
                engine.lifecycleTemplates.ingestHeadAsync(
                    extracted = extractedHead,
                    originURL = currentURL,
                    scope = engine.scope,
                    ioDispatcher = engine.ioDispatcher,
                )
            }
            if (extractedHead.fontFaceEntries.isNotEmpty()) {
                val baseUrlSnapshot = currentURL
                for ((nodeID, fontFace) in extractedHead.fontFaceEntries) {
                    val fontKey = "$nodeID|${fontFace.family}|${fontFace.sourceURL}|${fontFace.weight.numericValue}|${fontFace.style.wireValue}"
                    if (dispatchedHeadFontFaceKeys.add(fontKey)) {
                        engine.scope.launch {
                            val loaded = engine.fontRegistry.loadNow(fontFace, baseURL = baseUrlSnapshot)
                            val targetNode = store.node(nodeID) ?: return@launch
                            val detail = JSONObject().apply {
                                put("family", fontFace.family)
                                put("src", fontFace.sourceURL ?: "")
                                put("status", if (loaded) "loaded" else "error")
                            }.toString()
                            dispatchCustomEvent(targetNode, if (loaded) "load" else "error", detail)
                        }
                    }
                }
            } else {
                for (fontFace in extractedHead.fontFaces) {
                    engine.fontRegistry.register(fontFace, baseURL = currentURL)
                }
            }
            if (extractedHead.stylesheetURLs != headStyleURLs) {
                headStyleURLs = extractedHead.stylesheetURLs
            }
            val nextHover = extractedHead.hasInlineHoverStyles
            if (hasHoverStyles != nextHover) {
                hasHoverStyles = nextHover
            }

            val bodyPresent = detectRenderableBody(root)
            if (bodyPresent) {
                hasRenderedBody = true
                if (lastCommittedURL == null && !currentURL.isNullOrBlank()) {
                    lastCommittedURL = currentURL
                }
                if (connectionState is FyreConnectionState.Launch ||
                    connectionState is FyreConnectionState.Connecting ||
                    connectionState is FyreConnectionState.Error
                ) {
                    lastNavigationFailure = null
                    connectionState = FyreConnectionState.Connected
                }
                if (pendingRestoredScrollOffsets.isNotEmpty()) {
                    val toRestore = pendingRestoredScrollOffsets
                    pendingRestoredScrollOffsets = emptyMap()
                    for ((key, offset) in toRestore) {
                        val target = if (key.startsWith("node:")) {
                            key.removePrefix("node:").toLongOrNull()?.let { store.node(it) }
                        } else {
                            store.nodeByExplicitID(key)
                        }
                        if (target != null) {
                            geometry.updateScrollMetrics(
                                nodeID = target.id,
                                metrics = dev.fyre.bridge.FyreScrollMetrics(
                                    scrollX = offset.sanitizedX,
                                    scrollY = offset.sanitizedY,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }

    internal fun onHostNavigation(event: FyreNavigationEvent) {
        currentURL = event.url
        lastCommittedURL = event.url
        event.title?.takeIf { it.isNotBlank() }?.let { currentTitle = it }
        lastNavigationFailure = null

        val outgoingSnap = preResetSnapshot
        val outgoingKey = preResetEntryKey
        preResetSnapshot = null
        preResetEntryKey = null

        if (outgoingSnap != null) {
            navigation.handleNavigationEvent(
                event = event,
                outgoingSnapshot = outgoingSnap,
                outgoingEntryKey = outgoingKey,
            )
        } else {
            navigation.handleNavigationEvent(event = event, currentRoot = store.rootNode)
        }

        when (event.kind) {
            FyreNavigationKind.COMMITTED -> {
                val targetIdx = event.entryIndex.coerceAtLeast(0)
                if (targetIdx > currentHistoryIndex) {
                    historyEntriesCount = targetIdx + 1
                } else {
                    historyEntriesCount = maxOf(historyEntriesCount, targetIdx + 1)
                }
                currentHistoryIndex = targetIdx
            }

            FyreNavigationKind.SAME_DOCUMENT_PUSH -> {
                val targetIdx = event.entryIndex.coerceAtLeast(currentHistoryIndex + 1)
                currentHistoryIndex = targetIdx
                historyEntriesCount = targetIdx + 1
            }

            FyreNavigationKind.SAME_DOCUMENT_REPLACE -> {
                currentHistoryIndex = event.entryIndex.coerceAtLeast(0)
                historyEntriesCount = maxOf(historyEntriesCount, currentHistoryIndex + 1)
            }

            FyreNavigationKind.SAME_DOCUMENT_TRAVERSE -> {
                currentHistoryIndex = event.entryIndex.coerceAtLeast(0)
                historyEntriesCount = maxOf(historyEntriesCount, currentHistoryIndex + 1)
            }
        }

        historyDepth = currentHistoryIndex.coerceAtLeast(0)
        canGoBack = currentHistoryIndex > 0
        canGoForward = currentHistoryIndex >= 0 && currentHistoryIndex + 1 < historyEntriesCount
    }

    internal fun onHostDialogRequest(request: FyreDialogRequest) {
        if (pendingDialogs.any { it.id == request.id }) return
        pendingDialogs = pendingDialogs + request
    }

    internal fun onHostConsole(level: FyreConsoleLevel, message: String) {
        val entry = FyreConsoleEntry(level = level, message = message)
        consoleEntries = if (consoleEntries.size >= MAX_CONSOLE_ENTRIES) {
            consoleEntries.drop(1) + entry
        } else {
            consoleEntries + entry
        }
    }

    internal fun onHostNavigationFailure(failure: FyreNavigationFailure) {
        lastNavigationFailure = failure
        connectionState = if (failure.isOffline) {
            FyreConnectionState.Disconnected(reason = failure.message)
        } else {
            FyreConnectionState.Error(failure)
        }
        FyreDiagnostics.emit(
            severity = FyreDiagnosticSeverity.ERROR,
            category = FyreDiagnosticCategory.NAVIGATION,
            code = FyreDiagnosticCode.NAVIGATION_FAILURE,
            message = "Navigation failed for '${failure.url}': ${failure.message}",
            hint = "Verify the route is registered/reachable and returns valid VML.",
        )
    }

    internal fun onHostConnectionStateChanged(state: FyreConnectionState) {
        connectionState = state
        when (state) {
            is FyreConnectionState.Error -> lastNavigationFailure = state.failure
            FyreConnectionState.Connected -> lastNavigationFailure = null
            else -> Unit
        }
    }

    private fun detectRenderableBody(root: FyreNode): Boolean {
        val envelope = when {
            root.kind == FyreNodeKind.DOCUMENT -> root.children.firstOrNull {
                it.kind == FyreNodeKind.ELEMENT && it.tagName == "vml"
            } ?: root

            else -> root
        }
        if (envelope.kind == FyreNodeKind.ELEMENT && envelope.tagName == "vml") {
            val body = envelope.children.firstOrNull { it.kind == FyreNodeKind.ELEMENT && it.tagName == "body" }
            if (body != null) return body.renderableNonTemplateChildren().isNotEmpty()
        }
        return envelope.renderableNonTemplateChildren().any {
            it.tagName !in METADATA_TAGS
        }
    }

    companion object {
        private const val MAX_SESSION_DIAGNOSTICS = 128
        private const val MAX_CONSOLE_ENTRIES = 256
        private const val LAYOUT_BATCH_DEBOUNCE_MS = 16L
        private val METADATA_TAGS = setOf("head", "link", "meta", "title", "script", "style", "FontFace")

        internal fun isValidJsonPayload(raw: String): Boolean {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return false
            return try {
                val tokener = JSONTokener(trimmed)
                val first = tokener.nextValue()
                if (first == null) return false
                // Reject trailing garbage after the root JSON value.
                while (tokener.more()) {
                    val ch = tokener.next()
                    if (ch != '\u0000' && !ch.isWhitespace()) return false
                }
                true
            } catch (_: Throwable) {
                false
            }
        }

        internal fun serializeDetailMapStrictly(map: Map<String, Any?>): String? {
            fun convertValue(value: Any?): Any? = when (value) {
                null -> JSONObject.NULL
                is Boolean, is String, is Int, is Long, is Short, is Byte -> value
                is Double -> if (value.isFinite()) value else return null
                is Float -> if (value.isFinite()) value.toDouble() else return null
                is Map<*, *> -> {
                    val obj = JSONObject()
                    for ((k, v) in value) {
                        val key = k as? String ?: return null
                        val converted = convertValue(v) ?: return null
                        obj.put(key, converted)
                    }
                    obj
                }

                is Iterable<*> -> {
                    val arr = JSONArray()
                    for (item in value) {
                        val converted = convertValue(item) ?: return null
                        arr.put(converted)
                    }
                    arr
                }

                else -> return null
            }

            val root = convertValue(map) as? JSONObject ?: return null
            return root.toString()
        }
    }
}
