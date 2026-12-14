package dev.fyre.jetpack.core

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import dev.fyre.bridge.FyreMemoryPressureLevel
import dev.fyre.jetpack.navigation.NavigationCoordinator
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.util.UUID
import java.util.WeakHashMap

// =========================================================================
// 1. Deep Links & App Links Security Router
// =========================================================================

/**
 * Validation and URL-rewriting policy for incoming Android App Links and custom URL schemes.
 *
 * Strictly rejects `javascript:`, `vbscript:`, `data:`, path traversal (`..`, `.`, `%2e%2e`,
 * double-encoded `%252e%252e`), backslashes (`\`, `%5c`), null/control bytes (`< 0x20`, `0x7F`,
 * `%00`), and userinfo/port injection on custom schemes.
 */
class FyreDeepLinkConfiguration(
    allowedHosts: Set<String> = emptySet(),
    allowedSchemes: Set<String> = DEFAULT_ALLOWED_SCHEMES,
    customSchemeToOrigin: Map<String, String> = emptyMap(),
    val transform: ((String) -> String?)? = null,
) {
    val allowedHosts: Set<String> = allowedHosts
        .map { it.trim().lowercase() }
        .filter { it.isNotEmpty() }
        .toSet()

    val allowedSchemes: Set<String> = allowedSchemes
        .map { it.trim().lowercase() }
        .filter { it.isNotEmpty() && it !in FORBIDDEN_SCHEMES }
        .toSet()
        .ifEmpty { DEFAULT_ALLOWED_SCHEMES }

    val customSchemeToOrigin: Map<String, String> = buildMap {
        for ((rawScheme, origin) in customSchemeToOrigin) {
            val key = rawScheme.trim().lowercase()
            if (key.isNotEmpty() && key !in FORBIDDEN_SCHEMES) {
                put(key, origin.trim())
            }
        }
    }

    /** Validates and optionally rewrites [incomingUrl], returning `null` if rejected. */
    fun resolve(incomingUrl: String): String? {
        val trimmed = incomingUrl.trim()
        if (trimmed.isEmpty() || containsNullOrControlBytes(trimmed)) return null

        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val rawScheme = uri.scheme?.lowercase() ?: return null
        if (rawScheme.isEmpty() || rawScheme in FORBIDDEN_SCHEMES) return null

        val candidate = if (customSchemeToOrigin.containsKey(rawScheme)) {
            val mappedOrigin = customSchemeToOrigin[rawScheme] ?: return null
            rewriteCustomScheme(uri, mappedOrigin) ?: return null
        } else {
            if (rawScheme !in allowedSchemes) return null
            if (!isValidDirectUri(uri, rawScheme)) return null
            val rawPath = uri.rawPath.orEmpty()
            if (containsForbiddenRawSequence(rawPath)) return null
            if (!validateDirectPathSegments(rawPath)) return null
            if (allowedHosts.isNotEmpty()) {
                val host = uri.host?.lowercase() ?: return null
                if (host !in allowedHosts) return null
            }
            if (uri.rawQuery?.let(::containsNullOrControlBytes) == true) return null
            if (uri.rawFragment?.let(::containsNullOrControlBytes) == true) return null
            uri.toString()
        }

        val postTransform = transform ?: return candidate
        val transformed = postTransform(candidate) ?: return null
        return validateFinalUrl(transformed)
    }

    fun resolve(incomingUri: Uri): String? = resolve(incomingUri.toString())

    private fun rewriteCustomScheme(incoming: URI, originUrl: String): String? {
        // Reject userinfo or port injection on custom schemes (e.g., fyreapp://user:pass@host:8080/path).
        if (!incoming.rawUserInfo.isNullOrEmpty() || incoming.port != -1) return null
        if (incoming.rawAuthority?.contains('@') == true) return null

        val originUri = runCatching { URI(originUrl) }.getOrNull() ?: return null
        val originScheme = originUri.scheme?.lowercase() ?: return null
        if (originScheme !in allowedSchemes || !isValidDirectUri(originUri, originScheme)) return null

        val segments = mutableListOf<String>()

        val rawHost = incoming.host
        val rawAuthority = incoming.rawAuthority
        if (!rawAuthority.isNullOrEmpty()) {
            if (containsForbiddenRawSequence(rawAuthority)) return null
            val hostPart = rawHost ?: rawAuthority
            val validated = validatedPathSegment(hostPart) ?: return null
            segments.add(validated)
        }

        val rawPath = incoming.rawPath.orEmpty()
        if (containsForbiddenRawSequence(rawPath)) return null
        if (rawPath.isNotEmpty()) {
            for (piece in rawPath.split('/')) {
                if (piece.isEmpty()) continue
                val validated = validatedPathSegment(piece) ?: return null
                segments.add(validated)
            }
        }

        val originBasePath = originUri.rawPath.orEmpty().let { p ->
            when {
                p == "/" || p.isEmpty() -> ""
                p.endsWith("/") -> p.dropLast(1)
                else -> p
            }
        }
        val joinedPath = if (segments.isEmpty()) {
            originBasePath.ifEmpty { "/" }
        } else {
            "$originBasePath/${segments.joinToString("/")}"
        }

        val rawQuery = incoming.rawQuery
        if (rawQuery != null && containsNullOrControlBytes(rawQuery)) return null
        val rawFragment = incoming.rawFragment
        if (rawFragment != null && containsNullOrControlBytes(rawFragment)) return null

        val sb = StringBuilder()
        sb.append(originScheme).append("://").append(originUri.rawAuthority)
        sb.append(joinedPath)
        if (rawQuery != null) sb.append('?').append(rawQuery)
        if (rawFragment != null) sb.append('#').append(rawFragment)

        val rewrittenStr = sb.toString()
        val rewrittenUri = runCatching { URI(rewrittenStr) }.getOrNull() ?: return null
        if (originBasePath.isNotEmpty()) {
            val normalized = rewrittenUri.normalize().rawPath.orEmpty()
            if (normalized != originBasePath && !normalized.startsWith("$originBasePath/")) {
                return null
            }
        }
        return rewrittenStr
    }

    private fun isValidDirectUri(uri: URI, scheme: String): Boolean {
        if (!uri.rawUserInfo.isNullOrEmpty() || uri.rawAuthority?.contains('@') == true) return false
        if (scheme == "http" || scheme == "https") {
            val host = uri.host
            if (host.isNullOrBlank()) return false
        }
        return true
    }

    private fun validateFinalUrl(raw: String): String? {
        if (containsNullOrControlBytes(raw)) return null
        val uri = runCatching { URI(raw) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme.isEmpty() || scheme in FORBIDDEN_SCHEMES || scheme !in allowedSchemes) return null
        if (!isValidDirectUri(uri, scheme)) return null
        val rawPath = uri.rawPath.orEmpty()
        if (containsForbiddenRawSequence(rawPath)) return null
        if (!validateDirectPathSegments(rawPath)) return null
        return uri.toString()
    }

    private fun validateDirectPathSegments(rawPath: String): Boolean {
        if (rawPath.isEmpty()) return true
        for (piece in rawPath.split('/')) {
            if (piece.isEmpty()) continue
            if (validatedPathSegment(piece) == null) return false
        }
        return true
    }

    companion object {
        private val DEFAULT_ALLOWED_SCHEMES = setOf("https", "http")
        private val FORBIDDEN_SCHEMES = setOf("javascript", "vbscript", "data", "file", "intent", "content")

        internal fun containsForbiddenRawSequence(value: String): Boolean {
            val lower = value.lowercase()
            if ('\\' in lower || "%5c" in lower || "%00" in lower || '\u0000' in lower) {
                return true
            }
            return containsNullOrControlBytes(value)
        }

        internal fun containsNullOrControlBytes(value: String): Boolean {
            for (ch in value) {
                val code = ch.code
                if (code < 0x20 || code == 0x7F) return true
            }
            val decodedOnce = safePercentDecode(value)
            if (decodedOnce != null) {
                for (ch in decodedOnce) {
                    val code = ch.code
                    if (code < 0x20 || code == 0x7F) return true
                }
            }
            return false
        }

        internal fun validatedPathSegment(rawSegment: String): String? {
            if (rawSegment.isEmpty() || containsForbiddenRawSequence(rawSegment)) return null
            val decoded = safePercentDecode(rawSegment) ?: return null
            if (decoded == "." || decoded == ".." || '/' in decoded || '\\' in decoded || '\u0000' in decoded) {
                return null
            }
            // Reject double-encoded traversal markers such as `%252e%252e` or `%255c`.
            val doublyDecoded = safePercentDecode(decoded)
            if (doublyDecoded != null) {
                if (doublyDecoded == "." ||
                    doublyDecoded == ".." ||
                    '/' in doublyDecoded ||
                    '\\' in doublyDecoded ||
                    '\u0000' in doublyDecoded
                ) {
                    return null
                }
            }
            return rawSegment
        }

        private fun safePercentDecode(raw: String): String? {
            // Preserve literal '+' signs (URLDecoder converts '+' to space; pre-escape them).
            val escapedPlus = raw.replace("+", "%2B")
            return runCatching { URLDecoder.decode(escapedPlus, "UTF-8") }.getOrNull()
        }
    }
}

/** Resolves incoming deep links against [configuration] and navigates a [FyreTabSession]. */
class FyreDeepLinkRouter(
    val configuration: FyreDeepLinkConfiguration = FyreDeepLinkConfiguration(),
) {
    fun resolve(incomingUrl: String): String? = configuration.resolve(incomingUrl)

    fun resolve(incomingUri: Uri): String? = configuration.resolve(incomingUri)

    /** Resolves [incomingUrl] and navigates [session] if accepted; emits `FYRE-NAV-003` and returns `null` if rejected. */
    fun handle(incomingUrl: String, session: FyreTabSession): String? {
        val resolved = configuration.resolve(incomingUrl)
        if (resolved == null) {
            FyreDiagnostics.emit(
                severity = FyreDiagnosticSeverity.WARNING,
                category = FyreDiagnosticCategory.NAVIGATION,
                code = FyreDiagnosticCode.NAVIGATION_FAILURE,
                message = "Rejected unsafe deep link '$incomingUrl'.",
            )
            return null
        }
        session.navigate(resolved)
        return resolved
    }

    fun handle(incomingUri: Uri, session: FyreTabSession): String? =
        handle(incomingUri.toString(), session)
}

// =========================================================================
// 2. Multi-Window `window.open` Coordinator
// =========================================================================

/** Serializable payload representing a `window.open(...)` request. */
data class FyreWindowOpenRequest(
    val id: String = UUID.randomUUID().toString(),
    val url: String,
    val targetName: String? = null,
    val features: String? = null,
)

/**
 * Coordinates `window.open` requests emitted through [NavigationCoordinator.onWindowOpen],
 * enforcing a 64-entry cap and rejecting unsafe schemes (`javascript:`, `vbscript:`, `data:`).
 */
class FyreWindowCoordinator {
    private val boundNavigations = WeakHashMap<NavigationCoordinator, Boolean>()

    var latestRequest: FyreWindowOpenRequest? by mutableStateOf(null)
        private set

    var pendingRequests: List<FyreWindowOpenRequest> by mutableStateOf(emptyList())
        private set

    var requestHistory: List<FyreWindowOpenRequest> by mutableStateOf(emptyList())
        private set

    var dispatchRevision: Long by mutableLongStateOf(0L)
        private set

    var onOpenRequest: ((FyreWindowOpenRequest) -> Unit)? = null

    fun bind(session: FyreTabSession) = bind(session.navigation)

    fun bind(navigation: NavigationCoordinator) {
        boundNavigations[navigation] = true
        navigation.onWindowOpen = { url -> dispatch(url = url) }
    }

    fun unbind(session: FyreTabSession) = unbind(session.navigation)

    fun unbind(navigation: NavigationCoordinator) {
        if (boundNavigations.remove(navigation) != null) {
            navigation.onWindowOpen = null
        }
    }

    /** Records and dispatches a new [FyreWindowOpenRequest] if [url] has a safe scheme. */
    fun dispatch(
        url: String,
        targetName: String? = null,
        features: String? = null,
    ): FyreWindowOpenRequest? {
        val trimmed = SafeAttributes.sanitizeUrl(url, FyreUrlContext.NAVIGATION) ?: return null
        val scheme = runCatching { URI(trimmed).scheme?.lowercase() }.getOrNull() ?: return null
        if (scheme.isEmpty() || scheme in FORBIDDEN_SCHEMES) return null

        val request = FyreWindowOpenRequest(
            url = trimmed,
            targetName = targetName,
            features = features,
        )
        latestRequest = request

        val nextPending = pendingRequests + request
        pendingRequests = if (nextPending.size > MAX_RETAINED_REQUESTS) {
            nextPending.drop(nextPending.size - MAX_RETAINED_REQUESTS)
        } else {
            nextPending
        }

        val nextHistory = requestHistory + request
        requestHistory = if (nextHistory.size > MAX_RETAINED_REQUESTS) {
            nextHistory.drop(nextHistory.size - MAX_RETAINED_REQUESTS)
        } else {
            nextHistory
        }

        dispatchRevision += 1L
        onOpenRequest?.invoke(request)
        return request
    }

    fun consumePendingRequest(id: String): FyreWindowOpenRequest? {
        val idx = pendingRequests.indexOfFirst { it.id == id }
        if (idx < 0) return null
        val removed = pendingRequests[idx]
        pendingRequests = pendingRequests.filterNot { it.id == id }
        return removed
    }

    fun consumeAllPendingRequests(): List<FyreWindowOpenRequest> {
        if (pendingRequests.isEmpty()) return emptyList()
        val drained = pendingRequests
        pendingRequests = emptyList()
        return drained
    }

    fun clearPendingRequests() {
        pendingRequests = emptyList()
    }

    companion object {
        const val MAX_RETAINED_REQUESTS: Int = 64
        private val FORBIDDEN_SCHEMES = setOf("javascript", "vbscript", "data", "file", "intent", "content")
    }
}

// =========================================================================
// 3. State Restoration (64 KB Bounded JSON + Bundle / SavedStateHandle)
// =========================================================================

/** Finite, non-negative scroll offset stored inside [FyreRestorableSessionState]. */
data class FyreSavedScrollOffset(
    val x: Double,
    val y: Double,
) {
    val sanitizedX: Double get() = if (x.isFinite()) maxOf(0.0, x) else 0.0
    val sanitizedY: Double get() = if (y.isFinite()) maxOf(0.0, y) else 0.0
}

/** Structured validation errors raised by [FyreRestorableSessionState] strict serialization. */
sealed class FyreStateRestorationException(message: String) : IllegalArgumentException(message) {
    class PayloadTooLarge(val byteCount: Int, val limit: Int) :
        FyreStateRestorationException("Restorable state payload ($byteCount bytes) exceeds limit ($limit bytes).")

    class UnsupportedSchemaVersion(val version: Int) :
        FyreStateRestorationException("Unsupported restorable session schemaVersion=$version.")

    class UnsafeUrlScheme(val scheme: String?) :
        FyreStateRestorationException("Rejected unsafe restorable URL scheme '${scheme ?: "<none>"}'.")

    class CorruptPayload(detail: String) :
        FyreStateRestorationException("Corrupt restorable session payload: $detail")
}

/**
 * Bounded, schema-versioned (`schemaVersion = 1`) snapshot of a tab session's restorable URL,
 * title, and up to 64 scroll container offsets.
 *
 * Enforces a hard 64 KB (`65_536` bytes) serialization cap and rejects unsafe URL schemes
 * (`javascript:`, `vbscript:`, `data:`, `file:`) during both encoding and decoding.
 */
data class FyreRestorableSessionState(
    val currentURL: String,
    val title: String? = null,
    val scrollOffsets: Map<String, FyreSavedScrollOffset> = emptyMap(),
    val timestampMs: Long = System.currentTimeMillis(),
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
) {
    /** Encodes to strict bounded UTF-8 JSON bytes or throws [FyreStateRestorationException]. */
    fun encodeToBytesStrict(maxByteCount: Int = MAX_ENCODED_BYTE_COUNT): ByteArray {
        if (schemaVersion != CURRENT_SCHEMA_VERSION) {
            throw FyreStateRestorationException.UnsupportedSchemaVersion(schemaVersion)
        }
        val scheme = extractAndValidateScheme(currentURL)
            ?: throw FyreStateRestorationException.UnsafeUrlScheme(runCatching { URI(currentURL).scheme }.getOrNull())
        if (scheme in FORBIDDEN_SCHEMES) {
            throw FyreStateRestorationException.UnsafeUrlScheme(scheme)
        }
        val cappedOffsets = scrollOffsets.entries.take(MAX_CAPTURED_SCROLL_CONTAINERS)
        val root = JSONObject().apply {
            put("schemaVersion", schemaVersion)
            put("currentURL", currentURL)
            if (title != null) put("title", title)
            put("timestampMs", timestampMs)
            val offsetsObj = JSONObject()
            for ((key, offset) in cappedOffsets) {
                offsetsObj.put(
                    key,
                    JSONObject().apply {
                        put("x", offset.sanitizedX)
                        put("y", offset.sanitizedY)
                    },
                )
            }
            put("scrollOffsets", offsetsObj)
        }
        val bytes = root.toString().toByteArray(Charsets.UTF_8)
        if (bytes.size > maxByteCount) {
            throw FyreStateRestorationException.PayloadTooLarge(bytes.size, maxByteCount)
        }
        return bytes
    }

    /** Encodes to bounded UTF-8 JSON bytes, returning `null` if invalid or oversized. */
    fun encodeToBytes(maxByteCount: Int = MAX_ENCODED_BYTE_COUNT): ByteArray? =
        runCatching { encodeToBytesStrict(maxByteCount) }.getOrNull()

    fun encodeToJson(maxByteCount: Int = MAX_ENCODED_BYTE_COUNT): String? =
        encodeToBytes(maxByteCount)?.toString(Charsets.UTF_8)

    /** Serializes into an Android [Bundle] under [key]. */
    fun writeToBundle(bundle: Bundle, key: String = BUNDLE_STATE_KEY): Boolean {
        val bytes = encodeToBytes() ?: return false
        bundle.putByteArray(key, bytes)
        return true
    }

    /** Serializes into an AndroidX [SavedStateHandle] under [key]. */
    fun saveTo(handle: SavedStateHandle, key: String = BUNDLE_STATE_KEY): Boolean {
        val bytes = encodeToBytes() ?: return false
        handle[key] = bytes
        return true
    }

    companion object {
        const val CURRENT_SCHEMA_VERSION: Int = 1
        const val MAX_ENCODED_BYTE_COUNT: Int = 65_536
        const val MAX_CAPTURED_SCROLL_CONTAINERS: Int = 64
        const val BUNDLE_STATE_KEY: String = "dev.fyre.jetpack.restorableSessionState"

        private val FORBIDDEN_SCHEMES = setOf("javascript", "vbscript", "data", "file", "intent", "content")

        /** Captures a bounded restorable snapshot from [session] (capped at 64 scroll offsets). */
        fun capture(session: FyreTabSession): FyreRestorableSessionState? {
            val url = session.currentURL?.takeIf { it.isNotBlank() } ?: return null
            if (extractAndValidateScheme(url) == null) return null

            val offsets = LinkedHashMap<String, FyreSavedScrollOffset>()
            val root = session.store.rootNode
            if (root != null) {
                val stack = ArrayDeque<FyreNode>()
                stack.addLast(root)
                while (stack.isNotEmpty() && offsets.size < MAX_CAPTURED_SCROLL_CONTAINERS) {
                    val node = stack.removeLast()
                    val metrics = session.geometry.scrollMetrics(node.id)
                    if (metrics != null && (metrics.scrollX > 0.0 || metrics.scrollY > 0.0)) {
                        val key = node.explicitID ?: "node:${node.id}"
                        offsets[key] = FyreSavedScrollOffset(metrics.scrollX, metrics.scrollY)
                    }
                    val kids = node.children
                    for (i in kids.lastIndex downTo 0) {
                        stack.addLast(kids[i])
                    }
                }
            }

            return FyreRestorableSessionState(
                currentURL = url,
                title = session.currentTitle,
                scrollOffsets = offsets,
                timestampMs = System.currentTimeMillis(),
            )
        }

        /** Decodes strict UTF-8 JSON bytes into [FyreRestorableSessionState] or throws [FyreStateRestorationException]. */
        fun decodeFromBytesStrict(
            bytes: ByteArray,
            maxByteCount: Int = MAX_ENCODED_BYTE_COUNT,
        ): FyreRestorableSessionState {
            if (bytes.size > maxByteCount) {
                throw FyreStateRestorationException.PayloadTooLarge(bytes.size, maxByteCount)
            }
            val jsonStr = bytes.toString(Charsets.UTF_8)
            val obj = try {
                JSONObject(jsonStr)
            } catch (e: Exception) {
                throw FyreStateRestorationException.CorruptPayload(e.message ?: "Invalid JSON")
            }

            val version = obj.optInt("schemaVersion", CURRENT_SCHEMA_VERSION)
            if (version != CURRENT_SCHEMA_VERSION) {
                throw FyreStateRestorationException.UnsupportedSchemaVersion(version)
            }

            val url = obj.optString("currentURL", "").trim()
            if (url.isEmpty()) {
                throw FyreStateRestorationException.CorruptPayload("Missing currentURL")
            }
            val scheme = extractAndValidateScheme(url)
            if (scheme == null) {
                val rawScheme = runCatching { URI(url).scheme }.getOrNull()
                throw FyreStateRestorationException.UnsafeUrlScheme(rawScheme)
            }

            val title = if (obj.has("title") && !obj.isNull("title")) obj.optString("title") else null
            val timestampMs = obj.optLong("timestampMs", 0L)

            val offsets = LinkedHashMap<String, FyreSavedScrollOffset>()
            val offsetsObj = obj.optJSONObject("scrollOffsets")
            if (offsetsObj != null) {
                val keys = offsetsObj.keys()
                while (keys.hasNext() && offsets.size < MAX_CAPTURED_SCROLL_CONTAINERS) {
                    val key = keys.next()
                    val entry = offsetsObj.optJSONObject(key)
                        ?: throw FyreStateRestorationException.CorruptPayload("Invalid scroll offset entry '$key'")
                    val x = entry.optDouble("x", Double.NaN)
                    val y = entry.optDouble("y", Double.NaN)
                    if (!x.isFinite() || !y.isFinite()) {
                        throw FyreStateRestorationException.CorruptPayload("Non-finite scroll offset for '$key'")
                    }
                    offsets[key] = FyreSavedScrollOffset(maxOf(0.0, x), maxOf(0.0, y))
                }
            }

            return FyreRestorableSessionState(
                currentURL = url,
                title = title,
                scrollOffsets = offsets,
                timestampMs = timestampMs,
                schemaVersion = version,
            )
        }

        fun decodeFromBytes(
            bytes: ByteArray,
            maxByteCount: Int = MAX_ENCODED_BYTE_COUNT,
        ): FyreRestorableSessionState? = runCatching { decodeFromBytesStrict(bytes, maxByteCount) }.getOrNull()

        fun decodeFromJson(
            json: String,
            maxByteCount: Int = MAX_ENCODED_BYTE_COUNT,
        ): FyreRestorableSessionState? = decodeFromBytes(json.toByteArray(Charsets.UTF_8), maxByteCount)

        fun readFromBundle(bundle: Bundle?, key: String = BUNDLE_STATE_KEY): FyreRestorableSessionState? {
            val bytes = bundle?.getByteArray(key) ?: return null
            return decodeFromBytes(bytes)
        }

        fun restoreFrom(handle: SavedStateHandle, key: String = BUNDLE_STATE_KEY): FyreRestorableSessionState? {
            val bytes = handle.get<ByteArray>(key) ?: return null
            return decodeFromBytes(bytes)
        }

        internal fun extractAndValidateScheme(url: String): String? {
            if (FyreDeepLinkConfiguration.containsNullOrControlBytes(url)) return null
            val uri = runCatching { URI(url) }.getOrNull() ?: return null
            val scheme = uri.scheme?.lowercase() ?: return null
            if (scheme.isEmpty() || scheme in FORBIDDEN_SCHEMES) return null
            if ((scheme == "http" || scheme == "https") && uri.host.isNullOrBlank()) return null
            return scheme
        }
    }
}

// =========================================================================
// 4. ComponentCallbacks2 Memory Pressure Bridge
// =========================================================================

/**
 * Bridges Android [ComponentCallbacks2.onTrimMemory] / [onLowMemory] events directly into
 * [FyreEngine.handleMemoryPressure], trimming Compose modifier/image/navigation caches and
 * notifying the underlying engine host.
 */
class FyreMemoryPressureBridge(
    private val engine: FyreEngine,
) : ComponentCallbacks2 {

    override fun onConfigurationChanged(newConfig: Configuration) = Unit

    @Deprecated("Deprecated in Android API 34; retained for pre-API-34 compatibility.")
    override fun onLowMemory() {
        dispatchLevel(FyreMemoryPressureLevel.CRITICAL)
    }

    override fun onTrimMemory(level: Int) {
        val mapped = mapTrimLevel(level) ?: return
        dispatchLevel(mapped)
    }

    private fun dispatchLevel(level: FyreMemoryPressureLevel) {
        engine.scope.launch {
            engine.handleMemoryPressure(level)
        }
    }

    companion object {
        @Suppress("DEPRECATION")
        fun mapTrimLevel(level: Int): FyreMemoryPressureLevel? = when {
            level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> FyreMemoryPressureLevel.CRITICAL

            level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE -> FyreMemoryPressureLevel.MODERATE

            else -> null
        }

        /** Registers a [FyreMemoryPressureBridge] on [application] and returns it for later unregistration. */
        fun register(application: Application, engine: FyreEngine): FyreMemoryPressureBridge {
            val bridge = FyreMemoryPressureBridge(engine)
            application.registerComponentCallbacks(bridge)
            return bridge
        }
    }
}
