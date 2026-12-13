package dev.fyre.showcase

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Exposure
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SmartButton
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import dev.fyre.showcase.fixtures.ShowcaseFixtures

/** Logical catalog groupings for the Fyre Jetpack Showcase navigation shell. */
enum class ShowcaseSection(val title: String) {
    GETTING_STARTED("Getting Started"),
    CONTROLS_AND_INPUT("Controls & Input"),
    LAYOUT_AND_COLLECTIONS("Layout & Collections"),
    DRAWING_AND_MOTION("Drawing & Motion"),
    RUNTIME_AND_RESILIENCY("Runtime & Resiliency");

    val routes: List<ShowcaseRoute>
        get() = ShowcaseRoute.entries.filter { it.section == this }
}

/**
 * 12 curated Material 3 interactive showcase screens demonstrating `:fyre-jetpack` and
 * `:fyre-bridge` (`text/jetpack+vml` & `text/jetpack+vss`).
 */
enum class ShowcaseRoute(
    val path: String,
    val section: ShowcaseSection,
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val accentColor: Color,
) {
    COUNTER(
        path = "/counter",
        section = ShowcaseSection.GETTING_STARTED,
        title = "Counter & Live Diffs",
        subtitle = "Atomic RenderOp diffs without tree re-parsing",
        icon = Icons.Filled.Exposure,
        accentColor = Color(0xFF2563EB),
    ),
    DEVICE_NATIVE(
        path = "/device-native",
        section = ShowcaseSection.GETTING_STARTED,
        title = "Device Native",
        subtitle = "Accept: text/jetpack+vml negotiation across 6 Android targets",
        icon = Icons.Filled.Devices,
        accentColor = Color(0xFF0D9488),
    ),
    TYPOGRAPHY(
        path = "/typography",
        section = ShowcaseSection.GETTING_STARTED,
        title = "Typography & @font-face",
        subtitle = "Material 3 type scale, weights, decorations & custom fonts",
        icon = Icons.Filled.TextFields,
        accentColor = Color(0xFF7C3AED),
    ),
    VSS_STYLESHEETS(
        path = "/vss",
        section = ShowcaseSection.GETTING_STARTED,
        title = "View Style Sheets (VSS)",
        subtitle = "@import, @layer, @media, @supports, & nesting, var(), attr() & reset;",
        icon = Icons.Filled.Brush,
        accentColor = Color(0xFF4F46E5),
    ),
    BUTTONS_AND_CHIPS(
        path = "/buttons",
        section = ShowcaseSection.CONTROLS_AND_INPUT,
        title = "Buttons, Chips & Actions",
        subtitle = "Material 3 buttons, FABs, chips & alert/confirm/prompt dialogs",
        icon = Icons.Filled.SmartButton,
        accentColor = Color(0xFF0284C7),
    ),
    FORMS(
        path = "/forms",
        section = ShowcaseSection.CONTROLS_AND_INPUT,
        title = "Form Controls",
        subtitle = "Two-way FyreControlState across text, toggles, radio & slider",
        icon = Icons.Filled.Tune,
        accentColor = Color(0xFF4338CA),
    ),
    INDICATORS(
        path = "/indicators",
        section = ShowcaseSection.CONTROLS_AND_INPUT,
        title = "Indicators & Progress",
        subtitle = "Linear & circular progress, badges & live step controls",
        icon = Icons.Filled.Speed,
        accentColor = Color(0xFF16A34A),
    ),
    LAYOUT_AND_GRIDS(
        path = "/layout",
        section = ShowcaseSection.LAYOUT_AND_COLLECTIONS,
        title = "Stacks, Flow & Cards",
        subtitle = "Column, Row, Box, FlowRow, Surface, Cards & weight()",
        icon = Icons.Filled.Dashboard,
        accentColor = Color(0xFF059669),
    ),
    COLLECTIONS(
        path = "/collections",
        section = ShowcaseSection.LAYOUT_AND_COLLECTIONS,
        title = "Lists, Tabs & Grids",
        subtitle = "LazyColumn, LazyRow, ListItem, SecondaryTabRow & live filtering",
        icon = Icons.AutoMirrored.Filled.FormatListBulleted,
        accentColor = Color(0xFFB45309),
    ),
    GRAPHICS_AND_ANIMATIONS(
        path = "/graphics",
        section = ShowcaseSection.DRAWING_AND_MOTION,
        title = "Shapes, Gradients & Motion",
        subtitle = "Shapes, Brush gradients, transforms, AnimatedVisibility & Crossfade",
        icon = Icons.Filled.AutoAwesome,
        accentColor = Color(0xFFDB2777),
    ),
    LIFECYCLE_AND_PWA(
        path = "/lifecycle",
        section = ShowcaseSection.RUNTIME_AND_RESILIENCY,
        title = "Lifecycle & PWA",
        subtitle = "VML <head> templates, offline cache & HTTP 503 error recovery",
        icon = Icons.Filled.WifiTethering,
        accentColor = Color(0xFF9333EA),
    ),
    RESILIENCY_AND_BENCHMARK(
        path = "/resiliency",
        section = ShowcaseSection.RUNTIME_AND_RESILIENCY,
        title = "Resiliency & Benchmark",
        subtitle = "Fault-isolated bad markup injection + 200-op burst latency HUD",
        icon = Icons.Filled.Shield,
        accentColor = Color(0xFFDC2626),
    );

    val url: String
        get() = ShowcaseFixtures.previewURL(path)

    companion object {
        fun fromRouteArg(raw: String?): ShowcaseRoute? {
            val cleaned = raw?.trim()?.lowercase()?.removePrefix("/") ?: return null
            if (cleaned.isEmpty()) return null
            return entries.firstOrNull { route ->
                route.path.removePrefix("/").equals(cleaned, ignoreCase = true) ||
                    route.name.equals(cleaned, ignoreCase = true)
            }
        }
    }
}
