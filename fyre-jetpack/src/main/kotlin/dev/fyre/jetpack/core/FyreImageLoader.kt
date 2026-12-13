package dev.fyre.jetpack.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import dev.fyre.bridge.FyreImageFetchResponse
import dev.fyre.bridge.FyreImageResourceFetcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest

/** Default streaming HTTP image fetcher with strict 16 MB cap. */
class DefaultFyreImageFetcher : FyreImageResourceFetcher {
    override suspend fun fetchImageData(url: String, maxBytes: Int): FyreImageFetchResponse {
        val parsed = URL(url)
        val protocol = parsed.protocol.lowercase()
        if (protocol != "http" && protocol != "https") {
            throw IllegalArgumentException("Unsupported image URL scheme: $protocol")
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
                throw IllegalStateException("HTTP $status while fetching image $url")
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
    private val cache = object : LinkedHashMap<String, ImageBitmap>(maxEntries, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean =
            size > maxEntries
    }

    fun cached(url: String): ImageBitmap? = synchronized(lock) { cache[url] }

    fun putCached(url: String, bitmap: ImageBitmap) {
        synchronized(lock) {
            cache[url] = bitmap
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

        return withContext(ioDispatcher) {
            try {
                // 1. Check warm disk cache before network fetch
                val diskBytes = readFromDiskCache(resolved)
                val rawBytes = if (diskBytes != null && diskBytes.isNotEmpty()) {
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

                val bitmap = decodeDownsampledBitmap(rawBytes, maxPixelDimension)
                    ?: return@withContext FyreImageLoadState.Failure("Unable to decode image bitmap.")
                val imageBitmap = bitmap.asImageBitmap()
                putCached(resolved, imageBitmap)
                FyreImageLoadState.Success(imageBitmap)
            } catch (e: Exception) {
                FyreImageLoadState.Failure(e.message ?: e::class.simpleName ?: "Image load failed.")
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
            val tmp = File(dir, "${file.name}.tmp")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(file)) {
                file.writeBytes(bytes)
                tmp.delete()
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

    private fun resolveURL(rawURL: String, baseURL: String?): String? {
        val trimmed = rawURL.trim()
        if (trimmed.isEmpty()) return null
        if (baseURL.isNullOrBlank()) return trimmed
        return runCatching { URI(baseURL).resolve(trimmed).toString() }.getOrDefault(trimmed)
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
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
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
