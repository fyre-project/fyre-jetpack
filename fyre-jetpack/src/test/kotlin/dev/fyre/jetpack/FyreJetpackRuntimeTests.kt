package dev.fyre.jetpack

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import dev.fyre.bridge.FyreControlState
import dev.fyre.bridge.FyreFontFaceDescriptor
import dev.fyre.bridge.FyreFontFetchResponse
import dev.fyre.bridge.FyreFontResourceFetcher
import dev.fyre.bridge.FyreFontStyle
import dev.fyre.bridge.FyreFontWeight
import dev.fyre.bridge.FyreInteractionStates
import dev.fyre.bridge.FyreLifecyclePresentation
import dev.fyre.bridge.FyreLifecycleTemplateKind
import dev.fyre.bridge.FyreNodeKind
import dev.fyre.bridge.FyreRect
import dev.fyre.bridge.FyreScrollAnchor
import dev.fyre.bridge.FyreSubtreeNode
import dev.fyre.bridge.GeometrySnapshot
import dev.fyre.bridge.LocalVMLParser
import dev.fyre.bridge.ProgrammaticMockHost
import dev.fyre.bridge.RenderCommit
import dev.fyre.bridge.RenderOp
import dev.fyre.jetpack.core.FyreDiagnosticCode
import dev.fyre.jetpack.core.FyreDiagnostics
import dev.fyre.jetpack.core.FyreEngine
import dev.fyre.jetpack.core.FyreFontRegistry
import dev.fyre.jetpack.core.FyreHeadExtractor
import dev.fyre.jetpack.core.FyreLifecycleTemplateStore
import dev.fyre.jetpack.core.FyreLifecycleTemplateTier
import dev.fyre.jetpack.core.FyreNode
import dev.fyre.jetpack.core.FyreNodeStore
import dev.fyre.jetpack.core.FyreScrollCommand
import dev.fyre.jetpack.core.LocalFyreEngine
import dev.fyre.jetpack.core.LocalFyreModifierParser
import dev.fyre.jetpack.core.NodeView
import kotlinx.coroutines.Dispatchers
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
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.file.Files
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FyreJetpackRuntimeTests {

    @get:Rule
    val composeRule = createComposeRule()

    // ============================================================
    // 1. FyreNodeStore — Sequence, Ops, Duplicate ID Safety, Interned Styles
    // ============================================================

    @Test
    fun nodeStoreSequenceValidationWrapAroundAndDuplicateIdProtection() {
        val geometry = GeometrySnapshot()
        val store = FyreNodeStore(geometry = geometry)

        val initialTree = FyreSubtreeNode(
            id = 1L,
            kind = FyreNodeKind.ELEMENT,
            tagName = "Column",
            children = listOf(
                FyreSubtreeNode(id = 2L, kind = FyreNodeKind.ELEMENT, tagName = "Text", textValue = "First"),
            ),
        )

        // Reject sequence <= 0
        val (rejectedZero, zeroDiags) = FyreDiagnostics.withDiagnosticsCapture {
            store.apply(RenderCommit(tabID = 1L, sequence = 0L, ops = listOf(RenderOp.ResetDocument(initialTree))))
        }
        assertFalse(rejectedZero)
        assertTrue(zeroDiags.any { it.code == FyreDiagnosticCode.BRIDGE_ERROR })
        assertNull(store.rootNode)

        // Accept initial ResetDocument at sequence 1
        assertTrue(store.apply(RenderCommit(tabID = 1L, sequence = 1L, ops = listOf(RenderOp.ResetDocument(initialTree)))))
        assertEquals(2, store.nodeCount)
        assertEquals(1L, store.lastSequence)

        // Reject duplicate / stale sequence
        assertFalse(store.apply(RenderCommit(tabID = 1L, sequence = 1L, ops = listOf(RenderOp.SetText(2L, "Stale")))))
        assertEquals("First", store.node(2L)?.textValue)

        // Reject ResetDocument containing duplicate node IDs without corrupting live tree!
        val badDuplicateRoot = FyreSubtreeNode(
            id = 10L,
            kind = FyreNodeKind.ELEMENT,
            tagName = "Column",
            children = listOf(
                FyreSubtreeNode(id = 20L, kind = FyreNodeKind.ELEMENT, tagName = "Text"),
                FyreSubtreeNode(id = 20L, kind = FyreNodeKind.ELEMENT, tagName = "Text"),
            ),
        )
        val (rejectedDup, dupDiags) = FyreDiagnostics.withDiagnosticsCapture {
            store.apply(RenderCommit(tabID = 1L, sequence = 2L, ops = listOf(RenderOp.ResetDocument(badDuplicateRoot))))
        }
        assertFalse(rejectedDup)
        assertTrue(dupDiags.any { it.code == FyreDiagnosticCode.BRIDGE_ERROR })
        assertEquals(1L, store.rootNode?.id)
        assertEquals(2, store.nodeCount)

        // Reject sequence gaps without mutating the store, emitting FYRE-BRIDGE-001 and triggering resync.
        var resyncRequested = 0
        store.onSequenceGap = { _, _ -> resyncRequested += 1 }
        val (rejectedGap, gapDiags) = FyreDiagnostics.withDiagnosticsCapture {
            store.apply(RenderCommit(tabID = 1L, sequence = 5L, ops = listOf(RenderOp.SetText(2L, "CorruptedByGap"))))
        }
        assertFalse(rejectedGap)
        assertTrue(gapDiags.any { it.code == FyreDiagnosticCode.BRIDGE_ERROR })
        assertEquals(1, resyncRequested)
        assertEquals(1L, store.lastSequence)
        assertEquals("First", store.node(2L)?.textValue)

        // Recovery ResetDocument after resync restores continuity cleanly.
        assertTrue(store.apply(RenderCommit(tabID = 1L, sequence = 6L, ops = listOf(RenderOp.ResetDocument(initialTree)))))
        assertEquals(6L, store.lastSequence)
        assertEquals("First", store.node(2L)?.textValue)

        // Verify unsigned ULong.MAX_VALUE (18446744073709551615UL) wraps cleanly to 1UL (NOT 0UL)!
        val wrapStore = FyreNodeStore(geometry = GeometrySnapshot())
        val u64Max = ULong.MAX_VALUE.toLong()
        assertTrue(wrapStore.apply(RenderCommit(tabID = 1L, sequence = u64Max, ops = listOf(RenderOp.ResetDocument(initialTree)))))
        assertEquals(ULong.MAX_VALUE, wrapStore.lastSequenceULong)
        assertFalse(wrapStore.apply(RenderCommit(tabID = 1L, sequence = 0L, ops = listOf(RenderOp.SetText(2L, "ZeroBad")))))
        assertEquals("First", wrapStore.node(2L)?.textValue)
        assertTrue(wrapStore.apply(RenderCommit(tabID = 1L, sequence = 1L, ops = listOf(RenderOp.SetText(2L, "Wrapped")))))
        assertEquals(1UL, wrapStore.lastSequenceULong)
        assertEquals("Wrapped", wrapStore.node(2L)?.textValue)
    }

    @Test
    fun nodeStoreAppliesAllRenderOpsAndHandlesOutOfBoundsInternedStylesSafely() {
        val geometry = GeometrySnapshot()
        val store = FyreNodeStore(geometry = geometry)

        val root = FyreSubtreeNode(
            id = 1L,
            kind = FyreNodeKind.ELEMENT,
            tagName = "Column",
            children = listOf(
                FyreSubtreeNode(id = 2L, kind = FyreNodeKind.ELEMENT, tagName = "Text", textValue = "Alpha"),
            ),
        )
        assertTrue(store.apply(RenderCommit(tabID = 1L, sequence = 1L, ops = listOf(RenderOp.ResetDocument(root)))))

        // InsertSubtree (prepend + insert after sibling)
        val prepended = FyreSubtreeNode(id = 3L, kind = FyreNodeKind.ELEMENT, tagName = "Text", textValue = "Zero")
        val appended = FyreSubtreeNode(
            id = 4L,
            kind = FyreNodeKind.ELEMENT,
            tagName = "Box",
            children = listOf(FyreSubtreeNode(id = 5L, kind = FyreNodeKind.ELEMENT, tagName = "Button")),
        )
        assertTrue(
            store.apply(
                RenderCommit(
                    tabID = 1L,
                    sequence = 2L,
                    ops = listOf(
                        RenderOp.InsertSubtree(parentID = 1L, previousSiblingID = null, node = prepended),
                        RenderOp.InsertSubtree(parentID = 1L, previousSiblingID = 2L, node = appended),
                    ),
                ),
            ),
        )
        assertEquals(listOf(3L, 2L, 4L), store.node(1L)?.children?.map { it.id })
        assertEquals(5, store.nodeCount)

        // SetAttribute, RemoveAttribute, SetText, SetControlState, SetFocus, SetInteractionStates, Scroll
        assertTrue(
            store.apply(
                RenderCommit(
                    tabID = 1L,
                    sequence = 3L,
                    ops = listOf(
                        RenderOp.SetAttribute(2L, "class", "headline"),
                        RenderOp.SetAttribute(2L, "disabled", "true"),
                        RenderOp.SetText(2L, "Updated Alpha"),
                        RenderOp.SetControlState(5L, FyreControlState.Checked(true)),
                        RenderOp.SetFocus(5L),
                        RenderOp.SetInteractionStates(4L, FyreInteractionStates.HOVER + FyreInteractionStates.DISABLED),
                        RenderOp.ScrollTo(1L, x = 0.0, y = 120.0, animated = true),
                        RenderOp.ScrollIntoView(2L, anchor = FyreScrollAnchor.CENTER, animated = false),
                    ),
                ),
            ),
        )

        val node2 = store.node(2L)!!
        assertEquals("headline", node2.attributeValue("class"))
        assertTrue(node2.isDisabled)
        assertEquals("Updated Alpha", node2.textValue)
        assertEquals(FyreControlState.Checked(true), store.node(5L)?.controlState)
        assertEquals(1L, store.node(5L)?.serverControlSyncRevision)
        assertEquals(5L, store.focusedNodeID)
        assertTrue(store.node(4L)!!.isDisabled)
        assertTrue(FyreInteractionStates.HOVER in store.node(4L)!!.interactionStates)
        assertTrue(store.pendingScrollCommands[1L] is FyreScrollCommand.ScrollTo)
        assertTrue(store.pendingScrollCommands[2L] is FyreScrollCommand.ScrollIntoView)

        val scrollCmd = store.pendingScrollCommands[1L]!!
        store.consumeScrollCommand(1L, scrollCmd.requestID)
        assertNull(store.pendingScrollCommands[1L])

        // RemoveAttribute
        assertTrue(store.apply(RenderCommit(tabID = 1L, sequence = 4L, ops = listOf(RenderOp.RemoveAttribute(2L, "disabled")))))
        assertFalse(node2.isDisabled)

        // SetResolvedStyles
        assertTrue(
            store.apply(
                RenderCommit(
                    tabID = 1L,
                    sequence = 5L,
                    ops = listOf(RenderOp.SetResolvedStyles(2L, listOf("padding(12.dp)", "fontSize(20.sp)"))),
                ),
            ),
        )
        assertEquals(listOf("padding(12.dp)", "fontSize(20.sp)"), node2.resolvedStyleStatements)

        // SetInternedStyles with both valid indices AND out-of-bounds indices (-1, 99)
        val (appliedInterned, internedDiags) = FyreDiagnostics.withDiagnosticsCapture {
            store.apply(
                RenderCommit(
                    tabID = 1L,
                    sequence = 6L,
                    styleTable = listOf("fillMaxWidth()", "color(#2563EB)"),
                    ops = listOf(RenderOp.SetInternedStyles(2L, listOf(0, 99, 1, -1))),
                ),
            )
        }
        assertTrue(appliedInterned)
        assertEquals(listOf("fillMaxWidth()", "color(#2563EB)"), node2.resolvedStyleStatements)
        assertEquals(2, internedDiags.count { it.code == FyreDiagnosticCode.BRIDGE_ERROR })

        // RemoveNode evicts descendants, clears focusedNodeID, and evicts GeometrySnapshot
        geometry.updateLayoutBox(4L, FyreRect(0.0, 0.0, 100.0, 50.0))
        geometry.updateLayoutBox(5L, FyreRect(10.0, 10.0, 80.0, 30.0))
        assertTrue(store.apply(RenderCommit(tabID = 1L, sequence = 7L, ops = listOf(RenderOp.RemoveNode(4L)))))
        assertNull(store.node(4L))
        assertNull(store.node(5L))
        assertNull(store.focusedNodeID)
        assertNull(geometry.layoutBox(4L))
        assertNull(geometry.layoutBox(5L))
        assertEquals(3, store.nodeCount)
    }

    // ============================================================
    // 2. Iterative 2,000-Deep FyreNode Construction & Snapshot Round-Trip
    // ============================================================

    @Test
    fun iterativeFromSubtreeAndFrozenSnapshotPreserveResolvedStylesAt2000Depth() {
        val depth = 2_000
        var subtree = FyreSubtreeNode(
            id = (depth + 1).toLong(),
            kind = FyreNodeKind.ELEMENT,
            tagName = "Text",
            textValue = "DeepLeaf",
            attributes = mapOf("id" to "deep-leaf"),
            resolvedStyleStatements = listOf("fontSize(18.sp)", "color(#10B981)"),
        )
        for (i in depth downTo 1) {
            subtree = FyreSubtreeNode(
                id = i.toLong(),
                kind = FyreNodeKind.ELEMENT,
                tagName = "Box",
                resolvedStyleStatements = if (i == 1) listOf("fillMaxSize()") else null,
                children = listOf(subtree),
            )
        }

        val liveRoot = FyreNode.fromSubtree(subtree)
        assertEquals(listOf("fillMaxSize()"), liveRoot.resolvedStyleStatements)

        // Walk iteratively to depth 2,000 leaf
        var cursor = liveRoot
        var hops = 0
        while (cursor.children.isNotEmpty()) {
            cursor = cursor.children.first()
            hops += 1
        }
        assertEquals(depth, hops)
        assertEquals("deep-leaf", cursor.explicitID)
        assertEquals(listOf("fontSize(18.sp)", "color(#10B981)"), cursor.resolvedStyleStatements)

        // Frozen snapshot round-trip preserves resolvedStyleStatements & equals/hashCode iteratively
        val snap1 = liveRoot.frozenSnapshot()
        val rebuilt = snap1.toFyreNode()
        val snap2 = rebuilt.frozenSnapshot()
        assertEquals(snap1, snap2)
        assertEquals(snap1.hashCode(), snap2.hashCode())

        var rebuiltCursor = rebuilt
        while (rebuiltCursor.children.isNotEmpty()) {
            rebuiltCursor = rebuiltCursor.children.first()
        }
        assertEquals(listOf("fontSize(18.sp)", "color(#10B981)"), rebuiltCursor.resolvedStyleStatements)
    }

    // ============================================================
    // 3. FyreEngine.start() Dialect Capabilities + Multi-Thread Signature Probes
    // ============================================================

    @Test
    fun engineStartPublishesJetpackDialectCapabilitiesAndThreadSafeSignatureProbes() = runBlocking {
        val host = ProgrammaticMockHost()
        val engine = FyreEngine(host = host, mainDispatcher = Dispatchers.Unconfined)
        engine.start()

        val caps = host.dialectCapabilities
        assertNotNull(caps)
        assertEquals("jetpack", caps!!.dialect)
        assertTrue("Column" in caps.supportedElements)
        assertTrue("ElevatedCard" in caps.supportedElements)
        assertTrue("ListItem" in caps.supportedElements)
        assertTrue("Slider" in caps.supportedElements)
        assertTrue("padding" in caps.supportedModifiers)
        assertTrue("background" in caps.supportedModifiers)
        assertTrue("containerColor" in caps.supportedModifiers)
        assertTrue("fontSize" in caps.supportedModifiers)

        val probe = caps.supportsModifierSignature
        assertNotNull(probe)

        // Probe on main thread
        assertTrue(probe!!("padding(16.dp)"))
        assertTrue(probe("shadow(elevation: 4.dp)"))
        assertTrue(probe("background(#2563EB, RoundedCornerShape(12.dp))"))
        assertFalse(probe("nonExistentComposeModifier(12.dp)"))
        assertFalse(probe("padding(\"not-a-dp\")"))

        // Probe concurrently from 4 background threads to prove lock-free / deadlock-free execution
        val pool = Executors.newFixedThreadPool(4)
        try {
            val tasks = (1..16).map { idx ->
                Callable {
                    val ok1 = probe("padding(${idx}.dp)")
                    val ok2 = probe("fontSize(18.sp)")
                    val bad = probe("unknownMod_${idx}()")
                    ok1 && ok2 && !bad
                }
            }
            val futures = pool.invokeAll(tasks, 10, TimeUnit.SECONDS)
            assertEquals(16, futures.size)
            for (f in futures) {
                assertFalse("Future timed out / cancelled (deadlock?)", f.isCancelled)
                assertTrue("Background thread probe returned unexpected result", f.get())
            }
        } finally {
            pool.shutdownNow()
            engine.shutdown()
        }
    }

    // ============================================================
    // 4. 4-Tier FyreLifecycleTemplateStore Cascade & Strict <head> Extraction
    // ============================================================

    @Test
    fun lifecycleTemplateStoreFourTierCascadeAndStrictHeadExtraction() {
        val tempDir = Files.createTempDirectory("fyre-lifecycle-test").toFile()
        try {
            val originA = "https://shop.example.com/catalog/item-1"
            val originB = "https://other.example.com/home"

            val store1 = FyreLifecycleTemplateStore(cacheDirectory = tempDir)

            // Tier 4 — nothing registered -> null (built-in Material 3 fallback)
            assertNull(store1.resolve(FyreLifecycleTemplateKind.ERROR, originA))

            // Tier 3 — app-bundled VML
            val bundledVML = """
                <!doctype jetpack+vml>
                <vml>
                  <head>
                    <Column template="error" presentation="replace">
                      <Text>Bundled Error Fallback</Text>
                    </Column>
                    <Column template="disconnected" presentation="overlay">
                      <Text>Bundled Offline Banner</Text>
                    </Column>
                  </head>
                </vml>
            """.trimIndent()
            assertTrue(store1.registerBundledVML(bundledVML))

            val tier3Error = store1.resolve(FyreLifecycleTemplateKind.ERROR, originA)
            assertNotNull(tier3Error)
            assertEquals(FyreLifecycleTemplateTier.APP_BUNDLED, tier3Error!!.tier)
            assertEquals(FyreLifecyclePresentation.REPLACE, tier3Error.presentation)

            // Strict <head> extraction: stylesheets, manifest, font-face, and ignoring body templates!
            val remoteVML = """
                <!doctype jetpack+vml>
                <vml>
                  <head>
                    <title>Fyre Shop</title>
                    <link rel="manifest" href="/manifest.json"/>
                    <link rel="stylesheet" type="text/jetpack+vss" href="/styles/jetpack.vss"/>
                    <link rel="stylesheet" type="text/vss" href="/styles/tokens.vss"/>
                    <link rel="stylesheet" href="/styles/untyped.vss"/>
                    <link rel="stylesheet" type="text/swiftui+vss" href="/styles/swiftui-only.vss"/>
                    <link rel="alternate stylesheet" type="text/jetpack+vss" href="/styles/alt.vss"/>
                    <FontFace family="BrandSans" src="/fonts/brand.ttf" weight="700" style="normal"/>
                    <Column template="error" presentation="overlay">
                      <Text>Remote Live Error</Text>
                    </Column>
                  </head>
                  <body>
                    <Column template="launch">
                      <Text>Illegal Body Template Must Be Ignored</Text>
                    </Column>
                    <Column template="disconnected">
                      <Text>Illegal Body Disconnected Must Be Ignored</Text>
                    </Column>
                  </body>
                </vml>
            """.trimIndent()

            val parsedRemote = LocalVMLParser.parse(remoteVML)
            val extracted = FyreHeadExtractor.extractHead(parsedRemote.root, baseURL = originA)

            assertEquals("Fyre Shop", extracted.title)
            assertEquals("https://shop.example.com/manifest.json", extracted.manifestURL)
            assertEquals(
                listOf(
                    "https://shop.example.com/styles/jetpack.vss",
                    "https://shop.example.com/styles/tokens.vss",
                    "https://shop.example.com/styles/untyped.vss",
                ),
                extracted.stylesheetURLs,
            )
            assertEquals(1, extracted.fontFaces.size)
            assertEquals("BrandSans", extracted.fontFaces[0].family)
            assertEquals("https://shop.example.com/fonts/brand.ttf", extracted.fontFaces[0].sourceURL)

            // Body templates strictly ignored — only <head> direct-child `error` template extracted!
            assertEquals(setOf(FyreLifecycleTemplateKind.ERROR), extracted.lifecycleTemplates.keys)
            assertNull(extracted.lifecycleTemplates[FyreLifecycleTemplateKind.LAUNCH])
            assertNull(extracted.lifecycleTemplates[FyreLifecycleTemplateKind.DISCONNECTED])

            // Tier 1 — live remote overrides Tier 3 for originA, while originB stays Tier 3!
            store1.ingestHead(extracted, originURL = originA)
            val tier1Error = store1.resolve(FyreLifecycleTemplateKind.ERROR, originA)!!
            assertEquals(FyreLifecycleTemplateTier.LIVE_REMOTE, tier1Error.tier)
            assertEquals(FyreLifecyclePresentation.OVERLAY, tier1Error.presentation)
            assertEquals("Remote Live Error", FyreNode.fromSubtree(tier1Error.subtree).textContent.trim())

            val originBError = store1.resolve(FyreLifecycleTemplateKind.ERROR, originB)!!
            assertEquals(FyreLifecycleTemplateTier.APP_BUNDLED, originBError.tier)

            // Subsequent page omitting lifecycle templates does NOT wipe cached templates for originA.
            val plainHead = FyreHeadExtractor.extractHead(
                LocalVMLParser.parse("<vml><head><title>Subpage</title></head><body><Text>Hi</Text></body></vml>").root,
                baseURL = originA,
            )
            store1.ingestHead(plainHead, originURL = originA)
            assertEquals(FyreLifecycleTemplateTier.LIVE_REMOTE, store1.resolve(FyreLifecycleTemplateKind.ERROR, originA)!!.tier)

            // Tier 2 — brand-new store pointed at same cacheDir simulates cold app restart!
            val store2 = FyreLifecycleTemplateStore(cacheDirectory = tempDir)
            store2.registerBundledVML(bundledVML)
            val tier2Error = store2.resolve(FyreLifecycleTemplateKind.ERROR, originA)!!
            assertEquals(FyreLifecycleTemplateTier.DISK_CACHE, tier2Error.tier)
            assertEquals(FyreLifecyclePresentation.OVERLAY, tier2Error.presentation)
            assertEquals("Remote Live Error", FyreNode.fromSubtree(tier2Error.subtree).textContent.trim())
            // Non-persisted kind (`disconnected`) still falls through cleanly to Tier 3!
            assertEquals(FyreLifecycleTemplateTier.APP_BUNDLED, store2.resolve(FyreLifecycleTemplateKind.DISCONNECTED, originA)!!.tier)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    // ============================================================
    // 5. FyreAccessibility — Real Compose Semantics Verified via createComposeRule()
    // ============================================================

    @Test
    fun accessibilityAttributesProduceRealComposeSemantics() {
        val vml = """
            <!doctype jetpack+vml>
            <vml>
              <body>
                <Column>
                  <Text testTag="hero-heading" role="heading" aria-label="Settings Title">Settings</Text>
                  <Box testTag="aria-toggle" role="checkbox" aria-label="Enable Sync" aria-checked="true" aria-selected="true"/>
                  <Box testTag="aria-disabled-btn" role="button" aria-label="Locked Action" aria-disabled="true"/>
                </Column>
              </body>
            </vml>
        """.trimIndent()
        val root = FyreNode.fromSubtree(LocalVMLParser.parse(vml).root)
        val engine = FyreEngine(host = ProgrammaticMockHost(), mainDispatcher = Dispatchers.Unconfined)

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

        // Heading + aria-label
        composeRule.onNodeWithTag("hero-heading")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        composeRule.onNodeWithContentDescription("Settings Title").assertExists()

        // aria-checked + aria-selected + role="checkbox"
        composeRule.onNodeWithTag("aria-toggle")
            .assertIsOn()
            .assertIsSelected()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
        composeRule.onNodeWithContentDescription("Enable Sync").assertExists()

        // aria-disabled + role="button"
        composeRule.onNodeWithTag("aria-disabled-btn")
            .assertIsNotEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        composeRule.onNodeWithContentDescription("Locked Action").assertExists()
    }

    // ============================================================
    // 6. FyreFontRegistry — Mock Fetcher, SFNT Bytes, Disk Cache, fontRevision
    // ============================================================

    @Test
    fun fontRegistryFetchesValidSfntBytesCachesToDiskAndBumpsRevision() = runBlocking {
        val tempDir = Files.createTempDirectory("fyre-font-cache-test").toFile()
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

            val registry = FyreFontRegistry(
                cacheDirectory = tempDir,
                fetcher = mockFetcher,
                ioDispatcher = Dispatchers.Unconfined,
            )

            val initialRevision = registry.fontRevision
            val descriptor = FyreFontFaceDescriptor(
                family = "FyreTestMono",
                sourceURL = "https://cdn.example.com/fonts/FyreTestMono-Bold.ttf",
                weight = FyreFontWeight.BOLD,
                style = FyreFontStyle.NORMAL,
            )

            val loaded = registry.loadNow(descriptor)
            assertTrue("Expected valid SFNT font to load via mock fetcher", loaded)
            assertEquals(1, fetchCount.get())
            assertTrue("Expected fontRevision to increment", registry.fontRevision > initialRevision)
            assertTrue(registry.hasFamily("FyreTestMono"))
            assertNotNull(registry.resolve("FyreTestMono", FyreFontWeight.BOLD, FyreFontStyle.NORMAL))
            // CSS Fonts Level 4 closest-weight fallback resolves regular against registered bold
            assertNotNull(registry.resolve("FyreTestMono", FyreFontWeight.REGULAR, FyreFontStyle.NORMAL))

            val cachedFiles = tempDir.listFiles()?.filter { it.isFile && it.name.endsWith(".ttf") }.orEmpty()
            assertEquals("Expected 1 cached .ttf file on disk", 1, cachedFiles.size)
            assertTrue(cachedFiles[0].length() == validTtfBytes.size.toLong())

            // Second registry sharing the same cache dir serves directly from disk (0 extra network calls!)
            val warmRegistry = FyreFontRegistry(
                cacheDirectory = tempDir,
                fetcher = mockFetcher,
                ioDispatcher = Dispatchers.Unconfined,
            )
            assertTrue(warmRegistry.loadNow(descriptor))
            assertEquals("Warm disk cache should avoid refetching", 1, fetchCount.get())
            assertTrue(warmRegistry.hasFamily("FyreTestMono"))
            assertTrue(warmRegistry.fontRevision > 0L)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    /**
     * Constructs a self-contained, spec-compliant minimal TrueType (SFNT) binary with valid
     * required tables (`cmap`, `glyf`, `head`, `hhea`, `hmtx`, `loca`, `maxp`, `name`, `post`)
     * and table checksums so native Android/Skia/FreeType `Typeface.createFromFile` parses it
     * deterministically with zero external filesystem or network dependencies.
     */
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

        // head (54 bytes)
        val head = tableBytes {
            writeInt(0x00010000) // version 1.0
            writeInt(0x00010000) // fontRevision
            writeInt(0) // checkSumAdjustment (filled after assembly)
            writeInt(0x5F0F3CF5) // magicNumber
            writeShort(0x000B) // flags
            writeShort(1000) // unitsPerEm
            writeLong(0L) // created
            writeLong(0L) // modified
            writeShort(0); writeShort(0); writeShort(500); writeShort(800) // xMin, yMin, xMax, yMax
            writeShort(0) // macStyle
            writeShort(8) // lowestRecPPEM
            writeShort(2) // fontDirectionHint
            writeShort(0) // indexToLocFormat (short offsets)
            writeShort(0) // glyphDataFormat
        }

        // hhea (36 bytes)
        val hhea = tableBytes {
            writeInt(0x00010000) // version
            writeShort(800) // ascender
            writeShort(-200) // descender
            writeShort(0) // lineGap
            writeShort(500) // advanceWidthMax
            writeShort(0); writeShort(0); writeShort(500)
            writeShort(1); writeShort(0); writeShort(0)
            writeShort(0); writeShort(0); writeShort(0); writeShort(0)
            writeShort(0) // metricDataFormat
            writeShort(1) // numberOfHMetrics
        }

        // maxp (32 bytes, version 1.0 for TrueType)
        val maxp = tableBytes {
            writeInt(0x00010000)
            writeShort(1) // numGlyphs (.notdef only)
            writeShort(0); writeShort(0); writeShort(0); writeShort(0)
            writeShort(1); writeShort(0); writeShort(0); writeShort(0)
            writeShort(0); writeShort(0); writeShort(0); writeShort(0)
            writeShort(0)
        }

        // hmtx (4 bytes for 1 glyph)
        val hmtx = tableBytes {
            writeShort(500) // advanceWidth
            writeShort(0) // lsb
        }

        // loca (4 bytes: 2 short offsets for 1 empty glyph)
        val loca = tableBytes {
            writeShort(0)
            writeShort(0)
        }

        // glyf (minimal 4-byte empty table)
        val glyf = ByteArray(4)

        // cmap (Format 4 subtable mapping space 0x0020 -> glyph 0 + sentinel 0xFFFF)
        val cmap = tableBytes {
            writeShort(0) // version
            writeShort(1) // numTables
            writeShort(3) // platformID (Windows)
            writeShort(1) // encodingID (Unicode BMP)
            writeInt(12) // offset to subtable
            // Format 4 subtable (length = 32 bytes)
            writeShort(4) // format
            writeShort(32) // length
            writeShort(0) // language
            writeShort(4) // segCountX2 (2 segments)
            writeShort(4) // searchRange
            writeShort(1) // entrySelector
            writeShort(0) // rangeShift
            writeShort(0x0020); writeShort(0xFFFF) // endCode
            writeShort(0) // reservedPad
            writeShort(0x0020); writeShort(0xFFFF) // startCode
            writeShort(-0x0020); writeShort(1) // idDelta
            writeShort(0); writeShort(0) // idRangeOffset
        }

        // name (minimal empty name table with family "FyreTest")
        val familyUtf16 = "FyreTest".toByteArray(Charsets.UTF_16BE)
        val name = tableBytes {
            writeShort(0) // format
            writeShort(1) // count
            writeShort(18) // stringOffset (6 header + 12 record)
            writeShort(3) // platformID Windows
            writeShort(1) // encodingID Unicode BMP
            writeShort(0x0409) // en-US
            writeShort(1) // nameID = Font Family
            writeShort(familyUtf16.size)
            writeShort(0) // offset
            write(familyUtf16)
        }

        // post (version 3.0, 32 bytes)
        val post = tableBytes {
            writeInt(0x00030000)
            writeInt(0) // italicAngle
            writeShort(-100) // underlinePosition
            writeShort(50) // underlineThickness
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
            out.writeInt(0x00010000) // sfntVersion TrueType
            out.writeShort(numTables)
            out.writeShort(128) // searchRange = 8 * 16
            out.writeShort(3) // entrySelector = log2(8)
            out.writeShort(numTables * 16 - 128) // rangeShift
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
        // Patch head.checkSumAdjustment at (headOffset + 8)
        val headOffset = directoryEntries.first { it.first == "head" }.second
        val adjustment = (0xB1B0AFBAL - (checksum(bytes).toLong() and 0xFFFF_FFFFL)).toInt()
        bytes[headOffset + 8] = ((adjustment ushr 24) and 0xFF).toByte()
        bytes[headOffset + 9] = ((adjustment ushr 16) and 0xFF).toByte()
        bytes[headOffset + 10] = ((adjustment ushr 8) and 0xFF).toByte()
        bytes[headOffset + 11] = (adjustment and 0xFF).toByte()
        return bytes
    }
}
