package dev.fyre.jetpack.core

import android.content.Context
import dev.fyre.bridge.FyreFontDisplay
import dev.fyre.bridge.FyreFontFaceDescriptor
import dev.fyre.bridge.FyreFontStyle
import dev.fyre.bridge.FyreFontWeight
import dev.fyre.bridge.FyreLifecyclePresentation
import dev.fyre.bridge.FyreLifecycleTemplateKind
import dev.fyre.bridge.FyreNodeID
import dev.fyre.bridge.FyreNodeKind
import dev.fyre.bridge.FyreSubtreeNode
import dev.fyre.bridge.LocalVMLParser
import dev.fyre.bridge.LocalVMLSerializer
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.UUID

/** Resolution tier in VML 2.0 §5.4 4-Tier Lifecycle Template Cascade. */
enum class FyreLifecycleTemplateTier {
    LIVE_REMOTE,
    DISK_CACHE,
    APP_BUNDLED,
    BUILT_IN_DEFAULT,
}

/** Resolved `<head>` lifecycle template (`launch`, `connecting`, `disconnected`, `error`). */
data class FyreLifecycleTemplate(
    val kind: FyreLifecycleTemplateKind,
    val presentation: FyreLifecyclePresentation,
    val subtree: FyreSubtreeNode,
    val tier: FyreLifecycleTemplateTier = FyreLifecycleTemplateTier.LIVE_REMOTE,
)

/** Metadata, font faces, stylesheets, and lifecycle templates extracted strictly from `<head>`. */
data class FyreExtractedHead(
    val title: String? = null,
    val lifecycleTemplates: Map<FyreLifecycleTemplateKind, FyreLifecycleTemplate> = emptyMap(),
    val fontFaces: List<FyreFontFaceDescriptor> = emptyList(),
    val stylesheetURLs: List<String> = emptyList(),
    val manifestURL: String? = null,
    val fontFaceEntries: List<Pair<FyreNodeID, FyreFontFaceDescriptor>> = emptyList(),
    val hasInlineHoverStyles: Boolean = false,
) {
    val isEmpty: Boolean
        get() = title == null &&
            lifecycleTemplates.isEmpty() &&
            fontFaces.isEmpty() &&
            stylesheetURLs.isEmpty() &&
            manifestURL == null
}

/**
 * Strict VML 2.0 §5 `<head>` metadata extractor.
 *
 * Enforces:
 * - Lifecycle templates (`launch`, `connecting`, `disconnected`, `error`) are extracted ONLY from
 *   **direct children of `<head>`** (never from `<body>` or nested descendants).
 * - `<link rel="stylesheet" href="..."/>` skips `alternate` links and foreign `+vss` dialects
 *   (e.g., `text/swiftui+vss`), accepting `text/jetpack+vss`, `application/jetpack+vss`,
 *   generic `text/vss`, or omitted `type`.
 */
object FyreHeadExtractor {
    private val ACCEPTED_STYLESHEET_TYPES = setOf(
        "text/jetpack+vss",
        "application/jetpack+vss",
        "text/vss",
    )

    fun extractHead(root: FyreNode, baseURL: String? = null): FyreExtractedHead =
        extractHead(root.frozenSnapshot().toSubtreeNode(), baseURL)

    fun extractHead(root: FyreSubtreeNode, baseURL: String? = null): FyreExtractedHead {
        val headNode = findHeadElement(root) ?: return FyreExtractedHead()

        var title: String? = null
        val templates = LinkedHashMap<FyreLifecycleTemplateKind, FyreLifecycleTemplate>()
        val fontFaces = mutableListOf<FyreFontFaceDescriptor>()
        val fontFaceEntries = mutableListOf<Pair<FyreNodeID, FyreFontFaceDescriptor>>()
        val stylesheetURLs = mutableListOf<String>()
        var manifestURL: String? = null
        var hasInlineHoverStyles = false

        for (child in headNode.children) {
            if (child.kind != FyreNodeKind.ELEMENT && child.kind != FyreNodeKind.TEMPLATE) continue

            // Direct child carrying a reserved lifecycle template name.
            val templateAttr = child.attributes["template"]
            val lifecycleKind = FyreLifecycleTemplateKind.fromWireValue(templateAttr)
            if (lifecycleKind != null) {
                val presentation = FyreLifecyclePresentation.fromWireValue(child.attributes["presentation"])
                // Strip the `template` attribute on the detached clone so NodeView renders it as a root view.
                val cleanAttrs = LinkedHashMap(child.attributes)
                cleanAttrs.remove("template")
                val renderableSubtree = child.copy(attributes = cleanAttrs)
                templates[lifecycleKind] = FyreLifecycleTemplate(
                    kind = lifecycleKind,
                    presentation = presentation,
                    subtree = renderableSubtree,
                    tier = FyreLifecycleTemplateTier.LIVE_REMOTE,
                )
                continue
            }

            when (child.tagName) {
                "title" -> {
                    val extracted = collectTextIteratively(child).trim()
                    if (extracted.isNotEmpty()) title = extracted
                }

                "FontFace" -> {
                    val family = child.attributes["family"]?.trim()
                    val src = child.attributes["src"]?.trim()
                    if (!family.isNullOrEmpty() && !src.isNullOrEmpty()) {
                        val resolvedSrc = resolveURL(src, baseURL)
                        val descriptor = FyreFontFaceDescriptor(
                            family = family,
                            sourceURL = resolvedSrc,
                            weight = FyreFontWeight.parse(child.attributes["weight"]),
                            style = FyreFontStyle.parse(child.attributes["fontStyle"] ?: child.attributes["style"]),
                            display = FyreFontDisplay.parse(child.attributes["display"]),
                        )
                        fontFaces.add(descriptor)
                        fontFaceEntries.add(child.id to descriptor)
                    }
                }

                "style" -> {
                    val cssText = collectTextIteratively(child)
                    if (cssText.contains(":hover", ignoreCase = true)) {
                        hasInlineHoverStyles = true
                    }
                }

                "link" -> {
                    val relTokens = child.attributes["rel"]
                        ?.trim()
                        ?.lowercase()
                        ?.split(Regex("\\s+"))
                        ?.filter { it.isNotEmpty() }
                        ?.toSet()
                        ?: emptySet()
                    val href = child.attributes["href"]?.trim()
                    if (href.isNullOrEmpty()) continue

                    if ("manifest" in relTokens && manifestURL == null) {
                        manifestURL = resolveURL(href, baseURL)
                    }

                    if ("stylesheet" in relTokens && "alternate" !in relTokens) {
                        val rawType = child.attributes["type"]?.trim()
                        if (isAcceptedStylesheetType(rawType)) {
                            val resolved = resolveURL(href, baseURL)
                            if (resolved != null && resolved !in stylesheetURLs) {
                                stylesheetURLs.add(resolved)
                            }
                        }
                    }
                }
            }
        }

        return FyreExtractedHead(
            title = title,
            lifecycleTemplates = templates,
            fontFaces = fontFaces,
            stylesheetURLs = stylesheetURLs,
            manifestURL = manifestURL,
            fontFaceEntries = fontFaceEntries,
            hasInlineHoverStyles = hasInlineHoverStyles,
        )
    }

    internal fun isAcceptedStylesheetType(rawType: String?): Boolean {
        if (rawType.isNullOrBlank()) return true
        val mediaType = rawType.substringBefore(';').trim().lowercase()
        if (mediaType.isEmpty()) return true
        return mediaType in ACCEPTED_STYLESHEET_TYPES
    }

    private fun findHeadElement(root: FyreSubtreeNode): FyreSubtreeNode? {
        if (root.kind == FyreNodeKind.ELEMENT && root.tagName == "head") return root
        val vmlNode = when {
            root.kind == FyreNodeKind.ELEMENT && root.tagName == "vml" -> root
            root.kind == FyreNodeKind.DOCUMENT -> root.children.firstOrNull {
                it.kind == FyreNodeKind.ELEMENT && it.tagName == "vml"
            } ?: root

            else -> return null
        }
        return vmlNode.children.firstOrNull { it.kind == FyreNodeKind.ELEMENT && it.tagName == "head" }
    }

    private fun collectTextIteratively(root: FyreSubtreeNode): String {
        val sb = StringBuilder()
        val stack = ArrayDeque<FyreSubtreeNode>()
        stack.addLast(root)
        while (stack.isNotEmpty()) {
            val cur = stack.removeLast()
            if (cur.kind == FyreNodeKind.TEXT) {
                sb.append(cur.textValue)
            } else {
                for (i in cur.children.lastIndex downTo 0) {
                    stack.addLast(cur.children[i])
                }
            }
        }
        return sb.toString()
    }

    private fun resolveURL(href: String, baseURL: String?): String? {
        if (href.isBlank()) return null
        if (baseURL.isNullOrBlank()) return href
        return runCatching { URI(baseURL).resolve(href).toString() }.getOrDefault(href)
    }
}

/**
 * Full VML 2.0 §5.4 4-Tier Cascade Lifecycle Template Store:
 * 1. Tier 1 — Live Remote `<head>` (in-memory per origin)
 * 2. Tier 2 — Persisted Per-Origin Disk Cache (strictly bounded to 128 KB per origin)
 * 3. Tier 3 — App-Bundled VML
 * 4. Tier 4 — Built-in Material 3 Client Fallback (signaled when [resolve] returns `null`)
 */
class FyreLifecycleTemplateStore(
    private val cacheDirectory: File? = null,
    private val maxBytesPerOrigin: Int = DEFAULT_MAX_BYTES_PER_ORIGIN,
    val maxCachedOrigins: Int = DEFAULT_MAX_CACHED_ORIGINS,
) {
    private val lock = Any()
    private val liveByOrigin = LinkedHashMap<String, MutableMap<FyreLifecycleTemplateKind, FyreLifecycleTemplate>>(
        maxCachedOrigins.coerceAtLeast(4),
        0.75f,
        true,
    )
    private val diskCacheLoaded = LinkedHashMap<String, MutableMap<FyreLifecycleTemplateKind, FyreLifecycleTemplate>>(
        maxCachedOrigins.coerceAtLeast(4),
        0.75f,
        true,
    )
    private val bundledTemplates = HashMap<FyreLifecycleTemplateKind, FyreLifecycleTemplate>()

    /** Extracts a canonical normalized origin (`scheme://host[:port]`) for cache scoping. */
    fun originKey(url: String?): String? {
        val trimmed = url?.trim() ?: return null
        if (trimmed.isEmpty()) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        val host = uri.host?.lowercase() ?: return null
        val port = uri.port
        val defaultPort = (scheme == "http" && port == 80) || (scheme == "https" && port == 443)
        return if (port > 0 && !defaultPort) "$scheme://$host:$port" else "$scheme://$host"
    }

    /**
     * Ingests live remote `<head>` lifecycle templates for [originURL] (Tier 1) and merges them
     * into the bounded per-origin disk cache (Tier 2).
     *
     * Per VML 2.0 §5.4: pages whose `<head>` omits lifecycle templates NEVER wipe previously
     * cached templates for that origin.
     */
    fun ingestHead(extracted: FyreExtractedHead, originURL: String?) {
        if (extracted.lifecycleTemplates.isEmpty()) return
        val origin = originKey(originURL) ?: DEFAULT_LOCAL_ORIGIN

        synchronized(lock) {
            val liveMap = liveByOrigin.getOrPut(origin) { LinkedHashMap() }
            for ((kind, template) in extracted.lifecycleTemplates) {
                liveMap[kind] = template.copy(tier = FyreLifecycleTemplateTier.LIVE_REMOTE)
            }
            enforceLiveOriginMemoryCapLocked()

            if (cacheDirectory != null) {
                val diskMap = loadDiskTemplatesLocked(origin)
                for ((kind, template) in extracted.lifecycleTemplates) {
                    diskMap[kind] = template.copy(tier = FyreLifecycleTemplateTier.DISK_CACHE)
                }
                persistDiskTemplatesLocked(origin, diskMap)
            }
        }
    }

    /**
     * Ingests live remote `<head>` lifecycle templates into Tier 1 memory synchronously and
     * offloads Tier 2 disk persistence onto [ioDispatcher] so Main/Composition never blocks on disk I/O.
     */
    fun ingestHeadAsync(
        extracted: FyreExtractedHead,
        originURL: String?,
        scope: CoroutineScope,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ) {
        if (extracted.lifecycleTemplates.isEmpty()) return
        val origin = originKey(originURL) ?: DEFAULT_LOCAL_ORIGIN
        val snapshot = LinkedHashMap(extracted.lifecycleTemplates)

        synchronized(lock) {
            val liveMap = liveByOrigin.getOrPut(origin) { LinkedHashMap() }
            for ((kind, template) in snapshot) {
                liveMap[kind] = template.copy(tier = FyreLifecycleTemplateTier.LIVE_REMOTE)
            }
            enforceLiveOriginMemoryCapLocked()
        }

        if (cacheDirectory == null) return
        if (ioDispatcher === Dispatchers.Unconfined) {
            synchronized(lock) {
                val diskMap = loadDiskTemplatesLocked(origin)
                for ((kind, template) in snapshot) {
                    diskMap[kind] = template.copy(tier = FyreLifecycleTemplateTier.DISK_CACHE)
                }
                persistDiskTemplatesLocked(origin, diskMap)
            }
            return
        }

        scope.launch(ioDispatcher) {
            synchronized(lock) {
                val diskMap = loadDiskTemplatesLocked(origin)
                for ((kind, template) in snapshot) {
                    diskMap[kind] = template.copy(tier = FyreLifecycleTemplateTier.DISK_CACHE)
                }
                persistDiskTemplatesLocked(origin, diskMap)
            }
        }
    }

    /**
     * Ingests lifecycle templates extracted directly by the engine envelope parser
     * (e.g., `crane-mock v0.3.0` `<head>` envelope extraction) into Tier 1 & Tier 2.
     */
    fun ingestEnvelopeTemplatesAsync(
        templates: List<dev.fyre.bridge.FyreEnvelopeLifecycleTemplate>,
        originURL: String?,
        scope: CoroutineScope,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ) {
        if (templates.isEmpty()) return
        val map = LinkedHashMap<FyreLifecycleTemplateKind, FyreLifecycleTemplate>(templates.size)
        for (tmpl in templates) {
            map[tmpl.kind] = FyreLifecycleTemplate(
                kind = tmpl.kind,
                presentation = tmpl.presentation,
                subtree = tmpl.root,
                tier = FyreLifecycleTemplateTier.LIVE_REMOTE,
            )
        }
        ingestHeadAsync(
            extracted = FyreExtractedHead(lifecycleTemplates = map),
            originURL = originURL,
            scope = scope,
            ioDispatcher = ioDispatcher,
        )
    }

    /** Registers Tier 3 app-bundled lifecycle templates parsed from a VML document string. */
    fun registerBundledVML(vml: String): Boolean {
        val parsed = runCatching { LocalVMLParser.parse(vml) }.getOrNull() ?: return false
        val extracted = FyreHeadExtractor.extractHead(parsed.root)
        if (extracted.lifecycleTemplates.isEmpty()) return false
        synchronized(lock) {
            for ((kind, template) in extracted.lifecycleTemplates) {
                bundledTemplates[kind] = template.copy(tier = FyreLifecycleTemplateTier.APP_BUNDLED)
            }
        }
        return true
    }

    /** Registers a single Tier 3 app-bundled lifecycle template programmatically. */
    fun registerBundledTemplate(
        kind: FyreLifecycleTemplateKind,
        subtree: FyreSubtreeNode,
        presentation: FyreLifecyclePresentation = FyreLifecyclePresentation.AUTOMATIC,
    ) {
        synchronized(lock) {
            bundledTemplates[kind] = FyreLifecycleTemplate(
                kind = kind,
                presentation = presentation,
                subtree = subtree,
                tier = FyreLifecycleTemplateTier.APP_BUNDLED,
            )
        }
    }

    /**
     * Resolves a lifecycle template for `(kind, originURL)` following the strict 4-Tier Cascade:
     * Tier 1 (Live Remote) -> Tier 2 (Per-Origin Disk Cache) -> Tier 3 (App-Bundled) -> `null` (Tier 4 Built-in).
     */
    fun resolve(kind: FyreLifecycleTemplateKind, originURL: String?): FyreLifecycleTemplate? {
        val origin = originKey(originURL) ?: DEFAULT_LOCAL_ORIGIN
        synchronized(lock) {
            liveByOrigin[origin]?.get(kind)?.let { return it }

            if (cacheDirectory != null) {
                val diskMap = loadDiskTemplatesLocked(origin)
                diskMap[kind]?.let { return it }
            }

            return bundledTemplates[kind]
        }
    }

    /**
     * Non-blocking in-memory lookup suitable for Compose Composition (zero disk I/O):
     * checks Tier 1 live templates, already-warmed Tier 2 memory entries, and Tier 3 bundled templates.
     */
    fun resolveInMemory(kind: FyreLifecycleTemplateKind, originURL: String?): FyreLifecycleTemplate? {
        val origin = originKey(originURL) ?: DEFAULT_LOCAL_ORIGIN
        synchronized(lock) {
            liveByOrigin[origin]?.get(kind)?.let { return it }
            diskCacheLoaded[origin]?.get(kind)?.let { return it }
            return bundledTemplates[kind]
        }
    }

    /**
     * Suspends onto [ioDispatcher] only if Tier 2 disk cache for [originURL] has not yet been
     * warmed into memory, resolving the full 4-tier cascade without blocking the Main thread.
     */
    suspend fun resolveAsync(
        kind: FyreLifecycleTemplateKind,
        originURL: String?,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ): FyreLifecycleTemplate? {
        val origin = originKey(originURL) ?: DEFAULT_LOCAL_ORIGIN
        val needsDiskRead = synchronized(lock) {
            liveByOrigin[origin]?.get(kind)?.let { return it }
            if (cacheDirectory == null) {
                return bundledTemplates[kind]
            }
            if (diskCacheLoaded.containsKey(origin)) {
                return diskCacheLoaded[origin]?.get(kind) ?: bundledTemplates[kind]
            }
            true
        }
        if (!needsDiskRead) return null
        return withContext(ioDispatcher) {
            resolve(kind, originURL)
        }
    }

    /** Clears Tier 1 live remote templates for [originURL] (useful on logout or cold-start testing). */
    fun clearLiveTemplates(originURL: String? = null) {
        synchronized(lock) {
            if (originURL == null) {
                liveByOrigin.clear()
            } else {
                val origin = originKey(originURL) ?: DEFAULT_LOCAL_ORIGIN
                liveByOrigin.remove(origin)
            }
        }
    }

    /** Clears all disk-cached templates (Tier 2). */
    fun clearDiskCache() {
        synchronized(lock) {
            diskCacheLoaded.clear()
            cacheDirectory?.listFiles()?.forEach { file ->
                try {
                    file.delete()
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun loadDiskTemplatesLocked(origin: String): MutableMap<FyreLifecycleTemplateKind, FyreLifecycleTemplate> {
        diskCacheLoaded[origin]?.let { return it }
        val loaded = LinkedHashMap<FyreLifecycleTemplateKind, FyreLifecycleTemplate>()
        diskCacheLoaded[origin] = loaded

        val jsonFile = diskCacheJsonFile(origin)
        if (jsonFile != null && jsonFile.isFile) {
            val fileLen = jsonFile.length()
            if (fileLen <= 0L || fileLen > maxBytesPerOrigin) {
                FyreDiagnostics.emit(
                    severity = FyreDiagnosticSeverity.WARNING,
                    category = FyreDiagnosticCategory.LIFECYCLE,
                    code = FyreDiagnosticCode.LIFECYCLE_WARNING,
                    message = "Discarding oversized/empty lifecycle disk cache for '$origin' ($fileLen bytes).",
                )
                try {
                    jsonFile.delete()
                } catch (_: Throwable) {
                }
            } else {
                val rawJson = runCatching { jsonFile.readText(Charsets.UTF_8) }.getOrNull()
                val parsedEnvelope = rawJson?.let(::parseJsonEnvelope)
                if (parsedEnvelope != null) {
                    try {
                        jsonFile.setLastModified(System.currentTimeMillis())
                    } catch (_: Throwable) {
                    }
                    loaded.putAll(parsedEnvelope)
                    enforceOriginMemoryCapLocked()
                    return loaded
                }
                FyreDiagnostics.emit(
                    severity = FyreDiagnosticSeverity.WARNING,
                    category = FyreDiagnosticCategory.LIFECYCLE,
                    code = FyreDiagnosticCode.LIFECYCLE_WARNING,
                    message = "Discarding corrupt or incompatible lifecycle disk cache for '$origin'.",
                )
                try {
                    jsonFile.delete()
                } catch (_: Throwable) {
                }
            }
        }

        // Legacy `.vml` fallback for pre-envelope caches
        val legacyFile = diskCacheLegacyFile(origin) ?: return loaded
        if (!legacyFile.isFile || legacyFile.length() <= 0L || legacyFile.length() > maxBytesPerOrigin) {
            return loaded
        }
        val raw = runCatching { legacyFile.readText(Charsets.UTF_8) }.getOrNull() ?: return loaded
        val parsed = runCatching { LocalVMLParser.parse(raw) }.getOrNull() ?: return loaded
        val extracted = FyreHeadExtractor.extractHead(parsed.root)
        for ((kind, template) in extracted.lifecycleTemplates) {
            loaded[kind] = template.copy(tier = FyreLifecycleTemplateTier.DISK_CACHE)
        }
        enforceOriginMemoryCapLocked()
        return loaded
    }

    private fun persistDiskTemplatesLocked(
        origin: String,
        templates: Map<FyreLifecycleTemplateKind, FyreLifecycleTemplate>,
    ) {
        val dir = cacheDirectory ?: return
        val file = diskCacheJsonFile(origin) ?: return
        val json = serializeJsonEnvelope(origin, templates)
        val bytes = json.toByteArray(Charsets.UTF_8)
        if (bytes.size > maxBytesPerOrigin) {
            FyreDiagnostics.emit(
                severity = FyreDiagnosticSeverity.WARNING,
                category = FyreDiagnosticCategory.LIFECYCLE,
                code = FyreDiagnosticCode.LIFECYCLE_WARNING,
                message = "Lifecycle template cache for '$origin' exceeded ${maxBytesPerOrigin}B cap (${bytes.size}B); skipping disk write.",
            )
            return
        }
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
            enforceOriginMemoryCapLocked()
            pruneDiskOriginsLocked(dir)
        } catch (_: Throwable) {
        }
    }

    private fun enforceLiveOriginMemoryCapLocked() {
        val cap = maxCachedOrigins.coerceAtLeast(1)
        while (liveByOrigin.size > cap) {
            val eldest = liveByOrigin.keys.firstOrNull() ?: break
            liveByOrigin.remove(eldest)
        }
    }

    private fun enforceOriginMemoryCapLocked() {
        val cap = maxCachedOrigins.coerceAtLeast(1)
        while (diskCacheLoaded.size > cap) {
            val eldest = diskCacheLoaded.keys.firstOrNull() ?: break
            diskCacheLoaded.remove(eldest)
        }
    }

    private fun pruneDiskOriginsLocked(dir: File) {
        val cap = maxCachedOrigins.coerceAtLeast(1)
        val files = dir.listFiles()?.filter {
            it.isFile && it.name.startsWith("lifecycle-") && (it.name.endsWith(".json") || it.name.endsWith(".vml"))
        } ?: return
        if (files.size <= cap) return
        val sorted = files.sortedBy { it.lastModified() }
        val excess = sorted.size - cap
        for (i in 0 until excess) {
            try {
                sorted[i].delete()
            } catch (_: Throwable) {
            }
        }
    }

    private fun serializeJsonEnvelope(
        origin: String,
        templates: Map<FyreLifecycleTemplateKind, FyreLifecycleTemplate>,
    ): String {
        val templatesObj = JSONObject()
        for (kind in FyreLifecycleTemplateKind.entries) {
            val tmpl = templates[kind] ?: continue
            val attrs = LinkedHashMap(tmpl.subtree.attributes)
            attrs["template"] = kind.wireValue
            attrs["presentation"] = tmpl.presentation.wireValue
            val tagged = tmpl.subtree.copy(attributes = attrs)
            val vmlDoc = "<vml><head>${LocalVMLSerializer.serialize(tagged)}</head></vml>"
            templatesObj.put(
                kind.wireValue,
                JSONObject().apply {
                    put("presentation", tmpl.presentation.wireValue)
                    put("vml", vmlDoc)
                },
            )
        }
        return JSONObject().apply {
            put("schemaVersion", DISK_CACHE_SCHEMA_VERSION)
            put("origin", origin)
            put("updatedAtMs", System.currentTimeMillis())
            put("templates", templatesObj)
        }.toString()
    }

    private fun parseJsonEnvelope(rawJson: String): Map<FyreLifecycleTemplateKind, FyreLifecycleTemplate>? {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val version = obj.optInt("schemaVersion", -1)
        if (version != DISK_CACHE_SCHEMA_VERSION) return null
        val templatesObj = obj.optJSONObject("templates") ?: return null
        val result = LinkedHashMap<FyreLifecycleTemplateKind, FyreLifecycleTemplate>()
        for (kind in FyreLifecycleTemplateKind.entries) {
            val entry = templatesObj.optJSONObject(kind.wireValue) ?: continue
            val vml = entry.optString("vml", "").takeIf { it.isNotEmpty() } ?: continue
            val presentation = FyreLifecyclePresentation.fromWireValue(entry.optString("presentation", "automatic"))
            val parsed = runCatching { LocalVMLParser.parse(vml) }.getOrNull() ?: continue
            val extracted = FyreHeadExtractor.extractHead(parsed.root)
            val tmpl = extracted.lifecycleTemplates[kind] ?: continue
            result[kind] = tmpl.copy(
                presentation = presentation,
                tier = FyreLifecycleTemplateTier.DISK_CACHE,
            )
        }
        return result
    }

    private fun diskCacheJsonFile(origin: String): File? {
        val dir = cacheDirectory ?: return null
        val digest = MessageDigest.getInstance("SHA-256").digest(origin.toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { String.format("%02x", it) }
        return File(dir, "lifecycle-$hex.json")
    }

    private fun diskCacheLegacyFile(origin: String): File? {
        val dir = cacheDirectory ?: return null
        val digest = MessageDigest.getInstance("SHA-256").digest(origin.toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { String.format("%02x", it) }
        return File(dir, "lifecycle-$hex.vml")
    }

    companion object {
        const val DISK_CACHE_SCHEMA_VERSION: Int = 1
        const val DEFAULT_MAX_BYTES_PER_ORIGIN: Int = 128 * 1024
        const val DEFAULT_MAX_CACHED_ORIGINS: Int = 32
        private const val DEFAULT_LOCAL_ORIGIN = "fyre://local"

        fun forContext(context: Context): FyreLifecycleTemplateStore = FyreLifecycleTemplateStore(
            cacheDirectory = File(context.cacheDir, "fyre-lifecycle-templates"),
        )
    }
}
