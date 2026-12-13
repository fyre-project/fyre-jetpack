package dev.fyre.showcase

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import dev.fyre.bridge.FyreConnectionState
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
import dev.fyre.showcase.fixtures.RuntimeFixtures
import dev.fyre.showcase.fixtures.ShowcaseFixtures
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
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
    // 1. All 12 clean showcase documents + lifecycle sub-routes parse,
    //    resolve VSS cleanly, and render via FyreView with ZERO warnings!
    // ------------------------------------------------------------------

    @Test
    fun allCleanShowcaseDocumentsParseAndRenderWithZeroDiagnostics() = runBlocking {
        // Verify strict XML parsing for all 12 showcase routes + lifecycle sub-routes.
        for (route in ShowcaseRoute.entries) {
            val vml = ShowcaseFixtures.sourceVML(route)
            val parsed = LocalVMLParser.parse(vml)
            assertTrue("Expected parsed nodes for ${route.path}", parsed.nodeCount > 1L)
        }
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
    // 3. End-to-end VSS (/vss) flow: initial resolvedStyleStatements,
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

            // Initial VSS resolved statements populated from /styles/jetpack.vss + /styles/tokens.vss + inline <style>.
            assertNotNull(card.resolvedStyleStatements)
            assertTrue(card.resolvedStyleStatements!!.any { it.contains("padding(16)") })
            assertTrue(heading.resolvedStyleStatements!!.any { it.contains("#4f46e5") })
            assertTrue(inlineBadge.resolvedStyleStatements!!.any { it.contains("background(#4f46e5") })
            assertTrue(progressive.resolvedStyleStatements!!.any { it.contains("shadow(") })

            val initialProblems = session.debugDiagnostics.filter {
                it.severity != FyreDiagnosticSeverity.INFO
            }
            assertTrue("Expected zero VSS diagnostics, got: $initialProblems", initialProblems.isEmpty())

            // Toggle .compact -> padding drops from 16 to 8 via --card-pad override.
            session.activate(findNodeByID(session.store.rootNode!!, "vss-toggle-compact")!!)
            composeRule.waitForIdle()
            assertEquals(initialRootID, session.store.rootNode!!.id)
            assertTrue(card.resolvedStyleStatements!!.any { it.contains("padding(8)") })

            // Toggle .highlighted -> adds 2.dp border with var(--brand-primary) and shadow.
            session.activate(findNodeByID(session.store.rootNode!!, "vss-toggle-highlight")!!)
            composeRule.waitForIdle()
            assertTrue(card.resolvedStyleStatements!!.any { it.contains("border(2.dp, #4f46e5") })

            // Cycle theme -> Ocean (#0ea5e9) inherits into child heading & inline badge!
            session.activate(findNodeByID(session.store.rootNode!!, "vss-cycle-theme")!!)
            composeRule.waitForIdle()
            assertTrue(card.resolvedStyleStatements!!.any { it.contains("#0ea5e9") })
            assertTrue(heading.resolvedStyleStatements!!.any { it.contains("#0ea5e9") })
            assertTrue(inlineBadge.resolvedStyleStatements!!.any { it.contains("#0ea5e9") })

            // Turn off compact and cycle data-pad (attr()) -> changes 16 -> 24.
            session.activate(findNodeByID(session.store.rootNode!!, "vss-toggle-compact")!!)
            session.activate(findNodeByID(session.store.rootNode!!, "vss-cycle-pad")!!)
            composeRule.waitForIdle()
            assertEquals("24", card.attributeValue("data-pad"))
            assertTrue(card.resolvedStyleStatements!!.any { it.contains("padding(24)") })

            // Toggle .vss-unstyled (@layer utilities { reset; padding(10.dp); }) -> strips all prior modifiers!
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
    // 4. End-to-end Lifecycle & PWA (/lifecycle) flow: Tier 1 <head>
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

            // Verify Tier 1 live remote <head> templates extracted for all 4 lifecycle kinds.
            for (kind in FyreLifecycleTemplateKind.entries) {
                val resolved = controller.engine.lifecycleTemplates.resolve(kind, ShowcaseRoute.LIFECYCLE_AND_PWA.url)
                assertNotNull("Expected Tier 1 template for $kind", resolved)
                assertEquals(FyreLifecycleTemplateTier.LIVE_REMOTE, resolved!!.tier)
            }

            // 1. Offline Cache Hit -> stays Connected!
            controller.simulateLifecycleOfflineCacheHit()
            composeRule.waitForIdle()
            assertEquals(FyreConnectionState.Connected, session.connectionState)
            composeRule.onNodeWithText("Served From Offline Cache").assertExists()

            // 2. Offline Cache Miss -> Disconnected overlay!
            controller.simulateLifecycleOfflineCacheMiss()
            composeRule.waitForIdle()
            assertTrue(
                "Expected Disconnected state on offline miss, got ${session.connectionState}",
                session.connectionState is FyreConnectionState.Disconnected,
            )
            composeRule.onNodeWithText("Offline Overlay (Tier 1)").assertExists()

            // 3. HTTP 503 -> Error replace takeover displaying context="statusCode" and context="errorMessage"!
            controller.simulateLifecycleHttp503()
            composeRule.waitForIdle()
            val errorState = session.connectionState as? FyreConnectionState.Error
            assertNotNull("Expected Error state on HTTP 503", errorState)
            assertEquals(503, errorState!!.failure.statusCode)
            composeRule.onNodeWithText("Server Error Takeover").assertExists()
            composeRule.onNodeWithText("503").assertExists()
            composeRule.onNodeWithText("Upstream Service Temporarily Unavailable (simulated HTTP 503).").assertExists()

            // 4. Reconnect -> restores Connected live document!
            controller.reconnectLifecycle()
            composeRule.waitForIdle()
            assertEquals(FyreConnectionState.Connected, session.connectionState)
        } finally {
            controller.shutdown()
        }
    }

    // ------------------------------------------------------------------
    // 5. End-to-end Resiliency & 200-op Benchmark (/resiliency) flow +
    //    Device Native simulated target negotiation.
    // ------------------------------------------------------------------

    @Test
    fun resiliencyLabIsolatesFaultsAndBenchmarkComputesPercentiles() = runBlocking {
        val controller = ShowcaseController(
            initialRoute = ShowcaseRoute.RESILIENCY_AND_BENCHMARK,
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

            // Initially clean (zero diagnostics).
            assertTrue(session.debugDiagnostics.isEmpty())

            // Inject all 4 fault categories safely without crashing Compose!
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

            // Clear sandbox cleanly.
            session.activate(findNodeByID(session.store.rootNode!!, "btn-res-clear")!!)
            composeRule.waitForIdle()
            assertEquals(0, controller.resiliencyInjectedCount)

            // Run 200-op RenderCommit burst benchmark!
            session.activate(findNodeByID(session.store.rootNode!!, "btn-bench-run")!!)
            composeRule.waitForIdle()

            assertEquals(1, controller.benchmarkBurstCount)
            val p50 = controller.benchmarkP50Ms
            val p95 = controller.benchmarkP95Ms
            assertNotNull("Expected finite benchmarkP50Ms", p50)
            assertNotNull("Expected finite benchmarkP95Ms", p95)
            assertTrue("Expected finite non-negative p50, got $p50", p50!!.isFinite() && p50 >= 0.0)
            assertTrue("Expected finite non-negative p95 >= p50, got p95=$p95 p50=$p50", p95!!.isFinite() && p95 >= p50)
            assertNotEquals("idle", findNodeByID(session.store.rootNode!!, "bench-row-0")!!.textContent)
        } finally {
            controller.shutdown()
        }
    }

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
