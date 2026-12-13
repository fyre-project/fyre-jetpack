package dev.fyre.jetpack.core

import dev.fyre.bridge.FyreCapabilityProvider
import dev.fyre.bridge.FyreClientProfile
import dev.fyre.bridge.FyreConnectionState
import dev.fyre.bridge.FyreConsoleLevel
import dev.fyre.bridge.FyreContrastMode
import dev.fyre.bridge.FyreDialogRequest
import dev.fyre.bridge.FyreEngineHost
import dev.fyre.bridge.FyreFontFacePayload
import dev.fyre.bridge.FyreHostDelegate
import dev.fyre.bridge.FyreMemoryPressureLevel
import dev.fyre.bridge.FyreNavigationEvent
import dev.fyre.bridge.FyreNavigationFailure
import dev.fyre.bridge.FyreReachabilityState
import dev.fyre.bridge.FyreTabID
import dev.fyre.bridge.FyreUserPreferences
import dev.fyre.bridge.GeometrySnapshot
import dev.fyre.bridge.RenderCommit
import dev.fyre.jetpack.modifiers.ModifierParser
import dev.fyre.jetpack.registry.FyreElementRegistry
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Resolves `Dispatchers.Main.immediate` on Android while safely falling back to
 * `Dispatchers.Unconfined` in non-Android JVM unit tests where Android's Main looper is absent.
 */
internal fun resolveSafeMainDispatcher(): CoroutineDispatcher {
    return try {
        val main = Dispatchers.Main.immediate
        // Probe whether Main dispatcher is actually usable in this JVM environment.
        main.isDispatchNeeded(kotlin.coroutines.EmptyCoroutineContext)
        main
    } catch (_: Throwable) {
        Dispatchers.Unconfined
    }
}

/**
 * Primary Jetpack Compose runtime coordinator connecting a [FyreEngineHost] to
 * [FyreElementRegistry], [ModifierParser], [FyreFontRegistry], [FyreImageLoader],
 * [FyreLifecycleTemplateStore], and live [FyreTabSession]s.
 */
class FyreEngine(
    val host: FyreEngineHost,
    val registry: FyreElementRegistry = FyreElementRegistry.standard(),
    val fontRegistry: FyreFontRegistry = FyreFontRegistry(fetcher = host.fontResourceFetcher),
    val imageLoader: FyreImageLoader = FyreImageLoader(fetcher = host.imageResourceFetcher),
    val lifecycleTemplates: FyreLifecycleTemplateStore = FyreLifecycleTemplateStore(),
    val mainDispatcher: CoroutineDispatcher = resolveSafeMainDispatcher(),
) : FyreHostDelegate {

    val modifierParser: ModifierParser = ModifierParser(registry)

    internal val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
    private val sessions = ConcurrentHashMap<FyreTabID, FyreTabSession>()
    private val sessionLock = Any()
    private val pendingSessionEvents = HashMap<FyreTabID, MutableList<(FyreTabSession) -> Unit>>()
    private var openingTabsCount = 0
    private val queuedCapabilities = CopyOnWriteArrayList<FyreCapabilityProvider>()

    @Volatile
    var isStarted: Boolean = false
        private set

    @Volatile
    var currentClientProfile: FyreClientProfile? = null
        private set

    /**
     * Starts the underlying [FyreEngineHost], registers queued capability providers, and publishes
     * [FyreElementRegistry.makeDialectCapabilities] so VSS `@supports(...)` evaluates in O(1).
     */
    suspend fun start() {
        if (isStarted) return
        host.delegate = this
        host.start()
        for (provider in queuedCapabilities) {
            host.registerCapability(provider)
        }
        host.setDialectCapabilities(registry.makeDialectCapabilities())
        currentClientProfile?.let { profile ->
            host.setClientProfile(profile)
            host.setPreferences(profileToPreferences(profile))
        }
        isStarted = true
    }

    /** Shuts down all active tabs and the underlying engine host. */
    suspend fun shutdown() {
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
        isStarted = false
        try {
            host.shutdown()
        } catch (_: Throwable) {
        }
        if (host.delegate === this) {
            host.delegate = null
        }
        scope.cancel()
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

    fun session(tabID: FyreTabID): FyreTabSession? = sessions[tabID]

    fun allSessions(): List<FyreTabSession> = sessions.values.toList()

    /** Registers a native capability provider (immediately if started, or queued until [start]). */
    suspend fun registerCapability(provider: FyreCapabilityProvider) {
        queuedCapabilities.removeIf { it.capabilityID == provider.capabilityID }
        queuedCapabilities.add(provider)
        if (isStarted) {
            host.registerCapability(provider)
        }
    }

    suspend fun unregisterCapability(id: String) {
        queuedCapabilities.removeIf { it.capabilityID == id }
        if (isStarted) {
            host.unregisterCapability(id)
        }
    }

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

    /** Forwards OS memory pressure and trims local caches under critical pressure. */
    suspend fun notifyMemoryPressure(level: FyreMemoryPressureLevel) {
        if (level == FyreMemoryPressureLevel.CRITICAL) {
            modifierParser.clearCache()
            imageLoader.clearCache()
        }
        if (isStarted) {
            host.notifyMemoryPressure(level)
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
            if (level == FyreConsoleLevel.ERROR) {
                FyreDiagnostics.consoleError(message)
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

    private fun dispatchOnMain(block: () -> Unit) {
        if (mainDispatcher === Dispatchers.Unconfined) {
            block()
        } else {
            scope.launch(mainDispatcher) {
                block()
            }
        }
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
}
