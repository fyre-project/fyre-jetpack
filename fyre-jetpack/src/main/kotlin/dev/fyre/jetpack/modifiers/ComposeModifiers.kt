package dev.fyre.jetpack.modifiers

import android.os.Build
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.fyre.jetpack.core.FyreDiagnostics
import dev.fyre.jetpack.core.FyreNode
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.findArg
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.resolveAlignment
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.resolveBoolean
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.resolveBrush
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.resolveColor
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.resolveDegrees
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.resolveDp
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.resolveFloat
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.resolveFontStyle
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.resolveFontWeight
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.resolveHorizontalAlignment
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.resolveInt
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.resolveShape
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.resolveSp
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.resolveString
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.resolveTextAlign
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.resolveTextDecoration
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.resolveTextOverflow
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.resolveVerticalAlignment

/** Target element context for VSS 1.0 §11 modifier partitioning. */
enum class FyreModifierTarget {
    VIEW,
    TEXT,
    IMAGE,
    SHAPE,
}

/** Image-specific overrides resolved from VSS / inline `Image` modifiers (VSS §11). */
@Immutable
data class FyreImageStyleOverrides(
    val contentScale: ContentScale? = null,
    val resizable: Boolean = false,
    val renderingMode: String? = null,
) {
    companion object {
        val EMPTY = FyreImageStyleOverrides()
    }
}

/** Shape-specific overrides resolved from VSS / inline `Shape` modifiers (VSS §11). */
@Immutable
data class FyreShapeStyleOverrides(
    val fillColor: Color? = null,
    val strokeColor: Color? = null,
    val strokeWidth: Dp? = null,
) {
    companion object {
        val EMPTY = FyreShapeStyleOverrides()
    }
}

/** Declarative event-dispatching modifier metadata wired by `NodeView`. */
@Immutable
data class FyreEventModifierConfig(
    val tapGestureCount: Int? = null,
    val tapGestureEventName: String = "tap",
    val hasLongPressGesture: Boolean = false,
    val longPressEventName: String = "longPress",
    val appearEventName: String? = null,
    val disappearEventName: String? = null,
    val submitEventName: String? = null,
    val refreshableEventName: String? = null,
    val taskEventName: String? = null,
    val taskId: String? = null,
    val transitionKind: String? = null,
    val transitionDurationMillis: Int = 250,
    val visibilityValue: Boolean? = null,
) {
    val hasAny: Boolean
        get() = tapGestureCount != null ||
            hasLongPressGesture ||
            appearEventName != null ||
            disappearEventName != null ||
            submitEventName != null ||
            refreshableEventName != null ||
            taskEventName != null ||
            transitionKind != null

    companion object {
        val EMPTY = FyreEventModifierConfig()
    }
}

/** Typography overrides resolved from VSS / inline style statements (`fontSize`, `fontWeight`, `color`, etc.). */
@Immutable
data class FyreTextStyleOverrides(
    val fontSize: TextUnit? = null,
    val fontWeight: FontWeight? = null,
    val fontStyle: FontStyle? = null,
    val fontFamilyName: String? = null,
    val color: Color? = null,
    val lineHeight: TextUnit? = null,
    val letterSpacing: TextUnit? = null,
    val textAlign: TextAlign? = null,
    val textDecoration: TextDecoration? = null,
    val maxLines: Int? = null,
    val overflow: TextOverflow? = null,
    val softWrap: Boolean? = null,
) {
    val hasAny: Boolean
        get() = fontSize != null ||
            fontWeight != null ||
            fontStyle != null ||
            fontFamilyName != null ||
            color != null ||
            lineHeight != null ||
            letterSpacing != null ||
            textAlign != null ||
            textDecoration != null ||
            maxLines != null ||
            overflow != null ||
            softWrap != null

    companion object {
        val EMPTY = FyreTextStyleOverrides()
    }
}

/**
 * Combined resolved style output produced by evaluating Jetpack Compose `Modifier` calls AND
 * declarative element-property style statements (VSS 1.0 §15.3 / §11) on a node.
 */
@Stable
data class FyreResolvedStyle(
    val modifier: Modifier = Modifier,
    val textStyle: FyreTextStyleOverrides = FyreTextStyleOverrides.EMPTY,
    val imageStyle: FyreImageStyleOverrides = FyreImageStyleOverrides.EMPTY,
    val shapeStyle: FyreShapeStyleOverrides = FyreShapeStyleOverrides.EMPTY,
    val eventConfig: FyreEventModifierConfig = FyreEventModifierConfig.EMPTY,
    val containerColor: Color? = null,
    val contentColor: Color? = null,
    val tonalElevation: Dp? = null,
    val shadowElevation: Dp? = null,
    val shape: Shape? = null,
    val zIndexValue: Float? = null,
    val hasVerticalScroll: Boolean = false,
    val hasHorizontalScroll: Boolean = false,
    val clickableEnabled: Boolean? = null,
    val isFocusable: Boolean = false,
    val appliedCount: Int = 0,
) {
    companion object {
        val EMPTY = FyreResolvedStyle()
    }
}

/** Parent layout scopes and runtime callbacks available while applying modifiers to a [FyreNode]. */
data class FyreModifierApplyContext(
    val node: FyreNode? = null,
    val rowScope: RowScope? = null,
    val columnScope: ColumnScope? = null,
    val boxScope: BoxScope? = null,
    val onActivate: (() -> Unit)? = null,
)

/** Mutable accumulator used by [FyreModifierHandler] implementations to build [FyreResolvedStyle]. */
class FyreStyleBuilder(initialModifier: Modifier = Modifier) {
    var modifier: Modifier = initialModifier
    var textStyle: FyreTextStyleOverrides = FyreTextStyleOverrides.EMPTY
    var imageStyle: FyreImageStyleOverrides = FyreImageStyleOverrides.EMPTY
    var shapeStyle: FyreShapeStyleOverrides = FyreShapeStyleOverrides.EMPTY
    var eventConfig: FyreEventModifierConfig = FyreEventModifierConfig.EMPTY
    var containerColor: Color? = null
    var contentColor: Color? = null
    var tonalElevation: Dp? = null
    var shadowElevation: Dp? = null
    var shape: Shape? = null
    var zIndexValue: Float? = null
    var hasVerticalScroll: Boolean = false
    var hasHorizontalScroll: Boolean = false
    var clickableEnabled: Boolean? = null
    var isFocusable: Boolean = false
    var appliedCount: Int = 0

    fun build(): FyreResolvedStyle = FyreResolvedStyle(
        modifier = modifier,
        textStyle = textStyle,
        imageStyle = imageStyle,
        shapeStyle = shapeStyle,
        eventConfig = eventConfig,
        containerColor = containerColor,
        contentColor = contentColor,
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
        shape = shape,
        zIndexValue = zIndexValue,
        hasVerticalScroll = hasVerticalScroll,
        hasHorizontalScroll = hasHorizontalScroll,
        clickableEnabled = clickableEnabled,
        isFocusable = isFocusable,
        appliedCount = appliedCount,
    )
}

/** Contract for a registered Jetpack Compose modifier handler in [dev.fyre.jetpack.registry.FyreElementRegistry]. */
interface FyreModifierHandler {
    /** Context target for VSS 1.0 §11 cross-statement partitioning (`VIEW` by default). */
    val target: FyreModifierTarget get() = FyreModifierTarget.VIEW

    /**
     * Applies [call] to [builder]. Returns `true` if applied cleanly, or `false` if arguments were
     * invalid (in which case callers skip only this modifier).
     */
    fun apply(call: ModifierCall, builder: FyreStyleBuilder, context: FyreModifierApplyContext): Boolean

    /** Validates whether [call]'s signature is supported (used for VSS `@supports (...)` probes). */
    fun validateSignature(call: ModifierCall): Boolean = true
}

/**
 * Standard catalog of 80+ real Jetpack Compose & Material 3 modifiers plus VSS 1.0 §11 / §15.3
 * declarative typography, image, shape, container, transition, and event-dispatching helpers.
 */
object ComposeModifiers {

    private fun handler(
        target: FyreModifierTarget = FyreModifierTarget.VIEW,
        validator: (ModifierCall) -> Boolean = { true },
        block: (ModifierCall, FyreStyleBuilder, FyreModifierApplyContext) -> Boolean,
    ): FyreModifierHandler = object : FyreModifierHandler {
        override val target: FyreModifierTarget = target

        override fun apply(call: ModifierCall, builder: FyreStyleBuilder, context: FyreModifierApplyContext): Boolean =
            block(call, builder, context)

        override fun validateSignature(call: ModifierCall): Boolean = validator(call)
    }

    private fun reportInvalidArgs(call: ModifierCall, detail: String, ctx: FyreModifierApplyContext): Boolean {
        FyreDiagnostics.invalidModifierArgs(
            modifierName = call.name,
            detail = detail,
            tagName = ctx.node?.tagName?.ifEmpty { null },
            nodeID = ctx.node?.id,
        )
        return false
    }

    fun builtInModifiers(): Map<String, FyreModifierHandler> = linkedMapOf(
        // ============================================================
        // SIZING (20)
        // ============================================================
        "fillMaxWidth" to handler { call, b, ctx ->
            val fraction = findArg(call.arguments, "fraction", 0)?.let { resolveFloat(it, ctx.node) } ?: 1f
            if (!fraction.isFinite() || fraction < 0f || fraction > 1f) {
                return@handler reportInvalidArgs(call, "fraction must be in 0..1", ctx)
            }
            b.modifier = b.modifier.fillMaxWidth(fraction)
            true
        },
        "fillMaxHeight" to handler { call, b, ctx ->
            val fraction = findArg(call.arguments, "fraction", 0)?.let { resolveFloat(it, ctx.node) } ?: 1f
            if (!fraction.isFinite() || fraction < 0f || fraction > 1f) {
                return@handler reportInvalidArgs(call, "fraction must be in 0..1", ctx)
            }
            b.modifier = b.modifier.fillMaxHeight(fraction)
            true
        },
        "fillMaxSize" to handler { call, b, ctx ->
            val fraction = findArg(call.arguments, "fraction", 0)?.let { resolveFloat(it, ctx.node) } ?: 1f
            if (!fraction.isFinite() || fraction < 0f || fraction > 1f) {
                return@handler reportInvalidArgs(call, "fraction must be in 0..1", ctx)
            }
            b.modifier = b.modifier.fillMaxSize(fraction)
            true
        },
        "size" to handler { call, b, ctx ->
            if (call.arguments.isEmpty()) return@handler reportInvalidArgs(call, "expected size or width/height", ctx)
            val widthArg = findArg(call.arguments, "width")
            val heightArg = findArg(call.arguments, "height")
            if (widthArg != null || heightArg != null || call.arguments.size == 2) {
                val w = (widthArg ?: call.arguments.getOrNull(0)?.value)?.let { resolveDp(it, ctx.node) }
                val h = (heightArg ?: call.arguments.getOrNull(1)?.value)?.let { resolveDp(it, ctx.node) }
                if (w == null || h == null || w < 0.dp || h < 0.dp) {
                    return@handler reportInvalidArgs(call, "invalid width/height dp values", ctx)
                }
                b.modifier = b.modifier.size(width = w, height = h)
            } else {
                val d = findArg(call.arguments, "size", 0)?.let { resolveDp(it, ctx.node) }
                    ?: return@handler reportInvalidArgs(call, "expected dp size", ctx)
                if (d < 0.dp) return@handler reportInvalidArgs(call, "size must be >= 0.dp", ctx)
                b.modifier = b.modifier.size(d)
            }
            true
        },
        "width" to handler { call, b, ctx ->
            val w = findArg(call.arguments, "width", 0)?.let { resolveDp(it, ctx.node) }
                ?: return@handler reportInvalidArgs(call, "expected dp width", ctx)
            if (w < 0.dp) return@handler reportInvalidArgs(call, "width must be >= 0.dp", ctx)
            b.modifier = b.modifier.width(w)
            true
        },
        "height" to handler { call, b, ctx ->
            val h = findArg(call.arguments, "height", 0)?.let { resolveDp(it, ctx.node) }
                ?: return@handler reportInvalidArgs(call, "expected dp height", ctx)
            if (h < 0.dp) return@handler reportInvalidArgs(call, "height must be >= 0.dp", ctx)
            b.modifier = b.modifier.height(h)
            true
        },
        "requiredSize" to handler { call, b, ctx ->
            if (call.arguments.size == 2 || findArg(call.arguments, "width") != null) {
                val w = findArg(call.arguments, "width", 0)?.let { resolveDp(it, ctx.node) }
                val h = findArg(call.arguments, "height", 1)?.let { resolveDp(it, ctx.node) }
                if (w == null || h == null || w < 0.dp || h < 0.dp) {
                    return@handler reportInvalidArgs(call, "invalid width/height dp values", ctx)
                }
                b.modifier = b.modifier.requiredSize(w, h)
            } else {
                val d = findArg(call.arguments, "size", 0)?.let { resolveDp(it, ctx.node) }
                    ?: return@handler reportInvalidArgs(call, "expected dp size", ctx)
                if (d < 0.dp) return@handler reportInvalidArgs(call, "requiredSize must be >= 0.dp", ctx)
                b.modifier = b.modifier.requiredSize(d)
            }
            true
        },
        "requiredWidth" to handler { call, b, ctx ->
            val w = findArg(call.arguments, "width", 0)?.let { resolveDp(it, ctx.node) }
                ?: return@handler reportInvalidArgs(call, "expected dp width", ctx)
            if (w < 0.dp) return@handler reportInvalidArgs(call, "requiredWidth must be >= 0.dp", ctx)
            b.modifier = b.modifier.requiredWidth(w)
            true
        },
        "requiredHeight" to handler { call, b, ctx ->
            val h = findArg(call.arguments, "height", 0)?.let { resolveDp(it, ctx.node) }
                ?: return@handler reportInvalidArgs(call, "expected dp height", ctx)
            if (h < 0.dp) return@handler reportInvalidArgs(call, "requiredHeight must be >= 0.dp", ctx)
            b.modifier = b.modifier.requiredHeight(h)
            true
        },
        "sizeIn" to handler { call, b, ctx ->
            val minW = findArg(call.arguments, "minWidth")?.let { resolveDp(it, ctx.node) } ?: Dp.Unspecified
            val minH = findArg(call.arguments, "minHeight")?.let { resolveDp(it, ctx.node) } ?: Dp.Unspecified
            val maxW = findArg(call.arguments, "maxWidth")?.let { resolveDp(it, ctx.node) } ?: Dp.Unspecified
            val maxH = findArg(call.arguments, "maxHeight")?.let { resolveDp(it, ctx.node) } ?: Dp.Unspecified
            if ((minW != Dp.Unspecified && minW < 0.dp) ||
                (minH != Dp.Unspecified && minH < 0.dp) ||
                (maxW != Dp.Unspecified && maxW < 0.dp) ||
                (maxH != Dp.Unspecified && maxH < 0.dp)
            ) {
                return@handler reportInvalidArgs(call, "sizeIn bounds must be >= 0.dp", ctx)
            }
            b.modifier = b.modifier.sizeIn(minWidth = minW, minHeight = minH, maxWidth = maxW, maxHeight = maxH)
            true
        },
        "widthIn" to handler { call, b, ctx ->
            val minW = findArg(call.arguments, "min", 0)?.let { resolveDp(it, ctx.node) } ?: Dp.Unspecified
            val maxW = findArg(call.arguments, "max", 1)?.let { resolveDp(it, ctx.node) } ?: Dp.Unspecified
            if ((minW != Dp.Unspecified && minW < 0.dp) || (maxW != Dp.Unspecified && maxW < 0.dp)) {
                return@handler reportInvalidArgs(call, "widthIn bounds must be >= 0.dp", ctx)
            }
            b.modifier = b.modifier.widthIn(min = minW, max = maxW)
            true
        },
        "heightIn" to handler { call, b, ctx ->
            val minH = findArg(call.arguments, "min", 0)?.let { resolveDp(it, ctx.node) } ?: Dp.Unspecified
            val maxH = findArg(call.arguments, "max", 1)?.let { resolveDp(it, ctx.node) } ?: Dp.Unspecified
            if ((minH != Dp.Unspecified && minH < 0.dp) || (maxH != Dp.Unspecified && maxH < 0.dp)) {
                return@handler reportInvalidArgs(call, "heightIn bounds must be >= 0.dp", ctx)
            }
            b.modifier = b.modifier.heightIn(min = minH, max = maxH)
            true
        },
        "defaultMinSize" to handler { call, b, ctx ->
            val minW = findArg(call.arguments, "minWidth", 0)?.let { resolveDp(it, ctx.node) } ?: Dp.Unspecified
            val minH = findArg(call.arguments, "minHeight", 1)?.let { resolveDp(it, ctx.node) } ?: Dp.Unspecified
            if ((minW != Dp.Unspecified && minW < 0.dp) || (minH != Dp.Unspecified && minH < 0.dp)) {
                return@handler reportInvalidArgs(call, "defaultMinSize bounds must be >= 0.dp", ctx)
            }
            b.modifier = b.modifier.defaultMinSize(minWidth = minW, minHeight = minH)
            true
        },
        "wrapContentWidth" to handler { call, b, ctx ->
            val align = findArg(call.arguments, "align", 0)?.let { resolveHorizontalAlignment(it, ctx.node) }
                ?: Alignment.CenterHorizontally
            val unbounded = findArg(call.arguments, "unbounded", 1)?.let { resolveBoolean(it, ctx.node) } ?: false
            b.modifier = b.modifier.wrapContentWidth(align = align, unbounded = unbounded)
            true
        },
        "wrapContentHeight" to handler { call, b, ctx ->
            val align = findArg(call.arguments, "align", 0)?.let { resolveVerticalAlignment(it, ctx.node) }
                ?: Alignment.CenterVertically
            val unbounded = findArg(call.arguments, "unbounded", 1)?.let { resolveBoolean(it, ctx.node) } ?: false
            b.modifier = b.modifier.wrapContentHeight(align = align, unbounded = unbounded)
            true
        },
        "wrapContentSize" to handler { call, b, ctx ->
            val align = findArg(call.arguments, "align", 0)?.let { resolveAlignment(it, ctx.node) }
                ?: Alignment.Center
            val unbounded = findArg(call.arguments, "unbounded", 1)?.let { resolveBoolean(it, ctx.node) } ?: false
            b.modifier = b.modifier.wrapContentSize(align = align, unbounded = unbounded)
            true
        },
        "aspectRatio" to handler { call, b, ctx ->
            val ratio = findArg(call.arguments, "ratio", 0)?.let { resolveFloat(it, ctx.node) }
                ?: return@handler reportInvalidArgs(call, "expected positive ratio", ctx)
            if (!ratio.isFinite() || ratio <= 0f) {
                return@handler reportInvalidArgs(call, "ratio must be > 0", ctx)
            }
            val matchHeight = findArg(call.arguments, "matchHeightConstraintsFirst", 1)
                ?.let { resolveBoolean(it, ctx.node) } ?: false
            b.modifier = b.modifier.aspectRatio(ratio, matchHeightConstraintsFirst = matchHeight)
            true
        },
        "weight" to handler { call, b, ctx ->
            val w = findArg(call.arguments, "weight", 0)?.let { resolveFloat(it, ctx.node) }
                ?: return@handler reportInvalidArgs(call, "expected positive weight float", ctx)
            if (!w.isFinite() || w <= 0f) {
                return@handler reportInvalidArgs(call, "weight must be > 0", ctx)
            }
            val fill = findArg(call.arguments, "fill", 1)?.let { resolveBoolean(it, ctx.node) } ?: true
            when {
                ctx.rowScope != null -> with(ctx.rowScope) { b.modifier = b.modifier.weight(w, fill) }
                ctx.columnScope != null -> with(ctx.columnScope) { b.modifier = b.modifier.weight(w, fill) }
            }
            true
        },
        "align" to handler { call, b, ctx ->
            val arg = findArg(call.arguments, "alignment", 0)
                ?: return@handler reportInvalidArgs(call, "expected alignment", ctx)
            when {
                ctx.boxScope != null -> {
                    val a = resolveAlignment(arg, ctx.node)
                        ?: return@handler reportInvalidArgs(call, "invalid Box Alignment", ctx)
                    with(ctx.boxScope) { b.modifier = b.modifier.align(a) }
                }

                ctx.rowScope != null -> {
                    val a = resolveVerticalAlignment(arg, ctx.node)
                        ?: return@handler reportInvalidArgs(call, "invalid Row Vertical Alignment", ctx)
                    with(ctx.rowScope) { b.modifier = b.modifier.align(a) }
                }

                ctx.columnScope != null -> {
                    val a = resolveHorizontalAlignment(arg, ctx.node)
                        ?: return@handler reportInvalidArgs(call, "invalid Column Horizontal Alignment", ctx)
                    with(ctx.columnScope) { b.modifier = b.modifier.align(a) }
                }

                else -> {
                    // Outside a scope, validate alignment token cleanly without crashing.
                    if (resolveAlignment(arg, ctx.node) == null &&
                        resolveHorizontalAlignment(arg, ctx.node) == null &&
                        resolveVerticalAlignment(arg, ctx.node) == null
                    ) {
                        return@handler reportInvalidArgs(call, "invalid alignment", ctx)
                    }
                }
            }
            true
        },
        "matchParentSize" to handler { _, b, ctx ->
            ctx.boxScope?.let { scope ->
                with(scope) { b.modifier = b.modifier.matchParentSize() }
            }
            true
        },

        // ============================================================
        // SPACING & OFFSET (8)
        // ============================================================
        "padding" to handler { call, b, ctx ->
            if (call.arguments.isEmpty()) {
                b.modifier = b.modifier.padding(16.dp)
                return@handler true
            }
            val horiz = findArg(call.arguments, "horizontal")?.let { resolveDp(it, ctx.node) }
            val vert = findArg(call.arguments, "vertical")?.let { resolveDp(it, ctx.node) }
            if (horiz != null || vert != null) {
                val h = horiz ?: 0.dp
                val v = vert ?: 0.dp
                if (h < 0.dp || v < 0.dp) return@handler reportInvalidArgs(call, "padding must be >= 0.dp", ctx)
                b.modifier = b.modifier.padding(horizontal = h, vertical = v)
                return@handler true
            }
            val start = findArg(call.arguments, "start")?.let { resolveDp(it, ctx.node) }
            val top = findArg(call.arguments, "top")?.let { resolveDp(it, ctx.node) }
            val end = findArg(call.arguments, "end")?.let { resolveDp(it, ctx.node) }
            val bottom = findArg(call.arguments, "bottom")?.let { resolveDp(it, ctx.node) }
            if (start != null || top != null || end != null || bottom != null) {
                val s = start ?: 0.dp
                val t = top ?: 0.dp
                val e = end ?: 0.dp
                val bt = bottom ?: 0.dp
                if (s < 0.dp || t < 0.dp || e < 0.dp || bt < 0.dp) {
                    return@handler reportInvalidArgs(call, "padding must be >= 0.dp", ctx)
                }
                b.modifier = b.modifier.padding(start = s, top = t, end = e, bottom = bt)
                return@handler true
            }
            when (call.arguments.size) {
                1 -> {
                    val all = findArg(call.arguments, "all", 0)?.let { resolveDp(it, ctx.node) }
                        ?: return@handler reportInvalidArgs(call, "expected dp padding", ctx)
                    if (all < 0.dp) return@handler reportInvalidArgs(call, "padding must be >= 0.dp", ctx)
                    b.modifier = b.modifier.padding(all)
                }

                2 -> {
                    val h = resolveDp(call.arguments[0].value, ctx.node)
                    val v = resolveDp(call.arguments[1].value, ctx.node)
                    if (h == null || v == null || h < 0.dp || v < 0.dp) {
                        return@handler reportInvalidArgs(call, "invalid padding dp pair (must be >= 0.dp)", ctx)
                    }
                    b.modifier = b.modifier.padding(horizontal = h, vertical = v)
                }

                4 -> {
                    val s = resolveDp(call.arguments[0].value, ctx.node)
                    val t = resolveDp(call.arguments[1].value, ctx.node)
                    val e = resolveDp(call.arguments[2].value, ctx.node)
                    val bt = resolveDp(call.arguments[3].value, ctx.node)
                    if (s == null || t == null || e == null || bt == null || s < 0.dp || t < 0.dp || e < 0.dp || bt < 0.dp) {
                        return@handler reportInvalidArgs(call, "invalid 4-edge padding (must be >= 0.dp)", ctx)
                    }
                    b.modifier = b.modifier.padding(start = s, top = t, end = e, bottom = bt)
                }

                else -> return@handler reportInvalidArgs(call, "unsupported padding arity", ctx)
            }
            true
        },
        "absolutePadding" to handler { call, b, ctx ->
            val left = findArg(call.arguments, "left", 0)?.let { resolveDp(it, ctx.node) } ?: 0.dp
            val top = findArg(call.arguments, "top", 1)?.let { resolveDp(it, ctx.node) } ?: 0.dp
            val right = findArg(call.arguments, "right", 2)?.let { resolveDp(it, ctx.node) } ?: 0.dp
            val bottom = findArg(call.arguments, "bottom", 3)?.let { resolveDp(it, ctx.node) } ?: 0.dp
            if (left < 0.dp || top < 0.dp || right < 0.dp || bottom < 0.dp) {
                return@handler reportInvalidArgs(call, "absolutePadding must be >= 0.dp", ctx)
            }
            b.modifier = b.modifier.absolutePadding(left = left, top = top, right = right, bottom = bottom)
            true
        },
        "offset" to handler { call, b, ctx ->
            val x = findArg(call.arguments, "x", 0)?.let { resolveDp(it, ctx.node) } ?: 0.dp
            val y = findArg(call.arguments, "y", 1)?.let { resolveDp(it, ctx.node) } ?: 0.dp
            b.modifier = b.modifier.offset(x = x, y = y)
            true
        },
        "safeDrawingPadding" to handler { _, b, _ ->
            b.modifier = b.modifier.safeDrawingPadding(); true
        },
        "statusBarsPadding" to handler { _, b, _ ->
            b.modifier = b.modifier.statusBarsPadding(); true
        },
        "navigationBarsPadding" to handler { _, b, _ ->
            b.modifier = b.modifier.navigationBarsPadding(); true
        },
        "imePadding" to handler { _, b, _ ->
            b.modifier = b.modifier.imePadding(); true
        },
        "systemBarsPadding" to handler { _, b, _ ->
            b.modifier = b.modifier.systemBarsPadding(); true
        },

        // ============================================================
        // VISUAL & DRAWING (13)
        // ============================================================
        "background" to handler { call, b, ctx ->
            val firstArg = findArg(call.arguments, "brush")
                ?: findArg(call.arguments, "color", 0)
                ?: return@handler reportInvalidArgs(call, "expected color or Brush", ctx)
            val shapeArg = findArg(call.arguments, "shape", 1)?.let { resolveShape(it, ctx.node) }
                ?: RectangleShape
            val brush = resolveBrush(firstArg, ctx.node)
            if (brush != null) {
                val alpha = findArg(call.arguments, "alpha", 2)?.let { resolveFloat(it, ctx.node) }?.coerceIn(0f, 1f) ?: 1f
                b.modifier = b.modifier.background(brush = brush, shape = shapeArg, alpha = alpha)
                return@handler true
            }
            val color = resolveColor(firstArg, ctx.node)
                ?: return@handler reportInvalidArgs(call, "invalid background color or Brush", ctx)
            b.modifier = b.modifier.background(color = color, shape = shapeArg)
            true
        },
        "border" to handler { call, b, ctx ->
            val width = findArg(call.arguments, "width", 0)?.let { resolveDp(it, ctx.node) }
                ?: return@handler reportInvalidArgs(call, "expected border width dp", ctx)
            if (width < 0.dp) return@handler reportInvalidArgs(call, "border width must be >= 0.dp", ctx)
            val colorOrBrushArg = findArg(call.arguments, "color", 1)
                ?: findArg(call.arguments, "brush", 1)
                ?: return@handler reportInvalidArgs(call, "expected border color or brush", ctx)
            val shapeArg = findArg(call.arguments, "shape", 2)?.let { resolveShape(it, ctx.node) }
                ?: RectangleShape
            val brush = resolveBrush(colorOrBrushArg, ctx.node)
            if (brush != null) {
                b.modifier = b.modifier.border(BorderStroke(width, brush), shape = shapeArg)
            } else {
                val color = resolveColor(colorOrBrushArg, ctx.node)
                    ?: return@handler reportInvalidArgs(call, "invalid border color", ctx)
                b.modifier = b.modifier.border(width = width, color = color, shape = shapeArg)
            }
            true
        },
        "clip" to handler { call, b, ctx ->
            val shape = findArg(call.arguments, "shape", 0)?.let { resolveShape(it, ctx.node) }
                ?: return@handler reportInvalidArgs(call, "expected Compose Shape (e.g., RoundedCornerShape(12.dp))", ctx)
            b.modifier = b.modifier.clip(shape)
            b.shape = shape
            true
        },
        "clipToBounds" to handler { _, b, _ ->
            b.modifier = b.modifier.clipToBounds(); true
        },
        "shadow" to handler { call, b, ctx ->
            val elevation = findArg(call.arguments, "elevation", 0)?.let { resolveDp(it, ctx.node) }
                ?: return@handler reportInvalidArgs(call, "expected elevation dp", ctx)
            if (elevation < 0.dp) return@handler reportInvalidArgs(call, "shadow elevation must be >= 0.dp", ctx)
            val shapeArg = findArg(call.arguments, "shape", 1)?.let { resolveShape(it, ctx.node) }
                ?: RectangleShape
            val clip = findArg(call.arguments, "clip", 2)?.let { resolveBoolean(it, ctx.node) } ?: (elevation > 0.dp)
            b.modifier = b.modifier.shadow(elevation = elevation, shape = shapeArg, clip = clip)
            true
        },
        "alpha" to handler { call, b, ctx ->
            val a = findArg(call.arguments, "alpha", 0)?.let { resolveFloat(it, ctx.node) }
                ?: return@handler reportInvalidArgs(call, "expected float alpha", ctx)
            b.modifier = b.modifier.alpha(a.coerceIn(0f, 1f))
            true
        },
        "opacity" to handler { call, b, ctx ->
            val a = findArg(call.arguments, "opacity", 0)?.let { resolveFloat(it, ctx.node) }
                ?: return@handler reportInvalidArgs(call, "expected float opacity", ctx)
            b.modifier = b.modifier.alpha(a.coerceIn(0f, 1f))
            true
        },
        "zIndex" to handler { call, b, ctx ->
            val z = findArg(call.arguments, "zIndex", 0)?.let { resolveFloat(it, ctx.node) }
                ?: return@handler reportInvalidArgs(call, "expected float zIndex", ctx)
            b.modifier = b.modifier.zIndex(z)
            b.zIndexValue = z
            true
        },
        "rotate" to handler { call, b, ctx ->
            val deg = findArg(call.arguments, "degrees", 0)?.let { resolveDegrees(it, ctx.node) }
                ?: return@handler reportInvalidArgs(call, "expected rotation degrees", ctx)
            b.modifier = b.modifier.rotate(deg)
            true
        },
        "scale" to handler { call, b, ctx ->
            val sxArg = findArg(call.arguments, "scaleX")
            val syArg = findArg(call.arguments, "scaleY")
            if (sxArg != null || syArg != null || call.arguments.size == 2) {
                val sx = (sxArg ?: call.arguments.getOrNull(0)?.value)?.let { resolveFloat(it, ctx.node) } ?: 1f
                val sy = (syArg ?: call.arguments.getOrNull(1)?.value)?.let { resolveFloat(it, ctx.node) } ?: 1f
                b.modifier = b.modifier.scale(scaleX = sx, scaleY = sy)
            } else {
                val s = findArg(call.arguments, "scale", 0)?.let { resolveFloat(it, ctx.node) }
                    ?: return@handler reportInvalidArgs(call, "expected float scale", ctx)
                b.modifier = b.modifier.scale(s)
            }
            true
        },
        "graphicsLayer" to handler { call, b, ctx ->
            val alphaVal = findArg(call.arguments, "alpha")?.let { resolveFloat(it, ctx.node) }?.coerceIn(0f, 1f)
            val scaleXVal = findArg(call.arguments, "scaleX")?.let { resolveFloat(it, ctx.node) }
            val scaleYVal = findArg(call.arguments, "scaleY")?.let { resolveFloat(it, ctx.node) }
            val rotX = findArg(call.arguments, "rotationX")?.let { resolveDegrees(it, ctx.node) }
            val rotY = findArg(call.arguments, "rotationY")?.let { resolveDegrees(it, ctx.node) }
            val rotZ = findArg(call.arguments, "rotationZ")?.let { resolveDegrees(it, ctx.node) }
            val transX = findArg(call.arguments, "translationX")?.let { resolveFloat(it, ctx.node) }
            val transY = findArg(call.arguments, "translationY")?.let { resolveFloat(it, ctx.node) }
            val elev = findArg(call.arguments, "shadowElevation")?.let { resolveFloat(it, ctx.node) }
            val clipVal = findArg(call.arguments, "clip")?.let { resolveBoolean(it, ctx.node) }
            val shapeVal = findArg(call.arguments, "shape")?.let { resolveShape(it, ctx.node) }
            b.modifier = b.modifier.graphicsLayer {
                alphaVal?.let { alpha = it }
                scaleXVal?.let { scaleX = it }
                scaleYVal?.let { scaleY = it }
                rotX?.let { rotationX = it }
                rotY?.let { rotationY = it }
                rotZ?.let { rotationZ = it }
                transX?.let { translationX = it }
                transY?.let { translationY = it }
                elev?.let { shadowElevation = it }
                clipVal?.let { clip = it }
                shapeVal?.let { shape = it }
            }
            true
        },
        "blur" to handler { call, b, ctx ->
            val radius = findArg(call.arguments, "radius", 0)?.let { resolveDp(it, ctx.node) }
                ?: return@handler reportInvalidArgs(call, "expected blur radius dp", ctx)
            if (radius < 0.dp) return@handler reportInvalidArgs(call, "blur radius must be >= 0.dp", ctx)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && radius > 0.dp) {
                b.modifier = b.modifier.blur(radius)
            }
            true
        },
        "shape" to handler { call, b, ctx ->
            val s = findArg(call.arguments, "shape", 0)?.let { resolveShape(it, ctx.node) }
                ?: return@handler reportInvalidArgs(call, "expected Shape", ctx)
            b.shape = s
            true
        },

        // ============================================================
        // SCROLLING & ANIMATION (3)
        // ============================================================
        "verticalScroll" to handler { _, b, _ ->
            b.hasVerticalScroll = true; true
        },
        "horizontalScroll" to handler { _, b, _ ->
            b.hasHorizontalScroll = true; true
        },
        "animateContentSize" to handler { _, b, _ ->
            b.modifier = b.modifier.animateContentSize(); true
        },

        // ============================================================
        // INTERACTION & SEMANTICS (5)
        // ============================================================
        "clickable" to handler { call, b, ctx ->
            val enabled = findArg(call.arguments, "enabled", 0)?.let { resolveBoolean(it, ctx.node) } ?: true
            b.clickableEnabled = enabled
            val onActivate = ctx.onActivate
            if (onActivate != null) {
                b.modifier = b.modifier.clickable(enabled = enabled, onClick = onActivate)
            } else {
                b.modifier = b.modifier.clickable(enabled = enabled) {}
            }
            true
        },
        "focusable" to handler { call, b, ctx ->
            val enabled = findArg(call.arguments, "enabled", 0)?.let { resolveBoolean(it, ctx.node) } ?: true
            b.isFocusable = enabled
            b.modifier = b.modifier.focusable(enabled = enabled)
            true
        },
        "testTag" to handler { call, b, ctx ->
            val tag = findArg(call.arguments, "tag", 0)?.let { resolveString(it, ctx.node) }
                ?: return@handler reportInvalidArgs(call, "expected string testTag", ctx)
            b.modifier = b.modifier.testTag(tag)
            true
        },
        "contentDescription" to handler { call, b, ctx ->
            val desc = findArg(call.arguments, "description", 0)?.let { resolveString(it, ctx.node) }
                ?: return@handler reportInvalidArgs(call, "expected string contentDescription", ctx)
            b.modifier = b.modifier.semantics { contentDescription = desc }
            true
        },
        "semantics" to handler { call, b, ctx ->
            val merge = findArg(call.arguments, "mergeDescendants", 0)?.let { resolveBoolean(it, ctx.node) } ?: false
            val desc = findArg(call.arguments, "contentDescription")?.let { resolveString(it, ctx.node) }
            b.modifier = b.modifier.semantics(mergeDescendants = merge) {
                desc?.let { contentDescription = it }
            }
            true
        },

        // ============================================================
        // TYPOGRAPHY & TEXT STYLE OVERRIDES (VSS 1.0 §11 / §15.3) (12)
        // ============================================================
        "fontSize" to handler(target = FyreModifierTarget.TEXT) { call, b, ctx ->
            val sp = findArg(call.arguments, "size", 0)?.let { resolveSp(it, ctx.node) }
                ?: return@handler reportInvalidArgs(call, "expected sp fontSize (e.g., 24.sp)", ctx)
            b.textStyle = b.textStyle.copy(fontSize = sp)
            true
        },
        "fontWeight" to handler(target = FyreModifierTarget.TEXT) { call, b, ctx ->
            val w = findArg(call.arguments, "weight", 0)?.let { resolveFontWeight(it, ctx.node) }
                ?: return@handler reportInvalidArgs(call, "expected FontWeight (e.g., FontWeight.Bold)", ctx)
            b.textStyle = b.textStyle.copy(fontWeight = w)
            true
        },
        "fontFamily" to handler(target = FyreModifierTarget.TEXT) { call, b, ctx ->
            val fam = findArg(call.arguments, "family", 0)?.let { resolveString(it, ctx.node) }
                ?: return@handler reportInvalidArgs(call, "expected fontFamily name string", ctx)
            b.textStyle = b.textStyle.copy(fontFamilyName = fam)
            true
        },
        "fontStyle" to handler(target = FyreModifierTarget.TEXT) { call, b, ctx ->
            val st = findArg(call.arguments, "style", 0)?.let { resolveFontStyle(it, ctx.node) }
                ?: return@handler reportInvalidArgs(call, "expected FontStyle (Normal or Italic)", ctx)
            b.textStyle = b.textStyle.copy(fontStyle = st)
            true
        },
        "color" to handler(target = FyreModifierTarget.VIEW) { call, b, ctx ->
            val c = findArg(call.arguments, "color", 0)?.let { resolveColor(it, ctx.node) }
                ?: return@handler reportInvalidArgs(call, "expected Color", ctx)
            b.textStyle = b.textStyle.copy(color = c)
            true
        },
        "lineHeight" to handler(target = FyreModifierTarget.TEXT) { call, b, ctx ->
            val sp = findArg(call.arguments, "lineHeight", 0)?.let { resolveSp(it, ctx.node) }
                ?: return@handler reportInvalidArgs(call, "expected sp lineHeight", ctx)
            b.textStyle = b.textStyle.copy(lineHeight = sp)
            true
        },
        "letterSpacing" to handler(target = FyreModifierTarget.TEXT) { call, b, ctx ->
            val sp = findArg(call.arguments, "letterSpacing", 0)?.let { resolveSp(it, ctx.node) }
                ?: return@handler reportInvalidArgs(call, "expected sp letterSpacing", ctx)
            b.textStyle = b.textStyle.copy(letterSpacing = sp)
            true
        },
        "textAlign" to handler(target = FyreModifierTarget.TEXT) { call, b, ctx ->
            val align = findArg(call.arguments, "textAlign", 0)?.let { resolveTextAlign(it, ctx.node) }
                ?: return@handler reportInvalidArgs(call, "expected TextAlign", ctx)
            b.textStyle = b.textStyle.copy(textAlign = align)
            true
        },
        "textDecoration" to handler(target = FyreModifierTarget.TEXT) { call, b, ctx ->
            val dec = findArg(call.arguments, "textDecoration", 0)?.let { resolveTextDecoration(it, ctx.node) }
                ?: return@handler reportInvalidArgs(call, "expected TextDecoration", ctx)
            b.textStyle = b.textStyle.copy(textDecoration = dec)
            true
        },
        "maxLines" to handler(target = FyreModifierTarget.TEXT) { call, b, ctx ->
            val lines = findArg(call.arguments, "maxLines", 0)?.let { resolveInt(it, ctx.node) }
                ?: return@handler reportInvalidArgs(call, "expected positive integer maxLines", ctx)
            if (lines <= 0) return@handler reportInvalidArgs(call, "maxLines must be > 0", ctx)
            b.textStyle = b.textStyle.copy(maxLines = lines)
            true
        },
        "textOverflow" to handler(target = FyreModifierTarget.TEXT) { call, b, ctx ->
            val ov = findArg(call.arguments, "overflow", 0)?.let { resolveTextOverflow(it, ctx.node) }
                ?: return@handler reportInvalidArgs(call, "expected TextOverflow", ctx)
            b.textStyle = b.textStyle.copy(overflow = ov)
            true
        },
        "softWrap" to handler(target = FyreModifierTarget.TEXT) { call, b, ctx ->
            val wrap = findArg(call.arguments, "softWrap", 0)?.let { resolveBoolean(it, ctx.node) }
                ?: return@handler reportInvalidArgs(call, "expected boolean softWrap", ctx)
            b.textStyle = b.textStyle.copy(softWrap = wrap)
            true
        },

        // ============================================================
        // IMAGE-SPECIFIC MODIFIERS (VSS 1.0 §11) (3)
        // ============================================================
        "contentScale" to handler(target = FyreModifierTarget.IMAGE) { call, b, ctx ->
            val raw = findArg(call.arguments, "scale", 0)?.let { expr ->
                when (expr) {
                    is ModifierExpr.MemberAccess -> expr.member
                    else -> resolveString(expr, ctx.node)
                }
            } ?: return@handler reportInvalidArgs(call, "expected ContentScale (e.g., ContentScale.Crop)", ctx)
            val parsed = when (raw.trim().removePrefix("ContentScale.").lowercase()) {
                "crop" -> ContentScale.Crop
                "fit" -> ContentScale.Fit
                "fillbounds" -> ContentScale.FillBounds
                "fillwidth" -> ContentScale.FillWidth
                "fillheight" -> ContentScale.FillHeight
                "inside" -> ContentScale.Inside
                "none" -> ContentScale.None
                else -> return@handler reportInvalidArgs(call, "unknown ContentScale '$raw'", ctx)
            }
            b.imageStyle = b.imageStyle.copy(contentScale = parsed)
            true
        },
        "resizable" to handler(target = FyreModifierTarget.IMAGE) { _, b, _ ->
            b.imageStyle = b.imageStyle.copy(resizable = true)
            true
        },
        "renderingMode" to handler(target = FyreModifierTarget.IMAGE) { call, b, ctx ->
            val mode = findArg(call.arguments, "mode", 0)?.let { expr ->
                when (expr) {
                    is ModifierExpr.MemberAccess -> expr.member
                    else -> resolveString(expr, ctx.node)
                }
            } ?: return@handler reportInvalidArgs(call, "expected renderingMode ('template' or 'original')", ctx)
            b.imageStyle = b.imageStyle.copy(renderingMode = mode.lowercase())
            true
        },

        // ============================================================
        // SHAPE-SPECIFIC MODIFIERS (VSS 1.0 §11) (3)
        // ============================================================
        "fill" to handler(target = FyreModifierTarget.SHAPE) { call, b, ctx ->
            val c = findArg(call.arguments, "color", 0)?.let { resolveColor(it, ctx.node) }
                ?: return@handler reportInvalidArgs(call, "expected Color for Shape.fill", ctx)
            b.shapeStyle = b.shapeStyle.copy(fillColor = c)
            true
        },
        "stroke" to handler(target = FyreModifierTarget.SHAPE) { call, b, ctx ->
            val first = call.arguments.getOrNull(0)?.value
            val second = call.arguments.getOrNull(1)?.value
            val colorArg = findArg(call.arguments, "color")
                ?: first?.takeIf { resolveColor(it, ctx.node) != null }
                ?: second?.takeIf { resolveColor(it, ctx.node) != null }
            val widthArg = findArg(call.arguments, "lineWidth")
                ?: findArg(call.arguments, "width")
                ?: first?.takeIf { it != colorArg && resolveDp(it, ctx.node) != null }
                ?: second?.takeIf { it != colorArg && resolveDp(it, ctx.node) != null }
            val color = colorArg?.let { resolveColor(it, ctx.node) }
                ?: return@handler reportInvalidArgs(call, "expected Color for Shape.stroke", ctx)
            val width = widthArg?.let { resolveDp(it, ctx.node) } ?: 1.dp
            if (width < 0.dp) return@handler reportInvalidArgs(call, "stroke width must be >= 0.dp", ctx)
            b.shapeStyle = b.shapeStyle.copy(strokeColor = color, strokeWidth = width)
            true
        },
        "strokeBorder" to handler(target = FyreModifierTarget.SHAPE) { call, b, ctx ->
            val colorArg = findArg(call.arguments, "color", 0)
            val widthArg = findArg(call.arguments, "lineWidth", 1) ?: findArg(call.arguments, "width", 1)
            val color = colorArg?.let { resolveColor(it, ctx.node) }
                ?: return@handler reportInvalidArgs(call, "expected Color for Shape.strokeBorder", ctx)
            val width = widthArg?.let { resolveDp(it, ctx.node) } ?: 1.dp
            if (width < 0.dp) return@handler reportInvalidArgs(call, "strokeBorder width must be >= 0.dp", ctx)
            b.shapeStyle = b.shapeStyle.copy(strokeColor = color, strokeWidth = width)
            true
        },

        // ============================================================
        // EVENT-DISPATCHING & TRANSITION MODIFIERS (9)
        // ============================================================
        "onTapGesture" to handler { call, b, ctx ->
            val count = findArg(call.arguments, "count", 0)?.let { resolveInt(it, ctx.node) } ?: 1
            if (count <= 0) return@handler reportInvalidArgs(call, "tap count must be >= 1", ctx)
            val eventName = findArg(call.arguments, "event")?.let { resolveString(it, ctx.node) }
                ?: if (count >= 2) "doubleTap" else "tap"
            b.eventConfig = b.eventConfig.copy(
                tapGestureCount = count,
                tapGestureEventName = eventName,
            )
            true
        },
        "onLongPressGesture" to handler { call, b, ctx ->
            val eventName = findArg(call.arguments, "event")?.let { resolveString(it, ctx.node) } ?: "longPress"
            b.eventConfig = b.eventConfig.copy(
                hasLongPressGesture = true,
                longPressEventName = eventName,
            )
            true
        },
        "onAppear" to handler { call, b, ctx ->
            val eventName = findArg(call.arguments, "event", 0)?.let { resolveString(it, ctx.node) } ?: "appear"
            b.eventConfig = b.eventConfig.copy(appearEventName = eventName)
            true
        },
        "onDisappear" to handler { call, b, ctx ->
            val eventName = findArg(call.arguments, "event", 0)?.let { resolveString(it, ctx.node) } ?: "disappear"
            b.eventConfig = b.eventConfig.copy(disappearEventName = eventName)
            true
        },
        "onSubmit" to handler { call, b, ctx ->
            val eventName = findArg(call.arguments, "event", 0)?.let { resolveString(it, ctx.node) } ?: "submit"
            b.eventConfig = b.eventConfig.copy(submitEventName = eventName)
            true
        },
        "refreshable" to handler { call, b, ctx ->
            val eventName = findArg(call.arguments, "event", 0)?.let { resolveString(it, ctx.node) } ?: "refresh"
            b.eventConfig = b.eventConfig.copy(refreshableEventName = eventName)
            true
        },
        "task" to handler { call, b, ctx ->
            val taskId = findArg(call.arguments, "id", 0)?.let { resolveString(it, ctx.node) }
            val eventName = findArg(call.arguments, "event")?.let { resolveString(it, ctx.node) } ?: "task"
            b.eventConfig = b.eventConfig.copy(taskEventName = eventName, taskId = taskId)
            true
        },
        "transition" to handler { call, b, ctx ->
            val specArg = findArg(call.arguments, "spec", 0)
                ?: return@handler reportInvalidArgs(call, "expected transition name (fade, scale, slide, identity)", ctx)
            val specName = when (specArg) {
                is ModifierExpr.MemberAccess -> specArg.member
                is ModifierExpr.FunctionCall -> specArg.name
                else -> resolveString(specArg, ctx.node)
            }?.trim()?.lowercase()
                ?: return@handler reportInvalidArgs(call, "invalid transition specification", ctx)
            val durationMs = findArg(call.arguments, "durationMillis", 1)?.let { resolveInt(it, ctx.node) }
                ?.coerceIn(0, 5_000) ?: 250
            b.eventConfig = b.eventConfig.copy(
                transitionKind = specName,
                transitionDurationMillis = durationMs,
            )
            true
        },
        "isPresented" to handler { call, b, ctx ->
            val arg = findArg(call.arguments, "value", 0)
                ?: return@handler reportInvalidArgs(call, "expected boolean or attr(...) for isPresented", ctx)
            val resolvedBool = resolveBoolean(arg, ctx.node) ?: false
            b.eventConfig = b.eventConfig.copy(
                visibilityValue = resolvedBool,
            )
            true
        },

        // ============================================================
        // MATERIAL 3 CONTAINER STYLE OVERRIDES (VSS 1.0 §15.3) (4)
        // ============================================================
        "containerColor" to handler { call, b, ctx ->
            val c = findArg(call.arguments, "color", 0)?.let { resolveColor(it, ctx.node) }
                ?: return@handler reportInvalidArgs(call, "expected Color for containerColor", ctx)
            b.containerColor = c
            true
        },
        "contentColor" to handler { call, b, ctx ->
            val c = findArg(call.arguments, "color", 0)?.let { resolveColor(it, ctx.node) }
                ?: return@handler reportInvalidArgs(call, "expected Color for contentColor", ctx)
            b.contentColor = c
            true
        },
        "tonalElevation" to handler { call, b, ctx ->
            val dp = findArg(call.arguments, "elevation", 0)?.let { resolveDp(it, ctx.node) }
                ?: return@handler reportInvalidArgs(call, "expected dp tonalElevation", ctx)
            if (dp < 0.dp) return@handler reportInvalidArgs(call, "tonalElevation must be >= 0.dp", ctx)
            b.tonalElevation = dp
            true
        },
        "shadowElevation" to handler { call, b, ctx ->
            val dp = findArg(call.arguments, "elevation", 0)?.let { resolveDp(it, ctx.node) }
                ?: return@handler reportInvalidArgs(call, "expected dp shadowElevation", ctx)
            if (dp < 0.dp) return@handler reportInvalidArgs(call, "shadowElevation must be >= 0.dp", ctx)
            b.shadowElevation = dp
            true
        },
    )
}
