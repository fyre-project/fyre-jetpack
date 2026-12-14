package dev.fyre.jetpack.core

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.fyre.bridge.FyreCSSEnv
import dev.fyre.bridge.FyreClientProfile
import dev.fyre.bridge.FyreColorGamut
import dev.fyre.bridge.FyreColorScheme
import dev.fyre.bridge.FyreConnectionState
import dev.fyre.bridge.FyreContrastMode
import dev.fyre.bridge.FyreDialogKind
import dev.fyre.bridge.FyreDialogRequest
import dev.fyre.bridge.FyreDialogResponse
import dev.fyre.bridge.FyreHourCycle
import dev.fyre.bridge.FyreInterfaceOrientation
import dev.fyre.bridge.FyreLayoutDirection
import dev.fyre.bridge.FyreLifecyclePresentation
import dev.fyre.bridge.FyreLifecycleTemplateKind
import dev.fyre.bridge.FyreSizeClass
import dev.fyre.bridge.FyreTargetPlatform
import dev.fyre.bridge.FyreViewportMetrics
import dev.fyre.jetpack.BuildConfig
import java.util.Locale

/**
 * Top-level Jetpack Compose entry point rendering a live [FyreTabSession].
 *
 * Automatically synchronizes live Android configuration, density, refresh rate, contrast,
 * reduced motion, reduced transparency, 12h/24h hour cycle, foldable posture, layout direction,
 * dark mode, viewport size, safe-area/IME/text-scale CSS `env(...)`, Activity lifecycle
 * (`ON_RESUME`/`ON_PAUSE`/`ON_STOP`), `ActivityResultContracts.OpenDocument` file picker requests,
 * network reachability & offline auto-reload, navigation sheets/covers, VML §5 4-Tier Lifecycle
 * Templates, FIFO Material 3 dialogs, and DEBUG-only diagnostics/highlight overlays.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FyreView(
    session: FyreTabSession,
    modifier: Modifier = Modifier,
    reachability: FyreReachabilityMonitor? = null,
    autoReloadOnReconnect: Boolean = true,
    showOfflineBanner: Boolean = true,
    showDebugOverlays: Boolean = BuildConfig.DEBUG,
) {
    val engine = session.engine
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val hapticFeedback = LocalHapticFeedback.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val focusManager = LocalFocusManager.current
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f

    // Wire Android system Back gesture / button to NavigationCoordinator & session history.
    if (LocalOnBackPressedDispatcherOwner.current != null) {
        val canHandleBack = session.navigation.activeFullScreenCover != null ||
            session.navigation.activeSheet != null ||
            session.navigation.path.isNotEmpty() ||
            session.canGoBack
        BackHandler(enabled = canHandleBack) {
            when {
                session.navigation.activeFullScreenCover != null ->
                    session.navigation.handleUserDismissFullScreenCover()
                session.navigation.activeSheet != null ->
                    session.navigation.handleUserDismissSheet()
                session.navigation.path.isNotEmpty() ->
                    session.navigation.handleUserPop(1)
                session.canGoBack ->
                    session.goBack()
            }
        }
    }

    // Handle RenderOp.SetFocus(null) once at root (O(1)) without per-node store observation.
    val focusRevision = session.store.focusChangeRevision
    LaunchedEffect(focusRevision) {
        if (focusRevision > 0L && session.store.focusedNodeID == null) {
            try {
                focusManager.clearFocus(force = true)
            } catch (_: Throwable) {
            }
        }
    }

    // Bind Compose HapticFeedback into the engine's built-in AndroidHapticsCapability.
    DisposableEffect(engine, hapticFeedback) {
        engine.builtInHaptics.attachComposeHapticFeedback(hapticFeedback)
        onDispose {
            engine.builtInHaptics.attachComposeHapticFeedback(null)
        }
    }

    // Automatic Activity LifecycleEventObserver (ON_RESUME/ON_PAUSE/ON_STOP -> visibility + flushStorage).
    DisposableEffect(lifecycleOwner, engine, session) {
        val observer = engine.createLifecycleObserver(targetSession = session)
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Wire ActivityResultContracts.OpenDocument / OpenMultipleDocuments when an ActivityResultRegistryOwner exists.
    if (LocalActivityResultRegistryOwner.current != null) {
        FyreFilePickerLauncherBridge(engine = engine)
    }

    // Network reachability synchronization & autoReloadOnReconnect.
    if (reachability != null) {
        DisposableEffect(reachability) {
            reachability.start()
            onDispose {
                // Caller owns explicit stop() if shared across tabs; keep monitoring active unless stopped.
            }
        }
        val reachSnapshot = reachability.currentSnapshot
        LaunchedEffect(engine, reachSnapshot) {
            engine.setNetworkReachability(reachSnapshot.toBridgeState())
        }
        val reconnectRev = reachability.reconnectRevision
        LaunchedEffect(session, reconnectRev, autoReloadOnReconnect) {
            if (autoReloadOnReconnect && reconnectRev > 0L) {
                val state = session.connectionState
                if (state is FyreConnectionState.Disconnected || state is FyreConnectionState.Error) {
                    session.retryLastNavigation()
                }
            }
        }
    }

    // Live RFC 9110 `Accept: text/jetpack+vml; ...` environment profile synchronization.
    val liveProfile = remember(context, configuration, density, layoutDirection, isDark) {
        buildLiveClientProfile(
            context = context,
            configuration = configuration,
            densityScale = density.density,
            fontScale = density.fontScale,
            layoutDirection = layoutDirection,
            isDarkTheme = isDark,
        )
    }
    LaunchedEffect(engine, liveProfile) {
        engine.syncClientProfile(liveProfile)
    }

    val refreshRateHz = remember(context) { detectDisplayRefreshRateHz(context) }

    // Live safe-area, IME & preferredTextScale CSS `env(...)` synchronization (physical TRBL insets, RTL-safe).
    val safeDrawing = WindowInsets.safeDrawing
    val ime = WindowInsets.ime
    val cssEnv = FyreCSSEnv(
        safeAreaTop = safeDrawing.getTop(density) / density.density.toDouble(),
        safeAreaRight = safeDrawing.getRight(density, LayoutDirection.Ltr) / density.density.toDouble(),
        safeAreaBottom = safeDrawing.getBottom(density) / density.density.toDouble(),
        safeAreaLeft = safeDrawing.getLeft(density, LayoutDirection.Ltr) / density.density.toDouble(),
        keyboardHeight = ime.getBottom(density) / density.density.toDouble(),
        preferredTextScale = density.fontScale.toDouble().coerceAtLeast(0.5),
    )
    LaunchedEffect(session, cssEnv) {
        session.setCSSEnv(cssEnv)
    }

    CompositionLocalProvider(
        LocalFyreEngine provides engine,
        LocalFyreSession provides session,
        LocalFyreModifierParser provides engine.modifierParser,
        LocalFyreReducedMotion provides liveProfile.reducedMotion,
    ) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .onSizeChanged { sizePx ->
                    val scale = density.density.coerceAtLeast(0.5f).toDouble()
                    session.setViewport(
                        FyreViewportMetrics(
                            width = sizePx.width / scale,
                            height = sizePx.height / scale,
                            scale = scale,
                            refreshRateHz = refreshRateHz,
                        ),
                    )
                },
        ) {
            val activeNavSheet = session.navigation.activeSheet
            val activeNavCover = session.navigation.activeFullScreenCover
            val isPresentingNavModal = activeNavSheet != null || activeNavCover != null
            val rootNode = session.store.rootNode

            // 1. Live rendered document body (or frozen snapshot underneath an engine-driven modal).
            if (isPresentingNavModal) {
                val backgroundKey = session.navigation.path.lastOrNull()?.id ?: session.navigation.rootEntry?.id
                val frozenSnap = backgroundKey?.let { session.navigation.snapshot(it) }
                if (frozenSnap != null) {
                    val frozenRoot = remember(frozenSnap) { frozenSnap.toFyreNode() }
                    CompositionLocalProvider(LocalFyreIsFrozenSnapshot provides true) {
                        NodeView(node = frozenRoot, modifier = Modifier.fillMaxSize())
                    }
                } else {
                    Surface(
                        color = MaterialTheme.colorScheme.background,
                        modifier = Modifier.fillMaxSize(),
                    ) {}
                }
            } else if (rootNode != null) {
                NodeView(node = rootNode, modifier = Modifier.fillMaxSize())
            }

            // 1b. Engine-driven NavigationCoordinator Modal Sheet (`presentationHint = SHEET`)
            if (activeNavSheet != null && rootNode != null) {
                ModalBottomSheet(
                    onDismissRequest = { session.navigation.handleUserDismissSheet() },
                ) {
                    NodeView(node = rootNode)
                }
            }

            // 1c. Engine-driven NavigationCoordinator Full-Screen Cover (`presentationHint = FULL_SCREEN_COVER`)
            if (activeNavCover != null && rootNode != null) {
                Dialog(
                    onDismissRequest = { session.navigation.handleUserDismissFullScreenCover() },
                    properties = DialogProperties(
                        dismissOnBackPress = true,
                        dismissOnClickOutside = false,
                        usePlatformDefaultWidth = false,
                        decorFitsSystemWindows = false,
                    ),
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.background,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        NodeView(node = rootNode, modifier = Modifier.fillMaxSize())
                    }
                }
            }

            // 2. VML §5 4-Tier Lifecycle Template Presentation.
            val connState = session.connectionState
            val templateKind = connState.lifecycleTemplateKind
            if (templateKind != null) {
                FyreLifecycleOverlayHost(
                    session = session,
                    connectionState = connState,
                    kind = templateKind,
                )
            }

            // 2b. Optional Offline Banner when ReachabilityMonitor reports offline over a rendered body.
            if (reachability != null && showOfflineBanner && session.hasRenderedBody && !reachability.isConnected) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    FyreOfflineBannerView(
                        reachability = reachability,
                        onRetry = { session.retryLastNavigation() },
                    )
                }
            }

            // 3. FIFO Native Material 3 Modal Dialogs (`alert`, `confirm`, `prompt`).
            val activeDialog = session.activeDialog
            if (activeDialog != null) {
                FyreModalDialog(
                    request = activeDialog,
                    onRespond = { session.respondToDialog(it) },
                )
            }

            // 4. Optional Node Highlight & Diagnostics Overlays (strictly DEBUG-only).
            if (BuildConfig.DEBUG && showDebugOverlays) {
                FyreNodeHighlightOverlay(session = session)
                FyreDiagnosticsOverlay(session = session)
            }
        }
    }
}

/**
 * Convenience URL-driven overload that opens a managed [FyreTabSession] for [url] on [engine]
 * and closes it cleanly when leaving composition.
 */
@Composable
fun FyreView(
    url: String,
    engine: FyreEngine,
    modifier: Modifier = Modifier,
    reachability: FyreReachabilityMonitor? = null,
    autoReloadOnReconnect: Boolean = true,
    showOfflineBanner: Boolean = true,
    showDebugOverlays: Boolean = BuildConfig.DEBUG,
) {
    var activeSession by remember(engine) { mutableStateOf<FyreTabSession?>(null) }
    var isDisposed by remember(engine) { mutableStateOf(false) }

    LaunchedEffect(engine, url) {
        val existing = activeSession
        if (existing == null) {
            val opened = engine.openTab(initialURL = url)
            if (isDisposed) {
                engine.closeTabAsync(opened)
            } else {
                activeSession = opened
            }
        } else if (existing.currentURL != url) {
            existing.navigate(url)
        }
    }

    DisposableEffect(engine) {
        isDisposed = false
        onDispose {
            isDisposed = true
            val sessionToClose = activeSession
            activeSession = null
            if (sessionToClose != null) {
                engine.closeTabAsync(sessionToClose)
            }
        }
    }

    val session = activeSession
    if (session != null) {
        FyreView(
            session = session,
            modifier = modifier,
            reachability = reachability,
            autoReloadOnReconnect = autoReloadOnReconnect,
            showOfflineBanner = showOfflineBanner,
            showDebugOverlays = showDebugOverlays,
        )
    } else {
        // Cold-start `launch` lifecycle template fallback while session boots (non-blocking disk warm).
        var launchTemplate by remember(engine, url) {
            mutableStateOf(
                engine.lifecycleTemplates.resolveInMemory(FyreLifecycleTemplateKind.LAUNCH, originURL = url),
            )
        }
        LaunchedEffect(engine, url) {
            val resolved = engine.lifecycleTemplates.resolveAsync(
                kind = FyreLifecycleTemplateKind.LAUNCH,
                originURL = url,
                ioDispatcher = engine.ioDispatcher,
            )
            if (resolved != launchTemplate) {
                launchTemplate = resolved
            }
        }
        Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                val activeLaunchTemplate = launchTemplate
                if (activeLaunchTemplate != null) {
                    val launchNode = remember(activeLaunchTemplate) { FyreNode.fromSubtree(activeLaunchTemplate.subtree) }
                    CompositionLocalProvider(
                        LocalFyreEngine provides engine,
                        LocalFyreModifierParser provides engine.modifierParser,
                        LocalFyreLifecycleContext provides FyreLifecycleContext(isLifecycleTemplate = true),
                    ) {
                        NodeView(node = launchNode)
                    }
                } else {
                    CircularProgressIndicator()
                }
            }
        }
    }
}

@Composable
private fun FyreFilePickerLauncherBridge(engine: FyreEngine) {
    val coordinator = engine.filePickerCoordinator
    val activeRequest = coordinator.activeRequest

    val singleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        val reqId = coordinator.activeRequest?.id ?: return@rememberLauncherForActivityResult
        coordinator.completeRequest(reqId, uri?.let { listOf(it.toString()) } ?: emptyList())
    }

    val multiLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        val reqId = coordinator.activeRequest?.id ?: return@rememberLauncherForActivityResult
        coordinator.completeRequest(reqId, uris.map { it.toString() })
    }

    LaunchedEffect(activeRequest?.id) {
        if (activeRequest != null) {
            val mimeArray = activeRequest.mimeTypes.toTypedArray()
            runCatching {
                if (activeRequest.allowsMultipleSelection) {
                    multiLauncher.launch(mimeArray)
                } else {
                    singleLauncher.launch(mimeArray)
                }
            }.onFailure {
                coordinator.cancelRequest(activeRequest.id)
            }
        }
    }
}

@Composable
private fun FyreLifecycleOverlayHost(
    session: FyreTabSession,
    connectionState: FyreConnectionState,
    kind: FyreLifecycleTemplateKind,
) {
    val engine = session.engine
    var resolvedTemplate by remember(kind, session.currentURL, session.store.lastSequence) {
        mutableStateOf(
            engine.lifecycleTemplates.resolveInMemory(kind = kind, originURL = session.currentURL),
        )
    }
    LaunchedEffect(kind, session.currentURL, session.store.lastSequence) {
        val resolved = engine.lifecycleTemplates.resolveAsync(
            kind = kind,
            originURL = session.currentURL,
            ioDispatcher = engine.ioDispatcher,
        )
        if (resolved != resolvedTemplate) {
            resolvedTemplate = resolved
        }
    }

    val activeTemplate = resolvedTemplate
    val requestedPresentation = activeTemplate?.presentation ?: FyreLifecyclePresentation.AUTOMATIC
    val isFullScreenReplace = !session.hasRenderedBody || requestedPresentation == FyreLifecyclePresentation.REPLACE

    val failure = when (connectionState) {
        is FyreConnectionState.Error -> connectionState.failure
        else -> session.lastNavigationFailure
    }
    val errorMessage = when (connectionState) {
        is FyreConnectionState.Error -> connectionState.failure.message
        is FyreConnectionState.Disconnected -> connectionState.reason
        else -> null
    }

    val lifecycleContext = remember(session, errorMessage, failure) {
        FyreLifecycleContext(
            isLifecycleTemplate = true,
            errorMessage = errorMessage,
            statusCode = failure?.statusCode,
            failedURL = failure?.url ?: session.currentURL,
            onRetry = { session.retryLastNavigation() },
            onReload = { session.reload() },
            onBack = { session.clearNavigationError() },
        )
    }

    CompositionLocalProvider(LocalFyreLifecycleContext provides lifecycleContext) {
        if (activeTemplate != null) {
            val templateNode = remember(activeTemplate) {
                FyreNode.fromSubtree(activeTemplate.subtree)
            }
            if (isFullScreenReplace) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        NodeView(node = templateNode)
                    }
                }
            } else {
                // Non-blocking overlay keeping live body visible and interactive underneath.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    NodeView(node = templateNode)
                }
            }
        } else if (!isFullScreenReplace && kind == FyreLifecycleTemplateKind.ERROR && failure != null) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.BottomCenter,
            ) {
                FyreNavigationErrorOverlay(
                    failure = failure,
                    onRetry = { session.retryLastNavigation() },
                    onDismiss = { session.clearNavigationError() },
                )
            }
        } else {
            // Tier 4 — Built-in Material 3 Client Fallback UI
            BuiltInLifecycleFallbackView(
                kind = kind,
                isFullScreen = isFullScreenReplace,
                context = lifecycleContext,
                canGoBack = session.hasRenderedBody || session.canGoBack,
            )
        }
    }
}

@Composable
private fun BuiltInLifecycleFallbackView(
    kind: FyreLifecycleTemplateKind,
    isFullScreen: Boolean,
    context: FyreLifecycleContext,
    canGoBack: Boolean,
) {
    if (!isFullScreen) {
        // Non-blocking bottom Material 3 pill/banner over live body.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            contentAlignment = Alignment.BottomCenter,
        ) {
            ElevatedCard(
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    when (kind) {
                        FyreLifecycleTemplateKind.LAUNCH, FyreLifecycleTemplateKind.CONNECTING -> {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            Text(
                                text = "Connecting…",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                        }

                        FyreLifecycleTemplateKind.DISCONNECTED -> {
                            Icon(
                                imageVector = Icons.Filled.WifiOff,
                                contentDescription = "Offline",
                                tint = MaterialTheme.colorScheme.error,
                            )
                            Text(
                                text = context.errorMessage ?: "Offline — check your connection",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedButton(onClick = { context.onRetry?.invoke() }) {
                                Text("Retry")
                            }
                        }

                        FyreLifecycleTemplateKind.ERROR -> {
                            Icon(
                                imageVector = Icons.Filled.ErrorOutline,
                                contentDescription = "Error",
                                tint = MaterialTheme.colorScheme.error,
                            )
                            Text(
                                text = context.errorMessage ?: "Unable to load page",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { context.onRetry?.invoke() }) {
                                Text("Retry")
                            }
                            if (canGoBack) {
                                TextButton(onClick = { context.onBack?.invoke() }) {
                                    Text("Dismiss")
                                }
                            }
                        }
                    }
                }
            }
        }
        return
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when (kind) {
                FyreLifecycleTemplateKind.LAUNCH -> {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = "Starting Up…",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                FyreLifecycleTemplateKind.CONNECTING -> {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = "Connecting…",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                FyreLifecycleTemplateKind.DISCONNECTED -> {
                    Icon(
                        imageVector = Icons.Filled.WifiOff,
                        contentDescription = "Offline",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(48.dp),
                    )
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = "You're Offline",
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = context.errorMessage ?: "Check your internet connection and try again.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(24.dp))
                    Button(onClick = { context.onRetry?.invoke() }) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(8.dp))
                        Text("Try Again")
                    }
                }

                FyreLifecycleTemplateKind.ERROR -> {
                    Icon(
                        imageVector = Icons.Filled.ErrorOutline,
                        contentDescription = "Error",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(48.dp),
                    )
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = "Unable to Load Page",
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    context.statusCode?.let { code ->
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "HTTP $code",
                            style = MaterialTheme.typography.labelLarge,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = context.errorMessage ?: "An unexpected error occurred.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(24.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(onClick = { context.onRetry?.invoke() }) {
                            Text("Try Again")
                        }
                        if (canGoBack) {
                            OutlinedButton(onClick = { context.onBack?.invoke() }) {
                                Text("Back")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FyreModalDialog(
    request: FyreDialogRequest,
    onRespond: (FyreDialogResponse) -> Unit,
) {
    when (val kind = request.kind) {
        is FyreDialogKind.Alert -> {
            AlertDialog(
                onDismissRequest = { onRespond(FyreDialogResponse.Dismissed) },
                text = { Text(kind.message) },
                confirmButton = {
                    TextButton(onClick = { onRespond(FyreDialogResponse.Accepted()) }) {
                        Text("OK")
                    }
                },
            )
        }

        is FyreDialogKind.Confirm -> {
            AlertDialog(
                onDismissRequest = { onRespond(FyreDialogResponse.Dismissed) },
                text = { Text(kind.message) },
                confirmButton = {
                    Button(onClick = { onRespond(FyreDialogResponse.Accepted()) }) {
                        Text("OK")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { onRespond(FyreDialogResponse.Dismissed) }) {
                        Text("Cancel")
                    }
                },
            )
        }

        is FyreDialogKind.Prompt -> {
            var inputText by remember(request.id) { mutableStateOf(kind.defaultText) }
            AlertDialog(
                onDismissRequest = { onRespond(FyreDialogResponse.Dismissed) },
                title = { Text(kind.message) },
                text = {
                    OutlinedTextField(
                        value = inputText,
                        onValueChange = { inputText = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                },
                confirmButton = {
                    Button(onClick = { onRespond(FyreDialogResponse.Accepted(text = inputText)) }) {
                        Text("OK")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { onRespond(FyreDialogResponse.Dismissed) }) {
                        Text("Cancel")
                    }
                },
            )
        }
    }
}

private const val FEATURE_LEANBACK = "android.software.leanback"
private const val FEATURE_XR_API_SPATIAL = "android.software.xr.api.spatial"
private const val FEATURE_XR_IMMERSIVE = "android.software.xr.immersive"
private const val FEATURE_XR_HAND_TRACKING = "android.hardware.xr.input.hand_tracking"
private const val FEATURE_HINGE_ANGLE = "android.hardware.sensor.hinge_angle"

/** Detected foldable display posture for Android foldable devices. */
enum class FyreFoldablePosture(val wireValue: String) {
    FLAT("flat"),
    FOLDED("folded"),
    UNFOLDED("unfolded"),
}

/** Infers foldable posture from screen dimensions on foldable hardware. */
fun detectFoldablePosture(context: Context, configuration: Configuration): FyreFoldablePosture {
    val isFoldable = detectAndroidTargetPlatform(context, configuration) == FyreTargetPlatform.FOLDABLE
    if (!isFoldable) return FyreFoldablePosture.FLAT
    return if (configuration.screenWidthDp >= 600 || configuration.smallestScreenWidthDp >= 600) {
        FyreFoldablePosture.UNFOLDED
    } else {
        FyreFoldablePosture.FOLDED
    }
}

/** Detects whether Android OS reduced motion (`ANIMATOR_DURATION_SCALE == 0f`) is enabled. */
fun isAndroidReducedMotionEnabled(context: Context): Boolean = runCatching {
    val scale = Settings.Global.getFloat(
        context.contentResolver,
        Settings.Global.ANIMATOR_DURATION_SCALE,
        1f,
    )
    scale == 0f
}.getOrDefault(false)

/** Detects whether Android OS high-contrast mode is enabled (`UiModeManager.contrast` or Secure setting). */
fun isAndroidHighContrastEnabled(context: Context): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        val contrast = runCatching {
            context.getSystemService(UiModeManager::class.java)?.contrast
        }.getOrNull()
        if (contrast != null && contrast >= 0.5f) return true
    }
    return runCatching {
        Settings.Secure.getInt(context.contentResolver, "high_text_contrast_enabled", 0) != 0
    }.getOrDefault(false)
}

/** Detects whether Android OS reduced transparency / disabled window blurs is enabled. */
fun isAndroidReducedTransparencyEnabled(context: Context): Boolean {
    val blurDisabledSetting = runCatching {
        Settings.Global.getInt(context.contentResolver, "disable_window_blurs", 0) != 0
    }.getOrDefault(false)
    if (blurDisabledSetting) return true
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val blurEnabled = runCatching {
            context.getSystemService(WindowManager::class.java)?.isCrossWindowBlurEnabled
        }.getOrNull()
        if (blurEnabled == false) return true
    }
    return false
}

/** Detects active display refresh rate in Hz (defaulting to 60.0 Hz when unavailable). */
@Suppress("DEPRECATION")
fun detectDisplayRefreshRateHz(context: Context): Double = runCatching {
    val rate = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        runCatching { context.display.refreshRate }.getOrNull()
    } else {
        null
    } ?: context.getSystemService(WindowManager::class.java)?.defaultDisplay?.refreshRate
    if (rate != null && rate.isFinite() && rate > 0f) rate.toDouble() else 60.0
}.getOrDefault(60.0)

/**
 * Detects the active Android device family ([FyreTargetPlatform]) from [UiModeManager],
 * [Configuration.uiMode], [PackageManager] system features, [Build] descriptors, and
 * [Configuration.smallestScreenWidthDp].
 */
fun detectAndroidTargetPlatform(
    context: Context,
    configuration: Configuration,
): FyreTargetPlatform {
    val uiModeType = configuration.uiMode and Configuration.UI_MODE_TYPE_MASK
    val managerModeType = runCatching {
        context.getSystemService(UiModeManager::class.java)?.currentModeType
    }.getOrNull()
    val pm: PackageManager? = context.packageManager

    val deviceLower = (Build.DEVICE ?: "").lowercase(Locale.US)
    val productLower = (Build.PRODUCT ?: "").lowercase(Locale.US)
    val modelLower = (Build.MODEL ?: "").lowercase(Locale.US)

    return when {
        uiModeType == Configuration.UI_MODE_TYPE_WATCH ||
            managerModeType == Configuration.UI_MODE_TYPE_WATCH ||
            pm?.hasSystemFeature(PackageManager.FEATURE_WATCH) == true -> {
            FyreTargetPlatform.WEAR_OS
        }

        uiModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
            managerModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
            pm?.hasSystemFeature(FEATURE_LEANBACK) == true -> {
            FyreTargetPlatform.ANDROID_TV
        }

        pm?.hasSystemFeature(FEATURE_XR_API_SPATIAL) == true ||
            pm?.hasSystemFeature(FEATURE_XR_IMMERSIVE) == true ||
            pm?.hasSystemFeature(FEATURE_XR_HAND_TRACKING) == true ||
            deviceLower.contains("xr") ||
            productLower.contains("xr") -> {
            FyreTargetPlatform.ANDROID_XR
        }

        pm?.hasSystemFeature(FEATURE_HINGE_ANGLE) == true ||
            modelLower.contains("fold") -> {
            FyreTargetPlatform.FOLDABLE
        }

        configuration.smallestScreenWidthDp >= 600 -> {
            FyreTargetPlatform.TABLET
        }

        else -> FyreTargetPlatform.ANDROID
    }
}

fun buildLiveClientProfile(
    context: Context,
    configuration: Configuration,
    densityScale: Float,
    fontScale: Float,
    layoutDirection: LayoutDirection,
    isDarkTheme: Boolean,
    targetOverride: FyreTargetPlatform? = null,
): FyreClientProfile {
    val target = targetOverride ?: detectAndroidTargetPlatform(context = context, configuration = configuration)

    val orientation = if (configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
        FyreInterfaceOrientation.LANDSCAPE
    } else {
        FyreInterfaceOrientation.PORTRAIT
    }

    val posture = detectFoldablePosture(context, configuration)
    val hSize = if (configuration.screenWidthDp >= 600 || posture == FyreFoldablePosture.UNFOLDED) {
        FyreSizeClass.REGULAR
    } else {
        FyreSizeClass.COMPACT
    }
    val vSize = if (configuration.screenHeightDp >= 480) FyreSizeClass.REGULAR else FyreSizeClass.COMPACT
    val dir = if (layoutDirection == LayoutDirection.Rtl) FyreLayoutDirection.RTL else FyreLayoutDirection.LTR
    val gamut = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && configuration.isScreenWideColorGamut) {
        FyreColorGamut.P3
    } else {
        FyreColorGamut.SRGB
    }
    val boldText = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        configuration.fontWeightAdjustment > 0
    } else {
        false
    }
    val highContrast = isAndroidHighContrastEnabled(context)
    val reducedMotion = isAndroidReducedMotionEnabled(context)
    val reducedTransparency = isAndroidReducedTransparencyEnabled(context)
    val hourCycle = if (runCatching { DateFormat.is24HourFormat(context) }.getOrDefault(false)) {
        FyreHourCycle.H23
    } else {
        FyreHourCycle.H12
    }

    val base = FyreClientProfile.currentSystemDefault(
        target = target,
        osVersion = Build.VERSION.RELEASE?.takeIf { it.isNotBlank() } ?: "15.0",
    )
    return base.copy(
        orientation = orientation,
        horizontalSizeClass = hSize,
        verticalSizeClass = vSize,
        scale = densityScale.toDouble().coerceAtLeast(1.0),
        gamut = gamut,
        colorScheme = if (isDarkTheme) FyreColorScheme.DARK else FyreColorScheme.LIGHT,
        contrast = if (highContrast) FyreContrastMode.INCREASED else FyreContrastMode.STANDARD,
        reducedMotion = reducedMotion,
        reducedTransparency = reducedTransparency,
        dynamicType = FyreClientProfile.dynamicTypeToken(fontScale),
        boldText = boldText,
        layoutDirection = dir,
        hourCycle = hourCycle,
    )
}
