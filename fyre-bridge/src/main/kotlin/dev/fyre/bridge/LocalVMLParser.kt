package dev.fyre.bridge

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXParseException
import org.xml.sax.helpers.DefaultHandler
import java.io.StringReader
import javax.xml.XMLConstants
import javax.xml.parsers.SAXParserFactory

/** Error raised by [LocalVMLParser] when a VML document cannot be parsed as valid XML. */
sealed class LocalVMLParseException(message: String) : Exception(message) {
    class EmptyInput : LocalVMLParseException("VML input is empty.")
    class XmlParseError(val detail: String, val line: Int, val column: Int) :
        LocalVMLParseException("VML XML parse error at line $line, column $column: $detail")

    class MissingRootElement : LocalVMLParseException("VML document did not contain a root element.")
}

/**
 * Strict case-sensitive XML parser converting VML 2.0 (`text/jetpack+vml`) markup into a
 * [FyreSubtreeNode] document tree.
 *
 * - Rejects DTDs, `<!ENTITY`, `SYSTEM`/`PUBLIC`, and external entities (XXE-safe).
 * - Accepts a single leading safe `<!doctype jetpack+vml>` or `<!doctype vml>` preamble.
 * - Preserves exact tag and attribute casing (`Column`, `OutlinedTextField`, `fontSize`, etc.).
 * - Infers initial [FyreControlState] for built-in Jetpack Compose VML form controls.
 */
object LocalVMLParser {
    private val SAFE_DOCTYPE_REGEX = Regex(
        pattern = """^(\uFEFF?(?:\s|<!--[\s\S]*?-->|<\?[\s\S]*?\?>)*)(<!doctype\s+(?:jetpack\+vml|vml)\s*>)""",
        option = RegexOption.IGNORE_CASE,
    )

    data class ParseResult(
        val root: FyreSubtreeNode,
        val nextNodeID: FyreNodeID,
        val nodeCount: Long,
    )

    @Throws(LocalVMLParseException::class)
    fun parse(vml: String, startingNodeID: FyreNodeID = 1L): ParseResult {
        if (vml.isBlank()) throw LocalVMLParseException.EmptyInput()

        val sanitized = sanitizePrologAndRejectDisallowedDTD(vml)
        val docID = if (startingNodeID <= 0L) 1L else startingNodeID
        var nextID = if (docID == Long.MAX_VALUE) 1L else docID + 1L
        var count = 1L

        val factory = SAXParserFactory.newInstance().apply {
            isNamespaceAware = false
            isValidating = false
            // Android's built-in Expat SAXParserFactory throws SAXNotRecognizedException on
            // Xerces/JDK feature URIs. Enforce DTD/XXE rejection in our own prolog scanner +
            // resolveEntity handler below, and enable parser-level features wherever supported.
            trySetFeature(this, XMLConstants.FEATURE_SECURE_PROCESSING, true)
            trySetFeature(this, "http://apache.org/xml/features/disallow-doctype-decl", true)
            trySetFeature(this, "http://xml.org/sax/features/external-general-entities", false)
            trySetFeature(this, "http://xml.org/sax/features/external-parameter-entities", false)
            trySetFeature(this, "http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
        }

        class Frame(
            val id: FyreNodeID,
            val kind: FyreNodeKind,
            val tagName: String,
            val attributes: Map<String, String>,
            val controlState: FyreControlState,
            val interactionStates: FyreInteractionStates,
            val children: MutableList<FyreSubtreeNode> = mutableListOf(),
            val textBuffer: StringBuilder = StringBuilder(),
        )

        val stack = ArrayDeque<Frame>()
        val topLevel = mutableListOf<FyreSubtreeNode>()

        fun allocateID(): FyreNodeID {
            val allocated = if (nextID <= 0L) 1L else nextID
            nextID = if (allocated == Long.MAX_VALUE) 1L else allocated + 1L
            count += 1L
            return allocated
        }

        fun flushTextIntoTop() {
            val parent = stack.lastOrNull() ?: return
            if (parent.textBuffer.isEmpty()) return
            val raw = parent.textBuffer.toString()
            parent.textBuffer.setLength(0)
            // Drop pure indentation whitespace between block elements unless inside Text/style/script/title.
            val preservePureWhitespace = parent.tagName == "Text" ||
                parent.tagName == "style" ||
                parent.tagName == "script" ||
                parent.tagName == "title"
            if (!preservePureWhitespace && raw.isBlank() && raw.contains('\n')) {
                return
            }
            parent.children.add(
                FyreSubtreeNode(
                    id = allocateID(),
                    kind = FyreNodeKind.TEXT,
                    textValue = raw,
                ),
            )
        }

        val handler = object : DefaultHandler() {
            override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) {
                flushTextIntoTop()
                val attrMap = LinkedHashMap<String, String>(attributes.length)
                for (i in 0 until attributes.length) {
                    attrMap[attributes.getQName(i)] = attributes.getValue(i)
                }
                val kind = if (qName == "template") FyreNodeKind.TEMPLATE else FyreNodeKind.ELEMENT
                val controlState = inferControlState(qName, attrMap)
                val interaction = inferInteractionStates(qName, attrMap, controlState)
                stack.addLast(
                    Frame(
                        id = allocateID(),
                        kind = kind,
                        tagName = qName,
                        attributes = attrMap,
                        controlState = controlState,
                        interactionStates = interaction,
                    ),
                )
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (length <= 0) return
                val parent = stack.lastOrNull() ?: return
                parent.textBuffer.append(ch, start, length)
            }

            override fun endElement(uri: String?, localName: String?, qName: String) {
                flushTextIntoTop()
                val frame = stack.removeLastOrNull() ?: return
                val node = FyreSubtreeNode(
                    id = frame.id,
                    kind = frame.kind,
                    tagName = frame.tagName,
                    attributes = frame.attributes,
                    controlState = frame.controlState,
                    interactionStates = frame.interactionStates,
                    children = frame.children,
                )
                val parent = stack.lastOrNull()
                if (parent != null) {
                    parent.children.add(node)
                } else {
                    topLevel.add(node)
                }
            }

            override fun resolveEntity(publicId: String?, systemId: String?): InputSource {
                throw LocalVMLParseException.XmlParseError(
                    detail = "External entities are forbidden in VML.",
                    line = 1,
                    column = 1,
                )
            }

            override fun fatalError(e: SAXParseException) {
                throw LocalVMLParseException.XmlParseError(
                    detail = e.message ?: "Malformed XML",
                    line = e.lineNumber,
                    column = e.columnNumber,
                )
            }
        }

        try {
            factory.newSAXParser().parse(InputSource(StringReader(sanitized)), handler)
        } catch (e: LocalVMLParseException) {
            throw e
        } catch (e: SAXParseException) {
            throw LocalVMLParseException.XmlParseError(
                detail = e.message ?: "Malformed XML",
                line = e.lineNumber,
                column = e.columnNumber,
            )
        } catch (e: Exception) {
            throw LocalVMLParseException.XmlParseError(
                detail = e.message ?: e::class.simpleName ?: "XML parse error",
                line = 1,
                column = 1,
            )
        }

        if (topLevel.none { it.kind == FyreNodeKind.ELEMENT || it.kind == FyreNodeKind.TEMPLATE }) {
            throw LocalVMLParseException.MissingRootElement()
        }

        val root = FyreSubtreeNode(
            id = docID,
            kind = FyreNodeKind.DOCUMENT,
            children = topLevel,
        )
        return ParseResult(root = root, nextNodeID = nextID, nodeCount = count)
    }

    private fun trySetFeature(factory: SAXParserFactory, name: String, value: Boolean) {
        try {
            factory.setFeature(name, value)
        } catch (_: Exception) {
            // Android's Expat SAXParserFactory does not recognize Xerces/JDK feature URIs;
            // DTD and XXE protection is enforced directly by sanitizePrologAndRejectDisallowedDTD
            // and DefaultHandler.resolveEntity.
        }
    }

    /**
     * Strips an optional UTF-8 BOM, strictly rejects any DTD/markup declaration (`<!DOCTYPE`,
     * `<!ENTITY`, `<!ELEMENT`, `<!ATTLIST`, `<!NOTATION`, etc.) outside comments/PIs/CDATA,
     * and blanks a single safe leading `<!doctype jetpack+vml>` or `<!doctype vml>` preamble
     * with spaces (preserving newlines for accurate parse-error line numbers).
     */
    private fun sanitizePrologAndRejectDisallowedDTD(vml: String): String {
        val withoutBom = if (vml.startsWith("\uFEFF")) vml.substring(1) else vml
        val n = withoutBom.length
        var i = 0
        var line = 1
        var col = 1
        var inProlog = true
        var safeDoctypeRange: IntRange? = null

        while (i < n) {
            val ch = withoutBom[i]
            if (ch == '<') {
                // Processing instruction: <? ... ?>
                if (i + 1 < n && withoutBom[i + 1] == '?') {
                    val startLine = line
                    val startCol = col
                    i += 2
                    col += 2
                    var closed = false
                    while (i < n) {
                        if (withoutBom[i] == '?' && i + 1 < n && withoutBom[i + 1] == '>') {
                            i += 2
                            col += 2
                            closed = true
                            break
                        }
                        if (withoutBom[i] == '\n') {
                            line += 1
                            col = 1
                        } else {
                            col += 1
                        }
                        i += 1
                    }
                    if (!closed) {
                        throw LocalVMLParseException.XmlParseError("Unterminated XML processing instruction.", startLine, startCol)
                    }
                    continue
                }
                // Comment: <!-- ... -->
                if (withoutBom.startsWith("<!--", i)) {
                    val startLine = line
                    val startCol = col
                    i += 4
                    col += 4
                    var closed = false
                    while (i < n) {
                        if (withoutBom.startsWith("-->", i)) {
                            i += 3
                            col += 3
                            closed = true
                            break
                        }
                        if (withoutBom[i] == '\n') {
                            line += 1
                            col = 1
                        } else {
                            col += 1
                        }
                        i += 1
                    }
                    if (!closed) {
                        throw LocalVMLParseException.XmlParseError("Unterminated XML comment.", startLine, startCol)
                    }
                    continue
                }
                // CDATA section: <![CDATA[ ... ]]>
                if (withoutBom.startsWith("<![CDATA[", i)) {
                    val startLine = line
                    val startCol = col
                    i += 9
                    col += 9
                    var closed = false
                    while (i < n) {
                        if (withoutBom.startsWith("]]>", i)) {
                            i += 3
                            col += 3
                            closed = true
                            break
                        }
                        if (withoutBom[i] == '\n') {
                            line += 1
                            col = 1
                        } else {
                            col += 1
                        }
                        i += 1
                    }
                    if (!closed) {
                        throw LocalVMLParseException.XmlParseError("Unterminated CDATA section.", startLine, startCol)
                    }
                    continue
                }
                // Any <! declaration (DOCTYPE, ENTITY, ELEMENT, ATTLIST, NOTATION, ...)
                if (i + 1 < n && withoutBom[i + 1] == '!') {
                    if (inProlog && safeDoctypeRange == null) {
                        val match = SAFE_DOCTYPE_REGEX.find(withoutBom.substring(i))
                        if (match != null && match.groups[1]?.value.isNullOrEmpty()) {
                            val group = match.groups[2]
                            if (group != null) {
                                val startIdx = i + group.range.first
                                val endIdx = i + group.range.last
                                safeDoctypeRange = startIdx..endIdx
                                for (k in startIdx..endIdx) {
                                    if (withoutBom[k] == '\n') {
                                        line += 1
                                        col = 1
                                    } else {
                                        col += 1
                                    }
                                }
                                i = endIdx + 1
                                continue
                            }
                        }
                    }
                    throw LocalVMLParseException.XmlParseError(
                        detail = "Disallowed XML DTD or markup declaration in VML.",
                        line = line,
                        column = col,
                    )
                }
                // Opening element tag marks end of XML prolog.
                if (i + 1 < n && withoutBom[i + 1] != '/') {
                    inProlog = false
                }
            }
            if (ch == '\n') {
                line += 1
                col = 1
            } else {
                col += 1
            }
            i += 1
        }

        val range = safeDoctypeRange ?: return withoutBom
        val replacement = buildString(range.last - range.first + 1) {
            for (k in range) {
                val c = withoutBom[k]
                append(if (c == '\n' || c == '\r') c else ' ')
            }
        }
        return withoutBom.replaceRange(range, replacement)
    }

    fun boolAttributeValue(raw: String?): Boolean {
        val trimmed = raw?.trim()?.lowercase() ?: return false
        return when (trimmed) {
            "", "true", "1", "yes", "on" -> true
            "false", "0", "no", "off" -> false
            else -> true
        }
    }

    fun parseFiniteDouble(raw: String?): Double? {
        val trimmed = raw?.trim() ?: return null
        if (trimmed.isEmpty()) return null
        val d = trimmed.toDoubleOrNull() ?: return null
        return if (d.isFinite()) d else null
    }

    fun parseCommaSeparatedList(raw: String): List<String> =
        raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    /** Infers initial [FyreControlState] for built-in Jetpack Compose VML form controls. */
    fun inferControlState(tagName: String, attributes: Map<String, String>): FyreControlState {
        return when (tagName) {
            "TextField", "OutlinedTextField", "BasicTextField", "SearchBar" -> {
                val text = attributes["value"] ?: attributes["text"] ?: ""
                val selStart = attributes["selectionStart"]?.toIntOrNull()?.takeIf { it in 0..text.length }
                val selEnd = attributes["selectionEnd"]?.toIntOrNull()?.takeIf { it in 0..text.length }
                FyreControlState.Text(value = text, selectionStart = selStart, selectionEnd = selEnd)
            }

            "Switch", "Checkbox", "RadioButton", "FilterChip", "IconToggleButton" -> {
                val checked = when {
                    attributes.containsKey("checked") -> boolAttributeValue(attributes["checked"])
                    attributes.containsKey("selected") -> boolAttributeValue(attributes["selected"])
                    attributes.containsKey("isOn") -> boolAttributeValue(attributes["isOn"])
                    else -> false
                }
                FyreControlState.Checked(checked)
            }

            "Slider" -> {
                val minVal = parseFiniteDouble(attributes["min"])
                    ?: parseFiniteDouble(attributes["lowerBound"])
                    ?: parseRangeBounds(attributes["valueRange"] ?: attributes["in"])?.first
                    ?: 0.0
                val maxVal = parseFiniteDouble(attributes["max"])
                    ?: parseFiniteDouble(attributes["upperBound"])
                    ?: parseRangeBounds(attributes["valueRange"] ?: attributes["in"])?.second
                    ?: 1.0
                val step = parseFiniteDouble(attributes["step"])
                val value = parseFiniteDouble(attributes["value"]) ?: minVal
                FyreControlState.Numeric(value = value, min = minVal, max = maxVal, step = step)
            }

            "TabRow", "SecondaryTabRow", "NavigationBar", "NavigationRail",
            "SingleChoiceSegmentedButtonRow", "MultiChoiceSegmentedButtonRow",
            "ExposedDropdownMenuBox", "DropdownMenu",
            -> {
                val isMultiple = tagName == "MultiChoiceSegmentedButtonRow" ||
                    (attributes.containsKey("multiple") && boolAttributeValue(attributes["multiple"]))
                val rawValues = attributes["values"]
                val single = attributes["selection"] ?: attributes["selectedTabIndex"] ?: attributes["value"]
                val values = when {
                    rawValues != null -> parseCommaSeparatedList(rawValues)
                    single != null && single.isNotEmpty() -> if (isMultiple) parseCommaSeparatedList(single) else listOf(single)
                    else -> emptyList()
                }
                FyreControlState.Selection(values)
            }

            "DatePicker" -> {
                FyreControlState.Date(attributes["selection"] ?: attributes["value"] ?: attributes["date"] ?: "")
            }

            else -> FyreControlState.None
        }
    }

    fun parseRangeBounds(raw: String?): Pair<Double, Double>? {
        val trimmed = raw?.trim() ?: return null
        val sep = when {
            trimmed.contains("...") -> "..."
            trimmed.contains("..<") -> "..<"
            trimmed.contains("..") -> ".."
            else -> return null
        }
        val parts = trimmed.split(sep, limit = 2)
        if (parts.size != 2) return null
        val lo = parseFiniteDouble(parts[0]) ?: return null
        val hi = parseFiniteDouble(parts[1]) ?: return null
        return if (lo < hi) lo to hi else null
    }

    private fun inferInteractionStates(
        tagName: String,
        attributes: Map<String, String>,
        controlState: FyreControlState,
    ): FyreInteractionStates {
        var states = FyreInteractionStates.NONE
        val explicitlyDisabled = (attributes.containsKey("disabled") && boolAttributeValue(attributes["disabled"])) ||
            (attributes.containsKey("enabled") && !boolAttributeValue(attributes["enabled"]))
        if (explicitlyDisabled) {
            states += FyreInteractionStates.DISABLED
        }
        if (controlState is FyreControlState.Checked && controlState.isChecked) {
            states += FyreInteractionStates.CHECKED
        } else if (tagName == "Tab" && attributes.containsKey("selected") && boolAttributeValue(attributes["selected"])) {
            states += FyreInteractionStates.CHECKED
        }
        return states
    }
}

/** Iterative deterministic XML serializer for [FyreSubtreeNode] trees (safe on 2,000+ depth). */
object LocalVMLSerializer {
    private sealed class Work {
        data class Open(val node: FyreSubtreeNode) : Work()
        data class Close(val tagName: String) : Work()
    }

    fun serialize(node: FyreSubtreeNode): String {
        val sb = StringBuilder()
        val stack = ArrayDeque<Work>()
        if (node.kind == FyreNodeKind.DOCUMENT || node.kind == FyreNodeKind.DOCUMENT_FRAGMENT) {
            for (i in node.children.lastIndex downTo 0) {
                stack.addLast(Work.Open(node.children[i]))
            }
        } else {
            stack.addLast(Work.Open(node))
        }

        while (stack.isNotEmpty()) {
            when (val work = stack.removeLast()) {
                is Work.Close -> sb.append("</").append(work.tagName).append('>')
                is Work.Open -> {
                    val cur = work.node
                    when (cur.kind) {
                        FyreNodeKind.TEXT -> sb.append(escapeText(cur.textValue))
                        FyreNodeKind.COMMENT, FyreNodeKind.DOCUMENT_TYPE -> Unit
                        FyreNodeKind.DOCUMENT, FyreNodeKind.DOCUMENT_FRAGMENT -> {
                            for (i in cur.children.lastIndex downTo 0) {
                                stack.addLast(Work.Open(cur.children[i]))
                            }
                        }

                        FyreNodeKind.ELEMENT, FyreNodeKind.TEMPLATE -> {
                            val tag = cur.tagName.ifEmpty { "template" }
                            sb.append('<').append(tag)
                            for ((k, v) in cur.attributes.toSortedMap()) {
                                sb.append(' ').append(k).append("=\"").append(escapeAttribute(v)).append('"')
                            }
                            if (cur.children.isEmpty()) {
                                sb.append("/>")
                            } else {
                                sb.append('>')
                                stack.addLast(Work.Close(tag))
                                for (i in cur.children.lastIndex downTo 0) {
                                    stack.addLast(Work.Open(cur.children[i]))
                                }
                            }
                        }
                    }
                }
            }
        }
        return sb.toString()
    }

    private fun escapeText(raw: String): String = buildString(raw.length) {
        for (ch in raw) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                else -> append(ch)
            }
        }
    }

    private fun escapeAttribute(raw: String): String = buildString(raw.length) {
        for (ch in raw) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                else -> append(ch)
            }
        }
    }
}
