package dev.fyre.bridge

import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** Errors raised by [ProgrammaticMockHost] lifecycle operations. */
sealed class ProgrammaticMockHostException(message: String) : IllegalStateException(message) {
    class HostShutDown :
        ProgrammaticMockHostException("ProgrammaticMockHost has been shut down; call start() before creating new tabs.")
}

/**
 * Tier 1 deterministic mock implementation of [FyreEngineHost] for unit and integration tests.
 *
 * Records every incoming host call behind a [ReentrantLock] and delivers delegate callbacks
 * deterministically through a serialized FIFO queue without holding the lock during callbacks.
 */
class ProgrammaticMockHost : FyreEngineHost {
    data class RecordedInput(
        val tabID: FyreTabID,
        val event: FyreInputEvent,
    )

    sealed class NavigationAction {
        data class Navigate(val url: String) : NavigationAction()
        data object Reload : NavigationAction()
        data object GoBack : NavigationAction()
        data object GoForward : NavigationAction()
    }

    data class RecordedNavigation(
        val tabID: FyreTabID,
        val action: NavigationAction,
    )

    data class RecordedDialogResponse(
        val requestID: Long,
        val response: FyreDialogResponse,
    )

    sealed class LifecycleEvent {
        data object HostStart : LifecycleEvent()
        data class DevToolsStart(val options: FyreDevToolsOptions) : LifecycleEvent()
        data object DevToolsStop : LifecycleEvent()
        data object HostShutdown : LifecycleEvent()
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

    private val lock = ReentrantLock()
    private var hostDelegate: FyreHostDelegate? = null
    private var customImageFetcher: FyreImageResourceFetcher? = null
    private var customFontFetcher: FyreFontResourceFetcher? = null
    private var stubDevToolsInfo: FyreDevToolsInfo? = null
    private var stubDevToolsStartError: Throwable? = null
    private var started: Boolean = false
    private var shutDown: Boolean = false
    private var nextTabID: FyreTabID = 1L
    private val tabOrder = mutableListOf<FyreTabID>()
    private val openTabSet = HashSet<FyreTabID>()
    private val initialURLs = HashMap<FyreTabID, String>()
    private val geometrySnapshots = HashMap<FyreTabID, GeometrySnapshot>()
    private val nextSequenceByTab = HashMap<FyreTabID, Long>()
    private val visibilityByTab = HashMap<FyreTabID, Boolean>()
    private val viewportByTab = HashMap<FyreTabID, FyreViewportMetrics>()
    private val cssEnvByTab = HashMap<FyreTabID, FyreCSSEnv>()

    private val inputs = mutableListOf<RecordedInput>()
    private val navigations = mutableListOf<RecordedNavigation>()
    private val dialogResponsesList = mutableListOf<RecordedDialogResponse>()
    private val devToolsStarts = mutableListOf<FyreDevToolsOptions>()
    private var devToolsStops: Int = 0
    private val lifecycle = mutableListOf<LifecycleEvent>()
    private var resyncRequests: Int = 0
    private var layoutUpdates: Int = 0
    private val preferencesList = mutableListOf<FyreUserPreferences>()
    private val clientProfilesList = mutableListOf<FyreClientProfile>()
    private val reachabilityList = mutableListOf<FyreReachabilityState>()
    private var currentDialectCapabilities: FyreDialectCapabilities? = null
    private var dialectCapabilitiesUpdates: Int = 0
    private val memoryPressures = mutableListOf<FyreMemoryPressureLevel>()
    private var storageFlushes: Int = 0
    private val capabilities = HashMap<String, FyreCapabilityProvider>()

    private val pendingDeliveries = ArrayDeque<DeliveryEvent>()
    private var isDelivering: Boolean = false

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

    fun setStubDevToolsInfo(info: FyreDevToolsInfo?) {
        lock.withLock { stubDevToolsInfo = info }
    }

    fun setStubDevToolsStartError(error: Throwable?) {
        lock.withLock { stubDevToolsStartError = error }
    }

    override suspend fun start() {
        lock.withLock {
            started = true
            shutDown = false
            lifecycle.add(LifecycleEvent.HostStart)
        }
    }

    override suspend fun startDevTools(options: FyreDevToolsOptions): FyreDevToolsInfo? = lock.withLock {
        if (shutDown) throw ProgrammaticMockHostException.HostShutDown()
        devToolsStarts.add(options)
        lifecycle.add(LifecycleEvent.DevToolsStart(options))
        stubDevToolsStartError?.let { throw it }
        stubDevToolsInfo?.let { return@withLock it }
        val effectivePort = if (options.port == 0) 9222 else options.port
        val inspectorURL = "ws://${options.host}:$effectivePort/devtools/browser/mock"
        val mcpURL = if (options.enableMCP) {
            val effectiveMcpPort = if (options.mcpPort == 0) 9223 else options.mcpPort
            "http://${options.host}:$effectiveMcpPort/mcp"
        } else {
            null
        }
        FyreDevToolsInfo(
            inspectorURL = inspectorURL,
            frontendURL = "http://${options.host}:$effectivePort/json",
            mcpURL = mcpURL,
            port = effectivePort,
        )
    }

    override suspend fun stopDevTools() {
        lock.withLock {
            devToolsStops += 1
            lifecycle.add(LifecycleEvent.DevToolsStop)
        }
    }

    override suspend fun shutdown() {
        lock.withLock {
            started = false
            shutDown = true
            lifecycle.add(LifecycleEvent.HostShutdown)
            tabOrder.clear()
            openTabSet.clear()
            initialURLs.clear()
            geometrySnapshots.clear()
            nextSequenceByTab.clear()
            visibilityByTab.clear()
            viewportByTab.clear()
            cssEnvByTab.clear()
            capabilities.clear()
            pendingDeliveries.clear()
        }
    }

    override suspend fun createTab(initialURL: String?, geometry: GeometrySnapshot): FyreTabID = lock.withLock {
        if (shutDown) throw ProgrammaticMockHostException.HostShutDown()
        var candidate = if (nextTabID <= 0L) 1L else nextTabID
        while (candidate in openTabSet) {
            candidate = if (candidate == Long.MAX_VALUE) 1L else candidate + 1L
        }
        nextTabID = if (candidate == Long.MAX_VALUE) 1L else candidate + 1L
        tabOrder.add(candidate)
        openTabSet.add(candidate)
        if (initialURL != null) initialURLs[candidate] = initialURL
        geometrySnapshots[candidate] = geometry
        nextSequenceByTab[candidate] = 1L
        candidate
    }

    override suspend fun closeTab(tabID: FyreTabID) {
        lock.withLock {
            tabOrder.removeAll { it == tabID }
            openTabSet.remove(tabID)
            initialURLs.remove(tabID)
            geometrySnapshots.remove(tabID)
            nextSequenceByTab.remove(tabID)
            visibilityByTab.remove(tabID)
            viewportByTab.remove(tabID)
            cssEnvByTab.remove(tabID)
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
        lock.withLock {
            if (!shutDown && tabID in openTabSet) {
                navigations.add(RecordedNavigation(tabID, NavigationAction.Navigate(url)))
            }
        }
    }

    override suspend fun reload(tabID: FyreTabID) {
        lock.withLock {
            if (!shutDown && tabID in openTabSet) {
                navigations.add(RecordedNavigation(tabID, NavigationAction.Reload))
            }
        }
    }

    override suspend fun goBack(tabID: FyreTabID) {
        lock.withLock {
            if (!shutDown && tabID in openTabSet) {
                navigations.add(RecordedNavigation(tabID, NavigationAction.GoBack))
            }
        }
    }

    override suspend fun goForward(tabID: FyreTabID) {
        lock.withLock {
            if (!shutDown && tabID in openTabSet) {
                navigations.add(RecordedNavigation(tabID, NavigationAction.GoForward))
            }
        }
    }

    override suspend fun requestResync(tabID: FyreTabID) {
        lock.withLock {
            if (!shutDown && tabID in openTabSet) resyncRequests += 1
        }
    }

    override suspend fun dispatchInput(tabID: FyreTabID, event: FyreInputEvent) {
        lock.withLock {
            if (!shutDown && tabID in openTabSet) inputs.add(RecordedInput(tabID, event))
        }
    }

    override suspend fun respondToDialog(requestID: Long, response: FyreDialogResponse) {
        lock.withLock {
            if (!shutDown) dialogResponsesList.add(RecordedDialogResponse(requestID, response))
        }
    }

    override suspend fun notifyLayoutUpdated(tabID: FyreTabID) {
        lock.withLock {
            if (!shutDown && tabID in openTabSet) layoutUpdates += 1
        }
    }

    override suspend fun setVisibility(tabID: FyreTabID, visible: Boolean) {
        lock.withLock {
            if (!shutDown && tabID in openTabSet) visibilityByTab[tabID] = visible
        }
    }

    override suspend fun setViewport(tabID: FyreTabID, metrics: FyreViewportMetrics) {
        lock.withLock {
            if (!shutDown && tabID in openTabSet) viewportByTab[tabID] = metrics
        }
    }

    override suspend fun setCSSEnv(tabID: FyreTabID, env: FyreCSSEnv) {
        lock.withLock {
            if (!shutDown && tabID in openTabSet) cssEnvByTab[tabID] = env
        }
    }

    override suspend fun setPreferences(preferences: FyreUserPreferences) {
        lock.withLock {
            if (!shutDown) preferencesList.add(preferences)
        }
    }

    override suspend fun setClientProfile(profile: FyreClientProfile) {
        lock.withLock {
            if (!shutDown) clientProfilesList.add(profile)
        }
    }

    override suspend fun setNetworkReachability(reachability: FyreReachabilityState) {
        lock.withLock {
            if (!shutDown) reachabilityList.add(reachability)
        }
    }

    override suspend fun setDialectCapabilities(capabilities: FyreDialectCapabilities) {
        lock.withLock {
            if (!shutDown) {
                currentDialectCapabilities = capabilities
                dialectCapabilitiesUpdates += 1
            }
        }
    }

    override suspend fun notifyMemoryPressure(level: FyreMemoryPressureLevel) {
        lock.withLock {
            if (!shutDown) memoryPressures.add(level)
        }
    }

    override suspend fun flushStorage() {
        lock.withLock {
            if (!shutDown) storageFlushes += 1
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

    // MARK: - Recorded State Inspection

    val isStarted: Boolean get() = lock.withLock { started }
    val isShutdown: Boolean get() = lock.withLock { shutDown }
    val recordedInputs: List<RecordedInput> get() = lock.withLock { inputs.toList() }
    val recordedNavigations: List<RecordedNavigation> get() = lock.withLock { navigations.toList() }
    val recordedDialogResponses: List<RecordedDialogResponse> get() = lock.withLock { dialogResponsesList.toList() }
    val recordedDevToolsStarts: List<FyreDevToolsOptions> get() = lock.withLock { devToolsStarts.toList() }
    val devToolsStopCount: Int get() = lock.withLock { devToolsStops }
    val lifecycleTrace: List<LifecycleEvent> get() = lock.withLock { lifecycle.toList() }
    val resyncRequestCount: Int get() = lock.withLock { resyncRequests }
    val layoutUpdateCount: Int get() = lock.withLock { layoutUpdates }
    val preferencesHistory: List<FyreUserPreferences> get() = lock.withLock { preferencesList.toList() }
    val clientProfileHistory: List<FyreClientProfile> get() = lock.withLock { clientProfilesList.toList() }
    val recordedReachabilityStates: List<FyreReachabilityState> get() = lock.withLock { reachabilityList.toList() }
    val dialectCapabilities: FyreDialectCapabilities? get() = lock.withLock { currentDialectCapabilities }
    val dialectCapabilitiesUpdateCount: Int get() = lock.withLock { dialectCapabilitiesUpdates }
    val memoryPressureEvents: List<FyreMemoryPressureLevel> get() = lock.withLock { memoryPressures.toList() }
    val flushStorageCount: Int get() = lock.withLock { storageFlushes }
    val registeredCapabilities: Map<String, FyreCapabilityProvider> get() = lock.withLock { capabilities.toMap() }
    val openTabs: List<FyreTabID> get() = lock.withLock { tabOrder.toList() }

    fun initialURL(tabID: FyreTabID): String? = lock.withLock { initialURLs[tabID] }
    fun visibility(tabID: FyreTabID): Boolean? = lock.withLock { visibilityByTab[tabID] }
    fun viewport(tabID: FyreTabID): FyreViewportMetrics? = lock.withLock { viewportByTab[tabID] }
    fun cssEnv(tabID: FyreTabID): FyreCSSEnv? = lock.withLock { cssEnvByTab[tabID] }
    fun geometrySnapshot(tabID: FyreTabID): GeometrySnapshot? = lock.withLock { geometrySnapshots[tabID] }

    fun resetRecordings() {
        lock.withLock {
            inputs.clear()
            navigations.clear()
            dialogResponsesList.clear()
            devToolsStarts.clear()
            devToolsStops = 0
            lifecycle.clear()
            resyncRequests = 0
            layoutUpdates = 0
            preferencesList.clear()
            clientProfilesList.clear()
            reachabilityList.clear()
            dialectCapabilitiesUpdates = 0
            memoryPressures.clear()
            storageFlushes = 0
        }
    }

    // MARK: - Test Driving Helpers

    fun emitCommit(commit: RenderCommit) {
        val shouldDrain = lock.withLock {
            if (shutDown || commit.tabID !in openTabSet) {
                false
            } else {
                advanceNextSequenceLocked(commit.tabID, commit.sequence)
                enqueueDeliveryLocked(DeliveryEvent.Commit(commit))
            }
        }
        if (shouldDrain) drainDeliveriesLoop()
    }

    fun emitOps(
        tabID: FyreTabID,
        ops: List<RenderOp>,
        sequence: Long? = null,
        styleTable: List<String> = emptyList(),
    ): RenderCommit {
        var commit = RenderCommit(tabID = tabID, sequence = 0L, ops = emptyList())
        val shouldDrain = lock.withLock {
            if (shutDown || tabID !in openTabSet) {
                false
            } else {
                val seq = if (sequence != null) {
                    advanceNextSequenceLocked(tabID, sequence)
                    sequence
                } else {
                    val cur = nextSequenceByTab[tabID] ?: 1L
                    val allocated = if (cur <= 0L) 1L else cur
                    nextSequenceByTab[tabID] = if (allocated == Long.MAX_VALUE) 1L else allocated + 1L
                    allocated
                }
                commit = RenderCommit(tabID = tabID, sequence = seq, ops = ops, styleTable = styleTable)
                enqueueDeliveryLocked(DeliveryEvent.Commit(commit))
            }
        }
        if (shouldDrain) drainDeliveriesLoop()
        return commit
    }

    fun emitNavigation(event: FyreNavigationEvent) {
        val shouldDrain = lock.withLock {
            if (shutDown || event.tabID !in openTabSet) {
                false
            } else {
                enqueueDeliveryLocked(DeliveryEvent.Navigation(event))
            }
        }
        if (shouldDrain) drainDeliveriesLoop()
    }

    fun emitDialog(request: FyreDialogRequest) {
        val shouldDrain = lock.withLock {
            if (shutDown || request.tabID !in openTabSet) {
                false
            } else {
                enqueueDeliveryLocked(DeliveryEvent.Dialog(request))
            }
        }
        if (shouldDrain) drainDeliveriesLoop()
    }

    fun emitConsole(level: FyreConsoleLevel, message: String) {
        val shouldDrain = lock.withLock {
            if (shutDown) false else enqueueDeliveryLocked(DeliveryEvent.Console(level, message))
        }
        if (shouldDrain) drainDeliveriesLoop()
    }

    fun emitNavigationFailure(tabID: FyreTabID, url: String, errorDescription: String) {
        emitNavigationFailure(
            tabID = tabID,
            failure = FyreNavigationFailure(
                url = url,
                message = errorDescription,
                statusCode = null,
                isOffline = false,
            ),
        )
    }

    fun emitNavigationFailure(tabID: FyreTabID, failure: FyreNavigationFailure) {
        val shouldDrain = lock.withLock {
            if (shutDown || tabID !in openTabSet) {
                false
            } else {
                enqueueDeliveryLocked(DeliveryEvent.NavigationFailure(tabID, failure))
            }
        }
        if (shouldDrain) drainDeliveriesLoop()
    }

    fun emitConnectionState(tabID: FyreTabID, state: FyreConnectionState) {
        val shouldDrain = lock.withLock {
            if (shutDown || tabID !in openTabSet) {
                false
            } else {
                enqueueDeliveryLocked(DeliveryEvent.ConnectionState(tabID, state))
            }
        }
        if (shouldDrain) drainDeliveriesLoop()
    }

    fun emitFontFace(payload: FyreFontFacePayload) {
        val shouldDrain = lock.withLock {
            if (shutDown) false else enqueueDeliveryLocked(DeliveryEvent.FontFace(payload))
        }
        if (shouldDrain) drainDeliveriesLoop()
    }

    // MARK: - Internal Delivery & Sequence Helpers

    private fun advanceNextSequenceLocked(tabID: FyreTabID, afterSequence: Long) {
        if (afterSequence == Long.MAX_VALUE) {
            nextSequenceByTab[tabID] = 1L
        } else {
            val next = afterSequence + 1L
            val existing = nextSequenceByTab[tabID]
            if (existing == null || next > existing) {
                nextSequenceByTab[tabID] = next
            }
        }
    }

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
