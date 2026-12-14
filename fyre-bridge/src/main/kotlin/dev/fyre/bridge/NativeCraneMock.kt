package dev.fyre.bridge

import java.io.File
import java.lang.ref.PhantomReference
import java.lang.ref.ReferenceQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

fun interface NativeEventCallback {
    fun onEvent(kind: Int, tabId: Long, payload: ByteArray)
}

fun interface NativeDynamicRouteCallback {
    fun handle(url: String, acceptHeader: String, parsedProfileWire: ByteArray): ByteArray?
}

fun interface NativeSupportsProbeCallback {
    fun probe(modifierStatement: String): Boolean
}

fun interface NativeInputHookCallback {
    fun onInput(tabId: Long, inputEventWire: ByteArray)
}

fun interface NativeDialogHookCallback {
    fun onDialog(requestId: Long, dialogResponseWire: ByteArray)
}

fun interface NativeProfileHookCallback {
    fun onProfile(profileWire: ByteArray)
}

fun interface NativeCapabilityHookCallback {
    fun invoke(capabilityId: String, method: String, payloadJson: ByteArray): ByteArray?
}

fun interface NativeFunctionHookCallback {
    fun invoke(tabId: Long, nodeId: Long, functionName: String, argumentJson: ByteArray): ByteArray?
}

/**
 * Android API 26+ & JVM 17 compatible native handle reaper built on [PhantomReference] and
 * [ReferenceQueue] so native `crane-mock` handles are deterministically released even if a caller
 * does not invoke `close()`.
 */
internal object NativeResourceCleaner {
    private val queue = ReferenceQueue<Any>()
    private val liveRefs = ConcurrentHashMap.newKeySet<CleanableRef>()

    init {
        Thread(
            {
                while (true) {
                    try {
                        val ref = queue.remove()
                        if (ref is CleanableRef) {
                            ref.clean()
                        }
                    } catch (_: InterruptedException) {
                        // Keep reaper alive as a daemon thread.
                    } catch (_: Throwable) {
                        // Never terminate the cleaner loop.
                    }
                }
            },
            "fyre-crane-mock-cleaner",
        ).apply {
            isDaemon = true
            start()
        }
    }

    internal class CleanableRef(
        referent: Any,
        private val action: () -> Unit,
    ) : PhantomReference<Any>(referent, queue) {
        private val cleaned = AtomicBoolean(false)

        fun clean() {
            if (cleaned.compareAndSet(false, true)) {
                liveRefs.remove(this)
                clear()
                action()
            }
        }
    }

    fun register(referent: Any, action: () -> Unit): CleanableRef {
        val ref = CleanableRef(referent, action)
        liveRefs.add(ref)
        return ref
    }
}

/**
 * Direct JNI bridge to the shared Zig 0.16.0 `crane-mock` native library (`libcrane_mock`).
 *
 * Automatically loads `libcrane_mock.so` via `System.loadLibrary("crane_mock")` on Android
 * (Dalvik/ART) and locates or extracts the host-platform `libcrane_mock.dylib` / `libcrane_mock.so`
 * on desktop JVMs (including Robolectric unit tests).
 */
object NativeCraneMock {
    // Status codes (`crane_mock_status`)
    const val STATUS_OK: Int = 0
    const val STATUS_ERR_INVALID_ARGUMENT: Int = 1
    const val STATUS_ERR_NO_SUCH_TAB: Int = 2
    const val STATUS_ERR_OUT_OF_MEMORY: Int = 3
    const val STATUS_ERR_PARSE_FAILED: Int = 4
    const val STATUS_ERR_NAVIGATION_FAILED: Int = 5
    const val STATUS_ERR_SHUTDOWN: Int = 6
    const val STATUS_ERR_INTERNAL: Int = 7

    // Host modes (`crane_host_mode`)
    const val HOST_MODE_LOCAL_VML: Int = 0
    const val HOST_MODE_PROGRAMMATIC: Int = 1

    // Event kinds (`crane_mock_event_kind`)
    const val EVENT_RENDER_COMMIT: Int = 1
    const val EVENT_NAVIGATION: Int = 2
    const val EVENT_DIALOG_REQUEST: Int = 3
    const val EVENT_CONSOLE: Int = 4
    const val EVENT_NAVIGATION_FAILURE: Int = 5
    const val EVENT_CONNECTION_STATE: Int = 6
    const val EVENT_FONT_FACE: Int = 7

    // Wire kinds for nativeWireToJson (`crane_wire_kind`)
    const val WIRE_KIND_SUBTREE_NODE: Int = 1
    const val WIRE_KIND_RENDER_COMMIT: Int = 2
    const val WIRE_KIND_INPUT_EVENT: Int = 3
    const val WIRE_KIND_NAVIGATION_EVENT: Int = 4
    const val WIRE_KIND_CLIENT_PROFILE: Int = 5
    const val WIRE_KIND_DIALECT_MANIFEST: Int = 6

    // State introspection query kinds (`crane_query_kind`)
    const val QUERY_SUMMARY: Int = 1
    const val QUERY_OPEN_TABS: Int = 2
    const val QUERY_TAB_TREE: Int = 3
    const val QUERY_TAB_HISTORY: Int = 4
    const val QUERY_LAST_ACCEPT_HEADER: Int = 5
    const val QUERY_RECORDED_INPUTS: Int = 6
    const val QUERY_RECORDED_NAVS: Int = 7
    const val QUERY_RECORDED_DIALOGS: Int = 8
    const val QUERY_RECORDED_PROFILES: Int = 9
    const val QUERY_RECORDED_REACHABILITY: Int = 10
    const val QUERY_RECORDED_PREFS: Int = 11
    const val QUERY_RECORDED_MEMORY: Int = 12
    const val QUERY_CAPABILITY_IDS: Int = 13
    const val QUERY_DIALECT_MANIFEST: Int = 14
    const val QUERY_DEVTOOLS_INFO: Int = 15

    init {
        loadNativeLibrary()
    }

    private fun isAndroidRuntime(): Boolean {
        val vmName = System.getProperty("java.vm.name").orEmpty().lowercase()
        val vendor = System.getProperty("java.vendor").orEmpty().lowercase()
        return vmName.contains("dalvik") || vmName.contains("art") || vendor.contains("android")
    }

    private fun loadNativeLibrary() {
        if (isAndroidRuntime()) {
            System.loadLibrary("crane_mock")
            return
        }

        // 1. Explicit file override.
        System.getProperty("fyre.crane.mock.lib")?.takeIf { it.isNotBlank() }?.let { explicit ->
            val f = File(explicit)
            if (f.isFile) {
                System.load(f.absolutePath)
                return
            }
        }

        // 2. Standard java.library.path (configured by Gradle Test tasks).
        try {
            System.loadLibrary("crane_mock")
            return
        } catch (_: UnsatisfiedLinkError) {
            // Fall through to classpath extraction & repo-relative lookup.
        }

        val osName = System.getProperty("os.name").orEmpty().lowercase()
        val osArch = System.getProperty("os.arch").orEmpty().lowercase()
        val isMac = osName.contains("mac") || osName.contains("darwin")
        val isArm64 = osArch.contains("aarch64") || osArch.contains("arm64")

        val platformDir = when {
            isMac -> if (isArm64) "macos-arm64" else "macos-x86_64"
            isArm64 -> "linux-aarch64"
            else -> "linux-x86_64"
        }
        val libFileName = if (isMac) "libcrane_mock.dylib" else "libcrane_mock.so"
        val resourcePath = "/native/$platformDir/$libFileName"

        // 3. Extract bundled host JVM native library from classpath resources.
        val resourceStream = NativeCraneMock::class.java.getResourceAsStream(resourcePath)
        if (resourceStream != null) {
            val suffix = if (isMac) ".dylib" else ".so"
            val tempFile = File.createTempFile("libcrane_mock_", suffix)
            tempFile.deleteOnExit()
            resourceStream.use { input ->
                tempFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            System.load(tempFile.absolutePath)
            return
        }

        // 4. Relative filesystem fallback for direct IDE runners.
        val candidates = listOf(
            File("fyre-bridge/src/main/resources/native/$platformDir/$libFileName"),
            File("../fyre-bridge/src/main/resources/native/$platformDir/$libFileName"),
            File("src/main/resources/native/$platformDir/$libFileName"),
        )
        for (candidate in candidates) {
            if (candidate.isFile) {
                System.load(candidate.absolutePath)
                return
            }
        }

        throw UnsatisfiedLinkError(
            "Unable to load crane_mock native library for $platformDir ($libFileName). " +
                "Checked java.library.path, classpath resource '$resourcePath', and local paths.",
        )
    }

    // =========================================================================
    // Stateless Helpers
    // =========================================================================

    @JvmStatic
    external fun nativeVersion(): String

    // Returns envelope: u32 status + u64 nextNodeId + u32 payloadLen + payloadBytes
    @JvmStatic
    external fun nativeVmlParse(vmlBytes: ByteArray, startNodeId: Long, extractEnvelope: Boolean): ByteArray?

    // Returns envelope: u32 status + u64 nextNodeId + u32 errLine + u32 errCol + u32 payloadLen + payloadBytes
    @JvmStatic
    external fun nativeVmlParseEx(vmlBytes: ByteArray, startNodeId: Long, extractEnvelope: Boolean): ByteArray?

    @JvmStatic
    external fun nativeVmlSerialize(nodeWireBytes: ByteArray): ByteArray?

    @JvmStatic
    external fun nativeVssStripComments(cssBytes: ByteArray): ByteArray?

    @JvmStatic
    external fun nativeVssResolveUrl(rawUrl: String, baseUrl: String?): String?

    @JvmStatic
    external fun nativeVssResolveUrlEx(rawUrl: String, baseUrl: String?, allowDataScheme: Boolean): String?

    @JvmStatic
    external fun nativeVssParse(cssBytes: ByteArray, baseUrl: String?): ByteArray?

    @JvmStatic
    external fun nativeVssParseInlineStyle(styleBytes: ByteArray): ByteArray?

    @JvmStatic
    external fun nativeVssResolve(reqWireBytes: ByteArray, probeObj: NativeSupportsProbeCallback?): ByteArray?

    @JvmStatic
    external fun nativeAcceptParse(header: String, dialectFilter: String?): ByteArray?

    // Returns envelope: f64 quality (8B LE) + u32 profileWireLen + profileWireBytes (or null)
    @JvmStatic
    external fun nativeAcceptParseDetailed(header: String, dialectFilter: String?): ByteArray?

    @JvmStatic
    external fun nativeAcceptFormat(profileWireBytes: ByteArray): String?

    @JvmStatic
    external fun nativeWireToJson(kind: Int, wireBytes: ByteArray): String?

    // =========================================================================
    // GeometrySnapshot
    // =========================================================================

    @JvmStatic
    external fun nativeGeometryCreate(): Long

    @JvmStatic
    external fun nativeGeometryDestroy(handle: Long)

    @JvmStatic
    external fun nativeGeometryReset(handle: Long)

    @JvmStatic
    external fun nativeGeometryUpdateNode(
        handle: Long,
        nodeId: Long,
        x: Double,
        y: Double,
        width: Double,
        height: Double,
        isRendered: Boolean,
        zOrder: Long,
        hasScroll: Boolean,
        offsetX: Double,
        offsetY: Double,
        contentWidth: Double,
        contentHeight: Double,
        viewportWidth: Double,
        viewportHeight: Double,
        renderedText: String?,
    )

    @JvmStatic
    external fun nativeGeometryUpdateScroll(
        handle: Long,
        nodeId: Long,
        offsetX: Double,
        offsetY: Double,
        contentWidth: Double,
        contentHeight: Double,
        viewportWidth: Double,
        viewportHeight: Double,
    )

    @JvmStatic
    external fun nativeGeometryRemoveNode(handle: Long, nodeId: Long)

    @JvmStatic
    external fun nativeGeometryUpdateViewport(
        handle: Long,
        width: Double,
        height: Double,
        scaleFactor: Double,
        refreshRateHz: Double,
    )

    // Returns 32 bytes: 4 x LE f64 (width, height, scaleFactor, refreshRateHz)
    @JvmStatic
    external fun nativeGeometryGetViewport(handle: Long): ByteArray?

    // Returns hit nodeId, or 0L on miss
    @JvmStatic
    external fun nativeGeometryHitTest(handle: Long, x: Double, y: Double): Long

    // Returns 32 bytes (x, y, width, height) or null if unknown
    @JvmStatic
    external fun nativeGeometryGetLayoutBox(handle: Long, nodeId: Long): ByteArray?

    @JvmStatic
    external fun nativeGeometryIsRendered(handle: Long, nodeId: Long): Boolean

    // Returns 48 bytes (offsetX, offsetY, contentW, contentH, viewportW, viewportH) or null
    @JvmStatic
    external fun nativeGeometryGetScroll(handle: Long, nodeId: Long): ByteArray?

    @JvmStatic
    external fun nativeGeometryGetRenderedText(handle: Long, nodeId: Long): String?

    @JvmStatic
    external fun nativeGeometryTrackedCount(handle: Long): Long

    // =========================================================================
    // MockHost (mode: 0 = LocalVML, 1 = Programmatic)
    // =========================================================================

    @JvmStatic
    external fun nativeHostCreate(mode: Int, dialect: String?, callbackObj: NativeEventCallback?): Long

    @JvmStatic
    external fun nativeHostDestroy(handle: Long)

    @JvmStatic
    external fun nativeHostSetDelegate(handle: Long, callbackObj: NativeEventCallback?)

    @JvmStatic
    external fun nativeHostStart(handle: Long): Int

    @JvmStatic
    external fun nativeHostShutdown(handle: Long)

    @JvmStatic
    external fun nativeHostRegisterRoute(handle: Long, pathOrUrl: String, vmlBytes: ByteArray, offlineCached: Boolean): Int

    @JvmStatic
    external fun nativeHostRegisterDynamicRoute(
        handle: Long,
        pathOrUrl: String,
        routeCallbackObj: NativeDynamicRouteCallback,
        offlineCached: Boolean,
    ): Int

    @JvmStatic
    external fun nativeHostRegisterFailingRoute(
        handle: Long,
        pathOrUrl: String,
        hasStatusCode: Boolean,
        statusCode: Int,
        message: String,
        isOffline: Boolean,
    ): Int

    @JvmStatic
    external fun nativeHostRegisterStylesheet(
        handle: Long,
        pathOrUrl: String,
        contentType: String?,
        bodyBytes: ByteArray,
        offlineCached: Boolean,
    ): Int

    @JvmStatic
    external fun nativeHostRegisterFailingStylesheet(
        handle: Long,
        pathOrUrl: String,
        statusCode: Int,
        message: String,
    ): Int

    @JvmStatic
    external fun nativeHostUnregisterStylesheet(handle: Long, pathOrUrl: String)

    @JvmStatic
    external fun nativeHostSetInputHook(handle: Long, hookObj: NativeInputHookCallback?)

    @JvmStatic
    external fun nativeHostSetDialogHook(handle: Long, hookObj: NativeDialogHookCallback?)

    @JvmStatic
    external fun nativeHostSetProfileHook(handle: Long, hookObj: NativeProfileHookCallback?)

    @JvmStatic
    external fun nativeHostRegisterDialectManifest(handle: Long, manifestWire: ByteArray): Int

    @JvmStatic
    external fun nativeHostSetCapabilityHook(handle: Long, hookObj: NativeCapabilityHookCallback?)

    @JvmStatic
    external fun nativeHostInvokeCapability(
        handle: Long,
        capabilityId: String,
        method: String,
        payloadJson: ByteArray?,
    ): ByteArray?

    @JvmStatic
    external fun nativeHostSetNativeFunctionHook(handle: Long, hookObj: NativeFunctionHookCallback?)

    @JvmStatic
    external fun nativeHostInvokeNativeFunction(
        handle: Long,
        tabId: Long,
        nodeId: Long,
        functionName: String,
        argumentJson: ByteArray?,
    ): ByteArray?

    @JvmStatic
    external fun nativeHostStartDevtools(handle: Long, optionsWire: ByteArray): ByteArray?

    @JvmStatic
    external fun nativeHostStopDevtools(handle: Long)

    @JvmStatic
    external fun nativeHostCreateTab(handle: Long, initialUrl: String?): Long

    @JvmStatic
    external fun nativeHostCloseTab(handle: Long, tabId: Long)

    @JvmStatic
    external fun nativeHostNavigate(handle: Long, tabId: Long, url: String)

    @JvmStatic
    external fun nativeHostReload(handle: Long, tabId: Long)

    @JvmStatic
    external fun nativeHostGoHistory(handle: Long, tabId: Long, delta: Long)

    @JvmStatic
    external fun nativeHostRequestResync(handle: Long, tabId: Long)

    @JvmStatic
    external fun nativeHostDispatchInput(handle: Long, tabId: Long, inputWire: ByteArray)

    @JvmStatic
    external fun nativeHostRespondDialog(handle: Long, requestId: Long, responseWire: ByteArray)

    @JvmStatic
    external fun nativeHostLoadVml(handle: Long, tabId: Long, url: String?, vmlBytes: ByteArray): ByteArray?

    @JvmStatic
    external fun nativeHostLoadVmlEx(
        handle: Long,
        tabId: Long,
        url: String?,
        vmlBytes: ByteArray,
        presentationHint: Int,
    ): ByteArray?

    @JvmStatic
    external fun nativeHostAllocateNodeIds(handle: Long, tabId: Long, count: Long): Long

    @JvmStatic
    external fun nativeHostEmitOps(
        handle: Long,
        tabId: Long,
        opsWire: ByteArray,
        hasExplicitSequence: Boolean,
        explicitSequence: Long,
    ): ByteArray?

    @JvmStatic
    external fun nativeHostEmitCommit(handle: Long, commitWire: ByteArray)

    @JvmStatic
    external fun nativeHostEmitNavigation(handle: Long, navWire: ByteArray)

    @JvmStatic
    external fun nativeHostEmitNavigationFailure(handle: Long, tabId: Long, failureWire: ByteArray)

    @JvmStatic
    external fun nativeHostEmitDialog(handle: Long, dialogWire: ByteArray)

    @JvmStatic
    external fun nativeHostEmitConsole(handle: Long, level: Int, message: String)

    @JvmStatic
    external fun nativeHostEmitFontFace(handle: Long, fontFaceWire: ByteArray)

    @JvmStatic
    external fun nativeHostSimulateConnectionState(handle: Long, tabId: Long, stateWire: ByteArray)

    @JvmStatic
    external fun nativeHostSetClientProfile(handle: Long, profileWire: ByteArray)

    @JvmStatic
    external fun nativeHostSetDialectCapabilities(
        handle: Long,
        capsWire: ByteArray,
        probeObj: NativeSupportsProbeCallback?,
    )

    @JvmStatic
    external fun nativeHostSetSimulatedOffline(handle: Long, offline: Boolean)

    @JvmStatic
    external fun nativeHostIsSimulatedOffline(handle: Long): Boolean

    @JvmStatic
    external fun nativeHostSetNetworkReachability(handle: Long, reachabilityWire: ByteArray)

    @JvmStatic
    external fun nativeHostSetVisibility(handle: Long, tabId: Long, visible: Boolean)

    @JvmStatic
    external fun nativeHostSetViewport(
        handle: Long,
        tabId: Long,
        width: Double,
        height: Double,
        scaleFactor: Double,
        refreshRateHz: Double,
    )

    @JvmStatic
    external fun nativeHostSetCssEnv(handle: Long, tabId: Long, cssEnvWire: ByteArray)

    @JvmStatic
    external fun nativeHostSetPreferences(handle: Long, prefsWire: ByteArray)

    @JvmStatic
    external fun nativeHostNotifyLayoutUpdated(handle: Long, tabId: Long)

    @JvmStatic
    external fun nativeHostNotifyMemoryPressure(handle: Long, level: Int)

    @JvmStatic
    external fun nativeHostFlushStorage(handle: Long)

    @JvmStatic
    external fun nativeHostRegisterCapabilityId(handle: Long, capabilityId: String)

    @JvmStatic
    external fun nativeHostUnregisterCapabilityId(handle: Long, capabilityId: String)

    @JvmStatic
    external fun nativeHostQuery(handle: Long, queryKind: Int, tabId: Long): ByteArray?
}
