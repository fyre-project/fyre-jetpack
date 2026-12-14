package dev.fyre.jetpack.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import dev.fyre.bridge.FyreImageFetchResponse
import dev.fyre.bridge.FyreImageResourceFetcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Default streaming HTTP image fetcher with strict 16 MB cap and per-hop redirect scheme validation. */
class DefaultFyreImageFetcher : FyreImageResourceFetcher {
    override suspend fun fetchImageData(url: String, maxBytes: Int): FyreImageFetchResponse {
        var currentUrl = url
        var redirectsRemaining = MAX_REDIRECTS

        while (true) {
            val safeUrl = SafeAttributes.sanitizeUrl(currentUrl, FyreUrlContext.IMAGE)
                ?: throw IllegalArgumentException("Rejected unsafe image URL: $currentUrl")
            val currentUri = URI(safeUrl)
            val protocol = currentUri.scheme?.lowercase()
            if (protocol != "http" && protocol != "https") {
                throw IllegalArgumentException("Unsupported image URL scheme: $protocol")
            }
            val conn = (currentUri.toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 15_000
                instanceFollowRedirects = false
            }
            try {
                val status = conn.responseCode
                if (status in REDIRECT_STATUS_CODES) {
                    val location = conn.getHeaderField("Location")?.trim()
                    if (location.isNullOrEmpty()) {
                        throw IllegalStateException("HTTP $status redirect missing Location header for $currentUrl")
                    }
                    if (redirectsRemaining <= 0) {
                        throw IllegalStateException("Too many HTTP redirects while fetching image $url")
                    }
                    redirectsRemaining -= 1
                    currentUrl = currentUri.resolve(location).toString()
                    continue
                }
                if (status !in 200..299) {
                    throw IllegalStateException("HTTP $status while fetching image $currentUrl")
                }
                val contentLength = conn.contentLengthLong
                if (contentLength > maxBytes) {
                    throw IllegalStateException("Image exceeds maximum allowed size ($contentLength > $maxBytes)")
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
                            throw IllegalStateException("Image stream exceeded maximum allowed size ($maxBytes)")
                        }
                        out.write(buf, 0, read)
                    }
                }
                return FyreImageFetchResponse(
                    data = out.toByteArray(),
                    mimeType = conn.contentType,
                    statusCode = status,
                )
            } finally {
                conn.disconnect()
            }
        }
    }

    companion object {
        private const val MAX_REDIRECTS = 8
        private val REDIRECT_STATUS_CODES = setOf(301, 302, 307, 308)
    }
}

/** Result state of loading an image for `<Image>` / `<AsyncImage>`. */
sealed class FyreImageLoadState {
    data object Loading : FyreImageLoadState()
    data class Success(val bitmap: ImageBitmap) : FyreImageLoadState()
    data class Failure(val message: String) : FyreImageLoadState()
}

/**
 * Bounded LRU in-memory + optional disk-cached image loader for `<Image>` / `<AsyncImage>`,
 * enforcing [maxPixelDimension] (`4096` default, `1024` Wear OS) downsampling via two-pass
 * [BitmapFactory] decoding so oversized images never exhaust memory.
 */
class FyreImageLoader(
    private val fetcher: FyreImageResourceFetcher? = null,
    private val maxEntries: Int = 64,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val cacheDirectory: File? = null,
    val maxPixelDimension: Int = DEFAULT_MAX_PIXEL_DIMENSION,
    private val maxDiskEntries: Int = DEFAULT_MAX_DISK_ENTRIES,
) {
    private val lock = Any()
    private val defaultFetcher by lazy { DefaultFyreImageFetcher() }
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<FyreImageLoadState>>()
    private val cache = object : LinkedHashMap<String, ImageBitmap>(maxEntries, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean =
            size > maxEntries
    }

    fun cached(url: String, baseURL: String? = null): ImageBitmap? {
        val resolved = resolveURL(url, baseURL) ?: return null
        return synchronized(lock) { cache[resolved] ?: cache[url] }
    }

    fun putCached(url: String, bitmap: ImageBitmap) {
        val normalized = resolveURL(url, null) ?: url
        synchronized(lock) {
            cache[normalized] = bitmap
        }
    }

    fun clearCache() {
        synchronized(lock) {
            cache.clear()
        }
    }

    fun clearDiskCache() {
        val dir = cacheDirectory ?: return
        try {
            if (dir.isDirectory) {
                dir.listFiles()?.forEach { file ->
                    if (file.isFile) file.delete()
                }
            }
        } catch (_: Throwable) {
        }
    }

    suspend fun load(rawURL: String, baseURL: String? = null): FyreImageLoadState {
        val resolved = resolveURL(rawURL, baseURL)
            ?: return FyreImageLoadState.Failure("Empty image URL.")
        cached(resolved)?.let { return FyreImageLoadState.Success(it) }

        while (true) {
            val ownDeferred = CompletableDeferred<FyreImageLoadState>()
            val existing = inFlight.putIfAbsent(resolved, ownDeferred)
            if (existing != null) {
                try {
                    return existing.await()
                } catch (c: CancellationException) {
                    if (!currentCoroutineContext().isActive) throw c
                    // Owner coroutine was cancelled while we are still active; retry cleanly.
                    cached(resolved)?.let { return FyreImageLoadState.Success(it) }
                    continue
                }
            }

            try {
                val result = withContext(ioDispatcher) {
                    try {
                        // 1. Check data:image/* inline raster payload or warm disk cache before network fetch
                        val rawBytes = if (resolved.startsWith("data:", ignoreCase = true)) {
                            decodeDataImageUri(resolved)
                                ?: return@withContext FyreImageLoadState.Failure("Invalid inline data:image payload.")
                        } else {
                            val diskBytes = readFromDiskCache(resolved)
                            if (diskBytes != null && diskBytes.isNotEmpty()) {
                                diskBytes
                            } else {
                                val activeFetcher = fetcher ?: defaultFetcher
                                val response = activeFetcher.fetchImageData(resolved, MAX_IMAGE_BYTES)
                                if (response.data.isEmpty()) {
                                    return@withContext FyreImageLoadState.Failure("Empty image response.")
                                }
                                writeToDiskCache(resolved, response.data)
                                response.data
                            }
                        }

                        val bitmap = decodeDownsampledBitmap(rawBytes, maxPixelDimension)
                            ?: return@withContext FyreImageLoadState.Failure("Unable to decode image bitmap.")
                        val imageBitmap = bitmap.asImageBitmap()
                        putCached(resolved, imageBitmap)
                        FyreImageLoadState.Success(imageBitmap)
                    } catch (c: CancellationException) {
                        throw c
                    } catch (e: Exception) {
                        FyreImageLoadState.Failure(e.message ?: e::class.simpleName ?: "Image load failed.")
                    }
                }
                ownDeferred.complete(result)
                return result
            } catch (c: CancellationException) {
                ownDeferred.cancel(c)
                throw c
            } catch (t: Throwable) {
                val failure = FyreImageLoadState.Failure(t.message ?: t::class.simpleName ?: "Image load failed.")
                ownDeferred.complete(failure)
                return failure
            } finally {
                inFlight.remove(resolved, ownDeferred)
            }
        }
    }

    private fun readFromDiskCache(url: String): ByteArray? {
        val file = diskCacheFile(url) ?: return null
        if (!file.isFile || file.length() <= 0L || file.length() > MAX_IMAGE_BYTES) return null
        return runCatching {
            file.setLastModified(System.currentTimeMillis())
            file.readBytes()
        }.getOrNull()
    }

    private fun writeToDiskCache(url: String, bytes: ByteArray) {
        val dir = cacheDirectory ?: return
        val file = diskCacheFile(url) ?: return
        if (bytes.size > MAX_IMAGE_BYTES) return
        try {
            dir.mkdirs()
            val tmp = File(dir, "${file.name}.${UUID.randomUUID()}.tmp")
            try {
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(file)) {
                    file.writeBytes(bytes)
                }
            } finally {
                if (tmp.exists()) {
                    try {
                        tmp.delete()
                    } catch (_: Throwable) {
                    }
                }
            }
            pruneDiskCacheIfNeeded(dir)
        } catch (_: Throwable) {
        }
    }

    private fun pruneDiskCacheIfNeeded(dir: File) {
        val files = dir.listFiles()?.filter { it.isFile && !it.name.endsWith(".tmp") } ?: return
        if (files.size <= maxDiskEntries) return
        val sorted = files.sortedBy { it.lastModified() }
        val toRemove = sorted.size - maxDiskEntries
        for (i in 0 until toRemove) {
            try {
                sorted[i].delete()
            } catch (_: Throwable) {
            }
        }
    }

    private fun diskCacheFile(url: String): File? {
        val dir = cacheDirectory ?: return null
        val digest = MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { "%02x".format(it) }
        return File(dir, "img-$hex.bin")
    }

    fun resolveURL(rawURL: String, baseURL: String? = null): String? {
        val sanitized = SafeAttributes.sanitizeUrl(
            raw = rawURL,
            context = FyreUrlContext.IMAGE,
            emitDiagnostic = true,
            attributeName = "src",
        ) ?: return null
        if (baseURL.isNullOrBlank() || sanitized.startsWith("data:", ignoreCase = true)) {
            return sanitized
        }
        val resolved = runCatching { URI(baseURL).resolve(sanitized).toString() }.getOrNull() ?: return null
        return SafeAttributes.sanitizeUrl(
            raw = resolved,
            context = FyreUrlContext.IMAGE,
            emitDiagnostic = true,
            attributeName = "src",
        )
    }

    private fun decodeDataImageUri(dataUri: String): ByteArray? {
        val commaIdx = dataUri.indexOf(',')
        if (commaIdx <= 0) return null
        val header = dataUri.substring(0, commaIdx).lowercase()
        val body = dataUri.substring(commaIdx + 1)
        if (!header.endsWith(";base64")) return null
        if (body.length > (MAX_IMAGE_BYTES * 4) / 3 + 16) return null
        return runCatching { Base64.getDecoder().decode(body) }.getOrNull()
    }

    companion object {
        const val MAX_IMAGE_BYTES: Int = 16 * 1024 * 1024
        const val DEFAULT_MAX_PIXEL_DIMENSION: Int = 4096
        const val WEAR_MAX_PIXEL_DIMENSION: Int = 1024
        const val DEFAULT_MAX_DISK_ENTRIES: Int = 128

        fun forContext(
            context: Context,
            isWear: Boolean = false,
            fetcher: FyreImageResourceFetcher? = null,
        ): FyreImageLoader = FyreImageLoader(
            fetcher = fetcher,
            cacheDirectory = File(context.cacheDir, "fyre-images"),
            maxPixelDimension = if (isWear) WEAR_MAX_PIXEL_DIMENSION else DEFAULT_MAX_PIXEL_DIMENSION,
        )

        /** Computes the smallest power-of-2 `inSampleSize` keeping both dimensions <= [maxDim]. */
        fun computeSampleSize(srcWidth: Int, srcHeight: Int, maxDim: Int): Int {
            if (maxDim <= 0 || srcWidth <= 0 || srcHeight <= 0) return 1
            var sampleSize = 1
            while ((srcWidth / sampleSize) > maxDim || (srcHeight / sampleSize) > maxDim) {
                sampleSize = sampleSize shl 1
            }
            return sampleSize
        }

        internal fun decodeDownsampledBitmap(bytes: ByteArray, maxPixelDimension: Int): Bitmap? {
            if (bytes.isEmpty() || bytes.size > MAX_IMAGE_BYTES) return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val sampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, maxPixelDimension)
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
            }
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return null
            if (maxPixelDimension > 0 && (decoded.width > maxPixelDimension || decoded.height > maxPixelDimension)) {
                val scale = minOf(
                    maxPixelDimension.toFloat() / decoded.width.toFloat(),
                    maxPixelDimension.toFloat() / decoded.height.toFloat(),
                )
                val targetW = (decoded.width * scale).toInt().coerceAtLeast(1)
                val targetH = (decoded.height * scale).toInt().coerceAtLeast(1)
                val scaled = Bitmap.createScaledBitmap(decoded, targetW, targetH, true)
                if (scaled !== decoded) decoded.recycle()
                return scaled
            }
            return decoded
        }
    }
}
