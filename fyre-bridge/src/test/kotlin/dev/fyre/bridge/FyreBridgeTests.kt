package dev.fyre.bridge

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

private class BridgeRecordingDelegate : FyreHostDelegate {
    private val lock = ReentrantLock()
    private val _commits = mutableListOf<RenderCommit>()
    private val _navigations = mutableListOf<FyreNavigationEvent>()
    private val _dialogs = mutableListOf<FyreDialogRequest>()
    private val _console = mutableListOf<Pair<FyreConsoleLevel, String>>()
    private val _failures = mutableListOf<FyreNavigationFailure>()
    private val _connectionStates = mutableListOf<Pair<FyreTabID, FyreConnectionState>>()
    private val _fontFaces = mutableListOf<FyreFontFacePayload>()

    var onCommitHook: ((RenderCommit) -> Unit)? = null

    val commits: List<RenderCommit> get() = lock.withLock { _commits.toList() }
    val navigations: List<FyreNavigationEvent> get() = lock.withLock { _navigations.toList() }
    val dialogs: List<FyreDialogRequest> get() = lock.withLock { _dialogs.toList() }
    val console: List<Pair<FyreConsoleLevel, String>> get() = lock.withLock { _console.toList() }
    val failures: List<FyreNavigationFailure> get() = lock.withLock { _failures.toList() }
    val connectionStates: List<Pair<FyreTabID, FyreConnectionState>> get() = lock.withLock { _connectionStates.toList() }
    val fontFaces: List<FyreFontFacePayload> get() = lock.withLock { _fontFaces.toList() }

    override fun hostDidEmitCommit(commit: RenderCommit) {
        lock.withLock { _commits.add(commit) }
        onCommitHook?.invoke(commit)
    }

    override fun hostDidEmitNavigation(event: FyreNavigationEvent) {
        lock.withLock { _navigations.add(event) }
    }

    override fun hostDidRequestDialog(request: FyreDialogRequest) {
        lock.withLock { _dialogs.add(request) }
    }

    override fun hostDidEmitConsole(level: FyreConsoleLevel, message: String) {
        lock.withLock { _console.add(level to message) }
    }

    override fun hostDidFailNavigation(tabID: FyreTabID, url: String, errorDescription: String) {
        lock.withLock { _failures.add(FyreNavigationFailure(url = url, message = errorDescription)) }
    }

    override fun hostDidFailNavigation(tabID: FyreTabID, failure: FyreNavigationFailure) {
        lock.withLock { _failures.add(failure) }
    }

    override fun hostDidChangeConnectionState(tabID: FyreTabID, state: FyreConnectionState) {
        lock.withLock { _connectionStates.add(tabID to state) }
    }

    override fun hostDidDeclareFontFace(payload: FyreFontFacePayload) {
        lock.withLock { _fontFaces.add(payload) }
    }
}

class FyreBridgeTests {
    // MARK: - 1. LocalVMLParser & LocalVMLSerializer

    @Test
    fun vmlParserAcceptsSafeDoctypeAndPreservesCase() {
        val vml = "\uFEFF<?xml version=\"1.0\"?><!-- lead -->\n<!doctype jetpack+vml>\n" +
            "<Column id=\"RootCol\" horizontalAlignment=\"CenterHorizontally\">" +
            "<Text fontSize=\"18\">Hello Compose</Text>" +
            "</Column>"

        val parsed = LocalVMLParser.parse(vml)
        assertEquals(FyreNodeKind.DOCUMENT, parsed.root.kind)
        assertEquals(1, parsed.root.children.size)

        val col = parsed.root.children[0]
        assertEquals("Column", col.tagName)
        assertEquals("RootCol", col.attributes["id"])
        assertEquals("CenterHorizontally", col.attributes["horizontalAlignment"])

        val text = col.children[0]
        assertEquals("Text", text.tagName)
        assertEquals("18", text.attributes["fontSize"])
        assertEquals("Hello Compose", text.children[0].textValue)

        // Generic `<!doctype vml>` also accepted.
        val generic = LocalVMLParser.parse("<!DOCTYPE VML><Box/>")
        assertEquals("Box", generic.root.children[0].tagName)
    }

    @Test
    fun vmlParserRejectsXXEAndDisallowedDTDs() {
        val payloads = listOf(
            "<!DOCTYPE vml [<!ENTITY xxe SYSTEM \"file:///etc/passwd\">]><Text>&xxe;</Text>",
            "<!DOCTYPE jetpack+vml SYSTEM \"http://evil.example/dtd\"><Box/>",
            "<!DOCTYPE html><Box/>",
            "<!ENTITY foo \"bar\"><Box/>",
        )
        for (payload in payloads) {
            try {
                LocalVMLParser.parse(payload)
                fail("Expected XML parse error for disallowed DTD payload: $payload")
            } catch (_: LocalVMLParseException.XmlParseError) {
                // Expected.
            }
        }

        try {
            LocalVMLParser.parse("   \n\t ")
            fail("Expected EmptyInput exception")
        } catch (_: LocalVMLParseException.EmptyInput) {
            // Expected.
        }
    }

    @Test
    fun vmlParserInfersComposeControlAndInteractionStates() {
        val vml = """
            <Column>
              <OutlinedTextField id="tf" value="alice" selectionStart="1" selectionEnd="4"/>
              <Switch id="sw" checked="true"/>
              <Checkbox id="cb" checked="false" enabled="false"/>
              <Slider id="sl" value="25" valueRange="0..100" step="5"/>
              <MultiChoiceSegmentedButtonRow id="seg" values="a, b, c"/>
              <TabRow id="tabs" selectedTabIndex="2"/>
              <DatePicker id="dp" date="2026-12-13"/>
              <Button id="btn" disabled="true"><Text>Disabled</Text></Button>
            </Column>
        """.trimIndent()

        val root = LocalVMLParser.parse(vml).root
        val children = root.children[0].children

        val byId = children.associateBy { it.attributes["id"] }
        assertEquals(FyreControlState.Text("alice", 1, 4), byId["tf"]?.controlState)
        assertEquals(FyreControlState.Checked(true), byId["sw"]?.controlState)
        assertTrue(FyreInteractionStates.CHECKED in byId["sw"]!!.interactionStates)

        assertEquals(FyreControlState.Checked(false), byId["cb"]?.controlState)
        assertTrue(FyreInteractionStates.DISABLED in byId["cb"]!!.interactionStates)
        assertFalse(FyreInteractionStates.CHECKED in byId["cb"]!!.interactionStates)

        assertEquals(FyreControlState.Numeric(25.0, 0.0, 100.0, 5.0), byId["sl"]?.controlState)
        assertEquals(FyreControlState.Selection(listOf("a", "b", "c")), byId["seg"]?.controlState)
        assertEquals(FyreControlState.Selection(listOf("2")), byId["tabs"]?.controlState)
        assertEquals(FyreControlState.Date("2026-12-13"), byId["dp"]?.controlState)
        assertTrue(FyreInteractionStates.DISABLED in byId["btn"]!!.interactionStates)
    }

    @Test
    fun deep2000NodeTreeEqualityHashCodeAndSerializationAreIterative() {
        val depth = 2_000
        var nodeA = FyreSubtreeNode(id = depth.toLong() + 1L, kind = FyreNodeKind.TEXT, textValue = "leaf")
        var nodeB = FyreSubtreeNode(id = depth.toLong() + 1L, kind = FyreNodeKind.TEXT, textValue = "leaf")
        for (i in depth downTo 1) {
            nodeA = FyreSubtreeNode(
                id = i.toLong(),
                kind = FyreNodeKind.ELEMENT,
                tagName = "Box",
                attributes = mapOf("b" to "2", "a" to "$i"),
                children = listOf(nodeA),
            )
            nodeB = FyreSubtreeNode(
                id = i.toLong(),
                kind = FyreNodeKind.ELEMENT,
                tagName = "Box",
                attributes = mapOf("a" to "$i", "b" to "2"),
                children = listOf(nodeB),
            )
        }

        assertEquals(nodeA, nodeB)
        assertEquals(nodeA.hashCode(), nodeB.hashCode())

        val differentLeaf = FyreSubtreeNode(id = depth.toLong() + 1L, kind = FyreNodeKind.TEXT, textValue = "other")
        var nodeC = differentLeaf
        for (i in depth downTo 1) {
            nodeC = FyreSubtreeNode(
                id = i.toLong(),
                kind = FyreNodeKind.ELEMENT,
                tagName = "Box",
                attributes = mapOf("a" to "$i", "b" to "2"),
                children = listOf(nodeC),
            )
        }
        assertNotEquals(nodeA, nodeC)

        val serialized = LocalVMLSerializer.serialize(nodeA)
        assertTrue(serialized.startsWith("<Box a=\"1\" b=\"2\">"))
        assertTrue(serialized.contains(">leaf</Box>"))
        assertTrue(serialized.endsWith("</Box>"))
    }

    // MARK: - 2. FyreClientProfile

    @Test
    fun clientProfileSerializesAndRoundTripsAll21Parameters() {
        val original = FyreClientProfile(
            target = FyreTargetPlatform.ANDROID_XR,
            osVersion = "16.2",
            input = FyrePrimaryInput.GAZE,
            spatial = FyreSpatialMode.IMMERSIVE,
            orientation = FyreInterfaceOrientation.LANDSCAPE,
            horizontalSizeClass = FyreSizeClass.REGULAR,
            verticalSizeClass = FyreSizeClass.COMPACT,
            scale = 2.75,
            gamut = FyreColorGamut.P3,
            colorScheme = FyreColorScheme.DARK,
            contrast = FyreContrastMode.INCREASED,
            reducedMotion = true,
            reducedTransparency = true,
            dynamicType = "accessibility2",
            boldText = true,
            locale = "ar-EG",
            layoutDirection = FyreLayoutDirection.RTL,
            timeZone = "America/New_York",
            calendar = "islamic",
            measurementSystem = FyreMeasurementSystem.METRIC,
            hourCycle = FyreHourCycle.H23,
        )

        val header = original.acceptHeaderValue
        assertTrue(header.startsWith("text/jetpack+vml; "))
        assertTrue(header.contains("tz=\"America/New_York\""))
        assertTrue(header.contains("target=android-xr"))
        assertTrue(header.contains("spatial=immersive"))
        assertTrue(header.contains("dir=rtl"))

        val parsed = FyreClientProfile.parse(header)
        assertEquals(original, parsed)

        // Legacy media type also parses cleanly.
        val legacyHeader = header.replaceFirst("text/jetpack+vml", "application/jetpack+vml")
        assertEquals(original, FyreClientProfile.parse(legacyHeader))

        // Unrelated Accept header returns null.
        assertNull(FyreClientProfile.parse("text/html, application/xhtml+xml"))

        // Dynamic type bucketing.
        assertEquals("xSmall", FyreClientProfile.dynamicTypeToken(0.80f))
        assertEquals("large", FyreClientProfile.dynamicTypeToken(1.00f))
        assertEquals("accessibility3", FyreClientProfile.dynamicTypeToken(2.20f))
    }

    // MARK: - 3. GeometrySnapshot

    @Test
    fun geometrySnapshotHitTestZOrderSanitizationAndThreadSafety() {
        val geo = GeometrySnapshot()
        geo.updateLayoutBox(10L, FyreRect(0.0, 0.0, 100.0, 100.0), isRendered = true, zOrder = 1)
        geo.updateLayoutBox(20L, FyreRect(10.0, 10.0, 80.0, 80.0), isRendered = true, zOrder = 5)
        geo.updateLayoutBox(30L, FyreRect(10.0, 10.0, 80.0, 80.0), isRendered = false, zOrder = 100)
        // Same zOrder=5 as 20L -> higher nodeID wins tie.
        geo.updateLayoutBox(25L, FyreRect(20.0, 20.0, 30.0, 30.0), isRendered = true, zOrder = 5)

        assertEquals(10L, geo.hitTest(5.0, 5.0))
        assertEquals(20L, geo.hitTest(15.0, 15.0))
        assertEquals(25L, geo.hitTest(25.0, 25.0))
        assertNull(geo.hitTest(200.0, 200.0))
        assertNull(geo.hitTest(Double.NaN, 10.0))
        assertNull(geo.hitTest(10.0, Double.POSITIVE_INFINITY))

        // NaN/Inf frames ignored; negative sizes clamped to 0.
        geo.updateLayoutBox(40L, FyreRect(Double.NaN, 0.0, 50.0, 50.0))
        assertNull(geo.layoutBox(40L))
        geo.updateLayoutBox(41L, FyreRect(5.0, 5.0, -20.0, -10.0))
        assertEquals(FyreRect(5.0, 5.0, 0.0, 0.0), geo.layoutBox(41L)?.frame)

        // Scroll metrics, rendered text, viewport sanitization.
        geo.updateScrollMetrics(10L, FyreScrollMetrics(scrollX = -5.0, scrollY = 12.0, contentHeight = 400.0))
        assertEquals(0.0, geo.scrollMetrics(10L)!!.scrollX, 0.0001)
        assertEquals(12.0, geo.scrollMetrics(10L)!!.scrollY, 0.0001)

        geo.updateRenderedText(10L, "Hello")
        assertEquals("Hello", geo.renderedText(10L))
        geo.updateViewport(FyreViewportMetrics(width = 412.0, height = 915.0, scale = 0.0))
        assertEquals(1.0, geo.viewport().scale, 0.0001)

        geo.removeNodes(listOf(20L, 25L))
        assertEquals(10L, geo.hitTest(25.0, 25.0))

        // Concurrent read/write stress test.
        val pool = Executors.newFixedThreadPool(4)
        val latch = CountDownLatch(4)
        val errors = AtomicInteger(0)
        for (t in 0 until 4) {
            pool.submit {
                try {
                    for (i in 1..250) {
                        val id = (t * 1000 + i).toLong()
                        geo.updateLayoutBox(id, FyreRect(0.0, 0.0, 50.0, 50.0), zOrder = i)
                        geo.hitTest(25.0, 25.0)
                        if (i % 5 == 0) geo.removeNode(id)
                    }
                } catch (_: Throwable) {
                    errors.incrementAndGet()
                } finally {
                    latch.countDown()
                }
            }
        }
        assertTrue(latch.await(10, TimeUnit.SECONDS))
        pool.shutdownNow()
        assertEquals(0, errors.get())
    }

    // MARK: - 4. LocalVMLMockHost

    @Test
    fun localVMLMockHostRoutingNegotiationHistoryAndAtomicGoHistory() = runTest {
        val host = LocalVMLMockHost()
        val delegate = BridgeRecordingDelegate()
        host.delegate = delegate
        host.start()

        val profile = FyreClientProfile(
            target = FyreTargetPlatform.TABLET,
            osVersion = "15.0",
            colorScheme = FyreColorScheme.DARK,
        )
        host.setClientProfile(profile)

        host.registerRoute("/page1", "<Column navigationTitle=\"Page 1\"><Text>One</Text></Column>")
        host.registerDynamicRoute("/page2") { url, reqProfile, acceptHeader ->
            assertTrue(acceptHeader.contains("target=tablet"))
            assertEquals(FyreColorScheme.DARK, reqProfile.colorScheme)
            "<Column navigationTitle=\"Page 2\"><Text>$url</Text></Column>"
        }
        host.registerRoute("/page3", "<Column><title>Page 3</title><Text>Three</Text></Column>")

        val tabID = host.createTab("https://app.example.com/page1", GeometrySnapshot())
        assertEquals("https://app.example.com/page1", host.currentURL(tabID))
        assertEquals(profile.acceptHeaderValue, host.lastRequestAcceptHeader(tabID))
        assertEquals("Page 1", delegate.navigations.last().title)
        assertFalse(host.canGoBack(tabID))

        host.navigate(tabID, "https://app.example.com/page2")
        host.navigate(tabID, "https://app.example.com/page3")
        assertEquals("Page 3", delegate.navigations.last().title)
        assertTrue(host.canGoBack(tabID))
        assertFalse(host.canGoForward(tabID))

        // Atomic jump back 2 steps in a single commit.
        val commitsBefore = delegate.commits.size
        host.goHistory(tabID, -2)
        assertEquals(commitsBefore + 1, delegate.commits.size)
        assertEquals("https://app.example.com/page1", host.currentURL(tabID))
        assertFalse(host.canGoBack(tabID))
        assertTrue(host.canGoForward(tabID))

        // Forward 1 step.
        host.goForward(tabID)
        assertEquals("https://app.example.com/page2", host.currentURL(tabID))

        // Reload preserves index.
        host.reload(tabID)
        assertEquals("https://app.example.com/page2", host.currentURL(tabID))

        // Presentation hint REPLACE & POP_TO_ROOT.
        host.loadVML("<Box><Text>Replaced</Text></Box>", tabID, "https://app.example.com/replaced", FyrePresentationHint.REPLACE)
        assertEquals("https://app.example.com/replaced", host.currentURL(tabID))
        assertTrue(host.canGoBack(tabID))

        host.loadVML("<Box><Text>Root</Text></Box>", tabID, "https://app.example.com/root", FyrePresentationHint.POP_TO_ROOT)
        assertFalse(host.canGoBack(tabID))
        assertFalse(host.canGoForward(tabID))
    }

    @Test
    fun localVMLMockHostOfflineCacheFailingRoutesAndHandlers() = runTest {
        val host = LocalVMLMockHost()
        val delegate = BridgeRecordingDelegate()
        host.delegate = delegate
        host.start()

        host.registerRoute("/online-only", "<Box><Text>Online</Text></Box>")
        host.registerOfflineCachedRoute("/cached", "<Box><Text>Cached</Text></Box>")
        host.registerDynamicOfflineCachedRoute("/dyn-cached") { url, _, _ -> "<Box><Text>$url</Text></Box>" }
        host.registerFailingRoute("/broken", statusCode = 500, message = "Server Error", isOffline = false)

        val tabID = host.createTab(null, GeometrySnapshot())

        // Failing route online.
        host.navigate(tabID, "https://app.example.com/broken")
        assertEquals(1, delegate.failures.size)
        assertEquals(500, delegate.failures.last().statusCode)
        assertEquals("Server Error", delegate.failures.last().message)
        assertFalse(delegate.failures.last().isOffline)

        // Switch offline: cached routes hit, online-only fails with isOffline = true.
        host.setSimulatedOffline(true)
        assertTrue(host.isSimulatedOffline)

        host.navigate(tabID, "https://app.example.com/online-only")
        assertTrue(delegate.failures.last().isOffline)

        host.navigate(tabID, "https://app.example.com/cached")
        assertEquals("https://app.example.com/cached", host.currentURL(tabID))

        host.navigate(tabID, "https://app.example.com/dyn-cached")
        assertEquals("https://app.example.com/dyn-cached", host.currentURL(tabID))

        // Interactive handlers & re-entrant FIFO delivery.
        val observedInputs = mutableListOf<FyreInputEvent>()
        val observedDialogs = mutableListOf<Pair<Long, FyreDialogResponse>>()
        val observedProfiles = mutableListOf<FyreClientProfile>()
        host.onInput { _, _, ev -> observedInputs.add(ev) }
        host.onDialogResponse { _, reqID, resp -> observedDialogs.add(reqID to resp) }
        host.onClientProfileChanged { _, prof -> observedProfiles.add(prof) }

        val nextId = host.allocateNodeID(tabID)!!
        assertTrue(nextId > 0L)
        val rangeStart = host.allocateNodeIDs(5L, tabID)!!
        assertEquals(nextId + 1L, rangeStart)

        val rootSnap = host.nodeSnapshot(tabID)
        assertNotNull(rootSnap)

        val targetID = rootSnap!!.children[0].id
        host.dispatchInput(tabID, FyreInputEvent.Activate(targetID))
        assertEquals(1, observedInputs.size)

        host.emitDialog(FyreDialogRequest(42L, tabID, FyreDialogKind.Confirm("Proceed?")))
        assertEquals(1, delegate.dialogs.size)
        host.respondToDialog(42L, FyreDialogResponse.Accepted())
        assertEquals(FyreDialogResponse.Accepted(), host.dialogResponse(42L))
        assertEquals(1, observedDialogs.size)

        val nextProfile = FyreClientProfile(target = FyreTargetPlatform.WEAR_OS, osVersion = "5.0")
        host.setClientProfile(nextProfile)
        assertEquals(listOf(nextProfile), observedProfiles)

        // Resync emits ResetDocument matching nodeSnapshot.
        val beforeResync = delegate.commits.size
        host.requestResync(tabID)
        assertEquals(beforeResync + 1, delegate.commits.size)
        assertTrue(delegate.commits.last().ops.first() is RenderOp.ResetDocument)

        // Re-entrant delegate emitOps preserves FIFO order without deadlocking.
        var triggeredReentrant = false
        delegate.onCommitHook = { commit ->
            if (!triggeredReentrant && commit.ops.any { it is RenderOp.SetAttribute && it.name == "step" && it.value == "1" }) {
                triggeredReentrant = true
                host.emitOps(tabID, listOf(RenderOp.SetAttribute(targetID, "step", "2")))
            }
        }
        host.emitOps(tabID, listOf(RenderOp.SetAttribute(targetID, "step", "1")))
        val stepOps = delegate.commits.flatMap { it.ops }.filterIsInstance<RenderOp.SetAttribute>().filter { it.name == "step" }
        assertEquals(listOf("1", "2"), stepOps.map { it.value })

        // Shutdown blocks new tab creation.
        host.shutdown()
        assertTrue(host.isShutdown)
        try {
            host.createTab(null, GeometrySnapshot())
            fail("Expected LocalVMLHostException.HostShutDown")
        } catch (_: LocalVMLHostException.HostShutDown) {
            // Expected.
        }
    }

    // MARK: - 5. ProgrammaticMockHost

    @Test
    fun programmaticMockHostRecordsAndEmitsDeterministically() = runTest {
        val host = ProgrammaticMockHost()
        val delegate = BridgeRecordingDelegate()
        host.delegate = delegate

        host.start()
        assertTrue(host.isStarted)
        val devInfo = host.startDevTools(FyreDevToolsOptions(enableMCP = true))
        assertNotNull(devInfo?.inspectorURL)
        assertNotNull(devInfo?.mcpURL)
        host.stopDevTools()

        val geo = GeometrySnapshot()
        val tabID = host.createTab("https://app.example.com/", geo)
        assertEquals(listOf(tabID), host.openTabs)
        assertEquals("https://app.example.com/", host.initialURL(tabID))
        assertEquals(geo, host.geometrySnapshot(tabID))

        host.navigate(tabID, "https://app.example.com/a")
        host.reload(tabID)
        host.goBack(tabID)
        host.goForward(tabID)
        assertEquals(
            listOf(
                ProgrammaticMockHost.NavigationAction.Navigate("https://app.example.com/a"),
                ProgrammaticMockHost.NavigationAction.Reload,
                ProgrammaticMockHost.NavigationAction.GoBack,
                ProgrammaticMockHost.NavigationAction.GoForward,
            ),
            host.recordedNavigations.map { it.action },
        )

        host.dispatchInput(tabID, FyreInputEvent.Activate(7L))
        host.respondToDialog(99L, FyreDialogResponse.Accepted("ok"))
        host.requestResync(tabID)
        host.notifyLayoutUpdated(tabID)
        host.setVisibility(tabID, false)
        host.setViewport(tabID, FyreViewportMetrics(400.0, 800.0, 2.0))
        host.setCSSEnv(tabID, FyreCSSEnv(safeAreaTop = 24.0))
        host.setPreferences(FyreUserPreferences(colorScheme = FyreColorScheme.DARK))
        host.setClientProfile(FyreClientProfile(target = FyreTargetPlatform.FOLDABLE))
        host.setNetworkReachability(FyreReachabilityState(isConnected = true, interfaceKind = "wifi"))
        host.setDialectCapabilities(FyreDialectCapabilities(dialect = "jetpack", supportedElements = setOf("Column")))
        host.notifyMemoryPressure(FyreMemoryPressureLevel.MODERATE)
        host.flushStorage()

        val dummyCap = object : FyreCapabilityProvider {
            override val capabilityID: String = FyreCapabilityID.HAPTICS
        }
        host.registerCapability(dummyCap)
        assertEquals(1, host.registeredCapabilities.size)
        host.unregisterCapability(FyreCapabilityID.HAPTICS)
        assertEquals(0, host.registeredCapabilities.size)

        assertEquals(1, host.recordedInputs.size)
        assertEquals(1, host.recordedDialogResponses.size)
        assertEquals(1, host.resyncRequestCount)
        assertEquals(1, host.layoutUpdateCount)
        assertEquals(false, host.visibility(tabID))
        assertEquals(400.0, host.viewport(tabID)!!.width, 0.0001)
        assertEquals(24.0, host.cssEnv(tabID)!!.safeAreaTop, 0.0001)
        assertEquals(1, host.preferencesHistory.size)
        assertEquals(1, host.clientProfileHistory.size)
        assertEquals(1, host.recordedReachabilityStates.size)
        assertEquals(1, host.dialectCapabilitiesUpdateCount)
        assertEquals(listOf(FyreMemoryPressureLevel.MODERATE), host.memoryPressureEvents)
        assertEquals(1, host.flushStorageCount)

        // Emit helpers flow to delegate.
        val commit = host.emitOps(tabID, listOf(RenderOp.SetText(2L, "hi")))
        assertEquals(1L, commit.sequence)
        host.emitNavigation(FyreNavigationEvent(tabID, FyreNavigationKind.COMMITTED, "https://app.example.com/a"))
        host.emitDialog(FyreDialogRequest(1L, tabID, FyreDialogKind.Alert("Hi")))
        host.emitConsole(FyreConsoleLevel.INFO, "hello")
        host.emitNavigationFailure(tabID, "https://app.example.com/err", "boom")
        host.emitConnectionState(tabID, FyreConnectionState.Connected)
        host.emitFontFace(FyreFontFacePayload(FyreFontFaceDescriptor(family = "Inter")))

        assertEquals(1, delegate.commits.size)
        assertEquals(1, delegate.navigations.size)
        assertEquals(1, delegate.dialogs.size)
        assertEquals(1, delegate.console.size)
        assertEquals(1, delegate.failures.size)
        assertEquals(1, delegate.connectionStates.size)
        assertEquals(1, delegate.fontFaces.size)

        host.resetRecordings()
        assertTrue(host.recordedInputs.isEmpty())
        assertTrue(host.recordedNavigations.isEmpty())

        host.shutdown()
        assertTrue(host.isShutdown)
        try {
            host.createTab(null, GeometrySnapshot())
            fail("Expected ProgrammaticMockHostException.HostShutDown")
        } catch (_: ProgrammaticMockHostException.HostShutDown) {
            // Expected.
        }
    }

    // MARK: - 6. crane-mock v0.2.0: DialectManifest, Capability & Native Function Hooks, DevTools

    @Test
    fun craneMockV020DialectManifestHooksAndDevToolsRoundTripOnBothHosts() = runTest {
        val manifest = FyreDialectManifest(
            dialect = "jetpack",
            contentType = "text/jetpack+vml",
            vssMediaType = "text/jetpack+vss",
            elements = listOf(
                FyreElementDefinitionSpec(
                    tagName = "TextField",
                    observedAttributes = listOf("value", "label", "placeholder", "disabled"),
                    formAssociated = true,
                    controlStateSchema = FyreControlStateSchema.TEXT,
                    defaultAriaRole = "textbox",
                    templateSlots = listOf("label", "placeholder", "leadingIcon", "trailingIcon"),
                    contextSpecificModifiers = true,
                    jsProperties = listOf("value", "selectionStart", "selectionEnd"),
                    jsMethods = listOf("focus", "select"),
                    dispatchedEvents = listOf("input", "change", "submit"),
                ),
                FyreElementDefinitionSpec(
                    tagName = "ColorPicker",
                    observedAttributes = listOf("value", "label"),
                    formAssociated = true,
                    controlStateSchema = FyreControlStateSchema.COLOR,
                    defaultAriaRole = "combobox",
                    dispatchedEvents = listOf("change"),
                ),
            ),
            modifiers = listOf("padding", "background", "fontSize", "onTapGesture"),
            nativeFunctions = listOf("scrollToTop", "focusNext"),
            capabilityIds = listOf(
                FyreCapabilityID.CLIPBOARD,
                FyreCapabilityID.FILE_PICKER,
                FyreCapabilityID.SHARE,
                FyreCapabilityID.HAPTICS,
            ),
        )

        // Verify pure wire codec round-trip
        val encoded = CraneWireCodec.encodeDialectManifest(manifest)
        val decoded = CraneWireCodec.decodeDialectManifest(encoded)
        assertEquals(manifest, decoded)

        // Verify LocalVMLMockHost & ProgrammaticMockHost JNI round-trip
        for (host in listOf<FyreEngineHost>(LocalVMLMockHost(), ProgrammaticMockHost())) {
            host.start()

            host.registerDialectManifest(manifest)
            val queried = host.queryDialectManifest()
            assertEquals(manifest, queried)

            // Capability invoke hook round-trip
            host.setCapabilityHook { capId, method, payload ->
                val payloadText = String(payload, Charsets.UTF_8)
                """{"cap":"$capId","method":"$method","echo":$payloadText}""".toByteArray(Charsets.UTF_8)
            }
            val capRes = host.invokeCapability(
                capabilityId = FyreCapabilityID.CLIPBOARD,
                method = "writeString",
                payloadJson = """{"value":"hello"}""".toByteArray(Charsets.UTF_8),
            )
            assertNotNull(capRes)
            val capJson = String(capRes!!, Charsets.UTF_8)
            assertTrue("Unexpected cap JSON: $capJson", capJson.contains(FyreCapabilityID.CLIPBOARD))
            assertTrue("Unexpected cap JSON: $capJson", capJson.contains("writeString"))
            assertTrue("Unexpected cap JSON: $capJson", capJson.contains("hello"))

            // Native function invoke hook round-trip
            val tabId = host.createTab(null, GeometrySnapshot())
            host.setNativeFunctionHook { invokedTabId, nodeId, fnName, argJson ->
                val argText = String(argJson, Charsets.UTF_8)
                """{"tab":$invokedTabId,"node":$nodeId,"fn":"$fnName","arg":$argText}""".toByteArray(Charsets.UTF_8)
            }
            val fnRes = host.invokeNativeFunction(
                tabId = tabId,
                nodeId = 42L,
                functionName = "scrollToTop",
                argumentJson = """{"animated":true}""".toByteArray(Charsets.UTF_8),
            )
            assertNotNull(fnRes)
            val fnJson = String(fnRes!!, Charsets.UTF_8)
            assertTrue("Unexpected fn JSON: $fnJson", fnJson.contains("\"tab\":$tabId"))
            assertTrue("Unexpected fn JSON: $fnJson", fnJson.contains("\"node\":42"))
            assertTrue("Unexpected fn JSON: $fnJson", fnJson.contains("scrollToTop"))
            assertTrue("Unexpected fn JSON: $fnJson", fnJson.contains("\"animated\":true"))

            // DevTools start / query / stop lifecycle via native crane-mock
            assertNull(host.queryDevToolsInfo())
            val info = host.startDevTools(
                FyreDevToolsOptions(
                    enabled = true,
                    host = "127.0.0.1",
                    port = 9333,
                    enableMCP = true,
                    mcpPort = 9334,
                ),
            )
            assertNotNull(info)
            assertEquals(9333, info!!.port)
            assertTrue(info.inspectorURL!!.contains("9333"))
            assertTrue(info.frontendURL!!.contains("9333"))
            assertTrue(info.mcpURL!!.contains("9334"))

            val queriedInfo = host.queryDevToolsInfo()
            assertEquals(info, queriedInfo)

            host.stopDevTools()
            assertNull(host.queryDevToolsInfo())

            host.shutdown()
        }
    }
}
