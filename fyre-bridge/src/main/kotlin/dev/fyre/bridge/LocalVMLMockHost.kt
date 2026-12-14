package dev.fyre.bridge

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.lang.ref.Reference
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.withLock
import kotlin.concurrent.write

/** Errors raised by [LocalVMLMockHost] lifecycle operations. */
sealed class LocalVMLHostException(message: String) : IllegalStateException(message) {
    class HostShutDown :
        LocalVMLHostException("LocalVMLMockHost has been shut down; call start() before creating new tabs.")
}

/**
 * Tier 2 local VML mock host implementing [FyreEngineHost], backed by the shared Zig 0.16.0
 * `crane-mock` native engine via JNI ([NativeCraneMock]).
 *
 * Delegates strict VML 2.0 XML parsing, VSS 1.0 Core stylesheet compilation/resolution/reactivity,
 * route dispatch, per-tab session history, live mutation commits, input reflection, and
 * serialized FIFO delegate delivery to `crane-mock`.
 */
class LocalVMLMockHost : FyreEngineHost, Closeable {
    companion object {
        private const val DEFAULT_DIALECT = "jetpack"
        private const val DEFAULT_STYLESHEET_CONTENT_TYPE = "text/jetpack+vss"

        private fun reserveNodeIDRange(currentNext: FyreNodeID, count: Long): Pair<FyreNodeID, FyreNodeID> {
            val base = if (currentNext <= 0L) 1L else currentNext
            val remaining = Long.MAX_VALUE - base
            val next = if (count > remaining) 1L else base + count
            return base to next
        }

        private fun maxNodeIDInSubtree(root: FyreSubtreeNode): FyreNodeID {
            var maxID = 0UL
            val stack = ArrayDeque<FyreSubtreeNode>()
            stack.addLast(root)
            while (stack.isNotEmpty()) {
                val node = stack.removeLast()
                val uid = node.id.toULong()
                if (uid > maxID) maxID = uid
                for (child in node.children) stack.addLast(child)
            }
            return maxID.toLong()
        }

        private fun maxNodeIDInCommit(commit: RenderCommit): FyreNodeID {
            var maxID = 0UL
            fun observe(id: Long) {
                val uid = id.toULong()
                if (uid > maxID) maxID = uid
            }
            for (op in commit.ops) {
                when (op) {
                    is RenderOp.ResetDocument -> observe(maxNodeIDInSubtree(op.root))
                    is RenderOp.InsertSubtree -> {
                        observe(op.parentID)
                        observe(maxNodeIDInSubtree(op.node))
                    }

                    is RenderOp.RemoveNode -> observe(op.nodeID)
                    is RenderOp.SetAttribute -> observe(op.nodeID)
                    is RenderOp.RemoveAttribute -> observe(op.nodeID)
                    is RenderOp.SetText -> observe(op.nodeID)
                    is RenderOp.SetControlState -> observe(op.nodeID)
                    is RenderOp.SetFocus -> op.nodeID?.let(::observe)
                    is RenderOp.SetInteractionStates -> observe(op.nodeID)
                    is RenderOp.ScrollTo -> observe(op.nodeID)
                    is RenderOp.ScrollIntoView -> observe(op.nodeID)
                    is RenderOp.SetResolvedStyles -> observe(op.nodeID)
                    is RenderOp.SetInternedStyles -> observe(op.nodeID)
                }
            }
            return maxID.toLong()
        }

        private fun clearNativeCallbacks(nativeHandle: Long) {
            NativeCraneMock.nativeHostSetDelegate(nativeHandle, null)
            NativeCraneMock.nativeHostSetInputHook(nativeHandle, null)
            NativeCraneMock.nativeHostSetDialogHook(nativeHandle, null)
            NativeCraneMock.nativeHostSetProfileHook(nativeHandle, null)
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

    /**
     * Separate state container referenced by JNI callbacks so native global refs never create a
     * strong retention cycle back to [LocalVMLMockHost] (allowing [NativeResourceCleaner] to
     * deterministically free abandoned hosts).
     */
    private class CallbackState {
        val lock = ReentrantLock()
        var hostDelegate: FyreHostDelegate? = null
        var shutDown: Boolean = false
        val openTabs = HashSet<FyreTabID>()
        val nextNodeIDCursorByTab = HashMap<FyreTabID, FyreNodeID>()
        val inputHandlers = mutableListOf<(LocalVMLMockHost, FyreTabID, FyreInputEvent) -> Unit>()
        val dialogResponseHandlers = mutableListOf<(LocalVMLMockHost, Long, FyreDialogResponse) -> Unit>()
        val clientProfileHandlers = mutableListOf<(LocalVMLMockHost, FyreClientProfile) -> Unit>()
        var capabilityHook: ((String, String, ByteArray) -> ByteArray?)? = null
        var nativeFunctionHook: ((FyreTabID, FyreNodeID, String, ByteArray) -> ByteArray?)? = null
        val pendingLoadHint = ThreadLocal<FyrePresentationHint?>()
        var hostWeakRef: WeakReference<LocalVMLMockHost> = WeakReference(null)
        val routeLifecycleTemplates = HashMap<String, List<FyreEnvelopeLifecycleTemplate>>()
        val lastDynamicLifecycleTemplates = HashMap<String, List<FyreEnvelopeLifecycleTemplate>>()
    }

    private fun extractLifecycleTemplatesIfPresent(vml: String): List<FyreEnvelopeLifecycleTemplate> {
        if (!vml.contains("template=")) return emptyList()
        return runCatching { LocalVMLParser.parseEnvelope(vml).lifecycleTemplates }.getOrDefault(emptyList())
    }

    private fun normalizeRouteKey(rawUrlOrPath: String): String {
        val trimmed = rawUrlOrPath.trim()
        if (trimmed.isEmpty()) return "/"
        return runCatching {
            val uri = java.net.URI(trimmed)
            val p = uri.path
            if (p.isNullOrEmpty()) "/" else p
        }.getOrDefault(trimmed)
    }

    private val state = CallbackState()
    private val lock: ReentrantLock get() = state.lock
    private val lifecycleLock: ReentrantReadWriteLock
    private val handleRef: AtomicLong
    private val cleanable: NativeResourceCleaner.CleanableRef

    private val eventCallback: NativeEventCallback
    private val inputHookCallback: NativeInputHookCallback
    private val dialogHookCallback: NativeDialogHookCallback
    private val profileHookCallback: NativeProfileHookCallback
    private val capabilityHookCallback: NativeCapabilityHookCallback
    private val nativeFunctionHookCallback: NativeFunctionHookCallback

    private var customImageFetcher: FyreImageResourceFetcher? = null
    private var customFontFetcher: FyreFontResourceFetcher? = null
    private val geometries = HashMap<FyreTabID, GeometrySnapshot>()
    private val historyFloorByTab = HashMap<FyreTabID, Int>()
    private val capabilities = HashMap<String, FyreCapabilityProvider>()
    private var activeDialectCapabilities: FyreDialectCapabilities? = null
    private var userPreferences: FyreUserPreferences = FyreUserPreferences()
    private var clientProfile: FyreClientProfile = FyreClientProfile.currentSystemDefault()
    private var dialogResponseBaseline: Int = 0

    init {
        state.hostWeakRef = WeakReference(this)
        val shared = state

        eventCallback = NativeEventCallback { kind, tabId, payload ->
            when (kind) {
                NativeCraneMock.EVENT_RENDER_COMMIT -> {
                    val commit = CraneWireCodec.decodeRenderCommit(payload)
                    val maxID = maxNodeIDInCommit(commit)
                    if (maxID > 0L) {
                        shared.lock.withLock {
                            val current = shared.nextNodeIDCursorByTab[commit.tabID] ?: 1L
                            val candidate = if (maxID == Long.MAX_VALUE) 1L else maxID + 1L
                            if (candidate > current) shared.nextNodeIDCursorByTab[commit.tabID] = candidate
                        }
                    }
                    val currentDelegate = shared.lock.withLock { shared.hostDelegate } ?: return@NativeEventCallback
                    currentDelegate.hostDidEmitCommit(commit)
                }

                NativeCraneMock.EVENT_NAVIGATION -> {
                    val currentDelegate = shared.lock.withLock { shared.hostDelegate } ?: return@NativeEventCallback
                    val decoded = CraneWireCodec.decodeNavigationEvent(payload)
                    val overrideHint = shared.pendingLoadHint.get()
                    val event = if (overrideHint != null && decoded.presentationHint == null) {
                        decoded.copy(presentationHint = overrideHint)
                    } else {
                        decoded
                    }
                    val navTemplates = shared.lock.withLock {
                        val pathKey = runCatching {
                            val p = java.net.URI(event.url).path
                            if (p.isNullOrEmpty()) "/" else p
                        }.getOrDefault(event.url)
                        shared.lastDynamicLifecycleTemplates[event.url]
                            ?: shared.lastDynamicLifecycleTemplates[pathKey]
                            ?: shared.routeLifecycleTemplates[event.url]
                            ?: shared.routeLifecycleTemplates[pathKey]
                    }
                    if (!navTemplates.isNullOrEmpty()) {
                        currentDelegate.hostDidExtractLifecycleTemplates(event.tabID, event.url, navTemplates)
                    }
                    currentDelegate.hostDidEmitNavigation(event)
                }

                NativeCraneMock.EVENT_DIALOG_REQUEST -> {
                    val currentDelegate = shared.lock.withLock { shared.hostDelegate } ?: return@NativeEventCallback
                    currentDelegate.hostDidRequestDialog(CraneWireCodec.decodeDialogRequest(payload))
                }

                NativeCraneMock.EVENT_CONSOLE -> {
                    val currentDelegate = shared.lock.withLock { shared.hostDelegate } ?: return@NativeEventCallback
                    val (level, message) = CraneWireCodec.decodeConsoleEvent(payload)
                    currentDelegate.hostDidEmitConsole(level, message)
                }

                NativeCraneMock.EVENT_NAVIGATION_FAILURE -> {
                    val currentDelegate = shared.lock.withLock { shared.hostDelegate } ?: return@NativeEventCallback
                    val (failTabID, failure) = CraneWireCodec.decodeNavigationFailure(payload)
                    currentDelegate.hostDidFailNavigation(if (failTabID != 0L) failTabID else tabId, failure)
                }

                NativeCraneMock.EVENT_CONNECTION_STATE -> {
                    val currentDelegate = shared.lock.withLock { shared.hostDelegate } ?: return@NativeEventCallback
                    currentDelegate.hostDidChangeConnectionState(tabId, CraneWireCodec.decodeConnectionState(payload))
                }

                NativeCraneMock.EVENT_FONT_FACE -> {
                    val currentDelegate = shared.lock.withLock { shared.hostDelegate } ?: return@NativeEventCallback
                    currentDelegate.hostDidDeclareFontFace(CraneWireCodec.decodeFontFacePayload(payload))
                }
            }
        }

        inputHookCallback = NativeInputHookCallback { tabId, inputWire ->
            val host = shared.hostWeakRef.get() ?: return@NativeInputHookCallback
            val event = CraneWireCodec.decodeInputEvent(inputWire)
            val handlers = shared.lock.withLock {
                if (shared.shutDown || tabId !in shared.openTabs) emptyList() else shared.inputHandlers.toList()
            }
            for (handler in handlers) {
                val alive = shared.lock.withLock { !shared.shutDown && tabId in shared.openTabs }
                if (!alive) break
                handler(host, tabId, event)
            }
        }

        dialogHookCallback = NativeDialogHookCallback { requestId, responseWire ->
            val host = shared.hostWeakRef.get() ?: return@NativeDialogHookCallback
            val response = CraneWireCodec.decodeDialogResponse(responseWire)
            val handlers = shared.lock.withLock {
                if (shared.shutDown) emptyList() else shared.dialogResponseHandlers.toList()
            }
            for (handler in handlers) {
                if (shared.lock.withLock { shared.shutDown }) break
                handler(host, requestId, response)
            }
        }

        profileHookCallback = NativeProfileHookCallback { profileWire ->
            val host = shared.hostWeakRef.get() ?: return@NativeProfileHookCallback
            val decoded = FyreClientProfile.fromWireProfile(CraneWireCodec.decodeClientProfile(profileWire))
            val handlers = shared.lock.withLock {
                if (shared.shutDown) emptyList() else shared.clientProfileHandlers.toList()
            }
            for (handler in handlers) {
                if (shared.lock.withLock { shared.shutDown }) break
                handler(host, decoded)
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
            NativeCraneMock.HOST_MODE_LOCAL_VML,
            DEFAULT_DIALECT,
            eventCallback,
        )
        check(h != 0L) { "NativeCraneMock.nativeHostCreate(LocalVML) returned null handle" }

        val rwLock = ReentrantReadWriteLock()
        lifecycleLock = rwLock
        val ref = AtomicLong(h)
        handleRef = ref
        cleanable = NativeResourceCleaner.register(this, destroyAction(rwLock, ref))

        // Sync initial system default profile into Zig before attaching profile hook.
        NativeCraneMock.nativeHostSetClientProfile(
            h,
            CraneWireCodec.encodeClientProfile(clientProfile.toWireProfile()),
        )
        attachHooks(h)
    }

    private inline fun <T> withNativeHandle(default: T, block: (Long) -> T): T = try {
        lifecycleLock.read {
            val h = handleRef.get()
            if (h == 0L) default else block(h)
        }
    } finally {
        Reference.reachabilityFence(this)
    }

    private fun attachHooks(h: Long) {
        NativeCraneMock.nativeHostSetDelegate(h, eventCallback)
        NativeCraneMock.nativeHostSetInputHook(h, inputHookCallback)
        NativeCraneMock.nativeHostSetDialogHook(h, dialogHookCallback)
        NativeCraneMock.nativeHostSetProfileHook(h, profileHookCallback)
        val hasCap = lock.withLock { state.capabilityHook != null }
        val hasFn = lock.withLock { state.nativeFunctionHook != null }
        if (hasCap) {
            NativeCraneMock.nativeHostSetCapabilityHook(h, capabilityHookCallback)
        }
        if (hasFn) {
            NativeCraneMock.nativeHostSetNativeFunctionHook(h, nativeFunctionHookCallback)
        }
    }

    private fun querySummaryLocked(h: Long): CraneWireCodec.WireHostSummary? {
        val bytes = NativeCraneMock.nativeHostQuery(h, NativeCraneMock.QUERY_SUMMARY, 0L) ?: return null
        return CraneWireCodec.decodeHostSummary(bytes)
    }

    private fun querySummary(): CraneWireCodec.WireHostSummary? =
        withNativeHandle(null) { h -> querySummaryLocked(h) }

    override fun close() {
        try {
            lifecycleLock.write {
                cleanable.clean()
            }
        } finally {
            Reference.reachabilityFence(this)
        }
    }

    // MARK: - Route, Stylesheet & Handler Registration

    /** Registers static VML content for [pathOrURL] (e.g. `"/home"` or a full URL string). */
    fun registerRoute(pathOrURL: String, vml: String) {
        val templates = extractLifecycleTemplatesIfPresent(vml)
        lock.withLock {
            if (templates.isNotEmpty()) {
                state.routeLifecycleTemplates[pathOrURL] = templates
                state.routeLifecycleTemplates[normalizeRouteKey(pathOrURL)] = templates
            } else {
                state.routeLifecycleTemplates.remove(pathOrURL)
                state.routeLifecycleTemplates.remove(normalizeRouteKey(pathOrURL))
            }
        }
        withNativeHandle(Unit) { h ->
            NativeCraneMock.nativeHostRegisterRoute(h, pathOrURL, vml.toByteArray(Charsets.UTF_8), false)
        }
    }

    /** Registers a dynamic VML route generator receiving `(url, profile, acceptHeader)`. */
    fun registerDynamicRoute(
        pathOrURL: String,
        handler: (url: String, profile: FyreClientProfile, acceptHeader: String) -> String,
    ) {
        val cb = NativeDynamicRouteCallback { url, acceptHeader, parsedProfileWire ->
            val profile = FyreClientProfile.fromWireProfile(CraneWireCodec.decodeClientProfile(parsedProfileWire))
            val generated = handler(url, profile, acceptHeader)
            val templates = extractLifecycleTemplatesIfPresent(generated)
            if (templates.isNotEmpty()) {
                lock.withLock {
                    state.lastDynamicLifecycleTemplates[url] = templates
                    state.lastDynamicLifecycleTemplates[normalizeRouteKey(url)] = templates
                }
            }
            generated.toByteArray(Charsets.UTF_8)
        }
        withNativeHandle(Unit) { h ->
            NativeCraneMock.nativeHostRegisterDynamicRoute(h, pathOrURL, cb, false)
        }
    }

    /** Registers a simple dynamic VML route generator receiving only `url`. */
    fun registerDynamicRoute(pathOrURL: String, handler: (url: String) -> String) {
        registerDynamicRoute(pathOrURL) { url, _, _ -> handler(url) }
    }

    /** Registers static VML content served even while [isSimulatedOffline] is `true`. */
    fun registerOfflineCachedRoute(pathOrURL: String, vml: String) {
        val templates = extractLifecycleTemplatesIfPresent(vml)
        lock.withLock {
            if (templates.isNotEmpty()) {
                state.routeLifecycleTemplates[pathOrURL] = templates
                state.routeLifecycleTemplates[normalizeRouteKey(pathOrURL)] = templates
            } else {
                state.routeLifecycleTemplates.remove(pathOrURL)
                state.routeLifecycleTemplates.remove(normalizeRouteKey(pathOrURL))
            }
        }
        withNativeHandle(Unit) { h ->
            NativeCraneMock.nativeHostRegisterRoute(h, pathOrURL, vml.toByteArray(Charsets.UTF_8), true)
        }
    }

    /** Registers a dynamic VML route served even while [isSimulatedOffline] is `true`. */
    fun registerDynamicOfflineCachedRoute(
        pathOrURL: String,
        handler: (url: String, profile: FyreClientProfile, acceptHeader: String) -> String,
    ) {
        val cb = NativeDynamicRouteCallback { url, acceptHeader, parsedProfileWire ->
            val profile = FyreClientProfile.fromWireProfile(CraneWireCodec.decodeClientProfile(parsedProfileWire))
            val generated = handler(url, profile, acceptHeader)
            val templates = extractLifecycleTemplatesIfPresent(generated)
            if (templates.isNotEmpty()) {
                lock.withLock {
                    state.lastDynamicLifecycleTemplates[url] = templates
                    state.lastDynamicLifecycleTemplates[normalizeRouteKey(url)] = templates
                }
            }
            generated.toByteArray(Charsets.UTF_8)
        }
        withNativeHandle(Unit) { h ->
            NativeCraneMock.nativeHostRegisterDynamicRoute(h, pathOrURL, cb, true)
        }
    }

    /** Registers a simple dynamic offline-cached VML route receiving only `url`. */
    fun registerDynamicOfflineCachedRoute(pathOrURL: String, handler: (url: String) -> String) {
        registerDynamicOfflineCachedRoute(pathOrURL) { url, _, _ -> handler(url) }
    }

    /** Registers a deterministic failing route for [pathOrURL]. */
    fun registerFailingRoute(
        pathOrURL: String,
        statusCode: Int? = null,
        message: String,
        isOffline: Boolean = false,
    ) {
        withNativeHandle(Unit) { h ->
            NativeCraneMock.nativeHostRegisterFailingRoute(
                h,
                pathOrURL,
                statusCode != null,
                statusCode ?: 0,
                message,
                isOffline,
            )
        }
    }

    /** Registers a static VSS stylesheet for [pathOrURL]. */
    fun registerStylesheet(
        pathOrURL: String,
        vss: String,
        contentType: String = DEFAULT_STYLESHEET_CONTENT_TYPE,
    ) {
        withNativeHandle(Unit) { h ->
            NativeCraneMock.nativeHostRegisterStylesheet(
                h,
                pathOrURL,
                contentType,
                vss.toByteArray(Charsets.UTF_8),
                false,
            )
        }
    }

    /** Registers an offline-cached VSS stylesheet served even while [isSimulatedOffline] is `true`. */
    fun registerOfflineCachedStylesheet(
        pathOrURL: String,
        vss: String,
        contentType: String = DEFAULT_STYLESHEET_CONTENT_TYPE,
    ) {
        withNativeHandle(Unit) { h ->
            NativeCraneMock.nativeHostRegisterStylesheet(
                h,
                pathOrURL,
                contentType,
                vss.toByteArray(Charsets.UTF_8),
                true,
            )
        }
    }

    /** Registers a deterministic failing VSS stylesheet for [pathOrURL]. */
    fun registerFailingStylesheet(
        pathOrURL: String,
        statusCode: Int? = null,
        message: String,
    ) {
        withNativeHandle(Unit) { h ->
            NativeCraneMock.nativeHostRegisterFailingStylesheet(h, pathOrURL, statusCode ?: 0, message)
        }
    }

    /** Unregisters any online, offline-cached, or failing VSS stylesheet for [pathOrURL]. */
    fun unregisterStylesheet(pathOrURL: String) {
        withNativeHandle(Unit) { h ->
            NativeCraneMock.nativeHostUnregisterStylesheet(h, pathOrURL)
        }
    }

    /** Toggles simulated network offline mode on this mock host. */
    fun setSimulatedOffline(offline: Boolean) {
        withNativeHandle(Unit) { h ->
            NativeCraneMock.nativeHostSetSimulatedOffline(h, offline)
        }
    }

    val isSimulatedOffline: Boolean
        get() = withNativeHandle(false) { h ->
            NativeCraneMock.nativeHostIsSimulatedOffline(h)
        }

    val recordedReachabilityStates: List<FyreReachabilityState>
        get() = withNativeHandle(emptyList()) { h ->
            val bytes = NativeCraneMock.nativeHostQuery(h, NativeCraneMock.QUERY_RECORDED_REACHABILITY, 0L)
                ?: return@withNativeHandle emptyList()
            CraneWireCodec.decodeRecordedReachability(bytes)
        }

    /** Registers an interactive input handler notified outside the host lock. */
    fun onInput(handler: (LocalVMLMockHost, FyreTabID, FyreInputEvent) -> Unit) {
        lock.withLock {
            if (state.shutDown) return
            state.inputHandlers.add(handler)
        }
    }

    /** Registers a dialog response handler notified outside the host lock. */
    fun onDialogResponse(handler: (LocalVMLMockHost, Long, FyreDialogResponse) -> Unit) {
        lock.withLock {
            if (state.shutDown) return
            state.dialogResponseHandlers.add(handler)
        }
    }

    /** Registers a client profile change handler notified outside the host lock. */
    fun onClientProfileChanged(handler: (LocalVMLMockHost, FyreClientProfile) -> Unit) {
        lock.withLock {
            if (state.shutDown) return
            state.clientProfileHandlers.add(handler)
        }
    }

    // MARK: - Live Mutations & Direct VML Loading

    /** Emits a [RenderCommit] containing [ops] for [tabID] and recomputes VSS styles if active. */
    fun emitOps(tabID: FyreTabID, ops: List<RenderOp>): RenderCommit {
        val emptyCommit = RenderCommit(tabID = tabID, sequence = 0L, ops = emptyList())
        return withNativeHandle(emptyCommit) { h ->
            val commitBytes = NativeCraneMock.nativeHostEmitOps(
                h,
                tabID,
                CraneWireCodec.encodeOpsList(ops),
                false,
                0L,
            ) ?: return@withNativeHandle emptyCommit
            if (commitBytes.isEmpty()) return@withNativeHandle emptyCommit
            CraneWireCodec.decodeRenderCommit(commitBytes)
        }
    }

    /** Parses [vml], records history, resolves VSS, and emits commit + navigation events. */
    fun loadVML(
        vml: String,
        tabID: FyreTabID,
        url: String? = null,
        presentationHint: FyrePresentationHint? = null,
    ): RenderCommit? = withNativeHandle(null) { h ->
        val prevHist = if (presentationHint == FyrePresentationHint.REPLACE) {
            queryTabHistory(h, tabID)
        } else {
            null
        }

        val loadedTemplates = extractLifecycleTemplatesIfPresent(vml)
        if (loadedTemplates.isNotEmpty() && !url.isNullOrBlank()) {
            lock.withLock {
                state.lastDynamicLifecycleTemplates[url] = loadedTemplates
                state.lastDynamicLifecycleTemplates[normalizeRouteKey(url)] = loadedTemplates
            }
        }
        val hintWire = CraneWireCodec.presentationHintToWire(presentationHint)
        val previousHint = state.pendingLoadHint.get()
        state.pendingLoadHint.set(presentationHint)
        val commitBytes = try {
            NativeCraneMock.nativeHostLoadVmlEx(h, tabID, url, vml.toByteArray(Charsets.UTF_8), hintWire)
        } finally {
            state.pendingLoadHint.set(previousHint)
        }

        if (commitBytes == null || commitBytes.isEmpty()) return@withNativeHandle null

        if (presentationHint == FyrePresentationHint.POP_TO_ROOT) {
            queryTabHistory(h, tabID)?.let { hist ->
                lock.withLock { historyFloorByTab[tabID] = hist.currentIndex.coerceAtLeast(0) }
            }
        } else if (presentationHint == FyrePresentationHint.REPLACE && prevHist != null) {
            queryTabHistory(h, tabID)?.let { newHist ->
                lock.withLock {
                    val floor = historyFloorByTab[tabID] ?: 0
                    if (prevHist.currentIndex <= floor) {
                        historyFloorByTab[tabID] = newHist.currentIndex.coerceAtLeast(0)
                    }
                }
            }
        }

        CraneWireCodec.decodeRenderCommit(commitBytes)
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

    fun emitFontFace(payload: FyreFontFacePayload) {
        withNativeHandle(Unit) { h ->
            NativeCraneMock.nativeHostEmitFontFace(h, CraneWireCodec.encodeFontFacePayload(payload))
        }
    }

    fun simulateConnectionState(tabID: FyreTabID, state: FyreConnectionState) {
        withNativeHandle(Unit) { h ->
            NativeCraneMock.nativeHostSimulateConnectionState(h, tabID, CraneWireCodec.encodeConnectionState(tabID, state))
        }
    }

    fun emitNavigationFailure(tabID: FyreTabID, failure: FyreNavigationFailure) {
        withNativeHandle(Unit) { h ->
            NativeCraneMock.nativeHostEmitNavigationFailure(h, tabID, CraneWireCodec.encodeNavigationFailure(tabID, failure))
        }
    }

    /** Reserves [count] unique non-zero [FyreNodeID]s from [tabID]'s monotonic native cursor. */
    fun allocateNodeIDs(count: Long = 1L, tabID: FyreTabID): FyreNodeID? {
        if (count <= 0L) return null
        val isOpen = lock.withLock { !state.shutDown && tabID in state.openTabs }
        if (!isOpen) return null
        val nativeBase = withNativeHandle(0L) { h ->
            NativeCraneMock.nativeHostAllocateNodeIds(h, tabID, count)
        }
        if (nativeBase != 0L) return nativeBase
        val treeMaxID = nodeSnapshot(tabID)?.let { maxNodeIDInSubtree(it) } ?: 0L
        return lock.withLock {
            if (state.shutDown || tabID !in state.openTabs) {
                null
            } else {
                var cursor = state.nextNodeIDCursorByTab[tabID] ?: 1L
                val minNext = if (treeMaxID == -1L) 1L else treeMaxID + 1L
                if (java.lang.Long.compareUnsigned(minNext, cursor) > 0) cursor = minNext
                val (base, next) = reserveNodeIDRange(cursor, count)
                state.nextNodeIDCursorByTab[tabID] = next
                base
            }
        }
    }

    /** Reserves a single unique positive [FyreNodeID] from [tabID]'s monotonic cursor. */
    fun allocateNodeID(tabID: FyreTabID): FyreNodeID? = allocateNodeIDs(count = 1L, tabID = tabID)

    // MARK: - FyreEngineHost

    override var delegate: FyreHostDelegate?
        get() = lock.withLock { state.hostDelegate }
        set(value) {
            lock.withLock { state.hostDelegate = value }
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

    val isStarted: Boolean get() = querySummary()?.isStarted == true
    val isShutdown: Boolean get() = querySummary()?.isShutdown ?: true

    val memoryPressureEvents: List<FyreMemoryPressureLevel>
        get() = withNativeHandle(emptyList()) { h ->
            val bytes = NativeCraneMock.nativeHostQuery(h, NativeCraneMock.QUERY_RECORDED_MEMORY, 0L)
                ?: return@withNativeHandle emptyList()
            CraneWireCodec.decodeRecordedMemory(bytes)
        }

    val flushStorageCount: Int get() = (querySummary()?.flushStorageCount ?: 0L).toInt()
    val layoutUpdateCount: Int get() = (querySummary()?.layoutUpdateCount ?: 0L).toInt()
    val registeredCapabilities: Map<String, FyreCapabilityProvider> get() = lock.withLock { capabilities.toMap() }
    val dialectCapabilities: FyreDialectCapabilities? get() = lock.withLock { activeDialectCapabilities }

    override suspend fun start() {
        withNativeHandle(Unit) { h ->
            lock.withLock { state.shutDown = false }
            NativeCraneMock.nativeHostStart(h)
            attachHooks(h)
        }
    }

    override suspend fun shutdown() {
        try {
            lifecycleLock.write {
                val h = handleRef.get()
                if (h == 0L) return
                val dialogsCount = querySummaryLocked(h)?.recordedDialogsCount ?: 0
                lock.withLock {
                    state.shutDown = true
                    state.openTabs.clear()
                    state.nextNodeIDCursorByTab.clear()
                    state.inputHandlers.clear()
                    state.dialogResponseHandlers.clear()
                    state.clientProfileHandlers.clear()
                    geometries.clear()
                    historyFloorByTab.clear()
                    capabilities.clear()
                    activeDialectCapabilities = null
                    dialogResponseBaseline = dialogsCount
                }
                clearNativeCallbacks(h)
                NativeCraneMock.nativeHostShutdown(h)
            }
        } finally {
            Reference.reachabilityFence(this)
        }
    }

    override suspend fun startDevTools(options: FyreDevToolsOptions): FyreDevToolsInfo? =
        withNativeHandle(null) { h ->
            val infoBytes = NativeCraneMock.nativeHostStartDevtools(h, CraneWireCodec.encodeDevToolsOptions(options))
                ?: return@withNativeHandle null
            if (infoBytes.isEmpty()) return@withNativeHandle null
            val (active, info) = CraneWireCodec.decodeDevToolsInfo(infoBytes)
            if (active) info else null
        }

    override suspend fun stopDevTools() {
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

    override suspend fun createTab(initialURL: String?, geometry: GeometrySnapshot): FyreTabID {
        val tabID = withNativeHandle(0L) { h ->
            NativeCraneMock.nativeHostCreateTab(h, null)
        }
        if (tabID == 0L) throw LocalVMLHostException.HostShutDown()
        lock.withLock {
            state.openTabs.add(tabID)
            state.nextNodeIDCursorByTab[tabID] = 1L
            geometries[tabID] = geometry
            historyFloorByTab[tabID] = 0
        }
        if (initialURL != null) {
            navigate(tabID, initialURL)
        }
        return tabID
    }

    override suspend fun closeTab(tabID: FyreTabID) {
        lock.withLock {
            state.openTabs.remove(tabID)
            state.nextNodeIDCursorByTab.remove(tabID)
            geometries.remove(tabID)
            historyFloorByTab.remove(tabID)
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
        goHistory(tabID, -1)
    }

    override suspend fun goForward(tabID: FyreTabID) {
        goHistory(tabID, 1)
    }

    override suspend fun goHistory(tabID: FyreTabID, delta: Int) {
        if (delta == 0) return
        val clampedDelta = delta.coerceIn(-1_024, 1_024)
        withNativeHandle(Unit) { h ->
            if (clampedDelta < 0) {
                val floor = lock.withLock { historyFloorByTab[tabID] ?: 0 }
                if (floor > 0) {
                    val hist = queryTabHistory(h, tabID) ?: return@withNativeHandle
                    if (hist.currentIndex + clampedDelta < floor) return@withNativeHandle
                }
            }
            NativeCraneMock.nativeHostGoHistory(h, tabID, clampedDelta.toLong())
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
            NativeCraneMock.nativeHostSetVisibility(h, tabID, visible)
        }
    }

    override suspend fun setViewport(tabID: FyreTabID, metrics: FyreViewportMetrics) {
        val hz = if (metrics.refreshRateHz.isFinite() && metrics.refreshRateHz > 0.0) metrics.refreshRateHz else 60.0
        withNativeHandle(Unit) { h ->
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
            NativeCraneMock.nativeHostSetCssEnv(h, tabID, CraneWireCodec.encodeCSSEnv(env))
        }
    }

    override suspend fun setPreferences(preferences: FyreUserPreferences) {
        withNativeHandle(Unit) { h ->
            lock.withLock {
                if (state.shutDown) return@withNativeHandle
                userPreferences = preferences
            }
            NativeCraneMock.nativeHostSetPreferences(h, CraneWireCodec.encodeUserPreferences(preferences))
        }
    }

    override suspend fun setClientProfile(profile: FyreClientProfile) {
        withNativeHandle(Unit) { h ->
            val shouldSend = lock.withLock {
                if (state.shutDown || clientProfile == profile) {
                    false
                } else {
                    clientProfile = profile
                    true
                }
            }
            if (!shouldSend) return@withNativeHandle
            NativeCraneMock.nativeHostSetClientProfile(h, CraneWireCodec.encodeClientProfile(profile.toWireProfile()))
        }
    }

    override suspend fun setDialectCapabilities(capabilities: FyreDialectCapabilities) {
        val probe = VSSSupportsCache().wrapProbe(capabilities)
        withNativeHandle(Unit) { h ->
            lock.withLock {
                if (state.shutDown) return@withNativeHandle
                activeDialectCapabilities = capabilities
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
            state.capabilityHook = hook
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
            state.nativeFunctionHook = hook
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

    override suspend fun setNetworkReachability(reachability: FyreReachabilityState) {
        withNativeHandle(Unit) { h ->
            NativeCraneMock.nativeHostSetNetworkReachability(h, CraneWireCodec.encodeReachability(reachability))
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
                if (state.shutDown) return@withNativeHandle
                capabilities[provider.capabilityID] = provider
            }
            NativeCraneMock.nativeHostRegisterCapabilityId(h, provider.capabilityID)
        }
    }

    override suspend fun unregisterCapability(id: String) {
        withNativeHandle(Unit) { h ->
            lock.withLock {
                if (state.shutDown) return@withNativeHandle
                capabilities.remove(id)
            }
            NativeCraneMock.nativeHostUnregisterCapabilityId(h, id)
        }
    }

    // MARK: - Inspection Helpers

    private fun queryTabHistory(h: Long, tabID: FyreTabID): CraneWireCodec.WireTabHistory? {
        val bytes = NativeCraneMock.nativeHostQuery(h, NativeCraneMock.QUERY_TAB_HISTORY, tabID) ?: return null
        if (bytes.isEmpty()) return null
        return CraneWireCodec.decodeTabHistory(bytes)
    }

    fun geometrySnapshot(tabID: FyreTabID): GeometrySnapshot? = lock.withLock { geometries[tabID] }

    /** Materializes an immutable snapshot of [tabID]'s current document tree outside the lock. */
    fun nodeSnapshot(tabID: FyreTabID): FyreSubtreeNode? = withNativeHandle(null) { h ->
        val bytes = NativeCraneMock.nativeHostQuery(h, NativeCraneMock.QUERY_TAB_TREE, tabID)
            ?: return@withNativeHandle null
        if (bytes.isEmpty()) return@withNativeHandle null
        CraneWireCodec.decodeSubtreeNode(bytes)
    }

    /** Alias for [nodeSnapshot] matching Swift's `currentRoot(for:)`. */
    fun currentRoot(tabID: FyreTabID): FyreSubtreeNode? = nodeSnapshot(tabID)

    fun currentURL(tabID: FyreTabID): String? = withNativeHandle(null) { h ->
        val hist = queryTabHistory(h, tabID) ?: return@withNativeHandle null
        if (hist.currentIndex in hist.urls.indices) hist.urls[hist.currentIndex] else null
    }

    fun canGoBack(tabID: FyreTabID): Boolean = withNativeHandle(false) { h ->
        val hist = queryTabHistory(h, tabID) ?: return@withNativeHandle false
        val floor = lock.withLock { historyFloorByTab[tabID] ?: 0 }
        hist.currentIndex > floor
    }

    fun canGoForward(tabID: FyreTabID): Boolean = withNativeHandle(false) { h ->
        val hist = queryTabHistory(h, tabID) ?: return@withNativeHandle false
        hist.currentIndex >= 0 && hist.currentIndex + 1 < hist.urls.size
    }

    fun dialogResponse(requestID: Long): FyreDialogResponse? = withNativeHandle(null) { h ->
        val bytes = NativeCraneMock.nativeHostQuery(h, NativeCraneMock.QUERY_RECORDED_DIALOGS, 0L)
            ?: return@withNativeHandle null
        val baseline = lock.withLock { dialogResponseBaseline }
        val recorded = CraneWireCodec.decodeRecordedDialogs(bytes)
        if (baseline >= recorded.size) return@withNativeHandle null
        var result: FyreDialogResponse? = null
        for (i in baseline until recorded.size) {
            if (recorded[i].first == requestID) result = recorded[i].second
        }
        result
    }

    val currentClientProfile: FyreClientProfile get() = lock.withLock { clientProfile }

    val currentPreferences: FyreUserPreferences get() = lock.withLock { userPreferences }

    fun lastRequestAcceptHeader(tabID: FyreTabID): String? = withNativeHandle(null) { h ->
        val bytes = NativeCraneMock.nativeHostQuery(h, NativeCraneMock.QUERY_LAST_ACCEPT_HEADER, tabID)
            ?: return@withNativeHandle null
        if (bytes.isEmpty()) null else String(bytes, Charsets.UTF_8)
    }
}
