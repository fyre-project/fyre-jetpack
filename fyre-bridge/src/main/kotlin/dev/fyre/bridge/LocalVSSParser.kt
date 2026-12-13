package dev.fyre.bridge

import java.net.URI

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

// MARK: - Framework-Agnostic VSS 1.0 Core Parser

/**
 * Framework-agnostic parser for View Style Sheets (VSS) 1.0 Core.
 *
 * Handles outer CSS lexical structure, `@import`, `@layer`, `@media`, `@supports`,
 * `@font-face`, CSS Selectors Level 4 with exact case-sensitive matching, CSS Nesting
 * Level 1 (`&`), and §6.1 statement-level brace disambiguation without hardcoding
 * any UI framework's modifier vocabulary.
 */
object LocalVSSParser {
    /** Parses a complete VSS 1.0 stylesheet source. */
    fun parse(source: String, baseURL: String? = null): VSSParsedStylesheet {
        val byteCount = source.toByteArray(Charsets.UTF_8).size
        if (byteCount > LocalVSSLimits.maxStylesheetBytes) {
            return VSSParsedStylesheet(
                diagnostics = listOf(
                    VSSDiagnostic(
                        severity = VSSDiagnostic.Severity.WARNING,
                        message = "VSS stylesheet exceeded maximum size limit of ${LocalVSSLimits.maxStylesheetBytes} bytes ($byteCount bytes).",
                    ),
                ),
            )
        }

        val cleaned = stripBOMAndComments(source)
        val scanner = Scanner(cleaned, baseURL = baseURL)
        val items = scanner.parseStylesheetBody(
            stopAtClosingBrace = false,
            allowImport = true,
            depth = 0,
        )
        return VSSParsedStylesheet(
            items = items,
            fontFaces = scanner.fontFaces,
            diagnostics = scanner.diagnostics,
        )
    }

    /**
     * Parses an inline `style="..."` attribute into custom property declarations, `reset;`
     * directives, and ordered opaque modifier statements (§7.1).
     */
    fun parseInlineStyle(rawStyle: String): VSSInlineStyleResult {
        val cleaned = stripBOMAndComments(rawStyle)
        val scanner = Scanner(cleaned, baseURL = null)
        return scanner.parseInlineDeclarations()
    }

    /**
     * Strips an optional leading UTF-8 BOM and all block comments outside quoted strings (§4).
     *
     * Unclosed comments run to EOF. Line comments (`//`) are intentionally NOT stripped so
     * unquoted URLs such as `https://example.com/...` remain intact.
     */
    fun stripBOMAndComments(source: String): String {
        val input = if (source.startsWith("\uFEFF")) source.substring(1) else source
        if (!input.contains("/*")) return input

        val output = StringBuilder(input.length)
        val count = input.length
        var i = 0
        var activeQuote: Char? = null

        while (i < count) {
            val ch = input[i]
            val quote = activeQuote
            if (quote != null) {
                output.append(ch)
                if (ch == '\\' && i + 1 < count) {
                    i += 1
                    output.append(input[i])
                } else if (ch == quote) {
                    activeQuote = null
                }
                i += 1
                continue
            }

            if (ch == '"' || ch == '\'') {
                activeQuote = ch
                output.append(ch)
                i += 1
                continue
            }

            if (ch == '/' && i + 1 < count && input[i + 1] == '*') {
                i += 2
                while (i < count) {
                    if (input[i] == '*' && i + 1 < count && input[i + 1] == '/') {
                        i += 2
                        break
                    }
                    i += 1
                }
                // Preserve token separation where a comment occurred.
                output.append(' ')
                continue
            }

            output.append(ch)
            i += 1
        }

        return output.toString()
    }

    /**
     * Resolves [rawURL] against [baseURL] while enforcing VSS §2.3 URL scheme sanitization.
     *
     * Rejects `javascript:`, `vbscript:`, control characters, and remote `file:` URLs.
     */
    fun resolveAndSanitizeURL(
        rawURL: String,
        baseURL: String? = null,
        allowDataScheme: Boolean = false,
    ): String? {
        val trimmed = rawURL.trim()
        if (trimmed.isEmpty()) return null

        // Reject ASCII control characters or embedded newlines/tabs in URLs.
        for (ch in trimmed) {
            if (ch.code < 0x20 || ch.code == 0x7F) {
                return null
            }
        }

        val parsedBase = baseURL?.trim()?.takeIf { it.isNotEmpty() }?.let { raw ->
            runCatching { URI(raw) }.getOrNull()
        }
        val baseScheme = parsedBase?.scheme?.lowercase()

        val explicitScheme = extractExplicitScheme(trimmed)
        if (explicitScheme != null) {
            return when (explicitScheme) {
                "javascript", "vbscript" -> null
                "http", "https" -> normalizeHttpURI(trimmed)
                "data" -> {
                    if (!allowDataScheme) return null
                    if (runCatching { URI(trimmed) }.isFailure) return null
                    trimmed
                }

                "file" -> {
                    if (baseScheme != "file") return null
                    normalizeLocalFileURI(trimmed)
                }

                else -> null
            }
        }

        // Protocol-relative URL (`//host/path`).
        if (trimmed.startsWith("//")) {
            if (baseScheme == "http" || baseScheme == "https") {
                return normalizeHttpURI("$baseScheme:$trimmed")
            }
            return null
        }

        // Relative URL resolution against http/https or file base URL.
        if (parsedBase != null && (baseScheme == "http" || baseScheme == "https")) {
            val baseForResolve = ensureHttpBaseHasPath(parsedBase) ?: return null
            val resolved = runCatching { baseForResolve.resolve(trimmed) }.getOrNull() ?: return null
            val resolvedScheme = resolved.scheme?.lowercase()
            if (resolvedScheme != "http" && resolvedScheme != "https") return null
            return normalizeHttpURI(resolved)
        }

        if (parsedBase != null && baseScheme == "file") {
            val basePath = parsedBase.path?.takeIf { it.isNotEmpty() } ?: "/"
            val resolvedPath = resolveRelativePath(trimmed, basePath)
            return normalizeLocalFileURI("file://$resolvedPath")
        }

        // Path-only resolution (e.g. `baseURL == null`, `about:blank`, or path-only base URL).
        val basePath = if (parsedBase != null && baseScheme != "about") {
            parsedBase.path?.takeIf { it.isNotEmpty() }
        } else {
            null
        }
        val resolvedPath = resolveRelativePath(trimmed, basePath)
        if (runCatching { URI(resolvedPath) }.isFailure) return null
        return resolvedPath
    }

    private fun ensureHttpBaseHasPath(uri: URI): URI? {
        val rawPath = uri.rawPath
        if (!rawPath.isNullOrEmpty()) return uri
        return runCatching {
            URI(uri.scheme, uri.rawAuthority, "/", uri.rawQuery, uri.rawFragment)
        }.getOrNull()
    }

    private fun normalizeHttpURI(raw: String): String? {
        val uri = runCatching { URI(raw) }.getOrNull() ?: return null
        return normalizeHttpURI(uri)
    }

    private fun normalizeHttpURI(uri: URI): String? {
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        val authority = uri.rawAuthority?.takeIf { it.isNotEmpty() } ?: return null
        val rawPath = uri.rawPath ?: ""
        val normalizedPath = if (rawPath.isEmpty()) "" else normalizeDotSegments(rawPath)
        val sb = StringBuilder()
        sb.append(scheme).append("://").append(authority).append(normalizedPath)
        uri.rawQuery?.let { sb.append('?').append(it) }
        uri.rawFragment?.let { sb.append('#').append(it) }
        return sb.toString()
    }

    private fun normalizeLocalFileURI(raw: String): String? {
        val uri = runCatching { URI(raw) }.getOrNull() ?: return null
        if (uri.scheme?.lowercase() != "file") return null
        val host = uri.host?.lowercase()
        if (!host.isNullOrEmpty() && host != "localhost") return null
        val rawPath = uri.rawPath?.takeIf { it.isNotEmpty() } ?: return null
        val normalizedPath = normalizeDotSegments(if (rawPath.startsWith("/")) rawPath else "/$rawPath")
        val sb = StringBuilder("file://")
        if (!host.isNullOrEmpty()) sb.append(host)
        sb.append(normalizedPath)
        uri.rawQuery?.let { sb.append('?').append(it) }
        uri.rawFragment?.let { sb.append('#').append(it) }
        return sb.toString()
    }

    private fun extractExplicitScheme(value: String): String? {
        val colonIdx = value.indexOf(':')
        if (colonIdx <= 0) return null
        val prefix = value.substring(0, colonIdx)
        for (ch in prefix) {
            if (ch == '/' || ch == '?' || ch == '#') return null
        }
        val lower = StringBuilder(prefix.length)
        for (ch in prefix) {
            if (ch == ' ' || ch == '\t') continue
            val isAlpha = (ch in 'A'..'Z') || (ch in 'a'..'z')
            val isDigit = ch in '0'..'9'
            val isExtra = ch == '+' || ch == '-' || ch == '.'
            if (lower.isEmpty()) {
                if (!isAlpha) return null
            } else {
                if (!isAlpha && !isDigit && !isExtra) return null
            }
            lower.append(ch.lowercaseChar())
        }
        return lower.toString().ifEmpty { null }
    }

    private fun resolveRelativePath(raw: String, basePath: String?): String {
        val splitIdx = raw.indexOfFirst { it == '?' || it == '#' }
        val pathPart = if (splitIdx >= 0) raw.substring(0, splitIdx) else raw
        val suffix = if (splitIdx >= 0) raw.substring(splitIdx) else ""

        val combined = when {
            pathPart.startsWith("/") -> pathPart
            !basePath.isNullOrEmpty() -> {
                val lastSlash = basePath.lastIndexOf('/')
                if (lastSlash >= 0) basePath.substring(0, lastSlash + 1) + pathPart else "/$pathPart"
            }

            else -> "/$pathPart"
        }

        val normalized = normalizeDotSegments(combined)
        return (if (normalized.isEmpty()) "/" else normalized) + suffix
    }

    private fun normalizeDotSegments(path: String): String {
        val hadLeadingSlash = path.startsWith("/")
        val hadTrailingSlash = path.length > 1 && (path.endsWith("/") || path.endsWith("/.") || path.endsWith("/.."))
        val segments = ArrayList<String>()
        for (part in path.split('/')) {
            when {
                part.isEmpty() || part == "." -> Unit
                part == ".." -> if (segments.isNotEmpty()) segments.removeAt(segments.lastIndex)
                else -> segments.add(part)
            }
        }
        val joined = (if (hadLeadingSlash) "/" else "") + segments.joinToString("/")
        return if (hadTrailingSlash && joined.isNotEmpty() && !joined.endsWith("/")) "$joined/" else joined
    }

    // MARK: - Standalone Public Sub-Parsers

    /** Parses a comma-separated CSS selector list (exact case-sensitive matching). */
    fun parseSelectorList(
        source: String,
        allowNesting: Boolean = false,
    ): List<VSSComplexSelector>? {
        val parser = SelectorParser(source, allowNesting = allowNesting, allowHas = true, depth = 0)
        return parser.parseComplexSelectorList(forgiving = false)
    }

    /** Parses a CSS Media Queries Level 4/5 query list. */
    fun parseMediaQueryList(source: String): VSSMediaQueryList =
        MediaQueryParser.parseList(source)

    /** Parses a VSS `@supports` condition expression (§9.3). */
    fun parseSupportsCondition(
        source: String,
        allowBareQuery: Boolean = false,
    ): VSSSupportsCondition = SupportsParser.parse(source, allowBareQuery = allowBareQuery, depth = 0)

    // MARK: - Core Stylesheet & Rule Body Scanner

    private class Scanner(
        private val source: String,
        private val baseURL: String?,
    ) {
        private val count: Int = source.length
        private var index: Int = 0
        val fontFaces = mutableListOf<FyreFontFacePayload>()
        val diagnostics = mutableListOf<VSSDiagnostic>()

        val isAtEnd: Boolean get() = index >= count

        fun peek(offset: Int = 0): Char? {
            val pos = index + offset
            return if (pos in 0 until count) source[pos] else null
        }

        fun skipWhitespace() {
            while (index < count && isASCIIWhitespace(source[index])) {
                index += 1
            }
        }

        fun parseStylesheetBody(
            stopAtClosingBrace: Boolean,
            allowImport: Boolean,
            depth: Int,
        ): List<VSSStylesheetItem> {
            val items = mutableListOf<VSSStylesheetItem>()
            var canAcceptImport = allowImport

            while (!isAtEnd) {
                skipWhitespace()
                val ch = peek() ?: break

                if (ch == '}') {
                    if (stopAtClosingBrace) {
                        index += 1
                        break
                    } else {
                        diagnostics.add(VSSDiagnostic(message = "Unexpected '}' at stylesheet top level."))
                        index += 1
                        continue
                    }
                }

                if (ch == ';') {
                    index += 1
                    continue
                }

                if (ch == '@') {
                    val (parsed, nextAllowImport) = parseAtRule(
                        parentSelectors = null,
                        canAcceptImport = canAcceptImport,
                        depth = depth,
                    )
                    canAcceptImport = nextAllowImport
                    if (parsed != null) {
                        items.add(parsed)
                    }
                    continue
                }

                canAcceptImport = false
                val ruleItems = parseQualifiedRule(depth = depth)
                if (ruleItems != null) {
                    items.addAll(ruleItems)
                }
            }

            return items
        }

        private fun parseAtRule(
            parentSelectors: List<VSSComplexSelector>?,
            canAcceptImport: Boolean,
            depth: Int,
        ): Pair<VSSStylesheetItem?, Boolean> {
            if (peek() != '@') return null to canAcceptImport
            index += 1 // consume '@'

            val nameStart = index
            while (index < count && isIdentChar(source[index])) {
                index += 1
            }
            val atName = source.substring(nameStart, index).lowercase()

            return when (atName) {
                "charset" -> {
                    skipUntilStatementEnd()
                    null to canAcceptImport
                }

                "import" -> {
                    val prelude = readBalancedUntil(stopOnSemicolon = true, stopOnOpenBrace = true)
                    if (peek() == '{') {
                        skipBalancedBlock()
                        diagnostics.add(VSSDiagnostic(message = "@import rule cannot contain a block; skipping."))
                        return null to canAcceptImport
                    }
                    if (peek() == ';') index += 1
                    if (parentSelectors != null) {
                        diagnostics.add(VSSDiagnostic(message = "@import is not allowed inside a style rule; ignoring."))
                        return null to canAcceptImport
                    }
                    if (!canAcceptImport) {
                        diagnostics.add(
                            VSSDiagnostic(
                                message = "@import must precede all rules except @charset and empty @layer statements; ignoring.",
                            ),
                        )
                        return null to canAcceptImport
                    }
                    parseImportPrelude(prelude) to canAcceptImport
                }

                "layer" -> {
                    val prelude = readBalancedUntil(stopOnSemicolon = true, stopOnOpenBrace = true)
                    val trimmedPrelude = prelude.trim()

                    if (peek() == ';') {
                        index += 1
                        if (trimmedPrelude.isEmpty()) {
                            diagnostics.add(VSSDiagnostic(message = "Empty @layer statement missing layer name."))
                            return null to canAcceptImport
                        }
                        val names = parseLayerNameList(trimmedPrelude)
                        if (names.isEmpty()) {
                            diagnostics.add(VSSDiagnostic(message = "Invalid layer name list in '@layer $trimmedPrelude;'."))
                            return null to canAcceptImport
                        }
                        return VSSStylesheetItem.LayerStatement(names) to canAcceptImport
                    }

                    if (peek() == '{') {
                        if (depth >= LocalVSSLimits.maxNestingDepth) {
                            diagnostics.add(
                                VSSDiagnostic(
                                    message = "Maximum VSS nesting depth (${LocalVSSLimits.maxNestingDepth}) exceeded in @layer.",
                                ),
                            )
                            skipBalancedBlock()
                            return null to false
                        }
                        val target = if (trimmedPrelude.isEmpty()) {
                            VSSLayerTarget.Anonymous
                        } else {
                            val path = parseSingleLayerName(trimmedPrelude)
                            if (path == null) {
                                diagnostics.add(VSSDiagnostic(message = "Invalid @layer block name '$trimmedPrelude'."))
                                skipBalancedBlock()
                                return null to false
                            }
                            VSSLayerTarget.Named(path)
                        }
                        index += 1 // consume '{'
                        val bodyItems = if (parentSelectors != null) {
                            parseRuleBody(parentSelectors, depth + 1)
                        } else {
                            parseStylesheetBody(stopAtClosingBrace = true, allowImport = false, depth = depth + 1)
                        }
                        return VSSStylesheetItem.LayerBlock(target = target, items = bodyItems) to false
                    }

                    diagnostics.add(VSSDiagnostic(message = "Unterminated @layer rule."))
                    null to canAcceptImport
                }

                "media" -> {
                    val prelude = readBalancedUntil(stopOnSemicolon = true, stopOnOpenBrace = true)
                    if (peek() != '{') {
                        if (peek() == ';') index += 1
                        diagnostics.add(VSSDiagnostic(message = "@media rule missing block."))
                        return null to false
                    }
                    if (depth >= LocalVSSLimits.maxNestingDepth) {
                        diagnostics.add(
                            VSSDiagnostic(
                                message = "Maximum VSS nesting depth (${LocalVSSLimits.maxNestingDepth}) exceeded in @media.",
                            ),
                        )
                        skipBalancedBlock()
                        return null to false
                    }
                    val queryList = MediaQueryParser.parseList(prelude)
                    index += 1 // consume '{'
                    val bodyItems = if (parentSelectors != null) {
                        parseRuleBody(parentSelectors, depth + 1)
                    } else {
                        parseStylesheetBody(stopAtClosingBrace = true, allowImport = false, depth = depth + 1)
                    }
                    VSSStylesheetItem.MediaBlock(query = queryList, items = bodyItems) to false
                }

                "supports" -> {
                    val prelude = readBalancedUntil(stopOnSemicolon = true, stopOnOpenBrace = true)
                    if (peek() != '{') {
                        if (peek() == ';') index += 1
                        diagnostics.add(VSSDiagnostic(message = "@supports rule missing block."))
                        return null to false
                    }
                    if (depth >= LocalVSSLimits.maxNestingDepth) {
                        diagnostics.add(
                            VSSDiagnostic(
                                message = "Maximum VSS nesting depth (${LocalVSSLimits.maxNestingDepth}) exceeded in @supports.",
                            ),
                        )
                        skipBalancedBlock()
                        return null to false
                    }
                    val condition = SupportsParser.parse(prelude, allowBareQuery = false, depth = 0)
                    index += 1 // consume '{'
                    val bodyItems = if (parentSelectors != null) {
                        parseRuleBody(parentSelectors, depth + 1)
                    } else {
                        parseStylesheetBody(stopAtClosingBrace = true, allowImport = false, depth = depth + 1)
                    }
                    VSSStylesheetItem.SupportsBlock(condition = condition, items = bodyItems) to false
                }

                "font-face" -> {
                    readBalancedUntil(stopOnSemicolon = true, stopOnOpenBrace = true)
                    if (peek() != '{') {
                        if (peek() == ';') index += 1
                        diagnostics.add(VSSDiagnostic(message = "@font-face rule missing block."))
                        return null to false
                    }
                    val blockContent = readBalancedBlockContent()
                    val payload = parseFontFaceBlock(blockContent)
                    if (payload != null) {
                        fontFaces.add(payload)
                        VSSStylesheetItem.FontFace(payload) to false
                    } else {
                        null to false
                    }
                }

                else -> {
                    // Unknown @at-rule (§13.4): skip cleanly to matching ';' or '{ ... }'.
                    readBalancedUntil(stopOnSemicolon = true, stopOnOpenBrace = true)
                    if (peek() == '{') {
                        skipBalancedBlock()
                    } else if (peek() == ';') {
                        index += 1
                    }
                    null to false
                }
            }
        }

        private fun parseQualifiedRule(depth: Int): List<VSSStylesheetItem>? {
            val prelude = readSelectorPrelude()
            if (peek() != '{') {
                if (peek() == ';') index += 1
                val trimmed = prelude.trim()
                if (trimmed.isNotEmpty()) {
                    diagnostics.add(VSSDiagnostic(message = "Expected '{' after selector prelude '$trimmed'."))
                }
                return null
            }

            if (depth >= LocalVSSLimits.maxNestingDepth) {
                diagnostics.add(
                    VSSDiagnostic(message = "Maximum VSS nesting depth (${LocalVSSLimits.maxNestingDepth}) exceeded."),
                )
                skipBalancedBlock()
                return null
            }

            val selParser = SelectorParser(prelude, allowNesting = false, allowHas = true, depth = 0)
            val selectors = selParser.parseComplexSelectorList(forgiving = false)
            if (selectors.isNullOrEmpty()) {
                val trimmed = prelude.trim()
                diagnostics.add(VSSDiagnostic(message = "Invalid selector list '$trimmed'; skipping rule block."))
                skipBalancedBlock()
                return null
            }

            index += 1 // consume '{'
            return parseRuleBody(parentSelectors = selectors, depth = depth + 1)
        }

        private fun readSelectorPrelude(): String {
            val start = index
            var parenDepth = 0
            var bracketDepth = 0
            var activeQuote: Char? = null

            while (index < count) {
                val c = source[index]
                val quote = activeQuote
                if (quote != null) {
                    if (c == '\\' && index + 1 < count) {
                        index += 2
                        continue
                    }
                    if (c == quote) activeQuote = null
                    index += 1
                    continue
                }
                if (c == '"' || c == '\'') {
                    activeQuote = c
                    index += 1
                    continue
                }
                if (c == '{') break
                if (c == '(') {
                    parenDepth += 1
                    index += 1
                    continue
                }
                if (c == '[') {
                    bracketDepth += 1
                    index += 1
                    continue
                }
                if (c == ')') {
                    if (parenDepth > 0) parenDepth -= 1
                    index += 1
                    continue
                }
                if (c == ']') {
                    if (bracketDepth > 0) bracketDepth -= 1
                    index += 1
                    continue
                }
                if (parenDepth == 0 && bracketDepth == 0 && (c == ';' || c == '}')) {
                    break
                }
                index += 1
            }

            return source.substring(start, index)
        }

        private fun parseRuleBody(
            parentSelectors: List<VSSComplexSelector>,
            depth: Int,
        ): List<VSSStylesheetItem> {
            val emitted = mutableListOf<VSSStylesheetItem>()
            val pendingCustomProps = mutableListOf<VSSCustomPropertyDeclaration>()
            val pendingStatements = mutableListOf<VSSRuleStatement>()

            fun flushPending() {
                if (pendingCustomProps.isEmpty() && pendingStatements.isEmpty()) return
                emitted.add(
                    VSSStylesheetItem.StyleRule(
                        VSSStyleRule(
                            selectors = parentSelectors,
                            customProperties = pendingCustomProps.toList(),
                            statements = pendingStatements.toList(),
                        ),
                    ),
                )
                pendingCustomProps.clear()
                pendingStatements.clear()
            }

            while (!isAtEnd) {
                skipWhitespace()
                val ch = peek() ?: break

                if (ch == '}') {
                    index += 1
                    break
                }

                if (ch == ';') {
                    index += 1
                    continue
                }

                // 1. Nested at-rule (`@media`, `@supports`, `@layer`, or unknown skipped).
                if (ch == '@') {
                    flushPending()
                    val (nestedAt, _) = parseAtRule(
                        parentSelectors = parentSelectors,
                        canAcceptImport = false,
                        depth = depth,
                    )
                    if (nestedAt != null) {
                        emitted.add(nestedAt)
                    }
                    continue
                }

                // 2. Custom property declaration (`--<ident> : <balanced-value>`).
                val customProp = tryParseCustomPropertyDeclaration()
                if (customProp != null) {
                    pendingCustomProps.add(customProp)
                    continue
                }

                // 3. Reset directive (`reset;` or `reset}`).
                if (tryParseResetDirective()) {
                    pendingStatements.add(VSSRuleStatement.Reset)
                    continue
                }

                // 4. Scan forward to top-level ';', '{', or '}' (§6.1 brace disambiguation).
                val scanResult = scanRuleBodyItem()
                val trimmed = scanResult.text.trim()

                when (scanResult.terminator) {
                    RuleBodyTerminator.OPEN_BRACE -> {
                        flushPending()
                        if (depth >= LocalVSSLimits.maxNestingDepth) {
                            diagnostics.add(
                                VSSDiagnostic(
                                    message = "Maximum VSS nesting depth (${LocalVSSLimits.maxNestingDepth}) exceeded.",
                                ),
                            )
                            skipBalancedBlock()
                            continue
                        }
                        val desugared = parseAndDesugarNestedSelectors(trimmed, parentSelectors)
                        if (desugared == null) {
                            diagnostics.add(
                                VSSDiagnostic(message = "Invalid nested selector '$trimmed'; skipping block."),
                            )
                            skipBalancedBlock()
                            continue
                        }
                        index += 1 // consume '{'
                        emitted.addAll(parseRuleBody(parentSelectors = desugared, depth = depth + 1))
                    }

                    RuleBodyTerminator.SEMICOLON -> {
                        index += 1 // consume ';'
                        if (trimmed.isNotEmpty()) {
                            if (scanResult.isBalanced) {
                                pendingStatements.add(VSSRuleStatement.Modifier(trimmed))
                            } else {
                                diagnostics.add(
                                    VSSDiagnostic(message = "Unbalanced tokens in modifier statement '$trimmed'; skipping."),
                                )
                            }
                        }
                    }

                    RuleBodyTerminator.CLOSE_BRACE,
                    RuleBodyTerminator.EOF,
                    -> {
                        if (trimmed.isNotEmpty()) {
                            if (scanResult.isBalanced) {
                                pendingStatements.add(VSSRuleStatement.Modifier(trimmed))
                            } else {
                                diagnostics.add(
                                    VSSDiagnostic(message = "Unbalanced tokens in modifier statement '$trimmed'; skipping."),
                                )
                            }
                        }
                        if (scanResult.terminator == RuleBodyTerminator.CLOSE_BRACE) {
                            index += 1 // consume '}'
                        }
                        flushPending()
                        return emitted
                    }
                }
            }

            flushPending()
            return emitted
        }

        fun parseInlineDeclarations(): VSSInlineStyleResult {
            val customProps = mutableListOf<VSSCustomPropertyDeclaration>()
            val statements = mutableListOf<VSSRuleStatement>()

            while (!isAtEnd) {
                skipWhitespace()
                val ch = peek() ?: break

                if (ch == ';') {
                    index += 1
                    continue
                }

                val customProp = tryParseCustomPropertyDeclaration()
                if (customProp != null) {
                    customProps.add(customProp)
                    continue
                }

                if (tryParseResetDirective()) {
                    statements.add(VSSRuleStatement.Reset)
                    continue
                }

                val start = index
                var parenDepth = 0
                var bracketDepth = 0
                var braceDepth = 0
                var activeQuote: Char? = null
                var balanced = true

                while (index < count) {
                    val c = source[index]
                    val quote = activeQuote
                    if (quote != null) {
                        if (c == '\\' && index + 1 < count) {
                            index += 2
                            continue
                        }
                        if (c == quote) activeQuote = null
                        index += 1
                        continue
                    }

                    if (c == '"' || c == '\'') {
                        activeQuote = c
                        index += 1
                        continue
                    }
                    when (c) {
                        '(' -> parenDepth += 1
                        '[' -> bracketDepth += 1
                        '{' -> braceDepth += 1
                        ')' -> if (parenDepth == 0) balanced = false else parenDepth -= 1
                        ']' -> if (bracketDepth == 0) balanced = false else bracketDepth -= 1
                        '}' -> if (braceDepth == 0) balanced = false else braceDepth -= 1
                        ';' -> if (parenDepth == 0 && bracketDepth == 0 && braceDepth == 0) break
                    }
                    index += 1
                }

                if (parenDepth != 0 || bracketDepth != 0 || braceDepth != 0 || activeQuote != null) {
                    balanced = false
                }

                val text = source.substring(start, index).trim()
                if (peek() == ';') index += 1
                if (text.isNotEmpty()) {
                    if (balanced) {
                        statements.add(VSSRuleStatement.Modifier(text))
                    } else {
                        diagnostics.add(
                            VSSDiagnostic(message = "Unbalanced tokens in inline style statement '$text'; skipping."),
                        )
                    }
                }
            }

            return VSSInlineStyleResult(customProps, statements, diagnostics)
        }

        private enum class RuleBodyTerminator {
            SEMICOLON,
            OPEN_BRACE,
            CLOSE_BRACE,
            EOF,
        }

        private data class RuleBodyScanResult(
            val text: String,
            val terminator: RuleBodyTerminator,
            val isBalanced: Boolean,
        )

        private fun scanRuleBodyItem(): RuleBodyScanResult {
            val start = index
            var parenDepth = 0
            var bracketDepth = 0
            var innerBraceDepth = 0
            var activeQuote: Char? = null
            var balanced = true

            while (index < count) {
                val c = source[index]
                val quote = activeQuote
                if (quote != null) {
                    if (c == '\\' && index + 1 < count) {
                        index += 2
                        continue
                    }
                    if (c == quote) activeQuote = null
                    index += 1
                    continue
                }

                if (c == '"' || c == '\'') {
                    activeQuote = c
                    index += 1
                    continue
                }

                when (c) {
                    '(' -> {
                        parenDepth += 1
                        index += 1
                        continue
                    }

                    '[' -> {
                        bracketDepth += 1
                        index += 1
                        continue
                    }

                    ')' -> {
                        if (parenDepth == 0) balanced = false else parenDepth -= 1
                        index += 1
                        continue
                    }

                    ']' -> {
                        if (bracketDepth == 0) balanced = false else bracketDepth -= 1
                        index += 1
                        continue
                    }
                }

                if (parenDepth == 0 && bracketDepth == 0 && innerBraceDepth == 0) {
                    when (c) {
                        '{' -> return RuleBodyScanResult(
                            text = source.substring(start, index),
                            terminator = RuleBodyTerminator.OPEN_BRACE,
                            isBalanced = balanced,
                        )

                        ';' -> return RuleBodyScanResult(
                            text = source.substring(start, index),
                            terminator = RuleBodyTerminator.SEMICOLON,
                            isBalanced = balanced,
                        )

                        '}' -> return RuleBodyScanResult(
                            text = source.substring(start, index),
                            terminator = RuleBodyTerminator.CLOSE_BRACE,
                            isBalanced = balanced,
                        )
                    }
                } else {
                    // Inside `(...)` or `[...]`, `{ ... }` is balanced as part of the statement (§6.1).
                    if (c == '{') {
                        innerBraceDepth += 1
                        index += 1
                        continue
                    }
                    if (c == '}') {
                        if (innerBraceDepth > 0) {
                            innerBraceDepth -= 1
                            index += 1
                            continue
                        } else {
                            return RuleBodyScanResult(
                                text = source.substring(start, index),
                                terminator = RuleBodyTerminator.CLOSE_BRACE,
                                isBalanced = false,
                            )
                        }
                    }
                }

                index += 1
            }

            if (parenDepth != 0 || bracketDepth != 0 || innerBraceDepth != 0 || activeQuote != null) {
                balanced = false
            }

            return RuleBodyScanResult(
                text = source.substring(start, index),
                terminator = RuleBodyTerminator.EOF,
                isBalanced = balanced,
            )
        }

        private fun tryParseCustomPropertyDeclaration(): VSSCustomPropertyDeclaration? {
            if (index + 2 >= count || source[index] != '-' || source[index + 1] != '-') {
                return null
            }
            var j = index + 2
            while (j < count && isIdentChar(source[j])) {
                j += 1
            }
            if (j <= index + 2) return null
            val propName = source.substring(index, j)
            while (j < count && isASCIIWhitespace(source[j])) {
                j += 1
            }
            if (j >= count || source[j] != ':') return null

            // Committed to custom property declaration.
            index = j + 1 // skip ':'
            val valueStart = index
            var parenDepth = 0
            var bracketDepth = 0
            var braceDepth = 0
            var activeQuote: Char? = null

            while (index < count) {
                val c = source[index]
                val quote = activeQuote
                if (quote != null) {
                    if (c == '\\' && index + 1 < count) {
                        index += 2
                        continue
                    }
                    if (c == quote) activeQuote = null
                    index += 1
                    continue
                }
                if (c == '"' || c == '\'') {
                    activeQuote = c
                    index += 1
                    continue
                }
                when (c) {
                    '(' -> parenDepth += 1
                    '[' -> bracketDepth += 1
                    '{' -> braceDepth += 1
                    ')' -> if (parenDepth > 0) parenDepth -= 1
                    ']' -> if (bracketDepth > 0) bracketDepth -= 1
                    '}' -> {
                        if (braceDepth > 0) {
                            braceDepth -= 1
                        } else if (parenDepth == 0 && bracketDepth == 0) {
                            break
                        }
                    }

                    ';' -> if (parenDepth == 0 && bracketDepth == 0 && braceDepth == 0) break
                }
                index += 1
            }

            val rawVal = source.substring(valueStart, index).trim()
            if (peek() == ';') index += 1
            return VSSCustomPropertyDeclaration(name = propName, value = rawVal)
        }

        private fun tryParseResetDirective(): Boolean {
            if (!source.regionMatches(index, "reset", 0, 5, ignoreCase = false)) return false
            var j = index + 5
            while (j < count && isASCIIWhitespace(source[j])) {
                j += 1
            }
            if (j == count || source[j] == ';' || source[j] == '}') {
                index = j
                if (peek() == ';') index += 1
                return true
            }
            return false
        }

        private fun readBalancedUntil(stopOnSemicolon: Boolean, stopOnOpenBrace: Boolean): String {
            val start = index
            var parenDepth = 0
            var bracketDepth = 0
            var activeQuote: Char? = null

            while (index < count) {
                val c = source[index]
                val quote = activeQuote
                if (quote != null) {
                    if (c == '\\' && index + 1 < count) {
                        index += 2
                        continue
                    }
                    if (c == quote) activeQuote = null
                    index += 1
                    continue
                }
                if (c == '"' || c == '\'') {
                    activeQuote = c
                    index += 1
                    continue
                }
                when (c) {
                    '(' -> parenDepth += 1
                    '[' -> bracketDepth += 1
                    ')' -> if (parenDepth > 0) parenDepth -= 1
                    ']' -> if (bracketDepth > 0) bracketDepth -= 1
                    else -> {
                        if (parenDepth == 0 && bracketDepth == 0) {
                            if (stopOnSemicolon && c == ';') break
                            if (stopOnOpenBrace && c == '{') break
                            if (c == '}') break
                        }
                    }
                }
                index += 1
            }

            return source.substring(start, index)
        }

        private fun skipUntilStatementEnd() {
            readBalancedUntil(stopOnSemicolon = true, stopOnOpenBrace = true)
            if (peek() == '{') {
                skipBalancedBlock()
            } else if (peek() == ';') {
                index += 1
            }
        }

        private fun skipBalancedBlock() {
            if (peek() != '{') return
            index += 1
            var braceDepth = 1
            var activeQuote: Char? = null

            while (index < count && braceDepth > 0) {
                val c = source[index]
                val quote = activeQuote
                if (quote != null) {
                    if (c == '\\' && index + 1 < count) {
                        index += 2
                        continue
                    }
                    if (c == quote) activeQuote = null
                    index += 1
                    continue
                }
                if (c == '"' || c == '\'') {
                    activeQuote = c
                    index += 1
                    continue
                }
                if (c == '{') {
                    braceDepth += 1
                } else if (c == '}') {
                    braceDepth -= 1
                }
                index += 1
            }
        }

        private fun readBalancedBlockContent(): String {
            if (peek() != '{') return ""
            index += 1
            val start = index
            var braceDepth = 1
            var activeQuote: Char? = null

            while (index < count && braceDepth > 0) {
                val c = source[index]
                val quote = activeQuote
                if (quote != null) {
                    if (c == '\\' && index + 1 < count) {
                        index += 2
                        continue
                    }
                    if (c == quote) activeQuote = null
                    index += 1
                    continue
                }
                if (c == '"' || c == '\'') {
                    activeQuote = c
                    index += 1
                    continue
                }
                if (c == '{') {
                    braceDepth += 1
                } else if (c == '}') {
                    braceDepth -= 1
                    if (braceDepth == 0) {
                        val content = source.substring(start, index)
                        index += 1 // consume closing '}'
                        return content
                    }
                }
                index += 1
            }

            return source.substring(start, index)
        }

        // MARK: - @import Parsing (§9.5)

        private fun parseImportPrelude(rawPrelude: String): VSSStylesheetItem? {
            val p = MiniScanner(rawPrelude)
            p.skipWhitespace()

            val rawURL = p.readStringOrURLFunction()
            if (rawURL == null) {
                diagnostics.add(VSSDiagnostic(message = "Invalid @import URL in '${rawPrelude.trim()}'."))
                return null
            }

            val resolvedURL = resolveAndSanitizeURL(rawURL, baseURL = baseURL, allowDataScheme = false)
            if (resolvedURL == null) {
                diagnostics.add(VSSDiagnostic(message = "Rejected unsafe or invalid @import URL '$rawURL'."))
                return null
            }

            var layerTarget: VSSLayerTarget? = null
            var supportsCond: VSSSupportsCondition? = null
            var mediaQuery: VSSMediaQueryList? = null

            p.skipWhitespace()
            if (p.consumeKeywordCaseInsensitive("layer")) {
                if (p.peek() == '(') {
                    val inner = p.readParenthesizedContent()
                    if (inner == null) {
                        diagnostics.add(VSSDiagnostic(message = "Malformed layer(...) clause in @import."))
                        return null
                    }
                    val trimmedLayer = inner.trim()
                    val path = parseSingleLayerName(trimmedLayer)
                    if (path == null) {
                        diagnostics.add(VSSDiagnostic(message = "Invalid layer name '$trimmedLayer' in @import."))
                        return null
                    }
                    layerTarget = VSSLayerTarget.Named(path)
                } else if (p.isAtEnd || isASCIIWhitespace(p.peek() ?: ' ')) {
                    layerTarget = VSSLayerTarget.Anonymous
                } else {
                    diagnostics.add(VSSDiagnostic(message = "Invalid layer clause in @import."))
                    return null
                }
            }

            p.skipWhitespace()
            if (p.peekKeywordCaseInsensitive("supports")) {
                p.consumeKeywordCaseInsensitive("supports")
                val inner = if (p.peek() == '(') p.readParenthesizedContent() else null
                if (inner == null) {
                    diagnostics.add(VSSDiagnostic(message = "Malformed supports(...) clause in @import."))
                    return null
                }
                supportsCond = SupportsParser.parse(inner, allowBareQuery = true, depth = 0)
            }

            p.skipWhitespace()
            val remaining = p.remainingString().trim()
            if (remaining.isNotEmpty()) {
                mediaQuery = MediaQueryParser.parseList(remaining)
            }

            return VSSStylesheetItem.ImportRule(
                VSSImportRule(
                    rawURL = rawURL,
                    resolvedURL = resolvedURL,
                    layer = layerTarget,
                    supportsCondition = supportsCond,
                    mediaQuery = mediaQuery,
                ),
            )
        }

        // MARK: - @layer Name Parsing (§9.1)

        private fun parseLayerNameList(raw: String): List<List<String>> {
            val result = mutableListOf<List<String>>()
            for (part in raw.split(',')) {
                val path = parseSingleLayerName(part.trim()) ?: return emptyList()
                result.add(path)
            }
            return result
        }

        private fun parseSingleLayerName(raw: String): List<String>? {
            if (raw.isEmpty()) return null
            val parts = raw.split('.')
            val result = mutableListOf<String>()
            for (part in parts) {
                if (part.isEmpty()) return null
                for (idx in part.indices) {
                    val ch = part[idx]
                    if (idx == 0) {
                        if (!isIdentStart(ch) && ch != '-') return null
                    } else {
                        if (!isIdentChar(ch)) return null
                    }
                }
                result.add(part)
            }
            return result.takeIf { it.isNotEmpty() }
        }

        // MARK: - @font-face Parsing (§9.4)

        private fun parseFontFaceBlock(content: String): FyreFontFacePayload? {
            val descriptors = LinkedHashMap<String, String>()
            for (rawDecl in splitTopLevel(content, ';')) {
                val trimmed = rawDecl.trim()
                val colonIdx = trimmed.indexOf(':')
                if (trimmed.isEmpty() || colonIdx <= 0) continue
                val name = trimmed.substring(0, colonIdx).trim().lowercase()
                val value = trimmed.substring(colonIdx + 1).trim()
                if (name.isNotEmpty() && value.isNotEmpty()) {
                    descriptors[name] = value
                }
            }

            val rawFamily = descriptors["font-family"]
            if (rawFamily == null) {
                diagnostics.add(VSSDiagnostic(message = "@font-face missing required 'font-family' descriptor."))
                return null
            }
            val family = unquoteCSSString(rawFamily).trim()
            if (family.isEmpty()) {
                diagnostics.add(VSSDiagnostic(message = "@font-face has empty 'font-family' descriptor."))
                return null
            }

            val rawSrc = descriptors["src"]
            if (rawSrc == null) {
                diagnostics.add(VSSDiagnostic(message = "@font-face '$family' missing required 'src' descriptor."))
                return null
            }

            val chosenSource = selectBestFontSource(rawSrc)
            if (chosenSource == null) {
                diagnostics.add(VSSDiagnostic(message = "@font-face '$family' had no valid or safe 'src' URL."))
                return null
            }

            val weight = parseFontWeight(descriptors["font-weight"])
            val style = parseFontStyle(descriptors["font-style"])
            val display = FyreFontDisplay.parse(descriptors["font-display"])

            val descriptor = FyreFontFaceDescriptor(
                family = family,
                sourceURL = chosenSource.url,
                weight = weight,
                style = style,
                display = display,
            )
            return FyreFontFacePayload(
                descriptor = descriptor,
                data = null,
                fileExtension = chosenSource.fileExtension,
            )
        }

        private data class ParsedFontSource(
            val url: String,
            val fileExtension: String?,
        )

        private fun selectBestFontSource(rawSrc: String): ParsedFontSource? {
            val entries = splitTopLevel(rawSrc, ',')
            var bestNative: ParsedFontSource? = null
            var bestFallback: ParsedFontSource? = null

            for (entry in entries) {
                val mini = MiniScanner(entry)
                mini.skipWhitespace()
                val rawURL = mini.readURLFunction() ?: continue
                val resolved = resolveAndSanitizeURL(rawURL, baseURL = baseURL, allowDataScheme = true)
                if (resolved == null) {
                    diagnostics.add(VSSDiagnostic(message = "Rejected unsafe @font-face src URL '$rawURL'."))
                    continue
                }

                var formatHint: String? = null
                mini.skipWhitespace()
                if (mini.consumeKeywordCaseInsensitive("format") && mini.peek() == '(') {
                    mini.readParenthesizedContent()?.let { inner ->
                        formatHint = unquoteCSSString(inner).trim().lowercase()
                    }
                }

                val urlExt = extractPathExtension(resolved)
                val ext: String? = if (!urlExt.isNullOrEmpty()) {
                    urlExt
                } else {
                    when (formatHint) {
                        "truetype", "truetype-variations" -> "ttf"
                        "opentype", "opentype-variations" -> "otf"
                        "collection" -> "ttc"
                        "woff2" -> "woff2"
                        "woff" -> "woff"
                        else -> null
                    }
                }

                val isNative = when (formatHint) {
                    "truetype", "opentype", "collection", "truetype-variations", "opentype-variations" -> true
                    "woff2", "woff" -> false
                    else -> ext == "ttf" || ext == "otf" || ext == "ttc"
                }

                val candidate = ParsedFontSource(url = resolved, fileExtension = ext)
                if (isNative) {
                    if (bestNative == null) bestNative = candidate
                } else if (bestFallback == null) {
                    bestFallback = candidate
                }
            }

            return bestNative ?: bestFallback
        }

        private fun extractPathExtension(url: String): String? {
            if (url.startsWith("data:", ignoreCase = true)) return null
            val withoutQuery = url.substringBefore('#').substringBefore('?')
            val lastSegment = withoutQuery.substringAfterLast('/')
            val dotIdx = lastSegment.lastIndexOf('.')
            if (dotIdx <= 0 || dotIdx == lastSegment.lastIndex) return null
            return lastSegment.substring(dotIdx + 1).lowercase()
        }

        private fun parseFontWeight(raw: String?): FyreFontWeight {
            if (raw.isNullOrBlank()) return FyreFontWeight.REGULAR
            val tokens = raw.trim().split(Regex("\\s+"))
            if (tokens.size == 1) {
                return FyreFontWeight.parse(tokens[0])
            }
            if (tokens.size == 2) {
                val first = parseStrictFontWeightToken(tokens[0])
                val second = parseStrictFontWeightToken(tokens[1])
                if (first != null && second != null) {
                    val lo = minOf(first, second, compareBy { it.numericValue })
                    val hi = maxOf(first, second, compareBy { it.numericValue })
                    return if (lo.numericValue <= FyreFontWeight.REGULAR.numericValue &&
                        FyreFontWeight.REGULAR.numericValue <= hi.numericValue
                    ) {
                        FyreFontWeight.REGULAR
                    } else {
                        lo
                    }
                }
            }
            return FyreFontWeight.parse(raw)
        }

        private fun parseStrictFontWeightToken(token: String): FyreFontWeight? {
            val lower = token.trim().lowercase()
            return when (lower) {
                "normal", "regular" -> FyreFontWeight.REGULAR
                "bold" -> FyreFontWeight.BOLD
                "thin", "ultralight" -> FyreFontWeight.THIN
                "extralight", "extra-light" -> FyreFontWeight.EXTRA_LIGHT
                "light" -> FyreFontWeight.LIGHT
                "medium" -> FyreFontWeight.MEDIUM
                "semibold", "semi-bold", "demibold" -> FyreFontWeight.SEMI_BOLD
                "extrabold", "extra-bold", "heavy" -> FyreFontWeight.EXTRA_BOLD
                "black" -> FyreFontWeight.BLACK
                else -> {
                    val num = lower.toIntOrNull() ?: return null
                    FyreFontWeight.entries.minByOrNull { kotlin.math.abs(it.numericValue - num) }
                }
            }
        }

        private fun parseFontStyle(raw: String?): FyreFontStyle {
            val trimmed = raw?.trim()?.lowercase() ?: return FyreFontStyle.NORMAL
            if (trimmed == "oblique" || trimmed.startsWith("oblique ")) {
                return FyreFontStyle.OBLIQUE
            }
            return FyreFontStyle.parse(trimmed)
        }

        // MARK: - CSS Nesting Level 1 Desugaring (§10)

        private fun parseAndDesugarNestedSelectors(
            raw: String,
            parentSelectors: List<VSSComplexSelector>,
        ): List<VSSComplexSelector>? {
            val parser = SelectorParser(raw, allowNesting = true, allowHas = true, depth = 0)
            val parsed = parser.parseNestedSelectorList()
            if (parsed.isNullOrEmpty()) return null

            val output = ArrayList<VSSComplexSelector>(parsed.size)
            for (item in parsed) {
                val leadingCombinator = item.leadingCombinator
                when {
                    leadingCombinator != null -> {
                        val parentCompound = VSSCompoundSelector(
                            simples = listOf(VSSSimpleSelector.PseudoClass(VSSPseudoClass.IsSelectors(parentSelectors))),
                        )
                        val replaced = replaceNestingParent(item.selector, parentSelectors)
                        val tail = ArrayList<VSSComplexSelectorSegment>(replaced.tail.size + 1)
                        tail.add(VSSComplexSelectorSegment(leadingCombinator, replaced.head))
                        tail.addAll(replaced.tail)
                        output.add(VSSComplexSelector(head = parentCompound, tail = tail))
                    }

                    containsNestingParent(item.selector) -> {
                        output.add(replaceNestingParent(item.selector, parentSelectors))
                    }

                    else -> {
                        val parentCompound = VSSCompoundSelector(
                            simples = listOf(VSSSimpleSelector.PseudoClass(VSSPseudoClass.IsSelectors(parentSelectors))),
                        )
                        val tail = ArrayList<VSSComplexSelectorSegment>(item.selector.tail.size + 1)
                        tail.add(VSSComplexSelectorSegment(VSSCombinator.DESCENDANT, item.selector.head))
                        tail.addAll(item.selector.tail)
                        output.add(VSSComplexSelector(head = parentCompound, tail = tail))
                    }
                }
            }
            return output
        }

        private fun containsNestingParent(selector: VSSComplexSelector): Boolean {
            if (containsNestingParent(selector.head)) return true
            return selector.tail.any { containsNestingParent(it.compound) }
        }

        private fun containsNestingParent(compound: VSSCompoundSelector): Boolean {
            for (simple in compound.simples) {
                when (simple) {
                    VSSSimpleSelector.NestingParent -> return true
                    is VSSSimpleSelector.PseudoClass -> {
                        val found = when (val pc = simple.pseudoClass) {
                            is VSSPseudoClass.IsSelectors -> pc.selectors.any { containsNestingParent(it) }
                            is VSSPseudoClass.WhereSelectors -> pc.selectors.any { containsNestingParent(it) }
                            is VSSPseudoClass.NotSelectors -> pc.selectors.any { containsNestingParent(it) }
                            is VSSPseudoClass.HasSelectors -> pc.selectors.any { containsNestingParent(it.selector) }
                            else -> false
                        }
                        if (found) return true
                    }

                    else -> Unit
                }
            }
            return false
        }

        private fun replaceNestingParent(
            selector: VSSComplexSelector,
            parentSelectors: List<VSSComplexSelector>,
        ): VSSComplexSelector = VSSComplexSelector(
            head = replaceNestingParent(selector.head, parentSelectors),
            tail = selector.tail.map { seg ->
                VSSComplexSelectorSegment(
                    combinator = seg.combinator,
                    compound = replaceNestingParent(seg.compound, parentSelectors),
                )
            },
        )

        private fun replaceNestingParent(
            compound: VSSCompoundSelector,
            parentSelectors: List<VSSComplexSelector>,
        ): VSSCompoundSelector {
            val newSimples = compound.simples.map { simple ->
                when (simple) {
                    VSSSimpleSelector.NestingParent ->
                        VSSSimpleSelector.PseudoClass(VSSPseudoClass.IsSelectors(parentSelectors))

                    is VSSSimpleSelector.PseudoClass -> when (val pc = simple.pseudoClass) {
                        is VSSPseudoClass.IsSelectors -> VSSSimpleSelector.PseudoClass(
                            VSSPseudoClass.IsSelectors(pc.selectors.map { replaceNestingParent(it, parentSelectors) }),
                        )

                        is VSSPseudoClass.WhereSelectors -> VSSSimpleSelector.PseudoClass(
                            VSSPseudoClass.WhereSelectors(pc.selectors.map { replaceNestingParent(it, parentSelectors) }),
                        )

                        is VSSPseudoClass.NotSelectors -> VSSSimpleSelector.PseudoClass(
                            VSSPseudoClass.NotSelectors(pc.selectors.map { replaceNestingParent(it, parentSelectors) }),
                        )

                        is VSSPseudoClass.HasSelectors -> VSSSimpleSelector.PseudoClass(
                            VSSPseudoClass.HasSelectors(
                                pc.selectors.map {
                                    VSSRelativeSelector(
                                        leadingCombinator = it.leadingCombinator,
                                        selector = replaceNestingParent(it.selector, parentSelectors),
                                    )
                                },
                            ),
                        )

                        else -> simple
                    }

                    else -> simple
                }
            }
            return VSSCompoundSelector(simples = newSimples, pseudoElement = compound.pseudoElement)
        }
    }

    // MARK: - Shared Character & String Utilities

    internal fun isASCIIWhitespace(ch: Char): Boolean =
        ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r' || ch == '\u000C'

    internal fun isIdentStart(ch: Char): Boolean {
        if (ch == '_') return true
        val code = ch.code
        if (code < 0x80) {
            return (code in 0x41..0x5A) || (code in 0x61..0x7A)
        }
        return true
    }

    internal fun isIdentChar(ch: Char): Boolean {
        if (ch == '_' || ch == '-') return true
        val code = ch.code
        if (code < 0x80) {
            return (code in 0x41..0x5A) || (code in 0x61..0x7A) || (code in 0x30..0x39)
        }
        return true
    }

    private fun splitTopLevel(input: String, separator: Char): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var parenDepth = 0
        var bracketDepth = 0
        var braceDepth = 0
        var activeQuote: Char? = null
        var i = 0
        val count = input.length

        while (i < count) {
            val ch = input[i]
            val quote = activeQuote
            if (quote != null) {
                current.append(ch)
                if (ch == '\\' && i + 1 < count) {
                    i += 1
                    current.append(input[i])
                } else if (ch == quote) {
                    activeQuote = null
                }
                i += 1
                continue
            }

            if (ch == '"' || ch == '\'') {
                activeQuote = ch
                current.append(ch)
                i += 1
                continue
            }
            when (ch) {
                '(' -> parenDepth += 1
                ')' -> if (parenDepth > 0) parenDepth -= 1
                '[' -> bracketDepth += 1
                ']' -> if (bracketDepth > 0) bracketDepth -= 1
                '{' -> braceDepth += 1
                '}' -> if (braceDepth > 0) braceDepth -= 1
            }

            if (ch == separator && parenDepth == 0 && bracketDepth == 0 && braceDepth == 0) {
                result.add(current.toString())
                current.setLength(0)
            } else {
                current.append(ch)
            }
            i += 1
        }
        result.add(current.toString())
        return result
    }

    private fun unquoteCSSString(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.length < 2) return trimmed
        val first = trimmed.first()
        val last = trimmed.last()
        if ((first != '"' && first != '\'') || first != last) return trimmed

        val inner = trimmed.substring(1, trimmed.length - 1)
        val out = StringBuilder(inner.length)
        var i = 0
        while (i < inner.length) {
            if (inner[i] == '\\' && i + 1 < inner.length) {
                i += 1
                out.append(inner[i])
            } else {
                out.append(inner[i])
            }
            i += 1
        }
        return out.toString()
    }

    private class MiniScanner(private val source: String) {
        val count: Int = source.length
        var index: Int = 0

        val isAtEnd: Boolean get() = index >= count

        fun charAt(pos: Int): Char = source[pos]

        fun peek(offset: Int = 0): Char? {
            val pos = index + offset
            return if (pos in 0 until count) source[pos] else null
        }

        fun skipWhitespace() {
            while (index < count && isASCIIWhitespace(source[index])) {
                index += 1
            }
        }

        fun remainingString(): String = if (index < count) source.substring(index) else ""

        fun substring(start: Int, end: Int): String = source.substring(start, end)

        fun peekKeywordCaseInsensitive(keyword: String): Boolean {
            if (index + keyword.length > count) return false
            if (!source.regionMatches(index, keyword, 0, keyword.length, ignoreCase = true)) return false
            val after = index + keyword.length
            if (after < count && isIdentChar(source[after])) return false
            return true
        }

        fun consumeKeywordCaseInsensitive(keyword: String): Boolean {
            if (!peekKeywordCaseInsensitive(keyword)) return false
            index += keyword.length
            return true
        }

        fun readQuotedString(): String? {
            val quote = peek()
            if (quote != '"' && quote != '\'') return null
            index += 1
            val out = StringBuilder()
            while (index < count) {
                val c = source[index]
                if (c == '\\' && index + 1 < count) {
                    index += 1
                    out.append(source[index])
                    index += 1
                    continue
                }
                if (c == quote) {
                    index += 1
                    return out.toString()
                }
                out.append(c)
                index += 1
            }
            return null
        }

        fun readParenthesizedContent(): String? {
            if (peek() != '(') return null
            index += 1
            val start = index
            var depth = 1
            var activeQuote: Char? = null

            while (index < count && depth > 0) {
                val c = source[index]
                val quote = activeQuote
                if (quote != null) {
                    if (c == '\\' && index + 1 < count) {
                        index += 2
                        continue
                    }
                    if (c == quote) activeQuote = null
                    index += 1
                    continue
                }
                if (c == '"' || c == '\'') {
                    activeQuote = c
                    index += 1
                    continue
                }
                if (c == '(') {
                    depth += 1
                } else if (c == ')') {
                    depth -= 1
                    if (depth == 0) {
                        val content = source.substring(start, index)
                        index += 1
                        return content
                    }
                }
                index += 1
            }
            return null
        }

        fun readURLFunction(): String? {
            val saved = index
            if (!consumeKeywordCaseInsensitive("url") || peek() != '(') {
                index = saved
                return null
            }
            val inner = readParenthesizedContent()
            if (inner == null) {
                index = saved
                return null
            }
            val trimmed = inner.trim()
            if (trimmed.isEmpty()) {
                index = saved
                return null
            }
            if (trimmed.first() == '"' || trimmed.first() == '\'') {
                val innerScan = MiniScanner(trimmed)
                val unquoted = innerScan.readQuotedString()
                innerScan.skipWhitespace()
                if (unquoted == null || !innerScan.isAtEnd) {
                    index = saved
                    return null
                }
                return unquoted
            }
            for (ch in trimmed) {
                if (isASCIIWhitespace(ch) || ch == '"' || ch == '\'' || ch == '(' || ch == ')') {
                    index = saved
                    return null
                }
            }
            return trimmed
        }

        fun readStringOrURLFunction(): String? = readQuotedString() ?: readURLFunction()
    }

    // MARK: - Selector Parser (§5)

    private data class ParsedNestedSelector(
        val leadingCombinator: VSSCombinator?,
        val selector: VSSComplexSelector,
    )

    private class SelectorParser(
        private val source: String,
        private val allowNesting: Boolean,
        private val allowHas: Boolean,
        private val depth: Int,
    ) {
        private val count: Int = source.length
        private var index: Int = 0

        val isAtEnd: Boolean get() = index >= count

        private fun peek(offset: Int = 0): Char? {
            val pos = index + offset
            return if (pos in 0 until count) source[pos] else null
        }

        private fun skipWhitespace(): Boolean {
            val start = index
            while (index < count && isASCIIWhitespace(source[index])) {
                index += 1
            }
            return index > start
        }

        fun parseComplexSelectorList(forgiving: Boolean): List<VSSComplexSelector>? {
            if (depth > LocalVSSLimits.maxNestingDepth) return null
            val rawItems = splitTopLevel(source, ',')
            val selectors = mutableListOf<VSSComplexSelector>()

            for (raw in rawItems) {
                val trimmed = raw.trim()
                if (trimmed.isEmpty()) {
                    if (forgiving) continue
                    return null
                }
                val sub = SelectorParser(trimmed, allowNesting = allowNesting, allowHas = allowHas, depth = depth)
                val parsed = sub.parseSingleComplexSelector()
                if (parsed != null && sub.isAtEnd) {
                    selectors.add(parsed)
                } else if (!forgiving) {
                    return null
                }
            }

            if (!forgiving && selectors.isEmpty()) return null
            return selectors
        }

        fun parseNestedSelectorList(): List<ParsedNestedSelector>? {
            if (depth > LocalVSSLimits.maxNestingDepth) return null
            val rawItems = splitTopLevel(source, ',')
            val results = mutableListOf<ParsedNestedSelector>()

            for (raw in rawItems) {
                val trimmed = raw.trim()
                if (trimmed.isEmpty()) return null
                val sub = SelectorParser(trimmed, allowNesting = true, allowHas = allowHas, depth = depth)
                sub.skipWhitespace()
                val leading = when (sub.peek()) {
                    '>' -> {
                        sub.index += 1
                        sub.skipWhitespace()
                        VSSCombinator.CHILD
                    }

                    '+' -> {
                        sub.index += 1
                        sub.skipWhitespace()
                        VSSCombinator.NEXT_SIBLING
                    }

                    '~' -> {
                        sub.index += 1
                        sub.skipWhitespace()
                        VSSCombinator.SUBSEQUENT_SIBLING
                    }

                    else -> null
                }
                val complex = sub.parseSingleComplexSelector() ?: return null
                if (!sub.isAtEnd) return null
                results.add(ParsedNestedSelector(leading, complex))
            }

            return results.takeIf { it.isNotEmpty() }
        }

        fun parseRelativeSelectorList(): List<VSSRelativeSelector>? {
            if (depth > LocalVSSLimits.maxNestingDepth) return null
            val rawItems = splitTopLevel(source, ',')
            val results = mutableListOf<VSSRelativeSelector>()

            for (raw in rawItems) {
                val trimmed = raw.trim()
                if (trimmed.isEmpty()) return null
                val sub = SelectorParser(trimmed, allowNesting = allowNesting, allowHas = false, depth = depth)
                sub.skipWhitespace()
                val leading = when (sub.peek()) {
                    '>' -> {
                        sub.index += 1
                        sub.skipWhitespace()
                        VSSCombinator.CHILD
                    }

                    '+' -> {
                        sub.index += 1
                        sub.skipWhitespace()
                        VSSCombinator.NEXT_SIBLING
                    }

                    '~' -> {
                        sub.index += 1
                        sub.skipWhitespace()
                        VSSCombinator.SUBSEQUENT_SIBLING
                    }

                    else -> VSSCombinator.DESCENDANT
                }
                val complex = sub.parseSingleComplexSelector() ?: return null
                if (!sub.isAtEnd) return null
                results.add(VSSRelativeSelector(leading, complex))
            }

            return results.takeIf { it.isNotEmpty() }
        }

        private fun parseSingleComplexSelector(): VSSComplexSelector? {
            skipWhitespace()
            val head = parseCompoundSelector() ?: return null
            val tail = mutableListOf<VSSComplexSelectorSegment>()

            while (!isAtEnd) {
                val hadWS = skipWhitespace()
                val next = peek() ?: break

                val combinator = when {
                    next == '>' -> {
                        index += 1
                        skipWhitespace()
                        VSSCombinator.CHILD
                    }

                    next == '+' -> {
                        index += 1
                        skipWhitespace()
                        VSSCombinator.NEXT_SIBLING
                    }

                    next == '~' -> {
                        index += 1
                        skipWhitespace()
                        VSSCombinator.SUBSEQUENT_SIBLING
                    }

                    hadWS -> VSSCombinator.DESCENDANT
                    else -> return null
                }

                // Pseudo-elements are only allowed on the rightmost compound selector.
                if ((tail.lastOrNull()?.compound ?: head).pseudoElement != null) return null

                val compound = parseCompoundSelector() ?: return null
                tail.add(VSSComplexSelectorSegment(combinator, compound))
            }

            return VSSComplexSelector(head = head, tail = tail)
        }

        private fun parseCompoundSelector(): VSSCompoundSelector? {
            val simples = mutableListOf<VSSSimpleSelector>()
            var pseudoElement: VSSPseudoElement? = null

            val firstCh = peek()
            if (firstCh != null) {
                when {
                    firstCh == '*' -> {
                        index += 1
                        simples.add(VSSSimpleSelector.Universal)
                    }

                    firstCh == '&' && allowNesting -> {
                        index += 1
                        simples.add(VSSSimpleSelector.NestingParent)
                    }

                    canStartTypeSelector(index) -> {
                        val tag = readCSSIdentifier() ?: return null
                        simples.add(VSSSimpleSelector.Type(tag))
                    }
                }
            }

            while (true) {
                val ch = peek() ?: break
                when {
                    ch == '.' -> {
                        index += 1
                        val className = readCSSIdentifier() ?: return null
                        simples.add(VSSSimpleSelector.ClassName(className))
                    }

                    ch == '#' -> {
                        index += 1
                        val idName = readCSSIdentifier() ?: return null
                        simples.add(VSSSimpleSelector.Id(idName))
                    }

                    ch == '[' -> {
                        val attr = parseAttributeSelector() ?: return null
                        simples.add(attr)
                    }

                    ch == '&' && allowNesting -> {
                        index += 1
                        simples.add(VSSSimpleSelector.NestingParent)
                    }

                    ch == ':' -> {
                        if (peek(1) == ':') {
                            if (pseudoElement != null) return null
                            index += 2
                            pseudoElement = parsePseudoElement() ?: return null
                            break
                        } else {
                            index += 1
                            val pc = parsePseudoClass() ?: return null
                            simples.add(VSSSimpleSelector.PseudoClass(pc))
                        }
                    }

                    else -> break
                }
            }

            if (simples.isEmpty() && pseudoElement == null) return null
            return VSSCompoundSelector(simples = simples, pseudoElement = pseudoElement)
        }

        private fun canStartTypeSelector(pos: Int): Boolean {
            if (pos >= count) return false
            val ch = source[pos]
            if (ch == '\\' || isIdentStart(ch)) return true
            if (ch == '-' && pos + 1 < count) {
                val next = source[pos + 1]
                return isIdentStart(next) || next == '-' || next == '\\'
            }
            return false
        }

        private fun readCSSIdentifier(): String? {
            if (index >= count) return null
            val out = StringBuilder()

            when (val c = source[index]) {
                '-' -> {
                    out.append('-')
                    index += 1
                    if (index >= count) return null
                    val next = source[index]
                    when {
                        next == '-' -> {
                            out.append('-')
                            index += 1
                        }

                        next == '\\' -> {
                            val escaped = readCSSEscape() ?: return null
                            out.append(escaped)
                        }

                        isIdentStart(next) -> {
                            out.append(next)
                            index += 1
                        }

                        else -> return null
                    }
                }

                '\\' -> {
                    val escaped = readCSSEscape() ?: return null
                    out.append(escaped)
                }

                else -> {
                    if (!isIdentStart(c)) return null
                    out.append(c)
                    index += 1
                }
            }

            while (index < count) {
                val c = source[index]
                if (c == '\\') {
                    val escaped = readCSSEscape() ?: return null
                    out.append(escaped)
                } else if (isIdentChar(c)) {
                    out.append(c)
                    index += 1
                } else {
                    break
                }
            }

            return out.toString().ifEmpty { null }
        }

        private fun readCSSEscape(): String? {
            if (peek() != '\\') return null
            index += 1
            if (index >= count) return null
            val first = source[index]
            if (isHexDigit(first)) {
                val hex = StringBuilder(6)
                var hexCount = 0
                while (index < count && hexCount < 6 && isHexDigit(source[index])) {
                    hex.append(source[index])
                    index += 1
                    hexCount += 1
                }
                if (index < count && isASCIIWhitespace(source[index])) {
                    index += 1
                }
                val codePoint = hex.toString().toIntOrNull(16)
                return if (codePoint != null && codePoint in 1..0x10FFFF && !Character.isSurrogate(codePoint.toChar())) {
                    String(Character.toChars(codePoint))
                } else {
                    "\uFFFD"
                }
            }
            index += 1
            return first.toString()
        }

        private fun isHexDigit(ch: Char): Boolean =
            (ch in '0'..'9') || (ch in 'A'..'F') || (ch in 'a'..'f')

        private fun parseAttributeSelector(): VSSSimpleSelector? {
            if (peek() != '[') return null
            index += 1
            skipWhitespace()

            val attrName = readCSSIdentifier() ?: return null
            skipWhitespace()

            if (peek() == ']') {
                index += 1
                return VSSSimpleSelector.Attribute(
                    name = attrName,
                    op = VSSAttributeOperator.EXISTS,
                    value = null,
                    caseSensitivity = VSSAttributeCaseSensitivity.SENSITIVE,
                )
            }

            val c = peek() ?: return null
            val op = if (c == '=') {
                index += 1
                VSSAttributeOperator.EQUALS
            } else if (peek(1) == '=') {
                val mapped = when (c) {
                    '~' -> VSSAttributeOperator.INCLUDES
                    '|' -> VSSAttributeOperator.DASH_MATCH
                    '^' -> VSSAttributeOperator.PREFIX
                    '$' -> VSSAttributeOperator.SUFFIX
                    '*' -> VSSAttributeOperator.SUBSTRING
                    else -> return null
                }
                index += 2
                mapped
            } else {
                return null
            }

            skipWhitespace()

            val value = if (peek() == '"' || peek() == '\'') {
                readQuotedString() ?: return null
            } else {
                readCSSIdentifier() ?: return null
            }

            skipWhitespace()

            var sensitivity = VSSAttributeCaseSensitivity.SENSITIVE
            val flag = peek()
            if (flag == 'i' || flag == 'I' || flag == 's' || flag == 'S') {
                index += 1
                sensitivity = if (flag == 'i' || flag == 'I') {
                    VSSAttributeCaseSensitivity.INSENSITIVE
                } else {
                    VSSAttributeCaseSensitivity.SENSITIVE
                }
                skipWhitespace()
            }

            if (peek() != ']') return null
            index += 1
            return VSSSimpleSelector.Attribute(
                name = attrName,
                op = op,
                value = value,
                caseSensitivity = sensitivity,
            )
        }

        private fun readQuotedString(): String? {
            val quote = peek()
            if (quote != '"' && quote != '\'') return null
            index += 1
            val out = StringBuilder()
            while (index < count) {
                val c = source[index]
                if (c == '\\') {
                    val escaped = readCSSEscape() ?: return null
                    out.append(escaped)
                    continue
                }
                if (c == quote) {
                    index += 1
                    return out.toString()
                }
                out.append(c)
                index += 1
            }
            return null
        }

        private fun readBalancedParenArgument(): String? {
            if (peek() != '(') return null
            index += 1
            val start = index
            var parenDepth = 1
            var activeQuote: Char? = null

            while (index < count && parenDepth > 0) {
                val c = source[index]
                val quote = activeQuote
                if (quote != null) {
                    if (c == '\\' && index + 1 < count) {
                        index += 2
                        continue
                    }
                    if (c == quote) activeQuote = null
                    index += 1
                    continue
                }
                if (c == '"' || c == '\'') {
                    activeQuote = c
                    index += 1
                    continue
                }
                if (c == '(') {
                    parenDepth += 1
                } else if (c == ')') {
                    parenDepth -= 1
                    if (parenDepth == 0) {
                        val content = source.substring(start, index)
                        index += 1
                        return content
                    }
                }
                index += 1
            }
            return null
        }

        private fun parsePseudoElement(): VSSPseudoElement? {
            val rawName = readCSSIdentifier() ?: return null
            if (rawName.lowercase() != "slot" || peek() != '(') return null
            val arg = readBalancedParenArgument() ?: return null
            val trimmed = arg.trim()
            if (trimmed.isEmpty()) return null
            val slotScan = SelectorParser(trimmed, allowNesting = false, allowHas = false, depth = depth + 1)
            val slotName = slotScan.readCSSIdentifier() ?: return null
            if (!slotScan.isAtEnd) return null
            return VSSPseudoElement.Slot(slotName)
        }

        private fun parsePseudoClass(): VSSPseudoClass? {
            val rawName = readCSSIdentifier() ?: return null
            val name = rawName.lowercase()

            if (peek() == '(') {
                val arg = readBalancedParenArgument() ?: return null
                if (depth >= LocalVSSLimits.maxNestingDepth) return null

                return when (name) {
                    "is" -> {
                        val inner = SelectorParser(arg, allowNesting = allowNesting, allowHas = allowHas, depth = depth + 1)
                        val list = inner.parseComplexSelectorList(forgiving = true) ?: return null
                        VSSPseudoClass.IsSelectors(list)
                    }

                    "where" -> {
                        val inner = SelectorParser(arg, allowNesting = allowNesting, allowHas = allowHas, depth = depth + 1)
                        val list = inner.parseComplexSelectorList(forgiving = true) ?: return null
                        VSSPseudoClass.WhereSelectors(list)
                    }

                    "not" -> {
                        val inner = SelectorParser(arg, allowNesting = allowNesting, allowHas = allowHas, depth = depth + 1)
                        val list = inner.parseComplexSelectorList(forgiving = false)
                        if (list.isNullOrEmpty()) return null
                        VSSPseudoClass.NotSelectors(list)
                    }

                    "has" -> {
                        if (!allowHas) return null
                        val inner = SelectorParser(arg, allowNesting = allowNesting, allowHas = false, depth = depth + 1)
                        val list = inner.parseRelativeSelectorList()
                        if (list.isNullOrEmpty()) return null
                        VSSPseudoClass.HasSelectors(list)
                    }

                    "nth-child" -> {
                        val expr = parseNthExpression(arg) ?: return null
                        VSSPseudoClass.NthChild(expr)
                    }

                    "nth-last-child" -> {
                        val expr = parseNthExpression(arg) ?: return null
                        VSSPseudoClass.NthLastChild(expr)
                    }

                    else -> null
                }
            }

            return when (name) {
                "root" -> VSSPseudoClass.Root
                "first-child" -> VSSPseudoClass.FirstChild
                "last-child" -> VSSPseudoClass.LastChild
                "only-child" -> VSSPseudoClass.OnlyChild
                "empty" -> VSSPseudoClass.Empty
                "hover" -> VSSPseudoClass.Hover
                "active" -> VSSPseudoClass.Active
                "focus" -> VSSPseudoClass.Focus
                "focus-visible" -> VSSPseudoClass.FocusVisible
                "focus-within" -> VSSPseudoClass.FocusWithin
                "disabled" -> VSSPseudoClass.Disabled
                "enabled" -> VSSPseudoClass.Enabled
                "checked" -> VSSPseudoClass.Checked
                "invalid" -> VSSPseudoClass.Invalid
                "placeholder-shown" -> VSSPseudoClass.PlaceholderShown
                else -> null
            }
        }

        private fun parseNthExpression(raw: String): VSSNthExpression? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null

            val ofRange = findTopLevelOfClause(trimmed)
            val anbPart: String
            val ofSelectors: List<VSSComplexSelector>?
            if (ofRange != null) {
                anbPart = trimmed.substring(0, ofRange.first).trim()
                val selPart = trimmed.substring(ofRange.last + 1).trim()
                val sub = SelectorParser(selPart, allowNesting = allowNesting, allowHas = allowHas, depth = depth + 1)
                val parsedOf = sub.parseComplexSelectorList(forgiving = false)
                if (parsedOf.isNullOrEmpty()) return null
                ofSelectors = parsedOf
            } else {
                anbPart = trimmed
                ofSelectors = null
            }

            val lowered = anbPart.lowercase()
            if (lowered == "odd") return VSSNthExpression(a = 2, b = 1, ofSelectors = ofSelectors)
            if (lowered == "even") return VSSNthExpression(a = 2, b = 0, ofSelectors = ofSelectors)

            val nIdx = lowered.indexOf('n')
            if (nIdx < 0) {
                val b = parseStrictSignedInt(lowered) ?: return null
                return VSSNthExpression(a = 0, b = b, ofSelectors = ofSelectors)
            }

            val aRaw = lowered.substring(0, nIdx)
            val afterN = lowered.substring(nIdx + 1).trim()
            val a = when {
                aRaw.isEmpty() || aRaw == "+" -> 1
                aRaw == "-" -> -1
                else -> parseStrictSignedInt(aRaw) ?: return null
            }

            if (afterN.isEmpty()) {
                return VSSNthExpression(a = a, b = 0, ofSelectors = ofSelectors)
            }

            val signChar = afterN[0]
            if (signChar != '+' && signChar != '-') return null
            val bDigits = afterN.substring(1).trim()
            if (bDigits.isEmpty() || !bDigits.all { it in '0'..'9' }) return null
            val magnitude = bDigits.toIntOrNull() ?: return null
            val b = if (signChar == '-') -magnitude else magnitude
            return VSSNthExpression(a = a, b = b, ofSelectors = ofSelectors)
        }

        private fun parseStrictSignedInt(raw: String): Int? {
            if (raw.isEmpty()) return null
            val digits = if (raw[0] == '+' || raw[0] == '-') raw.substring(1) else raw
            if (digits.isEmpty() || !digits.all { it in '0'..'9' }) return null
            return raw.toIntOrNull()
        }

        private fun findTopLevelOfClause(input: String): IntRange? {
            val lower = input.lowercase()
            var i = 0
            var parenDepth = 0
            var bracketDepth = 0
            var activeQuote: Char? = null

            while (i < lower.length) {
                val ch = lower[i]
                val quote = activeQuote
                if (quote != null) {
                    if (ch == '\\') {
                        i += 2
                        continue
                    }
                    if (ch == quote) activeQuote = null
                    i += 1
                    continue
                }
                if (ch == '"' || ch == '\'') {
                    activeQuote = ch
                    i += 1
                    continue
                }
                when (ch) {
                    '(' -> parenDepth += 1
                    ')' -> if (parenDepth > 0) parenDepth -= 1
                    '[' -> bracketDepth += 1
                    ']' -> if (bracketDepth > 0) bracketDepth -= 1
                }
                if (parenDepth == 0 && bracketDepth == 0 && ch == 'o') {
                    val prevOK = i > 0 && isASCIIWhitespace(lower[i - 1])
                    if (prevOK && i + 2 < lower.length && lower[i + 1] == 'f' && isASCIIWhitespace(lower[i + 2])) {
                        return i..(i + 1)
                    }
                }
                i += 1
            }
            return null
        }
    }

    // MARK: - Media Query Parser (§9.2)

    private object MediaQueryParser {
        fun parseList(source: String): VSSMediaQueryList {
            val parts = splitTopLevel(source, ',')
            val queries = mutableListOf<VSSMediaQuery>()
            for (part in parts) {
                val trimmed = part.trim()
                if (trimmed.isEmpty()) {
                    queries.add(VSSMediaQuery(isInvalid = true))
                } else {
                    queries.add(parseSingleQuery(trimmed))
                }
            }
            if (queries.isEmpty()) {
                queries.add(VSSMediaQuery(mediaType = VSSMediaType.All))
            }
            return VSSMediaQueryList(queries)
        }

        private fun parseSingleQuery(raw: String): VSSMediaQuery {
            val scan = MiniScanner(raw)
            scan.skipWhitespace()
            if (scan.isAtEnd) return VSSMediaQuery(isInvalid = true)

            if (scan.peek() == '(') {
                val cond = parseCondition(raw, depth = 0)
                return VSSMediaQuery(
                    negated = false,
                    mediaType = null,
                    condition = cond,
                    isInvalid = cond == VSSMediaCondition.Invalid,
                )
            }

            val leadingModifier = when {
                scan.consumeKeywordCaseInsensitive("not") -> "not"
                scan.consumeKeywordCaseInsensitive("only") -> "only"
                else -> null
            }

            scan.skipWhitespace()
            if (leadingModifier == "not" && scan.peek() == '(') {
                val cond = parseCondition(raw, depth = 0)
                return VSSMediaQuery(
                    negated = false,
                    mediaType = null,
                    condition = cond,
                    isInvalid = cond == VSSMediaCondition.Invalid,
                )
            }

            val typeStart = scan.index
            while (scan.index < scan.count && isIdentChar(scan.charAt(scan.index))) {
                scan.index += 1
            }
            val typeName = scan.substring(typeStart, scan.index).lowercase()
            if (typeName.isEmpty() || typeName in setOf("and", "or", "not", "only")) {
                return VSSMediaQuery(isInvalid = true)
            }

            val mediaType = when (typeName) {
                "all" -> VSSMediaType.All
                "screen" -> VSSMediaType.Screen
                "print" -> VSSMediaType.Print
                "speech" -> VSSMediaType.Speech
                else -> VSSMediaType.Other(typeName)
            }

            scan.skipWhitespace()
            if (scan.isAtEnd) {
                return VSSMediaQuery(
                    negated = leadingModifier == "not",
                    mediaType = mediaType,
                    condition = null,
                    isInvalid = false,
                )
            }

            if (!scan.consumeKeywordCaseInsensitive("and")) {
                return VSSMediaQuery(isInvalid = true)
            }
            scan.skipWhitespace()
            val cond = parseCondition(scan.remainingString(), depth = 0)
            return VSSMediaQuery(
                negated = leadingModifier == "not",
                mediaType = mediaType,
                condition = cond,
                isInvalid = cond == VSSMediaCondition.Invalid,
            )
        }

        private fun parseCondition(raw: String, depth: Int): VSSMediaCondition {
            if (depth > LocalVSSLimits.maxNestingDepth) return VSSMediaCondition.Invalid
            val scan = MiniScanner(raw)
            scan.skipWhitespace()
            if (scan.isAtEnd) return VSSMediaCondition.Invalid

            if (scan.consumeKeywordCaseInsensitive("not")) {
                scan.skipWhitespace()
                val inner = if (scan.peek() == '(') scan.readParenthesizedContent() else null
                if (inner == null) return VSSMediaCondition.Invalid
                scan.skipWhitespace()
                if (!scan.isAtEnd) return VSSMediaCondition.Invalid
                val child = parseInParens(inner, depth + 1)
                return if (child == VSSMediaCondition.Invalid) VSSMediaCondition.Invalid else VSSMediaCondition.Not(child)
            }

            val firstInner = if (scan.peek() == '(') scan.readParenthesizedContent() else null
            if (firstInner == null) return VSSMediaCondition.Invalid
            val items = mutableListOf(parseInParens(firstInner, depth + 1))
            var combinator: String? = null

            while (true) {
                scan.skipWhitespace()
                if (scan.isAtEnd) break

                val op = when {
                    scan.consumeKeywordCaseInsensitive("and") -> "and"
                    scan.consumeKeywordCaseInsensitive("or") -> "or"
                    else -> return VSSMediaCondition.Invalid
                }

                if (combinator != null && combinator != op) {
                    return VSSMediaCondition.Invalid
                }
                combinator = op

                scan.skipWhitespace()
                val nextInner = if (scan.peek() == '(') scan.readParenthesizedContent() else null
                if (nextInner == null) return VSSMediaCondition.Invalid
                items.add(parseInParens(nextInner, depth + 1))
            }

            if (items.size == 1) return items[0]
            return if (combinator == "or") VSSMediaCondition.Or(items) else VSSMediaCondition.And(items)
        }

        private fun parseInParens(inner: String, depth: Int): VSSMediaCondition {
            if (depth > LocalVSSLimits.maxNestingDepth) return VSSMediaCondition.Invalid
            val trimmed = inner.trim()
            if (trimmed.isEmpty()) return VSSMediaCondition.Invalid

            if (trimmed.first() == '(') {
                return parseCondition(trimmed, depth + 1)
            }
            val checkNot = MiniScanner(trimmed)
            if (checkNot.consumeKeywordCaseInsensitive("not")) {
                checkNot.skipWhitespace()
                if (checkNot.peek() == '(') {
                    return parseCondition(trimmed, depth + 1)
                }
            }

            val feature = parseMediaFeature(trimmed) ?: return VSSMediaCondition.Invalid
            return VSSMediaCondition.Feature(feature)
        }

        private fun parseMediaFeature(raw: String): VSSMediaFeature? {
            val colonIdx = raw.indexOf(':')
            if (colonIdx >= 0) {
                val name = raw.substring(0, colonIdx).trim().lowercase()
                val value = raw.substring(colonIdx + 1).trim()
                if (!isSimpleFeatureName(name) || value.isEmpty()) return null
                return VSSMediaFeature.Exact(name = name, value = value)
            }

            val tokens = splitRangeTokens(raw)
            if (tokens.size == 1) {
                val name = tokens[0].trim().lowercase()
                return if (isSimpleFeatureName(name)) VSSMediaFeature.BooleanFeature(name) else null
            }

            if (tokens.size == 3) {
                val op = VSSComparisonOp.fromSymbol(tokens[1]) ?: return null
                val left = tokens[0].trim()
                val right = tokens[2].trim()
                if (left.isEmpty() || right.isEmpty()) return null
                return when {
                    isSimpleFeatureName(left.lowercase()) -> VSSMediaFeature.Range(
                        name = left.lowercase(),
                        comparisons = listOf(VSSMediaRangeComparison(op, right)),
                    )

                    isSimpleFeatureName(right.lowercase()) -> VSSMediaFeature.Range(
                        name = right.lowercase(),
                        comparisons = listOf(VSSMediaRangeComparison(op.flipped, left)),
                    )

                    else -> null
                }
            }

            if (tokens.size == 5) {
                val op1 = VSSComparisonOp.fromSymbol(tokens[1]) ?: return null
                val op2 = VSSComparisonOp.fromSymbol(tokens[3]) ?: return null
                val v1 = tokens[0].trim()
                val mid = tokens[2].trim().lowercase()
                val v2 = tokens[4].trim()
                if (v1.isEmpty() || v2.isEmpty() || !isSimpleFeatureName(mid)) return null

                val bothAscending = (op1 == VSSComparisonOp.LESS_THAN || op1 == VSSComparisonOp.LESS_THAN_OR_EQUAL) &&
                    (op2 == VSSComparisonOp.LESS_THAN || op2 == VSSComparisonOp.LESS_THAN_OR_EQUAL)
                val bothDescending = (op1 == VSSComparisonOp.GREATER_THAN || op1 == VSSComparisonOp.GREATER_THAN_OR_EQUAL) &&
                    (op2 == VSSComparisonOp.GREATER_THAN || op2 == VSSComparisonOp.GREATER_THAN_OR_EQUAL)
                if (!bothAscending && !bothDescending) return null

                return VSSMediaFeature.Range(
                    name = mid,
                    comparisons = listOf(
                        VSSMediaRangeComparison(op1.flipped, v1),
                        VSSMediaRangeComparison(op2, v2),
                    ),
                )
            }

            return null
        }

        private fun isSimpleFeatureName(raw: String): Boolean {
            if (raw.isEmpty()) return false
            for (i in raw.indices) {
                val ch = raw[i]
                if (i == 0) {
                    if (ch !in 'a'..'z' && ch != '-') return false
                } else {
                    if (ch !in 'a'..'z' && ch !in '0'..'9' && ch != '-') return false
                }
            }
            return true
        }

        private fun splitRangeTokens(raw: String): List<String> {
            val out = mutableListOf<String>()
            val current = StringBuilder()
            var i = 0
            while (i < raw.length) {
                val c = raw[i]
                if (c == '<' || c == '>' || c == '=') {
                    if (current.isNotEmpty()) {
                        out.add(current.toString())
                        current.setLength(0)
                    }
                    if ((c == '<' || c == '>') && i + 1 < raw.length && raw[i + 1] == '=') {
                        out.add("$c=")
                        i += 2
                    } else {
                        out.add(c.toString())
                        i += 1
                    }
                    continue
                }
                current.append(c)
                i += 1
            }
            if (current.isNotEmpty()) out.add(current.toString())
            return out
        }
    }

    // MARK: - Supports Condition Parser (§9.3)

    private object SupportsParser {
        fun parse(raw: String, allowBareQuery: Boolean, depth: Int): VSSSupportsCondition {
            if (depth > LocalVSSLimits.maxNestingDepth) return VSSSupportsCondition.Invalid
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return VSSSupportsCondition.Invalid

            val scan = MiniScanner(trimmed)
            scan.skipWhitespace()

            if (scan.consumeKeywordCaseInsensitive("not")) {
                scan.skipWhitespace()
                val inner = if (scan.peek() == '(') scan.readParenthesizedContent() else null
                if (inner == null) return VSSSupportsCondition.Invalid
                scan.skipWhitespace()
                if (!scan.isAtEnd) return VSSSupportsCondition.Invalid
                val child = parseInParens(inner, depth + 1)
                return if (child == VSSSupportsCondition.Invalid) {
                    VSSSupportsCondition.Invalid
                } else {
                    VSSSupportsCondition.Not(child)
                }
            }

            if (scan.peek() == '(') {
                val firstInner = scan.readParenthesizedContent() ?: return VSSSupportsCondition.Invalid
                val items = mutableListOf(parseInParens(firstInner, depth + 1))
                var combinator: String? = null

                while (true) {
                    scan.skipWhitespace()
                    if (scan.isAtEnd) break

                    val op = when {
                        scan.consumeKeywordCaseInsensitive("and") -> "and"
                        scan.consumeKeywordCaseInsensitive("or") -> "or"
                        else -> return VSSSupportsCondition.Invalid
                    }

                    if (combinator != null && combinator != op) return VSSSupportsCondition.Invalid
                    combinator = op

                    scan.skipWhitespace()
                    val nextInner = if (scan.peek() == '(') scan.readParenthesizedContent() else null
                    if (nextInner == null) return VSSSupportsCondition.Invalid
                    items.add(parseInParens(nextInner, depth + 1))
                }

                if (items.size == 1) return items[0]
                return if (combinator == "or") VSSSupportsCondition.Or(items) else VSSSupportsCondition.And(items)
            }

            return if (allowBareQuery) parseLeafQuery(trimmed) else VSSSupportsCondition.Invalid
        }

        private fun parseInParens(inner: String, depth: Int): VSSSupportsCondition {
            if (depth > LocalVSSLimits.maxNestingDepth) return VSSSupportsCondition.Invalid
            val trimmed = inner.trim()
            if (trimmed.isEmpty()) return VSSSupportsCondition.Invalid

            if (trimmed.first() == '(') {
                return parse(trimmed, allowBareQuery = false, depth = depth + 1)
            }
            val checkNot = MiniScanner(trimmed)
            if (checkNot.consumeKeywordCaseInsensitive("not")) {
                checkNot.skipWhitespace()
                if (checkNot.peek() == '(') {
                    return parse(trimmed, allowBareQuery = false, depth = depth + 1)
                }
            }

            return parseLeafQuery(trimmed)
        }

        private fun parseLeafQuery(trimmed: String): VSSSupportsCondition {
            val scan = MiniScanner(trimmed)
            scan.skipWhitespace()

            val nameStart = scan.index
            while (scan.index < scan.count && isIdentChar(scan.charAt(scan.index))) {
                scan.index += 1
            }
            if (scan.index <= nameStart) return VSSSupportsCondition.Invalid
            val ident = scan.substring(nameStart, scan.index)

            val rawArgs = if (scan.peek() == '(') scan.readParenthesizedContent() else null
            if (rawArgs == null) return VSSSupportsCondition.Invalid
            scan.skipWhitespace()
            if (!scan.isAtEnd) return VSSSupportsCondition.Invalid

            if (ident.lowercase() == "element") {
                val tagName = rawArgs.trim()
                if (tagName.isEmpty() || !tagName.all { isIdentChar(it) }) {
                    return VSSSupportsCondition.Invalid
                }
                return VSSSupportsCondition.Element(tagName)
            }

            val trimmedArgs = rawArgs.trim()
            if (trimmedArgs.isEmpty()) {
                return VSSSupportsCondition.Modifier(
                    name = ident,
                    arguments = null,
                    normalizedQuery = "$ident()",
                )
            }

            val normalizedArgs = normalizeModifierArguments(trimmedArgs)
            return VSSSupportsCondition.Modifier(
                name = ident,
                arguments = normalizedArgs,
                normalizedQuery = "$ident($normalizedArgs)",
            )
        }

        private fun normalizeModifierArguments(raw: String): String {
            val out = StringBuilder(raw.length)
            var i = 0
            var activeQuote: Char? = null
            var lastWasSpace = false

            while (i < raw.length) {
                val ch = raw[i]
                val quote = activeQuote
                if (quote != null) {
                    out.append(ch)
                    if (ch == '\\' && i + 1 < raw.length) {
                        i += 1
                        out.append(raw[i])
                    } else if (ch == quote) {
                        activeQuote = null
                    }
                    lastWasSpace = false
                    i += 1
                    continue
                }
                if (ch == '"' || ch == '\'') {
                    activeQuote = ch
                    out.append(ch)
                    lastWasSpace = false
                    i += 1
                    continue
                }
                if (isASCIIWhitespace(ch)) {
                    if (!lastWasSpace) {
                        out.append(' ')
                        lastWasSpace = true
                    }
                    i += 1
                    continue
                }
                out.append(ch)
                lastWasSpace = false
                i += 1
            }

            return out.toString().trim()
        }
    }
}
