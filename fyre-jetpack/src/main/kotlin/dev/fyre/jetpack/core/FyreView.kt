package dev.fyre.jetpack.core

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.fyre.bridge.FyreCSSEnv
import dev.fyre.bridge.FyreClientProfile
import dev.fyre.bridge.FyreColorGamut
import dev.fyre.bridge.FyreColorScheme
import dev.fyre.bridge.FyreConnectionState
import dev.fyre.bridge.FyreContrastMode
import dev.fyre.bridge.FyreDialogKind
import dev.fyre.bridge.FyreDialogRequest
import dev.fyre.bridge.FyreDialogResponse
import dev.fyre.bridge.FyreInterfaceOrientation
import dev.fyre.bridge.FyreLayoutDirection
import dev.fyre.bridge.FyreLifecyclePresentation
import dev.fyre.bridge.FyreLifecycleTemplateKind
import dev.fyre.bridge.FyreSizeClass
import dev.fyre.bridge.FyreTargetPlatform
import dev.fyre.bridge.FyreViewportMetrics
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Top-level Jetpack Compose entry point rendering a live [FyreTabSession].
 *
 * Automatically synchronizes live Android configuration, density, layout direction, dark mode,
 * viewport size, and safe-area/IME insets to the engine; renders the live VML tree; overlays or
 * replaces with VML §5 4-Tier Lifecycle Templates; and presents native Material 3 dialogs for
 * `alert`, `confirm`, and `prompt` requests.
 */
@Composable
fun FyreView(
    session: FyreTabSession,
    modifier: Modifier = Modifier,
) {
    val engine = session.engine
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val isDark = isSystemInDarkTheme() || MaterialTheme.colorScheme.background.luminance() < 0.5f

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

    // Live safe-area & IME CSS `env(...)` synchronization.
    val safeDrawing = WindowInsets.safeDrawing
    val ime = WindowInsets.ime
    val cssEnv = FyreCSSEnv(
        safeAreaTop = safeDrawing.getTop(density) / density.density.toDouble(),
        safeAreaBottom = safeDrawing.getBottom(density) / density.density.toDouble(),
        safeAreaLeading = safeDrawing.getLeft(density, layoutDirection) / density.density.toDouble(),
        safeAreaTrailing = safeDrawing.getRight(density, layoutDirection) / density.density.toDouble(),
        keyboardInsetBottom = ime.getBottom(density) / density.density.toDouble(),
    )
    LaunchedEffect(session, cssEnv) {
        session.setCSSEnv(cssEnv)
    }

    CompositionLocalProvider(
        LocalFyreEngine provides engine,
        LocalFyreSession provides session,
        LocalFyreModifierParser provides engine.modifierParser,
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
                        ),
                    )
                },
        ) {
            // 1. Live rendered document body (kept alive underneath overlay/replace covers!).
            val rootNode = session.store.rootNode
            if (rootNode != null) {
                NodeView(node = rootNode, modifier = Modifier.fillMaxSize())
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

            // 3. Native Material 3 Modal Dialogs (`alert`, `confirm`, `prompt`).
            val activeDialog = session.activeDialog
            if (activeDialog != null) {
                FyreModalDialog(
                    request = activeDialog,
                    onRespond = { session.respondToDialog(it) },
                )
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
) {
    var activeSession by remember(engine) { mutableStateOf<FyreTabSession?>(null) }
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(engine, url) {
        val existing = activeSession
        if (existing == null) {
            activeSession = engine.openTab(initialURL = url)
        } else if (existing.currentURL != url) {
            existing.navigate(url)
        }
    }

    DisposableEffect(engine) {
        onDispose {
            val sessionToClose = activeSession
            activeSession = null
            if (sessionToClose != null) {
                coroutineScope.launch {
                    engine.closeTab(sessionToClose)
                }
            }
        }
    }

    val session = activeSession
    if (session != null) {
        FyreView(session = session, modifier = modifier)
    } else {
        Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                CircularProgressIndicator()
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
    val resolvedTemplate = remember(kind, session.currentURL, session.store.lastSequence) {
        engine.lifecycleTemplates.resolve(kind = kind, originURL = session.currentURL)
    }

    val requestedPresentation = resolvedTemplate?.presentation ?: FyreLifecyclePresentation.AUTOMATIC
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
        if (resolvedTemplate != null) {
            val templateNode = remember(resolvedTemplate) {
                FyreNode.fromSubtree(resolvedTemplate.subtree)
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

    val hSize = if (configuration.screenWidthDp >= 600) FyreSizeClass.REGULAR else FyreSizeClass.COMPACT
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
        contrast = FyreContrastMode.STANDARD,
        dynamicType = FyreClientProfile.dynamicTypeToken(fontScale),
        boldText = boldText,
        layoutDirection = dir,
    )
}
