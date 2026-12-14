package dev.fyre.jetpack.views

import androidx.compose.animation.Animatable as ColorAnimatable
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.fyre.bridge.LocalVMLParser
import dev.fyre.jetpack.core.FyreNode
import dev.fyre.jetpack.core.LocalFyreBoxScope
import dev.fyre.jetpack.core.LocalFyreColumnScope
import dev.fyre.jetpack.core.LocalFyreEngine
import dev.fyre.jetpack.core.LocalFyreReducedMotion
import dev.fyre.jetpack.core.LocalFyreRowScope
import dev.fyre.jetpack.core.LocalFyreSession
import dev.fyre.jetpack.core.NodeView
import dev.fyre.jetpack.modifiers.FyreResolvedStyle
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseAlignment
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseColorString
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseDpString
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseFontStyleName
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseFontWeightName
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseSpString
import dev.fyre.jetpack.registry.FyreElementRegistry
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Declarative Compose animation views (`AnimatedVisibility`, `Crossfade`, `AnimatedContent`,
 * `AnimatedBox`, `KeyframeAnimator`, `PhaseAnimator`, `AnimatedCounter`) powered by native
 * 60/120Hz Jetpack Compose springs, keyframes, infinite transitions, and 3D `graphicsLayer`.
 */
object AnimationViews {

    fun register(registry: FyreElementRegistry) {
        registry.registerElement("AnimatedVisibility") { node, modifier, _ ->
            val visible = node.boolAttribute("visible", default = true)
            val reducedMotion = LocalFyreReducedMotion.current
            val durationMs = if (reducedMotion) 0 else (node.intAttribute("durationMillis") ?: 250).coerceIn(0, 5_000)
            val enter = if (reducedMotion) EnterTransition.None else parseEnterTransition(node.attributeValue("enter"), durationMs)
            val exit = if (reducedMotion) ExitTransition.None else parseExitTransition(node.attributeValue("exit"), durationMs)

            AnimatedVisibility(
                visible = visible,
                modifier = modifier,
                enter = enter,
                exit = exit,
            ) {
                Box {
                    CompositionLocalProvider(
                        LocalFyreBoxScope provides this,
                        LocalFyreRowScope provides null,
                        LocalFyreColumnScope provides null,
                    ) {
                        for (child in node.renderableNonTemplateChildren()) {
                            key(child.id) { NodeView(child) }
                        }
                    }
                }
            }
        }

        registry.registerElement("Crossfade") { node, modifier, _ ->
            val targetState = node.attributeValue("targetState") ?: ""
            val reducedMotion = LocalFyreReducedMotion.current
            val durationMs = if (reducedMotion) 0 else (node.intAttribute("durationMillis") ?: 250).coerceIn(0, 5_000)
            val kids = node.renderableNonTemplateChildren()

            Crossfade(
                targetState = targetState,
                modifier = modifier,
                animationSpec = tween(durationMillis = durationMs),
                label = "FyreCrossfade-${node.id}",
            ) { stateKey ->
                val matchingChild = if (stateKey.isNotEmpty()) {
                    kids.firstOrNull {
                        it.attributeValue("state") == stateKey ||
                            it.attributeValue("key") == stateKey ||
                            it.explicitID == stateKey
                    }
                } else {
                    null
                }
                Box {
                    CompositionLocalProvider(
                        LocalFyreBoxScope provides this,
                        LocalFyreRowScope provides null,
                        LocalFyreColumnScope provides null,
                    ) {
                        if (matchingChild != null) {
                            NodeView(matchingChild)
                        } else {
                            for (child in kids) {
                                key(child.id) { NodeView(child) }
                            }
                        }
                    }
                }
            }
        }

        registry.registerElement("AnimatedContent") { node, modifier, _ ->
            val targetState = node.attributeValue("targetState") ?: ""
            val reducedMotion = LocalFyreReducedMotion.current
            val durationMs = if (reducedMotion) 0 else (node.intAttribute("durationMillis") ?: 250).coerceIn(0, 5_000)
            val kids = node.renderableNonTemplateChildren()

            AnimatedContent(
                targetState = targetState,
                modifier = modifier,
                transitionSpec = {
                    if (reducedMotion) {
                        EnterTransition.None.togetherWith(ExitTransition.None)
                    } else {
                        (fadeIn(tween(durationMs)) + scaleIn(tween(durationMs), initialScale = 0.96f))
                            .togetherWith(fadeOut(tween(durationMs)))
                    }
                },
                label = "FyreAnimatedContent-${node.id}",
            ) { stateKey ->
                val matchingChild = if (stateKey.isNotEmpty()) {
                    kids.firstOrNull {
                        it.attributeValue("state") == stateKey ||
                            it.attributeValue("key") == stateKey ||
                            it.explicitID == stateKey
                    }
                } else {
                    null
                }
                Box {
                    CompositionLocalProvider(
                        LocalFyreBoxScope provides this,
                        LocalFyreRowScope provides null,
                        LocalFyreColumnScope provides null,
                    ) {
                        if (matchingChild != null) {
                            NodeView(matchingChild)
                        } else {
                            for (child in kids) {
                                key(child.id) { NodeView(child) }
                            }
                        }
                    }
                }
            }
        }

        registry.registerElement("AnimatedBox") { node, modifier, _ ->
            val animatedMod = applySmoothAnimatedAttributes(node, modifier)
            val contentAlignment = parseAlignment(node.attributeValue("contentAlignment")) ?: Alignment.TopStart
            Box(modifier = animatedMod, contentAlignment = contentAlignment) {
                CompositionLocalProvider(
                    LocalFyreBoxScope provides this,
                    LocalFyreRowScope provides null,
                    LocalFyreColumnScope provides null,
                ) {
                    for (child in node.renderableNonTemplateChildren()) {
                        key(child.id) { NodeView(child) }
                    }
                }
            }
        }

        registry.registerElement("KeyframeAnimator") { node, modifier, _ ->
            RenderKeyframeAnimator(node = node, modifier = modifier)
        }

        registry.registerElement("PhaseAnimator") { node, modifier, _ ->
            RenderPhaseAnimator(node = node, modifier = modifier)
        }

        registry.registerElement("AnimatedCounter") { node, modifier, resolvedStyle ->
            RenderAnimatedCounter(node = node, modifier = modifier, resolvedStyle = resolvedStyle)
        }
    }

    /**
     * Smoothly animates 2D/3D transform (`offsetX`, `offsetY`, `scale`, `rotationZ`, `rotationY`,
     * `cameraDistance`, `alpha`), geometry (`width`, `height`, `cornerRadius`, `padding`), and
     * color (`backgroundColor`/`color`) attributes using physics springs (with true coroutine
     * stagger delay support), linear/cubic-bezier tweens, and draw-phase `graphicsLayer`.
     */
    @Composable
    fun applySmoothAnimatedAttributes(node: FyreNode, baseModifier: Modifier): Modifier {
        val reducedMotion = LocalFyreReducedMotion.current
        val durationMs = if (reducedMotion) 0 else (node.intAttribute("durationMillis") ?: 300).coerceIn(0, 5_000)
        val delayMs = if (reducedMotion) 0 else (node.intAttribute("delayMillis") ?: 0).coerceIn(0, 5_000)
        val specConfig = parseAnimationSpecConfig(
            raw = node.attributeValue("animationSpec"),
            durationMillis = durationMs,
            delayMillis = delayMs,
        )

        val targetOffsetX = parseDpString(node.attributeValue("offsetX"))?.value ?: 0f
        val targetOffsetY = parseDpString(node.attributeValue("offsetY"))?.value ?: 0f
        val targetScale = node.doubleAttribute("scale")?.toFloat() ?: 1f
        val targetRotationZ = parseDegreesAttribute(node.attributeValue("rotationZ")) ?: 0f
        val targetRotationY = parseDegreesAttribute(node.attributeValue("rotationY")) ?: 0f
        val camDist = (node.doubleAttribute("cameraDistance")?.toFloat() ?: 12f).coerceAtLeast(1f)
        val targetAlpha = node.doubleAttribute("alpha")?.toFloat()?.coerceIn(0f, 1f) ?: 1f

        val targetWidthDp = parseDpString(node.attributeValue("width"))?.value?.coerceAtLeast(0f)
        val targetHeightDp = parseDpString(node.attributeValue("height"))?.value?.coerceAtLeast(0f)
        val targetCornerRadiusDp = parseDpString(node.attributeValue("cornerRadius"))?.value?.coerceAtLeast(0f)
        val targetPaddingDp = parseDpString(node.attributeValue("padding"))?.value?.coerceAtLeast(0f)
        val targetColor = parseColorString(node.attributeValue("backgroundColor") ?: node.attributeValue("color"))

        val animOffsetX = rememberAnimatedFloat(targetValue = targetOffsetX, specConfig = specConfig, reducedMotion = reducedMotion)
        val animOffsetY = rememberAnimatedFloat(targetValue = targetOffsetY, specConfig = specConfig, reducedMotion = reducedMotion)
        val animScale = rememberAnimatedFloat(targetValue = targetScale, specConfig = specConfig, reducedMotion = reducedMotion)
        val animRotationZ = rememberAnimatedFloat(targetValue = targetRotationZ, specConfig = specConfig, reducedMotion = reducedMotion)
        val animRotationY = rememberAnimatedFloat(targetValue = targetRotationY, specConfig = specConfig, reducedMotion = reducedMotion)
        val animAlpha = rememberAnimatedFloat(targetValue = targetAlpha, specConfig = specConfig, reducedMotion = reducedMotion)
        val animCornerRadius = rememberAnimatedFloat(targetValue = targetCornerRadiusDp ?: 0f, specConfig = specConfig, reducedMotion = reducedMotion)
        val hasCornerRadius = targetCornerRadiusDp != null

        var mod = Modifier
            .graphicsLayer {
                translationX = animOffsetX.value * density
                translationY = animOffsetY.value * density
                scaleX = animScale.value
                scaleY = animScale.value
                rotationZ = animRotationZ.value
                rotationY = animRotationY.value
                this.cameraDistance = camDist * density
                this.alpha = animAlpha.value.coerceIn(0f, 1f)
                clip = hasCornerRadius
                if (hasCornerRadius) {
                    shape = RoundedCornerShape(animCornerRadius.value.coerceAtLeast(0f).dp)
                }
            }
            .then(baseModifier)

        if (targetWidthDp != null) {
            val animWidth = rememberAnimatedFloat(targetValue = targetWidthDp, specConfig = specConfig, reducedMotion = reducedMotion)
            mod = mod.width(animWidth.value.coerceAtLeast(0f).dp)
        }

        if (targetHeightDp != null) {
            val animHeight = rememberAnimatedFloat(targetValue = targetHeightDp, specConfig = specConfig, reducedMotion = reducedMotion)
            mod = mod.height(animHeight.value.coerceAtLeast(0f).dp)
        }

        if (targetColor != null) {
            val animColor = rememberAnimatedColor(targetValue = targetColor, specConfig = specConfig, reducedMotion = reducedMotion)
            val bgShape = if (hasCornerRadius) {
                RoundedCornerShape(animCornerRadius.value.coerceAtLeast(0f).dp)
            } else {
                RectangleShape
            }
            mod = mod.background(animColor.value, bgShape)
        }

        if (targetPaddingDp != null) {
            val animPadding = rememberAnimatedFloat(targetValue = targetPaddingDp, specConfig = specConfig, reducedMotion = reducedMotion)
            mod = mod.padding(animPadding.value.coerceAtLeast(0f).dp)
        }

        return mod
    }

    @Composable
    private fun RenderKeyframeAnimator(
        node: FyreNode,
        modifier: Modifier,
    ) {
        val reducedMotion = LocalFyreReducedMotion.current
        val trigger = node.attributeValue("trigger") ?: ""
        val durationMs = (node.intAttribute("durationMillis") ?: 900).coerceIn(100, 5_000)
        val preset = (node.attributeValue("preset") ?: "bounce").trim().lowercase()

        val offsetX = remember(node.id) { Animatable(0f) }
        val offsetY = remember(node.id) { Animatable(0f) }
        val scaleX = remember(node.id) { Animatable(1f) }
        val scaleY = remember(node.id) { Animatable(1f) }
        val rotationZ = remember(node.id) { Animatable(0f) }
        val rotationY = remember(node.id) { Animatable(0f) }

        var lastSeenTrigger by remember(node.id) { mutableStateOf(trigger) }

        LaunchedEffect(trigger, reducedMotion) {
            if (trigger == lastSeenTrigger) return@LaunchedEffect
            lastSeenTrigger = trigger

            offsetX.snapTo(0f)
            offsetY.snapTo(0f)
            scaleX.snapTo(1f)
            scaleY.snapTo(1f)
            rotationZ.snapTo(0f)
            rotationY.snapTo(0f)

            if (reducedMotion) return@LaunchedEffect

            coroutineScope {
                when (preset) {
                    "spin" -> {
                        launch {
                            rotationY.animateTo(
                                targetValue = 360f,
                                animationSpec = keyframes {
                                    durationMillis = durationMs
                                    0f at 0
                                    180f at (durationMs * 0.50f).roundToInt() using FastOutSlowInEasing
                                    360f at durationMs using FastOutSlowInEasing
                                },
                            )
                        }
                        launch {
                            scaleX.animateTo(
                                targetValue = 1f,
                                animationSpec = keyframes {
                                    durationMillis = durationMs
                                    1f at 0
                                    1.12f at (durationMs * 0.50f).roundToInt() using FastOutSlowInEasing
                                    1f at durationMs using FastOutSlowInEasing
                                },
                            )
                        }
                        launch {
                            scaleY.animateTo(
                                targetValue = 1f,
                                animationSpec = keyframes {
                                    durationMillis = durationMs
                                    1f at 0
                                    1.12f at (durationMs * 0.50f).roundToInt() using FastOutSlowInEasing
                                    1f at durationMs using FastOutSlowInEasing
                                },
                            )
                        }
                    }

                    "shake" -> {
                        launch {
                            offsetX.animateTo(
                                targetValue = 0f,
                                animationSpec = keyframes {
                                    durationMillis = durationMs
                                    0f at 0
                                    -14f at (durationMs * 0.14f).roundToInt()
                                    14f at (durationMs * 0.30f).roundToInt()
                                    -10f at (durationMs * 0.48f).roundToInt()
                                    10f at (durationMs * 0.66f).roundToInt()
                                    -4f at (durationMs * 0.84f).roundToInt()
                                    0f at durationMs
                                },
                            )
                        }
                    }

                    else -> {
                        // "bounce": squash -> leap -> peak tilt -> settle
                        val tSquash = (durationMs * 0.16f).roundToInt()
                        val tLeap = (durationMs * 0.44f).roundToInt()
                        val tPeak = (durationMs * 0.70f).roundToInt()
                        val tSettleSquash = (durationMs * 0.86f).roundToInt()

                        launch {
                            offsetY.animateTo(
                                targetValue = 0f,
                                animationSpec = keyframes {
                                    durationMillis = durationMs
                                    0f at 0
                                    2f at tSquash using FastOutSlowInEasing
                                    -34f at tLeap using FastOutSlowInEasing
                                    -22f at tPeak using FastOutSlowInEasing
                                    0f at durationMs using FastOutSlowInEasing
                                },
                            )
                        }
                        launch {
                            scaleX.animateTo(
                                targetValue = 1f,
                                animationSpec = keyframes {
                                    durationMillis = durationMs
                                    1f at 0
                                    1.18f at tSquash using FastOutSlowInEasing
                                    0.90f at tLeap using FastOutSlowInEasing
                                    1.04f at tSettleSquash using FastOutSlowInEasing
                                    1f at durationMs using FastOutSlowInEasing
                                },
                            )
                        }
                        launch {
                            scaleY.animateTo(
                                targetValue = 1f,
                                animationSpec = keyframes {
                                    durationMillis = durationMs
                                    1f at 0
                                    0.84f at tSquash using FastOutSlowInEasing
                                    1.16f at tLeap using FastOutSlowInEasing
                                    0.96f at tSettleSquash using FastOutSlowInEasing
                                    1f at durationMs using FastOutSlowInEasing
                                },
                            )
                        }
                        launch {
                            rotationZ.animateTo(
                                targetValue = 0f,
                                animationSpec = keyframes {
                                    durationMillis = durationMs
                                    0f at 0
                                    0f at tSquash
                                    -6f at tLeap using FastOutSlowInEasing
                                    6f at tPeak using FastOutSlowInEasing
                                    0f at durationMs using FastOutSlowInEasing
                                },
                            )
                        }
                    }
                }
            }

            if (preset == "spin") {
                rotationY.snapTo(0f)
            }
        }

        Box(
            modifier = Modifier
                .graphicsLayer {
                    translationX = offsetX.value * density
                    translationY = offsetY.value * density
                    this.scaleX = scaleX.value
                    this.scaleY = scaleY.value
                    this.rotationZ = rotationZ.value
                    this.rotationY = rotationY.value
                    this.cameraDistance = 12f * density
                }
                .then(modifier),
        ) {
            CompositionLocalProvider(
                LocalFyreBoxScope provides this,
                LocalFyreRowScope provides null,
                LocalFyreColumnScope provides null,
            ) {
                for (child in node.renderableNonTemplateChildren()) {
                    key(child.id) { NodeView(child) }
                }
            }
        }
    }

    @Composable
    private fun RenderPhaseAnimator(
        node: FyreNode,
        modifier: Modifier,
    ) {
        val reducedMotion = LocalFyreReducedMotion.current
        val mode = (node.attributeValue("mode") ?: "pulse").trim().lowercase()
        val playing = node.boolAttribute("playing", default = true) && !reducedMotion
        val durationMs = (node.intAttribute("durationMillis") ?: 1_600).coerceIn(200, 10_000)

        val phaseState: State<Float> = if (playing) {
            val infiniteTransition = rememberInfiniteTransition(label = "FyrePhase-${node.id}")
            infiniteTransition.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = durationMs, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart,
                ),
                label = "FyrePhaseProgress-${node.id}",
            )
        } else {
            remember { mutableFloatStateOf(0f) }
        }

        val activeWeightState = animateFloatAsState(
            targetValue = if (playing) 1f else 0f,
            animationSpec = tween(durationMillis = if (reducedMotion) 0 else 240, easing = FastOutSlowInEasing),
            label = "FyrePhaseWeight-${node.id}",
        )

        Box(
            modifier = Modifier
                .graphicsLayer {
                    val w = activeWeightState.value
                    if (w <= 0f) return@graphicsLayer
                    val t = phaseState.value
                    val angle = t * (2.0 * PI).toFloat()
                    val s = sin(angle)
                    val c = cos(angle)
                    val wave01 = (1f - c) * 0.5f

                    when (mode) {
                        "orbit" -> {
                            val radiusPx = 12f * density
                            translationX = c * radiusPx * w
                            translationY = s * radiusPx * w
                            rotationZ = t * 360f * w
                        }

                        "breathe" -> {
                            val sc = 1f + (0.06f * wave01 * w)
                            scaleX = sc
                            scaleY = sc
                            rotationZ = 3.5f * s * w
                        }

                        "wave" -> {
                            translationY = -10f * density * s * w
                        }

                        else -> {
                            // "pulse"
                            val sc = 1f + (0.08f * s * w)
                            scaleX = sc
                            scaleY = sc
                            alpha = (1f - (0.28f * wave01 * w)).coerceIn(0f, 1f)
                        }
                    }
                }
                .then(modifier),
        ) {
            CompositionLocalProvider(
                LocalFyreBoxScope provides this,
                LocalFyreRowScope provides null,
                LocalFyreColumnScope provides null,
            ) {
                for (child in node.renderableNonTemplateChildren()) {
                    key(child.id) { NodeView(child) }
                }
            }
        }
    }

    @Composable
    private fun RenderAnimatedCounter(
        node: FyreNode,
        modifier: Modifier,
        resolvedStyle: FyreResolvedStyle,
    ) {
        val engine = LocalFyreEngine.current
        val session = LocalFyreSession.current
        val reducedMotion = LocalFyreReducedMotion.current
        val fontRevision = engine?.fontRegistry?.fontRevision ?: 0L

        val displayValue = node.attributeValue("value") ?: node.textContent
        val durationMs = if (reducedMotion) 0 else (node.intAttribute("durationMillis") ?: 240).coerceIn(0, 5_000)

        val overrides = resolvedStyle.textStyle
        val fontSize = overrides.fontSize
            ?: parseSpString(node.attributeValue("fontSize"))
            ?: 32.sp
        val fontWeight = overrides.fontWeight
            ?: parseFontWeightName(node.attributeValue("fontWeight"))
            ?: FontWeight.Bold
        val fontStyle = overrides.fontStyle
            ?: parseFontStyleName(node.attributeValue("fontStyle"))
        val textColor = overrides.color
            ?: parseColorString(node.attributeValue("color"))
            ?: Color.Unspecified
        val familyName = overrides.fontFamilyName ?: node.attributeValue("fontFamily")
        val resolvedFontFamily = remember(familyName, fontWeight, fontStyle, fontRevision, engine) {
            TextAndMediaViews.resolveFontFamily(
                name = familyName,
                weight = fontWeight,
                style = fontStyle,
                engine = engine,
            )
        }
        val counterTextStyle = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")

        SideEffect {
            session?.geometry?.updateRenderedText(node.id, displayValue)
        }

        AnimatedContent(
            targetState = displayValue,
            modifier = modifier,
            transitionSpec = {
                if (reducedMotion) {
                    EnterTransition.None.togetherWith(ExitTransition.None).using(SizeTransform(clip = false))
                } else {
                    val oldNum = extractNumericValue(initialState)
                    val newNum = extractNumericValue(targetState)
                    val isIncrement = if (oldNum != null && newNum != null) {
                        newNum >= oldNum
                    } else {
                        targetState >= initialState
                    }
                    val slideSpec = tween<IntOffset>(durationMillis = durationMs)
                    val fadeSpec = tween<Float>(durationMillis = durationMs)
                    val contentTransform = if (isIncrement) {
                        (slideInVertically(animationSpec = slideSpec) { height -> height } + fadeIn(animationSpec = fadeSpec))
                            .togetherWith(
                                slideOutVertically(animationSpec = slideSpec) { height -> -height } + fadeOut(animationSpec = fadeSpec),
                            )
                    } else {
                        (slideInVertically(animationSpec = slideSpec) { height -> -height } + fadeIn(animationSpec = fadeSpec))
                            .togetherWith(
                                slideOutVertically(animationSpec = slideSpec) { height -> height } + fadeOut(animationSpec = fadeSpec),
                            )
                    }
                    contentTransform.using(SizeTransform(clip = false))
                }
            },
            label = "FyreAnimatedCounter-${node.id}",
        ) { targetText ->
            Text(
                text = targetText,
                color = textColor,
                fontSize = fontSize,
                fontStyle = fontStyle,
                fontWeight = fontWeight,
                fontFamily = resolvedFontFamily,
                letterSpacing = overrides.letterSpacing ?: androidx.compose.ui.unit.TextUnit.Unspecified,
                textDecoration = overrides.textDecoration,
                style = counterTextStyle,
            )
        }
    }

    @Composable
    private fun rememberAnimatedFloat(
        targetValue: Float,
        specConfig: FyreAnimationSpecConfig,
        reducedMotion: Boolean = false,
    ): State<Float> {
        val animatable = remember { Animatable(targetValue) }
        LaunchedEffect(targetValue, specConfig, reducedMotion) {
            if (animatable.targetValue != targetValue || animatable.value != targetValue) {
                if (reducedMotion) {
                    animatable.snapTo(targetValue)
                } else {
                    if (specConfig.isSpring && specConfig.delayMillis > 0) {
                        delay(specConfig.delayMillis.toLong())
                    }
                    animatable.animateTo(
                        targetValue = targetValue,
                        animationSpec = specConfig.toFloatSpec(),
                    )
                }
            }
        }
        return animatable.asState()
    }

    @Composable
    private fun rememberAnimatedColor(
        targetValue: Color,
        specConfig: FyreAnimationSpecConfig,
        reducedMotion: Boolean = false,
    ): State<Color> {
        val animatable = remember { ColorAnimatable(targetValue) }
        LaunchedEffect(targetValue, specConfig, reducedMotion) {
            if (animatable.targetValue != targetValue || animatable.value != targetValue) {
                if (reducedMotion) {
                    animatable.snapTo(targetValue)
                } else {
                    if (specConfig.isSpring && specConfig.delayMillis > 0) {
                        delay(specConfig.delayMillis.toLong())
                    }
                    animatable.animateTo(
                        targetValue = targetValue,
                        animationSpec = specConfig.toColorSpec(),
                    )
                }
            }
        }
        return animatable.asState()
    }

    internal data class FyreAnimationSpecConfig(
        val kind: Kind,
        val durationMillis: Int = 300,
        val delayMillis: Int = 0,
        val dampingRatio: Float = Spring.DampingRatioNoBouncy,
        val stiffness: Float = Spring.StiffnessMediumLow,
        val bezierX1: Float = 0.22f,
        val bezierY1: Float = 1.0f,
        val bezierX2: Float = 0.36f,
        val bezierY2: Float = 1.0f,
    ) {
        enum class Kind {
            DEFAULT_TWEEN,
            LINEAR,
            BEZIER,
            SPRING,
        }

        val isSpring: Boolean
            get() = kind == Kind.SPRING

        fun toFloatSpec(): FiniteAnimationSpec<Float> = when (kind) {
            Kind.LINEAR -> tween(durationMillis = durationMillis, delayMillis = delayMillis, easing = LinearEasing)
            Kind.BEZIER -> tween(
                durationMillis = durationMillis,
                delayMillis = delayMillis,
                easing = CubicBezierEasing(bezierX1, bezierY1, bezierX2, bezierY2),
            )

            Kind.SPRING -> spring(dampingRatio = dampingRatio, stiffness = stiffness)
            Kind.DEFAULT_TWEEN -> tween(
                durationMillis = durationMillis,
                delayMillis = delayMillis,
                easing = FastOutSlowInEasing,
            )
        }

        fun toColorSpec(): FiniteAnimationSpec<Color> = when (kind) {
            Kind.LINEAR -> tween(durationMillis = durationMillis, delayMillis = delayMillis, easing = LinearEasing)
            Kind.BEZIER -> tween(
                durationMillis = durationMillis,
                delayMillis = delayMillis,
                easing = CubicBezierEasing(bezierX1, bezierY1, bezierX2, bezierY2),
            )

            Kind.SPRING -> spring(dampingRatio = dampingRatio, stiffness = stiffness)
            Kind.DEFAULT_TWEEN -> tween(
                durationMillis = durationMillis,
                delayMillis = delayMillis,
                easing = FastOutSlowInEasing,
            )
        }
    }

    internal fun parseAnimationSpecConfig(
        raw: String?,
        durationMillis: Int,
        delayMillis: Int,
    ): FyreAnimationSpecConfig {
        val trimmed = raw?.trim()?.lowercase()
        if (trimmed.isNullOrEmpty()) {
            return FyreAnimationSpecConfig(
                kind = FyreAnimationSpecConfig.Kind.DEFAULT_TWEEN,
                durationMillis = durationMillis,
                delayMillis = delayMillis,
            )
        }

        if (trimmed.startsWith("bezier(") && trimmed.endsWith(")")) {
            val parts = trimmed.substringAfter('(').substringBeforeLast(')')
                .split(',')
                .mapNotNull { LocalVMLParser.parseFiniteDouble(it)?.toFloat() }
            return if (parts.size == 4) {
                FyreAnimationSpecConfig(
                    kind = FyreAnimationSpecConfig.Kind.BEZIER,
                    durationMillis = durationMillis,
                    delayMillis = delayMillis,
                    bezierX1 = parts[0].coerceIn(0f, 1f),
                    bezierY1 = parts[1],
                    bezierX2 = parts[2].coerceIn(0f, 1f),
                    bezierY2 = parts[3],
                )
            } else {
                FyreAnimationSpecConfig(
                    kind = FyreAnimationSpecConfig.Kind.BEZIER,
                    durationMillis = durationMillis,
                    delayMillis = delayMillis,
                )
            }
        }

        if (trimmed.startsWith("spring(") && trimmed.endsWith(")")) {
            val parts = trimmed.substringAfter('(').substringBeforeLast(')')
                .split(',')
                .mapNotNull { LocalVMLParser.parseFiniteDouble(it)?.toFloat() }
            val damping = parts.getOrNull(0)?.coerceIn(0.05f, 2.0f) ?: Spring.DampingRatioMediumBouncy
            val stiffness = parts.getOrNull(1)?.coerceIn(1f, 100_000f) ?: Spring.StiffnessMedium
            return FyreAnimationSpecConfig(
                kind = FyreAnimationSpecConfig.Kind.SPRING,
                durationMillis = durationMillis,
                delayMillis = delayMillis,
                dampingRatio = damping,
                stiffness = stiffness,
            )
        }

        return when (trimmed) {
            "linear" -> FyreAnimationSpecConfig(
                kind = FyreAnimationSpecConfig.Kind.LINEAR,
                durationMillis = durationMillis,
                delayMillis = delayMillis,
            )

            "bezier" -> FyreAnimationSpecConfig(
                kind = FyreAnimationSpecConfig.Kind.BEZIER,
                durationMillis = durationMillis,
                delayMillis = delayMillis,
            )

            "smooth" -> FyreAnimationSpecConfig(
                kind = FyreAnimationSpecConfig.Kind.SPRING,
                durationMillis = durationMillis,
                delayMillis = delayMillis,
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMediumLow,
            )

            "bouncy", "spring" -> FyreAnimationSpecConfig(
                kind = FyreAnimationSpecConfig.Kind.SPRING,
                durationMillis = durationMillis,
                delayMillis = delayMillis,
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessLow,
            )

            "underdamped" -> FyreAnimationSpecConfig(
                kind = FyreAnimationSpecConfig.Kind.SPRING,
                durationMillis = durationMillis,
                delayMillis = delayMillis,
                dampingRatio = 0.28f,
                stiffness = 125f,
            )

            else -> FyreAnimationSpecConfig(
                kind = FyreAnimationSpecConfig.Kind.DEFAULT_TWEEN,
                durationMillis = durationMillis,
                delayMillis = delayMillis,
            )
        }
    }

    internal fun extractNumericValue(raw: String): Double? {
        val cleaned = buildString(raw.length) {
            var seenDigit = false
            var seenDot = false
            var seenSign = false
            for (ch in raw) {
                when {
                    ch in '0'..'9' -> {
                        append(ch)
                        seenDigit = true
                    }

                    ch == '.' && !seenDot -> {
                        append(ch)
                        seenDot = true
                    }

                    (ch == '-' || ch == '+') && !seenDigit && !seenSign -> {
                        append(ch)
                        seenSign = true
                    }
                }
            }
        }
        return cleaned.toDoubleOrNull()?.takeIf { it.isFinite() }
    }

    private fun parseDegreesAttribute(raw: String?): Float? {
        val trimmed = raw?.trim() ?: return null
        if (trimmed.isEmpty()) return null
        val cleaned = if (trimmed.endsWith("deg", ignoreCase = true)) {
            trimmed.dropLast(3)
        } else {
            trimmed
        }
        return LocalVMLParser.parseFiniteDouble(cleaned)?.toFloat()
    }

    private fun parseEnterTransition(raw: String?, durationMs: Int): EnterTransition {
        val spec = tween<Float>(durationMs)
        return when (raw?.trim()?.lowercase()) {
            "fade" -> fadeIn(spec)
            "scale" -> fadeIn(spec) + scaleIn(spec, initialScale = 0.9f)
            "slidevertically", "slide_vertically" -> fadeIn(spec) + slideInVertically(tween(durationMs)) { it / 2 }
            "slidehorizontally", "slide_horizontally" -> fadeIn(spec) + slideInHorizontally(tween(durationMs)) { it / 2 }
            "expandvertically", "expand_vertically" -> fadeIn(spec) + expandVertically(tween(durationMs))
            else -> fadeIn(spec) + expandVertically(tween(durationMs))
        }
    }

    private fun parseExitTransition(raw: String?, durationMs: Int): ExitTransition {
        val spec = tween<Float>(durationMs)
        return when (raw?.trim()?.lowercase()) {
            "fade" -> fadeOut(spec)
            "scale" -> fadeOut(spec) + scaleOut(spec, targetScale = 0.9f)
            "slidevertically", "slide_vertically" -> fadeOut(spec) + slideOutVertically(tween(durationMs)) { it / 2 }
            "slidehorizontally", "slide_horizontally" -> fadeOut(spec) + slideOutHorizontally(tween(durationMs)) { it / 2 }
            "shrinkvertically", "shrink_vertically" -> fadeOut(spec) + shrinkVertically(tween(durationMs))
            else -> fadeOut(spec) + shrinkVertically(tween(durationMs))
        }
    }
}
