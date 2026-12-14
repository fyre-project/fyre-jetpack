package dev.fyre.bridge

// MARK: - VSS 1.0 Security & Resource Limits (§2.3)

/** Resource and security bounds enforced by the VSS 1.0 Core parser and engine (§2.3). */
object LocalVSSLimits {
    /** Maximum byte budget per stylesheet source (UTF-8 bytes). */
    const val maxStylesheetBytes: Int = 512_000

    /** Maximum nesting depth for rules, at-rules, and logical selector expressions. */
    const val maxNestingDepth: Int = 64

    /** Maximum `@import` chain depth. */
    const val maxImportDepth: Int = 8

    /** Maximum recursive substitution depth for `var()` / `attr()` fallbacks. */
    const val maxVarExpansionDepth: Int = 32

    /** Maximum expanded UTF-8 byte length for a single resolved modifier statement. */
    const val maxVarExpandedBytes: Int = 4_096
}

// MARK: - Diagnostics

/** Structured warning or informational diagnostic produced during VSS parsing or resolution (§13). */
data class VSSDiagnostic(
    val severity: Severity = Severity.WARNING,
    val message: String,
) {
    enum class Severity(val wireValue: String) {
        INFO("info"),
        WARNING("warning"),
    }
}

// MARK: - Specificity (§5.3)

/** CSS Selectors Level 4 specificity 3-tuple `(A, B, C)` (§5.3). */
data class VSSSpecificity(
    val a: Int,
    val b: Int,
    val c: Int,
) : Comparable<VSSSpecificity> {
    override fun compareTo(other: VSSSpecificity): Int {
        if (a != other.a) return a.compareTo(other.a)
        if (b != other.b) return b.compareTo(other.b)
        return c.compareTo(other.c)
    }

    operator fun plus(other: VSSSpecificity): VSSSpecificity =
        VSSSpecificity(a + other.a, b + other.b, c + other.c)

    companion object {
        val ZERO = VSSSpecificity(0, 0, 0)
    }
}

// MARK: - Selector AST (§5)

enum class VSSAttributeOperator {
    EXISTS,
    EQUALS,
    INCLUDES,
    DASH_MATCH,
    PREFIX,
    SUFFIX,
    SUBSTRING,
}

enum class VSSAttributeCaseSensitivity {
    SENSITIVE,
    INSENSITIVE,
}

data class VSSNthExpression(
    val a: Int,
    val b: Int,
    val ofSelectors: List<VSSComplexSelector>? = null,
) {
    fun matches(oneBasedIndex: Int): Boolean {
        if (oneBasedIndex < 1) return false
        if (a == 0) return oneBasedIndex == b
        val diff = oneBasedIndex.toLong() - b.toLong()
        val aLong = a.toLong()
        if (diff % aLong != 0L) return false
        return (diff / aLong) >= 0L
    }
}

sealed class VSSPseudoClass {
    data object Root : VSSPseudoClass()
    data object FirstChild : VSSPseudoClass()
    data object LastChild : VSSPseudoClass()
    data object OnlyChild : VSSPseudoClass()
    data class NthChild(val expression: VSSNthExpression) : VSSPseudoClass()
    data class NthLastChild(val expression: VSSNthExpression) : VSSPseudoClass()
    data object Empty : VSSPseudoClass()
    data object Hover : VSSPseudoClass()
    data object Active : VSSPseudoClass()
    data object Focus : VSSPseudoClass()
    data object FocusVisible : VSSPseudoClass()
    data object FocusWithin : VSSPseudoClass()
    data object Disabled : VSSPseudoClass()
    data object Enabled : VSSPseudoClass()
    data object Checked : VSSPseudoClass()
    data object Invalid : VSSPseudoClass()
    data object PlaceholderShown : VSSPseudoClass()
    data class IsSelectors(val selectors: List<VSSComplexSelector>) : VSSPseudoClass()
    data class WhereSelectors(val selectors: List<VSSComplexSelector>) : VSSPseudoClass()
    data class NotSelectors(val selectors: List<VSSComplexSelector>) : VSSPseudoClass()
    data class HasSelectors(val selectors: List<VSSRelativeSelector>) : VSSPseudoClass()
}

sealed class VSSPseudoElement {
    data class Slot(val name: String) : VSSPseudoElement()
}

sealed class VSSSimpleSelector {
    data class Type(val tagName: String) : VSSSimpleSelector()
    data object Universal : VSSSimpleSelector()
    data class ClassName(val name: String) : VSSSimpleSelector()
    data class Id(val name: String) : VSSSimpleSelector()
    data class Attribute(
        val name: String,
        val op: VSSAttributeOperator,
        val value: String?,
        val caseSensitivity: VSSAttributeCaseSensitivity,
    ) : VSSSimpleSelector()

    data class PseudoClass(val pseudoClass: VSSPseudoClass) : VSSSimpleSelector()
    data object NestingParent : VSSSimpleSelector()
}

data class VSSCompoundSelector(
    val simples: List<VSSSimpleSelector>,
    val pseudoElement: VSSPseudoElement? = null,
) {
    val specificity: VSSSpecificity
        get() {
            var total = VSSSpecificity.ZERO
            for (simple in simples) {
                when (simple) {
                    is VSSSimpleSelector.Id -> total += VSSSpecificity(1, 0, 0)
                    is VSSSimpleSelector.ClassName,
                    is VSSSimpleSelector.Attribute,
                    -> total += VSSSpecificity(0, 1, 0)

                    is VSSSimpleSelector.Type -> total += VSSSpecificity(0, 0, 1)
                    VSSSimpleSelector.Universal,
                    VSSSimpleSelector.NestingParent,
                    -> Unit

                    is VSSSimpleSelector.PseudoClass -> {
                        when (val pc = simple.pseudoClass) {
                            is VSSPseudoClass.WhereSelectors -> Unit
                            is VSSPseudoClass.IsSelectors -> {
                                pc.selectors.maxOfOrNull { it.specificity }?.let { total += it }
                            }

                            is VSSPseudoClass.NotSelectors -> {
                                pc.selectors.maxOfOrNull { it.specificity }?.let { total += it }
                            }

                            is VSSPseudoClass.HasSelectors -> {
                                pc.selectors.maxOfOrNull { it.specificity }?.let { total += it }
                            }

                            is VSSPseudoClass.NthChild -> {
                                total += VSSSpecificity(0, 1, 0)
                                pc.expression.ofSelectors?.maxOfOrNull { it.specificity }?.let { total += it }
                            }

                            is VSSPseudoClass.NthLastChild -> {
                                total += VSSSpecificity(0, 1, 0)
                                pc.expression.ofSelectors?.maxOfOrNull { it.specificity }?.let { total += it }
                            }

                            else -> total += VSSSpecificity(0, 1, 0)
                        }
                    }
                }
            }
            if (pseudoElement != null) {
                total += VSSSpecificity(0, 0, 1)
            }
            return total
        }
}

enum class VSSCombinator {
    DESCENDANT,
    CHILD,
    NEXT_SIBLING,
    SUBSEQUENT_SIBLING,
}

data class VSSComplexSelectorSegment(
    val combinator: VSSCombinator,
    val compound: VSSCompoundSelector,
)

data class VSSComplexSelector(
    val head: VSSCompoundSelector,
    val tail: List<VSSComplexSelectorSegment> = emptyList(),
) {
    val specificity: VSSSpecificity = run {
        var spec = head.specificity
        for (seg in tail) {
            spec += seg.compound.specificity
        }
        spec
    }

    val rightmostCompound: VSSCompoundSelector
        get() = tail.lastOrNull()?.compound ?: head
}

data class VSSRelativeSelector(
    val leadingCombinator: VSSCombinator,
    val selector: VSSComplexSelector,
) {
    val specificity: VSSSpecificity
        get() = selector.specificity
}

// MARK: - Media Query AST (§9.2)

enum class VSSComparisonOp(val symbol: String) {
    LESS_THAN("<"),
    LESS_THAN_OR_EQUAL("<="),
    GREATER_THAN(">"),
    GREATER_THAN_OR_EQUAL(">="),
    EQUAL("=");

    val flipped: VSSComparisonOp
        get() = when (this) {
            LESS_THAN -> GREATER_THAN
            LESS_THAN_OR_EQUAL -> GREATER_THAN_OR_EQUAL
            GREATER_THAN -> LESS_THAN
            GREATER_THAN_OR_EQUAL -> LESS_THAN_OR_EQUAL
            EQUAL -> EQUAL
        }

    companion object {
        fun fromSymbol(raw: String): VSSComparisonOp? = entries.firstOrNull { it.symbol == raw }
    }
}

data class VSSMediaRangeComparison(
    val op: VSSComparisonOp,
    val value: String,
)

sealed class VSSMediaFeature {
    data class BooleanFeature(val name: String) : VSSMediaFeature()
    data class Exact(val name: String, val value: String) : VSSMediaFeature()
    data class Range(val name: String, val comparisons: List<VSSMediaRangeComparison>) : VSSMediaFeature()
}

sealed class VSSMediaCondition {
    data class Feature(val feature: VSSMediaFeature) : VSSMediaCondition()
    data class Not(val condition: VSSMediaCondition) : VSSMediaCondition()
    data class And(val conditions: List<VSSMediaCondition>) : VSSMediaCondition()
    data class Or(val conditions: List<VSSMediaCondition>) : VSSMediaCondition()
    data object Invalid : VSSMediaCondition()
}

sealed class VSSMediaType {
    data object All : VSSMediaType()
    data object Screen : VSSMediaType()
    data object Print : VSSMediaType()
    data object Speech : VSSMediaType()
    data class Other(val name: String) : VSSMediaType()
}

data class VSSMediaQuery(
    val negated: Boolean = false,
    val mediaType: VSSMediaType? = null,
    val condition: VSSMediaCondition? = null,
    val isInvalid: Boolean = false,
)

data class VSSMediaQueryList(
    val queries: List<VSSMediaQuery>,
    internal val rawSource: String = "",
)

// MARK: - Supports Condition AST (§9.3)

sealed class VSSSupportsCondition {
    data class Element(val tagName: String) : VSSSupportsCondition()
    data class Modifier(
        val name: String,
        val arguments: String?,
        val normalizedQuery: String,
    ) : VSSSupportsCondition()

    data class Not(val condition: VSSSupportsCondition) : VSSSupportsCondition()
    data class And(val conditions: List<VSSSupportsCondition>) : VSSSupportsCondition()
    data class Or(val conditions: List<VSSSupportsCondition>) : VSSSupportsCondition()
    data object Invalid : VSSSupportsCondition()
}

// MARK: - Stylesheet & Rule AST (§6, §9, §10)

sealed class VSSLayerTarget {
    data class Named(val path: List<String>) : VSSLayerTarget()
    data object Anonymous : VSSLayerTarget()
}

data class VSSImportRule(
    val rawURL: String,
    val resolvedURL: String?,
    val layer: VSSLayerTarget? = null,
    val supportsCondition: VSSSupportsCondition? = null,
    val mediaQuery: VSSMediaQueryList? = null,
)

data class VSSCustomPropertyDeclaration(
    val name: String,
    val value: String,
)

sealed class VSSRuleStatement {
    data object Reset : VSSRuleStatement()
    data class Modifier(val statement: String) : VSSRuleStatement()
}

data class VSSStyleRule(
    val selectors: List<VSSComplexSelector>,
    val customProperties: List<VSSCustomPropertyDeclaration> = emptyList(),
    val statements: List<VSSRuleStatement> = emptyList(),
)

sealed class VSSStylesheetItem {
    data class ImportRule(val rule: VSSImportRule) : VSSStylesheetItem()
    data class LayerStatement(val names: List<List<String>>) : VSSStylesheetItem()
    data class LayerBlock(val target: VSSLayerTarget, val items: List<VSSStylesheetItem>) : VSSStylesheetItem()
    data class MediaBlock(val query: VSSMediaQueryList, val items: List<VSSStylesheetItem>) : VSSStylesheetItem()
    data class SupportsBlock(val condition: VSSSupportsCondition, val items: List<VSSStylesheetItem>) : VSSStylesheetItem()
    data class FontFace(val payload: FyreFontFacePayload) : VSSStylesheetItem()
    data class StyleRule(val rule: VSSStyleRule) : VSSStylesheetItem()
}

data class VSSParsedStylesheet(
    val items: List<VSSStylesheetItem> = emptyList(),
    val fontFaces: List<FyreFontFacePayload> = emptyList(),
    val diagnostics: List<VSSDiagnostic> = emptyList(),
)

data class VSSInlineStyleResult(
    val customProperties: List<VSSCustomPropertyDeclaration>,
    val statements: List<VSSRuleStatement>,
    val diagnostics: List<VSSDiagnostic>,
)

// MARK: - Framework-Agnostic VSS 1.0 Core Parser (JNI-Backed by Zig `crane-mock`)

/**
 * Framework-agnostic parser for View Style Sheets (VSS) 1.0 Core delegating comment stripping,
 * URL scheme sanitization, inline style parsing, and stylesheet validation/font-face extraction
 * to the shared Zig `crane-mock` engine via JNI.
 */
object LocalVSSParser {
    /** Parses a complete VSS 1.0 stylesheet source via Zig `crane-mock`. */
    fun parse(source: String, baseURL: String? = null): VSSParsedStylesheet {
        val wireBytes = NativeCraneMock.nativeVssParse(source.toByteArray(Charsets.UTF_8), baseURL)
            ?: return VSSParsedStylesheet()
        val summary = CraneWireCodec.decodeVssParsedSummary(wireBytes)
        val items = if (summary.itemCount == 0) {
            emptyList()
        } else {
            extractTopLevelItems(stripBOMAndComments(source), baseURL)
        }
        return VSSParsedStylesheet(
            items = items,
            fontFaces = summary.fontFaces,
            diagnostics = summary.diagnostics,
        )
    }

    /**
     * Parses an inline `style="..."` attribute into custom property declarations, `reset;`
     * directives, and ordered opaque modifier statements (§7.1) via Zig `crane-mock`.
     */
    fun parseInlineStyle(rawStyle: String): VSSInlineStyleResult {
        val wireBytes = NativeCraneMock.nativeVssParseInlineStyle(rawStyle.toByteArray(Charsets.UTF_8))
            ?: return VSSInlineStyleResult(emptyList(), emptyList(), emptyList())
        return CraneWireCodec.decodeVssInlineStyleResult(wireBytes)
    }

    /**
     * Strips an optional leading UTF-8 BOM and all block comments outside quoted strings (§4)
     * via Zig `crane-mock`.
     */
    fun stripBOMAndComments(source: String): String {
        val cleaned = NativeCraneMock.nativeVssStripComments(source.toByteArray(Charsets.UTF_8))
            ?: return source
        return String(cleaned, Charsets.UTF_8)
    }

    /**
     * Resolves [rawURL] against [baseURL] while enforcing VSS §2.3 URL scheme sanitization
     * via Zig `crane-mock`.
     */
    fun resolveAndSanitizeURL(
        rawURL: String,
        baseURL: String? = null,
        allowDataScheme: Boolean = false,
    ): String? {
        val trimmed = rawURL.trim()
        if (trimmed.isEmpty()) return null
        for (ch in trimmed) {
            if (ch.code < 0x20 || ch.code == 0x7F) return null
        }
        val lower = trimmed.lowercase()
        if (lower.startsWith("data:")) {
            if (!allowDataScheme) return null
            if (lower.startsWith("data:text/html") || lower.startsWith("data:image/svg+xml")) return null
        }
        return NativeCraneMock.nativeVssResolveUrlEx(rawURL, baseURL, allowDataScheme)
    }

    /** Wraps a CSS Media Queries Level 4/5 query list for native evaluation by [VSSMediaEvaluator]. */
    fun parseMediaQueryList(source: String): VSSMediaQueryList =
        VSSMediaQueryList(queries = emptyList(), rawSource = source)

    // MARK: - Lightweight Top-Level Item Extractor (backed by nativeVssResolveUrl & nativeVssParseInlineStyle)

    internal fun extractImportURLs(source: String, baseURL: String?): List<String> {
        val cleaned = stripBOMAndComments(source)
        val urls = mutableListOf<String>()
        val items = extractTopLevelItems(cleaned, baseURL)
        for (item in items) {
            if (item is VSSStylesheetItem.ImportRule) {
                item.rule.resolvedURL?.let { urls.add(it) }
            }
        }
        return urls
    }

    private fun extractTopLevelItems(
        cleaned: String,
        baseURL: String?,
        depth: Int = 0,
    ): List<VSSStylesheetItem> {
        if (depth >= LocalVSSLimits.maxNestingDepth) return emptyList()
        val items = mutableListOf<VSSStylesheetItem>()
        val n = cleaned.length
        var i = 0
        var canAcceptImport = true

        fun skipWs() {
            while (i < n && (cleaned[i] == ' ' || cleaned[i] == '\t' || cleaned[i] == '\n' || cleaned[i] == '\r' || cleaned[i] == '\u000C')) {
                i += 1
            }
        }

        fun readBalancedBlock(): String {
            if (i >= n || cleaned[i] != '{') return ""
            i += 1 // consume '{'
            val start = i
            var depth = 1
            var quote: Char? = null
            while (i < n && depth > 0) {
                val ch = cleaned[i]
                val q = quote
                if (q != null) {
                    if (ch == '\\' && i + 1 < n) {
                        i += 2
                        continue
                    }
                    if (ch == q) quote = null
                } else {
                    when (ch) {
                        '"', '\'' -> quote = ch
                        '{' -> depth += 1
                        '}' -> {
                            depth -= 1
                            if (depth == 0) {
                                val content = cleaned.substring(start, i)
                                i += 1
                                return content
                            }
                        }
                    }
                }
                i += 1
            }
            return cleaned.substring(start, i)
        }

        fun readUntilSemicolonOrBrace(): String {
            val start = i
            var parenDepth = 0
            var bracketDepth = 0
            var quote: Char? = null
            while (i < n) {
                val ch = cleaned[i]
                val q = quote
                if (q != null) {
                    if (ch == '\\' && i + 1 < n) {
                        i += 2
                        continue
                    }
                    if (ch == q) quote = null
                } else {
                    when (ch) {
                        '"', '\'' -> quote = ch
                        '(' -> parenDepth += 1
                        ')' -> if (parenDepth > 0) parenDepth -= 1
                        '[' -> bracketDepth += 1
                        ']' -> if (bracketDepth > 0) bracketDepth -= 1
                        ';', '{' -> if (parenDepth == 0 && bracketDepth == 0) {
                            return cleaned.substring(start, i)
                        }
                    }
                }
                i += 1
            }
            return cleaned.substring(start, i)
        }

        while (i < n) {
            skipWs()
            if (i >= n) break
            val ch = cleaned[i]
            if (ch == ';' || ch == '}') {
                i += 1
                continue
            }

            if (ch == '@') {
                i += 1
                val nameStart = i
                while (i < n && (cleaned[i].isLetterOrDigit() || cleaned[i] == '-' || cleaned[i] == '_')) {
                    i += 1
                }
                val atName = cleaned.substring(nameStart, i).lowercase()
                val prelude = readUntilSemicolonOrBrace().trim()
                val hasBlock = i < n && cleaned[i] == '{'
                val blockBody = if (hasBlock) {
                    readBalancedBlock()
                } else {
                    if (i < n && cleaned[i] == ';') i += 1
                    null
                }

                when (atName) {
                    "charset" -> Unit
                    "import" -> {
                        if (!hasBlock && canAcceptImport) {
                            val rawUrl = extractFirstImportTarget(prelude)
                            if (rawUrl != null) {
                                val resolved = resolveAndSanitizeURL(rawUrl, baseURL, allowDataScheme = false)
                                if (resolved != null) {
                                    items.add(
                                        VSSStylesheetItem.ImportRule(
                                            VSSImportRule(rawURL = rawUrl, resolvedURL = resolved),
                                        ),
                                    )
                                }
                            }
                        }
                    }

                    "layer" -> {
                        if (!hasBlock) {
                            val names = prelude.split(',')
                                .map { seg -> seg.trim().split('.').map { it.trim() }.filter { it.isNotEmpty() } }
                                .filter { it.isNotEmpty() }
                            if (names.isNotEmpty()) {
                                items.add(VSSStylesheetItem.LayerStatement(names))
                            }
                        } else {
                            canAcceptImport = false
                            val body = blockBody.orEmpty()
                            if (depth + 1 < LocalVSSLimits.maxNestingDepth &&
                                !exceedsBlockNestingDepth(body, LocalVSSLimits.maxNestingDepth - depth - 1)
                            ) {
                                val target = if (prelude.isEmpty()) {
                                    VSSLayerTarget.Anonymous
                                } else {
                                    VSSLayerTarget.Named(prelude.split('.').map { it.trim() }.filter { it.isNotEmpty() })
                                }
                                items.add(
                                    VSSStylesheetItem.LayerBlock(
                                        target = target,
                                        items = extractTopLevelItems(body, baseURL, depth + 1),
                                    ),
                                )
                            }
                        }
                    }

                    "media" -> {
                        canAcceptImport = false
                        val body = blockBody.orEmpty()
                        if (hasBlock &&
                            depth + 1 < LocalVSSLimits.maxNestingDepth &&
                            !exceedsBlockNestingDepth(body, LocalVSSLimits.maxNestingDepth - depth - 1)
                        ) {
                            items.add(
                                VSSStylesheetItem.MediaBlock(
                                    query = parseMediaQueryList(prelude),
                                    items = extractTopLevelItems(body, baseURL, depth + 1),
                                ),
                            )
                        }
                    }

                    "supports" -> {
                        canAcceptImport = false
                        val body = blockBody.orEmpty()
                        if (hasBlock &&
                            depth + 1 < LocalVSSLimits.maxNestingDepth &&
                            !exceedsBlockNestingDepth(body, LocalVSSLimits.maxNestingDepth - depth - 1)
                        ) {
                            items.add(
                                VSSStylesheetItem.SupportsBlock(
                                    condition = parseSupportsCondition(prelude),
                                    items = extractTopLevelItems(body, baseURL, depth + 1),
                                ),
                            )
                        }
                    }

                    else -> {
                        canAcceptImport = false
                    }
                }
                continue
            }

            canAcceptImport = false
            val selectorPrelude = readUntilSemicolonOrBrace().trim()
            if (i < n && cleaned[i] == '{') {
                val body = readBalancedBlock()
                if (selectorPrelude.isNotEmpty() && !exceedsBlockNestingDepth(body, LocalVSSLimits.maxNestingDepth - 1)) {
                    val inline = parseInlineStyle(body)
                    val simpleSel = VSSComplexSelector(
                        head = VSSCompoundSelector(listOf(VSSSimpleSelector.Type(selectorPrelude))),
                    )
                    items.add(
                        VSSStylesheetItem.StyleRule(
                            VSSStyleRule(
                                selectors = listOf(simpleSel),
                                customProperties = inline.customProperties,
                                statements = inline.statements,
                            ),
                        ),
                    )
                }
            } else if (i < n && cleaned[i] == ';') {
                i += 1
            }
        }

        return items
    }

    private fun exceedsBlockNestingDepth(body: String, maxAllowed: Int): Boolean {
        var depth = 0
        var quote: Char? = null
        var idx = 0
        while (idx < body.length) {
            val ch = body[idx]
            val q = quote
            if (q != null) {
                if (ch == '\\' && idx + 1 < body.length) {
                    idx += 2
                    continue
                }
                if (ch == q) quote = null
            } else {
                when (ch) {
                    '"', '\'' -> quote = ch
                    '{' -> {
                        depth += 1
                        if (depth > maxAllowed) return true
                    }

                    '}' -> if (depth > 0) depth -= 1
                }
            }
            idx += 1
        }
        return false
    }

    private fun extractFirstImportTarget(prelude: String): String? {
        val s = prelude.trim()
        if (s.isEmpty()) return null
        if (s.startsWith("\"") || s.startsWith("'")) {
            val quote = s[0]
            val sb = StringBuilder()
            var idx = 1
            while (idx < s.length) {
                val ch = s[idx]
                if (ch == '\\' && idx + 1 < s.length) {
                    sb.append(s[idx + 1])
                    idx += 2
                    continue
                }
                if (ch == quote) return sb.toString()
                sb.append(ch)
                idx += 1
            }
            return null
        }
        if (s.startsWith("url(", ignoreCase = true)) {
            var idx = 4
            while (idx < s.length && s[idx].isWhitespace()) idx += 1
            if (idx >= s.length) return null
            if (s[idx] == '"' || s[idx] == '\'') {
                val quote = s[idx]
                idx += 1
                val sb = StringBuilder()
                while (idx < s.length) {
                    val ch = s[idx]
                    if (ch == '\\' && idx + 1 < s.length) {
                        sb.append(s[idx + 1])
                        idx += 2
                        continue
                    }
                    if (ch == quote) {
                        idx += 1
                        while (idx < s.length && s[idx].isWhitespace()) idx += 1
                        return if (idx < s.length && s[idx] == ')') sb.toString() else null
                    }
                    sb.append(ch)
                    idx += 1
                }
                return null
            }
            val close = s.indexOf(')', startIndex = idx)
            if (close < 0) return null
            return s.substring(idx, close).trim().ifEmpty { null }
        }
        return null
    }

    /** Parses a VSS `@supports` condition supporting `not`, `and`, `or`, `element(...)`, and modifier calls. */
    fun parseSupportsCondition(source: String, depth: Int = 0): VSSSupportsCondition {
        if (depth >= LocalVSSLimits.maxNestingDepth) return VSSSupportsCondition.Invalid
        val trimmed = stripOuterParens(source.trim()) ?: return VSSSupportsCondition.Invalid
        if (trimmed.isEmpty()) return VSSSupportsCondition.Invalid

        // Top-level `or` / `and` splitting outside parentheses and quotes.
        val orParts = splitTopLevelKeyword(trimmed, "or")
        if (orParts.size > 1) {
            return VSSSupportsCondition.Or(orParts.map { parseSupportsCondition(it, depth + 1) })
        }
        val andParts = splitTopLevelKeyword(trimmed, "and")
        if (andParts.size > 1) {
            return VSSSupportsCondition.And(andParts.map { parseSupportsCondition(it, depth + 1) })
        }

        if (trimmed.length > 4 && trimmed.startsWith("not", ignoreCase = true) && trimmed[3].isWhitespace()) {
            val rest = trimmed.substring(3).trim()
            if (rest.isEmpty()) return VSSSupportsCondition.Invalid
            return VSSSupportsCondition.Not(parseSupportsCondition(rest, depth + 1))
        }

        val openParen = trimmed.indexOf('(')
        if (openParen > 0 && trimmed.endsWith(")")) {
            val fnName = trimmed.substring(0, openParen).trim()
            val inner = trimmed.substring(openParen + 1, trimmed.length - 1).trim()
            if (fnName.equals("element", ignoreCase = true)) {
                return if (inner.isNotEmpty()) VSSSupportsCondition.Element(inner) else VSSSupportsCondition.Invalid
            }
            if (fnName.isNotEmpty() && fnName.all { it.isLetterOrDigit() || it == '_' || it == '-' }) {
                return VSSSupportsCondition.Modifier(
                    name = fnName,
                    arguments = inner,
                    normalizedQuery = "$fnName($inner)",
                )
            }
            return VSSSupportsCondition.Invalid
        }

        if (trimmed.all { it.isLetterOrDigit() || it == '_' || it == '-' }) {
            return VSSSupportsCondition.Modifier(
                name = trimmed,
                arguments = null,
                normalizedQuery = trimmed,
            )
        }
        return VSSSupportsCondition.Invalid
    }

    private fun stripOuterParens(raw: String): String? {
        var s = raw.trim()
        var iterations = 0
        while (s.startsWith("(") && s.endsWith(")")) {
            iterations += 1
            if (iterations > LocalVSSLimits.maxNestingDepth) return null
            var depth = 0
            var quote: Char? = null
            var wrapsWhole = true
            for (idx in s.indices) {
                val ch = s[idx]
                val q = quote
                if (q != null) {
                    if (ch == '\\' && idx + 1 < s.length) continue
                    if (ch == q) quote = null
                } else {
                    when (ch) {
                        '"', '\'' -> quote = ch
                        '(' -> depth += 1
                        ')' -> {
                            depth -= 1
                            if (depth == 0 && idx < s.lastIndex) {
                                wrapsWhole = false
                                break
                            }
                        }
                    }
                }
            }
            if (!wrapsWhole || depth != 0) break
            s = s.substring(1, s.length - 1).trim()
        }
        return s
    }

    private fun splitTopLevelKeyword(input: String, keyword: String): List<String> {
        val parts = mutableListOf<String>()
        var depth = 0
        var quote: Char? = null
        var start = 0
        var i = 0
        val kwLen = keyword.length
        while (i < input.length) {
            val ch = input[i]
            val q = quote
            if (q != null) {
                if (ch == '\\' && i + 1 < input.length) {
                    i += 2
                    continue
                }
                if (ch == q) quote = null
                i += 1
                continue
            }
            when (ch) {
                '"', '\'' -> quote = ch
                '(' -> depth += 1
                ')' -> if (depth > 0) depth -= 1
                else -> if (depth == 0 &&
                    i + kwLen <= input.length &&
                    input.regionMatches(i, keyword, 0, kwLen, ignoreCase = true)
                ) {
                    val beforeOk = i == 0 || input[i - 1].isWhitespace() || input[i - 1] == ')'
                    val afterOk = i + kwLen == input.length || input[i + kwLen].isWhitespace() || input[i + kwLen] == '('
                    if (beforeOk && afterOk) {
                        parts.add(input.substring(start, i).trim())
                        i += kwLen
                        start = i
                        continue
                    }
                }
            }
            i += 1
        }
        parts.add(input.substring(start).trim())
        return parts
    }
}
