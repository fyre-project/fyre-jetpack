package dev.fyre.showcase

import android.content.res.Configuration
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.fyre.bridge.FyreConnectionState
import dev.fyre.bridge.FyreDialogResponse
import dev.fyre.bridge.FyreLifecycleTemplateKind
import dev.fyre.bridge.FyreNodeKind
import dev.fyre.bridge.FyreTargetPlatform
import dev.fyre.bridge.LocalVMLParser
import dev.fyre.jetpack.core.FyreDiagnosticCode
import dev.fyre.jetpack.core.FyreDiagnosticSeverity
import dev.fyre.jetpack.core.FyreDiagnostics
import dev.fyre.jetpack.core.FyreLifecycleTemplateTier
import dev.fyre.jetpack.core.FyreNode
import dev.fyre.jetpack.core.FyreTabSession
import dev.fyre.jetpack.core.FyreView
import dev.fyre.showcase.fixtures.NavigationFixtures
import dev.fyre.showcase.fixtures.RuntimeFixtures
import dev.fyre.showcase.fixtures.ShowcaseFixtures
import dev.fyre.showcase.fixtures.ShowcaseImageResourceFetcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ShowcaseFixturesTests {

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun clearDiagnosticsBefore() {
        FyreDiagnostics.clear()
    }

    @After
    fun clearDiagnosticsAfter() {
        FyreDiagnostics.clear()
    }

    // ------------------------------------------------------------------
    // 1. All 16 clean showcase documents + nested sub-routes parse,
    //    resolve VSS cleanly, and render via FyreView with ZERO warnings!
    // ------------------------------------------------------------------

    @Test
    fun allCleanShowcaseDocumentsParseAndRenderWithZeroDiagnostics() = runBlocking {
        assertEquals("Expected 16 showcase routes", 16, ShowcaseRoute.entries.size)
        assertEquals("Expected 5 showcase sections", 5, ShowcaseSection.entries.size)

        // Verify strict XML parsing for all 16 showcase routes + sub-routes.
        for (route in ShowcaseRoute.entries) {
            val vml = ShowcaseFixtures.sourceVML(route)
            val parsed = LocalVMLParser.parse(vml)
            assertTrue("Expected parsed nodes for ${route.path}", parsed.nodeCount > 1L)
        }
        assertTrue(LocalVMLParser.parse(NavigationFixtures.detail1VML()).nodeCount > 1L)
        assertTrue(LocalVMLParser.parse(NavigationFixtures.detail2VML()).nodeCount > 1L)
        assertTrue(LocalVMLParser.parse(RuntimeFixtures.bundledLifecycleVML).nodeCount > 1L)
        assertTrue(LocalVMLParser.parse(RuntimeFixtures.lifecycleCachedVML).nodeCount > 1L)
        assertTrue(LocalVMLParser.parse(RuntimeFixtures.lifecycleUncachedVML).nodeCount > 1L)

        // Render every single route live through ShowcaseController + FyreView and assert ZERO warnings/errors!
        val controller = ShowcaseController(
            initialRoute = ShowcaseRoute.COUNTER,
            mainDispatcher = Dispatchers.Unconfined,
        )
        var activeSession by mutableStateOf<FyreTabSession?>(null)

        composeRule.setContent {
            MaterialTheme {
                activeSession?.let { s ->
                    FyreView(session = s, modifier = Modifier.fillMaxSize())
                }
            }
        }

        try {
            for (route in ShowcaseRoute.entries) {
                FyreDiagnostics.clear()
                val session = controller.selectRoute(route)
                activeSession = session
                composeRule.waitForIdle()

                val problems = session.debugDiagnostics.filter {
                    it.severity == FyreDiagnosticSeverity.WARNING || it.severity == FyreDiagnosticSeverity.ERROR
                }
                assertTrue(
                    "Clean route ${route.path} emitted diagnostics: ${problems.joinToString { "[${it.code}] ${it.message}" }}",
                    problems.isEmpty(),
                )
                assertTrue("Expected live root node for ${route.path}", session.store.rootNode != null)
            }
        } finally {
            controller.shutdown()
        }
    }

    // ------------------------------------------------------------------
    // 2. End-to-end Counter interactive increment/decrement/reset via
    //    ShowcaseController updates live DOM without full reload.
    // ------------------------------------------------------------------

    @Test
    fun counterInteractiveMutationsUpdateDOMWithoutFullReload() = runBlocking {
        val controller = ShowcaseController(
            initialRoute = ShowcaseRoute.COUNTER,
            mainDispatcher = Dispatchers.Unconfined,
        )
        try {
            val session = controller.start()
            composeRule.setContent {
                MaterialTheme {
                    FyreView(session = session, modifier = Modifier.fillMaxSize())
                }
            }
            composeRule.waitForIdle()

            val initialRootID = session.store.rootNode!!.id
            val counterTextNode = findNodeByID(session.store.rootNode!!, "counter-value")!!
            assertEquals("0", counterTextNode.textContent)

            val incBtn = findNodeByID(session.store.rootNode!!, "btn-counter-increment")!!
            val decBtn = findNodeByID(session.store.rootNode!!, "btn-counter-decrement")!!
            val addTenBtn = findNodeByID(session.store.rootNode!!, "btn-counter-add-ten")!!
            val resetBtn = findNodeByID(session.store.rootNode!!, "btn-counter-reset")!!

            session.activate(incBtn)
            session.activate(incBtn)
            session.activate(addTenBtn)
            session.activate(decBtn)
            composeRule.waitForIdle()

            assertEquals(initialRootID, session.store.rootNode!!.id)
            assertEquals("11", findNodeByID(session.store.rootNode!!, "counter-value")!!.textContent)
            composeRule.onNodeWithText("11").assertExists()

            session.activate(resetBtn)
            composeRule.waitForIdle()

            assertEquals(initialRootID, session.store.rootNode!!.id)
            assertEquals("0", findNodeByID(session.store.rootNode!!, "counter-value")!!.textContent)
            assertNotNull(controller.latestCommitLatencyMs)
        } finally {
            controller.shutdown()
        }
    }

    // ------------------------------------------------------------------
    // 3. End-to-end Typography (/typography): local deterministic font
    //    fetch + reset, custom URL validation, Markdown, inline spans,
    //    formatters, and live dates with zero diagnostics.
    // ------------------------------------------------------------------

    @Test
    fun typographyFetchesLocalFontsResetsAndRendersRichTextAndFormatters() = runBlocking {
        val controller = ShowcaseController(
            initialRoute = ShowcaseRoute.TYPOGRAPHY,
            mainDispatcher = Dispatchers.Unconfined,
        )
        try {
            controller.engine.fontRegistry.clearRemoteFonts()
            val session = controller.start()
            composeRule.setContent {
                MaterialTheme {
                    FyreView(session = session, modifier = Modifier.fillMaxSize())
                }
            }
            composeRule.waitForIdle()

            val root = session.store.rootNode!!
            assertEquals("fallback", findNodeByID(root, "font-remote-badge")!!.textContent)
            assertFalse(controller.engine.fontRegistry.isLoaded("FyreEditorial"))
            assertFalse(controller.engine.fontRegistry.isLoaded("FyreTypewriter"))

            // Verify Markdown, inline spans, and formatters rendered cleanly.
            composeRule.onNodeWithText("Native AnnotatedString Markdown", substring = true).assertExists()
            composeRule.onNodeWithText("$1,249.95").assertExists()
            composeRule.onNodeWithText("87.5%").assertExists()
            composeRule.onNodeWithText("1,234,567.89").assertExists()

            // Fetch deterministic local FyreEditorial font.
            session.activate(findNodeByID(root, "btn-font-load-editorial")!!)
            controller.awaitPendingFontLoad()
            composeRule.waitForIdle()

            assertTrue(controller.engine.fontRegistry.isLoaded("FyreEditorial"))
            assertEquals("loaded", findNodeByID(session.store.rootNode!!, "font-remote-badge")!!.textContent)

            // Fetch deterministic local FyreTypewriter font.
            session.activate(findNodeByID(session.store.rootNode!!, "btn-font-load-typewriter")!!)
            controller.awaitPendingFontLoad()
            composeRule.waitForIdle()

            assertTrue(controller.engine.fontRegistry.isLoaded("FyreTypewriter"))
            assertEquals("loaded", findNodeByID(session.store.rootNode!!, "font-remote-badge")!!.textContent)

            // Empty custom URL shows validation feedback without crashing.
            session.activate(findNodeByID(session.store.rootNode!!, "btn-font-load-url")!!)
            composeRule.waitForIdle()
            assertEquals("invalid url", findNodeByID(session.store.rootNode!!, "font-remote-badge")!!.textContent)

            // Reset clears remote fonts back to system fallback.
            session.activate(findNodeByID(session.store.rootNode!!, "btn-font-reset")!!)
            composeRule.waitForIdle()
            assertFalse(controller.engine.fontRegistry.isLoaded("FyreEditorial"))
            assertFalse(controller.engine.fontRegistry.isLoaded("FyreTypewriter"))
            assertEquals("fallback", findNodeByID(session.store.rootNode!!, "font-remote-badge")!!.textContent)

            val problems = session.debugDiagnostics.filter {
                it.severity == FyreDiagnosticSeverity.WARNING || it.severity == FyreDiagnosticSeverity.ERROR
            }
            assertTrue("Expected zero diagnostics on /typography, got: $problems", problems.isEmpty())
        } finally {
            controller.shutdown()
        }
    }

    // ------------------------------------------------------------------
    // 4. End-to-end VSS (/vss) flow: initial resolvedStyleStatements,
    //    zero diagnostics, live .compact / .highlighted / .vss-unstyled
    //    (reset;) / theme tokens / data-pad (attr()) updates, zero reload!
    // ------------------------------------------------------------------

    @Test
    fun vssStylesheetsResolveAndMutateIncrementallyWithZeroReload() = runBlocking {
        val controller = ShowcaseController(
            initialRoute = ShowcaseRoute.VSS_STYLESHEETS,
            mainDispatcher = Dispatchers.Unconfined,
        )
        try {
            val session = controller.start()
            composeRule.setContent {
                MaterialTheme {
                    FyreView(session = session, modifier = Modifier.fillMaxSize())
                }
            }
            composeRule.waitForIdle()

            val initialRootID = session.store.rootNode!!.id
            val card = findNodeByID(session.store.rootNode!!, "vss-live-card")!!
            val heading = findNodeByID(session.store.rootNode!!, "vss-live-heading")!!
            val inlineBadge = findNodeByID(session.store.rootNode!!, "vss-inline-badge")!!
            val progressive = findNodeByID(session.store.rootNode!!, "vss-progressive-card")!!

            assertNotNull(card.resolvedStyleStatements)
            assertTrue(card.resolvedStyleStatements!!.any { it.contains("padding(16)") })
            assertTrue(heading.resolvedStyleStatements!!.any { it.contains("#4f46e5") })
            assertTrue(inlineBadge.resolvedStyleStatements!!.any { it.contains("background(#4f46e5") })
            assertTrue(progressive.resolvedStyleStatements!!.any { it.contains("shadow(") })

            val initialProblems = session.debugDiagnostics.filter {
                it.severity != FyreDiagnosticSeverity.INFO
            }
            assertTrue("Expected zero VSS diagnostics, got: $initialProblems", initialProblems.isEmpty())

            session.activate(findNodeByID(session.store.rootNode!!, "vss-toggle-compact")!!)
            composeRule.waitForIdle()
            assertEquals(initialRootID, session.store.rootNode!!.id)
            assertTrue(card.resolvedStyleStatements!!.any { it.contains("padding(8)") })

            session.activate(findNodeByID(session.store.rootNode!!, "vss-toggle-highlight")!!)
            composeRule.waitForIdle()
            assertTrue(card.resolvedStyleStatements!!.any { it.contains("border(2.dp, #4f46e5") })

            session.activate(findNodeByID(session.store.rootNode!!, "vss-cycle-theme")!!)
            composeRule.waitForIdle()
            assertTrue(card.resolvedStyleStatements!!.any { it.contains("#0ea5e9") })
            assertTrue(heading.resolvedStyleStatements!!.any { it.contains("#0ea5e9") })
            assertTrue(inlineBadge.resolvedStyleStatements!!.any { it.contains("#0ea5e9") })

            session.activate(findNodeByID(session.store.rootNode!!, "vss-toggle-compact")!!)
            session.activate(findNodeByID(session.store.rootNode!!, "vss-cycle-pad")!!)
            composeRule.waitForIdle()
            assertEquals("24", card.attributeValue("data-pad"))
            assertTrue(card.resolvedStyleStatements!!.any { it.contains("padding(24)") })

            session.activate(findNodeByID(session.store.rootNode!!, "vss-toggle-reset")!!)
            composeRule.waitForIdle()
            assertEquals(listOf("padding(10.dp)"), card.resolvedStyleStatements)
            assertEquals(initialRootID, session.store.rootNode!!.id)

            val postMutationProblems = session.debugDiagnostics.filter {
                it.severity != FyreDiagnosticSeverity.INFO
            }
            assertTrue("Expected zero diagnostics after VSS mutations: $postMutationProblems", postMutationProblems.isEmpty())
        } finally {
            controller.shutdown()
        }
    }

    // ------------------------------------------------------------------
    // 5. End-to-end Animations (/animations): 5-curve race, 6-dot wave,
    //    3D flip, hero morph, KeyframeAnimator, PhaseAnimator, counter,
    //    AnimatedVisibility, and Crossfade.
    // ------------------------------------------------------------------

    @Test
    fun animationsScreenDrivesAllInteractivePrimitivesWithZeroDiagnostics() = runBlocking {
        val controller = ShowcaseController(
            initialRoute = ShowcaseRoute.ANIMATIONS,
            mainDispatcher = Dispatchers.Unconfined,
        )
        try {
            val session = controller.start()
            composeRule.setContent {
                MaterialTheme {
                    FyreView(session = session, modifier = Modifier.fillMaxSize())
                }
            }
            composeRule.waitForIdle()

            val root = session.store.rootNode!!

            // 1. 5-Curve Physics Race
            session.activate(findNodeByID(root, "btn-anim-race")!!)
            composeRule.mainClock.advanceTimeBy(300L)
            composeRule.waitForIdle()
            for (curveId in listOf("linear", "bezier", "smooth", "bouncy", "underdamped")) {
                val orb = findNodeByID(session.store.rootNode!!, "anim-race-$curveId")!!
                assertEquals("200.dp", orb.attributeValue("offsetX"))
                assertEquals("1.18", orb.attributeValue("scale"))
            }

            // 2. Staggered Wave Cascade (6 dots)
            session.activate(findNodeByID(session.store.rootNode!!, "btn-anim-wave")!!)
            composeRule.mainClock.advanceTimeBy(200L)
            composeRule.waitForIdle()
            for (i in 0 until 6) {
                val dot = findNodeByID(session.store.rootNode!!, "anim-wave-dot-$i")!!
                assertEquals("-22.dp", dot.attributeValue("offsetY"))
            }

            // 3. 3D Perspective Card Flip
            session.activate(findNodeByID(session.store.rootNode!!, "btn-anim-flip")!!)
            composeRule.mainClock.advanceTimeBy(250L)
            composeRule.waitForIdle()
            assertEquals("180", findNodeByID(session.store.rootNode!!, "anim-flip-front")!!.attributeValue("rotationY"))
            assertEquals("0", findNodeByID(session.store.rootNode!!, "anim-flip-back")!!.attributeValue("rotationY"))

            // 4. Hero Expand/Collapse Morph
            session.activate(findNodeByID(session.store.rootNode!!, "btn-anim-hero")!!)
            composeRule.waitForIdle()
            assertEquals("22.dp", findNodeByID(session.store.rootNode!!, "anim-hero-box")!!.attributeValue("padding"))
            assertEquals("true", findNodeByID(session.store.rootNode!!, "anim-hero-extra")!!.attributeValue("visible"))

            // 5. KeyframeAnimator presets (bounce, spin, shake)
            session.activate(findNodeByID(session.store.rootNode!!, "btn-anim-kf-bounce")!!)
            session.activate(findNodeByID(session.store.rootNode!!, "btn-anim-kf-spin")!!)
            session.activate(findNodeByID(session.store.rootNode!!, "btn-anim-kf-shake")!!)
            composeRule.mainClock.advanceTimeBy(300L)
            composeRule.waitForIdle()
            val kfNode = findNodeByID(session.store.rootNode!!, "anim-keyframe")!!
            assertEquals("shake", kfNode.attributeValue("preset"))
            assertEquals("3", kfNode.attributeValue("trigger"))

            // 6. PhaseAnimator Pause/Play toggle
            session.activate(findNodeByID(session.store.rootNode!!, "btn-anim-phase-toggle")!!)
            composeRule.waitForIdle()
            assertEquals("false", findNodeByID(session.store.rootNode!!, "anim-phase-pulse")!!.attributeValue("playing"))
            assertEquals("false", findNodeByID(session.store.rootNode!!, "anim-phase-orbit")!!.attributeValue("playing"))

            // 7. AnimatedCounter (-10, -1, +1, +10)
            session.activate(findNodeByID(session.store.rootNode!!, "btn-anim-counter-add10")!!)
            session.activate(findNodeByID(session.store.rootNode!!, "btn-anim-counter-add1")!!)
            session.activate(findNodeByID(session.store.rootNode!!, "btn-anim-counter-sub1")!!)
            composeRule.mainClock.advanceTimeBy(300L)
            composeRule.waitForIdle()
            assertEquals("138", findNodeByID(session.store.rootNode!!, "anim-counter")!!.attributeValue("value"))
            composeRule.onNodeWithText("138").assertExists()

            session.activate(findNodeByID(session.store.rootNode!!, "btn-anim-counter-sub10")!!)
            composeRule.mainClock.advanceTimeBy(300L)
            composeRule.waitForIdle()
            assertEquals("128", findNodeByID(session.store.rootNode!!, "anim-counter")!!.attributeValue("value"))

            // 8. AnimatedVisibility & Crossfade
            session.activate(findNodeByID(session.store.rootNode!!, "btn-anim-toggle-visibility")!!)
            session.activate(findNodeByID(session.store.rootNode!!, "btn-anim-scene-sunset")!!)
            composeRule.waitForIdle()
            assertEquals("false", findNodeByID(session.store.rootNode!!, "anim-visibility")!!.attributeValue("visible"))
            assertEquals("sunset", findNodeByID(session.store.rootNode!!, "anim-crossfade")!!.attributeValue("targetState"))

            val problems = session.debugDiagnostics.filter {
                it.severity == FyreDiagnosticSeverity.WARNING || it.severity == FyreDiagnosticSeverity.ERROR
            }
            assertTrue("Expected zero diagnostics on /animations, got: $problems", problems.isEmpty())
        } finally {
            controller.shutdown()
        }
    }

    // ------------------------------------------------------------------
    // 6. End-to-end Media (/media): ShowcaseImageResourceFetcher PNGs,
    //    AsyncImage success loading & 404 error slot fallback.
    // ------------------------------------------------------------------

    @Test
    fun mediaScreenServesProceduralPngsAndRendersAsyncImageSuccessAnd404Slot() = runBlocking {
        // Verify deterministic procedural PNG generator produces valid PNG headers & 404 errors.
        val fetcher = ShowcaseImageResourceFetcher()
        for (url in listOf(
            ShowcaseImageResourceFetcher.AURORA_URL,
            ShowcaseImageResourceFetcher.SUNSET_URL,
            ShowcaseImageResourceFetcher.EMERALD_URL,
        )) {
            val response = fetcher.fetchImageData(url, maxBytes = 1024 * 1024)
            assertEquals(200, response.statusCode)
            assertEquals("image/png", response.mimeType)
            assertTrue("Expected valid PNG signature for $url", response.data.size > 32)
            assertEquals(0x89.toByte(), response.data[0])
            assertEquals('P'.code.toByte(), response.data[1])
            assertEquals('N'.code.toByte(), response.data[2])
            assertEquals('G'.code.toByte(), response.data[3])
        }
        var threw404 = false
        try {
            fetcher.fetchImageData(ShowcaseImageResourceFetcher.BROKEN_URL, maxBytes = 1024 * 1024)
        } catch (e: IllegalStateException) {
            threw404 = e.message?.contains("404") == true
        }
        assertTrue("Expected HTTP 404 exception for broken.png", threw404)

        val controller = ShowcaseController(
            initialRoute = ShowcaseRoute.IMAGES_AND_MEDIA,
            mainDispatcher = Dispatchers.Unconfined,
        )
        try {
            val session = controller.start()
            composeRule.setContent {
                MaterialTheme {
                    FyreView(session = session, modifier = Modifier.fillMaxSize())
                }
            }
            composeRule.waitForIdle()

            // Wait for background IO decode of aurora.png to populate the image cache.
            repeat(50) {
                if (controller.engine.imageLoader.cached(ShowcaseImageResourceFetcher.AURORA_URL) != null) return@repeat
                delay(20)
                composeRule.waitForIdle()
            }
            assertNotNull(
                "Expected aurora.png decoded and cached by FyreImageLoader",
                controller.engine.imageLoader.cached(ShowcaseImageResourceFetcher.AURORA_URL),
            )

            // Switch to Sunset -> Emerald -> Broken 404 error slot.
            session.activate(findNodeByID(session.store.rootNode!!, "btn-media-sunset")!!)
            composeRule.waitForIdle()
            assertEquals(
                ShowcaseImageResourceFetcher.SUNSET_URL,
                findNodeByID(session.store.rootNode!!, "media-async-preview")!!.attributeValue("src"),
            )
            assertEquals("sunset.png", findNodeByID(session.store.rootNode!!, "media-async-badge")!!.textContent)

            session.activate(findNodeByID(session.store.rootNode!!, "btn-media-broken")!!)
            composeRule.waitForIdle()
            repeat(50) {
                composeRule.waitForIdle()
                val found = runCatching {
                    composeRule.onNodeWithText("HTTP 404 · Graceful Error Slot").assertExists()
                    true
                }.getOrDefault(false)
                if (found) return@repeat
                delay(20)
            }
            composeRule.onNodeWithText("HTTP 404 · Graceful Error Slot").assertExists()

            val problems = session.debugDiagnostics.filter {
                it.severity == FyreDiagnosticSeverity.WARNING || it.severity == FyreDiagnosticSeverity.ERROR
            }
            assertTrue("Expected zero diagnostics on /media, got: $problems", problems.isEmpty())
        } finally {
            controller.shutdown()
        }
    }

    // ------------------------------------------------------------------
    // 7. End-to-end Navigation (/navigation): Detail #1 -> Detail #2 ->
    //    Pop to Root, ModalBottomSheet + FullScreenDialog open/dismiss,
    //    and native Alert/Confirm/Prompt dialog readout.
    // ------------------------------------------------------------------

    @Test
    fun navigationScreenSupportsPushPopToRootModalsAndDialogs() = runBlocking {
        val controller = ShowcaseController(
            initialRoute = ShowcaseRoute.NAVIGATION,
            mainDispatcher = Dispatchers.Unconfined,
        )
        try {
            val session = controller.start()
            composeRule.setContent {
                MaterialTheme {
                    FyreView(session = session, modifier = Modifier.fillMaxSize())
                }
            }
            composeRule.waitForIdle()

            // 1. ModalBottomSheet open -> interactive ping -> dismiss CustomEvent syncs open="false".
            session.activate(findNodeByID(session.store.rootNode!!, "btn-nav-open-sheet")!!)
            composeRule.waitForIdle()
            val sheetNode = findNodeByID(session.store.rootNode!!, "nav-sheet")!!
            assertEquals("true", sheetNode.attributeValue("open"))
            composeRule.onNodeWithText("Material 3 Bottom Sheet").assertExists()

            session.activate(findNodeByID(session.store.rootNode!!, "btn-nav-sheet-ping")!!)
            composeRule.waitForIdle()
            assertEquals("Interactive sheet pings: 1", findNodeByID(session.store.rootNode!!, "nav-sheet-echo")!!.textContent)

            session.dispatchCustomEvent(sheetNode, "dismiss")
            composeRule.waitForIdle()
            assertEquals("false", findNodeByID(session.store.rootNode!!, "nav-sheet")!!.attributeValue("open"))
            composeRule.onNodeWithText("Material 3 Bottom Sheet").assertDoesNotExist()

            // 2. FullScreenDialog open -> interactive action -> dismiss CustomEvent syncs open="false".
            session.activate(findNodeByID(session.store.rootNode!!, "btn-nav-open-cover")!!)
            composeRule.waitForIdle()
            val coverNode = findNodeByID(session.store.rootNode!!, "nav-cover")!!
            assertEquals("true", coverNode.attributeValue("open"))
            composeRule.onNodeWithText("Edge-to-Edge FullScreenDialog").assertExists()

            session.activate(findNodeByID(session.store.rootNode!!, "btn-nav-cover-ping")!!)
            composeRule.waitForIdle()
            assertEquals("Cover interactions: 1", findNodeByID(session.store.rootNode!!, "nav-cover-echo")!!.textContent)

            session.dispatchCustomEvent(coverNode, "dismiss")
            composeRule.waitForIdle()
            assertEquals("false", findNodeByID(session.store.rootNode!!, "nav-cover")!!.attributeValue("open"))
            composeRule.onNodeWithText("Edge-to-Edge FullScreenDialog").assertDoesNotExist()

            // 3. Dialog bridge readout (Prompt).
            session.activate(findNodeByID(session.store.rootNode!!, "btn-nav-dialog-prompt")!!)
            composeRule.waitForIdle()
            assertNotNull("Expected activeDialog on Prompt trigger", session.activeDialog)
            session.respondToDialog(FyreDialogResponse.Accepted("Fyre Jetpack"))
            composeRule.waitForIdle()
            assertEquals(
                "Prompt accepted -> \"Fyre Jetpack\"",
                findNodeByID(session.store.rootNode!!, "nav-dialog-result")!!.textContent,
            )

            // 4. Push Detail #1 -> Detail #2 -> Pop to Root!
            session.activate(findNodeByID(session.store.rootNode!!, "btn-nav-detail-1")!!)
            composeRule.waitForIdle()
            assertEquals(ShowcaseFixtures.previewURL(NavigationFixtures.DETAIL_1_PATH), session.currentURL)
            assertEquals(1, session.historyDepth)
            composeRule.onNodeWithText("Detail Screen #1").assertExists()

            session.activate(findNodeByID(session.store.rootNode!!, "btn-nav-detail-2")!!)
            composeRule.waitForIdle()
            assertEquals(ShowcaseFixtures.previewURL(NavigationFixtures.DETAIL_2_PATH), session.currentURL)
            assertEquals(2, session.historyDepth)
            composeRule.onNodeWithText("Detail Screen #2").assertExists()

            session.activate(findNodeByID(session.store.rootNode!!, "btn-nav-pop-root")!!)
            composeRule.waitForIdle()
            assertEquals(ShowcaseRoute.NAVIGATION.url, session.currentURL)
            composeRule.onNodeWithText("Navigation, Sheets & Dialogs").assertExists()

            val problems = session.debugDiagnostics.filter {
                it.severity == FyreDiagnosticSeverity.WARNING || it.severity == FyreDiagnosticSeverity.ERROR
            }
            assertTrue("Expected zero diagnostics on /navigation, got: $problems", problems.isEmpty())
        } finally {
            controller.shutdown()
        }
    }

    // ------------------------------------------------------------------
    // 8. End-to-end Lifecycle & PWA (/lifecycle) flow: Tier 1 <head>
    //    templates, offline cache hit, offline cache miss, HTTP 503 error.
    // ------------------------------------------------------------------

    @Test
    fun lifecycleAndPWAHandlesHeadTemplatesOfflineAndHttp503() = runBlocking {
        val controller = ShowcaseController(
            initialRoute = ShowcaseRoute.LIFECYCLE_AND_PWA,
            mainDispatcher = Dispatchers.Unconfined,
        )
        try {
            val session = controller.start()
            composeRule.setContent {
                MaterialTheme {
                    FyreView(session = session, modifier = Modifier.fillMaxSize())
                }
            }
            composeRule.waitForIdle()

            for (kind in FyreLifecycleTemplateKind.entries) {
                val resolved = controller.engine.lifecycleTemplates.resolve(kind, ShowcaseRoute.LIFECYCLE_AND_PWA.url)
                assertNotNull("Expected Tier 1 template for $kind", resolved)
                assertEquals(FyreLifecycleTemplateTier.LIVE_REMOTE, resolved!!.tier)
            }

            controller.simulateLifecycleOfflineCacheHit()
            composeRule.waitForIdle()
            assertEquals(FyreConnectionState.Connected, session.connectionState)
            composeRule.onNodeWithText("Served From Offline Cache").assertExists()

            controller.simulateLifecycleOfflineCacheMiss()
            composeRule.waitForIdle()
            assertTrue(
                "Expected Disconnected state on offline miss, got ${session.connectionState}",
                session.connectionState is FyreConnectionState.Disconnected,
            )
            composeRule.onNodeWithText("Offline Overlay (Tier 1)").assertExists()

            controller.simulateLifecycleHttp503()
            composeRule.waitForIdle()
            val errorState = session.connectionState as? FyreConnectionState.Error
            assertNotNull("Expected Error state on HTTP 503", errorState)
            assertEquals(503, errorState!!.failure.statusCode)
            composeRule.onNodeWithText("Server Error Takeover").assertExists()
            composeRule.onNodeWithText("503").assertExists()
            composeRule.onNodeWithText("Upstream Service Temporarily Unavailable (simulated HTTP 503).").assertExists()

            controller.reconnectLifecycle()
            composeRule.waitForIdle()
            assertEquals(FyreConnectionState.Connected, session.connectionState)
        } finally {
            controller.shutdown()
        }
    }

    // ------------------------------------------------------------------
    // 9. Dedicated Resiliency Lab (/resiliency) fault isolation & clear.
    // ------------------------------------------------------------------

    @Test
    fun resiliencyLabIsolatesFaultsCleanly() = runBlocking {
        val controller = ShowcaseController(
            initialRoute = ShowcaseRoute.RESILIENCY_LAB,
            mainDispatcher = Dispatchers.Unconfined,
        )
        try {
            val session = controller.start()
            composeRule.setContent {
                MaterialTheme {
                    FyreView(session = session, modifier = Modifier.fillMaxSize())
                }
            }
            composeRule.waitForIdle()

            assertTrue(session.debugDiagnostics.isEmpty())

            val root = session.store.rootNode!!
            session.activate(findNodeByID(root, "btn-res-unknown-tag")!!)
            session.activate(findNodeByID(root, "btn-res-casing-typo")!!)
            session.activate(findNodeByID(root, "btn-res-bad-modifier")!!)
            session.activate(findNodeByID(root, "btn-res-nan-slider")!!)
            composeRule.waitForIdle()

            assertEquals(4, controller.resiliencyInjectedCount)
            val codes = session.debugDiagnostics.map { it.code }.toSet()
            assertTrue("Expected FYRE-TAG-001 in $codes", FyreDiagnosticCode.UNKNOWN_TAG in codes)
            assertTrue("Expected FYRE-TAG-002 in $codes", FyreDiagnosticCode.TAG_CASING_MISMATCH in codes)
            assertTrue("Expected FYRE-MOD-001 in $codes", FyreDiagnosticCode.UNKNOWN_MODIFIER in codes)
            assertTrue("Expected FYRE-MOD-002 in $codes", FyreDiagnosticCode.INVALID_MODIFIER_ARGS in codes)
            assertTrue("Expected FYRE-ATTR-001 in $codes", FyreDiagnosticCode.INVALID_ATTRIBUTE in codes)

            session.activate(findNodeByID(session.store.rootNode!!, "btn-res-clear")!!)
            composeRule.waitForIdle()
            assertEquals(0, controller.resiliencyInjectedCount)
        } finally {
            controller.shutdown()
        }
    }

    // ------------------------------------------------------------------
    // 10. Dedicated Live Burst Benchmark (/benchmark) + Reset Stats.
    // ------------------------------------------------------------------

    @Test
    fun benchmarkScreenComputesPercentilesAndResetsStats() = runBlocking {
        val controller = ShowcaseController(
            initialRoute = ShowcaseRoute.BENCHMARK,
            mainDispatcher = Dispatchers.Unconfined,
        )
        try {
            val session = controller.start()
            composeRule.setContent {
                MaterialTheme {
                    FyreView(session = session, modifier = Modifier.fillMaxSize())
                }
            }
            composeRule.waitForIdle()

            assertTrue(session.debugDiagnostics.isEmpty())
            assertEquals("idle", findNodeByID(session.store.rootNode!!, "bench-row-0")!!.textContent)

            session.activate(findNodeByID(session.store.rootNode!!, "btn-bench-run")!!)
            composeRule.waitForIdle()

            assertEquals(1, controller.benchmarkBurstCount)
            assertEquals(RuntimeFixtures.BENCHMARK_OPS_PER_BURST, controller.benchmarkTotalOps)
            val p50 = controller.benchmarkP50Ms
            val p95 = controller.benchmarkP95Ms
            assertNotNull("Expected finite benchmarkP50Ms", p50)
            assertNotNull("Expected finite benchmarkP95Ms", p95)
            assertTrue("Expected finite non-negative p50, got $p50", p50!!.isFinite() && p50 >= 0.0)
            assertTrue("Expected finite non-negative p95 >= p50, got p95=$p95 p50=$p50", p95!!.isFinite() && p95 >= p50)
            assertNotEquals("idle", findNodeByID(session.store.rootNode!!, "bench-row-0")!!.textContent)

            session.activate(findNodeByID(session.store.rootNode!!, "btn-bench-reset")!!)
            composeRule.waitForIdle()

            assertEquals(0, controller.benchmarkBurstCount)
            assertEquals(0, controller.benchmarkTotalOps)
            assertNull(controller.benchmarkP50Ms)
            assertNull(controller.benchmarkP95Ms)
            assertEquals("idle", findNodeByID(session.store.rootNode!!, "bench-row-0")!!.textContent)
            assertEquals("-- ms", findNodeByID(session.store.rootNode!!, "bench-p50")!!.textContent)
        } finally {
            controller.shutdown()
        }
    }

    // ------------------------------------------------------------------
    // 11. Device Native (/device-native) Accept header negotiation.
    // ------------------------------------------------------------------

    @Test
    fun deviceNativeSwitcherNegotiatesAcceptHeaderAcrossTargets() = runBlocking {
        val controller = ShowcaseController(
            initialRoute = ShowcaseRoute.DEVICE_NATIVE,
            mainDispatcher = Dispatchers.Unconfined,
        )
        try {
            val session = controller.start()
            composeRule.setContent {
                MaterialTheme {
                    FyreView(session = session, modifier = Modifier.fillMaxSize())
                }
            }
            composeRule.waitForIdle()

            for (target in listOf(FyreTargetPlatform.WEAR_OS, FyreTargetPlatform.ANDROID_TV, FyreTargetPlatform.ANDROID_XR)) {
                controller.selectSimulatedTarget(target)
                composeRule.waitForIdle()
                val acceptNode = findNodeByID(session.store.rootNode!!, "dn-accept-header")!!
                assertTrue(
                    "Expected Accept header with text/jetpack+vml and target=${target.wireValue}, got: ${acceptNode.textContent}",
                    acceptNode.textContent.contains("text/jetpack+vml") &&
                        acceptNode.textContent.contains("target=${target.wireValue}"),
                )
            }
        } finally {
            controller.shutdown()
        }
    }

    // ------------------------------------------------------------------
    // 12. Multi-Device Shells: TvShowcaseRootView, WearShowcaseRootView,
    //     XrShowcaseRootView & ShowcaseRootView auto-dispatch.
    // ------------------------------------------------------------------

    @Test
    fun allShowcaseRoutesProvideConciseWatchTitles() {
        for (route in ShowcaseRoute.entries) {
            assertTrue("Expected non-blank watchTitle for ${route.path}", route.watchTitle.isNotBlank())
            assertTrue(
                "Expected concise watchTitle (<= 16 chars) for ${route.path}, got '${route.watchTitle}'",
                route.watchTitle.length <= 16,
            )
        }
    }

    @Test
    fun tvShowcaseRootViewRendersNavigatesAndInspectsWithZeroDiagnostics(): Unit = runBlocking {
        val controller = ShowcaseController(
            initialRoute = ShowcaseRoute.COUNTER,
            mainDispatcher = Dispatchers.Unconfined,
        )
        try {
            composeRule.setContent {
                TvShowcaseRootView(
                    initialRoute = ShowcaseRoute.COUNTER,
                    controller = controller,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithText("Android TV · 10-Foot").assertExists()
            composeRule.onNodeWithText("Source").assertExists()
            composeRule.onNodeWithText("Reload").assertExists()

            // Navigate to /vss from the TV rail and toggle the trailing TV Source Inspector panel.
            composeRule.onAllNodesWithText(ShowcaseRoute.VSS_STYLESHEETS.title).onFirst().performClick()
            composeRule.waitForIdle()
            assertEquals(ShowcaseRoute.VSS_STYLESHEETS, controller.selectedRoute)

            composeRule.onNodeWithText("Source").performClick()
            composeRule.waitForIdle()
            assertTrue(controller.showSourceInspector)
            composeRule.onNodeWithText("Source Inspector").assertExists()

            composeRule.onNodeWithText("Close").performClick()
            composeRule.waitForIdle()
            assertFalse(controller.showSourceInspector)

            val session = controller.sessionsByRoute[ShowcaseRoute.VSS_STYLESHEETS]
            assertNotNull("Expected active TV session for /vss", session)
            val problems = session!!.debugDiagnostics.filter {
                it.severity == FyreDiagnosticSeverity.WARNING || it.severity == FyreDiagnosticSeverity.ERROR
            }
            assertTrue("Expected zero TV diagnostics, got: $problems", problems.isEmpty())
        } finally {
            controller.shutdown()
        }
    }

    @Test
    fun wearShowcaseRootViewRendersRoundPickerAndLiveDetailWithZeroDiagnostics(): Unit = runBlocking {
        val controller = ShowcaseController(
            initialRoute = ShowcaseRoute.COUNTER,
            mainDispatcher = Dispatchers.Unconfined,
        )
        try {
            composeRule.setContent {
                val baseConfig = LocalConfiguration.current
                val roundWatchConfig = Configuration(baseConfig).apply {
                    uiMode = (uiMode and Configuration.UI_MODE_TYPE_MASK.inv()) or Configuration.UI_MODE_TYPE_WATCH
                    screenLayout = (screenLayout and Configuration.SCREENLAYOUT_ROUND_MASK.inv()) or
                        Configuration.SCREENLAYOUT_ROUND_YES
                    screenWidthDp = 210
                    screenHeightDp = 210
                    smallestScreenWidthDp = 210
                }
                CompositionLocalProvider(LocalConfiguration provides roundWatchConfig) {
                    WearShowcaseRootView(
                        initialRoute = null,
                        controller = controller,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            composeRule.waitForIdle()

            // Initial state: circular OLED route picker with concise watchTitles.
            composeRule.onNodeWithText("Fyre Watch").assertExists()
            composeRule.onNodeWithText(ShowcaseRoute.COUNTER.watchTitle).assertExists()
            composeRule.onNodeWithText(ShowcaseRoute.VSS_STYLESHEETS.watchTitle).assertExists()

            // Tap "Counter" pill -> opens live FyreView detail with slim "← Routes" chip and status pill.
            composeRule.onNodeWithText(ShowcaseRoute.COUNTER.watchTitle).performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("← Routes").assertExists()
            composeRule.onNodeWithText("0 diag", substring = true).assertExists()

            val session = controller.sessionsByRoute[ShowcaseRoute.COUNTER]
            assertNotNull("Expected live Wear OS session for /counter", session)
            val problems = session!!.debugDiagnostics.filter {
                it.severity == FyreDiagnosticSeverity.WARNING || it.severity == FyreDiagnosticSeverity.ERROR
            }
            assertTrue("Expected zero Wear OS diagnostics, got: $problems", problems.isEmpty())

            // Tap "← Routes" -> returns cleanly to the circular route picker.
            composeRule.onNodeWithText("← Routes").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Fyre Watch").assertExists()
        } finally {
            controller.shutdown()
        }
    }

    @Test
    fun wearShowcaseRootViewOpensDirectlyWhenInitialRouteProvided(): Unit = runBlocking {
        val controller = ShowcaseController(
            initialRoute = ShowcaseRoute.VSS_STYLESHEETS,
            mainDispatcher = Dispatchers.Unconfined,
        )
        try {
            composeRule.setContent {
                WearShowcaseRootView(
                    initialRoute = ShowcaseRoute.VSS_STYLESHEETS,
                    controller = controller,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithText("← Routes").assertExists()
            composeRule.onNodeWithText(ShowcaseRoute.VSS_STYLESHEETS.watchTitle).assertExists()
            val session = controller.sessionsByRoute[ShowcaseRoute.VSS_STYLESHEETS]
            assertNotNull("Expected direct deep-link Wear OS session for /vss", session)
            val problems = session!!.debugDiagnostics.filter {
                it.severity == FyreDiagnosticSeverity.WARNING || it.severity == FyreDiagnosticSeverity.ERROR
            }
            assertTrue("Expected zero Wear OS /vss diagnostics, got: $problems", problems.isEmpty())
        } finally {
            controller.shutdown()
        }
    }

    @Test
    fun showcaseRootViewAutoDispatchesToXrShellWithZeroDiagnostics(): Unit = runBlocking {
        val controller = ShowcaseController(
            initialRoute = ShowcaseRoute.COUNTER,
            mainDispatcher = Dispatchers.Unconfined,
        )
        try {
            composeRule.setContent {
                ShowcaseRootView(
                    initialRoute = ShowcaseRoute.COUNTER,
                    controller = controller,
                    targetPlatformOverride = FyreTargetPlatform.ANDROID_XR,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithText("Fyre XR").assertExists()
            composeRule.onNodeWithText("XR Window").assertExists()

            val session = controller.sessionsByRoute[ShowcaseRoute.COUNTER]
            assertNotNull("Expected active XR session", session)
            val problems = session!!.debugDiagnostics.filter {
                it.severity == FyreDiagnosticSeverity.WARNING || it.severity == FyreDiagnosticSeverity.ERROR
            }
            assertTrue("Expected zero XR diagnostics, got: $problems", problems.isEmpty())
        } finally {
            controller.shutdown()
        }
    }

    @Test
    fun wearAndTvShellsSyncClientProfileBeforeInitialDeviceNativeFetch(): Unit = runBlocking {
        val wearController = ShowcaseController(
            initialRoute = ShowcaseRoute.DEVICE_NATIVE,
            mainDispatcher = Dispatchers.Unconfined,
        )
        try {
            composeRule.setContent {
                WearShowcaseRootView(
                    initialRoute = ShowcaseRoute.DEVICE_NATIVE,
                    controller = wearController,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            composeRule.waitForIdle()
            val wearSession = wearController.sessionsByRoute[ShowcaseRoute.DEVICE_NATIVE]
            assertNotNull("Expected active Wear /device-native session", wearSession)
            val wearAccept = findNodeByID(wearSession!!.store.rootNode!!, "dn-accept-header")!!.textContent
            assertTrue(
                "Expected initial Wear /device-native Accept to negotiate target=wear-os & color-scheme=dark, got: $wearAccept",
                wearAccept.contains("target=wear-os") && wearAccept.contains("color-scheme=dark"),
            )
            composeRule.onNodeWithText("Glanceable Wrist Card").assertExists()
        } finally {
            wearController.shutdown()
        }
    }

    private fun findNodeByID(root: FyreNode, explicitID: String): FyreNode? {
        val stack = ArrayDeque<FyreNode>()
        stack.addLast(root)
        while (stack.isNotEmpty()) {
            val cur = stack.removeLast()
            if (cur.kind == FyreNodeKind.ELEMENT && cur.explicitID == explicitID) return cur
            for (i in cur.children.lastIndex downTo 0) {
                stack.addLast(cur.children[i])
            }
        }
        return null
    }
}
