package dev.fyre.jetpack.core

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import dev.fyre.bridge.FyreNodeKind
import dev.fyre.bridge.FyreRect
import dev.fyre.bridge.FyreScrollMetrics
import dev.fyre.jetpack.modifiers.FyreModifierApplyContext
import dev.fyre.jetpack.modifiers.FyreResolvedStyle
import kotlin.math.roundToInt

private val NON_VISUAL_METADATA_TAGS = setOf(
    "head",
    "link",
    "meta",
    "title",
    "script",
    "style",
)

/**
 * Central fault-isolated renderer translating any live [FyreNode] into its Jetpack Compose
 * Material 3 representation with scope-aware modifiers, WAI-ARIA semantics, geometry reporting,
 * focus/hover tracking, and deterministic unknown-tag recovery.
 */
@Composable
fun NodeView(
    node: FyreNode,
    modifier: Modifier = Modifier,
) {
    when (node.kind) {
        FyreNodeKind.COMMENT,
        FyreNodeKind.DOCUMENT_TYPE,
        FyreNodeKind.TEMPLATE,
        -> return

        FyreNodeKind.TEXT -> {
            val text = node.textValue
            if (text.isNotBlank()) {
                Text(text = text, modifier = modifier)
            }
            return
        }

        FyreNodeKind.DOCUMENT,
        FyreNodeKind.DOCUMENT_FRAGMENT,
        -> {
            val kids = node.renderableNonTemplateChildren()
            for (child in kids) {
                key(child.id) {
                    NodeView(node = child, modifier = if (kids.size == 1) modifier else Modifier)
                }
            }
            return
        }

        FyreNodeKind.ELEMENT -> Unit
    }

    val tag = node.tagName
    if (tag in NON_VISUAL_METADATA_TAGS) {
        return
    }

    if (tag == "FontFace") {
        val engine = LocalFyreEngine.current
        val parser = engine?.modifierParser ?: LocalFyreModifierParser.current
        val registry = engine?.registry ?: parser.registry
        registry.element(tag)?.invoke(node, Modifier, FyreResolvedStyle.EMPTY)
        return
    }

    if (tag == "vml") {
        val body = node.children.firstOrNull { it.kind == FyreNodeKind.ELEMENT && it.tagName == "body" }
        if (body != null) {
            key(body.id) {
                NodeView(node = body, modifier = modifier)
            }
        } else {
            val renderables = node.renderableNonTemplateChildren().filter { it.tagName !in NON_VISUAL_METADATA_TAGS }
            val visualCount = renderables.count { it.tagName != "FontFace" }
            for (child in renderables) {
                key(child.id) {
                    val childMod = if (child.tagName != "FontFace" && visualCount == 1) modifier else Modifier
                    NodeView(node = child, modifier = childMod)
                }
            }
        }
        return
    }

    if (tag == "body") {
        RenderBodyNode(node = node, modifier = modifier)
        return
    }

    val engine = LocalFyreEngine.current
    val session = LocalFyreSession.current
    val parser = engine?.modifierParser ?: LocalFyreModifierParser.current
    val registry = engine?.registry ?: parser.registry

    // Exact case-sensitive registry lookup.
    val renderer = registry.element(tag)
    if (renderer == null) {
        remember(node.id, tag) {
            val suggestion = registry.caseInsensitiveElementMatch(tag)
            FyreDiagnostics.unknownTag(tagName = tag, suggestion = suggestion, nodeID = node.id)
            Unit
        }
        // Deterministically render children transparently without propagating unknown parent styles.
        for (child in node.renderableNonTemplateChildren()) {
            key(child.id) {
                NodeView(node = child)
            }
        }
        return
    }

    val rowScope = LocalFyreRowScope.current
    val columnScope = LocalFyreColumnScope.current
    val boxScope = LocalFyreBoxScope.current
    val parentZOrder = LocalFyreParentZOrder.current
    val density = LocalDensity.current.density.coerceAtLeast(0.5f)

    // Fault-isolated non-composable style & modifier resolution.
    val resolvedStyle = runCatching {
        val applyContext = FyreModifierApplyContext(
            node = node,
            rowScope = rowScope,
            columnScope = columnScope,
            boxScope = boxScope,
            onActivate = session?.let { activeSession -> { activeSession.activate(node) } },
        )
        parser.parse(node = node, baseModifier = modifier, context = applyContext)
    }.getOrElse { error ->
        FyreDiagnostics.emit(
            severity = FyreDiagnosticSeverity.WARNING,
            category = FyreDiagnosticCategory.MODIFIER,
            code = FyreDiagnosticCode.VIEW_BUILD_ERROR,
            message = "Failed to prepare modifiers for <$tag>: ${error.message}",
            tagName = tag,
            nodeID = node.id,
        )
        FyreResolvedStyle(modifier = modifier)
    }

    var finalModifier = resolvedStyle.modifier

    // Wire declarative `verticalScroll()` / `horizontalScroll()` with pending ScrollTo commands + metrics.
    if (resolvedStyle.hasVerticalScroll) {
        val vScrollState = rememberScrollState()
        val pendingScroll = session?.store?.pendingScrollCommands?.get(node.id)
        LaunchedEffect(pendingScroll?.requestID) {
            if (pendingScroll is FyreScrollCommand.ScrollTo) {
                val targetPx = (pendingScroll.y * density).roundToInt().coerceIn(0, vScrollState.maxValue)
                if (pendingScroll.animated) {
                    vScrollState.animateScrollTo(targetPx)
                } else {
                    vScrollState.scrollTo(targetPx)
                }
                session.store.consumeScrollCommand(node.id, pendingScroll.requestID)
            }
        }
        LaunchedEffect(vScrollState, session) {
            if (session != null) {
                snapshotFlow { vScrollState.value to vScrollState.maxValue }.collect { (valuePx, maxPx) ->
                    val existing = session.geometry.scrollMetrics(node.id)
                    session.geometry.updateScrollMetrics(
                        nodeID = node.id,
                        metrics = FyreScrollMetrics(
                            scrollX = existing?.scrollX ?: 0.0,
                            scrollY = valuePx / density.toDouble(),
                            contentWidth = existing?.contentWidth ?: 0.0,
                            contentHeight = (maxPx + (existing?.viewportHeight?.times(density) ?: 0.0)) / density.toDouble(),
                            viewportWidth = existing?.viewportWidth ?: 0.0,
                            viewportHeight = existing?.viewportHeight ?: 0.0,
                        ),
                    )
                }
            }
        }
        finalModifier = finalModifier.verticalScroll(vScrollState)
    }

    if (resolvedStyle.hasHorizontalScroll) {
        val hScrollState = rememberScrollState()
        val pendingScroll = session?.store?.pendingScrollCommands?.get(node.id)
        LaunchedEffect(pendingScroll?.requestID) {
            if (pendingScroll is FyreScrollCommand.ScrollTo) {
                val targetPx = (pendingScroll.x * density).roundToInt().coerceIn(0, hScrollState.maxValue)
                if (pendingScroll.animated) {
                    hScrollState.animateScrollTo(targetPx)
                } else {
                    hScrollState.scrollTo(targetPx)
                }
                session.store.consumeScrollCommand(node.id, pendingScroll.requestID)
            }
        }
        finalModifier = finalModifier.horizontalScroll(hScrollState)
    }

    // WAI-ARIA + Compose accessibility semantics.
    finalModifier = finalModifier.applyFyreAccessibility(
        spec = node.accessibilitySpec,
        explicitDisabled = node.isDisabled,
    )

    // Focus synchronization backchannel.
    if (session != null) {
        var wasFocused by remember(node.id) { mutableStateOf(false) }
        finalModifier = finalModifier.onFocusChanged { focusState ->
            val nowFocused = focusState.isFocused
            if (nowFocused != wasFocused) {
                wasFocused = nowFocused
                if (nowFocused) {
                    session.dispatchFocus(node)
                } else if (session.store.focusedNodeID == node.id) {
                    session.dispatchFocus(null)
                }
            }
        }

        // Non-consuming pointer hover tracking (desktop/tablet/stylus/mouse).
        finalModifier = finalModifier.pointerInput(node.id, session) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                    when (event.type) {
                        PointerEventType.Enter -> session.dispatchHover(node, isHovering = true)
                        PointerEventType.Exit -> session.dispatchHover(node, isHovering = false)
                        else -> Unit
                    }
                }
            }
        }
    }

    // Logical dp geometry backchannel with zOrder.
    val effectiveZOrder = parentZOrder + 1 + (resolvedStyle.zIndexValue?.roundToInt() ?: 0)
    if (session != null) {
        finalModifier = finalModifier.onGloballyPositioned { coords ->
            if (!coords.isAttached) return@onGloballyPositioned
            val bounds = coords.boundsInRoot()
            val rect = FyreRect(
                x = bounds.left.toDouble() / density,
                y = bounds.top.toDouble() / density,
                width = bounds.width.toDouble() / density,
                height = bounds.height.toDouble() / density,
            )
            session.geometry.updateLayoutBox(
                nodeID = node.id,
                frame = rect,
                isRendered = true,
                zOrder = effectiveZOrder,
            )
        }
    }

    CompositionLocalProvider(
        LocalFyreNode provides node,
        LocalFyreResolvedStyle provides resolvedStyle,
        LocalFyreParentZOrder provides effectiveZOrder,
    ) {
        renderer(node, finalModifier, resolvedStyle)
    }
}

@Composable
private fun RenderBodyNode(
    node: FyreNode,
    modifier: Modifier,
) {
    val engine = LocalFyreEngine.current
    val parser = engine?.modifierParser ?: LocalFyreModifierParser.current
    val bodyStyle = if (node.hasEffectiveStyle) {
        runCatching { parser.parse(node = node, baseModifier = modifier) }.getOrNull()
    } else {
        null
    }
    val kids = node.renderableNonTemplateChildren()
    val containerModifier = bodyStyle?.modifier ?: modifier
    Box(modifier = containerModifier.fillMaxSize()) {
        CompositionLocalProvider(LocalFyreBoxScope provides this) {
            for (child in kids) {
                key(child.id) {
                    NodeView(node = child)
                }
            }
        }
    }
}
