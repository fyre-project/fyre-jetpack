package dev.fyre.jetpack.views

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.fyre.bridge.FyreControlState
import dev.fyre.bridge.FyreScrollMetrics
import dev.fyre.jetpack.core.ApplyResolvedTextStyle
import dev.fyre.jetpack.core.FyreNode
import dev.fyre.jetpack.core.FyreScrollCommand
import dev.fyre.jetpack.core.LocalFyreBoxScope
import dev.fyre.jetpack.core.LocalFyreColumnScope
import dev.fyre.jetpack.core.LocalFyreIsFrozenSnapshot
import dev.fyre.jetpack.core.LocalFyreReducedMotion
import dev.fyre.jetpack.core.LocalFyreRowScope
import dev.fyre.jetpack.core.LocalFyreSession
import dev.fyre.jetpack.core.NodeView
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseColorString
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseDpString
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseHorizontalAlignment
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseHorizontalArrangement
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseVerticalAlignment
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseVerticalArrangement
import dev.fyre.jetpack.registry.FyreElementRegistry
import kotlin.math.roundToInt

/** Lazy lists, grids, pagers, list items, tabs, and grouping containers for Jetpack Compose VML. */
object CollectionViews {

    @OptIn(ExperimentalMaterial3Api::class)
    fun register(registry: FyreElementRegistry) {
        registry.registerElement("LazyColumn") { node, modifier, _ ->
            val session = LocalFyreSession.current
            val reducedMotion = LocalFyreReducedMotion.current
            val listState = rememberLazyListState()
            val density = LocalDensity.current.density.coerceAtLeast(0.5f)
            val items = node.renderableNonTemplateChildren()
            val vArr = parseVerticalArrangement(
                raw = node.attributeValue("verticalArrangement"),
                spacingAttr = node.attributeValue("spacing"),
            )
            val hAlign = parseHorizontalAlignment(node.attributeValue("horizontalAlignment"))
                ?: Alignment.Start
            val contentPad = parseDpString(node.attributeValue("contentPadding"))?.let { PaddingValues(it) }
                ?: PaddingValues(0.dp)
            val reverseLayout = node.boolAttribute("reverseLayout", default = false)
            val userScrollEnabled = node.boolAttribute("userScrollEnabled", default = true)

            // Handle programmatic ScrollTo / ScrollIntoView commands targeting this list or its children.
            val pendingForSelf = session?.store?.pendingScrollCommands?.get(node.id)
            LaunchedEffect(pendingForSelf?.requestID, reducedMotion) {
                if (pendingForSelf is FyreScrollCommand.ScrollTo) {
                    val targetPx = (pendingForSelf.y * density).roundToInt().coerceAtLeast(0)
                    if (pendingForSelf.animated && !reducedMotion) {
                        listState.animateScrollToItem(0, targetPx)
                    } else {
                        listState.scrollToItem(0, targetPx)
                    }
                    session.store.consumeScrollCommand(node.id, pendingForSelf.requestID)
                }
            }
            val childIntoView = session?.store?.pendingScrollCommands?.values?.firstOrNull { cmd ->
                cmd is FyreScrollCommand.ScrollIntoView && items.any { it.id == cmd.nodeID }
            }
            LaunchedEffect(childIntoView?.requestID, reducedMotion) {
                if (childIntoView != null) {
                    val idx = items.indexOfFirst { it.id == childIntoView.nodeID }
                    if (idx >= 0) {
                        if (childIntoView.animated && !reducedMotion) {
                            listState.animateScrollToItem(idx)
                        } else {
                            listState.scrollToItem(idx)
                        }
                    }
                    session.store.consumeScrollCommand(childIntoView.nodeID, childIntoView.requestID)
                }
            }

            // Report live scroll metrics back to GeometrySnapshot.
            LaunchedEffect(listState, session) {
                if (session != null) {
                    snapshotFlow {
                        listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
                    }.collect { (index, offsetPx) ->
                        val layoutInfo = listState.layoutInfo
                        val viewportH = layoutInfo.viewportSize.height / density.toDouble()
                        val viewportW = layoutInfo.viewportSize.width / density.toDouble()
                        val approxItemH = layoutInfo.visibleItemsInfo.firstOrNull()?.size ?: 0
                        val scrollY = (index * approxItemH + offsetPx) / density.toDouble()
                        val contentH = (layoutInfo.totalItemsCount * approxItemH) / density.toDouble()
                        session.geometry.updateScrollMetrics(
                            nodeID = node.id,
                            metrics = FyreScrollMetrics(
                                scrollY = scrollY,
                                contentWidth = viewportW,
                                contentHeight = maxOf(viewportH, contentH),
                                viewportWidth = viewportW,
                                viewportHeight = viewportH,
                            ),
                        )
                    }
                }
            }

            LazyColumn(
                state = listState,
                modifier = modifier,
                contentPadding = contentPad,
                reverseLayout = reverseLayout,
                verticalArrangement = vArr,
                horizontalAlignment = hAlign,
                userScrollEnabled = userScrollEnabled,
            ) {
                items(items = items, key = { it.id }) { child ->
                    LayoutViews.ClearLayoutScopes {
                        NodeView(node = child)
                    }
                }
            }
        }

        registry.registerElement("LazyRow") { node, modifier, _ ->
            val session = LocalFyreSession.current
            val reducedMotion = LocalFyreReducedMotion.current
            val listState = rememberLazyListState()
            val density = LocalDensity.current.density.coerceAtLeast(0.5f)
            val items = node.renderableNonTemplateChildren()
            val hArr = parseHorizontalArrangement(
                raw = node.attributeValue("horizontalArrangement"),
                spacingAttr = node.attributeValue("spacing"),
            )
            val vAlign = parseVerticalAlignment(node.attributeValue("verticalAlignment"))
                ?: Alignment.Top
            val contentPad = parseDpString(node.attributeValue("contentPadding"))?.let { PaddingValues(it) }
                ?: PaddingValues(0.dp)
            val reverseLayout = node.boolAttribute("reverseLayout", default = false)
            val userScrollEnabled = node.boolAttribute("userScrollEnabled", default = true)

            val pendingForSelf = session?.store?.pendingScrollCommands?.get(node.id)
            LaunchedEffect(pendingForSelf?.requestID, reducedMotion) {
                if (pendingForSelf is FyreScrollCommand.ScrollTo) {
                    val targetPx = (pendingForSelf.x * density).roundToInt().coerceAtLeast(0)
                    if (pendingForSelf.animated && !reducedMotion) {
                        listState.animateScrollToItem(0, targetPx)
                    } else {
                        listState.scrollToItem(0, targetPx)
                    }
                    session.store.consumeScrollCommand(node.id, pendingForSelf.requestID)
                }
            }
            val childIntoView = session?.store?.pendingScrollCommands?.values?.firstOrNull { cmd ->
                cmd is FyreScrollCommand.ScrollIntoView && items.any { it.id == cmd.nodeID }
            }
            LaunchedEffect(childIntoView?.requestID, reducedMotion) {
                if (childIntoView != null) {
                    val idx = items.indexOfFirst { it.id == childIntoView.nodeID }
                    if (idx >= 0) {
                        if (childIntoView.animated && !reducedMotion) {
                            listState.animateScrollToItem(idx)
                        } else {
                            listState.scrollToItem(idx)
                        }
                    }
                    session.store.consumeScrollCommand(childIntoView.nodeID, childIntoView.requestID)
                }
            }

            LaunchedEffect(listState, session) {
                if (session != null) {
                    snapshotFlow {
                        listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
                    }.collect { (index, offsetPx) ->
                        val layoutInfo = listState.layoutInfo
                        val viewportH = layoutInfo.viewportSize.height / density.toDouble()
                        val viewportW = layoutInfo.viewportSize.width / density.toDouble()
                        val approxItemW = layoutInfo.visibleItemsInfo.firstOrNull()?.size ?: 0
                        val scrollX = (index * approxItemW + offsetPx) / density.toDouble()
                        val contentW = (layoutInfo.totalItemsCount * approxItemW) / density.toDouble()
                        session.geometry.updateScrollMetrics(
                            nodeID = node.id,
                            metrics = FyreScrollMetrics(
                                scrollX = scrollX,
                                contentWidth = maxOf(viewportW, contentW),
                                contentHeight = viewportH,
                                viewportWidth = viewportW,
                                viewportHeight = viewportH,
                            ),
                        )
                    }
                }
            }

            LazyRow(
                state = listState,
                modifier = modifier,
                contentPadding = contentPad,
                reverseLayout = reverseLayout,
                horizontalArrangement = hArr,
                verticalAlignment = vAlign,
                userScrollEnabled = userScrollEnabled,
            ) {
                items(items = items, key = { it.id }) { child ->
                    LayoutViews.ClearLayoutScopes {
                        NodeView(node = child)
                    }
                }
            }
        }

        registry.registerElement("LazyVerticalGrid") { node, modifier, _ ->
            val session = LocalFyreSession.current
            val reducedMotion = LocalFyreReducedMotion.current
            val gridState = rememberLazyGridState()
            val density = LocalDensity.current.density.coerceAtLeast(0.5f)
            val items = node.renderableNonTemplateChildren()
            val columns = parseGridCells(node.attributeValue("columns"))
            val vArr = parseVerticalArrangement(
                raw = node.attributeValue("verticalArrangement"),
                spacingAttr = node.attributeValue("spacing"),
            )
            val hArr = parseHorizontalArrangement(
                raw = node.attributeValue("horizontalArrangement"),
                spacingAttr = node.attributeValue("horizontalSpacing") ?: node.attributeValue("spacing"),
            )
            val contentPad = parseDpString(node.attributeValue("contentPadding"))?.let { PaddingValues(it) }
                ?: PaddingValues(0.dp)

            val pendingForSelf = session?.store?.pendingScrollCommands?.get(node.id)
            LaunchedEffect(pendingForSelf?.requestID, reducedMotion) {
                if (pendingForSelf is FyreScrollCommand.ScrollTo) {
                    val targetPx = (pendingForSelf.y * density).roundToInt().coerceAtLeast(0)
                    if (pendingForSelf.animated && !reducedMotion) {
                        gridState.animateScrollToItem(0, targetPx)
                    } else {
                        gridState.scrollToItem(0, targetPx)
                    }
                    session.store.consumeScrollCommand(node.id, pendingForSelf.requestID)
                }
            }
            val childIntoView = session?.store?.pendingScrollCommands?.values?.firstOrNull { cmd ->
                cmd is FyreScrollCommand.ScrollIntoView && items.any { it.id == cmd.nodeID }
            }
            LaunchedEffect(childIntoView?.requestID, reducedMotion) {
                if (childIntoView != null) {
                    val idx = items.indexOfFirst { it.id == childIntoView.nodeID }
                    if (idx >= 0) {
                        if (childIntoView.animated && !reducedMotion) {
                            gridState.animateScrollToItem(idx)
                        } else {
                            gridState.scrollToItem(idx)
                        }
                    }
                    session.store.consumeScrollCommand(childIntoView.nodeID, childIntoView.requestID)
                }
            }
            LaunchedEffect(gridState, session) {
                if (session != null) {
                    snapshotFlow {
                        gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset
                    }.collect { (index, offsetPx) ->
                        val layoutInfo = gridState.layoutInfo
                        val viewportH = layoutInfo.viewportSize.height / density.toDouble()
                        val viewportW = layoutInfo.viewportSize.width / density.toDouble()
                        val firstVisible = layoutInfo.visibleItemsInfo.firstOrNull()
                        val approxRowH = firstVisible?.size?.height ?: 0
                        val cols = layoutInfo.visibleItemsInfo.map { it.column }.distinct().size.coerceAtLeast(1)
                        val rowIndex = index / cols
                        val totalRows = (layoutInfo.totalItemsCount + cols - 1) / cols
                        val scrollY = (rowIndex * approxRowH + offsetPx) / density.toDouble()
                        val contentH = (totalRows * approxRowH) / density.toDouble()
                        session.geometry.updateScrollMetrics(
                            nodeID = node.id,
                            metrics = FyreScrollMetrics(
                                scrollY = scrollY,
                                contentWidth = viewportW,
                                contentHeight = maxOf(viewportH, contentH),
                                viewportWidth = viewportW,
                                viewportHeight = viewportH,
                            ),
                        )
                    }
                }
            }

            LazyVerticalGrid(
                columns = columns,
                state = gridState,
                modifier = modifier,
                contentPadding = contentPad,
                verticalArrangement = vArr,
                horizontalArrangement = hArr,
            ) {
                items(items = items, key = { it.id }) { child ->
                    LayoutViews.ClearLayoutScopes {
                        NodeView(node = child)
                    }
                }
            }
        }

        registry.registerElement("LazyHorizontalGrid") { node, modifier, _ ->
            val session = LocalFyreSession.current
            val reducedMotion = LocalFyreReducedMotion.current
            val gridState = rememberLazyGridState()
            val density = LocalDensity.current.density.coerceAtLeast(0.5f)
            val items = node.renderableNonTemplateChildren()
            val rows = parseGridCells(node.attributeValue("rows"))
            val hArr = parseHorizontalArrangement(
                raw = node.attributeValue("horizontalArrangement"),
                spacingAttr = node.attributeValue("spacing"),
            )
            val vArr = parseVerticalArrangement(
                raw = node.attributeValue("verticalArrangement"),
                spacingAttr = node.attributeValue("verticalSpacing") ?: node.attributeValue("spacing"),
            )
            val contentPad = parseDpString(node.attributeValue("contentPadding"))?.let { PaddingValues(it) }
                ?: PaddingValues(0.dp)

            val pendingForSelf = session?.store?.pendingScrollCommands?.get(node.id)
            LaunchedEffect(pendingForSelf?.requestID, reducedMotion) {
                if (pendingForSelf is FyreScrollCommand.ScrollTo) {
                    val targetPx = (pendingForSelf.x * density).roundToInt().coerceAtLeast(0)
                    if (pendingForSelf.animated && !reducedMotion) {
                        gridState.animateScrollToItem(0, targetPx)
                    } else {
                        gridState.scrollToItem(0, targetPx)
                    }
                    session.store.consumeScrollCommand(node.id, pendingForSelf.requestID)
                }
            }
            val childIntoView = session?.store?.pendingScrollCommands?.values?.firstOrNull { cmd ->
                cmd is FyreScrollCommand.ScrollIntoView && items.any { it.id == cmd.nodeID }
            }
            LaunchedEffect(childIntoView?.requestID, reducedMotion) {
                if (childIntoView != null) {
                    val idx = items.indexOfFirst { it.id == childIntoView.nodeID }
                    if (idx >= 0) {
                        if (childIntoView.animated && !reducedMotion) {
                            gridState.animateScrollToItem(idx)
                        } else {
                            gridState.scrollToItem(idx)
                        }
                    }
                    session.store.consumeScrollCommand(childIntoView.nodeID, childIntoView.requestID)
                }
            }
            LaunchedEffect(gridState, session) {
                if (session != null) {
                    snapshotFlow {
                        gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset
                    }.collect { (index, offsetPx) ->
                        val layoutInfo = gridState.layoutInfo
                        val viewportH = layoutInfo.viewportSize.height / density.toDouble()
                        val viewportW = layoutInfo.viewportSize.width / density.toDouble()
                        val firstVisible = layoutInfo.visibleItemsInfo.firstOrNull()
                        val approxColW = firstVisible?.size?.width ?: 0
                        val rowCount = layoutInfo.visibleItemsInfo.map { it.row }.distinct().size.coerceAtLeast(1)
                        val colIndex = index / rowCount
                        val totalCols = (layoutInfo.totalItemsCount + rowCount - 1) / rowCount
                        val scrollX = (colIndex * approxColW + offsetPx) / density.toDouble()
                        val contentW = (totalCols * approxColW) / density.toDouble()
                        session.geometry.updateScrollMetrics(
                            nodeID = node.id,
                            metrics = FyreScrollMetrics(
                                scrollX = scrollX,
                                contentWidth = maxOf(viewportW, contentW),
                                contentHeight = viewportH,
                                viewportWidth = viewportW,
                                viewportHeight = viewportH,
                            ),
                        )
                    }
                }
            }

            LazyHorizontalGrid(
                rows = rows,
                state = gridState,
                modifier = modifier,
                contentPadding = contentPad,
                horizontalArrangement = hArr,
                verticalArrangement = vArr,
            ) {
                items(items = items, key = { it.id }) { child ->
                    LayoutViews.ClearLayoutScopes {
                        NodeView(node = child)
                    }
                }
            }
        }

        registry.registerElement("HorizontalPager") { node, modifier, _ ->
            val session = LocalFyreSession.current
            val isFrozen = LocalFyreIsFrozenSnapshot.current
            val reducedMotion = LocalFyreReducedMotion.current
            val pages = node.renderableNonTemplateChildren()
            val targetPage = when (val cs = node.controlState) {
                is FyreControlState.Selection -> cs.values.firstOrNull()?.toIntOrNull()
                else -> null
            } ?: node.intAttribute("selectedPage") ?: node.intAttribute("page") ?: 0
            val safeInitial = if (pages.isEmpty()) 0 else targetPage.coerceIn(0, pages.lastIndex)
            val pagerState = rememberPagerState(initialPage = safeInitial, pageCount = { pages.size })
            val pageSpacing = parseDpString(node.attributeValue("pageSpacing") ?: node.attributeValue("spacing")) ?: 0.dp
            val userScrollEnabled = node.boolAttribute("userScrollEnabled", default = true)

            LaunchedEffect(targetPage, pages.size, node.serverControlSyncRevision, reducedMotion) {
                if (pages.isNotEmpty()) {
                    val clamped = targetPage.coerceIn(0, pages.lastIndex)
                    if (pagerState.currentPage != clamped) {
                        if (reducedMotion) pagerState.scrollToPage(clamped) else pagerState.animateScrollToPage(clamped)
                    }
                }
            }

            LaunchedEffect(pagerState, session, isFrozen) {
                if (session != null && !isFrozen) {
                    var lastSent = pagerState.settledPage
                    snapshotFlow { pagerState.settledPage }.collect { page ->
                        if (page != lastSent) {
                            lastSent = page
                            session.editControl(node, FyreControlState.Selection(listOf(page.toString())))
                            session.dispatchCustomEvent(node, "pageChanged", """{"page":$page}""")
                        }
                    }
                }
            }

            HorizontalPager(
                state = pagerState,
                modifier = modifier,
                pageSpacing = pageSpacing,
                userScrollEnabled = userScrollEnabled,
            ) { index ->
                pages.getOrNull(index)?.let { child ->
                    LayoutViews.ClearLayoutScopes {
                        NodeView(node = child)
                    }
                }
            }
        }

        registry.registerElement("ListItem") { node, modifier, resolvedStyle ->
            val headlineSlot = node.templateChild("headlineContent")
            val supportingSlot = node.templateChild("supportingContent")
            val overlineSlot = node.templateChild("overlineContent")
            val leadingSlot = node.templateChild("leadingContent")
            val trailingSlot = node.templateChild("trailingContent")

            val headlineText = node.attributeValue("headline") ?: node.textContent.trim()
            val supportingText = node.attributeValue("supporting")
            val overlineText = node.attributeValue("overline")
            val containerColor = resolvedStyle.containerColor
                ?: parseColorString(node.attributeValue("containerColor"))
                ?: Color.Unspecified
            val explicitHeadlineColor = resolvedStyle.contentColor
                ?: parseColorString(node.attributeValue("headlineColor"))
            val headlineColor = explicitHeadlineColor
                ?: if (containerColor != Color.Unspecified) {
                    LayoutViews.resolveContrastContentColor(containerColor)
                } else {
                    Color.Unspecified
                }
            val elevDp = resolvedStyle.shadowElevation
                ?: parseDpString(node.attributeValue("shadowElevation"))
                ?: resolvedStyle.tonalElevation
                ?: parseDpString(node.attributeValue("tonalElevation"))
            val elevation = if (elevDp != null) {
                ListItemDefaults.elevation(elevation = elevDp)
            } else {
                ListItemDefaults.elevation()
            }

            ListItem(
                modifier = modifier,
                leadingContent = leadingSlot?.let { slot -> { LayoutViews.ClearLayoutScopes { NodeView(slot) } } },
                trailingContent = trailingSlot?.let { slot -> { LayoutViews.ClearLayoutScopes { NodeView(slot) } } },
                overlineContent = when {
                    overlineSlot != null -> ({ LayoutViews.ClearLayoutScopes { NodeView(overlineSlot) } })
                    !overlineText.isNullOrBlank() -> ({ Text(overlineText) })
                    else -> null
                },
                supportingContent = when {
                    supportingSlot != null -> ({ LayoutViews.ClearLayoutScopes { NodeView(supportingSlot) } })
                    !supportingText.isNullOrBlank() -> ({ Text(supportingText) })
                    else -> null
                },
                colors = ListItemDefaults.colors(
                    containerColor = containerColor,
                    contentColor = headlineColor,
                ),
                elevation = elevation,
            ) {
                LayoutViews.ClearLayoutScopes {
                    ApplyResolvedTextStyle(resolvedStyle) {
                        if (headlineSlot != null) NodeView(headlineSlot) else Text(headlineText)
                    }
                }
            }
        }

        registry.registerElement("TabRow") { node, modifier, resolvedStyle ->
            RenderTabRow(node = node, modifier = modifier, resolvedStyle = resolvedStyle, secondary = false)
        }

        registry.registerElement("SecondaryTabRow") { node, modifier, resolvedStyle ->
            RenderTabRow(node = node, modifier = modifier, resolvedStyle = resolvedStyle, secondary = true)
        }

        registry.registerElement("Tab") { node, modifier, resolvedStyle ->
            val session = LocalFyreSession.current
            val isFrozen = LocalFyreIsFrozenSnapshot.current
            val selected = node.boolAttribute("selected", default = false)
            val enabled = !node.isDisabled
            val textSlot = node.templateChild("text")
            val iconSlot = node.templateChild("icon")
            val iconName = node.attributeValue("icon")
            val labelText = node.attributeValue("text") ?: node.attributeValue("title") ?: node.textContent.trim()

            Tab(
                selected = selected,
                onClick = {
                    if (!isFrozen) {
                        session?.activate(node)
                        val parent = node.parent
                        if (parent != null && (parent.tagName == "TabRow" || parent.tagName == "SecondaryTabRow")) {
                            val siblings = parent.renderableNonTemplateChildren()
                            val idx = siblings.indexOfFirst { it.id == node.id }
                            if (idx >= 0) {
                                session?.editControl(parent, FyreControlState.Selection(listOf(idx.toString())))
                            }
                        }
                    }
                },
                modifier = modifier,
                enabled = enabled,
                text = if (textSlot != null || labelText.isNotEmpty()) {
                    {
                        LayoutViews.ClearLayoutScopes {
                            ApplyResolvedTextStyle(resolvedStyle) {
                                if (textSlot != null) NodeView(textSlot) else Text(labelText)
                            }
                        }
                    }
                } else {
                    null
                },
                icon = when {
                    iconSlot != null -> ({ LayoutViews.ClearLayoutScopes { NodeView(iconSlot) } })
                    !iconName.isNullOrBlank() -> ({ RenderMaterialIconByName(iconName, contentDescription = labelText) })
                    else -> null
                },
            )
        }

        registry.registerElement("GroupBox") { node, modifier, resolvedStyle ->
            val title = node.attributeValue("title") ?: node.attributeValue("label")
            val labelSlot = node.templateChild("label")
            OutlinedCard(modifier = modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CompositionLocalProvider(
                        LocalFyreColumnScope provides this,
                        LocalFyreRowScope provides null,
                        LocalFyreBoxScope provides null,
                    ) {
                        ApplyResolvedTextStyle(resolvedStyle) {
                            if (labelSlot != null) {
                                NodeView(labelSlot)
                            } else if (!title.isNullOrBlank()) {
                                Text(
                                    text = title,
                                    style = if (resolvedStyle.textStyle.hasAny) {
                                        MaterialTheme.typography.titleSmall.merge(LocalTextStyle.current)
                                    } else {
                                        MaterialTheme.typography.titleSmall
                                    },
                                    color = resolvedStyle.textStyle.color ?: MaterialTheme.colorScheme.primary,
                                )
                            }
                            for (child in node.renderableNonTemplateChildren()) {
                                key(child.id) { NodeView(child) }
                            }
                        }
                    }
                }
            }
        }

        registry.registerElement("Section") { node, modifier, resolvedStyle ->
            val headerSlot = node.templateChild("header")
            val footerSlot = node.templateChild("footer")
            val headerText = node.attributeValue("header") ?: node.attributeValue("title")
            val footerText = node.attributeValue("footer")
            Column(
                modifier = modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CompositionLocalProvider(
                    LocalFyreColumnScope provides this,
                    LocalFyreRowScope provides null,
                    LocalFyreBoxScope provides null,
                ) {
                    ApplyResolvedTextStyle(resolvedStyle) {
                        if (headerSlot != null) {
                            NodeView(headerSlot)
                        } else if (!headerText.isNullOrBlank()) {
                            Text(
                                text = headerText,
                                style = if (resolvedStyle.textStyle.hasAny) {
                                    MaterialTheme.typography.labelLarge.merge(LocalTextStyle.current)
                                } else {
                                    MaterialTheme.typography.labelLarge
                                },
                                color = resolvedStyle.textStyle.color ?: MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        for (child in node.renderableNonTemplateChildren()) {
                            key(child.id) { NodeView(child) }
                        }
                        if (footerSlot != null) {
                            Spacer(Modifier.height(2.dp))
                            NodeView(footerSlot)
                        } else if (!footerText.isNullOrBlank()) {
                            Text(
                                text = footerText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun RenderTabRow(
        node: FyreNode,
        modifier: Modifier,
        resolvedStyle: dev.fyre.jetpack.modifiers.FyreResolvedStyle,
        secondary: Boolean,
    ) {
        val tabs = node.renderableNonTemplateChildren()
        val rawIndex = when (val cs = node.controlState) {
            is FyreControlState.Selection -> cs.values.firstOrNull()?.toIntOrNull()
            else -> null
        } ?: node.intAttribute("selectedTabIndex")
            ?: tabs.indexOfFirst { it.boolAttribute("selected", default = false) }.takeIf { it >= 0 }
            ?: 0

        val safeIndex = if (tabs.isEmpty()) 0 else rawIndex.coerceIn(0, tabs.lastIndex)
        val containerColor = resolvedStyle.containerColor
            ?: parseColorString(node.attributeValue("containerColor"))
            ?: MaterialTheme.colorScheme.surface
        val contentColor = resolvedStyle.contentColor
            ?: parseColorString(node.attributeValue("contentColor"))
            ?: MaterialTheme.colorScheme.primary

        if (secondary) {
            SecondaryTabRow(
                selectedTabIndex = safeIndex,
                modifier = modifier,
                containerColor = containerColor,
                contentColor = contentColor,
            ) {
                LayoutViews.ClearLayoutScopes {
                    for (tab in tabs) {
                        key(tab.id) { NodeView(tab) }
                    }
                }
            }
        } else {
            PrimaryTabRow(
                selectedTabIndex = safeIndex,
                modifier = modifier,
                containerColor = containerColor,
                contentColor = contentColor,
            ) {
                LayoutViews.ClearLayoutScopes {
                    for (tab in tabs) {
                        key(tab.id) { NodeView(tab) }
                    }
                }
            }
        }
    }

    internal fun parseGridCells(raw: String?): GridCells {
        val trimmed = raw?.trim() ?: return GridCells.Fixed(2)
        trimmed.toIntOrNull()?.takeIf { it > 0 }?.let { return GridCells.Fixed(it) }
        val cleaned = trimmed.removePrefix("GridCells.")
        if (cleaned.startsWith("Fixed(", ignoreCase = true) && cleaned.endsWith(")")) {
            val count = cleaned.substringAfter('(').substringBeforeLast(')').trim().toIntOrNull()
            if (count != null && count > 0) return GridCells.Fixed(count)
        }
        if (cleaned.startsWith("Adaptive(", ignoreCase = true) && cleaned.endsWith(")")) {
            val dpStr = cleaned.substringAfter('(').substringBeforeLast(')').trim()
            val dp = parseDpString(dpStr)
            if (dp != null && dp > 0.dp) return GridCells.Adaptive(dp)
        }
        if (cleaned.startsWith("FixedSize(", ignoreCase = true) && cleaned.endsWith(")")) {
            val dpStr = cleaned.substringAfter('(').substringBeforeLast(')').trim()
            val dp = parseDpString(dpStr)
            if (dp != null && dp > 0.dp) return GridCells.FixedSize(dp)
        }
        return GridCells.Fixed(2)
    }
}
