package dev.fyre.bridge

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.lang.ref.Reference
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.withLock
import kotlin.concurrent.write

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
    private val lifecycleLock: ReentrantReadWriteLock
    private val handleRef: AtomicLong
    private val cleanable: NativeResourceCleaner.CleanableRef
    private val eventCallback: NativeEventCallback
    private val capabilityHookCallback: NativeCapabilityHookCallback
    private val nativeFunctionHookCallback: NativeFunctionHookCallback

    private var customImageFetcher: FyreImageResourceFetcher? = null
    private var customFontFetcher: FyreFontResourceFetcher? = null
    private var stubDevToolsInfo: FyreDevToolsInfo? = null
    private var stubDevToolsStartError: Throwable? = null
    private var shutDownLocal: Boolean = false

    private val initialURLs = HashMap<FyreTabID, String>()
    private val geometrySnapshots = HashMap<FyreTabID, GeometrySnapshot>()
    private val nextSequenceByTab = HashMap<FyreTabID, ULong>()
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
        eventCallback = NativeEventCallback { kind, tabId, payload ->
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

        val rwLock = ReentrantReadWriteLock()
        lifecycleLock = rwLock
        val ref = AtomicLong(h)
        handleRef = ref
        cleanable = NativeResourceCleaner.register(this, destroyAction(rwLock, ref))
    }

    private inline fun <T> withNativeHandle(default: T, block: (Long) -> T): T = try {
        lifecycleLock.read {
            val h = handleRef.get()
            if (h == 0L) default else block(h)
        }
    } finally {
        Reference.reachabilityFence(this)
    }

    private fun querySummary(): CraneWireCodec.WireHostSummary? =
        withNativeHandle(null) { h ->
            val bytes = NativeCraneMock.nativeHostQuery(h, NativeCraneMock.QUERY_SUMMARY, 0L)
                ?: return@withNativeHandle null
            CraneWireCodec.decodeHostSummary(bytes)
        }

    override fun close() {
        try {
            lifecycleLock.write {
                cleanable.clean()
            }
        } finally {
            Reference.reachabilityFence(this)
        }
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
        withNativeHandle(Unit) { h ->
            val (hasCap, hasFn) = lock.withLock {
                shutDownLocal = false
                delegateState.shutDown = false
                lifecycle.add(LifecycleEvent.HostStart)
                (delegateState.capabilityHook != null) to (delegateState.nativeFunctionHook != null)
            }
            NativeCraneMock.nativeHostStart(h)
            NativeCraneMock.nativeHostSetDelegate(h, eventCallback)
            if (hasCap) {
                NativeCraneMock.nativeHostSetCapabilityHook(h, capabilityHookCallback)
            }
            if (hasFn) {
                NativeCraneMock.nativeHostSetNativeFunctionHook(h, nativeFunctionHookCallback)
            }
        }
    }

    override suspend fun startDevTools(options: FyreDevToolsOptions): FyreDevToolsInfo? {
        val stubInfo: FyreDevToolsInfo? = lock.withLock {
            if (shutDownLocal) throw ProgrammaticMockHostException.HostShutDown()
            devToolsStarts.add(options)
            lifecycle.add(LifecycleEvent.DevToolsStart(options))
            stubDevToolsStartError?.let { throw it }
            stubDevToolsInfo
        }
        return withNativeHandle(stubInfo) { h ->
            val infoBytes = NativeCraneMock.nativeHostStartDevtools(h, CraneWireCodec.encodeDevToolsOptions(options))
            if (stubInfo != null) return@withNativeHandle stubInfo
            if (infoBytes == null || infoBytes.isEmpty()) return@withNativeHandle null
            val (active, info) = CraneWireCodec.decodeDevToolsInfo(infoBytes)
            if (active) info else null
        }
    }

    override suspend fun stopDevTools() {
        lock.withLock {
            devToolsStops += 1
            lifecycle.add(LifecycleEvent.DevToolsStop)
        }
        withNativeHandle(Unit) { h ->
            NativeCraneMock.nativeHostStopDevtools(h)
        }
    }

    override suspend fun queryDevToolsInfo(): FyreDevToolsInfo? =
        withNativeHandle(null) { h ->
            val bytes = NativeCraneMock.nativeHostQuery(h, NativeCraneMock.QUERY_DEVTOOLS_INFO, 0L)
                ?: return@withNativeHandle null
            if (bytes.isEmpty()) return@withNativeHandle null
            val (active, info) = CraneWireCodec.decodeDevToolsInfo(bytes)
            if (active) info else null
        }

    override suspend fun shutdown() {
        try {
            lifecycleLock.write {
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
                val h = handleRef.get()
                if (h != 0L) {
                    clearNativeCallbacks(h)
                    NativeCraneMock.nativeHostShutdown(h)
                }
            }
        } finally {
            Reference.reachabilityFence(this)
        }
    }

    override suspend fun createTab(initialURL: String?, geometry: GeometrySnapshot): FyreTabID {
        val tabID = withNativeHandle(0L) { h ->
            NativeCraneMock.nativeHostCreateTab(h, initialURL)
        }
        if (tabID == 0L) throw ProgrammaticMockHostException.HostShutDown()
        lock.withLock {
            if (initialURL != null) initialURLs[tabID] = initialURL
            geometrySnapshots[tabID] = geometry
            nextSequenceByTab[tabID] = 1UL
        }
        return tabID
    }

    override suspend fun closeTab(tabID: FyreTabID) {
        lock.withLock {
            initialURLs.remove(tabID)
            geometrySnapshots.remove(tabID)
            nextSequenceByTab.remove(tabID)
            visibilityByTab.remove(tabID)
            viewportByTab.remove(tabID)
            cssEnvByTab.remove(tabID)
        }
        withNativeHandle(Unit) { h ->
            NativeCraneMock.nativeHostCloseTab(h, tabID)
        }
    }

    override suspend fun navigate(tabID: FyreTabID, url: String) {
        withNativeHandle(Unit) { h ->
            NativeCraneMock.nativeHostNavigate(h, tabID, url)
        }
    }

    override suspend fun reload(tabID: FyreTabID) {
        withNativeHandle(Unit) { h ->
            NativeCraneMock.nativeHostReload(h, tabID)
        }
    }

    override suspend fun goBack(tabID: FyreTabID) {
        withNativeHandle(Unit) { h ->
            NativeCraneMock.nativeHostGoHistory(h, tabID, -1L)
        }
    }

    override suspend fun goForward(tabID: FyreTabID) {
        withNativeHandle(Unit) { h ->
            NativeCraneMock.nativeHostGoHistory(h, tabID, 1L)
        }
    }

    override suspend fun requestResync(tabID: FyreTabID) {
        withNativeHandle(Unit) { h ->
            NativeCraneMock.nativeHostRequestResync(h, tabID)
        }
    }

    override suspend fun dispatchInput(tabID: FyreTabID, event: FyreInputEvent) {
        withNativeHandle(Unit) { h ->
            NativeCraneMock.nativeHostDispatchInput(h, tabID, CraneWireCodec.encodeInputEvent(event))
        }
    }

    override suspend fun respondToDialog(requestID: Long, response: FyreDialogResponse) {
        withNativeHandle(Unit) { h ->
            NativeCraneMock.nativeHostRespondDialog(h, requestID, CraneWireCodec.encodeDialogResponse(response))
        }
    }

    override suspend fun notifyLayoutUpdated(tabID: FyreTabID) {
        withNativeHandle(Unit) { h ->
            NativeCraneMock.nativeHostNotifyLayoutUpdated(h, tabID)
        }
    }

    override suspend fun setVisibility(tabID: FyreTabID, visible: Boolean) {
        withNativeHandle(Unit) { h ->
            lock.withLock {
                if (!shutDownLocal && tabID in geometrySnapshots) visibilityByTab[tabID] = visible
            }
            NativeCraneMock.nativeHostSetVisibility(h, tabID, visible)
        }
    }

    override suspend fun setViewport(tabID: FyreTabID, metrics: FyreViewportMetrics) {
        val hz = if (metrics.refreshRateHz.isFinite() && metrics.refreshRateHz > 0.0) metrics.refreshRateHz else 60.0
        withNativeHandle(Unit) { h ->
            lock.withLock {
                if (!shutDownLocal && tabID in geometrySnapshots) viewportByTab[tabID] = metrics
            }
            NativeCraneMock.nativeHostSetViewport(
                h,
                tabID,
                metrics.width,
                metrics.height,
                metrics.scale,
                hz,
            )
        }
    }

    override suspend fun setCSSEnv(tabID: FyreTabID, env: FyreCSSEnv) {
        withNativeHandle(Unit) { h ->
            lock.withLock {
                if (!shutDownLocal && tabID in geometrySnapshots) cssEnvByTab[tabID] = env
            }
            NativeCraneMock.nativeHostSetCssEnv(h, tabID, CraneWireCodec.encodeCSSEnv(env))
        }
    }

    override suspend fun setPreferences(preferences: FyreUserPreferences) {
        withNativeHandle(Unit) { h ->
            lock.withLock {
                if (shutDownLocal) return@withNativeHandle
                recordedPrefFontScales.add(preferences.fontScale)
            }
            NativeCraneMock.nativeHostSetPreferences(h, CraneWireCodec.encodeUserPreferences(preferences))
        }
    }

    override suspend fun setClientProfile(profile: FyreClientProfile) {
        withNativeHandle(Unit) { h ->
            NativeCraneMock.nativeHostSetClientProfile(h, CraneWireCodec.encodeClientProfile(profile.toWireProfile()))
        }
    }

    override suspend fun setNetworkReachability(reachability: FyreReachabilityState) {
        withNativeHandle(Unit) { h ->
            NativeCraneMock.nativeHostSetNetworkReachability(h, CraneWireCodec.encodeReachability(reachability))
        }
    }

    override suspend fun setDialectCapabilities(capabilities: FyreDialectCapabilities) {
        val probe = capabilities.supportsModifierSignature?.let { fn ->
            NativeSupportsProbeCallback { stmt -> fn(stmt) }
        }
        withNativeHandle(Unit) { h ->
            lock.withLock {
                if (shutDownLocal) return@withNativeHandle
                currentDialectCapabilities = capabilities
                dialectCapabilitiesUpdates += 1
            }
            NativeCraneMock.nativeHostSetDialectCapabilities(
                h,
                CraneWireCodec.encodeDialectCapabilities(capabilities),
                probe,
            )
        }
    }

    override suspend fun registerDialectManifest(manifest: FyreDialectManifest) {
        withNativeHandle(Unit) { h ->
            NativeCraneMock.nativeHostRegisterDialectManifest(h, CraneWireCodec.encodeDialectManifest(manifest))
        }
    }

    override suspend fun queryDialectManifest(): FyreDialectManifest? =
        withNativeHandle(null) { h ->
            val bytes = NativeCraneMock.nativeHostQuery(h, NativeCraneMock.QUERY_DIALECT_MANIFEST, 0L)
                ?: return@withNativeHandle null
            if (bytes.isEmpty()) return@withNativeHandle null
            CraneWireCodec.decodeDialectManifest(bytes)
        }

    override fun setCapabilityHook(
        hook: ((capabilityId: String, method: String, payloadJson: ByteArray) -> ByteArray?)?,
    ) {
        lock.withLock {
            delegateState.capabilityHook = hook
        }
        withNativeHandle(Unit) { h ->
            NativeCraneMock.nativeHostSetCapabilityHook(h, if (hook != null) capabilityHookCallback else null)
        }
    }

    override suspend fun invokeCapability(
        capabilityId: String,
        method: String,
        payloadJson: ByteArray?,
    ): ByteArray? = withContext(Dispatchers.IO) {
        withNativeHandle(null) { h ->
            NativeCraneMock.nativeHostInvokeCapability(h, capabilityId, method, payloadJson)
        }
    }

    override fun setNativeFunctionHook(
        hook: ((tabId: FyreTabID, nodeId: FyreNodeID, functionName: String, argumentJson: ByteArray) -> ByteArray?)?,
    ) {
        lock.withLock {
            delegateState.nativeFunctionHook = hook
        }
        withNativeHandle(Unit) { h ->
            NativeCraneMock.nativeHostSetNativeFunctionHook(h, if (hook != null) nativeFunctionHookCallback else null)
        }
    }

    override suspend fun invokeNativeFunction(
        tabId: FyreTabID,
        nodeId: FyreNodeID,
        functionName: String,
        argumentJson: ByteArray?,
    ): ByteArray? = withContext(Dispatchers.IO) {
        withNativeHandle(null) { h ->
            NativeCraneMock.nativeHostInvokeNativeFunction(h, tabId, nodeId, functionName, argumentJson)
        }
    }

    override suspend fun notifyMemoryPressure(level: FyreMemoryPressureLevel) {
        withNativeHandle(Unit) { h ->
            NativeCraneMock.nativeHostNotifyMemoryPressure(h, level.ordinal)
        }
    }

    override suspend fun flushStorage() {
        withNativeHandle(Unit) { h ->
            NativeCraneMock.nativeHostFlushStorage(h)
        }
    }

    override suspend fun registerCapability(provider: FyreCapabilityProvider) {
        withNativeHandle(Unit) { h ->
            lock.withLock {
                if (shutDownLocal) return@withNativeHandle
                capabilities[provider.capabilityID] = provider
            }
            NativeCraneMock.nativeHostRegisterCapabilityId(h, provider.capabilityID)
        }
    }

    override suspend fun unregisterCapability(id: String) {
        withNativeHandle(Unit) { h ->
            lock.withLock {
                if (shutDownLocal) return@withNativeHandle
                capabilities.remove(id)
            }
            NativeCraneMock.nativeHostUnregisterCapabilityId(h, id)
        }
    }

    // MARK: - Recorded State Inspection

    val isStarted: Boolean get() = querySummary()?.isStarted == true
    val isShutdown: Boolean get() = querySummary()?.isShutdown ?: true

    val recordedInputs: List<RecordedInput>
        get() = withNativeHandle(emptyList()) { h ->
            val bytes = NativeCraneMock.nativeHostQuery(h, NativeCraneMock.QUERY_RECORDED_INPUTS, 0L)
                ?: return@withNativeHandle emptyList()
            val offset = lock.withLock { inputsOffset }
            CraneWireCodec.decodeRecordedInputs(bytes)
                .drop(offset)
                .map { RecordedInput(it.first, it.second) }
        }

    val recordedNavigations: List<RecordedNavigation>
        get() = withNativeHandle(emptyList()) { h ->
            val bytes = NativeCraneMock.nativeHostQuery(h, NativeCraneMock.QUERY_RECORDED_NAVS, 0L)
                ?: return@withNativeHandle emptyList()
            val offset = lock.withLock { navsOffset }
            CraneWireCodec.decodeRecordedNavs(bytes)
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
        get() = withNativeHandle(emptyList()) { h ->
            val bytes = NativeCraneMock.nativeHostQuery(h, NativeCraneMock.QUERY_RECORDED_DIALOGS, 0L)
                ?: return@withNativeHandle emptyList()
            val offset = lock.withLock { dialogsOffset }
            CraneWireCodec.decodeRecordedDialogs(bytes)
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
        get() = withNativeHandle(emptyList()) { h ->
            val bytes = NativeCraneMock.nativeHostQuery(h, NativeCraneMock.QUERY_RECORDED_PREFS, 0L)
                ?: return@withNativeHandle emptyList()
            val (offset, fontScales) = lock.withLock { prefsOffset to recordedPrefFontScales.toList() }
            val decoded = CraneWireCodec.decodeRecordedPrefs(bytes)
            if (offset >= decoded.size) return@withNativeHandle emptyList()
            List(decoded.size - offset) { rel ->
                val idx = offset + rel
                val base = decoded[idx]
                val fs = fontScales.getOrElse(idx) { 1.0 }
                if (fs == base.fontScale) base else base.copy(fontScale = fs)
            }
        }

    val clientProfileHistory: List<FyreClientProfile>
        get() = withNativeHandle(emptyList()) { h ->
            val bytes = NativeCraneMock.nativeHostQuery(h, NativeCraneMock.QUERY_RECORDED_PROFILES, 0L)
                ?: return@withNativeHandle emptyList()
            val offset = lock.withLock { profilesOffset }
            CraneWireCodec.decodeRecordedProfiles(bytes)
                .drop(offset)
                .map { FyreClientProfile.fromWireProfile(it) }
        }

    val recordedReachabilityStates: List<FyreReachabilityState>
        get() = withNativeHandle(emptyList()) { h ->
            val bytes = NativeCraneMock.nativeHostQuery(h, NativeCraneMock.QUERY_RECORDED_REACHABILITY, 0L)
                ?: return@withNativeHandle emptyList()
            val offset = lock.withLock { reachabilityOffset }
            CraneWireCodec.decodeRecordedReachability(bytes).drop(offset)
        }

    val dialectCapabilities: FyreDialectCapabilities? get() = lock.withLock { currentDialectCapabilities }
    val dialectCapabilitiesUpdateCount: Int get() = lock.withLock { dialectCapabilitiesUpdates }

    val memoryPressureEvents: List<FyreMemoryPressureLevel>
        get() = withNativeHandle(emptyList()) { h ->
            val bytes = NativeCraneMock.nativeHostQuery(h, NativeCraneMock.QUERY_RECORDED_MEMORY, 0L)
                ?: return@withNativeHandle emptyList()
            val offset = lock.withLock { memoryOffset }
            CraneWireCodec.decodeRecordedMemory(bytes).drop(offset)
        }

    val flushStorageCount: Int
        get() {
            val total = querySummary()?.flushStorageCount ?: 0L
            val offset = lock.withLock { flushOffset }
            return (total - offset).coerceAtLeast(0L).toInt()
        }

    val registeredCapabilities: Map<String, FyreCapabilityProvider> get() = lock.withLock { capabilities.toMap() }

    val openTabs: List<FyreTabID>
        get() = withNativeHandle(emptyList()) { h ->
            val bytes = NativeCraneMock.nativeHostQuery(h, NativeCraneMock.QUERY_OPEN_TABS, 0L)
                ?: return@withNativeHandle emptyList()
            CraneWireCodec.decodeOpenTabs(bytes)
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
        withNativeHandle(Unit) { h ->
            lock.withLock {
                if (!shutDownLocal && commit.tabID in geometrySnapshots) {
                    advanceNextSequenceLocked(commit.tabID, commit.sequence)
                }
            }
            NativeCraneMock.nativeHostEmitCommit(h, CraneWireCodec.encodeRenderCommit(commit))
        }
    }

    fun emitOps(
        tabID: FyreTabID,
        ops: List<RenderOp>,
        sequence: Long? = null,
        styleTable: List<String> = emptyList(),
    ): RenderCommit {
        val emptyCommit = RenderCommit(tabID = tabID, sequence = 0L, ops = emptyList())
        return withNativeHandle(emptyCommit) { h ->
            if (styleTable.isEmpty()) {
                val commitBytes = NativeCraneMock.nativeHostEmitOps(
                    h,
                    tabID,
                    CraneWireCodec.encodeOpsList(ops),
                    sequence != null,
                    sequence ?: 0L,
                ) ?: return@withNativeHandle emptyCommit
                if (commitBytes.isEmpty()) return@withNativeHandle emptyCommit
                val commit = CraneWireCodec.decodeRenderCommit(commitBytes)
                lock.withLock { advanceNextSequenceLocked(tabID, commit.sequence) }
                return@withNativeHandle commit
            }

            val commit = lock.withLock {
                if (shutDownLocal || tabID !in geometrySnapshots) {
                    return@withNativeHandle emptyCommit
                }
                val seq = if (sequence != null) {
                    advanceNextSequenceLocked(tabID, sequence)
                    sequence
                } else {
                    val cur = nextSequenceByTab[tabID] ?: 1UL
                    val allocated = if (cur == 0UL) 1UL else cur
                    nextSequenceByTab[tabID] = if (allocated == ULong.MAX_VALUE) 1UL else allocated + 1UL
                    allocated.toLong()
                }
                RenderCommit(tabID = tabID, sequence = seq, ops = ops, styleTable = styleTable)
            }
            NativeCraneMock.nativeHostEmitCommit(h, CraneWireCodec.encodeRenderCommit(commit))
            commit
        }
    }

    fun emitNavigation(event: FyreNavigationEvent) {
        withNativeHandle(Unit) { h ->
            NativeCraneMock.nativeHostEmitNavigation(h, CraneWireCodec.encodeNavigationEvent(event))
        }
    }

    fun emitDialog(request: FyreDialogRequest) {
        withNativeHandle(Unit) { h ->
            NativeCraneMock.nativeHostEmitDialog(h, CraneWireCodec.encodeDialogRequest(request))
        }
    }

    fun emitConsole(level: FyreConsoleLevel, message: String) {
        withNativeHandle(Unit) { h ->
            NativeCraneMock.nativeHostEmitConsole(h, level.ordinal, message)
        }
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
        withNativeHandle(Unit) { h ->
            NativeCraneMock.nativeHostEmitNavigationFailure(h, tabID, CraneWireCodec.encodeNavigationFailure(tabID, failure))
        }
    }

    fun emitConnectionState(tabID: FyreTabID, state: FyreConnectionState) {
        withNativeHandle(Unit) { h ->
            NativeCraneMock.nativeHostSimulateConnectionState(h, tabID, CraneWireCodec.encodeConnectionState(tabID, state))
        }
    }

    fun emitFontFace(payload: FyreFontFacePayload) {
        withNativeHandle(Unit) { h ->
            NativeCraneMock.nativeHostEmitFontFace(h, CraneWireCodec.encodeFontFacePayload(payload))
        }
    }

    private fun advanceNextSequenceLocked(tabID: FyreTabID, afterSequence: Long) {
        val after = afterSequence.toULong()
        if (after == ULong.MAX_VALUE) {
            nextSequenceByTab[tabID] = 1UL
        } else {
            val next = after + 1UL
            val existing = nextSequenceByTab[tabID]
            if (existing == null || next > existing) {
                nextSequenceByTab[tabID] = next
            }
        }
    }

    companion object {
        private fun clearNativeCallbacks(nativeHandle: Long) {
            NativeCraneMock.nativeHostSetDelegate(nativeHandle, null)
            NativeCraneMock.nativeHostSetCapabilityHook(nativeHandle, null)
            NativeCraneMock.nativeHostSetNativeFunctionHook(nativeHandle, null)
        }

        private fun destroyAction(
            rwLock: ReentrantReadWriteLock,
            ref: AtomicLong,
        ): () -> Unit = {
            rwLock.write {
                val nativeHandle = ref.getAndSet(0L)
                if (nativeHandle != 0L) {
                    clearNativeCallbacks(nativeHandle)
                    NativeCraneMock.nativeHostDestroy(nativeHandle)
                }
            }
        }
    }
}
