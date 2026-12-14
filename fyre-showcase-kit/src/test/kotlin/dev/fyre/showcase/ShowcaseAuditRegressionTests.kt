package dev.fyre.showcase

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import dev.fyre.bridge.FyreConnectionState
import dev.fyre.jetpack.core.FyreDiagnostics
import dev.fyre.jetpack.core.FyreView
import dev.fyre.showcase.fixtures.RuntimeFixtures
import dev.fyre.showcase.fixtures.ShowcaseFixtures
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.Executors

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ShowcaseAuditRegressionTests {

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun setUp() {
        FyreDiagnostics.clear()
    }

    @After
    fun tearDown() {
        FyreDiagnostics.clear()
    }

    @Test
    fun reloadCurrentRouteResetsInteractiveControllerState() = runBlocking {
        val controller = ShowcaseController(
            initialRoute = ShowcaseRoute.COUNTER,
            mainDispatcher = Dispatchers.Unconfined,
        )
        try {
            val counterSession = controller.start()
            composeRule.setContent {
                MaterialTheme {
                    FyreView(session = counterSession, modifier = Modifier.fillMaxSize())
                }
            }
            composeRule.waitForIdle()

            // Increment twice -> 2
            val incBtn = counterSession.store.nodeByExplicitID("btn-counter-increment")!!
            counterSession.activate(incBtn)
            counterSession.activate(incBtn)
            composeRule.waitForIdle()
            assertEquals("2", counterSession.store.nodeByExplicitID("counter-value")?.textContent)

            // Reload route -> resets controller state back to 0 so next tap produces 1 (not 3!)
            controller.reloadCurrentRoute()
            composeRule.waitForIdle()
            assertEquals("0", counterSession.store.nodeByExplicitID("counter-value")?.textContent)

            val freshIncBtn = counterSession.store.nodeByExplicitID("btn-counter-increment")!!
            counterSession.activate(freshIncBtn)
            composeRule.waitForIdle()
            assertEquals(
                "Reload must reset counter backing state so +1 yields 1 instead of stale 3",
                "1",
                counterSession.store.nodeByExplicitID("counter-value")?.textContent,
            )
        } finally {
            controller.shutdown()
        }
    }

    @Test
    fun lifecycleBackToHomeWorksWhileOfflineAndDismissErrorRestoresCommittedURL() = runBlocking {
        val controller = ShowcaseController(
            initialRoute = ShowcaseRoute.LIFECYCLE_AND_PWA,
            mainDispatcher = Dispatchers.Unconfined,
        )
        try {
            val session = controller.start()
            assertEquals(ShowcaseRoute.LIFECYCLE_AND_PWA.url, session.currentURL)

            // 1. Go offline and navigate to /lifecycle/cached
            controller.simulateLifecycleOfflineCacheHit()
            assertEquals(FyreConnectionState.Connected, session.connectionState)
            assertEquals(ShowcaseFixtures.previewURL(RuntimeFixtures.LIFECYCLE_CACHED_PATH), session.currentURL)

            // 2. Tap "Back to Lifecycle Home" while STILL offline -> must succeed via offline cache!
            val backHomeBtn = session.store.nodeByExplicitID("btn-lifecycle-back-home")!!
            session.activate(backHomeBtn)
            assertEquals(
                "Back to Lifecycle Home must work while offline",
                FyreConnectionState.Connected,
                session.connectionState,
            )
            assertEquals(ShowcaseRoute.LIFECYCLE_AND_PWA.url, session.currentURL)

            // 3. Trigger uncached offline miss -> fails with Disconnected and updates currentURL
            controller.simulateLifecycleOfflineCacheMiss()
            assertTrue(session.connectionState is FyreConnectionState.Disconnected)
            assertEquals(ShowcaseFixtures.previewURL(RuntimeFixtures.LIFECYCLE_UNCACHED_PATH), session.currentURL)

            // 4. Dismiss error overlay -> restores currentURL back to last committed /lifecycle URL!
            session.clearNavigationError()
            assertEquals(FyreConnectionState.Connected, session.connectionState)
            assertEquals(
                "Dismissing uncommitted navigation error must restore last committed URL",
                ShowcaseRoute.LIFECYCLE_AND_PWA.url,
                session.currentURL,
            )
        } finally {
            controller.shutdown()
        }
    }

    @Test
    fun benchmarkRunsAsynchronouslyOffSingleThreadMainDispatcher() {
        val mainExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "showcase-fake-main") }
        val mainDispatcher = mainExecutor.asCoroutineDispatcher()
        val controller = ShowcaseController(
            initialRoute = ShowcaseRoute.BENCHMARK,
            mainDispatcher = mainDispatcher,
        )
        try {
            runBlocking(mainDispatcher) {
                val session = controller.start()
                withTimeout(5_000L) {
                    while (session.store.nodeByExplicitID("bench-row-0") == null) delay(10L)
                }

                // Trigger benchmark on real single-threaded Main dispatcher -> must offload to Dispatchers.Default
                controller.runBenchmarkBurst(session.tabID, burstRepeats = 1)
                withTimeout(10_000L) {
                    controller.awaitPendingBenchmark()
                    while (controller.benchmarkBurstCount < 1) delay(10L)
                }

                assertEquals(1, controller.benchmarkBurstCount)
                assertEquals(RuntimeFixtures.BENCHMARK_OPS_PER_BURST, controller.benchmarkTotalOps)
                assertNotNull(controller.benchmarkP50Ms)
                assertNotNull(controller.benchmarkP95Ms)

                controller.shutdown()
            }
        } finally {
            mainDispatcher.close()
            mainExecutor.shutdownNow()
        }
    }

    @Test
    fun benchmarkRouteRendersCleanlyInDarkTheme() = runBlocking {
        val controller = ShowcaseController(
            initialRoute = ShowcaseRoute.BENCHMARK,
            mainDispatcher = Dispatchers.Unconfined,
        )
        try {
            val session = controller.start()
            composeRule.setContent {
                MaterialTheme(colorScheme = androidx.compose.material3.darkColorScheme()) {
                    FyreView(session = session, modifier = Modifier.fillMaxSize())
                }
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Live Burst Benchmark").assertExists()
            composeRule.onNodeWithText("Run 200-Op Burst").assertExists()
            assertTrue("Expected zero diagnostics on Dark Theme /benchmark", FyreDiagnostics.recentDiagnostics().isEmpty())
        } finally {
            controller.shutdown()
        }
    }
}
