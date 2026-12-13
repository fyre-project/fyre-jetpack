package dev.fyre.notifications

import dev.fyre.bridge.FyreCapabilityID
import dev.fyre.bridge.ProgrammaticMockHost
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FyreNotificationProviderTests {

    @Test
    fun injectableNotificationProviderHandlesPermissionsPostingAndBlankFiltering() = runBlocking {
        val posted = mutableListOf<Pair<String, String>>()
        val provider = FyreNotificationProvider(
            onRequestPermission = { true },
            onPost = { title, body -> posted.add(title to body) },
        )

        assertEquals(FyreCapabilityID.NOTIFICATIONS, provider.capabilityID)
        assertTrue(provider.requestPermission())

        // Blank notifications are silently ignored
        provider.post("   ", "\t")
        assertTrue(posted.isEmpty())

        provider.post("  Build Ready  ", "  APK assembled cleanly  ")
        assertEquals(listOf("Build Ready" to "APK assembled cleanly"), posted)

        val host = ProgrammaticMockHost()
        host.start()
        host.registerCapability(provider)
        assertTrue(host.registeredCapabilities.containsKey(FyreCapabilityID.NOTIFICATIONS))
        host.shutdown()
    }

    @Test
    fun notificationProviderRecoversFromThrowingClient() = runBlocking {
        val failingProvider = FyreNotificationProvider(
            onRequestPermission = { error("Permission UI unavailable") },
            onPost = { _, _ -> error("OS rejected notification") },
        )
        assertFalse(failingProvider.requestPermission())
        failingProvider.post("Alert", "Should not throw")
    }
}
