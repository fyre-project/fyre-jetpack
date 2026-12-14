package dev.fyre.jetpack.views

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowColumn
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.BottomAppBarDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeFloatingActionButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumTopAppBar
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.contentColorFor
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.fyre.bridge.FyreControlState
import dev.fyre.bridge.FyreScrollAnchor
import dev.fyre.bridge.FyreScrollMetrics
import dev.fyre.jetpack.core.ApplyResolvedTextStyle
import dev.fyre.jetpack.core.FyreDiagnostics
import dev.fyre.jetpack.core.FyreNode
import dev.fyre.jetpack.core.FyreScrollCommand
import dev.fyre.jetpack.core.FyreUrlContext
import dev.fyre.jetpack.core.LocalFyreBoxScope
import dev.fyre.jetpack.core.LocalFyreColumnScope
import dev.fyre.jetpack.core.LocalFyreIsFrozenSnapshot
import dev.fyre.jetpack.core.LocalFyreReducedMotion
import dev.fyre.jetpack.core.LocalFyreRowScope
import dev.fyre.jetpack.core.LocalFyreSession
import dev.fyre.jetpack.core.NodeView
import dev.fyre.jetpack.core.SafeAttributes
import dev.fyre.jetpack.modifiers.FyreResolvedStyle
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseAlignment
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseColorString
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseDpString
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseHorizontalAlignment
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseHorizontalArrangement
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseShapeString
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseVerticalAlignment
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseVerticalArrangement
import dev.fyre.jetpack.registry.FyreElementRegistry
import kotlin.math.roundToInt

/** Material 3 and Foundation layout container views for Jetpack Compose VML. */
object LayoutViews {

    private enum class TopBarVariant { SMALL, CENTERED, MEDIUM, LARGE }

    @OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
    fun register(registry: FyreElementRegistry) {
        registry.registerElement("Column") { node, modifier, _ ->
            val vArr = parseVerticalArrangement(
                raw = node.attributeValue("verticalArrangement"),
                spacingAttr = node.attributeValue("spacing"),
            )
            val hAlign = parseHorizontalAlignment(node.attributeValue("horizontalAlignment"))
                ?: Alignment.Start
            Column(
                modifier = modifier,
                verticalArrangement = vArr,
                horizontalAlignment = hAlign,
            ) {
                CompositionLocalProvider(
                    LocalFyreColumnScope provides this,
                    LocalFyreRowScope provides null,
                    LocalFyreBoxScope provides null,
                ) {
                    RenderChildren(node)
                }
            }
        }

        registry.registerElement("Row") { node, modifier, _ ->
            val hArr = parseHorizontalArrangement(
                raw = node.attributeValue("horizontalArrangement"),
                spacingAttr = node.attributeValue("spacing"),
            )
            val vAlign = parseVerticalAlignment(node.attributeValue("verticalAlignment"))
                ?: Alignment.Top
            Row(
                modifier = modifier,
                horizontalArrangement = hArr,
                verticalAlignment = vAlign,
            ) {
                CompositionLocalProvider(
                    LocalFyreRowScope provides this,
                    LocalFyreColumnScope provides null,
                    LocalFyreBoxScope provides null,
                ) {
                    RenderChildren(node)
                }
            }
        }

        registry.registerElement("Box") { node, modifier, _ ->
            val align = parseAlignment(node.attributeValue("contentAlignment")) ?: Alignment.TopStart
            val propagate = node.boolAttribute("propagateMinConstraints", default = false)
            Box(
                modifier = modifier,
                contentAlignment = align,
                propagateMinConstraints = propagate,
            ) {
                CompositionLocalProvider(
                    LocalFyreBoxScope provides this,
                    LocalFyreRowScope provides null,
                    LocalFyreColumnScope provides null,
                ) {
                    RenderChildren(node)
                }
            }
        }

        registry.registerElement("ScrollView") { node, modifier, _ ->
            RenderScrollView(node = node, modifier = modifier)
        }

        registry.registerElement("Link") { node, modifier, resolvedStyle ->
            RenderLink(node = node, modifier = modifier, resolvedStyle = resolvedStyle)
        }

        registry.registerElement("NavigationLink") { node, modifier, resolvedStyle ->
            RenderNavigationLink(node = node, modifier = modifier, resolvedStyle = resolvedStyle)
        }

        registry.registerElement("DisclosureGroup") { node, modifier, resolvedStyle ->
            RenderDisclosureGroup(node = node, modifier = modifier, resolvedStyle = resolvedStyle)
        }

        registry.registerElement("ContentUnavailableView") { node, modifier, resolvedStyle ->
            RenderContentUnavailableView(node = node, modifier = modifier, resolvedStyle = resolvedStyle)
        }

        registry.registerElement("Spacer") { node, modifier, _ ->
            var spacerMod = modifier
            parseDpString(node.attributeValue("size"))?.takeIf { it >= 0.dp }?.let { spacerMod = spacerMod.size(it) }
            parseDpString(node.attributeValue("width"))?.takeIf { it >= 0.dp }?.let { spacerMod = spacerMod.width(it) }
            parseDpString(node.attributeValue("height"))?.takeIf { it >= 0.dp }?.let { spacerMod = spacerMod.height(it) }
            Spacer(modifier = spacerMod)
        }

        registry.registerElement("FlowRow") { node, modifier, _ ->
            val hArr = parseHorizontalArrangement(
                raw = node.attributeValue("horizontalArrangement"),
                spacingAttr = node.attributeValue("spacing"),
            )
            val vArr = parseVerticalArrangement(
                raw = node.attributeValue("verticalArrangement"),
                spacingAttr = node.attributeValue("verticalSpacing") ?: node.attributeValue("spacing"),
            )
            val maxItems = node.intAttribute("maxItemsInEachRow")?.coerceAtLeast(1) ?: Int.MAX_VALUE
            val maxLines = node.intAttribute("maxLines")?.coerceAtLeast(1) ?: Int.MAX_VALUE
            FlowRow(
                modifier = modifier,
                horizontalArrangement = hArr,
                verticalArrangement = vArr,
                maxItemsInEachRow = maxItems,
                maxLines = maxLines,
            ) {
                CompositionLocalProvider(
                    LocalFyreRowScope provides this,
                    LocalFyreColumnScope provides null,
                    LocalFyreBoxScope provides null,
                ) {
                    RenderChildren(node)
                }
            }
        }

        registry.registerElement("FlowColumn") { node, modifier, _ ->
            val vArr = parseVerticalArrangement(
                raw = node.attributeValue("verticalArrangement"),
                spacingAttr = node.attributeValue("spacing"),
            )
            val hArr = parseHorizontalArrangement(
                raw = node.attributeValue("horizontalArrangement"),
                spacingAttr = node.attributeValue("horizontalSpacing") ?: node.attributeValue("spacing"),
            )
            val maxItems = node.intAttribute("maxItemsInEachColumn")?.coerceAtLeast(1) ?: Int.MAX_VALUE
            val maxLines = node.intAttribute("maxLines")?.coerceAtLeast(1) ?: Int.MAX_VALUE
            FlowColumn(
                modifier = modifier,
                verticalArrangement = vArr,
                horizontalArrangement = hArr,
                maxItemsInEachColumn = maxItems,
                maxLines = maxLines,
            ) {
                CompositionLocalProvider(
                    LocalFyreColumnScope provides this,
                    LocalFyreRowScope provides null,
                    LocalFyreBoxScope provides null,
                ) {
                    RenderChildren(node)
                }
            }
        }

        registry.registerElement("Surface") { node, modifier, resolvedStyle ->
            val containerColor = resolvedStyle.containerColor
                ?: parseColorString(node.attributeValue("color") ?: node.attributeValue("containerColor"))
                ?: MaterialTheme.colorScheme.surface
            val contentColor = resolvedStyle.contentColor
                ?: parseColorString(node.attributeValue("contentColor"))
                ?: resolveContrastContentColor(containerColor)
            val shape = resolvedStyle.shape
                ?: parseShapeString(node.attributeValue("shape"))
                ?: MaterialTheme.shapes.medium
            val tonalElev = resolvedStyle.tonalElevation
                ?: parseDpString(node.attributeValue("tonalElevation"))
                ?: 0.dp
            val shadowElev = resolvedStyle.shadowElevation
                ?: parseDpString(node.attributeValue("shadowElevation"))
                ?: 0.dp
            val borderWidth = parseDpString(node.attributeValue("borderWidth"))
            val borderColor = parseColorString(node.attributeValue("borderColor"))
            val border = if (borderWidth != null && borderColor != null) {
                BorderStroke(borderWidth, borderColor)
            } else {
                null
            }
            Surface(
                modifier = modifier,
                shape = shape,
                color = containerColor,
                contentColor = contentColor,
                tonalElevation = tonalElev,
                shadowElevation = shadowElev,
                border = border,
            ) {
                RenderChildrenInBox(node)
            }
        }

        registry.registerElement("Card") { node, modifier, resolvedStyle ->
            val containerColor = resolvedStyle.containerColor
                ?: parseColorString(node.attributeValue("containerColor") ?: node.attributeValue("color"))
            val explicitContentColor = resolvedStyle.contentColor
                ?: parseColorString(node.attributeValue("contentColor"))
            val effectiveContentColor = explicitContentColor
                ?: containerColor?.let { resolveContrastContentColor(it) }
            val shape = resolvedStyle.shape
                ?: parseShapeString(node.attributeValue("shape"))
                ?: CardDefaults.shape
            val colors = if (containerColor != null || effectiveContentColor != null) {
                CardDefaults.cardColors(
                    containerColor = containerColor ?: Color.Unspecified,
                    contentColor = effectiveContentColor ?: Color.Unspecified,
                )
            } else {
                CardDefaults.cardColors()
            }
            val elevDp = resolvedStyle.shadowElevation ?: parseDpString(node.attributeValue("elevation"))
            val elevation = if (elevDp != null) {
                CardDefaults.cardElevation(defaultElevation = elevDp)
            } else {
                CardDefaults.cardElevation()
            }
            Card(
                modifier = modifier,
                shape = shape,
                colors = colors,
                elevation = elevation,
            ) {
                CompositionLocalProvider(
                    LocalFyreColumnScope provides this,
                    LocalFyreRowScope provides null,
                    LocalFyreBoxScope provides null,
                ) {
                    RenderChildren(node)
                }
            }
        }

        registry.registerElement("ElevatedCard") { node, modifier, resolvedStyle ->
            val containerColor = resolvedStyle.containerColor
                ?: parseColorString(node.attributeValue("containerColor") ?: node.attributeValue("color"))
            val explicitContentColor = resolvedStyle.contentColor
                ?: parseColorString(node.attributeValue("contentColor"))
            val effectiveContentColor = explicitContentColor
                ?: containerColor?.let { resolveContrastContentColor(it) }
            val shape = resolvedStyle.shape
                ?: parseShapeString(node.attributeValue("shape"))
                ?: CardDefaults.elevatedShape
            val colors = if (containerColor != null || effectiveContentColor != null) {
                CardDefaults.elevatedCardColors(
                    containerColor = containerColor ?: Color.Unspecified,
                    contentColor = effectiveContentColor ?: Color.Unspecified,
                )
            } else {
                CardDefaults.elevatedCardColors()
            }
            val elevDp = resolvedStyle.shadowElevation ?: parseDpString(node.attributeValue("elevation"))
            val elevation = if (elevDp != null) {
                CardDefaults.elevatedCardElevation(defaultElevation = elevDp)
            } else {
                CardDefaults.elevatedCardElevation()
            }
            ElevatedCard(
                modifier = modifier,
                shape = shape,
                colors = colors,
                elevation = elevation,
            ) {
                CompositionLocalProvider(
                    LocalFyreColumnScope provides this,
                    LocalFyreRowScope provides null,
                    LocalFyreBoxScope provides null,
                ) {
                    RenderChildren(node)
                }
            }
        }

        registry.registerElement("OutlinedCard") { node, modifier, resolvedStyle ->
            val containerColor = resolvedStyle.containerColor
                ?: parseColorString(node.attributeValue("containerColor") ?: node.attributeValue("color"))
            val explicitContentColor = resolvedStyle.contentColor
                ?: parseColorString(node.attributeValue("contentColor"))
            val effectiveContentColor = explicitContentColor
                ?: containerColor?.let { resolveContrastContentColor(it) }
            val shape = resolvedStyle.shape
                ?: parseShapeString(node.attributeValue("shape"))
                ?: CardDefaults.outlinedShape
            val colors = if (containerColor != null || effectiveContentColor != null) {
                CardDefaults.outlinedCardColors(
                    containerColor = containerColor ?: Color.Unspecified,
                    contentColor = effectiveContentColor ?: Color.Unspecified,
                )
            } else {
                CardDefaults.outlinedCardColors()
            }
            val borderWidth = parseDpString(node.attributeValue("borderWidth")) ?: 1.dp
            val borderColor = parseColorString(node.attributeValue("borderColor"))
            val border = if (borderColor != null) {
                BorderStroke(borderWidth, borderColor)
            } else {
                CardDefaults.outlinedCardBorder()
            }
            OutlinedCard(
                modifier = modifier,
                shape = shape,
                colors = colors,
                border = border,
            ) {
                CompositionLocalProvider(
                    LocalFyreColumnScope provides this,
                    LocalFyreRowScope provides null,
                    LocalFyreBoxScope provides null,
                ) {
                    RenderChildren(node)
                }
            }
        }

        registry.registerElement("HorizontalDivider") { node, modifier, resolvedStyle ->
            val thickness = parseDpString(node.attributeValue("thickness")) ?: 1.dp
            val color = resolvedStyle.textStyle.color
                ?: parseColorString(node.attributeValue("color"))
                ?: MaterialTheme.colorScheme.outlineVariant
            HorizontalDivider(modifier = modifier, thickness = thickness, color = color)
        }

        registry.registerElement("VerticalDivider") { node, modifier, resolvedStyle ->
            val thickness = parseDpString(node.attributeValue("thickness")) ?: 1.dp
            val color = resolvedStyle.textStyle.color
                ?: parseColorString(node.attributeValue("color"))
                ?: MaterialTheme.colorScheme.outlineVariant
            VerticalDivider(modifier = modifier, thickness = thickness, color = color)
        }

        registry.registerElement("Scaffold") { node, modifier, resolvedStyle ->
            val topBarSlot = node.templateChild("topBar")
            val bottomBarSlot = node.templateChild("bottomBar")
            val fabSlot = node.templateChild("floatingActionButton")
            val containerColor = resolvedStyle.containerColor
                ?: parseColorString(node.attributeValue("containerColor"))
                ?: MaterialTheme.colorScheme.background
            val contentColor = resolvedStyle.contentColor
                ?: parseColorString(node.attributeValue("contentColor"))
                ?: resolveContrastContentColor(containerColor)

            Scaffold(
                modifier = modifier,
                containerColor = containerColor,
                contentColor = contentColor,
                topBar = { ClearLayoutScopes { topBarSlot?.let { NodeView(it) } } },
                bottomBar = { ClearLayoutScopes { bottomBarSlot?.let { NodeView(it) } } },
                floatingActionButton = { ClearLayoutScopes { fabSlot?.let { NodeView(it) } } },
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    CompositionLocalProvider(
                        LocalFyreBoxScope provides this,
                        LocalFyreRowScope provides null,
                        LocalFyreColumnScope provides null,
                    ) {
                        RenderChildren(node)
                    }
                }
            }
        }

        registry.registerElement("TopAppBar") { node, modifier, resolvedStyle ->
            RenderTopAppBar(node = node, modifier = modifier, resolvedStyle = resolvedStyle, variant = TopBarVariant.SMALL)
        }

        registry.registerElement("CenterAlignedTopAppBar") { node, modifier, resolvedStyle ->
            RenderTopAppBar(node = node, modifier = modifier, resolvedStyle = resolvedStyle, variant = TopBarVariant.CENTERED)
        }

        registry.registerElement("MediumTopAppBar") { node, modifier, resolvedStyle ->
            RenderTopAppBar(node = node, modifier = modifier, resolvedStyle = resolvedStyle, variant = TopBarVariant.MEDIUM)
        }

        registry.registerElement("LargeTopAppBar") { node, modifier, resolvedStyle ->
            RenderTopAppBar(node = node, modifier = modifier, resolvedStyle = resolvedStyle, variant = TopBarVariant.LARGE)
        }

        registry.registerElement("BottomAppBar") { node, modifier, resolvedStyle ->
            val containerColor = resolvedStyle.containerColor
                ?: parseColorString(node.attributeValue("containerColor"))
                ?: BottomAppBarDefaults.containerColor
            val contentColor = resolvedStyle.contentColor
                ?: parseColorString(node.attributeValue("contentColor"))
                ?: resolveContrastContentColor(containerColor)
            val tonalElev = resolvedStyle.tonalElevation
                ?: parseDpString(node.attributeValue("tonalElevation"))
                ?: BottomAppBarDefaults.ContainerElevation
            val fabSlot = node.templateChild("floatingActionButton")

            BottomAppBar(
                actions = {
                    CompositionLocalProvider(
                        LocalFyreRowScope provides this,
                        LocalFyreColumnScope provides null,
                        LocalFyreBoxScope provides null,
                    ) {
                        RenderChildren(node)
                    }
                },
                modifier = modifier,
                floatingActionButton = fabSlot?.let { slot -> { ClearLayoutScopes { NodeView(slot) } } },
                containerColor = containerColor,
                contentColor = contentColor,
                tonalElevation = tonalElev,
            )
        }

        registry.registerElement("NavigationBar") { node, modifier, resolvedStyle ->
            val containerColor = resolvedStyle.containerColor
                ?: parseColorString(node.attributeValue("containerColor"))
                ?: MaterialTheme.colorScheme.surfaceContainer
            val contentColor = resolvedStyle.contentColor
                ?: parseColorString(node.attributeValue("contentColor"))
                ?: resolveContrastContentColor(containerColor)
            val tonalElev = resolvedStyle.tonalElevation
                ?: parseDpString(node.attributeValue("tonalElevation"))
                ?: 3.dp
            NavigationBar(
                modifier = modifier,
                containerColor = containerColor,
                contentColor = contentColor,
                tonalElevation = tonalElev,
            ) {
                CompositionLocalProvider(
                    LocalFyreRowScope provides this,
                    LocalFyreColumnScope provides null,
                    LocalFyreBoxScope provides null,
                ) {
                    RenderChildren(node)
                }
            }
        }

        registry.registerElement("NavigationBarItem") { node, modifier, _ ->
            val rowScope = LocalFyreRowScope.current
            if (rowScope == null) {
                FyreDiagnostics.missingEnvironment(
                    requirement = "NavigationBarItem requires a parent NavigationBar RowScope",
                    tagName = node.tagName.ifEmpty { null },
                    nodeID = node.id,
                )
                return@registerElement
            }
            val session = LocalFyreSession.current
            val isFrozen = LocalFyreIsFrozenSnapshot.current
            val selected = node.boolAttribute("selected", default = false)
            val enabled = !node.isDisabled
            val alwaysShowLabel = node.boolAttribute("alwaysShowLabel", default = true)
            val iconSlot = node.templateChild("icon")
            val iconName = node.attributeValue("icon")
            val labelSlot = node.templateChild("label")
            val labelText = node.attributeValue("label") ?: node.textContent.takeIf { it.isNotBlank() }

            with(rowScope) {
                NavigationBarItem(
                    selected = selected,
                    onClick = { if (!isFrozen) session?.activate(node) },
                    enabled = enabled,
                    alwaysShowLabel = alwaysShowLabel,
                    modifier = modifier,
                    icon = {
                        ClearLayoutScopes {
                            when {
                                iconSlot != null -> NodeView(iconSlot)
                                !iconName.isNullOrBlank() -> RenderMaterialIconByName(iconName, contentDescription = labelText)
                                else -> Spacer(Modifier.size(24.dp))
                            }
                        }
                    },
                    label = if (labelSlot != null || !labelText.isNullOrBlank()) {
                        {
                            ClearLayoutScopes {
                                if (labelSlot != null) NodeView(labelSlot) else Text(labelText.orEmpty())
                            }
                        }
                    } else {
                        null
                    },
                )
            }
        }

        registry.registerElement("NavigationRail") { node, modifier, resolvedStyle ->
            val containerColor = resolvedStyle.containerColor
                ?: parseColorString(node.attributeValue("containerColor"))
                ?: MaterialTheme.colorScheme.surface
            val contentColor = resolvedStyle.contentColor
                ?: parseColorString(node.attributeValue("contentColor"))
                ?: resolveContrastContentColor(containerColor)
            val headerSlot = node.templateChild("header")
            NavigationRail(
                modifier = modifier,
                containerColor = containerColor,
                contentColor = contentColor,
                header = headerSlot?.let { slot ->
                    {
                        CompositionLocalProvider(
                            LocalFyreColumnScope provides this,
                            LocalFyreRowScope provides null,
                            LocalFyreBoxScope provides null,
                        ) {
                            NodeView(slot)
                        }
                    }
                },
            ) {
                CompositionLocalProvider(
                    LocalFyreColumnScope provides this,
                    LocalFyreRowScope provides null,
                    LocalFyreBoxScope provides null,
                ) {
                    RenderChildren(node)
                }
            }
        }

        registry.registerElement("NavigationRailItem") { node, modifier, _ ->
            val session = LocalFyreSession.current
            val isFrozen = LocalFyreIsFrozenSnapshot.current
            val selected = node.boolAttribute("selected", default = false)
            val enabled = !node.isDisabled
            val alwaysShowLabel = node.boolAttribute("alwaysShowLabel", default = true)
            val iconSlot = node.templateChild("icon")
            val iconName = node.attributeValue("icon")
            val labelSlot = node.templateChild("label")
            val labelText = node.attributeValue("label") ?: node.textContent.takeIf { it.isNotBlank() }

            NavigationRailItem(
                selected = selected,
                onClick = { if (!isFrozen) session?.activate(node) },
                enabled = enabled,
                alwaysShowLabel = alwaysShowLabel,
                modifier = modifier,
                icon = {
                    ClearLayoutScopes {
                        when {
                            iconSlot != null -> NodeView(iconSlot)
                            !iconName.isNullOrBlank() -> RenderMaterialIconByName(iconName, contentDescription = labelText)
                            else -> Spacer(Modifier.size(24.dp))
                        }
                    }
                },
                label = if (labelSlot != null || !labelText.isNullOrBlank()) {
                    {
                        ClearLayoutScopes {
                            if (labelSlot != null) NodeView(labelSlot) else Text(labelText.orEmpty())
                        }
                    }
                } else {
                    null
                },
            )
        }

        registry.registerElement("FloatingActionButton") { node, modifier, resolvedStyle ->
            RenderFab(node = node, modifier = modifier, resolvedStyle = resolvedStyle, size = FabSize.STANDARD)
        }

        registry.registerElement("SmallFloatingActionButton") { node, modifier, resolvedStyle ->
            RenderFab(node = node, modifier = modifier, resolvedStyle = resolvedStyle, size = FabSize.SMALL)
        }

        registry.registerElement("LargeFloatingActionButton") { node, modifier, resolvedStyle ->
            RenderFab(node = node, modifier = modifier, resolvedStyle = resolvedStyle, size = FabSize.LARGE)
        }

        registry.registerElement("ExtendedFloatingActionButton") { node, modifier, resolvedStyle ->
            val session = LocalFyreSession.current
            val isFrozen = LocalFyreIsFrozenSnapshot.current
            val containerColor = resolvedStyle.containerColor
                ?: parseColorString(node.attributeValue("containerColor"))
                ?: FloatingActionButtonDefaults.containerColor
            val contentColor = resolvedStyle.contentColor
                ?: parseColorString(node.attributeValue("contentColor"))
                ?: resolveContrastContentColor(containerColor)
            val shape = resolvedStyle.shape
                ?: parseShapeString(node.attributeValue("shape"))
                ?: FloatingActionButtonDefaults.extendedFabShape
            val expanded = node.boolAttribute("expanded", default = true)
            val iconSlot = node.templateChild("icon")
            val iconName = node.attributeValue("icon")
            val textSlot = node.templateChild("text")
            val labelText = node.attributeValue("text") ?: node.textContent.trim()

            ExtendedFloatingActionButton(
                onClick = { if (!isFrozen) session?.activate(node) },
                modifier = modifier,
                expanded = expanded,
                shape = shape,
                containerColor = containerColor,
                contentColor = contentColor,
                icon = {
                    ClearLayoutScopes {
                        when {
                            iconSlot != null -> NodeView(iconSlot)
                            !iconName.isNullOrBlank() -> RenderMaterialIconByName(iconName, contentDescription = labelText)
                            else -> Unit
                        }
                    }
                },
                text = {
                    ClearLayoutScopes {
                        if (textSlot != null) NodeView(textSlot) else Text(labelText)
                    }
                },
            )
        }

        registry.registerElement("Snackbar") { node, modifier, resolvedStyle ->
            val session = LocalFyreSession.current
            val isFrozen = LocalFyreIsFrozenSnapshot.current
            val containerColor = resolvedStyle.containerColor
                ?: parseColorString(node.attributeValue("containerColor"))
                ?: MaterialTheme.colorScheme.inverseSurface
            val contentColor = resolvedStyle.contentColor
                ?: parseColorString(node.attributeValue("contentColor"))
                ?: resolveContrastContentColor(containerColor)
            val actionLabel = node.attributeValue("actionLabel") ?: node.attributeValue("action")
            val message = node.attributeValue("message") ?: node.attributeValue("text") ?: node.textContent.trim()
            val kids = node.renderableNonTemplateChildren()

            Snackbar(
                modifier = modifier,
                containerColor = containerColor,
                contentColor = contentColor,
                action = if (!actionLabel.isNullOrBlank()) {
                    {
                        TextButton(
                            onClick = {
                                if (!isFrozen) {
                                    session?.activate(node)
                                    session?.dispatchCustomEvent(node, "action")
                                }
                            },
                        ) {
                            Text(actionLabel)
                        }
                    }
                } else {
                    null
                },
            ) {
                ClearLayoutScopes {
                    ApplyResolvedTextStyle(resolvedStyle) {
                        if (kids.any { it.kind == dev.fyre.bridge.FyreNodeKind.ELEMENT }) {
                            for (child in kids) {
                                key(child.id) { NodeView(child) }
                            }
                        } else {
                            Text(message)
                        }
                    }
                }
            }
        }

        registry.registerElement("PullToRefreshBox") { node, modifier, _ ->
            val session = LocalFyreSession.current
            val isFrozen = LocalFyreIsFrozenSnapshot.current
            val isRefreshing = readFirstBoolAttr(node, "isRefreshing", "refreshing", default = false)

            PullToRefreshBox(
                isRefreshing = isRefreshing,
                onRefresh = {
                    if (!isFrozen) {
                        session?.dispatchCustomEvent(node, "refresh")
                    }
                },
                modifier = modifier,
            ) {
                CompositionLocalProvider(
                    LocalFyreBoxScope provides this,
                    LocalFyreRowScope provides null,
                    LocalFyreColumnScope provides null,
                ) {
                    RenderChildren(node)
                }
            }
        }

        registry.registerElement("ModalBottomSheet") { node, modifier, resolvedStyle ->
            val session = LocalFyreSession.current
            val isFrozen = LocalFyreIsFrozenSnapshot.current
            val isOpen = resolvedStyle.eventConfig.visibilityValue
                ?: readFirstBoolAttr(node, "open", "visible", "isPresented", default = false)
            if (!isOpen) return@registerElement

            val containerColor = resolvedStyle.containerColor
                ?: parseColorString(node.attributeValue("containerColor"))
                ?: MaterialTheme.colorScheme.surfaceContainerLow
            val contentColor = resolvedStyle.contentColor
                ?: parseColorString(node.attributeValue("contentColor"))
                ?: resolveContrastContentColor(containerColor)

            ModalBottomSheet(
                onDismissRequest = {
                    if (!isFrozen) {
                        session?.dispatchCustomEvent(node, "dismiss")
                    }
                },
                modifier = modifier,
                containerColor = containerColor,
                contentColor = contentColor,
            ) {
                CompositionLocalProvider(
                    LocalFyreColumnScope provides this,
                    LocalFyreRowScope provides null,
                    LocalFyreBoxScope provides null,
                ) {
                    RenderChildren(node)
                }
            }
        }

        registry.registerElement("FullScreenDialog") { node, modifier, resolvedStyle ->
            val session = LocalFyreSession.current
            val isFrozen = LocalFyreIsFrozenSnapshot.current
            val isOpen = resolvedStyle.eventConfig.visibilityValue
                ?: readFirstBoolAttr(node, "open", "visible", "isPresented", default = false)
            if (!isOpen) return@registerElement

            val dismissOnBackPress = node.boolAttribute("dismissOnBackPress", default = true)
            val containerColor = resolvedStyle.containerColor
                ?: parseColorString(node.attributeValue("containerColor") ?: node.attributeValue("color"))
                ?: MaterialTheme.colorScheme.background
            val contentColor = resolvedStyle.contentColor
                ?: parseColorString(node.attributeValue("contentColor"))
                ?: resolveContrastContentColor(containerColor)

            Dialog(
                onDismissRequest = {
                    if (!isFrozen) {
                        session?.dispatchCustomEvent(node, "dismiss")
                    }
                },
                properties = DialogProperties(
                    dismissOnBackPress = dismissOnBackPress,
                    dismissOnClickOutside = false,
                    usePlatformDefaultWidth = false,
                    decorFitsSystemWindows = false,
                ),
            ) {
                Surface(
                    color = containerColor,
                    contentColor = contentColor,
                    modifier = modifier.fillMaxSize(),
                ) {
                    RenderChildrenInBox(node)
                }
            }
        }
    }

    @Composable
    private fun RenderScrollView(node: FyreNode, modifier: Modifier) {
        val session = LocalFyreSession.current
        val reducedMotion = LocalFyreReducedMotion.current
        val density = LocalDensity.current.density.coerceAtLeast(0.5f)
        val axis = (node.attributeValue("axis") ?: node.attributeValue("axes") ?: "vertical").trim().lowercase()
        val scrollEnabled = node.boolAttribute("userScrollEnabled", default = true)
        val contentPadding = parseDpString(node.attributeValue("contentPadding")) ?: 0.dp

        val verticalState = rememberScrollState()
        val horizontalState = rememberScrollState()

        val pendingForSelf = session?.store?.pendingScrollCommands?.get(node.id)
        LaunchedEffect(pendingForSelf?.requestID, reducedMotion) {
            if (pendingForSelf is FyreScrollCommand.ScrollTo) {
                val animate = pendingForSelf.animated && !reducedMotion
                val targetY = (pendingForSelf.y * density).roundToInt().coerceAtLeast(0)
                val targetX = (pendingForSelf.x * density).roundToInt().coerceAtLeast(0)
                if (axis != "horizontal") {
                    if (animate) verticalState.animateScrollTo(targetY) else verticalState.scrollTo(targetY)
                }
                if (axis == "horizontal" || axis == "both") {
                    if (animate) horizontalState.animateScrollTo(targetX) else horizontalState.scrollTo(targetX)
                }
                session.store.consumeScrollCommand(node.id, pendingForSelf.requestID)
            }
        }

        val childIntoView = session?.store?.pendingScrollCommands?.values
            ?.filterIsInstance<FyreScrollCommand.ScrollIntoView>()
            ?.firstOrNull { cmd -> isDescendantOf(session.store.node(cmd.nodeID), node) }
        LaunchedEffect(childIntoView?.requestID, reducedMotion) {
            if (childIntoView != null) {
                val frame = session.geometry.layoutBox(childIntoView.nodeID)?.frame
                val containerFrame = session.geometry.layoutBox(node.id)?.frame
                val animate = childIntoView.animated && !reducedMotion
                if (frame != null) {
                    val containerOriginY = containerFrame?.y ?: 0.0
                    val containerOriginX = containerFrame?.x ?: 0.0
                    val viewportH = if (verticalState.viewportSize > 0) {
                        verticalState.viewportSize / density.toDouble()
                    } else {
                        containerFrame?.height ?: 0.0
                    }
                    val viewportW = if (horizontalState.viewportSize > 0) {
                        horizontalState.viewportSize / density.toDouble()
                    } else {
                        containerFrame?.width ?: 0.0
                    }
                    if (axis != "horizontal") {
                        val currentY = verticalState.value / density.toDouble()
                        val contentY = (frame.y - containerOriginY) + currentY
                        val anchoredY = when (childIntoView.anchor) {
                            FyreScrollAnchor.TOP, FyreScrollAnchor.LEADING -> contentY
                            FyreScrollAnchor.CENTER -> contentY - ((viewportH - frame.height) / 2.0)
                            FyreScrollAnchor.BOTTOM, FyreScrollAnchor.TRAILING -> contentY - (viewportH - frame.height)
                            FyreScrollAnchor.NEAREST -> when {
                                contentY < currentY -> contentY
                                contentY + frame.height > currentY + viewportH -> contentY - (viewportH - frame.height)
                                else -> currentY
                            }
                        }
                        val py = (anchoredY * density).roundToInt().coerceIn(0, verticalState.maxValue)
                        if (animate) verticalState.animateScrollTo(py) else verticalState.scrollTo(py)
                    }
                    if (axis == "horizontal" || axis == "both") {
                        val currentX = horizontalState.value / density.toDouble()
                        val contentX = (frame.x - containerOriginX) + currentX
                        val anchoredX = when (childIntoView.anchor) {
                            FyreScrollAnchor.TOP, FyreScrollAnchor.LEADING -> contentX
                            FyreScrollAnchor.CENTER -> contentX - ((viewportW - frame.width) / 2.0)
                            FyreScrollAnchor.BOTTOM, FyreScrollAnchor.TRAILING -> contentX - (viewportW - frame.width)
                            FyreScrollAnchor.NEAREST -> when {
                                contentX < currentX -> contentX
                                contentX + frame.width > currentX + viewportW -> contentX - (viewportW - frame.width)
                                else -> currentX
                            }
                        }
                        val px = (anchoredX * density).roundToInt().coerceIn(0, horizontalState.maxValue)
                        if (animate) horizontalState.animateScrollTo(px) else horizontalState.scrollTo(px)
                    }
                }
                session.store.consumeScrollCommand(childIntoView.nodeID, childIntoView.requestID)
            }
        }

        LaunchedEffect(verticalState, horizontalState, session, axis) {
            if (session != null) {
                snapshotFlow { verticalState.value to horizontalState.value }.collect { (vy, hx) ->
                    val scrollY = vy / density.toDouble()
                    val scrollX = hx / density.toDouble()
                    val viewportH = verticalState.viewportSize / density.toDouble()
                    val viewportW = horizontalState.viewportSize / density.toDouble()
                    val contentH = (verticalState.maxValue + verticalState.viewportSize) / density.toDouble()
                    val contentW = (horizontalState.maxValue + horizontalState.viewportSize) / density.toDouble()
                    session.geometry.updateScrollMetrics(
                        nodeID = node.id,
                        metrics = FyreScrollMetrics(
                            scrollX = scrollX,
                            scrollY = scrollY,
                            contentWidth = maxOf(viewportW, contentW),
                            contentHeight = maxOf(viewportH, contentH),
                            viewportWidth = viewportW,
                            viewportHeight = viewportH,
                        ),
                    )
                }
            }
        }

        when (axis) {
            "horizontal" -> {
                val hArr = parseHorizontalArrangement(
                    raw = node.attributeValue("horizontalArrangement"),
                    spacingAttr = node.attributeValue("spacing"),
                )
                val vAlign = parseVerticalAlignment(node.attributeValue("verticalAlignment")) ?: Alignment.Top
                Row(
                    modifier = modifier
                        .horizontalScroll(horizontalState, enabled = scrollEnabled)
                        .padding(contentPadding),
                    horizontalArrangement = hArr,
                    verticalAlignment = vAlign,
                ) {
                    CompositionLocalProvider(
                        LocalFyreRowScope provides this,
                        LocalFyreColumnScope provides null,
                        LocalFyreBoxScope provides null,
                    ) {
                        RenderChildren(node)
                    }
                }
            }

            "both" -> {
                val vArr = parseVerticalArrangement(
                    raw = node.attributeValue("verticalArrangement"),
                    spacingAttr = node.attributeValue("spacing"),
                )
                val hAlign = parseHorizontalAlignment(node.attributeValue("horizontalAlignment")) ?: Alignment.Start
                Column(
                    modifier = modifier
                        .verticalScroll(verticalState, enabled = scrollEnabled)
                        .horizontalScroll(horizontalState, enabled = scrollEnabled)
                        .padding(contentPadding),
                    verticalArrangement = vArr,
                    horizontalAlignment = hAlign,
                ) {
                    CompositionLocalProvider(
                        LocalFyreColumnScope provides this,
                        LocalFyreRowScope provides null,
                        LocalFyreBoxScope provides null,
                    ) {
                        RenderChildren(node)
                    }
                }
            }

            else -> {
                val vArr = parseVerticalArrangement(
                    raw = node.attributeValue("verticalArrangement"),
                    spacingAttr = node.attributeValue("spacing"),
                )
                val hAlign = parseHorizontalAlignment(node.attributeValue("horizontalAlignment")) ?: Alignment.Start
                Column(
                    modifier = modifier
                        .verticalScroll(verticalState, enabled = scrollEnabled)
                        .padding(contentPadding),
                    verticalArrangement = vArr,
                    horizontalAlignment = hAlign,
                ) {
                    CompositionLocalProvider(
                        LocalFyreColumnScope provides this,
                        LocalFyreRowScope provides null,
                        LocalFyreBoxScope provides null,
                    ) {
                        RenderChildren(node)
                    }
                }
            }
        }
    }

    @Composable
    private fun RenderLink(
        node: FyreNode,
        modifier: Modifier,
        resolvedStyle: FyreResolvedStyle,
    ) {
        val session = LocalFyreSession.current
        val uriHandler = LocalUriHandler.current
        val isFrozen = LocalFyreIsFrozenSnapshot.current
        val enabled = !node.isDisabled
        val rawDestination = node.attributeValue("destination")
            ?: node.attributeValue("href")
            ?: node.attributeValue("url")
        val kids = node.renderableNonTemplateChildren()
        val hasElementKids = kids.any { it.kind == dev.fyre.bridge.FyreNodeKind.ELEMENT }
        val labelText = node.attributeValue("title") ?: node.attributeValue("label") ?: node.textContent.trim()

        Box(
            modifier = modifier
                .semantics { role = Role.Button }
                .clickable(enabled = enabled && !isFrozen) {
                    if (!rawDestination.isNullOrBlank()) {
                        val safe = SafeAttributes.sanitizeUrl(
                            raw = rawDestination,
                            context = FyreUrlContext.LINK,
                            emitDiagnostic = true,
                            attributeName = "href",
                            tagName = node.tagName,
                            nodeID = node.id,
                        )
                        if (safe != null) {
                            val lower = safe.lowercase()
                            if (lower.startsWith("mailto:") || lower.startsWith("tel:")) {
                                try {
                                    uriHandler.openUri(safe)
                                } catch (_: Throwable) {
                                }
                            } else if (session != null) {
                                session.navigate(safe)
                            } else {
                                try {
                                    uriHandler.openUri(safe)
                                } catch (_: Throwable) {
                                }
                            }
                        }
                    } else {
                        session?.activate(node)
                    }
                },
        ) {
            CompositionLocalProvider(
                LocalFyreBoxScope provides this,
                LocalFyreRowScope provides null,
                LocalFyreColumnScope provides null,
            ) {
                ApplyResolvedTextStyle(resolvedStyle) {
                    if (hasElementKids) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            for (child in kids) {
                                key(child.id) { NodeView(child) }
                            }
                        }
                    } else {
                        Text(
                            text = labelText,
                            color = resolvedStyle.textStyle.color
                                ?: if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun RenderNavigationLink(
        node: FyreNode,
        modifier: Modifier,
        resolvedStyle: FyreResolvedStyle,
    ) {
        val session = LocalFyreSession.current
        val isFrozen = LocalFyreIsFrozenSnapshot.current
        val enabled = !node.isDisabled
        val destination = node.attributeValue("href")
            ?: node.attributeValue("destination")
            ?: node.attributeValue("url")
        val showChevron = node.boolAttribute("showChevron", default = true)
        val labelSlot = node.templateChild("label")
        val kids = node.renderableNonTemplateChildren()
        val hasElementKids = kids.any { it.kind == dev.fyre.bridge.FyreNodeKind.ELEMENT }
        val labelText = node.attributeValue("title") ?: node.attributeValue("label") ?: node.textContent.trim()

        Row(
            modifier = modifier
                .fillMaxWidth()
                .semantics { role = Role.Button }
                .clickable(enabled = enabled && !isFrozen) {
                    if (!destination.isNullOrBlank()) {
                        val safe = SafeAttributes.sanitizeUrl(
                            raw = destination,
                            context = FyreUrlContext.NAVIGATION,
                            emitDiagnostic = true,
                            attributeName = "href",
                            tagName = node.tagName,
                            nodeID = node.id,
                        )
                        if (safe != null) {
                            session?.navigate(safe)
                        }
                    } else {
                        session?.activate(node)
                    }
                }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(modifier = Modifier.weight(1f)) {
                CompositionLocalProvider(
                    LocalFyreBoxScope provides this,
                    LocalFyreRowScope provides null,
                    LocalFyreColumnScope provides null,
                ) {
                    ApplyResolvedTextStyle(resolvedStyle) {
                        when {
                            labelSlot != null -> NodeView(labelSlot)
                            hasElementKids -> Column {
                                CompositionLocalProvider(
                                    LocalFyreColumnScope provides this,
                                    LocalFyreRowScope provides null,
                                    LocalFyreBoxScope provides null,
                                ) {
                                    for (child in kids) {
                                        key(child.id) { NodeView(child) }
                                    }
                                }
                            }

                            else -> Text(
                                text = labelText,
                                style = if (resolvedStyle.textStyle.hasAny) {
                                    MaterialTheme.typography.bodyLarge.merge(LocalTextStyle.current)
                                } else {
                                    MaterialTheme.typography.bodyLarge
                                },
                                color = resolvedStyle.textStyle.color
                                    ?: if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            if (showChevron) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    @Composable
    private fun RenderDisclosureGroup(
        node: FyreNode,
        modifier: Modifier,
        resolvedStyle: FyreResolvedStyle,
    ) {
        val session = LocalFyreSession.current
        val isFrozen = LocalFyreIsFrozenSnapshot.current
        val reducedMotion = LocalFyreReducedMotion.current
        val enabled = !node.isDisabled
        val serverExpanded = when (val cs = node.controlState) {
            is FyreControlState.Checked -> cs.isChecked
            else -> readFirstBoolAttr(node, "isExpanded", "expanded", "open", default = false)
        }
        var localExpanded by remember(node.id) { mutableStateOf(serverExpanded) }
        LaunchedEffect(serverExpanded, node.serverControlSyncRevision) {
            localExpanded = serverExpanded
        }

        val labelSlot = node.templateChild("label")
        val labelText = node.attributeValue("label") ?: node.attributeValue("title") ?: "Details"

        Column(modifier = modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = enabled && !isFrozen) {
                        val next = !localExpanded
                        localExpanded = next
                        session?.editControl(node, FyreControlState.Checked(next))
                    }
                    .padding(vertical = 8.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    ClearLayoutScopes {
                        ApplyResolvedTextStyle(resolvedStyle) {
                            if (labelSlot != null) {
                                NodeView(labelSlot)
                            } else {
                                Text(
                                    text = labelText,
                                    style = if (resolvedStyle.textStyle.hasAny) {
                                        MaterialTheme.typography.titleSmall.merge(LocalTextStyle.current)
                                    } else {
                                        MaterialTheme.typography.titleSmall
                                    },
                                )
                            }
                        }
                    }
                }
                Icon(
                    imageVector = if (localExpanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    contentDescription = if (localExpanded) "Collapse" else "Expand",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (reducedMotion) {
                if (localExpanded) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, top = 4.dp, bottom = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        CompositionLocalProvider(
                            LocalFyreColumnScope provides this,
                            LocalFyreRowScope provides null,
                            LocalFyreBoxScope provides null,
                        ) {
                            RenderChildren(node)
                        }
                    }
                }
            } else {
                AnimatedVisibility(
                    visible = localExpanded,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, top = 4.dp, bottom = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        CompositionLocalProvider(
                            LocalFyreColumnScope provides this,
                            LocalFyreRowScope provides null,
                            LocalFyreBoxScope provides null,
                        ) {
                            RenderChildren(node)
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun RenderContentUnavailableView(
        node: FyreNode,
        modifier: Modifier,
        resolvedStyle: FyreResolvedStyle,
    ) {
        val labelSlot = node.templateChild("label")
        val descriptionSlot = node.templateChild("description")
        val actionsSlot = node.templateChild("actions")
        val title = node.attributeValue("title") ?: node.attributeValue("label") ?: node.textContent.trim()
        val description = node.attributeValue("description") ?: node.attributeValue("subtitle")
        val iconName = node.attributeValue("icon") ?: node.attributeValue("systemImage")

        Column(
            modifier = modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CompositionLocalProvider(
                LocalFyreColumnScope provides this,
                LocalFyreRowScope provides null,
                LocalFyreBoxScope provides null,
            ) {
                ApplyResolvedTextStyle(resolvedStyle) {
                    if (!iconName.isNullOrBlank()) {
                        RenderMaterialIconByName(
                            name = iconName,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(44.dp),
                        )
                    }
                    if (labelSlot != null) {
                        NodeView(labelSlot)
                    } else if (title.isNotEmpty()) {
                        Text(
                            text = title,
                            style = if (resolvedStyle.textStyle.hasAny) {
                                MaterialTheme.typography.titleMedium.merge(LocalTextStyle.current)
                            } else {
                                MaterialTheme.typography.titleMedium
                            },
                            textAlign = TextAlign.Center,
                        )
                    }
                    if (descriptionSlot != null) {
                        NodeView(descriptionSlot)
                    } else if (!description.isNullOrBlank()) {
                        Text(
                            text = description,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                    if (actionsSlot != null) {
                        Spacer(Modifier.height(4.dp))
                        NodeView(actionsSlot)
                    }
                    val extraKids = node.renderableNonTemplateChildren().filter {
                        it.kind == dev.fyre.bridge.FyreNodeKind.ELEMENT
                    }
                    if (extraKids.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        for (child in extraKids) {
                            key(child.id) { NodeView(child) }
                        }
                    }
                }
            }
        }
    }

    private enum class FabSize { STANDARD, SMALL, LARGE }

    @Composable
    private fun RenderFab(
        node: FyreNode,
        modifier: Modifier,
        resolvedStyle: FyreResolvedStyle,
        size: FabSize,
    ) {
        val session = LocalFyreSession.current
        val isFrozen = LocalFyreIsFrozenSnapshot.current
        val containerColor = resolvedStyle.containerColor
            ?: parseColorString(node.attributeValue("containerColor"))
            ?: FloatingActionButtonDefaults.containerColor
        val contentColor = resolvedStyle.contentColor
            ?: parseColorString(node.attributeValue("contentColor"))
            ?: resolveContrastContentColor(containerColor)
        val defaultShape = when (size) {
            FabSize.SMALL -> FloatingActionButtonDefaults.smallShape
            FabSize.LARGE -> FloatingActionButtonDefaults.largeShape
            FabSize.STANDARD -> FloatingActionButtonDefaults.shape
        }
        val shape = resolvedStyle.shape
            ?: parseShapeString(node.attributeValue("shape"))
            ?: defaultShape
        val iconName = node.attributeValue("icon")

        val content: @Composable () -> Unit = {
            ClearLayoutScopes {
                val kids = node.renderableNonTemplateChildren()
                if (kids.isNotEmpty()) {
                    for (child in kids) {
                        key(child.id) { NodeView(child) }
                    }
                } else if (!iconName.isNullOrBlank()) {
                    RenderMaterialIconByName(iconName, contentDescription = node.attributeValue("contentDescription"))
                }
            }
        }

        val onClick = { if (!isFrozen) session?.activate(node) }
        when (size) {
            FabSize.SMALL -> SmallFloatingActionButton(
                onClick = onClick,
                modifier = modifier,
                shape = shape,
                containerColor = containerColor,
                contentColor = contentColor,
                content = content,
            )

            FabSize.LARGE -> LargeFloatingActionButton(
                onClick = onClick,
                modifier = modifier,
                shape = shape,
                containerColor = containerColor,
                contentColor = contentColor,
                content = content,
            )

            FabSize.STANDARD -> FloatingActionButton(
                onClick = onClick,
                modifier = modifier,
                shape = shape,
                containerColor = containerColor,
                contentColor = contentColor,
                content = content,
            )
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun RenderTopAppBar(
        node: FyreNode,
        modifier: Modifier,
        resolvedStyle: FyreResolvedStyle,
        variant: TopBarVariant,
    ) {
        val titleSlot = node.templateChild("title")
        val navSlot = node.templateChild("navigationIcon")
        val actionSlots = node.templateChildren("actions")
        val titleText = node.attributeValue("title") ?: node.textContent.trim()
        val containerColor = resolvedStyle.containerColor
            ?: parseColorString(node.attributeValue("containerColor"))
            ?: Color.Unspecified
        val explicitTitleContentColor = resolvedStyle.contentColor
            ?: parseColorString(node.attributeValue("titleContentColor"))
        val titleContentColor = explicitTitleContentColor
            ?: if (containerColor != Color.Unspecified) {
                resolveContrastContentColor(containerColor)
            } else {
                Color.Unspecified
            }

        val colors = TopAppBarDefaults.topAppBarColors(
            containerColor = containerColor,
            titleContentColor = titleContentColor,
        )

        val titleComposable: @Composable () -> Unit = {
            ClearLayoutScopes {
                if (titleSlot != null) NodeView(titleSlot) else Text(titleText)
            }
        }
        val navComposable: @Composable () -> Unit = {
            ClearLayoutScopes {
                navSlot?.let { NodeView(it) }
            }
        }
        val actionsComposable: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
            CompositionLocalProvider(
                LocalFyreRowScope provides this,
                LocalFyreColumnScope provides null,
                LocalFyreBoxScope provides null,
            ) {
                for (action in actionSlots) {
                    key(action.id) { NodeView(action) }
                }
            }
        }

        when (variant) {
            TopBarVariant.CENTERED -> CenterAlignedTopAppBar(
                title = titleComposable,
                modifier = modifier,
                navigationIcon = navComposable,
                actions = actionsComposable,
                colors = colors,
            )

            TopBarVariant.MEDIUM -> MediumTopAppBar(
                title = titleComposable,
                modifier = modifier,
                navigationIcon = navComposable,
                actions = actionsComposable,
                colors = colors,
            )

            TopBarVariant.LARGE -> LargeTopAppBar(
                title = titleComposable,
                modifier = modifier,
                navigationIcon = navComposable,
                actions = actionsComposable,
                colors = colors,
            )

            TopBarVariant.SMALL -> TopAppBar(
                title = titleComposable,
                modifier = modifier,
                navigationIcon = navComposable,
                actions = actionsComposable,
                colors = colors,
            )
        }
    }

    private fun readFirstBoolAttr(
        node: FyreNode,
        vararg attrNames: String,
        default: Boolean = false,
    ): Boolean {
        for (name in attrNames) {
            if (node.attributes.containsKey(name)) {
                return node.boolAttribute(name, default = default)
            }
        }
        return default
    }

    /**
     * Resolves a high-contrast foreground color for [containerColor]: uses Material 3
     * `contentColorFor(containerColor)` for scheme colors and falls back to luminance-derived
     * dark/light ink for custom hex backgrounds so Dark Mode / TV / Wear / XR never render
     * invisible white-on-white or dark-on-dark text.
     */
    @Composable
    internal fun resolveContrastContentColor(containerColor: Color): Color {
        val fromScheme = MaterialTheme.colorScheme.contentColorFor(containerColor)
        if (fromScheme != Color.Unspecified) return fromScheme
        val effective = if (containerColor.alpha < 0.99f) {
            containerColor.compositeOver(MaterialTheme.colorScheme.background)
        } else {
            containerColor
        }
        return if (effective.luminance() >= 0.5f) {
            Color(0xFF0F172A)
        } else {
            Color(0xFFF8FAFC)
        }
    }

    /** Clears all outer parent layout scopes (`BoxScope`, `RowScope`, `ColumnScope`). */
    @Composable
    internal fun ClearLayoutScopes(content: @Composable () -> Unit) {
        CompositionLocalProvider(
            LocalFyreBoxScope provides null,
            LocalFyreRowScope provides null,
            LocalFyreColumnScope provides null,
            content = content,
        )
    }

    private fun isDescendantOf(candidate: FyreNode?, ancestor: FyreNode): Boolean {
        var cur = candidate?.parent
        while (cur != null) {
            if (cur.id == ancestor.id) return true
            cur = cur.parent
        }
        return false
    }

    @Composable
    internal fun RenderChildren(node: FyreNode) {
        for (child in node.renderableNonTemplateChildren()) {
            key(child.id) {
                NodeView(node = child)
            }
        }
    }

    @Composable
    private fun RenderChildrenInBox(node: FyreNode) {
        Box {
            CompositionLocalProvider(
                LocalFyreBoxScope provides this,
                LocalFyreRowScope provides null,
                LocalFyreColumnScope provides null,
            ) {
                RenderChildren(node)
            }
        }
    }
}
