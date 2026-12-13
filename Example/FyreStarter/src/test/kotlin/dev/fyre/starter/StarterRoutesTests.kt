package dev.fyre.starter

import dev.fyre.bridge.FyreClientProfile
import dev.fyre.bridge.FyreLifecycleTemplateKind
import dev.fyre.bridge.FyreTargetPlatform
import dev.fyre.jetpack.core.FyreDiagnostics
import dev.fyre.jetpack.core.FyreEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StarterRoutesTests {

    @Test
    fun starterHomeNegotiatesProfileAndUpdatesCounterAtomically() = runBlocking {
        val host = StarterRoutes.createConfiguredHost()
        val engine = FyreEngine(host = host, mainDispatcher = Dispatchers.Unconfined)
        engine.syncClientProfile(
            FyreClientProfile(target = FyreTargetPlatform.TABLET),
        )
        engine.start()

        val (session, diagnostics) = FyreDiagnostics.withDiagnosticsCapture {
            runBlocking {
                engine.openTab(initialURL = StarterRoutes.HOME_URL)
            }
        }
        assertTrue("Expected zero diagnostics on starter home, got $diagnostics", diagnostics.isEmpty())

        // Verify all 4 lifecycle templates extracted from <head>
        for (kind in FyreLifecycleTemplateKind.entries) {
            assertNotNull(
                "Expected $kind template to be registered",
                engine.lifecycleTemplates.resolve(kind, StarterRoutes.HOME_URL),
            )
        }

        // Verify atomic counter increment via RenderOp.SetText
        val incNode = session.store.nodeByExplicitID("btn-inc")
        assertNotNull(incNode)
        session.activate(incNode!!)
        assertEquals("1", session.store.nodeByExplicitID("counter-value")?.textContent)

        // Navigate to /profile and verify Accept: text/jetpack+vml + target negotiation
        session.navigate(StarterRoutes.PROFILE_URL)
        val targetText = session.store.nodeByExplicitID("profile-target")?.textContent.orEmpty()
        val acceptText = session.store.nodeByExplicitID("profile-accept")?.textContent.orEmpty()
        assertTrue("Expected tablet target, got: $targetText", targetText.contains("tablet"))
        assertTrue("Expected text/jetpack+vml Accept header, got: $acceptText", acceptText.contains("text/jetpack+vml"))

        engine.shutdown()
    }
}
