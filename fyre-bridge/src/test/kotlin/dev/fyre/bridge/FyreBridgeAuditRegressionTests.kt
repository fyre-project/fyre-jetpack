package dev.fyre.bridge

import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Audit regression tests covering:
 * - P0-1: `invokeCapability` / `invokeNativeFunction` never deadlock a single-threaded Main dispatcher.
 * - P0-2: Concurrent `close()` vs native JNI calls on `LocalVMLMockHost` & `ProgrammaticMockHost`
 *         are guarded by `ReentrantReadWriteLock` with zero UAF / segfaults.
 */
class FyreBridgeAuditRegressionTests {

    @Test
    fun localVMLMockHostConcurrentCloseAndCallsDoNotCrashOrUAF() {
        repeat(10) { iter ->
            val host = LocalVMLMockHost()
            val errorRef = AtomicReference<Throwable?>(null)
            val startLatch = CountDownLatch(1)
            val doneLatch = CountDownLatch(7)
            val pool = Executors.newFixedThreadPool(7)

            val geom = GeometrySnapshot()
            try {
                runBlocking {
                    host.start()
                    host.registerRoute("/race-$iter", "<!doctype jetpack+vml><vml><body><Text id=\"t\">Hello</Text></body></vml>")
                    val tabID = host.createTab("/race-$iter", geom)

                    repeat(6) { workerIdx ->
                        pool.execute {
                            try {
                                startLatch.await(2, TimeUnit.SECONDS)
                                repeat(40) { step ->
                                    when ((workerIdx + step) % 6) {
                                        0 -> host.registerRoute("/r-$workerIdx-$step", "<vml><body><Text>ok</Text></body></vml>")
                                        1 -> host.nodeSnapshot(tabID)
                                        2 -> host.emitOps(tabID, listOf(RenderOp.SetText(1L, "v$step")))
                                        3 -> runBlocking { host.queryDialectManifest() }
                                        4 -> runBlocking { host.invokeCapability("cap", "ping", null) }
                                        5 -> runBlocking { host.invokeNativeFunction(tabID, 1L, "fn", null) }
                                    }
                                }
                            } catch (t: Throwable) {
                                errorRef.compareAndSet(null, t)
                            } finally {
                                doneLatch.countDown()
                            }
                        }
                    }

                    pool.execute {
                        try {
                            startLatch.await(2, TimeUnit.SECONDS)
                            Thread.sleep(2L)
                            host.close()
                        } catch (t: Throwable) {
                            errorRef.compareAndSet(null, t)
                        } finally {
                            doneLatch.countDown()
                        }
                    }

                    startLatch.countDown()
                    assertTrue("Concurrent close stress timed out on iteration $iter", doneLatch.await(15, TimeUnit.SECONDS))
                }
            } finally {
                pool.shutdownNow()
                host.close()
                geom.close()
            }

            errorRef.get()?.let { throw AssertionError("Unexpected failure during concurrent close stress", it) }
        }
    }

    @Test
    fun programmaticMockHostConcurrentCloseAndCallsDoNotCrashOrUAF() {
        repeat(10) { iter ->
            val host = ProgrammaticMockHost()
            val errorRef = AtomicReference<Throwable?>(null)
            val startLatch = CountDownLatch(1)
            val doneLatch = CountDownLatch(6)
            val pool = Executors.newFixedThreadPool(6)

            val geom = GeometrySnapshot()
            try {
                runBlocking {
                    host.start()
                    val tabID = host.createTab("https://race.fyre.local/$iter", geom)

                    repeat(5) { workerIdx ->
                        pool.execute {
                            try {
                                startLatch.await(2, TimeUnit.SECONDS)
                                repeat(40) { step ->
                                    when ((workerIdx + step) % 5) {
                                        0 -> host.emitCommit(
                                            RenderCommit(
                                                tabID = tabID,
                                                sequence = (step + 1).toLong(),
                                                ops = listOf(RenderOp.SetText(1L, "s$step")),
                                            ),
                                        )
                                        1 -> runBlocking { host.queryDialectManifest() }
                                        2 -> runBlocking { host.invokeCapability("cap", "ping", null) }
                                        3 -> runBlocking { host.invokeNativeFunction(tabID, 1L, "fn", null) }
                                        4 -> runBlocking { host.setViewport(tabID, FyreViewportMetrics(360.0, 640.0, 2.0)) }
                                    }
                                }
                            } catch (t: Throwable) {
                                errorRef.compareAndSet(null, t)
                            } finally {
                                doneLatch.countDown()
                            }
                        }
                    }

                    pool.execute {
                        try {
                            startLatch.await(2, TimeUnit.SECONDS)
                            Thread.sleep(2L)
                            host.close()
                        } catch (t: Throwable) {
                            errorRef.compareAndSet(null, t)
                        } finally {
                            doneLatch.countDown()
                        }
                    }

                    startLatch.countDown()
                    assertTrue("ProgrammaticMockHost close stress timed out on iter $iter", doneLatch.await(15, TimeUnit.SECONDS))
                }
            } finally {
                pool.shutdownNow()
                host.close()
                geom.close()
            }

            errorRef.get()?.let { throw AssertionError("Unexpected failure during ProgrammaticMockHost close stress", it) }
        }
    }

    @Test
    fun invokeCapabilityAndNativeFunctionDoNotBlockSingleThreadMainDispatcher() {
        val mainExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "fake-android-main") }
        val mainDispatcher = mainExecutor.asCoroutineDispatcher()
        val host = LocalVMLMockHost()
        val geom = GeometrySnapshot()

        try {
            runBlocking(mainDispatcher) {
                host.start()
                host.registerCapability(
                    object : FyreCapabilityProvider {
                        override val capabilityID: String = FyreCapabilityID.FILE_PICKER
                    },
                )
                host.registerRoute("/fn", "<!doctype jetpack+vml><vml><body><Text id=\"n\">Hi</Text></body></vml>")
                val tabID = host.createTab("/fn", geom)
                val mainThreadName = Thread.currentThread().name
                val capStarted = CountDownLatch(1)
                val capRelease = CountDownLatch(1)
                val capRanOffMain = AtomicBoolean(false)

                host.setCapabilityHook { _, _, _ ->
                    capRanOffMain.set(Thread.currentThread().name != mainThreadName)
                    capStarted.countDown()
                    capRelease.await(5, TimeUnit.SECONDS)
                    """{"ok":true}""".toByteArray(Charsets.UTF_8)
                }

                val fnStarted = CountDownLatch(1)
                val fnRelease = CountDownLatch(1)
                val fnRanOffMain = AtomicBoolean(false)

                host.setNativeFunctionHook { _, _, _, _ ->
                    fnRanOffMain.set(Thread.currentThread().name != mainThreadName)
                    fnStarted.countDown()
                    fnRelease.await(5, TimeUnit.SECONDS)
                    """{"value":42}""".toByteArray(Charsets.UTF_8)
                }

                // Start invokeCapability ON the single-threaded Main dispatcher.
                // If invokeCapability ran synchronously on Main, the sibling coroutine on Main
                // below could NEVER run to release the latch -> permanent deadlock!
                val capResult = withTimeout(5_000L) {
                    val call = async(mainDispatcher) {
                        host.invokeCapability(FyreCapabilityID.FILE_PICKER, "pickFiles", null)
                    }
                    val releaser = async(mainDispatcher) {
                        while (capStarted.count > 0L) kotlinx.coroutines.delay(5L)
                        capRelease.countDown()
                    }
                    releaser.await()
                    call.await()
                }
                assertTrue("Capability hook must execute off the Main thread", capRanOffMain.get())
                assertNotNull(capResult)
                assertEquals("""{"ok":true}""", String(capResult!!, Charsets.UTF_8))

                val fnResult = withTimeout(5_000L) {
                    val call = async(mainDispatcher) {
                        host.invokeNativeFunction(tabID, 1L, "measure", null)
                    }
                    val releaser = async(mainDispatcher) {
                        while (fnStarted.count > 0L) kotlinx.coroutines.delay(5L)
                        fnRelease.countDown()
                    }
                    releaser.await()
                    call.await()
                }
                assertTrue("Native function hook must execute off the Main thread", fnRanOffMain.get())
                assertNotNull(fnResult)
                assertEquals("""{"value":42}""", String(fnResult!!, Charsets.UTF_8))
            }
        } finally {
            host.close()
            geom.close()
            mainDispatcher.close()
            mainExecutor.shutdownNow()
        }
    }
}
