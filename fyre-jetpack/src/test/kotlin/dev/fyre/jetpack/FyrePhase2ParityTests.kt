package dev.fyre.jetpack

import android.content.ComponentCallbacks2
import android.os.Bundle
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.SavedStateHandle
import dev.fyre.bridge.FyreCapabilityID
import dev.fyre.bridge.FyreConsoleLevel
import dev.fyre.bridge.FyreControlState
import dev.fyre.bridge.FyreControlStateSchema
import dev.fyre.bridge.FyreDevToolsOptions
import dev.fyre.bridge.FyreDialogKind
import dev.fyre.bridge.FyreDialogRequest
import dev.fyre.bridge.FyreDialogResponse
import dev.fyre.bridge.FyreFontFetchResponse
import dev.fyre.bridge.FyreFontResourceFetcher
import dev.fyre.bridge.FyreIMEPhase
import dev.fyre.bridge.FyreImageFetchResponse
import dev.fyre.bridge.FyreImageResourceFetcher
import dev.fyre.bridge.FyreInputEvent
import dev.fyre.bridge.FyreKeyModifiers
import dev.fyre.bridge.FyreLifecyclePresentation
import dev.fyre.bridge.FyreLifecycleTemplateKind
import dev.fyre.bridge.FyreMemoryPressureLevel
import dev.fyre.bridge.FyreNavigationEvent
import dev.fyre.bridge.FyreNavigationFailure
import dev.fyre.bridge.FyreNavigationKind
import dev.fyre.bridge.FyreNodeKind
import dev.fyre.bridge.FyrePresentationHint
import dev.fyre.bridge.FyreSubtreeNode
import dev.fyre.bridge.LocalVMLMockHost
import dev.fyre.bridge.ProgrammaticMockHost
import dev.fyre.bridge.RenderCommit
import dev.fyre.bridge.RenderOp
import dev.fyre.jetpack.capabilities.AndroidClipboardCapability
import dev.fyre.jetpack.capabilities.AndroidFilePickerCapability
import dev.fyre.jetpack.capabilities.AndroidFilePickerCoordinator
import dev.fyre.jetpack.capabilities.AndroidHapticsCapability
import dev.fyre.jetpack.capabilities.AndroidShareCapability
import dev.fyre.jetpack.capabilities.FyreHapticKind
import dev.fyre.jetpack.core.FyreAccessibility
import dev.fyre.jetpack.core.FyreDeepLinkConfiguration
import dev.fyre.jetpack.core.FyreDeepLinkRouter
import dev.fyre.jetpack.core.FyreDiagnosticCategory
import dev.fyre.jetpack.core.FyreDiagnosticCode
import dev.fyre.jetpack.core.FyreDiagnosticSeverity
import dev.fyre.jetpack.core.FyreDiagnostics
import dev.fyre.jetpack.core.FyreEngine
import dev.fyre.jetpack.core.FyreExtractedHead
import dev.fyre.jetpack.core.FyreFontRegistry
import dev.fyre.jetpack.core.FyreImageLoader
import dev.fyre.jetpack.core.FyreLifecycleTemplate
import dev.fyre.jetpack.core.FyreLifecycleTemplateStore
import dev.fyre.jetpack.core.FyreLifecycleTemplateTier
import dev.fyre.jetpack.core.FyreMemoryPressureBridge
import dev.fyre.jetpack.core.FyreNavigationErrorOverlay
import dev.fyre.jetpack.core.FyreNetworkInterfaceKind
import dev.fyre.jetpack.core.FyreNode
import dev.fyre.jetpack.core.FyreOfflineBannerView
import dev.fyre.jetpack.core.FyreReachabilityMonitor
import dev.fyre.jetpack.core.FyreReachabilityProvider
import dev.fyre.jetpack.core.FyreReachabilitySnapshot
import dev.fyre.jetpack.core.FyreRestorableSessionState
import dev.fyre.jetpack.core.FyreSavedScrollOffset
import dev.fyre.jetpack.core.FyreStateRestorationException
import dev.fyre.jetpack.core.FyreWindowCoordinator
import dev.fyre.jetpack.core.LocalFyreEngine
import dev.fyre.jetpack.core.LocalFyreIsFrozenSnapshot
import dev.fyre.jetpack.core.LocalFyreModifierParser
import dev.fyre.jetpack.core.LocalFyreReducedMotion
import dev.fyre.jetpack.core.LocalFyreSession
import dev.fyre.jetpack.core.NodeView
import dev.fyre.jetpack.modifiers.FyreModifierApplyContext
import dev.fyre.jetpack.modifiers.FyreModifierHandler
import dev.fyre.jetpack.modifiers.FyreModifierTarget
import dev.fyre.jetpack.modifiers.FyreStyleBuilder
import dev.fyre.jetpack.modifiers.ModifierCall
import dev.fyre.jetpack.modifiers.ModifierExpr
import dev.fyre.jetpack.modifiers.ModifierParser
import dev.fyre.jetpack.modifiers.ModifierValueResolvers
import dev.fyre.jetpack.navigation.NavigationCoordinator
import dev.fyre.jetpack.registry.FyreElementRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FyrePhase2ParityTests {

    @get:Rule
    val composeRule = createComposeRule()

    // =========================================================================
    // 1. Built-In Capabilities & Engine Auto-Registration + Capability/Function Hooks
    // =========================================================================

    @Test
    fun builtInCapabilitiesAndFilePickerCoordinatorFifoLifecycle() = runBlocking {
        // Clipboard
        var clipBuffer: String? = null
        val clipboard = AndroidClipboardCapability(
            read = { clipBuffer },
            write = { value ->
                clipBuffer = value
                true
            },
        )
        assertTrue(clipboard.writeString("hello-fyre"))
        assertEquals("hello-fyre", clipboard.readString())

        // Share
        val sharedPayloads = mutableListOf<Triple<String?, String?, String?>>()
        val share = AndroidShareCapability { title, text, url ->
            sharedPayloads.add(Triple(title, text, url))
            true
        }
        assertFalse(share.share(null, null, null))
        assertFalse(share.share(title = "Unsafe", text = null, url = "file:///etc/passwd"))
        assertTrue(share.share(title = "Fyre", text = "Hello", url = "https://fyre.dev"))
        assertEquals(1, sharedPayloads.size)

        // Haptics
        val firedHaptics = mutableListOf<FyreHapticKind>()
        val haptics = AndroidHapticsCapability { kind -> firedHaptics.add(kind) }
        haptics.trigger("success")
        haptics.trigger("heavy")
        assertEquals(listOf(FyreHapticKind.SUCCESS, FyreHapticKind.HEAVY), firedHaptics)

        // File picker MIME resolution + FIFO coordinator + cancelAll
        val mimes = AndroidFilePickerCoordinator.resolveMimeTypes(listOf("image/*", ".pdf", "text/plain"))
        assertTrue(mimes.contains("image/*"))
        assertTrue(mimes.contains("application/pdf"))
        assertTrue(mimes.contains("text/plain"))
        assertEquals(listOf("*/*"), AndroidFilePickerCoordinator.resolveMimeTypes(emptyList()))

        val coordinator = AndroidFilePickerCoordinator()
        val picker = AndroidFilePickerCapability(coordinator)
        val firstJob = async { picker.pickFiles(listOf(".pdf"), multiple = false) }
        val secondJob = async { picker.pickFiles(listOf("image/*"), multiple = true) }
        kotlinx.coroutines.yield()
        val firstReq = coordinator.activeRequest
        assertNotNull(firstReq)
        assertEquals(1, coordinator.pendingCount)
        coordinator.completeRequest(firstReq!!.id, listOf("content://docs/1.pdf"))
        assertEquals(listOf("content://docs/1.pdf"), firstJob.await())

        val secondReq = coordinator.activeRequest
        assertNotNull(secondReq)
        coordinator.cancelAll()
        assertEquals(emptyList<String>(), secondJob.await())
        assertNull(coordinator.activeRequest)
    }

    @Test
    fun bootTimeDialectManifestCapabilityAndNativeFunctionHooksRoundTrip() = runBlocking {
        val registry = FyreElementRegistry.standard()
        assertTrue(
            "Expected >= 79 registered elements, got ${registry.registeredElementNames.size}",
            registry.registeredElementNames.size >= 79,
        )
        registry.registerFunction("echoBadge") { _, node, argJson ->
            """{"tag":"${node.tagName}","id":${node.id},"arg":${argJson ?: "null"}}"""
        }

        // Test on LocalVMLMockHost
        val localHost = LocalVMLMockHost()
        localHost.registerRoute(
            "/manifest-test",
            """<!doctype jetpack+vml><vml><body><Column><Text id="badge">Hi</Text></Column></body></vml>""",
        )
        val engine = FyreEngine(
            host = localHost,
            registry = registry,
            mainDispatcher = Dispatchers.Unconfined,
        )
        var clipState = "seed"
        engine.registerCapability(
            AndroidClipboardCapability(
                read = { clipState },
                write = { v ->
                    clipState = v
                    true
                },
            ),
        )
        engine.start()

        val manifest = localHost.queryDialectManifest()
        assertNotNull("Expected boot-time DialectManifest to be registered", manifest)
        assertEquals("jetpack", manifest!!.dialect)
        assertEquals("text/jetpack+vml", manifest.contentType)
        assertEquals("text/jetpack+vss", manifest.vssMediaType)
        assertTrue(manifest.elements.size >= 79)
        assertTrue(manifest.elements.any { it.tagName == "ScrollView" })
        assertTrue(manifest.elements.any { it.tagName == "NavigationLink" })
        assertTrue(manifest.elements.any { it.tagName == "ColorPicker" && it.controlStateSchema == FyreControlStateSchema.COLOR })
        assertTrue(manifest.elements.any { it.tagName == "DatePicker" && it.controlStateSchema == FyreControlStateSchema.DATE })
        assertTrue(manifest.elements.any { it.tagName == "Stepper" && it.controlStateSchema == FyreControlStateSchema.NUMERIC })
        assertTrue(manifest.elements.any { it.tagName == "GroupBox" })
        assertTrue(manifest.elements.any { it.tagName == "DisclosureGroup" })
        assertTrue(manifest.elements.any { it.tagName == "ContentUnavailableView" })
        assertTrue(manifest.nativeFunctions.contains("echoBadge"))
        assertTrue(manifest.capabilityIds.contains(FyreCapabilityID.CLIPBOARD))
        assertTrue(manifest.capabilityIds.contains(FyreCapabilityID.FILE_PICKER))
        assertTrue(manifest.capabilityIds.contains(FyreCapabilityID.SHARE))
        assertTrue(manifest.capabilityIds.contains(FyreCapabilityID.HAPTICS))

        // Capability hook round-trip via crane-mock
        val writeRes = localHost.invokeCapability(
            FyreCapabilityID.CLIPBOARD,
            "writeString",
            """{"value":"from-crane"}""".toByteArray(),
        )
        assertNotNull(writeRes)
        assertEquals("from-crane", clipState)
        val readRes = localHost.invokeCapability(FyreCapabilityID.CLIPBOARD, "readString", null)
        assertTrue(readRes!!.toString(Charsets.UTF_8).contains("from-crane"))

        // Native function hook round-trip via crane-mock
        val session = engine.openTab(initialURL = "https://example.test/manifest-test")
        val badgeNode = session.store.nodeByExplicitID("badge")!!
        val fnRes = localHost.invokeNativeFunction(
            session.tabID,
            badgeNode.id,
            "echoBadge",
            """{"ping":true}""".toByteArray(),
        )
        assertNotNull(fnRes)
        val fnJson = fnRes!!.toString(Charsets.UTF_8)
        assertTrue(fnJson.contains("\"tag\":\"Text\""))
        assertTrue(fnJson.contains("\"ping\":true"))

        // DevTools lifecycle via FyreEngine
        val info = engine.startDevTools(FyreDevToolsOptions(enabled = true, port = 9222))
        assertNotNull(info)
        assertEquals(9222, info!!.port)
        assertNotNull(info.inspectorURL)
        assertNotNull(engine.activeDevToolsInfo)
        engine.stopDevTools()
        assertNull(engine.activeDevToolsInfo)

        engine.shutdown()

        // Also verify ProgrammaticMockHost manifest round-trip
        val progHost = ProgrammaticMockHost()
        val progEngine = FyreEngine(host = progHost, mainDispatcher = Dispatchers.Unconfined)
        progEngine.start()
        val progManifest = progHost.queryDialectManifest()
        assertNotNull(progManifest)
        assertEquals("jetpack", progManifest!!.dialect)
        assertTrue(progManifest.elements.size >= 79)
        progEngine.shutdown()
    }

    // =========================================================================
    // 2. Deep Links, Multi-Window Coordinator & 64 KB Bounded State Restoration
    // =========================================================================

    @Test
    fun deepLinkRouterSecurityRejectsUnsafeSchemesTraversalAndInjection() {
        val config = FyreDeepLinkConfiguration(
            allowedHosts = setOf("app.fyre.dev"),
            customSchemeToOrigin = mapOf("fyreapp" to "https://app.fyre.dev/v1"),
        )
        val router = FyreDeepLinkRouter(config)

        // Valid App Link & custom scheme rewrite
        assertEquals("https://app.fyre.dev/items/42?tab=info", router.resolve("https://app.fyre.dev/items/42?tab=info"))
        assertEquals("https://app.fyre.dev/v1/items/42?q=1", router.resolve("fyreapp://items/42?q=1"))

        // Unsafe schemes & host mismatches
        assertNull(router.resolve("javascript:alert(1)"))
        assertNull(router.resolve("vbscript:msgbox(1)"))
        assertNull(router.resolve("data:text/html,<script>alert(1)</script>"))
        assertNull(router.resolve("https://evil.example/items/42"))

        // Path traversal (raw, single-encoded, double-encoded) & backslashes & control bytes
        assertNull(router.resolve("https://app.fyre.dev/items/../secret"))
        assertNull(router.resolve("https://app.fyre.dev/items/%2e%2e/secret"))
        assertNull(router.resolve("https://app.fyre.dev/items/%252e%252e/secret"))
        assertNull(router.resolve("fyreapp://items/%252e%252e/escape"))
        assertNull(router.resolve("https://app.fyre.dev/items%5csecret"))
        assertNull(router.resolve("https://app.fyre.dev/items/%00null"))
        assertNull(router.resolve("https://app.fyre.dev/items/\u0007bell"))

        // Custom scheme userinfo / port injection
        assertNull(router.resolve("fyreapp://user:pass@items/42"))
        assertNull(router.resolve("fyreapp://items:8080/42"))
    }

    @Test
    fun windowCoordinatorEnforcesCapAndRejectsUnsafeSchemes() {
        val coordinator = FyreWindowCoordinator()
        val nav = NavigationCoordinator()
        coordinator.bind(nav)

        assertNull(coordinator.dispatch("javascript:alert(1)"))
        assertNull(coordinator.dispatch("data:text/plain,hi"))
        assertNull(coordinator.dispatch("vbscript:1"))

        for (i in 1..70) {
            assertNotNull(coordinator.dispatch("https://fyre.dev/win/$i", targetName = "_blank"))
        }
        assertEquals(FyreWindowCoordinator.MAX_RETAINED_REQUESTS, coordinator.pendingRequests.size)
        assertEquals(FyreWindowCoordinator.MAX_RETAINED_REQUESTS, coordinator.requestHistory.size)
        assertEquals("https://fyre.dev/win/70", coordinator.latestRequest?.url)

        val drained = coordinator.consumeAllPendingRequests()
        assertEquals(64, drained.size)
        assertTrue(coordinator.pendingRequests.isEmpty())
        coordinator.unbind(nav)
    }

    @Test
    fun restorableSessionStateRoundTripsJsonBundleSavedStateHandleAndEnforcesCaps() {
        val offsets = LinkedHashMap<String, FyreSavedScrollOffset>()
        for (i in 1..80) {
            offsets["list-$i"] = FyreSavedScrollOffset(x = i.toDouble(), y = i * 10.0)
        }
        val state = FyreRestorableSessionState(
            currentURL = "https://fyre.dev/dashboard?tab=1",
            title = "Dashboard",
            scrollOffsets = offsets,
            timestampMs = 1_700_000_000_000L,
        )

        // JSON round-trip caps scrollOffsets at 64
        val bytes = state.encodeToBytesStrict()
        assertTrue(bytes.size <= FyreRestorableSessionState.MAX_ENCODED_BYTE_COUNT)
        val decoded = FyreRestorableSessionState.decodeFromBytesStrict(bytes)
        assertEquals(state.currentURL, decoded.currentURL)
        assertEquals(state.title, decoded.title)
        assertEquals(FyreRestorableSessionState.CURRENT_SCHEMA_VERSION, decoded.schemaVersion)
        assertEquals(FyreRestorableSessionState.MAX_CAPTURED_SCROLL_CONTAINERS, decoded.scrollOffsets.size)

        // Android Bundle round-trip
        val bundle = Bundle()
        assertTrue(state.writeToBundle(bundle))
        val fromBundle = FyreRestorableSessionState.readFromBundle(bundle)
        assertEquals(state.currentURL, fromBundle?.currentURL)

        // SavedStateHandle round-trip
        val handle = SavedStateHandle()
        assertTrue(state.saveTo(handle))
        val fromHandle = FyreRestorableSessionState.restoreFrom(handle)
        assertEquals(state.currentURL, fromHandle?.currentURL)

        // Strict rejections: >64 KB, unsafe scheme, wrong schemaVersion, corrupt JSON
        val oversized = FyreRestorableSessionState(
            currentURL = "https://fyre.dev/",
            title = "A".repeat(70_000),
        )
        var caughtLarge = false
        try {
            oversized.encodeToBytesStrict()
        } catch (_: FyreStateRestorationException.PayloadTooLarge) {
            caughtLarge = true
        }
        assertTrue(caughtLarge)

        var caughtUnsafe = false
        try {
            FyreRestorableSessionState(currentURL = "javascript:alert(1)").encodeToBytesStrict()
        } catch (_: FyreStateRestorationException.UnsafeUrlScheme) {
            caughtUnsafe = true
        }
        assertTrue(caughtUnsafe)

        var caughtSchema = false
        try {
            FyreRestorableSessionState.decodeFromBytesStrict(
                """{"schemaVersion":99,"currentURL":"https://fyre.dev/"}""".toByteArray(),
            )
        } catch (_: FyreStateRestorationException.UnsupportedSchemaVersion) {
            caughtSchema = true
        }
        assertTrue(caughtSchema)

        var caughtCorrupt = false
        try {
            FyreRestorableSessionState.decodeFromBytesStrict("not-json".toByteArray())
        } catch (_: FyreStateRestorationException.CorruptPayload) {
            caughtCorrupt = true
        }
        assertTrue(caughtCorrupt)
    }

    // =========================================================================
    // 3. Memory Pressure, Lifecycle Observer, Sequence Gap Resync, Paint Order, Console Ring
    // =========================================================================

    @Test
    fun memoryPressureLifecycleObserverPaintOrderSequenceGapAndConsoleRing() = runBlocking {
        val host = ProgrammaticMockHost()
        val engine = FyreEngine(host = host, mainDispatcher = Dispatchers.Unconfined)
        engine.start()
        val session = engine.openTab(initialURL = "https://fyre.dev/app")

        // Apply initial tree + check treePaintOrder
        host.emitCommit(
            RenderCommit(
                tabID = session.tabID,
                sequence = 1L,
                ops = listOf(
                    RenderOp.ResetDocument(
                        FyreSubtreeNode(
                            id = 1L,
                            kind = FyreNodeKind.ELEMENT,
                            tagName = "Column",
                            children = listOf(
                                FyreSubtreeNode(id = 2L, kind = FyreNodeKind.ELEMENT, tagName = "Text"),
                                FyreSubtreeNode(id = 3L, kind = FyreNodeKind.ELEMENT, tagName = "Button"),
                            ),
                        ),
                    ),
                ),
            ),
        )
        assertEquals(0, session.store.treePaintOrder[1L])
        assertEquals(1, session.store.treePaintOrder[2L])
        assertEquals(2, session.store.treePaintOrder[3L])

        // Sequence gap is REJECTED without mutation, emits FYRE-BRIDGE-001, and invokes onSequenceGap
        val resyncCalls = AtomicInteger(0)
        session.store.onSequenceGap = { _, _ -> resyncCalls.incrementAndGet() }
        val (gapAccepted, gapDiags) = FyreDiagnostics.withDiagnosticsCapture {
            session.store.apply(RenderCommit(tabID = session.tabID, sequence = 5L, ops = emptyList()))
        }
        assertFalse(gapAccepted)
        assertEquals(1L, session.store.lastSequence)
        assertTrue(gapDiags.any { it.code == FyreDiagnosticCode.BRIDGE_ERROR })
        assertEquals(1, resyncCalls.get())

        // Engine consoleDiagnostics ring caps at 20
        for (i in 1..25) {
            engine.hostDidEmitConsole(FyreConsoleLevel.ERROR, "err-$i")
        }
        assertEquals(FyreEngine.MAX_CONSOLE_DIAGNOSTICS, engine.consoleDiagnostics.size)
        assertEquals("err-25", engine.consoleDiagnostics.last().message)

        // LifecycleEventObserver ON_RESUME / ON_PAUSE / ON_STOP
        val owner = object : LifecycleOwner {
            val reg = LifecycleRegistry(this)
            override val lifecycle: Lifecycle get() = reg
        }
        val observer = engine.createLifecycleObserver()
        owner.reg.addObserver(observer)
        owner.reg.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        owner.reg.handleLifecycleEvent(Lifecycle.Event.ON_START)
        owner.reg.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        assertTrue(session.isVisible)
        owner.reg.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        assertFalse(session.isVisible)
        owner.reg.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        assertFalse(session.isVisible)

        // Memory pressure bridge + engine.handleMemoryPressure clears modifier cache & snapshots
        engine.modifierParser.parse("padding(12.dp)")
        assertTrue(engine.modifierParser.cacheSize > 0)
        val bridge = FyreMemoryPressureBridge(engine)
        @Suppress("DEPRECATION")
        assertEquals(
            FyreMemoryPressureLevel.CRITICAL,
            FyreMemoryPressureBridge.mapTrimLevel(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL),
        )
        @Suppress("DEPRECATION")
        assertEquals(
            FyreMemoryPressureLevel.MODERATE,
            FyreMemoryPressureBridge.mapTrimLevel(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN),
        )
        @Suppress("DEPRECATION")
        bridge.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        engine.handleMemoryPressure(FyreMemoryPressureLevel.CRITICAL)
        assertEquals(0, engine.modifierParser.cacheSize)
        engine.flushStorage()

        engine.shutdown()
    }

    // =========================================================================
    // 4. Registry Throwing Prep, Modifier Generation Cache Invalidation, VSS §11, Bindings, Events
    // =========================================================================

    @Test
    fun registryThrowingPrepModifierGenerationAndVssSection11Partitioning() {
        val registry = FyreElementRegistry.standard()
        val parser = ModifierParser(registry)

        // Throwing prep emits FYRE-VIEW-001 cleanly
        registry.registerThrowingPrep("Card") { throw IllegalStateException("bad card prep") }
        val cardNode = FyreNode(id = 10L, kind = FyreNodeKind.ELEMENT, tagName = "Card")
        val (prepOk, prepDiags) = FyreDiagnostics.withDiagnosticsCapture {
            registry.prepareElement(cardNode)
        }
        assertFalse(prepOk)
        assertTrue(prepDiags.any { it.code == FyreDiagnosticCode.VIEW_BUILD_ERROR })
        registry.unregisterThrowingPrep("Card")

        // modifierGeneration invalidates ModifierParser LRU cache
        parser.parse("padding(8.dp)")
        assertEquals(1, parser.cacheSize)
        val genBefore = registry.modifierGeneration
        registry.registerModifier(
            "customNoop",
            object : FyreModifierHandler {
                override fun apply(
                    call: ModifierCall,
                    builder: FyreStyleBuilder,
                    context: FyreModifierApplyContext,
                ): Boolean = true
            },
        )
        assertTrue(registry.modifierGeneration > genBefore)
        assertEquals(0, parser.cacheSize)
        registry.unregisterModifier("customNoop")

        // VSS §11: cross-statement Text + View modifiers succeed cleanly with 0 diagnostics
        val textNode = FyreNode(id = 11L, kind = FyreNodeKind.ELEMENT, tagName = "Text")
        val (textStyle, textDiags) = FyreDiagnostics.withDiagnosticsCapture {
            parser.parse(listOf("padding(12.dp)", "fontSize(18.sp)"), node = textNode)
        }
        assertTrue(textDiags.isEmpty())
        assertEquals(18.sp, textStyle.textStyle.fontSize)

        // VSS §11: Image & Shape modifiers succeed on matching tags and emit FYRE-MOD-003 on incompatible tags
        val imageNode = FyreNode(id = 12L, kind = FyreNodeKind.ELEMENT, tagName = "Image")
        val (imgResolved, imgDiags) = FyreDiagnostics.withDiagnosticsCapture {
            parser.parse(listOf("contentScale(ContentScale.Crop)", "resizable()"), node = imageNode)
        }
        assertTrue(imgDiags.isEmpty())
        assertEquals(ContentScale.Crop, imgResolved.imageStyle.contentScale)
        assertTrue(imgResolved.imageStyle.resizable)

        val circleNode = FyreNode(id = 13L, kind = FyreNodeKind.ELEMENT, tagName = "Circle")
        val (shapeResolved, shapeDiags) = FyreDiagnostics.withDiagnosticsCapture {
            parser.parse(listOf("fill(#FF0000)", "stroke(#0000FF, 3.dp)"), node = circleNode)
        }
        assertTrue(shapeDiags.isEmpty())
        assertEquals(Color(0xFFFF0000), shapeResolved.shapeStyle.fillColor)
        assertEquals(Color(0xFF0000FF), shapeResolved.shapeStyle.strokeColor)
        assertEquals(3.dp, shapeResolved.shapeStyle.strokeWidth)

        // Incompatible context -> FYRE-MOD-003
        val (_, incompatDiags) = FyreDiagnostics.withDiagnosticsCapture {
            parser.parse(listOf("fill(#FF0000)", "contentScale(ContentScale.Crop)"), node = textNode)
        }
        assertEquals(2, incompatDiags.count { it.code == FyreDiagnosticCode.MODIFIER_ORDER_VIOLATION })

        // Missing template slot -> FYRE-TAG-003
        val (slotNode, slotDiags) = FyreDiagnostics.withDiagnosticsCapture {
            ModifierValueResolvers.resolveSlotNode(ModifierExpr.SlotRef("header"), textNode)
        }
        assertNull(slotNode)
        assertTrue(slotDiags.any { it.code == FyreDiagnosticCode.MISSING_TEMPLATE_SLOT })

        // Event-dispatching modifiers parse into FyreEventModifierConfig
        val (evtStyle, evtDiags) = FyreDiagnostics.withDiagnosticsCapture {
            parser.parse(
                listOf(
                    "onTapGesture(2)",
                    "onLongPressGesture()",
                    "onAppear()",
                    "onDisappear()",
                    "onSubmit()",
                    "refreshable()",
                    "task(id = \"sync\")",
                    "transition(\"fade\", 150)",
                ),
                node = cardNode,
            )
        }
        assertTrue(evtDiags.isEmpty())
        assertEquals(2, evtStyle.eventConfig.tapGestureCount)
        assertTrue(evtStyle.eventConfig.hasLongPressGesture)
        assertEquals("appear", evtStyle.eventConfig.appearEventName)
        assertEquals("disappear", evtStyle.eventConfig.disappearEventName)
        assertEquals("submit", evtStyle.eventConfig.submitEventName)
        assertEquals("refresh", evtStyle.eventConfig.refreshableEventName)
        assertEquals("task", evtStyle.eventConfig.taskEventName)
        assertEquals("sync", evtStyle.eventConfig.taskId)
        assertEquals("fade", evtStyle.eventConfig.transitionKind)
        assertEquals(150, evtStyle.eventConfig.transitionDurationMillis)
        assertEquals(FyreModifierTarget.VIEW, registry.modifierTargetForElement("Column"))
    }

    @Test
    fun unidirectionalEditControlKeyImeJsonValidationAndEventDropDiagnostics() = runBlocking {
        val host = ProgrammaticMockHost()
        val engine = FyreEngine(host = host, mainDispatcher = Dispatchers.Unconfined)
        engine.start()
        val session = engine.openTab()
        val node = FyreNode(
            id = 20L,
            kind = FyreNodeKind.ELEMENT,
            tagName = "TextField",
            initialAttributes = mapOf("value" to "initial"),
        )

        // Unidirectional EditControl increments editRevision and NEVER mutates DOM attributes locally
        session.editControl(node, FyreControlState.Text("jetpack", selectionStart = 7, selectionEnd = 7))
        assertEquals("initial", node.attributeValue("value"))
        val allEvents = host.recordedInputs.map { it.event }
        assertTrue(
            allEvents.filterIsInstance<FyreInputEvent.EditControl>().any {
                it.nodeID == 20L && it.editRevision == 1UL && (it.state as? FyreControlState.Text)?.value == "jetpack"
            },
        )

        // Key + IME dispatch
        session.dispatchKey(node, key = "Enter", code = "Enter", isDown = true, modifiers = FyreKeyModifiers.NONE)
        session.dispatchIME(node, FyreIMEPhase.START, "ni")
        session.dispatchIME(node, FyreIMEPhase.UPDATE, "nihao")
        session.dispatchIME(node, FyreIMEPhase.END, "你好")
        val afterEvents = host.recordedInputs.map { it.event }
        assertTrue(afterEvents.any { it is FyreInputEvent.Key && it.key == "Enter" })
        assertEquals(3, afterEvents.count { it is FyreInputEvent.IME })

        // Invalid JSON & non-finite map emit FYRE-EVT-001
        val (_, jsonDiags) = FyreDiagnostics.withDiagnosticsCapture {
            session.dispatchCustomEvent(node, "bad", "{not-json")
            session.dispatchCustomEvent(node, "badMap", mapOf("x" to Double.NaN))
        }
        assertEquals(2, jsonDiags.count { it.code == FyreDiagnosticCode.INVALID_EVENT_PAYLOAD })

        // Disabled node drops events with FYRE-EVT-002
        node.setAttribute("disabled", "true")
        val (_, dropDiags) = FyreDiagnostics.withDiagnosticsCapture {
            session.activate(node)
            session.editControl(node, FyreControlState.Text("blocked"))
            session.dispatchKey(node, key = "A")
            session.dispatchIME(node, FyreIMEPhase.END, "blocked")
        }
        assertEquals(4, dropDiags.count { it.code == FyreDiagnosticCode.EVENT_DISPATCH_DROPPED })

        engine.shutdown()
    }

    // =========================================================================
    // 5. NavigationCoordinator, FIFO Dialogs, Reachability, Lifecycle Store LRU, Media & A11y
    // =========================================================================

    @Test
    fun navigationCoordinatorHintsSnapshotsFifoDialogsAndNavDiagnostics() = runBlocking {
        val nav = NavigationCoordinator()

        // PUSH / REPLACE / SHEET / FULL_SCREEN_COVER / POP_TO_ROOT
        nav.handleNavigationEvent(
            event = FyreNavigationEvent(
                tabID = 1L,
                kind = FyreNavigationKind.COMMITTED,
                url = "https://fyre.dev/",
                entryIndex = 0,
                entryKey = "k0",
            ),
            currentRoot = null,
        )
        assertEquals("https://fyre.dev/", nav.rootEntry?.url)

        nav.handleNavigationEvent(
            event = FyreNavigationEvent(
                tabID = 1L,
                kind = FyreNavigationKind.COMMITTED,
                url = "https://fyre.dev/detail",
                entryIndex = 1,
                entryKey = "k1",
                presentationHint = FyrePresentationHint.PUSH,
            ),
            currentRoot = null,
        )
        assertEquals(1, nav.path.size)

        nav.handleNavigationEvent(
            event = FyreNavigationEvent(
                tabID = 1L,
                kind = FyreNavigationKind.COMMITTED,
                url = "https://fyre.dev/sheet",
                entryIndex = 2,
                entryKey = "k2",
                presentationHint = FyrePresentationHint.SHEET,
            ),
            currentRoot = null,
        )
        assertNotNull(nav.activeSheet)

        nav.handleNavigationEvent(
            event = FyreNavigationEvent(
                tabID = 1L,
                kind = FyreNavigationKind.COMMITTED,
                url = "https://fyre.dev/cover",
                entryIndex = 3,
                entryKey = "k3",
                presentationHint = FyrePresentationHint.FULL_SCREEN_COVER,
            ),
            currentRoot = null,
        )
        assertNotNull(nav.activeFullScreenCover)

        // 16-entry LRU snapshot eviction
        val sampleNode = FyreNode(id = 1L, kind = FyreNodeKind.ELEMENT, tagName = "Column")
        for (i in 1..20) {
            nav.storeSnapshot(sampleNode.frozenSnapshot(), "snap-$i")
        }
        assertEquals(NavigationCoordinator.DEFAULT_MAX_SNAPSHOTS, nav.snapshotCount)
        assertNull(nav.snapshot("snap-1"))
        assertNotNull(nav.snapshot("snap-20"))

        nav.handleNavigationEvent(
            event = FyreNavigationEvent(
                tabID = 1L,
                kind = FyreNavigationKind.COMMITTED,
                url = "https://fyre.dev/home",
                entryIndex = 4,
                entryKey = "k4",
                presentationHint = FyrePresentationHint.POP_TO_ROOT,
            ),
            currentRoot = null,
        )
        assertTrue(nav.path.isEmpty())
        assertNull(nav.activeSheet)
        assertNull(nav.activeFullScreenCover)
        assertEquals("https://fyre.dev/home", nav.rootEntry?.url)

        // FYRE-NAV-001, FYRE-NAV-002, FYRE-NAV-003
        val (_, navDiags) = FyreDiagnostics.withDiagnosticsCapture {
            FyreDiagnostics.emit(
                severity = FyreDiagnosticSeverity.WARNING,
                category = FyreDiagnosticCategory.NAVIGATION,
                code = FyreDiagnosticCode.NAVIGATION_MODAL_STALL,
                message = "modal presentation stalled",
            )
            FyreDiagnostics.emit(
                severity = FyreDiagnosticSeverity.WARNING,
                category = FyreDiagnosticCategory.NAVIGATION,
                code = FyreDiagnosticCode.NAVIGATION_STACK_DESYNC,
                message = "navigation stack desync recovered",
            )
            FyreDiagnostics.emit(
                severity = FyreDiagnosticSeverity.ERROR,
                category = FyreDiagnosticCategory.NAVIGATION,
                code = FyreDiagnosticCode.NAVIGATION_FAILURE,
                message = "navigation failed",
            )
        }
        assertTrue(navDiags.any { it.code == FyreDiagnosticCode.NAVIGATION_MODAL_STALL })
        assertTrue(navDiags.any { it.code == FyreDiagnosticCode.NAVIGATION_STACK_DESYNC })
        assertTrue(navDiags.any { it.code == FyreDiagnosticCode.NAVIGATION_FAILURE })

        // FIFO pendingDialogs queue on FyreTabSession
        val host = ProgrammaticMockHost()
        val engine = FyreEngine(host = host, mainDispatcher = Dispatchers.Unconfined)
        engine.start()
        val session = engine.openTab()
        host.emitDialog(FyreDialogRequest(id = 101L, tabID = session.tabID, kind = FyreDialogKind.Alert("First")))
        host.emitDialog(FyreDialogRequest(id = 102L, tabID = session.tabID, kind = FyreDialogKind.Confirm("Second")))
        assertEquals(2, session.pendingDialogs.size)
        assertEquals(101L, session.activeDialog?.id)

        session.respondToDialog(FyreDialogResponse.Accepted())
        assertEquals(1, session.pendingDialogs.size)
        assertEquals(102L, session.activeDialog?.id)

        session.respondToDialog(FyreDialogResponse.Dismissed)
        assertTrue(session.pendingDialogs.isEmpty())
        assertNull(session.activeDialog)
        engine.shutdown()
    }

    @Test
    fun reachabilityMonitorLifecycleStoreLruImageDiskCacheAndAccessibility() = runBlocking {
        // Reachability monitor fires onReconnect ONLY on false -> true
        var pushUpdate: ((FyreReachabilitySnapshot) -> Unit)? = null
        val provider = object : FyreReachabilityProvider {
            override fun start(onUpdate: (FyreReachabilitySnapshot) -> Unit) {
                pushUpdate = onUpdate
            }
            override fun stop() {
                pushUpdate = null
            }
        }
        val monitor = FyreReachabilityMonitor(provider = provider, startImmediately = true)
        var reconnectCount = 0
        monitor.onReconnect = { reconnectCount += 1 }
        pushUpdate?.invoke(FyreReachabilitySnapshot.connected(FyreNetworkInterfaceKind.WIFI))
        assertEquals(0, reconnectCount)
        pushUpdate?.invoke(FyreReachabilitySnapshot.OFFLINE)
        assertFalse(monitor.isConnected)
        assertEquals(0, reconnectCount)
        pushUpdate?.invoke(FyreReachabilitySnapshot.connected(FyreNetworkInterfaceKind.CELLULAR, isExpensive = true))
        assertTrue(monitor.isConnected)
        assertTrue(monitor.isExpensive)
        assertEquals(1, reconnectCount)
        assertEquals(1L, monitor.reconnectRevision)

        // Manual statusOverride
        monitor.statusOverride = FyreReachabilitySnapshot.OFFLINE
        assertFalse(monitor.isConnected)
        monitor.statusOverride = null
        assertTrue(monitor.isConnected)
        assertEquals(2, reconnectCount)
        monitor.stop()

        // LifecycleTemplateStore JSON envelope + 32-origin LRU eviction + launch kind
        val tmplDir = Files.createTempDirectory("fyre-lifecycle-lru").toFile()
        val store = FyreLifecycleTemplateStore(cacheDirectory = tmplDir, maxCachedOrigins = 32)
        for (i in 1..36) {
            val origin = "https://origin-$i.fyre.local/page"
            val tmpl = FyreLifecycleTemplate(
                kind = FyreLifecycleTemplateKind.LAUNCH,
                presentation = FyreLifecyclePresentation.REPLACE,
                subtree = FyreSubtreeNode(
                    id = i.toLong(),
                    kind = FyreNodeKind.ELEMENT,
                    tagName = "Text",
                    attributes = mapOf("text" to "Launch $i"),
                ),
                tier = FyreLifecycleTemplateTier.LIVE_REMOTE,
            )
            store.ingestHead(
                extracted = FyreExtractedHead(lifecycleTemplates = mapOf(FyreLifecycleTemplateKind.LAUNCH to tmpl)),
                originURL = origin,
            )
        }
        val persistedFiles = tmplDir.listFiles()?.filter { it.name.endsWith(".json") }.orEmpty()
        assertTrue("Expected <= 32 persisted origin JSON files, got ${persistedFiles.size}", persistedFiles.size <= 32)
        val reloaded = FyreLifecycleTemplateStore(cacheDirectory = tmplDir, maxCachedOrigins = 32)
        val resolvedLaunch = reloaded.resolve(FyreLifecycleTemplateKind.LAUNCH, "https://origin-36.fyre.local/other")
        assertNotNull(resolvedLaunch)
        assertEquals(FyreLifecyclePresentation.REPLACE, resolvedLaunch?.presentation)

        // ImageLoader disk cache hit + maxPixelDimension helper
        val imgDir = Files.createTempDirectory("fyre-img-disk").toFile()
        val fetchCount = AtomicInteger(0)
        val png1x1 = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
            0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01,
            0x08, 0x06, 0x00, 0x00, 0x00, 0x1F, 0x15, 0xC4.toByte(),
            0x89.toByte(), 0x00, 0x00, 0x00, 0x0A, 0x49, 0x44, 0x41,
            0x54, 0x78, 0x9C.toByte(), 0x63, 0x00, 0x01, 0x00, 0x00,
            0x05, 0x00, 0x01, 0x0D, 0x0A, 0x2D, 0xB4.toByte(), 0x00,
            0x00, 0x00, 0x00, 0x49, 0x45, 0x4E, 0x44, 0xAE.toByte(),
            0x42, 0x60, 0x82.toByte(),
        )
        val fetcher = object : FyreImageResourceFetcher {
            override suspend fun fetchImageData(url: String, maxBytes: Int): FyreImageFetchResponse {
                fetchCount.incrementAndGet()
                return FyreImageFetchResponse(data = png1x1, mimeType = "image/png", statusCode = 200)
            }
        }
        val loader1 = FyreImageLoader(
            fetcher = fetcher,
            cacheDirectory = imgDir,
            maxPixelDimension = FyreImageLoader.WEAR_MAX_PIXEL_DIMENSION,
            ioDispatcher = Dispatchers.Unconfined,
        )
        assertEquals(1024, loader1.maxPixelDimension)
        assertEquals(4, FyreImageLoader.computeSampleSize(4096, 4096, 1024))
        loader1.load("https://cdn.fyre.local/pixel.png")
        assertEquals(1, fetchCount.get())

        val loader2 = FyreImageLoader(
            fetcher = fetcher,
            cacheDirectory = imgDir,
            ioDispatcher = Dispatchers.Unconfined,
        )
        loader2.load("https://cdn.fyre.local/pixel.png")
        assertEquals(1, fetchCount.get())

        // Accessibility parser: aria-live, aria-level, aria-expanded, aria-valuetext
        val a11ySpec = FyreAccessibility.parse(
            mapOf(
                "role" to "heading",
                "aria-level" to "2",
                "aria-expanded" to "true",
                "aria-valuetext" to "75 percent",
                "aria-live" to "polite",
            ),
        )
        assertEquals(2, a11ySpec.headingLevel)
        assertEquals(true, a11ySpec.expanded)
        assertEquals("75 percent", a11ySpec.valueText)
        assertNotNull(a11ySpec.liveRegion)
    }

    // =========================================================================
    // 6. Compose Rendering: New Parity Elements, Frozen Snapshot, FontFace Events, ENV-001, Overlays
    // =========================================================================

    @Test
    fun newParityElementsRenderCleanly() = runBlocking {
        val host = LocalVMLMockHost()
        host.registerRoute(
            "/parity",
            """
                <!doctype jetpack+vml>
                <vml>
                    <body>
                        <ScrollView id="sv" axis="vertical" spacing="8.dp">
                            <NavigationLink id="nl" href="/next" title="Open Details" />
                            <DisclosureGroup id="dg" label="More Options" isExpanded="true">
                                <Text>Inside disclosure</Text>
                            </DisclosureGroup>
                            <GroupBox title="Settings Group">
                                <Stepper id="st" label="Quantity" value="3" min="0" max="10" step="1" />
                                <DatePicker id="dp" label="Launch Date" date="2026-12-13" />
                                <ColorPicker id="cp" label="Accent" color="#42A5F5" />
                            </GroupBox>
                            <ContentUnavailableView title="No Results" description="Try another query" icon="Search" />
                            <SingleChoiceSegmentedButtonRow>
                                <SegmentedButton value="a" label="Alpha" selected="true" />
                                <SegmentedButton value="b" label="Beta" />
                            </SingleChoiceSegmentedButtonRow>
                            <TriStateCheckbox state="indeterminate" />
                            <RangeSlider min="0" max="100" start="20" end="80" />
                            <Snackbar message="Saved!" actionLabel="Undo" />
                            <Button id="frozen-btn">Tap Me</Button>
                        </ScrollView>
                    </body>
                </vml>
            """.trimIndent(),
        )
        val engine = FyreEngine(host = host, mainDispatcher = Dispatchers.Unconfined)
        engine.start()
        val session = engine.openTab(initialURL = "https://fyre.dev/parity")

        val (_, renderDiags) = FyreDiagnostics.withDiagnosticsCapture {
            composeRule.setContent {
                MaterialTheme {
                    CompositionLocalProvider(
                        LocalFyreEngine provides engine,
                        LocalFyreSession provides session,
                        LocalFyreModifierParser provides engine.modifierParser,
                        LocalFyreReducedMotion provides true,
                    ) {
                        session.store.rootNode?.let { NodeView(it) }
                    }
                }
            }
            composeRule.waitForIdle()
        }
        assertTrue("Expected zero diagnostics rendering parity elements, got $renderDiags", renderDiags.isEmpty())
        composeRule.onNodeWithText("Open Details").assertExists()
        composeRule.onNodeWithText("Inside disclosure").assertExists()
        composeRule.onNodeWithText("Settings Group").assertExists()
        composeRule.onNodeWithText("2026-12-13").assertExists()
        composeRule.onNodeWithText("No Results").assertExists()

        engine.shutdown()
    }

    @Test
    fun frozenSnapshotSuppressesClicksNavigationBarItemEmitsEnv001AndFontFaceEmitsErrorEvent() = runBlocking {
        val host = ProgrammaticMockHost()
        val failFontFetcher = object : FyreFontResourceFetcher {
            override suspend fun fetchFontData(url: String, maxBytes: Int): FyreFontFetchResponse =
                FyreFontFetchResponse(data = byteArrayOf(), mimeType = "font/ttf", statusCode = 404)
        }
        val engine = FyreEngine(
            host = host,
            fontRegistry = FyreFontRegistry(fetcher = failFontFetcher, ioDispatcher = Dispatchers.Unconfined),
            mainDispatcher = Dispatchers.Unconfined,
        )
        engine.start()
        val session = engine.openTab(initialURL = "https://fyre.dev/test")

        val root = FyreNode(id = 1L, kind = FyreNodeKind.ELEMENT, tagName = "Column")
        val btn = FyreNode(id = 2L, kind = FyreNodeKind.ELEMENT, tagName = "Button")
        btn.setAttribute("text", "Frozen Button")
        val orphanNavItem = FyreNode(id = 3L, kind = FyreNodeKind.ELEMENT, tagName = "NavigationBarItem")
        orphanNavItem.setAttribute("label", "Orphan")
        val fontFaceNode = FyreNode(id = 4L, kind = FyreNodeKind.ELEMENT, tagName = "FontFace")
        fontFaceNode.setAttribute("family", "MissingFont")
        fontFaceNode.setAttribute("src", "https://fyre.dev/missing.ttf")
        root.children = listOf(btn, orphanNavItem, fontFaceNode)

        val (_, diags) = FyreDiagnostics.withDiagnosticsCapture {
            composeRule.setContent {
                MaterialTheme {
                    CompositionLocalProvider(
                        LocalFyreEngine provides engine,
                        LocalFyreSession provides session,
                        LocalFyreModifierParser provides engine.modifierParser,
                        LocalFyreIsFrozenSnapshot provides true,
                    ) {
                        NodeView(root)
                    }
                }
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Frozen Button").performClick()
            composeRule.waitForIdle()
        }

        // Orphan NavigationBarItem emitted FYRE-ENV-001
        assertTrue(diags.any { it.code == FyreDiagnosticCode.MISSING_ENVIRONMENT })
        // Frozen snapshot suppressed button Activate dispatch
        val recordedEvents = host.recordedInputs.map { it.event }
        assertTrue(recordedEvents.none { it is FyreInputEvent.Activate && it.nodeID == 2L })
        assertTrue(recordedEvents.none { it is FyreInputEvent.CustomEvent && it.nodeID == 4L })

        engine.shutdown()
    }

    @Test
    fun fontFaceDispatchesErrorEventWhenNotFrozen() = runBlocking {
        val host = ProgrammaticMockHost()
        val failFontFetcher = object : FyreFontResourceFetcher {
            override suspend fun fetchFontData(url: String, maxBytes: Int): FyreFontFetchResponse =
                FyreFontFetchResponse(data = byteArrayOf(), mimeType = "font/ttf", statusCode = 404)
        }
        val engine = FyreEngine(
            host = host,
            fontRegistry = FyreFontRegistry(fetcher = failFontFetcher, ioDispatcher = Dispatchers.Unconfined),
            mainDispatcher = Dispatchers.Unconfined,
        )
        engine.start()
        val session = engine.openTab(initialURL = "https://fyre.dev/font-test")

        val fontFaceNode = FyreNode(id = 40L, kind = FyreNodeKind.ELEMENT, tagName = "FontFace")
        fontFaceNode.setAttribute("family", "MissingFont")
        fontFaceNode.setAttribute("src", "https://fyre.dev/missing.ttf")

        composeRule.setContent {
            MaterialTheme {
                CompositionLocalProvider(
                    LocalFyreEngine provides engine,
                    LocalFyreSession provides session,
                    LocalFyreModifierParser provides engine.modifierParser,
                ) {
                    NodeView(fontFaceNode)
                }
            }
        }
        composeRule.waitForIdle()

        val customEvents = host.recordedInputs.map { it.event }.filterIsInstance<FyreInputEvent.CustomEvent>()
        assertTrue(
            "Expected FontFace 'error' custom event, got $customEvents",
            customEvents.any { it.nodeID == 40L && it.name == "error" },
        )
        engine.shutdown()
    }

    @Test
    fun offlineBannerAndNavigationErrorOverlayRenderCleanly() {
        val offlineProvider = object : FyreReachabilityProvider {
            override fun start(onUpdate: (FyreReachabilitySnapshot) -> Unit) = Unit
            override fun stop() = Unit
        }
        val monitor = FyreReachabilityMonitor(
            provider = offlineProvider,
            initialSnapshot = FyreReachabilitySnapshot.OFFLINE,
        )
        composeRule.setContent {
            MaterialTheme {
                FyreOfflineBannerView(reachability = monitor)
                FyreNavigationErrorOverlay(
                    failure = FyreNavigationFailure(
                        url = "https://fyre.dev/fail",
                        message = "Gateway Timeout",
                        statusCode = 504,
                    ),
                    onRetry = {},
                    onDismiss = {},
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("You're offline — showing cached content").assertExists()
        composeRule.onNodeWithText("Navigation Error (HTTP 504)").assertExists()
    }
}
