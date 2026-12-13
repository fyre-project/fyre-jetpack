package dev.fyre.showcase

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Exposure
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SmartButton
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import dev.fyre.showcase.fixtures.ShowcaseFixtures

/** Logical catalog groupings for the 16-screen Fyre Jetpack Showcase navigation shell. */
enum class ShowcaseSection(val title: String) {
    GETTING_STARTED("Getting Started"),
    CONTROLS_AND_INPUT("Controls & Input"),
    LAYOUT_AND_COLLECTIONS("Layout & Collections"),
    DRAWING_AND_MEDIA("Drawing & Media"),
    NAVIGATION_AND_RUNTIME("Navigation & Runtime");

    val routes: List<ShowcaseRoute>
        get() = ShowcaseRoute.entries.filter { it.section == this }
}

/**
 * 16 curated Material 3 interactive showcase screens demonstrating `:fyre-jetpack` and
 * `:fyre-bridge` (`text/jetpack+vml` & `text/jetpack+vss`) at full parity with the
 * Fyre SwiftUI Showcase.
 */
enum class ShowcaseRoute(
    val path: String,
    val section: ShowcaseSection,
    val title: String,
    val watchTitle: String,
    val subtitle: String,
    val icon: ImageVector,
    val accentColor: Color,
) {
    COUNTER(
        path = "/counter",
        section = ShowcaseSection.GETTING_STARTED,
        title = "Counter & Live Diffs",
        watchTitle = "Counter",
        subtitle = "Atomic RenderOp diffs without tree re-parsing",
        icon = Icons.Filled.Exposure,
        accentColor = Color(0xFF2563EB),
    ),
    DEVICE_NATIVE(
        path = "/device-native",
        section = ShowcaseSection.GETTING_STARTED,
        title = "Device Native",
        watchTitle = "Device Native",
        subtitle = "Accept: text/jetpack+vml negotiation across 6 Android targets",
        icon = Icons.Filled.Devices,
        accentColor = Color(0xFF0D9488),
    ),
    TYPOGRAPHY(
        path = "/typography",
        section = ShowcaseSection.GETTING_STARTED,
        title = "Typography, Web Fonts & Formatters",
        watchTitle = "Typography",
        subtitle = "Google Fonts .ttf, inline spans, Markdown, formatters & live dates",
        icon = Icons.Filled.TextFields,
        accentColor = Color(0xFF7C3AED),
    ),
    VSS_STYLESHEETS(
        path = "/vss",
        section = ShowcaseSection.GETTING_STARTED,
        title = "View Style Sheets (VSS)",
        watchTitle = "VSS Styles",
        subtitle = "@import, @layer, @media, @supports, & nesting, var(), attr() & reset;",
        icon = Icons.Filled.Brush,
        accentColor = Color(0xFF4F46E5),
    ),
    BUTTONS_AND_CHIPS(
        path = "/buttons",
        section = ShowcaseSection.CONTROLS_AND_INPUT,
        title = "Buttons, Chips & Menus",
        watchTitle = "Buttons",
        subtitle = "Material 3 buttons, FABs, chips, DropdownMenu & modal dialogs",
        icon = Icons.Filled.SmartButton,
        accentColor = Color(0xFF0284C7),
    ),
    FORMS(
        path = "/forms",
        section = ShowcaseSection.CONTROLS_AND_INPUT,
        title = "Form Controls",
        watchTitle = "Forms",
        subtitle = "Two-way FyreControlState across text, toggles, radio & slider",
        icon = Icons.Filled.Tune,
        accentColor = Color(0xFF4338CA),
    ),
    INDICATORS(
        path = "/indicators",
        section = ShowcaseSection.CONTROLS_AND_INPUT,
        title = "Indicators & States",
        watchTitle = "Indicators",
        subtitle = "Linear & circular progress, badges & live step controls",
        icon = Icons.Filled.Speed,
        accentColor = Color(0xFF16A34A),
    ),
    LAYOUT_AND_GRIDS(
        path = "/layout",
        section = ShowcaseSection.LAYOUT_AND_COLLECTIONS,
        title = "Stacks, Grids & Adaptive",
        watchTitle = "Layout",
        subtitle = "Column, Row, Box, FlowRow, Surface, Cards & weight()",
        icon = Icons.Filled.Dashboard,
        accentColor = Color(0xFF059669),
    ),
    COLLECTIONS(
        path = "/collections",
        section = ShowcaseSection.LAYOUT_AND_COLLECTIONS,
        title = "Lists, Tabs & Grids",
        watchTitle = "Collections",
        subtitle = "LazyColumn, LazyRow, ListItem, SecondaryTabRow & live filtering",
        icon = Icons.AutoMirrored.Filled.FormatListBulleted,
        accentColor = Color(0xFFB45309),
    ),
    GRAPHICS_AND_EFFECTS(
        path = "/graphics",
        section = ShowcaseSection.DRAWING_AND_MEDIA,
        title = "Shapes, Colors & Effects",
        watchTitle = "Shapes & FX",
        subtitle = "Declarative shapes, Brush gradients, color swatches & live transforms",
        icon = Icons.Filled.Palette,
        accentColor = Color(0xFFDB2777),
    ),
    ANIMATIONS(
        path = "/animations",
        section = ShowcaseSection.DRAWING_AND_MEDIA,
        title = "Animations & Motion",
        watchTitle = "Animations",
        subtitle = "5-curve race, wave stagger, 3D flip, KeyframeAnimator, PhaseAnimator & counter",
        icon = Icons.Filled.AutoAwesome,
        accentColor = Color(0xFF4F46E5),
    ),
    IMAGES_AND_MEDIA(
        path = "/media",
        section = ShowcaseSection.DRAWING_AND_MEDIA,
        title = "Images, Icons & AsyncImage",
        watchTitle = "Media",
        subtitle = "24 Material Icons, procedural AsyncImage phases & ContentScale modes",
        icon = Icons.Filled.Image,
        accentColor = Color(0xFFEA580C),
    ),
    NAVIGATION(
        path = "/navigation",
        section = ShowcaseSection.NAVIGATION_AND_RUNTIME,
        title = "Navigation, Sheets & Dialogs",
        watchTitle = "Navigation",
        subtitle = "History push/pop/popToRoot, ModalBottomSheet, FullScreenDialog & dialogs",
        icon = Icons.Filled.Layers,
        accentColor = Color(0xFF0D9488),
    ),
    LIFECYCLE_AND_PWA(
        path = "/lifecycle",
        section = ShowcaseSection.NAVIGATION_AND_RUNTIME,
        title = "Lifecycle & PWA",
        watchTitle = "Lifecycle",
        subtitle = "VML <head> templates, offline cache & HTTP 503 error recovery",
        icon = Icons.Filled.WifiTethering,
        accentColor = Color(0xFF9333EA),
    ),
    RESILIENCY_LAB(
        path = "/resiliency",
        section = ShowcaseSection.NAVIGATION_AND_RUNTIME,
        title = "Resiliency & Diagnostics",
        watchTitle = "Resiliency",
        subtitle = "Fault-isolated bad tags, casing typos, invalid modifiers & NaN sliders",
        icon = Icons.Filled.Shield,
        accentColor = Color(0xFFDC2626),
    ),
    BENCHMARK(
        path = "/benchmark",
        section = ShowcaseSection.NAVIGATION_AND_RUNTIME,
        title = "Live Burst Benchmark",
        watchTitle = "Benchmark",
        subtitle = "200-op RenderCommit burst throughput & nearest-rank p50/p95 telemetry",
        icon = Icons.Filled.Bolt,
        accentColor = Color(0xFFD97706),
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
