package dev.fyre.jetpack

import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.view.KeyEvent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.LayoutDirection
import dev.fyre.bridge.FyreFontFetchResponse
import dev.fyre.bridge.FyreFontResourceFetcher
import dev.fyre.bridge.FyreInputEvent
import dev.fyre.bridge.FyreNavigationEvent
import dev.fyre.bridge.FyreNavigationKind
import dev.fyre.bridge.FyrePrimaryInput
import dev.fyre.bridge.FyreSpatialMode
import dev.fyre.bridge.FyreTargetPlatform
import dev.fyre.bridge.LocalVMLParser
import dev.fyre.bridge.ProgrammaticMockHost
import dev.fyre.bridge.RenderOp
import dev.fyre.jetpack.core.DefaultFyreFontFetcher
import dev.fyre.jetpack.core.FyreDiagnostics
import dev.fyre.jetpack.core.FyreEngine
import dev.fyre.jetpack.core.FyreFontRegistry
import dev.fyre.jetpack.core.FyreNode
import dev.fyre.jetpack.core.LocalFyreEngine
import dev.fyre.jetpack.core.LocalFyreModifierParser
import dev.fyre.jetpack.core.LocalFyreSession
import dev.fyre.jetpack.core.NodeView
import dev.fyre.jetpack.core.buildLiveClientProfile
import dev.fyre.jetpack.core.detectAndroidTargetPlatform
import dev.fyre.jetpack.views.AnimationViews
import dev.fyre.jetpack.views.TextAndMediaViews
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBuild
import org.robolectric.shadows.ShadowDialog
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FyreJetpackParityTests {

    @get:Rule
    val composeRule = createComposeRule()

    // ============================================================
    // 1. Rich <Text> — Markdown, Inline Spans/Icons, Formatters, Tabular Figures
    // ============================================================

    @Test
    fun textMarkdownRendersFormattedAnnotatedStringWithZeroDiagnostics() {
        val codeBg = Color(0xFFE2E8F0)
        val linkColor = Color(0xFF2563EB)
        val annotated = TextAndMediaViews.parseInlineMarkdown(
            input = "Hello **Fyre** *Jetpack* `vml` ~~old~~ [Docs](https://fyre.dev) and 2 * 3",
            codeBackground = codeBg,
            linkColor = linkColor,
        )

        assertEquals("Hello Fyre Jetpack vml old Docs and 2 * 3", annotated.text)
        assertTrue(annotated.spanStyles.any { it.item.fontWeight == FontWeight.Bold })
        assertTrue(annotated.spanStyles.any { it.item.fontStyle == FontStyle.Italic })
        assertTrue(
            annotated.spanStyles.any {
                it.item.fontFamily == FontFamily.Monospace && it.item.background == codeBg
            },
        )
        assertTrue(annotated.spanStyles.any { it.item.textDecoration == TextDecoration.LineThrough })
        val links = annotated.getLinkAnnotations(0, annotated.length)
        assertEquals(1, links.size)
        val urlLink = links.first().item as LinkAnnotation.Url
        assertEquals("https://fyre.dev", urlLink.url)
        assertEquals(linkColor, urlLink.styles?.style?.color)
        assertEquals(TextDecoration.Underline, urlLink.styles?.style?.textDecoration)

        val vml = """
            <!doctype jetpack+vml>
            <vml>
              <body>
                <Text testTag="md-text" markdown="Hello **Fyre** *Jetpack* `vml` ~~old~~ [Docs](https://fyre.dev)"/>
              </body>
            </vml>
        """.trimIndent()
        val root = FyreNode.fromSubtree(LocalVMLParser.parse(vml).root)
        val engine = FyreEngine(host = ProgrammaticMockHost(), mainDispatcher = Dispatchers.Unconfined)

        val (_, diagnostics) = FyreDiagnostics.withDiagnosticsCapture {
            composeRule.setContent {
                MaterialTheme {
                    CompositionLocalProvider(
                        LocalFyreEngine provides engine,
                        LocalFyreModifierParser provides engine.modifierParser,
                    ) {
                        NodeView(node = root)
                    }
                }
            }
            composeRule.waitForIdle()
        }

        assertTrue("Expected zero diagnostics, got: $diagnostics", diagnostics.isEmpty())
        composeRule.onNodeWithTag("md-text").assertTextEquals("Hello Fyre Jetpack vml old Docs")
    }

    @Test
    fun textNestedInlineTextAndIconSpansRenderWithFontRegistryAndZeroDiagnostics() {
        val engine = FyreEngine(host = ProgrammaticMockHost(), mainDispatcher = Dispatchers.Unconfined)
        engine.fontRegistry.registerBundled("BrandInline", FontFamily.Serif)

        val vml = """
            <!doctype jetpack+vml>
            <vml>
              <body>
                <Text testTag="rich-inline">
                  Status: <Icon name="Star" tint="#F59E0B" contentDescription="FeaturedIcon"/> <Text fontWeight="bold" color="#2563EB" fontFamily="BrandInline">Live</Text> and <Text fontStyle="italic" textDecoration="underline" style="fontSize(18.sp)">Ready</Text>
                </Text>
              </body>
            </vml>
        """.trimIndent()
        val root = FyreNode.fromSubtree(LocalVMLParser.parse(vml).root)

        val (_, diagnostics) = FyreDiagnostics.withDiagnosticsCapture {
            composeRule.setContent {
                MaterialTheme {
                    CompositionLocalProvider(
                        LocalFyreEngine provides engine,
                        LocalFyreModifierParser provides engine.modifierParser,
                    ) {
                        NodeView(node = root)
                    }
                }
            }
            composeRule.waitForIdle()
        }

        assertTrue("Expected zero diagnostics, got: $diagnostics", diagnostics.isEmpty())
        composeRule.onNodeWithTag("rich-inline").assertExists()
        composeRule.onNodeWithContentDescription("FeaturedIcon").assertExists()
        composeRule.onNodeWithText("Live", substring = true).assertExists()
        composeRule.onNodeWithText("Ready", substring = true).assertExists()
    }

    @Test
    fun textFormattersAndTabularFiguresRenderWithZeroDiagnostics() {
        assertEquals(
            "$1,234.50",
            TextAndMediaViews.formatNumericValue("currency", 1234.5, "USD", Locale.US),
        )
        assertTrue(
            TextAndMediaViews.formatNumericValue("currency", 42.0, "INVALID_CODE", Locale.US)
                .contains("42"),
        )
        assertEquals(
            "85.4%",
            TextAndMediaViews.formatNumericValue("percent", 0.854, null, Locale.US),
        )
        assertEquals(
            "1,234,567",
            TextAndMediaViews.formatNumericValue("number", 1234567.0, null, Locale.US),
        )

        val fixedNow = Instant.parse("2026-12-13T12:00:00Z")
        assertEquals(
            "in 2 hr",
            TextAndMediaViews.formatRelativeTime(Instant.parse("2026-12-13T14:00:00Z"), fixedNow),
        )
        assertEquals(
            "5 min ago",
            TextAndMediaViews.formatRelativeTime(Instant.parse("2026-12-13T11:55:00Z"), fixedNow),
        )
        assertEquals(
            "just now",
            TextAndMediaViews.formatRelativeTime(Instant.parse("2026-12-13T12:00:15Z"), fixedNow),
        )
        val formattedDate = TextAndMediaViews.formatIsoDateValue(
            isoDate = "2026-12-13T15:30:00Z",
            dateStyle = "date",
            now = fixedNow,
            locale = Locale.US,
            zoneId = ZoneOffset.UTC,
        )
        assertTrue("Expected Dec 13, 2026 style date, got '$formattedDate'", formattedDate.contains("2026"))
        val formattedTime = TextAndMediaViews.formatIsoDateValue(
            isoDate = "2026-12-13T15:30:00Z",
            dateStyle = "time",
            now = fixedNow,
            locale = Locale.US,
            zoneId = ZoneOffset.UTC,
        )
        assertTrue("Expected formatted time, got '$formattedTime'", formattedTime.contains("30"))
        assertEquals(
            "not-a-date",
            TextAndMediaViews.formatIsoDateValue("not-a-date", "date", fixedNow, Locale.US, ZoneOffset.UTC),
        )

        val vml = """
            <!doctype jetpack+vml>
            <vml>
              <body>
                <Column>
                  <Text testTag="fmt-currency" format="currency" value="1999.99" currencyCode="USD" tabularFigures="true"/>
                  <Text testTag="fmt-percent" format="percent" value="0.425" tabularFigures="true"/>
                  <Text testTag="fmt-number" format="number" value="42000" tabularFigures="true"/>
                  <Text testTag="fmt-date" date="2026-12-13T15:30:00Z" dateStyle="date"/>
                  <Text testTag="fmt-time" date="2026-12-13T15:30:00Z" dateStyle="time"/>
                  <Text testTag="fmt-relative" date="2026-12-13T15:30:00Z" dateStyle="relative"/>
                </Column>
              </body>
            </vml>
        """.trimIndent()
        val root = FyreNode.fromSubtree(LocalVMLParser.parse(vml).root)
        val engine = FyreEngine(host = ProgrammaticMockHost(), mainDispatcher = Dispatchers.Unconfined)

        val (_, diagnostics) = FyreDiagnostics.withDiagnosticsCapture {
            composeRule.setContent {
                MaterialTheme {
                    CompositionLocalProvider(
                        LocalFyreEngine provides engine,
                        LocalFyreModifierParser provides engine.modifierParser,
                    ) {
                        NodeView(node = root)
                    }
                }
            }
            composeRule.waitForIdle()
        }

        assertTrue("Expected zero diagnostics, got: $diagnostics", diagnostics.isEmpty())
        composeRule.onNodeWithTag("fmt-currency").assertExists()
        composeRule.onNodeWithTag("fmt-percent").assertExists()
        composeRule.onNodeWithTag("fmt-number").assertExists()
        composeRule.onNodeWithTag("fmt-date").assertExists()
        composeRule.onNodeWithTag("fmt-time").assertExists()
        composeRule.onNodeWithTag("fmt-relative").assertExists()
    }

    // ============================================================
    // 2. Inline <FontFace> + FyreFontRegistry.isLoaded() & clearRemoteFonts()
    // ============================================================

    @Test
    fun inlineFontFaceLoadsRemoteFontAndClearRemoteFontsPreservesBundled() {
        val tempDir = Files.createTempDirectory("fyre-parity-font-test").toFile()
        try {
            val validTtfBytes = buildMinimalValidTrueTypeFont()
            val fetchCount = AtomicInteger(0)
            val mockFetcher = object : FyreFontResourceFetcher {
                override suspend fun fetchFontData(url: String, maxBytes: Int): FyreFontFetchResponse {
                    fetchCount.incrementAndGet()
                    return FyreFontFetchResponse(
                        data = validTtfBytes,
                        mimeType = "font/ttf",
                        statusCode = 200,
                    )
                }
            }

            val fontRegistry = FyreFontRegistry(
                cacheDirectory = tempDir,
                fetcher = mockFetcher,
                ioDispatcher = Dispatchers.Unconfined,
            )
            fontRegistry.registerBundled("BundledBrand", FontFamily.SansSerif)

            val engine = FyreEngine(
                host = ProgrammaticMockHost(),
                fontRegistry = fontRegistry,
                mainDispatcher = Dispatchers.Unconfined,
            )

            assertTrue(fontRegistry.isLoaded("BundledBrand"))
            assertFalse(fontRegistry.isLoaded("RemoteDisplay"))

            val vml = """
                <!doctype jetpack+vml>
                <vml>
                  <body>
                    <Column>
                      <FontFace family="RemoteDisplay" src="https://cdn.example.com/fonts/RemoteDisplay.ttf" weight="700" style="italic" display="swap"/>
                      <Text testTag="web-font-text" fontFamily="RemoteDisplay" fontWeight="bold" fontStyle="italic">Web Font Sample</Text>
                    </Column>
                  </body>
                </vml>
            """.trimIndent()
            val root = FyreNode.fromSubtree(LocalVMLParser.parse(vml).root)

            val (_, diagnostics) = FyreDiagnostics.withDiagnosticsCapture {
                composeRule.setContent {
                    MaterialTheme {
                        CompositionLocalProvider(
                            LocalFyreEngine provides engine,
                            LocalFyreModifierParser provides engine.modifierParser,
                        ) {
                            NodeView(node = root)
                        }
                    }
                }
                composeRule.waitForIdle()
            }

            assertTrue("Expected zero diagnostics for inline <FontFace>, got: $diagnostics", diagnostics.isEmpty())
            assertEquals(1, fetchCount.get())
            assertTrue("Expected RemoteDisplay to be loaded", fontRegistry.isLoaded("RemoteDisplay"))
            assertTrue("Expected normalized lookup to match", fontRegistry.isLoaded("  'remotedisplay' "))
            assertNotNull(fontRegistry.resolve("RemoteDisplay"))
            composeRule.onNodeWithTag("web-font-text").assertTextEquals("Web Font Sample")

            val cachedBeforeClear = tempDir.listFiles()?.filter { it.isFile && it.name.endsWith(".ttf") }.orEmpty()
            assertEquals(1, cachedBeforeClear.size)

            val revBeforeClear = fontRegistry.fontRevision
            fontRegistry.clearRemoteFonts()
            composeRule.waitForIdle()

            assertTrue("Expected fontRevision to increment on clearRemoteFonts()", fontRegistry.fontRevision > revBeforeClear)
            assertFalse("Expected RemoteDisplay to be cleared", fontRegistry.isLoaded("RemoteDisplay"))
            assertTrue("Expected BundledBrand to survive clearRemoteFonts()", fontRegistry.isLoaded("BundledBrand"))
            val cachedAfterClear = tempDir.listFiles()?.filter { it.isFile }.orEmpty()
            assertTrue("Expected disk cache files to be deleted", cachedAfterClear.isEmpty())

            fontRegistry.clearAll()
            assertFalse(fontRegistry.isLoaded("BundledBrand"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun defaultFontFetcherFollowsHttpRedirectsAndSetsUserAgent() = runBlocking {
        val payload = buildMinimalValidTrueTypeFont()
        val seenUserAgents = CopyOnWriteArrayList<String>()
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val serverThread = thread(start = true, isDaemon = true) {
            try {
                repeat(3) {
                    val socket = server.accept()
                    socket.use { s ->
                        val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                        val requestLine = reader.readLine().orEmpty()
                        var line = reader.readLine()
                        while (!line.isNullOrEmpty()) {
                            if (line.startsWith("User-Agent:", ignoreCase = true)) {
                                seenUserAgents.add(line.substringAfter(':').trim())
                            }
                            line = reader.readLine()
                        }
                        val out = s.getOutputStream()
                        when {
                            requestLine.startsWith("GET /step1 ") -> {
                                out.write(
                                    "HTTP/1.1 302 Found\r\nLocation: /step2\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                                        .toByteArray(),
                                )
                            }

                            requestLine.startsWith("GET /step2 ") -> {
                                out.write(
                                    "HTTP/1.1 308 Permanent Redirect\r\nLocation: http://127.0.0.1:$port/font.ttf\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                                        .toByteArray(),
                                )
                            }

                            else -> {
                                val header = "HTTP/1.1 200 OK\r\nContent-Type: font/ttf\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n"
                                out.write(header.toByteArray())
                                out.write(payload)
                            }
                        }
                        out.flush()
                    }
                }
            } catch (_: Throwable) {
            }
        }

        try {
            val fetcher = DefaultFyreFontFetcher()
            val response = fetcher.fetchFontData("http://127.0.0.1:$port/step1", FyreFontRegistry.MAX_FONT_BYTES)
            assertEquals(200, response.statusCode)
            assertArrayEquals(payload, response.data)
            assertEquals(3, seenUserAgents.size)
            assertTrue(seenUserAgents.all { it == "FyreJetpack/1.0" })
        } finally {
            server.close()
            serverThread.join(2_000L)
        }
    }

    // ============================================================
    // 3. Advanced Compose Animations (<AnimatedBox>, <KeyframeAnimator>, <PhaseAnimator>, <AnimatedCounter>)
    // ============================================================

    @Test
    fun animatedBoxSupportsPhysicsSpecsStaggerDelayAnd3DRotationWithZeroDiagnostics() = runBlocking {
        // Verify animationSpec parser directly for every contract form
        assertEquals(
            AnimationViews.FyreAnimationSpecConfig.Kind.LINEAR,
            AnimationViews.parseAnimationSpecConfig("linear", 300, 0).kind,
        )
        val defaultBezier = AnimationViews.parseAnimationSpecConfig("bezier", 300, 50)
        assertEquals(AnimationViews.FyreAnimationSpecConfig.Kind.BEZIER, defaultBezier.kind)
        assertEquals(0.22f, defaultBezier.bezierX1, 0.001f)
        assertEquals(1.0f, defaultBezier.bezierY1, 0.001f)

        val customBezier = AnimationViews.parseAnimationSpecConfig("bezier(0.4, 0.0, 0.2, 1.0)", 400, 20)
        assertEquals(AnimationViews.FyreAnimationSpecConfig.Kind.BEZIER, customBezier.kind)
        assertEquals(0.4f, customBezier.bezierX1, 0.001f)
        assertEquals(0.2f, customBezier.bezierX2, 0.001f)

        assertTrue(AnimationViews.parseAnimationSpecConfig("smooth", 300, 40).isSpring)
        assertTrue(AnimationViews.parseAnimationSpecConfig("bouncy", 300, 80).isSpring)
        val underdamped = AnimationViews.parseAnimationSpecConfig("underdamped", 300, 120)
        assertTrue(underdamped.isSpring)
        assertEquals(0.28f, underdamped.dampingRatio, 0.001f)
        assertEquals(125f, underdamped.stiffness, 0.001f)

        val customSpring = AnimationViews.parseAnimationSpecConfig("spring(0.55, 280)", 300, 60)
        assertTrue(customSpring.isSpring)
        assertEquals(0.55f, customSpring.dampingRatio, 0.001f)
        assertEquals(280f, customSpring.stiffness, 0.001f)

        val host = ProgrammaticMockHost()
        val engine = FyreEngine(host = host, mainDispatcher = Dispatchers.Unconfined)
        val session = engine.openTab("https://showcase.fyre.dev/animations")

        val vml = """
            <!doctype jetpack+vml>
            <vml>
              <body>
                <Column>
                  <AnimatedBox id="flip-card" testTag="flip-card" offsetX="0dp" offsetY="0dp" scale="1.0" rotationZ="0" rotationY="0" cameraDistance="12" alpha="1.0" width="120dp" height="80dp" cornerRadius="12dp" backgroundColor="#6366F1" padding="8dp" animationSpec="smooth" durationMillis="250" delayMillis="0">
                    <Text>Card3D</Text>
                  </AnimatedBox>
                  <AnimatedBox id="wave-dot-1" animationSpec="bouncy" delayMillis="40" offsetY="0dp" width="16dp" height="16dp" cornerRadius="8dp" backgroundColor="#10B981"/>
                  <AnimatedBox id="wave-dot-2" animationSpec="underdamped" delayMillis="90" offsetY="0dp" width="16dp" height="16dp" cornerRadius="8dp" backgroundColor="#F59E0B"/>
                  <AnimatedBox id="linear-box" animationSpec="linear" durationMillis="200" offsetX="0dp" width="40dp" height="40dp" backgroundColor="#3B82F6"/>
                  <AnimatedBox id="bezier-box" animationSpec="bezier(0.22,1.0,0.36,1.0)" durationMillis="200" offsetX="0dp" width="40dp" height="40dp" backgroundColor="#EC4899"/>
                  <AnimatedBox id="custom-spring-box" animationSpec="spring(0.5,240)" delayMillis="50" scale="1.0" width="40dp" height="40dp" backgroundColor="#8B5CF6"/>
                </Column>
              </body>
            </vml>
        """.trimIndent()
        val parsed = LocalVMLParser.parse(vml)
        host.emitOps(session.tabID, listOf(RenderOp.ResetDocument(parsed.root)))

        val flipNode = findNodeByExplicitID(session.store.rootNode!!, "flip-card")!!
        val wave1Node = findNodeByExplicitID(session.store.rootNode!!, "wave-dot-1")!!
        val wave2Node = findNodeByExplicitID(session.store.rootNode!!, "wave-dot-2")!!
        val linearNode = findNodeByExplicitID(session.store.rootNode!!, "linear-box")!!
        val bezierNode = findNodeByExplicitID(session.store.rootNode!!, "bezier-box")!!
        val customSpringNode = findNodeByExplicitID(session.store.rootNode!!, "custom-spring-box")!!

        val (_, diagnostics) = FyreDiagnostics.withDiagnosticsCapture {
            composeRule.setContent {
                MaterialTheme {
                    CompositionLocalProvider(
                        LocalFyreEngine provides engine,
                        LocalFyreSession provides session,
                        LocalFyreModifierParser provides engine.modifierParser,
                    ) {
                        NodeView(node = session.store.rootNode!!)
                    }
                }
            }
            composeRule.waitForIdle()

            host.emitOps(
                session.tabID,
                listOf(
                    RenderOp.SetAttribute(flipNode.id, "rotationY", "180"),
                    RenderOp.SetAttribute(flipNode.id, "scale", "1.12"),
                    RenderOp.SetAttribute(flipNode.id, "offsetX", "24dp"),
                    RenderOp.SetAttribute(flipNode.id, "cornerRadius", "24dp"),
                    RenderOp.SetAttribute(flipNode.id, "backgroundColor", "#10B981"),
                    RenderOp.SetAttribute(wave1Node.id, "offsetY", "-18dp"),
                    RenderOp.SetAttribute(wave2Node.id, "offsetY", "-18dp"),
                    RenderOp.SetAttribute(linearNode.id, "offsetX", "48dp"),
                    RenderOp.SetAttribute(bezierNode.id, "offsetX", "48dp"),
                    RenderOp.SetAttribute(customSpringNode.id, "scale", "1.25"),
                ),
            )
            composeRule.mainClock.advanceTimeBy(1_000L)
            composeRule.waitForIdle()
        }

        assertTrue("Expected zero diagnostics, got: $diagnostics", diagnostics.isEmpty())
        composeRule.onNodeWithTag("flip-card").assertExists()
        composeRule.onNodeWithText("Card3D").assertExists()
        engine.shutdown()
    }

    @Test
    fun keyframeAnimatorPhaseAnimatorAndAnimatedCounterRenderWithZeroDiagnostics() = runBlocking {
        assertEquals(42.0, AnimationViews.extractNumericValue("42")!!, 0.001)
        assertEquals(1240.0, AnimationViews.extractNumericValue("$1,240")!!, 0.001)
        assertEquals(-50.25, AnimationViews.extractNumericValue("-$50.25")!!, 0.001)
        assertEquals(99.5, AnimationViews.extractNumericValue("99.5%")!!, 0.001)

        val host = ProgrammaticMockHost()
        val engine = FyreEngine(host = host, mainDispatcher = Dispatchers.Unconfined)
        val session = engine.openTab("https://showcase.fyre.dev/advanced-animations")

        val vml = """
            <!doctype jetpack+vml>
            <vml>
              <body>
                <Column>
                  <KeyframeAnimator id="kf-bounce" trigger="0" durationMillis="600" preset="bounce">
                    <Text>BounceTarget</Text>
                  </KeyframeAnimator>
                  <KeyframeAnimator id="kf-spin" trigger="0" durationMillis="600" preset="spin">
                    <Text>SpinTarget</Text>
                  </KeyframeAnimator>
                  <KeyframeAnimator id="kf-shake" trigger="0" durationMillis="600" preset="shake">
                    <Text>ShakeTarget</Text>
                  </KeyframeAnimator>
                  <PhaseAnimator id="phase-pulse" mode="pulse" playing="true" durationMillis="1200">
                    <Text>PulseTarget</Text>
                  </PhaseAnimator>
                  <PhaseAnimator id="phase-orbit" mode="orbit" playing="true" durationMillis="1200">
                    <Text>OrbitTarget</Text>
                  </PhaseAnimator>
                  <PhaseAnimator id="phase-breathe" mode="breathe" playing="true" durationMillis="1200">
                    <Text>BreatheTarget</Text>
                  </PhaseAnimator>
                  <PhaseAnimator id="phase-wave" mode="wave" playing="false" durationMillis="1200">
                    <Text>WaveTarget</Text>
                  </PhaseAnimator>
                  <AnimatedCounter id="counter" testTag="counter" value="10" fontSize="32sp" fontWeight="bold" color="#2563EB" durationMillis="200"/>
                </Column>
              </body>
            </vml>
        """.trimIndent()
        val parsed = LocalVMLParser.parse(vml)
        host.emitOps(session.tabID, listOf(RenderOp.ResetDocument(parsed.root)))

        val root = session.store.rootNode!!
        val kfBounce = findNodeByExplicitID(root, "kf-bounce")!!
        val kfSpin = findNodeByExplicitID(root, "kf-spin")!!
        val kfShake = findNodeByExplicitID(root, "kf-shake")!!
        val phasePulse = findNodeByExplicitID(root, "phase-pulse")!!
        val phaseWave = findNodeByExplicitID(root, "phase-wave")!!
        val counter = findNodeByExplicitID(root, "counter")!!

        val (_, diagnostics) = FyreDiagnostics.withDiagnosticsCapture {
            composeRule.setContent {
                MaterialTheme {
                    CompositionLocalProvider(
                        LocalFyreEngine provides engine,
                        LocalFyreSession provides session,
                        LocalFyreModifierParser provides engine.modifierParser,
                    ) {
                        NodeView(node = root)
                    }
                }
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithText("10").assertExists()

            // Fire all 3 keyframe presets, toggle PhaseAnimator playing state, and increment counter
            host.emitOps(
                session.tabID,
                listOf(
                    RenderOp.SetAttribute(kfBounce.id, "trigger", "1"),
                    RenderOp.SetAttribute(kfSpin.id, "trigger", "1"),
                    RenderOp.SetAttribute(kfShake.id, "trigger", "1"),
                    RenderOp.SetAttribute(phasePulse.id, "playing", "false"),
                    RenderOp.SetAttribute(phaseWave.id, "playing", "true"),
                    RenderOp.SetAttribute(counter.id, "value", "$1,240"),
                ),
            )
            composeRule.mainClock.advanceTimeBy(800L)
            composeRule.waitForIdle()
            composeRule.onNodeWithText("$1,240").assertExists()

            // Decrement counter to exercise downward slide transition
            host.emitOps(
                session.tabID,
                listOf(
                    RenderOp.SetAttribute(counter.id, "value", "$980"),
                ),
            )
            composeRule.mainClock.advanceTimeBy(400L)
            composeRule.waitForIdle()
            composeRule.onNodeWithText("$980").assertExists()
        }

        assertTrue("Expected zero diagnostics, got: $diagnostics", diagnostics.isEmpty())
        composeRule.onNodeWithText("BounceTarget").assertExists()
        composeRule.onNodeWithText("SpinTarget").assertExists()
        composeRule.onNodeWithText("ShakeTarget").assertExists()
        composeRule.onNodeWithText("PulseTarget").assertExists()
        composeRule.onNodeWithText("OrbitTarget").assertExists()
        composeRule.onNodeWithText("BreatheTarget").assertExists()
        composeRule.onNodeWithText("WaveTarget").assertExists()
        engine.shutdown()
    }

    // ============================================================
    // 4. Navigation & Modals (<FullScreenDialog>, <ModalBottomSheet>, FyreTabSession History)
    // ============================================================

    @Test
    fun fullScreenDialogAndModalBottomSheetToggleCleanlyViaSetAttribute() = runBlocking {
        val host = ProgrammaticMockHost()
        val engine = FyreEngine(host = host, mainDispatcher = Dispatchers.Unconfined)
        val session = engine.openTab("https://showcase.fyre.dev/modals")

        val vml = """
            <!doctype jetpack+vml>
            <vml>
              <body>
                <Column>
                  <Text testTag="base-content">Base Screen</Text>
                  <FullScreenDialog id="fs-dialog" open="false" dismissOnBackPress="true">
                    <Column>
                      <Text testTag="fs-body">Full Screen Modal Body</Text>
                    </Column>
                  </FullScreenDialog>
                  <ModalBottomSheet id="bottom-sheet" open="false">
                    <Column>
                      <Text testTag="sheet-body">Bottom Sheet Body</Text>
                    </Column>
                  </ModalBottomSheet>
                  <ModalBottomSheet id="visible-sheet" visible="false">
                    <Column>
                      <Text testTag="visible-sheet-body">Visible Sheet Body</Text>
                    </Column>
                  </ModalBottomSheet>
                </Column>
              </body>
            </vml>
        """.trimIndent()
        val parsed = LocalVMLParser.parse(vml)
        host.emitOps(session.tabID, listOf(RenderOp.ResetDocument(parsed.root)))

        val root = session.store.rootNode!!
        val fsDialog = findNodeByExplicitID(root, "fs-dialog")!!
        val bottomSheet = findNodeByExplicitID(root, "bottom-sheet")!!
        val visibleSheet = findNodeByExplicitID(root, "visible-sheet")!!

        val (_, diagnostics) = FyreDiagnostics.withDiagnosticsCapture {
            composeRule.setContent {
                MaterialTheme {
                    CompositionLocalProvider(
                        LocalFyreEngine provides engine,
                        LocalFyreSession provides session,
                        LocalFyreModifierParser provides engine.modifierParser,
                    ) {
                        NodeView(node = root)
                    }
                }
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("base-content").assertExists()
            composeRule.onNodeWithTag("fs-body").assertDoesNotExist()
            composeRule.onNodeWithTag("sheet-body").assertDoesNotExist()
            composeRule.onNodeWithTag("visible-sheet-body").assertDoesNotExist()

            // Open and close FullScreenDialog via RenderOp.SetAttribute + verify back-press dispatches CustomEvent("dismiss")
            host.emitOps(session.tabID, listOf(RenderOp.SetAttribute(fsDialog.id, "open", "true")))
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("fs-body").assertExists()

            host.resetRecordings()
            composeRule.runOnIdle {
                val dialog = ShadowDialog.getLatestDialog()
                assertNotNull("Expected FullScreenDialog window", dialog)
                dialog!!.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK))
                dialog.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK))
            }
            composeRule.waitForIdle()
            assertTrue(
                "Expected CustomEvent(fsDialog.id, 'dismiss'), got ${host.recordedInputs}",
                host.recordedInputs.any {
                    it.event == FyreInputEvent.CustomEvent(nodeID = fsDialog.id, name = "dismiss")
                },
            )

            host.emitOps(session.tabID, listOf(RenderOp.SetAttribute(fsDialog.id, "open", "false")))
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("fs-body").assertDoesNotExist()

            // Open and close ModalBottomSheet (open="true|false") via RenderOp.SetAttribute + verify dismiss CustomEvent
            host.emitOps(session.tabID, listOf(RenderOp.SetAttribute(bottomSheet.id, "open", "true")))
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("sheet-body").assertExists()

            host.resetRecordings()
            composeRule.runOnIdle {
                val dialog = ShadowDialog.getLatestDialog()
                assertNotNull("Expected ModalBottomSheet window", dialog)
                dialog!!.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK))
                dialog.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK))
            }
            composeRule.waitForIdle()
            assertTrue(
                "Expected CustomEvent(bottomSheet.id, 'dismiss'), got ${host.recordedInputs}",
                host.recordedInputs.any {
                    it.event == FyreInputEvent.CustomEvent(nodeID = bottomSheet.id, name = "dismiss")
                },
            )

            host.emitOps(session.tabID, listOf(RenderOp.SetAttribute(bottomSheet.id, "open", "false")))
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("sheet-body").assertDoesNotExist()

            // Open and close ModalBottomSheet (visible="true|false") via RenderOp.SetAttribute
            host.emitOps(session.tabID, listOf(RenderOp.SetAttribute(visibleSheet.id, "visible", "true")))
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("visible-sheet-body").assertExists()

            host.emitOps(session.tabID, listOf(RenderOp.SetAttribute(visibleSheet.id, "visible", "false")))
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("visible-sheet-body").assertDoesNotExist()
        }

        assertTrue("Expected zero diagnostics, got: $diagnostics", diagnostics.isEmpty())
        engine.shutdown()
    }

    @Test
    fun tabSessionTracksHistoryDepthSupportsGoHistoryPopToRootAndPublishesNewCapabilities() = runBlocking {
        val host = ProgrammaticMockHost()
        val engine = FyreEngine(host = host, mainDispatcher = Dispatchers.Unconfined)
        val session = engine.openTab("https://showcase.fyre.dev/")

        // Verify new parity elements are published in dialect capabilities
        val caps = engine.registry.makeDialectCapabilities()
        assertTrue("FontFace" in caps.supportedElements)
        assertTrue("FullScreenDialog" in caps.supportedElements)
        assertTrue("ModalBottomSheet" in caps.supportedElements)
        assertTrue("AnimatedBox" in caps.supportedElements)
        assertTrue("KeyframeAnimator" in caps.supportedElements)
        assertTrue("PhaseAnimator" in caps.supportedElements)
        assertTrue("AnimatedCounter" in caps.supportedElements)

        assertEquals(0, session.historyDepth)
        assertFalse(session.canGoBack)
        assertFalse(session.canGoForward)

        // popToRoot at depth 0 is a no-op
        session.popToRoot()
        assertTrue(host.recordedNavigations.isEmpty())

        // Navigate across 4 history levels (indices 0, 1, 2, 3)
        host.emitNavigation(
            FyreNavigationEvent(
                tabID = session.tabID,
                kind = FyreNavigationKind.COMMITTED,
                url = "https://showcase.fyre.dev/",
                entryIndex = 0,
            ),
        )
        assertEquals(0, session.historyDepth)
        assertFalse(session.canGoBack)

        host.emitNavigation(
            FyreNavigationEvent(
                tabID = session.tabID,
                kind = FyreNavigationKind.SAME_DOCUMENT_PUSH,
                url = "https://showcase.fyre.dev/level-1",
                entryIndex = 1,
            ),
        )
        assertEquals(1, session.historyDepth)
        assertTrue(session.canGoBack)

        host.emitNavigation(
            FyreNavigationEvent(
                tabID = session.tabID,
                kind = FyreNavigationKind.SAME_DOCUMENT_PUSH,
                url = "https://showcase.fyre.dev/level-2",
                entryIndex = 2,
            ),
        )
        assertEquals(2, session.historyDepth)

        host.emitNavigation(
            FyreNavigationEvent(
                tabID = session.tabID,
                kind = FyreNavigationKind.COMMITTED,
                url = "https://showcase.fyre.dev/level-3",
                entryIndex = 3,
            ),
        )
        assertEquals(3, session.historyDepth)

        // goHistory(-2) executes 2 GoBack calls
        host.resetRecordings()
        session.goHistory(-2)
        assertEquals(
            listOf(
                ProgrammaticMockHost.NavigationAction.GoBack,
                ProgrammaticMockHost.NavigationAction.GoBack,
            ),
            host.recordedNavigations.map { it.action },
        )

        // goHistory(1) executes 1 GoForward call
        host.resetRecordings()
        session.goHistory(1)
        assertEquals(
            listOf(ProgrammaticMockHost.NavigationAction.GoForward),
            host.recordedNavigations.map { it.action },
        )

        // popToRoot() at historyDepth == 3 calls goHistory(-3) -> 3 GoBack actions
        host.resetRecordings()
        session.popToRoot()
        assertEquals(
            listOf(
                ProgrammaticMockHost.NavigationAction.GoBack,
                ProgrammaticMockHost.NavigationAction.GoBack,
                ProgrammaticMockHost.NavigationAction.GoBack,
            ),
            host.recordedNavigations.map { it.action },
        )

        // Traverse back to root updates historyDepth to 0
        host.emitNavigation(
            FyreNavigationEvent(
                tabID = session.tabID,
                kind = FyreNavigationKind.SAME_DOCUMENT_TRAVERSE,
                url = "https://showcase.fyre.dev/",
                entryIndex = 0,
            ),
        )
        assertEquals(0, session.historyDepth)
        assertFalse(session.canGoBack)
        assertTrue(session.canGoForward)

        engine.shutdown()
    }

    // ============================================================
    // 5. Multi-Device Target Detection & Client Profile Negotiation
    // ============================================================

    @Test
    fun detectAndroidTargetPlatformIdentifiesPhoneTabletFoldableTvWearAndXr() {
        val context = RuntimeEnvironment.getApplication()
        val shadowPm = Shadows.shadowOf(context.packageManager)

        val origDevice = Build.DEVICE
        val origProduct = Build.PRODUCT
        val origModel = Build.MODEL

        fun resetHardwareState() {
            shadowPm.setSystemFeature(PackageManager.FEATURE_WATCH, false)
            shadowPm.setSystemFeature("android.software.leanback", false)
            shadowPm.setSystemFeature("android.software.xr.api.spatial", false)
            shadowPm.setSystemFeature("android.software.xr.immersive", false)
            shadowPm.setSystemFeature("android.hardware.xr.input.hand_tracking", false)
            shadowPm.setSystemFeature("android.hardware.sensor.hinge_angle", false)
            ShadowBuild.setDevice("pixel8")
            ShadowBuild.setProduct("shiba")
            ShadowBuild.setModel("Pixel 8")
        }

        fun makeConfig(
            uiModeType: Int = Configuration.UI_MODE_TYPE_NORMAL,
            smallestWidthDp: Int = 392,
            widthDp: Int = 392,
            heightDp: Int = 844,
        ): Configuration = Configuration(context.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_TYPE_MASK.inv()) or uiModeType
            smallestScreenWidthDp = smallestWidthDp
            screenWidthDp = widthDp
            screenHeightDp = heightDp
        }

        try {
            // 1. Phone default
            resetHardwareState()
            val phoneCfg = makeConfig()
            assertEquals(FyreTargetPlatform.ANDROID, detectAndroidTargetPlatform(context, phoneCfg))
            val phoneProfile = buildLiveClientProfile(context, phoneCfg, 3.0f, 1.0f, LayoutDirection.Ltr, false)
            assertEquals(FyreTargetPlatform.ANDROID, phoneProfile.target)
            assertEquals(FyrePrimaryInput.TOUCH, phoneProfile.input)
            assertEquals(FyreSpatialMode.NONE, phoneProfile.spatial)

            // 2. Tablet (smallestScreenWidthDp >= 600)
            resetHardwareState()
            val tabletCfg = makeConfig(smallestWidthDp = 800, widthDp = 1280, heightDp = 800)
            assertEquals(FyreTargetPlatform.TABLET, detectAndroidTargetPlatform(context, tabletCfg))
            val tabletProfile = buildLiveClientProfile(context, tabletCfg, 2.0f, 1.0f, LayoutDirection.Ltr, false)
            assertEquals(FyreTargetPlatform.TABLET, tabletProfile.target)
            assertEquals(FyrePrimaryInput.TOUCH, tabletProfile.input)

            // 3. Foldable (hinge sensor feature AND Build.MODEL containing "fold")
            resetHardwareState()
            shadowPm.setSystemFeature("android.hardware.sensor.hinge_angle", true)
            val foldCfg = makeConfig(smallestWidthDp = 700, widthDp = 840, heightDp = 700)
            assertEquals(FyreTargetPlatform.FOLDABLE, detectAndroidTargetPlatform(context, foldCfg))

            resetHardwareState()
            ShadowBuild.setModel("Pixel 9 Pro Fold")
            assertEquals(FyreTargetPlatform.FOLDABLE, detectAndroidTargetPlatform(context, foldCfg))
            val foldProfile = buildLiveClientProfile(context, foldCfg, 2.5f, 1.0f, LayoutDirection.Ltr, true)
            assertEquals(FyreTargetPlatform.FOLDABLE, foldProfile.target)

            // 4. Android TV (UI_MODE_TYPE_TELEVISION AND leanback feature)
            resetHardwareState()
            val tvCfg = makeConfig(
                uiModeType = Configuration.UI_MODE_TYPE_TELEVISION,
                smallestWidthDp = 540,
                widthDp = 960,
                heightDp = 540,
            )
            assertEquals(FyreTargetPlatform.ANDROID_TV, detectAndroidTargetPlatform(context, tvCfg))

            resetHardwareState()
            shadowPm.setSystemFeature("android.software.leanback", true)
            val tvFeatureCfg = makeConfig(smallestWidthDp = 640, widthDp = 960, heightDp = 540)
            assertEquals(FyreTargetPlatform.ANDROID_TV, detectAndroidTargetPlatform(context, tvFeatureCfg))
            val tvProfile = buildLiveClientProfile(context, tvFeatureCfg, 2.0f, 1.0f, LayoutDirection.Ltr, true)
            assertEquals(FyreTargetPlatform.ANDROID_TV, tvProfile.target)
            assertEquals(FyrePrimaryInput.FOCUS, tvProfile.input)

            // 5. Wear OS (UI_MODE_TYPE_WATCH AND FEATURE_WATCH)
            resetHardwareState()
            val watchCfg = makeConfig(
                uiModeType = Configuration.UI_MODE_TYPE_WATCH,
                smallestWidthDp = 192,
                widthDp = 192,
                heightDp = 192,
            )
            assertEquals(FyreTargetPlatform.WEAR_OS, detectAndroidTargetPlatform(context, watchCfg))

            resetHardwareState()
            shadowPm.setSystemFeature(PackageManager.FEATURE_WATCH, true)
            assertEquals(FyreTargetPlatform.WEAR_OS, detectAndroidTargetPlatform(context, makeConfig()))
            val watchProfile = buildLiveClientProfile(context, watchCfg, 2.0f, 1.0f, LayoutDirection.Ltr, true)
            assertEquals(FyreTargetPlatform.WEAR_OS, watchProfile.target)
            assertEquals(FyrePrimaryInput.CROWN, watchProfile.input)

            // 6. Android XR (spatial API, immersive, hand tracking, and Build.DEVICE/PRODUCT)
            for (xrFeature in listOf(
                "android.software.xr.api.spatial",
                "android.software.xr.immersive",
                "android.hardware.xr.input.hand_tracking",
            )) {
                resetHardwareState()
                shadowPm.setSystemFeature(xrFeature, true)
                val xrCfg = makeConfig(smallestWidthDp = 800, widthDp = 1280, heightDp = 720)
                assertEquals(
                    "Expected ANDROID_XR for feature $xrFeature",
                    FyreTargetPlatform.ANDROID_XR,
                    detectAndroidTargetPlatform(context, xrCfg),
                )
            }

            resetHardwareState()
            ShadowBuild.setDevice("emu64a_xr")
            val xrDeviceCfg = makeConfig(smallestWidthDp = 800, widthDp = 1280, heightDp = 720)
            assertEquals(FyreTargetPlatform.ANDROID_XR, detectAndroidTargetPlatform(context, xrDeviceCfg))

            resetHardwareState()
            ShadowBuild.setProduct("sdk_gphone_xr_arm64")
            assertEquals(FyreTargetPlatform.ANDROID_XR, detectAndroidTargetPlatform(context, xrDeviceCfg))
            val xrProfile = buildLiveClientProfile(context, xrDeviceCfg, 2.0f, 1.0f, LayoutDirection.Ltr, true)
            assertEquals(FyreTargetPlatform.ANDROID_XR, xrProfile.target)
            assertEquals(FyrePrimaryInput.GAZE, xrProfile.input)
            assertEquals(FyreSpatialMode.WINDOW, xrProfile.spatial)
            assertTrue(xrProfile.acceptHeaderValue.contains("target=android-xr"))
            assertTrue(xrProfile.acceptHeaderValue.contains("spatial=window"))
        } finally {
            resetHardwareState()
            ShadowBuild.setDevice(origDevice)
            ShadowBuild.setProduct(origProduct)
            ShadowBuild.setModel(origModel)
        }
    }

    // ============================================================
    // Helpers
    // ============================================================

    private fun findNodeByExplicitID(root: FyreNode, id: String): FyreNode? {
        val stack = ArrayDeque<FyreNode>()
        stack.addLast(root)
        while (stack.isNotEmpty()) {
            val cur = stack.removeLast()
            if (cur.explicitID == id) return cur
            for (i in cur.children.lastIndex downTo 0) {
                stack.addLast(cur.children[i])
            }
        }
        return null
    }

    /** Builds a minimal valid TrueType SFNT binary so Android's `Typeface.createFromFile` loads it cleanly. */
    private fun buildMinimalValidTrueTypeFont(): ByteArray {
        fun pad4(bytes: ByteArray): ByteArray {
            val rem = bytes.size % 4
            return if (rem == 0) bytes else bytes + ByteArray(4 - rem)
        }

        fun checksum(bytes: ByteArray): Int {
            val padded = pad4(bytes)
            var sum = 0L
            var i = 0
            while (i < padded.size) {
                val word = ((padded[i].toInt() and 0xFF).toLong() shl 24) or
                    ((padded[i + 1].toInt() and 0xFF).toLong() shl 16) or
                    ((padded[i + 2].toInt() and 0xFF).toLong() shl 8) or
                    (padded[i + 3].toInt() and 0xFF).toLong()
                sum = (sum + word) and 0xFFFF_FFFFL
                i += 4
            }
            return sum.toInt()
        }

        fun tableBytes(block: DataOutputStream.() -> Unit): ByteArray {
            val bos = ByteArrayOutputStream()
            DataOutputStream(bos).use(block)
            return bos.toByteArray()
        }

        val head = tableBytes {
            writeInt(0x00010000)
            writeInt(0x00010000)
            writeInt(0)
            writeInt(0x5F0F3CF5)
            writeShort(0x000B)
            writeShort(1000)
            writeLong(0L)
            writeLong(0L)
            writeShort(0); writeShort(0); writeShort(500); writeShort(800)
            writeShort(0)
            writeShort(8)
            writeShort(2)
            writeShort(0)
            writeShort(0)
        }
        val hhea = tableBytes {
            writeInt(0x00010000)
            writeShort(800)
            writeShort(-200)
            writeShort(0)
            writeShort(500)
            writeShort(0); writeShort(0); writeShort(500)
            writeShort(1); writeShort(0); writeShort(0)
            writeShort(0); writeShort(0); writeShort(0); writeShort(0)
            writeShort(0)
            writeShort(1)
        }
        val maxp = tableBytes {
            writeInt(0x00010000)
            writeShort(1)
            writeShort(0); writeShort(0); writeShort(0); writeShort(0)
            writeShort(1); writeShort(0); writeShort(0); writeShort(0)
            writeShort(0); writeShort(0); writeShort(0); writeShort(0)
            writeShort(0)
        }
        val hmtx = tableBytes {
            writeShort(500)
            writeShort(0)
        }
        val loca = tableBytes {
            writeShort(0)
            writeShort(0)
        }
        val glyf = ByteArray(4)
        val cmap = tableBytes {
            writeShort(0)
            writeShort(1)
            writeShort(3)
            writeShort(1)
            writeInt(12)
            writeShort(4)
            writeShort(32)
            writeShort(0)
            writeShort(4)
            writeShort(4)
            writeShort(1)
            writeShort(0)
            writeShort(0x0020); writeShort(0xFFFF)
            writeShort(0)
            writeShort(0x0020); writeShort(0xFFFF)
            writeShort(-0x0020); writeShort(1)
            writeShort(0); writeShort(0)
        }
        val familyUtf16 = "RemoteDisplay".toByteArray(Charsets.UTF_16BE)
        val name = tableBytes {
            writeShort(0)
            writeShort(1)
            writeShort(18)
            writeShort(3)
            writeShort(1)
            writeShort(0x0409)
            writeShort(1)
            writeShort(familyUtf16.size)
            writeShort(0)
            write(familyUtf16)
        }
        val post = tableBytes {
            writeInt(0x00030000)
            writeInt(0)
            writeShort(-100)
            writeShort(50)
            writeInt(0); writeInt(0); writeInt(0); writeInt(0); writeInt(0)
        }

        val tables = linkedMapOf(
            "cmap" to cmap,
            "glyf" to glyf,
            "head" to head,
            "hhea" to hhea,
            "hmtx" to hmtx,
            "loca" to loca,
            "maxp" to maxp,
            "name" to name,
            "post" to post,
        ).entries.sortedBy { it.key }

        val numTables = tables.size
        val headerSize = 12 + numTables * 16
        var offset = headerSize
        val directoryEntries = mutableListOf<Triple<String, Int, ByteArray>>()
        for ((tag, data) in tables) {
            directoryEntries.add(Triple(tag, offset, data))
            offset += pad4(data).size
        }

        val sfnt = ByteArrayOutputStream()
        DataOutputStream(sfnt).use { out ->
            out.writeInt(0x00010000)
            out.writeShort(numTables)
            out.writeShort(128)
            out.writeShort(3)
            out.writeShort(numTables * 16 - 128)
            for ((tag, tblOffset, data) in directoryEntries) {
                out.write(tag.toByteArray(Charsets.US_ASCII))
                out.writeInt(checksum(data))
                out.writeInt(tblOffset)
                out.writeInt(data.size)
            }
            for ((_, _, data) in directoryEntries) {
                out.write(pad4(data))
            }
        }

        val bytes = sfnt.toByteArray()
        val headOffset = directoryEntries.first { it.first == "head" }.second
        val adjustment = (0xB1B0AFBAL - (checksum(bytes).toLong() and 0xFFFF_FFFFL)).toInt()
        bytes[headOffset + 8] = ((adjustment ushr 24) and 0xFF).toByte()
        bytes[headOffset + 9] = ((adjustment ushr 16) and 0xFF).toByte()
        bytes[headOffset + 10] = ((adjustment ushr 8) and 0xFF).toByte()
        bytes[headOffset + 11] = (adjustment and 0xFF).toByte()
        return bytes
    }
}
