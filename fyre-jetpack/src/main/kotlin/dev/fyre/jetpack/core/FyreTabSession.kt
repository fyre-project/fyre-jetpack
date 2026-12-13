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
import dev.fyre.bridge.FyreInputEvent
import dev.fyre.bridge.FyreNavigationEvent
import dev.fyre.bridge.FyreNavigationFailure
import dev.fyre.bridge.FyreNavigationKind
import dev.fyre.bridge.FyreNodeKind
import dev.fyre.bridge.FyreTabID
import dev.fyre.bridge.FyreViewportMetrics
import dev.fyre.bridge.GeometrySnapshot
import dev.fyre.bridge.RenderCommit
import kotlinx.coroutines.launch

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
    val store: FyreNodeStore = FyreNodeStore(geometry = geometry)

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

    var activeDialog: FyreDialogRequest? by mutableStateOf(null)
        private set

    var lastNavigationFailure: FyreNavigationFailure? by mutableStateOf(null)
        private set

    var debugDiagnostics: List<FyreDebugDiagnostic> by mutableStateOf(emptyList())
        private set

    var consoleEntries: List<FyreConsoleEntry> by mutableStateOf(emptyList())
        private set

    private var historyEntriesCount = 0
    private var currentHistoryIndex = -1
    private var lastViewport: FyreViewportMetrics? = null
    private var lastCSSEnv: FyreCSSEnv? = null

    private val diagnosticsListener = FyreDiagnosticsListener { entry ->
        val updated = if (debugDiagnostics.size >= MAX_SESSION_DIAGNOSTICS) {
            debugDiagnostics.drop(1) + entry
        } else {
            debugDiagnostics + entry
        }
        debugDiagnostics = updated
    }

    init {
        FyreDiagnostics.addListener(diagnosticsListener)
    }

    internal fun dispose() {
        FyreDiagnostics.removeListener(diagnosticsListener)
    }

    private fun launchHostCall(block: suspend () -> Unit) {
        engine.scope.launch {
            try {
                block()
            } catch (_: Throwable) {
            }
        }
    }

    // ============================================================
    // Navigation & Lifecycle Actions
    // ============================================================

    fun navigate(url: String) {
        currentURL = url
        lastNavigationFailure = null
        connectionState = FyreConnectionState.Connecting
        launchHostCall { engine.host.navigate(tabID, url) }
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

    /**
     * Dismisses an uncommitted navigation failure cover when a live `<body>` is still intact
     * underneath, or traverses history backward when no body is rendered.
     */
    fun clearNavigationError() {
        lastNavigationFailure = null
        if (hasRenderedBody) {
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
    // Input & Control Dispatch
    // ============================================================

    fun activate(node: FyreNode) {
        if (node.isDisabled) return
        launchHostCall {
            engine.host.dispatchInput(tabID, FyreInputEvent.Activate(node.id))
        }
    }

    fun editControl(node: FyreNode, state: FyreControlState) {
        if (node.isDisabled) return
        node.recordOutboundEdit(state)
        launchHostCall {
            engine.host.dispatchInput(tabID, FyreInputEvent.EditControl(node.id, state))
        }
    }

    fun dispatchCustomEvent(node: FyreNode, name: String, detailJSON: String? = null) {
        launchHostCall {
            engine.host.dispatchInput(
                tabID,
                FyreInputEvent.CustomEvent(nodeID = node.id, name = name, detailJSON = detailJSON),
            )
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

    fun dispatchAttributeMutation(
        node: FyreNode,
        name: String,
        value: String?,
        eventName: String = "change",
        detailJSON: String? = null,
    ) {
        if (value == null) node.removeAttribute(name) else node.setAttribute(name, value)
        launchHostCall {
            engine.host.dispatchInput(
                tabID,
                FyreInputEvent.AttributeMutation(
                    nodeID = node.id,
                    name = name,
                    value = value,
                    eventName = eventName,
                    detailJSON = detailJSON,
                ),
            )
        }
    }

    fun respondToDialog(response: FyreDialogResponse) {
        val pending = activeDialog ?: return
        activeDialog = null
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

    // ============================================================
    // Host Delegate Handlers (invoked on engine.mainDispatcher)
    // ============================================================

    internal fun onHostCommit(commit: RenderCommit) {
        val applied = store.apply(commit)
        if (!applied) return

        val root = store.rootNode
        if (root != null) {
            val extractedHead = FyreHeadExtractor.extractHead(root, baseURL = currentURL)
            if (extractedHead.title != null) {
                currentTitle = extractedHead.title
            }
            if (extractedHead.lifecycleTemplates.isNotEmpty()) {
                engine.lifecycleTemplates.ingestHead(extractedHead, originURL = currentURL)
            }
            for (fontFace in extractedHead.fontFaces) {
                engine.fontRegistry.register(fontFace, baseURL = currentURL)
            }
            if (extractedHead.stylesheetURLs != headStyleURLs) {
                headStyleURLs = extractedHead.stylesheetURLs
            }

            val bodyPresent = detectRenderableBody(root)
            if (bodyPresent) {
                hasRenderedBody = true
                if (connectionState is FyreConnectionState.Launch ||
                    connectionState is FyreConnectionState.Connecting ||
                    connectionState is FyreConnectionState.Error
                ) {
                    lastNavigationFailure = null
                    connectionState = FyreConnectionState.Connected
                }
            }
        }
    }

    internal fun onHostNavigation(event: FyreNavigationEvent) {
        currentURL = event.url
        event.title?.takeIf { it.isNotBlank() }?.let { currentTitle = it }
        lastNavigationFailure = null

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
        activeDialog = request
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
        private val METADATA_TAGS = setOf("head", "link", "meta", "title", "script", "style", "FontFace")
    }
}
