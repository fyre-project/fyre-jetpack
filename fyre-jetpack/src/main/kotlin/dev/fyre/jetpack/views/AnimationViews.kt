package dev.fyre.jetpack.views

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.fyre.jetpack.core.FyreNode
import dev.fyre.jetpack.core.NodeView
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseColorString
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseDpString
import dev.fyre.jetpack.registry.FyreElementRegistry

/**
 * Declarative Compose animation views (`AnimatedVisibility`, `Crossfade`, `AnimatedContent`)
 * and smooth animated state modifier helpers (`animateFloatAsState`, `animateColorAsState`,
 * `animateDpAsState`).
 */
object AnimationViews {

    fun register(registry: FyreElementRegistry) {
        registry.registerElement("AnimatedVisibility") { node, modifier, _ ->
            val visible = node.boolAttribute("visible", default = true)
            val durationMs = (node.intAttribute("durationMillis") ?: 250).coerceIn(0, 5_000)
            val enter = parseEnterTransition(node.attributeValue("enter"), durationMs)
            val exit = parseExitTransition(node.attributeValue("exit"), durationMs)

            AnimatedVisibility(
                visible = visible,
                modifier = modifier,
                enter = enter,
                exit = exit,
            ) {
                Box {
                    for (child in node.renderableNonTemplateChildren()) {
                        key(child.id) { NodeView(child) }
                    }
                }
            }
        }

        registry.registerElement("Crossfade") { node, modifier, _ ->
            val targetState = node.attributeValue("targetState") ?: ""
            val durationMs = (node.intAttribute("durationMillis") ?: 250).coerceIn(0, 5_000)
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

        registry.registerElement("AnimatedContent") { node, modifier, _ ->
            val targetState = node.attributeValue("targetState") ?: ""
            val durationMs = (node.intAttribute("durationMillis") ?: 250).coerceIn(0, 5_000)
            val kids = node.renderableNonTemplateChildren()

            AnimatedContent(
                targetState = targetState,
                modifier = modifier,
                transitionSpec = {
                    (fadeIn(tween(durationMs)) + scaleIn(tween(durationMs), initialScale = 0.96f))
                        .togetherWith(fadeOut(tween(durationMs)))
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

        registry.registerElement("AnimatedBox") { node, modifier, _ ->
            val animatedMod = applySmoothAnimatedAttributes(node, modifier)
            Box(modifier = animatedMod) {
                for (child in node.renderableNonTemplateChildren()) {
                    key(child.id) { NodeView(child) }
                }
            }
        }
    }

    /**
     * Smoothly animates `alpha`, `backgroundColor`, and `padding` attributes using Compose's
     * [animateFloatAsState], [animateColorAsState], and [animateDpAsState].
     */
    @Composable
    fun applySmoothAnimatedAttributes(node: FyreNode, baseModifier: Modifier): Modifier {
        val durationMs = (node.intAttribute("durationMillis") ?: 250).coerceIn(0, 5_000)
        var mod = baseModifier

        val targetAlpha = node.doubleAttribute("alpha")?.toFloat()?.coerceIn(0f, 1f)
        if (targetAlpha != null) {
            val animAlpha by animateFloatAsState(
                targetValue = targetAlpha,
                animationSpec = tween(durationMs),
                label = "FyreAnimAlpha-${node.id}",
            )
            mod = mod.alpha(animAlpha)
        }

        val targetColor = parseColorString(node.attributeValue("backgroundColor") ?: node.attributeValue("color"))
        if (targetColor != null) {
            val animColor: Color by animateColorAsState(
                targetValue = targetColor,
                animationSpec = tween(durationMs),
                label = "FyreAnimColor-${node.id}",
            )
            mod = mod.background(animColor)
        }

        val targetPadding = parseDpString(node.attributeValue("padding"))
        if (targetPadding != null && targetPadding >= 0.dp) {
            val animPadding: Dp by animateDpAsState(
                targetValue = targetPadding,
                animationSpec = tween(durationMs),
                label = "FyreAnimPadding-${node.id}",
            )
            mod = mod.padding(animPadding)
        }

        return mod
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
