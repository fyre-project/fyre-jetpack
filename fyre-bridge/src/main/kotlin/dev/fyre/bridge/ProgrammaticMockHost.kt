package dev.fyre.bridge

import java.io.Closeable
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** Errors raised by [ProgrammaticMockHost] lifecycle operations. */
sealed class ProgrammaticMockHostException(message: String) : IllegalStateException(message) {
    class HostShutDown :
        ProgrammaticMockHostException("ProgrammaticMockHost has been shut down; call start() before creating new tabs.")
}

/**
 * Tier 1 deterministic mock implementation of [FyreEngineHost] for unit and integration tests,
 * backed by the shared Zig 0.16.0 `crane-mock` native library (`HOST_MODE_PROGRAMMATIC`) via JNI.
 */
class ProgrammaticMockHost : FyreEngineHost, Closeable {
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

    private class DelegateState {
        val lock = ReentrantLock()
        var hostDelegate: FyreHostDelegate? = null
        var shutDown: Boolean = false
        var capabilityHook: ((String, String, ByteArray) -> ByteArray?)? = null
        var nativeFunctionHook: ((FyreTabID, FyreNodeID, String, ByteArray) -> ByteArray?)? = null
    }

    private val delegateState = DelegateState()
    private val lock: ReentrantLock get() = delegateState.lock
    private val handleRef: AtomicLong
    private val cleanable: NativeResourceCleaner.CleanableRef
    private val capabilityHookCallback: NativeCapabilityHookCallback
    private val nativeFunctionHookCallback: NativeFunctionHookCallback

    private var customImageFetcher: FyreImageResourceFetcher? = null
    private var customFontFetcher: FyreFontResourceFetcher? = null
    private var stubDevToolsInfo: FyreDevToolsInfo? = null
    private var stubDevToolsStartError: Throwable? = null
    private var shutDownLocal: Boolean = false

    private val initialURLs = HashMap<FyreTabID, String>()
    private val geometrySnapshots = HashMap<FyreTabID, GeometrySnapshot>()
    private val nextSequenceByTab = HashMap<FyreTabID, Long>()
    private val visibilityByTab = HashMap<FyreTabID, Boolean>()
    private val viewportByTab = HashMap<FyreTabID, FyreViewportMetrics>()
    private val cssEnvByTab = HashMap<FyreTabID, FyreCSSEnv>()

    private val devToolsStarts = mutableListOf<FyreDevToolsOptions>()
    private var devToolsStops: Int = 0
    private val lifecycle = mutableListOf<LifecycleEvent>()
    private var currentDialectCapabilities: FyreDialectCapabilities? = null
    private var dialectCapabilitiesUpdates: Int = 0
    private val capabilities = HashMap<String, FyreCapabilityProvider>()
    private val recordedPrefFontScales = mutableListOf<Double>()

    // Baselines for resetRecordings() over native recorded logs.
    private var inputsOffset: Int = 0
    private var navsOffset: Int = 0
    private var dialogsOffset: Int = 0
    private var profilesOffset: Int = 0
    private var reachabilityOffset: Int = 0
    private var prefsOffset: Int = 0
    private var memoryOffset: Int = 0
    private var resyncOffset: Long = 0L
    private var layoutOffset: Long = 0L
    private var flushOffset: Long = 0L

    init {
        val shared = delegateState
        val eventCallback = NativeEventCallback { kind, tabId, payload ->
            val currentDelegate = shared.lock.withLock { shared.hostDelegate } ?: return@NativeEventCallback
            when (kind) {
                NativeCraneMock.EVENT_RENDER_COMMIT ->
                    currentDelegate.hostDidEmitCommit(CraneWireCodec.decodeRenderCommit(payload))

                NativeCraneMock.EVENT_NAVIGATION ->
                    currentDelegate.hostDidEmitNavigation(CraneWireCodec.decodeNavigationEvent(payload))

                NativeCraneMock.EVENT_DIALOG_REQUEST ->
                    currentDelegate.hostDidRequestDialog(CraneWireCodec.decodeDialogRequest(payload))

                NativeCraneMock.EVENT_CONSOLE -> {
                    val (level, message) = CraneWireCodec.decodeConsoleEvent(payload)
                    currentDelegate.hostDidEmitConsole(level, message)
                }

                NativeCraneMock.EVENT_NAVIGATION_FAILURE -> {
                    val (failTabID, failure) = CraneWireCodec.decodeNavigationFailure(payload)
                    currentDelegate.hostDidFailNavigation(if (failTabID != 0L) failTabID else tabId, failure)
                }

                NativeCraneMock.EVENT_CONNECTION_STATE ->
                    currentDelegate.hostDidChangeConnectionState(tabId, CraneWireCodec.decodeConnectionState(payload))

                NativeCraneMock.EVENT_FONT_FACE ->
                    currentDelegate.hostDidDeclareFontFace(CraneWireCodec.decodeFontFacePayload(payload))
            }
        }

        capabilityHookCallback = NativeCapabilityHookCallback { capabilityId, method, payloadJson ->
            val hook = shared.lock.withLock {
                if (shared.shutDown) null else shared.capabilityHook
            } ?: return@NativeCapabilityHookCallback null
            hook(capabilityId, method, payloadJson)
        }

        nativeFunctionHookCallback = NativeFunctionHookCallback { tabId, nodeId, functionName, argumentJson ->
            val hook = shared.lock.withLock {
                if (shared.shutDown) null else shared.nativeFunctionHook
            } ?: return@NativeFunctionHookCallback null
            hook(tabId, nodeId, functionName, argumentJson)
        }

        val h = NativeCraneMock.nativeHostCreate(
            NativeCraneMock.HOST_MODE_PROGRAMMATIC,
            FyreClientProfile.DIALECT,
            eventCallback,
        )
        check(h != 0L) { "NativeCraneMock.nativeHostCreate(Programmatic) returned null handle" }

        val ref = AtomicLong(h)
        handleRef = ref
        cleanable = NativeResourceCleaner.register(this) {
            val nativeHandle = ref.getAndSet(0L)
            if (nativeHandle != 0L) {
                NativeCraneMock.nativeHostDestroy(nativeHandle)
            }
        }
    }

    private fun currentHandle(): Long = handleRef.get()

    private fun querySummary(): CraneWireCodec.WireHostSummary? {
        val h = currentHandle()
        if (h == 0L) return null
        val bytes = NativeCraneMock.nativeHostQuery(h, NativeCraneMock.QUERY_SUMMARY, 0L) ?: return null
        return CraneWireCodec.decodeHostSummary(bytes)
    }

    override fun close() {
        cleanable.clean()
    }

    // MARK: - FyreEngineHost

    override var delegate: FyreHostDelegate?
        get() = lock.withLock { delegateState.hostDelegate }
        set(value) {
            lock.withLock { delegateState.hostDelegate = value }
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
        val h = currentHandle()
        if (h == 0L) return
        val (hasCap, hasFn) = lock.withLock {
            shutDownLocal = false
            delegateState.shutDown = false
            lifecycle.add(LifecycleEvent.HostStart)
            (delegateState.capabilityHook != null) to (delegateState.nativeFunctionHook != null)
        }
        NativeCraneMock.nativeHostStart(h)
        if (hasCap) {
            NativeCraneMock.nativeHostSetCapabilityHook(h, capabilityHookCallback)
        }
        if (hasFn) {
            NativeCraneMock.nativeHostSetNativeFunctionHook(h, nativeFunctionHookCallback)
        }
    }

    override suspend fun startDevTools(options: FyreDevToolsOptions): FyreDevToolsInfo? {
        val h = currentHandle()
        val stubInfo: FyreDevToolsInfo? = lock.withLock {
            if (shutDownLocal) throw ProgrammaticMockHostException.HostShutDown()
            devToolsStarts.add(options)
            lifecycle.add(LifecycleEvent.DevToolsStart(options))
            stubDevToolsStartError?.let { throw it }
            stubDevToolsInfo
        }
        if (h == 0L) return stubInfo
        val infoBytes = NativeCraneMock.nativeHostStartDevtools(h, CraneWireCodec.encodeDevToolsOptions(options))
        if (stubInfo != null) return stubInfo
        if (infoBytes == null || infoBytes.isEmpty()) return null
        val (active, info) = CraneWireCodec.decodeDevToolsInfo(infoBytes)
        return if (active) info else null
    }

    override suspend fun stopDevTools() {
        val h = currentHandle()
        lock.withLock {
            devToolsStops += 1
            lifecycle.add(LifecycleEvent.DevToolsStop)
        }
        if (h != 0L) {
            NativeCraneMock.nativeHostStopDevtools(h)
        }
    }

    override suspend fun queryDevToolsInfo(): FyreDevToolsInfo? {
        val h = currentHandle()
        if (h == 0L) return null
        val bytes = NativeCraneMock.nativeHostQuery(h, NativeCraneMock.QUERY_DEVTOOLS_INFO, 0L) ?: return null
        if (bytes.isEmpty()) return null
        val (active, info) = CraneWireCodec.decodeDevToolsInfo(bytes)
        return if (active) info else null
    }

    override suspend fun shutdown() {
        val h = currentHandle()
        lock.withLock {
            shutDownLocal = true
            delegateState.shutDown = true
            lifecycle.add(LifecycleEvent.HostShutdown)
            initialURLs.clear()
            geometrySnapshots.clear()
            nextSequenceByTab.clear()
            visibilityByTab.clear()
            viewportByTab.clear()
            cssEnvByTab.clear()
            capabilities.clear()
        }
        if (h != 0L) {
            NativeCraneMock.nativeHostShutdown(h)
        }
    }

    override suspend fun createTab(initialURL: String?, geometry: GeometrySnapshot): FyreTabID {
        val h = currentHandle()
        if (h == 0L) throw ProgrammaticMockHostException.HostShutDown()
        val tabID = NativeCraneMock.nativeHostCreateTab(h, initialURL)
        if (tabID == 0L) throw ProgrammaticMockHostException.HostShutDown()
        lock.withLock {
            if (initialURL != null) initialURLs[tabID] = initialURL
            geometrySnapshots[tabID] = geometry
            nextSequenceByTab[tabID] = 1L
        }
        return tabID
    }

    override suspend fun closeTab(tabID: FyreTabID) {
        val h = currentHandle()
        lock.withLock {
            initialURLs.remove(tabID)
            geometrySnapshots.remove(tabID)
            nextSequenceByTab.remove(tabID)
            visibilityByTab.remove(tabID)
            viewportByTab.remove(tabID)
            cssEnvByTab.remove(tabID)
        }
        if (h != 0L) {
            NativeCraneMock.nativeHostCloseTab(h, tabID)
        }
    }

    override suspend fun navigate(tabID: FyreTabID, url: String) {
        val h = currentHandle()
        if (h == 0L) return
        NativeCraneMock.nativeHostNavigate(h, tabID, url)
    }

    override suspend fun reload(tabID: FyreTabID) {
        val h = currentHandle()
        if (h == 0L) return
        NativeCraneMock.nativeHostReload(h, tabID)
    }

    override suspend fun goBack(tabID: FyreTabID) {
        val h = currentHandle()
        if (h == 0L) return
        NativeCraneMock.nativeHostGoHistory(h, tabID, -1L)
    }

    override suspend fun goForward(tabID: FyreTabID) {
        val h = currentHandle()
        if (h == 0L) return
        NativeCraneMock.nativeHostGoHistory(h, tabID, 1L)
    }

    override suspend fun requestResync(tabID: FyreTabID) {
        val h = currentHandle()
        if (h == 0L) return
        NativeCraneMock.nativeHostRequestResync(h, tabID)
    }

    override suspend fun dispatchInput(tabID: FyreTabID, event: FyreInputEvent) {
        val h = currentHandle()
        if (h == 0L) return
        NativeCraneMock.nativeHostDispatchInput(h, tabID, CraneWireCodec.encodeInputEvent(event))
    }

    override suspend fun respondToDialog(requestID: Long, response: FyreDialogResponse) {
        val h = currentHandle()
        if (h == 0L) return
        NativeCraneMock.nativeHostRespondDialog(h, requestID, CraneWireCodec.encodeDialogResponse(response))
    }

    override suspend fun notifyLayoutUpdated(tabID: FyreTabID) {
        val h = currentHandle()
        if (h == 0L) return
        NativeCraneMock.nativeHostNotifyLayoutUpdated(h, tabID)
    }

    override suspend fun setVisibility(tabID: FyreTabID, visible: Boolean) {
        val h = currentHandle()
        if (h == 0L) return
        lock.withLock {
            if (!shutDownLocal && tabID in geometrySnapshots) visibilityByTab[tabID] = visible
        }
        NativeCraneMock.nativeHostSetVisibility(h, tabID, visible)
    }

    override suspend fun setViewport(tabID: FyreTabID, metrics: FyreViewportMetrics) {
        val h = currentHandle()
        if (h == 0L) return
        lock.withLock {
            if (!shutDownLocal && tabID in geometrySnapshots) viewportByTab[tabID] = metrics
        }
        val hz = if (metrics.refreshRateHz.isFinite() && metrics.refreshRateHz > 0.0) metrics.refreshRateHz else 60.0
        NativeCraneMock.nativeHostSetViewport(
            h,
            tabID,
            metrics.width,
            metrics.height,
            metrics.scale,
            hz,
        )
    }

    override suspend fun setCSSEnv(tabID: FyreTabID, env: FyreCSSEnv) {
        val h = currentHandle()
        if (h == 0L) return
        lock.withLock {
            if (!shutDownLocal && tabID in geometrySnapshots) cssEnvByTab[tabID] = env
        }
        NativeCraneMock.nativeHostSetCssEnv(h, tabID, CraneWireCodec.encodeCSSEnv(env))
    }

    override suspend fun setPreferences(preferences: FyreUserPreferences) {
        val h = currentHandle()
        if (h == 0L) return
        lock.withLock {
            if (shutDownLocal) return
            recordedPrefFontScales.add(preferences.fontScale)
        }
        NativeCraneMock.nativeHostSetPreferences(h, CraneWireCodec.encodeUserPreferences(preferences))
    }

    override suspend fun setClientProfile(profile: FyreClientProfile) {
        val h = currentHandle()
        if (h == 0L) return
        NativeCraneMock.nativeHostSetClientProfile(h, CraneWireCodec.encodeClientProfile(profile.toWireProfile()))
    }

    override suspend fun setNetworkReachability(reachability: FyreReachabilityState) {
        val h = currentHandle()
        if (h == 0L) return
        NativeCraneMock.nativeHostSetNetworkReachability(h, CraneWireCodec.encodeReachability(reachability))
    }

    override suspend fun setDialectCapabilities(capabilities: FyreDialectCapabilities) {
        val h = currentHandle()
        if (h == 0L) return
        lock.withLock {
            if (shutDownLocal) return
            currentDialectCapabilities = capabilities
            dialectCapabilitiesUpdates += 1
        }
        val probe = capabilities.supportsModifierSignature?.let { fn ->
            NativeSupportsProbeCallback { stmt -> fn(stmt) }
        }
        NativeCraneMock.nativeHostSetDialectCapabilities(
            h,
            CraneWireCodec.encodeDialectCapabilities(capabilities),
            probe,
        )
    }

    override suspend fun registerDialectManifest(manifest: FyreDialectManifest) {
        val h = currentHandle()
        if (h == 0L) return
        NativeCraneMock.nativeHostRegisterDialectManifest(h, CraneWireCodec.encodeDialectManifest(manifest))
    }

    override suspend fun queryDialectManifest(): FyreDialectManifest? {
        val h = currentHandle()
        if (h == 0L) return null
        val bytes = NativeCraneMock.nativeHostQuery(h, NativeCraneMock.QUERY_DIALECT_MANIFEST, 0L) ?: return null
        if (bytes.isEmpty()) return null
        return CraneWireCodec.decodeDialectManifest(bytes)
    }

    override fun setCapabilityHook(
        hook: ((capabilityId: String, method: String, payloadJson: ByteArray) -> ByteArray?)?,
    ) {
        val h = currentHandle()
        lock.withLock {
            delegateState.capabilityHook = hook
        }
        if (h != 0L) {
            NativeCraneMock.nativeHostSetCapabilityHook(h, if (hook != null) capabilityHookCallback else null)
        }
    }

    override suspend fun invokeCapability(
        capabilityId: String,
        method: String,
        payloadJson: ByteArray?,
    ): ByteArray? {
        val h = currentHandle()
        if (h == 0L) return null
        return NativeCraneMock.nativeHostInvokeCapability(h, capabilityId, method, payloadJson)
    }

    override fun setNativeFunctionHook(
        hook: ((tabId: FyreTabID, nodeId: FyreNodeID, functionName: String, argumentJson: ByteArray) -> ByteArray?)?,
    ) {
        val h = currentHandle()
        lock.withLock {
            delegateState.nativeFunctionHook = hook
        }
        if (h != 0L) {
            NativeCraneMock.nativeHostSetNativeFunctionHook(h, if (hook != null) nativeFunctionHookCallback else null)
        }
    }

    override suspend fun invokeNativeFunction(
        tabId: FyreTabID,
        nodeId: FyreNodeID,
        functionName: String,
        argumentJson: ByteArray?,
    ): ByteArray? {
        val h = currentHandle()
        if (h == 0L) return null
        return NativeCraneMock.nativeHostInvokeNativeFunction(h, tabId, nodeId, functionName, argumentJson)
    }

    override suspend fun notifyMemoryPressure(level: FyreMemoryPressureLevel) {
        val h = currentHandle()
        if (h == 0L) return
        NativeCraneMock.nativeHostNotifyMemoryPressure(h, level.ordinal)
    }

    override suspend fun flushStorage() {
        val h = currentHandle()
        if (h == 0L) return
        NativeCraneMock.nativeHostFlushStorage(h)
    }

    override suspend fun registerCapability(provider: FyreCapabilityProvider) {
        val h = currentHandle()
        if (h == 0L) return
        lock.withLock {
            if (shutDownLocal) return
            capabilities[provider.capabilityID] = provider
        }
        NativeCraneMock.nativeHostRegisterCapabilityId(h, provider.capabilityID)
    }

    override suspend fun unregisterCapability(id: String) {
        val h = currentHandle()
        if (h == 0L) return
        lock.withLock {
            if (shutDownLocal) return
            capabilities.remove(id)
        }
        NativeCraneMock.nativeHostUnregisterCapabilityId(h, id)
    }

    // MARK: - Recorded State Inspection

    val isStarted: Boolean get() = querySummary()?.isStarted == true
    val isShutdown: Boolean get() = querySummary()?.isShutdown ?: true

    val recordedInputs: List<RecordedInput>
        get() {
            val h = currentHandle()
            if (h == 0L) return emptyList()
            val bytes = NativeCraneMock.nativeHostQuery(h, NativeCraneMock.QUERY_RECORDED_INPUTS, 0L)
                ?: return emptyList()
            val offset = lock.withLock { inputsOffset }
            return CraneWireCodec.decodeRecordedInputs(bytes)
                .drop(offset)
                .map { RecordedInput(it.first, it.second) }
        }

    val recordedNavigations: List<RecordedNavigation>
        get() {
            val h = currentHandle()
            if (h == 0L) return emptyList()
            val bytes = NativeCraneMock.nativeHostQuery(h, NativeCraneMock.QUERY_RECORDED_NAVS, 0L)
                ?: return emptyList()
            val offset = lock.withLock { navsOffset }
            return CraneWireCodec.decodeRecordedNavs(bytes)
                .drop(offset)
                .mapNotNull { nav ->
                    val action = when (nav.kind) {
                        0 -> NavigationAction.Navigate(nav.url.orEmpty())
                        1 -> NavigationAction.Reload
                        2 -> when {
                            nav.delta < 0L -> NavigationAction.GoBack
                            nav.delta > 0L -> NavigationAction.GoForward
                            else -> null
                        }

                        else -> null
                    }
                    action?.let { RecordedNavigation(nav.tabID, it) }
                }
        }

    val recordedDialogResponses: List<RecordedDialogResponse>
        get() {
            val h = currentHandle()
            if (h == 0L) return emptyList()
            val bytes = NativeCraneMock.nativeHostQuery(h, NativeCraneMock.QUERY_RECORDED_DIALOGS, 0L)
                ?: return emptyList()
            val offset = lock.withLock { dialogsOffset }
            return CraneWireCodec.decodeRecordedDialogs(bytes)
                .drop(offset)
                .map { RecordedDialogResponse(it.first, it.second) }
        }

    val recordedDevToolsStarts: List<FyreDevToolsOptions> get() = lock.withLock { devToolsStarts.toList() }
    val devToolsStopCount: Int get() = lock.withLock { devToolsStops }
    val lifecycleTrace: List<LifecycleEvent> get() = lock.withLock { lifecycle.toList() }

    val resyncRequestCount: Int
        get() {
            val total = querySummary()?.resyncRequestCount ?: 0L
            val offset = lock.withLock { resyncOffset }
            return (total - offset).coerceAtLeast(0L).toInt()
        }

    val layoutUpdateCount: Int
        get() {
            val total = querySummary()?.layoutUpdateCount ?: 0L
            val offset = lock.withLock { layoutOffset }
            return (total - offset).coerceAtLeast(0L).toInt()
        }

    val preferencesHistory: List<FyreUserPreferences>
        get() {
            val h = currentHandle()
            if (h == 0L) return emptyList()
            val bytes = NativeCraneMock.nativeHostQuery(h, NativeCraneMock.QUERY_RECORDED_PREFS, 0L)
                ?: return emptyList()
            val (offset, fontScales) = lock.withLock { prefsOffset to recordedPrefFontScales.toList() }
            val decoded = CraneWireCodec.decodeRecordedPrefs(bytes)
            if (offset >= decoded.size) return emptyList()
            return List(decoded.size - offset) { rel ->
                val idx = offset + rel
                val base = decoded[idx]
                val fs = fontScales.getOrElse(idx) { 1.0 }
                if (fs == base.fontScale) base else base.copy(fontScale = fs)
            }
        }

    val clientProfileHistory: List<FyreClientProfile>
        get() {
            val h = currentHandle()
            if (h == 0L) return emptyList()
            val bytes = NativeCraneMock.nativeHostQuery(h, NativeCraneMock.QUERY_RECORDED_PROFILES, 0L)
                ?: return emptyList()
            val offset = lock.withLock { profilesOffset }
            return CraneWireCodec.decodeRecordedProfiles(bytes)
                .drop(offset)
                .map { FyreClientProfile.fromWireProfile(it) }
        }

    val recordedReachabilityStates: List<FyreReachabilityState>
        get() {
            val h = currentHandle()
            if (h == 0L) return emptyList()
            val bytes = NativeCraneMock.nativeHostQuery(h, NativeCraneMock.QUERY_RECORDED_REACHABILITY, 0L)
                ?: return emptyList()
            val offset = lock.withLock { reachabilityOffset }
            return CraneWireCodec.decodeRecordedReachability(bytes).drop(offset)
        }

    val dialectCapabilities: FyreDialectCapabilities? get() = lock.withLock { currentDialectCapabilities }
    val dialectCapabilitiesUpdateCount: Int get() = lock.withLock { dialectCapabilitiesUpdates }

    val memoryPressureEvents: List<FyreMemoryPressureLevel>
        get() {
            val h = currentHandle()
            if (h == 0L) return emptyList()
            val bytes = NativeCraneMock.nativeHostQuery(h, NativeCraneMock.QUERY_RECORDED_MEMORY, 0L)
                ?: return emptyList()
            val offset = lock.withLock { memoryOffset }
            return CraneWireCodec.decodeRecordedMemory(bytes).drop(offset)
        }

    val flushStorageCount: Int
        get() {
            val total = querySummary()?.flushStorageCount ?: 0L
            val offset = lock.withLock { flushOffset }
            return (total - offset).coerceAtLeast(0L).toInt()
        }

    val registeredCapabilities: Map<String, FyreCapabilityProvider> get() = lock.withLock { capabilities.toMap() }

    val openTabs: List<FyreTabID>
        get() {
            val h = currentHandle()
            if (h == 0L) return emptyList()
            val bytes = NativeCraneMock.nativeHostQuery(h, NativeCraneMock.QUERY_OPEN_TABS, 0L) ?: return emptyList()
            return CraneWireCodec.decodeOpenTabs(bytes)
        }

    fun initialURL(tabID: FyreTabID): String? = lock.withLock { initialURLs[tabID] }
    fun visibility(tabID: FyreTabID): Boolean? = lock.withLock { visibilityByTab[tabID] }
    fun viewport(tabID: FyreTabID): FyreViewportMetrics? = lock.withLock { viewportByTab[tabID] }
    fun cssEnv(tabID: FyreTabID): FyreCSSEnv? = lock.withLock { cssEnvByTab[tabID] }
    fun geometrySnapshot(tabID: FyreTabID): GeometrySnapshot? = lock.withLock { geometrySnapshots[tabID] }

    fun resetRecordings() {
        val summary = querySummary()
        lock.withLock {
            if (summary != null) {
                inputsOffset = summary.recordedInputsCount
                navsOffset = summary.recordedNavsCount
                dialogsOffset = summary.recordedDialogsCount
                profilesOffset = summary.recordedProfilesCount
                reachabilityOffset = summary.recordedReachabilityCount
                prefsOffset = summary.recordedPrefsCount
                memoryOffset = summary.recordedMemoryCount
                resyncOffset = summary.resyncRequestCount
                layoutOffset = summary.layoutUpdateCount
                flushOffset = summary.flushStorageCount
            }
            devToolsStarts.clear()
            devToolsStops = 0
            lifecycle.clear()
            dialectCapabilitiesUpdates = 0
        }
    }

    // MARK: - Test Driving Helpers

    fun emitCommit(commit: RenderCommit) {
        val h = currentHandle()
        if (h == 0L) return
        lock.withLock {
            if (!shutDownLocal && commit.tabID in geometrySnapshots) {
                advanceNextSequenceLocked(commit.tabID, commit.sequence)
            }
        }
        NativeCraneMock.nativeHostEmitCommit(h, CraneWireCodec.encodeRenderCommit(commit))
    }

    fun emitOps(
        tabID: FyreTabID,
        ops: List<RenderOp>,
        sequence: Long? = null,
        styleTable: List<String> = emptyList(),
    ): RenderCommit {
        val h = currentHandle()
        if (h == 0L) return RenderCommit(tabID = tabID, sequence = 0L, ops = emptyList())

        if (styleTable.isEmpty()) {
            val commitBytes = NativeCraneMock.nativeHostEmitOps(
                h,
                tabID,
                CraneWireCodec.encodeOpsList(ops),
                sequence != null,
                sequence ?: 0L,
            ) ?: return RenderCommit(tabID = tabID, sequence = 0L, ops = emptyList())
            if (commitBytes.isEmpty()) return RenderCommit(tabID = tabID, sequence = 0L, ops = emptyList())
            val commit = CraneWireCodec.decodeRenderCommit(commitBytes)
            lock.withLock { advanceNextSequenceLocked(tabID, commit.sequence) }
            return commit
        }

        val commit = lock.withLock {
            if (shutDownLocal || tabID !in geometrySnapshots) {
                return RenderCommit(tabID = tabID, sequence = 0L, ops = emptyList())
            }
            val seq = if (sequence != null) {
                advanceNextSequenceLocked(tabID, sequence)
                sequence
            } else {
                val cur = nextSequenceByTab[tabID] ?: 1L
                val allocated = if (cur <= 0L) 1L else cur
                nextSequenceByTab[tabID] = if (allocated == Long.MAX_VALUE) 1L else allocated + 1L
                allocated
            }
            RenderCommit(tabID = tabID, sequence = seq, ops = ops, styleTable = styleTable)
        }
        NativeCraneMock.nativeHostEmitCommit(h, CraneWireCodec.encodeRenderCommit(commit))
        return commit
    }

    fun emitNavigation(event: FyreNavigationEvent) {
        val h = currentHandle()
        if (h == 0L) return
        NativeCraneMock.nativeHostEmitNavigation(h, CraneWireCodec.encodeNavigationEvent(event))
    }

    fun emitDialog(request: FyreDialogRequest) {
        val h = currentHandle()
        if (h == 0L) return
        NativeCraneMock.nativeHostEmitDialog(h, CraneWireCodec.encodeDialogRequest(request))
    }

    fun emitConsole(level: FyreConsoleLevel, message: String) {
        val h = currentHandle()
        if (h == 0L) return
        NativeCraneMock.nativeHostEmitConsole(h, level.ordinal, message)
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
        val h = currentHandle()
        if (h == 0L) return
        NativeCraneMock.nativeHostEmitNavigationFailure(h, tabID, CraneWireCodec.encodeNavigationFailure(tabID, failure))
    }

    fun emitConnectionState(tabID: FyreTabID, state: FyreConnectionState) {
        val h = currentHandle()
        if (h == 0L) return
        NativeCraneMock.nativeHostSimulateConnectionState(h, tabID, CraneWireCodec.encodeConnectionState(tabID, state))
    }

    fun emitFontFace(payload: FyreFontFacePayload) {
        val h = currentHandle()
        if (h == 0L) return
        NativeCraneMock.nativeHostEmitFontFace(h, CraneWireCodec.encodeFontFacePayload(payload))
    }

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
}
