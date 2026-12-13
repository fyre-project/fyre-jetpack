package dev.fyre.jetpack.views

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SecureTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldLabelScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.fyre.bridge.FyreControlState
import dev.fyre.bridge.LocalVMLParser
import dev.fyre.jetpack.core.FyreDiagnostics
import dev.fyre.jetpack.core.FyreNode
import dev.fyre.jetpack.core.LocalFyreLifecycleContext
import dev.fyre.jetpack.core.LocalFyreSession
import dev.fyre.jetpack.core.NodeView
import dev.fyre.jetpack.modifiers.FyreResolvedStyle
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseColorString
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseDpString
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseShapeString
import dev.fyre.jetpack.registry.FyreElementRegistry
import kotlin.math.roundToInt

/** Interactive Material 3 buttons, form controls, chips, indicators, badges, and menus. */
object ControlViews {

    @OptIn(ExperimentalMaterial3Api::class)
    fun register(registry: FyreElementRegistry) {
        // ============================================================
        // BUTTONS (6)
        // ============================================================
        registry.registerElement("Button") { node, modifier, resolvedStyle ->
            RenderMaterialButton(node, modifier, resolvedStyle, ButtonKind.FILLED)
        }
        registry.registerElement("FilledTonalButton") { node, modifier, resolvedStyle ->
            RenderMaterialButton(node, modifier, resolvedStyle, ButtonKind.TONAL)
        }
        registry.registerElement("OutlinedButton") { node, modifier, resolvedStyle ->
            RenderMaterialButton(node, modifier, resolvedStyle, ButtonKind.OUTLINED)
        }
        registry.registerElement("TextButton") { node, modifier, resolvedStyle ->
            RenderMaterialButton(node, modifier, resolvedStyle, ButtonKind.TEXT)
        }
        registry.registerElement("ElevatedButton") { node, modifier, resolvedStyle ->
            RenderMaterialButton(node, modifier, resolvedStyle, ButtonKind.ELEVATED)
        }
        registry.registerElement("IconButton") { node, modifier, _ ->
            val session = LocalFyreSession.current
            val lifecycle = LocalFyreLifecycleContext.current
            val enabled = !node.isDisabled
            val iconName = node.attributeValue("icon")
            IconButton(
                onClick = {
                    val handled = lifecycle.handleButtonAction(node.attributeValue("action"))
                    if (!handled) session?.activate(node)
                },
                modifier = modifier,
                enabled = enabled,
            ) {
                val kids = node.renderableNonTemplateChildren()
                if (kids.isNotEmpty()) {
                    for (child in kids) {
                        key(child.id) { NodeView(child) }
                    }
                } else if (!iconName.isNullOrBlank()) {
                    RenderMaterialIconByName(
                        name = iconName,
                        contentDescription = node.attributeValue("contentDescription"),
                    )
                }
            }
        }

        // ============================================================
        // TEXT INPUTS (2)
        // ============================================================
        registry.registerElement("TextField") { node, modifier, _ ->
            RenderTextFieldControl(node = node, modifier = modifier, outlined = false)
        }
        registry.registerElement("OutlinedTextField") { node, modifier, _ ->
            RenderTextFieldControl(node = node, modifier = modifier, outlined = true)
        }

        // ============================================================
        // TOGGLES & SELECTION (3)
        // ============================================================
        registry.registerElement("Switch") { node, modifier, _ ->
            val session = LocalFyreSession.current
            val checked = resolveCheckedState(node)
            val enabled = !node.isDisabled
            Switch(
                checked = checked,
                onCheckedChange = { newValue ->
                    session?.editControl(node, FyreControlState.Checked(newValue))
                },
                modifier = modifier,
                enabled = enabled,
            )
        }

        registry.registerElement("Checkbox") { node, modifier, _ ->
            val session = LocalFyreSession.current
            val checked = resolveCheckedState(node)
            val enabled = !node.isDisabled
            val kids = node.renderableNonTemplateChildren()
            if (kids.isEmpty()) {
                Checkbox(
                    checked = checked,
                    onCheckedChange = { newValue ->
                        session?.editControl(node, FyreControlState.Checked(newValue))
                    },
                    modifier = modifier,
                    enabled = enabled,
                )
            } else {
                Row(
                    modifier = modifier,
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Checkbox(
                        checked = checked,
                        onCheckedChange = { newValue ->
                            session?.editControl(node, FyreControlState.Checked(newValue))
                        },
                        enabled = enabled,
                    )
                    for (child in kids) {
                        key(child.id) { NodeView(child) }
                    }
                }
            }
        }

        registry.registerElement("RadioButton") { node, modifier, _ ->
            val session = LocalFyreSession.current
            val selected = resolveCheckedState(node)
            val enabled = !node.isDisabled
            RadioButton(
                selected = selected,
                onClick = {
                    session?.editControl(node, FyreControlState.Checked(true))
                    session?.activate(node)
                },
                modifier = modifier,
                enabled = enabled,
            )
        }

        // ============================================================
        // SLIDER (1)
        // ============================================================
        registry.registerElement("Slider") { node, modifier, _ ->
            RenderSliderControl(node = node, modifier = modifier)
        }

        // ============================================================
        // CHIPS (4)
        // ============================================================
        registry.registerElement("FilterChip") { node, modifier, _ ->
            val session = LocalFyreSession.current
            val selected = resolveCheckedState(node)
            val enabled = !node.isDisabled
            val labelSlot = node.templateChild("label")
            val leadingSlot = node.templateChild("leadingIcon")
            val trailingSlot = node.templateChild("trailingIcon")
            val labelText = node.attributeValue("label") ?: node.textContent.trim()

            FilterChip(
                selected = selected,
                onClick = {
                    session?.editControl(node, FyreControlState.Checked(!selected))
                    session?.activate(node)
                },
                label = { if (labelSlot != null) NodeView(labelSlot) else Text(labelText) },
                modifier = modifier,
                enabled = enabled,
                leadingIcon = leadingSlot?.let { slot -> { NodeView(slot) } },
                trailingIcon = trailingSlot?.let { slot -> { NodeView(slot) } },
            )
        }

        registry.registerElement("AssistChip") { node, modifier, _ ->
            val session = LocalFyreSession.current
            val enabled = !node.isDisabled
            val labelSlot = node.templateChild("label")
            val leadingSlot = node.templateChild("leadingIcon")
            val trailingSlot = node.templateChild("trailingIcon")
            val labelText = node.attributeValue("label") ?: node.textContent.trim()

            AssistChip(
                onClick = { session?.activate(node) },
                label = { if (labelSlot != null) NodeView(labelSlot) else Text(labelText) },
                modifier = modifier,
                enabled = enabled,
                leadingIcon = leadingSlot?.let { slot -> { NodeView(slot) } },
                trailingIcon = trailingSlot?.let { slot -> { NodeView(slot) } },
            )
        }

        registry.registerElement("InputChip") { node, modifier, _ ->
            val session = LocalFyreSession.current
            val selected = resolveCheckedState(node)
            val enabled = !node.isDisabled
            val labelSlot = node.templateChild("label")
            val avatarSlot = node.templateChild("avatar")
            val trailingSlot = node.templateChild("trailingIcon")
            val labelText = node.attributeValue("label") ?: node.textContent.trim()

            InputChip(
                selected = selected,
                onClick = {
                    session?.editControl(node, FyreControlState.Checked(!selected))
                    session?.activate(node)
                },
                label = { if (labelSlot != null) NodeView(labelSlot) else Text(labelText) },
                modifier = modifier,
                enabled = enabled,
                avatar = avatarSlot?.let { slot -> { NodeView(slot) } },
                trailingIcon = trailingSlot?.let { slot -> { NodeView(slot) } },
            )
        }

        registry.registerElement("SuggestionChip") { node, modifier, _ ->
            val session = LocalFyreSession.current
            val enabled = !node.isDisabled
            val labelSlot = node.templateChild("label")
            val iconSlot = node.templateChild("icon")
            val labelText = node.attributeValue("label") ?: node.textContent.trim()

            SuggestionChip(
                onClick = { session?.activate(node) },
                label = { if (labelSlot != null) NodeView(labelSlot) else Text(labelText) },
                modifier = modifier,
                enabled = enabled,
                icon = iconSlot?.let { slot -> { NodeView(slot) } },
            )
        }

        // ============================================================
        // PROGRESS INDICATORS (2)
        // ============================================================
        registry.registerElement("LinearProgressIndicator") { node, modifier, resolvedStyle ->
            val rawProgressAttr = node.attributeValue("progress") ?: node.attributeValue("value")
            val color = resolvedStyle.containerColor
                ?: resolvedStyle.textStyle.color
                ?: parseColorString(node.attributeValue("color"))
                ?: ProgressIndicatorDefaults.linearColor
            val trackColor = parseColorString(node.attributeValue("trackColor"))
                ?: ProgressIndicatorDefaults.linearTrackColor

            if (rawProgressAttr != null) {
                val clamped = parseClampedProgress(rawProgressAttr, node)
                LinearProgressIndicator(
                    progress = { clamped },
                    modifier = modifier,
                    color = color,
                    trackColor = trackColor,
                )
            } else {
                LinearProgressIndicator(
                    modifier = modifier,
                    color = color,
                    trackColor = trackColor,
                )
            }
        }

        registry.registerElement("CircularProgressIndicator") { node, modifier, resolvedStyle ->
            val rawProgressAttr = node.attributeValue("progress") ?: node.attributeValue("value")
            val color = resolvedStyle.containerColor
                ?: resolvedStyle.textStyle.color
                ?: parseColorString(node.attributeValue("color"))
                ?: ProgressIndicatorDefaults.circularColor
            val trackColor = parseColorString(node.attributeValue("trackColor"))
                ?: ProgressIndicatorDefaults.circularIndeterminateTrackColor
            val strokeWidth = parseDpString(node.attributeValue("strokeWidth"))
                ?: ProgressIndicatorDefaults.CircularStrokeWidth

            if (rawProgressAttr != null) {
                val clamped = parseClampedProgress(rawProgressAttr, node)
                CircularProgressIndicator(
                    progress = { clamped },
                    modifier = modifier,
                    color = color,
                    strokeWidth = strokeWidth,
                    trackColor = trackColor,
                )
            } else {
                CircularProgressIndicator(
                    modifier = modifier,
                    color = color,
                    strokeWidth = strokeWidth,
                    trackColor = trackColor,
                )
            }
        }

        // ============================================================
        // BADGES & MENUS (4)
        // ============================================================
        registry.registerElement("Badge") { node, modifier, resolvedStyle ->
            val containerColor = resolvedStyle.containerColor
                ?: parseColorString(node.attributeValue("containerColor"))
                ?: MaterialTheme.colorScheme.error
            val contentColor = resolvedStyle.contentColor
                ?: parseColorString(node.attributeValue("contentColor"))
                ?: MaterialTheme.colorScheme.onError
            val kids = node.renderableNonTemplateChildren()
            val text = node.attributeValue("text") ?: node.textContent.trim()
            if (kids.isNotEmpty() || text.isNotEmpty()) {
                Badge(
                    modifier = modifier,
                    containerColor = containerColor,
                    contentColor = contentColor,
                ) {
                    if (kids.isNotEmpty()) {
                        for (child in kids) {
                            key(child.id) { NodeView(child) }
                        }
                    } else {
                        Text(text)
                    }
                }
            } else {
                Badge(
                    modifier = modifier,
                    containerColor = containerColor,
                    contentColor = contentColor,
                )
            }
        }

        registry.registerElement("BadgedBox") { node, modifier, _ ->
            val badgeSlot = node.templateChild("badge")
            val badgeText = node.attributeValue("badge")
            BadgedBox(
                modifier = modifier,
                badge = {
                    when {
                        badgeSlot != null -> NodeView(badgeSlot)
                        !badgeText.isNullOrBlank() -> Badge { Text(badgeText) }
                        else -> Badge()
                    }
                },
            ) {
                for (child in node.renderableNonTemplateChildren()) {
                    key(child.id) { NodeView(child) }
                }
            }
        }

        registry.registerElement("DropdownMenu") { node, modifier, _ ->
            val session = LocalFyreSession.current
            val attrName = if (node.attributes.containsKey("open")) "open" else "expanded"
            val expanded = node.boolAttribute(attrName, default = false)
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = {
                    session?.dispatchAttributeMutation(
                        node = node,
                        name = attrName,
                        value = "false",
                        eventName = "dismiss",
                    )
                },
                modifier = modifier,
            ) {
                for (child in node.renderableNonTemplateChildren()) {
                    key(child.id) { NodeView(child) }
                }
            }
        }

        registry.registerElement("DropdownMenuItem") { node, modifier, _ ->
            val session = LocalFyreSession.current
            val enabled = !node.isDisabled
            val textSlot = node.templateChild("text")
            val leadingSlot = node.templateChild("leadingIcon")
            val trailingSlot = node.templateChild("trailingIcon")
            val labelText = node.attributeValue("text") ?: node.textContent.trim()

            DropdownMenuItem(
                text = { if (textSlot != null) NodeView(textSlot) else Text(labelText) },
                onClick = { session?.activate(node) },
                modifier = modifier,
                leadingIcon = leadingSlot?.let { slot -> { NodeView(slot) } },
                trailingIcon = trailingSlot?.let { slot -> { NodeView(slot) } },
                enabled = enabled,
            )
        }
    }

    private enum class ButtonKind { FILLED, TONAL, OUTLINED, TEXT, ELEVATED }

    @Composable
    private fun RenderMaterialButton(
        node: FyreNode,
        modifier: Modifier,
        resolvedStyle: FyreResolvedStyle,
        kind: ButtonKind,
    ) {
        val session = LocalFyreSession.current
        val lifecycle = LocalFyreLifecycleContext.current
        val enabled = !node.isDisabled
        val containerColor = resolvedStyle.containerColor
            ?: parseColorString(node.attributeValue("containerColor"))
            ?: Color.Unspecified
        val contentColor = resolvedStyle.contentColor
            ?: parseColorString(node.attributeValue("contentColor"))
            ?: Color.Unspecified
        val shape = resolvedStyle.shape
            ?: parseShapeString(node.attributeValue("shape"))
            ?: ButtonDefaults.shape

        val onClick: () -> Unit = {
            val handled = lifecycle.handleButtonAction(node.attributeValue("action"))
            if (!handled) {
                session?.activate(node)
            }
        }

        val content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
            val kids = node.renderableNonTemplateChildren()
            val hasElementKids = kids.any { it.kind == dev.fyre.bridge.FyreNodeKind.ELEMENT }
            if (hasElementKids) {
                for (child in kids) {
                    key(child.id) { NodeView(child) }
                }
            } else {
                val label = node.attributeValue("text")
                    ?: node.attributeValue("title")
                    ?: node.textContent.trim()
                Text(label)
            }
        }

        when (kind) {
            ButtonKind.FILLED -> Button(
                onClick = onClick,
                modifier = modifier,
                enabled = enabled,
                shape = shape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = containerColor,
                    contentColor = contentColor,
                ),
                content = content,
            )

            ButtonKind.TONAL -> FilledTonalButton(
                onClick = onClick,
                modifier = modifier,
                enabled = enabled,
                shape = shape,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = containerColor,
                    contentColor = contentColor,
                ),
                content = content,
            )

            ButtonKind.OUTLINED -> OutlinedButton(
                onClick = onClick,
                modifier = modifier,
                enabled = enabled,
                shape = shape,
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = containerColor,
                    contentColor = contentColor,
                ),
                content = content,
            )

            ButtonKind.TEXT -> TextButton(
                onClick = onClick,
                modifier = modifier,
                enabled = enabled,
                shape = shape,
                colors = ButtonDefaults.textButtonColors(
                    containerColor = containerColor,
                    contentColor = contentColor,
                ),
                content = content,
            )

            ButtonKind.ELEVATED -> ElevatedButton(
                onClick = onClick,
                modifier = modifier,
                enabled = enabled,
                shape = shape,
                colors = ButtonDefaults.elevatedButtonColors(
                    containerColor = containerColor,
                    contentColor = contentColor,
                ),
                content = content,
            )
        }
    }

    @Composable
    private fun RenderTextFieldControl(
        node: FyreNode,
        modifier: Modifier,
        outlined: Boolean,
    ) {
        val session = LocalFyreSession.current
        val serverText = when (val cs = node.controlState) {
            is FyreControlState.Text -> cs.value
            else -> node.attributeValue("value") ?: node.attributeValue("text") ?: ""
        }
        val syncRev = node.serverControlSyncRevision

        val textFieldState = remember(node.id) { TextFieldState(initialText = serverText) }
        var lastDispatchedText by remember(node.id) { mutableStateOf(serverText) }

        LaunchedEffect(node.id, syncRev, serverText) {
            if (textFieldState.text.toString() != serverText) {
                lastDispatchedText = serverText
                textFieldState.setTextAndPlaceCursorAtEnd(serverText)
            }
        }

        LaunchedEffect(node.id, textFieldState, session) {
            snapshotFlow { textFieldState.text.toString() }.collect { updated ->
                if (updated != lastDispatchedText) {
                    lastDispatchedText = updated
                    session?.editControl(node, FyreControlState.Text(value = updated))
                }
            }
        }

        val enabled = !node.isDisabled
        val readOnly = node.boolAttribute("readOnly", default = false)
        val singleLine = node.boolAttribute("singleLine", default = true)
        val isError = node.boolAttribute("isError", default = false)

        val labelSlot = node.templateChild("label")
        val labelText = node.attributeValue("label")
        val placeholderSlot = node.templateChild("placeholder")
        val placeholderText = node.attributeValue("placeholder") ?: node.attributeValue("prompt")
        val supportingSlot = node.templateChild("supportingText")
        val supportingText = node.attributeValue("supportingText")
        val leadingSlot = node.templateChild("leadingIcon")
        val trailingSlot = node.templateChild("trailingIcon")

        val isPassword = node.boolAttribute("password", default = false) ||
            node.attributeValue("keyboardType")?.equals("password", ignoreCase = true) == true
        val keyboardOptions = KeyboardOptions(
            keyboardType = when (node.attributeValue("keyboardType")?.trim()?.lowercase()) {
                "email", "emailaddress" -> KeyboardType.Email
                "number", "numeric" -> KeyboardType.Number
                "decimal" -> KeyboardType.Decimal
                "phone" -> KeyboardType.Phone
                "uri", "url" -> KeyboardType.Uri
                "password" -> KeyboardType.Password
                else -> if (isPassword) KeyboardType.Password else KeyboardType.Text
            },
        )
        val lineLimits = if (singleLine) TextFieldLineLimits.SingleLine else TextFieldLineLimits.Default
        val readOnlyInputTransformation = if (readOnly) {
            InputTransformation { revertAllChanges() }
        } else {
            null
        }

        val labelComposable: (@Composable TextFieldLabelScope.() -> Unit)? = when {
            labelSlot != null -> ({ NodeView(labelSlot) })
            !labelText.isNullOrBlank() -> ({ Text(labelText) })
            else -> null
        }
        val placeholderComposable: (@Composable () -> Unit)? = when {
            placeholderSlot != null -> ({ NodeView(placeholderSlot) })
            !placeholderText.isNullOrBlank() -> ({ Text(placeholderText) })
            else -> null
        }
        val supportingComposable: (@Composable () -> Unit)? = when {
            supportingSlot != null -> ({ NodeView(supportingSlot) })
            !supportingText.isNullOrBlank() -> ({ Text(supportingText) })
            else -> null
        }
        val leadingComposable: (@Composable () -> Unit)? = leadingSlot?.let { slot -> { NodeView(slot) } }
        val trailingComposable: (@Composable () -> Unit)? = trailingSlot?.let { slot -> { NodeView(slot) } }

        when {
            isPassword && outlined -> OutlinedSecureTextField(
                state = textFieldState,
                modifier = modifier,
                enabled = enabled,
                label = labelComposable,
                placeholder = placeholderComposable,
                supportingText = supportingComposable,
                leadingIcon = leadingComposable,
                trailingIcon = trailingComposable,
                isError = isError,
                inputTransformation = readOnlyInputTransformation,
                keyboardOptions = keyboardOptions,
            )

            isPassword -> SecureTextField(
                state = textFieldState,
                modifier = modifier,
                enabled = enabled,
                label = labelComposable,
                placeholder = placeholderComposable,
                supportingText = supportingComposable,
                leadingIcon = leadingComposable,
                trailingIcon = trailingComposable,
                isError = isError,
                inputTransformation = readOnlyInputTransformation,
                keyboardOptions = keyboardOptions,
            )

            outlined -> OutlinedTextField(
                state = textFieldState,
                modifier = modifier,
                enabled = enabled,
                readOnly = readOnly,
                label = labelComposable,
                placeholder = placeholderComposable,
                supportingText = supportingComposable,
                leadingIcon = leadingComposable,
                trailingIcon = trailingComposable,
                isError = isError,
                keyboardOptions = keyboardOptions,
                lineLimits = lineLimits,
            )

            else -> TextField(
                state = textFieldState,
                modifier = modifier,
                enabled = enabled,
                readOnly = readOnly,
                label = labelComposable,
                placeholder = placeholderComposable,
                supportingText = supportingComposable,
                leadingIcon = leadingComposable,
                trailingIcon = trailingComposable,
                isError = isError,
                keyboardOptions = keyboardOptions,
                lineLimits = lineLimits,
            )
        }
    }

    @Composable
    private fun RenderSliderControl(node: FyreNode, modifier: Modifier) {
        val session = LocalFyreSession.current
        val enabled = !node.isDisabled

        val numeric = node.controlState as? FyreControlState.Numeric
        val rawRangeBounds = LocalVMLParser.parseRangeBounds(
            node.attributeValue("valueRange") ?: node.attributeValue("in"),
        )
        val rawMin = numeric?.min
            ?: node.doubleAttribute("min")
            ?: node.doubleAttribute("lowerBound")
            ?: rawRangeBounds?.first
            ?: 0.0
        val rawMax = numeric?.max
            ?: node.doubleAttribute("max")
            ?: node.doubleAttribute("upperBound")
            ?: rawRangeBounds?.second
            ?: 1.0

        // Guard against NaN / Infinity / inverted ranges so Material 3 Slider never throws.
        val (safeMin, safeMax) = if (!rawMin.isFinite() || !rawMax.isFinite() || rawMin >= rawMax) {
            remember(node.id, rawMin, rawMax) {
                FyreDiagnostics.invalidAttribute(
                    attributeName = "valueRange",
                    rawValue = "$rawMin..$rawMax",
                    detail = "Slider range must be finite with min < max; normalizing to 0..1.",
                    tagName = node.tagName,
                    nodeID = node.id,
                )
            }
            0f to 1f
        } else {
            rawMin.toFloat() to rawMax.toFloat()
        }

        val rawValue = numeric?.value ?: node.doubleAttribute("value") ?: safeMin.toDouble()
        val safeInitial = if (rawValue.isFinite()) {
            rawValue.toFloat().coerceIn(safeMin, safeMax)
        } else {
            safeMin
        }

        val rawStep = numeric?.step ?: node.doubleAttribute("step")
        val steps = if (rawStep != null && rawStep.isFinite() && rawStep > 0.0) {
            val intervals = ((safeMax - safeMin) / rawStep).roundToInt()
            (intervals - 1).coerceIn(0, 1_000)
        } else {
            node.intAttribute("steps")?.coerceIn(0, 1_000) ?: 0
        }

        val syncRev = node.serverControlSyncRevision
        val sliderState = remember(node.id, safeMin, safeMax, steps) {
            SliderState(
                value = safeInitial,
                steps = steps,
                trackRange = safeMin..safeMax,
            )
        }
        LaunchedEffect(sliderState, syncRev, safeInitial) {
            val clamped = safeInitial.coerceIn(safeMin, safeMax)
            if (sliderState.value != clamped) {
                sliderState.value = clamped
            }
        }

        Slider(
            state = sliderState,
            onValueChange = { next ->
                val clamped = if (next.isFinite()) next.coerceIn(safeMin, safeMax) else safeMin
                sliderState.value = clamped
                session?.editControl(
                    node,
                    FyreControlState.Numeric(
                        value = clamped.toDouble(),
                        min = safeMin.toDouble(),
                        max = safeMax.toDouble(),
                        step = rawStep,
                    ),
                )
            },
            modifier = modifier,
            enabled = enabled,
        )
    }

    private fun resolveCheckedState(node: FyreNode): Boolean {
        val cs = node.controlState
        if (cs is FyreControlState.Checked) return cs.isChecked
        return when {
            node.attributes.containsKey("checked") -> node.boolAttribute("checked", default = false)
            node.attributes.containsKey("selected") -> node.boolAttribute("selected", default = false)
            node.attributes.containsKey("isOn") -> node.boolAttribute("isOn", default = false)
            else -> false
        }
    }

    private fun parseClampedProgress(raw: String, node: FyreNode): Float {
        val parsed = LocalVMLParser.parseFiniteDouble(raw)
        if (parsed == null) {
            FyreDiagnostics.invalidAttribute(
                attributeName = "progress",
                rawValue = raw,
                detail = "Progress must be a finite number in 0..1; clamping to 0.",
                tagName = node.tagName,
                nodeID = node.id,
            )
            return 0f
        }
        return parsed.toFloat().coerceIn(0f, 1f)
    }
}
