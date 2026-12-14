package dev.fyre.jetpack.core

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.fyre.bridge.FyreNavigationFailure

/**
 * Non-blocking navigation error banner shown over a live rendered body when a subsequent
 * navigation fails, allowing the user to retry or dismiss without losing the current screen.
 */
@Composable
fun FyreNavigationErrorOverlay(
    failure: FyreNavigationFailure,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ElevatedCard(
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.ErrorOutline,
                contentDescription = "Navigation error",
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = failure.statusCode?.let { "Navigation Error (HTTP $it)" } ?: "Navigation Error",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.error,
                )
                Text(
                    text = failure.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(onClick = onRetry) {
                Text("Retry")
            }
            TextButton(onClick = onDismiss) {
                Text("Dismiss")
            }
        }
    }
}

/**
 * Floating diagnostics HUD displaying live runtime diagnostics (`FYRE-*`), console errors,
 * and active DevTools endpoint status.
 *
 * Visibility is controlled by `FyreView(showDebugOverlays = ...)` (defaulting to app debug builds).
 */
@Composable
fun FyreDiagnosticsOverlay(
    session: FyreTabSession,
    modifier: Modifier = Modifier,
) {
    val engine = session.engine
    val diagnostics = session.debugDiagnostics
    val consoleDiags = engine.consoleDiagnostics
    val devToolsInfo = engine.activeDevToolsInfo
    if (diagnostics.isEmpty() && consoleDiags.isEmpty() && devToolsInfo == null) return

    var expanded by remember { mutableStateOf(false) }
    val errorCount = diagnostics.count { it.severity == FyreDiagnosticSeverity.ERROR } +
        consoleDiags.count { it.severity == FyreDiagnosticSeverity.ERROR }
    val totalCount = diagnostics.size + consoleDiags.size

    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(12.dp),
        contentAlignment = Alignment.TopEnd,
    ) {
        if (!expanded) {
            Surface(
                color = if (errorCount > 0) {
                    MaterialTheme.colorScheme.errorContainer
                } else {
                    MaterialTheme.colorScheme.secondaryContainer
                },
                shape = RoundedCornerShape(999.dp),
                shadowElevation = 4.dp,
                modifier = Modifier.clickable { expanded = true },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.BugReport,
                        contentDescription = "Fyre Diagnostics",
                        tint = if (errorCount > 0) {
                            MaterialTheme.colorScheme.onErrorContainer
                        } else {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        },
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = buildString {
                            append("FYRE ")
                            append(totalCount)
                            if (devToolsInfo != null) append(" · DT:${devToolsInfo.port}")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        } else {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                shadowElevation = 8.dp,
                modifier = Modifier
                    .fillMaxWidth(0.92f)
                    .heightIn(max = 280.dp),
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "Fyre Diagnostics ($totalCount)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        IconButton(onClick = { expanded = false }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Filled.Close, contentDescription = "Collapse diagnostics")
                        }
                    }
                    devToolsInfo?.let { info ->
                        Text(
                            text = "DevTools: ${info.inspectorURL ?: "port ${info.port}"}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(bottom = 6.dp),
                        )
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        val combined = (diagnostics + consoleDiags).takeLast(20).reversed()
                        for (diag in combined) {
                            Text(
                                text = "[${diag.code}] ${diag.message}",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = when (diag.severity) {
                                    FyreDiagnosticSeverity.ERROR -> MaterialTheme.colorScheme.error
                                    FyreDiagnosticSeverity.WARNING -> MaterialTheme.colorScheme.tertiary
                                    FyreDiagnosticSeverity.INFO -> MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * DevTools element highlight overlay rendering a translucent frame and tag/id label over
 * [FyreTabSession.highlightedNodeID] using live [GeometrySnapshot] bounds translated into
 * the overlay's own root coordinate origin.
 */
@Composable
fun FyreNodeHighlightOverlay(
    session: FyreTabSession,
    modifier: Modifier = Modifier,
) {
    val targetID = session.highlightedNodeID ?: return
    val layoutBox = session.geometry.layoutBox(targetID) ?: return
    if (!layoutBox.isRendered || !layoutBox.frame.isValid) return
    val node = session.store.node(targetID)
    val density = LocalDensity.current.density.coerceAtLeast(0.5f).toDouble()
    var originXDp by remember { mutableDoubleStateOf(0.0) }
    var originYDp by remember { mutableDoubleStateOf(0.0) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                if (!coords.isAttached) return@onGloballyPositioned
                val rootBounds = coords.boundsInRoot()
                originXDp = rootBounds.left.toDouble() / density
                originYDp = rootBounds.top.toDouble() / density
            },
    ) {
        val frame = layoutBox.frame
        Box(
            modifier = Modifier
                .offset(x = (frame.x - originXDp).dp, y = (frame.y - originYDp).dp)
                .size(width = maxOf(1.0, frame.width).dp, height = maxOf(1.0, frame.height).dp)
                .background(Color(0x3338BDF8))
                .border(2.dp, Color(0xFF0284C7)),
        ) {
            val label = buildString {
                append('<').append(node?.tagName?.ifEmpty { "node" } ?: "node").append('>')
                node?.explicitID?.let { append('#').append(it) }
                append(" (${frame.width.toInt()}×${frame.height.toInt()})")
            }
            Surface(
                color = Color(0xE60284C7),
                shape = RoundedCornerShape(4.dp),
                modifier = Modifier.align(Alignment.TopStart),
            ) {
                Text(
                    text = label,
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                )
            }
        }
    }
}
