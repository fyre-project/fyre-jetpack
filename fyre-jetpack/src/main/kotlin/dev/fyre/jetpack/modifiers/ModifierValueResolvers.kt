package dev.fyre.jetpack.modifiers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.fyre.bridge.FyreControlState
import dev.fyre.bridge.LocalVMLParser
import dev.fyre.jetpack.core.FyreDiagnostics
import dev.fyre.jetpack.core.FyreNode
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure value resolvers converting [ModifierExpr] AST nodes and XML attribute strings into
 * Jetpack Compose primitives ([Dp], [TextUnit], [Color], [Brush], [Shape], [Alignment],
 * [Arrangement], [FontWeight], etc.) with `attr(...)` runtime resolution.
 */
object ModifierValueResolvers {

    /** Resolves `attr(name [type(<t>)][, fallback])` and `$binding` references against [node]. */
    fun unwrapAttr(expr: ModifierExpr, node: FyreNode?): ModifierExpr? {
        if (expr is ModifierExpr.BindingRef) {
            val boundRaw = resolveBindingRawValue(expr.name, node) ?: return null
            val trimmed = boundRaw.trim()
            return when {
                trimmed.equals("true", ignoreCase = true) -> ModifierExpr.BoolLit(true)
                trimmed.equals("false", ignoreCase = true) -> ModifierExpr.BoolLit(false)
                else -> parseLengthString(trimmed)
                    ?: parseColorExprFromString(trimmed)
                    ?: LocalVMLParser.parseFiniteDouble(trimmed)?.let { ModifierExpr.NumberLit(it) }
                    ?: ModifierExpr.StringLit(boundRaw)
            }
        }
        if (expr !is ModifierExpr.AttrRef) return expr
        val raw = node?.attributeValue(expr.name)
        if (raw == null) {
            return expr.fallback?.let { unwrapAttr(it, node) }
        }
        val trimmed = raw.trim()
        return when (expr.typeHint) {
            "string" -> ModifierExpr.StringLit(raw)
            "boolean" -> ModifierExpr.BoolLit(LocalVMLParser.boolAttributeValue(trimmed))
            "integer" -> trimmed.toIntOrNull()?.let { ModifierExpr.NumberLit(it.toDouble()) }
                ?: expr.fallback?.let { unwrapAttr(it, node) }

            "number" -> LocalVMLParser.parseFiniteDouble(trimmed)?.let { ModifierExpr.NumberLit(it) }
                ?: expr.fallback?.let { unwrapAttr(it, node) }

            "length" -> parseLengthString(trimmed) ?: expr.fallback?.let { unwrapAttr(it, node) }
            "angle" -> parseAngleString(trimmed) ?: expr.fallback?.let { unwrapAttr(it, node) }
            "color" -> parseColorExprFromString(trimmed) ?: expr.fallback?.let { unwrapAttr(it, node) }
            else -> {
                // Auto-coerce untyped attr() values cleanly.
                parseLengthString(trimmed)
                    ?: parseColorExprFromString(trimmed)
                    ?: ModifierExpr.StringLit(raw)
            }
        }
    }

    /** Extracts a `$binding` variable name from a [ModifierExpr.BindingRef], or `null`. */
    fun extractBindingName(expr: ModifierExpr?): String? = (expr as? ModifierExpr.BindingRef)?.name

    /** Extracts a `:slotName` template slot child from [node], emitting `FYRE-TAG-003` if missing. */
    fun resolveSlotNode(expr: ModifierExpr?, node: FyreNode?): FyreNode? {
        val slotRef = expr as? ModifierExpr.SlotRef ?: return null
        if (node == null) return null
        val found = node.templateChild(slotRef.name)
        if (found == null) {
            FyreDiagnostics.missingTemplateSlot(
                slotName = slotRef.name,
                tagName = node.tagName.ifEmpty { null },
                nodeID = node.id,
            )
        }
        return found
    }

    private fun resolveBindingRawValue(bindingName: String, node: FyreNode?): String? {
        if (node == null) return null
        node.attributeValue(bindingName)?.let { return it }
        return when (val cs = node.controlState) {
            is FyreControlState.Text -> cs.value
            is FyreControlState.Checked -> cs.isChecked.toString()
            is FyreControlState.Numeric -> cs.value.toString()
            is FyreControlState.Date -> cs.iso8601
            is FyreControlState.Color -> cs.cssValue
            is FyreControlState.Selection -> cs.values.firstOrNull()
            else -> null
        }
    }

    fun resolveDouble(expr: ModifierExpr, node: FyreNode? = null): Double? {
        val unwrapped = unwrapAttr(expr, node) ?: return null
        return when (unwrapped) {
            is ModifierExpr.NumberLit -> unwrapped.value.takeIf { it.isFinite() }
            is ModifierExpr.HexIntLit -> unwrapped.value.toDouble()
            is ModifierExpr.StringLit -> LocalVMLParser.parseFiniteDouble(unwrapped.value)
            else -> null
        }
    }

    fun resolveFloat(expr: ModifierExpr, node: FyreNode? = null): Float? =
        resolveDouble(expr, node)?.toFloat()?.takeIf { it.isFinite() }

    fun resolveInt(expr: ModifierExpr, node: FyreNode? = null): Int? =
        resolveDouble(expr, node)?.roundToInt()

    fun resolveBoolean(expr: ModifierExpr, node: FyreNode? = null): Boolean? {
        val unwrapped = unwrapAttr(expr, node) ?: return null
        return when (unwrapped) {
            is ModifierExpr.BoolLit -> unwrapped.value
            is ModifierExpr.StringLit -> LocalVMLParser.boolAttributeValue(unwrapped.value)
            is ModifierExpr.NumberLit -> unwrapped.value != 0.0
            else -> null
        }
    }

    fun resolveString(expr: ModifierExpr, node: FyreNode? = null): String? {
        val unwrapped = unwrapAttr(expr, node) ?: return null
        return when (unwrapped) {
            is ModifierExpr.StringLit -> unwrapped.value
            is ModifierExpr.Identifier -> unwrapped.name
            is ModifierExpr.NumberLit -> unwrapped.value.toString()
            is ModifierExpr.BoolLit -> unwrapped.value.toString()
            else -> null
        }
    }

    fun resolveDp(expr: ModifierExpr, node: FyreNode? = null): Dp? {
        val unwrapped = unwrapAttr(expr, node) ?: return null
        return when (unwrapped) {
            is ModifierExpr.NumberLit -> {
                if (!unwrapped.value.isFinite()) return null
                when (unwrapped.unit) {
                    null, "dp", "f", "d", "px" -> unwrapped.value.toFloat().dp
                    else -> null
                }
            }

            is ModifierExpr.StringLit -> parseDpString(unwrapped.value)
            else -> null
        }
    }

    fun parseDpString(raw: String?): Dp? {
        val trimmed = raw?.trim() ?: return null
        if (trimmed.isEmpty()) return null
        val cleaned = when {
            trimmed.endsWith(".dp", ignoreCase = true) -> trimmed.dropLast(3)
            trimmed.endsWith("dp", ignoreCase = true) -> trimmed.dropLast(2)
            trimmed.endsWith("px", ignoreCase = true) -> trimmed.dropLast(2)
            else -> trimmed
        }
        return LocalVMLParser.parseFiniteDouble(cleaned)?.toFloat()?.dp
    }

    fun resolveSp(expr: ModifierExpr, node: FyreNode? = null): TextUnit? {
        val unwrapped = unwrapAttr(expr, node) ?: return null
        return when (unwrapped) {
            is ModifierExpr.NumberLit -> {
                if (!unwrapped.value.isFinite() || unwrapped.value <= 0.0) return null
                when (unwrapped.unit) {
                    null, "sp", "f", "d", "dp" -> unwrapped.value.toFloat().sp
                    else -> null
                }
            }

            is ModifierExpr.StringLit -> parseSpString(unwrapped.value)
            else -> null
        }
    }

    fun parseSpString(raw: String?): TextUnit? {
        val trimmed = raw?.trim() ?: return null
        if (trimmed.isEmpty()) return null
        val cleaned = when {
            trimmed.endsWith(".sp", ignoreCase = true) -> trimmed.dropLast(3)
            trimmed.endsWith("sp", ignoreCase = true) -> trimmed.dropLast(2)
            trimmed.endsWith("pt", ignoreCase = true) -> trimmed.dropLast(2)
            else -> trimmed
        }
        val num = LocalVMLParser.parseFiniteDouble(cleaned)?.toFloat() ?: return null
        return if (num > 0f) num.sp else null
    }

    fun resolveDegrees(expr: ModifierExpr, node: FyreNode? = null): Float? {
        val unwrapped = unwrapAttr(expr, node) ?: return null
        return when (unwrapped) {
            is ModifierExpr.NumberLit -> {
                if (!unwrapped.value.isFinite()) return null
                when (unwrapped.unit) {
                    null, "deg", "f", "d" -> unwrapped.value.toFloat()
                    "rad" -> Math.toDegrees(unwrapped.value).toFloat()
                    else -> null
                }
            }

            is ModifierExpr.StringLit -> {
                val parsed = parseAngleString(unwrapped.value) as? ModifierExpr.NumberLit ?: return null
                if (parsed.unit == "rad") Math.toDegrees(parsed.value).toFloat() else parsed.value.toFloat()
            }

            else -> null
        }
    }

    fun resolveColor(expr: ModifierExpr, node: FyreNode? = null): Color? {
        val unwrapped = unwrapAttr(expr, node) ?: return null
        return when (unwrapped) {
            is ModifierExpr.HexColorLit -> parseHexColor(unwrapped.raw)
            is ModifierExpr.HexIntLit -> Color(unwrapped.value)
            is ModifierExpr.Identifier -> namedColor(unwrapped.name)
            is ModifierExpr.StringLit -> parseColorString(unwrapped.value)
            is ModifierExpr.MemberAccess -> {
                val target = unwrapped.target
                if (target == null || (target is ModifierExpr.Identifier && target.name == "Color")) {
                    namedColor(unwrapped.member)
                } else {
                    null
                }
            }

            is ModifierExpr.FunctionCall -> resolveColorFunction(unwrapped, node)
            else -> null
        }
    }

    fun parseColorString(raw: String?): Color? {
        val trimmed = raw?.trim() ?: return null
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("#")) return parseHexColor(trimmed)
        namedColor(trimmed)?.let { return it }
        // Support Compose/CSS functional colors in attribute strings too (e.g., `rgba(0,0,0,0.5)` or `Color.Blue`)
        val wrapped = ModifierSyntaxParser.parse("color($trimmed)")
        val argExpr = wrapped.calls.firstOrNull()?.arguments?.firstOrNull()?.value ?: return null
        return resolveColor(argExpr, null)
    }

    private fun resolveColorFunction(call: ModifierExpr.FunctionCall, node: FyreNode?): Color? {
        // Chained `.copy(alpha = 0.2f)` or `.opacity(0.2f)` on a color
        if (call.target != null) {
            val base = resolveColor(call.target, node) ?: return null
            return when (call.name) {
                "copy" -> {
                    val alpha = findArg(call.arguments, "alpha", 0)?.let { resolveFloat(it, node) } ?: base.alpha
                    val red = findArg(call.arguments, "red", 1)?.let { resolveFloat(it, node) } ?: base.red
                    val green = findArg(call.arguments, "green", 2)?.let { resolveFloat(it, node) } ?: base.green
                    val blue = findArg(call.arguments, "blue", 3)?.let { resolveFloat(it, node) } ?: base.blue
                    Color(
                        red = red.coerceIn(0f, 1f),
                        green = green.coerceIn(0f, 1f),
                        blue = blue.coerceIn(0f, 1f),
                        alpha = alpha.coerceIn(0f, 1f),
                    )
                }

                "opacity" -> {
                    val alpha = call.arguments.firstOrNull()?.let { resolveFloat(it.value, node) } ?: return null
                    base.copy(alpha = alpha.coerceIn(0f, 1f))
                }

                else -> null
            }
        }

        return when (call.name.lowercase()) {
            "color" -> {
                when (call.arguments.size) {
                    1 -> {
                        val arg = unwrapAttr(call.arguments[0].value, node) ?: return null
                        when (arg) {
                            is ModifierExpr.HexIntLit -> Color(arg.value)
                            is ModifierExpr.HexColorLit -> parseHexColor(arg.raw)
                            is ModifierExpr.StringLit -> parseColorString(arg.value)
                            is ModifierExpr.NumberLit -> Color(arg.value.toLong())
                            else -> null
                        }
                    }

                    3, 4 -> {
                        val r = findArg(call.arguments, "red", 0)?.let { resolveFloat(it, node) } ?: return null
                        val g = findArg(call.arguments, "green", 1)?.let { resolveFloat(it, node) } ?: return null
                        val b = findArg(call.arguments, "blue", 2)?.let { resolveFloat(it, node) } ?: return null
                        val a = findArg(call.arguments, "alpha", 3)?.let { resolveFloat(it, node) }
                        val is255 = r > 1f || g > 1f || b > 1f
                        if (is255) {
                            val af = a?.let { if (it > 1f) it / 255f else it } ?: 1f
                            Color(
                                red = (r / 255f).coerceIn(0f, 1f),
                                green = (g / 255f).coerceIn(0f, 1f),
                                blue = (b / 255f).coerceIn(0f, 1f),
                                alpha = af.coerceIn(0f, 1f),
                            )
                        } else {
                            Color(
                                red = r.coerceIn(0f, 1f),
                                green = g.coerceIn(0f, 1f),
                                blue = b.coerceIn(0f, 1f),
                                alpha = (a ?: 1f).coerceIn(0f, 1f),
                            )
                        }
                    }

                    else -> null
                }
            }

            "rgb", "rgba" -> {
                val r = call.arguments.getOrNull(0)?.let { resolveFloat(it.value, node) } ?: return null
                val g = call.arguments.getOrNull(1)?.let { resolveFloat(it.value, node) } ?: return null
                val b = call.arguments.getOrNull(2)?.let { resolveFloat(it.value, node) } ?: return null
                val a = call.arguments.getOrNull(3)?.let { resolveFloat(it.value, node) } ?: 1f
                Color(
                    red = (r / 255f).coerceIn(0f, 1f),
                    green = (g / 255f).coerceIn(0f, 1f),
                    blue = (b / 255f).coerceIn(0f, 1f),
                    alpha = a.coerceIn(0f, 1f),
                )
            }

            "hsl", "hsla" -> {
                val h = call.arguments.getOrNull(0)?.let { resolveFloat(it.value, node) } ?: return null
                val sRaw = call.arguments.getOrNull(1)?.let { resolveFloat(it.value, node) } ?: return null
                val lRaw = call.arguments.getOrNull(2)?.let { resolveFloat(it.value, node) } ?: return null
                val a = call.arguments.getOrNull(3)?.let { resolveFloat(it.value, node) } ?: 1f
                val s = (if (sRaw > 1f) sRaw / 100f else sRaw).coerceIn(0f, 1f)
                val l = (if (lRaw > 1f) lRaw / 100f else lRaw).coerceIn(0f, 1f)
                hslToColor(h, s, l, a.coerceIn(0f, 1f))
            }

            else -> null
        }
    }

    fun resolveBrush(expr: ModifierExpr, node: FyreNode? = null): Brush? {
        val unwrapped = unwrapAttr(expr, node) ?: return null
        if (unwrapped !is ModifierExpr.FunctionCall) return null
        val isBrushTarget = unwrapped.target == null ||
            (unwrapped.target is ModifierExpr.Identifier && unwrapped.target.name == "Brush")
        if (!isBrushTarget) return null

        val colorsArg = findArg(unwrapped.arguments, "colors", 0) ?: return null
        val colors = resolveColorList(colorsArg, node)
        if (colors.size < 2) return null

        return when (unwrapped.name) {
            "linearGradient" -> Brush.linearGradient(colors = colors)
            "verticalGradient" -> Brush.verticalGradient(colors = colors)
            "horizontalGradient" -> Brush.horizontalGradient(colors = colors)
            "radialGradient" -> Brush.radialGradient(colors = colors)
            "sweepGradient" -> Brush.sweepGradient(colors = colors)
            else -> null
        }
    }

    private fun resolveColorList(expr: ModifierExpr, node: FyreNode?): List<Color> {
        val elements = when (expr) {
            is ModifierExpr.ListLit -> expr.elements
            is ModifierExpr.FunctionCall -> {
                if (expr.target == null && (expr.name == "listOf" || expr.name == "arrayListOf")) {
                    expr.arguments.map { it.value }
                } else {
                    emptyList()
                }
            }

            else -> emptyList()
        }
        return elements.mapNotNull { resolveColor(it, node) }
    }

    fun resolveShape(expr: ModifierExpr, node: FyreNode? = null): Shape? {
        val unwrapped = unwrapAttr(expr, node) ?: return null
        return when (unwrapped) {
            is ModifierExpr.Identifier -> when (unwrapped.name) {
                "CircleShape", "Circle", "Capsule" -> CircleShape
                "RectangleShape", "Rectangle" -> RectangleShape
                else -> null
            }

            is ModifierExpr.MemberAccess -> when (unwrapped.member.lowercase()) {
                "circle", "circleshape", "capsule" -> CircleShape
                "rectangle", "rectangleshape", "rect" -> RectangleShape
                else -> null
            }

            is ModifierExpr.FunctionCall -> {
                when (unwrapped.name) {
                    "RoundedCornerShape" -> buildCornerShape(unwrapped.arguments, node, cut = false)
                    "CutCornerShape" -> buildCornerShape(unwrapped.arguments, node, cut = true)
                    "rect" -> {
                        val r = findArg(unwrapped.arguments, "cornerRadius", 0)?.let { resolveDp(it, node) }
                            ?: 0.dp
                        RoundedCornerShape(r)
                    }

                    else -> null
                }
            }

            is ModifierExpr.StringLit -> parseShapeString(unwrapped.value)
            else -> null
        }
    }

    fun parseShapeString(raw: String?): Shape? {
        val trimmed = raw?.trim() ?: return null
        if (trimmed.isEmpty()) return null
        when (trimmed.lowercase()) {
            "circle", "circleshape", "capsule" -> return CircleShape
            "rectangle", "rectangleshape", "rect" -> return RectangleShape
        }
        val parsed = ModifierSyntaxParser.parse("clip($trimmed)")
        val argExpr = parsed.calls.firstOrNull()?.arguments?.firstOrNull()?.value ?: return null
        return resolveShape(argExpr, null)
    }

    private fun buildCornerShape(args: List<ModifierArgument>, node: FyreNode?, cut: Boolean): Shape? {
        if (args.isEmpty()) return null
        if (args.size == 1 && (args[0].label == null || args[0].label == "size" || args[0].label == "percent")) {
            val expr = unwrapAttr(args[0].value, node) ?: return null
            if (expr is ModifierExpr.NumberLit && expr.unit == "%") {
                val pct = expr.value.roundToInt().coerceIn(0, 100)
                return if (cut) CutCornerShape(pct) else RoundedCornerShape(pct)
            }
            if (args[0].label == "percent") {
                val pct = resolveInt(expr, node)?.coerceIn(0, 100) ?: return null
                return if (cut) CutCornerShape(pct) else RoundedCornerShape(pct)
            }
            val dp = resolveDp(expr, node) ?: return null
            return if (cut) CutCornerShape(dp) else RoundedCornerShape(dp)
        }
        val ts = findArg(args, "topStart", 0)?.let { resolveDp(it, node) } ?: 0.dp
        val te = findArg(args, "topEnd", 1)?.let { resolveDp(it, node) } ?: 0.dp
        val be = findArg(args, "bottomEnd", 2)?.let { resolveDp(it, node) } ?: 0.dp
        val bs = findArg(args, "bottomStart", 3)?.let { resolveDp(it, node) } ?: 0.dp
        return if (cut) {
            CutCornerShape(topStart = ts, topEnd = te, bottomEnd = be, bottomStart = bs)
        } else {
            RoundedCornerShape(topStart = ts, topEnd = te, bottomEnd = be, bottomStart = bs)
        }
    }

    fun resolveFontWeight(expr: ModifierExpr, node: FyreNode? = null): FontWeight? {
        val unwrapped = unwrapAttr(expr, node) ?: return null
        return when (unwrapped) {
            is ModifierExpr.MemberAccess -> parseFontWeightName(unwrapped.member)
            is ModifierExpr.Identifier -> parseFontWeightName(unwrapped.name)
            is ModifierExpr.StringLit -> parseFontWeightName(unwrapped.value)
            is ModifierExpr.NumberLit -> FontWeight(unwrapped.value.roundToInt().coerceIn(1, 1000))
            else -> null
        }
    }

    fun parseFontWeightName(raw: String?): FontWeight? {
        val cleaned = raw?.trim()?.removePrefix("FontWeight.")?.lowercase() ?: return null
        return when (cleaned) {
            "thin", "w100", "100" -> FontWeight.Thin
            "extralight", "extra-light", "w200", "200" -> FontWeight.ExtraLight
            "light", "w300", "300" -> FontWeight.Light
            "normal", "regular", "w400", "400" -> FontWeight.Normal
            "medium", "w500", "500" -> FontWeight.Medium
            "semibold", "semi-bold", "w600", "600" -> FontWeight.SemiBold
            "bold", "w700", "700" -> FontWeight.Bold
            "extrabold", "extra-bold", "w800", "800" -> FontWeight.ExtraBold
            "black", "w900", "900" -> FontWeight.Black
            else -> cleaned.toIntOrNull()?.let { FontWeight(it.coerceIn(1, 1000)) }
        }
    }

    fun resolveFontStyle(expr: ModifierExpr, node: FyreNode? = null): FontStyle? {
        val unwrapped = unwrapAttr(expr, node) ?: return null
        val name = when (unwrapped) {
            is ModifierExpr.MemberAccess -> unwrapped.member
            is ModifierExpr.Identifier -> unwrapped.name
            is ModifierExpr.StringLit -> unwrapped.value
            else -> return null
        }
        return parseFontStyleName(name)
    }

    fun parseFontStyleName(raw: String?): FontStyle? =
        when (raw?.trim()?.removePrefix("FontStyle.")?.lowercase()) {
            "normal" -> FontStyle.Normal
            "italic", "oblique" -> FontStyle.Italic
            else -> null
        }

    fun resolveTextAlign(expr: ModifierExpr, node: FyreNode? = null): TextAlign? {
        val unwrapped = unwrapAttr(expr, node) ?: return null
        val name = when (unwrapped) {
            is ModifierExpr.MemberAccess -> unwrapped.member
            is ModifierExpr.Identifier -> unwrapped.name
            is ModifierExpr.StringLit -> unwrapped.value
            else -> return null
        }
        return parseTextAlignName(name)
    }

    fun parseTextAlignName(raw: String?): TextAlign? =
        when (raw?.trim()?.removePrefix("TextAlign.")?.lowercase()) {
            "start", "leading" -> TextAlign.Start
            "end", "trailing" -> TextAlign.End
            "left" -> TextAlign.Left
            "right" -> TextAlign.Right
            "center" -> TextAlign.Center
            "justify" -> TextAlign.Justify
            else -> null
        }

    fun resolveTextDecoration(expr: ModifierExpr, node: FyreNode? = null): TextDecoration? {
        val unwrapped = unwrapAttr(expr, node) ?: return null
        val name = when (unwrapped) {
            is ModifierExpr.MemberAccess -> unwrapped.member
            is ModifierExpr.Identifier -> unwrapped.name
            is ModifierExpr.StringLit -> unwrapped.value
            else -> return null
        }
        return when (name.trim().removePrefix("TextDecoration.").lowercase()) {
            "none" -> TextDecoration.None
            "underline" -> TextDecoration.Underline
            "linethrough", "line-through", "strikethrough" -> TextDecoration.LineThrough
            else -> null
        }
    }

    fun resolveTextOverflow(expr: ModifierExpr, node: FyreNode? = null): TextOverflow? {
        val unwrapped = unwrapAttr(expr, node) ?: return null
        val name = when (unwrapped) {
            is ModifierExpr.MemberAccess -> unwrapped.member
            is ModifierExpr.Identifier -> unwrapped.name
            is ModifierExpr.StringLit -> unwrapped.value
            else -> return null
        }
        return parseTextOverflowName(name)
    }

    fun parseTextOverflowName(raw: String?): TextOverflow? =
        when (raw?.trim()?.removePrefix("TextOverflow.")?.lowercase()) {
            "clip" -> TextOverflow.Clip
            "ellipsis" -> TextOverflow.Ellipsis
            "visible" -> TextOverflow.Visible
            else -> null
        }

    fun resolveAlignment(expr: ModifierExpr, node: FyreNode? = null): Alignment? {
        val unwrapped = unwrapAttr(expr, node) ?: return null
        val name = when (unwrapped) {
            is ModifierExpr.MemberAccess -> unwrapped.member
            is ModifierExpr.Identifier -> unwrapped.name
            is ModifierExpr.StringLit -> unwrapped.value
            else -> return null
        }
        return parseAlignment(name)
    }

    fun parseAlignment(raw: String?): Alignment? =
        when (raw?.trim()?.removePrefix("Alignment.")?.lowercase()) {
            "topstart", "topleading", "top_start" -> Alignment.TopStart
            "topcenter", "top", "top_center" -> Alignment.TopCenter
            "topend", "toptrailing", "top_end" -> Alignment.TopEnd
            "centerstart", "start", "leading", "center_start" -> Alignment.CenterStart
            "center" -> Alignment.Center
            "centerend", "end", "trailing", "center_end" -> Alignment.CenterEnd
            "bottomstart", "bottomleading", "bottom_start" -> Alignment.BottomStart
            "bottomcenter", "bottom", "bottom_center" -> Alignment.BottomCenter
            "bottomend", "bottomtrailing", "bottom_end" -> Alignment.BottomEnd
            else -> null
        }

    fun resolveHorizontalAlignment(expr: ModifierExpr, node: FyreNode? = null): Alignment.Horizontal? {
        val unwrapped = unwrapAttr(expr, node) ?: return null
        val name = when (unwrapped) {
            is ModifierExpr.MemberAccess -> unwrapped.member
            is ModifierExpr.Identifier -> unwrapped.name
            is ModifierExpr.StringLit -> unwrapped.value
            else -> return null
        }
        return parseHorizontalAlignment(name)
    }

    fun parseHorizontalAlignment(raw: String?): Alignment.Horizontal? =
        when (raw?.trim()?.removePrefix("Alignment.")?.lowercase()) {
            "start", "leading" -> Alignment.Start
            "centerhorizontally", "center", "center_horizontally" -> Alignment.CenterHorizontally
            "end", "trailing" -> Alignment.End
            else -> null
        }

    fun resolveVerticalAlignment(expr: ModifierExpr, node: FyreNode? = null): Alignment.Vertical? {
        val unwrapped = unwrapAttr(expr, node) ?: return null
        val name = when (unwrapped) {
            is ModifierExpr.MemberAccess -> unwrapped.member
            is ModifierExpr.Identifier -> unwrapped.name
            is ModifierExpr.StringLit -> unwrapped.value
            else -> return null
        }
        return parseVerticalAlignment(name)
    }

    fun parseVerticalAlignment(raw: String?): Alignment.Vertical? =
        when (raw?.trim()?.removePrefix("Alignment.")?.lowercase()) {
            "top" -> Alignment.Top
            "centervertically", "center", "center_vertically" -> Alignment.CenterVertically
            "bottom" -> Alignment.Bottom
            else -> null
        }

    fun parseVerticalArrangement(raw: String?, spacingAttr: String? = null): Arrangement.Vertical {
        val spacingDp = parseDpString(spacingAttr)
        if (raw.isNullOrBlank()) {
            return if (spacingDp != null) Arrangement.spacedBy(spacingDp) else Arrangement.Top
        }
        val cleaned = raw.trim().removePrefix("Arrangement.")
        if (cleaned.startsWith("spacedBy(", ignoreCase = true) && cleaned.endsWith(")")) {
            val inner = cleaned.substringAfter('(').substringBeforeLast(')').trim()
            val dpArg = inner.substringBefore(',').trim()
            val dp = parseDpString(dpArg)
            if (dp != null) return Arrangement.spacedBy(dp)
        }
        return when (cleaned.lowercase()) {
            "top" -> Arrangement.Top
            "bottom" -> Arrangement.Bottom
            "center" -> Arrangement.Center
            "spacebetween", "space_between", "space-between" -> Arrangement.SpaceBetween
            "spacearound", "space_around", "space-around" -> Arrangement.SpaceAround
            "spaceevenly", "space_evenly", "space-evenly" -> Arrangement.SpaceEvenly
            else -> spacingDp?.let { Arrangement.spacedBy(it) } ?: Arrangement.Top
        }
    }

    fun parseHorizontalArrangement(raw: String?, spacingAttr: String? = null): Arrangement.Horizontal {
        val spacingDp = parseDpString(spacingAttr)
        if (raw.isNullOrBlank()) {
            return if (spacingDp != null) Arrangement.spacedBy(spacingDp) else Arrangement.Start
        }
        val cleaned = raw.trim().removePrefix("Arrangement.")
        if (cleaned.startsWith("spacedBy(", ignoreCase = true) && cleaned.endsWith(")")) {
            val inner = cleaned.substringAfter('(').substringBeforeLast(')').trim()
            val dpArg = inner.substringBefore(',').trim()
            val dp = parseDpString(dpArg)
            if (dp != null) return Arrangement.spacedBy(dp)
        }
        return when (cleaned.lowercase()) {
            "start", "leading" -> Arrangement.Start
            "end", "trailing" -> Arrangement.End
            "center" -> Arrangement.Center
            "spacebetween", "space_between", "space-between" -> Arrangement.SpaceBetween
            "spacearound", "space_around", "space-around" -> Arrangement.SpaceAround
            "spaceevenly", "space_evenly", "space-evenly" -> Arrangement.SpaceEvenly
            else -> spacingDp?.let { Arrangement.spacedBy(it) } ?: Arrangement.Start
        }
    }

    fun findArg(args: List<ModifierArgument>, name: String, positionalIndex: Int? = null): ModifierExpr? {
        args.firstOrNull { it.label == name }?.let { return it.value }
        if (positionalIndex != null) {
            val candidate = args.getOrNull(positionalIndex)
            if (candidate != null && candidate.label == null) return candidate.value
        }
        return null
    }

    fun parseHexColor(raw: String): Color? {
        val hex = raw.trim().removePrefix("#")
        return when (hex.length) {
            3 -> {
                val r = hex[0].digitToIntOrNull(16) ?: return null
                val g = hex[1].digitToIntOrNull(16) ?: return null
                val b = hex[2].digitToIntOrNull(16) ?: return null
                Color((r * 17) / 255f, (g * 17) / 255f, (b * 17) / 255f, 1f)
            }

            4 -> {
                val r = hex[0].digitToIntOrNull(16) ?: return null
                val g = hex[1].digitToIntOrNull(16) ?: return null
                val b = hex[2].digitToIntOrNull(16) ?: return null
                val a = hex[3].digitToIntOrNull(16) ?: return null
                Color((r * 17) / 255f, (g * 17) / 255f, (b * 17) / 255f, (a * 17) / 255f)
            }

            6 -> {
                val rgb = hex.toLongOrNull(16) ?: return null
                Color(0xFF000000L or rgb)
            }

            8 -> {
                // CSS #RRGGBBAA format
                val rr = hex.substring(0, 2).toIntOrNull(16) ?: return null
                val gg = hex.substring(2, 4).toIntOrNull(16) ?: return null
                val bb = hex.substring(4, 6).toIntOrNull(16) ?: return null
                val aa = hex.substring(6, 8).toIntOrNull(16) ?: return null
                Color(rr / 255f, gg / 255f, bb / 255f, aa / 255f)
            }

            else -> null
        }
    }

    private fun namedColor(raw: String): Color? =
        when (raw.trim().removePrefix("Color.").lowercase()) {
            "black" -> Color.Black
            "darkgray", "darkgrey" -> Color.DarkGray
            "gray", "grey" -> Color.Gray
            "lightgray", "lightgrey" -> Color.LightGray
            "white" -> Color.White
            "red" -> Color.Red
            "green" -> Color.Green
            "blue" -> Color.Blue
            "yellow" -> Color.Yellow
            "cyan" -> Color.Cyan
            "magenta" -> Color.Magenta
            "transparent", "clear" -> Color.Transparent
            "orange" -> Color(0xFFFF9800)
            "purple" -> Color(0xFF9C27B0)
            "indigo" -> Color(0xFF3F51B5)
            "teal" -> Color(0xFF009688)
            "pink" -> Color(0xFFE91E63)
            "amber" -> Color(0xFFFFC107)
            "lime" -> Color(0xFFCDDC39)
            "brown" -> Color(0xFF795548)
            "mint" -> Color(0xFF00BFA5)
            else -> null
        }

    private fun hslToColor(hDeg: Float, s: Float, l: Float, a: Float): Color {
        val h = ((hDeg % 360f) + 360f) % 360f
        val c = (1f - abs(2f * l - 1f)) * s
        val x = c * (1f - abs((h / 60f) % 2f - 1f))
        val m = l - c / 2f
        val (r1, g1, b1) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        return Color(
            red = (r1 + m).coerceIn(0f, 1f),
            green = (g1 + m).coerceIn(0f, 1f),
            blue = (b1 + m).coerceIn(0f, 1f),
            alpha = a.coerceIn(0f, 1f),
        )
    }

    private fun parseLengthString(trimmed: String): ModifierExpr? {
        val dp = parseDpString(trimmed)
        if (dp != null) return ModifierExpr.NumberLit(dp.value.toDouble(), "dp")
        val sp = parseSpString(trimmed)
        if (sp != null) return ModifierExpr.NumberLit(sp.value.toDouble(), "sp")
        return null
    }

    private fun parseAngleString(trimmed: String): ModifierExpr? {
        return when {
            trimmed.endsWith("deg", ignoreCase = true) -> {
                LocalVMLParser.parseFiniteDouble(trimmed.dropLast(3))?.let { ModifierExpr.NumberLit(it, "deg") }
            }

            trimmed.endsWith("rad", ignoreCase = true) -> {
                LocalVMLParser.parseFiniteDouble(trimmed.dropLast(3))?.let { ModifierExpr.NumberLit(it, "rad") }
            }

            else -> LocalVMLParser.parseFiniteDouble(trimmed)?.let { ModifierExpr.NumberLit(it, "deg") }
        }
    }

    private fun parseColorExprFromString(trimmed: String): ModifierExpr? {
        if (trimmed.startsWith("#") && parseHexColor(trimmed) != null) {
            return ModifierExpr.HexColorLit(trimmed)
        }
        return if (parseColorString(trimmed) != null) ModifierExpr.StringLit(trimmed) else null
    }
}
