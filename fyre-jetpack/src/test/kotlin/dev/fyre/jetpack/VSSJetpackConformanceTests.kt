package dev.fyre.jetpack

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.fyre.bridge.FyreClientProfile
import dev.fyre.bridge.FyreColorScheme
import dev.fyre.bridge.FyreConnectionState
import dev.fyre.bridge.FyreConsoleLevel
import dev.fyre.bridge.FyreDialogRequest
import dev.fyre.bridge.FyreFontFacePayload
import dev.fyre.bridge.FyreHostDelegate
import dev.fyre.bridge.FyreInputEvent
import dev.fyre.bridge.FyreNavigationEvent
import dev.fyre.bridge.FyreNavigationFailure
import dev.fyre.bridge.FyreNodeKind
import dev.fyre.bridge.FyreTabID
import dev.fyre.bridge.FyreTargetPlatform
import dev.fyre.bridge.LocalVMLMockHost
import dev.fyre.bridge.RenderCommit
import dev.fyre.bridge.RenderOp
import dev.fyre.jetpack.core.FyreDiagnosticCode
import dev.fyre.jetpack.core.FyreDiagnostics
import dev.fyre.jetpack.core.FyreEngine
import dev.fyre.jetpack.core.FyreNode
import dev.fyre.jetpack.core.FyreView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VSSJetpackConformanceTests {

    @get:Rule
    val composeRule = createComposeRule()

    /** Transparent delegate spy recording every [RenderCommit] while forwarding cleanly to [FyreEngine]. */
    private class CommitSpyDelegate(private val target: FyreHostDelegate) : FyreHostDelegate {
        val commits = CopyOnWriteArrayList<RenderCommit>()

        override fun hostDidEmitCommit(commit: RenderCommit) {
            commits.add(commit)
            target.hostDidEmitCommit(commit)
        }

        override fun hostDidEmitNavigation(event: FyreNavigationEvent) = target.hostDidEmitNavigation(event)
        override fun hostDidRequestDialog(request: FyreDialogRequest) = target.hostDidRequestDialog(request)
        override fun hostDidEmitConsole(level: FyreConsoleLevel, message: String) = target.hostDidEmitConsole(level, message)
        override fun hostDidFailNavigation(tabID: FyreTabID, url: String, errorDescription: String) =
            target.hostDidFailNavigation(tabID, url, errorDescription)

        override fun hostDidFailNavigation(tabID: FyreTabID, failure: FyreNavigationFailure) =
            target.hostDidFailNavigation(tabID, failure)

        override fun hostDidChangeConnectionState(tabID: FyreTabID, state: FyreConnectionState) =
            target.hostDidChangeConnectionState(tabID, state)

        override fun hostDidDeclareFontFace(payload: FyreFontFacePayload) =
            target.hostDidDeclareFontFace(payload)
    }

    private fun findNodeById(root: FyreNode?, id: String): FyreNode? {
        if (root == null) return null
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

    // ============================================================
    // 1. Full End-to-End VSS 1.0 Conformance + Live Interactive Mutation + Dark Mode / Wear OS
    // ============================================================

    @Test
    fun endToEndJetpackVssConformanceInteractiveMutationAndProfileReactivity() {
        val host = LocalVMLMockHost()
        val engine = FyreEngine(host = host, mainDispatcher = Dispatchers.Unconfined)

        // External tokens stylesheet imported via @import (generic text/vss)
        host.registerStylesheet(
            "/styles/tokens.vss",
            """
            @layer tokens {
              :root {
                --surface-bg: #F8FAFC;
                --accent-color: #2563EB;
                --title-color: #0F172A;
                --title-size: 24.sp;
              }
            }
            """.trimIndent(),
            contentType = "text/vss",
        )

        // Foreign dialect stylesheet MUST be skipped by jetpack dialect!
        host.registerStylesheet(
            "/styles/swiftui-only.vss",
            """
            .card { alpha(0.01f); background(#FF00FF); }
            .hero-title { fontSize(99.sp); }
            """.trimIndent(),
            contentType = "text/swiftui+vss",
        )

        // Primary Jetpack Compose VSS stylesheet exercising @import, @layer, @media, @supports,
        // CSS Nesting &, var(--token), attr(data-pad type(<number>), 12), reset;, and VSS §15.3!
        host.registerStylesheet(
            "/styles/jetpack.vss",
            """
            @import url("/styles/tokens.vss");
            @layer tokens, base, components, utilities;

            @layer base {
              .card {
                fillMaxWidth();
                padding(attr(data-pad type(<number>), 12));
                background(var(--surface-bg));
                containerColor(var(--surface-bg));

                & > Text.hero-title {
                  fontSize(var(--title-size));
                  fontWeight(FontWeight.Bold);
                  color(var(--title-color));
                  textAlign(TextAlign.Start);
                }

                &.highlighted {
                  border(2.dp, var(--accent-color));
                  zIndex(4f);
                }
              }

              .reset-target {
                alpha(0.25f);
                padding(32.dp);
              }
            }

            @layer components {
              @supports (element(ElevatedCard)) and (padding()) {
                .card {
                  shadowElevation(4.dp);
                }
              }

              @supports (element(NonExistentWidget)) {
                .card {
                  alpha(0.05f);
                }
              }

              Button.cta {
                containerColor(var(--accent-color));
                contentColor(Color.White);
              }
            }

            @layer utilities {
              .reset-target {
                reset;
                padding(6.dp);
              }
            }

            @media (prefers-color-scheme: dark) {
              @layer tokens {
                :root {
                  --surface-bg: #0F172A;
                  --accent-color: #38BDF8;
                  --title-color: #F8FAFC;
                }
              }
            }

            @media (target: wear-os) {
              @layer utilities {
                .card {
                  padding(4.dp);
                }
              }
            }
            """.trimIndent(),
            contentType = "text/jetpack+vss",
        )

        val documentVML = """
            <!doctype jetpack+vml>
            <vml>
              <head>
                <title>VSS Jetpack Conformance</title>
                <link rel="stylesheet" type="text/jetpack+vss" href="/styles/jetpack.vss"/>
                <link rel="stylesheet" type="text/swiftui+vss" href="/styles/swiftui-only.vss"/>
                <style type="text/jetpack+vss"><![CDATA[
                  .inline-note {
                    fontSize(14.sp);
                    maxLines(2);
                  }
                ]]></style>
              </head>
              <body>
                <Column id="page-root" spacing="12.dp">
                  <ElevatedCard id="hero-card" class="card" data-pad="16">
                    <Text id="hero-title" class="hero-title">Jetpack VSS Ready</Text>
                    <Text id="inline-note" class="inline-note">Inline style active</Text>
                  </ElevatedCard>
                  <Box id="reset-box" class="reset-target">
                    <Text>Reset Verified</Text>
                  </Box>
                  <Button id="toggle-btn" class="cta" testTag="toggle-btn">Toggle Highlight</Button>
                  <Text id="status-label">Idle</Text>
                </Column>
              </body>
            </vml>
        """.trimIndent()

        host.registerRoute("/conformance", documentVML)

        val session = runBlocking {
            engine.start()
            // Spy on commits while forwarding straight to engine
            val spy = CommitSpyDelegate(engine)
            host.delegate = spy
            // Register interactive handler for Button tap -> mutate class + data-pad + text!
            host.onInput { mockHost, tabID, event ->
                if (event is FyreInputEvent.Activate) {
                    val snap = mockHost.nodeSnapshot(tabID) ?: return@onInput
                    fun findInSnap(n: dev.fyre.bridge.FyreSubtreeNode, id: String): dev.fyre.bridge.FyreSubtreeNode? {
                        if (n.attributes["id"] == id) return n
                        for (c in n.children) findInSnap(c, id)?.let { return it }
                        return null
                    }
                    val btn = findInSnap(snap, "toggle-btn")
                    val card = findInSnap(snap, "hero-card")
                    val status = findInSnap(snap, "status-label")
                    if (btn != null && event.nodeID == btn.id && card != null && status != null) {
                        val textChild = status.children.firstOrNull { it.kind == FyreNodeKind.TEXT }
                        val ops = mutableListOf<RenderOp>(
                            RenderOp.SetAttribute(card.id, "class", "card highlighted"),
                            RenderOp.SetAttribute(card.id, "data-pad", "24"),
                        )
                        if (textChild != null) {
                            ops.add(RenderOp.SetText(textChild.id, "Highlighted!"))
                        }
                        mockHost.emitOps(tabID, ops)
                    }
                }
            }
            engine.openTab("https://app.example.com/conformance")
        }

        val spy = host.delegate as CommitSpyDelegate

        composeRule.setContent {
            MaterialTheme {
                FyreView(session = session)
            }
        }
        composeRule.waitForIdle()

        // Verify Compose UI rendered the document cleanly
        composeRule.onNodeWithText("Jetpack VSS Ready").assertIsDisplayed()
        composeRule.onNodeWithText("Inline style active").assertIsDisplayed()
        composeRule.onNodeWithText("Reset Verified").assertIsDisplayed()
        composeRule.onNodeWithTag("toggle-btn").assertIsDisplayed()
        composeRule.onNodeWithText("Idle").assertIsDisplayed()

        // Verify resolved VSS statements & parsed Compose styles on initial LIGHT render
        val cardNode = findNodeById(session.store.rootNode, "hero-card")!!
        val titleNode = findNodeById(session.store.rootNode, "hero-title")!!
        val noteNode = findNodeById(session.store.rootNode, "inline-note")!!
        val resetNode = findNodeById(session.store.rootNode, "reset-box")!!
        val ctaNode = findNodeById(session.store.rootNode, "toggle-btn")!!

        val cardStmts = cardNode.resolvedStyleStatements.orEmpty()
        assertTrue("Expected attr(data-pad) -> padding(16), got: $cardStmts", "padding(16)" in cardStmts)
        assertTrue("Expected @supports (element(ElevatedCard)) and (padding()) to match", "shadowElevation(4.dp)" in cardStmts)
        assertFalse("Expected @supports (element(NonExistentWidget)) NOT to match", "alpha(0.05f)" in cardStmts)
        assertFalse("Foreign text/swiftui+vss must be skipped", "alpha(0.01f)" in cardStmts)

        val cardResolved = engine.modifierParser.parse(cardNode)
        assertEquals(Color(0xFFF8FAFC), cardResolved.containerColor)
        assertEquals(4.dp, cardResolved.shadowElevation)

        // Nested selector `& > Text.hero-title` + VSS §15.3 typography
        val titleResolved = engine.modifierParser.parse(titleNode)
        assertEquals(24.sp, titleResolved.textStyle.fontSize)
        assertEquals(FontWeight.Bold, titleResolved.textStyle.fontWeight)
        assertEquals(Color(0xFF0F172A), titleResolved.textStyle.color)
        assertEquals(TextAlign.Start, titleResolved.textStyle.textAlign)
        assertFalse("Foreign text/swiftui+vss fontSize(99.sp) must not apply", titleResolved.textStyle.fontSize == 99.sp)

        // Inline <style type="text/jetpack+vss">
        val noteResolved = engine.modifierParser.parse(noteNode)
        assertEquals(14.sp, noteResolved.textStyle.fontSize)
        assertEquals(2, noteResolved.textStyle.maxLines)

        // Button VSS §15.3 containerColor & contentColor
        val ctaResolved = engine.modifierParser.parse(ctaNode)
        assertEquals(Color(0xFF2563EB), ctaResolved.containerColor)
        assertEquals(Color.White, ctaResolved.contentColor)

        // `reset;` in @layer utilities cleared @layer base statements (`alpha(0.25f)`, `padding(32.dp)`)!
        assertEquals(listOf("padding(6.dp)"), resetNode.resolvedStyleStatements)

        // ------------------------------------------------------------
        // Live Interactive Mutation: Tap <Button> -> onInput -> emitOps -> incremental SetInternedStyles!
        // ------------------------------------------------------------
        val commitCountBeforeClick = spy.commits.size
        composeRule.onNodeWithTag("toggle-btn").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Highlighted!").assertIsDisplayed()

        val commitsAfterClick = spy.commits.drop(commitCountBeforeClick)
        val internedCommit = commitsAfterClick.lastOrNull { commit ->
            commit.ops.any { it is RenderOp.SetInternedStyles }
        }
        assertNotNull("Expected incremental RenderCommit with SetInternedStyles after tap", internedCommit)
        assertTrue("Expected non-empty styleTable on interned commit", internedCommit!!.styleTable.isNotEmpty())
        val updatedCardOps = internedCommit.ops.filterIsInstance<RenderOp.SetInternedStyles>()
        assertEquals(listOf(cardNode.id), updatedCardOps.map { it.nodeID })

        val mutatedCardStmts = cardNode.resolvedStyleStatements.orEmpty()
        assertTrue("Expected data-pad=24 -> padding(24), got: $mutatedCardStmts", "padding(24)" in mutatedCardStmts)
        assertTrue("Expected &.highlighted -> zIndex(4f), got: $mutatedCardStmts", "zIndex(4f)" in mutatedCardStmts)
        assertEquals(4f, engine.modifierParser.parse(cardNode).zIndexValue)

        // ------------------------------------------------------------
        // Live setClientProfile: Dark Mode & Wear OS reactivity in-place!
        // ------------------------------------------------------------
        val commitCountBeforeDark = spy.commits.size
        runBlocking {
            host.setClientProfile(
                FyreClientProfile(
                    target = FyreTargetPlatform.ANDROID,
                    colorScheme = FyreColorScheme.DARK,
                ),
            )
        }
        composeRule.waitForIdle()

        val darkCommit = spy.commits.drop(commitCountBeforeDark).lastOrNull { c ->
            c.ops.any { it is RenderOp.SetInternedStyles }
        }
        assertNotNull("Expected SetInternedStyles commit on dark-mode switch", darkCommit)
        assertEquals(Color(0xFF0F172A), engine.modifierParser.parse(cardNode).containerColor)
        assertEquals(Color(0xFFF8FAFC), engine.modifierParser.parse(titleNode).textStyle.color)
        assertEquals(Color(0xFF38BDF8), engine.modifierParser.parse(ctaNode).containerColor)

        // Switch target to Wear OS -> @media (target: wear-os) overrides card padding in-place!
        runBlocking {
            host.setClientProfile(
                FyreClientProfile(
                    target = FyreTargetPlatform.WEAR_OS,
                    colorScheme = FyreColorScheme.DARK,
                ),
            )
        }
        composeRule.waitForIdle()

        assertTrue(
            "Expected @media (target: wear-os) padding(4.dp) in ${cardNode.resolvedStyleStatements}",
            "padding(4.dp)" in cardNode.resolvedStyleStatements.orEmpty(),
        )
        // Document stayed alive in-place throughout profile updates
        composeRule.onNodeWithText("Highlighted!").assertIsDisplayed()

        runBlocking { engine.shutdown() }
    }

    // ============================================================
    // 2. Browser-Grade Fault Isolation + Migrated Material 3 Controls in Compose
    // ============================================================

    @Test
    fun faultIsolationRendersBrokenTagsModifiersAndSliderCleanlyWithDiagnostics() {
        FyreDiagnostics.clear()

        val host = LocalVMLMockHost()
        val engine = FyreEngine(host = host, mainDispatcher = Dispatchers.Unconfined)

        val brokenVML = """
            <!doctype jetpack+vml>
            <vml>
              <head>
                <title>Fault Isolation</title>
              </head>
              <body>
                <Column spacing="8.dp">
                  <MysteryBox>
                    <Text>Child Inside MysteryBox</Text>
                  </MysteryBox>
                  <column>
                    <Text>Child Inside Lowercase Column</Text>
                  </column>
                  <Text id="partial-style-text" style="totallyUnknownMod(42); fontSize(18.sp); fontWeight(FontWeight.Bold)">Styled Despite Fault</Text>
                  <Slider id="bad-slider" testTag="bad-slider" value="NaN" min="10" max="5"/>
                  <ListItem id="migrated-list-item" headline="Modern Material 3 Row" supporting="Trailing content lambda"/>
                  <OutlinedTextField id="migrated-password" testTag="migrated-password" label="Secret" password="true" value="hunter2"/>
                </Column>
              </body>
            </vml>
        """.trimIndent()

        host.registerRoute("/faults", brokenVML)

        val session = runBlocking {
            engine.start()
            engine.openTab("https://app.example.com/faults")
        }

        composeRule.setContent {
            MaterialTheme {
                FyreView(session = session)
            }
        }
        composeRule.waitForIdle()

        // All surviving & fault-isolated elements render cleanly without throwing!
        composeRule.onNodeWithText("Child Inside MysteryBox").assertIsDisplayed()
        composeRule.onNodeWithText("Child Inside Lowercase Column").assertIsDisplayed()
        composeRule.onNodeWithText("Styled Despite Fault").assertIsDisplayed()
        composeRule.onNodeWithTag("bad-slider").assertIsDisplayed()
        composeRule.onNodeWithText("Modern Material 3 Row").assertIsDisplayed()
        composeRule.onNodeWithText("Trailing content lambda").assertIsDisplayed()
        composeRule.onNodeWithTag("migrated-password").assertIsDisplayed()

        // Valid modifiers alongside the unknown modifier still applied
        val partialNode = findNodeById(session.store.rootNode, "partial-style-text")!!
        val partialResolved = engine.modifierParser.parse(partialNode)
        assertEquals(18.sp, partialResolved.textStyle.fontSize)
        assertEquals(FontWeight.Bold, partialResolved.textStyle.fontWeight)

        // Verify structured browser-grade diagnostics were emitted
        val diagnostics = FyreDiagnostics.recentDiagnostics()
        assertTrue(
            "Expected FYRE-TAG-001 for <MysteryBox>, got: $diagnostics",
            diagnostics.any { it.code == FyreDiagnosticCode.UNKNOWN_TAG && it.tagName == "MysteryBox" },
        )
        val casingDiag = diagnostics.firstOrNull {
            it.code == FyreDiagnosticCode.TAG_CASING_MISMATCH && it.tagName == "column"
        }
        assertNotNull("Expected FYRE-TAG-002 for <column>, got: $diagnostics", casingDiag)
        assertEquals("Did you mean <Column>?", casingDiag!!.hint)

        assertTrue(
            "Expected FYRE-MOD-001 for totallyUnknownMod, got: $diagnostics",
            diagnostics.any { it.code == FyreDiagnosticCode.UNKNOWN_MODIFIER && it.message.contains("totallyUnknownMod") },
        )
        assertTrue(
            "Expected FYRE-ATTR-001 for inverted Slider range, got: $diagnostics",
            diagnostics.any { it.code == FyreDiagnosticCode.INVALID_ATTRIBUTE && it.tagName == "Slider" },
        )

        runBlocking { engine.shutdown() }
    }
}
