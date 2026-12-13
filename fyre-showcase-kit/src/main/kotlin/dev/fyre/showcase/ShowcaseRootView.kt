package dev.fyre.showcase

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Refresh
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
import androidx.compose.material3.PermanentDrawerSheet
import androidx.compose.material3.PermanentNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.fyre.bridge.FyreConnectionState
import dev.fyre.bridge.FyreTargetPlatform
import dev.fyre.jetpack.core.FyreTabSession
import dev.fyre.jetpack.core.FyreView
import dev.fyre.showcase.fixtures.ShowcaseFixtures
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Adaptive Material 3 root UI for the 16-screen Fyre Jetpack Showcase.
 *
 * - Wide screens (`>= 840dp`): permanent navigation drawer + live detail canvas.
 * - Compact screens (`< 840dp`): `ModalNavigationDrawer` + Material 3 `TopAppBar`.
 * - Contextual simulator bars on `/device-native` (6 Android targets) and `/lifecycle` (Online /
 *   Offline Cache Hit / Offline Cache Miss / HTTP 503 / Reconnect).
 * - Live Source Inspector sheet supporting `VML`, `jetpack.vss`, and `tokens.vss` tabs.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShowcaseRootView(
    initialRoute: ShowcaseRoute = ShowcaseRoute.COUNTER,
    controller: ShowcaseController = remember(initialRoute) { ShowcaseController(initialRoute = initialRoute) },
    modifier: Modifier = Modifier,
) {
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(controller) {
        controller.start()
    }

    LaunchedEffect(initialRoute) {
        if (controller.selectedRoute != initialRoute) {
            controller.selectRoute(initialRoute)
        }
    }

    DisposableEffect(controller) {
        onDispose {
            coroutineScope.launch {
                controller.shutdown()
            }
        }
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
                    FyreView(session = session, modifier = Modifier.fillMaxSize())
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

        Spacer(Modifier.height(6.dp))
        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
        Spacer(Modifier.height(6.dp))

        for (section in ShowcaseSection.entries) {
            Text(
                text = section.title.uppercase(Locale.US),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
            for (route in section.routes) {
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
) {
    val tabs = InspectorTab.entries
    val selectedTabIndex = tabs.indexOf(controller.inspectorTab).coerceAtLeast(0)
    val sourceText = controller.inspectorSource(tab = controller.inspectorTab, route = route)
    val diagnostics = session?.debugDiagnostics.orEmpty()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight(0.82f)
            .padding(horizontal = 16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(
                    text = "Source & Diagnostics Inspector",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "${route.title} (${route.path})",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                    text = sourceText,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }

        Spacer(Modifier.height(16.dp))
    }
}
