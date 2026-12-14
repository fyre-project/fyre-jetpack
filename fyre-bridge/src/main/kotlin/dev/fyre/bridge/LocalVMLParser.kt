package dev.fyre.bridge

/** Error raised by [LocalVMLParser] when a VML document cannot be parsed as valid XML. */
sealed class LocalVMLParseException(message: String) : Exception(message) {
    class EmptyInput : LocalVMLParseException("VML input is empty.")
    class XmlParseError(val detail: String, val line: Int, val column: Int) :
        LocalVMLParseException("VML XML parse error at line $line, column $column: $detail")

    class MissingRootElement : LocalVMLParseException("VML document did not contain a root element.")
}

/**
 * Strict case-sensitive XML parser converting VML 2.0 (`text/jetpack+vml`) markup into a
 * [FyreSubtreeNode] document tree by delegating parsing and DTD/XXE security validation to
 * the shared Zig `crane-mock` engine via JNI.
 */
object LocalVMLParser {
    data class ParseResult(
        val root: FyreSubtreeNode,
        val nextNodeID: FyreNodeID,
        val nodeCount: Long,
    )

    @Throws(LocalVMLParseException::class)
    fun parse(vml: String, startingNodeID: FyreNodeID = 1L): ParseResult {
        if (vml.isBlank()) throw LocalVMLParseException.EmptyInput()

        val effectiveStart = if (startingNodeID == 0L) 1L else startingNodeID
        val envelopeBytes = NativeCraneMock.nativeVmlParseEx(
            vmlBytes = vml.toByteArray(Charsets.UTF_8),
            startNodeId = effectiveStart,
            extractEnvelope = false,
        ) ?: throw LocalVMLParseException.XmlParseError("Native VML parser returned null", 1, 1)

        val envelope = CraneWireCodec.decodeVmlParseExEnvelope(envelopeBytes)
        if (envelope.status != NativeCraneMock.STATUS_OK) {
            val detail = if (envelope.payload.isNotEmpty()) {
                String(envelope.payload, Charsets.UTF_8)
            } else {
                "Malformed XML document"
            }
            if (detail.equals("Empty VML document", ignoreCase = true)) {
                throw LocalVMLParseException.EmptyInput()
            }
            throw LocalVMLParseException.XmlParseError(
                detail = detail,
                line = envelope.errLine,
                column = envelope.errCol,
            )
        }

        val rawRoot = CraneWireCodec.decodeSubtreeNode(envelope.payload)
        val (normalizedRoot, nodeCount) = normalizeComposeTree(rawRoot)
        if (normalizedRoot.children.none { it.kind == FyreNodeKind.ELEMENT || it.kind == FyreNodeKind.TEMPLATE }) {
            throw LocalVMLParseException.MissingRootElement()
        }

        return ParseResult(
            root = normalizedRoot,
            nextNodeID = envelope.nextNodeId,
            nodeCount = nodeCount,
        )
    }

    /**
     * Parses a VML 2.0/2.1 document using `crane-mock`'s full envelope extraction (`extractEnvelope = true`),
     * returning the body tree alongside extracted `<head>` title, `<link rel="stylesheet">`, inline `<style>`,
     * `<FontFace>` payloads, and direct-child `<head>` lifecycle templates.
     */
    @Throws(LocalVMLParseException::class)
    fun parseEnvelope(vml: String, startingNodeID: FyreNodeID = 1L): FyreEnvelopeResult {
        if (vml.isBlank()) throw LocalVMLParseException.EmptyInput()

        val effectiveStart = if (startingNodeID == 0L) 1L else startingNodeID
        val envelopeBytes = NativeCraneMock.nativeVmlParseEx(
            vmlBytes = vml.toByteArray(Charsets.UTF_8),
            startNodeId = effectiveStart,
            extractEnvelope = true,
        ) ?: throw LocalVMLParseException.XmlParseError("Native VML parser returned null", 1, 1)

        val envelope = CraneWireCodec.decodeVmlParseExEnvelope(envelopeBytes)
        if (envelope.status != NativeCraneMock.STATUS_OK) {
            val detail = if (envelope.payload.isNotEmpty()) {
                String(envelope.payload, Charsets.UTF_8)
            } else {
                "Malformed XML document"
            }
            if (detail.equals("Empty VML document", ignoreCase = true)) {
                throw LocalVMLParseException.EmptyInput()
            }
            throw LocalVMLParseException.XmlParseError(
                detail = detail,
                line = envelope.errLine,
                column = envelope.errCol,
            )
        }

        val decoded = CraneWireCodec.decodeVmlEnvelopePayload(envelope.payload, nextNodeID = envelope.nextNodeId)
        val (normalizedRoot, _) = normalizeComposeTree(decoded.root)
        val normalizedTemplates = decoded.lifecycleTemplates.map { tmpl ->
            val (normTmplRoot, _) = normalizeComposeTree(tmpl.root)
            tmpl.copy(root = normTmplRoot)
        }
        return decoded.copy(root = normalizedRoot, lifecycleTemplates = normalizedTemplates)
    }

    /**
     * Iterative post-pass stripping XML comment nodes and applying Jetpack Compose control-state
     * and interaction-state inference (e.g. `valueRange`, `enabled="false"`, Compose form controls).
     */
    internal fun normalizeComposeTree(root: FyreSubtreeNode): Pair<FyreSubtreeNode, Long> {
        val stack = ArrayDeque<Pair<FyreSubtreeNode, Boolean>>()
        val built = ArrayList<FyreSubtreeNode>()
        var count = 0L
        stack.addLast(root to false)

        while (stack.isNotEmpty()) {
            val (node, expanded) = stack.removeLast()
            if (!expanded) {
                val filteredChildren = node.children.filter { it.kind != FyreNodeKind.COMMENT }
                stack.addLast(node.copy(children = filteredChildren) to true)
                for (i in filteredChildren.lastIndex downTo 0) {
                    stack.addLast(filteredChildren[i] to false)
                }
            } else {
                val childCount = node.children.size
                val rebuiltChildren = if (childCount == 0) {
                    emptyList()
                } else {
                    val start = built.size - childCount
                    val list = ArrayList<FyreSubtreeNode>(childCount)
                    for (i in start until built.size) list.add(built[i])
                    repeat(childCount) { built.removeAt(built.lastIndex) }
                    list
                }

                val finalNode = if (node.kind == FyreNodeKind.ELEMENT || node.kind == FyreNodeKind.TEMPLATE) {
                    val inferredControl = inferControlState(node.tagName, node.attributes)
                    val controlState = if (inferredControl != FyreControlState.None) {
                        inferredControl
                    } else {
                        node.controlState
                    }
                    val interaction = node.interactionStates +
                        inferInteractionStates(node.tagName, node.attributes, controlState)
                    FyreSubtreeNode(
                        id = node.id,
                        kind = node.kind,
                        tagName = node.tagName,
                        textValue = node.textValue,
                        attributes = node.attributes,
                        controlState = controlState,
                        interactionStates = interaction,
                        resolvedStyleStatements = node.resolvedStyleStatements,
                        children = rebuiltChildren,
                    )
                } else {
                    FyreSubtreeNode(
                        id = node.id,
                        kind = node.kind,
                        tagName = node.tagName,
                        textValue = node.textValue,
                        attributes = node.attributes,
                        controlState = node.controlState,
                        interactionStates = node.interactionStates,
                        resolvedStyleStatements = node.resolvedStyleStatements,
                        children = rebuiltChildren,
                    )
                }
                count += 1L
                built.add(finalNode)
            }
        }
        return (built.lastOrNull() ?: root) to count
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

/** Iterative deterministic XML serializer delegating to Zig `crane-mock` (`nativeVmlSerialize`). */
object LocalVMLSerializer {
    fun serialize(node: FyreSubtreeNode): String {
        val wireBytes = CraneWireCodec.encodeSubtreeNode(node)
        val outBytes = NativeCraneMock.nativeVmlSerialize(wireBytes)
            ?: error("NativeCraneMock.nativeVmlSerialize failed")
        return String(outBytes, Charsets.UTF_8)
    }
}
