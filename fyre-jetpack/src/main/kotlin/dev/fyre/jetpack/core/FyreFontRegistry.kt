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
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** Default streaming HTTP fetcher for remote `@font-face` / `<FontFace>` binaries with a 16 MB cap. */
class DefaultFyreFontFetcher : FyreFontResourceFetcher {
    override suspend fun fetchFontData(url: String, maxBytes: Int): FyreFontFetchResponse {
        var currentUrl = url
        var redirectsRemaining = MAX_REDIRECTS

        while (true) {
            val safeUrl = SafeAttributes.sanitizeUrl(currentUrl, FyreUrlContext.FONT)
                ?: throw IllegalArgumentException("Rejected unsafe font URL: $currentUrl")
            val currentUri = URI(safeUrl)
            val scheme = currentUri.scheme?.lowercase()
            if (scheme != "http" && scheme != "https") {
                throw IllegalArgumentException("Unsupported font URL scheme: $scheme")
            }
            val conn = (currentUri.toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 15_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "font/ttf, font/otf, application/octet-stream, */*")
            }
            try {
                val status = conn.responseCode
                if (status in REDIRECT_STATUS_CODES) {
                    val location = conn.getHeaderField("Location")?.trim()
                    if (location.isNullOrEmpty()) {
                        throw IllegalStateException("HTTP $status redirect missing Location header for $currentUrl")
                    }
                    if (redirectsRemaining <= 0) {
                        throw IllegalStateException("Too many HTTP redirects while fetching font $url")
                    }
                    redirectsRemaining -= 1
                    currentUrl = currentUri.resolve(location).toString()
                    continue
                }
                if (status !in 200..299) {
                    throw IllegalStateException("HTTP $status while fetching font $currentUrl")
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

    companion object {
        private const val MAX_REDIRECTS = 8
        private const val USER_AGENT = "FyreJetpack/1.0"
        private val REDIRECT_STATUS_CODES = setOf(301, 302, 307, 308)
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
    private val notifyDispatcher: CoroutineDispatcher? = resolveSafeMainDispatcher(),
) {
    private data class FontFaceEntry(
        val family: String,
        val weight: FyreFontWeight,
        val style: FyreFontStyle,
        val fontFamily: FontFamily,
        val isBundled: Boolean,
    )

    private val lock = Any()
    private val entriesByFamily = HashMap<String, MutableList<FontFaceEntry>>()
    private val inFlightKeys = ConcurrentHashMap.newKeySet<String>()
    private val clearGeneration = AtomicLong(0L)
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
        putEntry(family = family, fontFamily = fontFamily, weight = weight, style = style, isBundled = true)
    }

    /** Registers a native Android [Typeface] directly under [family] as a bundled font. */
    fun registerTypeface(
        family: String,
        typeface: Typeface,
        weight: FyreFontWeight = FyreFontWeight.REGULAR,
        style: FyreFontStyle = FyreFontStyle.NORMAL,
    ) {
        putEntry(family = family, fontFamily = FontFamily(typeface), weight = weight, style = style, isBundled = true)
    }

    /** Registers a remote or inline [FyreFontFacePayload] asynchronously. */
    fun register(payload: FyreFontFacePayload, baseURL: String? = null) {
        val data = payload.data
        if (data != null && data.isNotEmpty()) {
            val generation = clearGeneration.get()
            scope.launch {
                loadFromBytes(
                    descriptor = payload.descriptor,
                    data = data,
                    fileExtension = payload.fileExtension,
                    expectedGeneration = generation,
                )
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
        val generation = clearGeneration.get()

        scope.launch {
            try {
                loadRemote(descriptor.copy(sourceURL = resolvedURL), expectedGeneration = generation)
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

    /** Returns true iff normalized [family] has at least one registered entry. */
    fun isLoaded(family: String): Boolean = hasFamily(family)

    /** Clears in-memory registered faces (does not delete disk cache). */
    fun clearMemory() {
        synchronized(lock) {
            entriesByFamily.clear()
        }
        bumpRevision()
    }

    /**
     * Clears in-memory remote font entries, deletes cached font files inside the font cache
     * directory, clears in-flight deduplication keys, and increments [fontRevision] so `<Text>`
     * recomposes back to its fallback immediately. Bundled font entries are preserved.
     */
    fun clearRemoteFonts() {
        clearGeneration.incrementAndGet()
        synchronized(lock) {
            val iterator = entriesByFamily.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                entry.value.removeAll { !it.isBundled }
                if (entry.value.isEmpty()) {
                    iterator.remove()
                }
            }
        }
        inFlightKeys.clear()
        clearDiskCacheFiles()
        bumpRevision()
    }

    /**
     * Clears all registered font entries (both bundled and remote), deletes cached font files,
     * clears in-flight keys, and increments [fontRevision].
     */
    fun clearAll() {
        clearGeneration.incrementAndGet()
        synchronized(lock) {
            entriesByFamily.clear()
        }
        inFlightKeys.clear()
        clearDiskCacheFiles()
        bumpRevision()
    }

    /** Cancels all in-flight asynchronous font downloads (called by [FyreEngine.shutdown]). */
    fun shutdown() {
        clearGeneration.incrementAndGet()
        inFlightKeys.clear()
        scope.cancel()
    }

    private fun putEntry(
        family: String,
        fontFamily: FontFamily,
        weight: FyreFontWeight,
        style: FyreFontStyle,
        isBundled: Boolean,
    ) {
        val key = normalizeFamily(family)
        if (key.isEmpty()) return
        synchronized(lock) {
            val list = entriesByFamily.getOrPut(key) { mutableListOf() }
            list.removeAll { it.weight == weight && it.style == style }
            list.add(FontFaceEntry(family.trim(), weight, style, fontFamily, isBundled = isBundled))
        }
        bumpRevision()
    }

    private fun clearDiskCacheFiles() {
        try {
            if (resolvedCacheDir.isDirectory) {
                resolvedCacheDir.listFiles()?.forEach { file ->
                    if (file.isFile) {
                        file.delete()
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    private suspend fun loadRemote(
        descriptor: FyreFontFaceDescriptor,
        expectedGeneration: Long? = null,
    ): Boolean {
        val url = descriptor.sourceURL ?: return false
        if (url.startsWith("data:", ignoreCase = true)) {
            val inlineBytes = decodeDataFontUri(url)
            if (inlineBytes == null || inlineBytes.isEmpty()) {
                FyreDiagnostics.fontLoadFailure(
                    family = descriptor.family,
                    detail = "Invalid or empty data:font URI.",
                )
                return false
            }
            return loadFromBytes(
                descriptor = descriptor,
                data = inlineBytes,
                fileExtension = null,
                cacheKeyOverride = url,
                expectedGeneration = expectedGeneration,
            )
        }
        val ext = inferExtension(url, null)
        val cacheFile = cacheFileForKey(url, ext)

        // Try warm disk cache first.
        if (cacheFile.isFile && cacheFile.length() > 0L) {
            if (expectedGeneration != null && clearGeneration.get() != expectedGeneration) {
                return false
            }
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

        if (expectedGeneration != null && clearGeneration.get() != expectedGeneration) {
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
        return loadFromBytes(
            descriptor = descriptor,
            data = response.data,
            fileExtension = resolvedExt,
            cacheKeyOverride = url,
            expectedGeneration = expectedGeneration,
        )
    }

    private fun loadFromBytes(
        descriptor: FyreFontFaceDescriptor,
        data: ByteArray,
        fileExtension: String?,
        cacheKeyOverride: String? = null,
        expectedGeneration: Long? = null,
    ): Boolean {
        if (expectedGeneration != null && clearGeneration.get() != expectedGeneration) {
            return false
        }
        if (data.size > MAX_FONT_BYTES) {
            FyreDiagnostics.fontLoadFailure(
                family = descriptor.family,
                detail = "Font exceeds 16 MB limit (${data.size} bytes).",
            )
            return false
        }
        detectUnsupportedWebFontFormat(data)?.let { unsupported ->
            FyreDiagnostics.unsupportedFontFormat(
                family = descriptor.family,
                format = unsupported,
            )
            return false
        }
        val ext = inferExtensionFromMagicBytes(data)
            ?: SafeAttributes.sanitizeFontExtension(fileExtension)?.takeIf { it != "woff2" }
            ?: inferExtension(descriptor.sourceURL, null)
        val key = cacheKeyOverride ?: sha256Hex(data)
        val targetFile = cacheFileForKey(key, ext)

        return try {
            resolvedCacheDir.mkdirs()
            val tempFile = File(resolvedCacheDir, "${targetFile.name}.${UUID.randomUUID()}.tmp")
            try {
                tempFile.writeBytes(data)
                if (!tempFile.renameTo(targetFile)) {
                    targetFile.writeBytes(data)
                }
            } finally {
                if (tempFile.exists()) {
                    try {
                        tempFile.delete()
                    } catch (_: Throwable) {
                    }
                }
            }
            if (expectedGeneration != null && clearGeneration.get() != expectedGeneration) {
                try {
                    targetFile.delete()
                } catch (_: Throwable) {
                }
                return false
            }
            pruneDiskCacheIfNeeded()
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
        putEntry(
            family = descriptor.family,
            fontFamily = FontFamily(typeface),
            weight = descriptor.weight,
            style = descriptor.style,
            isBundled = false,
        )
        return true
    }

    private fun bumpRevision() {
        val dispatcher = notifyDispatcher
        if (dispatcher != null) {
            dispatchInlineOrPost(dispatcher) {
                try {
                    fontRevision += 1L
                } catch (_: Throwable) {
                }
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
        val sanitizedInput = SafeAttributes.sanitizeUrl(
            raw = rawURL,
            context = FyreUrlContext.FONT,
            emitDiagnostic = rawURL != null,
            attributeName = "src",
        ) ?: return null
        if (baseURL.isNullOrBlank() || sanitizedInput.startsWith("data:", ignoreCase = true)) {
            return sanitizedInput
        }
        val resolved = runCatching { URI(baseURL).resolve(sanitizedInput).toString() }.getOrNull() ?: return null
        return SafeAttributes.sanitizeUrl(
            raw = resolved,
            context = FyreUrlContext.FONT,
            emitDiagnostic = true,
            attributeName = "src",
        )
    }

    private fun decodeDataFontUri(dataUri: String): ByteArray? {
        val commaIdx = dataUri.indexOf(',')
        if (commaIdx <= 0) return null
        val header = dataUri.substring(0, commaIdx).lowercase()
        val body = dataUri.substring(commaIdx + 1)
        if (!header.endsWith(";base64")) return null
        if (body.length > (MAX_FONT_BYTES * 4) / 3 + 16) return null
        return runCatching { java.util.Base64.getDecoder().decode(body) }.getOrNull()
    }

    private fun detectUnsupportedWebFontFormat(bytes: ByteArray): String? {
        if (bytes.size < 4) return null
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val b2 = bytes[2].toInt() and 0xFF
        val b3 = bytes[3].toInt() and 0xFF
        if (b0 == 'w'.code && b1 == 'O'.code && b2 == 'F'.code && b3 == 'F'.code) return "WOFF"
        if (b0 == 'w'.code && b1 == 'O'.code && b2 == 'F'.code && b3 == '2'.code) return "WOFF2"
        return null
    }

    private fun inferExtensionFromMagicBytes(bytes: ByteArray): String? {
        if (bytes.size < 4) return null
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val b2 = bytes[2].toInt() and 0xFF
        val b3 = bytes[3].toInt() and 0xFF
        return when {
            b0 == 0x00 && b1 == 0x01 && b2 == 0x00 && b3 == 0x00 -> "ttf"
            b0 == 't'.code && b1 == 'r'.code && b2 == 'u'.code && b3 == 'e'.code -> "ttf"
            b0 == 'O'.code && b1 == 'T'.code && b2 == 'T'.code && b3 == 'O'.code -> "otf"
            b0 == 't'.code && b1 == 't'.code && b2 == 'c'.code && b3 == 'f'.code -> "ttc"
            else -> null
        }
    }

    private fun pruneDiskCacheIfNeeded() {
        val files = resolvedCacheDir.listFiles()?.filter { it.isFile && !it.name.endsWith(".tmp") } ?: return
        if (files.size <= MAX_DISK_ENTRIES) return
        val sorted = files.sortedBy { it.lastModified() }
        val excess = sorted.size - MAX_DISK_ENTRIES
        for (i in 0 until excess) {
            try {
                sorted[i].delete()
            } catch (_: Throwable) {
            }
        }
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
        val hexChars = "0123456789abcdef"
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            val v = b.toInt() and 0xFF
            sb.append(hexChars[v ushr 4])
            sb.append(hexChars[v and 0x0F])
        }
        return sb.toString()
    }

    companion object {
        const val MAX_FONT_BYTES: Int = 16 * 1024 * 1024
        const val MAX_DISK_ENTRIES: Int = 64

        fun forContext(
            context: Context,
            fetcher: FyreFontResourceFetcher? = null,
            notifyDispatcher: CoroutineDispatcher? = resolveSafeMainDispatcher(),
        ): FyreFontRegistry = FyreFontRegistry(
            cacheDirectory = File(context.cacheDir, "fyre-fonts"),
            fetcher = fetcher,
            notifyDispatcher = notifyDispatcher,
        )
    }
}
