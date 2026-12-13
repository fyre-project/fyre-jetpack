package dev.fyre.bridge

import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.abs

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
                    // Invoke signature oracle completely outside any lock.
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

// MARK: - Media Query Evaluator (§9.2)

/**
 * Evaluates CSS Media Queries Level 4/5 and VSS native platform features against
 * [FyreClientProfile] and optional [FyreViewportMetrics].
 */
object VSSMediaEvaluator {
    private val STRICT_DECIMAL_REGEX = Regex("""^[+-]?(?:\d+(?:\.\d+)?|\.\d+)(?:[eE][+-]?\d+)?$""")

    private enum class KleeneBool {
        YES,
        NO,
        UNKNOWN;

        val negated: KleeneBool
            get() = when (this) {
                YES -> NO
                NO -> YES
                UNKNOWN -> UNKNOWN
            }
    }

    fun evaluate(
        queryList: VSSMediaQueryList,
        profile: FyreClientProfile,
        viewport: FyreViewportMetrics? = null,
    ): Boolean = queryList.queries.any { evaluateSingle(it, profile, viewport) }

    private fun evaluateSingle(
        query: VSSMediaQuery,
        profile: FyreClientProfile,
        viewport: FyreViewportMetrics?,
    ): Boolean {
        if (query.isInvalid) return false

        var result = KleeneBool.YES

        val mediaType = query.mediaType
        if (mediaType != null) {
            result = when (mediaType) {
                VSSMediaType.All, VSSMediaType.Screen -> KleeneBool.YES
                VSSMediaType.Print, VSSMediaType.Speech, is VSSMediaType.Other -> KleeneBool.NO
            }
        }

        val condition = query.condition
        if (condition != null) {
            result = kleeneAnd(result, evaluateCondition(condition, profile, viewport))
        }

        if (query.negated) {
            result = result.negated
        }

        return result == KleeneBool.YES
    }

    private fun evaluateCondition(
        condition: VSSMediaCondition,
        profile: FyreClientProfile,
        viewport: FyreViewportMetrics?,
    ): KleeneBool = when (condition) {
        VSSMediaCondition.Invalid -> KleeneBool.UNKNOWN
        is VSSMediaCondition.Not -> evaluateCondition(condition.condition, profile, viewport).negated
        is VSSMediaCondition.And -> {
            var acc = KleeneBool.YES
            for (item in condition.conditions) {
                acc = kleeneAnd(acc, evaluateCondition(item, profile, viewport))
                if (acc == KleeneBool.NO) break
            }
            acc
        }

        is VSSMediaCondition.Or -> {
            var acc = KleeneBool.NO
            for (item in condition.conditions) {
                acc = kleeneOr(acc, evaluateCondition(item, profile, viewport))
                if (acc == KleeneBool.YES) break
            }
            acc
        }

        is VSSMediaCondition.Feature -> evaluateFeature(condition.feature, profile, viewport)
    }

    private fun kleeneAnd(lhs: KleeneBool, rhs: KleeneBool): KleeneBool = when {
        lhs == KleeneBool.NO || rhs == KleeneBool.NO -> KleeneBool.NO
        lhs == KleeneBool.YES && rhs == KleeneBool.YES -> KleeneBool.YES
        else -> KleeneBool.UNKNOWN
    }

    private fun kleeneOr(lhs: KleeneBool, rhs: KleeneBool): KleeneBool = when {
        lhs == KleeneBool.YES || rhs == KleeneBool.YES -> KleeneBool.YES
        lhs == KleeneBool.NO && rhs == KleeneBool.NO -> KleeneBool.NO
        else -> KleeneBool.UNKNOWN
    }

    private fun evaluateFeature(
        feature: VSSMediaFeature,
        profile: FyreClientProfile,
        viewport: FyreViewportMetrics?,
    ): KleeneBool = when (feature) {
        is VSSMediaFeature.BooleanFeature -> evaluateBooleanFeature(feature.name, profile, viewport)
        is VSSMediaFeature.Exact -> evaluateExactFeature(feature.name, feature.value, profile, viewport)
        is VSSMediaFeature.Range -> evaluateRangeFeature(feature.name, feature.comparisons, profile, viewport)
    }

    private fun evaluateBooleanFeature(
        name: String,
        profile: FyreClientProfile,
        viewport: FyreViewportMetrics?,
    ): KleeneBool = when (name) {
        "prefers-color-scheme" -> KleeneBool.YES
        "prefers-reduced-motion" -> if (profile.reducedMotion) KleeneBool.YES else KleeneBool.NO
        "prefers-contrast" -> if (profile.contrast == FyreContrastMode.INCREASED) KleeneBool.YES else KleeneBool.NO
        "prefers-reduced-transparency" -> if (profile.reducedTransparency) KleeneBool.YES else KleeneBool.NO
        "hover" -> if (derivedHover(profile.input) == "hover") KleeneBool.YES else KleeneBool.NO
        "pointer" -> if (derivedPointer(profile.input) != "none") KleeneBool.YES else KleeneBool.NO
        "spatial" -> if (profile.spatial != FyreSpatialMode.NONE) KleeneBool.YES else KleeneBool.NO
        "width" -> if (viewport != null && viewport.width > 0.0) KleeneBool.YES else KleeneBool.NO
        "height" -> if (viewport != null && viewport.height > 0.0) KleeneBool.YES else KleeneBool.NO
        "color-gamut", "orientation", "target", "input", "h-size", "v-size", "dir", "os" -> KleeneBool.YES
        else -> KleeneBool.UNKNOWN
    }

    private fun evaluateExactFeature(
        name: String,
        rawValue: String,
        profile: FyreClientProfile,
        viewport: FyreViewportMetrics?,
    ): KleeneBool {
        val value = rawValue.trim().lowercase()
        return when (name) {
            "prefers-color-scheme" -> when (value) {
                "light" -> if (profile.colorScheme == FyreColorScheme.LIGHT) KleeneBool.YES else KleeneBool.NO
                "dark" -> if (profile.colorScheme == FyreColorScheme.DARK) KleeneBool.YES else KleeneBool.NO
                else -> KleeneBool.NO
            }

            "prefers-reduced-motion" -> when (value) {
                "reduce" -> if (profile.reducedMotion) KleeneBool.YES else KleeneBool.NO
                "no-preference" -> if (!profile.reducedMotion) KleeneBool.YES else KleeneBool.NO
                else -> KleeneBool.NO
            }

            "prefers-contrast" -> when (value) {
                "more", "high", "increased" ->
                    if (profile.contrast == FyreContrastMode.INCREASED) KleeneBool.YES else KleeneBool.NO

                "no-preference", "standard" ->
                    if (profile.contrast == FyreContrastMode.STANDARD) KleeneBool.YES else KleeneBool.NO

                "less" -> KleeneBool.NO
                else -> KleeneBool.NO
            }

            "prefers-reduced-transparency" -> when (value) {
                "reduce" -> if (profile.reducedTransparency) KleeneBool.YES else KleeneBool.NO
                "no-preference" -> if (!profile.reducedTransparency) KleeneBool.YES else KleeneBool.NO
                else -> KleeneBool.NO
            }

            "orientation" -> {
                val effective = if (viewport != null && viewport.width > 0.0 && viewport.height > 0.0) {
                    if (viewport.width > viewport.height) {
                        FyreInterfaceOrientation.LANDSCAPE
                    } else {
                        FyreInterfaceOrientation.PORTRAIT
                    }
                } else {
                    profile.orientation
                }
                when (value) {
                    "portrait" -> if (effective == FyreInterfaceOrientation.PORTRAIT) KleeneBool.YES else KleeneBool.NO
                    "landscape" -> if (effective == FyreInterfaceOrientation.LANDSCAPE) KleeneBool.YES else KleeneBool.NO
                    else -> KleeneBool.NO
                }
            }

            "width" -> compareDimension(viewport?.width, VSSComparisonOp.EQUAL, value)
            "min-width" -> compareDimension(viewport?.width, VSSComparisonOp.GREATER_THAN_OR_EQUAL, value)
            "max-width" -> compareDimension(viewport?.width, VSSComparisonOp.LESS_THAN_OR_EQUAL, value)

            "height" -> compareDimension(viewport?.height, VSSComparisonOp.EQUAL, value)
            "min-height" -> compareDimension(viewport?.height, VSSComparisonOp.GREATER_THAN_OR_EQUAL, value)
            "max-height" -> compareDimension(viewport?.height, VSSComparisonOp.LESS_THAN_OR_EQUAL, value)

            "color-gamut" -> when (value) {
                "srgb" -> KleeneBool.YES
                "p3" -> if (profile.gamut == FyreColorGamut.P3) KleeneBool.YES else KleeneBool.NO
                "rec2020" -> KleeneBool.NO
                else -> KleeneBool.NO
            }

            "hover" -> {
                if (value != "hover" && value != "none") {
                    KleeneBool.NO
                } else if (derivedHover(profile.input) == value) {
                    KleeneBool.YES
                } else {
                    KleeneBool.NO
                }
            }

            "pointer" -> {
                if (value != "fine" && value != "coarse" && value != "none") {
                    KleeneBool.NO
                } else if (derivedPointer(profile.input) == value) {
                    KleeneBool.YES
                } else {
                    KleeneBool.NO
                }
            }

            "target" -> if (profile.target.wireValue == value) KleeneBool.YES else KleeneBool.NO
            "input" -> if (profile.input.wireValue == value) KleeneBool.YES else KleeneBool.NO
            "h-size" -> if (profile.horizontalSizeClass.wireValue == value) KleeneBool.YES else KleeneBool.NO
            "v-size" -> if (profile.verticalSizeClass.wireValue == value) KleeneBool.YES else KleeneBool.NO
            "spatial" -> if (profile.spatial.wireValue == value) KleeneBool.YES else KleeneBool.NO
            "dir" -> if (profile.layoutDirection.wireValue == value) KleeneBool.YES else KleeneBool.NO

            "os" -> compareOSVersion(profile.osVersion, VSSComparisonOp.EQUAL, value)
            "min-os" -> compareOSVersion(profile.osVersion, VSSComparisonOp.GREATER_THAN_OR_EQUAL, value)
            "max-os" -> compareOSVersion(profile.osVersion, VSSComparisonOp.LESS_THAN_OR_EQUAL, value)

            else -> KleeneBool.UNKNOWN
        }
    }

    private fun evaluateRangeFeature(
        name: String,
        comparisons: List<VSSMediaRangeComparison>,
        profile: FyreClientProfile,
        viewport: FyreViewportMetrics?,
    ): KleeneBool {
        if (comparisons.isEmpty()) return KleeneBool.UNKNOWN
        return when (name) {
            "width" -> {
                for (cmp in comparisons) {
                    val r = compareDimension(viewport?.width, cmp.op, cmp.value)
                    if (r != KleeneBool.YES) return r
                }
                KleeneBool.YES
            }

            "height" -> {
                for (cmp in comparisons) {
                    val r = compareDimension(viewport?.height, cmp.op, cmp.value)
                    if (r != KleeneBool.YES) return r
                }
                KleeneBool.YES
            }

            "os" -> {
                for (cmp in comparisons) {
                    val r = compareOSVersion(profile.osVersion, cmp.op, cmp.value)
                    if (r != KleeneBool.YES) return r
                }
                KleeneBool.YES
            }

            else -> KleeneBool.UNKNOWN
        }
    }

    private fun derivedHover(input: FyrePrimaryInput): String = when (input) {
        FyrePrimaryInput.POINTER, FyrePrimaryInput.GAZE -> "hover"
        FyrePrimaryInput.TOUCH, FyrePrimaryInput.FOCUS, FyrePrimaryInput.CROWN -> "none"
    }

    private fun derivedPointer(input: FyrePrimaryInput): String = when (input) {
        FyrePrimaryInput.POINTER -> "fine"
        FyrePrimaryInput.TOUCH, FyrePrimaryInput.GAZE, FyrePrimaryInput.CROWN -> "coarse"
        FyrePrimaryInput.FOCUS -> "none"
    }

    private fun compareDimension(
        actual: Double?,
        op: VSSComparisonOp,
        rawTarget: String,
    ): KleeneBool {
        val target = parseMediaLengthPoints(rawTarget) ?: return KleeneBool.UNKNOWN
        if (actual == null || !actual.isFinite()) return KleeneBool.NO
        val matched = when (op) {
            VSSComparisonOp.LESS_THAN -> actual < target
            VSSComparisonOp.LESS_THAN_OR_EQUAL -> actual <= target
            VSSComparisonOp.GREATER_THAN -> actual > target
            VSSComparisonOp.GREATER_THAN_OR_EQUAL -> actual >= target
            VSSComparisonOp.EQUAL -> abs(actual - target) < 0.0001
        }
        return if (matched) KleeneBool.YES else KleeneBool.NO
    }

    private fun parseMediaLengthPoints(raw: String): Double? {
        val s = raw.trim().lowercase()
        if (s.isEmpty()) return null

        val units = listOf(
            "px" to 1.0,
            "pt" to 1.0,
            "dp" to 1.0,
            "rem" to 16.0,
            "em" to 16.0,
        )
        for ((suffix, multiplier) in units) {
            if (s.endsWith(suffix)) {
                val numPart = s.substring(0, s.length - suffix.length)
                val v = parseFiniteDecimal(numPart) ?: return null
                return v * multiplier
            }
        }
        return parseFiniteDecimal(s)
    }

    private fun compareOSVersion(
        actualRaw: String,
        op: VSSComparisonOp,
        rawTarget: String,
    ): KleeneBool {
        val actual = parseVersionComponents(actualRaw) ?: return KleeneBool.UNKNOWN
        val target = parseVersionComponents(rawTarget) ?: return KleeneBool.UNKNOWN
        val cmp = compareVersionArrays(actual, target)
        val matched = when (op) {
            VSSComparisonOp.LESS_THAN -> cmp < 0
            VSSComparisonOp.LESS_THAN_OR_EQUAL -> cmp <= 0
            VSSComparisonOp.GREATER_THAN -> cmp > 0
            VSSComparisonOp.GREATER_THAN_OR_EQUAL -> cmp >= 0
            VSSComparisonOp.EQUAL -> cmp == 0
        }
        return if (matched) KleeneBool.YES else KleeneBool.NO
    }

    private fun parseVersionComponents(raw: String): List<Int>? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val parts = trimmed.split('.')
        val nums = ArrayList<Int>(parts.size)
        for (part in parts) {
            if (part.isEmpty() || !part.all { it in '0'..'9' }) return null
            val n = part.toIntOrNull() ?: return null
            nums.add(n)
        }
        return nums.takeIf { it.isNotEmpty() }
    }

    private fun compareVersionArrays(lhs: List<Int>, rhs: List<Int>): Int {
        val count = maxOf(lhs.size, rhs.size)
        for (i in 0 until count) {
            val a = if (i < lhs.size) lhs[i] else 0
            val b = if (i < rhs.size) rhs[i] else 0
            if (a < b) return -1
            if (a > b) return 1
        }
        return 0
    }

    internal fun parseFiniteDecimal(raw: String): Double? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || !STRICT_DECIMAL_REGEX.matches(trimmed)) return null
        val value = trimmed.toDoubleOrNull() ?: return null
        return if (value.isFinite()) value else null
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
 * Immutable, cascade-layer-resolved stylesheet bundle ready for repeated iterative
 * evaluations on live DOM trees.
 */
data class VSSCompiledStylesheetSet(
    val rules: List<VSSCompiledRule>,
    val fontFaces: List<VSSGuardedFontFace>,
    val diagnostics: List<VSSDiagnostic>,
    val activeDialect: String = "jetpack",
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

// MARK: - Framework-Agnostic VSS 1.0 Core Engine

/**
 * Iterative, framework-agnostic VSS 1.0 Core compiler, selector matcher, cascade engine,
 * `var()`/`attr()` resolver, and interned diff builder.
 */
object LocalVSSEngine {
    private val NON_RENDERABLE_METADATA_TAGS = setOf(
        "head", "link", "meta", "title", "script", "style",
    )

    /**
     * Checks whether a stylesheet `Content-Type` or `<link type>` / `<style type>` matches
     * the active dialect (`text/<dialect>+vss` / `application/<dialect>+vss`) or generic
     * `text/vss` / `text/css` (§3.1, §3.2).
     */
    fun isContentTypeCompatible(
        rawContentType: String?,
        activeDialect: String = "jetpack",
    ): Boolean {
        if (rawContentType == null) return true
        val mediaType = rawContentType.substringBefore(';').trim().lowercase()
        if (mediaType.isEmpty() || mediaType == "text/vss" || mediaType == "text/css") {
            return true
        }
        val dialect = activeDialect.trim().lowercase()
        return mediaType == "text/$dialect+vss" || mediaType == "application/$dialect+vss"
    }

    // MARK: - Stylesheet Compilation & @import / @layer Resolution

    /**
     * Compiles one or more ordered stylesheets (expanding `@import` chains up to depth 8 with
     * cycle detection, filtering incompatible `+vss` dialects, and resolving CSS Cascade 5 `@layer` ranks).
     */
    fun compile(
        sources: List<VSSStylesheetSource>,
        activeDialect: String = "jetpack",
        importLoader: ((String) -> VSSImportLoadResult)? = null,
    ): VSSCompiledStylesheetSet {
        val compiler = StylesheetCompiler(
            activeDialect = activeDialect.trim().lowercase(),
            importLoader = importLoader,
        )
        for (source in sources) {
            val initialStack = if (source.url != null) setOf(normalizedImportKey(source.url)) else emptySet()
            compiler.processSource(
                vss = source.vss,
                url = source.url,
                contentType = source.contentType,
                layerNodeIndex = 0,
                mediaGuards = emptyList(),
                supportsGuards = emptyList(),
                importDepth = 0,
                activeImportStack = initialStack,
            )
        }
        return compiler.finalizeBundle()
    }

    private fun normalizedImportKey(url: String): String =
        LocalVSSParser.resolveAndSanitizeURL(url, baseURL = null, allowDataScheme = false) ?: url.trim()

    private class LayerTreeNode(
        val childIndices: MutableList<Int> = mutableListOf(),
        val childByName: MutableMap<String, Int> = HashMap(),
    )

    private class PendingRule(
        val selectors: List<VSSComplexSelector>,
        val customProperties: List<VSSCustomPropertyDeclaration>,
        val statements: List<VSSRuleStatement>,
        val layerNodeIndex: Int,
        val sourceOrder: Int,
        val mediaGuards: List<VSSMediaQueryList>,
        val supportsGuards: List<VSSSupportsCondition>,
    )

    private class StylesheetCompiler(
        private val activeDialect: String,
        private val importLoader: ((String) -> VSSImportLoadResult)?,
    ) {
        // Node 0 is the root (unlayered) layer tree node.
        private val layerNodes = mutableListOf(LayerTreeNode())
        private var nextAnonymousLayerID = 1
        private var nextSourceOrder = 0
        private val pendingRules = mutableListOf<PendingRule>()
        private val fontFaces = mutableListOf<VSSGuardedFontFace>()
        private val diagnostics = mutableListOf<VSSDiagnostic>()

        private fun registerLayerPath(path: List<String>, underParent: Int): Int {
            var current = underParent
            for (segment in path) {
                val existing = layerNodes[current].childByName[segment]
                if (existing != null) {
                    current = existing
                } else {
                    val newIdx = layerNodes.size
                    layerNodes.add(LayerTreeNode())
                    layerNodes[current].childByName[segment] = newIdx
                    layerNodes[current].childIndices.add(newIdx)
                    current = newIdx
                }
            }
            return current
        }

        private fun registerAnonymousLayer(underParent: Int): Int {
            val uniqueName = "\$anon#$nextAnonymousLayerID"
            nextAnonymousLayerID += 1
            val newIdx = layerNodes.size
            layerNodes.add(LayerTreeNode())
            layerNodes[underParent].childByName[uniqueName] = newIdx
            layerNodes[underParent].childIndices.add(newIdx)
            return newIdx
        }

        fun processSource(
            vss: String,
            url: String?,
            contentType: String?,
            layerNodeIndex: Int,
            mediaGuards: List<VSSMediaQueryList>,
            supportsGuards: List<VSSSupportsCondition>,
            importDepth: Int,
            activeImportStack: Set<String>,
        ) {
            if (!isContentTypeCompatible(contentType, activeDialect = activeDialect)) {
                diagnostics.add(
                    VSSDiagnostic(
                        severity = VSSDiagnostic.Severity.INFO,
                        message = "Skipped VSS stylesheet with foreign dialect Content-Type '${contentType ?: ""}' (active dialect: '$activeDialect').",
                    ),
                )
                return
            }

            val parsed = LocalVSSParser.parse(vss, baseURL = url)
            diagnostics.addAll(parsed.diagnostics)
            processItems(
                items = parsed.items,
                layerNodeIndex = layerNodeIndex,
                mediaGuards = mediaGuards,
                supportsGuards = supportsGuards,
                importDepth = importDepth,
                activeImportStack = activeImportStack,
            )
        }

        private class ItemFrame(
            val items: List<VSSStylesheetItem>,
            var cursor: Int,
            val layerNodeIndex: Int,
            val mediaGuards: List<VSSMediaQueryList>,
            val supportsGuards: List<VSSSupportsCondition>,
        )

        private fun processItems(
            items: List<VSSStylesheetItem>,
            layerNodeIndex: Int,
            mediaGuards: List<VSSMediaQueryList>,
            supportsGuards: List<VSSSupportsCondition>,
            importDepth: Int,
            activeImportStack: Set<String>,
        ) {
            val stack = ArrayDeque<ItemFrame>()
            stack.addLast(
                ItemFrame(
                    items = items,
                    cursor = 0,
                    layerNodeIndex = layerNodeIndex,
                    mediaGuards = mediaGuards,
                    supportsGuards = supportsGuards,
                ),
            )

            while (stack.isNotEmpty()) {
                val top = stack.last()
                if (top.cursor >= top.items.size) {
                    stack.removeLast()
                    continue
                }

                val item = top.items[top.cursor]
                top.cursor += 1
                val curLayer = top.layerNodeIndex
                val curMedia = top.mediaGuards
                val curSupports = top.supportsGuards

                when (item) {
                    is VSSStylesheetItem.LayerStatement -> {
                        for (path in item.names) {
                            registerLayerPath(path, underParent = curLayer)
                        }
                    }

                    is VSSStylesheetItem.LayerBlock -> {
                        val childLayer = when (val target = item.target) {
                            is VSSLayerTarget.Named -> registerLayerPath(target.path, underParent = curLayer)
                            VSSLayerTarget.Anonymous -> registerAnonymousLayer(underParent = curLayer)
                        }
                        stack.addLast(
                            ItemFrame(
                                items = item.items,
                                cursor = 0,
                                layerNodeIndex = childLayer,
                                mediaGuards = curMedia,
                                supportsGuards = curSupports,
                            ),
                        )
                    }

                    is VSSStylesheetItem.MediaBlock -> {
                        stack.addLast(
                            ItemFrame(
                                items = item.items,
                                cursor = 0,
                                layerNodeIndex = curLayer,
                                mediaGuards = curMedia + item.query,
                                supportsGuards = curSupports,
                            ),
                        )
                    }

                    is VSSStylesheetItem.SupportsBlock -> {
                        stack.addLast(
                            ItemFrame(
                                items = item.items,
                                cursor = 0,
                                layerNodeIndex = curLayer,
                                mediaGuards = curMedia,
                                supportsGuards = curSupports + item.condition,
                            ),
                        )
                    }

                    is VSSStylesheetItem.FontFace -> {
                        fontFaces.add(
                            VSSGuardedFontFace(
                                payload = item.payload,
                                mediaGuards = curMedia,
                                supportsGuards = curSupports,
                            ),
                        )
                    }

                    is VSSStylesheetItem.StyleRule -> {
                        val order = nextSourceOrder
                        nextSourceOrder += 1
                        pendingRules.add(
                            PendingRule(
                                selectors = item.rule.selectors,
                                customProperties = item.rule.customProperties,
                                statements = item.rule.statements,
                                layerNodeIndex = curLayer,
                                sourceOrder = order,
                                mediaGuards = curMedia,
                                supportsGuards = curSupports,
                            ),
                        )
                    }

                    is VSSStylesheetItem.ImportRule -> {
                        val imp = item.rule
                        val resolvedURL = imp.resolvedURL
                        if (resolvedURL == null) {
                            diagnostics.add(VSSDiagnostic(message = "Skipped @import with invalid URL '${imp.rawURL}'."))
                            continue
                        }

                        // Register the declared import layer upfront even if fetch fails (matching CSS Cascade 5).
                        val importLayerIdx = when (val target = imp.layer) {
                            is VSSLayerTarget.Named -> registerLayerPath(target.path, underParent = curLayer)
                            VSSLayerTarget.Anonymous -> registerAnonymousLayer(underParent = curLayer)
                            null -> curLayer
                        }

                        if (importDepth >= LocalVSSLimits.maxImportDepth) {
                            diagnostics.add(
                                VSSDiagnostic(
                                    message = "Exceeded maximum @import depth (${LocalVSSLimits.maxImportDepth}) importing '$resolvedURL'.",
                                ),
                            )
                            continue
                        }

                        val importKey = normalizedImportKey(resolvedURL)
                        if (importKey in activeImportStack) {
                            diagnostics.add(
                                VSSDiagnostic(
                                    message = "Detected @import cycle involving '$resolvedURL'; skipping.",
                                ),
                            )
                            continue
                        }

                        val loader = importLoader ?: continue
                        when (val loadResult = loader(resolvedURL)) {
                            is VSSImportLoadResult.Loaded -> {
                                val nextMedia = if (imp.mediaQuery != null) curMedia + imp.mediaQuery else curMedia
                                val nextSupports = if (imp.supportsCondition != null) {
                                    curSupports + imp.supportsCondition
                                } else {
                                    curSupports
                                }
                                processSource(
                                    vss = loadResult.vss,
                                    url = resolvedURL,
                                    contentType = loadResult.contentType,
                                    layerNodeIndex = importLayerIdx,
                                    mediaGuards = nextMedia,
                                    supportsGuards = nextSupports,
                                    importDepth = importDepth + 1,
                                    activeImportStack = activeImportStack + importKey,
                                )
                            }

                            is VSSImportLoadResult.Failed -> {
                                diagnostics.add(
                                    VSSDiagnostic(
                                        message = "Failed to load @import '$resolvedURL': ${loadResult.message}",
                                    ),
                                )
                            }

                            VSSImportLoadResult.NotFound -> Unit
                        }
                    }
                }
            }
        }

        fun finalizeBundle(): VSSCompiledStylesheetSet {
            // Iterative post-order traversal assigns exact CSS Cascade 5 ranks:
            // sublayers rank lower than their parent layer, and root (unlayered, index 0) ranks highest.
            val rankByNode = IntArray(layerNodes.size)
            var nextRank = 0
            val stack = ArrayDeque<Pair<Int, Boolean>>()
            stack.addLast(0 to false)

            while (stack.isNotEmpty()) {
                val (nodeIdx, expanded) = stack.removeLast()
                if (expanded) {
                    rankByNode[nodeIdx] = nextRank
                    nextRank += 1
                } else {
                    stack.addLast(nodeIdx to true)
                    val children = layerNodes[nodeIdx].childIndices
                    for (i in children.lastIndex downTo 0) {
                        stack.addLast(children[i] to false)
                    }
                }
            }

            val compiledRules = pendingRules.mapIndexed { idx, pending ->
                VSSCompiledRule(
                    ruleID = idx,
                    selectors = pending.selectors,
                    customProperties = pending.customProperties,
                    statements = pending.statements,
                    layerRank = rankByNode[pending.layerNodeIndex],
                    sourceOrder = pending.sourceOrder,
                    mediaGuards = pending.mediaGuards,
                    supportsGuards = pending.supportsGuards,
                )
            }

            return VSSCompiledStylesheetSet(
                rules = compiledRules,
                fontFaces = fontFaces.toList(),
                diagnostics = diagnostics.toList(),
                activeDialect = activeDialect,
            )
        }
    }

    // MARK: - Iterative Two-Phase Cascade Resolution

    /** Resolves VSS styles iteratively across [root] (safe on 2,000+ depth trees with zero stack overflow). */
    fun resolve(
        root: FyreSubtreeNode,
        compiled: VSSCompiledStylesheetSet,
        profile: FyreClientProfile,
        viewport: FyreViewportMetrics? = null,
        capabilities: FyreDialectCapabilities? = null,
        supportsCache: VSSSupportsCache = VSSSupportsCache(),
    ): VSSResolutionResult {
        // 1. Evaluate @media and @supports guards once per rule and per @font-face.
        val activeRules = ArrayList<VSSCompiledRule>(compiled.rules.size)
        for (rule in compiled.rules) {
            if (rule.mediaGuards.all { VSSMediaEvaluator.evaluate(it, profile, viewport) } &&
                rule.supportsGuards.all { supportsCache.evaluate(it, capabilities) }
            ) {
                activeRules.add(rule)
            }
        }

        val activeFontFaces = mutableListOf<FyreFontFacePayload>()
        val seenFontDescriptors = HashSet<FyreFontFaceDescriptor>()
        for (guarded in compiled.fontFaces) {
            if (guarded.mediaGuards.all { VSSMediaEvaluator.evaluate(it, profile, viewport) } &&
                guarded.supportsGuards.all { supportsCache.evaluate(it, capabilities) } &&
                seenFontDescriptors.add(guarded.payload.descriptor)
            ) {
                activeFontFaces.add(guarded.payload)
            }
        }

        // 2. Build rightmost-selector index over active rules.
        val ruleIndex = ActiveRuleIndex(activeRules)

        // 3. Flatten DOM tree iteratively in pre-order (parent index ALWAYS < child index).
        val flatNodes = flattenTreeIteratively(root)

        // 4. Bottom-up pass: propagate `:focus-within` (`hasFocusedDescendant`) in O(N).
        for (idx in flatNodes.lastIndex downTo 0) {
            val node = flatNodes[idx]
            if (node.inInertSubtree) continue
            if (FyreInteractionStates.FOCUS in node.interactionStates || node.hasFocusedDescendant) {
                val parentIdx = node.parentIndex
                if (parentIdx != null) {
                    flatNodes[parentIdx].hasFocusedDescendant = true
                }
            }
        }

        // 5. Top-down pass: Phase 1 (--* inheritance + last-writer-wins) & Phase 2 (ordered modifiers + reset + var/attr + inline).
        val customPropsByIndex = arrayOfNulls<Map<String, String>>(flatNodes.size)
        val resolvedStyles = ArrayList<VSSResolvedNodeStyle>(flatNodes.size)
        val diagnostics = mutableListOf<VSSDiagnostic>()

        val matchedSpecByRule = HashMap<Int, VSSSpecificity>()
        val matchedRuleOrder = ArrayList<Pair<Int, VSSSpecificity>>()

        for (idx in flatNodes.indices) {
            val node = flatNodes[idx]
            val inheritedProps = node.parentIndex?.let { customPropsByIndex[it] } ?: emptyMap()

            if (node.kind != FyreNodeKind.ELEMENT || node.inInertSubtree) {
                customPropsByIndex[idx] = inheritedProps
                resolvedStyles.add(VSSResolvedNodeStyle(nodeID = node.id, statements = null))
                continue
            }

            // Collect candidate selector refs via rightmost-selector index.
            matchedSpecByRule.clear()
            matchedRuleOrder.clear()

            fun matchCandidate(ref: IndexedSelectorRef) {
                val selector = activeRules[ref.ruleIdx].selectors[ref.selectorIdx]
                val existing = matchedSpecByRule[ref.ruleIdx]
                if (existing != null && existing >= selector.specificity) return
                if (matchesComplexSelector(selector, idx, flatNodes)) {
                    matchedSpecByRule[ref.ruleIdx] = selector.specificity
                }
            }

            node.idAttr?.let { idVal ->
                ruleIndex.byID[idVal]?.forEach(::matchCandidate)
            }
            for (cls in node.classTokens) {
                ruleIndex.byClass[cls]?.forEach(::matchCandidate)
            }
            ruleIndex.byTag[node.tagName]?.forEach(::matchCandidate)
            node.slotAttr?.let { slotVal ->
                ruleIndex.bySlot[slotVal]?.forEach(::matchCandidate)
            }
            ruleIndex.universal.forEach(::matchCandidate)

            if (matchedSpecByRule.isNotEmpty()) {
                for ((ruleIdx, spec) in matchedSpecByRule) {
                    matchedRuleOrder.add(ruleIdx to spec)
                }
                matchedRuleOrder.sortWith { lhs, rhs ->
                    val r1 = activeRules[lhs.first]
                    val r2 = activeRules[rhs.first]
                    if (r1.layerRank != r2.layerRank) {
                        r1.layerRank.compareTo(r2.layerRank)
                    } else if (lhs.second != rhs.second) {
                        lhs.second.compareTo(rhs.second)
                    } else {
                        r1.sourceOrder.compareTo(r2.sourceOrder)
                    }
                }
            }

            // Parse inline `style="..."` if present.
            val rawStyle = node.attributes["style"]
            val inlineParsed = if (!rawStyle.isNullOrEmpty()) {
                val parsed = LocalVSSParser.parseInlineStyle(rawStyle)
                if (parsed.diagnostics.isNotEmpty()) {
                    diagnostics.addAll(parsed.diagnostics)
                }
                parsed
            } else {
                null
            }

            // Phase 1: Custom properties (ascending cascade order, inline last, last-writer-wins).
            val hasNewCustomProps = matchedRuleOrder.any { activeRules[it.first].customProperties.isNotEmpty() } ||
                (inlineParsed != null && inlineParsed.customProperties.isNotEmpty())
            val customProps: Map<String, String> = if (!hasNewCustomProps) {
                inheritedProps
            } else {
                val map = HashMap<String, String>(inheritedProps)
                for ((ruleIdx, _) in matchedRuleOrder) {
                    for (decl in activeRules[ruleIdx].customProperties) {
                        map[decl.name] = decl.value
                    }
                }
                if (inlineParsed != null) {
                    for (decl in inlineParsed.customProperties) {
                        map[decl.name] = decl.value
                    }
                }
                map
            }
            customPropsByIndex[idx] = customProps

            // Phase 2: Ordered modifier statements + `reset;` + `var()`/`attr()` + inline folding.
            val resolvedModifiers = mutableListOf<String>()
            for ((ruleIdx, _) in matchedRuleOrder) {
                for (stmt in activeRules[ruleIdx].statements) {
                    when (stmt) {
                        VSSRuleStatement.Reset -> resolvedModifiers.clear()
                        is VSSRuleStatement.Modifier -> {
                            expandStatement(stmt.statement, customProps, node, diagnostics)?.let {
                                resolvedModifiers.add(it)
                            }
                        }
                    }
                }
            }

            if (inlineParsed != null) {
                for (stmt in inlineParsed.statements) {
                    when (stmt) {
                        VSSRuleStatement.Reset -> resolvedModifiers.clear()
                        is VSSRuleStatement.Modifier -> {
                            expandStatement(stmt.statement, customProps, node, diagnostics)?.let {
                                resolvedModifiers.add(it)
                            }
                        }
                    }
                }
            }

            resolvedStyles.add(VSSResolvedNodeStyle(nodeID = node.id, statements = resolvedModifiers))
        }

        return VSSResolutionResult(
            resolvedStyles = resolvedStyles,
            activeFontFaces = activeFontFaces,
            diagnostics = diagnostics,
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

    // MARK: - Flat Arena DOM Tree Construction (Zero Recursion)

    private class FlatNode(
        val id: FyreNodeID,
        val kind: FyreNodeKind,
        val tagName: String,
        val attributes: Map<String, String>,
        val controlState: FyreControlState,
        val interactionStates: FyreInteractionStates,
        val parentIndex: Int?,
        val childIndices: MutableList<Int> = mutableListOf(),
        val elementChildIndices: MutableList<Int> = mutableListOf(),
        var prevElementSibling: Int? = null,
        var nextElementSibling: Int? = null,
        var elementChildPosition: Int = 0,
        var parentElementChildCount: Int = 0,
        val classTokens: List<String>,
        val idAttr: String?,
        val slotAttr: String?,
        val isEmptyElement: Boolean,
        val inInertSubtree: Boolean,
        var hasFocusedDescendant: Boolean = false,
    )

    private class FlattenFrame(
        val node: FyreSubtreeNode,
        val parentIdx: Int?,
        val parentInert: Boolean,
    )

    private fun flattenTreeIteratively(root: FyreSubtreeNode): List<FlatNode> {
        val flat = ArrayList<FlatNode>()
        val seenIDs = HashSet<FyreNodeID>()
        val stack = ArrayDeque<FlattenFrame>()
        stack.addLast(FlattenFrame(root, null, false))

        while (stack.isNotEmpty()) {
            val frame = stack.removeLast()
            val node = frame.node
            if (!seenIDs.add(node.id)) continue

            val myIdx = flat.size
            val isMetadata = node.kind == FyreNodeKind.ELEMENT &&
                node.tagName.lowercase() in NON_RENDERABLE_METADATA_TAGS
            val isInert = frame.parentInert || node.kind == FyreNodeKind.TEMPLATE || isMetadata

            val rawClass = node.attributes["class"]
            val classTokens = if (!rawClass.isNullOrEmpty()) {
                rawClass.split(Regex("\\s+")).filter { it.isNotEmpty() }
            } else {
                emptyList()
            }

            val idAttr = node.attributes["id"]?.takeIf { it.isNotEmpty() }
            val slotAttr = node.attributes["template"]?.takeIf { it.isNotEmpty() }

            val isEmptyEl = if (node.kind == FyreNodeKind.ELEMENT) {
                node.children.all { child ->
                    child.kind == FyreNodeKind.COMMENT ||
                        (child.kind == FyreNodeKind.TEXT && child.textValue.isEmpty())
                }
            } else {
                false
            }

            flat.add(
                FlatNode(
                    id = node.id,
                    kind = node.kind,
                    tagName = node.tagName,
                    attributes = node.attributes,
                    controlState = node.controlState,
                    interactionStates = node.interactionStates,
                    parentIndex = frame.parentIdx,
                    classTokens = classTokens,
                    idAttr = idAttr,
                    slotAttr = slotAttr,
                    isEmptyElement = isEmptyEl,
                    inInertSubtree = isInert,
                ),
            )

            val parentIdx = frame.parentIdx
            if (parentIdx != null) {
                flat[parentIdx].childIndices.add(myIdx)
                if (node.kind == FyreNodeKind.ELEMENT) {
                    val lastElemChild = flat[parentIdx].elementChildIndices.lastOrNull()
                    if (lastElemChild != null) {
                        flat[lastElemChild].nextElementSibling = myIdx
                        flat[myIdx].prevElementSibling = lastElemChild
                    }
                    flat[parentIdx].elementChildIndices.add(myIdx)
                }
            }

            for (i in node.children.lastIndex downTo 0) {
                stack.addLast(FlattenFrame(node.children[i], myIdx, isInert))
            }
        }

        // Populate 1-based element-child positions and sibling counts in one linear pass.
        for (idx in flat.indices) {
            val node = flat[idx]
            if (node.kind != FyreNodeKind.ELEMENT || node.elementChildIndices.isEmpty()) continue
            val total = node.elementChildIndices.size
            for ((offset, childIdx) in node.elementChildIndices.withIndex()) {
                flat[childIdx].elementChildPosition = offset + 1
                flat[childIdx].parentElementChildCount = total
            }
        }

        return flat
    }

    // MARK: - Rightmost-Selector Rule Indexing

    private data class IndexedSelectorRef(val ruleIdx: Int, val selectorIdx: Int)

    private sealed class IndexKey {
        data class Id(val value: String) : IndexKey()
        data class ClassName(val value: String) : IndexKey()
        data class Tag(val value: String) : IndexKey()
        data class Slot(val value: String) : IndexKey()
        data object Universal : IndexKey()
    }

    private class ActiveRuleIndex(rules: List<VSSCompiledRule>) {
        val byID = HashMap<String, MutableList<IndexedSelectorRef>>()
        val byClass = HashMap<String, MutableList<IndexedSelectorRef>>()
        val byTag = HashMap<String, MutableList<IndexedSelectorRef>>()
        val bySlot = HashMap<String, MutableList<IndexedSelectorRef>>()
        val universal = mutableListOf<IndexedSelectorRef>()

        init {
            for ((ruleIdx, rule) in rules.withIndex()) {
                for ((selIdx, selector) in rule.selectors.withIndex()) {
                    val ref = IndexedSelectorRef(ruleIdx, selIdx)
                    for (key in extractKeys(selector.rightmostCompound, depth = 0)) {
                        when (key) {
                            is IndexKey.Id -> byID.getOrPut(key.value) { mutableListOf() }.add(ref)
                            is IndexKey.ClassName -> byClass.getOrPut(key.value) { mutableListOf() }.add(ref)
                            is IndexKey.Tag -> byTag.getOrPut(key.value) { mutableListOf() }.add(ref)
                            is IndexKey.Slot -> bySlot.getOrPut(key.value) { mutableListOf() }.add(ref)
                            IndexKey.Universal -> universal.add(ref)
                        }
                    }
                }
            }
        }

        private fun extractKeys(compound: VSSCompoundSelector, depth: Int): Set<IndexKey> {
            val pe = compound.pseudoElement
            if (pe is VSSPseudoElement.Slot) {
                return setOf(IndexKey.Slot(pe.name))
            }
            for (simple in compound.simples) {
                if (simple is VSSSimpleSelector.Id) return setOf(IndexKey.Id(simple.name))
            }
            for (simple in compound.simples) {
                if (simple is VSSSimpleSelector.ClassName) return setOf(IndexKey.ClassName(simple.name))
            }
            for (simple in compound.simples) {
                if (simple is VSSSimpleSelector.Type) return setOf(IndexKey.Tag(simple.tagName))
            }
            if (depth < 4) {
                for (simple in compound.simples) {
                    if (simple is VSSSimpleSelector.PseudoClass) {
                        val branchList = when (val pc = simple.pseudoClass) {
                            is VSSPseudoClass.IsSelectors -> pc.selectors
                            is VSSPseudoClass.WhereSelectors -> pc.selectors
                            else -> null
                        }
                        if (!branchList.isNullOrEmpty()) {
                            val collected = HashSet<IndexKey>()
                            var allSpecific = true
                            for (branch in branchList) {
                                val branchKeys = extractKeys(branch.rightmostCompound, depth + 1)
                                if (IndexKey.Universal in branchKeys || branchKeys.isEmpty()) {
                                    allSpecific = false
                                    break
                                }
                                collected.addAll(branchKeys)
                                if (collected.size > 16) {
                                    allSpecific = false
                                    break
                                }
                            }
                            if (allSpecific && collected.isNotEmpty()) {
                                return collected
                            }
                        }
                    }
                }
            }
            return setOf(IndexKey.Universal)
        }
    }

    // MARK: - Iterative Selector Matching (§5)

    private fun matchesComplexSelector(
        selector: VSSComplexSelector,
        targetIdx: Int,
        flat: List<FlatNode>,
    ): Boolean {
        val target = flat[targetIdx]
        if (target.kind != FyreNodeKind.ELEMENT) return false

        val rightmost = selector.rightmostCompound
        val matchStartIdx: Int
        val pe = rightmost.pseudoElement
        if (pe is VSSPseudoElement.Slot) {
            if (target.slotAttr != pe.name) return false
            if (rightmost.simples.isEmpty() && selector.tail.isEmpty()) return true
            val hostIdx = target.parentIndex ?: return false
            if (flat[hostIdx].kind != FyreNodeKind.ELEMENT) return false
            matchStartIdx = hostIdx
        } else {
            matchStartIdx = targetIdx
        }

        val partCount = selector.tail.size + 1
        fun compoundAt(partIndex: Int): VSSCompoundSelector =
            if (partIndex == 0) selector.head else selector.tail[partIndex - 1].compound

        fun combinatorBefore(partIndex: Int): VSSCombinator =
            selector.tail[partIndex - 1].combinator

        if (partCount == 1) {
            return matchesCompoundSimples(selector.head.simples, matchStartIdx, flat)
        }

        if (!matchesCompoundSimples(compoundAt(partCount - 1).simples, matchStartIdx, flat)) {
            return false
        }

        // Iterative backtracking stack across combinators (zero DOM-depth recursion).
        val stack = ArrayDeque<Pair<Int, Int>>()
        val visited = HashSet<Long>()
        stack.addLast(matchStartIdx to (partCount - 1))

        while (stack.isNotEmpty()) {
            val (currentIdx, partIdx) = stack.removeLast()
            if (partIdx == 0) return true

            val prevPartIdx = partIdx - 1
            val prevCompound = compoundAt(prevPartIdx)
            val combinator = combinatorBefore(partIdx)

            when (combinator) {
                VSSCombinator.CHILD -> {
                    val parentIdx = flat[currentIdx].parentIndex
                    if (parentIdx != null &&
                        flat[parentIdx].kind == FyreNodeKind.ELEMENT &&
                        matchesCompoundSimples(prevCompound.simples, parentIdx, flat)
                    ) {
                        if (prevPartIdx == 0) return true
                        val key = (parentIdx.toLong() shl 16) or (prevPartIdx.toLong() and 0xFFFFL)
                        if (visited.add(key)) stack.addLast(parentIdx to prevPartIdx)
                    }
                }

                VSSCombinator.DESCENDANT -> {
                    var anc = flat[currentIdx].parentIndex
                    while (anc != null) {
                        if (flat[anc].kind == FyreNodeKind.ELEMENT &&
                            matchesCompoundSimples(prevCompound.simples, anc, flat)
                        ) {
                            if (prevPartIdx == 0) return true
                            val key = (anc.toLong() shl 16) or (prevPartIdx.toLong() and 0xFFFFL)
                            if (visited.add(key)) stack.addLast(anc to prevPartIdx)
                        }
                        anc = flat[anc].parentIndex
                    }
                }

                VSSCombinator.NEXT_SIBLING -> {
                    val prevSib = flat[currentIdx].prevElementSibling
                    if (prevSib != null && matchesCompoundSimples(prevCompound.simples, prevSib, flat)) {
                        if (prevPartIdx == 0) return true
                        val key = (prevSib.toLong() shl 16) or (prevPartIdx.toLong() and 0xFFFFL)
                        if (visited.add(key)) stack.addLast(prevSib to prevPartIdx)
                    }
                }

                VSSCombinator.SUBSEQUENT_SIBLING -> {
                    var sib = flat[currentIdx].prevElementSibling
                    while (sib != null) {
                        if (matchesCompoundSimples(prevCompound.simples, sib, flat)) {
                            if (prevPartIdx == 0) return true
                            val key = (sib.toLong() shl 16) or (prevPartIdx.toLong() and 0xFFFFL)
                            if (visited.add(key)) stack.addLast(sib to prevPartIdx)
                        }
                        sib = flat[sib].prevElementSibling
                    }
                }
            }
        }

        return false
    }

    private fun matchesCompoundSimples(
        simples: List<VSSSimpleSelector>,
        idx: Int,
        flat: List<FlatNode>,
    ): Boolean {
        val node = flat[idx]
        if (node.kind != FyreNodeKind.ELEMENT) return false

        for (simple in simples) {
            when (simple) {
                VSSSimpleSelector.Universal -> Unit
                VSSSimpleSelector.NestingParent -> return false
                is VSSSimpleSelector.Type -> if (node.tagName != simple.tagName) return false
                is VSSSimpleSelector.ClassName -> if (simple.name !in node.classTokens) return false
                is VSSSimpleSelector.Id -> if (node.idAttr != simple.name) return false
                is VSSSimpleSelector.Attribute -> {
                    if (!matchesAttribute(node.attributes, simple.name, simple.op, simple.value, simple.caseSensitivity)) {
                        return false
                    }
                }

                is VSSSimpleSelector.PseudoClass -> {
                    if (!matchesPseudoClass(simple.pseudoClass, idx, flat)) return false
                }
            }
        }
        return true
    }

    private fun matchesAttribute(
        attributes: Map<String, String>,
        name: String,
        op: VSSAttributeOperator,
        expected: String?,
        sensitivity: VSSAttributeCaseSensitivity,
    ): Boolean {
        val rawActual = attributes[name] ?: return false
        if (op == VSSAttributeOperator.EXISTS) return true
        val rawExpected = expected ?: return false

        val actual = if (sensitivity == VSSAttributeCaseSensitivity.INSENSITIVE) asciiLowercased(rawActual) else rawActual
        val target = if (sensitivity == VSSAttributeCaseSensitivity.INSENSITIVE) asciiLowercased(rawExpected) else rawExpected

        return when (op) {
            VSSAttributeOperator.EXISTS -> true
            VSSAttributeOperator.EQUALS -> actual == target
            VSSAttributeOperator.INCLUDES -> {
                if (target.isEmpty() || target.any { it.isWhitespace() }) {
                    false
                } else {
                    actual.split(Regex("\\s+")).any { it == target }
                }
            }

            VSSAttributeOperator.DASH_MATCH -> actual == target || actual.startsWith("$target-")
            VSSAttributeOperator.PREFIX -> target.isNotEmpty() && actual.startsWith(target)
            VSSAttributeOperator.SUFFIX -> target.isNotEmpty() && actual.endsWith(target)
            VSSAttributeOperator.SUBSTRING -> target.isNotEmpty() && actual.contains(target)
        }
    }

    private fun matchesPseudoClass(
        pseudoClass: VSSPseudoClass,
        idx: Int,
        flat: List<FlatNode>,
    ): Boolean {
        val node = flat[idx]
        return when (pseudoClass) {
            VSSPseudoClass.Root -> {
                val parentIdx = node.parentIndex
                parentIdx == null || flat[parentIdx].kind == FyreNodeKind.DOCUMENT
            }

            VSSPseudoClass.FirstChild -> node.elementChildPosition == 1
            VSSPseudoClass.LastChild ->
                node.elementChildPosition > 0 && node.elementChildPosition == node.parentElementChildCount

            VSSPseudoClass.OnlyChild ->
                node.elementChildPosition == 1 && node.parentElementChildCount == 1

            is VSSPseudoClass.NthChild -> {
                val expr = pseudoClass.expression
                val ofList = expr.ofSelectors
                if (ofList != null) {
                    val parentIdx = node.parentIndex ?: return false
                    if (flat[parentIdx].kind != FyreNodeKind.ELEMENT) return false
                    if (!ofList.any { matchesComplexSelector(it, idx, flat) }) return false
                    var count = 1
                    var sib = node.prevElementSibling
                    while (sib != null) {
                        if (ofList.any { matchesComplexSelector(it, sib, flat) }) count += 1
                        sib = flat[sib].prevElementSibling
                    }
                    expr.matches(count)
                } else {
                    expr.matches(node.elementChildPosition)
                }
            }

            is VSSPseudoClass.NthLastChild -> {
                val expr = pseudoClass.expression
                val ofList = expr.ofSelectors
                if (ofList != null) {
                    val parentIdx = node.parentIndex ?: return false
                    if (flat[parentIdx].kind != FyreNodeKind.ELEMENT) return false
                    if (!ofList.any { matchesComplexSelector(it, idx, flat) }) return false
                    var count = 1
                    var sib = node.nextElementSibling
                    while (sib != null) {
                        if (ofList.any { matchesComplexSelector(it, sib, flat) }) count += 1
                        sib = flat[sib].nextElementSibling
                    }
                    expr.matches(count)
                } else {
                    if (node.elementChildPosition <= 0) {
                        false
                    } else {
                        val fromEnd = node.parentElementChildCount - node.elementChildPosition + 1
                        expr.matches(fromEnd)
                    }
                }
            }

            VSSPseudoClass.Empty -> node.isEmptyElement
            VSSPseudoClass.Hover -> FyreInteractionStates.HOVER in node.interactionStates
            VSSPseudoClass.Active -> FyreInteractionStates.ACTIVE in node.interactionStates
            VSSPseudoClass.Focus -> FyreInteractionStates.FOCUS in node.interactionStates
            VSSPseudoClass.FocusVisible -> FyreInteractionStates.FOCUS_VISIBLE in node.interactionStates
            VSSPseudoClass.FocusWithin ->
                FyreInteractionStates.FOCUS in node.interactionStates || node.hasFocusedDescendant

            VSSPseudoClass.Disabled -> isNodeDisabled(node)
            VSSPseudoClass.Enabled -> !isNodeDisabled(node)

            VSSPseudoClass.Checked -> {
                when {
                    FyreInteractionStates.CHECKED in node.interactionStates -> true
                    node.controlState is FyreControlState.Checked -> node.controlState.isChecked
                    node.attributes.containsKey("checked") -> LocalVMLParser.boolAttributeValue(node.attributes["checked"])
                    node.attributes.containsKey("isOn") -> LocalVMLParser.boolAttributeValue(node.attributes["isOn"])
                    node.attributes.containsKey("selected") -> LocalVMLParser.boolAttributeValue(node.attributes["selected"])
                    else -> false
                }
            }

            VSSPseudoClass.Invalid -> {
                if (node.attributes.containsKey("invalid") && LocalVMLParser.boolAttributeValue(node.attributes["invalid"])) {
                    return true
                }
                if (node.attributes["aria-invalid"]?.lowercase() == "true") return true
                if (node.attributes.containsKey("required") && LocalVMLParser.boolAttributeValue(node.attributes["required"])) {
                    when (val cs = node.controlState) {
                        is FyreControlState.Text -> if (cs.value.isEmpty()) return true
                        is FyreControlState.Selection -> if (cs.values.isEmpty()) return true
                        is FyreControlState.Checked -> if (!cs.isChecked) return true
                        else -> Unit
                    }
                }
                val cs = node.controlState
                if (cs is FyreControlState.Numeric) {
                    if (cs.min != null && cs.value < cs.min) return true
                    if (cs.max != null && cs.value > cs.max) return true
                }
                false
            }

            VSSPseudoClass.PlaceholderShown -> {
                val placeholder = node.attributes["placeholder"] ?: node.attributes["prompt"]
                if (placeholder.isNullOrEmpty()) return false
                val cs = node.controlState
                if (cs is FyreControlState.Text) {
                    cs.value.isEmpty()
                } else {
                    (node.attributes["value"] ?: node.attributes["text"] ?: "").isEmpty()
                }
            }

            is VSSPseudoClass.IsSelectors -> pseudoClass.selectors.any { matchesComplexSelector(it, idx, flat) }
            is VSSPseudoClass.WhereSelectors -> pseudoClass.selectors.any { matchesComplexSelector(it, idx, flat) }
            is VSSPseudoClass.NotSelectors -> pseudoClass.selectors.none { matchesComplexSelector(it, idx, flat) }
            is VSSPseudoClass.HasSelectors -> pseudoClass.selectors.any { matchesHasRelativeSelector(it, idx, flat) }
        }
    }

    /** Evaluates `:has(<relative-selector>)` iteratively left-to-right from [anchorIdx] (zero recursion). */
    private fun matchesHasRelativeSelector(
        relative: VSSRelativeSelector,
        anchorIdx: Int,
        flat: List<FlatNode>,
    ): Boolean {
        val steps = ArrayList<Pair<VSSCombinator, VSSCompoundSelector>>(relative.selector.tail.size + 1)
        steps.add(relative.leadingCombinator to relative.selector.head)
        for (seg in relative.selector.tail) {
            steps.add(seg.combinator to seg.compound)
        }

        val worklist = ArrayDeque<Pair<Int, Int>>()
        val visited = HashSet<Long>()
        worklist.addLast(anchorIdx to 0)

        while (worklist.isNotEmpty()) {
            val (curIdx, stepIdx) = worklist.removeLast()
            val (combinator, compound) = steps[stepIdx]
            val isLastStep = stepIdx == steps.lastIndex

            fun handleCandidate(candidateIdx: Int): Boolean {
                val candidate = flat[candidateIdx]
                if (candidate.kind != FyreNodeKind.ELEMENT || candidate.inInertSubtree) return false
                val pe = compound.pseudoElement
                if (pe is VSSPseudoElement.Slot) {
                    if (!matchesCompoundSimples(compound.simples, candidateIdx, flat)) return false
                    val hasSlotChild = candidate.elementChildIndices.any { flat[it].slotAttr == pe.name }
                    if (!hasSlotChild) return false
                } else {
                    if (!matchesCompoundSimples(compound.simples, candidateIdx, flat)) return false
                }
                if (isLastStep) return true
                val nextStep = stepIdx + 1
                val key = (candidateIdx.toLong() shl 16) or (nextStep.toLong() and 0xFFFFL)
                if (visited.add(key)) worklist.addLast(candidateIdx to nextStep)
                return false
            }

            when (combinator) {
                VSSCombinator.CHILD -> {
                    for (childIdx in flat[curIdx].elementChildIndices) {
                        if (handleCandidate(childIdx)) return true
                    }
                }

                VSSCombinator.DESCENDANT -> {
                    val descStack = ArrayDeque<Int>()
                    for (childIdx in flat[curIdx].elementChildIndices) {
                        descStack.addLast(childIdx)
                    }
                    while (descStack.isNotEmpty()) {
                        val descIdx = descStack.removeLast()
                        if (handleCandidate(descIdx)) return true
                        for (childIdx in flat[descIdx].elementChildIndices) {
                            descStack.addLast(childIdx)
                        }
                    }
                }

                VSSCombinator.NEXT_SIBLING -> {
                    val nextSib = flat[curIdx].nextElementSibling
                    if (nextSib != null && handleCandidate(nextSib)) return true
                }

                VSSCombinator.SUBSEQUENT_SIBLING -> {
                    var sib = flat[curIdx].nextElementSibling
                    while (sib != null) {
                        if (handleCandidate(sib)) return true
                        sib = flat[sib].nextElementSibling
                    }
                }
            }
        }

        return false
    }

    private fun isNodeDisabled(node: FlatNode): Boolean {
        if (FyreInteractionStates.DISABLED in node.interactionStates) return true
        if (node.attributes.containsKey("disabled") && LocalVMLParser.boolAttributeValue(node.attributes["disabled"])) {
            return true
        }
        if (node.attributes.containsKey("enabled") && !LocalVMLParser.boolAttributeValue(node.attributes["enabled"])) {
            return true
        }
        return false
    }

    private fun asciiLowercased(s: String): String {
        val out = StringBuilder(s.length)
        for (ch in s) {
            if (ch in 'A'..'Z') out.append((ch.code + 0x20).toChar()) else out.append(ch)
        }
        return out.toString()
    }

    // MARK: - Phase 2 var() and attr() Substitution (§8)

    private sealed class ExpansionOutcome {
        data class Success(val text: String) : ExpansionOutcome()
        data class Invalid(val reason: String) : ExpansionOutcome()
        data class BudgetExceeded(val reason: String) : ExpansionOutcome()
    }

    private class ExpansionBudget(var totalBytes: Int = 0)

    private fun expandStatement(
        rawStatement: String,
        customProperties: Map<String, String>,
        node: FlatNode,
        diagnostics: MutableList<VSSDiagnostic>,
    ): String? {
        if (!mightContainSubstitutionFunction(rawStatement)) {
            if (rawStatement.toByteArray(Charsets.UTF_8).size > LocalVSSLimits.maxVarExpandedBytes) {
                diagnostics.add(
                    VSSDiagnostic(
                        message = "VSS modifier statement exceeded maximum length (${LocalVSSLimits.maxVarExpandedBytes} bytes); skipping.",
                    ),
                )
                return null
            }
            return rawStatement
        }

        val budget = ExpansionBudget(0)
        val activeVars = HashSet<String>()
        return when (val outcome = expandText(rawStatement, customProperties, node, activeVars, 0, budget)) {
            is ExpansionOutcome.Success -> outcome.text.trim().takeIf { it.isNotEmpty() }
            is ExpansionOutcome.Invalid -> {
                diagnostics.add(VSSDiagnostic(message = outcome.reason))
                null
            }

            is ExpansionOutcome.BudgetExceeded -> {
                diagnostics.add(VSSDiagnostic(message = outcome.reason))
                null
            }
        }
    }

    private fun mightContainSubstitutionFunction(s: String): Boolean {
        val lower = asciiLowercased(s)
        return lower.contains("var(") || lower.contains("attr(")
    }

    private fun expandText(
        input: String,
        customProperties: Map<String, String>,
        node: FlatNode,
        activeVars: MutableSet<String>,
        depth: Int,
        budget: ExpansionBudget,
    ): ExpansionOutcome {
        if (depth > LocalVSSLimits.maxVarExpansionDepth) {
            return ExpansionOutcome.BudgetExceeded(
                "Exceeded maximum var()/attr() substitution depth (${LocalVSSLimits.maxVarExpansionDepth}); skipping statement.",
            )
        }

        val count = input.length
        val output = StringBuilder(minOf(count, 256))
        var i = 0
        var activeQuote: Char? = null

        fun appendCharAt(pos: Int): Int {
            val ch = input[pos]
            if (ch.isHighSurrogate() && pos + 1 < count && input[pos + 1].isLowSurrogate()) {
                budget.totalBytes += 4
                if (budget.totalBytes > LocalVSSLimits.maxVarExpandedBytes) return -1
                output.append(ch).append(input[pos + 1])
                return 2
            }
            val code = ch.code
            val bytes = when {
                code < 0x80 -> 1
                code < 0x800 -> 2
                else -> 3
            }
            budget.totalBytes += bytes
            if (budget.totalBytes > LocalVSSLimits.maxVarExpandedBytes) return -1
            output.append(ch)
            return 1
        }

        while (i < count) {
            val ch = input[i]
            val quote = activeQuote
            if (quote != null) {
                val step = appendCharAt(i)
                if (step < 0) {
                    return ExpansionOutcome.BudgetExceeded(
                        "Exceeded maximum expanded modifier length (${LocalVSSLimits.maxVarExpandedBytes} bytes); skipping statement.",
                    )
                }
                if (ch == '\\' && i + step < count) {
                    i += step
                    val escStep = appendCharAt(i)
                    if (escStep < 0) {
                        return ExpansionOutcome.BudgetExceeded(
                            "Exceeded maximum expanded modifier length (${LocalVSSLimits.maxVarExpandedBytes} bytes); skipping statement.",
                        )
                    }
                    i += escStep
                    continue
                }
                if (ch == quote) activeQuote = null
                i += step
                continue
            }

            if (ch == '"' || ch == '\'') {
                activeQuote = ch
                val step = appendCharAt(i)
                if (step < 0) {
                    return ExpansionOutcome.BudgetExceeded(
                        "Exceeded maximum expanded modifier length (${LocalVSSLimits.maxVarExpandedBytes} bytes); skipping statement.",
                    )
                }
                i += step
                continue
            }

            val prevIsIdent = i > 0 && LocalVSSParser.isIdentChar(input[i - 1])
            if (!prevIsIdent) {
                if (input.regionMatches(i, "var(", 0, 4, ignoreCase = true)) {
                    val span = extractBalancedParenSpan(input, i + 3)
                        ?: return ExpansionOutcome.Invalid("Unclosed var(...) call in VSS modifier statement; skipping.")
                    when (
                        val sub = resolveVarCall(
                            inner = span.first,
                            customProperties = customProperties,
                            node = node,
                            activeVars = activeVars,
                            depth = depth + 1,
                            budget = budget,
                        )
                    ) {
                        is ExpansionOutcome.Success -> {
                            output.append(sub.text)
                            i = span.second
                            continue
                        }

                        is ExpansionOutcome.Invalid,
                        is ExpansionOutcome.BudgetExceeded,
                        -> return sub
                    }
                }

                if (input.regionMatches(i, "attr(", 0, 5, ignoreCase = true)) {
                    val span = extractBalancedParenSpan(input, i + 4)
                        ?: return ExpansionOutcome.Invalid("Unclosed attr(...) call in VSS modifier statement; skipping.")
                    when (
                        val sub = resolveAttrCall(
                            inner = span.first,
                            customProperties = customProperties,
                            node = node,
                            activeVars = activeVars,
                            depth = depth + 1,
                            budget = budget,
                        )
                    ) {
                        is ExpansionOutcome.Success -> {
                            output.append(sub.text)
                            i = span.second
                            continue
                        }

                        is ExpansionOutcome.Invalid,
                        is ExpansionOutcome.BudgetExceeded,
                        -> return sub
                    }
                }
            }

            val step = appendCharAt(i)
            if (step < 0) {
                return ExpansionOutcome.BudgetExceeded(
                    "Exceeded maximum expanded modifier length (${LocalVSSLimits.maxVarExpandedBytes} bytes); skipping statement.",
                )
            }
            i += step
        }

        return ExpansionOutcome.Success(output.toString())
    }

    private fun resolveVarCall(
        inner: String,
        customProperties: Map<String, String>,
        node: FlatNode,
        activeVars: MutableSet<String>,
        depth: Int,
        budget: ExpansionBudget,
    ): ExpansionOutcome {
        if (depth > LocalVSSLimits.maxVarExpansionDepth) {
            return ExpansionOutcome.BudgetExceeded(
                "Exceeded maximum var() substitution depth (${LocalVSSLimits.maxVarExpansionDepth}); skipping statement.",
            )
        }

        val (rawName, fallback) = splitFirstTopLevelComma(inner)
        val propName = rawName.trim()
        if (!isValidCustomPropertyName(propName)) {
            return ExpansionOutcome.Invalid("Invalid custom property name '$propName' in var(); skipping statement.")
        }

        val rawValue = customProperties[propName]
        if (rawValue != null && propName !in activeVars) {
            activeVars.add(propName)
            val savedBytes = budget.totalBytes
            val subResult = expandText(rawValue, customProperties, node, activeVars, depth, budget)
            activeVars.remove(propName)

            return when (subResult) {
                is ExpansionOutcome.Success,
                is ExpansionOutcome.BudgetExceeded,
                -> subResult

                is ExpansionOutcome.Invalid -> {
                    if (fallback != null) {
                        budget.totalBytes = savedBytes
                        expandText(fallback.trim(), customProperties, node, activeVars, depth, budget)
                    } else {
                        subResult
                    }
                }
            }
        }

        if (fallback != null) {
            return expandText(fallback.trim(), customProperties, node, activeVars, depth, budget)
        }

        if (propName in activeVars) {
            return ExpansionOutcome.Invalid(
                "Detected cyclic custom property reference 'var($propName)' without fallback; skipping statement.",
            )
        }
        return ExpansionOutcome.Invalid(
            "Unresolved custom property 'var($propName)' without fallback; skipping statement.",
        )
    }

    private fun resolveAttrCall(
        inner: String,
        customProperties: Map<String, String>,
        node: FlatNode,
        activeVars: MutableSet<String>,
        depth: Int,
        budget: ExpansionBudget,
    ): ExpansionOutcome {
        if (depth > LocalVSSLimits.maxVarExpansionDepth) {
            return ExpansionOutcome.BudgetExceeded(
                "Exceeded maximum attr() substitution depth (${LocalVSSLimits.maxVarExpansionDepth}); skipping statement.",
            )
        }

        val (headPart, fallback) = splitFirstTopLevelComma(inner)
        val trimmedHead = headPart.trim()
        val parsedHeader = parseAttrHeader(trimmedHead)
            ?: return ExpansionOutcome.Invalid("Invalid attr($trimmedHead) syntax; skipping statement.")

        val (attrName, attrType) = parsedHeader
        val rawAttrValue = node.attributes[attrName]
        if (rawAttrValue != null) {
            val serialized = validateAndSerializeAttrValue(rawAttrValue, attrType)
            if (serialized != null) {
                budget.totalBytes += serialized.toByteArray(Charsets.UTF_8).size
                if (budget.totalBytes > LocalVSSLimits.maxVarExpandedBytes) {
                    return ExpansionOutcome.BudgetExceeded(
                        "Exceeded maximum expanded modifier length (${LocalVSSLimits.maxVarExpandedBytes} bytes); skipping statement.",
                    )
                }
                return ExpansionOutcome.Success(serialized)
            }
        }

        if (fallback != null) {
            return expandText(fallback.trim(), customProperties, node, activeVars, depth, budget)
        }

        return ExpansionOutcome.Invalid(
            "Missing or invalid DOM attribute '$attrName' for attr() without fallback; skipping statement.",
        )
    }

    private enum class VSSAttrType(val token: String) {
        STRING("<string>"),
        NUMBER("<number>"),
        INTEGER("<integer>"),
        LENGTH("<length>"),
        COLOR("<color>"),
        ANGLE("<angle>"),
        URL("<url>"),
        BOOLEAN("<boolean>"),
        IDENT("<ident>"),
        ANY_TOKEN("*");

        companion object {
            fun fromToken(raw: String): VSSAttrType? = entries.firstOrNull { it.token == raw }
        }
    }

    private fun parseAttrHeader(head: String): Pair<String, VSSAttrType>? {
        if (head.isEmpty()) return null
        val count = head.length
        var i = 0
        while (i < count && !head[i].isWhitespace() && head[i] != '(' && head[i] != ')') {
            i += 1
        }
        if (i == 0) return null
        val attrName = head.substring(0, i)
        if (!attrName.all { isAttrNameChar(it) }) return null

        while (i < count && head[i].isWhitespace()) i += 1
        if (i == count) return attrName to VSSAttrType.STRING

        val remaining = head.substring(i)
        val lowerRem = asciiLowercased(remaining)
        if (!lowerRem.startsWith("type(") || !remaining.endsWith(")")) return null
        val typeInner = remaining.substring(5, remaining.length - 1).trim().lowercase()
        val attrType = VSSAttrType.fromToken(typeInner) ?: return null
        return attrName to attrType
    }

    private fun validateAndSerializeAttrValue(raw: String, type: VSSAttrType): String? {
        return when (type) {
            VSSAttrType.STRING -> quoteEscapedStringLiteral(raw)

            VSSAttrType.NUMBER -> {
                val trimmed = raw.trim()
                if (VSSMediaEvaluator.parseFiniteDecimal(trimmed) != null) trimmed else null
            }

            VSSAttrType.INTEGER -> {
                val trimmed = raw.trim()
                if (trimmed.isEmpty()) return null
                val digits = if (trimmed[0] == '+' || trimmed[0] == '-') trimmed.substring(1) else trimmed
                if (digits.isEmpty() || !digits.all { it in '0'..'9' }) return null
                if (trimmed.toLongOrNull() != null) trimmed else null
            }

            VSSAttrType.LENGTH -> {
                val trimmed = raw.trim()
                if (trimmed.isEmpty()) return null
                if (trimmed == "0" || trimmed == "+0" || trimmed == "-0") return trimmed
                val lower = asciiLowercased(trimmed)
                val lengthUnits = listOf(
                    "vmin", "vmax", "rem", "px", "pt", "dp", "sp", "em", "vw", "vh",
                    "cm", "mm", "in", "pc", "ch", "ex", "q",
                )
                for (unit in lengthUnits) {
                    if (lower.endsWith(unit)) {
                        val numPart = trimmed.substring(0, trimmed.length - unit.length)
                        if (VSSMediaEvaluator.parseFiniteDecimal(numPart) != null) return trimmed
                        return null
                    }
                }
                null
            }

            VSSAttrType.ANGLE -> {
                val trimmed = raw.trim()
                if (trimmed.isEmpty()) return null
                if (trimmed == "0" || trimmed == "+0" || trimmed == "-0") return trimmed
                val lower = asciiLowercased(trimmed)
                for (unit in listOf("grad", "turn", "deg", "rad")) {
                    if (lower.endsWith(unit)) {
                        val numPart = trimmed.substring(0, trimmed.length - unit.length)
                        if (VSSMediaEvaluator.parseFiniteDecimal(numPart) != null) return trimmed
                        return null
                    }
                }
                null
            }

            VSSAttrType.COLOR -> {
                val trimmed = raw.trim()
                if (isValidColorToken(trimmed)) trimmed else null
            }

            VSSAttrType.URL -> {
                var candidate = raw.trim()
                if (candidate.isEmpty()) return null
                val lower = asciiLowercased(candidate)
                if (lower.startsWith("url(") && candidate.endsWith(")")) {
                    candidate = candidate.substring(4, candidate.length - 1).trim()
                    if (candidate.length >= 2 &&
                        (candidate.first() == '"' || candidate.first() == '\'') &&
                        candidate.first() == candidate.last()
                    ) {
                        candidate = candidate.substring(1, candidate.length - 1)
                    }
                }
                if (candidate.isEmpty() ||
                    candidate.any { it.isWhitespace() } ||
                    LocalVSSParser.resolveAndSanitizeURL(candidate, baseURL = null, allowDataScheme = true) == null
                ) {
                    return null
                }
                "url(${quoteEscapedStringLiteral(candidate)})"
            }

            VSSAttrType.BOOLEAN -> when (asciiLowercased(raw.trim())) {
                "true" -> "true"
                "false" -> "false"
                else -> null
            }

            VSSAttrType.IDENT -> {
                val trimmed = raw.trim()
                if (isValidSingleIdent(trimmed)) trimmed else null
            }

            VSSAttrType.ANY_TOKEN -> {
                val trimmed = raw.trim()
                if (trimmed.isNotEmpty() && isBalancedInjectionSafeTokenSequence(trimmed)) trimmed else null
            }
        }
    }

    private fun quoteEscapedStringLiteral(value: String): String {
        val out = StringBuilder(value.length + 2)
        out.append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> out.append("\\\\")
                '"' -> out.append("\\\"")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else -> out.append(ch)
            }
        }
        out.append('"')
        return out.toString()
    }

    private fun isValidColorToken(s: String): Boolean {
        if (s.isEmpty() || !isBalancedInjectionSafeTokenSequence(s)) return false

        // 1. Hex color: #RGB, #RGBA, #RRGGBB, #RRGGBBAA
        if (s.startsWith("#")) {
            val hex = s.substring(1)
            if (hex.length != 3 && hex.length != 4 && hex.length != 6 && hex.length != 8) return false
            return hex.all { (it in '0'..'9') || (it in 'A'..'F') || (it in 'a'..'f') }
        }

        // 2. Dialect dot-enum token (e.g., `.blue`, `.primary`, `.blue.opacity(0.5)`).
        if (s.startsWith(".")) {
            val rest = s.substring(1)
            val first = rest.firstOrNull() ?: return false
            if (first !in 'a'..'z' && first !in 'A'..'Z' && first != '_') return false
            return hasNoTopLevelWhitespace(rest)
        }

        // 3. Jetpack Compose Color token (e.g., `Color.Red`, `Color.Blue.copy(alpha = 0.5f)`).
        if (s.startsWith("Color.")) {
            val rest = s.substring(6)
            val first = rest.firstOrNull() ?: return false
            if (first !in 'a'..'z' && first !in 'A'..'Z' && first != '_') return false
            return hasNoTopLevelWhitespace(rest)
        }

        val lower = asciiLowercased(s)

        // 4. CSS / Compose color functions: rgb(...), rgba(...), Color(0xFF...), hsl(...), oklch(...), etc.
        val colorFunctions = listOf(
            "rgb(", "rgba(", "hsl(", "hsla(", "hwb(",
            "lab(", "lch(", "oklab(", "oklch(", "color(", "color-mix(", "light-dark(",
        )
        for (fn in colorFunctions) {
            if (lower.startsWith(fn) && lower.endsWith(")") && s.length > fn.length + 1) {
                return true
            }
        }

        // 5. CSS Color 4 named colors + semantic keywords.
        return lower in CSS_NAMED_COLORS
    }

    private fun hasNoTopLevelWhitespace(s: String): Boolean {
        var parenDepth = 0
        for (ch in s) {
            when {
                ch == '(' -> parenDepth += 1
                ch == ')' && parenDepth > 0 -> parenDepth -= 1
                parenDepth == 0 && ch.isWhitespace() -> return false
            }
        }
        return true
    }

    private val CSS_NAMED_COLORS = setOf(
        "aliceblue", "antiquewhite", "aqua", "aquamarine", "azure", "beige", "bisque", "black",
        "blanchedalmond", "blue", "blueviolet", "brown", "burlywood", "cadetblue", "chartreuse",
        "chocolate", "coral", "cornflowerblue", "cornsilk", "crimson", "cyan", "darkblue",
        "darkcyan", "darkgoldenrod", "darkgray", "darkgreen", "darkgrey", "darkkhaki",
        "darkmagenta", "darkolivegreen", "darkorange", "darkorchid", "darkred", "darksalmon",
        "darkseagreen", "darkslateblue", "darkslategray", "darkslategrey", "darkturquoise",
        "darkviolet", "deeppink", "deepskyblue", "dimgray", "dimgrey", "dodgerblue", "firebrick",
        "floralwhite", "forestgreen", "fuchsia", "gainsboro", "ghostwhite", "gold", "goldenrod",
        "gray", "green", "greenyellow", "grey", "honeydew", "hotpink", "indianred", "indigo",
        "ivory", "khaki", "lavender", "lavenderblush", "lawngreen", "lemonchiffon", "lightblue",
        "lightcoral", "lightcyan", "lightgoldenrodyellow", "lightgray", "lightgreen", "lightgrey",
        "lightpink", "lightsalmon", "lightseagreen", "lightskyblue", "lightslategray",
        "lightslategrey", "lightsteelblue", "lightyellow", "lime", "limegreen", "linen", "magenta",
        "maroon", "mediumaquamarine", "mediumblue", "mediumorchid", "mediumpurple",
        "mediumseagreen", "mediumslateblue", "mediumspringgreen", "mediumturquoise",
        "mediumvioletred", "midnightblue", "mintcream", "mistyrose", "moccasin", "navajowhite",
        "navy", "oldlace", "olive", "olivedrab", "orange", "orangered", "orchid", "palegoldenrod",
        "palegreen", "paleturquoise", "palevioletred", "papayawhip", "peachpuff", "peru", "pink",
        "plum", "powderblue", "purple", "rebeccapurple", "red", "rosybrown", "royalblue",
        "saddlebrown", "salmon", "sandybrown", "seagreen", "seashell", "sienna", "silver",
        "skyblue", "slateblue", "slategray", "slategrey", "snow", "springgreen", "steelblue",
        "tan", "teal", "thistle", "tomato", "turquoise", "violet", "wheat", "white", "whitesmoke",
        "yellow", "yellowgreen",
        // CSS & platform semantic keywords
        "transparent", "currentcolor", "clear", "mint", "primary", "secondary", "accentcolor",
    )

    private fun isValidSingleIdent(s: String): Boolean {
        if (s.isEmpty()) return false
        var i = 0
        if (s[0] == '-') {
            if (s.length < 2) return false
            i = 1
        }
        if (!LocalVSSParser.isIdentStart(s[i])) return false
        i += 1
        while (i < s.length) {
            if (!LocalVSSParser.isIdentChar(s[i])) return false
            i += 1
        }
        return true
    }

    private fun isBalancedInjectionSafeTokenSequence(s: String): Boolean {
        var parenDepth = 0
        var bracketDepth = 0
        var braceDepth = 0
        var activeQuote: Char? = null
        var i = 0

        while (i < s.length) {
            val c = s[i]
            val quote = activeQuote
            if (quote != null) {
                if (c == '\\' && i + 1 < s.length) {
                    i += 2
                    continue
                }
                if (c == quote) activeQuote = null
                i += 1
                continue
            }
            if (c == '"' || c == '\'') {
                activeQuote = c
                i += 1
                continue
            }
            when (c) {
                '(' -> parenDepth += 1
                ')' -> if (parenDepth == 0) return false else parenDepth -= 1
                '[' -> bracketDepth += 1
                ']' -> if (bracketDepth == 0) return false else bracketDepth -= 1
                '{' -> braceDepth += 1
                '}' -> if (braceDepth == 0) return false else braceDepth -= 1
                ';' -> if (parenDepth == 0 && bracketDepth == 0 && braceDepth == 0) return false
            }
            i += 1
        }

        return parenDepth == 0 && bracketDepth == 0 && braceDepth == 0 && activeQuote == null
    }

    private fun isAttrNameChar(ch: Char): Boolean = LocalVSSParser.isIdentChar(ch) || ch == ':'

    private fun isValidCustomPropertyName(name: String): Boolean {
        if (!name.startsWith("--") || name.length < 3) return false
        for (i in 2 until name.length) {
            if (!LocalVSSParser.isIdentChar(name[i])) return false
        }
        return true
    }

    private fun extractBalancedParenSpan(input: String, openParenIndex: Int): Pair<String, Int>? {
        if (openParenIndex >= input.length || input[openParenIndex] != '(') return null
        var i = openParenIndex + 1
        val start = i
        var depth = 1
        var activeQuote: Char? = null

        while (i < input.length && depth > 0) {
            val c = input[i]
            val quote = activeQuote
            if (quote != null) {
                if (c == '\\' && i + 1 < input.length) {
                    i += 2
                    continue
                }
                if (c == quote) activeQuote = null
                i += 1
                continue
            }
            if (c == '"' || c == '\'') {
                activeQuote = c
                i += 1
                continue
            }
            if (c == '(') {
                depth += 1
            } else if (c == ')') {
                depth -= 1
                if (depth == 0) {
                    return input.substring(start, i) to (i + 1)
                }
            }
            i += 1
        }
        return null
    }

    private fun splitFirstTopLevelComma(input: String): Pair<String, String?> {
        var parenDepth = 0
        var bracketDepth = 0
        var braceDepth = 0
        var activeQuote: Char? = null
        var i = 0

        while (i < input.length) {
            val c = input[i]
            val quote = activeQuote
            if (quote != null) {
                if (c == '\\' && i + 1 < input.length) {
                    i += 2
                    continue
                }
                if (c == quote) activeQuote = null
                i += 1
                continue
            }
            if (c == '"' || c == '\'') {
                activeQuote = c
                i += 1
                continue
            }
            when (c) {
                '(' -> parenDepth += 1
                ')' -> if (parenDepth > 0) parenDepth -= 1
                '[' -> bracketDepth += 1
                ']' -> if (bracketDepth > 0) bracketDepth -= 1
                '{' -> braceDepth += 1
                '}' -> if (braceDepth > 0) braceDepth -= 1
                ',' -> if (parenDepth == 0 && bracketDepth == 0 && braceDepth == 0) {
                    return input.substring(0, i) to input.substring(i + 1)
                }
            }
            i += 1
        }
        return input to null
    }
}
