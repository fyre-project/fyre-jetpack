package dev.fyre.bridge

import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

// MARK: - Memoized @supports Capability Cache (§9.3)

/**
 * Thread-safe, lock-disciplined memoization cache for VSS `@supports (...)` queries (§9.3).
 *
 * Never holds its internal lock while invoking [FyreDialectCapabilities.supportsModifierSignature].
 */
class VSSSupportsCache {
    private val lock = ReentrantLock()
    private val storage = HashMap<String, Boolean>()

    /** Clears all memoized `@supports` probe results. */
    fun clear() {
        lock.withLock { storage.clear() }
    }

    /**
     * Wraps [capabilities]'s signature probe in a lock-disciplined memoizing JNI callback
     * passed to [NativeCraneMock.nativeVssResolve].
     */
    internal fun wrapProbe(capabilities: FyreDialectCapabilities?): NativeSupportsProbeCallback? {
        val probe = capabilities?.supportsModifierSignature ?: return null
        return NativeSupportsProbeCallback { normalizedQuery ->
            val key = "sig:$normalizedQuery"
            val cached = lock.withLock { storage[key] }
            if (cached != null) {
                cached
            } else {
                val supported = probe(normalizedQuery)
                lock.withLock { storage[key] = supported }
                supported
            }
        }
    }

    /**
     * Evaluates a parsed [VSSSupportsCondition] against [capabilities], memoizing every
     * element, bare modifier, and signature-level probe result by normalized query string.
     */
    fun evaluate(
        condition: VSSSupportsCondition,
        capabilities: FyreDialectCapabilities?,
    ): Boolean = when (condition) {
        VSSSupportsCondition.Invalid -> false

        is VSSSupportsCondition.Not -> {
            if (condition.condition == VSSSupportsCondition.Invalid) {
                false
            } else {
                !evaluate(condition.condition, capabilities)
            }
        }

        is VSSSupportsCondition.And -> {
            condition.conditions.isNotEmpty() && condition.conditions.all { evaluate(it, capabilities) }
        }

        is VSSSupportsCondition.Or -> {
            condition.conditions.isNotEmpty() && condition.conditions.any { evaluate(it, capabilities) }
        }

        is VSSSupportsCondition.Element -> {
            if (capabilities == null) {
                false
            } else {
                val key = "element:${condition.tagName}"
                val cached = lock.withLock { storage[key] }
                if (cached != null) {
                    cached
                } else {
                    val supported = condition.tagName in capabilities.supportedElements
                    lock.withLock { storage[key] = supported }
                    supported
                }
            }
        }

        is VSSSupportsCondition.Modifier -> {
            if (capabilities == null) {
                false
            } else if (condition.arguments == null) {
                val key = "mod:${condition.normalizedQuery}"
                val cached = lock.withLock { storage[key] }
                if (cached != null) {
                    cached
                } else {
                    val supported = condition.name in capabilities.supportedModifiers
                    lock.withLock { storage[key] = supported }
                    supported
                }
            } else {
                val key = "sig:${condition.normalizedQuery}"
                val cached = lock.withLock { storage[key] }
                if (cached != null) {
                    cached
                } else {
                    val probe = capabilities.supportsModifierSignature
                    val supported = if (probe != null) {
                        probe(condition.normalizedQuery)
                    } else {
                        condition.name in capabilities.supportedModifiers
                    }
                    lock.withLock { storage[key] = supported }
                    supported
                }
            }
        }
    }
}

// MARK: - Media Query Evaluator (§9.2, Delegated to Zig `crane-mock`)

/**
 * Evaluates CSS Media Queries Level 4/5 and VSS native platform features against
 * [FyreClientProfile] and optional [FyreViewportMetrics] via Zig `crane-mock`.
 */
object VSSMediaEvaluator {
    private val PROBE_ROOT = FyreSubtreeNode(
        id = 1L,
        kind = FyreNodeKind.DOCUMENT,
        children = listOf(
            FyreSubtreeNode(id = 2L, kind = FyreNodeKind.ELEMENT, tagName = "Box"),
        ),
    )

    fun evaluate(
        queryList: VSSMediaQueryList,
        profile: FyreClientProfile,
        viewport: FyreViewportMetrics? = null,
    ): Boolean {
        val raw = queryList.rawSource.trim()
        if (raw.isEmpty()) return false
        val sheet = VSSStylesheetSource(
            vss = "@media $raw { Box { __mq_hit__(); } }",
            contentType = "text/vss",
        )
        val reqBytes = CraneWireCodec.encodeVssResolveRequest(
            root = PROBE_ROOT,
            stylesheets = listOf(sheet),
            registry = emptyMap(),
            profile = profile,
            viewport = viewport,
            capabilities = FyreDialectCapabilities(dialect = FyreClientProfile.DIALECT),
        )
        val outBytes = NativeCraneMock.nativeVssResolve(reqBytes, null) ?: return false
        val result = CraneWireCodec.decodeVssResolveResult(outBytes)
        val indices = result.nodeStyleIndices[2L] ?: return false
        return indices.isNotEmpty()
    }
}

// MARK: - Compiled Stylesheet Representation

/** Source input passed to [LocalVSSEngine.compile]. */
data class VSSStylesheetSource(
    val vss: String,
    val url: String? = null,
    val contentType: String? = null,
)

/** Result returned by an `@import` loader callback during compilation. */
sealed class VSSImportLoadResult {
    data class Loaded(val vss: String, val contentType: String? = null) : VSSImportLoadResult()
    data class Failed(val message: String) : VSSImportLoadResult()
    data object NotFound : VSSImportLoadResult()
}

data class VSSCompiledRule(
    val ruleID: Int,
    val selectors: List<VSSComplexSelector>,
    val customProperties: List<VSSCustomPropertyDeclaration>,
    val statements: List<VSSRuleStatement>,
    val layerRank: Int,
    val sourceOrder: Int,
    val mediaGuards: List<VSSMediaQueryList>,
    val supportsGuards: List<VSSSupportsCondition>,
)

data class VSSGuardedFontFace(
    val payload: FyreFontFacePayload,
    val mediaGuards: List<VSSMediaQueryList>,
    val supportsGuards: List<VSSSupportsCondition>,
)

/**
 * Immutable stylesheet bundle ready for repeated iterative evaluations via Zig `crane-mock`.
 */
data class VSSCompiledStylesheetSet(
    val rules: List<VSSCompiledRule>,
    val fontFaces: List<VSSGuardedFontFace>,
    val diagnostics: List<VSSDiagnostic>,
    val activeDialect: String = "jetpack",
    internal val sources: List<VSSStylesheetSource> = emptyList(),
    internal val importRegistry: Map<String, VSSStylesheetSource> = emptyMap(),
) {
    companion object {
        val EMPTY = VSSCompiledStylesheetSet(
            rules = emptyList(),
            fontFaces = emptyList(),
            diagnostics = emptyList(),
            activeDialect = "jetpack",
        )
    }
}

// MARK: - Resolution & Interned Diff Outputs

/** Resolved VSS modifier statement list for a single DOM node. */
data class VSSResolvedNodeStyle(
    val nodeID: FyreNodeID,
    val statements: List<String>?,
)

/** Complete result of a VSS cascade pass over a document tree. */
data class VSSResolutionResult(
    val resolvedStyles: List<VSSResolvedNodeStyle>,
    val activeFontFaces: List<FyreFontFacePayload>,
    val diagnostics: List<VSSDiagnostic>,
) {
    val statementsByNodeID: Map<FyreNodeID, List<String>?>
        get() {
            val map = LinkedHashMap<FyreNodeID, List<String>?>(resolvedStyles.size)
            for (entry in resolvedStyles) {
                map[entry.nodeID] = entry.statements
            }
            return map
        }
}

/** Minimal interned diff payload ready for an atomic [RenderCommit] (§12.1). */
data class VSSInternedStyleDiff(
    val styleTable: List<String>,
    val ops: List<RenderOp>,
) {
    val isEmpty: Boolean get() = ops.isEmpty()
}

// MARK: - Framework-Agnostic VSS 1.0 Core Engine (JNI-Backed by Zig `crane-mock`)

/**
 * Iterative, framework-agnostic VSS 1.0 Core compiler, selector matcher, cascade engine,
 * `var()`/`attr()` resolver, and interned diff builder delegating resolution to Zig `crane-mock`.
 */
object LocalVSSEngine {
    private val EMPTY_DOC = FyreSubtreeNode(id = 1L, kind = FyreNodeKind.DOCUMENT)

    /**
     * Checks whether a stylesheet `Content-Type` or `<link type>` / `<style type>` matches
     * the active dialect (`text/<dialect>+vss` / `application/<dialect>+vss`) or generic
     * `text/vss` (§3.1, §3.2; `text/css` is rejected in `vss-spec v1.1.0` / `crane-mock v0.3.0`).
     */
    fun isContentTypeCompatible(
        rawContentType: String?,
        activeDialect: String = "jetpack",
    ): Boolean {
        if (rawContentType == null) return true
        val mediaType = rawContentType.substringBefore(';').trim().lowercase()
        if (mediaType.isEmpty() || mediaType == "text/vss") {
            return true
        }
        val dialect = activeDialect.trim().lowercase()
        return mediaType == "text/$dialect+vss" || mediaType == "application/$dialect+vss"
    }

    /**
     * Compiles one or more ordered stylesheets (collecting reachable `@import` targets, filtering
     * incompatible `+vss` dialects, and validating `@import` / `@layer` diagnostics via Zig `crane-mock`).
     */
    fun compile(
        sources: List<VSSStylesheetSource>,
        activeDialect: String = "jetpack",
        importLoader: ((String) -> VSSImportLoadResult)? = null,
    ): VSSCompiledStylesheetSet {
        val dialect = activeDialect.trim().lowercase().ifEmpty { FyreClientProfile.DIALECT }
        val acceptedSources = ArrayList<VSSStylesheetSource>(sources.size)
        val diagnostics = mutableListOf<VSSDiagnostic>()
        val registry = LinkedHashMap<String, VSSStylesheetSource>()

        val importQueue = ArrayDeque<Pair<String, String?>>()
        val fetchedUrls = HashSet<String>()

        for (source in sources) {
            if (!isContentTypeCompatible(source.contentType, activeDialect = dialect)) {
                diagnostics.add(
                    VSSDiagnostic(
                        severity = VSSDiagnostic.Severity.INFO,
                        message = "Skipped VSS stylesheet with foreign dialect Content-Type '${source.contentType ?: ""}' (active dialect: '$dialect').",
                    ),
                )
                continue
            }
            acceptedSources.add(source)
            source.url?.let { fetchedUrls.add(it) }
            if (importLoader != null) {
                for (resolved in LocalVSSParser.extractImportURLs(source.vss, source.url)) {
                    importQueue.addLast(resolved to source.url)
                }
            }
        }

        // Pre-fetch reachable @import stylesheets into the registry for Zig's @import engine.
        if (importLoader != null) {
            while (importQueue.isNotEmpty()) {
                val (url, _) = importQueue.removeFirst()
                if (!fetchedUrls.add(url)) continue
                when (val loaded = importLoader(url)) {
                    is VSSImportLoadResult.Loaded -> {
                        val sheet = VSSStylesheetSource(
                            vss = loaded.vss,
                            url = url,
                            contentType = loaded.contentType,
                        )
                        registry[url] = sheet
                        for (childUrl in LocalVSSParser.extractImportURLs(loaded.vss, url)) {
                            if (childUrl !in fetchedUrls) {
                                importQueue.addLast(childUrl to url)
                            }
                        }
                    }

                    is VSSImportLoadResult.Failed -> {
                        diagnostics.add(
                            VSSDiagnostic(
                                severity = VSSDiagnostic.Severity.WARNING,
                                message = "Failed to load @import '$url': ${loaded.message}",
                            ),
                        )
                    }

                    VSSImportLoadResult.NotFound -> Unit
                }
            }
        }

        // Probe Zig's compiler to surface parse, @import ordering, depth-8 cap, and cycle diagnostics.
        if (acceptedSources.isNotEmpty()) {
            val probeReq = CraneWireCodec.encodeVssResolveRequest(
                root = EMPTY_DOC,
                stylesheets = acceptedSources,
                registry = registry,
                profile = FyreClientProfile(),
                viewport = null,
                capabilities = FyreDialectCapabilities(dialect = dialect),
            )
            val probeBytes = NativeCraneMock.nativeVssResolve(probeReq, null)
            if (probeBytes != null) {
                val probeRes = CraneWireCodec.decodeVssResolveResult(probeBytes)
                diagnostics.addAll(probeRes.diagnostics)
            }
        }

        return VSSCompiledStylesheetSet(
            rules = emptyList(),
            fontFaces = emptyList(),
            diagnostics = diagnostics,
            activeDialect = dialect,
            sources = acceptedSources,
            importRegistry = registry,
        )
    }

    /**
     * Resolves all active VSS rules, custom properties, `var()`/`attr()` substitutions, `reset;`,
     * and inline styles for [root] via Zig `crane-mock` (`nativeVssResolve`).
     */
    fun resolve(
        root: FyreSubtreeNode,
        compiled: VSSCompiledStylesheetSet,
        profile: FyreClientProfile,
        viewport: FyreViewportMetrics? = null,
        capabilities: FyreDialectCapabilities? = null,
        supportsCache: VSSSupportsCache = VSSSupportsCache(),
    ): VSSResolutionResult {
        val effectiveCaps = capabilities ?: FyreDialectCapabilities(dialect = compiled.activeDialect)
        val reqWire = CraneWireCodec.encodeVssResolveRequest(
            root = root,
            stylesheets = compiled.sources,
            registry = compiled.importRegistry,
            profile = profile,
            viewport = viewport,
            capabilities = effectiveCaps,
        )
        val outWire = NativeCraneMock.nativeVssResolve(reqWire, supportsCache.wrapProbe(capabilities))
            ?: return VSSResolutionResult(emptyList(), emptyList(), emptyList())

        val nativeRes = CraneWireCodec.decodeVssResolveResult(outWire)
        val table = nativeRes.styleTable

        // Walk root iteratively in pre-order so every node (including inert/metadata nodes with null)
        // is represented in resolvedStyles.
        val resolvedStyles = ArrayList<VSSResolvedNodeStyle>()
        val seen = HashSet<FyreNodeID>()
        val stack = ArrayDeque<FyreSubtreeNode>()
        stack.addLast(root)
        while (stack.isNotEmpty()) {
            val node = stack.removeLast()
            if (!seen.add(node.id)) continue
            val indices = nativeRes.nodeStyleIndices[node.id]
            val stmts = if (indices == null) {
                null
            } else if (indices.isEmpty()) {
                emptyList()
            } else {
                val list = ArrayList<String>(indices.size)
                for (idx in indices) {
                    if (idx in table.indices) list.add(table[idx])
                }
                list
            }
            resolvedStyles.add(VSSResolvedNodeStyle(nodeID = node.id, statements = stmts))
            for (i in node.children.lastIndex downTo 0) {
                stack.addLast(node.children[i])
            }
        }

        return VSSResolutionResult(
            resolvedStyles = resolvedStyles,
            activeFontFaces = nativeRes.fontFaces,
            diagnostics = nativeRes.diagnostics,
        )
    }

    /** Iteratively rebuilds [root] with `resolvedStyleStatements` attached to each node (zero recursion). */
    fun attachResolvedStyles(
        root: FyreSubtreeNode,
        resolvedByNodeID: Map<FyreNodeID, List<String>?>,
    ): FyreSubtreeNode {
        val stack = ArrayDeque<Pair<FyreSubtreeNode, Boolean>>()
        val results = ArrayList<FyreSubtreeNode>()
        stack.addLast(root to false)

        while (stack.isNotEmpty()) {
            val (node, expanded) = stack.removeLast()
            if (!expanded) {
                stack.addLast(node to true)
                for (i in node.children.lastIndex downTo 0) {
                    stack.addLast(node.children[i] to false)
                }
            } else {
                val count = node.children.size
                val rebuiltChildren = if (count == 0) {
                    emptyList()
                } else {
                    val start = results.size - count
                    val list = ArrayList<FyreSubtreeNode>(count)
                    for (i in start until results.size) {
                        list.add(results[i])
                    }
                    repeat(count) { results.removeAt(results.lastIndex) }
                    list
                }
                results.add(
                    FyreSubtreeNode(
                        id = node.id,
                        kind = node.kind,
                        tagName = node.tagName,
                        textValue = node.textValue,
                        attributes = node.attributes,
                        controlState = node.controlState,
                        interactionStates = node.interactionStates,
                        resolvedStyleStatements = resolvedByNodeID[node.id],
                        children = rebuiltChildren,
                    ),
                )
            }
        }

        return results.lastOrNull() ?: root
    }

    /**
     * Builds a minimal interned `(styleTable, ops)` diff comparing previous vs. current
     * per-node `resolvedStyleStatements`, emitting [RenderOp.SetInternedStyles] ONLY for changed nodes (§12.1).
     */
    fun buildInternedStyleDiff(
        previous: Map<FyreNodeID, List<String>?>,
        current: List<VSSResolvedNodeStyle>,
    ): VSSInternedStyleDiff {
        val styleTable = mutableListOf<String>()
        val indexByStatement = HashMap<String, Int>()
        val ops = mutableListOf<RenderOp>()

        for (entry in current) {
            val prev = previous[entry.nodeID]
            if (prev == entry.statements) continue
            val statements = entry.statements
            if (statements != null) {
                val indices = ArrayList<Int>(statements.size)
                for (stmt in statements) {
                    val existingIdx = indexByStatement[stmt]
                    if (existingIdx != null) {
                        indices.add(existingIdx)
                    } else {
                        val newIdx = styleTable.size
                        styleTable.add(stmt)
                        indexByStatement[stmt] = newIdx
                        indices.add(newIdx)
                    }
                }
                ops.add(RenderOp.SetInternedStyles(nodeID = entry.nodeID, indices = indices))
            } else {
                ops.add(RenderOp.SetResolvedStyles(nodeID = entry.nodeID, statements = null))
            }
        }

        return VSSInternedStyleDiff(styleTable = styleTable, ops = ops)
    }
}
