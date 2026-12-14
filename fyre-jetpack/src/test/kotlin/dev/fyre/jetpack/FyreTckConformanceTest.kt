package dev.fyre.jetpack

import androidx.compose.ui.text.LinkAnnotation
import dev.fyre.bridge.CraneWireCodec
import dev.fyre.bridge.FyreCapabilityID
import dev.fyre.bridge.FyreClientProfile
import dev.fyre.bridge.FyreControlState
import dev.fyre.bridge.FyreDeviceMotionSnapshot
import dev.fyre.bridge.FyreDialectCapabilities
import dev.fyre.bridge.FyreFontDisplay
import dev.fyre.bridge.FyreFontStyle
import dev.fyre.bridge.FyreGeolocationCapability
import dev.fyre.bridge.FyreGeolocationCoordinates
import dev.fyre.bridge.FyreIMEPhase
import dev.fyre.bridge.FyreInputEvent
import dev.fyre.bridge.FyreKeyModifiers
import dev.fyre.bridge.FyreMotionCapability
import dev.fyre.bridge.FyreNodeKind
import dev.fyre.bridge.FyreNotificationCapability
import dev.fyre.bridge.FyreRect
import dev.fyre.bridge.FyreScrollMetrics
import dev.fyre.bridge.FyreSubtreeNode
import dev.fyre.bridge.GeometrySnapshot
import dev.fyre.bridge.LocalVMLMockHost
import dev.fyre.bridge.LocalVMLParser
import dev.fyre.bridge.LocalVSSEngine
import dev.fyre.bridge.LocalVSSParser
import dev.fyre.bridge.ProgrammaticMockHost
import dev.fyre.bridge.RenderCommit
import dev.fyre.bridge.RenderOp
import dev.fyre.bridge.VSSStylesheetSource
import dev.fyre.bridge.VSSSupportsCache
import dev.fyre.bridge.WireDecodeException
import dev.fyre.jetpack.capabilities.AndroidClipboardCapability
import dev.fyre.jetpack.capabilities.AndroidFilePickerCapability
import dev.fyre.jetpack.capabilities.AndroidHapticsCapability
import dev.fyre.jetpack.capabilities.AndroidShareCapability
import dev.fyre.jetpack.core.FyreDiagnosticCode
import dev.fyre.jetpack.core.FyreDiagnostics
import dev.fyre.jetpack.core.FyreEngine
import dev.fyre.jetpack.core.FyreNodeStore
import dev.fyre.jetpack.core.FyreUrlContext
import dev.fyre.jetpack.core.SafeAttributes
import dev.fyre.jetpack.modifiers.ModifierParser
import dev.fyre.jetpack.modifiers.ModifierSyntaxParser
import dev.fyre.jetpack.registry.FyreElementRegistry
import dev.fyre.jetpack.views.TextAndMediaViews
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

/**
 * Full Fyre Technology Compatibility Kit (`fyre-tck`) conformance suite validating `fyre-jetpack`
 * against `client-spec v1.2.0`, `vml-spec v2.1.0`, `vss-spec v1.1.0`, and `crane-mock v0.3.0`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FyreTckConformanceTest {

    private fun resolveTckDir(): File {
        val candidates = buildList {
            System.getProperty("fyre.tck.dir")?.takeIf { it.isNotBlank() }?.let { add(File(it)) }
            System.getenv("FYRE_TCK_DIR")?.takeIf { it.isNotBlank() }?.let { add(File(it)) }
            System.getProperty("fyre.repo.root")?.takeIf { it.isNotBlank() }?.let {
                add(File(it, "../fyre-tck"))
            }
            add(File("../fyre-tck"))
            add(File("../../fyre-tck"))
        }.map { it.canonicalFile }

        return candidates.firstOrNull { File(it, "fixtures/wire/manifest.json").isFile }
            ?: error("Could not locate fyre-tck fixtures directory. Checked: $candidates")
    }

    private fun resolveRepoRoot(): File {
        System.getProperty("fyre.repo.root")?.takeIf { it.isNotBlank() }?.let { return File(it).canonicalFile }
        val cwd = File(".").canonicalFile
        return if (File(cwd, "settings.gradle.kts").isFile) cwd else cwd.parentFile
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun hexToBytes(hex: String): ByteArray {
        check(hex.length % 2 == 0) { "Odd hex length: ${hex.length}" }
        return ByteArray(hex.length / 2) { i ->
            hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    private fun jsonStringList(arr: JSONArray): List<String> =
        List(arr.length()) { arr.getString(it) }

    private fun parseU64Field(obj: JSONObject, key: String): ULong {
        val strKey = "${key}_str"
        return if (obj.has(strKey) && !obj.isNull(strKey)) {
            obj.getString(strKey).toULong()
        } else {
            obj.getLong(key).toULong()
        }
    }

    private fun parseSubtreeFromFixture(obj: JSONObject): FyreSubtreeNode {
        val id = parseU64Field(obj, "id").toLong()
        val kind = FyreNodeKind.entries[obj.getInt("kind")]
        val tagName = obj.optString("tag_name", "")
        val textValue = obj.optString("text_value", "")
        val attrs = LinkedHashMap<String, String>()
        obj.optJSONArray("attributes")?.let { arr ->
            for (i in 0 until arr.length()) {
                val kv = arr.getJSONObject(i)
                attrs[kv.getString("key")] = kv.getString("value")
            }
        }
        val children = mutableListOf<FyreSubtreeNode>()
        obj.optJSONArray("children")?.let { arr ->
            for (i in 0 until arr.length()) {
                children.add(parseSubtreeFromFixture(arr.getJSONObject(i)))
            }
        }
        return FyreSubtreeNode(
            id = id,
            kind = kind,
            tagName = tagName,
            textValue = textValue,
            attributes = attrs,
            children = children,
        )
    }

    private fun parseControlStateFromFixture(obj: JSONObject): FyreControlState = when (val kind = obj.getString("kind")) {
        "none" -> FyreControlState.None
        "text" -> FyreControlState.Text(
            value = obj.getString("value"),
            selectionStart = if (obj.isNull("selection_start")) null else obj.getInt("selection_start"),
            selectionEnd = if (obj.isNull("selection_end")) null else obj.getInt("selection_end"),
        )
        "checked" -> FyreControlState.Checked(obj.getBoolean("value"))
        "selection" -> FyreControlState.Selection(jsonStringList(obj.getJSONArray("values")))
        "numeric" -> FyreControlState.Numeric(
            value = obj.getDouble("value"),
            min = if (obj.isNull("min")) null else obj.getDouble("min"),
            max = if (obj.isNull("max")) null else obj.getDouble("max"),
            step = if (obj.isNull("step")) null else obj.getDouble("step"),
        )
        "date" -> FyreControlState.Date(obj.getString("value"))
        "multi_date" -> FyreControlState.MultiDate(jsonStringList(obj.getJSONArray("values")))
        "color" -> FyreControlState.Color(obj.getString("value"))
        else -> error("Unknown control state kind: $kind")
    }

    private fun parseCommitFromFixture(obj: JSONObject, tabId: Long = 1L): RenderCommit {
        val seq = parseU64Field(obj, "sequence").toLong()
        val opsArr = obj.getJSONArray("ops")
        val ops = ArrayList<RenderOp>(opsArr.length())
        for (i in 0 until opsArr.length()) {
            val opObj = opsArr.getJSONObject(i)
            val op = when (val kind = opObj.getString("op")) {
                "reset_document" -> RenderOp.ResetDocument(parseSubtreeFromFixture(opObj.getJSONObject("root")))
                "insert_subtree" -> RenderOp.InsertSubtree(
                    parentID = parseU64Field(opObj, "parent_id").toLong(),
                    previousSiblingID = if (opObj.isNull("previous_sibling_id")) {
                        null
                    } else {
                        parseU64Field(opObj, "previous_sibling_id").toLong()
                    },
                    node = parseSubtreeFromFixture(opObj.getJSONObject("node")),
                )
                "remove_node" -> RenderOp.RemoveNode(parseU64Field(opObj, "node_id").toLong())
                "set_attribute" -> RenderOp.SetAttribute(
                    nodeID = parseU64Field(opObj, "node_id").toLong(),
                    name = opObj.getString("name"),
                    value = opObj.getString("value"),
                )
                "remove_attribute" -> RenderOp.RemoveAttribute(
                    nodeID = parseU64Field(opObj, "node_id").toLong(),
                    name = opObj.getString("name"),
                )
                "set_text" -> RenderOp.SetText(
                    nodeID = parseU64Field(opObj, "node_id").toLong(),
                    text = opObj.getString("text"),
                )
                "set_control_state" -> RenderOp.SetControlState(
                    nodeID = parseU64Field(opObj, "node_id").toLong(),
                    state = parseControlStateFromFixture(opObj.getJSONObject("state")),
                    acknowledgedEditRevision = parseU64Field(opObj, "acknowledged_edit_revision"),
                )
                else -> error("Unhandled fixture op kind: $kind")
            }
            ops.add(op)
        }
        return RenderCommit(tabID = tabId, sequence = seq, ops = ops)
    }

    // =========================================================================
    // 1. Wire v0.3.0 Valid & Invalid Binary Fixtures
    // =========================================================================

    @Test
    fun wireFixturesAllValidAndInvalidVectorsMatchSpecV030() {
        val wireDir = File(resolveTckDir(), "fixtures/wire")
        val manifest = JSONObject(File(wireDir, "manifest.json").readText(Charsets.UTF_8))
        assertEquals(CraneWireCodec.WIRE_MAGIC, manifest.getInt("magic_u32"))

        val validEntries = manifest.getJSONArray("valid")
        assertTrue("Expected at least 7 valid wire fixtures", validEntries.length() >= 7)

        for (i in 0 until validEntries.length()) {
            val entry = validEntries.getJSONObject(i)
            val name = entry.getString("name")
            val binBytes = File(wireDir, entry.getString("bin")).readBytes()
            val expectedJson = JSONObject(File(wireDir, entry.getString("json")).readText(Charsets.UTF_8))
            assertEquals("$name byte_length mismatch", entry.getInt("byte_length"), binBytes.size)
            assertEquals("$name sha256 mismatch", entry.getString("sha256"), sha256Hex(binBytes))

            when (val recordKind = entry.getString("record_kind")) {
                "RenderCommit" -> {
                    val commit = CraneWireCodec.decodeRenderCommit(binBytes)
                    assertEquals("$name tab_id", parseU64Field(expectedJson, "tab_id"), commit.tabID.toULong())
                    assertEquals("$name sequence", parseU64Field(expectedJson, "sequence"), commit.sequence.toULong())
                    assertEquals("$name timestamp_ns", parseU64Field(expectedJson, "timestamp_ns"), commit.timestampNanoseconds.toULong())

                    when (name) {
                        "render_commit_basic" -> {
                            assertEquals(jsonStringList(expectedJson.getJSONArray("style_table")), commit.styleTable)
                            assertEquals(5, commit.ops.size)
                            val reset = commit.ops[0] as RenderOp.ResetDocument
                            assertEquals("VStack", reset.root.tagName)
                            assertEquals(3, reset.root.children.size)
                            val setCs1 = commit.ops[2] as RenderOp.SetControlState
                            assertEquals(4L, setCs1.nodeID)
                            assertEquals(42UL, setCs1.acknowledgedEditRevision)
                            val csText = setCs1.state as FyreControlState.Text
                            assertEquals("Fyre 🚀", csText.value)
                            assertEquals(7, csText.selectionStart)
                            assertEquals(7, csText.selectionEnd)
                            val setCs2 = commit.ops[3] as RenderOp.SetControlState
                            assertEquals(5L, setCs2.nodeID)
                            assertEquals(0UL, setCs2.acknowledgedEditRevision)
                            assertEquals(FyreControlState.Checked(true), setCs2.state)
                            val interned = commit.ops[4] as RenderOp.SetInternedStyles
                            assertEquals(listOf(0, 2), interned.indices)
                        }

                        "render_commit_u64_max" -> {
                            assertEquals(ULong.MAX_VALUE, commit.tabID.toULong())
                            assertEquals(ULong.MAX_VALUE, commit.sequence.toULong())
                            val reset = commit.ops[0] as RenderOp.ResetDocument
                            assertEquals(ULong.MAX_VALUE, reset.root.id.toULong())
                            val setCs = commit.ops[1] as RenderOp.SetControlState
                            assertEquals(ULong.MAX_VALUE, setCs.nodeID.toULong())
                            assertEquals(ULong.MAX_VALUE, setCs.acknowledgedEditRevision)
                            val num = setCs.state as FyreControlState.Numeric
                            assertEquals(99.5, num.value, 1e-9)
                            assertEquals(0.0, num.min!!, 1e-9)
                            assertEquals(100.0, num.max!!, 1e-9)
                            assertEquals(0.5, num.step!!, 1e-9)
                        }

                        "deep_tree_2000" -> {
                            val reset = commit.ops[0] as RenderOp.ResetDocument
                            var cursor = reset.root
                            var steps = 0
                            while (cursor.children.isNotEmpty()) {
                                cursor = cursor.children[0]
                                steps += 1
                            }
                            assertEquals(expectedJson.getInt("depth"), steps)
                            assertEquals(expectedJson.getLong("leaf_id"), cursor.id)
                            assertEquals(FyreNodeKind.entries[expectedJson.getInt("leaf_kind")], cursor.kind)
                            assertEquals(expectedJson.getString("leaf_text"), cursor.textValue)
                        }
                    }
                }

                "InputEventBundle" -> {
                    val events = CraneWireCodec.decodeInputEventBundle(binBytes)
                    val expEvents = expectedJson.getJSONArray("events")
                    assertEquals(expectedJson.getInt("count"), events.size)
                    for (idx in events.indices) {
                        val ev = events[idx]
                        val exp = expEvents.getJSONObject(idx)
                        val reencoded = CraneWireCodec.encodeInputEvent(ev)
                        assertArrayEquals(
                            "InputEvent[$idx] (${exp.getString("kind")}) wire mismatch",
                            hexToBytes(exp.getString("hex")),
                            reencoded,
                        )
                        assertEquals(exp.getInt("tag"), reencoded[0].toInt() and 0xFF)
                        when (ev) {
                            is FyreInputEvent.Activate -> assertEquals(42L, ev.nodeID)
                            is FyreInputEvent.EditControl -> {
                                assertEquals(4L, ev.nodeID)
                                assertEquals(7UL, ev.editRevision)
                                assertEquals(FyreControlState.Text("hello", 5, 5), ev.state)
                            }
                            is FyreInputEvent.Key -> {
                                assertEquals(4L, ev.nodeID)
                                assertEquals("Enter", ev.key)
                                assertEquals("Enter", ev.code)
                                assertTrue(ev.isDown)
                                assertEquals(FyreKeyModifiers(9), ev.modifiers)
                            }
                            is FyreInputEvent.IME -> {
                                assertEquals(4L, ev.nodeID)
                                assertEquals(FyreIMEPhase.UPDATE, ev.phase)
                                assertEquals("にほん", ev.text)
                            }
                            is FyreInputEvent.Focus -> assertNull(ev.nodeID)
                            is FyreInputEvent.Hover -> {
                                assertEquals(42L, ev.nodeID)
                                assertTrue(ev.isHovering)
                            }
                            is FyreInputEvent.CustomEvent -> {
                                assertEquals(99L, ev.nodeID)
                                assertEquals("dismiss", ev.name)
                                assertEquals("""{"reason":"escape"}""", ev.detailJSON)
                            }
                        }
                    }
                }

                "FontFacePayload" -> {
                    val payload = CraneWireCodec.decodeFontFacePayload(binBytes)
                    assertEquals(expectedJson.getLong("node_id"), payload.nodeID)
                    assertEquals(expectedJson.getString("family"), payload.descriptor.family)
                    assertEquals(expectedJson.getInt("weight"), payload.descriptor.weight.numericValue)
                    assertEquals(FyreFontStyle.NORMAL, payload.descriptor.style)
                    assertEquals(FyreFontDisplay.SWAP, payload.descriptor.display)
                    assertEquals(expectedJson.getString("src_url"), payload.descriptor.sourceURL)
                    assertNotNull("Expected raw binary font_bytes", payload.data)
                    assertArrayEquals(hexToBytes(expectedJson.getString("font_bytes_hex")), payload.data)
                    assertArrayEquals(binBytes, CraneWireCodec.encodeFontFacePayload(payload))
                }

                "CSSEnv" -> {
                    val env = CraneWireCodec.decodeCSSEnv(binBytes)
                    assertEquals(expectedJson.getDouble("safe_area_top"), env.safeAreaTop, 1e-9)
                    assertEquals(expectedJson.getDouble("safe_area_right"), env.safeAreaRight, 1e-9)
                    assertEquals(expectedJson.getDouble("safe_area_bottom"), env.safeAreaBottom, 1e-9)
                    assertEquals(expectedJson.getDouble("safe_area_left"), env.safeAreaLeft, 1e-9)
                    assertEquals(expectedJson.getDouble("keyboard_height"), env.keyboardHeight, 1e-9)
                    assertArrayEquals(binBytes, CraneWireCodec.encodeCSSEnv(env))
                }

                "DialectManifest" -> {
                    val dm = CraneWireCodec.decodeDialectManifest(binBytes)
                    assertEquals(expectedJson.getString("dialect"), dm.dialect)
                    assertEquals(expectedJson.getString("content_type"), dm.contentType)
                    assertEquals(expectedJson.getString("vss_media_type"), dm.vssMediaType)
                    assertEquals(4, dm.elements.size)
                    assertEquals(listOf("VStack", "Link", "Title", "TextField"), dm.elements.map { it.tagName })
                    assertEquals(jsonStringList(expectedJson.getJSONArray("modifiers")), dm.modifiers)
                    assertEquals(jsonStringList(expectedJson.getJSONArray("native_functions")), dm.nativeFunctions)
                    assertEquals(jsonStringList(expectedJson.getJSONArray("capability_ids")), dm.capabilityIds)
                    assertArrayEquals(binBytes, CraneWireCodec.encodeDialectManifest(dm))
                }

                else -> fail("Unhandled valid wire record_kind: $recordKind")
            }
        }

        val invalidEntries = manifest.getJSONArray("invalid")
        assertTrue("Expected at least 8 invalid wire fixtures", invalidEntries.length() >= 8)
        for (i in 0 until invalidEntries.length()) {
            val entry = invalidEntries.getJSONObject(i)
            val name = entry.getString("name")
            val binBytes = File(wireDir, entry.getString("bin")).readBytes()
            assertEquals("$name sha256 mismatch", entry.getString("sha256"), sha256Hex(binBytes))
            val expectedErrors = jsonStringList(entry.getJSONArray("expected_errors")).toSet()
            val recordKind = entry.getString("record_kind")
            try {
                when (recordKind) {
                    "RenderCommit" -> CraneWireCodec.decodeRenderCommit(binBytes)
                    "InputEvent" -> CraneWireCodec.decodeInputEvent(binBytes)
                    else -> fail("Unhandled invalid record_kind: $recordKind")
                }
                fail("$name: expected rejection in $expectedErrors but decoded successfully")
            } catch (ex: WireDecodeException) {
                assertTrue(
                    "$name: got ${ex.code.wireName}, expected one of $expectedErrors",
                    ex.code.wireName in expectedErrors,
                )
            }
        }
    }

    // =========================================================================
    // 2. Store Sequence, u64::MAX Wraparound, Atomicity & Unidirectional Flow
    // =========================================================================

    @Test
    fun storeSequenceWraparoundAtomicityAndUnidirectionalReconciliation() = runBlocking {
        val suite = JSONObject(File(resolveTckDir(), "fixtures/store/sequence_and_atomicity.json").readText(Charsets.UTF_8))
        val cases = suite.getJSONArray("cases")
        assertEquals(7, cases.length())

        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            when (val id = c.getString("id")) {
                "seq_zero_rejected" -> {
                    var resyncRequested = false
                    val store = FyreNodeStore(onSequenceGap = { _, _ -> resyncRequested = true })
                    val commit = parseCommitFromFixture(c.getJSONArray("commits").getJSONObject(0))
                    val (accepted, diags) = FyreDiagnostics.withDiagnosticsCapture { store.apply(commit) }
                    assertFalse(accepted)
                    assertTrue(resyncRequested)
                    assertTrue(diags.any { it.code == FyreDiagnosticCode.BRIDGE_ERROR })
                    assertEquals(0UL, store.lastSequenceULong)
                    assertNull(store.rootNode)
                    assertEquals(0, store.nodeCount)
                }

                "seq_duplicate_ignored" -> {
                    var resyncRequested = false
                    val store = FyreNodeStore(onSequenceGap = { _, _ -> resyncRequested = true })
                    val commits = c.getJSONArray("commits")
                    assertTrue(store.apply(parseCommitFromFixture(commits.getJSONObject(0))))
                    assertFalse(store.apply(parseCommitFromFixture(commits.getJSONObject(1))))
                    assertFalse(resyncRequested)
                    assertEquals(1UL, store.lastSequenceULong)
                    assertEquals("first", store.node(1L)?.attributes?.get("title"))
                }

                "seq_gap_rejected_no_mutation" -> {
                    var resyncRequested = false
                    val store = FyreNodeStore(onSequenceGap = { _, _ -> resyncRequested = true })
                    val commits = c.getJSONArray("commits")
                    assertTrue(store.apply(parseCommitFromFixture(commits.getJSONObject(0))))
                    val (acceptedGap, diags) = FyreDiagnostics.withDiagnosticsCapture {
                        store.apply(parseCommitFromFixture(commits.getJSONObject(1)))
                    }
                    assertFalse(acceptedGap)
                    assertTrue(resyncRequested)
                    assertTrue(diags.any { it.code == FyreDiagnosticCode.BRIDGE_ERROR })
                    assertEquals(1UL, store.lastSequenceULong)
                    assertEquals("clean", store.node(1L)?.attributes?.get("state"))
                }

                "seq_u64_max_wraps_to_1" -> {
                    val store = FyreNodeStore()
                    val initSeq = parseU64Field(c, "initial_last_sequence")
                    val initTree = parseSubtreeFromFixture(c.getJSONObject("initial_tree"))
                    assertTrue(
                        store.apply(
                            RenderCommit(
                                tabID = 1L,
                                sequence = initSeq.toLong(),
                                ops = listOf(RenderOp.ResetDocument(initTree)),
                            ),
                        ),
                    )
                    assertEquals(ULong.MAX_VALUE, store.lastSequenceULong)

                    val steps = c.getJSONArray("steps")
                    val step0 = steps.getJSONObject(0)
                    val (acc0, diag0) = FyreDiagnostics.withDiagnosticsCapture {
                        store.apply(parseCommitFromFixture(step0.getJSONObject("commit")))
                    }
                    assertFalse(acc0)
                    assertTrue(diag0.any { it.code == FyreDiagnosticCode.BRIDGE_ERROR })
                    assertEquals(ULong.MAX_VALUE, store.lastSequenceULong)
                    assertEquals("max", store.node(1L)?.attributes?.get("step"))

                    val step1 = steps.getJSONObject(1)
                    assertTrue(store.apply(parseCommitFromFixture(step1.getJSONObject("commit"))))
                    assertEquals(1UL, store.lastSequenceULong)
                    assertEquals("wrapped-1", store.node(1L)?.attributes?.get("step"))
                }

                "atomic_batch_rollback_duplicate_id" -> {
                    var resyncRequested = false
                    val store = FyreNodeStore(onSequenceGap = { _, _ -> resyncRequested = true })
                    assertTrue(store.apply(parseCommitFromFixture(c.getJSONObject("setup_commit"))))
                    val (accepted, diags) = FyreDiagnostics.withDiagnosticsCapture {
                        store.apply(parseCommitFromFixture(c.getJSONObject("failing_commit")))
                    }
                    assertFalse(accepted)
                    assertTrue(resyncRequested)
                    assertTrue(diags.any { it.code == FyreDiagnosticCode.BRIDGE_ERROR })
                    assertEquals(1UL, store.lastSequenceULong)
                    assertFalse(store.node(1L)!!.attributes.containsKey("k"))
                    assertEquals(0, store.node(1L)!!.children.size)
                }

                "atomic_batch_rollback_cycle" -> {
                    val setupCommit = parseCommitFromFixture(c.getJSONObject("setup_commit"))
                    val subcases = c.getJSONArray("subcases")
                    for (s in 0 until subcases.length()) {
                        val sub = subcases.getJSONObject(s)
                        val store = FyreNodeStore()
                        assertTrue(store.apply(setupCommit))
                        val (accepted, diags) = FyreDiagnostics.withDiagnosticsCapture {
                            store.apply(parseCommitFromFixture(sub.getJSONObject("failing_commit")))
                        }
                        assertFalse(sub.getString("name"), accepted)
                        assertTrue(diags.any { it.code == FyreDiagnosticCode.BRIDGE_ERROR })
                        assertEquals(1UL, store.lastSequenceULong)
                        assertFalse(store.node(2L)!!.attributes.containsKey("mutated"))
                        assertNull(store.node(3L))
                        assertNull(store.node(10L))
                    }
                }

                "unidirectional_no_local_attr_mutation" -> {
                    val host = ProgrammaticMockHost()
                    val engine = FyreEngine(host = host, mainDispatcher = Dispatchers.Unconfined)
                    engine.start()
                    val session = engine.openTab("https://tck.fyre.dev/form")
                    val nodeId = c.getLong("node_id")
                    val initAttrs = c.getJSONObject("initial_attributes")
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
                                            FyreSubtreeNode(
                                                id = nodeId,
                                                kind = FyreNodeKind.ELEMENT,
                                                tagName = "TextField",
                                                attributes = mapOf(
                                                    "value" to initAttrs.getString("value"),
                                                    "data-open" to initAttrs.getString("data-open"),
                                                ),
                                                controlState = FyreControlState.Text(initAttrs.getString("value"), 7, 7),
                                            ),
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    )
                    val node = session.store.node(nodeId)!!
                    val localEdits = c.getJSONArray("local_edits")
                    for (e in 0 until localEdits.length()) {
                        val edit = localEdits.getJSONObject(e)
                        val sel = edit.getJSONArray("selection_utf16")
                        session.editControl(
                            node,
                            FyreControlState.Text(
                                value = edit.getString("text"),
                                selectionStart = sel.getInt(0),
                                selectionEnd = sel.getInt(1),
                            ),
                        )
                    }

                    // DOM attributes MUST remain strictly unchanged after local edits!
                    assertEquals("initial", node.attributes["value"])
                    assertEquals("false", node.attributes["data-open"])
                    val emittedWireTags = host.recordedInputs.map { (_, ev) ->
                        CraneWireCodec.encodeInputEvent(ev)[0].toInt() and 0xFF
                    }
                    assertEquals(listOf(1, 1), emittedWireTags)
                    assertFalse(7 in emittedWireTags)

                    // Apply each reconciliation step and assert displayed state + selection.
                    val steps = c.getJSONArray("reconciliation_steps")
                    for (s in 0 until steps.length()) {
                        val step = steps.getJSONObject(s)
                        val opObj = step.getJSONObject("incoming_op")
                        val cs = parseControlStateFromFixture(opObj.getJSONObject("state"))
                        val ackRev = parseU64Field(opObj, "acknowledged_edit_revision")
                        host.emitCommit(
                            RenderCommit(
                                tabID = session.tabID,
                                sequence = (s + 2).toLong(),
                                ops = listOf(
                                    RenderOp.SetControlState(
                                        nodeID = opObj.getLong("node_id"),
                                        state = cs,
                                        acknowledgedEditRevision = ackRev,
                                    ),
                                ),
                            ),
                        )
                        val actualText = node.controlState as FyreControlState.Text
                        val expSel = step.getJSONArray("expected_selection_utf16")
                        assertEquals(step.getString("name"), step.getString("expected_displayed_text"), actualText.value)
                        assertEquals(expSel.getInt(0), actualText.selectionStart)
                        assertEquals(expSel.getInt(1), actualText.selectionEnd)
                    }
                    engine.shutdown()
                    host.close()
                }

                else -> fail("Unhandled store fixture case: $id")
            }
        }
    }

    // =========================================================================
    // 3. Security URL Matrix, Font Extension Allowlist & Parser Crash Guards
    // =========================================================================

    @Test
    fun securityUrlMatrixFontExtensionsAndParserCrashGuards() {
        val secJson = JSONObject(File(resolveTckDir(), "fixtures/security/url_and_injection.json").readText(Charsets.UTF_8))
        val contextByWire = FyreUrlContext.entries.associateBy { it.wireValue }

        val vectors = secJson.getJSONArray("url_vectors")
        assertTrue("Expected at least 25 URL security vectors", vectors.length() >= 25)
        for (i in 0 until vectors.length()) {
            val v = vectors.getJSONObject(i)
            val url = v.getString("url")
            val category = v.getString("category")

            for (allowed in jsonStringList(v.getJSONArray("allowed_contexts"))) {
                val ctx = contextByWire.getValue(allowed)
                assertNotNull(
                    "[$category] Expected URL '$url' to be ALLOWED in context '$allowed'",
                    SafeAttributes.sanitizeUrl(url, ctx),
                )
            }
            for (denied in jsonStringList(v.getJSONArray("denied_contexts"))) {
                val ctx = contextByWire.getValue(denied)
                assertNull(
                    "[$category] Expected URL '$url' to be DENIED in context '$denied'",
                    SafeAttributes.sanitizeUrl(url, ctx),
                )
            }
        }

        val fontAllowlist = secJson.getJSONObject("font_extension_allowlist")
        for (ext in jsonStringList(fontAllowlist.getJSONArray("allowed"))) {
            assertNotNull("Expected font extension '$ext' to be allowed", SafeAttributes.sanitizeFontExtension(ext))
        }
        for (ext in jsonStringList(fontAllowlist.getJSONArray("denied"))) {
            assertNull("Expected font extension '$ext' to be denied", SafeAttributes.sanitizeFontExtension(ext))
        }

        // Markdown link sanitization must strip javascript:/data:/file: links while keeping https:// links.
        val annotated = TextAndMediaViews.parseInlineMarkdown(
            input = "Visit [bad](javascript:alert(1)) and [local](file:///etc/passwd) and [good](https://fyre.dev)",
            codeBackground = androidx.compose.ui.graphics.Color.LightGray,
            linkColor = androidx.compose.ui.graphics.Color.Blue,
        )
        val linkAnnotations = annotated.getLinkAnnotations(0, annotated.length)
        assertEquals(1, linkAnnotations.size)
        val safeLink = linkAnnotations[0].item as LinkAnnotation.Url
        assertEquals("https://fyre.dev", safeLink.url)

        // >16-digit hex color literal must NOT throw NumberFormatException.
        val hugeHexParse = ModifierSyntaxParser.parse("background(0xFFFFFFFFFFFFFFFFFFFF)")
        assertTrue(hugeHexParse.error != null || hugeHexParse.calls.isEmpty())

        // Negative Dp modifiers must NOT throw IllegalArgumentException during parsing or Modifier resolution.
        val modParser = ModifierParser(FyreElementRegistry.standard())
        val parsedNeg = modParser.parse(
            statements = listOf("padding(-5.dp)", "size(-1.dp)", "width(-12.dp)", "border(width = -2.dp, color = #FF0000)"),
        )
        assertNotNull(parsedNeg)

        // Deeply nested @layer rules (128 levels) must terminate cleanly without StackOverflowError.
        val deepLayerVss = buildString {
            repeat(128) { append("@layer l$it { ") }
            append("Text { padding(8.dp); }")
            repeat(128) { append(" }") }
        }
        val parsedDeepVss = LocalVSSParser.parse(deepLayerVss)
        assertNotNull(parsedDeepVss)
    }

    // =========================================================================
    // 4. Canonical 7 Capabilities Contract Conformance
    // =========================================================================

    @Test
    fun canonicalSevenCapabilitiesMatchTckSchemas() = runBlocking {
        val capJson = JSONObject(File(resolveTckDir(), "fixtures/capabilities/schemas.json").readText(Charsets.UTF_8))
        val canonicalIds = jsonStringList(capJson.getJSONArray("canonical_ids")).toSet()
        val forbiddenAliases = jsonStringList(capJson.getJSONArray("forbidden_alias_ids"))

        val clientCanonical = setOf(
            FyreCapabilityID.CLIPBOARD,
            FyreCapabilityID.FILE_PICKER,
            FyreCapabilityID.SHARE,
            FyreCapabilityID.HAPTICS,
            FyreCapabilityID.GEOLOCATION,
            FyreCapabilityID.MOTION,
            FyreCapabilityID.NOTIFICATIONS,
        )
        assertEquals(canonicalIds, clientCanonical)
        for (alias in forbiddenAliases) {
            assertFalse("Forbidden alias '$alias' must not be in canonical IDs", alias in clientCanonical)
        }

        val host = LocalVMLMockHost()
        val engine = FyreEngine(
            host = host,
            mainDispatcher = Dispatchers.Unconfined,
            autoRegisterBuiltInCapabilities = false,
        )

        var clipboardText: String? = null
        engine.registerCapability(
            AndroidClipboardCapability(
                read = { clipboardText },
                write = { value ->
                    clipboardText = value
                    true
                },
            ),
        )
        engine.registerCapability(
            AndroidFilePickerCapability { _, _ -> listOf("content://fyre/report.pdf") },
        )
        engine.registerCapability(
            AndroidShareCapability { _, _, _ -> true },
        )
        val triggeredHaptics = mutableListOf<String>()
        engine.registerCapability(
            AndroidHapticsCapability { kind -> triggeredHaptics.add(kind.wireValue) },
        )

        var geoResponse: FyreGeolocationCoordinates? = null
        engine.registerCapability(
            object : FyreGeolocationCapability {
                override val capabilityID: String = FyreCapabilityID.GEOLOCATION
                override suspend fun requestCurrentPosition(): FyreGeolocationCoordinates? = geoResponse
            },
        )

        var motionResponse: FyreDeviceMotionSnapshot? = null
        engine.registerCapability(
            object : FyreMotionCapability {
                override val capabilityID: String = FyreCapabilityID.MOTION
                override suspend fun requestCurrentMotion(): FyreDeviceMotionSnapshot? = motionResponse
            },
        )

        engine.registerCapability(
            object : FyreNotificationCapability {
                override val capabilityID: String = FyreCapabilityID.NOTIFICATIONS
                override suspend fun requestPermission(): Boolean = true
                override suspend fun post(title: String, body: String) = Unit
            },
        )

        engine.start()

        // Invoke hooks from background IO thread (matching real native engine worker threads off Android Main).
        withContext(Dispatchers.IO) {
            // 1. fyre.clipboard
            val writeRes = JSONObject(
                String(
                    host.invokeCapability(
                        FyreCapabilityID.CLIPBOARD,
                        "write",
                        """{"text":"tck-clip"}""".toByteArray(Charsets.UTF_8),
                    )!!,
                    Charsets.UTF_8,
                ),
            )
            assertTrue(writeRes.getBoolean("ok"))
            val readRes = JSONObject(
                String(host.invokeCapability(FyreCapabilityID.CLIPBOARD, "read", "{}".toByteArray())!!, Charsets.UTF_8),
            )
            assertEquals("tck-clip", readRes.getString("text"))

            // 2. fyre.filePicker — pick succeeds with {files:[{name,uri}], cancelled}, forbidden methods rejected.
            val pickRes = JSONObject(
                String(
                    host.invokeCapability(
                        FyreCapabilityID.FILE_PICKER,
                        "pick",
                        """{"accept":["application/pdf"],"multiple":false}""".toByteArray(),
                    )!!,
                    Charsets.UTF_8,
                ),
            )
            assertFalse(pickRes.getBoolean("cancelled"))
            val filesArr = pickRes.getJSONArray("files")
            assertEquals(1, filesArr.length())
            assertEquals("report.pdf", filesArr.getJSONObject(0).getString("name"))
            assertEquals("content://fyre/report.pdf", filesArr.getJSONObject(0).getString("uri"))

            val fpForbidden = jsonStringList(
                capJson.getJSONObject("capabilities").getJSONObject("fyre.filePicker").getJSONArray("forbidden_methods"),
            )
            for (badMethod in fpForbidden) {
                val res = JSONObject(
                    String(host.invokeCapability(FyreCapabilityID.FILE_PICKER, badMethod, "{}".toByteArray())!!, Charsets.UTF_8),
                )
                assertTrue("filePicker.$badMethod must return structured error, got $res", res.has("error"))
            }

            // 3. fyre.share — https allowed, forbidden schemes rejected.
            val shareOk = JSONObject(
                String(
                    host.invokeCapability(
                        FyreCapabilityID.SHARE,
                        "share",
                        """{"title":"Fyre","text":"Docs","url":"https://fyre.dev"}""".toByteArray(),
                    )!!,
                    Charsets.UTF_8,
                ),
            )
            assertTrue(shareOk.getBoolean("shared"))
            assertTrue(shareOk.has("cancelled"))

            for (badUrl in listOf(
                "file:///etc/passwd",
                "javascript:alert(1)",
                "vbscript:msgbox(1)",
                "intent://scan/#Intent;end",
                "content://settings/secure",
                "data:text/html,<script>alert(1)</script>",
            )) {
                val payload = JSONObject().put("url", badUrl).toString().toByteArray(Charsets.UTF_8)
                val badRes = JSONObject(
                    String(host.invokeCapability(FyreCapabilityID.SHARE, "share", payload)!!, Charsets.UTF_8),
                )
                assertFalse("share must reject '$badUrl', got $badRes", badRes.optBoolean("shared", false))
            }

            // 4. fyre.haptics — all 7 canonical styles accepted, bogus style rejected.
            val hapticsStyles = jsonStringList(
                capJson.getJSONObject("capabilities")
                    .getJSONObject("fyre.haptics")
                    .getJSONObject("methods")
                    .getJSONObject("trigger")
                    .getJSONArray("allowed_styles"),
            )
            for (style in hapticsStyles) {
                val res = JSONObject(
                    String(
                        host.invokeCapability(
                            FyreCapabilityID.HAPTICS,
                            "trigger",
                            """{"style":"$style"}""".toByteArray(),
                        )!!,
                        Charsets.UTF_8,
                    ),
                )
                assertTrue("Expected haptics style '$style' ok=true, got $res", res.getBoolean("ok"))
            }
            val badHaptic = JSONObject(
                String(
                    host.invokeCapability(FyreCapabilityID.HAPTICS, "trigger", """{"style":"earthquake"}""".toByteArray())!!,
                    Charsets.UTF_8,
                ),
            )
            assertFalse(badHaptic.optBoolean("ok", false))

            // 5. fyre.geolocation — null / NaN returns {"error":"unavailable"}, real finite coords succeed.
            geoResponse = null
            val geoUnavail = JSONObject(
                String(host.invokeCapability(FyreCapabilityID.GEOLOCATION, "getCurrentPosition", "{}".toByteArray())!!, Charsets.UTF_8),
            )
            assertEquals("unavailable", geoUnavail.getString("error"))

            geoResponse = FyreGeolocationCoordinates(latitude = Double.NaN, longitude = 0.0, accuracy = 5.0)
            val geoNan = JSONObject(
                String(host.invokeCapability(FyreCapabilityID.GEOLOCATION, "getCurrentPosition", "{}".toByteArray())!!, Charsets.UTF_8),
            )
            assertEquals("unavailable", geoNan.getString("error"))

            geoResponse = FyreGeolocationCoordinates(latitude = 42.3601, longitude = -71.0589, accuracy = 8.5)
            val geoOk = JSONObject(
                String(host.invokeCapability(FyreCapabilityID.GEOLOCATION, "getCurrentPosition", "{}".toByteArray())!!, Charsets.UTF_8),
            )
            val lat = geoOk.getDouble("latitude")
            val lon = geoOk.getDouble("longitude")
            assertTrue(lat in -90.0..90.0)
            assertTrue(lon in -180.0..180.0)
            assertTrue(geoOk.getDouble("accuracy") >= 0.0)
            assertTrue(geoOk.has("timestamp"))
            // Verify not matching any forbidden stub coordinate.
            val forbiddenStubs = capJson.getJSONObject("capabilities")
                .getJSONObject("fyre.geolocation")
                .getJSONArray("forbidden_stub_coordinates")
            for (s in 0 until forbiddenStubs.length()) {
                val stub = forbiddenStubs.getJSONObject(s)
                val eps = stub.getDouble("epsilon")
                val matchesStub = abs(lat - stub.getDouble("latitude")) < eps &&
                    abs(lon - stub.getDouble("longitude")) < eps
                assertFalse("Geolocation matched forbidden stub: ${stub.getString("label")}", matchesStub)
            }

            // 6. fyre.motion — null / Infinity returns {"error":"unavailable"}, valid finite reading succeeds.
            motionResponse = null
            val motionUnavail = JSONObject(
                String(host.invokeCapability(FyreCapabilityID.MOTION, "requestCurrentMotion", "{}".toByteArray())!!, Charsets.UTF_8),
            )
            assertEquals("unavailable", motionUnavail.getString("error"))

            motionResponse = FyreDeviceMotionSnapshot(accelerationX = Double.POSITIVE_INFINITY, timestamp = 1.0)
            val motionInf = JSONObject(
                String(host.invokeCapability(FyreCapabilityID.MOTION, "requestCurrentMotion", "{}".toByteArray())!!, Charsets.UTF_8),
            )
            assertEquals("unavailable", motionInf.getString("error"))

            motionResponse = FyreDeviceMotionSnapshot(
                accelerationX = 0.1,
                accelerationY = -9.81,
                accelerationZ = 0.2,
                rotationRateAlpha = 0.01,
                rotationRateBeta = 0.02,
                rotationRateGamma = 0.03,
                timestamp = 1734192000.0,
            )
            val motionOk = JSONObject(
                String(host.invokeCapability(FyreCapabilityID.MOTION, "requestCurrentMotion", "{}".toByteArray())!!, Charsets.UTF_8),
            )
            val accel = motionOk.getJSONObject("acceleration")
            assertEquals(0.1, accel.getDouble("x"), 1e-9)
            assertEquals(-9.81, accel.getDouble("y"), 1e-9)
            assertEquals(0.2, accel.getDouble("z"), 1e-9)
            val rot = motionOk.getJSONObject("rotationRate")
            assertEquals(0.01, rot.getDouble("alpha"), 1e-9)
            assertEquals(0.02, rot.getDouble("beta"), 1e-9)
            assertEquals(0.03, rot.getDouble("gamma"), 1e-9)
            assertEquals(1734192000.0, motionOk.getDouble("timestamp"), 1e-9)

            // 7. fyre.notifications — requestPermission -> {status}, post -> {delivered, id}.
            val notifPerm = JSONObject(
                String(host.invokeCapability(FyreCapabilityID.NOTIFICATIONS, "requestPermission", "{}".toByteArray())!!, Charsets.UTF_8),
            )
            assertEquals("granted", notifPerm.getString("status"))
            val notifPost = JSONObject(
                String(
                    host.invokeCapability(
                        FyreCapabilityID.NOTIFICATIONS,
                        "post",
                        """{"id":"n-1","title":"Build","body":"Passed"}""".toByteArray(),
                    )!!,
                    Charsets.UTF_8,
                ),
            )
            assertTrue(notifPost.getBoolean("delivered"))
            assertEquals("n-1", notifPost.getString("id"))

            // Forbidden alias capability IDs MUST NOT dispatch!
            for (alias in forbiddenAliases) {
                assertNull("Forbidden capability alias '$alias' must not resolve", host.invokeCapability(alias, "read", "{}".toByteArray()))
            }
        }

        engine.shutdown()
        host.close()
    }

    // =========================================================================
    // 5. VSS Conformance Vectors (PascalCase, Booleans, attr(), var() Bomb, @supports)
    // =========================================================================

    @Test
    fun vssConformanceCasesMatchSpecV110() {
        val vssJson = JSONObject(File(resolveTckDir(), "fixtures/vss/vss_conformance.json").readText(Charsets.UTF_8))
        val cases = vssJson.getJSONArray("cases")
        assertEquals(5, cases.length())

        fun findById(root: FyreSubtreeNode, targetId: String): FyreSubtreeNode? {
            val stack = ArrayDeque<FyreSubtreeNode>()
            stack.addLast(root)
            while (stack.isNotEmpty()) {
                val cur = stack.removeLast()
                if (cur.attributes["id"] == targetId) return cur
                for (child in cur.children) stack.addLast(child)
            }
            return null
        }

        fun collectTags(root: FyreSubtreeNode): Set<String> {
            val tags = LinkedHashSet<String>()
            val stack = ArrayDeque<FyreSubtreeNode>()
            stack.addLast(root)
            while (stack.isNotEmpty()) {
                val cur = stack.removeLast()
                if (cur.kind == FyreNodeKind.ELEMENT) tags.add(cur.tagName)
                for (child in cur.children) stack.addLast(child)
            }
            return tags
        }

        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            when (val id = c.getString("id")) {
                "pascal_case_link_and_title_styled" -> {
                    val env = LocalVMLParser.parseEnvelope(c.getString("vml"))
                    val expected = c.getJSONObject("expected")
                    assertEquals(expected.getString("envelope_title"), env.title)
                    assertEquals(
                        jsonStringList(expected.getJSONArray("envelope_stylesheet_hrefs")),
                        env.stylesheetLinks.map { it.href },
                    )
                    val bodyTags = collectTags(env.root)
                    for (tag in jsonStringList(expected.getJSONArray("body_elements_present"))) {
                        assertTrue("Expected <$tag> in body, got $bodyTags", tag in bodyTags)
                    }
                    val compiled = LocalVSSEngine.compile(listOf(VSSStylesheetSource(c.getString("vss"))), activeDialect = "swiftui")
                    val resolved = LocalVSSEngine.resolve(env.root, compiled, FyreClientProfile())
                    val expStyles = expected.getJSONObject("resolved_styles_by_id")
                    for (key in expStyles.keys()) {
                        val node = findById(env.root, key)!!
                        assertEquals(jsonStringList(expStyles.getJSONArray(key)), resolved.statementsByNodeID[node.id])
                    }
                }

                "boolean_attr_false_and_zero", "attr_one_way_read_and_fallback" -> {
                    val parsed = LocalVMLParser.parse(c.getString("vml"))
                    val compiled = LocalVSSEngine.compile(listOf(VSSStylesheetSource(c.getString("vss"))), activeDialect = "jetpack")
                    val resolved = LocalVSSEngine.resolve(parsed.root, compiled, FyreClientProfile())
                    val expStyles = c.getJSONObject("expected").getJSONObject("resolved_styles_by_id")
                    for (key in expStyles.keys()) {
                        val node = findById(parsed.root, key)!!
                        assertEquals("$id/$key", jsonStringList(expStyles.getJSONArray(key)), resolved.statementsByNodeID[node.id])
                    }
                    if (id == "attr_one_way_read_and_fallback") {
                        assertEquals("#00FF00", findById(parsed.root, "parent")?.attributes?.get("accent"))
                        assertEquals("#FF3B30", findById(parsed.root, "custom")?.attributes?.get("accent"))
                        assertNull(findById(parsed.root, "fallback")?.attributes?.get("accent"))
                    }
                }

                "var_cycle_and_bomb_cap" -> {
                    val subcases = c.getJSONArray("subcases")
                    for (s in 0 until subcases.length()) {
                        val sub = subcases.getJSONObject(s)
                        val parsed = LocalVMLParser.parse(sub.getString("vml"))
                        val compiled = LocalVSSEngine.compile(listOf(VSSStylesheetSource(sub.getString("vss"))), activeDialect = "jetpack")
                        val resolved = LocalVSSEngine.resolve(parsed.root, compiled, FyreClientProfile())
                        val exp = sub.getJSONObject("expected")
                        val expStyles = exp.getJSONObject("resolved_styles_by_id")
                        for (key in expStyles.keys()) {
                            val node = findById(parsed.root, key)!!
                            assertEquals(
                                sub.getString("name"),
                                jsonStringList(expStyles.getJSONArray(key)),
                                resolved.statementsByNodeID[node.id],
                            )
                        }
                        if (exp.optBoolean("expects_diagnostic", false)) {
                            assertTrue(
                                "${sub.getString("name")} expected diagnostic",
                                resolved.diagnostics.isNotEmpty() || compiled.diagnostics.isNotEmpty(),
                            )
                        }
                    }
                }

                "supports_modifier_probe" -> {
                    val capsJson = c.getJSONObject("capabilities")
                    val probeMap = capsJson.getJSONObject("probe_responses")
                    val caps = FyreDialectCapabilities(
                        dialect = c.getString("dialect"),
                        supportedElements = jsonStringList(capsJson.getJSONArray("supported_elements")).toSet(),
                        supportedModifiers = jsonStringList(capsJson.getJSONArray("supported_modifiers")).toSet(),
                        supportsModifierSignature = { query -> probeMap.optBoolean(query, false) },
                    )
                    val parsed = LocalVMLParser.parse(c.getString("vml"))
                    val compiled = LocalVSSEngine.compile(
                        listOf(VSSStylesheetSource(c.getString("vss"))),
                        activeDialect = c.getString("dialect"),
                    )
                    val resolved = LocalVSSEngine.resolve(
                        root = parsed.root,
                        compiled = compiled,
                        profile = FyreClientProfile(),
                        capabilities = caps,
                        supportsCache = VSSSupportsCache(),
                    )
                    val expStyles = c.getJSONObject("expected").getJSONObject("resolved_styles_by_id")
                    for (key in expStyles.keys()) {
                        val node = findById(parsed.root, key)!!
                        assertEquals(jsonStringList(expStyles.getJSONArray(key)), resolved.statementsByNodeID[node.id])
                    }
                }

                else -> fail("Unhandled VSS conformance case: $id")
            }
        }
    }

    // =========================================================================
    // 6. GeometrySnapshot Concurrent Close Safety & Zero Core Dangerous Perms
    // =========================================================================

    @Test
    fun geometrySnapshotConcurrentCloseSafetyAndZeroCorePermissions() {
        val pool = Executors.newFixedThreadPool(4)
        try {
            val failure = AtomicReference<Throwable?>(null)
            repeat(20) { iteration ->
                val snapshot = GeometrySnapshot()
                snapshot.updateLayoutBox(1L, FyreRect(0.0, 0.0, 100.0, 40.0))
                val stop = AtomicBoolean(false)
                val ready = CountDownLatch(3)
                val done = CountDownLatch(3)

                repeat(3) { workerIdx ->
                    pool.execute {
                        ready.countDown()
                        try {
                            var step = 0
                            while (!stop.get() && step < 200) {
                                val id = (workerIdx + 1).toLong()
                                snapshot.updateLayoutBox(id, FyreRect(step.toDouble(), 0.0, 50.0, 20.0))
                                snapshot.layoutBox(id)
                                snapshot.updateScrollMetrics(id, FyreScrollMetrics(0.0, step.toDouble()))
                                snapshot.scrollMetrics(id)
                                step += 1
                            }
                        } catch (t: Throwable) {
                            failure.compareAndSet(null, t)
                        } finally {
                            done.countDown()
                        }
                    }
                }

                assertTrue("Workers failed to start in iteration $iteration", ready.await(5, TimeUnit.SECONDS))
                snapshot.close()
                stop.set(true)
                assertTrue("Workers failed to finish in iteration $iteration", done.await(5, TimeUnit.SECONDS))
                assertNull("Unexpected exception during concurrent GeometrySnapshot close: ${failure.get()}", failure.get())
                assertNull(snapshot.layoutBox(1L))
            }
        } finally {
            pool.shutdownNow()
        }

        // Core :fyre-jetpack module MUST NOT declare any dangerous Android privacy permissions.
        val coreManifest = File(resolveRepoRoot(), "fyre-jetpack/src/main/AndroidManifest.xml")
        if (coreManifest.isFile) {
            val manifestText = coreManifest.readText(Charsets.UTF_8)
            val forbiddenPerms = listOf(
                "ACCESS_FINE_LOCATION",
                "ACCESS_COARSE_LOCATION",
                "ACCESS_BACKGROUND_LOCATION",
                "POST_NOTIFICATIONS",
                "ACTIVITY_RECOGNITION",
                "BODY_SENSORS",
                "HIGH_SAMPLING_RATE_SENSORS",
                "CAMERA",
                "RECORD_AUDIO",
            )
            for (perm in forbiddenPerms) {
                assertFalse(
                    "Core :fyre-jetpack AndroidManifest.xml must not declare $perm",
                    manifestText.contains(perm),
                )
            }
        }
    }
}
