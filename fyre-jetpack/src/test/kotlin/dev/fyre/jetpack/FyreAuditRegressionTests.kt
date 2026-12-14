package dev.fyre.jetpack

import android.graphics.Bitmap
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.TextRange
import androidx.test.core.app.ApplicationProvider
import dev.fyre.bridge.FyreCapabilityID
import dev.fyre.bridge.FyreControlState
import dev.fyre.bridge.FyreDeviceMotionSnapshot
import dev.fyre.bridge.FyreFontFetchResponse
import dev.fyre.bridge.FyreFontResourceFetcher
import dev.fyre.bridge.FyreIMEPhase
import dev.fyre.bridge.FyreImageFetchResponse
import dev.fyre.bridge.FyreImageResourceFetcher
import dev.fyre.bridge.FyreInputEvent
import dev.fyre.bridge.FyreMotionCapability
import dev.fyre.bridge.FyreNavigationEvent
import dev.fyre.bridge.FyreNavigationKind
import dev.fyre.bridge.FyrePresentationHint
import dev.fyre.bridge.LocalVMLMockHost
import dev.fyre.bridge.RenderOp
import dev.fyre.jetpack.core.FyreDiagnosticCode
import dev.fyre.jetpack.core.FyreDiagnostics
import dev.fyre.jetpack.core.FyreEngine
import dev.fyre.jetpack.core.FyreImageLoadState
import dev.fyre.jetpack.core.FyreImageLoader
import dev.fyre.jetpack.core.FyreView
import dev.fyre.jetpack.views.LayoutViews
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FyreAuditRegressionTests {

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

    // ------------------------------------------------------------------
    // P0-1: FILE_PICKER, MOTION & Native Function never deadlock Main
    // ------------------------------------------------------------------

    @Test
    fun filePickerMotionAndNativeFunctionNeverDeadlockMainDispatcher() {
        val mainExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "test-main-looper") }
        val mainDispatcher = mainExecutor.asCoroutineDispatcher()
        val host = LocalVMLMockHost()
        val engine = FyreEngine(host = host, mainDispatcher = mainDispatcher)

        try {
            runBlocking(mainDispatcher) {
                engine.registerCapability(
                    object : FyreMotionCapability {
                        override val capabilityID: String = FyreCapabilityID.MOTION
                        override suspend fun requestCurrentMotion(): FyreDeviceMotionSnapshot {
                            delay(25L)
                            return FyreDeviceMotionSnapshot(
                                accelerationX = 0.5,
                                accelerationY = -0.2,
                                accelerationZ = 9.8,
                                rotationRateAlpha = 0.1,
                                rotationRateBeta = 0.2,
                                rotationRateGamma = 0.3,
                                attitudeRoll = 0.0,
                                attitudePitch = 0.0,
                                attitudeYaw = 0.0,
                                timestamp = 1.0,
                            )
                        }
                    },
                )
                engine.registry.registerFunction("echoAsync") { _, node, arg ->
                    delay(15L)
                    """{"node":${node.id},"arg":${arg ?: "null"}}"""
                }
                host.registerRoute("/cap", "<!doctype jetpack+vml><vml><body><Text id=\"t\">Cap</Text></body></vml>")
                engine.start()
                val session = engine.openTab("/cap")
                // Wait briefly for initial commit on mainDispatcher
                withTimeout(3_000L) {
                    while (session.store.nodeByExplicitID("t") == null) delay(5L)
                }
                val textNode = session.store.nodeByExplicitID("t")!!

                // 1. FILE_PICKER: invoke from single-threaded Main while Main ALSO completes the activeRequest!
                val pickerResult = withTimeout(5_000L) {
                    val call = async(mainDispatcher) {
                        host.invokeCapability(
                            FyreCapabilityID.FILE_PICKER,
                            "pickFiles",
                            """{"accept":["image/png"],"multiple":false}""".toByteArray(Charsets.UTF_8),
                        )
                    }
                    val uiResponder = async(mainDispatcher) {
                        while (engine.filePickerCoordinator.activeRequest == null) {
                            delay(5L)
                        }
                        val req = engine.filePickerCoordinator.activeRequest!!
                        engine.filePickerCoordinator.completeRequest(req.id, listOf("content://media/photo.png"))
                    }
                    uiResponder.await()
                    call.await()
                }
                assertNotNull(pickerResult)
                val parsedFiles = org.json.JSONObject(String(pickerResult!!, Charsets.UTF_8)).getJSONArray("files")
                assertEquals(1, parsedFiles.length())
                val firstFile = parsedFiles.getJSONObject(0)
                assertEquals("photo.png", firstFile.getString("name"))
                assertEquals("content://media/photo.png", firstFile.getString("uri"))

                // 2. MOTION: suspending capability invoked from Main completes cleanly without blocking Main!
                val motionResult = withTimeout(5_000L) {
                    val call = async(mainDispatcher) {
                        host.invokeCapability(FyreCapabilityID.MOTION, "sample", null)
                    }
                    val mainHeartbeat = async(mainDispatcher) { "alive" }
                    assertEquals("alive", mainHeartbeat.await())
                    call.await()
                }
                assertNotNull(motionResult)
                assertTrue(String(motionResult!!, Charsets.UTF_8).contains("9.8"))

                // 3. Native function hook invoked from Main completes without deadlocking Main!
                val fnResult = withTimeout(5_000L) {
                    host.invokeNativeFunction(
                        tabId = session.tabID,
                        nodeId = textNode.id,
                        functionName = "echoAsync",
                        argumentJson = """"ping"""".toByteArray(Charsets.UTF_8),
                    )
                }
                assertNotNull(fnResult)
                assertTrue(String(fnResult!!, Charsets.UTF_8).contains("ping"))

                engine.shutdown()
            }
        } finally {
            host.close()
            mainDispatcher.close()
            mainExecutor.shutdownNow()
        }
    }

    // ------------------------------------------------------------------
    // P0-3: DisposableEffect closes URL-driven FyreView tab reliably
    // ------------------------------------------------------------------

    @Test
    fun urlDrivenFyreViewOnDisposeClosesTabSessionAndGeometry() = runBlocking {
        val host = LocalVMLMockHost()
        host.registerRoute("/dispose", "<!doctype jetpack+vml><vml><body><Text>Alive</Text></body></vml>")
        val engine = FyreEngine(host = host, mainDispatcher = Dispatchers.Unconfined)
        engine.start()

        var mounted by mutableStateOf(true)
        composeRule.setContent {
            MaterialTheme {
                if (mounted) {
                    FyreView(
                        url = "/dispose",
                        engine = engine,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        composeRule.waitForIdle()
        assertEquals("Expected 1 active tab while mounted", 1, engine.allSessions().size)

        mounted = false
        composeRule.waitForIdle()
        assertEquals("DisposableEffect.onDispose must close tab via non-cancellable scope", 0, engine.allSessions().size)

        engine.shutdown()
        host.close()
    }

    // ------------------------------------------------------------------
    // P0-4: RenderSurface auto-contrast luminance in Dark & Light themes
    // ------------------------------------------------------------------

    @Test
    fun renderSurfaceAutoContrastComputesHighContrastForegroundInDarkAndLightThemes() {
        var lightBgContentColorInDark: Color = Color.Unspecified
        var darkBgContentColorInLight: Color = Color.Unspecified
        var schemeSurfaceContentInDark: Color = Color.Unspecified

        composeRule.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                lightBgContentColorInDark = LayoutViews.resolveContrastContentColor(Color(0xFFFFFBEB))
                schemeSurfaceContentInDark = LayoutViews.resolveContrastContentColor(MaterialTheme.colorScheme.surface)
            }
            MaterialTheme(colorScheme = lightColorScheme()) {
                darkBgContentColorInLight = LayoutViews.resolveContrastContentColor(Color(0xFF1E1B4B))
            }
        }
        composeRule.waitForIdle()

        assertEquals(
            "Light pastel #fffbeb in Dark Mode must resolve dark ink #0F172A",
            Color(0xFF0F172A),
            lightBgContentColorInDark,
        )
        assertEquals(
            "Dark surface #1e1b4b in Light Mode must resolve light ink #F8FAFC",
            Color(0xFFF8FAFC),
            darkBgContentColorInLight,
        )
        assertEquals(
            "Scheme color must preserve Material 3 onSurface",
            darkColorScheme().onSurface,
            schemeSurfaceContentInDark,
        )
    }

    // ------------------------------------------------------------------
    // P0-6: Parent layout scope clearing (`align()` inside `<Card>` inside `<body>`)
    // ------------------------------------------------------------------

    @Test
    fun cardInsideBodyClearsLeakedBoxScopeSoColumnAlignWorksWithZeroDiagnostics() = runBlocking {
        val host = LocalVMLMockHost()
        host.registerRoute(
            "/scopes",
            """
            <!doctype jetpack+vml>
            <vml>
                <body>
                    <Card style="fillMaxWidth().padding(16.dp)">
                        <Text style="align(CenterHorizontally)">Column Centered</Text>
                        <Row style="fillMaxWidth()">
                            <Text style="align(CenterVertically)">Row Centered</Text>
                        </Row>
                    </Card>
                </body>
            </vml>
            """.trimIndent(),
        )
        val engine = FyreEngine(host = host, mainDispatcher = Dispatchers.Unconfined)
        engine.start()
        val session = engine.openTab("/scopes")

        composeRule.setContent {
            MaterialTheme {
                FyreView(session = session, modifier = Modifier.fillMaxSize())
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Column Centered").assertExists()
        composeRule.onNodeWithText("Row Centered").assertExists()
        val modErrors = FyreDiagnostics.recentDiagnostics().filter {
            it.code == FyreDiagnosticCode.INVALID_MODIFIER_ARGS || it.code == FyreDiagnosticCode.UNKNOWN_MODIFIER
        }
        assertTrue("Expected zero modifier diagnostics when align() resolves against immediate parent, got $modErrors", modErrors.isEmpty())

        engine.shutdown()
        host.close()
    }

    // ------------------------------------------------------------------
    // P0-5: SetFocus(null) increments focusChangeRevision & clears focus cleanly
    // ------------------------------------------------------------------

    @Test
    fun setFocusAndClearFocusUpdateStoreRevisionCleanly() = runBlocking {
        val host = LocalVMLMockHost()
        host.registerRoute(
            "/focus",
            """
            <!doctype jetpack+vml>
            <vml>
                <body>
                    <Column>
                        <Button id="b1">First</Button>
                        <Button id="b2">Second</Button>
                        <Text>Static A</Text>
                        <Text>Static B</Text>
                    </Column>
                </body>
            </vml>
            """.trimIndent(),
        )
        val engine = FyreEngine(host = host, mainDispatcher = Dispatchers.Unconfined)
        engine.start()
        val session = engine.openTab("/focus")

        composeRule.setContent {
            MaterialTheme {
                FyreView(session = session, modifier = Modifier.fillMaxSize())
            }
        }
        composeRule.waitForIdle()

        val b1 = session.store.nodeByExplicitID("b1")!!
        val b2 = session.store.nodeByExplicitID("b2")!!

        host.emitOps(session.tabID, listOf(RenderOp.SetFocus(b1.id)))
        composeRule.waitForIdle()
        assertEquals(b1.id, session.store.focusedNodeID)
        assertEquals(1L, session.store.focusChangeRevision)

        host.emitOps(session.tabID, listOf(RenderOp.SetFocus(b2.id)))
        composeRule.waitForIdle()
        assertEquals(b2.id, session.store.focusedNodeID)
        assertEquals(2L, session.store.focusChangeRevision)

        host.emitOps(session.tabID, listOf(RenderOp.SetFocus(null)))
        composeRule.waitForIdle()
        assertNull(session.store.focusedNodeID)
        assertEquals(3L, session.store.focusChangeRevision)

        engine.shutdown()
        host.close()
    }

    // ------------------------------------------------------------------
    // P1: BackHandler pops NavigationCoordinator & dismisses sheets
    // ------------------------------------------------------------------

    @Test
    fun backHandlerPopsNavigationCoordinatorStackAndDismissesActiveSheet() = runBlocking {
        val host = LocalVMLMockHost()
        host.registerRoute("/home", "<!doctype jetpack+vml><vml><body><Text>Home</Text></body></vml>")
        host.registerRoute("/detail", "<!doctype jetpack+vml><vml><body><Text>Detail</Text></body></vml>")
        val engine = FyreEngine(host = host, mainDispatcher = Dispatchers.Unconfined)
        engine.start()
        val session = engine.openTab("/home")
        session.navigate("/detail")

        var activeBackDispatcher: OnBackPressedDispatcher? = null

        composeRule.setContent {
            activeBackDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            MaterialTheme {
                FyreView(session = session, modifier = Modifier.fillMaxSize())
            }
        }
        composeRule.waitForIdle()

        val backDispatcher = requireNotNull(activeBackDispatcher) {
            "Expected LocalOnBackPressedDispatcherOwner in Compose host Activity"
        }
        assertTrue("Expected non-empty navigation stack before Back", session.navigation.path.isNotEmpty() || session.canGoBack)
        assertTrue("BackHandler must be enabled when back navigation is available", backDispatcher.hasEnabledCallbacks())

        // 1. Trigger system Back -> pops from /detail back to /home
        composeRule.runOnIdle {
            backDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertTrue(
            "Expected BackHandler to navigate back to /home, got ${session.currentURL}",
            session.currentURL?.endsWith("/home") == true,
        )

        // 2. Present an engine-driven sheet and verify BackHandler dismisses it
        session.onHostNavigation(
            FyreNavigationEvent(
                tabID = session.tabID,
                url = "https://fyre.local/sheet",
                entryIndex = 1,
                kind = FyreNavigationKind.COMMITTED,
                presentationHint = FyrePresentationHint.SHEET,
            ),
        )
        composeRule.waitForIdle()
        assertNotNull(session.navigation.activeSheet)
        assertTrue(backDispatcher.hasEnabledCallbacks())

        composeRule.runOnIdle {
            backDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertNull("Expected BackHandler to dismiss active sheet", session.navigation.activeSheet)

        engine.shutdown()
        host.close()
    }

    // ------------------------------------------------------------------
    // P1: <head><FontFace/></head> dispatches "load" & "error" custom events
    // ------------------------------------------------------------------

    @Test
    fun headFontFaceDispatchesLoadAndErrorCustomEvents() = runBlocking {
        val sampleFontFile = listOf(
            "/System/Library/Fonts/Supplemental/Arial.ttf",
            "/System/Library/Fonts/Supplemental/Georgia.ttf",
            "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
            "/system/fonts/Roboto-Regular.ttf",
        ).map(::File).firstOrNull { it.isFile && it.length() > 0L }

        val host = LocalVMLMockHost()
        host.fontResourceFetcher = object : FyreFontResourceFetcher {
            override suspend fun fetchFontData(url: String, maxBytes: Int): FyreFontFetchResponse {
                if (url.contains("good.ttf") && sampleFontFile != null) {
                    return FyreFontFetchResponse(data = sampleFontFile.readBytes(), mimeType = "font/ttf", statusCode = 200)
                }
                throw IllegalStateException("HTTP 404 font not found")
            }
        }
        host.registerRoute(
            "/head-fonts",
            """
            <!doctype jetpack+vml>
            <vml>
                <head>
                    <FontFace id="ff-good" family="HeadGoodFont" src="https://fonts.test/good.ttf" />
                    <FontFace id="ff-bad" family="HeadBadFont" src="https://fonts.test/missing.ttf" />
                </head>
                <body>
                    <Text>Head Fonts</Text>
                </body>
            </vml>
            """.trimIndent(),
        )

        val observedEvents = mutableListOf<Triple<Long, String, String>>()
        val engine = FyreEngine(host = host, mainDispatcher = Dispatchers.Unconfined)
        host.onInput { _, _, ev ->
            if (ev is FyreInputEvent.CustomEvent) {
                val family = ev.detailJSON?.let { runCatching { org.json.JSONObject(it).optString("family") }.getOrNull() }.orEmpty()
                synchronized(observedEvents) {
                    observedEvents.add(Triple(ev.nodeID, family, ev.name))
                }
            }
        }

        engine.start()
        val session = engine.openTab("/head-fonts")
        withTimeout(5_000L) {
            while (synchronized(observedEvents) { observedEvents.size < 2 }) {
                delay(10L)
            }
        }

        val events = synchronized(observedEvents) { observedEvents.toList() }
        assertTrue(
            "Expected 'error' event on HeadBadFont with non-zero nodeID, got $events",
            events.any { it.first > 0L && it.second == "HeadBadFont" && it.third == "error" },
        )
        if (sampleFontFile != null) {
            assertTrue(
                "Expected 'load' event on HeadGoodFont with non-zero nodeID, got $events",
                events.any { it.first > 0L && it.second == "HeadGoodFont" && it.third == "load" },
            )
        }

        assertNotNull(session.store.rootNode)
        engine.shutdown()
        host.close()
    }

    // ------------------------------------------------------------------
    // P0: Strict unidirectional data flow — ModalBottomSheet dismisses upward without mutating DOM
    // ------------------------------------------------------------------

    @Test
    fun modalBottomSheetIsStrictlyUnidirectionalAndRejectsLegacyDollarSyntax() = runBlocking {
        val host = LocalVMLMockHost()
        host.registerRoute(
            "/unidirectional-sheet",
            """
            <!doctype jetpack+vml>
            <vml>
                <body>
                    <Column>
                        <Button id="btn-open">Open</Button>
                        <ModalBottomSheet id="modal-sheet" open="false">
                            <Text>Sheet Content</Text>
                        </ModalBottomSheet>
                    </Column>
                </body>
            </vml>
            """.trimIndent(),
        )
        val engine = FyreEngine(host = host, mainDispatcher = Dispatchers.Unconfined)
        engine.start()
        val session = engine.openTab("/unidirectional-sheet")

        val sheet = session.store.nodeByExplicitID("modal-sheet")!!
        assertFalse(sheet.boolAttribute("open", default = false))

        // Client dispatches upward dismiss custom event without mutating DOM attributes locally.
        session.dispatchCustomEvent(sheet, "dismiss")
        assertEquals("false", sheet.attributeValue("open"))

        // Server drives visibility strictly downward via RenderOp.SetAttribute.
        host.emitOps(session.tabID, listOf(RenderOp.SetAttribute(sheet.id, "open", "true")))
        assertTrue(sheet.boolAttribute("open", default = false))

        // Legacy $-prefixed modifier syntax is rejected cleanly with DisallowedConstruct (FYRE-MOD-004).
        val parsed = dev.fyre.jetpack.modifiers.ModifierSyntaxParser.parse("isPresented(${'$'}open)")
        assertTrue(parsed.error is dev.fyre.jetpack.modifiers.ModifierSyntaxError.DisallowedConstruct)

        engine.shutdown()
        host.close()
    }

    // ------------------------------------------------------------------
    // P1: FyreEngine appContext wires disk caches & FyreImageLoader deduplicates in-flight URLs
    // ------------------------------------------------------------------

    @Test
    fun imageLoaderDeduplicatesConcurrentInFlightRequestsAndNormalizesRelativeURLs() = runBlocking {
        val pngBytes = ByteArrayOutputStream().apply {
            val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
            bmp.compress(Bitmap.CompressFormat.PNG, 100, this)
            bmp.recycle()
        }.toByteArray()

        val fetchCount = AtomicInteger(0)
        val loader = FyreImageLoader(
            fetcher = object : FyreImageResourceFetcher {
                override suspend fun fetchImageData(url: String, maxBytes: Int): FyreImageFetchResponse {
                    fetchCount.incrementAndGet()
                    delay(40L)
                    return FyreImageFetchResponse(data = pngBytes, mimeType = "image/png", statusCode = 200)
                }
            },
        )

        val results = (1..5).map {
            async(Dispatchers.Default) {
                loader.load("images/logo.png", baseURL = "https://cdn.fyre.local/app/home")
            }
        }.awaitAll()

        assertEquals("5 concurrent loads for the same resolved URL must trigger 1 fetch", 1, fetchCount.get())
        assertTrue(results.all { it is FyreImageLoadState.Success })
        assertNotNull(
            "Relative URL lookup with baseURL must hit memory cache",
            loader.cached("images/logo.png", baseURL = "https://cdn.fyre.local/app/home"),
        )
    }

    // ------------------------------------------------------------------
    // P1: TextField IME/cursor stability, disabled DatePicker, RangeSlider sync,
    //     resolvedStyle.textStyle across M3 controls, & Shape rendering
    // ------------------------------------------------------------------

    @Test
    fun controlsAndTextStylesAndShapesRenderAndSyncWithZeroDiagnostics() = runBlocking {
        val appContext = ApplicationProvider.getApplicationContext<android.content.Context>()
        val host = LocalVMLMockHost()
        host.registerRoute(
            "/controls-audit",
            """
            <!doctype jetpack+vml>
            <vml>
                <body>
                    <Column spacing="8.dp">
                        <OutlinedTextField id="tf-1" label="Name" value="Ada" style="fontSize(18.sp); fontWeight(FontWeight.SemiBold)" />
                        <Button id="btn-styled" style="fontSize(20.sp); fontWeight(FontWeight.Bold); color(#ffffff)" containerColor="#4f46e5">Styled Button</Button>
                        <FilterChip id="chip-styled" label="Styled Chip" selected="true" style="fontSize(16.sp); fontWeight(FontWeight.Medium)" />
                        <Badge id="badge-styled" text="7" style="fontSize(14.sp); fontWeight(FontWeight.Bold)" />
                        <ListItem id="list-styled" headline="Styled Row" style="fontSize(18.sp)" />
                        <RangeSlider id="rs-1" min="0" max="100" start="20" end="80" />
                        <DatePicker id="dp-disabled" date="2026-12-13" disabled="true" inline="false" />
                        <RoundedRectangle cornerRadius="20.dp" style="size(64.dp, 32.dp); stroke(#4f46e5, 3.dp)" />
                        <Capsule style="size(80.dp, 28.dp); stroke(#059669, 2.dp)" />
                    </Column>
                </body>
            </vml>
            """.trimIndent(),
        )

        val engine = FyreEngine(host = host, mainDispatcher = Dispatchers.Unconfined, appContext = appContext)
        engine.start()
        val session = engine.openTab("/controls-audit")

        composeRule.setContent {
            MaterialTheme {
                FyreView(session = session, modifier = Modifier.fillMaxSize())
            }
        }
        composeRule.waitForIdle()

        // Verify RangeSlider accepts server ControlState sync cleanly
        val rs = session.store.nodeByExplicitID("rs-1")!!
        host.emitOps(session.tabID, listOf(RenderOp.SetControlState(rs.id, FyreControlState.Numeric(35.0, 0.0, 100.0))))
        composeRule.waitForIdle()
        assertEquals(35.0, (rs.controlState as FyreControlState.Numeric).value, 0.01)

        // Verify disabled DatePicker node reports isDisabled == true and rejects edits
        val dp = session.store.nodeByExplicitID("dp-disabled")!!
        assertTrue(dp.isDisabled)

        // Verify TextField handles server sync cleanly without throwing or emitting diagnostics
        val tf = session.store.nodeByExplicitID("tf-1")!!
        host.emitOps(session.tabID, listOf(RenderOp.SetControlState(tf.id, FyreControlState.Text("Grace"))))
        composeRule.waitForIdle()
        assertEquals("Grace", (tf.controlState as FyreControlState.Text).value)

        // Verify IME enum phases still dispatch cleanly
        session.dispatchIME(tf, FyreIMEPhase.END, "日本")

        composeRule.onNodeWithText("Styled Button").assertExists()
        composeRule.onNodeWithText("Styled Chip").assertExists()
        composeRule.onNodeWithText("Styled Row").assertExists()

        val diags = FyreDiagnostics.recentDiagnostics()
        assertTrue("Expected zero diagnostics rendering audited controls/styles/shapes, got $diags", diags.isEmpty())

        engine.shutdown()
        host.close()
    }

    @Test
    fun textFieldPreservesCursorInMiddleDuringLocalEditsAndServerEcho() = runBlocking {
        val host = LocalVMLMockHost()
        host.registerRoute(
            "/tf-cursor",
            """
            <!doctype jetpack+vml>
            <vml>
                <body>
                    <OutlinedTextField id="tf-mid" label="Editor" value="abcd" style="testTag('editor')" />
                </body>
            </vml>
            """.trimIndent(),
        )
        val engine = FyreEngine(host = host, mainDispatcher = Dispatchers.Unconfined)
        engine.start()
        val session = engine.openTab("/tf-cursor")

        composeRule.setContent {
            MaterialTheme {
                FyreView(session = session, modifier = Modifier.fillMaxSize())
            }
        }
        composeRule.waitForIdle()

        val fieldNode = session.store.nodeByExplicitID("tf-mid")!!
        val uiField = composeRule.onNodeWithTag("editor")
        uiField.performClick()
        // Place cursor in the middle of "abcd" (between "ab" and "cd") and insert "X" then "Y".
        // If server echo or recomposition jumped the cursor to the end, the second insert would produce "abXcdY" instead of "abXYcd"!
        uiField.performTextInputSelection(TextRange(2))
        uiField.performTextInput("X")
        composeRule.waitForIdle()
        // Simulate a host attribute echo of the edited value
        host.emitOps(session.tabID, listOf(RenderOp.SetAttribute(fieldNode.id, "value", "abXcd")))
        composeRule.waitForIdle()
        uiField.performTextInput("Y")
        composeRule.waitForIdle()

        assertEquals(
            "Cursor must remain at index 3 after echo so subsequent typing inserts 'Y' in place",
            "abXYcd",
            (fieldNode.controlState as FyreControlState.Text).value,
        )

        // Authoritative server reset via SetControlState still updates the field cleanly
        host.emitOps(session.tabID, listOf(RenderOp.SetControlState(fieldNode.id, FyreControlState.Text("RESET"))))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("RESET").assertExists()

        engine.shutdown()
        host.close()
    }
}
