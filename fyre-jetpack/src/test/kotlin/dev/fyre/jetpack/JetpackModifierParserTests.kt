package dev.fyre.jetpack

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.fyre.bridge.FyreNodeKind
import dev.fyre.jetpack.core.FyreDiagnosticCode
import dev.fyre.jetpack.core.FyreDiagnostics
import dev.fyre.jetpack.core.FyreNode
import dev.fyre.jetpack.modifiers.ModifierExpr
import dev.fyre.jetpack.modifiers.ModifierParser
import dev.fyre.jetpack.modifiers.ModifierSyntaxError
import dev.fyre.jetpack.modifiers.ModifierSyntaxParser
import dev.fyre.jetpack.modifiers.ModifierValueResolvers
import dev.fyre.jetpack.registry.FyreElementRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class JetpackModifierParserTests {

    private val registry = FyreElementRegistry.standard()

    // ============================================================
    // 1. Syntax Parser — Prefixes, Chaining, Separators, Arguments & Literals
    // ============================================================

    @Test
    fun syntaxParserHandlesModifierPrefixLeadingDotChainingAndSemicolons() {
        val withModifierPrefix = ModifierSyntaxParser.parseOrThrow(
            """
            Modifier.fillMaxWidth()
                .padding(horizontal = 16.dp, vertical: 8.dp)
                .clip(RoundedCornerShape(12.dp))
            """.trimIndent(),
        )
        assertEquals(listOf("fillMaxWidth", "padding", "clip"), withModifierPrefix.map { it.name })
        assertEquals(2, withModifierPrefix[1].arguments.size)
        assertEquals("horizontal", withModifierPrefix[1].arguments[0].label)
        assertEquals(ModifierExpr.NumberLit(16.0, "dp"), withModifierPrefix[1].arguments[0].value)
        assertEquals("vertical", withModifierPrefix[1].arguments[1].label)
        assertEquals(ModifierExpr.NumberLit(8.0, "dp"), withModifierPrefix[1].arguments[1].value)

        val leadingDotAndSemicolons = ModifierSyntaxParser.parseOrThrow(
            ".padding(12.dp); .alpha(0.5f)\nModifier; width(120.dp)",
        )
        assertEquals(listOf("padding", "alpha", "width"), leadingDotAndSemicolons.map { it.name })
        assertEquals(ModifierExpr.NumberLit(0.5, "f"), leadingDotAndSemicolons[1].arguments[0].value)
        assertEquals(ModifierExpr.NumberLit(120.0, "dp"), leadingDotAndSemicolons[2].arguments[0].value)

        // splitTopLevelStatements preserves semicolons inside quotes/parens/brackets.
        val split = ModifierSyntaxParser.splitTopLevelStatements(
            """contentDescription("a; b"); padding(horizontal = 8.dp, vertical = 4.dp); testTag('x;y')""",
        )
        assertEquals(
            listOf(
                """contentDescription("a; b")""",
                "padding(horizontal = 8.dp, vertical = 4.dp)",
                "testTag('x;y')",
            ),
            split,
        )
    }

    @Test
    fun syntaxParserHandlesUnitsColorsShapesBrushesStringsBindingsSlotsAndAttr() {
        val calls = ModifierSyntaxParser.parseOrThrow(
            """
            fontSize(24.sp);
            rotate(45deg);
            background(0xFF2563EB);
            background(#1E293B);
            background(#2563EB80);
            background(rgb(255, 0, 128));
            background(rgba(16, 185, 129, 0.5f));
            background(hsl(210, 100%, 50%));
            background(hsla(120, 50%, 50%, 0.75f));
            background(Color.Blue.copy(alpha = 0.5f));
            clip(RoundedCornerShape(16.dp));
            clip(CircleShape);
            clip(CutCornerShape(6.dp));
            background(Brush.linearGradient(colors = listOf(#FF0000, #0000FF)));
            testTag('single-quoted');
            contentDescription("double \"quoted\"\nline");
            customSlots(:leadingIcon, attr(data-pad type(<length>), 12.dp));
            """.trimIndent(),
        )

        assertEquals(17, calls.size)

        // Units & hex int
        assertEquals(ModifierExpr.NumberLit(24.0, "sp"), calls[0].arguments[0].value)
        assertEquals(ModifierExpr.NumberLit(45.0, "deg"), calls[1].arguments[0].value)
        assertEquals(ModifierExpr.HexIntLit(0xFF2563EBL), calls[2].arguments[0].value)

        // Hex, RGB/RGBA, HSL/HSLA, Color.Blue.copy(alpha = 0.5f)
        assertEquals(Color(0xFF1E293B), ModifierValueResolvers.resolveColor(calls[3].arguments[0].value))
        val hexAlpha = ModifierValueResolvers.resolveColor(calls[4].arguments[0].value)
        assertNotNull(hexAlpha)
        assertEquals(0x80 / 255f, hexAlpha!!.alpha, 0.01f)

        val rgb = ModifierValueResolvers.resolveColor(calls[5].arguments[0].value)
        assertNotNull(rgb)
        assertEquals(1f, rgb!!.red, 0.01f)
        assertEquals(0f, rgb.green, 0.01f)
        assertEquals(128f / 255f, rgb.blue, 0.01f)

        val rgba = ModifierValueResolvers.resolveColor(calls[6].arguments[0].value)
        assertNotNull(rgba)
        assertEquals(0.5f, rgba!!.alpha, 0.01f)

        val hsl = ModifierValueResolvers.resolveColor(calls[7].arguments[0].value)
        assertNotNull(hsl)
        assertEquals(1f, hsl!!.blue, 0.02f)

        val hsla = ModifierValueResolvers.resolveColor(calls[8].arguments[0].value)
        assertNotNull(hsla)
        assertEquals(0.75f, hsla!!.alpha, 0.01f)

        val blueHalf = ModifierValueResolvers.resolveColor(calls[9].arguments[0].value)
        assertEquals(Color.Blue.copy(alpha = 0.5f), blueHalf)

        // Shapes
        assertEquals(RoundedCornerShape(16.dp), ModifierValueResolvers.resolveShape(calls[10].arguments[0].value))
        assertEquals(CircleShape, ModifierValueResolvers.resolveShape(calls[11].arguments[0].value))
        assertEquals(CutCornerShape(6.dp), ModifierValueResolvers.resolveShape(calls[12].arguments[0].value))

        // Brush.linearGradient
        assertNotNull(ModifierValueResolvers.resolveBrush(calls[13].arguments[0].value))

        // Single & double quoted strings
        assertEquals(ModifierExpr.StringLit("single-quoted"), calls[14].arguments[0].value)
        assertEquals(ModifierExpr.StringLit("double \"quoted\"\nline"), calls[15].arguments[0].value)

        // :slotName and one-way attr(...)
        val customArgs = calls[16].arguments.map { it.value }
        assertEquals(ModifierExpr.SlotRef("leadingIcon"), customArgs[0])
        assertEquals(
            ModifierExpr.AttrRef(
                name = "data-pad",
                typeHint = "length",
                fallback = ModifierExpr.NumberLit(12.0, "dp"),
            ),
            customArgs[1],
        )

        // Legacy $-prefixed syntax is rejected cleanly (never crashes or parses as binding)
        val rejectedDollar = ModifierSyntaxParser.parse("isPresented(${'$'}selectedValue)")
        assertTrue(rejectedDollar.error is ModifierSyntaxError.DisallowedConstruct)

        // >16-digit hex integer literal returns clean syntax error (never throws NumberFormatException)
        val overflowHex = ModifierSyntaxParser.parse("background(0x12345678901234567)")
        assertTrue(overflowHex.error is ModifierSyntaxError.UnexpectedToken)

        // Verify attr(...) runtime resolution with attribute present vs. missing fallback.
        val nodeWithAttr = FyreNode(
            id = 1L,
            kind = FyreNodeKind.ELEMENT,
            tagName = "Box",
            initialAttributes = mapOf("data-pad" to "20dp"),
        )
        val nodeMissingAttr = FyreNode(id = 2L, kind = FyreNodeKind.ELEMENT, tagName = "Box")
        assertEquals(20.dp, ModifierValueResolvers.resolveDp(customArgs[1], nodeWithAttr))
        assertEquals(12.dp, ModifierValueResolvers.resolveDp(customArgs[1], nodeMissingAttr))
    }

    @Test
    fun syntaxParserRejectsDisallowedConstructsAndStringInterpolation() {
        val disallowedInputs = listOf(
            "clickable { doEvil() }",
            "fun hack()",
            "@Composable padding(8.dp)",
            """testTag("${'$'}{secret}")""",
            """testTag("\(secret)")""",
            """testTag("unterminated""",
        )
        for (input in disallowedInputs) {
            val res = ModifierSyntaxParser.parse(input)
            assertNotNull("Expected syntax error for: $input", res.error)
            assertTrue("Expected empty calls for: $input", res.calls.isEmpty())
        }
    }

    // ============================================================
    // 2. Security & Safety Budgets (>32 KB, >128 modifiers, >64 nesting)
    // ============================================================

    @Test
    fun securityBudgetsRejectOversizedInputTruncateExcessModifiersAndBoundNestingDepth() {
        val parser = ModifierParser(registry)

        // 1. >32 KB input rejected with FYRE-MOD-004
        val oversized = "padding(4.dp); ".repeat(2_500)
        assertTrue(oversized.toByteArray(Charsets.UTF_8).size > ModifierSyntaxParser.MAX_INPUT_BYTES)

        val syntaxOversized = ModifierSyntaxParser.parse(oversized)
        assertTrue(syntaxOversized.error is ModifierSyntaxError.BudgetExceeded)

        val (oversizedStyle, oversizedDiags) = FyreDiagnostics.withDiagnosticsCapture {
            parser.parse(style = oversized)
        }
        assertEquals(0, oversizedStyle.appliedCount)
        assertTrue(oversizedDiags.any { it.code == FyreDiagnosticCode.MODIFIER_SYNTAX_ERROR })

        // 2. >128 modifiers truncated at MAX_MODIFIERS and emits FYRE-MOD-004
        val manyStatements = List(140) { "padding(1.dp)" }
        val (truncatedStyle, truncatedDiags) = FyreDiagnostics.withDiagnosticsCapture {
            parser.parse(statements = manyStatements)
        }
        assertEquals(ModifierSyntaxParser.MAX_MODIFIERS, truncatedStyle.appliedCount)
        assertTrue(truncatedDiags.any { it.code == FyreDiagnosticCode.MODIFIER_SYNTAX_ERROR })

        // Single chain >128 modifiers also bounded by ModifierSyntaxParser
        val hugeChain = List(135) { "alpha(1f)" }.joinToString(".")
        assertTrue(ModifierSyntaxParser.parse(hugeChain).error is ModifierSyntaxError.BudgetExceeded)

        // 3. >64 nesting depth bounded safely without StackOverflowError
        val deepExpr = "padding(" + "(".repeat(70) + "8.dp" + ")".repeat(70) + ")"
        val deepSyntax = ModifierSyntaxParser.parse(deepExpr)
        assertTrue(deepSyntax.error is ModifierSyntaxError.MaxDepthExceeded)

        val (deepStyle, deepDiags) = FyreDiagnostics.withDiagnosticsCapture {
            parser.parse(style = deepExpr)
        }
        assertEquals(0, deepStyle.appliedCount)
        assertTrue(deepDiags.any { it.code == FyreDiagnosticCode.MODIFIER_SYNTAX_ERROR })
    }

    // ============================================================
    // 3. O(1) LRU Per-Statement Caching
    // ============================================================

    @Test
    fun lruPerStatementCachingDeduplicatesAcross50NodesAndRespectsCapacity() {
        val parser = ModifierParser(registry)
        val sharedStatements = listOf(
            "fillMaxWidth()",
            "padding(horizontal = 16.dp, vertical = 12.dp)",
            "background(#0F172A, RoundedCornerShape(12.dp))",
            "fontSize(18.sp)",
            "fontWeight(FontWeight.SemiBold)",
        )

        val (_, diags) = FyreDiagnostics.withDiagnosticsCapture {
            for (i in 1..50) {
                val node = FyreNode(
                    id = i.toLong(),
                    kind = FyreNodeKind.ELEMENT,
                    tagName = "Text",
                    initialResolvedStyleStatements = sharedStatements,
                )
                val resolved = parser.parse(node = node)
                assertEquals(sharedStatements.size, resolved.appliedCount)
            }
        }
        assertTrue("Expected zero diagnostics, got: $diags", diags.isEmpty())
        assertEquals(sharedStatements.size, parser.cacheSize)

        // Verify bounded LRU eviction
        val smallCacheParser = ModifierParser(registry, maxCacheEntries = 4)
        for (i in 1..10) {
            smallCacheParser.parse(statements = listOf("padding(${i}.dp)"))
        }
        assertEquals(4, smallCacheParser.cacheSize)

        smallCacheParser.clearCache()
        assertEquals(0, smallCacheParser.cacheSize)
    }

    // ============================================================
    // 4. All Major Modifier Categories + VSS §15.3 Overrides (Zero Issues)
    // ============================================================

    @Test
    fun allMajorModifierCategoriesAndVssTypographyContainerOverridesResolveCleanly() {
        val parser = ModifierParser(registry)
        val statements = listOf(
            // Sizing
            "fillMaxWidth(0.95f)",
            "fillMaxHeight(0.5f)",
            "fillMaxSize(1f)",
            "size(48.dp)",
            "size(width = 120.dp, height = 44.dp)",
            "width(100.dp)",
            "height(40.dp)",
            "requiredSize(32.dp)",
            "requiredWidth(80.dp)",
            "requiredHeight(36.dp)",
            "sizeIn(minWidth = 40.dp, maxWidth = 320.dp, minHeight = 20.dp, maxHeight = 200.dp)",
            "widthIn(min = 24.dp, max = 300.dp)",
            "heightIn(min = 24.dp, max = 200.dp)",
            "defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)",
            "wrapContentWidth(Alignment.CenterHorizontally, false)",
            "wrapContentHeight(Alignment.CenterVertically, false)",
            "wrapContentSize(Alignment.Center, false)",
            "aspectRatio(1.5f)",
            "weight(1f)",
            "align(Alignment.Center)",
            "matchParentSize()",
            // Padding & Offset
            "padding()",
            "padding(16.dp)",
            "padding(horizontal = 12.dp, vertical = 8.dp)",
            "padding(start = 4.dp, top = 6.dp, end = 8.dp, bottom = 10.dp)",
            "absolutePadding(left = 2.dp, top = 2.dp, right = 2.dp, bottom = 2.dp)",
            "offset(x = 4.dp, y = -2.dp)",
            "safeDrawingPadding()",
            "statusBarsPadding()",
            "navigationBarsPadding()",
            "imePadding()",
            "systemBarsPadding()",
            // Background / Gradient / Border / Clip / Shadow / Visual
            "background(#2563EB, RoundedCornerShape(12.dp))",
            "background(Brush.linearGradient(colors = [#2563EB, #7C3AED]), RoundedCornerShape(12.dp), 0.9f)",
            "border(width = 1.dp, color = Color.Gray, shape = RoundedCornerShape(12.dp))",
            "clip(CircleShape)",
            "clipToBounds()",
            "shadow(elevation = 4.dp, shape = RoundedCornerShape(12.dp), clip = true)",
            "alpha(0.85f)",
            "opacity(0.9f)",
            "zIndex(5f)",
            "rotate(15deg)",
            "scale(1.1f)",
            "scale(scaleX = 1.05f, scaleY = 0.95f)",
            "graphicsLayer(alpha = 0.95f, scaleX = 1f, scaleY = 1f, rotationZ = 5deg, translationY = 2f, shadowElevation = 4f, clip = true, shape = RoundedCornerShape(8.dp))",
            "blur(4.dp)",
            "shape(CutCornerShape(6.dp))",
            // Scroll & Animation
            "verticalScroll()",
            "horizontalScroll()",
            "animateContentSize()",
            // Interaction & Semantics
            "clickable(enabled = true)",
            "focusable(enabled = true)",
            "testTag(\"all-modifiers-node\")",
            "contentDescription(\"Comprehensive card\")",
            "semantics(mergeDescendants = true, contentDescription = \"Merged card\")",
            // VSS §15.3 Typography & Container Overrides
            "fontSize(22.sp)",
            "fontWeight(FontWeight.Bold)",
            "fontFamily(\"Inter\")",
            "fontStyle(FontStyle.Italic)",
            "color(#F8FAFC)",
            "lineHeight(28.sp)",
            "letterSpacing(0.5.sp)",
            "textAlign(TextAlign.Center)",
            "textDecoration(TextDecoration.Underline)",
            "maxLines(3)",
            "textOverflow(TextOverflow.Ellipsis)",
            "softWrap(false)",
            "containerColor(#0F172A)",
            "contentColor(Color.White)",
            "tonalElevation(6.dp)",
            "shadowElevation(4.dp)",
        )

        val (resolved, diags) = FyreDiagnostics.withDiagnosticsCapture {
            parser.parse(statements = statements)
        }

        assertTrue("Expected zero diagnostic issues, got: $diags", diags.isEmpty())
        assertEquals(statements.size, resolved.appliedCount)
        assertTrue(resolved.modifier !== Modifier)
        assertTrue(resolved.hasVerticalScroll)
        assertTrue(resolved.hasHorizontalScroll)
        assertEquals(true, resolved.clickableEnabled)
        assertEquals(5f, resolved.zIndexValue)
        assertEquals(CutCornerShape(6.dp), resolved.shape)

        // VSS §15.3 Typography assertions
        assertEquals(22.sp, resolved.textStyle.fontSize)
        assertEquals(FontWeight.Bold, resolved.textStyle.fontWeight)
        assertEquals("Inter", resolved.textStyle.fontFamilyName)
        assertEquals(FontStyle.Italic, resolved.textStyle.fontStyle)
        assertEquals(Color(0xFFF8FAFC), resolved.textStyle.color)
        assertEquals(28.sp, resolved.textStyle.lineHeight)
        assertEquals(0.5.sp, resolved.textStyle.letterSpacing)
        assertEquals(TextAlign.Center, resolved.textStyle.textAlign)
        assertEquals(TextDecoration.Underline, resolved.textStyle.textDecoration)
        assertEquals(3, resolved.textStyle.maxLines)
        assertEquals(TextOverflow.Ellipsis, resolved.textStyle.overflow)
        assertEquals(false, resolved.textStyle.softWrap)

        // VSS §15.3 Container assertions
        assertEquals(Color(0xFF0F172A), resolved.containerColor)
        assertEquals(Color.White, resolved.contentColor)
        assertEquals(6.dp, resolved.tonalElevation)
        assertEquals(4.dp, resolved.shadowElevation)
    }

    // ============================================================
    // 5. Fault Isolation (FYRE-MOD-001, FYRE-MOD-002, Remaining Valid Still Apply)
    // ============================================================

    @Test
    fun faultIsolationEmitsStructuredCodesWhilePreservingValidModifiers() {
        val parser = ModifierParser(registry)
        val node = FyreNode(id = 42L, kind = FyreNodeKind.ELEMENT, tagName = "Text")

        // Mixed within a single dot-chain AND across separate statements:
        val statements = listOf(
            "padding(16.dp).mysteryModifier(99).fontSize(20.sp)",
            "Padding(8.dp)", // casing mismatch -> FYRE-MOD-001 with suggestion 'padding'
            "fillMaxWidth(2.5f)", // out-of-range -> FYRE-MOD-002
            "size(-10.dp)", // negative -> FYRE-MOD-002
            "maxLines(0)", // non-positive -> FYRE-MOD-002
            "fontWeight(FontWeight.Bold)",
            "containerColor(#2563EB)",
            "zIndex(7f)",
        )

        val (resolved, diags) = FyreDiagnostics.withDiagnosticsCapture {
            parser.parse(statements = statements, node = node)
        }

        // Unknown modifier diagnostics (FYRE-MOD-001)
        val unknownDiags = diags.filter { it.code == FyreDiagnosticCode.UNKNOWN_MODIFIER }
        assertEquals(2, unknownDiags.size)
        assertTrue(unknownDiags.any { it.message.contains("mysteryModifier") })
        val casingDiag = unknownDiags.first { it.message.contains("Padding") }
        assertEquals("Did you mean 'padding'?", casingDiag.hint)

        // Invalid argument diagnostics (FYRE-MOD-002)
        val invalidArgDiags = diags.filter { it.code == FyreDiagnosticCode.INVALID_MODIFIER_ARGS }
        assertEquals(3, invalidArgDiags.size)
        assertTrue(invalidArgDiags.all { it.nodeID == 42L && it.tagName == "Text" })

        // All 5 valid modifiers STILL applied cleanly despite faulty siblings!
        assertEquals(5, resolved.appliedCount)
        assertEquals(20.sp, resolved.textStyle.fontSize)
        assertEquals(FontWeight.Bold, resolved.textStyle.fontWeight)
        assertEquals(Color(0xFF2563EB), resolved.containerColor)
        assertEquals(7f, resolved.zIndexValue)
        assertFalse(resolved.hasVerticalScroll)
    }
}
