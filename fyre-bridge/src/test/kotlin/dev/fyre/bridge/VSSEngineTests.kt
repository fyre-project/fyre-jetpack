package dev.fyre.bridge

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

private class VSSRecordingDelegate : FyreHostDelegate {
    data class ConsoleEntry(val level: FyreConsoleLevel, val message: String)

    private val lock = ReentrantLock()
    private val _commits = mutableListOf<RenderCommit>()
    private val _navigations = mutableListOf<FyreNavigationEvent>()
    private val _console = mutableListOf<ConsoleEntry>()
    private val _fontFaces = mutableListOf<FyreFontFacePayload>()
    private val _failures = mutableListOf<FyreNavigationFailure>()

    val commits: List<RenderCommit> get() = lock.withLock { _commits.toList() }
    val navigations: List<FyreNavigationEvent> get() = lock.withLock { _navigations.toList() }
    val consoleEntries: List<ConsoleEntry> get() = lock.withLock { _console.toList() }
    val fontFaces: List<FyreFontFacePayload> get() = lock.withLock { _fontFaces.toList() }
    val failures: List<FyreNavigationFailure> get() = lock.withLock { _failures.toList() }

    override fun hostDidEmitCommit(commit: RenderCommit) {
        lock.withLock { _commits.add(commit) }
    }

    override fun hostDidEmitNavigation(event: FyreNavigationEvent) {
        lock.withLock { _navigations.add(event) }
    }

    override fun hostDidRequestDialog(request: FyreDialogRequest) {}

    override fun hostDidEmitConsole(level: FyreConsoleLevel, message: String) {
        lock.withLock { _console.add(ConsoleEntry(level, message)) }
    }

    override fun hostDidFailNavigation(tabID: FyreTabID, url: String, errorDescription: String) {
        lock.withLock { _failures.add(FyreNavigationFailure(url = url, message = errorDescription)) }
    }

    override fun hostDidFailNavigation(tabID: FyreTabID, failure: FyreNavigationFailure) {
        lock.withLock { _failures.add(failure) }
    }

    override fun hostDidDeclareFontFace(payload: FyreFontFacePayload) {
        lock.withLock { _fontFaces.add(payload) }
    }
}

private fun findSubtree(
    root: FyreSubtreeNode,
    predicate: (FyreSubtreeNode) -> Boolean,
): FyreSubtreeNode? {
    val stack = ArrayDeque<FyreSubtreeNode>()
    stack.addLast(root)
    while (stack.isNotEmpty()) {
        val node = stack.removeLast()
        if (predicate(node)) return node
        for (i in node.children.lastIndex downTo 0) {
            stack.addLast(node.children[i])
        }
    }
    return null
}

private fun findById(explicitId: String, root: FyreSubtreeNode): FyreSubtreeNode? =
    findSubtree(root) { (it.kind == FyreNodeKind.ELEMENT || it.kind == FyreNodeKind.TEMPLATE) && it.attributes["id"] == explicitId }

private fun findByTag(tagName: String, root: FyreSubtreeNode): FyreSubtreeNode? =
    findSubtree(root) { it.kind == FyreNodeKind.ELEMENT && it.tagName == tagName }

private data class ResolvedFixture(
    val root: FyreSubtreeNode,
    val compiled: VSSCompiledStylesheetSet,
    val result: VSSResolutionResult,
)

private fun resolveStyles(
    vml: String,
    vss: String,
    baseURL: String? = "https://app.example.com/styles/app.vss",
    profile: FyreClientProfile = FyreClientProfile(target = FyreTargetPlatform.ANDROID, osVersion = "15.0"),
    viewport: FyreViewportMetrics? = FyreViewportMetrics(width = 412.0, height = 915.0, scale = 3.0),
    capabilities: FyreDialectCapabilities? = null,
    supportsCache: VSSSupportsCache = VSSSupportsCache(),
    contentType: String = "text/jetpack+vss",
    importLoader: ((String) -> VSSImportLoadResult)? = null,
): ResolvedFixture {
    val root = LocalVMLParser.parse(vml).root
    val compiled = LocalVSSEngine.compile(
        sources = listOf(VSSStylesheetSource(vss = vss, url = baseURL, contentType = contentType)),
        activeDialect = capabilities?.dialect ?: "jetpack",
        importLoader = importLoader,
    )
    val result = LocalVSSEngine.resolve(
        root = root,
        compiled = compiled,
        profile = profile,
        viewport = viewport,
        capabilities = capabilities,
        supportsCache = supportsCache,
    )
    return ResolvedFixture(root, compiled, result)
}

class VSSEngineTests {
    // MARK: - 1. Lexing, Comments & Resource Bounds (§2.3, §4)

    @Test
    fun lexingBOMCommentsAndURLPreservation() {
        val baseURL = "https://app.example.com/styles/main.vss"
        val source = "\uFEFF" + """
            /* Leading comment */
            @import url(https://cdn.example.com/tokens.vss);
            @font-face {
              font-family: "Demo";
              src: url(https://cdn.example.com/demo.ttf) format("truetype");
            }
            /* Mid comment */
            .banner {
              contentDescription("/* keep inside double quotes */");
              testTag('/* keep inside single quotes */');
              padding(/* inline comment */ 16.dp);
            }
            /* Unclosed trailing comment runs safely to EOF
            .ignored-in-comment { alpha(0f); }
        """.trimIndent()

        val parsed = LocalVSSParser.parse(source, baseURL = baseURL)
        assertTrue(parsed.diagnostics.isEmpty())
        assertEquals(1, parsed.fontFaces.size)
        assertEquals("https://cdn.example.com/demo.ttf", parsed.fontFaces[0].descriptor.sourceURL)

        val firstItem = parsed.items.first() as VSSStylesheetItem.ImportRule
        assertEquals("https://cdn.example.com/tokens.vss", firstItem.rule.rawURL)
        assertEquals("https://cdn.example.com/tokens.vss", firstItem.rule.resolvedURL)

        val rules = parsed.items.filterIsInstance<VSSStylesheetItem.StyleRule>().map { it.rule }
        assertEquals(1, rules.size)
        assertEquals(
            listOf(
                VSSRuleStatement.Modifier("""contentDescription("/* keep inside double quotes */")"""),
                VSSRuleStatement.Modifier("""testTag('/* keep inside single quotes */')"""),
                VSSRuleStatement.Modifier("padding(  16.dp)"),
            ),
            rules[0].statements,
        )
    }

    @Test
    fun oversizedStylesheetRejectedAt512KB() {
        val baseRule = ".a { padding(8.dp); }\n"
        val repeatCount = (LocalVSSLimits.maxStylesheetBytes / baseRule.toByteArray(Charsets.UTF_8).size) + 5
        val oversized = baseRule.repeat(repeatCount)
        assertTrue(oversized.toByteArray(Charsets.UTF_8).size > LocalVSSLimits.maxStylesheetBytes)

        val parsed = LocalVSSParser.parse(oversized)
        assertTrue(parsed.items.isEmpty())
        assertTrue(parsed.fontFaces.isEmpty())
        assertEquals(1, parsed.diagnostics.size)
        assertEquals(VSSDiagnostic.Severity.WARNING, parsed.diagnostics[0].severity)
        assertTrue(parsed.diagnostics[0].message.contains("${LocalVSSLimits.maxStylesheetBytes}"))

        val validSized = ".ok { padding(4.dp); }" + " ".repeat(1_000)
        val validParsed = LocalVSSParser.parse(validSized)
        assertTrue(validParsed.diagnostics.isEmpty())
        assertEquals(1, validParsed.items.size)
    }

    @Test
    fun nestingDepthCap64EnforcedForRulesAndAtRules() {
        val deepDepth = LocalVSSLimits.maxNestingDepth + 4
        val nestedStyle = buildString {
            for (i in 0 until deepDepth) append(".n$i { ")
            append("padding(4.dp);")
            repeat(deepDepth) { append(" }") }
            append("\n.after { alpha(1f); }")
        }

        val parsedRules = LocalVSSParser.parse(nestedStyle)
        assertTrue(parsedRules.diagnostics.any { it.message.contains("nesting depth") })
        assertTrue(
            parsedRules.items.filterIsInstance<VSSStylesheetItem.StyleRule>()
                .any { it.rule.statements == listOf(VSSRuleStatement.Modifier("alpha(1f)")) },
        )

        val nestedMedia = buildString {
            repeat(deepDepth) { append("@media screen { ") }
            append(".deep { padding(2.dp); }")
            repeat(deepDepth) { append(" }") }
            append("\n.survivor { padding(12.dp); }")
        }

        val parsedMedia = LocalVSSParser.parse(nestedMedia)
        assertTrue(parsedMedia.diagnostics.any { it.message.contains("nesting depth") })
        assertTrue(
            parsedMedia.items.filterIsInstance<VSSStylesheetItem.StyleRule>()
                .any { it.rule.statements == listOf(VSSRuleStatement.Modifier("padding(12.dp)")) },
        )
    }

    @Test
    fun urlSchemeSanitizationRejectsUnsafeSchemesAndResolvesRelative() {
        val httpsBase = "https://app.example.com/styles/app.vss"
        val localFileBase = "file:///tmp/fyre/styles/app.vss"

        assertNull(LocalVSSParser.resolveAndSanitizeURL("javascript:alert(1)", httpsBase))
        assertNull(LocalVSSParser.resolveAndSanitizeURL("JaVa\tScRiPt:alert(1)", httpsBase))
        assertNull(LocalVSSParser.resolveAndSanitizeURL("vbscript:msgbox(1)", httpsBase))
        assertNull(LocalVSSParser.resolveAndSanitizeURL("https://example.com/a\nb.vss", httpsBase))
        assertNull(LocalVSSParser.resolveAndSanitizeURL("file:///etc/passwd", httpsBase))
        assertNull(LocalVSSParser.resolveAndSanitizeURL("file:///etc/passwd", null))
        assertNull(LocalVSSParser.resolveAndSanitizeURL("file://evil.example/share/a.vss", localFileBase))
        assertNull(LocalVSSParser.resolveAndSanitizeURL("data:text/vss;base64,LmEge30=", httpsBase, allowDataScheme = false))
        assertNotNull(LocalVSSParser.resolveAndSanitizeURL("data:font/ttf;base64,AAAA", httpsBase, allowDataScheme = true))

        assertEquals(
            "file:///tmp/fyre/styles/tokens.vss",
            LocalVSSParser.resolveAndSanitizeURL("file:///tmp/fyre/styles/tokens.vss", localFileBase),
        )
        assertEquals(
            "https://app.example.com/styles/tokens.vss",
            LocalVSSParser.resolveAndSanitizeURL("./tokens.vss", httpsBase),
        )
        assertEquals(
            "https://app.example.com/shared/base.vss",
            LocalVSSParser.resolveAndSanitizeURL("../shared/base.vss", httpsBase),
        )

        val vss = """
            @import url("javascript:alert(1)");
            @import url("vbscript:msgbox(1)");
            @import url("file:///etc/passwd");
            @import url("data:text/vss;base64,LmEge30=");
            @font-face { font-family: "EvilJS"; src: url("javascript:alert(1)"); }
            @font-face { font-family: "EvilVB"; src: url("vbscript:evil()"); }
            @font-face { font-family: "RemoteFile"; src: url("file:///etc/passwd"); }
            @font-face {
              font-family: "SafeFont";
              src: url("javascript:bad()"), url("../fonts/Safe.ttf") format("truetype");
            }
        """.trimIndent()

        val parsed = LocalVSSParser.parse(vss, baseURL = httpsBase)
        assertTrue(parsed.items.filterIsInstance<VSSStylesheetItem.ImportRule>().isEmpty())
        assertEquals(1, parsed.fontFaces.size)
        assertEquals("SafeFont", parsed.fontFaces[0].descriptor.family)
        assertEquals("https://app.example.com/fonts/Safe.ttf", parsed.fontFaces[0].descriptor.sourceURL)
        assertTrue(parsed.diagnostics.size >= 7)
    }

    // MARK: - 2. Selectors, Specificity, Combinators & Pseudo-Classes (§5)

    @Test
    fun caseSensitiveTagClassIdUniversalAndInertSubtrees() {
        val vml = """
            <vml>
              <head>
                <meta name="x" content="y"/>
                <style>.unused { alpha(0f); }</style>
              </head>
              <body>
                <Column id="Main" class="Card Primary">
                  <column id="main" class="card">
                    <Text id="leaf">Hello</Text>
                  </column>
                  <template id="tpl">
                    <Column id="InsideTpl" class="Card"/>
                  </template>
                </Column>
              </body>
            </vml>
        """.trimIndent()
        val vss = """
            * { tag("star"); }
            Column { tag("Column-upper"); }
            column { tag("column-lower"); }
            .Card { tag("Card-upper"); }
            .card { tag("card-lower"); }
            #Main { tag("Main-upper"); }
            #main { tag("main-lower"); }
        """.trimIndent()

        val (root, _, res) = resolveStyles(vml, vss)
        val map = res.statementsByNodeID
        val mainCol = findById("Main", root)!!
        val lowerCol = findById("main", root)!!
        val leaf = findById("leaf", root)!!
        val meta = findByTag("meta", root)!!
        val tpl = findById("tpl", root)!!
        val insideTpl = findById("InsideTpl", root)!!

        assertEquals(
            listOf("""tag("star")""", """tag("Column-upper")""", """tag("Card-upper")""", """tag("Main-upper")"""),
            map[mainCol.id],
        )
        assertEquals(
            listOf("""tag("star")""", """tag("column-lower")""", """tag("card-lower")""", """tag("main-lower")"""),
            map[lowerCol.id],
        )
        assertEquals(listOf("""tag("star")"""), map[leaf.id])

        assertTrue(meta.id in map)
        assertNull(map[meta.id])
        assertNull(map[tpl.id])
        assertNull(map[insideTpl.id])
    }

    @Test
    fun attributeSelectorsAllSixOperatorsAndCaseFlags() {
        val vml = """
            <Column>
              <Text id="t1"
                    disabled=""
                    role="Destructive"
                    tags="alpha Active beta"
                    lang="en-US"
                    dataTier="pro-max"
                    href="/docs/Report.PDF"
                    title="Big SALE Today"/>
              <Text id="t2"
                    role="normal"
                    tags="alpha beta"
                    lang="english"
                    datatier="pro-max"
                    href="/docs/report.txt"
                    title="Regular price"/>
            </Column>
        """.trimIndent()
        val vss = """
            [disabled] { m("exists"); }
            [role="Destructive"] { m("eq-exact"); }
            [role="destructive"] { m("eq-wrong-case"); }
            [role="destructive" i] { m("eq-i"); }
            [role="destructive" s] { m("eq-s-miss"); }
            [tags~="Active"] { m("includes-exact"); }
            [tags~="active" i] { m("includes-i"); }
            [lang|="en"] { m("dash-match"); }
            [dataTier^="pro"] { m("prefix-exact"); }
            [dataTier^="PRO" i] { m("prefix-i"); }
            [href$=".PDF"] { m("suffix-exact"); }
            [href$=".pdf" i] { m("suffix-i"); }
            [href$=".pdf" s] { m("suffix-s-miss"); }
            [title*="SALE"] { m("sub-exact"); }
            [title*="sale" i] { m("sub-i"); }
            [title*="sale" s] { m("sub-s-miss"); }
        """.trimIndent()

        val (root, _, res) = resolveStyles(vml, vss)
        val t1 = findById("t1", root)!!
        val t2 = findById("t2", root)!!

        assertEquals(
            listOf(
                """m("exists")""",
                """m("eq-exact")""",
                """m("eq-i")""",
                """m("includes-exact")""",
                """m("includes-i")""",
                """m("dash-match")""",
                """m("prefix-exact")""",
                """m("prefix-i")""",
                """m("suffix-exact")""",
                """m("suffix-i")""",
                """m("sub-exact")""",
                """m("sub-i")""",
            ),
            res.statementsByNodeID[t1.id],
        )
        assertEquals(emptyList<String>(), res.statementsByNodeID[t2.id])
    }

    @Test
    fun combinatorsLogicalStructuralAndSlotSelectors() {
        val vml = """
            <vml id="docroot">
              <Column id="list">
                <Text id="i1" class="a">One</Text>
                <Text id="i2" class="b">Two</Text>
                <Box id="i3" class="a"/>
                <Text id="i4" class="a">Four</Text>
              </Column>
              <Card id="card">
                <Text id="hdr" template="header">Header</Text>
                <Badge id="badge"/>
              </Card>
              <Box id="onlyWrap"><Text id="only">Solo</Text></Box>
            </vml>
        """.trimIndent()

        val vss = """
            :root { m("root"); }
            Column > Text { m("child"); }
            vml Text { m("desc"); }
            #i1 + Text { m("next-sib"); }
            #i1 ~ Text { m("sub-sib"); }
            :first-child { m("first"); }
            :last-child { m("last"); }
            :only-child { m("only"); }
            :empty { m("empty"); }
            #list > :nth-child(odd) { m("odd"); }
            #list > :nth-child(2n of .a) { m("2n-of-a"); }
            #list > :nth-last-child(1) { m("last-via-nth"); }
            :where(#i2) { m("where-zero-spec"); }
            :is(#i2, .b) { m("is-id-spec"); }
            #list > :not(.b) { m("not-b"); }
            Card:has(> Badge) { m("has-badge"); }
            Card::slot(header) { m("slot-header"); }
        """.trimIndent()

        val (root, _, res) = resolveStyles(vml, vss)
        val map = res.statementsByNodeID

        assertTrue("""m("root")""" in map[findById("docroot", root)!!.id]!!)
        assertTrue("""m("child")""" in map[findById("i1", root)!!.id]!!)
        assertTrue("""m("first")""" in map[findById("i1", root)!!.id]!!)
        assertTrue("""m("odd")""" in map[findById("i1", root)!!.id]!!)

        val i2Mods = map[findById("i2", root)!!.id]!!
        assertTrue("""m("next-sib")""" in i2Mods)
        assertTrue("""m("sub-sib")""" in i2Mods)
        assertFalse("""m("not-b")""" in i2Mods)
        // :where(#i2) has specificity (0,0,0) < :is(#i2, .b) which has specificity (1,0,0).
        assertTrue(i2Mods.indexOf("""m("where-zero-spec")""") < i2Mods.indexOf("""m("is-id-spec")"""))

        val i3Mods = map[findById("i3", root)!!.id]!!
        assertTrue("""m("empty")""" in i3Mods)
        assertTrue("""m("2n-of-a")""" in i3Mods)

        val i4Mods = map[findById("i4", root)!!.id]!!
        assertTrue("""m("last")""" in i4Mods)
        assertTrue("""m("last-via-nth")""" in i4Mods)

        assertTrue("""m("only")""" in map[findById("only", root)!!.id]!!)
        assertTrue("""m("has-badge")""" in map[findById("card", root)!!.id]!!)
        assertTrue("""m("slot-header")""" in map[findById("hdr", root)!!.id]!!)
    }

    @Test
    fun interactiveAndStatePseudoClasses() {
        val vml = """
            <Column id="form">
              <OutlinedTextField id="emptyReq" required="true" placeholder="Email" value=""/>
              <OutlinedTextField id="filled" placeholder="Name" value="Ada"/>
              <Switch id="swOn" checked="true"/>
              <Button id="btnDisabled" enabled="false"><Text>No</Text></Button>
              <Button id="btnHover"><Text>Go</Text></Button>
            </Column>
        """.trimIndent()
        val baseRoot = LocalVMLParser.parse(vml).root

        // Inject live hover/active/focus/focusVisible on nodes directly to test all interactive states.
        val emptyReqId = findById("emptyReq", baseRoot)!!.id
        val btnHoverId = findById("btnHover", baseRoot)!!.id

        fun withStates(node: FyreSubtreeNode): FyreSubtreeNode {
            val nextStates = when (node.id) {
                emptyReqId -> node.interactionStates + FyreInteractionStates.FOCUS + FyreInteractionStates.FOCUS_VISIBLE
                btnHoverId -> node.interactionStates + FyreInteractionStates.HOVER + FyreInteractionStates.ACTIVE
                else -> node.interactionStates
            }
            return node.copy(interactionStates = nextStates, children = node.children.map(::withStates))
        }

        val styledTree = withStates(baseRoot)
        val vss = """
            :focus-within { m("focus-within"); }
            :focus { m("focus"); }
            :focus-visible { m("focus-visible"); }
            :hover { m("hover"); }
            :active { m("active"); }
            :disabled { m("disabled"); }
            :enabled { m("enabled"); }
            :checked { m("checked"); }
            :invalid { m("invalid"); }
            :placeholder-shown { m("placeholder"); }
        """.trimIndent()

        val compiled = LocalVSSEngine.compile(listOf(VSSStylesheetSource(vss)))
        val res = LocalVSSEngine.resolve(styledTree, compiled, FyreClientProfile())
        val map = res.statementsByNodeID

        val formMods = map[findById("form", styledTree)!!.id]!!
        assertTrue("""m("focus-within")""" in formMods)

        val emptyReqMods = map[emptyReqId]!!
        assertTrue("""m("focus")""" in emptyReqMods)
        assertTrue("""m("focus-visible")""" in emptyReqMods)
        assertTrue("""m("invalid")""" in emptyReqMods)
        assertTrue("""m("placeholder")""" in emptyReqMods)

        val filledMods = map[findById("filled", styledTree)!!.id]!!
        assertFalse("""m("placeholder")""" in filledMods)
        assertFalse("""m("invalid")""" in filledMods)

        val swOnMods = map[findById("swOn", styledTree)!!.id]!!
        assertTrue("""m("checked")""" in swOnMods)

        val btnDisabledMods = map[findById("btnDisabled", styledTree)!!.id]!!
        assertTrue("""m("disabled")""" in btnDisabledMods)
        assertFalse("""m("enabled")""" in btnDisabledMods)

        val btnHoverMods = map[btnHoverId]!!
        assertTrue("""m("hover")""" in btnHoverMods)
        assertTrue("""m("active")""" in btnHoverMods)
        assertTrue("""m("enabled")""" in btnHoverMods)
    }

    // MARK: - 3. CSS Nesting Level 1 & §6.1 Brace Disambiguation

    @Test
    fun cssNestingAndStatementBraceDisambiguation() {
        val vml = """
            <Column id="card" class="card">
              <Text id="title" class="title">Title</Text>
              <Button id="btn" class="primary"><Text>Tap</Text></Button>
            </Column>
        """.trimIndent()
        val vss = """
            .card {
              padding(16.dp);
              customMeta(config = { a: 1, b: [2, { c: 3 }] });

              > Text.title {
                fontSize(20.sp);
              }

              & .primary {
                fillMaxWidth();
              }

              @media (prefers-color-scheme: dark) {
                background(#1e293b);
              }
            }
        """.trimIndent()

        val (root, _, res) = resolveStyles(
            vml,
            vss,
            profile = FyreClientProfile(colorScheme = FyreColorScheme.DARK),
        )
        val map = res.statementsByNodeID
        assertEquals(
            listOf("padding(16.dp)", "customMeta(config = { a: 1, b: [2, { c: 3 }] })", "background(#1e293b)"),
            map[findById("card", root)!!.id],
        )
        assertEquals(listOf("fontSize(20.sp)"), map[findById("title", root)!!.id])
        assertEquals(listOf("fillMaxWidth()"), map[findById("btn", root)!!.id])
    }

    // MARK: - 4. Custom Properties, var() Cycles/4KB Cap, attr() All 10 Types, reset;, Inline Folding

    @Test
    fun customPropertiesInheritanceVarCyclesDepthAnd4KBExpansionCap() {
        val vml = """
            <Column id="parent">
              <Box id="box" class="card compact"/>
            </Column>
        """.trimIndent()
        val vss = """
            :root {
              --pad: 16.dp;
              --bg: #ffffff;
              --cycA: var(--cycB);
              --cycB: var(--cycA);
            }
            .card {
              padding(var(--pad));
              background(var(--bg));
              cycFallback(var(--cycA, safe));
              cycNoFallback(var(--cycA));
              missingNoFallback(var(--doesNotExist));
            }
            .card.compact {
              --pad: 8.dp;
            }
        """.trimIndent()

        val (root, _, res) = resolveStyles(vml, vss)
        val box = findById("box", root)!!
        assertEquals(
            listOf("padding(8.dp)", "background(#ffffff)", "cycFallback(safe)"),
            res.statementsByNodeID[box.id],
        )
        assertEquals(2, res.diagnostics.size)

        // Billion-laughs exponential expansion bomb capped at 4,096 bytes while keeping valid survivor!
        val bombVSS = """
            :root {
              --v0: "0123456789abcdef";
              --v1: var(--v0) var(--v0) var(--v0) var(--v0);
              --v2: var(--v1) var(--v1) var(--v1) var(--v1);
              --v3: var(--v2) var(--v2) var(--v2) var(--v2);
              --v4: var(--v3) var(--v3) var(--v3) var(--v3);
            }
            #box {
              huge(var(--v4));
              padding(4.dp);
            }
        """.trimIndent()
        val (bombRoot, _, bombRes) = resolveStyles(vml, bombVSS)
        assertEquals(listOf("padding(4.dp)"), bombRes.statementsByNodeID[findById("box", bombRoot)!!.id])
        assertTrue(
            bombRes.diagnostics.any {
                it.message.contains("${LocalVSSLimits.maxVarExpandedBytes}") ||
                    it.message.contains("step budget")
            },
        )

        // Deep var chain exceeding maxVarExpansionDepth (32) rejected cleanly.
        val deepVars = buildString {
            append(":root {\n  --d0: 1;\n")
            for (i in 1..35) append("  --d$i: var(--d${i - 1});\n")
            append("}\n#box { tooDeep(var(--d35)); ok(1); }")
        }
        val (deepRoot, _, deepRes) = resolveStyles(vml, deepVars)
        assertEquals(listOf("ok(1)"), deepRes.statementsByNodeID[findById("box", deepRoot)!!.id])
        assertTrue(deepRes.diagnostics.any { it.message.contains("${LocalVSSLimits.maxVarExpansionDepth}") })
    }

    @Test
    fun attrSubstitutionAll10TypesValidationAndInjectionRejection() {
        val vml = """
            <Column id="ok"
                    data-str='Hi "Bob"'
                    data-num="-12.5"
                    data-int="42"
                    data-len="16dp"
                    data-color="#2563eb"
                    data-composecolor="Color.Red"
                    data-angle="45deg"
                    data-url="https://cdn.example.com/bg.png"
                    data-bool="TRUE"
                    data-ident="headline"
                    data-any="custom(1, [2])"
                    dataCase="99"/>
        """.trimIndent()
        val vss = """
            :root { --fallback-color: #ef4444; }
            #ok {
              label(attr(data-str));
              strTyped(attr(data-str type(<string>)));
              num(attr(data-num type(<number>)));
              intVal(attr(data-int type(<integer>)));
              len(attr(data-len type(<length>)));
              fg(attr(data-color type(<color>)));
              fgCompose(attr(data-composecolor type(<color>)));
              rot(attr(data-angle type(<angle>)));
              img(attr(data-url type(<url>)));
              flag(attr(data-bool type(<boolean>)));
              idTok(attr(data-ident type(<ident>)));
              rawTok(attr(data-any type(*)));
              caseHit(attr(dataCase type(<integer>)));
              caseMissFallback(attr(datacase type(<integer>), 7));
              invalidTypeFallback(attr(data-str type(<number>), 10));
              missingFallbackVar(attr(data-missing type(<color>), var(--fallback-color)));
              missingNoFallback(attr(data-nope type(<number>)));
              invalidNoFallback(attr(data-num type(<integer>)));
              unsafeURLNoFallback(attr(data-str type(<url>)));
              survivor();
            }
        """.trimIndent()

        val (root, _, res) = resolveStyles(vml, vss)
        val ok = findById("ok", root)!!
        assertEquals(
            listOf(
                """label("Hi \"Bob\"")""",
                """strTyped("Hi \"Bob\"")""",
                "num(-12.5)",
                "intVal(42)",
                "len(16dp)",
                "fg(#2563eb)",
                "fgCompose(Color.Red)",
                "rot(45deg)",
                """img(url("https://cdn.example.com/bg.png"))""",
                "flag(true)",
                "idTok(headline)",
                "rawTok(custom(1, [2]))",
                "caseHit(99)",
                "caseMissFallback(7)",
                "invalidTypeFallback(10)",
                "missingFallbackVar(#ef4444)",
                "survivor()",
            ),
            res.statementsByNodeID[ok.id],
        )
        assertEquals(3, res.diagnostics.size)

        // Injection & Java float suffix rejection (`12f`/`12d`).
        val evilVML = """<Box id="evil" bad-any="a(); b()" bad-url="javascript:alert(1)" bad-color="notacolor" bad-angle="45px" bad-len="12bogus" bad-bool="maybe" bad-ident="two words" bad-num="12f"/>"""
        val evilVSS = """
            #evil {
              m1(attr(bad-any type(*), safe1));
              m2(attr(bad-url type(<url>), safe2));
              m3(attr(bad-color type(<color>), safe3));
              m4(attr(bad-angle type(<angle>), safe4));
              m5(attr(bad-len type(<length>), safe5));
              m6(attr(bad-bool type(<boolean>), safe6));
              m7(attr(bad-ident type(<ident>), safe7));
              m8(attr(bad-num type(<number>), safe8));
            }
        """.trimIndent()
        val (evilRoot, _, evilRes) = resolveStyles(evilVML, evilVSS)
        assertEquals(
            listOf("m1(safe1)", "m2(safe2)", "m3(safe3)", "m4(safe4)", "m5(safe5)", "m6(safe6)", "m7(safe7)", "m8(safe8)"),
            evilRes.statementsByNodeID[findById("evil", evilRoot)!!.id],
        )
    }

    @Test
    fun resetAndUnifiedInlineFoldingEvenWithZeroStylesheets() = runTest {
        val vml = """
            <Column id="wrap">
              <Button id="btn" class="unstyled" style="--accent: #10b981; alpha(0.95f);">Save</Button>
              <Button id="inlineReset" style="reset; padding(4.dp);">Inline Reset</Button>
            </Column>
        """.trimIndent()
        val vss = """
            @layer base, utilities;
            @layer base {
              :root { --accent: #2563eb; }
              Button { padding(12.dp); background(#cccccc); }
            }
            @layer utilities {
              .unstyled { reset; containerColor(var(--accent)); }
            }
        """.trimIndent()

        val (root, _, res) = resolveStyles(vml, vss)
        assertEquals(
            listOf("containerColor(#10b981)", "alpha(0.95f)"),
            res.statementsByNodeID[findById("btn", root)!!.id],
        )
        assertEquals(
            listOf("padding(4.dp)"),
            res.statementsByNodeID[findById("inlineReset", root)!!.id],
        )

        // Zero-stylesheet document activates VSS automatically on inline --*, var(), or reset;
        val host = LocalVMLMockHost()
        host.delegate = VSSRecordingDelegate()
        val tabID = host.createTab(null, GeometrySnapshot())
        val zeroSheetVML = """
            <Column id="parent" style="--pad: 14.dp; padding(var(--pad));">
              <Text id="child" style="padding(var(--pad)); alpha(0.9f);">No Sheet</Text>
              <Button id="resetOnly" style="padding(4.dp); reset; fillMaxWidth();">Reset</Button>
            </Column>
        """.trimIndent()
        val commit = host.loadVML(zeroSheetVML, tabID)!!
        val loadedRoot = (commit.ops.first() as RenderOp.ResetDocument).root
        assertEquals(listOf("padding(14.dp)"), findById("parent", loadedRoot)!!.resolvedStyleStatements)
        assertEquals(listOf("padding(14.dp)", "alpha(0.9f)"), findById("child", loadedRoot)!!.resolvedStyleStatements)
        assertEquals(listOf("fillMaxWidth()"), findById("resetOnly", loadedRoot)!!.resolvedStyleStatements)
    }

    // MARK: - 5. At-Rules (@layer, @import, @media, @supports, @font-face) (§9)

    @Test
    fun cascadeLayersHierarchyAndUnlayeredPriority() {
        val vml = """<Button id="b" class="btn util">Click</Button>"""
        val vss = """
            @layer tokens, base, components, utilities;
            Button { m("unlayered-first-in-source"); }
            @layer utilities { .util { m("utilities"); } }
            @layer { .btn { m("anon-after-declared"); } }
            @layer components {
              .btn { m("components-parent"); }
              @layer buttons { #b { m("components.buttons-nested"); } }
            }
            @layer components.buttons { .btn { m("components.buttons-dotted"); } }
            @layer base { #b { m("base-id"); } }
        """.trimIndent()

        val (root, _, res) = resolveStyles(vml, vss)
        assertEquals(
            listOf(
                """m("base-id")""",
                """m("components.buttons-dotted")""",
                """m("components.buttons-nested")""",
                """m("components-parent")""",
                """m("utilities")""",
                """m("anon-after-declared")""",
                """m("unlayered-first-in-source")""",
            ),
            res.statementsByNodeID[findById("b", root)!!.id],
        )
    }

    @Test
    fun importRulesLayerSupportsMediaDepthCap8CycleBreakingAndLateRejection() {
        val mainURL = "https://app.example.com/styles/main.vss"
        val sheets = mapOf(
            "https://app.example.com/styles/tokens.vss" to """:root { --accent: #38bdf8; } .btn { m("from-tokens"); }""",
            "https://app.example.com/shared/dark-buttons.vss" to """.btn { m("from-dark-supported"); color(var(--accent)); }""",
            "https://app.example.com/styles/late.vss" to """.btn { m("from-late-MUST-NOT-APPLY"); }""",
        )

        val mainVSS = """
            @charset "utf-8";
            @layer tokens, components, utilities;
            @import url("./tokens.vss") layer(tokens);
            @import "../shared/dark-buttons.vss" layer(components.buttons) supports(padding()) (prefers-color-scheme: dark);
            @layer utilities { .btn { m("from-utilities"); } }
            @import url("./late.vss");
        """.trimIndent()

        val caps = FyreDialectCapabilities(
            dialect = "jetpack",
            supportedElements = setOf("Button"),
            supportedModifiers = setOf("padding"),
        )
        val vml = """<Button id="btn" class="btn">Go</Button>"""

        val (darkRoot, darkCompiled, darkRes) = resolveStyles(
            vml = vml,
            vss = mainVSS,
            baseURL = mainURL,
            profile = FyreClientProfile(target = FyreTargetPlatform.ANDROID, osVersion = "15.0", colorScheme = FyreColorScheme.DARK),
            capabilities = caps,
        ) { url ->
            sheets[url]?.let { VSSImportLoadResult.Loaded(it, "text/jetpack+vss") } ?: VSSImportLoadResult.NotFound
        }

        assertTrue(darkCompiled.diagnostics.any { it.message.contains("@import must precede") })
        val btnId = findById("btn", darkRoot)!!.id
        assertEquals(
            listOf("""m("from-tokens")""", """m("from-dark-supported")""", "color(#38bdf8)", """m("from-utilities")"""),
            darkRes.statementsByNodeID[btnId],
        )

        val lightRes = LocalVSSEngine.resolve(
            darkRoot,
            darkCompiled,
            FyreClientProfile(target = FyreTargetPlatform.ANDROID, osVersion = "15.0", colorScheme = FyreColorScheme.LIGHT),
            capabilities = caps,
        )
        assertEquals(
            listOf("""m("from-tokens")""", """m("from-utilities")"""),
            lightRes.statementsByNodeID[btnId],
        )

        // Depth cap 8: s0 -> s1 -> ... -> s9 loads s0..s8 and skips s9.
        val depthSheets = (0..9).associate { i ->
            val u = "https://app.example.com/s$i.vss"
            val body = if (i < 9) """@import "./s${i + 1}.vss"; .btn { m("s$i"); }""" else """.btn { m("s9-blocked"); }"""
            u to body
        }
        val s0 = "https://app.example.com/s0.vss"
        val depthCompiled = LocalVSSEngine.compile(
            sources = listOf(VSSStylesheetSource(depthSheets[s0]!!, s0)),
            activeDialect = "jetpack",
        ) { url ->
            depthSheets[url]?.let { VSSImportLoadResult.Loaded(it, "text/jetpack+vss") } ?: VSSImportLoadResult.NotFound
        }
        assertTrue(depthCompiled.diagnostics.any { it.message.contains("maximum @import depth") })
        val depthMods = LocalVSSEngine.resolve(darkRoot, depthCompiled, FyreClientProfile()).statementsByNodeID[btnId]!!
        assertTrue("""m("s8")""" in depthMods)
        assertFalse("""m("s9-blocked")""" in depthMods)

        // Cycle breaking: a.vss -> b.vss -> a.vss.
        val aURL = "https://app.example.com/a.vss"
        val bURL = "https://app.example.com/b.vss"
        val cycleSheets = mapOf(
            aURL to """@import "./b.vss"; .btn { m("a"); }""",
            bURL to """@import "./a.vss"; .btn { m("b"); }""",
        )
        val cycleCompiled = LocalVSSEngine.compile(
            sources = listOf(VSSStylesheetSource(cycleSheets[aURL]!!, aURL)),
            activeDialect = "jetpack",
        ) { url ->
            cycleSheets[url]?.let { VSSImportLoadResult.Loaded(it, "text/jetpack+vss") } ?: VSSImportLoadResult.NotFound
        }
        assertTrue(cycleCompiled.diagnostics.any { it.message.contains("cycle") })
        val cycleMods = LocalVSSEngine.resolve(darkRoot, cycleCompiled, FyreClientProfile()).statementsByNodeID[btnId]!!
        assertEquals(listOf("""m("b")""", """m("a")"""), cycleMods)
    }

    @Test
    fun mediaQueryComprehensiveEvaluationAllSpecFeatures() {
        fun eval(query: String, profile: FyreClientProfile, viewport: FyreViewportMetrics? = null): Boolean =
            VSSMediaEvaluator.evaluate(LocalVSSParser.parseMediaQueryList(query), profile, viewport)

        val xrProfile = FyreClientProfile(
            target = FyreTargetPlatform.ANDROID_XR,
            osVersion = "16.1",
            input = FyrePrimaryInput.GAZE,
            spatial = FyreSpatialMode.IMMERSIVE,
            orientation = FyreInterfaceOrientation.LANDSCAPE,
            horizontalSizeClass = FyreSizeClass.REGULAR,
            verticalSizeClass = FyreSizeClass.COMPACT,
            gamut = FyreColorGamut.P3,
            colorScheme = FyreColorScheme.DARK,
            contrast = FyreContrastMode.INCREASED,
            reducedMotion = true,
            reducedTransparency = true,
            layoutDirection = FyreLayoutDirection.RTL,
        )
        val wideVP = FyreViewportMetrics(width = 900.0, height = 600.0)

        assertTrue(eval("(prefers-color-scheme: dark)", xrProfile))
        assertFalse(eval("(prefers-color-scheme: light)", xrProfile))
        assertTrue(eval("(prefers-reduced-motion: reduce)", xrProfile))
        assertTrue(eval("(prefers-reduced-motion)", xrProfile))
        assertTrue(eval("(prefers-contrast: more)", xrProfile))
        assertFalse(eval("(prefers-contrast: no-preference)", xrProfile))
        assertTrue(eval("(prefers-reduced-transparency: reduce)", xrProfile))
        assertTrue(eval("(orientation: landscape)", xrProfile, wideVP))
        assertTrue(eval("(orientation: portrait)", xrProfile, FyreViewportMetrics(390.0, 844.0)))
        assertTrue(eval("(color-gamut: p3)", xrProfile))
        assertTrue(eval("(color-gamut: srgb)", xrProfile))
        assertFalse(eval("(color-gamut: rec2020)", xrProfile))
        assertTrue(eval("(hover: hover)", xrProfile))
        assertTrue(eval("(pointer: coarse)", xrProfile))

        assertTrue(eval("(target: android-xr)", xrProfile))
        assertFalse(eval("(target: android)", xrProfile))
        assertTrue(eval("(input: gaze)", xrProfile))
        assertTrue(eval("(h-size: regular)", xrProfile))
        assertTrue(eval("(v-size: compact)", xrProfile))
        assertTrue(eval("(spatial: immersive)", xrProfile))
        assertTrue(eval("(spatial)", xrProfile))
        assertTrue(eval("(dir: rtl)", xrProfile))

        assertTrue(eval("(min-width: 768px)", xrProfile, wideVP))
        assertFalse(eval("(max-width: 768px)", xrProfile, wideVP))
        assertTrue(eval("(width >= 768px)", xrProfile, wideVP))
        assertTrue(eval("(600px <= width <= 1024px)", xrProfile, wideVP))
        assertFalse(eval("(600px <= width <= 800px)", xrProfile, wideVP))
        assertTrue(eval("(height = 600px)", xrProfile, wideVP))
        assertTrue(eval("(os >= 15.0)", xrProfile))
        assertFalse(eval("(os >= 16.2)", xrProfile))
        assertTrue(eval("(14.0 <= os <= 16.1)", xrProfile))

        assertTrue(eval("(target: wear-os), (target: android-xr)", xrProfile))
        assertTrue(eval("(target: android) or (spatial: immersive)", xrProfile))
        assertTrue(eval("(target: android-xr) and (prefers-color-scheme: dark) and (width >= 768px)", xrProfile, wideVP))
        assertTrue(eval("not (target: wear-os)", xrProfile))
        assertTrue(eval("screen and (dir: rtl)", xrProfile))
        assertFalse(eval("print", xrProfile))
        assertTrue(eval("not print", xrProfile))

        val tabletPointer = FyreClientProfile(
            target = FyreTargetPlatform.TABLET,
            osVersion = "15.0",
            input = FyrePrimaryInput.POINTER,
            gamut = FyreColorGamut.SRGB,
            colorScheme = FyreColorScheme.LIGHT,
        )
        assertTrue(eval("(target: tablet)", tabletPointer))
        assertTrue(eval("(hover: hover) and (pointer: fine)", tabletPointer))
        assertTrue(eval("(spatial: none)", tabletPointer))
        assertFalse(eval("(spatial)", tabletPointer))
        assertFalse(eval("(color-gamut: p3)", tabletPointer))

        val tvProfile = FyreClientProfile(target = FyreTargetPlatform.ANDROID_TV, input = FyrePrimaryInput.FOCUS)
        assertTrue(eval("(target: android-tv) and (hover: none) and (pointer: none)", tvProfile))

        val foldableProfile = FyreClientProfile(target = FyreTargetPlatform.FOLDABLE)
        assertTrue(eval("(target: foldable)", foldableProfile))

        val wearProfile = FyreClientProfile(target = FyreTargetPlatform.WEAR_OS)
        assertTrue(eval("(target: wear-os) and (input: crown)", wearProfile))
    }

    @Test
    fun supportsEvaluationMemoizationAndInvalidation() = runTest {
        val probeCount = AtomicInteger(0)
        val caps1 = FyreDialectCapabilities(
            dialect = "jetpack",
            supportedElements = setOf("Column", "LazyColumn"),
            supportedModifiers = setOf("padding", "shadow", "clickable"),
            supportsModifierSignature = { query ->
                probeCount.incrementAndGet()
                query == "shadow(elevation: 4.dp)"
            },
        )

        val vss = """
            @supports (element(LazyColumn)) { .x { m("el-hit"); } }
            @supports (element(lazycolumn)) { .x { m("el-wrong-case"); } }
            @supports (shadow) { .x { m("bare-mod"); } }
            @supports not (unknownModifier) { .x { m("not-unknown"); } }
            @supports (padding) and (shadow(elevation: 4.dp)) { .x { m("sig-1"); } }
            @supports (shadow(   elevation:   4.dp   )) or (unknownModifier) { .x { m("sig-2-cached"); } }
            @supports (shadow(elevation: bogus)) { .x { m("sig-false"); } }
            @supports (not-valid-syntax???) { .x { m("malformed-false"); } }
            @supports not (not-valid-syntax???) { .x { m("not-malformed-false"); } }
        """.trimIndent()

        val vml = """<Column id="x" class="x"/>"""
        val cache = VSSSupportsCache()
        val (root, compiled, res1) = resolveStyles(vml, vss, capabilities = caps1, supportsCache = cache)
        val xId = findById("x", root)!!.id
        assertEquals(
            listOf("""m("el-hit")""", """m("bare-mod")""", """m("not-unknown")""", """m("sig-1")""", """m("sig-2-cached")"""),
            res1.statementsByNodeID[xId],
        )
        assertEquals(2, probeCount.get())

        // Second resolve reuses memoized results (0 extra probes).
        LocalVSSEngine.resolve(root, compiled, FyreClientProfile(), capabilities = caps1, supportsCache = cache)
        assertEquals(2, probeCount.get())

        // LocalVMLMockHost memoizes across profile changes and invalidates on setDialectCapabilities.
        val hostProbe1 = AtomicInteger(0)
        val host = LocalVMLMockHost()
        host.delegate = VSSRecordingDelegate()
        host.setDialectCapabilities(
            FyreDialectCapabilities(
                dialect = "jetpack",
                supportedElements = setOf("Column"),
                supportedModifiers = setOf("shadow"),
                supportsModifierSignature = { q ->
                    hostProbe1.incrementAndGet()
                    q == "shadow(elevation: 4.dp)"
                },
            ),
        )
        val tabID = host.createTab(null, GeometrySnapshot())
        host.loadVML(
            """
            <vml>
              <head>
                <style>
                  @supports (shadow(elevation: 4.dp)) { .t { shadow(elevation: 4.dp); } }
                  @media (prefers-color-scheme: dark) { .t { alpha(0.9f); } }
                </style>
              </head>
              <body><Column id="t" class="t"/></body>
            </vml>
            """.trimIndent(),
            tabID,
        )
        assertEquals(1, hostProbe1.get())

        // Profile change recomputes without re-probing.
        host.setClientProfile(FyreClientProfile(colorScheme = FyreColorScheme.DARK))
        assertEquals(1, hostProbe1.get())

        // Updating dialect capabilities invalidates cache and re-probes.
        val hostProbe2 = AtomicInteger(0)
        host.setDialectCapabilities(
            FyreDialectCapabilities(
                dialect = "jetpack",
                supportedElements = setOf("Column"),
                supportedModifiers = setOf("shadow"),
                supportsModifierSignature = {
                    hostProbe2.incrementAndGet()
                    false
                },
            ),
        )
        assertEquals(1, hostProbe2.get())
        val updatedT = findById("t", host.nodeSnapshot(tabID)!!)!!
        assertEquals(listOf("alpha(0.9f)"), updatedT.resolvedStyleStatements)
    }

    @Test
    fun fontFacePreferenceRelativeResolutionAndReactiveDelivery() = runTest {
        val host = LocalVMLMockHost()
        val delegate = VSSRecordingDelegate()
        host.delegate = delegate

        val sheetVSS = """
            @font-face {
              font-family: "BrandDisplay";
              src: local("BrandDisplay"),
                   url("../fonts/BrandDisplay-Bold.woff2") format("woff2"),
                   url("../fonts/BrandDisplay-Bold.ttf") format("truetype");
              font-weight: 700;
              font-style: italic;
              font-display: block;
            }
            @font-face {
              font-family: "BrandMono";
              src: url("/fonts/BrandMono.otf") format("opentype");
              font-weight: 600 800;
              font-style: oblique 12deg;
              font-display: optional;
            }
            @media (prefers-color-scheme: dark) {
              @font-face {
                font-family: "DarkOnlyFont";
                src: url("/fonts/Dark.ttc") format("collection");
                font-weight: bold;
                font-display: fallback;
              }
            }
        """.trimIndent()
        host.registerStylesheet("/styles/fonts.vss", sheetVSS, contentType = "text/vss")
        host.registerRoute(
            "/page",
            """
            <vml>
              <head><link rel="stylesheet" type="text/vss" href="/styles/fonts.vss"/></head>
              <body><Text>Hello</Text></body>
            </vml>
            """.trimIndent(),
        )

        host.setClientProfile(FyreClientProfile(colorScheme = FyreColorScheme.LIGHT))
        host.createTab("https://app.example.com/page", GeometrySnapshot())

        assertEquals(2, delegate.fontFaces.size)
        val display = delegate.fontFaces.first { it.descriptor.family == "BrandDisplay" }
        assertEquals("https://app.example.com/fonts/BrandDisplay-Bold.ttf", display.descriptor.sourceURL)
        assertEquals("ttf", display.fileExtension)
        assertEquals(FyreFontWeight.BOLD, display.descriptor.weight)
        assertEquals(FyreFontStyle.ITALIC, display.descriptor.style)
        assertEquals(FyreFontDisplay.BLOCK, display.descriptor.display)

        val mono = delegate.fontFaces.first { it.descriptor.family == "BrandMono" }
        assertEquals("https://app.example.com/fonts/BrandMono.otf", mono.descriptor.sourceURL)
        assertEquals(FyreFontWeight.SEMI_BOLD, mono.descriptor.weight)
        assertEquals(FyreFontStyle.OBLIQUE, mono.descriptor.style)
        assertEquals(FyreFontDisplay.OPTIONAL, mono.descriptor.display)

        // Switching to dark mode emits only the newly active DarkOnlyFont (deduplicated!).
        host.setClientProfile(FyreClientProfile(colorScheme = FyreColorScheme.DARK))
        assertEquals(3, delegate.fontFaces.size)
        val dark = delegate.fontFaces.last()
        assertEquals("DarkOnlyFont", dark.descriptor.family)
        assertEquals("ttc", dark.fileExtension)

        // Toggling light -> dark again does NOT duplicate already-emitted font faces.
        host.setClientProfile(FyreClientProfile(colorScheme = FyreColorScheme.LIGHT))
        host.setClientProfile(FyreClientProfile(colorScheme = FyreColorScheme.DARK))
        assertEquals(3, delegate.fontFaces.size)
    }

    // MARK: - 6. Dialect Filtering, Error Recovery & Deep 2,000-Node Tree

    @Test
    fun dialectFilteringAndUnknownAtRuleErrorRecovery() {
        val vml = """<Column id="box" class="a"/>"""
        val compiled = LocalVSSEngine.compile(
            sources = listOf(
                VSSStylesheetSource(vss = ".a { swiftuiOnly(); }", contentType = "text/swiftui+vss"),
                VSSStylesheetSource(vss = ".a { composeText(); }", contentType = "text/jetpack+vss"),
                VSSStylesheetSource(vss = ".a { composeApp(); }", contentType = "application/jetpack+vss"),
                VSSStylesheetSource(vss = ".a { genericVss(); }", contentType = "text/vss"),
                VSSStylesheetSource(vss = ".a { genericCss(); }", contentType = "text/css"),
                VSSStylesheetSource(
                    vss = """
                        @unknown-rule foo bar { .inside-unknown { bad(); } }
                        @unknown-stmt something;
                        ..invalid-selector { bad(); }
                        .a { recovered(); }
                    """.trimIndent(),
                    contentType = null,
                ),
            ),
            activeDialect = "jetpack",
        )
        assertTrue(compiled.diagnostics.any { it.severity == VSSDiagnostic.Severity.INFO && it.message.contains("foreign dialect") })

        assertFalse(LocalVSSEngine.isContentTypeCompatible("text/css", "jetpack"))
        val root = LocalVMLParser.parse(vml).root
        val res = LocalVSSEngine.resolve(root, compiled, FyreClientProfile())
        assertEquals(
            listOf("composeText()", "composeApp()", "genericVss()", "recovered()"),
            res.statementsByNodeID[findById("box", root)!!.id],
        )
    }

    @Test
    fun iterativeResolutionHandles2000DeepTreeWithoutStackOverflow() {
        val depth = 2_000
        var node = FyreSubtreeNode(
            id = depth.toLong() + 1L,
            kind = FyreNodeKind.ELEMENT,
            tagName = "Text",
            attributes = mapOf("id" to "leaf", "class" to "leaf"),
        )
        for (i in depth downTo 1) {
            node = FyreSubtreeNode(
                id = i.toLong(),
                kind = FyreNodeKind.ELEMENT,
                tagName = "Box",
                attributes = if (i == 1) mapOf("class" to "ancestor") else emptyMap(),
                children = listOf(node),
            )
        }
        val root = FyreSubtreeNode(id = 99_999L, kind = FyreNodeKind.DOCUMENT, children = listOf(node))

        val compiled = LocalVSSEngine.compile(
            listOf(
                VSSStylesheetSource(
                    """
                    .ancestor { --deep-pad: 12.dp; }
                    .ancestor .leaf { padding(var(--deep-pad)); }
                    """.trimIndent(),
                ),
            ),
        )
        val res = LocalVSSEngine.resolve(root, compiled, FyreClientProfile())
        assertEquals(listOf("padding(12.dp)"), res.statementsByNodeID[depth.toLong() + 1L])

        val attached = LocalVSSEngine.attachResolvedStyles(root, res.statementsByNodeID)
        val attachedLeaf = findById("leaf", attached)!!
        assertEquals(listOf("padding(12.dp)"), attachedLeaf.resolvedStyleStatements)
    }

    // MARK: - 7. Live Interned Reactivity in LocalVMLMockHost

    @Test
    fun liveInternedReactivityEmitsMinimalDiffsOnlyForAffectedNodes() = runTest {
        val host = LocalVMLMockHost()
        val delegate = VSSRecordingDelegate()
        host.delegate = delegate

        host.registerStylesheet(
            "/app.vss",
            """
            .static-node { padding(8.dp); }
            .row { background(#ffffff); }
            .row:hover { background(#e2e8f0); }
            .row:focus { border(2.dp); }
            @media (prefers-color-scheme: dark) {
              .row { background(#0f172a); }
            }
            @media (width >= 600px) {
              .responsive { fillMaxWidth(); }
            }
            """.trimIndent(),
            contentType = "text/jetpack+vss",
        )
        host.registerRoute(
            "/screen",
            """
            <vml>
              <head><link rel="stylesheet" type="text/jetpack+vss" href="/app.vss"/></head>
              <body>
                <Column>
                  <Text id="unchanged" class="static-node">Static</Text>
                  <Box id="r1" class="row"/>
                  <Box id="r2" class="row"/>
                  <Box id="resp" class="responsive"/>
                </Column>
              </body>
            </vml>
            """.trimIndent(),
        )

        host.setClientProfile(FyreClientProfile(colorScheme = FyreColorScheme.LIGHT))
        val tabID = host.createTab("https://app.example.com/screen", GeometrySnapshot())
        val initialRoot = host.nodeSnapshot(tabID)!!
        val unchangedId = findById("unchanged", initialRoot)!!.id
        val r1Id = findById("r1", initialRoot)!!.id
        val r2Id = findById("r2", initialRoot)!!.id
        val respId = findById("resp", initialRoot)!!.id

        // 1. Hover r1 -> emits SetInternedStyles ONLY for r1!
        val commitsBeforeHover = delegate.commits.size
        host.dispatchInput(tabID, FyreInputEvent.Hover(r1Id, isHovering = true))
        assertEquals(commitsBeforeHover + 1, delegate.commits.size)
        val hoverCommit = delegate.commits.last()
        val hoverOps = hoverCommit.ops.filterIsInstance<RenderOp.SetInternedStyles>()
        assertEquals(listOf(r1Id), hoverOps.map { it.nodeID })
        assertEquals(
            listOf("background(#ffffff)", "background(#e2e8f0)"),
            hoverOps[0].indices.map { hoverCommit.styleTable[it] },
        )

        // 2. Focus r2 -> emits SetInternedStyles ONLY for r2!
        host.dispatchInput(tabID, FyreInputEvent.Focus(r2Id))
        val focusCommit = delegate.commits.last()
        val focusOps = focusCommit.ops.filterIsInstance<RenderOp.SetInternedStyles>()
        assertEquals(listOf(r2Id), focusOps.map { it.nodeID })

        // 3. Dark mode profile change -> r1 & r2 share interned statements in styleTable, unchanged untouched!
        host.setClientProfile(FyreClientProfile(colorScheme = FyreColorScheme.DARK))
        val darkCommit = delegate.commits.last()
        val darkNodeIDs = darkCommit.ops.filterIsInstance<RenderOp.SetInternedStyles>().map { it.nodeID }.toSet()
        assertEquals(setOf(r1Id, r2Id), darkNodeIDs)
        assertFalse(unchangedId in darkNodeIDs)
        // Both r1 and r2 share "background(#0f172a)" once in the interned styleTable!
        assertEquals(1, darkCommit.styleTable.count { it == "background(#0f172a)" })

        // 4. Viewport width >= 600px -> ONLY resp changes!
        host.setViewport(tabID, FyreViewportMetrics(width = 800.0, height = 600.0))
        val vpCommit = delegate.commits.last()
        val vpOps = vpCommit.ops.filterIsInstance<RenderOp.SetInternedStyles>()
        assertEquals(listOf(respId), vpOps.map { it.nodeID })
        assertEquals(listOf("fillMaxWidth()"), vpOps[0].indices.map { vpCommit.styleTable[it] })

        // 5. Offline-cached stylesheet & failing stylesheet graceful fallback.
        host.registerOfflineCachedStylesheet("/offline.vss", ".x { padding(10.dp); }")
        host.registerFailingStylesheet("/missing.vss", statusCode = 404, message = "Not Found")
        host.registerOfflineCachedRoute(
            "/offline-page",
            """
            <vml>
              <head>
                <link rel="stylesheet" href="/missing.vss"/>
                <link rel="stylesheet" href="/offline.vss"/>
              </head>
              <body><Box id="x" class="x"/></body>
            </vml>
            """.trimIndent(),
        )
        host.setSimulatedOffline(true)
        host.navigate(tabID, "https://app.example.com/offline-page")
        val offlineRoot = host.nodeSnapshot(tabID)!!
        assertEquals(listOf("padding(10.dp)"), findById("x", offlineRoot)!!.resolvedStyleStatements)
        assertTrue(delegate.consoleEntries.any { it.level == FyreConsoleLevel.WARNING && it.message.contains("/missing.vss") })
    }

    @Test
    fun reactiveControlStateAndAttrMutationRecomputeStylesIncrementally() = runTest {
        val host = LocalVMLMockHost()
        val delegate = VSSRecordingDelegate()
        host.delegate = delegate

        val tabID = host.createTab(null, GeometrySnapshot())
        host.loadVML(
            """
            <vml>
              <head>
                <style><![CDATA[
                  Switch { alpha(0.5f); }
                  Switch:checked { alpha(1.0f); }
                  .badge { padding(attr(data-pad type(<length>), 4dp)); }
                ]]></style>
              </head>
              <body>
                <Column>
                  <Switch id="sw" checked="true"/>
                  <Box id="badge" class="badge" data-pad="8dp"/>
                </Column>
              </body>
            </vml>
            """.trimIndent(),
            tabID,
        )

        val root1 = host.nodeSnapshot(tabID)!!
        val swId = findById("sw", root1)!!.id
        val badgeId = findById("badge", root1)!!.id

        assertEquals(listOf("alpha(0.5f)", "alpha(1.0f)"), findById("sw", root1)!!.resolvedStyleStatements)
        assertEquals(listOf("padding(8dp)"), findById("badge", root1)!!.resolvedStyleStatements)

        // Toggle Switch off via EditControl -> :checked clears and only sw recomputes!
        host.dispatchInput(tabID, FyreInputEvent.EditControl(swId, FyreControlState.Checked(false)))
        val swOffRoot = host.nodeSnapshot(tabID)!!
        assertEquals(listOf("alpha(0.5f)"), findById("sw", swOffRoot)!!.resolvedStyleStatements)
        val swOffOps = delegate.commits.last().ops.filterIsInstance<RenderOp.SetInternedStyles>()
        assertEquals(listOf(swId), swOffOps.map { it.nodeID })

        // Mutate data-pad via authoritative host RenderOp.SetAttribute -> attr() recomputes ONLY badge!
        host.emitOps(tabID, listOf(RenderOp.SetAttribute(badgeId, "data-pad", "24dp")))
        val mutatedRoot = host.nodeSnapshot(tabID)!!
        assertEquals(listOf("padding(24dp)"), findById("badge", mutatedRoot)!!.resolvedStyleStatements)
        val badgeOps = delegate.commits.last().ops.filterIsInstance<RenderOp.SetInternedStyles>()
        assertEquals(listOf(badgeId), badgeOps.map { it.nodeID })
    }
}
