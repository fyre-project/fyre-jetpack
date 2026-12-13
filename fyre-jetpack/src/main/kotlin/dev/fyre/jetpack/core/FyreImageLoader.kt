package dev.fyre.jetpack.core

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import dev.fyre.bridge.FyreImageFetchResponse
import dev.fyre.bridge.FyreImageResourceFetcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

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
 * Bounded LRU in-memory image loader for `<Image>` / `<AsyncImage>`, backed by
 * [FyreImageResourceFetcher] and Android [BitmapFactory].
 */
class FyreImageLoader(
    private val fetcher: FyreImageResourceFetcher? = null,
    private val maxEntries: Int = 64,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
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

    suspend fun load(rawURL: String, baseURL: String? = null): FyreImageLoadState {
        val resolved = resolveURL(rawURL, baseURL)
            ?: return FyreImageLoadState.Failure("Empty image URL.")
        cached(resolved)?.let { return FyreImageLoadState.Success(it) }

        return withContext(ioDispatcher) {
            try {
                val activeFetcher = fetcher ?: defaultFetcher
                val response = activeFetcher.fetchImageData(resolved, MAX_IMAGE_BYTES)
                if (response.data.isEmpty()) {
                    return@withContext FyreImageLoadState.Failure("Empty image response.")
                }
                val bitmap = BitmapFactory.decodeByteArray(response.data, 0, response.data.size)
                    ?: return@withContext FyreImageLoadState.Failure("Unable to decode image bitmap.")
                val imageBitmap = bitmap.asImageBitmap()
                putCached(resolved, imageBitmap)
                FyreImageLoadState.Success(imageBitmap)
            } catch (e: Exception) {
                FyreImageLoadState.Failure(e.message ?: e::class.simpleName ?: "Image load failed.")
            }
        }
    }

    private fun resolveURL(rawURL: String, baseURL: String?): String? {
        val trimmed = rawURL.trim()
        if (trimmed.isEmpty()) return null
        if (baseURL.isNullOrBlank()) return trimmed
        return runCatching { URI(baseURL).resolve(trimmed).toString() }.getOrDefault(trimmed)
    }

    companion object {
        const val MAX_IMAGE_BYTES: Int = 16 * 1024 * 1024
    }
}
