package dev.fyre.jetpack.core

import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import dev.fyre.bridge.FyreCapabilityID
import dev.fyre.bridge.FyreCapabilityProvider
import dev.fyre.bridge.FyreClientProfile
import dev.fyre.bridge.FyreClipboardCapability
import dev.fyre.bridge.FyreConnectionState
import dev.fyre.bridge.FyreConsoleLevel
import dev.fyre.bridge.FyreContrastMode
import dev.fyre.bridge.FyreDevToolsInfo
import dev.fyre.bridge.FyreDevToolsOptions
import dev.fyre.bridge.FyreDialogRequest
import dev.fyre.bridge.FyreEngineHost
import dev.fyre.bridge.FyreFilePickerCapability
import dev.fyre.bridge.FyreFontFacePayload
import dev.fyre.bridge.FyreGeolocationCapability
import dev.fyre.bridge.FyreHapticsCapability
import dev.fyre.bridge.FyreHostDelegate
import dev.fyre.bridge.FyreMemoryPressureLevel
import dev.fyre.bridge.FyreMotionCapability
import dev.fyre.bridge.FyreNavigationEvent
import dev.fyre.bridge.FyreNavigationFailure
import dev.fyre.bridge.FyreNodeID
import dev.fyre.bridge.FyreNotificationCapability
import dev.fyre.bridge.FyreReachabilityState
import dev.fyre.bridge.FyreShareCapability
import dev.fyre.bridge.FyreTabID
import dev.fyre.bridge.FyreUserPreferences
import dev.fyre.bridge.GeometrySnapshot
import dev.fyre.bridge.RenderCommit
import dev.fyre.jetpack.BuildConfig
import dev.fyre.jetpack.capabilities.AndroidClipboardCapability
import dev.fyre.jetpack.capabilities.AndroidFilePickerCapability
import dev.fyre.jetpack.capabilities.AndroidFilePickerCoordinator
import dev.fyre.jetpack.capabilities.AndroidHapticsCapability
import dev.fyre.jetpack.capabilities.AndroidShareCapability
import dev.fyre.jetpack.modifiers.ModifierParser
import dev.fyre.jetpack.registry.FyreElementRegistry
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Resolves `Dispatchers.Main.immediate` on Android while safely falling back to
 * `Dispatchers.Unconfined` in non-Android JVM unit tests where Android's Main looper is absent.
 */
internal fun resolveSafeMainDispatcher(): CoroutineDispatcher {
    return try {
        val main = Dispatchers.Main.immediate
        // Probe whether Main dispatcher is actually usable in this JVM environment.
        main.isDispatchNeeded(EmptyCoroutineContext)
        main
    } catch (_: Throwable) {
        Dispatchers.Unconfined
    }
}

/**
 * Executes [block] inline when [dispatcher] does not require a thread switch (e.g., already on
 * Android Main or `Dispatchers.Unconfined`), or posts it onto [dispatcher] without allocating a
 * temporary [CoroutineScope].
 */
internal fun dispatchInlineOrPost(dispatcher: CoroutineDispatcher, block: () -> Unit) {
    val needsDispatch = runCatching {
        dispatcher.isDispatchNeeded(EmptyCoroutineContext)
    }.getOrDefault(false)
    if (!needsDispatch) {
        block()
    } else {
        try {
            dispatcher.dispatch(EmptyCoroutineContext, Runnable { block() })
        } catch (_: Throwable) {
            block()
        }
    }
}

/** Shared non-cancellable cleanup scope for `DisposableEffect.onDispose` and `Activity.onDestroy` teardown. */
private object FyreTeardownScope {
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
}

private fun isWatchContext(context: Context): Boolean = runCatching {
    context.packageManager?.hasSystemFeature(PackageManager.FEATURE_WATCH) == true
}.getOrDefault(false)

/**
 * Primary Jetpack Compose runtime coordinator connecting a [FyreEngineHost] to
 * [FyreElementRegistry], [ModifierParser], [FyreFontRegistry], [FyreImageLoader],
 * [FyreLifecycleTemplateStore], built-in Android capabilities, DevTools, and live [FyreTabSession]s.
 */
class FyreEngine(
    val host: FyreEngineHost,
    val registry: FyreElementRegistry = FyreElementRegistry.standard(),
    fontRegistry: FyreFontRegistry? = null,
    imageLoader: FyreImageLoader? = null,
    lifecycleTemplates: FyreLifecycleTemplateStore? = null,
    val mainDispatcher: CoroutineDispatcher = resolveSafeMainDispatcher(),
    val appContext: Context? = null,
    val devToolsOptions: FyreDevToolsOptions? = null,
    val autoRegisterBuiltInCapabilities: Boolean = true,
) : FyreHostDelegate {

    val fontRegistry: FyreFontRegistry = fontRegistry ?: appContext?.let {
        FyreFontRegistry.forContext(
            context = it,
            fetcher = host.fontResourceFetcher,
            notifyDispatcher = mainDispatcher,
        )
    } ?: FyreFontRegistry(
        fetcher = host.fontResourceFetcher,
        notifyDispatcher = mainDispatcher,
    )

    val imageLoader: FyreImageLoader = imageLoader ?: appContext?.let {
        FyreImageLoader.forContext(
            context = it,
            isWear = isWatchContext(it),
            fetcher = host.imageResourceFetcher,
        )
    } ?: FyreImageLoader(fetcher = host.imageResourceFetcher)

    val lifecycleTemplates: FyreLifecycleTemplateStore = lifecycleTemplates ?: appContext?.let {
        FyreLifecycleTemplateStore.forContext(it)
    } ?: FyreLifecycleTemplateStore()

    val modifierParser: ModifierParser = ModifierParser(registry)

    /** Built-in FIFO document picker coordinator wired to `ActivityResultContracts.OpenDocument` in `FyreView`. */
    val filePickerCoordinator: AndroidFilePickerCoordinator = AndroidFilePickerCoordinator(mainDispatcher)

    /** Built-in Android haptics provider whose Compose `HapticFeedback` handle is bound by `FyreView`. */
    val builtInHaptics: AndroidHapticsCapability = AndroidHapticsCapability(
        context = appContext,
        mainDispatcher = mainDispatcher,
    )

    internal val ioDispatcher: CoroutineDispatcher =
        if (mainDispatcher === Dispatchers.Unconfined) Dispatchers.Unconfined else Dispatchers.IO

    /** Dispatcher for outgoing host JNI calls so Main never blocks during capability/input callbacks. */
    internal val hostCallDispatcher: CoroutineDispatcher =
        if (mainDispatcher === Dispatchers.Unconfined) Dispatchers.Unconfined else Dispatchers.IO

    internal val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
    private val capabilityParentJob = SupervisorJob()
    private val sessions = ConcurrentHashMap<FyreTabID, FyreTabSession>()
    private val sessionLock = Any()
    private val pendingSessionEvents = HashMap<FyreTabID, MutableList<(FyreTabSession) -> Unit>>()
    private var openingTabsCount = 0
    private val queuedCapabilities = CopyOnWriteArrayList<FyreCapabilityProvider>()
    private val registeredCapabilitiesById = ConcurrentHashMap<String, FyreCapabilityProvider>()

    @Volatile
    var isStarted: Boolean = false
        private set

    @Volatile
    var currentClientProfile: FyreClientProfile? = null
        private set

    /** Active DevTools / MCP connection endpoints when started in debug builds. */
    var activeDevToolsInfo: FyreDevToolsInfo? by mutableStateOf(null)
        private set

    /** Engine-wide bounded ring (max 20) of console warning/error diagnostics. */
    var consoleDiagnostics: List<FyreDebugDiagnostic> by mutableStateOf(emptyList())
        private set

    /**
     * Starts the underlying [FyreEngineHost], auto-registers the 4 built-in Android capabilities
     * (clipboard, file picker, share, haptics), publishes [FyreElementRegistry.makeDialectCapabilities]
     * and the boot-time [dev.fyre.bridge.FyreDialectManifest], and wires capability & native function hooks.
     */
    suspend fun start() {
        if (isStarted) return
        host.delegate = this
        host.start()

        if (autoRegisterBuiltInCapabilities) {
            ensureBuiltInCapabilitiesQueued()
        }
        for (provider in queuedCapabilities) {
            registeredCapabilitiesById[provider.capabilityID] = provider
            host.registerCapability(provider)
        }

        host.setDialectCapabilities(registry.makeDialectCapabilities())
        host.registerDialectManifest(
            registry.makeDialectManifest(capabilityIds = registeredCapabilitiesById.keys.sorted()),
        )

        host.setCapabilityHook { capabilityId, method, payloadJson ->
            dispatchCapabilityHook(capabilityId, method, payloadJson)
        }
        host.setNativeFunctionHook { tabId, nodeId, functionName, argumentJson ->
            dispatchNativeFunctionHook(tabId, nodeId, functionName, argumentJson)
        }

        currentClientProfile?.let { profile ->
            host.setClientProfile(profile)
            host.setPreferences(profileToPreferences(profile))
        }

        isStarted = true

        val initialDevTools = devToolsOptions
        if (BuildConfig.DEBUG && initialDevTools?.enabled == true) {
            try {
                startDevTools(initialDevTools)
            } catch (_: Throwable) {
            }
        }
    }

    /** Starts the host DevTools / MCP server and updates [activeDevToolsInfo]. */
    suspend fun startDevTools(options: FyreDevToolsOptions = devToolsOptions ?: FyreDevToolsOptions.STANDARD): FyreDevToolsInfo? {
        if (!isStarted) {
            start()
        }
        val info = host.startDevTools(options)
        dispatchOnMain { activeDevToolsInfo = info }
        return info
    }

    /** Stops any active DevTools / MCP server and clears [activeDevToolsInfo]. */
    suspend fun stopDevTools() {
        dispatchOnMain { activeDevToolsInfo = null }
        try {
            host.stopDevTools()
        } catch (_: Throwable) {
        }
    }

    /** Flushes pending web storage / cookies to disk on the underlying host. */
    suspend fun flushStorage() {
        if (isStarted) {
            host.flushStorage()
        }
    }

    /** Shuts down all active tabs, cancels pending file pickers, stops DevTools, and shuts down the host. */
    suspend fun shutdown() {
        filePickerCoordinator.cancelAll()
        capabilityParentJob.cancel()
        if (activeDevToolsInfo != null) {
            stopDevTools()
        }
        host.setCapabilityHook(null)
        host.setNativeFunctionHook(null)

        val activeSessions = synchronized(sessionLock) {
            val list = sessions.values.toList()
            sessions.clear()
            pendingSessionEvents.clear()
            openingTabsCount = 0
            list
        }
        for (session in activeSessions) {
            session.dispose()
            try {
                host.closeTab(session.tabID)
            } catch (_: Throwable) {
            }
        }
        registeredCapabilitiesById.clear()
        isStarted = false
        try {
            host.shutdown()
        } catch (_: Throwable) {
        }
        if (host.delegate === this) {
            host.delegate = null
        }
        fontRegistry.shutdown()
        scope.cancel()
    }

    /**
     * Shuts down this engine asynchronously on a non-cancellable teardown scope so Compose
     * `DisposableEffect.onDispose` and `Activity.onDestroy` teardown completes even after UI
     * composition scopes are cancelled.
     */
    fun shutdownAsync(onComplete: (() -> Unit)? = null) {
        val dispatcher = if (mainDispatcher === Dispatchers.Unconfined) Dispatchers.Unconfined else Dispatchers.IO
        FyreTeardownScope.scope.launch(dispatcher) {
            try {
                shutdown()
            } catch (_: Throwable) {
            } finally {
                try {
                    onComplete?.invoke()
                } catch (_: Throwable) {
                }
            }
        }
    }

    /** Opens a new [FyreTabSession], starting the engine automatically if not yet started. */
    suspend fun openTab(initialURL: String? = null): FyreTabSession {
        if (!isStarted) {
            start()
        }
        val geometry = GeometrySnapshot()
        synchronized(sessionLock) {
            openingTabsCount += 1
        }
        val tabID = try {
            host.createTab(initialURL = initialURL, geometry = geometry)
        } catch (t: Throwable) {
            geometry.close()
            synchronized(sessionLock) {
                openingTabsCount = maxOf(0, openingTabsCount - 1)
                if (openingTabsCount == 0) {
                    pendingSessionEvents.clear()
                }
            }
            throw t
        }
        val session = FyreTabSession(
            tabID = tabID,
            engine = this,
            geometry = geometry,
            initialURL = initialURL,
        )
        val pending: List<(FyreTabSession) -> Unit>
        synchronized(sessionLock) {
            sessions[tabID] = session
            pending = pendingSessionEvents.remove(tabID).orEmpty()
            openingTabsCount = maxOf(0, openingTabsCount - 1)
            if (openingTabsCount == 0) {
                pendingSessionEvents.clear()
            }
        }
        if (pending.isNotEmpty()) {
            dispatchOnMain {
                for (action in pending) {
                    action(session)
                }
            }
        }
        return session
    }

    /** Closes [session] and removes it from host routing. */
    suspend fun closeTab(session: FyreTabSession) {
        synchronized(sessionLock) {
            sessions.remove(session.tabID)
            pendingSessionEvents.remove(session.tabID)
        }
        session.dispose()
        try {
            host.closeTab(session.tabID)
        } catch (_: Throwable) {
        }
    }

    /**
     * Closes [session] asynchronously on a non-cancellable teardown scope so Compose
     * `DisposableEffect.onDispose` reliably tears down tabs without cancellation races.
     */
    fun closeTabAsync(session: FyreTabSession) {
        val dispatcher = if (mainDispatcher === Dispatchers.Unconfined) Dispatchers.Unconfined else Dispatchers.IO
        FyreTeardownScope.scope.launch(dispatcher) {
            try {
                closeTab(session)
            } catch (_: Throwable) {
            }
        }
    }

    fun session(tabID: FyreTabID): FyreTabSession? = sessions[tabID]

    fun allSessions(): List<FyreTabSession> = sessions.values.toList()

    /** Registers a native capability provider (immediately if started, or queued until [start]). */
    suspend fun registerCapability(provider: FyreCapabilityProvider) {
        queuedCapabilities.removeIf { it.capabilityID == provider.capabilityID }
        queuedCapabilities.add(provider)
        registeredCapabilitiesById[provider.capabilityID] = provider
        if (isStarted) {
            host.registerCapability(provider)
            host.registerDialectManifest(
                registry.makeDialectManifest(capabilityIds = registeredCapabilitiesById.keys.sorted()),
            )
        }
    }

    suspend fun unregisterCapability(id: String) {
        queuedCapabilities.removeIf { it.capabilityID == id }
        registeredCapabilitiesById.remove(id)
        if (isStarted) {
            host.unregisterCapability(id)
            host.registerDialectManifest(
                registry.makeDialectManifest(capabilityIds = registeredCapabilitiesById.keys.sorted()),
            )
        }
    }

    /** Returns the currently registered [FyreCapabilityProvider] for [id], if any. */
    fun capability(id: String): FyreCapabilityProvider? = registeredCapabilitiesById[id]

    /** Synchronizes the live Android environment profile (`Accept: text/jetpack+vml; ...`) to the host. */
    suspend fun syncClientProfile(profile: FyreClientProfile) {
        if (currentClientProfile == profile) return
        currentClientProfile = profile
        if (isStarted) {
            host.setClientProfile(profile)
            host.setPreferences(profileToPreferences(profile))
        }
    }

    /** Reports live OS reachability (`ConnectivityManager`) updates to the host (`navigator.onLine`). */
    suspend fun setNetworkReachability(reachability: FyreReachabilityState) {
        if (isStarted) {
            host.setNetworkReachability(reachability)
        }
    }

    /**
     * Handles OS memory pressure (`ComponentCallbacks2` or manual trigger): clears modifier LRU,
     * image LRU, and navigation back-stack snapshots, compacts node stores, and notifies the host.
     */
    suspend fun handleMemoryPressure(level: FyreMemoryPressureLevel) {
        modifierParser.clearCache()
        imageLoader.clearCache()
        for (session in sessions.values) {
            session.navigation.clearSnapshots()
            session.store.shrinkIfNeeded()
        }
        if (isStarted) {
            host.notifyMemoryPressure(level)
        }
    }

    /** Alias forwarding directly to [handleMemoryPressure]. */
    suspend fun notifyMemoryPressure(level: FyreMemoryPressureLevel) {
        handleMemoryPressure(level)
    }

    /**
     * Creates an AndroidX [LifecycleEventObserver] automatically forwarding `ON_RESUME`,
     * `ON_PAUSE`, and `ON_STOP` to session visibility and [flushStorage].
     */
    fun createLifecycleObserver(targetSession: FyreTabSession? = null): LifecycleEventObserver =
        LifecycleEventObserver { _, event ->
            val targets = if (targetSession != null) listOf(targetSession) else allSessions()
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    for (session in targets) {
                        session.setVisibility(true)
                    }
                }

                Lifecycle.Event.ON_PAUSE -> {
                    for (session in targets) {
                        session.setVisibility(false)
                    }
                }

                Lifecycle.Event.ON_STOP -> {
                    for (session in targets) {
                        session.setVisibility(false)
                    }
                    scope.launch {
                        try {
                            flushStorage()
                        } catch (_: Throwable) {
                        }
                    }
                }

                else -> Unit
            }
        }

    // ============================================================
    // FyreHostDelegate (safely dispatched onto mainDispatcher)
    // ============================================================

    override fun hostDidEmitCommit(commit: RenderCommit) {
        deliverToSession(commit.tabID) { it.onHostCommit(commit) }
    }

    override fun hostDidEmitNavigation(event: FyreNavigationEvent) {
        deliverToSession(event.tabID) { it.onHostNavigation(event) }
    }

    override fun hostDidRequestDialog(request: FyreDialogRequest) {
        deliverToSession(request.tabID) { it.onHostDialogRequest(request) }
    }

    override fun hostDidEmitConsole(level: FyreConsoleLevel, message: String) {
        dispatchOnMain {
            if (level == FyreConsoleLevel.ERROR || level == FyreConsoleLevel.WARNING) {
                val diag = if (level == FyreConsoleLevel.ERROR) {
                    FyreDiagnostics.consoleError(message)
                } else {
                    FyreDiagnostics.emit(
                        severity = FyreDiagnosticSeverity.WARNING,
                        category = FyreDiagnosticCategory.CONSOLE,
                        code = FyreDiagnosticCode.CONSOLE_ERROR,
                        message = message,
                    )
                }
                consoleDiagnostics = if (consoleDiagnostics.size >= MAX_CONSOLE_DIAGNOSTICS) {
                    consoleDiagnostics.drop(1) + diag
                } else {
                    consoleDiagnostics + diag
                }
            }
            for (session in sessions.values) {
                session.onHostConsole(level, message)
            }
        }
    }

    override fun hostDidFailNavigation(tabID: FyreTabID, url: String, errorDescription: String) {
        hostDidFailNavigation(
            tabID = tabID,
            failure = FyreNavigationFailure(url = url, message = errorDescription),
        )
    }

    override fun hostDidFailNavigation(tabID: FyreTabID, failure: FyreNavigationFailure) {
        deliverToSession(tabID) { it.onHostNavigationFailure(failure) }
    }

    override fun hostDidChangeConnectionState(tabID: FyreTabID, state: FyreConnectionState) {
        deliverToSession(tabID) { it.onHostConnectionStateChanged(state) }
    }

    override fun hostDidDeclareFontFace(payload: FyreFontFacePayload) {
        fontRegistry.register(payload)
    }

    // ============================================================
    // Built-In Capabilities & Native Hook Dispatchers
    // ============================================================

    private fun ensureBuiltInCapabilitiesQueued() {
        val existingIds = queuedCapabilities.map { it.capabilityID }.toSet()
        if (FyreCapabilityID.CLIPBOARD !in existingIds) {
            queuedCapabilities.add(AndroidClipboardCapability(appContext, mainDispatcher = mainDispatcher))
        }
        if (FyreCapabilityID.FILE_PICKER !in existingIds) {
            queuedCapabilities.add(AndroidFilePickerCapability(filePickerCoordinator))
        }
        if (FyreCapabilityID.SHARE !in existingIds) {
            queuedCapabilities.add(AndroidShareCapability(appContext))
        }
        if (FyreCapabilityID.HAPTICS !in existingIds) {
            queuedCapabilities.add(builtInHaptics)
        }
    }

    private fun dispatchCapabilityHook(
        capabilityId: String,
        method: String,
        payloadJson: ByteArray,
    ): ByteArray? {
        val provider = registeredCapabilitiesById[capabilityId] ?: return null
        val payloadObj = if (payloadJson.isNotEmpty()) {
            runCatching { JSONObject(String(payloadJson, Charsets.UTF_8)) }.getOrNull() ?: JSONObject()
        } else {
            JSONObject()
        }

        val callJob = Job(capabilityParentJob)
        val responseJson: String? = try {
            runCatching {
                runBlocking(callJob) {
                    when (provider) {
                        is FyreClipboardCapability -> when (method) {
                            "readString", "read" -> {
                                val value = provider.readString()
                                JSONObject().apply { put("value", value ?: JSONObject.NULL) }.toString()
                            }

                            "writeString", "write" -> {
                                val value = payloadObj.optString("value", "")
                                val ok = provider.writeString(value)
                                JSONObject().apply { put("ok", ok) }.toString()
                            }

                            else -> null
                        }

                        is FyreFilePickerCapability -> when (method) {
                            "pickFiles", "pick" -> {
                                val acceptArr = payloadObj.optJSONArray("accept")
                                val accept = buildList {
                                    if (acceptArr != null) {
                                        for (i in 0 until acceptArr.length()) {
                                            add(acceptArr.optString(i))
                                        }
                                    }
                                }
                                val multiple = payloadObj.optBoolean("multiple", false)
                                val files = provider.pickFiles(accept = accept, multiple = multiple)
                                JSONObject().apply { put("files", JSONArray(files)) }.toString()
                            }

                            else -> null
                        }

                        is FyreShareCapability -> when (method) {
                            "share" -> {
                                val title = payloadObj.optString("title", "").ifEmpty { null }
                                val text = payloadObj.optString("text", "").ifEmpty { null }
                                val url = payloadObj.optString("url", "").ifEmpty { null }
                                val ok = provider.share(title = title, text = text, url = url)
                                JSONObject().apply { put("ok", ok) }.toString()
                            }

                            else -> null
                        }

                        is FyreHapticsCapability -> when (method) {
                            "trigger", "impact" -> {
                                val kind = payloadObj.optString("kind", "medium")
                                provider.trigger(kind)
                                JSONObject().apply { put("ok", true) }.toString()
                            }

                            else -> null
                        }

                        is FyreGeolocationCapability -> when (method) {
                            "requestCurrentPosition", "getCurrentPosition" -> {
                                val coords = provider.requestCurrentPosition()
                                if (coords == null) {
                                    JSONObject().apply { put("coords", JSONObject.NULL) }.toString()
                                } else {
                                    JSONObject().apply {
                                        put("latitude", coords.latitude)
                                        put("longitude", coords.longitude)
                                        put("accuracy", coords.accuracy)
                                        coords.altitude?.let { put("altitude", it) }
                                        coords.altitudeAccuracy?.let { put("altitudeAccuracy", it) }
                                        coords.heading?.let { put("heading", it) }
                                        coords.speed?.let { put("speed", it) }
                                    }.toString()
                                }
                            }

                            else -> null
                        }

                        is FyreMotionCapability -> when (method) {
                            "requestCurrentMotion", "sample" -> {
                                val m = provider.requestCurrentMotion()
                                if (m == null) {
                                    JSONObject().apply { put("motion", JSONObject.NULL) }.toString()
                                } else {
                                    JSONObject().apply {
                                        put("accelerationX", m.accelerationX)
                                        put("accelerationY", m.accelerationY)
                                        put("accelerationZ", m.accelerationZ)
                                        put("rotationRateAlpha", m.rotationRateAlpha)
                                        put("rotationRateBeta", m.rotationRateBeta)
                                        put("rotationRateGamma", m.rotationRateGamma)
                                        put("attitudeRoll", m.attitudeRoll)
                                        put("attitudePitch", m.attitudePitch)
                                        put("attitudeYaw", m.attitudeYaw)
                                        put("timestamp", m.timestamp)
                                    }.toString()
                                }
                            }

                            else -> null
                        }

                        is FyreNotificationCapability -> when (method) {
                            "requestPermission" -> {
                                val granted = provider.requestPermission()
                                JSONObject().apply { put("granted", granted) }.toString()
                            }

                            "post" -> {
                                val title = payloadObj.optString("title", "")
                                val body = payloadObj.optString("body", "")
                                provider.post(title, body)
                                JSONObject().apply { put("ok", true) }.toString()
                            }

                            else -> null
                        }

                        else -> null
                    }
                }
            }.getOrNull()
        } finally {
            callJob.cancel()
        }

        return responseJson?.toByteArray(Charsets.UTF_8)
    }

    private fun dispatchNativeFunctionHook(
        tabId: FyreTabID,
        nodeId: FyreNodeID,
        functionName: String,
        argumentJson: ByteArray,
    ): ByteArray? {
        val session = sessions[tabId] ?: return null
        val node = session.store.node(nodeId) ?: return null
        val argStr = if (argumentJson.isEmpty()) null else String(argumentJson, Charsets.UTF_8)
        val callJob = Job(capabilityParentJob)
        val result = try {
            runCatching {
                runBlocking(callJob) {
                    registry.invokeFunction(session, node, functionName, argStr)
                }
            }.getOrNull()
        } finally {
            callJob.cancel()
        }
        return result?.toByteArray(Charsets.UTF_8)
    }

    private fun deliverToSession(tabID: FyreTabID, action: (FyreTabSession) -> Unit) {
        val existing = synchronized(sessionLock) {
            val found = sessions[tabID]
            if (found == null && openingTabsCount > 0) {
                pendingSessionEvents.getOrPut(tabID) { mutableListOf() }.add(action)
            }
            found
        }
        if (existing != null) {
            dispatchOnMain {
                action(existing)
            }
        }
    }

    internal fun dispatchOnMain(block: () -> Unit) {
        dispatchInlineOrPost(mainDispatcher, block)
    }

    private fun profileToPreferences(profile: FyreClientProfile): FyreUserPreferences =
        FyreUserPreferences(
            colorScheme = profile.colorScheme,
            reducedMotion = profile.reducedMotion,
            highContrast = profile.contrast == FyreContrastMode.INCREASED,
            fontScale = dynamicTypeToFontScale(profile.dynamicType),
        )

    private fun dynamicTypeToFontScale(token: String): Double = when (token) {
        "xSmall" -> 0.80
        "small" -> 0.90
        "large" -> 1.00
        "xLarge" -> 1.10
        "xxLarge" -> 1.25
        "xxxLarge" -> 1.40
        "accessibility1" -> 1.65
        "accessibility2" -> 1.90
        else -> 2.10
    }

    companion object {
        const val MAX_CONSOLE_DIAGNOSTICS: Int = 20
    }
}
