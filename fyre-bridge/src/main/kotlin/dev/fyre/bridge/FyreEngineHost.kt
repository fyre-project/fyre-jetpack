package dev.fyre.bridge

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.abs
import kotlin.math.min

/** Canonical capability identifiers matching Crane's Host Capability VTable. */
object FyreCapabilityID {
    const val CLIPBOARD = "fyre.clipboard"
    const val FILE_PICKER = "fyre.filePicker"
    const val SHARE = "fyre.share"
    const val HAPTICS = "fyre.haptics"
    const val GEOLOCATION = "fyre.geolocation"
    const val MOTION = "fyre.motion"
    const val NOTIFICATIONS = "fyre.notifications"
}

interface FyreCapabilityProvider {
    val capabilityID: String
}

interface FyreClipboardCapability : FyreCapabilityProvider {
    suspend fun readString(): String?
    suspend fun writeString(value: String): Boolean
}

interface FyreFilePickerCapability : FyreCapabilityProvider {
    suspend fun pickFiles(accept: List<String>, multiple: Boolean): List<String>
}

interface FyreShareCapability : FyreCapabilityProvider {
    suspend fun share(title: String?, text: String?, url: String?): Boolean
}

data class FyreGeolocationCoordinates(
    val latitude: Double,
    val longitude: Double,
    val accuracy: Double = 0.0,
    val altitude: Double? = null,
    val altitudeAccuracy: Double? = null,
    val heading: Double? = null,
    val speed: Double? = null,
)

interface FyreGeolocationCapability : FyreCapabilityProvider {
    suspend fun requestCurrentPosition(): FyreGeolocationCoordinates?
}

interface FyreNotificationCapability : FyreCapabilityProvider {
    suspend fun requestPermission(): Boolean
    suspend fun post(title: String, body: String)
}

/** Alias matching opt-in `:fyre-notifications` module naming. */
typealias FyreNotificationsCapability = FyreNotificationCapability

interface FyreHapticsCapability : FyreCapabilityProvider {
    suspend fun trigger(kind: String)
}

data class FyreDeviceMotionSnapshot(
    val accelerationX: Double = 0.0,
    val accelerationY: Double = 0.0,
    val accelerationZ: Double = 0.0,
    val rotationRateAlpha: Double = 0.0,
    val rotationRateBeta: Double = 0.0,
    val rotationRateGamma: Double = 0.0,
    val attitudeRoll: Double = 0.0,
    val attitudePitch: Double = 0.0,
    val attitudeYaw: Double = 0.0,
    val timestamp: Double = 0.0,
)

interface FyreMotionCapability : FyreCapabilityProvider {
    suspend fun requestCurrentMotion(): FyreDeviceMotionSnapshot?
}

/** Raw image payload fetched by a [FyreImageResourceFetcher]. */
class FyreImageFetchResponse(
    val data: ByteArray,
    val mimeType: String? = null,
    val statusCode: Int? = null,
)

interface FyreImageResourceFetcher {
    suspend fun fetchImageData(url: String, maxBytes: Int): FyreImageFetchResponse
}

/** Raw font payload fetched by a [FyreFontResourceFetcher]. */
class FyreFontFetchResponse(
    val data: ByteArray,
    val mimeType: String? = null,
    val statusCode: Int? = null,
    val eTag: String? = null,
)

interface FyreFontResourceFetcher {
    suspend fun fetchFontData(url: String, maxBytes: Int): FyreFontFetchResponse
}

/** Configuration for starting an embedded DevTools / MCP server in development builds. */
data class FyreDevToolsOptions(
    val enabled: Boolean = true,
    val host: String = "127.0.0.1",
    val port: Int = 9222,
    val enableMCP: Boolean = false,
    val mcpPort: Int = 0,
) {
    companion object {
        val DISABLED = FyreDevToolsOptions(enabled = false)
        val STANDARD = FyreDevToolsOptions()
    }
}

/** Active connection endpoints returned when a host starts its DevTools / MCP server. */
data class FyreDevToolsInfo(
    val inspectorURL: String? = null,
    val frontendURL: String? = null,
    val mcpURL: String? = null,
    val port: Int = 0,
)

/** Receives asynchronous render, navigation, dialog, console, and font-face events from a [FyreEngineHost]. */
interface FyreHostDelegate {
    fun hostDidEmitCommit(commit: RenderCommit)
    fun hostDidEmitNavigation(event: FyreNavigationEvent)
    fun hostDidRequestDialog(request: FyreDialogRequest)
    fun hostDidEmitConsole(level: FyreConsoleLevel, message: String)
    fun hostDidFailNavigation(tabID: FyreTabID, url: String, errorDescription: String)
    fun hostDidFailNavigation(tabID: FyreTabID, failure: FyreNavigationFailure) {
        hostDidFailNavigation(tabID, failure.url, failure.message)
    }

    fun hostDidChangeConnectionState(tabID: FyreTabID, state: FyreConnectionState) {}
    fun hostDidDeclareFontFace(payload: FyreFontFacePayload) {}
    fun hostDidExtractLifecycleTemplates(
        tabID: FyreTabID,
        originURL: String?,
        templates: List<FyreEnvelopeLifecycleTemplate>,
    ) {}
}

/** Primary engine host abstraction bridging native Compose sessions to either Crane or a mock host. */
interface FyreEngineHost {
    var delegate: FyreHostDelegate?

    val imageResourceFetcher: FyreImageResourceFetcher? get() = null
    val fontResourceFetcher: FyreFontResourceFetcher? get() = null

    suspend fun start()
    suspend fun shutdown()

    suspend fun startDevTools(options: FyreDevToolsOptions): FyreDevToolsInfo? = null
    suspend fun stopDevTools() {}
    suspend fun queryDevToolsInfo(): FyreDevToolsInfo? = null

    suspend fun createTab(initialURL: String?, geometry: GeometrySnapshot): FyreTabID
    suspend fun closeTab(tabID: FyreTabID)

    suspend fun navigate(tabID: FyreTabID, url: String)
    suspend fun reload(tabID: FyreTabID)
    suspend fun goBack(tabID: FyreTabID)
    suspend fun goForward(tabID: FyreTabID)

    suspend fun goHistory(tabID: FyreTabID, delta: Int) {
        if (delta == 0) return
        val maxSteps = 1_024L
        val steps = min(abs(delta.toLong()), maxSteps).toInt()
        if (delta < 0) {
            repeat(steps) {
                currentCoroutineContext().ensureActive()
                goBack(tabID)
            }
        } else {
            repeat(steps) {
                currentCoroutineContext().ensureActive()
                goForward(tabID)
            }
        }
    }

    suspend fun requestResync(tabID: FyreTabID)

    suspend fun dispatchInput(tabID: FyreTabID, event: FyreInputEvent)
    suspend fun respondToDialog(requestID: Long, response: FyreDialogResponse)

    suspend fun notifyLayoutUpdated(tabID: FyreTabID)
    suspend fun setVisibility(tabID: FyreTabID, visible: Boolean)
    suspend fun setViewport(tabID: FyreTabID, metrics: FyreViewportMetrics)
    suspend fun setCSSEnv(tabID: FyreTabID, env: FyreCSSEnv)
    suspend fun setPreferences(preferences: FyreUserPreferences)

    /** Updates live RFC 9110 `Accept: text/jetpack+vml; ...` negotiation profile. */
    suspend fun setClientProfile(profile: FyreClientProfile) {}

    /** Reports device network reachability updates to the engine (`navigator.onLine`). */
    suspend fun setNetworkReachability(reachability: FyreReachabilityState) {}

    /** Publishes the native renderer's dialect capability manifest for O(1) VSS `@supports(...)` evaluation. */
    suspend fun setDialectCapabilities(capabilities: FyreDialectCapabilities) {}

    /** Registers the boot-time VML/VSS dialect manifest (elements, modifiers, native functions, capabilities). */
    suspend fun registerDialectManifest(manifest: FyreDialectManifest) {}

    /** Queries the active dialect manifest currently registered on the host. */
    suspend fun queryDialectManifest(): FyreDialectManifest? = null

    /** Attaches a native capability invocation hook triggered when the engine invokes a registered capability. */
    fun setCapabilityHook(
        hook: ((capabilityId: String, method: String, payloadJson: ByteArray) -> ByteArray?)?,
    ) {}

    /** Invokes a host capability through the engine hook bridge (useful for integration testing & JS emulation). */
    suspend fun invokeCapability(
        capabilityId: String,
        method: String,
        payloadJson: ByteArray? = null,
    ): ByteArray? = null

    /** Attaches a native element function invocation hook triggered when JS calls a native element method. */
    fun setNativeFunctionHook(
        hook: ((tabId: FyreTabID, nodeId: FyreNodeID, functionName: String, argumentJson: ByteArray) -> ByteArray?)?,
    ) {}

    /** Invokes a native element function through the engine hook bridge. */
    suspend fun invokeNativeFunction(
        tabId: FyreTabID,
        nodeId: FyreNodeID,
        functionName: String,
        argumentJson: ByteArray? = null,
    ): ByteArray? = null

    suspend fun notifyMemoryPressure(level: FyreMemoryPressureLevel)
    suspend fun flushStorage()

    suspend fun registerCapability(provider: FyreCapabilityProvider)
    suspend fun unregisterCapability(id: String)
}
