package dev.fyre.jetpack.core

import android.content.Context
import android.graphics.Typeface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontFamily
import dev.fyre.bridge.FyreFontFaceDescriptor
import dev.fyre.bridge.FyreFontFacePayload
import dev.fyre.bridge.FyreFontFetchResponse
import dev.fyre.bridge.FyreFontResourceFetcher
import dev.fyre.bridge.FyreFontStyle
import dev.fyre.bridge.FyreFontWeight
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/** Default streaming HTTP fetcher for remote `@font-face` / `<FontFace>` binaries with a 16 MB cap. */
class DefaultFyreFontFetcher : FyreFontResourceFetcher {
    override suspend fun fetchFontData(url: String, maxBytes: Int): FyreFontFetchResponse {
        val parsed = URL(url)
        val protocol = parsed.protocol.lowercase()
        if (protocol != "http" && protocol != "https") {
            throw IllegalArgumentException("Unsupported font URL scheme: $protocol")
        }
        val conn = (parsed.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 15_000
            instanceFollowRedirects = true
        }
        try {
            val status = conn.responseCode
            if (status !in 200..299) {
                throw IllegalStateException("HTTP $status while fetching font $url")
            }
            val contentLength = conn.contentLengthLong
            if (contentLength > maxBytes) {
                throw IllegalStateException("Font exceeds maximum allowed size ($contentLength > $maxBytes bytes)")
            }
            val out = ByteArrayOutputStream()
            conn.inputStream.use { input ->
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > maxBytes) {
                        throw IllegalStateException("Font stream exceeded maximum allowed size ($maxBytes bytes)")
                    }
                    out.write(buf, 0, read)
                }
            }
            return FyreFontFetchResponse(
                data = out.toByteArray(),
                mimeType = conn.contentType,
                statusCode = status,
                eTag = conn.getHeaderField("ETag"),
            )
        } finally {
            conn.disconnect()
        }
    }
}

/**
 * Remote & bundled `@font-face` / `<FontFace>` registry implementing CSS Fonts Level 4
 * weight/style closest-match lookup, disk caching, and reactive Compose recomposition via [fontRevision].
 */
class FyreFontRegistry(
    cacheDirectory: File? = null,
    private val fetcher: FyreFontResourceFetcher? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val notifyDispatcher: CoroutineDispatcher? = null,
) {
    private data class FontFaceEntry(
        val family: String,
        val weight: FyreFontWeight,
        val style: FyreFontStyle,
        val fontFamily: FontFamily,
    )

    private val lock = Any()
    private val entriesByFamily = HashMap<String, MutableList<FontFaceEntry>>()
    private val inFlightKeys = ConcurrentHashMap.newKeySet<String>()
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val defaultFetcher by lazy { DefaultFyreFontFetcher() }

    private val resolvedCacheDir: File = cacheDirectory
        ?: File(System.getProperty("java.io.tmpdir") ?: ".", "fyre-fonts")

    /**
     * Reactive revision incremented whenever a font face finishes loading or registering.
     * Observing this inside `@Composable` `<Text>` guarantees instant recomposition upon download.
     */
    var fontRevision: Long by mutableLongStateOf(0L)
        private set

    /** Registers a pre-loaded Compose [FontFamily] (e.g., app-bundled `res/font` resources). */
    fun registerBundled(
        family: String,
        fontFamily: FontFamily,
        weight: FyreFontWeight = FyreFontWeight.REGULAR,
        style: FyreFontStyle = FyreFontStyle.NORMAL,
    ) {
        val key = normalizeFamily(family)
        if (key.isEmpty()) return
        synchronized(lock) {
            val list = entriesByFamily.getOrPut(key) { mutableListOf() }
            list.removeAll { it.weight == weight && it.style == style }
            list.add(FontFaceEntry(family.trim(), weight, style, fontFamily))
        }
        bumpRevision()
    }

    /** Registers a native Android [Typeface] directly under [family]. */
    fun registerTypeface(
        family: String,
        typeface: Typeface,
        weight: FyreFontWeight = FyreFontWeight.REGULAR,
        style: FyreFontStyle = FyreFontStyle.NORMAL,
    ) {
        registerBundled(family, FontFamily(typeface), weight, style)
    }

    /** Registers a remote or inline [FyreFontFacePayload] asynchronously. */
    fun register(payload: FyreFontFacePayload, baseURL: String? = null) {
        val data = payload.data
        if (data != null && data.isNotEmpty()) {
            scope.launch {
                loadFromBytes(payload.descriptor, data, payload.fileExtension)
            }
        } else {
            register(payload.descriptor, baseURL)
        }
    }

    /** Registers a [FyreFontFaceDescriptor], downloading & disk-caching if [FyreFontFaceDescriptor.sourceURL] is set. */
    fun register(descriptor: FyreFontFaceDescriptor, baseURL: String? = null) {
        val familyKey = normalizeFamily(descriptor.family)
        if (familyKey.isEmpty()) return
        val resolvedURL = resolveURL(descriptor.sourceURL, baseURL) ?: return
        val dedupKey = "$familyKey|${descriptor.weight.numericValue}|${descriptor.style.wireValue}|$resolvedURL"
        if (!inFlightKeys.add(dedupKey)) return

        scope.launch {
            try {
                loadRemote(descriptor.copy(sourceURL = resolvedURL))
            } finally {
                inFlightKeys.remove(dedupKey)
            }
        }
    }

    /** Deterministically loads a remote [FyreFontFaceDescriptor] in a coroutine (ideal for tests and preloading). */
    suspend fun loadNow(descriptor: FyreFontFaceDescriptor, baseURL: String? = null): Boolean {
        val resolvedURL = resolveURL(descriptor.sourceURL, baseURL) ?: return false
        return withContext(ioDispatcher) {
            loadRemote(descriptor.copy(sourceURL = resolvedURL))
        }
    }

    /** Deterministically registers raw font bytes in a coroutine. */
    suspend fun loadPayloadNow(payload: FyreFontFacePayload, baseURL: String? = null): Boolean {
        val data = payload.data
        return if (data != null && data.isNotEmpty()) {
            withContext(ioDispatcher) {
                loadFromBytes(payload.descriptor, data, payload.fileExtension)
            }
        } else {
            loadNow(payload.descriptor, baseURL)
        }
    }

    /**
     * Resolves the best-matching registered [FontFamily] using CSS Fonts Level 4 §5.2
     * style and weight closest-match rules. Returns `null` if [family] is not registered.
     */
    fun resolve(
        family: String,
        weight: FyreFontWeight = FyreFontWeight.REGULAR,
        style: FyreFontStyle = FyreFontStyle.NORMAL,
    ): FontFamily? {
        val key = normalizeFamily(family)
        if (key.isEmpty()) return null
        val candidates = synchronized(lock) { entriesByFamily[key]?.toList() } ?: return null
        if (candidates.isEmpty()) return null

        val stylePriority = when (style) {
            FyreFontStyle.ITALIC -> listOf(FyreFontStyle.ITALIC, FyreFontStyle.OBLIQUE, FyreFontStyle.NORMAL)
            FyreFontStyle.OBLIQUE -> listOf(FyreFontStyle.OBLIQUE, FyreFontStyle.ITALIC, FyreFontStyle.NORMAL)
            FyreFontStyle.NORMAL -> listOf(FyreFontStyle.NORMAL, FyreFontStyle.OBLIQUE, FyreFontStyle.ITALIC)
        }

        val matchingStyleCandidates = stylePriority
            .asSequence()
            .map { preferred -> candidates.filter { it.style == preferred } }
            .firstOrNull { it.isNotEmpty() }
            ?: candidates

        return matchWeightCSSFonts4(matchingStyleCandidates, weight.numericValue)?.fontFamily
    }

    /** Returns true if any face has been registered for [family]. */
    fun hasFamily(family: String): Boolean {
        val key = normalizeFamily(family)
        if (key.isEmpty()) return false
        return synchronized(lock) { !entriesByFamily[key].isNullOrEmpty() }
    }

    /** Clears in-memory registered faces (does not delete disk cache). */
    fun clearMemory() {
        synchronized(lock) {
            entriesByFamily.clear()
        }
        bumpRevision()
    }

    private suspend fun loadRemote(descriptor: FyreFontFaceDescriptor): Boolean {
        val url = descriptor.sourceURL ?: return false
        val ext = inferExtension(url, null)
        val cacheFile = cacheFileForKey(url, ext)

        // Try warm disk cache first.
        if (cacheFile.isFile && cacheFile.length() > 0L) {
            if (registerFile(descriptor, cacheFile)) {
                return true
            }
            try {
                cacheFile.delete()
            } catch (_: Throwable) {
            }
        }

        val activeFetcher = fetcher ?: defaultFetcher
        val response = try {
            activeFetcher.fetchFontData(url, MAX_FONT_BYTES)
        } catch (e: Exception) {
            FyreDiagnostics.fontLoadFailure(
                family = descriptor.family,
                detail = e.message ?: e::class.simpleName ?: "Network error",
                hint = "Verify font URL '$url' is reachable and <= 16 MB.",
            )
            return false
        }

        if (response.data.isEmpty() || response.data.size > MAX_FONT_BYTES) {
            FyreDiagnostics.fontLoadFailure(
                family = descriptor.family,
                detail = "Invalid font payload size (${response.data.size} bytes).",
            )
            return false
        }

        val resolvedExt = inferExtension(url, response.mimeType)
        return loadFromBytes(descriptor, response.data, resolvedExt, cacheKeyOverride = url)
    }

    private fun loadFromBytes(
        descriptor: FyreFontFaceDescriptor,
        data: ByteArray,
        fileExtension: String?,
        cacheKeyOverride: String? = null,
    ): Boolean {
        if (data.size > MAX_FONT_BYTES) {
            FyreDiagnostics.fontLoadFailure(
                family = descriptor.family,
                detail = "Font exceeds 16 MB limit (${data.size} bytes).",
            )
            return false
        }
        val ext = sanitizeExtension(fileExtension) ?: inferExtension(descriptor.sourceURL, null)
        val key = cacheKeyOverride ?: sha256Hex(data)
        val targetFile = cacheFileForKey(key, ext)

        return try {
            resolvedCacheDir.mkdirs()
            val tempFile = File(resolvedCacheDir, "${targetFile.name}.tmp")
            tempFile.writeBytes(data)
            if (!tempFile.renameTo(targetFile)) {
                targetFile.writeBytes(data)
                tempFile.delete()
            }
            registerFile(descriptor, targetFile)
        } catch (e: Exception) {
            FyreDiagnostics.fontLoadFailure(
                family = descriptor.family,
                detail = e.message ?: e::class.simpleName ?: "Disk cache write failed",
            )
            false
        }
    }

    private fun registerFile(descriptor: FyreFontFaceDescriptor, file: File): Boolean {
        val typeface = runCatching { Typeface.createFromFile(file) }.getOrNull()
        if (typeface == null) {
            FyreDiagnostics.fontLoadFailure(
                family = descriptor.family,
                detail = "Android Typeface.createFromFile failed for '${file.name}'.",
                hint = "Ensure the font binary is a valid .ttf or .otf file.",
            )
            return false
        }
        registerTypeface(descriptor.family, typeface, descriptor.weight, descriptor.style)
        return true
    }

    private fun bumpRevision() {
        val dispatcher = notifyDispatcher
        if (dispatcher != null) {
            CoroutineScope(dispatcher).launch {
                fontRevision += 1L
            }
        } else {
            try {
                fontRevision += 1L
            } catch (_: Throwable) {
            }
        }
    }

    private fun matchWeightCSSFonts4(candidates: List<FontFaceEntry>, target: Int): FontFaceEntry? {
        if (candidates.isEmpty()) return null
        candidates.firstOrNull { it.weight.numericValue == target }?.let { return it }

        return when {
            target in 400..500 -> {
                candidates.filter { it.weight.numericValue in target..500 }
                    .minByOrNull { it.weight.numericValue }
                    ?: candidates.filter { it.weight.numericValue < target }
                        .maxByOrNull { it.weight.numericValue }
                    ?: candidates.filter { it.weight.numericValue > 500 }
                        .minByOrNull { it.weight.numericValue }
            }

            target < 400 -> {
                candidates.filter { it.weight.numericValue < target }
                    .maxByOrNull { it.weight.numericValue }
                    ?: candidates.filter { it.weight.numericValue > target }
                        .minByOrNull { it.weight.numericValue }
            }

            else -> {
                candidates.filter { it.weight.numericValue > target }
                    .minByOrNull { it.weight.numericValue }
                    ?: candidates.filter { it.weight.numericValue < target }
                        .maxByOrNull { it.weight.numericValue }
            }
        }
    }

    private fun cacheFileForKey(key: String, ext: String): File {
        val hash = sha256Hex(key.toByteArray(Charsets.UTF_8))
        return File(resolvedCacheDir, "$hash.$ext")
    }

    private fun normalizeFamily(raw: String): String =
        raw.trim().trim('"', '\'').trim().lowercase()

    private fun resolveURL(rawURL: String?, baseURL: String?): String? {
        val trimmed = rawURL?.trim() ?: return null
        if (trimmed.isEmpty()) return null
        if (baseURL.isNullOrBlank()) return trimmed
        return runCatching { URI(baseURL).resolve(trimmed).toString() }.getOrDefault(trimmed)
    }

    private fun sanitizeExtension(ext: String?): String? {
        val cleaned = ext?.trim()?.trimStart('.')?.lowercase() ?: return null
        return if (cleaned in setOf("ttf", "otf", "ttc")) cleaned else null
    }

    private fun inferExtension(url: String?, mimeType: String?): String {
        val path = url?.substringBefore('?')?.substringBefore('#')?.lowercase().orEmpty()
        if (path.endsWith(".otf")) return "otf"
        if (path.endsWith(".ttc")) return "ttc"
        if (path.endsWith(".ttf")) return "ttf"
        val mime = mimeType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        return when (mime) {
            "font/otf", "application/font-sfnt" -> "otf"
            "font/collection" -> "ttc"
            else -> "ttf"
        }
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format("%02x", b))
        }
        return sb.toString()
    }

    companion object {
        const val MAX_FONT_BYTES: Int = 16 * 1024 * 1024

        fun forContext(
            context: Context,
            fetcher: FyreFontResourceFetcher? = null,
        ): FyreFontRegistry = FyreFontRegistry(
            cacheDirectory = File(context.cacheDir, "fyre-fonts"),
            fetcher = fetcher,
        )
    }
}
