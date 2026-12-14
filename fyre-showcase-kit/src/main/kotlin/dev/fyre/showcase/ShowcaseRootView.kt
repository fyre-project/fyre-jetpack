package dev.fyre.showcase

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PermanentDrawerSheet
import androidx.compose.material3.PermanentNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.rememberDrawerState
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
import androidx.compose.ui.graphics.luminance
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
import dev.fyre.jetpack.core.detectAndroidTargetPlatform
import dev.fyre.showcase.fixtures.ShowcaseFixtures
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Adaptive multi-device Material 3 root UI for the 16-screen Fyre Jetpack Showcase across
 * **Phone, Tablet, Foldable, Android TV, Wear OS, and Android XR**.
 *
 * Automatically dispatches via [detectAndroidTargetPlatform] to:
 * - **Wear OS**: Circular-safe dark OLED [WearShowcaseRootView] pill picker & detail shell.
 * - **Android TV**: Overscan-safe 10-foot D-pad focusable [TvShowcaseRootView] rail & canvas.
 * - **Android XR**: Spatial floating-glass [XrShowcaseRootView] with detached orbiter controls.
 * - **Phone / Tablet / Foldable**: Material 3 adaptive drawer (`PermanentNavigationDrawer` at
 *   `>= 840dp` wide, `ModalNavigationDrawer` + `TopAppBar` below `840dp`) with contextual
 *   simulator bars and live Source Inspector sheet (`VML`, `jetpack.vss`, `tokens.vss`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShowcaseRootView(
    initialRoute: ShowcaseRoute = ShowcaseRoute.COUNTER,
    routeRequestVersion: Int = 0,
    controller: ShowcaseController = LocalContext.current.applicationContext.let { appCtx ->
        remember(appCtx) { ShowcaseController(initialRoute = initialRoute, appContext = appCtx) }
    },
    modifier: Modifier = Modifier,
    targetPlatformOverride: FyreTargetPlatform? = null,
    startWatchInDetail: Boolean = false,
    manageLifecycle: Boolean = true,
) {
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val systemDark = isSystemInDarkTheme()
    val detectedPlatform = targetPlatformOverride ?: remember(context, configuration) {
        detectAndroidTargetPlatform(context = context, configuration = configuration)
    }
    val initialProfile = remember(context, configuration, density, layoutDirection, systemDark, detectedPlatform) {
        val isDark = systemDark ||
            detectedPlatform == FyreTargetPlatform.ANDROID_TV ||
            detectedPlatform == FyreTargetPlatform.WEAR_OS ||
            detectedPlatform == FyreTargetPlatform.ANDROID_XR
        buildLiveClientProfile(
            context = context,
            configuration = configuration,
            densityScale = density.density,
            fontScale = density.fontScale,
            layoutDirection = layoutDirection,
            isDarkTheme = isDark,
            targetOverride = detectedPlatform,
        )
    }

    LaunchedEffect(controller, detectedPlatform, startWatchInDetail) {
        controller.engine.syncClientProfile(initialProfile)
        if (detectedPlatform == FyreTargetPlatform.WEAR_OS && !startWatchInDetail) {
            if (!controller.engine.isStarted) {
                controller.engine.start()
            }
        } else {
            controller.start()
        }
    }

    LaunchedEffect(initialRoute, routeRequestVersion) {
        if (controller.selectedRoute != initialRoute || routeRequestVersion > 0) {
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

    when (detectedPlatform) {
        FyreTargetPlatform.WEAR_OS -> {
            WearShowcaseShell(
                controller = controller,
                explicitRoute = if (startWatchInDetail || routeRequestVersion > 0) initialRoute else null,
                routeRequestVersion = routeRequestVersion,
                startInDetail = startWatchInDetail,
                modifier = modifier,
            )
            return
        }

        FyreTargetPlatform.ANDROID_TV -> {
            TvShowcaseShell(
                controller = controller,
                modifier = modifier,
            )
            return
        }

        FyreTargetPlatform.ANDROID_XR -> {
            XrShowcaseShell(
                controller = controller,
                modifier = modifier,
            )
            return
        }

        FyreTargetPlatform.ANDROID,
        FyreTargetPlatform.TABLET,
        FyreTargetPlatform.FOLDABLE,
        -> Unit
    }

    val activeRoute = controller.selectedRoute
    val activeSession = controller.sessionsByRoute[activeRoute]

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isWideLayout = maxWidth >= 840.dp

        if (isWideLayout) {
            PermanentNavigationDrawer(
                drawerContent = {
                    PermanentDrawerSheet(modifier = Modifier.width(288.dp)) {
                        ShowcaseDrawerContent(
                            controller = controller,
                            selectedRoute = activeRoute,
                            onSelectRoute = { route ->
                                coroutineScope.launch { controller.selectRoute(route) }
                            },
                        )
                    }
                },
            ) {
                ShowcaseDetailScaffold(
                    controller = controller,
                    route = activeRoute,
                    session = activeSession,
                    showMenuButton = false,
                    onOpenDrawer = {},
                )
            }
        } else {
            val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
            ModalNavigationDrawer(
                drawerState = drawerState,
                drawerContent = {
                    ModalDrawerSheet(modifier = Modifier.width(304.dp)) {
                        ShowcaseDrawerContent(
                            controller = controller,
                            selectedRoute = activeRoute,
                            onSelectRoute = { route ->
                                coroutineScope.launch {
                                    drawerState.close()
                                    controller.selectRoute(route)
                                }
                            },
                        )
                    }
                },
            ) {
                ShowcaseDetailScaffold(
                    controller = controller,
                    route = activeRoute,
                    session = activeSession,
                    showMenuButton = true,
                    onOpenDrawer = {
                        coroutineScope.launch { drawerState.open() }
                    },
                )
            }
        }
    }

    if (controller.showSourceInspector) {
        ModalBottomSheet(
            onDismissRequest = { controller.showSourceInspector = false },
        ) {
            SourceInspectorSheetContent(
                controller = controller,
                route = activeRoute,
                session = activeSession,
                onDismiss = { controller.showSourceInspector = false },
            )
        }
    }
}

private val XrBackdropColor = Color(0xFF0C111E)
private val XrGlassPanelColor = Color(0xFF151E30)
private val XrGlassElevatedColor = Color(0xFF1D2940)
private val XrGlassBorderColor = Color(0x38FFFFFF)
private val XrAccentPink = Color(0xFFF472B6)
private val XrAccentSky = Color(0xFF38BDF8)

private val XrSpatialColorScheme = darkColorScheme(
    primary = XrAccentSky,
    onPrimary = Color(0xFF041422),
    primaryContainer = Color(0xFF164E63),
    onPrimaryContainer = Color(0xFFE0F2FE),
    secondary = XrAccentPink,
    onSecondary = Color(0xFF2B0718),
    secondaryContainer = Color(0xFF4A1533),
    onSecondaryContainer = Color(0xFFFCE7F3),
    background = XrBackdropColor,
    onBackground = Color(0xFFF8FAFC),
    surface = XrGlassPanelColor,
    onSurface = Color(0xFFF8FAFC),
    surfaceVariant = XrGlassElevatedColor,
    onSurfaceVariant = Color(0xFFA5B4CE),
    surfaceContainerLowest = Color(0xFF080C17),
    surfaceContainerLow = Color(0xFF11192A),
    surfaceContainer = XrGlassPanelColor,
    surfaceContainerHigh = XrGlassElevatedColor,
    surfaceContainerHighest = Color(0xFF263550),
    outline = Color(0xFF475569),
    outlineVariant = XrGlassBorderColor,
    error = Color(0xFFF87171),
    onError = Color(0xFF450A0A),
    errorContainer = Color(0xFF450A0A),
    onErrorContainer = Color(0xFFFECACA),
)

/**
 * Spatial floating-glass Android XR root shell for the 16-screen Fyre Jetpack Showcase.
 *
 * Uses detached rounded glass panels (`28.dp` corner radius, luminous hairline borders),
 * generous gaze-friendly navigation pills, a floating top orbiter bar (`XR Window`), and a
 * non-colliding trailing spatial inspector pane.
 */
@Composable
fun XrShowcaseRootView(
    initialRoute: ShowcaseRoute = ShowcaseRoute.COUNTER,
    controller: ShowcaseController = LocalContext.current.applicationContext.let { appCtx ->
        remember(appCtx) { ShowcaseController(initialRoute = initialRoute, appContext = appCtx) }
    },
    modifier: Modifier = Modifier,
    manageLifecycle: Boolean = true,
) {
    LaunchedEffect(controller) {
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

    XrShowcaseShell(
        controller = controller,
        modifier = modifier,
    )
}

@Composable
internal fun XrShowcaseShell(
    controller: ShowcaseController,
    modifier: Modifier = Modifier,
) {
    val coroutineScope = rememberCoroutineScope()
    val activeRoute = controller.selectedRoute
    val activeSession = controller.sessionsByRoute[activeRoute]

    MaterialTheme(colorScheme = XrSpatialColorScheme) {
        Surface(
            color = XrBackdropColor,
            contentColor = Color(0xFFF8FAFC),
            modifier = modifier.fillMaxSize(),
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val isWideSpatial = maxWidth >= 720.dp
                val outerPad = if (isWideSpatial) 20.dp else 10.dp
                val railWidth = if (isWideSpatial) 276.dp else 172.dp

                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(outerPad),
                    horizontalArrangement = Arrangement.spacedBy(if (isWideSpatial) 16.dp else 10.dp),
                ) {
                    // Floating Left Spatial Orbiter Rail
                    Surface(
                        color = XrGlassPanelColor,
                        shape = RoundedCornerShape(28.dp),
                        border = BorderStroke(1.dp, XrGlassBorderColor),
                        modifier = Modifier
                            .width(railWidth)
                            .fillMaxHeight(),
                    ) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 18.dp, vertical = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(XrAccentPink.copy(alpha = 0.22f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.AutoAwesome,
                                        contentDescription = null,
                                        tint = XrAccentPink,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Fyre XR",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        maxLines = 1,
                                    )
                                    Text(
                                        text = "spatial=window · gaze",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = Color(0xFFA5B4CE),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }

                            HorizontalDivider(color = XrGlassBorderColor)

                            LazyColumn(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth(),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                for (section in ShowcaseSection.entries) {
                                    item(key = "xr_sec_${section.name}") {
                                        Text(
                                            text = section.title.uppercase(Locale.US),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = Color(0xFFA5B4CE),
                                            modifier = Modifier.padding(start = 10.dp, top = 8.dp, bottom = 2.dp),
                                        )
                                    }
                                    items(items = section.routes, key = { it.path }) { route ->
                                        val isSelected = route == activeRoute
                                        Surface(
                                            color = if (isSelected) {
                                                route.accentColor.copy(alpha = 0.24f)
                                            } else {
                                                Color.Transparent
                                            },
                                            shape = CircleShape,
                                            border = if (isSelected) {
                                                BorderStroke(1.dp, route.accentColor.copy(alpha = 0.7f))
                                            } else {
                                                null
                                            },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable(role = Role.Button) {
                                                    coroutineScope.launch { controller.selectRoute(route) }
                                                },
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(28.dp)
                                                        .clip(CircleShape)
                                                        .background(route.accentColor.copy(alpha = 0.22f)),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    Icon(
                                                        imageVector = route.icon,
                                                        contentDescription = null,
                                                        tint = route.accentColor,
                                                        modifier = Modifier.size(16.dp),
                                                    )
                                                }
                                                Text(
                                                    text = route.title,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                                    color = Color.White,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Main Spatial Window + Floating Top Orbiter
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        // Floating Spatial Orbiter Pill
                        Surface(
                            color = XrGlassElevatedColor,
                            shape = CircleShape,
                            border = BorderStroke(1.dp, XrGlassBorderColor),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Surface(
                                    color = XrAccentPink.copy(alpha = 0.20f),
                                    shape = CircleShape,
                                ) {
                                    Text(
                                        text = "XR Window",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = XrAccentPink,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = activeRoute.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val displayPath = activeSession?.currentURL
                                        ?.removePrefix(ShowcaseFixtures.BASE_ORIGIN)
                                        ?.ifBlank { activeRoute.path }
                                        ?: activeRoute.path
                                    Text(
                                        text = "$displayPath · ${activeSession?.store?.nodeCount ?: 0} nodes",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = Color(0xFFA5B4CE),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                IconButton(onClick = { controller.showSourceInspector = !controller.showSourceInspector }) {
                                    Icon(
                                        imageVector = Icons.Filled.Code,
                                        contentDescription = "Inspect VML and VSS source",
                                        tint = if (controller.showSourceInspector) XrAccentSky else Color.White,
                                    )
                                }
                                IconButton(onClick = { coroutineScope.launch { controller.reloadCurrentRoute() } }) {
                                    Icon(
                                        imageVector = Icons.Filled.Refresh,
                                        contentDescription = "Reload current screen",
                                        tint = Color.White,
                                    )
                                }
                            }
                        }

                        // Elevated Spatial Panel Canvas + Optional Trailing Spatial Inspector
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Surface(
                                color = XrGlassPanelColor,
                                shape = RoundedCornerShape(28.dp),
                                border = BorderStroke(1.dp, XrGlassBorderColor),
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                            ) {
                                Column(modifier = Modifier.fillMaxSize()) {
                                    when (activeRoute) {
                                        ShowcaseRoute.DEVICE_NATIVE -> {
                                            DeviceTargetSimulatorBar(
                                                selectedTarget = controller.simulatedTarget,
                                                onSelectTarget = { target ->
                                                    coroutineScope.launch { controller.selectSimulatedTarget(target) }
                                                },
                                            )
                                            HorizontalDivider(color = XrGlassBorderColor)
                                        }

                                        ShowcaseRoute.LIFECYCLE_AND_PWA -> {
                                            LifecycleSimulatorBar(
                                                isOfflineSimulated = controller.isOfflineSimulated,
                                                connectionState = activeSession?.connectionState,
                                                onOnline = {
                                                    coroutineScope.launch { controller.simulateLifecycleOnline() }
                                                },
                                                onOfflineCacheHit = {
                                                    coroutineScope.launch {
                                                        controller.simulateLifecycleOfflineCacheHit()
                                                    }
                                                },
                                                onOfflineCacheMiss = {
                                                    coroutineScope.launch {
                                                        controller.simulateLifecycleOfflineCacheMiss()
                                                    }
                                                },
                                                onHttp503 = {
                                                    coroutineScope.launch { controller.simulateLifecycleHttp503() }
                                                },
                                                onReconnect = {
                                                    coroutineScope.launch { controller.reconnectLifecycle() }
                                                },
                                            )
                                            HorizontalDivider(color = XrGlassBorderColor)
                                        }

                                        else -> Unit
                                    }

                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .weight(1f),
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
                                                CircularProgressIndicator(color = XrAccentSky)
                                            }
                                        }
                                    }
                                }
                            }

                            if (controller.showSourceInspector) {
                                Surface(
                                    color = XrGlassPanelColor,
                                    shape = RoundedCornerShape(28.dp),
                                    border = BorderStroke(1.dp, XrGlassBorderColor),
                                    modifier = Modifier
                                        .width(if (isWideSpatial) 340.dp else 200.dp)
                                        .fillMaxHeight(),
                                ) {
                                    SourceInspectorSheetContent(
                                        controller = controller,
                                        route = activeRoute,
                                        session = activeSession,
                                        onDismiss = { controller.showSourceInspector = false },
                                        fillFullHeight = true,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShowcaseDetailScaffold(
    controller: ShowcaseController,
    route: ShowcaseRoute,
    session: FyreTabSession?,
    showMenuButton: Boolean,
    onOpenDrawer: () -> Unit,
) {
    val coroutineScope = rememberCoroutineScope()

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = route.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val displayPath = session?.currentURL
                            ?.removePrefix(ShowcaseFixtures.BASE_ORIGIN)
                            ?.ifBlank { route.path }
                            ?: route.path
                        Text(
                            text = displayPath,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                navigationIcon = {
                    if (showMenuButton) {
                        IconButton(onClick = onOpenDrawer) {
                            Icon(Icons.Filled.Menu, contentDescription = "Open catalog menu")
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { controller.showSourceInspector = true }) {
                        Icon(Icons.Filled.Code, contentDescription = "Inspect VML and VSS source")
                    }
                    IconButton(onClick = { coroutineScope.launch { controller.reloadCurrentRoute() } }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Reload current screen")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
            )
        },
        bottomBar = {
            ShowcaseStatusBar(
                route = route,
                session = session,
                latestLatencyMs = controller.latestCommitLatencyMs,
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when (route) {
                ShowcaseRoute.DEVICE_NATIVE -> {
                    DeviceTargetSimulatorBar(
                        selectedTarget = controller.simulatedTarget,
                        onSelectTarget = { target ->
                            coroutineScope.launch { controller.selectSimulatedTarget(target) }
                        },
                    )
                    HorizontalDivider()
                }

                ShowcaseRoute.LIFECYCLE_AND_PWA -> {
                    LifecycleSimulatorBar(
                        isOfflineSimulated = controller.isOfflineSimulated,
                        connectionState = session?.connectionState,
                        onOnline = { coroutineScope.launch { controller.simulateLifecycleOnline() } },
                        onOfflineCacheHit = { coroutineScope.launch { controller.simulateLifecycleOfflineCacheHit() } },
                        onOfflineCacheMiss = { coroutineScope.launch { controller.simulateLifecycleOfflineCacheMiss() } },
                        onHttp503 = { coroutineScope.launch { controller.simulateLifecycleHttp503() } },
                        onReconnect = { coroutineScope.launch { controller.reconnectLifecycle() } },
                    )
                    HorizontalDivider()
                }

                else -> Unit
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                if (session != null) {
                    FyreView(
                        session = session,
                        modifier = Modifier.fillMaxSize(),
                        reachability = controller.reachability,
                    )
                } else {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }
            }
        }
    }
}

@Composable
private fun ShowcaseDrawerContent(
    controller: ShowcaseController,
    selectedRoute: ShowcaseRoute,
    onSelectRoute: (ShowcaseRoute) -> Unit,
) {
    var searchQuery by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxHeight()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 12.dp),
    ) {
        Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
            Text(
                text = "Fyre Jetpack",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = "text/jetpack+vml · text/jetpack+vss",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text("Filter screens...") },
            singleLine = true,
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = "Search routes") },
            trailingIcon = if (searchQuery.isNotEmpty()) {
                {
                    IconButton(onClick = { searchQuery = "" }) {
                        Icon(Icons.Filled.Close, contentDescription = "Clear search")
                    }
                }
            } else {
                null
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
        )

        Spacer(Modifier.height(4.dp))
        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
        Spacer(Modifier.height(6.dp))

        var anyMatched = false
        for (section in ShowcaseSection.entries) {
            val matchedRoutes = FyreSyntaxHighlighter.filterRoutes(section.routes, searchQuery)
            if (matchedRoutes.isEmpty()) continue
            anyMatched = true
            Text(
                text = section.title.uppercase(Locale.US),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
            for (route in matchedRoutes) {
                NavigationDrawerItem(
                    label = {
                        Text(
                            text = route.title,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    selected = route == selectedRoute,
                    onClick = { onSelectRoute(route) },
                    icon = {
                        Icon(
                            imageVector = route.icon,
                            contentDescription = null,
                            tint = route.accentColor,
                        )
                    },
                    modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
                )
            }
        }
        if (!anyMatched) {
            Text(
                text = "No matching showcase screens",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            )
        }

        Spacer(Modifier.height(12.dp))
        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
        Spacer(Modifier.height(10.dp))

        Column(
            modifier = Modifier.padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "RUNTIME",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "${controller.engine.registry.registeredElementNames.size} views · " +
                    "${controller.engine.registry.registeredModifierNames.size} modifiers · " +
                    "${ShowcaseRoute.entries.size} screens",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DeviceTargetSimulatorBar(
    selectedTarget: FyreTargetPlatform?,
    onSelectTarget: (FyreTargetPlatform?) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilterChip(
            selected = selectedTarget == null,
            onClick = { onSelectTarget(null) },
            label = { Text("Device") },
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
            FilterChip(
                selected = selectedTarget == target,
                onClick = { onSelectTarget(target) },
                label = { Text(label) },
            )
        }
    }
}

@Composable
private fun LifecycleSimulatorBar(
    isOfflineSimulated: Boolean,
    connectionState: FyreConnectionState?,
    onOnline: () -> Unit,
    onOfflineCacheHit: () -> Unit,
    onOfflineCacheMiss: () -> Unit,
    onHttp503: () -> Unit,
    onReconnect: () -> Unit,
) {
    val stateLabel = when (connectionState) {
        FyreConnectionState.Launch -> "launch"
        FyreConnectionState.Connecting -> "connecting"
        FyreConnectionState.Connected -> "connected"
        is FyreConnectionState.Disconnected -> "disconnected"
        is FyreConnectionState.Error -> "error(${connectionState.failure.statusCode ?: "?"})"
        null -> "idle"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            color = MaterialTheme.colorScheme.secondaryContainer,
            shape = RoundedCornerShape(999.dp),
        ) {
            Text(
                text = stateLabel,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
        FilterChip(
            selected = !isOfflineSimulated && connectionState == FyreConnectionState.Connected,
            onClick = onOnline,
            label = { Text("Online") },
        )
        FilterChip(
            selected = isOfflineSimulated && connectionState == FyreConnectionState.Connected,
            onClick = onOfflineCacheHit,
            label = { Text("Offline Cache Hit") },
        )
        FilterChip(
            selected = connectionState is FyreConnectionState.Disconnected,
            onClick = onOfflineCacheMiss,
            label = { Text("Offline Miss") },
        )
        FilterChip(
            selected = connectionState is FyreConnectionState.Error,
            onClick = onHttp503,
            label = { Text("HTTP 503") },
        )
        FilterChip(
            selected = false,
            onClick = onReconnect,
            label = { Text("Reconnect") },
        )
    }
}

@Composable
private fun ShowcaseStatusBar(
    route: ShowcaseRoute,
    session: FyreTabSession?,
    latestLatencyMs: Double?,
) {
    Surface(
        tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val displayPath = session?.currentURL
                ?.removePrefix(ShowcaseFixtures.BASE_ORIGIN)
                ?.ifBlank { route.path }
                ?: route.path
            val depth = session?.historyDepth ?: 0
            val stackSuffix = if (depth > 0) " · stack: $depth" else ""
            Text(
                text = "$displayPath · ${session?.store?.nodeCount ?: 0} nodes$stackSuffix",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val latencyText = latestLatencyMs?.let { String.format(Locale.US, "%.2f ms", it) } ?: "-- ms"
            val diagCount = session?.debugDiagnostics?.size ?: 0
            Text(
                text = "diff: $latencyText · diag: $diagCount",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = if (diagCount > 0) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SourceInspectorSheetContent(
    controller: ShowcaseController,
    route: ShowcaseRoute,
    session: FyreTabSession?,
    onDismiss: () -> Unit,
    fillFullHeight: Boolean = false,
) {
    val context = LocalContext.current
    val darkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val tabs = InspectorTab.entries
    val selectedTabIndex = tabs.indexOf(controller.inspectorTab).coerceAtLeast(0)
    val sourceText = controller.inspectorSource(tab = controller.inspectorTab, route = route)
    val highlightedSource = remember(sourceText, controller.inspectorTab, darkTheme) {
        when (controller.inspectorTab) {
            InspectorTab.VML -> FyreSyntaxHighlighter.highlightVML(sourceText, darkTheme = darkTheme)
            InspectorTab.JETPACK_VSS, InspectorTab.TOKENS_VSS ->
                FyreSyntaxHighlighter.highlightVSS(sourceText, darkTheme = darkTheme)
        }
    }
    var copiedFeedback by remember(sourceText, controller.inspectorTab) { mutableStateOf(false) }
    val diagnostics = session?.debugDiagnostics.orEmpty()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (fillFullHeight) Modifier.fillMaxHeight().padding(top = 14.dp) else Modifier.fillMaxHeight(0.82f))
            .padding(horizontal = 16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Source & Diagnostics Inspector",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${route.title} (${route.path})",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(
                onClick = {
                    val copied = runCatching {
                        val cm = context.getSystemService(ClipboardManager::class.java)
                        cm?.setPrimaryClip(ClipData.newPlainText(controller.inspectorTab.label, sourceText))
                        cm != null
                    }.getOrDefault(false)
                    copiedFeedback = copied
                },
            ) {
                Icon(
                    imageVector = if (copiedFeedback) Icons.Filled.Check else Icons.Filled.ContentCopy,
                    contentDescription = if (copiedFeedback) "Copied" else "Copy source",
                    tint = if (copiedFeedback) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
            }
            IconButton(onClick = onDismiss) {
                Icon(Icons.Filled.Close, contentDescription = "Close inspector")
            }
        }

        SecondaryTabRow(selectedTabIndex = selectedTabIndex) {
            tabs.forEach { tab ->
                Tab(
                    selected = controller.inspectorTab == tab,
                    onClick = { controller.inspectorTab = tab },
                    text = { Text(tab.label) },
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        if (diagnostics.isNotEmpty()) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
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
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                    diagnostics.takeLast(4).forEach { diag ->
                        Text(
                            text = "[${diag.code}] ${diag.message}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }

        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .horizontalScroll(rememberScrollState())
                    .padding(12.dp),
            ) {
                Text(
                    text = highlightedSource,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }

        Spacer(Modifier.height(16.dp))
    }
}
