package dev.fyre.showcase.fixtures

import dev.fyre.bridge.FyreClientProfile
import dev.fyre.bridge.FyreFontFetchResponse
import dev.fyre.bridge.FyreFontResourceFetcher
import dev.fyre.bridge.LocalVMLMockHost
import dev.fyre.jetpack.core.DefaultFyreFontFetcher
import dev.fyre.showcase.ShowcaseRoute
import java.io.File

/**
 * Local showcase font fetcher serving genuine system `.ttf` bytes for deterministic
 * `https://fonts.fyre.local/` showcase `@font-face` and `<FontFace>` declarations while
 * delegating arbitrary external URLs (such as Google Fonts `.ttf` links) to [DefaultFyreFontFetcher].
 */
class ShowcaseFontResourceFetcher(
    private val fallback: FyreFontResourceFetcher = DefaultFyreFontFetcher(),
) : FyreFontResourceFetcher {

    override suspend fun fetchFontData(url: String, maxBytes: Int): FyreFontFetchResponse {
        val lower = url.lowercase()
        if (lower.startsWith("https://fonts.fyre.local/")) {
            val candidates = when {
                lower.endsWith("/typewriter.ttf") -> TYPEWRITER_FONT_PATHS
                lower.endsWith("/editorial-italic.ttf") -> EDITORIAL_ITALIC_FONT_PATHS
                else -> EDITORIAL_FONT_PATHS
            }
            val file = candidates.map(::File).firstOrNull { it.isFile && it.length() in 1L..maxBytes.toLong() }
            if (file != null) {
                return FyreFontFetchResponse(
                    data = file.readBytes(),
                    mimeType = "font/ttf",
                    statusCode = 200,
                )
            }
            throw IllegalStateException("No local TTF font found for showcase font URL '$url'.")
        }
        return fallback.fetchFontData(url, maxBytes)
    }

    companion object {
        private val EDITORIAL_FONT_PATHS = listOf(
            // Android system fonts
            "/system/fonts/NotoSerif-Regular.ttf",
            "/system/fonts/DroidSerif-Regular.ttf",
            "/system/fonts/Roboto-Regular.ttf",
            // macOS system fonts (for Robolectric unit tests)
            "/System/Library/Fonts/Supplemental/Georgia.ttf",
            "/System/Library/Fonts/Supplemental/Times New Roman.ttf",
            "/System/Library/Fonts/Supplemental/Arial.ttf",
            // Linux CI system fonts
            "/usr/share/fonts/truetype/dejavu/DejaVuSerif.ttf",
            "/usr/share/fonts/truetype/liberation/LiberationSerif-Regular.ttf",
        )

        private val EDITORIAL_ITALIC_FONT_PATHS = listOf(
            // Android system fonts
            "/system/fonts/NotoSerif-Italic.ttf",
            "/system/fonts/DroidSerif-Italic.ttf",
            "/system/fonts/Roboto-Italic.ttf",
            // macOS system fonts (for Robolectric unit tests)
            "/System/Library/Fonts/Supplemental/Georgia Italic.ttf",
            "/System/Library/Fonts/Supplemental/Times New Roman Italic.ttf",
            "/System/Library/Fonts/Supplemental/Georgia.ttf",
            // Linux CI system fonts
            "/usr/share/fonts/truetype/dejavu/DejaVuSerif-Italic.ttf",
            "/usr/share/fonts/truetype/liberation/LiberationSerif-Italic.ttf",
        ) + EDITORIAL_FONT_PATHS

        private val TYPEWRITER_FONT_PATHS = listOf(
            // Android system fonts
            "/system/fonts/DroidSansMono.ttf",
            "/system/fonts/RobotoMono-Regular.ttf",
            "/system/fonts/CutiveMono.ttf",
            "/system/fonts/Roboto-Regular.ttf",
            // macOS system fonts (for Robolectric unit tests)
            "/System/Library/Fonts/Supplemental/Courier New.ttf",
            "/System/Library/Fonts/Supplemental/Andale Mono.ttf",
            "/System/Library/Fonts/Supplemental/Arial.ttf",
            // Linux CI system fonts
            "/usr/share/fonts/truetype/dejavu/DejaVuSansMono.ttf",
            "/usr/share/fonts/truetype/liberation/LiberationMono-Regular.ttf",
        )
    }
}

/**
 * Central registry for all 16 Fyre Jetpack Showcase VML routes, navigation detail sub-routes,
 * external VSS stylesheets, offline-cached PWA routes, deterministic HTTP 503 failure endpoints,
 * and deterministic font + procedural image resource fetchers.
 */
object ShowcaseFixtures {
    const val BASE_ORIGIN: String = "https://showcase.fyre.local"

    fun previewURL(path: String): String {
        val normalized = if (path.startsWith("/")) path else "/$path"
        return "$BASE_ORIGIN$normalized"
    }

    fun xmlEscape(raw: String): String = buildString(raw.length) {
        for (ch in raw) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(ch)
            }
        }
    }

    /**
     * Registers all 16 showcase routes, `/navigation/detail/1`, `/navigation/detail/2`,
     * `/styles/tokens.vss` (`text/vss`), `/styles/jetpack.vss` (`text/jetpack+vss`),
     * offline-cached routes/stylesheets, `/lifecycle/503`, and deterministic font/image fetchers on [host].
     */
    fun registerAll(
        host: LocalVMLMockHost,
        deviceNativeActionCountProvider: () -> Int = { 0 },
        collectionsStateProvider: () -> Pair<Int, Boolean> = { 0 to false },
        navigationDepthProvider: () -> Int = { 0 },
    ) {
        if (host.fontResourceFetcher == null) {
            host.fontResourceFetcher = ShowcaseFontResourceFetcher()
        }
        if (host.imageResourceFetcher == null) {
            host.imageResourceFetcher = ShowcaseImageResourceFetcher()
        }

        // External VSS stylesheets (registered both online & offline-cached)
        host.registerStylesheet(
            pathOrURL = VSSFixtures.TOKENS_STYLESHEET_PATH,
            vss = VSSFixtures.tokensStylesheet,
            contentType = "text/vss",
        )
        host.registerOfflineCachedStylesheet(
            pathOrURL = VSSFixtures.TOKENS_STYLESHEET_PATH,
            vss = VSSFixtures.tokensStylesheet,
            contentType = "text/vss",
        )
        host.registerStylesheet(
            pathOrURL = VSSFixtures.JETPACK_STYLESHEET_PATH,
            vss = VSSFixtures.jetpackStylesheet,
            contentType = "text/jetpack+vss",
        )
        host.registerOfflineCachedStylesheet(
            pathOrURL = VSSFixtures.JETPACK_STYLESHEET_PATH,
            vss = VSSFixtures.jetpackStylesheet,
            contentType = "text/jetpack+vss",
        )

        // Getting Started (1-4)
        host.registerRoute(ShowcaseRoute.COUNTER.path, CoreFixtures.counterVML)
        host.registerDynamicRoute(ShowcaseRoute.DEVICE_NATIVE.path) { _, profile, acceptHeader ->
            CoreFixtures.deviceNativeVML(
                profile = profile,
                acceptHeader = acceptHeader,
                actionCount = deviceNativeActionCountProvider(),
            )
        }
        host.registerRoute(ShowcaseRoute.TYPOGRAPHY.path, CoreFixtures.typographyVML)
        host.registerRoute(ShowcaseRoute.VSS_STYLESHEETS.path, VSSFixtures.vssStylesheetsVML)

        // Controls & Input (5-7)
        host.registerRoute(ShowcaseRoute.BUTTONS_AND_CHIPS.path, CoreFixtures.buttonsAndChipsVML)
        host.registerRoute(ShowcaseRoute.FORMS.path, CoreFixtures.formsVML)
        host.registerRoute(ShowcaseRoute.INDICATORS.path, CoreFixtures.indicatorsVML)

        // Layout & Collections (8-9)
        host.registerRoute(ShowcaseRoute.LAYOUT_AND_GRIDS.path, LayoutAndMediaFixtures.layoutAndGridsVML)
        host.registerDynamicRoute(ShowcaseRoute.COLLECTIONS.path) { _, _, _ ->
            val (tabIdx, coreOnly) = collectionsStateProvider()
            LayoutAndMediaFixtures.collectionsVML(
                selectedTabIndex = tabIdx,
                filterOnlyCore = coreOnly,
            )
        }

        // Drawing & Media (10-12)
        host.registerRoute(ShowcaseRoute.GRAPHICS_AND_EFFECTS.path, LayoutAndMediaFixtures.graphicsAndEffectsVML)
        host.registerRoute(ShowcaseRoute.ANIMATIONS.path, AnimationsFixtures.animationsVML)
        host.registerRoute(ShowcaseRoute.IMAGES_AND_MEDIA.path, MediaFixtures.imagesAndMediaVML)

        // Navigation & Runtime (13-16)
        host.registerDynamicRoute(ShowcaseRoute.NAVIGATION.path) { _, _, _ ->
            NavigationFixtures.navigationRootVML(historyDepth = 0)
        }
        host.registerDynamicRoute(NavigationFixtures.DETAIL_1_PATH) { _, _, _ ->
            NavigationFixtures.detail1VML(historyDepth = (navigationDepthProvider() + 1).coerceAtLeast(1))
        }
        host.registerDynamicRoute(NavigationFixtures.DETAIL_2_PATH) { _, _, _ ->
            NavigationFixtures.detail2VML(historyDepth = (navigationDepthProvider() + 1).coerceAtLeast(1))
        }

        host.registerRoute(ShowcaseRoute.LIFECYCLE_AND_PWA.path, RuntimeFixtures.lifecycleAndPWAVML)
        host.registerOfflineCachedRoute(ShowcaseRoute.LIFECYCLE_AND_PWA.path, RuntimeFixtures.lifecycleAndPWAVML)
        host.registerRoute(ShowcaseRoute.RESILIENCY_LAB.path, RuntimeFixtures.resiliencyLabVML)
        host.registerRoute(ShowcaseRoute.BENCHMARK.path, RuntimeFixtures.benchmarkVML)

        // Lifecycle & PWA sub-routes (offline cache hit, online-only miss, HTTP 503 error)
        host.registerRoute(RuntimeFixtures.LIFECYCLE_CACHED_PATH, RuntimeFixtures.lifecycleCachedVML)
        host.registerOfflineCachedRoute(RuntimeFixtures.LIFECYCLE_CACHED_PATH, RuntimeFixtures.lifecycleCachedVML)
        host.registerRoute(RuntimeFixtures.LIFECYCLE_UNCACHED_PATH, RuntimeFixtures.lifecycleUncachedVML)
        host.registerFailingRoute(
            pathOrURL = RuntimeFixtures.LIFECYCLE_503_PATH,
            statusCode = 503,
            message = "Upstream Service Temporarily Unavailable (simulated HTTP 503).",
            isOffline = false,
        )
    }

    /** Returns the clean VML source for [route] (used by the Source Inspector and fixture tests). */
    fun sourceVML(
        route: ShowcaseRoute,
        profile: FyreClientProfile = FyreClientProfile.currentSystemDefault(),
        deviceNativeActionCount: Int = 0,
        collectionsTabIndex: Int = 0,
        collectionsFilterCoreOnly: Boolean = false,
        currentURL: String? = null,
        navigationDepth: Int = 0,
    ): String {
        val currentPath = currentURL?.removePrefix(BASE_ORIGIN)?.substringBefore('?')
        if (route == ShowcaseRoute.NAVIGATION) {
            return when (currentPath) {
                NavigationFixtures.DETAIL_1_PATH -> NavigationFixtures.detail1VML(navigationDepth.coerceAtLeast(1))
                NavigationFixtures.DETAIL_2_PATH -> NavigationFixtures.detail2VML(navigationDepth.coerceAtLeast(1))
                else -> NavigationFixtures.navigationRootVML(navigationDepth.coerceAtLeast(0))
            }
        }
        return when (route) {
            ShowcaseRoute.COUNTER -> CoreFixtures.counterVML
            ShowcaseRoute.DEVICE_NATIVE -> CoreFixtures.deviceNativeVML(
                profile = profile,
                acceptHeader = profile.acceptHeaderValue,
                actionCount = deviceNativeActionCount,
            )
            ShowcaseRoute.TYPOGRAPHY -> CoreFixtures.typographyVML
            ShowcaseRoute.VSS_STYLESHEETS -> VSSFixtures.vssStylesheetsVML
            ShowcaseRoute.BUTTONS_AND_CHIPS -> CoreFixtures.buttonsAndChipsVML
            ShowcaseRoute.FORMS -> CoreFixtures.formsVML
            ShowcaseRoute.INDICATORS -> CoreFixtures.indicatorsVML
            ShowcaseRoute.LAYOUT_AND_GRIDS -> LayoutAndMediaFixtures.layoutAndGridsVML
            ShowcaseRoute.COLLECTIONS -> LayoutAndMediaFixtures.collectionsVML(
                selectedTabIndex = collectionsTabIndex,
                filterOnlyCore = collectionsFilterCoreOnly,
            )
            ShowcaseRoute.GRAPHICS_AND_EFFECTS -> LayoutAndMediaFixtures.graphicsAndEffectsVML
            ShowcaseRoute.ANIMATIONS -> AnimationsFixtures.animationsVML
            ShowcaseRoute.IMAGES_AND_MEDIA -> MediaFixtures.imagesAndMediaVML
            ShowcaseRoute.NAVIGATION -> NavigationFixtures.navigationRootVML(navigationDepth.coerceAtLeast(0))
            ShowcaseRoute.LIFECYCLE_AND_PWA -> RuntimeFixtures.lifecycleAndPWAVML
            ShowcaseRoute.RESILIENCY_LAB -> RuntimeFixtures.resiliencyLabVML
            ShowcaseRoute.BENCHMARK -> RuntimeFixtures.benchmarkVML
        }
    }
}
