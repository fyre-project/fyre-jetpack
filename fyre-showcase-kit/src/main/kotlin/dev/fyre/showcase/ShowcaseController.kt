package dev.fyre.showcase

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import dev.fyre.bridge.FyreClientProfile
import dev.fyre.bridge.FyreControlState
import dev.fyre.bridge.FyreDialogKind
import dev.fyre.bridge.FyreDialogRequest
import dev.fyre.bridge.FyreDialogResponse
import dev.fyre.bridge.FyreFontDisplay
import dev.fyre.bridge.FyreFontFaceDescriptor
import dev.fyre.bridge.FyreFontStyle
import dev.fyre.bridge.FyreFontWeight
import dev.fyre.bridge.FyreInputEvent
import dev.fyre.bridge.FyreInterfaceOrientation
import dev.fyre.bridge.FyreNodeID
import dev.fyre.bridge.FyreNodeKind
import dev.fyre.bridge.FyreReachabilityState
import dev.fyre.bridge.FyreSizeClass
import dev.fyre.bridge.FyreSpatialMode
import dev.fyre.bridge.FyreSubtreeNode
import dev.fyre.bridge.FyreTabID
import dev.fyre.bridge.FyreTargetPlatform
import dev.fyre.bridge.LocalVMLMockHost
import dev.fyre.bridge.RenderOp
import dev.fyre.jetpack.core.FyreEngine
import dev.fyre.jetpack.core.FyreReachabilityMonitor
import dev.fyre.jetpack.core.FyreReachabilitySnapshot
import dev.fyre.jetpack.core.FyreTabSession
import dev.fyre.showcase.fixtures.AnimationsFixtures
import dev.fyre.showcase.fixtures.NavigationFixtures
import dev.fyre.showcase.fixtures.RuntimeFixtures
import dev.fyre.showcase.fixtures.ShowcaseFixtures
import dev.fyre.showcase.fixtures.ShowcaseFontResourceFetcher
import dev.fyre.showcase.fixtures.ShowcaseImageResourceFetcher
import dev.fyre.showcase.fixtures.VSSFixtures
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URI
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.ceil

/** Tab selector for the live Source Inspector sheet/panel. */
enum class InspectorTab(val label: String) {
    VML("VML"),
    JETPACK_VSS("jetpack.vss"),
    TOKENS_VSS("tokens.vss"),
}

/**
 * Interactive state coordinator driving all 16 screens of the Fyre Jetpack Showcase over
 * [LocalVMLMockHost] and [FyreEngine], using atomic `host.emitOps(...)` mutations so interactive
 * updates never trigger full-document reloads.
 */
class ShowcaseController(
    initialRoute: ShowcaseRoute = ShowcaseRoute.COUNTER,
    mainDispatcher: CoroutineDispatcher? = null,
    appContext: Context? = null,
) {
    private val resolvedAppContext: Context? = appContext?.applicationContext ?: appContext

    val host: LocalVMLMockHost = LocalVMLMockHost().apply {
        fontResourceFetcher = ShowcaseFontResourceFetcher()
        imageResourceFetcher = ShowcaseImageResourceFetcher()
    }
    val engine: FyreEngine = if (mainDispatcher != null) {
        FyreEngine(host = host, mainDispatcher = mainDispatcher, appContext = resolvedAppContext)
    } else {
        FyreEngine(host = host, appContext = resolvedAppContext)
    }

    /** Optional OS connectivity monitor automatically wired when [appContext] is provided. */
    val reachability: FyreReachabilityMonitor? = resolvedAppContext?.let {
        FyreReachabilityMonitor.forContext(it, mainDispatcher = engine.mainDispatcher)
    }

    private val controllerScope = CoroutineScope(SupervisorJob() + engine.mainDispatcher)
    private var activeBenchmarkJob: Job? = null

    val sessionsByRoute: SnapshotStateMap<ShowcaseRoute, FyreTabSession> = mutableStateMapOf()

    var selectedRoute: ShowcaseRoute by mutableStateOf(initialRoute)
        private set

    var showSourceInspector: Boolean by mutableStateOf(false)
    var inspectorTab: InspectorTab by mutableStateOf(InspectorTab.VML)

    /** Simulated device target for `/device-native` (`null` means use live Android device profile). */
    var simulatedTarget: FyreTargetPlatform? by mutableStateOf(null)
        private set

    /** Whether simulated offline mode is currently active on [host] for `/lifecycle`. */
    var isOfflineSimulated: Boolean by mutableStateOf(false)
        private set

    /** Latest measured `host.emitOps` latency in milliseconds. */
    var latestCommitLatencyMs: Double? by mutableStateOf(null)
        private set

    /** Nearest-rank p50 commit latency in milliseconds from the 200-op burst benchmark. */
    var benchmarkP50Ms: Double? by mutableStateOf(null)
        private set

    /** Nearest-rank p95 commit latency in milliseconds from the 200-op burst benchmark. */
    var benchmarkP95Ms: Double? by mutableStateOf(null)
        private set

    var benchmarkBurstCount: Int by mutableIntStateOf(0)
        private set

    var benchmarkTotalOps: Int by mutableIntStateOf(0)
        private set

    var isRunningBenchmark: Boolean by mutableStateOf(false)
        private set

    var resiliencyInjectedCount: Int by mutableIntStateOf(0)
        private set

    // Internal per-screen interactive state
    private var counterValue: Int = 0
    private var counterInteractions: Int = 0
    private val counterHistory = ArrayDeque<String>()

    private var deviceNativeActionCount: Int = 0
    private var liveDeviceProfileBackup: FyreClientProfile? = null

    private var customFontURLText: String = ""
    private var activeFontLoadJob: Job? = null
    private var fontLoadGeneration: Long = 0L

    private var vssCompact: Boolean = false
    private var vssHighlighted: Boolean = false
    private var vssReset: Boolean = false
    private var vssThemeIndex: Int = 0
    private var vssPadIndex: Int = 1 // 0 -> 10, 1 -> 16, 2 -> 24

    private var formName: String = "Ada Lovelace"
    private var formNote: String = "VML"
    private var formLiveSync: Boolean = true
    private var formTerms: Boolean = true
    private var formPlan: String = "Pro"
    private var formVolume: Int = 65

    private var indicatorProgress: Double = 0.65
    private var indicatorBadgeCount: Int = 3

    private var collectionsTabIndex: Int = 0
    private var collectionsFilterCoreOnly: Boolean = false

    // Shapes, Colors & Effects (/graphics)
    private var gfxRotationDegrees: Int = 0
    private var gfxScalePercent: Int = 100
    private var gfxAlphaPercent: Int = 100

    // Animations & Motion (/animations)
    private var animRaceFinished: Boolean = false
    private var animWaveLifted: Boolean = false
    private var animCardFlipped: Boolean = false
    private var animHeroExpanded: Boolean = false
    private var animKeyframeTrigger: Int = 0
    private var animPhasePlaying: Boolean = true
    private var animCounterValue: Int = 128
    private var animBannerVisible: Boolean = true

    // Navigation, Sheets & Dialogs (/navigation)
    private var navSheetPings: Int = 0
    private var navCoverPings: Int = 0

    // Lifecycle & PWA (/lifecycle)
    private var lifecycleCounterValue: Int = 0

    // Resiliency & Benchmark (/resiliency, /benchmark)
    private val injectedFaultNodeIDs = mutableListOf<FyreNodeID>()
    private val benchmarkSamplesMs = mutableListOf<Double>()
    private val dialogIDCounter = AtomicLong(1L)
    private val pendingDialogs = HashMap<Long, Pair<FyreTabID, String>>()

    init {
        engine.lifecycleTemplates.registerBundledVML(RuntimeFixtures.bundledLifecycleVML)

        ShowcaseFixtures.registerAll(
            host = host,
            deviceNativeActionCountProvider = { deviceNativeActionCount },
            collectionsStateProvider = { collectionsTabIndex to collectionsFilterCoreOnly },
            navigationDepthProvider = { sessionsByRoute[ShowcaseRoute.NAVIGATION]?.historyDepth ?: 0 },
        )

        host.onInput { _, tabID, event ->
            handleInputEvent(tabID, event)
        }

        host.onDialogResponse { _, requestID, response ->
            handleDialogResponse(requestID, response)
        }
    }

    /** Starts the engine and opens the active route if not already open. */
    suspend fun start(): FyreTabSession {
        if (!engine.isStarted) {
            engine.start()
        }
        return openRoute(selectedRoute)
    }

    /** Selects [route] and opens its [FyreTabSession] if not yet created. */
    suspend fun selectRoute(route: ShowcaseRoute): FyreTabSession {
        if (selectedRoute == ShowcaseRoute.LIFECYCLE_AND_PWA &&
            route != ShowcaseRoute.LIFECYCLE_AND_PWA &&
            isOfflineSimulated
        ) {
            setOfflineMode(false)
        }
        if (selectedRoute == ShowcaseRoute.DEVICE_NATIVE &&
            route != ShowcaseRoute.DEVICE_NATIVE &&
            simulatedTarget != null
        ) {
            restoreLiveProfileIfNeeded()
        }
        selectedRoute = route
        if (route == ShowcaseRoute.VSS_STYLESHEETS && inspectorTab == InspectorTab.VML) {
            // Keep VML as default; user can switch to jetpack.vss / tokens.vss in inspector.
        } else if (route != ShowcaseRoute.VSS_STYLESHEETS && inspectorTab != InspectorTab.VML) {
            inspectorTab = InspectorTab.VML
        }
        return openRoute(route)
    }

    /** Ensures [route] has an active open [FyreTabSession], returning it immediately if cached. */
    suspend fun openRoute(route: ShowcaseRoute): FyreTabSession {
        if (!engine.isStarted) {
            engine.start()
        }
        sessionsByRoute[route]?.let { existing ->
            if (route == ShowcaseRoute.DEVICE_NATIVE && simulatedTarget != null) {
                applySimulatedProfile(simulatedTarget!!)
            }
            return existing
        }
        if (route == ShowcaseRoute.DEVICE_NATIVE && simulatedTarget != null) {
            applySimulatedProfile(simulatedTarget!!)
        }
        val session = engine.openTab(initialURL = null)
        sessionsByRoute[route] = session
        session.navigate(route.url)
        return session
    }

    /** Reloads the currently selected route's tab session and resets its local demo state. */
    suspend fun reloadCurrentRoute() {
        resetStateForRoute(selectedRoute)
        val session = sessionsByRoute[selectedRoute] ?: openRoute(selectedRoute)
        session.reload()
    }

    /** Joins any in-flight font download coroutine launched by `/typography` buttons (useful in tests). */
    suspend fun awaitPendingFontLoad() {
        activeFontLoadJob?.join()
    }

    /** Joins any in-flight asynchronous `/benchmark` burst coroutine (useful in tests). */
    suspend fun awaitPendingBenchmark() {
        activeBenchmarkJob?.join()
    }

    private fun resetStateForRoute(route: ShowcaseRoute) {
        when (route) {
            ShowcaseRoute.COUNTER -> {
                counterValue = 0
                counterInteractions = 0
                counterHistory.clear()
            }

            ShowcaseRoute.DEVICE_NATIVE -> {
                deviceNativeActionCount = 0
            }

            ShowcaseRoute.TYPOGRAPHY -> {
                activeFontLoadJob?.cancel()
                activeFontLoadJob = null
                fontLoadGeneration += 1L
                customFontURLText = ""
            }

            ShowcaseRoute.VSS_STYLESHEETS -> {
                vssCompact = false
                vssHighlighted = false
                vssReset = false
                vssThemeIndex = 0
                vssPadIndex = 1
            }

            ShowcaseRoute.FORMS -> {
                formName = "Ada Lovelace"
                formNote = "VML"
                formLiveSync = true
                formTerms = true
                formPlan = "Pro"
                formVolume = 65
            }

            ShowcaseRoute.INDICATORS -> {
                indicatorProgress = 0.65
                indicatorBadgeCount = 3
            }

            ShowcaseRoute.COLLECTIONS -> {
                collectionsTabIndex = 0
                collectionsFilterCoreOnly = false
            }

            ShowcaseRoute.GRAPHICS_AND_EFFECTS -> {
                gfxRotationDegrees = 0
                gfxScalePercent = 100
                gfxAlphaPercent = 100
            }

            ShowcaseRoute.ANIMATIONS -> {
                animRaceFinished = false
                animWaveLifted = false
                animCardFlipped = false
                animHeroExpanded = false
                animKeyframeTrigger = 0
                animPhasePlaying = true
                animCounterValue = 128
                animBannerVisible = true
            }

            ShowcaseRoute.NAVIGATION -> {
                navSheetPings = 0
                navCoverPings = 0
            }

            ShowcaseRoute.LIFECYCLE_AND_PWA -> {
                lifecycleCounterValue = 0
            }

            ShowcaseRoute.RESILIENCY_LAB -> {
                injectedFaultNodeIDs.clear()
                onMain { resiliencyInjectedCount = 0 }
            }

            ShowcaseRoute.BENCHMARK -> {
                activeBenchmarkJob?.cancel()
                activeBenchmarkJob = null
                synchronized(benchmarkSamplesMs) { benchmarkSamplesMs.clear() }
                onMain {
                    benchmarkP50Ms = null
                    benchmarkP95Ms = null
                    benchmarkBurstCount = 0
                    benchmarkTotalOps = 0
                    latestCommitLatencyMs = null
                    isRunningBenchmark = false
                }
            }

            ShowcaseRoute.BUTTONS_AND_CHIPS,
            ShowcaseRoute.LAYOUT_AND_GRIDS,
            ShowcaseRoute.IMAGES_AND_MEDIA,
            -> Unit
        }
    }

    /** Returns the source text currently shown in the Source Inspector for [tab]. */
    fun inspectorSource(tab: InspectorTab = inspectorTab, route: ShowcaseRoute = selectedRoute): String {
        val session = sessionsByRoute[route]
        return when (tab) {
            InspectorTab.VML -> ShowcaseFixtures.sourceVML(
                route = route,
                profile = host.currentClientProfile,
                deviceNativeActionCount = deviceNativeActionCount,
                collectionsTabIndex = collectionsTabIndex,
                collectionsFilterCoreOnly = collectionsFilterCoreOnly,
                currentURL = session?.currentURL,
                navigationDepth = session?.historyDepth ?: 0,
            )

            InspectorTab.JETPACK_VSS -> VSSFixtures.jetpackStylesheet
            InspectorTab.TOKENS_VSS -> VSSFixtures.tokensStylesheet
        }
    }

    // ============================================================
    // Device Native Simulator Controls (/device-native)
    // ============================================================

    suspend fun selectSimulatedTarget(target: FyreTargetPlatform?) {
        if (target == null) {
            simulatedTarget = null
            restoreLiveProfileIfNeeded()
        } else {
            if (liveDeviceProfileBackup == null) {
                liveDeviceProfileBackup = engine.currentClientProfile ?: host.currentClientProfile
            }
            simulatedTarget = target
            applySimulatedProfile(target)
        }
        val session = sessionsByRoute[ShowcaseRoute.DEVICE_NATIVE] ?: return
        session.reload()
    }

    private suspend fun applySimulatedProfile(target: FyreTargetPlatform) {
        val base = liveDeviceProfileBackup ?: engine.currentClientProfile ?: host.currentClientProfile
        val isLarge = target == FyreTargetPlatform.TABLET ||
            target == FyreTargetPlatform.FOLDABLE ||
            target == FyreTargetPlatform.ANDROID_TV ||
            target == FyreTargetPlatform.ANDROID_XR
        val simulated = base.copy(
            target = target,
            input = target.defaultPrimaryInput,
            spatial = if (target == FyreTargetPlatform.ANDROID_XR) FyreSpatialMode.WINDOW else FyreSpatialMode.NONE,
            orientation = if (isLarge) FyreInterfaceOrientation.LANDSCAPE else FyreInterfaceOrientation.PORTRAIT,
            horizontalSizeClass = if (isLarge) FyreSizeClass.REGULAR else FyreSizeClass.COMPACT,
            verticalSizeClass = if (target == FyreTargetPlatform.WEAR_OS) FyreSizeClass.COMPACT else FyreSizeClass.REGULAR,
        )
        engine.syncClientProfile(simulated)
    }

    private suspend fun restoreLiveProfileIfNeeded() {
        val backup = liveDeviceProfileBackup ?: return
        liveDeviceProfileBackup = null
        engine.syncClientProfile(backup)
    }

    // ============================================================
    // Lifecycle & PWA Simulator Controls (/lifecycle)
    // ============================================================

    suspend fun setOfflineMode(offline: Boolean) {
        isOfflineSimulated = offline
        host.setSimulatedOffline(offline)
        reachability?.statusOverride = if (offline) FyreReachabilitySnapshot.OFFLINE else null
        engine.setNetworkReachability(
            FyreReachabilityState(
                isConnected = !offline,
                interfaceKind = if (offline) "none" else "wifi",
            ),
        )
    }

    suspend fun simulateLifecycleOnline() {
        setOfflineMode(false)
        val session = openRoute(ShowcaseRoute.LIFECYCLE_AND_PWA)
        session.navigate(ShowcaseRoute.LIFECYCLE_AND_PWA.url)
    }

    suspend fun simulateLifecycleOfflineCacheHit() {
        val session = openRoute(ShowcaseRoute.LIFECYCLE_AND_PWA)
        setOfflineMode(true)
        session.navigate(ShowcaseFixtures.previewURL(RuntimeFixtures.LIFECYCLE_CACHED_PATH))
    }

    suspend fun simulateLifecycleOfflineCacheMiss() {
        val session = openRoute(ShowcaseRoute.LIFECYCLE_AND_PWA)
        setOfflineMode(true)
        session.navigate(ShowcaseFixtures.previewURL(RuntimeFixtures.LIFECYCLE_UNCACHED_PATH))
    }

    suspend fun simulateLifecycleHttp503() {
        val session = openRoute(ShowcaseRoute.LIFECYCLE_AND_PWA)
        setOfflineMode(false)
        session.navigate(ShowcaseFixtures.previewURL(RuntimeFixtures.LIFECYCLE_503_PATH))
    }

    suspend fun reconnectLifecycle() {
        setOfflineMode(false)
        val session = openRoute(ShowcaseRoute.LIFECYCLE_AND_PWA)
        if (session.currentURL == ShowcaseFixtures.previewURL(RuntimeFixtures.LIFECYCLE_503_PATH)) {
            session.navigate(ShowcaseRoute.LIFECYCLE_AND_PWA.url)
        } else {
            session.reload()
        }
    }

    // ============================================================
    // 200-Op Live Burst Benchmark (/benchmark)
    // ============================================================

    fun runBenchmarkBurst(tabIDOverride: FyreTabID? = null, burstRepeats: Int = 1) {
        val tabID = tabIDOverride ?: sessionsByRoute[ShowcaseRoute.BENCHMARK]?.tabID ?: return
        if (engine.mainDispatcher === Dispatchers.Unconfined) {
            executeBenchmarkBurstSync(tabID, burstRepeats)
            return
        }
        if (activeBenchmarkJob?.isActive == true) return
        onMain { isRunningBenchmark = true }
        activeBenchmarkJob = controllerScope.launch(Dispatchers.Default) {
            try {
                executeBenchmarkBurstSync(tabID, burstRepeats)
            } finally {
                onMain { isRunningBenchmark = false }
            }
        }
    }

    private fun executeBenchmarkBurstSync(tabID: FyreTabID, burstRepeats: Int) {
        val root = host.nodeSnapshot(tabID) ?: return

        onMain { isRunningBenchmark = true }
        try {
            val rowTargets = ArrayList<Pair<FyreNodeID, Boolean>>(RuntimeFixtures.BENCHMARK_ROW_COUNT)
            for (i in 0 until RuntimeFixtures.BENCHMARK_ROW_COUNT) {
                val el = findByExplicitID(root, "bench-row-$i") ?: continue
                val textNode = el.children.firstOrNull { it.kind == FyreNodeKind.TEXT }
                if (textNode != null) {
                    rowTargets.add(textNode.id to true)
                } else {
                    rowTargets.add(el.id to false)
                }
            }

            var bursts = benchmarkBurstCount
            var totalOps = benchmarkTotalOps
            var lastElapsedMs: Double? = null
            var lastP50: Double? = null
            var lastP95: Double? = null

            repeat(burstRepeats.coerceAtLeast(1)) {
                val nextBurst = bursts + 1
                for (round in 1..RuntimeFixtures.BENCHMARK_ROUNDS_PER_BURST) {
                    val ops = ArrayList<RenderOp>(rowTargets.size)
                    for ((idx, target) in rowTargets.withIndex()) {
                        val value = "b$nextBurst · r$round · #${idx + 1}"
                        if (target.second) {
                            ops.add(RenderOp.SetText(target.first, value))
                        } else {
                            ops.add(RenderOp.SetAttribute(target.first, "text", value))
                        }
                    }
                    val elapsedMs = emitTimedOps(tabID, ops)
                    lastElapsedMs = elapsedMs
                    val (p50, p95) = recordBenchmarkSample(elapsedMs)
                    lastP50 = p50
                    lastP95 = p95
                }
                bursts = nextBurst
                totalOps += RuntimeFixtures.BENCHMARK_OPS_PER_BURST
                val snapshotBurst = bursts
                val snapshotTotal = totalOps
                onMain {
                    benchmarkBurstCount = snapshotBurst
                    benchmarkTotalOps = snapshotTotal
                }
            }

            val p50Text = (lastP50 ?: benchmarkP50Ms)?.let { String.format(Locale.US, "%.2f ms", it) } ?: "-- ms"
            val p95Text = (lastP95 ?: benchmarkP95Ms)?.let { String.format(Locale.US, "%.2f ms", it) } ?: "-- ms"
            val latestText = (lastElapsedMs ?: latestCommitLatencyMs)?.let { String.format(Locale.US, "%.2f ms", it) } ?: "-- ms"

            val summaryOps = mutableListOf<RenderOp>()
            setTextOp(root, "bench-latest", latestText)?.let(summaryOps::add)
            setTextOp(root, "bench-p50", p50Text)?.let(summaryOps::add)
            setTextOp(root, "bench-p95", p95Text)?.let(summaryOps::add)
            setTextOp(root, "bench-bursts", bursts.toString())?.let(summaryOps::add)
            setTextOp(root, "bench-total-ops", "$totalOps ops")?.let(summaryOps::add)
            setTextOp(
                root,
                "bench-summary",
                "Burst #$bursts complete ($totalOps total ops) · latest=$latestText · p50=$p50Text · p95=$p95Text",
            )?.let(summaryOps::add)
            if (summaryOps.isNotEmpty()) {
                host.emitOps(tabID, summaryOps)
            }
        } finally {
            onMain { isRunningBenchmark = false }
        }
    }

    fun resetBenchmarkStats(tabIDOverride: FyreTabID? = null) {
        activeBenchmarkJob?.cancel()
        activeBenchmarkJob = null
        val tabID = tabIDOverride ?: sessionsByRoute[ShowcaseRoute.BENCHMARK]?.tabID ?: return
        val root = host.nodeSnapshot(tabID) ?: return

        synchronized(benchmarkSamplesMs) { benchmarkSamplesMs.clear() }
        onMain {
            benchmarkP50Ms = null
            benchmarkP95Ms = null
            benchmarkBurstCount = 0
            benchmarkTotalOps = 0
            latestCommitLatencyMs = null
            isRunningBenchmark = false
        }

        val ops = mutableListOf<RenderOp>()
        setTextOp(root, "bench-latest", "-- ms")?.let(ops::add)
        setTextOp(root, "bench-p50", "-- ms")?.let(ops::add)
        setTextOp(root, "bench-p95", "-- ms")?.let(ops::add)
        setTextOp(root, "bench-bursts", "0")?.let(ops::add)
        setTextOp(root, "bench-total-ops", "0 ops")?.let(ops::add)
        setTextOp(
            root,
            "bench-summary",
            "Idle — tap Run 200-Op Burst to benchmark ${RuntimeFixtures.BENCHMARK_OPS_PER_BURST} atomic RenderOp mutations.",
        )?.let(ops::add)
        for (i in 0 until RuntimeFixtures.BENCHMARK_ROW_COUNT) {
            setTextOp(root, "bench-row-$i", "idle")?.let(ops::add)
        }
        if (ops.isNotEmpty()) {
            host.emitOps(tabID, ops)
        }
    }

    suspend fun shutdown() {
        activeFontLoadJob?.cancel()
        activeFontLoadJob = null
        activeBenchmarkJob?.cancel()
        activeBenchmarkJob = null
        reachability?.stop()
        controllerScope.cancel()
        withContext(engine.mainDispatcher) {
            sessionsByRoute.clear()
        }
        engine.shutdown()
        host.close()
    }

    /**
     * Non-blocking teardown safe to invoke inside Compose `DisposableEffect.onDispose` without
     * relying on a composition-scoped coroutine that gets cancelled immediately on dispose.
     */
    fun shutdownAsync() {
        activeFontLoadJob?.cancel()
        activeFontLoadJob = null
        activeBenchmarkJob?.cancel()
        activeBenchmarkJob = null
        reachability?.stop()
        controllerScope.cancel()
        onMain { sessionsByRoute.clear() }
        engine.shutdownAsync {
            host.close()
        }
    }

    // ============================================================
    // Input Event Router (Atomic RenderOp Diffs)
    // ============================================================

    private fun handleInputEvent(tabID: FyreTabID, event: FyreInputEvent) {
        val root = host.nodeSnapshot(tabID) ?: return
        val targetNode = when (event) {
            is FyreInputEvent.Activate -> findByNodeID(root, event.nodeID)
            is FyreInputEvent.EditControl -> findByNodeID(root, event.nodeID)
            is FyreInputEvent.CustomEvent -> findByNodeID(root, event.nodeID)
            is FyreInputEvent.AttributeMutation -> findByNodeID(root, event.nodeID)
            else -> null
        } ?: return
        val explicitID = targetNode.attributes["id"] ?: return

        when (event) {
            is FyreInputEvent.Activate -> handleActivate(tabID, root, explicitID)
            is FyreInputEvent.EditControl -> handleEditControl(tabID, root, explicitID, event.state)
            is FyreInputEvent.CustomEvent -> handleCustomEvent(tabID, root, targetNode, explicitID, event.name)
            is FyreInputEvent.AttributeMutation -> handleCustomEvent(tabID, root, targetNode, explicitID, event.eventName)
            else -> Unit
        }
    }

    private fun handleCustomEvent(
        tabID: FyreTabID,
        root: FyreSubtreeNode,
        targetNode: FyreSubtreeNode,
        id: String,
        eventName: String,
    ) {
        if (eventName != "dismiss") return
        when (id) {
            "nav-sheet" -> {
                val ops = mutableListOf<RenderOp>(RenderOp.SetAttribute(targetNode.id, "open", "false"))
                setTextOp(root, "nav-modal-status", "ModalBottomSheet dismissed")?.let(ops::add)
                emitTimedOps(tabID, ops)
            }

            "nav-cover" -> {
                val ops = mutableListOf<RenderOp>(RenderOp.SetAttribute(targetNode.id, "open", "false"))
                setTextOp(root, "nav-modal-status", "FullScreenDialog dismissed")?.let(ops::add)
                emitTimedOps(tabID, ops)
            }

            "demo-dropdown-menu" -> {
                emitTimedOps(tabID, listOf(RenderOp.SetAttribute(targetNode.id, "expanded", "false")))
            }
        }
    }

    private fun handleActivate(tabID: FyreTabID, root: FyreSubtreeNode, id: String) {
        when (id) {
            // 1. Counter
            "btn-counter-increment" -> applyCounterDelta(tabID, root, +1)
            "btn-counter-decrement" -> applyCounterDelta(tabID, root, -1)
            "btn-counter-add-ten" -> applyCounterDelta(tabID, root, +10)
            "btn-counter-sub-ten" -> applyCounterDelta(tabID, root, -10)
            "btn-counter-reset" -> applyCounterReset(tabID, root)

            // 2. Device Native
            "btn-dn-ping" -> {
                deviceNativeActionCount += 1
                val currentText = findByExplicitID(root, "btn-dn-ping")?.let(::collectText).orEmpty()
                val prefix = currentText.substringBefore(" (").ifBlank { "Action" }
                setTextOp(root, "btn-dn-ping", "$prefix ($deviceNativeActionCount)")?.let {
                    emitTimedOps(tabID, listOf(it))
                }
            }

            // 3. Typography, Web Fonts & Formatters
            "btn-font-load-editorial" -> launchRemoteFontLoad(
                tabID = tabID,
                descriptors = listOf(
                    FyreFontFaceDescriptor(
                        family = "FyreEditorial",
                        sourceURL = "https://fonts.fyre.local/editorial.ttf",
                        weight = FyreFontWeight.REGULAR,
                        style = FyreFontStyle.NORMAL,
                        display = FyreFontDisplay.SWAP,
                    ),
                    FyreFontFaceDescriptor(
                        family = "FyreEditorial",
                        sourceURL = "https://fonts.fyre.local/editorial-italic.ttf",
                        weight = FyreFontWeight.REGULAR,
                        style = FyreFontStyle.ITALIC,
                        display = FyreFontDisplay.SWAP,
                    ),
                ),
                label = "FyreEditorial",
            )
            "btn-font-load-typewriter" -> launchRemoteFontLoad(
                tabID = tabID,
                descriptors = listOf(
                    FyreFontFaceDescriptor(
                        family = "FyreTypewriter",
                        sourceURL = "https://fonts.fyre.local/typewriter.ttf",
                        weight = FyreFontWeight.REGULAR,
                        style = FyreFontStyle.NORMAL,
                        display = FyreFontDisplay.SWAP,
                    ),
                ),
                label = "FyreTypewriter",
            )
            "btn-font-load-playfair" -> launchRemoteFontLoad(
                tabID = tabID,
                descriptors = listOf(
                    FyreFontFaceDescriptor(
                        family = "FyreRemoteCustom",
                        sourceURL = GOOGLE_FONT_PLAYFAIR_URL,
                        weight = FyreFontWeight.REGULAR,
                        style = FyreFontStyle.NORMAL,
                        display = FyreFontDisplay.SWAP,
                    ),
                ),
                label = "Playfair Display (HTTPS)",
            )
            "btn-font-load-jetbrains" -> launchRemoteFontLoad(
                tabID = tabID,
                descriptors = listOf(
                    FyreFontFaceDescriptor(
                        family = "FyreRemoteCustom",
                        sourceURL = GOOGLE_FONT_JETBRAINS_URL,
                        weight = FyreFontWeight.REGULAR,
                        style = FyreFontStyle.NORMAL,
                        display = FyreFontDisplay.SWAP,
                    ),
                ),
                label = "JetBrains Mono (HTTPS)",
            )
            "btn-font-load-pacifico" -> launchRemoteFontLoad(
                tabID = tabID,
                descriptors = listOf(
                    FyreFontFaceDescriptor(
                        family = "FyreRemoteCustom",
                        sourceURL = GOOGLE_FONT_PACIFICO_URL,
                        weight = FyreFontWeight.REGULAR,
                        style = FyreFontStyle.NORMAL,
                        display = FyreFontDisplay.SWAP,
                    ),
                ),
                label = "Pacifico (HTTPS)",
            )
            "btn-font-load-url" -> {
                val raw = customFontURLText.trim()
                val parsed = runCatching { URI(raw) }.getOrNull()
                val scheme = parsed?.scheme?.lowercase()
                if (raw.isEmpty() || (scheme != "http" && scheme != "https")) {
                    emitRemoteFontStatus(
                        tabID = tabID,
                        root = root,
                        badge = "invalid url",
                        status = "Enter a valid http:// or https:// URL pointing to a raw .ttf or .otf file.",
                    )
                } else {
                    launchRemoteFontLoad(
                        tabID = tabID,
                        descriptors = listOf(
                            FyreFontFaceDescriptor(
                                family = "FyreRemoteCustom",
                                sourceURL = raw,
                                weight = FyreFontWeight.REGULAR,
                                style = FyreFontStyle.NORMAL,
                                display = FyreFontDisplay.SWAP,
                            ),
                        ),
                        label = "Custom URL (FyreRemoteCustom)",
                    )
                }
            }
            "btn-font-reset" -> {
                activeFontLoadJob?.cancel()
                activeFontLoadJob = null
                fontLoadGeneration += 1L
                engine.fontRegistry.clearRemoteFonts()
                emitRemoteFontStatus(
                    tabID = tabID,
                    root = root,
                    badge = "fallback",
                    status = "Cleared remote fonts — Text views swapped back to system fallback.",
                )
            }

            // 4. VSS
            "vss-toggle-compact" -> {
                vssCompact = !vssCompact
                applyVSSState(tabID, root)
            }
            "vss-toggle-highlight" -> {
                vssHighlighted = !vssHighlighted
                applyVSSState(tabID, root)
            }
            "vss-toggle-reset" -> {
                vssReset = !vssReset
                applyVSSState(tabID, root)
            }
            "vss-cycle-theme" -> {
                vssThemeIndex = (vssThemeIndex + 1) % VSS_THEMES.size
                applyVSSState(tabID, root)
            }
            "vss-cycle-pad" -> {
                vssPadIndex = (vssPadIndex + 1) % VSS_PAD_VALUES.size
                applyVSSState(tabID, root)
            }

            // 5. Buttons, Chips & Menus
            "btn-demo-filled" -> updateButtonsEcho(tabID, root, "Activated Filled Button")
            "btn-demo-tonal" -> updateButtonsEcho(tabID, root, "Activated FilledTonalButton")
            "btn-demo-outlined" -> updateButtonsEcho(tabID, root, "Activated OutlinedButton")
            "btn-demo-elevated" -> updateButtonsEcho(tabID, root, "Activated ElevatedButton")
            "btn-demo-text" -> updateButtonsEcho(tabID, root, "Activated TextButton")
            "btn-demo-icon" -> updateButtonsEcho(tabID, root, "Activated IconButton (Favorite)")
            "chip-assist-share" -> updateButtonsEcho(tabID, root, "Activated AssistChip (Share)")
            "fab-demo-add" -> updateButtonsEcho(tabID, root, "Activated FloatingActionButton (+)")
            "fab-demo-extended" -> updateButtonsEcho(tabID, root, "Activated ExtendedFloatingActionButton")
            "btn-demo-menu-open" -> {
                findByExplicitID(root, "demo-dropdown-menu")?.let { menu ->
                    emitTimedOps(tabID, listOf(RenderOp.SetAttribute(menu.id, "expanded", "true")))
                }
            }
            "menu-item-share" -> selectButtonsMenuItem(tabID, root, "Selected DropdownMenuItem: Share Snapshot")
            "menu-item-duplicate" -> selectButtonsMenuItem(tabID, root, "Selected DropdownMenuItem: Duplicate Card")
            "menu-item-archive" -> selectButtonsMenuItem(tabID, root, "Selected DropdownMenuItem: Archive Item")
            "btn-dialog-alert", "btn-nav-dialog-alert" -> emitShowcaseDialog(
                tabID = tabID,
                label = "Alert",
                kind = FyreDialogKind.Alert("Hello from Fyre Jetpack Material 3 AlertDialog!"),
            )
            "btn-dialog-confirm", "btn-nav-dialog-confirm" -> emitShowcaseDialog(
                tabID = tabID,
                label = "Confirm",
                kind = FyreDialogKind.Confirm("Apply atomic RenderCommit diff to this screen?"),
            )
            "btn-dialog-prompt", "btn-nav-dialog-prompt" -> emitShowcaseDialog(
                tabID = tabID,
                label = "Prompt",
                kind = FyreDialogKind.Prompt(
                    message = "Enter a label to echo back into VML:",
                    defaultText = "Jetpack Compose",
                ),
            )

            // 6. Forms Radio & Reset
            "form-radio-starter" -> selectFormPlan(tabID, root, "Starter")
            "form-radio-pro" -> selectFormPlan(tabID, root, "Pro")
            "form-radio-enterprise" -> selectFormPlan(tabID, root, "Enterprise")
            "btn-forms-reset" -> resetFormControls(tabID, root)

            // 7. Indicators
            "btn-ind-dec" -> applyIndicatorProgress(tabID, root, (indicatorProgress - 0.10).coerceIn(0.0, 1.0))
            "btn-ind-inc" -> applyIndicatorProgress(tabID, root, (indicatorProgress + 0.10).coerceIn(0.0, 1.0))
            "btn-ind-complete" -> applyIndicatorProgress(tabID, root, 1.0)
            "btn-ind-reset" -> applyIndicatorProgress(tabID, root, 0.25)
            "btn-ind-badge-add" -> applyIndicatorBadge(tabID, root, indicatorBadgeCount + 1)
            "btn-ind-badge-clear" -> applyIndicatorBadge(tabID, root, 0)

            // 9. Collections Tabs
            "tab-collections-all" -> switchCollectionsTab(tabID, 0)
            "tab-collections-core" -> switchCollectionsTab(tabID, 1)
            "tab-collections-grid" -> switchCollectionsTab(tabID, 2)

            // 10. Shapes, Colors & Effects (/graphics)
            "btn-gfx-reset" -> resetGraphicsEffects(tabID, root)

            // 11. Animations & Motion (/animations)
            "btn-anim-race" -> toggleAnimationRace(tabID, root)
            "btn-anim-wave" -> toggleAnimationWave(tabID, root)
            "btn-anim-flip" -> toggleAnimationFlip(tabID, root)
            "btn-anim-hero" -> toggleAnimationHero(tabID, root)
            "btn-anim-kf-bounce" -> triggerKeyframe(tabID, root, "bounce")
            "btn-anim-kf-spin" -> triggerKeyframe(tabID, root, "spin")
            "btn-anim-kf-shake" -> triggerKeyframe(tabID, root, "shake")
            "btn-anim-phase-toggle" -> togglePhaseAnimators(tabID, root)
            "btn-anim-counter-sub10" -> applyAnimatedCounterDelta(tabID, root, -10)
            "btn-anim-counter-sub1" -> applyAnimatedCounterDelta(tabID, root, -1)
            "btn-anim-counter-add1" -> applyAnimatedCounterDelta(tabID, root, +1)
            "btn-anim-counter-add10" -> applyAnimatedCounterDelta(tabID, root, +10)
            "btn-anim-toggle-visibility" -> {
                animBannerVisible = !animBannerVisible
                val ops = mutableListOf<RenderOp>()
                findByExplicitID(root, "anim-visibility")?.let {
                    ops.add(RenderOp.SetAttribute(it.id, "visible", animBannerVisible.toString()))
                }
                setTextOp(root, "btn-anim-visibility-label", if (animBannerVisible) "Hide Banner" else "Show Banner")
                    ?.let(ops::add)
                if (ops.isNotEmpty()) emitTimedOps(tabID, ops)
            }
            "btn-anim-scene-aurora" -> switchCrossfadeScene(tabID, root, "aurora")
            "btn-anim-scene-sunset" -> switchCrossfadeScene(tabID, root, "sunset")
            "btn-anim-scene-emerald" -> switchCrossfadeScene(tabID, root, "emerald")

            // 12. Images, Icons & AsyncImage (/media)
            "btn-media-aurora" -> switchAsyncMediaImage(
                tabID = tabID,
                root = root,
                url = ShowcaseImageResourceFetcher.AURORA_URL,
                badge = "aurora.png",
                status = "src: ${ShowcaseImageResourceFetcher.AURORA_URL}",
            )
            "btn-media-sunset" -> switchAsyncMediaImage(
                tabID = tabID,
                root = root,
                url = ShowcaseImageResourceFetcher.SUNSET_URL,
                badge = "sunset.png",
                status = "src: ${ShowcaseImageResourceFetcher.SUNSET_URL}",
            )
            "btn-media-emerald" -> switchAsyncMediaImage(
                tabID = tabID,
                root = root,
                url = ShowcaseImageResourceFetcher.EMERALD_URL,
                badge = "emerald.png",
                status = "src: ${ShowcaseImageResourceFetcher.EMERALD_URL}",
            )
            "btn-media-broken" -> switchAsyncMediaImage(
                tabID = tabID,
                root = root,
                url = ShowcaseImageResourceFetcher.BROKEN_URL,
                badge = "broken.png (404)",
                status = "src: ${ShowcaseImageResourceFetcher.BROKEN_URL} (expected 404 error slot)",
            )

            // 13. Navigation, Sheets & Dialogs (/navigation)
            "btn-nav-detail-1" -> {
                engine.session(tabID)?.navigate(ShowcaseFixtures.previewURL(NavigationFixtures.DETAIL_1_PATH))
            }
            "btn-nav-detail-2" -> {
                engine.session(tabID)?.navigate(ShowcaseFixtures.previewURL(NavigationFixtures.DETAIL_2_PATH))
            }
            "btn-nav-back" -> {
                engine.session(tabID)?.goBack()
            }
            "btn-nav-pop-root" -> {
                engine.session(tabID)?.popToRoot()
            }
            "btn-nav-open-sheet" -> setNavModalOpen(tabID, root, "nav-sheet", true, "ModalBottomSheet open")
            "btn-nav-close-sheet" -> setNavModalOpen(tabID, root, "nav-sheet", false, "ModalBottomSheet closed")
            "btn-nav-sheet-ping" -> {
                navSheetPings += 1
                setTextOp(root, "nav-sheet-echo", "Interactive sheet pings: $navSheetPings")?.let {
                    emitTimedOps(tabID, listOf(it))
                }
            }
            "btn-nav-open-cover" -> setNavModalOpen(tabID, root, "nav-cover", true, "FullScreenDialog open")
            "btn-nav-close-cover", "btn-nav-close-cover-icon" -> {
                setNavModalOpen(tabID, root, "nav-cover", false, "FullScreenDialog closed")
            }
            "btn-nav-cover-ping" -> {
                navCoverPings += 1
                setTextOp(root, "nav-cover-echo", "Cover interactions: $navCoverPings")?.let {
                    emitTimedOps(tabID, listOf(it))
                }
            }

            // 14. Lifecycle & PWA (/lifecycle)
            "btn-lifecycle-increment" -> {
                lifecycleCounterValue += 1
                setTextOp(root, "lifecycle-counter-value", lifecycleCounterValue.toString())?.let {
                    emitTimedOps(tabID, listOf(it))
                }
            }
            "btn-lifecycle-go-cached" -> {
                engine.session(tabID)?.navigate(ShowcaseFixtures.previewURL(RuntimeFixtures.LIFECYCLE_CACHED_PATH))
            }
            "btn-lifecycle-go-uncached" -> {
                engine.session(tabID)?.navigate(ShowcaseFixtures.previewURL(RuntimeFixtures.LIFECYCLE_UNCACHED_PATH))
            }
            "btn-lifecycle-go-503" -> {
                engine.session(tabID)?.navigate(ShowcaseFixtures.previewURL(RuntimeFixtures.LIFECYCLE_503_PATH))
            }
            "btn-lifecycle-back-home" -> {
                engine.session(tabID)?.navigate(ShowcaseRoute.LIFECYCLE_AND_PWA.url)
            }

            // 15. Resiliency & Diagnostics (/resiliency)
            "btn-res-unknown-tag" -> injectResiliencyFault(tabID, root, FaultKind.UNKNOWN_TAG)
            "btn-res-casing-typo" -> injectResiliencyFault(tabID, root, FaultKind.CASING_TYPO)
            "btn-res-bad-modifier" -> injectResiliencyFault(tabID, root, FaultKind.BAD_MODIFIER)
            "btn-res-nan-slider" -> injectResiliencyFault(tabID, root, FaultKind.NAN_SLIDER)
            "btn-res-clear" -> clearResiliencyFaults(tabID, root)

            // 16. Live Burst Benchmark (/benchmark)
            "btn-bench-run" -> runBenchmarkBurst(tabID, burstRepeats = 1)
            "btn-bench-run-5x" -> runBenchmarkBurst(tabID, burstRepeats = 5)
            "btn-bench-reset" -> resetBenchmarkStats(tabID)
        }
    }

    private fun handleEditControl(
        tabID: FyreTabID,
        root: FyreSubtreeNode,
        id: String,
        state: FyreControlState,
    ) {
        when (id) {
            "font-custom-url" -> {
                customFontURLText = (state as? FyreControlState.Text)?.value.orEmpty()
            }
            "chip-filter-compose" -> {
                val checked = (state as? FyreControlState.Checked)?.isChecked == true
                updateButtonsEcho(tabID, root, "FilterChip 'Jetpack Compose' -> selected=$checked")
            }
            "chip-filter-vss" -> {
                val checked = (state as? FyreControlState.Checked)?.isChecked == true
                updateButtonsEcho(tabID, root, "FilterChip 'VSS 1.0' -> selected=$checked")
            }
            "form-name" -> {
                formName = (state as? FyreControlState.Text)?.value.orEmpty()
                emitFormEcho(tabID, root)
            }
            "form-note" -> {
                formNote = (state as? FyreControlState.Text)?.value.orEmpty()
                emitFormEcho(tabID, root)
            }
            "form-switch-sync" -> {
                formLiveSync = (state as? FyreControlState.Checked)?.isChecked == true
                emitFormEcho(tabID, root)
            }
            "form-checkbox-terms" -> {
                formTerms = (state as? FyreControlState.Checked)?.isChecked == true
                emitFormEcho(tabID, root)
            }
            "form-slider-volume" -> {
                val num = (state as? FyreControlState.Numeric)?.value ?: return
                if (num.isFinite()) {
                    formVolume = num.toInt().coerceIn(0, 100)
                    emitFormEcho(tabID, root)
                }
            }
            "btn-collections-filter" -> {
                val checked = (state as? FyreControlState.Checked)?.isChecked == true
                if (collectionsFilterCoreOnly != checked) {
                    collectionsFilterCoreOnly = checked
                    engine.session(tabID)?.reload()
                }
            }
            "collections-tabs" -> {
                val idx = (state as? FyreControlState.Selection)?.values?.firstOrNull()?.toIntOrNull()
                if (idx != null && idx in 0..2 && idx != collectionsTabIndex) {
                    switchCollectionsTab(tabID, idx)
                }
            }
            "gfx-rotation-slider" -> {
                val num = (state as? FyreControlState.Numeric)?.value ?: return
                if (num.isFinite()) {
                    gfxRotationDegrees = num.toInt().coerceIn(-180, 180)
                    applyGraphicsEffects(tabID, root)
                }
            }
            "gfx-scale-slider" -> {
                val num = (state as? FyreControlState.Numeric)?.value ?: return
                if (num.isFinite()) {
                    gfxScalePercent = num.toInt().coerceIn(60, 125)
                    applyGraphicsEffects(tabID, root)
                }
            }
            "gfx-alpha-slider" -> {
                val num = (state as? FyreControlState.Numeric)?.value ?: return
                if (num.isFinite()) {
                    gfxAlphaPercent = num.toInt().coerceIn(20, 100)
                    applyGraphicsEffects(tabID, root)
                }
            }
        }
    }

    // ============================================================
    // Screen-Specific Atomic Diff Helpers
    // ============================================================

    private fun applyCounterDelta(tabID: FyreTabID, root: FyreSubtreeNode, delta: Int) {
        val previous = counterValue
        counterValue += delta
        counterInteractions += 1
        val sign = if (delta >= 0) "+$delta" else "$delta"
        if (counterHistory.size >= 5) counterHistory.removeFirst()
        counterHistory.addLast("#$counterInteractions: $previous ($sign) -> $counterValue")

        val ops = mutableListOf<RenderOp>()
        setTextOp(root, "counter-value", counterValue.toString())?.let(ops::add)
        setTextOp(root, "counter-status", "Live diff · $counterInteractions interactions")?.let(ops::add)
        setTextOp(root, "counter-history", counterHistory.joinToString("\n"))?.let(ops::add)
        if (ops.isNotEmpty()) emitTimedOps(tabID, ops)
    }

    private fun applyCounterReset(tabID: FyreTabID, root: FyreSubtreeNode) {
        counterValue = 0
        counterInteractions += 1
        counterHistory.clear()
        counterHistory.addLast("#$counterInteractions: reset -> 0")

        val ops = mutableListOf<RenderOp>()
        setTextOp(root, "counter-value", "0")?.let(ops::add)
        setTextOp(root, "counter-status", "Reset · $counterInteractions interactions")?.let(ops::add)
        setTextOp(root, "counter-history", counterHistory.joinToString("\n"))?.let(ops::add)
        if (ops.isNotEmpty()) emitTimedOps(tabID, ops)
    }

    private fun launchRemoteFontLoad(
        tabID: FyreTabID,
        descriptors: List<FyreFontFaceDescriptor>,
        label: String,
    ) {
        activeFontLoadJob?.cancel()
        fontLoadGeneration += 1L
        val generation = fontLoadGeneration

        host.nodeSnapshot(tabID)?.let { currentRoot ->
            emitRemoteFontStatus(
                tabID = tabID,
                root = currentRoot,
                badge = "loading...",
                status = "Fetching $label...",
            )
        }

        activeFontLoadJob = controllerScope.launch {
            var allLoaded = descriptors.isNotEmpty()
            for (descriptor in descriptors) {
                val ok = engine.fontRegistry.loadNow(descriptor, baseURL = ShowcaseRoute.TYPOGRAPHY.url)
                if (!ok) allLoaded = false
            }
            if (generation != fontLoadGeneration) return@launch
            val freshRoot = host.nodeSnapshot(tabID) ?: return@launch
            val loadedNames = descriptors.map { it.family }.distinct().filter { engine.fontRegistry.isLoaded(it) }
            if (allLoaded && loadedNames.isNotEmpty()) {
                emitRemoteFontStatus(
                    tabID = tabID,
                    root = freshRoot,
                    badge = "loaded",
                    status = "Loaded $label (${loadedNames.joinToString(", ")}) -> FyreFontRegistry swapped live.",
                )
            } else {
                emitRemoteFontStatus(
                    tabID = tabID,
                    root = freshRoot,
                    badge = "failed",
                    status = "Failed to load $label — verify network connectivity and a direct .ttf/.otf URL.",
                )
            }
        }
    }

    private fun emitRemoteFontStatus(
        tabID: FyreTabID,
        root: FyreSubtreeNode,
        badge: String,
        status: String,
    ) {
        val ops = mutableListOf<RenderOp>()
        setTextOp(root, "font-remote-badge", badge)?.let(ops::add)
        setTextOp(root, "font-remote-status", status)?.let(ops::add)
        if (ops.isNotEmpty()) emitTimedOps(tabID, ops)
    }

    private fun applyVSSState(tabID: FyreTabID, root: FyreSubtreeNode) {
        val theme = VSS_THEMES[vssThemeIndex]
        val pad = VSS_PAD_VALUES[vssPadIndex]
        val classes = buildList {
            add("vss-card")
            if (vssCompact) add("compact")
            if (vssHighlighted) add("highlighted")
            theme.className?.let { add(it) }
            if (vssReset) add("vss-unstyled")
        }.joinToString(" ")

        val status = "classes: $classes · theme: ${theme.label.lowercase()} (${theme.hex}) · " +
            "data-pad: $pad · compact: ${onOff(vssCompact)} · highlight: ${onOff(vssHighlighted)} · reset: ${onOff(vssReset)}"

        val ops = mutableListOf<RenderOp>()
        findByExplicitID(root, "vss-live-card")?.let { card ->
            ops.add(RenderOp.SetAttribute(card.id, "class", classes))
            ops.add(RenderOp.SetAttribute(card.id, "data-pad", pad.toString()))
            ops.add(RenderOp.SetAttribute(card.id, "data-radius", pad.toString()))
        }
        setTextOp(root, "vss-live-status", status)?.let(ops::add)
        setTextOp(root, "vss-toggle-compact-label", "Compact: ${if (vssCompact) "On" else "Off"}")?.let(ops::add)
        setTextOp(root, "vss-toggle-highlight-label", "Highlight: ${if (vssHighlighted) "On" else "Off"}")?.let(ops::add)
        setTextOp(root, "vss-toggle-reset-label", "Reset: ${if (vssReset) "On" else "Off"}")?.let(ops::add)
        setTextOp(root, "vss-cycle-theme-label", "Theme: ${theme.label}")?.let(ops::add)
        setTextOp(root, "vss-cycle-pad-label", "data-pad: $pad")?.let(ops::add)
        if (ops.isNotEmpty()) emitTimedOps(tabID, ops)
    }

    private fun selectButtonsMenuItem(tabID: FyreTabID, root: FyreSubtreeNode, message: String) {
        val ops = mutableListOf<RenderOp>()
        findByExplicitID(root, "demo-dropdown-menu")?.let { menu ->
            ops.add(RenderOp.SetAttribute(menu.id, "expanded", "false"))
        }
        setTextOp(root, "buttons-last-action", message)?.let(ops::add)
        if (ops.isNotEmpty()) emitTimedOps(tabID, ops)
    }

    private fun updateButtonsEcho(tabID: FyreTabID, root: FyreSubtreeNode, message: String) {
        setTextOp(root, "buttons-last-action", message)?.let {
            emitTimedOps(tabID, listOf(it))
        }
    }

    private fun emitShowcaseDialog(tabID: FyreTabID, label: String, kind: FyreDialogKind) {
        val requestID = dialogIDCounter.getAndIncrement()
        pendingDialogs[requestID] = tabID to label
        host.emitDialog(FyreDialogRequest(id = requestID, tabID = tabID, kind = kind))
    }

    private fun handleDialogResponse(requestID: Long, response: FyreDialogResponse) {
        val (tabID, label) = pendingDialogs.remove(requestID) ?: return
        val root = host.nodeSnapshot(tabID) ?: return
        val msg = when (response) {
            is FyreDialogResponse.Accepted -> {
                val text = response.text
                if (text != null) "$label accepted -> \"$text\"" else "$label accepted"
            }
            FyreDialogResponse.Dismissed -> "$label dismissed"
        }
        val ops = mutableListOf<RenderOp>()
        setTextOp(root, "nav-dialog-result", msg)?.let(ops::add)
        setTextOp(root, "buttons-last-action", msg)?.let(ops::add)
        if (ops.isNotEmpty()) emitTimedOps(tabID, ops)
    }

    private fun selectFormPlan(tabID: FyreTabID, root: FyreSubtreeNode, plan: String) {
        formPlan = plan
        val ops = mutableListOf<RenderOp>()
        findByExplicitID(root, "form-radio-starter")?.let {
            ops.add(RenderOp.SetControlState(it.id, FyreControlState.Checked(plan == "Starter")))
        }
        findByExplicitID(root, "form-radio-pro")?.let {
            ops.add(RenderOp.SetControlState(it.id, FyreControlState.Checked(plan == "Pro")))
        }
        findByExplicitID(root, "form-radio-enterprise")?.let {
            ops.add(RenderOp.SetControlState(it.id, FyreControlState.Checked(plan == "Enterprise")))
        }
        appendFormEchoOps(root, ops)
        if (ops.isNotEmpty()) emitTimedOps(tabID, ops)
    }

    private fun resetFormControls(tabID: FyreTabID, root: FyreSubtreeNode) {
        formName = "Ada Lovelace"
        formNote = "VML"
        formLiveSync = true
        formTerms = true
        formPlan = "Pro"
        formVolume = 65

        val ops = mutableListOf<RenderOp>()
        findByExplicitID(root, "form-name")?.let {
            ops.add(RenderOp.SetControlState(it.id, FyreControlState.Text(formName)))
        }
        findByExplicitID(root, "form-note")?.let {
            ops.add(RenderOp.SetControlState(it.id, FyreControlState.Text(formNote)))
        }
        findByExplicitID(root, "form-switch-sync")?.let {
            ops.add(RenderOp.SetControlState(it.id, FyreControlState.Checked(formLiveSync)))
        }
        findByExplicitID(root, "form-checkbox-terms")?.let {
            ops.add(RenderOp.SetControlState(it.id, FyreControlState.Checked(formTerms)))
        }
        findByExplicitID(root, "form-radio-starter")?.let {
            ops.add(RenderOp.SetControlState(it.id, FyreControlState.Checked(false)))
        }
        findByExplicitID(root, "form-radio-pro")?.let {
            ops.add(RenderOp.SetControlState(it.id, FyreControlState.Checked(true)))
        }
        findByExplicitID(root, "form-radio-enterprise")?.let {
            ops.add(RenderOp.SetControlState(it.id, FyreControlState.Checked(false)))
        }
        findByExplicitID(root, "form-slider-volume")?.let {
            ops.add(RenderOp.SetControlState(it.id, FyreControlState.Numeric(65.0, 0.0, 100.0, 5.0)))
        }
        appendFormEchoOps(root, ops)
        if (ops.isNotEmpty()) emitTimedOps(tabID, ops)
    }

    private fun emitFormEcho(tabID: FyreTabID, root: FyreSubtreeNode) {
        val ops = mutableListOf<RenderOp>()
        appendFormEchoOps(root, ops)
        if (ops.isNotEmpty()) emitTimedOps(tabID, ops)
    }

    private fun appendFormEchoOps(root: FyreSubtreeNode, ops: MutableList<RenderOp>) {
        val summary = "name=\"$formName\" · note=\"$formNote\" · liveSync=$formLiveSync · " +
            "terms=$formTerms · plan=$formPlan · volume=$formVolume"
        setTextOp(root, "forms-state-echo", summary)?.let(ops::add)
        setTextOp(root, "form-slider-label", "$formVolume%")?.let(ops::add)
    }

    private fun applyIndicatorProgress(tabID: FyreTabID, root: FyreSubtreeNode, value: Double) {
        indicatorProgress = value
        val formatted = String.format(Locale.US, "%.2f", value)
        val pct = "${(value * 100).toInt()}%"
        val ops = mutableListOf<RenderOp>()
        findByExplicitID(root, "ind-linear")?.let { ops.add(RenderOp.SetAttribute(it.id, "progress", formatted)) }
        findByExplicitID(root, "ind-circular")?.let { ops.add(RenderOp.SetAttribute(it.id, "progress", formatted)) }
        setTextOp(root, "ind-progress-label", pct)?.let(ops::add)
        if (ops.isNotEmpty()) emitTimedOps(tabID, ops)
    }

    private fun applyIndicatorBadge(tabID: FyreTabID, root: FyreSubtreeNode, count: Int) {
        indicatorBadgeCount = count
        val ops = mutableListOf<RenderOp>()
        findByExplicitID(root, "ind-badged-inbox")?.let {
            ops.add(RenderOp.SetAttribute(it.id, "badge", count.toString()))
        }
        findByExplicitID(root, "ind-standalone-badge")?.let {
            ops.add(RenderOp.SetAttribute(it.id, "text", "$count unread"))
        }
        if (ops.isNotEmpty()) emitTimedOps(tabID, ops)
    }

    private fun switchCollectionsTab(tabID: FyreTabID, index: Int) {
        if (collectionsTabIndex == index) return
        collectionsTabIndex = index
        engine.session(tabID)?.reload()
    }

    // ---- Graphics Playground (/graphics) ----

    private fun applyGraphicsEffects(tabID: FyreTabID, root: FyreSubtreeNode) {
        val scaleFloat = String.format(Locale.US, "%.2f", gfxScalePercent / 100.0)
        val alphaFloat = String.format(Locale.US, "%.2f", gfxAlphaPercent / 100.0)
        val nextStyle = "width(220.dp).height(112.dp).rotate(${gfxRotationDegrees}f).scale(${scaleFloat}f).alpha(${alphaFloat}f)." +
            "shadow(elevation = 8.dp, shape = RoundedCornerShape(18.dp))." +
            "background(Brush.linearGradient([#4f46e5, #9333ea, #db2777]), RoundedCornerShape(18.dp)).padding(16.dp)"

        val ops = mutableListOf<RenderOp>()
        findByExplicitID(root, "gfx-fx-card")?.let { ops.add(RenderOp.SetAttribute(it.id, "style", nextStyle)) }
        setTextOp(root, "gfx-rotation-val", "${gfxRotationDegrees}°")?.let(ops::add)
        setTextOp(root, "gfx-scale-val", "$gfxScalePercent%")?.let(ops::add)
        setTextOp(root, "gfx-alpha-val", "$gfxAlphaPercent%")?.let(ops::add)
        if (ops.isNotEmpty()) emitTimedOps(tabID, ops)
    }

    private fun resetGraphicsEffects(tabID: FyreTabID, root: FyreSubtreeNode) {
        gfxRotationDegrees = 0
        gfxScalePercent = 100
        gfxAlphaPercent = 100
        val ops = mutableListOf<RenderOp>()
        findByExplicitID(root, "gfx-rotation-slider")?.let {
            ops.add(RenderOp.SetControlState(it.id, FyreControlState.Numeric(0.0, -180.0, 180.0, 15.0)))
        }
        findByExplicitID(root, "gfx-scale-slider")?.let {
            ops.add(RenderOp.SetControlState(it.id, FyreControlState.Numeric(100.0, 60.0, 125.0, 5.0)))
        }
        findByExplicitID(root, "gfx-alpha-slider")?.let {
            ops.add(RenderOp.SetControlState(it.id, FyreControlState.Numeric(100.0, 20.0, 100.0, 5.0)))
        }
        if (ops.isNotEmpty()) host.emitOps(tabID, ops)
        applyGraphicsEffects(tabID, root)
    }

    // ---- Animations & Motion (/animations) ----

    private fun toggleAnimationRace(tabID: FyreTabID, root: FyreSubtreeNode) {
        animRaceFinished = !animRaceFinished
        val targetOffset = if (animRaceFinished) "200.dp" else "0.dp"
        val targetScale = if (animRaceFinished) "1.18" else "1.0"
        val ops = mutableListOf<RenderOp>()
        for (curve in AnimationsFixtures.raceCurves) {
            findByExplicitID(root, "anim-race-${curve.id}")?.let { orb ->
                ops.add(RenderOp.SetAttribute(orb.id, "offsetX", targetOffset))
                ops.add(RenderOp.SetAttribute(orb.id, "scale", targetScale))
            }
        }
        setTextOp(root, "btn-anim-race-label", if (animRaceFinished) "Reset Race" else "Race Curves!")
            ?.let(ops::add)
        if (ops.isNotEmpty()) emitTimedOps(tabID, ops)
    }

    private fun toggleAnimationWave(tabID: FyreTabID, root: FyreSubtreeNode) {
        animWaveLifted = !animWaveLifted
        val targetOffsetY = if (animWaveLifted) "-22.dp" else "0.dp"
        val targetScale = if (animWaveLifted) "1.25" else "1.0"
        val ops = mutableListOf<RenderOp>()
        for (i in AnimationsFixtures.waveDotColors.indices) {
            findByExplicitID(root, "anim-wave-dot-$i")?.let { dot ->
                ops.add(RenderOp.SetAttribute(dot.id, "offsetY", targetOffsetY))
                ops.add(RenderOp.SetAttribute(dot.id, "scale", targetScale))
            }
        }
        if (ops.isNotEmpty()) emitTimedOps(tabID, ops)
    }

    private fun toggleAnimationFlip(tabID: FyreTabID, root: FyreSubtreeNode) {
        animCardFlipped = !animCardFlipped
        val ops = mutableListOf<RenderOp>()
        findByExplicitID(root, "anim-flip-front")?.let { front ->
            ops.add(RenderOp.SetAttribute(front.id, "rotationY", if (animCardFlipped) "180" else "0"))
            ops.add(RenderOp.SetAttribute(front.id, "alpha", if (animCardFlipped) "0.0" else "1.0"))
        }
        findByExplicitID(root, "anim-flip-back")?.let { back ->
            ops.add(RenderOp.SetAttribute(back.id, "rotationY", if (animCardFlipped) "0" else "-180"))
            ops.add(RenderOp.SetAttribute(back.id, "alpha", if (animCardFlipped) "1.0" else "0.0"))
        }
        setTextOp(root, "btn-anim-flip-label", if (animCardFlipped) "Flip to Front" else "Flip Card")
            ?.let(ops::add)
        if (ops.isNotEmpty()) emitTimedOps(tabID, ops)
    }

    private fun toggleAnimationHero(tabID: FyreTabID, root: FyreSubtreeNode) {
        animHeroExpanded = !animHeroExpanded
        val ops = mutableListOf<RenderOp>()
        findByExplicitID(root, "anim-hero-box")?.let { hero ->
            ops.add(RenderOp.SetAttribute(hero.id, "padding", if (animHeroExpanded) "22.dp" else "14.dp"))
            ops.add(RenderOp.SetAttribute(hero.id, "cornerRadius", if (animHeroExpanded) "24.dp" else "14.dp"))
            ops.add(RenderOp.SetAttribute(hero.id, "backgroundColor", if (animHeroExpanded) "#dbeafe" else "#eef2ff"))
            ops.add(RenderOp.SetAttribute(hero.id, "scale", if (animHeroExpanded) "1.02" else "1.0"))
        }
        findByExplicitID(root, "anim-hero-extra")?.let { extra ->
            ops.add(RenderOp.SetAttribute(extra.id, "visible", animHeroExpanded.toString()))
        }
        setTextOp(root, "btn-anim-hero-label", if (animHeroExpanded) "Collapse" else "Expand")?.let(ops::add)
        setTextOp(
            root,
            "anim-hero-detail",
            if (animHeroExpanded) {
                "Expanded state — animated padding, cornerRadius, color & revealed detail shelf."
            } else {
                "Compact state — tap Expand to animate padding, cornerRadius & backgroundColor."
            },
        )?.let(ops::add)
        if (ops.isNotEmpty()) emitTimedOps(tabID, ops)
    }

    private fun triggerKeyframe(tabID: FyreTabID, root: FyreSubtreeNode, preset: String) {
        animKeyframeTrigger += 1
        val ops = mutableListOf<RenderOp>()
        findByExplicitID(root, "anim-keyframe")?.let { kf ->
            ops.add(RenderOp.SetAttribute(kf.id, "preset", preset))
            ops.add(RenderOp.SetAttribute(kf.id, "trigger", animKeyframeTrigger.toString()))
        }
        setTextOp(root, "anim-kf-status", "preset: $preset · #$animKeyframeTrigger")?.let(ops::add)
        if (ops.isNotEmpty()) emitTimedOps(tabID, ops)
    }

    private fun togglePhaseAnimators(tabID: FyreTabID, root: FyreSubtreeNode) {
        animPhasePlaying = !animPhasePlaying
        val playingValue = animPhasePlaying.toString()
        val ops = mutableListOf<RenderOp>()
        for (phaseID in listOf("anim-phase-pulse", "anim-phase-orbit", "anim-phase-breathe", "anim-phase-wave")) {
            findByExplicitID(root, phaseID)?.let { node ->
                ops.add(RenderOp.SetAttribute(node.id, "playing", playingValue))
            }
        }
        setTextOp(root, "btn-anim-phase-label", if (animPhasePlaying) "Pause" else "Play")?.let(ops::add)
        if (ops.isNotEmpty()) emitTimedOps(tabID, ops)
    }

    private fun applyAnimatedCounterDelta(tabID: FyreTabID, root: FyreSubtreeNode, delta: Int) {
        animCounterValue += delta
        findByExplicitID(root, "anim-counter")?.let { counter ->
            emitTimedOps(tabID, listOf(RenderOp.SetAttribute(counter.id, "value", animCounterValue.toString())))
        }
    }

    private fun switchCrossfadeScene(tabID: FyreTabID, root: FyreSubtreeNode, scene: String) {
        findByExplicitID(root, "anim-crossfade")?.let {
            emitTimedOps(tabID, listOf(RenderOp.SetAttribute(it.id, "targetState", scene)))
        }
    }

    // ---- Images, Icons & AsyncImage (/media) ----

    private fun switchAsyncMediaImage(
        tabID: FyreTabID,
        root: FyreSubtreeNode,
        url: String,
        badge: String,
        status: String,
    ) {
        val ops = mutableListOf<RenderOp>()
        findByExplicitID(root, "media-async-preview")?.let { img ->
            ops.add(RenderOp.SetAttribute(img.id, "src", url))
        }
        setTextOp(root, "media-async-badge", badge)?.let(ops::add)
        setTextOp(root, "media-async-status", status)?.let(ops::add)
        if (ops.isNotEmpty()) emitTimedOps(tabID, ops)
    }

    // ---- Navigation, Sheets & Dialogs (/navigation) ----

    private fun setNavModalOpen(
        tabID: FyreTabID,
        root: FyreSubtreeNode,
        modalID: String,
        open: Boolean,
        status: String,
    ) {
        val ops = mutableListOf<RenderOp>()
        findByExplicitID(root, modalID)?.let { modal ->
            ops.add(RenderOp.SetAttribute(modal.id, "open", open.toString()))
        }
        setTextOp(root, "nav-modal-status", status)?.let(ops::add)
        if (ops.isNotEmpty()) emitTimedOps(tabID, ops)
    }

    // ---- Resiliency Lab (/resiliency) ----

    private enum class FaultKind {
        UNKNOWN_TAG,
        CASING_TYPO,
        BAD_MODIFIER,
        NAN_SLIDER,
    }

    private fun injectResiliencyFault(tabID: FyreTabID, root: FyreSubtreeNode, kind: FaultKind) {
        val stage = findByExplicitID(root, "res-fault-stage") ?: return
        val baseID = host.allocateNodeIDs(count = 4L, tabID = tabID) ?: return
        val faultNode = when (kind) {
            FaultKind.UNKNOWN_TAG -> FyreSubtreeNode(
                id = baseID,
                kind = FyreNodeKind.ELEMENT,
                tagName = "UnknownCustomCard",
                children = listOf(
                    FyreSubtreeNode(
                        id = baseID + 1L,
                        kind = FyreNodeKind.ELEMENT,
                        tagName = "Text",
                        attributes = mapOf("color" to "#991b1b"),
                        children = listOf(
                            FyreSubtreeNode(
                                id = baseID + 2L,
                                kind = FyreNodeKind.TEXT,
                                textValue = "Unknown <UnknownCustomCard> degraded transparently (FYRE-TAG-001).",
                            ),
                        ),
                    ),
                ),
            )

            FaultKind.CASING_TYPO -> FyreSubtreeNode(
                id = baseID,
                kind = FyreNodeKind.ELEMENT,
                tagName = "column",
                children = listOf(
                    FyreSubtreeNode(
                        id = baseID + 1L,
                        kind = FyreNodeKind.ELEMENT,
                        tagName = "Text",
                        attributes = mapOf("color" to "#991b1b"),
                        children = listOf(
                            FyreSubtreeNode(
                                id = baseID + 2L,
                                kind = FyreNodeKind.TEXT,
                                textValue = "Casing typo <column> suggested <Column> safely (FYRE-TAG-002).",
                            ),
                        ),
                    ),
                ),
            )

            FaultKind.BAD_MODIFIER -> FyreSubtreeNode(
                id = baseID,
                kind = FyreNodeKind.ELEMENT,
                tagName = "Text",
                attributes = mapOf(
                    "style" to "nonExistentModifier(42); padding(-5.dp); color(#991b1b)",
                ),
                children = listOf(
                    FyreSubtreeNode(
                        id = baseID + 1L,
                        kind = FyreNodeKind.TEXT,
                        textValue = "Valid color(#991b1b) still applied after bad modifiers (FYRE-MOD-001/002).",
                    ),
                ),
            )

            FaultKind.NAN_SLIDER -> FyreSubtreeNode(
                id = baseID,
                kind = FyreNodeKind.ELEMENT,
                tagName = "Slider",
                attributes = mapOf("min" to "100", "max" to "0", "value" to "NaN"),
                controlState = FyreControlState.Numeric(value = Double.NaN, min = 100.0, max = 0.0),
            )
        }

        injectedFaultNodeIDs.add(faultNode.id)
        val count = injectedFaultNodeIDs.size
        onMain { resiliencyInjectedCount = count }
        val lastChildID = stage.children.lastOrNull()?.id
        val diagCount = (engine.session(tabID)?.debugDiagnostics?.size ?: 0) + 1
        val ops = mutableListOf<RenderOp>(
            RenderOp.InsertSubtree(parentID = stage.id, previousSiblingID = lastChildID, node = faultNode),
        )
        setTextOp(root, "res-fault-count", "$count faults injected")?.let(ops::add)
        setTextOp(root, "res-diag-count", "$diagCount+ diagnostics captured")?.let(ops::add)
        setTextOp(root, "res-stage-placeholder", "Faults isolated cleanly below — inspect Diagnostics in Source Inspector.")
            ?.let(ops::add)
        emitTimedOps(tabID, ops)
    }

    private fun clearResiliencyFaults(tabID: FyreTabID, root: FyreSubtreeNode) {
        val ops = mutableListOf<RenderOp>()
        for (faultID in injectedFaultNodeIDs) {
            ops.add(RenderOp.RemoveNode(faultID))
        }
        injectedFaultNodeIDs.clear()
        onMain { resiliencyInjectedCount = 0 }
        setTextOp(root, "res-fault-count", "0 faults injected")?.let(ops::add)
        setTextOp(root, "res-diag-count", "0 active faults")?.let(ops::add)
        setTextOp(root, "res-stage-placeholder", "Sandbox clean — tap any fault injector above.")?.let(ops::add)
        if (ops.isNotEmpty()) emitTimedOps(tabID, ops)
    }

    // ============================================================
    // Timing & Tree Traversal Utilities
    // ============================================================

    private fun onMain(block: () -> Unit) {
        val d = engine.mainDispatcher
        val needsDispatch = runCatching { d.isDispatchNeeded(EmptyCoroutineContext) }.getOrDefault(false)
        if (!needsDispatch) {
            block()
        } else {
            try {
                d.dispatch(EmptyCoroutineContext, Runnable { block() })
            } catch (_: Throwable) {
                block()
            }
        }
    }

    private fun emitTimedOps(tabID: FyreTabID, ops: List<RenderOp>): Double {
        val startNs = System.nanoTime()
        host.emitOps(tabID, ops)
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
        onMain { latestCommitLatencyMs = elapsedMs }
        return elapsedMs
    }

    private fun recordBenchmarkSample(ms: Double): Pair<Double?, Double?> {
        if (!ms.isFinite()) return benchmarkP50Ms to benchmarkP95Ms
        val (p50, p95) = synchronized(benchmarkSamplesMs) {
            if (benchmarkSamplesMs.size >= MAX_BENCHMARK_SAMPLES) {
                benchmarkSamplesMs.removeAt(0)
            }
            benchmarkSamplesMs.add(ms)
            val sorted = benchmarkSamplesMs.sorted()
            nearestRankPercentile(sorted, 0.50) to nearestRankPercentile(sorted, 0.95)
        }
        onMain {
            benchmarkP50Ms = p50
            benchmarkP95Ms = p95
        }
        return p50 to p95
    }

    private fun nearestRankPercentile(sorted: List<Double>, p: Double): Double? {
        if (sorted.isEmpty()) return null
        val rank = ceil(p * sorted.size).toInt().coerceIn(1, sorted.size)
        return sorted[rank - 1]
    }

    private fun setTextOp(root: FyreSubtreeNode, explicitID: String, text: String): RenderOp? {
        val element = findByExplicitID(root, explicitID) ?: return null
        val textChild = element.children.firstOrNull { it.kind == FyreNodeKind.TEXT }
        return if (textChild != null) {
            RenderOp.SetText(textChild.id, text)
        } else {
            RenderOp.SetAttribute(element.id, "text", text)
        }
    }

    private fun findByExplicitID(root: FyreSubtreeNode, id: String): FyreSubtreeNode? {
        val stack = ArrayDeque<FyreSubtreeNode>()
        stack.addLast(root)
        while (stack.isNotEmpty()) {
            val cur = stack.removeLast()
            if (cur.kind == FyreNodeKind.ELEMENT && cur.attributes["id"] == id) return cur
            for (i in cur.children.lastIndex downTo 0) {
                stack.addLast(cur.children[i])
            }
        }
        return null
    }

    private fun findByNodeID(root: FyreSubtreeNode, nodeID: FyreNodeID): FyreSubtreeNode? {
        val stack = ArrayDeque<FyreSubtreeNode>()
        stack.addLast(root)
        while (stack.isNotEmpty()) {
            val cur = stack.removeLast()
            if (cur.id == nodeID) return cur
            for (i in cur.children.lastIndex downTo 0) {
                stack.addLast(cur.children[i])
            }
        }
        return null
    }

    private fun collectText(node: FyreSubtreeNode): String {
        val sb = StringBuilder()
        val stack = ArrayDeque<FyreSubtreeNode>()
        stack.addLast(node)
        while (stack.isNotEmpty()) {
            val cur = stack.removeLast()
            if (cur.kind == FyreNodeKind.TEXT) {
                sb.append(cur.textValue)
            } else {
                for (i in cur.children.lastIndex downTo 0) {
                    stack.addLast(cur.children[i])
                }
            }
        }
        return sb.toString()
    }

    private fun onOff(flag: Boolean): String = if (flag) "on" else "off"

    private data class VSSTheme(val label: String, val className: String?, val hex: String)

    companion object {
        private const val MAX_BENCHMARK_SAMPLES = 200

        const val GOOGLE_FONT_PLAYFAIR_URL: String =
            "https://raw.githubusercontent.com/google/fonts/main/ofl/playfairdisplay/PlayfairDisplay%5Bwght%5D.ttf"
        const val GOOGLE_FONT_JETBRAINS_URL: String =
            "https://raw.githubusercontent.com/google/fonts/main/ofl/jetbrainsmono/fonts/ttf/JetBrainsMono-Regular.ttf"
        const val GOOGLE_FONT_PACIFICO_URL: String =
            "https://raw.githubusercontent.com/google/fonts/main/ofl/pacifico/Pacifico-Regular.ttf"

        private val VSS_THEMES = listOf(
            VSSTheme("Default", null, "#4f46e5"),
            VSSTheme("Ocean", "ocean", "#0ea5e9"),
            VSSTheme("Emerald", "emerald", "#10b981"),
            VSSTheme("Amber", "amber", "#f59e0b"),
        )

        private val VSS_PAD_VALUES = listOf(10, 16, 24)
    }
}
