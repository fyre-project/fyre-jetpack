package dev.fyre.jetpack.views

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowColumn
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.fyre.jetpack.core.FyreNode
import dev.fyre.jetpack.core.LocalFyreBoxScope
import dev.fyre.jetpack.core.LocalFyreColumnScope
import dev.fyre.jetpack.core.LocalFyreRowScope
import dev.fyre.jetpack.core.LocalFyreSession
import dev.fyre.jetpack.core.NodeView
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

/** Material 3 and Foundation layout container views for Jetpack Compose VML. */
object LayoutViews {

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

        registry.registerElement("Spacer") { node, modifier, _ ->
            var spacerMod = modifier
            parseDpString(node.attributeValue("size"))?.let { spacerMod = spacerMod.size(it) }
            parseDpString(node.attributeValue("width"))?.let { spacerMod = spacerMod.width(it) }
            parseDpString(node.attributeValue("height"))?.let { spacerMod = spacerMod.height(it) }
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
                ?: contentColorFor(containerColor)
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
            val contentColor = resolvedStyle.contentColor
                ?: parseColorString(node.attributeValue("contentColor"))
            val shape = resolvedStyle.shape
                ?: parseShapeString(node.attributeValue("shape"))
                ?: CardDefaults.shape
            val colors = if (containerColor != null || contentColor != null) {
                CardDefaults.cardColors(
                    containerColor = containerColor ?: Color.Unspecified,
                    contentColor = contentColor ?: Color.Unspecified,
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
                CompositionLocalProvider(LocalFyreColumnScope provides this) {
                    RenderChildren(node)
                }
            }
        }

        registry.registerElement("ElevatedCard") { node, modifier, resolvedStyle ->
            val containerColor = resolvedStyle.containerColor
                ?: parseColorString(node.attributeValue("containerColor") ?: node.attributeValue("color"))
            val contentColor = resolvedStyle.contentColor
                ?: parseColorString(node.attributeValue("contentColor"))
            val shape = resolvedStyle.shape
                ?: parseShapeString(node.attributeValue("shape"))
                ?: CardDefaults.elevatedShape
            val colors = if (containerColor != null || contentColor != null) {
                CardDefaults.elevatedCardColors(
                    containerColor = containerColor ?: Color.Unspecified,
                    contentColor = contentColor ?: Color.Unspecified,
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
                CompositionLocalProvider(LocalFyreColumnScope provides this) {
                    RenderChildren(node)
                }
            }
        }

        registry.registerElement("OutlinedCard") { node, modifier, resolvedStyle ->
            val containerColor = resolvedStyle.containerColor
                ?: parseColorString(node.attributeValue("containerColor") ?: node.attributeValue("color"))
            val contentColor = resolvedStyle.contentColor
                ?: parseColorString(node.attributeValue("contentColor"))
            val shape = resolvedStyle.shape
                ?: parseShapeString(node.attributeValue("shape"))
                ?: CardDefaults.outlinedShape
            val colors = if (containerColor != null || contentColor != null) {
                CardDefaults.outlinedCardColors(
                    containerColor = containerColor ?: Color.Unspecified,
                    contentColor = contentColor ?: Color.Unspecified,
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
                CompositionLocalProvider(LocalFyreColumnScope provides this) {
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
                ?: contentColorFor(containerColor)

            Scaffold(
                modifier = modifier,
                containerColor = containerColor,
                contentColor = contentColor,
                topBar = { topBarSlot?.let { NodeView(it) } },
                bottomBar = { bottomBarSlot?.let { NodeView(it) } },
                floatingActionButton = { fabSlot?.let { NodeView(it) } },
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    CompositionLocalProvider(LocalFyreBoxScope provides this) {
                        RenderChildren(node)
                    }
                }
            }
        }

        registry.registerElement("TopAppBar") { node, modifier, resolvedStyle ->
            RenderTopAppBar(node = node, modifier = modifier, resolvedStyle = resolvedStyle, centered = false)
        }

        registry.registerElement("CenterAlignedTopAppBar") { node, modifier, resolvedStyle ->
            RenderTopAppBar(node = node, modifier = modifier, resolvedStyle = resolvedStyle, centered = true)
        }

        registry.registerElement("NavigationBar") { node, modifier, resolvedStyle ->
            val containerColor = resolvedStyle.containerColor
                ?: parseColorString(node.attributeValue("containerColor"))
                ?: MaterialTheme.colorScheme.surfaceContainer
            val contentColor = resolvedStyle.contentColor
                ?: parseColorString(node.attributeValue("contentColor"))
                ?: contentColorFor(containerColor)
            val tonalElev = resolvedStyle.tonalElevation
                ?: parseDpString(node.attributeValue("tonalElevation"))
                ?: 3.dp
            NavigationBar(
                modifier = modifier,
                containerColor = containerColor,
                contentColor = contentColor,
                tonalElevation = tonalElev,
            ) {
                CompositionLocalProvider(LocalFyreRowScope provides this) {
                    RenderChildren(node)
                }
            }
        }

        registry.registerElement("NavigationBarItem") { node, modifier, _ ->
            val rowScope = LocalFyreRowScope.current ?: return@registerElement
            val session = LocalFyreSession.current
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
                    onClick = { session?.activate(node) },
                    enabled = enabled,
                    alwaysShowLabel = alwaysShowLabel,
                    modifier = modifier,
                    icon = {
                        when {
                            iconSlot != null -> NodeView(iconSlot)
                            !iconName.isNullOrBlank() -> RenderMaterialIconByName(iconName, contentDescription = labelText)
                            else -> Spacer(Modifier.size(24.dp))
                        }
                    },
                    label = if (labelSlot != null || !labelText.isNullOrBlank()) {
                        {
                            if (labelSlot != null) NodeView(labelSlot) else Text(labelText.orEmpty())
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
                ?: contentColorFor(containerColor)
            val headerSlot = node.templateChild("header")
            NavigationRail(
                modifier = modifier,
                containerColor = containerColor,
                contentColor = contentColor,
                header = headerSlot?.let { slot -> { NodeView(slot) } },
            ) {
                CompositionLocalProvider(LocalFyreColumnScope provides this) {
                    RenderChildren(node)
                }
            }
        }

        registry.registerElement("NavigationRailItem") { node, modifier, _ ->
            val session = LocalFyreSession.current
            val selected = node.boolAttribute("selected", default = false)
            val enabled = !node.isDisabled
            val alwaysShowLabel = node.boolAttribute("alwaysShowLabel", default = true)
            val iconSlot = node.templateChild("icon")
            val iconName = node.attributeValue("icon")
            val labelSlot = node.templateChild("label")
            val labelText = node.attributeValue("label") ?: node.textContent.takeIf { it.isNotBlank() }

            NavigationRailItem(
                selected = selected,
                onClick = { session?.activate(node) },
                enabled = enabled,
                alwaysShowLabel = alwaysShowLabel,
                modifier = modifier,
                icon = {
                    when {
                        iconSlot != null -> NodeView(iconSlot)
                        !iconName.isNullOrBlank() -> RenderMaterialIconByName(iconName, contentDescription = labelText)
                        else -> Spacer(Modifier.size(24.dp))
                    }
                },
                label = if (labelSlot != null || !labelText.isNullOrBlank()) {
                    {
                        if (labelSlot != null) NodeView(labelSlot) else Text(labelText.orEmpty())
                    }
                } else {
                    null
                },
            )
        }

        registry.registerElement("FloatingActionButton") { node, modifier, resolvedStyle ->
            val session = LocalFyreSession.current
            val containerColor = resolvedStyle.containerColor
                ?: parseColorString(node.attributeValue("containerColor"))
                ?: FloatingActionButtonDefaults.containerColor
            val contentColor = resolvedStyle.contentColor
                ?: parseColorString(node.attributeValue("contentColor"))
                ?: contentColorFor(containerColor)
            val shape = resolvedStyle.shape
                ?: parseShapeString(node.attributeValue("shape"))
                ?: FloatingActionButtonDefaults.shape
            val iconName = node.attributeValue("icon")

            FloatingActionButton(
                onClick = { session?.activate(node) },
                modifier = modifier,
                shape = shape,
                containerColor = containerColor,
                contentColor = contentColor,
            ) {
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

        registry.registerElement("ExtendedFloatingActionButton") { node, modifier, resolvedStyle ->
            val session = LocalFyreSession.current
            val containerColor = resolvedStyle.containerColor
                ?: parseColorString(node.attributeValue("containerColor"))
                ?: FloatingActionButtonDefaults.containerColor
            val contentColor = resolvedStyle.contentColor
                ?: parseColorString(node.attributeValue("contentColor"))
                ?: contentColorFor(containerColor)
            val shape = resolvedStyle.shape
                ?: parseShapeString(node.attributeValue("shape"))
                ?: FloatingActionButtonDefaults.extendedFabShape
            val expanded = node.boolAttribute("expanded", default = true)
            val iconSlot = node.templateChild("icon")
            val iconName = node.attributeValue("icon")
            val textSlot = node.templateChild("text")
            val labelText = node.attributeValue("text") ?: node.textContent.trim()

            ExtendedFloatingActionButton(
                onClick = { session?.activate(node) },
                modifier = modifier,
                expanded = expanded,
                shape = shape,
                containerColor = containerColor,
                contentColor = contentColor,
                icon = {
                    when {
                        iconSlot != null -> NodeView(iconSlot)
                        !iconName.isNullOrBlank() -> RenderMaterialIconByName(iconName, contentDescription = labelText)
                        else -> Unit
                    }
                },
                text = {
                    if (textSlot != null) NodeView(textSlot) else Text(labelText)
                },
            )
        }

        registry.registerElement("ModalBottomSheet") { node, modifier, resolvedStyle ->
            val session = LocalFyreSession.current
            val openAttrName = when {
                node.attributes.containsKey("open") -> "open"
                node.attributes.containsKey("visible") -> "visible"
                node.attributes.containsKey("isPresented") -> "isPresented"
                else -> "open"
            }
            val isOpen = node.boolAttribute(openAttrName, default = false)
            if (!isOpen) return@registerElement

            val containerColor = resolvedStyle.containerColor
                ?: parseColorString(node.attributeValue("containerColor"))
                ?: MaterialTheme.colorScheme.surfaceContainerLow
            val contentColor = resolvedStyle.contentColor
                ?: parseColorString(node.attributeValue("contentColor"))
                ?: contentColorFor(containerColor)

            ModalBottomSheet(
                onDismissRequest = {
                    session?.dispatchCustomEvent(node, "dismiss")
                },
                modifier = modifier,
                containerColor = containerColor,
                contentColor = contentColor,
            ) {
                CompositionLocalProvider(LocalFyreColumnScope provides this) {
                    RenderChildren(node)
                }
            }
        }

        registry.registerElement("FullScreenDialog") { node, modifier, resolvedStyle ->
            val session = LocalFyreSession.current
            val openAttrName = when {
                node.attributes.containsKey("open") -> "open"
                node.attributes.containsKey("visible") -> "visible"
                node.attributes.containsKey("isPresented") -> "isPresented"
                else -> "open"
            }
            val isOpen = node.boolAttribute(openAttrName, default = false)
            if (!isOpen) return@registerElement

            val dismissOnBackPress = node.boolAttribute("dismissOnBackPress", default = true)
            val containerColor = resolvedStyle.containerColor
                ?: parseColorString(node.attributeValue("containerColor") ?: node.attributeValue("color"))
                ?: MaterialTheme.colorScheme.background
            val contentColor = resolvedStyle.contentColor
                ?: parseColorString(node.attributeValue("contentColor"))
                ?: contentColorFor(containerColor)

            Dialog(
                onDismissRequest = {
                    session?.dispatchCustomEvent(node, "dismiss")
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

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun RenderTopAppBar(
        node: FyreNode,
        modifier: Modifier,
        resolvedStyle: FyreResolvedStyle,
        centered: Boolean,
    ) {
        val titleSlot = node.templateChild("title")
        val navSlot = node.templateChild("navigationIcon")
        val actionSlots = node.templateChildren("actions")
        val titleText = node.attributeValue("title") ?: node.textContent.trim()
        val containerColor = resolvedStyle.containerColor
            ?: parseColorString(node.attributeValue("containerColor"))
            ?: Color.Unspecified
        val titleContentColor = resolvedStyle.contentColor
            ?: parseColorString(node.attributeValue("titleContentColor"))
            ?: Color.Unspecified

        val colors = TopAppBarDefaults.topAppBarColors(
            containerColor = containerColor,
            titleContentColor = titleContentColor,
        )

        val titleComposable: @Composable () -> Unit = {
            if (titleSlot != null) NodeView(titleSlot) else Text(titleText)
        }
        val navComposable: @Composable () -> Unit = {
            navSlot?.let { NodeView(it) }
        }
        val actionsComposable: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
            CompositionLocalProvider(LocalFyreRowScope provides this) {
                for (action in actionSlots) {
                    key(action.id) { NodeView(action) }
                }
            }
        }

        if (centered) {
            CenterAlignedTopAppBar(
                title = titleComposable,
                modifier = modifier,
                navigationIcon = navComposable,
                actions = actionsComposable,
                colors = colors,
            )
        } else {
            TopAppBar(
                title = titleComposable,
                modifier = modifier,
                navigationIcon = navComposable,
                actions = actionsComposable,
                colors = colors,
            )
        }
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
            CompositionLocalProvider(LocalFyreBoxScope provides this) {
                RenderChildren(node)
            }
        }
    }
}
