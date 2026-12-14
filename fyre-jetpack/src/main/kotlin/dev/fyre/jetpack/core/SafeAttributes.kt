package dev.fyre.jetpack.core

import java.net.URI
import java.net.URLDecoder
import java.util.Locale

/** Security validation contexts for [SafeAttributes.sanitizeUrl] matching `client-spec v1.2.0` and `fyre-tck`. */
enum class FyreUrlContext(val wireValue: String) {
    NAVIGATION("navigation"),
    LINK("link"),
    SHARE("share"),
    IMAGE("image"),
    FONT("font"),
    DEEP_LINK("deep_link"),
}

/**
 * Centralized URL, scheme, path-traversal, and font-extension sanitizer enforcing `client-spec v1.2.0`
 * security invariants across `<Link>`, `<NavigationLink>`, Markdown `LinkAnnotation.Url`, `fyre.share`,
 * `<AsyncImage>`, `FyreFontRegistry`, `FyreDeepLinkConfiguration`, `FyreWindowCoordinator`, and navigation.
 */
object SafeAttributes {
    val DEFAULT_APP_SCHEMES: Set<String> = setOf("fyre")
    val ALLOWED_FONT_EXTENSIONS: Set<String> = setOf("ttf", "otf", "woff2", "ttc")

    private val FORBIDDEN_SCHEMES: Set<String> = setOf(
        "javascript",
        "vbscript",
        "file",
        "intent",
        "content",
        "blob",
        "about",
        "filesystem",
        "jar",
        "chrome",
        "android-app",
    )

    private val ALLOWED_DATA_IMAGE_PREFIXES: List<String> = listOf(
        "data:image/png",
        "data:image/jpeg",
        "data:image/jpg",
        "data:image/webp",
        "data:image/gif",
        "data:image/bmp",
        "data:image/avif",
    )

    private val ALLOWED_DATA_FONT_PREFIXES: List<String> = listOf(
        "data:font/ttf",
        "data:font/otf",
        "data:font/woff2",
        "data:font/sfnt",
        "data:font/collection",
        "data:application/font-sfnt",
        "data:application/x-font-ttf",
        "data:application/x-font-otf",
    )

    /**
     * Sanitizes [raw] for [context], returning the normalized safe URL string or `null` if rejected.
     */
    fun sanitizeUrl(
        raw: String?,
        context: FyreUrlContext,
        allowedCustomSchemes: Set<String> = DEFAULT_APP_SCHEMES,
        emitDiagnostic: Boolean = false,
        attributeName: String = "url",
        tagName: String? = null,
        nodeID: Long? = null,
    ): String? {
        val result = sanitizeUrlInternal(raw, context, allowedCustomSchemes)
        if (result == null && emitDiagnostic && raw != null) {
            FyreDiagnostics.invalidAttribute(
                attributeName = attributeName,
                rawValue = raw,
                detail = "Rejected unsafe URL for ${context.wireValue} context.",
                tagName = tagName,
                nodeID = nodeID,
            )
        }
        return result
    }

    /**
     * Validates a font file extension against the strict allowlist (`ttf`, `otf`, `woff2`, `ttc`).
     * Returns the normalized lowercase extension without leading dot, or `null` if rejected.
     */
    fun sanitizeFontExtension(rawExtension: String?): String? {
        if (rawExtension.isNullOrEmpty()) return null
        if (containsControlOrNullChars(rawExtension)) return null
        if ('/' in rawExtension || '\\' in rawExtension || rawExtension.contains("..")) return null
        val cleaned = rawExtension.removePrefix(".").lowercase(Locale.US)
        if ('.' in cleaned) return null
        return cleaned.takeIf { it in ALLOWED_FONT_EXTENSIONS }
    }

    private fun sanitizeUrlInternal(
        raw: String?,
        context: FyreUrlContext,
        allowedCustomSchemes: Set<String>,
    ): String? {
        if (raw == null) return null
        if (containsControlOrNullChars(raw)) return null
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        if (containsForbiddenEncodedControlOrBackslash(trimmed)) return null

        // Reject protocol-relative bypasses (`//evil.example/phish`) and malformed leading-colon schemes (`:javascript:...`).
        if (trimmed.startsWith("//") || trimmed.startsWith(":")) return null

        // Determine if an explicit scheme prefix precedes any `/`, `?`, `#`.
        val schemeSplitIndex = findSchemeColonIndex(trimmed)
        if (schemeSplitIndex >= 0) {
            val rawScheme = trimmed.substring(0, schemeSplitIndex)
            if (!isValidRfc3986Scheme(rawScheme)) return null
            val scheme = rawScheme.lowercase(Locale.US)
            if (scheme in FORBIDDEN_SCHEMES) return null

            return when (scheme) {
                "http", "https" -> validateHttpUrl(trimmed, scheme, context)
                "data" -> validateDataUrl(trimmed, context)
                "mailto", "tel" -> validateOpaqueLinkUrl(trimmed, scheme, context)
                else -> {
                    val normalizedCustom = allowedCustomSchemes.mapTo(HashSet()) { it.trim().lowercase(Locale.US) }
                    if (scheme in normalizedCustom) {
                        validateCustomSchemeUrl(trimmed, context)
                    } else {
                        null
                    }
                }
            }
        }

        // Relative path (e.g., `/relative/route` or `styles/app.vss`)
        if (context == FyreUrlContext.SHARE || context == FyreUrlContext.DEEP_LINK) {
            return null
        }
        val pathOnly = trimmed.substringBefore('?').substringBefore('#')
        if (!hasSafePathSegments(pathOnly)) return null
        return trimmed
    }

    private fun validateHttpUrl(trimmed: String, scheme: String, context: FyreUrlContext): String? {
        if (!trimmed.lowercase(Locale.US).startsWith("$scheme://")) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        if (uri.scheme?.lowercase(Locale.US) != scheme) return null
        val host = uri.host
        if (host.isNullOrBlank()) return null

        // Reject userinfo (`user:pass@`) in deep links and authority spoofing.
        if (context == FyreUrlContext.DEEP_LINK) {
            if (!uri.rawUserInfo.isNullOrEmpty() || uri.rawAuthority?.contains('@') == true) {
                return null
            }
        }
        if (uri.rawAuthority?.let(::containsForbiddenEncodedControlOrBackslash) == true) return null
        val rawPath = uri.rawPath.orEmpty()
        if (!hasSafePathSegments(rawPath)) return null
        return trimmed
    }

    private fun validateDataUrl(trimmed: String, context: FyreUrlContext): String? {
        val lowered = trimmed.lowercase(Locale.US)
        val prefixes = when (context) {
            FyreUrlContext.IMAGE -> ALLOWED_DATA_IMAGE_PREFIXES
            FyreUrlContext.FONT -> ALLOWED_DATA_FONT_PREFIXES
            else -> return null
        }
        val matched = prefixes.any { prefix ->
            lowered.startsWith(prefix) &&
                lowered.length > prefix.length &&
                (lowered[prefix.length] == ';' || lowered[prefix.length] == ',')
        }
        return if (matched) trimmed else null
    }

    private fun validateOpaqueLinkUrl(trimmed: String, scheme: String, context: FyreUrlContext): String? {
        if (context != FyreUrlContext.LINK) return null
        val rest = trimmed.substring(scheme.length + 1).trim()
        if (rest.isEmpty()) return null
        if (containsControlOrNullChars(rest) || containsForbiddenEncodedControlOrBackslash(rest)) return null
        return trimmed
    }

    private fun validateCustomSchemeUrl(trimmed: String, context: FyreUrlContext): String? {
        if (context != FyreUrlContext.NAVIGATION && context != FyreUrlContext.DEEP_LINK) {
            return null
        }
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        if (!uri.rawUserInfo.isNullOrEmpty() || uri.rawAuthority?.contains('@') == true) return null
        val authority = uri.rawAuthority
        if (!authority.isNullOrEmpty()) {
            if (containsForbiddenEncodedControlOrBackslash(authority)) return null
            if (!hasSafePathSegments(authority)) return null
        }
        val rawPath = uri.rawPath.orEmpty()
        if (!hasSafePathSegments(rawPath)) return null
        return trimmed
    }

    private fun findSchemeColonIndex(url: String): Int {
        for (i in url.indices) {
            when (url[i]) {
                ':' -> return i
                '/', '?', '#' -> return -1
            }
        }
        return -1
    }

    private fun isValidRfc3986Scheme(scheme: String): Boolean {
        if (scheme.isEmpty()) return false
        val first = scheme[0]
        if (first !in 'a'..'z' && first !in 'A'..'Z') return false
        for (i in 1 until scheme.length) {
            val ch = scheme[i]
            val ok = ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch == '+' || ch == '-' || ch == '.'
            if (!ok) return false
        }
        return true
    }

    internal fun containsControlOrNullChars(value: String): Boolean {
        for (ch in value) {
            val code = ch.code
            if (code < 0x20 || code == 0x7F) return true
        }
        return false
    }

    internal fun containsForbiddenEncodedControlOrBackslash(value: String): Boolean {
        if ('\\' in value) return true
        val lower = value.lowercase(Locale.US)
        if ("%00" in lower || "%0d" in lower || "%0a" in lower || "%5c" in lower) return true
        if ("%2500" in lower || "%250d" in lower || "%250a" in lower || "%255c" in lower) return true
        val decodedOnce = safePercentDecode(value)
        if (decodedOnce != null) {
            if ('\\' in decodedOnce || containsControlOrNullChars(decodedOnce)) return true
            val decodedTwice = safePercentDecode(decodedOnce)
            if (decodedTwice != null && ('\\' in decodedTwice || containsControlOrNullChars(decodedTwice))) {
                return true
            }
        }
        return false
    }

    internal fun hasSafePathSegments(rawPath: String): Boolean {
        if (rawPath.isEmpty()) return true
        if (containsForbiddenEncodedControlOrBackslash(rawPath)) return false
        for (segment in rawPath.split('/')) {
            if (segment.isEmpty()) continue
            if (segment == "." || segment == "..") return false
            val decoded = safePercentDecode(segment) ?: return false
            if (decoded == "." || decoded == ".." || '/' in decoded || '\\' in decoded || containsControlOrNullChars(decoded)) {
                return false
            }
            val decodedTwice = safePercentDecode(decoded)
            if (decodedTwice != null) {
                if (decodedTwice == "." ||
                    decodedTwice == ".." ||
                    '/' in decodedTwice ||
                    '\\' in decodedTwice ||
                    containsControlOrNullChars(decodedTwice)
                ) {
                    return false
                }
            }
        }
        return true
    }

    private fun safePercentDecode(raw: String): String? {
        val escapedPlus = raw.replace("+", "%2B")
        return runCatching { URLDecoder.decode(escapedPlus, "UTF-8") }.getOrNull()
    }
}
