package dev.fyre.showcase

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight

/**
 * Lightweight Compose [AnnotatedString] syntax highlighter for VML (`text/jetpack+vml`) and
 * VSS (`text/jetpack+vss`) source tabs inside the Showcase Source Inspector.
 */
object FyreSyntaxHighlighter {

    data class Palette(
        val tag: Color,
        val attribute: Color,
        val string: Color,
        val comment: Color,
        val keyword: Color,
        val selector: Color,
        val variable: Color,
        val number: Color,
        val punctuation: Color,
    )

    val LightPalette = Palette(
        tag = Color(0xFF1D4ED8),
        attribute = Color(0xFF0F766E),
        string = Color(0xFFB45309),
        comment = Color(0xFF6B7280),
        keyword = Color(0xFF7C3AED),
        selector = Color(0xFF0369A1),
        variable = Color(0xFF9333EA),
        number = Color(0xFFBE185D),
        punctuation = Color(0xFF475569),
    )

    val DarkPalette = Palette(
        tag = Color(0xFF60A5FA),
        attribute = Color(0xFF2DD4BF),
        string = Color(0xFFFBBF24),
        comment = Color(0xFF94A3B8),
        keyword = Color(0xFFC084FC),
        selector = Color(0xFF38BDF8),
        variable = Color(0xFFE879F9),
        number = Color(0xFFF472B6),
        punctuation = Color(0xFF94A3B8),
    )

    /** Highlights a VML document (DOCTYPE, XML comments, element tags, attributes, string values). */
    fun highlightVML(source: String, darkTheme: Boolean = false): AnnotatedString {
        val palette = if (darkTheme) DarkPalette else LightPalette
        return buildAnnotatedString {
            append(source)
            val len = source.length
            var i = 0
            while (i < len) {
                // XML comment <!-- ... -->
                if (source.startsWith("<!--", i)) {
                    val end = source.indexOf("-->", i + 4).let { if (it < 0) len else it + 3 }
                    addStyle(SpanStyle(color = palette.comment, fontStyle = FontStyle.Italic), i, end)
                    i = end
                    continue
                }
                // DOCTYPE <!doctype ...>
                if (source.startsWith("<!", i)) {
                    val end = source.indexOf('>', i + 2).let { if (it < 0) len else it + 1 }
                    addStyle(SpanStyle(color = palette.keyword, fontWeight = FontWeight.SemiBold), i, end)
                    i = end
                    continue
                }
                // Opening or closing tag <TagName attr="val">
                if (source[i] == '<') {
                    val tagClose = findTagClose(source, i + 1)
                    val end = if (tagClose < 0) len else tagClose + 1
                    addStyle(SpanStyle(color = palette.punctuation), i, i + 1)
                    var cursor = i + 1
                    if (cursor < end && source[cursor] == '/') {
                        addStyle(SpanStyle(color = palette.punctuation), cursor, cursor + 1)
                        cursor += 1
                    }
                    val nameStart = cursor
                    while (cursor < end && isNameChar(source[cursor])) cursor += 1
                    if (cursor > nameStart) {
                        addStyle(SpanStyle(color = palette.tag, fontWeight = FontWeight.SemiBold), nameStart, cursor)
                    }
                    // Scan attributes inside tag
                    while (cursor < end) {
                        val c = source[cursor]
                        if (c == '>' || c == '/') {
                            addStyle(SpanStyle(color = palette.punctuation), cursor, cursor + 1)
                            cursor += 1
                            continue
                        }
                        if (c == '"' || c == '\'') {
                            val strEnd = findQuotedEnd(source, cursor, c, end)
                            addStyle(SpanStyle(color = palette.string), cursor, strEnd)
                            cursor = strEnd
                            continue
                        }
                        if (isNameStart(c)) {
                            val attrStart = cursor
                            while (cursor < end && isNameChar(source[cursor])) cursor += 1
                            addStyle(SpanStyle(color = palette.attribute), attrStart, cursor)
                            continue
                        }
                        cursor += 1
                    }
                    i = end
                    continue
                }
                i += 1
            }
        }
    }

    /** Highlights a VSS stylesheet (comments, `@rules`, `--tokens`, strings, hex colors, numbers, modifier calls). */
    fun highlightVSS(source: String, darkTheme: Boolean = false): AnnotatedString {
        val palette = if (darkTheme) DarkPalette else LightPalette
        return buildAnnotatedString {
            append(source)
            val len = source.length
            var i = 0
            while (i < len) {
                val ch = source[i]
                // Block comment /* ... */
                if (ch == '/' && i + 1 < len && source[i + 1] == '*') {
                    val end = source.indexOf("*/", i + 2).let { if (it < 0) len else it + 2 }
                    addStyle(SpanStyle(color = palette.comment, fontStyle = FontStyle.Italic), i, end)
                    i = end
                    continue
                }
                // Line comment // ...
                if (ch == '/' && i + 1 < len && source[i + 1] == '/') {
                    val end = source.indexOf('\n', i + 2).let { if (it < 0) len else it }
                    addStyle(SpanStyle(color = palette.comment, fontStyle = FontStyle.Italic), i, end)
                    i = end
                    continue
                }
                // Quoted strings
                if (ch == '"' || ch == '\'') {
                    val end = findQuotedEnd(source, i, ch, len)
                    addStyle(SpanStyle(color = palette.string), i, end)
                    i = end
                    continue
                }
                // @at-rule
                if (ch == '@') {
                    var cursor = i + 1
                    while (cursor < len && isNameChar(source[cursor])) cursor += 1
                    addStyle(SpanStyle(color = palette.keyword, fontWeight = FontWeight.SemiBold), i, cursor)
                    i = cursor
                    continue
                }
                // CSS custom property --token or $binding
                if ((ch == '-' && i + 1 < len && source[i + 1] == '-') || ch == '$') {
                    var cursor = i + 1
                    while (cursor < len && isNameChar(source[cursor])) cursor += 1
                    if (cursor > i + 1) {
                        addStyle(SpanStyle(color = palette.variable), i, cursor)
                        i = cursor
                        continue
                    }
                }
                // Hex color literal #RRGGBB / #AARRGGBB
                if (ch == '#' && i + 1 < len && isHexChar(source[i + 1])) {
                    var cursor = i + 1
                    while (cursor < len && isHexChar(source[cursor])) cursor += 1
                    addStyle(SpanStyle(color = palette.number, fontWeight = FontWeight.Medium), i, cursor)
                    i = cursor
                    continue
                }
                // Numeric literal with optional unit (16.dp, 14.sp, 0.5f, 100%)
                if (ch.isDigit()) {
                    var cursor = i
                    while (cursor < len && (source[cursor].isDigit() || source[cursor] == '.')) cursor += 1
                    while (cursor < len && (source[cursor].isLetter() || source[cursor] == '%')) cursor += 1
                    addStyle(SpanStyle(color = palette.number), i, cursor)
                    i = cursor
                    continue
                }
                // Identifier: keyword, PascalCase element selector, or modifier call
                if (isNameStart(ch)) {
                    var cursor = i + 1
                    while (cursor < len && isNameChar(source[cursor])) cursor += 1
                    val token = source.substring(i, cursor)
                    when {
                        token == "reset" || token == "var" || token == "attr" || token == "true" || token == "false" -> {
                            addStyle(SpanStyle(color = palette.keyword, fontWeight = FontWeight.SemiBold), i, cursor)
                        }

                        cursor < len && source[cursor] == '(' -> {
                            addStyle(SpanStyle(color = palette.attribute, fontWeight = FontWeight.Medium), i, cursor)
                        }

                        token.first().isUpperCase() -> {
                            addStyle(SpanStyle(color = palette.selector, fontWeight = FontWeight.SemiBold), i, cursor)
                        }
                    }
                    i = cursor
                    continue
                }
                if (ch == '{' || ch == '}' || ch == ';' || ch == ':' || ch == '.') {
                    addStyle(SpanStyle(color = palette.punctuation), i, i + 1)
                }
                i += 1
            }
        }
    }

    /** Filters showcase routes matching [query] against title, path, subtitle, or section title. */
    fun filterRoutes(routes: List<ShowcaseRoute>, query: String): List<ShowcaseRoute> {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return routes
        return routes.filter { route ->
            route.title.lowercase().contains(needle) ||
                route.path.lowercase().contains(needle) ||
                route.subtitle.lowercase().contains(needle) ||
                route.section.title.lowercase().contains(needle)
        }
    }

    private fun findTagClose(source: String, start: Int): Int {
        var i = start
        var quote: Char? = null
        while (i < source.length) {
            val c = source[i]
            if (quote != null) {
                if (c == '\\' && i + 1 < source.length) {
                    i += 2
                    continue
                }
                if (c == quote) quote = null
            } else {
                if (c == '"' || c == '\'') quote = c
                else if (c == '>') return i
            }
            i += 1
        }
        return -1
    }

    private fun findQuotedEnd(source: String, start: Int, quote: Char, limit: Int): Int {
        var i = start + 1
        while (i < limit) {
            if (source[i] == '\\' && i + 1 < limit) {
                i += 2
                continue
            }
            if (source[i] == quote) return i + 1
            i += 1
        }
        return limit
    }

    private fun isNameStart(c: Char): Boolean = c.isLetter() || c == '_'
    private fun isNameChar(c: Char): Boolean = c.isLetterOrDigit() || c == '_' || c == '-' || c == ':'
    private fun isHexChar(c: Char): Boolean = c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'
}
