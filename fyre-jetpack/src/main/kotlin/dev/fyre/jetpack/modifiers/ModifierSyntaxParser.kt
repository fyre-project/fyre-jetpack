package dev.fyre.jetpack.modifiers

/**
 * Hand-written, zero-dependency, bounded parser for Jetpack Compose VML `style="..."` and VSS
 * modifier statements.
 *
 * Supports:
 * - Optional leading `Modifier.` or `.` prefix
 * - Dot-chaining (`fillMaxWidth().padding(16.dp).clip(RoundedCornerShape(12.dp))`)
 * - Semicolon and newline statement separation (`fillMaxWidth(); padding(16.dp)`)
 * - Both Kotlin (`horizontal = 16.dp`) and CSS/VML (`elevation: 4.dp`) named arguments
 * - Compose units (`16.dp`, `24.sp`, `0.5f`, `45deg`, `45f`, `0xFF2563EB`)
 * - CSS colors (`#2563eb`, `#2563ebcc`, `rgb(...)`, `rgba(...)`, `hsl(...)`, `hsla(...)`)
 * - Compose `Color(...)` / `Color.Blue` / `Color.Black.copy(alpha = 0.2f)`
 * - Single & double quoted strings (rejecting interpolation)
 * - Two-way `$binding`, `:slotName`, and `attr(name [type(<t>)][, fallback])`
 * - Strict safety budgets: 32 KB max input, 128 max modifiers, 64 max nesting depth, 1,024 max AST nodes.
 */
object ModifierSyntaxParser {
    const val MAX_INPUT_BYTES: Int = 32_768
    const val MAX_MODIFIERS: Int = 128
    const val MAX_NESTING_DEPTH: Int = 64
    const val MAX_AST_NODES: Int = 1_024

    private val DISALLOWED_KEYWORDS = setOf(
        "fun", "func", "class", "struct", "interface", "object", "val", "var", "let",
        "if", "else", "for", "while", "do", "when", "switch", "return", "throw",
        "try", "catch", "import", "package",
    )

    private sealed class Token(val position: Int) {
        class Ident(val text: String, pos: Int) : Token(pos)
        class Number(val value: Double, val unit: String?, pos: Int) : Token(pos)
        class HexInt(val value: Long, pos: Int) : Token(pos)
        class Str(val value: String, pos: Int) : Token(pos)
        class HexColor(val raw: String, pos: Int) : Token(pos)
        class LParen(pos: Int) : Token(pos)
        class RParen(pos: Int) : Token(pos)
        class LBracket(pos: Int) : Token(pos)
        class RBracket(pos: Int) : Token(pos)
        class Dot(pos: Int) : Token(pos)
        class RangeOp(val exclusiveEnd: Boolean, pos: Int) : Token(pos)
        class Comma(pos: Int) : Token(pos)
        class Colon(pos: Int) : Token(pos)
        class Equals(pos: Int) : Token(pos)
        class Semicolon(pos: Int) : Token(pos)
        class Newline(pos: Int) : Token(pos)
        class Plus(pos: Int) : Token(pos)
        class Minus(pos: Int) : Token(pos)
        class Dollar(pos: Int) : Token(pos)
        class LessThan(pos: Int) : Token(pos)
        class GreaterThan(pos: Int) : Token(pos)
        class Eof(pos: Int) : Token(pos)
    }

    /**
     * Splits a multi-statement `style="..."` attribute into individual top-level statements by
     * `;` or newline outside parentheses/brackets/strings, preserving each statement for
     * independent per-statement caching and fault isolation.
     */
    fun splitTopLevelStatements(input: String): List<String> {
        if (input.isBlank()) return emptyList()
        val out = mutableListOf<String>()
        val current = StringBuilder()
        var parenDepth = 0
        var bracketDepth = 0
        var inQuote: Char? = null
        var escaped = false

        for (ch in input) {
            if (escaped) {
                current.append(ch)
                escaped = false
                continue
            }
            if (inQuote != null) {
                current.append(ch)
                if (ch == '\\') {
                    escaped = true
                } else if (ch == inQuote) {
                    inQuote = null
                }
                continue
            }
            when (ch) {
                '"', '\'' -> {
                    inQuote = ch
                    current.append(ch)
                }

                '(' -> {
                    parenDepth += 1
                    current.append(ch)
                }

                ')' -> {
                    parenDepth = maxOf(0, parenDepth - 1)
                    current.append(ch)
                }

                '[' -> {
                    bracketDepth += 1
                    current.append(ch)
                }

                ']' -> {
                    bracketDepth = maxOf(0, bracketDepth - 1)
                    current.append(ch)
                }

                ';', '\n' -> {
                    if (parenDepth == 0 && bracketDepth == 0) {
                        val stmt = current.toString().trim()
                        if (stmt.isNotEmpty()) out.add(stmt)
                        current.setLength(0)
                    } else {
                        current.append(ch)
                    }
                }

                else -> current.append(ch)
            }
        }
        val tail = current.toString().trim()
        if (tail.isNotEmpty()) out.add(tail)
        return out
    }

    /** Parses a full style attribute or single statement into ordered [ModifierCall]s. */
    fun parse(input: String): ModifierChainParseResult {
        if (input.isBlank()) return ModifierChainParseResult(emptyList())
        val byteLen = input.toByteArray(Charsets.UTF_8).size
        if (byteLen > MAX_INPUT_BYTES) {
            return ModifierChainParseResult(
                calls = emptyList(),
                error = ModifierSyntaxError.BudgetExceeded(
                    "Modifier input ($byteLen bytes) exceeds $MAX_INPUT_BYTES-byte budget.",
                ),
            )
        }
        return try {
            val tokens = tokenize(input)
            val parser = Parser(tokens)
            val calls = parser.parseAll()
            ModifierChainParseResult(calls = calls)
        } catch (e: ModifierSyntaxError) {
            ModifierChainParseResult(calls = emptyList(), error = e)
        }
    }

    @Throws(ModifierSyntaxError::class)
    fun parseOrThrow(input: String): List<ModifierCall> {
        val result = parse(input)
        result.error?.let { throw it }
        return result.calls
    }

    private fun tokenize(input: String): List<Token> {
        val tokens = ArrayList<Token>(64)
        var i = 0
        val n = input.length

        while (i < n) {
            val ch = input[i]
            when {
                ch == '\n' -> {
                    tokens.add(Token.Newline(i))
                    i += 1
                }

                ch == '\r' || ch == ' ' || ch == '\t' -> {
                    i += 1
                }

                // Skip C-style line or block comments cleanly if present in VSS statements.
                ch == '/' && i + 1 < n && input[i + 1] == '/' -> {
                    i += 2
                    while (i < n && input[i] != '\n') i += 1
                }

                ch == '/' && i + 1 < n && input[i + 1] == '*' -> {
                    i += 2
                    var closed = false
                    while (i + 1 < n) {
                        if (input[i] == '*' && input[i + 1] == '/') {
                            i += 2
                            closed = true
                            break
                        }
                        i += 1
                    }
                    if (!closed) {
                        throw ModifierSyntaxError.UnexpectedToken("Unterminated block comment.")
                    }
                }

                ch == '{' || ch == '}' -> {
                    throw ModifierSyntaxError.DisallowedConstruct(
                        "Braces/trailing closures ('{ ... }') are not permitted in modifier syntax.",
                    )
                }

                ch == '@' -> {
                    throw ModifierSyntaxError.DisallowedConstruct(
                        "Annotations ('@...') are not permitted in modifier syntax.",
                    )
                }

                ch == '(' -> {
                    tokens.add(Token.LParen(i)); i += 1
                }

                ch == ')' -> {
                    tokens.add(Token.RParen(i)); i += 1
                }

                ch == '[' -> {
                    tokens.add(Token.LBracket(i)); i += 1
                }

                ch == ']' -> {
                    tokens.add(Token.RBracket(i)); i += 1
                }

                ch == ',' -> {
                    tokens.add(Token.Comma(i)); i += 1
                }

                ch == ':' -> {
                    tokens.add(Token.Colon(i)); i += 1
                }

                ch == '=' -> {
                    if (i + 1 < n && input[i + 1] == '=') {
                        throw ModifierSyntaxError.DisallowedConstruct("Comparison operators are not permitted in modifier syntax.")
                    }
                    tokens.add(Token.Equals(i)); i += 1
                }

                ch == ';' -> {
                    tokens.add(Token.Semicolon(i)); i += 1
                }

                ch == '+' -> {
                    tokens.add(Token.Plus(i)); i += 1
                }

                ch == '-' -> {
                    tokens.add(Token.Minus(i)); i += 1
                }

                ch == '$' -> {
                    tokens.add(Token.Dollar(i)); i += 1
                }

                ch == '<' -> {
                    tokens.add(Token.LessThan(i)); i += 1
                }

                ch == '>' -> {
                    tokens.add(Token.GreaterThan(i)); i += 1
                }

                ch == '.' -> {
                    if (i + 2 < n && input[i + 1] == '.' && input[i + 2] == '<') {
                        tokens.add(Token.RangeOp(exclusiveEnd = true, pos = i)); i += 3
                    } else if (i + 2 < n && input[i + 1] == '.' && input[i + 2] == '.') {
                        tokens.add(Token.RangeOp(exclusiveEnd = false, pos = i)); i += 3
                    } else if (i + 1 < n && input[i + 1] == '.') {
                        tokens.add(Token.RangeOp(exclusiveEnd = false, pos = i)); i += 2
                    } else if (i + 1 < n && input[i + 1].isDigit()) {
                        val start = i
                        i += 1
                        while (i < n && input[i].isDigit()) i += 1
                        val numStr = input.substring(start, i)
                        val unit = readUnitSuffix(input, i)
                        i += unit?.length ?: 0
                        val value = numStr.toDoubleOrNull()
                            ?: throw ModifierSyntaxError.UnexpectedToken("Invalid number '$numStr' at $start.")
                        tokens.add(Token.Number(value, unit, start))
                    } else {
                        tokens.add(Token.Dot(i)); i += 1
                    }
                }

                ch == '#' -> {
                    val start = i
                    i += 1
                    while (i < n && isHexDigit(input[i])) i += 1
                    val hexLen = i - start - 1
                    if (hexLen !in setOf(3, 4, 6, 8)) {
                        throw ModifierSyntaxError.UnexpectedToken(
                            "Invalid hex color '${input.substring(start, i)}' at position $start.",
                        )
                    }
                    tokens.add(Token.HexColor(input.substring(start, i), start))
                }

                ch == '"' || ch == '\'' -> {
                    val start = i
                    val quote = ch
                    i += 1
                    val sb = StringBuilder()
                    var closed = false
                    while (i < n) {
                        val c = input[i]
                        if (c == '\\') {
                            if (i + 1 >= n) break
                            val next = input[i + 1]
                            if (next == '(') {
                                throw ModifierSyntaxError.DisallowedConstruct(
                                    "String interpolation is not permitted in modifier syntax.",
                                )
                            }
                            when (next) {
                                '"' -> sb.append('"')
                                '\'' -> sb.append('\'')
                                '\\' -> sb.append('\\')
                                'n' -> sb.append('\n')
                                'r' -> sb.append('\r')
                                't' -> sb.append('\t')
                                else -> sb.append(next)
                            }
                            i += 2
                        } else if (quote == '"' && c == '$' && i + 1 < n && input[i + 1] == '{') {
                            throw ModifierSyntaxError.DisallowedConstruct(
                                "String interpolation ('\${...}') is not permitted in modifier syntax.",
                            )
                        } else if (c == quote) {
                            i += 1
                            closed = true
                            break
                        } else {
                            sb.append(c)
                            i += 1
                        }
                    }
                    if (!closed) {
                        throw ModifierSyntaxError.UnterminatedString("Unterminated string literal at position $start.")
                    }
                    tokens.add(Token.Str(sb.toString(), start))
                }

                ch.isDigit() -> {
                    val start = i
                    if (ch == '0' && i + 1 < n && (input[i + 1] == 'x' || input[i + 1] == 'X')) {
                        i += 2
                        val hexStart = i
                        while (i < n && (isHexDigit(input[i]) || input[i] == '_')) i += 1
                        val hexDigits = input.substring(hexStart, i).replace("_", "")
                        if (hexDigits.isEmpty()) {
                            throw ModifierSyntaxError.UnexpectedToken("Invalid hex literal at position $start.")
                        }
                        // Allow optional trailing L suffix on hex longs (e.g., 0xFF2563EBL)
                        if (i < n && (input[i] == 'L' || input[i] == 'l')) i += 1
                        val parsed = java.lang.Long.parseUnsignedLong(hexDigits, 16)
                        tokens.add(Token.HexInt(parsed, start))
                    } else {
                        while (i < n && input[i].isDigit()) i += 1
                        if (i + 1 < n && input[i] == '.' && input[i + 1].isDigit()) {
                            i += 1
                            while (i < n && input[i].isDigit()) i += 1
                        }
                        val numStr = input.substring(start, i)
                        val unit = readUnitSuffix(input, i)
                        i += unit?.length ?: 0
                        val value = numStr.toDoubleOrNull()
                            ?: throw ModifierSyntaxError.UnexpectedToken("Invalid number '$numStr' at position $start.")
                        if (!value.isFinite()) {
                            throw ModifierSyntaxError.UnexpectedToken("Non-finite number '$numStr' at position $start.")
                        }
                        tokens.add(Token.Number(value, unit, start))
                    }
                }

                isIdentStart(ch) -> {
                    val start = i
                    i += 1
                    while (i < n && isIdentPart(input[i])) i += 1
                    val word = input.substring(start, i)
                    if (word in DISALLOWED_KEYWORDS) {
                        throw ModifierSyntaxError.DisallowedConstruct(
                            "Keyword '$word' is not permitted in modifier syntax.",
                        )
                    }
                    tokens.add(Token.Ident(word, start))
                }

                else -> {
                    throw ModifierSyntaxError.UnexpectedToken("Unexpected character '$ch' at position $i.")
                }
            }
        }

        tokens.add(Token.Eof(n))
        return tokens
    }

    private fun readUnitSuffix(input: String, start: Int): String? {
        if (start >= input.length) return null
        val ch = input[start]
        if (ch == '%') return "%"
        if (!ch.isLetter()) return null
        var i = start
        while (i < input.length && input[i].isLetter()) i += 1
        val raw = input.substring(start, i)
        val lowered = raw.lowercase()
        return when (lowered) {
            "f", "d", "l", "dp", "sp", "px", "em", "deg", "rad" -> lowered
            else -> throw ModifierSyntaxError.UnexpectedToken("Unknown numeric unit suffix '$raw' at position $start.")
        }
    }

    private fun isHexDigit(ch: Char): Boolean =
        ch in '0'..'9' || ch in 'a'..'f' || ch in 'A'..'F'

    private fun isIdentStart(ch: Char): Boolean =
        ch in 'a'..'z' || ch in 'A'..'Z' || ch == '_'

    private fun isIdentPart(ch: Char): Boolean =
        isIdentStart(ch) || ch in '0'..'9' || ch == '-'

    private class Parser(private val tokens: List<Token>) {
        private var pos = 0
        private var depth = 0
        private var astNodes = 0

        private fun peek(offset: Int = 0): Token {
            val idx = pos + offset
            return if (idx < tokens.size) tokens[idx] else tokens.last()
        }

        private fun advance(): Token {
            val t = peek()
            if (pos < tokens.size - 1) pos += 1
            return t
        }

        private fun skipSeparators() {
            while (peek() is Token.Semicolon || peek() is Token.Newline) {
                advance()
            }
        }

        private fun skipNewlines() {
            while (peek() is Token.Newline) {
                advance()
            }
        }

        private fun bumpNode() {
            astNodes += 1
            if (astNodes > MAX_AST_NODES) {
                throw ModifierSyntaxError.BudgetExceeded(
                    "Modifier AST exceeded $MAX_AST_NODES node budget.",
                )
            }
        }

        private inline fun <T> withDepth(block: () -> T): T {
            depth += 1
            if (depth > MAX_NESTING_DEPTH) {
                throw ModifierSyntaxError.MaxDepthExceeded(
                    "Modifier expression exceeded max nesting depth ($MAX_NESTING_DEPTH).",
                )
            }
            return try {
                block()
            } finally {
                depth -= 1
            }
        }

        fun parseAll(): List<ModifierCall> {
            val calls = mutableListOf<ModifierCall>()
            skipSeparators()
            while (peek() !is Token.Eof) {
                parseChain(calls)
                skipSeparators()
            }
            return calls
        }

        private fun parseChain(out: MutableList<ModifierCall>) {
            // Optional leading `Modifier.` or `.`
            val first = peek()
            if (first is Token.Ident && first.text == "Modifier") {
                advance()
                skipNewlines()
                if (peek() is Token.Dot) {
                    advance()
                    skipNewlines()
                } else {
                    // Bare `Modifier` with no chained calls is a no-op.
                    return
                }
            } else if (first is Token.Dot) {
                advance()
                skipNewlines()
            }

            while (true) {
                val call = parseModifierCall()
                if (out.size >= MAX_MODIFIERS) {
                    throw ModifierSyntaxError.BudgetExceeded(
                        "Modifier chain exceeded maximum of $MAX_MODIFIERS modifiers.",
                    )
                }
                out.add(call)

                // Check for `.nextCall(...)` across optional newlines
                val savedPos = pos
                skipNewlines()
                if (peek() is Token.Dot) {
                    advance()
                    skipNewlines()
                    continue
                } else {
                    pos = savedPos
                    break
                }
            }

            val next = peek()
            if (next !is Token.Eof && next !is Token.Semicolon && next !is Token.Newline) {
                throw ModifierSyntaxError.UnexpectedToken(
                    "Expected '.', ';', or end of modifier statement at position ${next.position}.",
                )
            }
        }

        private fun parseModifierCall(): ModifierCall {
            val ident = peek()
            if (ident !is Token.Ident) {
                throw ModifierSyntaxError.UnexpectedToken(
                    "Expected modifier name at position ${ident.position}.",
                )
            }
            advance()
            bumpNode()
            skipNewlines()
            if (peek() !is Token.LParen) {
                throw ModifierSyntaxError.UnexpectedToken(
                    "Expected '(' after modifier '${ident.text}' at position ${peek().position}.",
                )
            }
            val args = parseArgList()
            return ModifierCall(name = ident.text, arguments = args)
        }

        private fun parseArgList(): List<ModifierArgument> = withDepth {
            if (advance() !is Token.LParen) {
                throw ModifierSyntaxError.UnexpectedToken("Expected '('.")
            }
            val args = mutableListOf<ModifierArgument>()
            skipNewlines()
            if (peek() is Token.RParen) {
                advance()
                return@withDepth args
            }
            while (true) {
                skipNewlines()
                if (peek() is Token.RParen) {
                    advance()
                    break
                }
                args.add(parseArgument())
                skipNewlines()
                when (peek()) {
                    is Token.Comma -> {
                        advance()
                        skipNewlines()
                    }

                    is Token.RParen -> {
                        advance()
                        break
                    }

                    else -> {
                        throw ModifierSyntaxError.UnexpectedToken(
                            "Expected ',' or ')' in argument list at position ${peek().position}.",
                        )
                    }
                }
            }
            args
        }

        private fun parseArgument(): ModifierArgument {
            val cur = peek()
            val next = peek(1)
            if (cur is Token.Ident && (next is Token.Equals || next is Token.Colon)) {
                advance()
                advance()
                skipNewlines()
                val value = parseExpr()
                return ModifierArgument(label = cur.text, value = value)
            }
            return ModifierArgument(label = null, value = parseExpr())
        }

        private fun parseExpr(): ModifierExpr = withDepth {
            val left = parseUnaryAndPostfix()
            val op = peek()
            if (op is Token.RangeOp) {
                advance()
                skipNewlines()
                val right = parseUnaryAndPostfix()
                bumpNode()
                ModifierExpr.RangeLit(left, right, op.exclusiveEnd)
            } else {
                left
            }
        }

        private fun parseUnaryAndPostfix(): ModifierExpr {
            val cur = peek()
            if (cur is Token.Minus || cur is Token.Plus) {
                advance()
                val inner = parsePostfix()
                return if (cur is Token.Minus) {
                    when (inner) {
                        is ModifierExpr.NumberLit -> inner.copy(value = -inner.value)
                        else -> throw ModifierSyntaxError.UnexpectedToken(
                            "Unary '-' can only be applied to numeric literals (position ${cur.position}).",
                        )
                    }
                } else {
                    inner
                }
            }
            return parsePostfix()
        }

        private fun parsePostfix(): ModifierExpr {
            var expr = parsePrimary()
            while (peek() is Token.Dot) {
                advance()
                val memberTok = peek()
                if (memberTok !is Token.Ident) {
                    throw ModifierSyntaxError.UnexpectedToken(
                        "Expected member identifier after '.' at position ${memberTok.position}.",
                    )
                }
                advance()
                bumpNode()
                val member = memberTok.text

                // Fold Compose numeric unit suffixes (`16.dp`, `24.sp`, `1.2.em`, `45.deg`).
                if (expr is ModifierExpr.NumberLit && expr.unit == null && peek() !is Token.LParen) {
                    val lowered = member.lowercase()
                    if (lowered in setOf("dp", "sp", "px", "em", "deg", "rad")) {
                        expr = expr.copy(unit = lowered)
                        continue
                    }
                }

                expr = if (peek() is Token.LParen) {
                    val args = parseArgList()
                    ModifierExpr.FunctionCall(target = expr, name = member, arguments = args)
                } else {
                    ModifierExpr.MemberAccess(target = expr, member = member)
                }
            }
            return expr
        }

        private fun parsePrimary(): ModifierExpr {
            val tok = peek()
            bumpNode()
            return when (tok) {
                is Token.Number -> {
                    advance()
                    ModifierExpr.NumberLit(tok.value, tok.unit)
                }

                is Token.HexInt -> {
                    advance()
                    ModifierExpr.HexIntLit(tok.value)
                }

                is Token.Str -> {
                    advance()
                    ModifierExpr.StringLit(tok.value)
                }

                is Token.HexColor -> {
                    advance()
                    ModifierExpr.HexColorLit(tok.raw)
                }

                is Token.Dollar -> {
                    advance()
                    val nameTok = peek()
                    if (nameTok !is Token.Ident) {
                        throw ModifierSyntaxError.UnexpectedToken(
                            "Expected binding name after '\$' at position ${nameTok.position}.",
                        )
                    }
                    advance()
                    ModifierExpr.BindingRef(nameTok.text)
                }

                is Token.Colon -> {
                    advance()
                    val nameTok = peek()
                    if (nameTok !is Token.Ident) {
                        throw ModifierSyntaxError.UnexpectedToken(
                            "Expected slot name after ':' at position ${nameTok.position}.",
                        )
                    }
                    advance()
                    ModifierExpr.SlotRef(nameTok.text)
                }

                is Token.Dot -> {
                    advance()
                    val memberTok = peek()
                    if (memberTok !is Token.Ident) {
                        throw ModifierSyntaxError.UnexpectedToken(
                            "Expected identifier after leading '.' at position ${memberTok.position}.",
                        )
                    }
                    advance()
                    if (peek() is Token.LParen) {
                        val args = parseArgList()
                        ModifierExpr.FunctionCall(target = null, name = memberTok.text, arguments = args)
                    } else {
                        ModifierExpr.MemberAccess(target = null, member = memberTok.text)
                    }
                }

                is Token.LBracket -> {
                    withDepth {
                        advance()
                        val elems = mutableListOf<ModifierExpr>()
                        skipNewlines()
                        if (peek() is Token.RBracket) {
                            advance()
                            return@withDepth ModifierExpr.ListLit(elems)
                        }
                        while (true) {
                            skipNewlines()
                            if (peek() is Token.RBracket) {
                                advance()
                                break
                            }
                            elems.add(parseExpr())
                            skipNewlines()
                            when (peek()) {
                                is Token.Comma -> {
                                    advance()
                                    skipNewlines()
                                }

                                is Token.RBracket -> {
                                    advance()
                                    break
                                }

                                else -> throw ModifierSyntaxError.UnexpectedToken(
                                    "Expected ',' or ']' in list literal at position ${peek().position}.",
                                )
                            }
                        }
                        ModifierExpr.ListLit(elems)
                    }
                }

                is Token.LParen -> {
                    withDepth {
                        advance()
                        skipNewlines()
                        val inner = parseExpr()
                        skipNewlines()
                        if (peek() !is Token.RParen) {
                            throw ModifierSyntaxError.UnexpectedToken(
                                "Expected ')' at position ${peek().position}.",
                            )
                        }
                        advance()
                        inner
                    }
                }

                is Token.Ident -> {
                    when (tok.text) {
                        "true" -> {
                            advance(); ModifierExpr.BoolLit(true)
                        }

                        "false" -> {
                            advance(); ModifierExpr.BoolLit(false)
                        }

                        "null", "nil" -> {
                            advance(); ModifierExpr.NullLit
                        }

                        "attr" -> {
                            if (peek(1) is Token.LParen) {
                                parseAttrRef()
                            } else {
                                advance(); ModifierExpr.Identifier("attr")
                            }
                        }

                        else -> {
                            advance()
                            if (peek() is Token.LParen) {
                                val args = parseArgList()
                                ModifierExpr.FunctionCall(target = null, name = tok.text, arguments = args)
                            } else {
                                ModifierExpr.Identifier(tok.text)
                            }
                        }
                    }
                }

                else -> {
                    throw ModifierSyntaxError.UnexpectedToken(
                        "Unexpected token at position ${tok.position}.",
                    )
                }
            }
        }

        private fun parseAttrRef(): ModifierExpr.AttrRef = withDepth {
            advance() // 'attr'
            advance() // '('
            skipNewlines()
            val attrNameTok = peek()
            val attrName = when (attrNameTok) {
                is Token.Ident -> {
                    advance(); attrNameTok.text
                }

                is Token.Str -> {
                    advance(); attrNameTok.value
                }

                else -> throw ModifierSyntaxError.UnexpectedToken(
                    "Expected attribute name in attr(...) at position ${attrNameTok.position}.",
                )
            }

            skipNewlines()
            var typeHint: String? = null
            val maybeType = peek()
            if (maybeType is Token.Ident && maybeType.text == "type" && peek(1) is Token.LParen) {
                advance() // 'type'
                advance() // '('
                if (peek() is Token.LessThan) advance()
                val typeTok = peek()
                if (typeTok is Token.Ident) {
                    typeHint = typeTok.text.lowercase()
                    advance()
                }
                if (peek() is Token.GreaterThan) advance()
                if (peek() !is Token.RParen) {
                    throw ModifierSyntaxError.UnexpectedToken(
                        "Expected ')' closing type(<...>) in attr(...) at position ${peek().position}.",
                    )
                }
                advance()
            }

            skipNewlines()
            var fallback: ModifierExpr? = null
            if (peek() is Token.Comma) {
                advance()
                skipNewlines()
                fallback = parseExpr()
            }

            skipNewlines()
            if (peek() !is Token.RParen) {
                throw ModifierSyntaxError.UnexpectedToken(
                    "Expected ')' closing attr(...) at position ${peek().position}.",
                )
            }
            advance()
            ModifierExpr.AttrRef(name = attrName, typeHint = typeHint, fallback = fallback)
        }
    }
}
