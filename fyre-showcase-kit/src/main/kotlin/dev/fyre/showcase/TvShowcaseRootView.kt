package dev.fyre.showcase

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.fyre.bridge.FyreConnectionState
import dev.fyre.bridge.FyreTargetPlatform
import dev.fyre.jetpack.core.FyreTabSession
import dev.fyre.jetpack.core.FyreView
import dev.fyre.jetpack.core.buildLiveClientProfile
import dev.fyre.showcase.fixtures.ShowcaseFixtures
import kotlinx.coroutines.launch
import java.util.Locale

private val TvCanvasBackground = Color(0xFF0B0F1A)
private val TvRailSurface = Color(0xFF131A29)
private val TvCardSurface = Color(0xFF161D2E)
private val TvFocusedSurface = Color(0xFF1E293B)
private val TvBorderSubtle = Color(0xFF23304A)
private val TvFocusRingColor = Color(0xFF93C5FD)
private val TvTextPrimary = Color(0xFFF1F5F9)
private val TvTextSecondary = Color(0xFF94A3B8)

private val TvDarkColorScheme = darkColorScheme(
    primary = Color(0xFF60A5FA),
    onPrimary = Color(0xFF061326),
    primaryContainer = Color(0xFF1E3A8A),
    onPrimaryContainer = Color(0xFFDBEAFE),
    secondary = Color(0xFF818CF8),
    onSecondary = Color(0xFF0E1338),
    secondaryContainer = Color(0xFF272E4F),
    onSecondaryContainer = Color(0xFFE0E7FF),
    background = TvCanvasBackground,
    onBackground = TvTextPrimary,
    surface = TvRailSurface,
    onSurface = TvTextPrimary,
    surfaceVariant = TvCardSurface,
    onSurfaceVariant = TvTextSecondary,
    surfaceContainerLowest = Color(0xFF090D16),
    surfaceContainerLow = Color(0xFF111827),
    surfaceContainer = TvCardSurface,
    surfaceContainerHigh = TvFocusedSurface,
    surfaceContainerHighest = Color(0xFF28354C),
    outline = Color(0xFF334155),
    outlineVariant = TvBorderSubtle,
    error = Color(0xFFF87171),
    onError = Color(0xFF450A0A),
    errorContainer = Color(0xFF450A0A),
    onErrorContainer = Color(0xFFFECACA),
)

/**
 * 10-foot Android TV living-room root shell for the 16-screen Fyre Jetpack Showcase.
 *
 * Applies TV overscan-safe margins (`48.dp` horizontal / `27.dp` vertical on 10-foot screens),
 * D-pad focusable cards with crisp `3.dp` high-contrast focus rings, a persistent left route
 * navigation rail, a full-height live [FyreView] stage, and a non-colliding trailing Source
 * Inspector side panel.
 */
@Composable
fun TvShowcaseRootView(
    initialRoute: ShowcaseRoute = ShowcaseRoute.COUNTER,
    controller: ShowcaseController = LocalContext.current.applicationContext.let { appCtx ->
        remember(appCtx) { ShowcaseController(initialRoute = initialRoute, appContext = appCtx) }
    },
    modifier: Modifier = Modifier,
    manageLifecycle: Boolean = true,
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val tvProfile = remember(context, configuration, density, layoutDirection) {
        buildLiveClientProfile(
            context = context,
            configuration = configuration,
            densityScale = density.density,
            fontScale = density.fontScale,
            layoutDirection = layoutDirection,
            isDarkTheme = true,
            targetOverride = FyreTargetPlatform.ANDROID_TV,
        )
    }

    LaunchedEffect(controller) {
        controller.engine.syncClientProfile(tvProfile)
        controller.start()
    }

    LaunchedEffect(initialRoute) {
        if (controller.selectedRoute != initialRoute) {
            controller.selectRoute(initialRoute)
        }
    }

    DisposableEffect(controller, manageLifecycle) {
        onDispose {
            if (manageLifecycle) {
                controller.shutdownAsync()
            }
        }
    }

    TvShowcaseShell(
        controller = controller,
        modifier = modifier,
    )
}

@Composable
internal fun TvShowcaseShell(
    controller: ShowcaseController,
    modifier: Modifier = Modifier,
) {
    val coroutineScope = rememberCoroutineScope()
    val activeRoute = controller.selectedRoute
    val activeSession = controller.sessionsByRoute[activeRoute]

    MaterialTheme(colorScheme = TvDarkColorScheme) {
        Surface(
            color = TvCanvasBackground,
            contentColor = TvTextPrimary,
            modifier = modifier.fillMaxSize(),
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val isLivingRoomViewport = maxWidth >= 720.dp
                val overscanHorizontal = if (maxWidth >= 900.dp) {
                    48.dp
                } else if (isLivingRoomViewport) {
                    32.dp
                } else {
                    12.dp
                }
                val overscanVertical = if (maxHeight >= 500.dp) {
                    27.dp
                } else if (maxHeight >= 420.dp) {
                    20.dp
                } else {
                    12.dp
                }
                val railWidth = if (isLivingRoomViewport) 260.dp else 176.dp
                val sectionGap = if (isLivingRoomViewport) 20.dp else 10.dp

                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = overscanHorizontal, vertical = overscanVertical),
                    horizontalArrangement = Arrangement.spacedBy(sectionGap),
                ) {
                    TvNavigationRail(
                        controller = controller,
                        selectedRoute = activeRoute,
                        onSelectRoute = { route ->
                            coroutineScope.launch { controller.selectRoute(route) }
                        },
                        modifier = Modifier
                            .width(railWidth)
                            .fillMaxHeight(),
                    )

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        TvHeaderBar(
                            route = activeRoute,
                            session = activeSession,
                            latestLatencyMs = controller.latestCommitLatencyMs,
                            isInspectorOpen = controller.showSourceInspector,
                            onToggleInspector = {
                                controller.showSourceInspector = !controller.showSourceInspector
                            },
                            onReload = {
                                coroutineScope.launch { controller.reloadCurrentRoute() }
                            },
                        )

                        when (activeRoute) {
                            ShowcaseRoute.DEVICE_NATIVE -> {
                                TvDeviceSimulatorBar(
                                    selectedTarget = controller.simulatedTarget,
                                    onSelectTarget = { target ->
                                        coroutineScope.launch { controller.selectSimulatedTarget(target) }
                                    },
                                )
                            }

                            ShowcaseRoute.LIFECYCLE_AND_PWA -> {
                                TvLifecycleSimulatorBar(
                                    isOfflineSimulated = controller.isOfflineSimulated,
                                    connectionState = activeSession?.connectionState,
                                    onOnline = { coroutineScope.launch { controller.simulateLifecycleOnline() } },
                                    onOfflineCacheHit = {
                                        coroutineScope.launch { controller.simulateLifecycleOfflineCacheHit() }
                                    },
                                    onOfflineCacheMiss = {
                                        coroutineScope.launch { controller.simulateLifecycleOfflineCacheMiss() }
                                    },
                                    onHttp503 = { coroutineScope.launch { controller.simulateLifecycleHttp503() } },
                                    onReconnect = { coroutineScope.launch { controller.reconnectLifecycle() } },
                                )
                            }

                            else -> Unit
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Surface(
                                color = TvCardSurface,
                                shape = RoundedCornerShape(20.dp),
                                border = BorderStroke(1.dp, TvBorderSubtle),
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                            ) {
                                if (activeSession != null) {
                                    FyreView(
                                        session = activeSession,
                                        modifier = Modifier.fillMaxSize(),
                                        reachability = controller.reachability,
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier.fillMaxSize(),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        CircularProgressIndicator(color = TvFocusRingColor)
                                    }
                                }
                            }

                            if (controller.showSourceInspector) {
                                TvSourceInspectorSidePanel(
                                    controller = controller,
                                    route = activeRoute,
                                    session = activeSession,
                                    onDismiss = { controller.showSourceInspector = false },
                                    modifier = Modifier
                                        .width(if (isLivingRoomViewport) 320.dp else 200.dp)
                                        .fillMaxHeight(),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TvNavigationRail(
    controller: ShowcaseController,
    selectedRoute: ShowcaseRoute,
    onSelectRoute: (ShowcaseRoute) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = TvRailSurface,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, TvBorderSubtle),
        modifier = modifier,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(Color(0xFF4F46E5).copy(alpha = 0.25f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Tv,
                        contentDescription = null,
                        tint = Color(0xFFA5B4FC),
                        modifier = Modifier.size(20.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Fyre Jetpack",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = TvTextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "Android TV · 10-Foot",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = TvTextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            HorizontalDivider(color = TvBorderSubtle)

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (section in ShowcaseSection.entries) {
                    item(key = "section_${section.name}") {
                        Text(
                            text = section.title.uppercase(Locale.US),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = TvTextSecondary,
                            modifier = Modifier.padding(start = 10.dp, top = 8.dp, bottom = 2.dp),
                        )
                    }
                    items(items = section.routes, key = { it.path }) { route ->
                        TvRailRouteCard(
                            route = route,
                            selected = route == selectedRoute,
                            onClick = { onSelectRoute(route) },
                        )
                    }
                }
            }

            HorizontalDivider(color = TvBorderSubtle)

            Text(
                text = "${controller.engine.registry.registeredElementNames.size} views · " +
                    "${controller.engine.registry.registeredModifierNames.size} mods · " +
                    "${ShowcaseRoute.entries.size} demos",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = TvTextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            )
        }
    }
}

@Composable
private fun TvRailRouteCard(
    route: ShowcaseRoute,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocusedByState by interactionSource.collectIsFocusedAsState()
    var isFocusedByCallback by remember { mutableStateOf(false) }
    val isFocused = isFocusedByState || isFocusedByCallback
    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.02f else 1.0f,
        label = "tv_rail_focus_scale",
    )

    val containerColor = when {
        isFocused -> TvFocusedSurface
        selected -> route.accentColor.copy(alpha = 0.22f)
        else -> Color.Transparent
    }
    val borderStroke = when {
        isFocused -> BorderStroke(3.dp, TvFocusRingColor)
        selected -> BorderStroke(1.dp, route.accentColor.copy(alpha = 0.7f))
        else -> null
    }

    Surface(
        color = containerColor,
        shape = RoundedCornerShape(14.dp),
        border = borderStroke,
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .onFocusChanged { isFocusedByCallback = it.isFocused }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(route.accentColor.copy(alpha = if (isFocused || selected) 0.30f else 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = route.icon,
                    contentDescription = null,
                    tint = route.accentColor,
                    modifier = Modifier.size(17.dp),
                )
            }
            Text(
                text = route.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected || isFocused) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected || isFocused) Color.White else TvTextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (selected) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(route.accentColor),
                )
            }
        }
    }
}

@Composable
private fun TvHeaderBar(
    route: ShowcaseRoute,
    session: FyreTabSession?,
    latestLatencyMs: Double?,
    isInspectorOpen: Boolean,
    onToggleInspector: () -> Unit,
    onReload: () -> Unit,
) {
    val displayPath = session?.currentURL
        ?.removePrefix(ShowcaseFixtures.BASE_ORIGIN)
        ?.ifBlank { route.path }
        ?: route.path
    val nodeCount = session?.store?.nodeCount ?: 0
    val diagCount = session?.debugDiagnostics?.size ?: 0
    val latencyText = latestLatencyMs?.let { String.format(Locale.US, "%.2f ms", it) } ?: "-- ms"

    Surface(
        color = TvRailSurface,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, TvBorderSubtle),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(route.accentColor.copy(alpha = 0.22f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = route.icon,
                    contentDescription = null,
                    tint = route.accentColor,
                    modifier = Modifier.size(19.dp),
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = route.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "$displayPath · $nodeCount nodes · $latencyText · diag: $diagCount",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = if (diagCount > 0) Color(0xFFF87171) else TvTextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            TvActionPillButton(
                label = if (isInspectorOpen) "Hide Source" else "Source",
                icon = Icons.Filled.Code,
                highlighted = isInspectorOpen,
                onClick = onToggleInspector,
            )

            TvActionPillButton(
                label = "Reload",
                icon = Icons.Filled.Refresh,
                highlighted = false,
                onClick = onReload,
            )
        }
    }
}

@Composable
private fun TvActionPillButton(
    label: String,
    icon: ImageVector?,
    highlighted: Boolean,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocusedByState by interactionSource.collectIsFocusedAsState()
    var isFocusedByCallback by remember { mutableStateOf(false) }
    val isFocused = isFocusedByState || isFocusedByCallback

    val bgColor = when {
        isFocused -> Color(0xFF2563EB)
        highlighted -> Color(0xFF1E3A8A)
        else -> TvCardSurface
    }
    val borderStroke = when {
        isFocused -> BorderStroke(3.dp, TvFocusRingColor)
        highlighted -> BorderStroke(1.dp, Color(0xFF60A5FA))
        else -> BorderStroke(1.dp, TvBorderSubtle)
    }

    Surface(
        color = bgColor,
        shape = RoundedCornerShape(999.dp),
        border = borderStroke,
        modifier = Modifier
            .onFocusChanged { isFocusedByCallback = it.isFocused }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(16.dp),
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun TvDeviceSimulatorBar(
    selectedTarget: FyreTargetPlatform?,
    onSelectTarget: (FyreTargetPlatform?) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TvActionPillButton(
            label = "Device",
            icon = null,
            highlighted = selectedTarget == null,
            onClick = { onSelectTarget(null) },
        )
        for (target in FyreTargetPlatform.entries) {
            val label = when (target) {
                FyreTargetPlatform.ANDROID -> "Android"
                FyreTargetPlatform.TABLET -> "Tablet"
                FyreTargetPlatform.FOLDABLE -> "Foldable"
                FyreTargetPlatform.WEAR_OS -> "Wear OS"
                FyreTargetPlatform.ANDROID_TV -> "Android TV"
                FyreTargetPlatform.ANDROID_XR -> "XR"
            }
            TvActionPillButton(
                label = label,
                icon = null,
                highlighted = selectedTarget == target,
                onClick = { onSelectTarget(target) },
            )
        }
    }
}

@Composable
private fun TvLifecycleSimulatorBar(
    isOfflineSimulated: Boolean,
    connectionState: FyreConnectionState?,
    onOnline: () -> Unit,
    onOfflineCacheHit: () -> Unit,
    onOfflineCacheMiss: () -> Unit,
    onHttp503: () -> Unit,
    onReconnect: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TvActionPillButton(
            label = "Online",
            icon = null,
            highlighted = !isOfflineSimulated && connectionState == FyreConnectionState.Connected,
            onClick = onOnline,
        )
        TvActionPillButton(
            label = "Offline Cache Hit",
            icon = null,
            highlighted = isOfflineSimulated && connectionState == FyreConnectionState.Connected,
            onClick = onOfflineCacheHit,
        )
        TvActionPillButton(
            label = "Offline Miss",
            icon = null,
            highlighted = connectionState is FyreConnectionState.Disconnected,
            onClick = onOfflineCacheMiss,
        )
        TvActionPillButton(
            label = "HTTP 503",
            icon = null,
            highlighted = connectionState is FyreConnectionState.Error,
            onClick = onHttp503,
        )
        TvActionPillButton(
            label = "Reconnect",
            icon = null,
            highlighted = false,
            onClick = onReconnect,
        )
    }
}

@Composable
private fun TvSourceInspectorSidePanel(
    controller: ShowcaseController,
    route: ShowcaseRoute,
    session: FyreTabSession?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sourceText = controller.inspectorSource(tab = controller.inspectorTab, route = route)
    val diagnostics = session?.debugDiagnostics.orEmpty()

    Surface(
        color = TvRailSurface,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, TvBorderSubtle),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Source Inspector",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                    )
                    Text(
                        text = route.path,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = TvTextSecondary,
                    )
                }
                TvActionPillButton(
                    label = "Close",
                    icon = Icons.Filled.Close,
                    highlighted = false,
                    onClick = onDismiss,
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (tab in InspectorTab.entries) {
                    TvActionPillButton(
                        label = tab.label,
                        icon = null,
                        highlighted = controller.inspectorTab == tab,
                        onClick = { controller.inspectorTab = tab },
                    )
                }
            }

            if (diagnostics.isNotEmpty()) {
                Surface(
                    color = Color(0xFF450A0A),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "Diagnostics (${diagnostics.size})",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFFECACA),
                        )
                        diagnostics.takeLast(4).forEach { diag ->
                            Text(
                                text = "[${diag.code}] ${diag.message}",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = Color(0xFFFECACA),
                            )
                        }
                    }
                }
            }

            Surface(
                color = TvCanvasBackground,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, TvBorderSubtle),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState())
                        .padding(10.dp),
                ) {
                    Text(
                        text = sourceText,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = TvTextPrimary,
                    )
                }
            }

            Spacer(Modifier.height(2.dp))
        }
    }
}
