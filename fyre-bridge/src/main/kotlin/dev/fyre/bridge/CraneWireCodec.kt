package dev.fyre.bridge

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * Zero-dependency binary codec implementing `FYRE_WIRE_V1` (little-endian deterministic framing)
 * matching `crane-mock/src/wire.zig`, `vml_parser.zig`, `vss_parser.zig`, `vss_engine.zig`,
 * and `mock_host.zig` byte-for-byte.
 */
internal object CraneWireCodec {
    const val WIRE_MAGIC: Int = 0x46595201 // "FYR\x01"
    private const val MAX_LIST_ITEMS: Int = 500_000
    private const val MAX_STRING_BYTES: Int = 32 * 1024 * 1024

    // =========================================================================
    // Low-Level Little-Endian Writer / Reader
    // =========================================================================

    class Writer(initialCapacity: Int = 256) {
        private var buf = ByteArray(initialCapacity.coerceAtLeast(32))
        private var size = 0

        private fun ensureCapacity(extra: Int) {
            val needed = size + extra
            if (needed <= buf.size) return
            var nextCap = buf.size
            while (nextCap < needed) {
                nextCap = nextCap shl 1
            }
            buf = buf.copyOf(nextCap)
        }

        fun toByteArray(): ByteArray = buf.copyOf(size)

        fun writeU8(v: Int) {
            ensureCapacity(1)
            buf[size++] = (v and 0xFF).toByte()
        }

        fun writeBool(v: Boolean) {
            writeU8(if (v) 1 else 0)
        }

        fun writeU16(v: Int) {
            ensureCapacity(2)
            buf[size++] = (v and 0xFF).toByte()
            buf[size++] = ((v ushr 8) and 0xFF).toByte()
        }

        fun writeU32(v: Int) {
            ensureCapacity(4)
            buf[size++] = (v and 0xFF).toByte()
            buf[size++] = ((v ushr 8) and 0xFF).toByte()
            buf[size++] = ((v ushr 16) and 0xFF).toByte()
            buf[size++] = ((v ushr 24) and 0xFF).toByte()
        }

        fun writeI32(v: Int) = writeU32(v)

        fun writeU64(v: Long) {
            ensureCapacity(8)
            buf[size++] = (v and 0xFFL).toByte()
            buf[size++] = ((v ushr 8) and 0xFFL).toByte()
            buf[size++] = ((v ushr 16) and 0xFFL).toByte()
            buf[size++] = ((v ushr 24) and 0xFFL).toByte()
            buf[size++] = ((v ushr 32) and 0xFFL).toByte()
            buf[size++] = ((v ushr 40) and 0xFFL).toByte()
            buf[size++] = ((v ushr 48) and 0xFFL).toByte()
            buf[size++] = ((v ushr 56) and 0xFFL).toByte()
        }

        fun writeF64(v: Double) {
            writeU64(java.lang.Double.doubleToRawLongBits(v))
        }

        fun writeRawBytes(bytes: ByteArray) {
            if (bytes.isEmpty()) return
            ensureCapacity(bytes.size)
            System.arraycopy(bytes, 0, buf, size, bytes.size)
            size += bytes.size
        }

        fun writeBytes(bytes: ByteArray) {
            writeU32(bytes.size)
            writeRawBytes(bytes)
        }

        fun writeStr(s: String) {
            val bytes = s.toByteArray(Charsets.UTF_8)
            writeBytes(bytes)
        }

        fun writeOptStr(s: String?) {
            if (s == null) {
                writeU8(0)
            } else {
                writeU8(1)
                writeStr(s)
            }
        }

        fun writeOptBytes(bytes: ByteArray?) {
            if (bytes == null) {
                writeU8(0)
            } else {
                writeU8(1)
                writeBytes(bytes)
            }
        }

        fun writeOptU64(v: Long?) {
            if (v == null) {
                writeU8(0)
            } else {
                writeU8(1)
                writeU64(v)
            }
        }

        fun writeOptI32(v: Int?) {
            if (v == null) {
                writeU8(0)
            } else {
                writeU8(1)
                writeI32(v)
            }
        }

        fun writeOptF64(v: Double?) {
            if (v == null) {
                writeU8(0)
            } else {
                writeU8(1)
                writeF64(v)
            }
        }

        fun writeStrList(items: List<String>) {
            writeU32(items.size)
            for (item in items) writeStr(item)
        }

        fun writeOptStrList(items: List<String>?) {
            if (items == null) {
                writeU8(0)
            } else {
                writeU8(1)
                writeStrList(items)
            }
        }

        fun writeKVMap(map: Map<String, String>) {
            writeU32(map.size)
            for ((k, v) in map) {
                writeStr(k)
                writeStr(v)
            }
        }

        fun writeKVPairs(pairs: List<Pair<String, String>>) {
            writeU32(pairs.size)
            for ((k, v) in pairs) {
                writeStr(k)
                writeStr(v)
            }
        }
    }

    class Reader(data: ByteArray) {
        private val bb: ByteBuffer = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)

        val remaining: Int get() = bb.remaining()

        fun readU8(): Int {
            if (bb.remaining() < 1) throw IllegalArgumentException("Unexpected EOF reading u8")
            return bb.get().toInt() and 0xFF
        }

        fun readBool(): Boolean = readU8() != 0

        fun readU16(): Int {
            if (bb.remaining() < 2) throw IllegalArgumentException("Unexpected EOF reading u16")
            return bb.short.toInt() and 0xFFFF
        }

        fun readU32(): Int {
            if (bb.remaining() < 4) throw IllegalArgumentException("Unexpected EOF reading u32")
            return bb.int
        }

        fun readI32(): Int = readU32()

        fun readU64(): Long {
            if (bb.remaining() < 8) throw IllegalArgumentException("Unexpected EOF reading u64")
            return bb.long
        }

        fun readI64(): Long = readU64()

        fun readF64(): Double = java.lang.Double.longBitsToDouble(readU64())

        fun readBytes(): ByteArray {
            val len = readU32()
            if (len < 0 || len > MAX_STRING_BYTES || len > bb.remaining()) {
                throw IllegalArgumentException("Invalid wire byte length: $len")
            }
            if (len == 0) return ByteArray(0)
            val out = ByteArray(len)
            bb.get(out)
            return out
        }

        fun readStr(): String {
            val bytes = readBytes()
            return if (bytes.isEmpty()) "" else String(bytes, Charsets.UTF_8)
        }

        fun readOptStr(): String? = if (readU8() == 0) null else readStr()

        fun readOptBytes(): ByteArray? = if (readU8() == 0) null else readBytes()

        fun readOptU64(): Long? = if (readU8() == 0) null else readU64()

        fun readOptI32(): Int? = if (readU8() == 0) null else readI32()

        fun readOptF64(): Double? = if (readU8() == 0) null else readF64()

        fun readStrList(): List<String> {
            val count = readU32()
            if (count < 0 || count > MAX_LIST_ITEMS) throw IllegalArgumentException("Invalid list count: $count")
            if (count == 0) return emptyList()
            val list = ArrayList<String>(count)
            repeat(count) { list.add(readStr()) }
            return list
        }

        fun readOptStrList(): List<String>? = if (readU8() == 0) null else readStrList()

        fun readKVMap(): Map<String, String> {
            val count = readU32()
            if (count < 0 || count > MAX_LIST_ITEMS) throw IllegalArgumentException("Invalid KV count: $count")
            if (count == 0) return emptyMap()
            val map = LinkedHashMap<String, String>(count)
            repeat(count) {
                val k = readStr()
                val v = readStr()
                map[k] = v
            }
            return map
        }

        fun readKVPairs(): List<Pair<String, String>> {
            val count = readU32()
            if (count < 0 || count > MAX_LIST_ITEMS) throw IllegalArgumentException("Invalid KV count: $count")
            if (count == 0) return emptyList()
            val list = ArrayList<Pair<String, String>>(count)
            repeat(count) {
                val k = readStr()
                val v = readStr()
                list.add(k to v)
            }
            return list
        }
    }

    // =========================================================================
    // Wire DTOs for Bridge Internals
    // =========================================================================

    data class WireClientProfile(
        val dialect: String,
        val mediaType: String,
        val params: List<Pair<String, String>>,
    ) {
        fun paramsMapLower(): Map<String, String> {
            val map = LinkedHashMap<String, String>(params.size)
            for ((k, v) in params) {
                map[k.lowercase()] = v
            }
            return map
        }
    }

    data class WireVmlParseEnvelope(
        val status: Int,
        val nextNodeId: Long,
        val payload: ByteArray,
    )

    data class WireVssParsedSummary(
        val itemCount: Int,
        val totalRules: Int,
        val fontFaces: List<FyreFontFacePayload>,
        val diagnostics: List<VSSDiagnostic>,
    )

    data class WireVssResolveResult(
        val styleTable: List<String>,
        val nodeStyleIndices: Map<FyreNodeID, IntArray>,
        val fontFaces: List<FyreFontFacePayload>,
        val diagnostics: List<VSSDiagnostic>,
    )

    data class WireHostSummary(
        val isStarted: Boolean,
        val isShutdown: Boolean,
        val isOffline: Boolean,
        val openTabCount: Int,
        val recordedInputsCount: Int,
        val recordedNavsCount: Int,
        val recordedDialogsCount: Int,
        val recordedProfilesCount: Int,
        val recordedReachabilityCount: Int,
        val recordedPrefsCount: Int,
        val recordedMemoryCount: Int,
        val capabilityCount: Int,
        val layoutUpdateCount: Long,
        val flushStorageCount: Long,
        val resyncRequestCount: Long,
    )

    data class WireTabHistory(
        val currentIndex: Int,
        val historyBaseIndex: Int,
        val urls: List<String>,
    )

    data class WireRecordedNav(
        val tabID: FyreTabID,
        val kind: Int, // 0=navigate, 1=reload, 2=go_history
        val url: String? = null,
        val delta: Long = 0L,
    )

    // =========================================================================
    // ControlState & SubtreeNode (Iterative, Zero Recursion)
    // =========================================================================

    fun writeControlState(w: Writer, state: FyreControlState) {
        when (state) {
            FyreControlState.None -> w.writeU8(0)
            is FyreControlState.Text -> {
                w.writeU8(1)
                w.writeStr(state.value)
                w.writeOptI32(state.selectionStart)
                w.writeOptI32(state.selectionEnd)
            }

            is FyreControlState.Checked -> {
                w.writeU8(2)
                w.writeBool(state.isChecked)
            }

            is FyreControlState.Selection -> {
                w.writeU8(3)
                w.writeStrList(state.values)
            }

            is FyreControlState.Numeric -> {
                w.writeU8(4)
                w.writeF64(state.value)
                w.writeOptF64(state.min)
                w.writeOptF64(state.max)
                w.writeOptF64(state.step)
            }

            is FyreControlState.Date -> {
                w.writeU8(5)
                w.writeStr(state.iso8601)
            }

            is FyreControlState.MultiDate -> {
                w.writeU8(6)
                w.writeStrList(state.iso8601Values)
            }

            is FyreControlState.Color -> {
                w.writeU8(7)
                w.writeStr(state.cssValue)
            }
        }
    }

    fun readControlState(r: Reader): FyreControlState = when (val tag = r.readU8()) {
        0 -> FyreControlState.None
        1 -> FyreControlState.Text(
            value = r.readStr(),
            selectionStart = r.readOptI32(),
            selectionEnd = r.readOptI32(),
        )

        2 -> FyreControlState.Checked(r.readBool())
        3 -> FyreControlState.Selection(r.readStrList())
        4 -> FyreControlState.Numeric(
            value = r.readF64(),
            min = r.readOptF64(),
            max = r.readOptF64(),
            step = r.readOptF64(),
        )

        5 -> FyreControlState.Date(r.readStr())
        6 -> FyreControlState.MultiDate(r.readStrList())
        7 -> FyreControlState.Color(r.readStr())
        else -> throw IllegalArgumentException("Unknown ControlState wire tag: $tag")
    }

    fun writeSubtreeNode(w: Writer, root: FyreSubtreeNode) {
        val stack = ArrayDeque<FyreSubtreeNode>()
        stack.addLast(root)
        while (stack.isNotEmpty()) {
            val node = stack.removeLast()
            w.writeU64(node.id)
            w.writeU8(node.kind.ordinal)
            w.writeStr(node.tagName)
            w.writeStr(node.textValue)
            w.writeKVMap(node.attributes)
            writeControlState(w, node.controlState)
            w.writeU32(node.interactionStates.rawValue)
            w.writeOptStrList(node.resolvedStyleStatements)
            w.writeU32(node.children.size)
            for (i in node.children.lastIndex downTo 0) {
                stack.addLast(node.children[i])
            }
        }
    }

    fun encodeSubtreeNode(root: FyreSubtreeNode): ByteArray {
        val w = Writer()
        writeSubtreeNode(w, root)
        return w.toByteArray()
    }

    fun readSubtreeNode(r: Reader): FyreSubtreeNode {
        class Frame(
            val id: FyreNodeID,
            val kind: FyreNodeKind,
            val tagName: String,
            val textValue: String,
            val attributes: Map<String, String>,
            val controlState: FyreControlState,
            val interactionStates: FyreInteractionStates,
            val resolvedStyleStatements: List<String>?,
            val childrenExpected: Int,
            val children: ArrayList<FyreSubtreeNode> = ArrayList(childrenExpected),
        )

        val kindValues = FyreNodeKind.entries
        val stack = ArrayDeque<Frame>()
        var nodesRead = 0

        while (true) {
            nodesRead += 1
            if (nodesRead > MAX_LIST_ITEMS) throw IllegalArgumentException("SubtreeNode limit exceeded")

            val id = r.readU64()
            val kindOrd = r.readU8()
            if (kindOrd !in kindValues.indices) throw IllegalArgumentException("Unknown NodeKind tag: $kindOrd")
            val kind = kindValues[kindOrd]
            val tagName = r.readStr()
            val textValue = r.readStr()
            val attrs = r.readKVMap()
            val controlState = readControlState(r)
            val interactionStates = FyreInteractionStates(r.readU32())
            val resolvedStyles = r.readOptStrList()
            val childCount = r.readU32()
            if (childCount < 0 || childCount > MAX_LIST_ITEMS) {
                throw IllegalArgumentException("Invalid SubtreeNode child count: $childCount")
            }

            if (childCount > 0) {
                stack.addLast(
                    Frame(
                        id = id,
                        kind = kind,
                        tagName = tagName,
                        textValue = textValue,
                        attributes = attrs,
                        controlState = controlState,
                        interactionStates = interactionStates,
                        resolvedStyleStatements = resolvedStyles,
                        childrenExpected = childCount,
                    ),
                )
                continue
            }

            var completed = FyreSubtreeNode(
                id = id,
                kind = kind,
                tagName = tagName,
                textValue = textValue,
                attributes = attrs,
                controlState = controlState,
                interactionStates = interactionStates,
                resolvedStyleStatements = resolvedStyles,
                children = emptyList(),
            )

            while (stack.isNotEmpty()) {
                val top = stack.last()
                top.children.add(completed)
                if (top.children.size < top.childrenExpected) {
                    break
                }
                val finished = stack.removeLast()
                completed = FyreSubtreeNode(
                    id = finished.id,
                    kind = finished.kind,
                    tagName = finished.tagName,
                    textValue = finished.textValue,
                    attributes = finished.attributes,
                    controlState = finished.controlState,
                    interactionStates = finished.interactionStates,
                    resolvedStyleStatements = finished.resolvedStyleStatements,
                    children = finished.children,
                )
                if (stack.isEmpty()) return completed
            }
            if (stack.isEmpty()) return completed
        }
    }

    fun decodeSubtreeNode(bytes: ByteArray): FyreSubtreeNode = readSubtreeNode(Reader(bytes))

    // =========================================================================
    // RenderOp & RenderCommit
    // =========================================================================

    fun writeRenderOp(w: Writer, op: RenderOp) {
        when (op) {
            is RenderOp.ResetDocument -> {
                w.writeU8(0)
                writeSubtreeNode(w, op.root)
            }

            is RenderOp.InsertSubtree -> {
                w.writeU8(1)
                w.writeU64(op.parentID)
                w.writeOptU64(op.previousSiblingID)
                writeSubtreeNode(w, op.node)
            }

            is RenderOp.RemoveNode -> {
                w.writeU8(2)
                w.writeU64(op.nodeID)
            }

            is RenderOp.SetAttribute -> {
                w.writeU8(3)
                w.writeU64(op.nodeID)
                w.writeStr(op.name)
                w.writeStr(op.value)
            }

            is RenderOp.RemoveAttribute -> {
                w.writeU8(4)
                w.writeU64(op.nodeID)
                w.writeStr(op.name)
            }

            is RenderOp.SetText -> {
                w.writeU8(5)
                w.writeU64(op.nodeID)
                w.writeStr(op.text)
            }

            is RenderOp.SetControlState -> {
                w.writeU8(6)
                w.writeU64(op.nodeID)
                writeControlState(w, op.state)
            }

            is RenderOp.SetFocus -> {
                w.writeU8(7)
                w.writeOptU64(op.nodeID)
            }

            is RenderOp.SetInteractionStates -> {
                w.writeU8(8)
                w.writeU64(op.nodeID)
                w.writeU32(op.states.rawValue)
            }

            is RenderOp.ScrollTo -> {
                w.writeU8(9)
                w.writeU64(op.nodeID)
                w.writeF64(op.x)
                w.writeF64(op.y)
                w.writeBool(op.animated)
            }

            is RenderOp.ScrollIntoView -> {
                w.writeU8(10)
                w.writeU64(op.nodeID)
                w.writeU8(op.anchor.ordinal)
                w.writeBool(op.animated)
            }

            is RenderOp.SetResolvedStyles -> {
                w.writeU8(11)
                w.writeU64(op.nodeID)
                w.writeOptStrList(op.statements)
            }

            is RenderOp.SetInternedStyles -> {
                w.writeU8(12)
                w.writeU64(op.nodeID)
                w.writeU32(op.indices.size)
                for (idx in op.indices) w.writeU32(idx)
            }
        }
    }

    fun encodeOpsList(ops: List<RenderOp>): ByteArray {
        val w = Writer()
        w.writeU32(ops.size)
        for (op in ops) writeRenderOp(w, op)
        return w.toByteArray()
    }

    fun readRenderOp(r: Reader): RenderOp = when (val tag = r.readU8()) {
        0 -> RenderOp.ResetDocument(readSubtreeNode(r))
        1 -> RenderOp.InsertSubtree(
            parentID = r.readU64(),
            previousSiblingID = r.readOptU64(),
            node = readSubtreeNode(r),
        )

        2 -> RenderOp.RemoveNode(r.readU64())
        3 -> RenderOp.SetAttribute(
            nodeID = r.readU64(),
            name = r.readStr(),
            value = r.readStr(),
        )

        4 -> RenderOp.RemoveAttribute(
            nodeID = r.readU64(),
            name = r.readStr(),
        )

        5 -> RenderOp.SetText(
            nodeID = r.readU64(),
            text = r.readStr(),
        )

        6 -> RenderOp.SetControlState(
            nodeID = r.readU64(),
            state = readControlState(r),
        )

        7 -> RenderOp.SetFocus(r.readOptU64())
        8 -> RenderOp.SetInteractionStates(
            nodeID = r.readU64(),
            states = FyreInteractionStates(r.readU32()),
        )

        9 -> RenderOp.ScrollTo(
            nodeID = r.readU64(),
            x = r.readF64(),
            y = r.readF64(),
            animated = r.readBool(),
        )

        10 -> {
            val nodeId = r.readU64()
            val anchorOrd = r.readU8()
            val anchor = FyreScrollAnchor.entries.getOrElse(anchorOrd) { FyreScrollAnchor.CENTER }
            val animated = r.readBool()
            RenderOp.ScrollIntoView(nodeID = nodeId, anchor = anchor, animated = animated)
        }

        11 -> RenderOp.SetResolvedStyles(
            nodeID = r.readU64(),
            statements = r.readOptStrList(),
        )

        12 -> {
            val nodeId = r.readU64()
            val count = r.readU32()
            if (count < 0 || count > MAX_LIST_ITEMS) throw IllegalArgumentException("Invalid interned style count: $count")
            val indices = ArrayList<Int>(count)
            repeat(count) { indices.add(r.readU32()) }
            RenderOp.SetInternedStyles(nodeID = nodeId, indices = indices)
        }

        else -> throw IllegalArgumentException("Unknown RenderOp wire tag: $tag")
    }

    fun encodeRenderCommit(commit: RenderCommit): ByteArray {
        val w = Writer()
        w.writeU32(WIRE_MAGIC)
        w.writeU64(commit.tabID)
        w.writeU64(commit.sequence)
        w.writeU64(commit.timestampNanoseconds)
        w.writeStrList(commit.styleTable)
        w.writeU32(commit.ops.size)
        for (op in commit.ops) writeRenderOp(w, op)
        return w.toByteArray()
    }

    fun decodeRenderCommit(bytes: ByteArray): RenderCommit {
        val r = Reader(bytes)
        val magic = r.readU32()
        if (magic != WIRE_MAGIC) throw IllegalArgumentException("Invalid RenderCommit wire magic: $magic")
        val tabId = r.readU64()
        val sequence = r.readU64()
        val ts = r.readU64()
        val styleTable = r.readStrList()
        val opCount = r.readU32()
        if (opCount < 0 || opCount > MAX_LIST_ITEMS) throw IllegalArgumentException("Invalid opCount: $opCount")
        val ops = ArrayList<RenderOp>(opCount)
        repeat(opCount) { ops.add(readRenderOp(r)) }
        return RenderCommit(
            tabID = tabId,
            sequence = sequence,
            timestampNanoseconds = if (ts == 0L) System.nanoTime() else ts,
            ops = ops,
            styleTable = styleTable,
        )
    }

    // =========================================================================
    // Navigation, Connection, Dialog, Console, FontFace
    // =========================================================================

    private fun presentationHintToWire(hint: FyrePresentationHint?): Int = when (hint) {
        null -> 0
        FyrePresentationHint.PUSH -> 1
        FyrePresentationHint.REPLACE -> 2
        FyrePresentationHint.SHEET -> 3
        FyrePresentationHint.FULL_SCREEN_COVER -> 4
        FyrePresentationHint.POP_TO_ROOT -> 5
    }

    private fun presentationHintFromWire(raw: Int): FyrePresentationHint? = when (raw) {
        1 -> FyrePresentationHint.PUSH
        2 -> FyrePresentationHint.REPLACE
        3 -> FyrePresentationHint.SHEET
        4 -> FyrePresentationHint.FULL_SCREEN_COVER
        5 -> FyrePresentationHint.POP_TO_ROOT
        else -> null
    }

    fun encodeNavigationEvent(event: FyreNavigationEvent): ByteArray {
        val w = Writer()
        w.writeU64(event.tabID)
        w.writeU8(event.kind.ordinal)
        w.writeStr(event.url)
        w.writeOptStr(event.title)
        w.writeI32(event.entryIndex)
        w.writeStr(event.entryKey)
        w.writeU8(presentationHintToWire(event.presentationHint))
        return w.toByteArray()
    }

    fun decodeNavigationEvent(bytes: ByteArray): FyreNavigationEvent {
        val r = Reader(bytes)
        val tabId = r.readU64()
        val kindOrd = r.readU8()
        val kind = FyreNavigationKind.entries.getOrElse(kindOrd) { FyreNavigationKind.COMMITTED }
        val url = r.readStr()
        val title = r.readOptStr()
        val entryIndex = r.readI32()
        val entryKey = r.readStr()
        val hint = presentationHintFromWire(r.readU8())
        return FyreNavigationEvent(
            tabID = tabId,
            kind = kind,
            url = url,
            title = title,
            entryIndex = entryIndex,
            entryKey = entryKey,
            presentationHint = hint,
        )
    }

    fun writeNavigationFailure(w: Writer, tabID: FyreTabID, failure: FyreNavigationFailure) {
        w.writeU64(tabID)
        w.writeStr(failure.url)
        w.writeStr(failure.message)
        w.writeOptI32(failure.statusCode)
        w.writeBool(failure.isOffline)
    }

    fun encodeNavigationFailure(tabID: FyreTabID, failure: FyreNavigationFailure): ByteArray {
        val w = Writer()
        writeNavigationFailure(w, tabID, failure)
        return w.toByteArray()
    }

    fun readNavigationFailure(r: Reader): Pair<FyreTabID, FyreNavigationFailure> {
        val tabId = r.readU64()
        val url = r.readStr()
        val msg = r.readStr()
        val statusCode = r.readOptI32()
        val isOffline = r.readBool()
        return tabId to FyreNavigationFailure(
            url = url,
            message = msg,
            statusCode = statusCode,
            isOffline = isOffline,
        )
    }

    fun decodeNavigationFailure(bytes: ByteArray): Pair<FyreTabID, FyreNavigationFailure> =
        readNavigationFailure(Reader(bytes))

    fun encodeConnectionState(tabID: FyreTabID, state: FyreConnectionState): ByteArray {
        val w = Writer()
        when (state) {
            FyreConnectionState.Launch -> w.writeU8(0)
            FyreConnectionState.Connecting -> w.writeU8(1)
            FyreConnectionState.Connected -> w.writeU8(2)
            is FyreConnectionState.Disconnected -> {
                w.writeU8(3)
                w.writeOptStr(state.reason)
            }

            is FyreConnectionState.Error -> {
                w.writeU8(4)
                writeNavigationFailure(w, tabID, state.failure)
            }
        }
        return w.toByteArray()
    }

    fun decodeConnectionState(bytes: ByteArray): FyreConnectionState {
        val r = Reader(bytes)
        return when (val tag = r.readU8()) {
            0 -> FyreConnectionState.Launch
            1 -> FyreConnectionState.Connecting
            2 -> FyreConnectionState.Connected
            3 -> FyreConnectionState.Disconnected(r.readOptStr())
            4 -> FyreConnectionState.Error(readNavigationFailure(r).second)
            else -> throw IllegalArgumentException("Unknown ConnectionState wire tag: $tag")
        }
    }

    fun encodeDialogRequest(request: FyreDialogRequest): ByteArray {
        val w = Writer()
        w.writeU64(request.id)
        w.writeU64(request.tabID)
        when (val kind = request.kind) {
            is FyreDialogKind.Alert -> {
                w.writeU8(0)
                w.writeStr(kind.message)
                w.writeStr("")
            }

            is FyreDialogKind.Confirm -> {
                w.writeU8(1)
                w.writeStr(kind.message)
                w.writeStr("")
            }

            is FyreDialogKind.Prompt -> {
                w.writeU8(2)
                w.writeStr(kind.message)
                w.writeStr(kind.defaultText)
            }
        }
        return w.toByteArray()
    }

    fun decodeDialogRequest(bytes: ByteArray): FyreDialogRequest {
        val r = Reader(bytes)
        val id = r.readU64()
        val tabId = r.readU64()
        val kindTag = r.readU8()
        val message = r.readStr()
        val defaultText = r.readStr()
        val kind = when (kindTag) {
            0 -> FyreDialogKind.Alert(message)
            1 -> FyreDialogKind.Confirm(message)
            2 -> FyreDialogKind.Prompt(message, defaultText)
            else -> throw IllegalArgumentException("Unknown DialogKind wire tag: $kindTag")
        }
        return FyreDialogRequest(id = id, tabID = tabId, kind = kind)
    }

    fun writeDialogResponse(w: Writer, response: FyreDialogResponse) {
        when (response) {
            is FyreDialogResponse.Accepted -> {
                w.writeBool(true)
                w.writeOptStr(response.text)
            }

            FyreDialogResponse.Dismissed -> {
                w.writeBool(false)
                w.writeOptStr(null)
            }
        }
    }

    fun encodeDialogResponse(response: FyreDialogResponse): ByteArray {
        val w = Writer()
        writeDialogResponse(w, response)
        return w.toByteArray()
    }

    fun readDialogResponse(r: Reader): FyreDialogResponse {
        val accepted = r.readBool()
        val text = r.readOptStr()
        return if (accepted) FyreDialogResponse.Accepted(text) else FyreDialogResponse.Dismissed
    }

    fun decodeDialogResponse(bytes: ByteArray): FyreDialogResponse = readDialogResponse(Reader(bytes))

    fun decodeConsoleEvent(bytes: ByteArray): Pair<FyreConsoleLevel, String> {
        val r = Reader(bytes)
        val lvlOrd = r.readU8()
        val level = FyreConsoleLevel.entries.getOrElse(lvlOrd) { FyreConsoleLevel.LOG }
        val message = r.readStr()
        return level to message
    }

    fun writeFontFacePayload(w: Writer, payload: FyreFontFacePayload) {
        val d = payload.descriptor
        w.writeStr(d.family)
        w.writeOptStr(d.sourceURL)
        w.writeU16(d.weight.numericValue)
        w.writeU8(d.style.ordinal)
        w.writeU8(d.display.ordinal)
        w.writeOptBytes(payload.data)
        w.writeOptStr(payload.fileExtension)
    }

    fun encodeFontFacePayload(payload: FyreFontFacePayload): ByteArray {
        val w = Writer()
        writeFontFacePayload(w, payload)
        return w.toByteArray()
    }

    fun readFontFacePayload(r: Reader): FyreFontFacePayload {
        val family = r.readStr()
        val sourceUrl = r.readOptStr()
        val weightNum = r.readU16()
        val styleOrd = r.readU8()
        val displayOrd = r.readU8()
        val data = r.readOptBytes()
        val ext = r.readOptStr()
        val weight = FyreFontWeight.entries.minByOrNull { abs(it.numericValue - weightNum) } ?: FyreFontWeight.REGULAR
        val style = FyreFontStyle.entries.getOrElse(styleOrd) { FyreFontStyle.NORMAL }
        val display = FyreFontDisplay.entries.getOrElse(displayOrd) { FyreFontDisplay.SWAP }
        return FyreFontFacePayload(
            descriptor = FyreFontFaceDescriptor(
                family = family,
                sourceURL = sourceUrl,
                weight = weight,
                style = style,
                display = display,
            ),
            data = data,
            fileExtension = ext,
        )
    }

    fun decodeFontFacePayload(bytes: ByteArray): FyreFontFacePayload = readFontFacePayload(Reader(bytes))

    // =========================================================================
    // InputEvent
    // =========================================================================

    fun writeInputEvent(w: Writer, event: FyreInputEvent) {
        when (event) {
            is FyreInputEvent.Activate -> {
                w.writeU8(0)
                w.writeU64(event.nodeID)
            }

            is FyreInputEvent.EditControl -> {
                w.writeU8(1)
                w.writeU64(event.nodeID)
                writeControlState(w, event.state)
            }

            is FyreInputEvent.Key -> {
                w.writeU8(2)
                w.writeOptU64(event.nodeID)
                w.writeStr(event.key)
                w.writeStr(event.code)
                w.writeBool(event.isDown)
                w.writeU32(event.modifiers.rawValue)
            }

            is FyreInputEvent.IME -> {
                w.writeU8(3)
                w.writeU64(event.nodeID)
                w.writeU8(event.phase.ordinal)
                w.writeStr(event.text)
            }

            is FyreInputEvent.Focus -> {
                w.writeU8(4)
                w.writeOptU64(event.nodeID)
            }

            is FyreInputEvent.Hover -> {
                w.writeU8(5)
                w.writeU64(event.nodeID)
                w.writeBool(event.isHovering)
            }

            is FyreInputEvent.CustomEvent -> {
                w.writeU8(6)
                w.writeU64(event.nodeID)
                w.writeStr(event.name)
                w.writeOptStr(event.detailJSON)
            }

            is FyreInputEvent.AttributeMutation -> {
                w.writeU8(7)
                w.writeU64(event.nodeID)
                w.writeStr(event.name)
                w.writeOptStr(event.value)
                w.writeStr(event.eventName)
                w.writeOptStr(event.detailJSON)
            }
        }
    }

    fun encodeInputEvent(event: FyreInputEvent): ByteArray {
        val w = Writer()
        writeInputEvent(w, event)
        return w.toByteArray()
    }

    fun readInputEvent(r: Reader): FyreInputEvent = when (val tag = r.readU8()) {
        0 -> FyreInputEvent.Activate(r.readU64())
        1 -> FyreInputEvent.EditControl(
            nodeID = r.readU64(),
            state = readControlState(r),
        )

        2 -> FyreInputEvent.Key(
            nodeID = r.readOptU64(),
            key = r.readStr(),
            code = r.readStr(),
            isDown = r.readBool(),
            modifiers = FyreKeyModifiers(r.readU32()),
        )

        3 -> {
            val nodeId = r.readU64()
            val phase = FyreIMEPhase.entries.getOrElse(r.readU8()) { FyreIMEPhase.START }
            val text = r.readStr()
            FyreInputEvent.IME(nodeID = nodeId, phase = phase, text = text)
        }

        4 -> FyreInputEvent.Focus(r.readOptU64())
        5 -> FyreInputEvent.Hover(
            nodeID = r.readU64(),
            isHovering = r.readBool(),
        )

        6 -> FyreInputEvent.CustomEvent(
            nodeID = r.readU64(),
            name = r.readStr(),
            detailJSON = r.readOptStr(),
        )

        7 -> FyreInputEvent.AttributeMutation(
            nodeID = r.readU64(),
            name = r.readStr(),
            value = r.readOptStr(),
            eventName = r.readStr(),
            detailJSON = r.readOptStr(),
        )

        else -> throw IllegalArgumentException("Unknown InputEvent wire tag: $tag")
    }

    fun decodeInputEvent(bytes: ByteArray): FyreInputEvent = readInputEvent(Reader(bytes))

    // =========================================================================
    // Profile, Capabilities, CSSEnv, Preferences, Reachability
    // =========================================================================

    fun writeClientProfile(w: Writer, profile: WireClientProfile) {
        w.writeStr(profile.dialect)
        w.writeStr(profile.mediaType)
        w.writeKVPairs(profile.params)
    }

    fun encodeClientProfile(profile: WireClientProfile): ByteArray {
        val w = Writer()
        writeClientProfile(w, profile)
        return w.toByteArray()
    }

    fun readClientProfile(r: Reader): WireClientProfile = WireClientProfile(
        dialect = r.readStr(),
        mediaType = r.readStr(),
        params = r.readKVPairs(),
    )

    fun decodeClientProfile(bytes: ByteArray): WireClientProfile = readClientProfile(Reader(bytes))

    fun writeDialectCapabilities(w: Writer, caps: FyreDialectCapabilities) {
        w.writeStr(caps.dialect)
        w.writeStrList(caps.supportedElements.toList())
        w.writeStrList(caps.supportedModifiers.toList())
        w.writeBool(caps.supportsModifierSignature != null)
    }

    fun encodeDialectCapabilities(caps: FyreDialectCapabilities): ByteArray {
        val w = Writer()
        writeDialectCapabilities(w, caps)
        return w.toByteArray()
    }

    fun encodeCSSEnv(env: FyreCSSEnv, preferredTextScale: Double = env.preferredTextScale): ByteArray {
        val w = Writer(48)
        w.writeF64(env.safeAreaTop)
        w.writeF64(env.safeAreaBottom)
        w.writeF64(env.safeAreaLeading)
        w.writeF64(env.safeAreaTrailing)
        w.writeF64(env.keyboardInsetBottom)
        val safeScale = if (preferredTextScale.isFinite() && preferredTextScale > 0.0) preferredTextScale else 1.0
        w.writeF64(safeScale)
        return w.toByteArray()
    }

    fun encodeUserPreferences(prefs: FyreUserPreferences): ByteArray {
        val w = Writer(4)
        w.writeU8(prefs.colorScheme.ordinal)
        w.writeBool(prefs.reducedMotion)
        w.writeBool(prefs.highContrast)
        return w.toByteArray()
    }

    fun readUserPreferences(r: Reader): FyreUserPreferences {
        val csOrd = r.readU8()
        val cs = if (csOrd == 1) FyreColorScheme.DARK else FyreColorScheme.LIGHT
        val rm = r.readBool()
        val hc = r.readBool()
        return FyreUserPreferences(colorScheme = cs, reducedMotion = rm, highContrast = hc)
    }

    fun encodeReachability(state: FyreReachabilityState): ByteArray {
        val w = Writer(32)
        w.writeBool(state.isConnected)
        w.writeBool(state.isExpensive)
        w.writeBool(state.isConstrained)
        w.writeStr(state.interfaceKind)
        return w.toByteArray()
    }

    fun readReachability(r: Reader): FyreReachabilityState = FyreReachabilityState(
        isConnected = r.readBool(),
        isExpensive = r.readBool(),
        isConstrained = r.readBool(),
        interfaceKind = r.readStr(),
    )

    // =========================================================================
    // VML & VSS Stateless Envelopes
    // =========================================================================

    fun decodeVmlParseEnvelope(bytes: ByteArray): WireVmlParseEnvelope {
        val r = Reader(bytes)
        val status = r.readU32()
        val nextNodeId = r.readU64()
        val payload = r.readBytes()
        return WireVmlParseEnvelope(status = status, nextNodeId = nextNodeId, payload = payload)
    }

    fun decodeVssParsedSummary(bytes: ByteArray): WireVssParsedSummary {
        val r = Reader(bytes)
        val magic = r.readU32()
        if (magic != WIRE_MAGIC) throw IllegalArgumentException("Invalid VSSParsedStylesheet magic: $magic")
        val itemCount = r.readU32()
        val totalRules = r.readU32()
        val ffCount = r.readU32()
        if (ffCount < 0 || ffCount > MAX_LIST_ITEMS) throw IllegalArgumentException("Invalid fontFace count: $ffCount")
        val fontFaces = ArrayList<FyreFontFacePayload>(ffCount)
        repeat(ffCount) { fontFaces.add(readFontFacePayload(r)) }
        val diagCount = r.readU32()
        if (diagCount < 0 || diagCount > MAX_LIST_ITEMS) throw IllegalArgumentException("Invalid diag count: $diagCount")
        val diags = ArrayList<VSSDiagnostic>(diagCount)
        repeat(diagCount) {
            r.readU8() // 0=warning, 1=error -> WARNING
            val msg = r.readStr()
            diags.add(VSSDiagnostic(severity = VSSDiagnostic.Severity.WARNING, message = msg))
        }
        return WireVssParsedSummary(
            itemCount = itemCount,
            totalRules = totalRules,
            fontFaces = fontFaces,
            diagnostics = diags,
        )
    }

    fun decodeVssInlineStyleResult(bytes: ByteArray): VSSInlineStyleResult {
        val r = Reader(bytes)
        val magic = r.readU32()
        if (magic != WIRE_MAGIC) throw IllegalArgumentException("Invalid VSSInlineStyleResult magic: $magic")
        val cpCount = r.readU32()
        if (cpCount < 0 || cpCount > MAX_LIST_ITEMS) throw IllegalArgumentException("Invalid custom prop count: $cpCount")
        val customProps = ArrayList<VSSCustomPropertyDeclaration>(cpCount)
        repeat(cpCount) {
            customProps.add(VSSCustomPropertyDeclaration(name = r.readStr(), value = r.readStr()))
        }
        val stmtCount = r.readU32()
        if (stmtCount < 0 || stmtCount > MAX_LIST_ITEMS) throw IllegalArgumentException("Invalid statement count: $stmtCount")
        val statements = ArrayList<VSSRuleStatement>(stmtCount)
        repeat(stmtCount) {
            when (val tag = r.readU8()) {
                0 -> statements.add(VSSRuleStatement.Reset)
                1 -> statements.add(VSSRuleStatement.Modifier(r.readStr()))
                else -> throw IllegalArgumentException("Unknown VSSRuleStatement wire tag: $tag")
            }
        }
        val diagCount = r.readU32()
        if (diagCount < 0 || diagCount > MAX_LIST_ITEMS) throw IllegalArgumentException("Invalid diag count: $diagCount")
        val diags = ArrayList<VSSDiagnostic>(diagCount)
        repeat(diagCount) {
            r.readU8()
            diags.add(VSSDiagnostic(severity = VSSDiagnostic.Severity.WARNING, message = r.readStr()))
        }
        return VSSInlineStyleResult(
            customProperties = customProps,
            statements = statements,
            diagnostics = diags,
        )
    }

    fun encodeVssResolveRequest(
        root: FyreSubtreeNode,
        stylesheets: List<VSSStylesheetSource>,
        registry: Map<String, VSSStylesheetSource>,
        profile: FyreClientProfile,
        viewport: FyreViewportMetrics?,
        capabilities: FyreDialectCapabilities,
    ): ByteArray {
        val w = Writer(512)
        w.writeU32(WIRE_MAGIC)
        writeSubtreeNode(w, root)

        w.writeU32(stylesheets.size)
        for (sheet in stylesheets) {
            w.writeStr(sheet.url.orEmpty())
            w.writeOptStr(sheet.contentType)
            w.writeStr(sheet.vss)
        }

        w.writeU32(registry.size)
        for ((key, sheet) in registry) {
            w.writeStr(key)
            w.writeStr(sheet.url ?: key)
            w.writeOptStr(sheet.contentType)
            w.writeStr(sheet.vss)
        }

        // Inline style blocks (<style> tags) are passed via stylesheets above.
        w.writeU32(0)

        w.writeF64(viewport?.width ?: 0.0)
        w.writeF64(viewport?.height ?: 0.0)
        w.writeF64(viewport?.scale ?: profile.scale)
        w.writeU8(profile.colorScheme.ordinal)
        w.writeBool(profile.reducedMotion)
        w.writeBool(profile.contrast == FyreContrastMode.INCREASED)
        w.writeU8(1)
        writeClientProfile(w, profile.toWireProfile())

        writeDialectCapabilities(w, capabilities)
        return w.toByteArray()
    }

    fun decodeVssResolveResult(bytes: ByteArray): WireVssResolveResult {
        val r = Reader(bytes)
        val magic = r.readU32()
        if (magic != WIRE_MAGIC) throw IllegalArgumentException("Invalid VSSResolveResult magic: $magic")
        val styleTable = r.readStrList()
        val mapCount = r.readU32()
        if (mapCount < 0 || mapCount > MAX_LIST_ITEMS) throw IllegalArgumentException("Invalid map count: $mapCount")
        val nodeMap = HashMap<FyreNodeID, IntArray>(mapCount)
        repeat(mapCount) {
            val nid = r.readU64()
            val idxCount = r.readU32()
            if (idxCount < 0 || idxCount > MAX_LIST_ITEMS) throw IllegalArgumentException("Invalid idxCount: $idxCount")
            val indices = IntArray(idxCount) { r.readU32() }
            nodeMap[nid] = indices
        }
        val ffCount = r.readU32()
        if (ffCount < 0 || ffCount > MAX_LIST_ITEMS) throw IllegalArgumentException("Invalid ffCount: $ffCount")
        val fontFaces = ArrayList<FyreFontFacePayload>(ffCount)
        repeat(ffCount) { fontFaces.add(readFontFacePayload(r)) }
        val diagCount = r.readU32()
        if (diagCount < 0 || diagCount > MAX_LIST_ITEMS) throw IllegalArgumentException("Invalid diagCount: $diagCount")
        val diags = ArrayList<VSSDiagnostic>(diagCount)
        repeat(diagCount) {
            r.readU8()
            diags.add(VSSDiagnostic(severity = VSSDiagnostic.Severity.WARNING, message = r.readStr()))
        }
        return WireVssResolveResult(
            styleTable = styleTable,
            nodeStyleIndices = nodeMap,
            fontFaces = fontFaces,
            diagnostics = diags,
        )
    }

    // =========================================================================
    // Host State Introspection Query Decoders (CRANE_QUERY_*)
    // =========================================================================

    fun decodeHostSummary(bytes: ByteArray): WireHostSummary {
        val r = Reader(bytes)
        val magic = r.readU32()
        if (magic != WIRE_MAGIC) throw IllegalArgumentException("Invalid HostSummary wire magic: $magic")
        return WireHostSummary(
            isStarted = r.readBool(),
            isShutdown = r.readBool(),
            isOffline = r.readBool(),
            openTabCount = r.readU32(),
            recordedInputsCount = r.readU32(),
            recordedNavsCount = r.readU32(),
            recordedDialogsCount = r.readU32(),
            recordedProfilesCount = r.readU32(),
            recordedReachabilityCount = r.readU32(),
            recordedPrefsCount = r.readU32(),
            recordedMemoryCount = r.readU32(),
            capabilityCount = r.readU32(),
            layoutUpdateCount = r.readU64(),
            flushStorageCount = r.readU64(),
            resyncRequestCount = r.readU64(),
        )
    }

    fun decodeOpenTabs(bytes: ByteArray): List<FyreTabID> {
        val r = Reader(bytes)
        val count = r.readU32()
        if (count < 0 || count > MAX_LIST_ITEMS) throw IllegalArgumentException("Invalid tab count: $count")
        val list = ArrayList<FyreTabID>(count)
        repeat(count) { list.add(r.readU64()) }
        return list
    }

    fun decodeTabHistory(bytes: ByteArray): WireTabHistory {
        val r = Reader(bytes)
        val currentIdx = r.readI32()
        val baseIdx = r.readI32()
        val urls = r.readStrList()
        return WireTabHistory(currentIndex = currentIdx, historyBaseIndex = baseIdx, urls = urls)
    }

    fun decodeRecordedInputs(bytes: ByteArray): List<Pair<FyreTabID, FyreInputEvent>> {
        val r = Reader(bytes)
        val count = r.readU32()
        if (count < 0 || count > MAX_LIST_ITEMS) throw IllegalArgumentException("Invalid inputs count: $count")
        val list = ArrayList<Pair<FyreTabID, FyreInputEvent>>(count)
        repeat(count) {
            val tabId = r.readU64()
            val event = readInputEvent(r)
            list.add(tabId to event)
        }
        return list
    }

    fun decodeRecordedNavs(bytes: ByteArray): List<WireRecordedNav> {
        val r = Reader(bytes)
        val count = r.readU32()
        if (count < 0 || count > MAX_LIST_ITEMS) throw IllegalArgumentException("Invalid navs count: $count")
        val list = ArrayList<WireRecordedNav>(count)
        repeat(count) {
            val tabId = r.readU64()
            when (val kind = r.readU8()) {
                0 -> list.add(WireRecordedNav(tabID = tabId, kind = 0, url = r.readStr()))
                1 -> list.add(WireRecordedNav(tabID = tabId, kind = 1))
                2 -> list.add(WireRecordedNav(tabID = tabId, kind = 2, delta = r.readI64()))
                else -> throw IllegalArgumentException("Unknown RecordedNav tag: $kind")
            }
        }
        return list
    }

    fun decodeRecordedDialogs(bytes: ByteArray): List<Pair<Long, FyreDialogResponse>> {
        val r = Reader(bytes)
        val count = r.readU32()
        if (count < 0 || count > MAX_LIST_ITEMS) throw IllegalArgumentException("Invalid dialogs count: $count")
        val list = ArrayList<Pair<Long, FyreDialogResponse>>(count)
        repeat(count) {
            val reqId = r.readU64()
            val resp = readDialogResponse(r)
            list.add(reqId to resp)
        }
        return list
    }

    fun decodeRecordedProfiles(bytes: ByteArray): List<WireClientProfile> {
        val r = Reader(bytes)
        val count = r.readU32()
        if (count < 0 || count > MAX_LIST_ITEMS) throw IllegalArgumentException("Invalid profiles count: $count")
        val list = ArrayList<WireClientProfile>(count)
        repeat(count) { list.add(readClientProfile(r)) }
        return list
    }

    fun decodeRecordedReachability(bytes: ByteArray): List<FyreReachabilityState> {
        val r = Reader(bytes)
        val count = r.readU32()
        if (count < 0 || count > MAX_LIST_ITEMS) throw IllegalArgumentException("Invalid reachability count: $count")
        val list = ArrayList<FyreReachabilityState>(count)
        repeat(count) { list.add(readReachability(r)) }
        return list
    }

    fun decodeRecordedPrefs(bytes: ByteArray): List<FyreUserPreferences> {
        val r = Reader(bytes)
        val count = r.readU32()
        if (count < 0 || count > MAX_LIST_ITEMS) throw IllegalArgumentException("Invalid prefs count: $count")
        val list = ArrayList<FyreUserPreferences>(count)
        repeat(count) { list.add(readUserPreferences(r)) }
        return list
    }

    fun decodeRecordedMemory(bytes: ByteArray): List<FyreMemoryPressureLevel> {
        val r = Reader(bytes)
        val count = r.readU32()
        if (count < 0 || count > MAX_LIST_ITEMS) throw IllegalArgumentException("Invalid memory count: $count")
        val list = ArrayList<FyreMemoryPressureLevel>(count)
        repeat(count) {
            val lvl = r.readU8()
            list.add(
                if (lvl == FyreMemoryPressureLevel.CRITICAL.ordinal) {
                    FyreMemoryPressureLevel.CRITICAL
                } else {
                    FyreMemoryPressureLevel.MODERATE
                },
            )
        }
        return list
    }

    // =========================================================================
    // DialectManifest, DevToolsOptions & DevToolsInfo (crane-mock v0.2.0)
    // =========================================================================

    fun writeElementDefinitionSpec(w: Writer, spec: FyreElementDefinitionSpec) {
        w.writeStr(spec.tagName)
        w.writeStrList(spec.observedAttributes)
        w.writeBool(spec.formAssociated)
        w.writeU8(spec.controlStateSchema.wireValue)
        w.writeStr(spec.defaultAriaRole)
        w.writeStrList(spec.templateSlots)
        w.writeBool(spec.contextSpecificModifiers)
        w.writeStrList(spec.jsProperties)
        w.writeStrList(spec.jsMethods)
        w.writeStrList(spec.dispatchedEvents)
    }

    fun readElementDefinitionSpec(r: Reader): FyreElementDefinitionSpec {
        val tagName = r.readStr()
        val observedAttributes = r.readStrList()
        val formAssociated = r.readBool()
        val schemaRaw = r.readU8()
        val controlStateSchema = FyreControlStateSchema.fromWireValue(schemaRaw)
        val defaultAriaRole = r.readStr()
        val templateSlots = r.readStrList()
        val contextSpecificModifiers = r.readBool()
        val jsProperties = r.readStrList()
        val jsMethods = r.readStrList()
        val dispatchedEvents = r.readStrList()
        return FyreElementDefinitionSpec(
            tagName = tagName,
            observedAttributes = observedAttributes,
            formAssociated = formAssociated,
            controlStateSchema = controlStateSchema,
            defaultAriaRole = defaultAriaRole,
            templateSlots = templateSlots,
            contextSpecificModifiers = contextSpecificModifiers,
            jsProperties = jsProperties,
            jsMethods = jsMethods,
            dispatchedEvents = dispatchedEvents,
        )
    }

    fun encodeDialectManifest(manifest: FyreDialectManifest): ByteArray {
        val w = Writer(512)
        w.writeU32(WIRE_MAGIC)
        w.writeStr(manifest.dialect)
        w.writeStr(manifest.contentType)
        w.writeStr(manifest.vssMediaType)
        w.writeU32(manifest.elements.size)
        for (spec in manifest.elements) {
            writeElementDefinitionSpec(w, spec)
        }
        w.writeStrList(manifest.modifiers)
        w.writeStrList(manifest.nativeFunctions)
        w.writeStrList(manifest.capabilityIds)
        return w.toByteArray()
    }

    fun decodeDialectManifest(bytes: ByteArray): FyreDialectManifest {
        val r = Reader(bytes)
        val magic = r.readU32()
        if (magic != WIRE_MAGIC) throw IllegalArgumentException("Invalid DialectManifest wire magic: $magic")
        val dialect = r.readStr()
        val contentType = r.readStr()
        val vssMediaType = r.readStr()
        val elemCount = r.readU32()
        if (elemCount < 0 || elemCount > MAX_LIST_ITEMS) {
            throw IllegalArgumentException("Invalid DialectManifest element count: $elemCount")
        }
        val elements = ArrayList<FyreElementDefinitionSpec>(elemCount)
        repeat(elemCount) { elements.add(readElementDefinitionSpec(r)) }
        val modifiers = r.readStrList()
        val nativeFunctions = r.readStrList()
        val capabilityIds = r.readStrList()
        return FyreDialectManifest(
            dialect = dialect,
            contentType = contentType,
            vssMediaType = vssMediaType,
            elements = elements,
            modifiers = modifiers,
            nativeFunctions = nativeFunctions,
            capabilityIds = capabilityIds,
        )
    }

    fun encodeDevToolsOptions(options: FyreDevToolsOptions): ByteArray {
        val w = Writer(32)
        w.writeBool(options.enabled)
        w.writeStr(options.host)
        w.writeU16(options.port.coerceIn(0, 65_535))
        w.writeBool(options.enableMCP)
        w.writeU16(options.mcpPort.coerceIn(0, 65_535))
        return w.toByteArray()
    }

    fun decodeDevToolsInfo(bytes: ByteArray): Pair<Boolean, FyreDevToolsInfo> {
        val r = Reader(bytes)
        val active = r.readBool()
        val inspectorUrl = r.readStr().ifEmpty { null }
        val frontendUrl = r.readStr().ifEmpty { null }
        val mcpUrl = r.readStr().ifEmpty { null }
        val port = r.readU16()
        return active to FyreDevToolsInfo(
            inspectorURL = inspectorUrl,
            frontendURL = frontendUrl,
            mcpURL = mcpUrl,
            port = port,
        )
    }
}
