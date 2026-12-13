package dev.fyre.location

import dev.fyre.bridge.FyreCapabilityID
import dev.fyre.bridge.FyreGeolocationCoordinates
import dev.fyre.bridge.ProgrammaticMockHost
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FyreLocationProviderTests {

    @Test
    fun injectableLocationProviderReturnsCoordinatesAndRegistersWithHost() = runBlocking {
        val expected = FyreGeolocationCoordinates(
            latitude = 42.3601,
            longitude = -71.0589,
            accuracy = 5.0,
            altitude = 12.0,
            heading = 90.0,
            speed = 1.5,
        )
        val provider = FyreLocationProvider { expected }
        assertEquals(FyreCapabilityID.GEOLOCATION, provider.capabilityID)
        assertEquals(expected, provider.requestCurrentPosition())

        val host = ProgrammaticMockHost()
        host.start()
        host.registerCapability(provider)
        assertTrue(host.registeredCapabilities.containsKey(FyreCapabilityID.GEOLOCATION))
        host.shutdown()
    }

    @Test
    fun locationProviderTimesOutCleanlyWithoutThrowing() = runBlocking {
        val provider = FyreLocationProvider(timeoutMs = 100L) {
            delay(5_000L)
            FyreGeolocationCoordinates(0.0, 0.0)
        }
        assertNull(provider.requestCurrentPosition())
    }
}
