package dev.fyre.motion

import dev.fyre.bridge.FyreCapabilityID
import dev.fyre.bridge.FyreDeviceMotionSnapshot
import dev.fyre.bridge.ProgrammaticMockHost
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FyreMotionProviderTests {

    @Test
    fun injectableMotionProviderSamplesAndRegistersWithHost() = runBlocking {
        val sample = FyreDeviceMotionSnapshot(
            accelerationX = 0.12,
            accelerationY = -0.34,
            accelerationZ = 9.81,
            rotationRateAlpha = 0.01,
            rotationRateBeta = 0.02,
            rotationRateGamma = 0.03,
            attitudeRoll = 0.1,
            attitudePitch = 0.2,
            attitudeYaw = 0.3,
            timestamp = 1234.5,
        )
        val provider = FyreMotionProvider { sample }
        assertEquals(FyreCapabilityID.MOTION, provider.capabilityID)
        assertTrue(provider.isAvailable)
        assertEquals(sample, provider.requestCurrentMotion())

        val host = ProgrammaticMockHost()
        host.start()
        host.registerCapability(provider)
        assertTrue(host.registeredCapabilities.containsKey(FyreCapabilityID.MOTION))
        host.shutdown()
    }

    @Test
    fun motionProviderTimesOutCleanly() = runBlocking {
        val provider = FyreMotionProvider(sampleTimeoutMs = 100L) {
            delay(5_000L)
            FyreDeviceMotionSnapshot()
        }
        assertNull(provider.requestCurrentMotion())
    }
}
