package dev.fyre.showcase

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.CompositionLocalProvider
import dev.fyre.bridge.FyreConnectionState
import dev.fyre.bridge.FyreTargetPlatform
import dev.fyre.jetpack.core.FyreTabSession
import dev.fyre.jetpack.core.FyreView
import dev.fyre.jetpack.core.buildLiveClientProfile
import kotlinx.coroutines.launch

private val WearOledBlack = Color(0xFF000000)
private val WearPillSurface = Color(0xFF141820)
private val WearElevatedPill = Color(0xFF1B2333)
private val WearBorderSubtle = Color(0xFF242F42)
private val WearTextPrimary = Color(0xFFF8FAFC)
private val WearTextSecondary = Color(0xFF94A3B8)
private val WearAccentBlue = Color(0xFF60A5FA)

private val WearDarkColorScheme = darkColorScheme(
    primary = WearAccentBlue,
    onPrimary = Color(0xFF041020),
    primaryContainer = Color(0xFF1E3A8A),
    onPrimaryContainer = Color(0xFFDBEAFE),
    secondary = Color(0xFF34D399),
    onSecondary = Color(0xFF022C22),
    secondaryContainer = Color(0xFF1F2937),
    onSecondaryContainer = Color(0xFFD1FAE5),
    background = WearOledBlack,
    onBackground = WearTextPrimary,
    surface = WearPillSurface,
    onSurface = WearTextPrimary,
    surfaceVariant = Color(0xFF1D2432),
    onSurfaceVariant = WearTextSecondary,
    surfaceContainerLowest = WearOledBlack,
    surfaceContainerLow = Color(0xFF0E121A),
    surfaceContainer = WearPillSurface,
    surfaceContainerHigh = Color(0xFF1D2432),
    surfaceContainerHighest = Color(0xFF263042),
    outline = Color(0xFF334155),
    outlineVariant = WearBorderSubtle,
    error = Color(0xFFF87171),
    onError = Color(0xFF450A0A),
    errorContainer = Color(0xFF450A0A),
    onErrorContainer = Color(0xFFFECACA),
)

/**
 * Circular-safe dark OLED Wear OS root shell for the 16-screen Fyre Jetpack Showcase.
 *
 * - Forces a pure-black OLED Material 3 dark theme (`Color.Black` canvas, `Color(0xFF141820)`
 *   pill cards) with generous round-screen bezel insets (`>= 22.dp` / `~14%` horizontal, `28.dp`
 *   top, `42.dp` bottom) when [android.content.res.Configuration.isScreenRound] is true.
 * - Opens on a compact vertical pill route picker (`"Fyre Watch"`) when [initialRoute] is `null`,
 *   or launches straight into the live [FyreView] detail view when [initialRoute] is supplied
 *   (e.g. via `--es route /vss`).
 */
@Composable
fun WearShowcaseRootView(
    initialRoute: ShowcaseRoute? = null,
    routeRequestVersion: Int = 0,
    controller: ShowcaseController = LocalContext.current.applicationContext.let { appCtx ->
        remember(appCtx) {
            ShowcaseController(
                initialRoute = initialRoute ?: ShowcaseRoute.COUNTER,
                appContext = appCtx,
            )
        }
    },
    modifier: Modifier = Modifier,
    manageLifecycle: Boolean = true,
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val wearProfile = remember(context, configuration, density, layoutDirection) {
        buildLiveClientProfile(
            context = context,
            configuration = configuration,
            densityScale = density.density,
            fontScale = density.fontScale,
            layoutDirection = layoutDirection,
            isDarkTheme = true,
            targetOverride = FyreTargetPlatform.WEAR_OS,
        )
    }

    LaunchedEffect(controller) {
        controller.engine.syncClientProfile(wearProfile)
        if (!controller.engine.isStarted) {
            controller.engine.start()
        }
        if (initialRoute != null) {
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

    WearShowcaseShell(
        controller = controller,
        explicitRoute = initialRoute,
        routeRequestVersion = routeRequestVersion,
        startInDetail = initialRoute != null,
        modifier = modifier,
    )
}

@Composable
internal fun WearShowcaseShell(
    controller: ShowcaseController,
    explicitRoute: ShowcaseRoute? = null,
    routeRequestVersion: Int = 0,
    startInDetail: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val isRound = configuration.isScreenRound
    val wearProfile = remember(context, configuration, density, layoutDirection) {
        buildLiveClientProfile(
            context = context,
            configuration = configuration,
            densityScale = density.density,
            fontScale = density.fontScale,
            layoutDirection = layoutDirection,
            isDarkTheme = true,
            targetOverride = FyreTargetPlatform.WEAR_OS,
        )
    }

    var showingDetail by remember { mutableStateOf(startInDetail) }

    LaunchedEffect(explicitRoute, routeRequestVersion) {
        if (explicitRoute != null) {
            controller.engine.syncClientProfile(wearProfile)
            controller.selectRoute(explicitRoute)
            showingDetail = true
        }
    }

    val activeRoute = controller.selectedRoute
    val activeSession = controller.sessionsByRoute[activeRoute]

    MaterialTheme(colorScheme = WearDarkColorScheme) {
        Surface(
            color = WearOledBlack,
            contentColor = WearTextPrimary,
            modifier = modifier.fillMaxSize(),
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val pickerHorizontalInset: Dp = if (isRound) {
                    maxOf(20.dp, maxWidth * 0.12f).coerceAtMost(30.dp)
                } else {
                    10.dp
                }
                val pickerTopInset: Dp = if (isRound) 26.dp else 10.dp
                val pickerBottomInset: Dp = if (isRound) 38.dp else 12.dp

                val detailHorizontalInset: Dp = if (isRound) 14.dp else 8.dp
                val detailTopInset: Dp = if (isRound) 14.dp else 8.dp
                val detailBottomInset: Dp = if (isRound) 14.dp else 8.dp
                val useCompactWatchScale = isRound || maxWidth < 260.dp

                if (!showingDetail) {
                    WearRoutePickerView(
                        selectedRoute = activeRoute,
                        horizontalInset = pickerHorizontalInset,
                        topInset = pickerTopInset,
                        bottomInset = pickerBottomInset,
                        onSelectRoute = { route ->
                            showingDetail = true
                            coroutineScope.launch {
                                controller.selectRoute(route)
                            }
                        },
                    )
                } else {
                    WearRouteDetailView(
                        controller = controller,
                        route = activeRoute,
                        session = activeSession,
                        horizontalInset = detailHorizontalInset,
                        topInset = detailTopInset,
                        bottomInset = detailBottomInset,
                        useCompactWatchScale = useCompactWatchScale,
                        onBackToPicker = {
                            if (activeRoute == ShowcaseRoute.LIFECYCLE_AND_PWA && controller.isOfflineSimulated) {
                                coroutineScope.launch { controller.setOfflineMode(false) }
                            }
                            showingDetail = false
                        },
                        onReload = {
                            coroutineScope.launch { controller.reloadCurrentRoute() }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun WearRoutePickerView(
    selectedRoute: ShowcaseRoute,
    horizontalInset: Dp,
    topInset: Dp,
    bottomInset: Dp,
    onSelectRoute: (ShowcaseRoute) -> Unit,
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(WearOledBlack),
        contentPadding = PaddingValues(
            start = horizontalInset,
            end = horizontalInset,
            top = topInset,
            bottom = bottomInset,
        ),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        item(key = "wear_header") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Watch,
                        contentDescription = null,
                        tint = WearAccentBlue,
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = "Fyre Watch",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = "${ShowcaseRoute.entries.size} VML Demos",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = WearTextSecondary,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                )
            }
        }

        items(items = ShowcaseRoute.entries, key = { it.path }) { route ->
            WearRoutePill(
                route = route,
                isActive = route == selectedRoute,
                onClick = { onSelectRoute(route) },
            )
        }
    }
}

@Composable
private fun WearRoutePill(
    route: ShowcaseRoute,
    isActive: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        color = if (isActive) route.accentColor.copy(alpha = 0.22f) else WearPillSurface,
        shape = CircleShape,
        border = BorderStroke(
            width = 1.dp,
            color = if (isActive) route.accentColor.copy(alpha = 0.65f) else WearBorderSubtle,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(route.accentColor.copy(alpha = 0.22f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = route.icon,
                    contentDescription = null,
                    tint = route.accentColor,
                    modifier = Modifier.size(15.dp),
                )
            }
            Text(
                text = route.watchTitle,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = WearTextSecondary,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
private fun WearRouteDetailView(
    controller: ShowcaseController,
    route: ShowcaseRoute,
    session: FyreTabSession?,
    horizontalInset: Dp,
    topInset: Dp,
    bottomInset: Dp,
    useCompactWatchScale: Boolean,
    onBackToPicker: () -> Unit,
    onReload: () -> Unit,
) {
    val coroutineScope = rememberCoroutineScope()
    val baseDensity = LocalDensity.current
    val watchContentDensity = remember(baseDensity, useCompactWatchScale) {
        if (useCompactWatchScale) {
            // Scale phone-authored VML layouts (~360dp wide) proportionally into the ~200dp
            // round watch viewport so headers, badges, and buttons stay crisp and legible.
            Density(
                density = (baseDensity.density * 0.56f).coerceAtLeast(1.0f),
                fontScale = baseDensity.fontScale,
            )
        } else {
            baseDensity
        }
    }
    val nodeCount = session?.store?.nodeCount ?: 0
    val diagCount = session?.debugDiagnostics?.size ?: 0

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(WearOledBlack)
            .padding(
                start = horizontalInset,
                end = horizontalInset,
                top = topInset,
                bottom = bottomInset,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // Slim top back chip kept narrow and centered inside the top circular arc.
        Surface(
            color = WearElevatedPill,
            shape = CircleShape,
            border = BorderStroke(1.dp, WearBorderSubtle),
            modifier = Modifier.clickable(role = Role.Button, onClick = onBackToPicker),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "← Routes",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1,
                )
                Box(
                    modifier = Modifier
                        .size(4.dp)
                        .clip(CircleShape)
                        .background(route.accentColor),
                )
                Text(
                    text = route.watchTitle,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    color = WearTextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (route == ShowcaseRoute.LIFECYCLE_AND_PWA) {
            WearLifecycleCompactBar(
                isOfflineSimulated = controller.isOfflineSimulated,
                connectionState = session?.connectionState,
                onOnline = { coroutineScope.launch { controller.simulateLifecycleOnline() } },
                onCacheHit = { coroutineScope.launch { controller.simulateLifecycleOfflineCacheHit() } },
                onMiss = { coroutineScope.launch { controller.simulateLifecycleOfflineCacheMiss() } },
                onHttp503 = { coroutineScope.launch { controller.simulateLifecycleHttp503() } },
            )
        }

        // Live FyreView inside a full-bleed dark OLED rounded watch viewport.
        Surface(
            color = WearPillSurface,
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(1.dp, WearBorderSubtle),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            if (session != null) {
                CompositionLocalProvider(LocalDensity provides watchContentDensity) {
                    FyreView(
                        session = session,
                        modifier = Modifier.fillMaxSize(),
                        reachability = controller.reachability,
                    )
                }
            } else {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        color = WearAccentBlue,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        // Minimal bottom telemetry line centered cleanly inside the bottom circular arc.
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                text = "$nodeCount nodes · $diagCount diag",
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace,
                color = if (diagCount > 0) Color(0xFFF87171) else WearTextSecondary,
                maxLines = 1,
            )
            Box(
                modifier = Modifier
                    .size(16.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onReload),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Refresh,
                    contentDescription = "Reload",
                    tint = WearAccentBlue,
                    modifier = Modifier.size(11.dp),
                )
            }
        }
    }
}

@Composable
private fun WearLifecycleCompactBar(
    isOfflineSimulated: Boolean,
    connectionState: FyreConnectionState?,
    onOnline: () -> Unit,
    onCacheHit: () -> Unit,
    onMiss: () -> Unit,
    onHttp503: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WearMiniChip(
            label = "Online",
            selected = !isOfflineSimulated && connectionState == FyreConnectionState.Connected,
            onClick = onOnline,
        )
        WearMiniChip(
            label = "Cache",
            selected = isOfflineSimulated && connectionState == FyreConnectionState.Connected,
            onClick = onCacheHit,
        )
        WearMiniChip(
            label = "Miss",
            selected = connectionState is FyreConnectionState.Disconnected,
            onClick = onMiss,
        )
        WearMiniChip(
            label = "503",
            selected = connectionState is FyreConnectionState.Error,
            onClick = onHttp503,
        )
        Spacer(Modifier.width(2.dp))
    }
    Spacer(Modifier.height(0.dp))
}

@Composable
private fun WearMiniChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        color = if (selected) Color(0xFF1E3A8A) else WearElevatedPill,
        shape = CircleShape,
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) WearAccentBlue else WearBorderSubtle,
        ),
        modifier = Modifier.clickable(role = Role.Button, onClick = onClick),
    ) {
        Text(
            text = label,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}
