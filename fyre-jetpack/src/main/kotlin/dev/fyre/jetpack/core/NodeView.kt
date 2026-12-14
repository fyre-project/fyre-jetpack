package dev.fyre.jetpack.core

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import dev.fyre.bridge.FyreFontStyle
import dev.fyre.bridge.FyreFontWeight
import dev.fyre.bridge.FyreInteractionStates
import dev.fyre.bridge.FyreKeyModifiers
import dev.fyre.bridge.FyreNodeKind
import dev.fyre.bridge.FyreRect
import dev.fyre.bridge.FyreScrollMetrics
import dev.fyre.jetpack.modifiers.FyreModifierApplyContext
import dev.fyre.jetpack.modifiers.FyreResolvedStyle
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private val NON_VISUAL_METADATA_TAGS = setOf(
    "head",
    "link",
    "meta",
    "title",
    "script",
    "style",
)

private val FOCUSABLE_INTERACTIVE_TAGS = setOf(
    "Button",
    "FilledTonalButton",
    "OutlinedButton",
    "TextButton",
    "ElevatedButton",
    "IconButton",
    "FloatingActionButton",
    "SmallFloatingActionButton",
    "LargeFloatingActionButton",
    "ExtendedFloatingActionButton",
    "TextField",
    "OutlinedTextField",
    "Checkbox",
    "Switch",
    "RadioButton",
    "Slider",
    "RangeSlider",
    "FilterChip",
    "AssistChip",
    "InputChip",
    "SuggestionChip",
    "SegmentedButton",
    "Stepper",
    "DatePicker",
    "ColorPicker",
    "Link",
    "NavigationLink",
    "NavigationBarItem",
    "NavigationRailItem",
    "NavigationDrawerItem",
    "DropdownMenuItem",
    "Tab",
    "ListItem",
    "DisclosureGroup",
    "Card",
    "ElevatedCard",
    "OutlinedCard",
)

private val TEXT_FIELD_TAGS = setOf("TextField", "OutlinedTextField")

/** Resolves a merged Compose [TextStyle] applying [FyreResolvedStyle.textStyle] overrides on top of [LocalTextStyle]. */
@Composable
fun resolveMergedTextStyle(resolvedStyle: FyreResolvedStyle): TextStyle {
    val base = LocalTextStyle.current
    val ts = resolvedStyle.textStyle
    if (!ts.hasAny) return base

    val fontRegistry = LocalFyreEngine.current?.fontRegistry
    val fontRevision = fontRegistry?.fontRevision ?: 0L
    val resolvedFontFamily = remember(ts.fontFamilyName, ts.fontWeight, ts.fontStyle, fontRevision) {
        resolveStyleFontFamily(
            name = ts.fontFamilyName,
            weight = ts.fontWeight,
            style = ts.fontStyle,
            registry = fontRegistry,
        )
    }

    return base.merge(
        TextStyle(
            color = ts.color ?: Color.Unspecified,
            fontSize = ts.fontSize ?: TextUnit.Unspecified,
            fontWeight = ts.fontWeight,
            fontStyle = ts.fontStyle,
            fontFamily = resolvedFontFamily,
            letterSpacing = ts.letterSpacing ?: TextUnit.Unspecified,
            textDecoration = ts.textDecoration,
            textAlign = ts.textAlign ?: TextAlign.Unspecified,
            lineHeight = ts.lineHeight ?: TextUnit.Unspecified,
        ),
    )
}

/** Applies [FyreResolvedStyle.textStyle] via [ProvideTextStyle] (and [LocalContentColor] when `color` is set). */
@Composable
fun ApplyResolvedTextStyle(
    resolvedStyle: FyreResolvedStyle,
    content: @Composable () -> Unit,
) {
    val ts = resolvedStyle.textStyle
    if (!ts.hasAny) {
        content()
        return
    }
    val merged = resolveMergedTextStyle(resolvedStyle)
    if (ts.color != null) {
        CompositionLocalProvider(LocalContentColor provides ts.color) {
            ProvideTextStyle(value = merged, content = content)
        }
    } else {
        ProvideTextStyle(value = merged, content = content)
    }
}

private fun resolveStyleFontFamily(
    name: String?,
    weight: FontWeight?,
    style: FontStyle?,
    registry: FyreFontRegistry?,
): FontFamily? {
    val trimmed = name?.trim()?.trim('"', '\'')?.trim() ?: return null
    if (trimmed.isEmpty()) return null
    val bridgeWeight = when (weight?.weight ?: 400) {
        in 0..149 -> FyreFontWeight.THIN
        in 150..249 -> FyreFontWeight.EXTRA_LIGHT
        in 250..349 -> FyreFontWeight.LIGHT
        in 350..449 -> FyreFontWeight.REGULAR
        in 450..549 -> FyreFontWeight.MEDIUM
        in 550..649 -> FyreFontWeight.SEMI_BOLD
        in 650..749 -> FyreFontWeight.BOLD
        in 750..849 -> FyreFontWeight.EXTRA_BOLD
        else -> FyreFontWeight.BLACK
    }
    val bridgeStyle = if (style == FontStyle.Italic) FyreFontStyle.ITALIC else FyreFontStyle.NORMAL
    registry?.resolve(trimmed, bridgeWeight, bridgeStyle)?.let { return it }
    return when (trimmed.lowercase()) {
        "sans", "sans-serif", "sansserif" -> FontFamily.SansSerif
        "serif" -> FontFamily.Serif
        "mono", "monospace", "courier" -> FontFamily.Monospace
        "cursive" -> FontFamily.Cursive
        "default", "system" -> FontFamily.Default
        else -> null
    }
}

/**
 * Central fault-isolated renderer translating any live [FyreNode] into its Jetpack Compose
 * Material 3 representation with scope-aware modifiers, WAI-ARIA semantics, live-region
 * announcements, focus/key/hover tracking, event-dispatching modifiers, frozen-snapshot event
 * suppression, batched geometry reporting, and deterministic unknown-tag / error recovery.
 */
@OptIn(ExperimentalMaterial3Api::class)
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
    val isFrozen = LocalFyreIsFrozenSnapshot.current
    val reducedMotion = LocalFyreReducedMotion.current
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
        for (child in node.renderableNonTemplateChildren()) {
            key(child.id) {
                NodeView(node = child)
            }
        }
        return
    }

    // Pre-composition throwing preparation fault boundary (emits FYRE-VIEW-001 on error).
    val prepOk = remember(node.id, tag, node.attributes) {
        registry.prepareElement(node)
    }
    if (!prepOk) {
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
    val activeSession = if (isFrozen) null else session

    // Fault-isolated, memoized style & modifier resolution (re-evaluates only when style/scope/attr changes).
    val resolvedStatements = node.resolvedStyleStatements
    val inlineStyle = node.style
    val modifierGen = registry.modifierGeneration
    val usesAttrRead = remember(resolvedStatements, inlineStyle) {
        (resolvedStatements?.any { it.contains("attr(") } == true) ||
            (inlineStyle?.contains("attr(") == true)
    }
    val attrKey: Any = if (usesAttrRead) node.attributes else Unit
    val resolvedStyle = remember(
        node.id,
        resolvedStatements,
        inlineStyle,
        modifierGen,
        attrKey,
        modifier,
        rowScope,
        columnScope,
        boxScope,
        activeSession,
    ) {
        runCatching {
            val applyContext = FyreModifierApplyContext(
                node = node,
                rowScope = rowScope,
                columnScope = columnScope,
                boxScope = boxScope,
                onActivate = activeSession?.let { s -> { s.activate(node) } },
            )
            parser.parse(node = node, baseModifier = modifier, context = applyContext)
        }.getOrElse { error ->
            FyreDiagnostics.viewBuildError(
                detail = "Failed to prepare modifiers for <$tag>: ${error.message}",
                tagName = tag,
                nodeID = node.id,
            )
            FyreResolvedStyle(modifier = modifier)
        }
    }

    val eventConfig = resolvedStyle.eventConfig

    // If one-way `isPresented(...)` visibility modifier evaluated to false, hide cleanly.
    if (eventConfig.visibilityValue == false) {
        return
    }

    var finalModifier = resolvedStyle.modifier

    // Wire declarative `verticalScroll()` / `horizontalScroll()` with pending ScrollTo commands + metrics.
    if (resolvedStyle.hasVerticalScroll) {
        val vScrollState = rememberScrollState()
        val pendingScroll = activeSession?.store?.pendingScrollCommands?.get(node.id)
        LaunchedEffect(pendingScroll?.requestID) {
            if (pendingScroll is FyreScrollCommand.ScrollTo) {
                val targetPx = (pendingScroll.y * density).roundToInt().coerceIn(0, vScrollState.maxValue)
                if (pendingScroll.animated && !reducedMotion) {
                    vScrollState.animateScrollTo(targetPx)
                } else {
                    vScrollState.scrollTo(targetPx)
                }
                activeSession.store.consumeScrollCommand(node.id, pendingScroll.requestID)
            }
        }
        LaunchedEffect(vScrollState, activeSession) {
            if (activeSession != null) {
                snapshotFlow { vScrollState.value to vScrollState.maxValue }.collect { (valuePx, maxPx) ->
                    val existing = activeSession.geometry.scrollMetrics(node.id)
                    activeSession.geometry.updateScrollMetrics(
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
        val pendingScroll = activeSession?.store?.pendingScrollCommands?.get(node.id)
        LaunchedEffect(pendingScroll?.requestID) {
            if (pendingScroll is FyreScrollCommand.ScrollTo) {
                val targetPx = (pendingScroll.x * density).roundToInt().coerceIn(0, hScrollState.maxValue)
                if (pendingScroll.animated && !reducedMotion) {
                    hScrollState.animateScrollTo(targetPx)
                } else {
                    hScrollState.scrollTo(targetPx)
                }
                activeSession.store.consumeScrollCommand(node.id, pendingScroll.requestID)
            }
        }
        finalModifier = finalModifier.horizontalScroll(hScrollState)
    }

    // Event-dispatching pointer gestures (`onTapGesture`, `onLongPressGesture`)
    if (activeSession != null && (eventConfig.tapGestureCount != null || eventConfig.hasLongPressGesture)) {
        finalModifier = finalModifier.pointerInput(
            node.id,
            eventConfig.tapGestureCount,
            eventConfig.tapGestureEventName,
            eventConfig.hasLongPressGesture,
            eventConfig.longPressEventName,
        ) {
            detectTapGestures(
                onTap = if (eventConfig.tapGestureCount == 1) {
                    {
                        activeSession.dispatchCustomEvent(node, eventConfig.tapGestureEventName)
                    }
                } else {
                    null
                },
                onDoubleTap = if ((eventConfig.tapGestureCount ?: 0) >= 2) {
                    {
                        activeSession.dispatchCustomEvent(node, eventConfig.tapGestureEventName)
                    }
                } else {
                    null
                },
                onLongPress = if (eventConfig.hasLongPressGesture) {
                    {
                        activeSession.dispatchCustomEvent(node, eventConfig.longPressEventName)
                    }
                } else {
                    null
                },
            )
        }
    }

    // Lifecycle event-dispatching modifiers (`onAppear`, `onDisappear`, `task`)
    if (activeSession != null) {
        val appearEvent = eventConfig.appearEventName
        if (appearEvent != null) {
            LaunchedEffect(node.id, appearEvent) {
                activeSession.dispatchCustomEvent(node, appearEvent)
            }
        }

        val disappearEvent = eventConfig.disappearEventName
        if (disappearEvent != null) {
            DisposableEffect(node.id, disappearEvent) {
                onDispose {
                    activeSession.dispatchCustomEvent(node, disappearEvent)
                }
            }
        }

        val taskEvent = eventConfig.taskEventName
        if (taskEvent != null) {
            LaunchedEffect(node.id, eventConfig.taskId, taskEvent) {
                activeSession.dispatchCustomEvent(node, taskEvent)
            }
        }
    }

    // WAI-ARIA + Compose accessibility semantics + live-region announcements.
    finalModifier = finalModifier.applyFyreAccessibility(
        spec = node.accessibilitySpec,
        explicitDisabled = node.isDisabled,
    )
    if (!isFrozen && node.accessibilitySpec.liveRegion != null) {
        val hostView = LocalView.current
        val liveText = node.textContent
        var previousLiveText by remember(node.id) { mutableStateOf(liveText) }
        LaunchedEffect(node.id, liveText) {
            if (liveText != previousLiveText && liveText.isNotBlank()) {
                previousLiveText = liveText
                @Suppress("DEPRECATION")
                try {
                    hostView.announceForAccessibility(liveText)
                } catch (_: Throwable) {
                }
            }
        }
    }

    // Inbound RenderOp.SetFocus + outbound focus, key, and hover synchronization backchannels.
    val parentSubmit = LocalFyreOnSubmit.current
    val effectiveSubmit: (() -> Unit)? = if (activeSession != null && eventConfig.submitEventName != null) {
        { activeSession.dispatchCustomEvent(node, eventConfig.submitEventName) }
    } else {
        parentSubmit
    }

    if (activeSession != null) {
        val isFocusEligible = tag in FOCUSABLE_INTERACTIVE_TAGS ||
            node.explicitID != null ||
            resolvedStyle.isFocusable ||
            resolvedStyle.clickableEnabled != null ||
            eventConfig.submitEventName != null ||
            node.attributeValue("tabindex") != null

        // Isolate focus recompositions to O(1) affected nodes via derivedStateOf.
        val isFocusedTarget by remember(node.id, activeSession) {
            derivedStateOf { activeSession.store.focusedNodeID == node.id }
        }

        if (isFocusEligible || isFocusedTarget) {
            val focusRequester = remember(node.id) { FocusRequester() }
            LaunchedEffect(node.id, isFocusedTarget) {
                if (isFocusedTarget) {
                    try {
                        focusRequester.requestFocus()
                    } catch (_: Throwable) {
                    }
                }
            }

            var wasFocused by remember(node.id) { mutableStateOf(false) }
            finalModifier = finalModifier
                .focusRequester(focusRequester)
                .onFocusChanged { focusState ->
                    val nowFocused = focusState.isFocused
                    if (nowFocused != wasFocused) {
                        wasFocused = nowFocused
                        if (nowFocused) {
                            activeSession.dispatchFocus(node)
                        } else if (activeSession.store.focusedNodeID == node.id) {
                            activeSession.dispatchFocus(null)
                        }
                    }
                }
                .onKeyEvent { keyEvent ->
                    if (!wasFocused) return@onKeyEvent false
                    val isDown = when (keyEvent.type) {
                        KeyEventType.KeyDown -> true
                        KeyEventType.KeyUp -> false
                        else -> return@onKeyEvent false
                    }
                    var mods = FyreKeyModifiers.NONE
                    if (keyEvent.isShiftPressed) mods += FyreKeyModifiers.SHIFT
                    if (keyEvent.isCtrlPressed) mods += FyreKeyModifiers.CONTROL
                    if (keyEvent.isAltPressed) mods += FyreKeyModifiers.ALT
                    if (keyEvent.isMetaPressed) mods += FyreKeyModifiers.META
                    if (keyEvent.nativeKeyEvent.repeatCount > 0) mods += FyreKeyModifiers.REPEAT

                    // Android TV D-pad center activates focused interactive elements cleanly.
                    if (keyEvent.key == Key.DirectionCenter && tag !in TEXT_FIELD_TAGS) {
                        if (isDown) {
                            activeSession.activate(node)
                        }
                        return@onKeyEvent true
                    }

                    val keyLabel = keyEvent.key.toString().removePrefix("Key: ")
                    activeSession.dispatchKey(
                        node = node,
                        key = keyLabel,
                        code = keyLabel,
                        isDown = isDown,
                        modifiers = mods,
                    )
                    if (isDown && (keyEvent.key == Key.Enter || keyEvent.key == Key.NumPadEnter)) {
                        val isMultilineTextField = tag in TEXT_FIELD_TAGS && !node.boolAttribute("singleLine", default = true)
                        if (!isMultilineTextField && effectiveSubmit != null) {
                            effectiveSubmit.invoke()
                            return@onKeyEvent true
                        }
                    }
                    false
                }
        }

        // Only attach pointer hover listeners to nodes that opt into hover tracking or :hover styles.
        val needsHoverTracking =
            node.attributeValue("onHover") != null ||
                node.attributeValue("onhover") != null ||
                node.boolAttribute("trackHover", default = false) ||
                FyreInteractionStates.HOVER in node.interactionStates ||
                node.style?.contains(":hover", ignoreCase = true) == true ||
                (activeSession.hasHoverStyles && (node.attributeValue("class") != null || node.explicitID != null))

        if (needsHoverTracking) {
            finalModifier = finalModifier.pointerInput(node.id, activeSession) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                        when (event.type) {
                            PointerEventType.Enter -> activeSession.dispatchHover(node, isHovering = true)
                            PointerEventType.Exit -> activeSession.dispatchHover(node, isHovering = false)
                            else -> Unit
                        }
                    }
                }
            }
        }
    }

    // Deterministic tree paint order + zIndex geometry backchannel with batched updates & dispose cleanup.
    val baseOrder = activeSession?.store?.paintOrder(node.id)?.takeIf { it > 0 } ?: (parentZOrder + 1)
    val effectiveZOrder = baseOrder + ((resolvedStyle.zIndexValue?.roundToInt() ?: 0) * 1_000)
    if (activeSession != null) {
        DisposableEffect(node.id, activeSession) {
            onDispose {
                activeSession.geometry.removeNode(node.id)
            }
        }
        finalModifier = finalModifier.onGloballyPositioned { coords ->
            if (!coords.isAttached) return@onGloballyPositioned
            val bounds = coords.boundsInRoot()
            val rect = FyreRect(
                x = bounds.left.toDouble() / density,
                y = bounds.top.toDouble() / density,
                width = bounds.width.toDouble() / density,
                height = bounds.height.toDouble() / density,
            )
            activeSession.geometry.updateLayoutBox(
                nodeID = node.id,
                frame = rect,
                isRendered = true,
                zOrder = effectiveZOrder,
            )
            activeSession.scheduleLayoutUpdatedNotification()
        }
    }

    val renderContent: @Composable () -> Unit = {
        CompositionLocalProvider(
            LocalFyreNode provides node,
            LocalFyreResolvedStyle provides resolvedStyle,
            LocalFyreParentZOrder provides effectiveZOrder,
            LocalFyreOnSubmit provides effectiveSubmit,
        ) {
            val refreshEvent = eventConfig.refreshableEventName
            if (activeSession != null && refreshEvent != null) {
                var isRefreshing by remember(node.id) { mutableStateOf(false) }
                LaunchedEffect(isRefreshing) {
                    if (isRefreshing) {
                        delay(350L)
                        isRefreshing = false
                    }
                }
                PullToRefreshBox(
                    isRefreshing = isRefreshing,
                    onRefresh = {
                        isRefreshing = true
                        activeSession.dispatchCustomEvent(node, refreshEvent)
                    },
                ) {
                    CompositionLocalProvider(
                        LocalFyreBoxScope provides this,
                        LocalFyreRowScope provides null,
                        LocalFyreColumnScope provides null,
                    ) {
                        ApplyResolvedTextStyle(resolvedStyle) {
                            renderer(node, finalModifier, resolvedStyle)
                        }
                    }
                }
            } else {
                ApplyResolvedTextStyle(resolvedStyle) {
                    renderer(node, finalModifier, resolvedStyle)
                }
            }
        }
    }

    val transitionKind = eventConfig.transitionKind
    if (transitionKind != null && transitionKind != "identity" && transitionKind != "none" && !reducedMotion) {
        var entered by remember(node.id) { mutableStateOf(false) }
        LaunchedEffect(node.id) { entered = true }
        val dur = eventConfig.transitionDurationMillis
        val (enterSpec, exitSpec) = resolveTransitionSpecs(transitionKind, dur)
        AnimatedVisibility(
            visible = entered,
            enter = enterSpec,
            exit = exitSpec,
        ) {
            renderContent()
        }
    } else {
        renderContent()
    }
}

private fun resolveTransitionSpecs(kind: String, durationMs: Int): Pair<EnterTransition, ExitTransition> =
    when (kind) {
        "scale" -> (scaleIn(tween(durationMs), initialScale = 0.92f) + fadeIn(tween(durationMs))) to
            (scaleOut(tween(durationMs), targetScale = 0.92f) + fadeOut(tween(durationMs)))

        "slide" -> (slideInHorizontally(tween(durationMs)) { it / 3 } + fadeIn(tween(durationMs))) to
            (slideOutHorizontally(tween(durationMs)) { -it / 3 } + fadeOut(tween(durationMs)))

        "slideup" -> (slideInVertically(tween(durationMs)) { it / 3 } + fadeIn(tween(durationMs))) to
            (slideOutVertically(tween(durationMs)) { it / 3 } + fadeOut(tween(durationMs)))

        "slidedown" -> (slideInVertically(tween(durationMs)) { -it / 3 } + fadeIn(tween(durationMs))) to
            (slideOutVertically(tween(durationMs)) { -it / 3 } + fadeOut(tween(durationMs)))

        else -> fadeIn(tween(durationMs)) to fadeOut(tween(durationMs))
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
        CompositionLocalProvider(
            LocalFyreBoxScope provides this,
            LocalFyreRowScope provides null,
            LocalFyreColumnScope provides null,
        ) {
            for (child in kids) {
                key(child.id) {
                    NodeView(node = child)
                }
            }
        }
    }
}
