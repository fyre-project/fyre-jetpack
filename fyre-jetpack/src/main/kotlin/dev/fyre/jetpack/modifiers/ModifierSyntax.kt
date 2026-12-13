package dev.fyre.jetpack.modifiers

/** Parsed Jetpack Compose modifier invocation (e.g., `padding(horizontal = 16.dp, vertical = 8.dp)`). */
data class ModifierCall(
    val name: String,
    val arguments: List<ModifierArgument> = emptyList(),
)

/** Positional or named argument passed to a modifier or helper function. */
data class ModifierArgument(
    val label: String?,
    val value: ModifierExpr,
)

/** Expression AST nodes permitted inside Jetpack Compose VML `style="..."` and VSS statements. */
sealed class ModifierExpr {
    data class NumberLit(val value: Double, val unit: String? = null) : ModifierExpr()
    data class HexIntLit(val value: Long) : ModifierExpr()
    data class StringLit(val value: String) : ModifierExpr()
    data class BoolLit(val value: Boolean) : ModifierExpr()
    data object NullLit : ModifierExpr()
    data class HexColorLit(val raw: String) : ModifierExpr()
    data class BindingRef(val name: String) : ModifierExpr()
    data class SlotRef(val name: String) : ModifierExpr()
    data class AttrRef(
        val name: String,
        val typeHint: String? = null,
        val fallback: ModifierExpr? = null,
    ) : ModifierExpr()

    data class Identifier(val name: String) : ModifierExpr()
    data class MemberAccess(val target: ModifierExpr?, val member: String) : ModifierExpr()
    data class FunctionCall(
        val target: ModifierExpr?,
        val name: String,
        val arguments: List<ModifierArgument> = emptyList(),
    ) : ModifierExpr()

    data class ListLit(val elements: List<ModifierExpr>) : ModifierExpr()
    data class RangeLit(
        val start: ModifierExpr,
        val end: ModifierExpr,
        val exclusiveEnd: Boolean,
    ) : ModifierExpr()
}

/** Structured syntax or budget error raised while parsing modifier expressions (`FYRE-MOD-004`). */
sealed class ModifierSyntaxError(message: String) : Exception(message) {
    class BudgetExceeded(detail: String) : ModifierSyntaxError(detail)
    class MaxDepthExceeded(detail: String) : ModifierSyntaxError(detail)
    class DisallowedConstruct(detail: String) : ModifierSyntaxError(detail)
    class UnterminatedString(detail: String) : ModifierSyntaxError(detail)
    class UnexpectedToken(detail: String) : ModifierSyntaxError(detail)
}

/** Result of parsing a modifier chain or statement, separating parsed calls from any syntax error. */
data class ModifierChainParseResult(
    val calls: List<ModifierCall>,
    val error: ModifierSyntaxError? = null,
)
