package dev.fyre.jetpack.views

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MultiChoiceSegmentedButtonRow
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.RangeSliderState
import androidx.compose.material3.SecureTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldLabelScope
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.fyre.bridge.FyreControlState
import dev.fyre.bridge.FyreIMEPhase
import dev.fyre.bridge.LocalVMLParser
import dev.fyre.jetpack.core.ApplyResolvedTextStyle
import dev.fyre.jetpack.core.FyreDiagnostics
import dev.fyre.jetpack.core.FyreNode
import dev.fyre.jetpack.core.LocalFyreBoxScope
import dev.fyre.jetpack.core.LocalFyreColumnScope
import dev.fyre.jetpack.core.LocalFyreIsFrozenSnapshot
import dev.fyre.jetpack.core.LocalFyreLifecycleContext
import dev.fyre.jetpack.core.LocalFyreModifierParser
import dev.fyre.jetpack.core.LocalFyreOnSubmit
import dev.fyre.jetpack.core.LocalFyreRowScope
import dev.fyre.jetpack.core.LocalFyreSession
import dev.fyre.jetpack.core.NodeView
import dev.fyre.jetpack.core.resolveMergedTextStyle
import dev.fyre.jetpack.modifiers.FyreResolvedStyle
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseColorString
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseDpString
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseShapeString
import dev.fyre.jetpack.registry.FyreElementRegistry
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Interactive Material 3 buttons, form controls, pickers, chips, indicators, badges, and menus. */
object ControlViews {

    @OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
    fun register(registry: FyreElementRegistry) {
        // ============================================================
        // BUTTONS (8)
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
            RenderIconButton(node, modifier, IconButtonKind.STANDARD)
        }
        registry.registerElement("FilledIconButton") { node, modifier, _ ->
            RenderIconButton(node, modifier, IconButtonKind.FILLED)
        }
        registry.registerElement("OutlinedIconButton") { node, modifier, _ ->
            RenderIconButton(node, modifier, IconButtonKind.OUTLINED)
        }

        // ============================================================
        // TEXT INPUTS (2)
        // ============================================================
        registry.registerElement("TextField") { node, modifier, resolvedStyle ->
            RenderTextFieldControl(node = node, modifier = modifier, resolvedStyle = resolvedStyle, outlined = false)
        }
        registry.registerElement("OutlinedTextField") { node, modifier, resolvedStyle ->
            RenderTextFieldControl(node = node, modifier = modifier, resolvedStyle = resolvedStyle, outlined = true)
        }

        // ============================================================
        // TOGGLES, PICKERS & SELECTION (10)
        // ============================================================
        registry.registerElement("Switch") { node, modifier, _ ->
            val session = LocalFyreSession.current
            val isFrozen = LocalFyreIsFrozenSnapshot.current
            val bindingName = LayoutViews.extractBindingAttr(node, "checked", "isOn", "selected")
            val checked = resolveCheckedState(node)
            val enabled = !node.isDisabled
            Switch(
                checked = checked,
                onCheckedChange = { newValue ->
                    if (!isFrozen) {
                        session?.editControl(node, FyreControlState.Checked(newValue))
                        if (bindingName != null) {
                            session?.applyLocalBindingMutation(node, bindingName, newValue.toString())
                        }
                    }
                },
                modifier = modifier,
                enabled = enabled,
            )
        }

        registry.registerElement("Checkbox") { node, modifier, _ ->
            val session = LocalFyreSession.current
            val isFrozen = LocalFyreIsFrozenSnapshot.current
            val bindingName = LayoutViews.extractBindingAttr(node, "checked", "selected", "isOn")
            val checked = resolveCheckedState(node)
            val enabled = !node.isDisabled
            val onChange: (Boolean) -> Unit = { newValue ->
                if (!isFrozen) {
                    session?.editControl(node, FyreControlState.Checked(newValue))
                    if (bindingName != null) {
                        session?.applyLocalBindingMutation(node, bindingName, newValue.toString())
                    }
                }
            }
            val kids = node.renderableNonTemplateChildren()
            if (kids.isEmpty()) {
                Checkbox(
                    checked = checked,
                    onCheckedChange = onChange,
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
                        onCheckedChange = onChange,
                        enabled = enabled,
                    )
                    CompositionLocalProvider(
                        LocalFyreRowScope provides this,
                        LocalFyreColumnScope provides null,
                        LocalFyreBoxScope provides null,
                    ) {
                        for (child in kids) {
                            key(child.id) { NodeView(child) }
                        }
                    }
                }
            }
        }

        registry.registerElement("TriStateCheckbox") { node, modifier, _ ->
            val session = LocalFyreSession.current
            val isFrozen = LocalFyreIsFrozenSnapshot.current
            val enabled = !node.isDisabled
            val rawState = node.attributeValue("state")?.trim()?.lowercase()
            val toggleState = when (rawState) {
                "on", "true" -> ToggleableState.On
                "indeterminate", "mixed" -> ToggleableState.Indeterminate
                "off", "false" -> ToggleableState.Off
                else -> if (resolveCheckedState(node)) ToggleableState.On else ToggleableState.Off
            }
            TriStateCheckbox(
                state = toggleState,
                onClick = {
                    if (!isFrozen) {
                        val nextChecked = toggleState != ToggleableState.On
                        val nextName = if (nextChecked) "on" else "off"
                        session?.editControl(node, FyreControlState.Checked(nextChecked))
                        session?.dispatchAttributeMutation(node, "state", nextName)
                    }
                },
                modifier = modifier,
                enabled = enabled,
            )
        }

        registry.registerElement("RadioButton") { node, modifier, _ ->
            val session = LocalFyreSession.current
            val isFrozen = LocalFyreIsFrozenSnapshot.current
            val bindingName = LayoutViews.extractBindingAttr(node, "selected", "checked")
            val selected = resolveCheckedState(node)
            val enabled = !node.isDisabled
            RadioButton(
                selected = selected,
                onClick = {
                    if (!isFrozen) {
                        session?.editControl(node, FyreControlState.Checked(true))
                        if (bindingName != null) {
                            session?.applyLocalBindingMutation(node, bindingName, "true")
                        }
                        session?.activate(node)
                    }
                },
                modifier = modifier,
                enabled = enabled,
            )
        }

        registry.registerElement("Slider") { node, modifier, _ ->
            RenderSliderControl(node = node, modifier = modifier)
        }

        registry.registerElement("RangeSlider") { node, modifier, _ ->
            RenderRangeSliderControl(node = node, modifier = modifier)
        }

        registry.registerElement("Stepper") { node, modifier, resolvedStyle ->
            RenderStepperControl(node = node, modifier = modifier, resolvedStyle = resolvedStyle)
        }

        registry.registerElement("DatePicker") { node, modifier, _ ->
            RenderDatePickerControl(node = node, modifier = modifier)
        }

        registry.registerElement("ColorPicker") { node, modifier, _ ->
            RenderColorPickerControl(node = node, modifier = modifier)
        }

        registry.registerElement("SingleChoiceSegmentedButtonRow") { node, modifier, _ ->
            RenderSegmentedButtonRow(node = node, modifier = modifier, multiChoice = false)
        }

        registry.registerElement("MultiChoiceSegmentedButtonRow") { node, modifier, _ ->
            RenderSegmentedButtonRow(node = node, modifier = modifier, multiChoice = true)
        }

        registry.registerElement("SegmentedButton") { node, modifier, resolvedStyle ->
            // Fallback rendering if used outside a SegmentedButtonRow container.
            val session = LocalFyreSession.current
            val isFrozen = LocalFyreIsFrozenSnapshot.current
            val selected = resolveCheckedState(node)
            val labelText = node.attributeValue("label") ?: node.attributeValue("text") ?: node.textContent.trim()
            FilterChip(
                selected = selected,
                onClick = {
                    if (!isFrozen) {
                        session?.editControl(node, FyreControlState.Checked(!selected))
                        session?.activate(node)
                    }
                },
                label = {
                    LayoutViews.ClearLayoutScopes {
                        ApplyResolvedTextStyle(resolvedStyle) {
                            Text(labelText)
                        }
                    }
                },
                modifier = modifier,
                enabled = !node.isDisabled,
            )
        }

        // ============================================================
        // CHIPS (4)
        // ============================================================
        registry.registerElement("FilterChip") { node, modifier, resolvedStyle ->
            val session = LocalFyreSession.current
            val isFrozen = LocalFyreIsFrozenSnapshot.current
            val bindingName = LayoutViews.extractBindingAttr(node, "selected", "checked")
            val selected = resolveCheckedState(node)
            val enabled = !node.isDisabled
            val labelSlot = node.templateChild("label")
            val leadingSlot = node.templateChild("leadingIcon")
            val trailingSlot = node.templateChild("trailingIcon")
            val labelText = node.attributeValue("label") ?: node.textContent.trim()

            FilterChip(
                selected = selected,
                onClick = {
                    if (!isFrozen) {
                        val next = !selected
                        session?.editControl(node, FyreControlState.Checked(next))
                        if (bindingName != null) {
                            session?.applyLocalBindingMutation(node, bindingName, next.toString())
                        }
                        session?.activate(node)
                    }
                },
                label = {
                    LayoutViews.ClearLayoutScopes {
                        ApplyResolvedTextStyle(resolvedStyle) {
                            if (labelSlot != null) NodeView(labelSlot) else Text(labelText)
                        }
                    }
                },
                modifier = modifier,
                enabled = enabled,
                leadingIcon = leadingSlot?.let { slot -> { LayoutViews.ClearLayoutScopes { NodeView(slot) } } },
                trailingIcon = trailingSlot?.let { slot -> { LayoutViews.ClearLayoutScopes { NodeView(slot) } } },
            )
        }

        registry.registerElement("AssistChip") { node, modifier, resolvedStyle ->
            val session = LocalFyreSession.current
            val isFrozen = LocalFyreIsFrozenSnapshot.current
            val enabled = !node.isDisabled
            val labelSlot = node.templateChild("label")
            val leadingSlot = node.templateChild("leadingIcon")
            val trailingSlot = node.templateChild("trailingIcon")
            val labelText = node.attributeValue("label") ?: node.textContent.trim()

            AssistChip(
                onClick = { if (!isFrozen) session?.activate(node) },
                label = {
                    LayoutViews.ClearLayoutScopes {
                        ApplyResolvedTextStyle(resolvedStyle) {
                            if (labelSlot != null) NodeView(labelSlot) else Text(labelText)
                        }
                    }
                },
                modifier = modifier,
                enabled = enabled,
                leadingIcon = leadingSlot?.let { slot -> { LayoutViews.ClearLayoutScopes { NodeView(slot) } } },
                trailingIcon = trailingSlot?.let { slot -> { LayoutViews.ClearLayoutScopes { NodeView(slot) } } },
            )
        }

        registry.registerElement("InputChip") { node, modifier, resolvedStyle ->
            val session = LocalFyreSession.current
            val isFrozen = LocalFyreIsFrozenSnapshot.current
            val bindingName = LayoutViews.extractBindingAttr(node, "selected", "checked")
            val selected = resolveCheckedState(node)
            val enabled = !node.isDisabled
            val labelSlot = node.templateChild("label")
            val avatarSlot = node.templateChild("avatar")
            val trailingSlot = node.templateChild("trailingIcon")
            val labelText = node.attributeValue("label") ?: node.textContent.trim()

            InputChip(
                selected = selected,
                onClick = {
                    if (!isFrozen) {
                        val next = !selected
                        session?.editControl(node, FyreControlState.Checked(next))
                        if (bindingName != null) {
                            session?.applyLocalBindingMutation(node, bindingName, next.toString())
                        }
                        session?.activate(node)
                    }
                },
                label = {
                    LayoutViews.ClearLayoutScopes {
                        ApplyResolvedTextStyle(resolvedStyle) {
                            if (labelSlot != null) NodeView(labelSlot) else Text(labelText)
                        }
                    }
                },
                modifier = modifier,
                enabled = enabled,
                avatar = avatarSlot?.let { slot -> { LayoutViews.ClearLayoutScopes { NodeView(slot) } } },
                trailingIcon = trailingSlot?.let { slot -> { LayoutViews.ClearLayoutScopes { NodeView(slot) } } },
            )
        }

        registry.registerElement("SuggestionChip") { node, modifier, resolvedStyle ->
            val session = LocalFyreSession.current
            val isFrozen = LocalFyreIsFrozenSnapshot.current
            val enabled = !node.isDisabled
            val labelSlot = node.templateChild("label")
            val iconSlot = node.templateChild("icon")
            val labelText = node.attributeValue("label") ?: node.textContent.trim()

            SuggestionChip(
                onClick = { if (!isFrozen) session?.activate(node) },
                label = {
                    LayoutViews.ClearLayoutScopes {
                        ApplyResolvedTextStyle(resolvedStyle) {
                            if (labelSlot != null) NodeView(labelSlot) else Text(labelText)
                        }
                    }
                },
                modifier = modifier,
                enabled = enabled,
                icon = iconSlot?.let { slot -> { LayoutViews.ClearLayoutScopes { NodeView(slot) } } },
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
                ?: LayoutViews.resolveContrastContentColor(containerColor)
            val kids = node.renderableNonTemplateChildren()
            val text = node.attributeValue("text") ?: node.textContent.trim()
            if (kids.isNotEmpty() || text.isNotEmpty()) {
                Badge(
                    modifier = modifier,
                    containerColor = containerColor,
                    contentColor = contentColor,
                ) {
                    CompositionLocalProvider(
                        LocalFyreRowScope provides this,
                        LocalFyreColumnScope provides null,
                        LocalFyreBoxScope provides null,
                    ) {
                        ApplyResolvedTextStyle(resolvedStyle) {
                            if (kids.isNotEmpty()) {
                                for (child in kids) {
                                    key(child.id) { NodeView(child) }
                                }
                            } else {
                                Text(text)
                            }
                        }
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
                    CompositionLocalProvider(
                        LocalFyreBoxScope provides this,
                        LocalFyreRowScope provides null,
                        LocalFyreColumnScope provides null,
                    ) {
                        when {
                            badgeSlot != null -> NodeView(badgeSlot)
                            !badgeText.isNullOrBlank() -> Badge { Text(badgeText) }
                            else -> Badge()
                        }
                    }
                },
            ) {
                CompositionLocalProvider(
                    LocalFyreBoxScope provides this,
                    LocalFyreRowScope provides null,
                    LocalFyreColumnScope provides null,
                ) {
                    for (child in node.renderableNonTemplateChildren()) {
                        key(child.id) { NodeView(child) }
                    }
                }
            }
        }

        registry.registerElement("DropdownMenu") { node, modifier, _ ->
            val session = LocalFyreSession.current
            val isFrozen = LocalFyreIsFrozenSnapshot.current
            val bindingName = LayoutViews.extractBindingAttr(node, "open", "expanded")
            val attrName = if (node.attributes.containsKey("open")) "open" else "expanded"
            val expanded = LayoutViews.resolveBoundBoolAttr(
                node = node,
                attrNames = arrayOf("open", "expanded"),
                default = false,
            )
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = {
                    if (!isFrozen) {
                        if (bindingName != null) {
                            session?.applyLocalBindingMutation(node, bindingName, "false", eventName = "dismiss")
                        } else {
                            session?.dispatchAttributeMutation(
                                node = node,
                                name = attrName,
                                value = "false",
                                eventName = "dismiss",
                            )
                        }
                    }
                },
                modifier = modifier,
            ) {
                CompositionLocalProvider(
                    LocalFyreColumnScope provides this,
                    LocalFyreRowScope provides null,
                    LocalFyreBoxScope provides null,
                ) {
                    for (child in node.renderableNonTemplateChildren()) {
                        key(child.id) { NodeView(child) }
                    }
                }
            }
        }

        registry.registerElement("DropdownMenuItem") { node, modifier, _ ->
            val session = LocalFyreSession.current
            val isFrozen = LocalFyreIsFrozenSnapshot.current
            val enabled = !node.isDisabled
            val textSlot = node.templateChild("text")
            val leadingSlot = node.templateChild("leadingIcon")
            val trailingSlot = node.templateChild("trailingIcon")
            val labelText = node.attributeValue("text") ?: node.textContent.trim()

            DropdownMenuItem(
                text = { LayoutViews.ClearLayoutScopes { if (textSlot != null) NodeView(textSlot) else Text(labelText) } },
                onClick = { if (!isFrozen) session?.activate(node) },
                modifier = modifier,
                leadingIcon = leadingSlot?.let { slot -> { LayoutViews.ClearLayoutScopes { NodeView(slot) } } },
                trailingIcon = trailingSlot?.let { slot -> { LayoutViews.ClearLayoutScopes { NodeView(slot) } } },
                enabled = enabled,
            )
        }
    }

    private enum class ButtonKind { FILLED, TONAL, OUTLINED, TEXT, ELEVATED }
    private enum class IconButtonKind { STANDARD, FILLED, OUTLINED }

    @Composable
    private fun RenderIconButton(
        node: FyreNode,
        modifier: Modifier,
        kind: IconButtonKind,
    ) {
        val session = LocalFyreSession.current
        val lifecycle = LocalFyreLifecycleContext.current
        val isFrozen = LocalFyreIsFrozenSnapshot.current
        val enabled = !node.isDisabled
        val iconName = node.attributeValue("icon")

        val onClick: () -> Unit = {
            if (!isFrozen) {
                val handled = lifecycle.handleButtonAction(node.attributeValue("action"))
                if (!handled) session?.activate(node)
            }
        }
        val content: @Composable () -> Unit = {
            LayoutViews.ClearLayoutScopes {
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

        when (kind) {
            IconButtonKind.FILLED -> FilledIconButton(
                onClick = onClick,
                modifier = modifier,
                enabled = enabled,
                content = content,
            )

            IconButtonKind.OUTLINED -> OutlinedIconButton(
                onClick = onClick,
                modifier = modifier,
                enabled = enabled,
                content = content,
            )

            IconButtonKind.STANDARD -> IconButton(
                onClick = onClick,
                modifier = modifier,
                enabled = enabled,
                content = content,
            )
        }
    }

    @Composable
    private fun RenderMaterialButton(
        node: FyreNode,
        modifier: Modifier,
        resolvedStyle: FyreResolvedStyle,
        kind: ButtonKind,
    ) {
        val session = LocalFyreSession.current
        val lifecycle = LocalFyreLifecycleContext.current
        val isFrozen = LocalFyreIsFrozenSnapshot.current
        val enabled = !node.isDisabled
        val containerColor = resolvedStyle.containerColor
            ?: parseColorString(node.attributeValue("containerColor"))
            ?: Color.Unspecified
        val explicitContentColor = resolvedStyle.contentColor
            ?: parseColorString(node.attributeValue("contentColor"))
        val contentColor = explicitContentColor
            ?: if (containerColor != Color.Unspecified) {
                LayoutViews.resolveContrastContentColor(containerColor)
            } else {
                Color.Unspecified
            }
        val shape = resolvedStyle.shape
            ?: parseShapeString(node.attributeValue("shape"))
            ?: ButtonDefaults.shape

        val onClick: () -> Unit = {
            if (!isFrozen) {
                val handled = lifecycle.handleButtonAction(node.attributeValue("action"))
                if (!handled) {
                    session?.activate(node)
                }
            }
        }

        val content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
            CompositionLocalProvider(
                LocalFyreRowScope provides this,
                LocalFyreColumnScope provides null,
                LocalFyreBoxScope provides null,
            ) {
                ApplyResolvedTextStyle(resolvedStyle) {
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
        resolvedStyle: FyreResolvedStyle,
        outlined: Boolean,
    ) {
        val session = LocalFyreSession.current
        val isFrozen = LocalFyreIsFrozenSnapshot.current
        val onSubmit = LocalFyreOnSubmit.current
        val bindingName = LayoutViews.extractBindingAttr(node, "value", "text")
        val serverText = when (val cs = node.controlState) {
            is FyreControlState.Text -> cs.value
            else -> if (bindingName != null) {
                node.attributeValue(bindingName) ?: ""
            } else {
                node.attributeValue("value") ?: node.attributeValue("text") ?: ""
            }
        }
        val syncRev = node.serverControlSyncRevision

        val textFieldState = remember(node.id) { TextFieldState(initialText = serverText) }
        var lastDispatchedText by remember(node.id) { mutableStateOf(serverText) }
        var lastSyncedServerRev by remember(node.id) { mutableLongStateOf(syncRev) }
        var lastObservedOutboundRev by remember(node.id) { mutableLongStateOf(node.outboundEditRevision) }
        var lastAppliedServerText by remember(node.id) { mutableStateOf(serverText) }

        val hasActiveComposition = textFieldState.composition != null
        LaunchedEffect(node.id, syncRev, serverText, hasActiveComposition) {
            // Never interrupt active IME composition or overwrite in-flight local typing with stale echoes.
            if (hasActiveComposition || textFieldState.composition != null) return@LaunchedEffect
            val currentLocal = textFieldState.text.toString()
            if (currentLocal == serverText) {
                lastSyncedServerRev = syncRev
                lastAppliedServerText = serverText
                lastDispatchedText = serverText
                return@LaunchedEffect
            }
            val isAuthoritativeServerSync = syncRev != lastSyncedServerRev
            val isExternalAttributeChange = serverText != lastAppliedServerText &&
                serverText != lastDispatchedText &&
                node.outboundEditRevision == lastObservedOutboundRev
            if (isAuthoritativeServerSync || isExternalAttributeChange) {
                lastSyncedServerRev = syncRev
                lastAppliedServerText = serverText
                lastDispatchedText = serverText
                textFieldState.setTextAndPlaceCursorAtEnd(serverText)
            }
        }

        LaunchedEffect(node.id, textFieldState, session, isFrozen, bindingName) {
            snapshotFlow { textFieldState.text.toString() }.collect { updated ->
                if (!isFrozen && updated != lastDispatchedText) {
                    lastDispatchedText = updated
                    session?.editControl(node, FyreControlState.Text(value = updated))
                    lastObservedOutboundRev = node.outboundEditRevision
                    if (bindingName != null) {
                        session?.applyLocalBindingMutation(node, bindingName, updated)
                    }
                }
            }
        }

        // Wire IME composition phases (START / UPDATE / END) to Crane bridge, emitting only the committed slice on END.
        LaunchedEffect(node.id, textFieldState, session, isFrozen) {
            var previousComposition: TextRange? = null
            var previousCompositionText: String? = null
            var previousTextLength: Int = textFieldState.text.length
            snapshotFlow { textFieldState.composition to textFieldState.text.toString() }.collect { (current, textStr) ->
                if (isFrozen || session == null) {
                    previousComposition = current
                    previousCompositionText = null
                    previousTextLength = textStr.length
                    return@collect
                }
                fun sliceFor(range: TextRange): String {
                    val start = range.min.coerceIn(0, textStr.length)
                    val end = range.max.coerceIn(start, textStr.length)
                    return textStr.substring(start, end)
                }
                when {
                    previousComposition == null && current != null -> {
                        val slice = sliceFor(current)
                        session.dispatchIME(node, FyreIMEPhase.START, slice)
                        previousCompositionText = slice
                    }

                    previousComposition != null && current != null -> {
                        val slice = sliceFor(current)
                        if (previousComposition != current || previousCompositionText != slice) {
                            session.dispatchIME(node, FyreIMEPhase.UPDATE, slice)
                            previousCompositionText = slice
                        }
                    }

                    previousComposition != null && current == null -> {
                        val prevComp = previousComposition!!
                        val start = prevComp.min.coerceIn(0, textStr.length)
                        val delta = textStr.length - previousTextLength
                        val end = (prevComp.max + delta).coerceIn(start, textStr.length)
                        val committedSlice = textStr.substring(start, end)
                        session.dispatchIME(node, FyreIMEPhase.END, committedSlice)
                        previousCompositionText = null
                    }
                }
                previousComposition = current
                previousTextLength = textStr.length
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

        val keyboardActionHandler = androidx.compose.foundation.text.input.KeyboardActionHandler { performDefault ->
            if (!isFrozen) {
                if (onSubmit != null) {
                    onSubmit.invoke()
                } else {
                    session?.dispatchCustomEvent(
                        node = node,
                        name = "submit",
                        detail = mapOf("value" to textFieldState.text.toString()),
                    )
                }
            }
            performDefault()
        }

        val mergedTextStyle = resolveMergedTextStyle(resolvedStyle)

        when {
            isPassword && outlined -> OutlinedSecureTextField(
                state = textFieldState,
                modifier = modifier,
                enabled = enabled,
                textStyle = mergedTextStyle,
                label = labelComposable,
                placeholder = placeholderComposable,
                supportingText = supportingComposable,
                leadingIcon = leadingComposable,
                trailingIcon = trailingComposable,
                isError = isError,
                inputTransformation = readOnlyInputTransformation,
                keyboardOptions = keyboardOptions,
                onKeyboardAction = keyboardActionHandler,
            )

            isPassword -> SecureTextField(
                state = textFieldState,
                modifier = modifier,
                enabled = enabled,
                textStyle = mergedTextStyle,
                label = labelComposable,
                placeholder = placeholderComposable,
                supportingText = supportingComposable,
                leadingIcon = leadingComposable,
                trailingIcon = trailingComposable,
                isError = isError,
                inputTransformation = readOnlyInputTransformation,
                keyboardOptions = keyboardOptions,
                onKeyboardAction = keyboardActionHandler,
            )

            outlined -> OutlinedTextField(
                state = textFieldState,
                modifier = modifier,
                enabled = enabled,
                readOnly = readOnly,
                textStyle = mergedTextStyle,
                label = labelComposable,
                placeholder = placeholderComposable,
                supportingText = supportingComposable,
                leadingIcon = leadingComposable,
                trailingIcon = trailingComposable,
                isError = isError,
                keyboardOptions = keyboardOptions,
                onKeyboardAction = keyboardActionHandler,
                lineLimits = lineLimits,
            )

            else -> TextField(
                state = textFieldState,
                modifier = modifier,
                enabled = enabled,
                readOnly = readOnly,
                textStyle = mergedTextStyle,
                label = labelComposable,
                placeholder = placeholderComposable,
                supportingText = supportingComposable,
                leadingIcon = leadingComposable,
                trailingIcon = trailingComposable,
                isError = isError,
                keyboardOptions = keyboardOptions,
                onKeyboardAction = keyboardActionHandler,
                lineLimits = lineLimits,
            )
        }
    }

    @Composable
    private fun RenderSliderControl(node: FyreNode, modifier: Modifier) {
        val session = LocalFyreSession.current
        val isFrozen = LocalFyreIsFrozenSnapshot.current
        val bindingName = LayoutViews.extractBindingAttr(node, "value")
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

        val rawValue = numeric?.value
            ?: (bindingName?.let { node.doubleAttribute(it) })
            ?: node.doubleAttribute("value")
            ?: safeMin.toDouble()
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
                if (!isFrozen) {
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
                    if (bindingName != null) {
                        session?.applyLocalBindingMutation(node, bindingName, clamped.toDouble().toString())
                    }
                }
            },
            modifier = modifier,
            enabled = enabled,
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun RenderRangeSliderControl(node: FyreNode, modifier: Modifier) {
        val session = LocalFyreSession.current
        val isFrozen = LocalFyreIsFrozenSnapshot.current
        val enabled = !node.isDisabled
        val startBinding = LayoutViews.extractBindingAttr(node, "start")
        val endBinding = LayoutViews.extractBindingAttr(node, "end")
        val numeric = node.controlState as? FyreControlState.Numeric
        val minVal = (numeric?.min ?: node.doubleAttribute("min"))?.takeIf { it.isFinite() }?.toFloat() ?: 0f
        val maxVal = (numeric?.max ?: node.doubleAttribute("max"))?.takeIf { it.isFinite() }?.toFloat() ?: 1f
        val (safeMin, safeMax) = if (minVal < maxVal) minVal to maxVal else 0f to 1f
        val serverStart = (
            numeric?.value?.toFloat()
                ?: startBinding?.let { node.doubleAttribute(it)?.toFloat() }
                ?: node.doubleAttribute("start")?.toFloat()
                ?: safeMin
            ).coerceIn(safeMin, safeMax)
        val serverEnd = (
            endBinding?.let { node.doubleAttribute(it)?.toFloat() }
                ?: node.doubleAttribute("end")?.toFloat()
                ?: safeMax
            ).coerceIn(serverStart, safeMax)
        val steps = node.intAttribute("steps")?.coerceIn(0, 1_000) ?: 0

        val syncRev = node.serverControlSyncRevision
        val rangeState = remember(node.id, safeMin, safeMax, steps) {
            RangeSliderState(
                startValue = serverStart,
                endValue = serverEnd,
                steps = steps,
                trackRange = safeMin..safeMax,
            )
        }
        var lastSyncedRev by remember(node.id) { mutableLongStateOf(syncRev) }
        var lastAppliedStart by remember(node.id) { mutableStateOf(serverStart) }
        var lastAppliedEnd by remember(node.id) { mutableStateOf(serverEnd) }
        LaunchedEffect(rangeState, serverStart, serverEnd, syncRev) {
            val isServerSync = syncRev != lastSyncedRev
            val isExternalAttrChange = serverStart != lastAppliedStart || serverEnd != lastAppliedEnd
            if (isServerSync || isExternalAttrChange) {
                lastSyncedRev = syncRev
                lastAppliedStart = serverStart
                lastAppliedEnd = serverEnd
                if (rangeState.startValue != serverStart) rangeState.startValue = serverStart
                if (rangeState.endValue != serverEnd) rangeState.endValue = serverEnd
            }
        }

        RangeSlider(
            state = rangeState,
            onValueChange = { updated ->
                if (!isFrozen) {
                    val clampedStart = updated.start.coerceIn(safeMin, safeMax)
                    val clampedEnd = updated.endInclusive.coerceIn(clampedStart, safeMax)
                    rangeState.startValue = clampedStart
                    rangeState.endValue = clampedEnd
                    lastAppliedStart = clampedStart
                    lastAppliedEnd = clampedEnd
                    session?.editControl(
                        node,
                        FyreControlState.Numeric(
                            value = clampedStart.toDouble(),
                            min = safeMin.toDouble(),
                            max = safeMax.toDouble(),
                        ),
                    )
                    if (startBinding != null) {
                        session?.applyLocalBindingMutation(node, startBinding, clampedStart.toDouble().toString())
                    }
                    if (endBinding != null) {
                        session?.applyLocalBindingMutation(node, endBinding, clampedEnd.toDouble().toString())
                    }
                    session?.dispatchCustomEvent(
                        node = node,
                        name = "rangeChange",
                        detail = mapOf("start" to clampedStart.toDouble(), "end" to clampedEnd.toDouble()),
                    )
                }
            },
            modifier = modifier,
            enabled = enabled,
        )
    }

    @Composable
    private fun RenderStepperControl(
        node: FyreNode,
        modifier: Modifier,
        resolvedStyle: FyreResolvedStyle,
    ) {
        val session = LocalFyreSession.current
        val isFrozen = LocalFyreIsFrozenSnapshot.current
        val bindingName = LayoutViews.extractBindingAttr(node, "value")
        val enabled = !node.isDisabled
        val numeric = node.controlState as? FyreControlState.Numeric
        val min = numeric?.min ?: node.doubleAttribute("min") ?: 0.0
        val max = numeric?.max ?: node.doubleAttribute("max") ?: 100.0
        val (safeMin, safeMax) = if (min.isFinite() && max.isFinite() && min <= max) min to max else 0.0 to 100.0
        val step = (numeric?.step ?: node.doubleAttribute("step") ?: 1.0)
            .takeIf { it.isFinite() && it > 0.0 } ?: 1.0
        val serverValue = (numeric?.value
            ?: bindingName?.let { node.doubleAttribute(it) }
            ?: node.doubleAttribute("value")
            ?: safeMin).coerceIn(safeMin, safeMax)

        var current by remember(node.id) { mutableStateOf(serverValue) }
        LaunchedEffect(serverValue, node.serverControlSyncRevision) {
            current = serverValue
        }

        val label = node.attributeValue("label") ?: node.attributeValue("title") ?: node.textContent.trim()
        val formattedValue = if (abs(current - current.roundToInt()) < 1e-6) {
            current.roundToInt().toString()
        } else {
            String.format(Locale.US, "%.2f", current)
        }

        fun commit(next: Double) {
            if (isFrozen) return
            val clamped = next.coerceIn(safeMin, safeMax)
            current = clamped
            session?.editControl(
                node,
                FyreControlState.Numeric(value = clamped, min = safeMin, max = safeMax, step = step),
            )
            if (bindingName != null) {
                session?.applyLocalBindingMutation(node, bindingName, clamped.toString())
            }
        }

        Row(
            modifier = modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            ApplyResolvedTextStyle(resolvedStyle) {
                if (label.isNotEmpty()) {
                    Text(
                        text = label,
                        style = if (resolvedStyle.textStyle.hasAny) {
                            MaterialTheme.typography.bodyLarge.merge(LocalTextStyle.current)
                        } else {
                            MaterialTheme.typography.bodyLarge
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedIconButton(
                        onClick = { commit(current - step) },
                        enabled = enabled && current - step >= safeMin - 1e-9,
                    ) {
                        Icon(imageVector = Icons.Filled.Remove, contentDescription = "Decrement")
                    }
                    Text(
                        text = formattedValue,
                        style = if (resolvedStyle.textStyle.hasAny) {
                            MaterialTheme.typography.titleMedium.merge(LocalTextStyle.current)
                        } else {
                            MaterialTheme.typography.titleMedium
                        },
                    )
                    OutlinedIconButton(
                        onClick = { commit(current + step) },
                        enabled = enabled && current + step <= safeMax + 1e-9,
                    ) {
                        Icon(imageVector = Icons.Filled.Add, contentDescription = "Increment")
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun RenderDatePickerControl(node: FyreNode, modifier: Modifier) {
        val session = LocalFyreSession.current
        val isFrozen = LocalFyreIsFrozenSnapshot.current
        val bindingName = LayoutViews.extractBindingAttr(node, "date", "value", "selection")
        val enabled = !node.isDisabled
        val inlineMode = node.boolAttribute("inline", default = false)
        val label = node.attributeValue("label") ?: node.attributeValue("title") ?: "Date"

        val serverIso = when (val cs = node.controlState) {
            is FyreControlState.Date -> cs.iso8601
            else -> bindingName?.let { node.attributeValue(it) }
                ?: node.attributeValue("date")
                ?: node.attributeValue("value")
                ?: node.attributeValue("selection")
                ?: LocalDate.now().toString()
        }
        var currentIso by remember(node.id) { mutableStateOf(serverIso) }
        LaunchedEffect(serverIso, node.serverControlSyncRevision) {
            currentIso = serverIso
        }

        val initialMillis = parseIsoDateToUtcMillis(currentIso)
        var showDialog by remember(node.id) { mutableStateOf(false) }

        fun commitIso(iso: String) {
            if (isFrozen || !enabled) return
            currentIso = iso
            session?.editControl(node, FyreControlState.Date(iso8601 = iso))
            if (bindingName != null) {
                session?.applyLocalBindingMutation(node, bindingName, iso)
            }
        }

        if (inlineMode) {
            val selectableDates = remember(enabled) {
                object : SelectableDates {
                    override fun isSelectableDate(utcTimeMillis: Long): Boolean = enabled
                    override fun isSelectableYear(year: Int): Boolean = enabled
                }
            }
            val state = rememberDatePickerState(
                initialSelectedDateMillis = initialMillis,
                selectableDates = selectableDates,
            )
            LaunchedEffect(state.selectedDateMillis, enabled) {
                if (!enabled) return@LaunchedEffect
                val millis = state.selectedDateMillis ?: return@LaunchedEffect
                val iso = formatUtcMillisToIsoDate(millis)
                if (iso != currentIso) {
                    commitIso(iso)
                }
            }
            DatePicker(
                state = state,
                modifier = if (enabled) modifier else modifier.alpha(0.38f),
            )
            return
        }

        LaunchedEffect(enabled) {
            if (!enabled) showDialog = false
        }

        OutlinedCard(
            modifier = modifier
                .fillMaxWidth()
                .alpha(if (enabled) 1f else 0.38f)
                .clickable(enabled = enabled && !isFrozen) { showDialog = true },
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = currentIso,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
                Icon(
                    imageVector = Icons.Filled.CalendarMonth,
                    contentDescription = "Select date",
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }

        if (showDialog && enabled) {
            val pickerState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
            DatePickerDialog(
                onDismissRequest = { showDialog = false },
                confirmButton = {
                    TextButton(
                        onClick = {
                            pickerState.selectedDateMillis?.let { commitIso(formatUtcMillisToIsoDate(it)) }
                            showDialog = false
                        },
                    ) {
                        Text("OK")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showDialog = false }) {
                        Text("Cancel")
                    }
                },
            ) {
                DatePicker(state = pickerState)
            }
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun RenderColorPickerControl(node: FyreNode, modifier: Modifier) {
        val session = LocalFyreSession.current
        val isFrozen = LocalFyreIsFrozenSnapshot.current
        val bindingName = LayoutViews.extractBindingAttr(node, "color", "value", "selection")
        val enabled = !node.isDisabled
        val label = node.attributeValue("label") ?: node.attributeValue("title") ?: "Color"

        val serverHex = when (val cs = node.controlState) {
            is FyreControlState.Color -> cs.cssValue
            else -> bindingName?.let { node.attributeValue(it) }
                ?: node.attributeValue("color")
                ?: node.attributeValue("value")
                ?: node.attributeValue("selection")
                ?: COLOR_PICKER_SWATCHES.first()
        }
        var currentHex by remember(node.id) { mutableStateOf(serverHex) }
        LaunchedEffect(serverHex, node.serverControlSyncRevision) {
            currentHex = serverHex
        }
        val activeColor = parseColorString(currentHex) ?: MaterialTheme.colorScheme.primary

        Column(
            modifier = modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(text = label, style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.width(4.dp))
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(activeColor)
                        .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
                )
                Text(
                    text = currentHex.uppercase(Locale.US),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (swatchHex in COLOR_PICKER_SWATCHES) {
                    val swatchColor = parseColorString(swatchHex) ?: Color.Gray
                    val isSelected = currentHex.equals(swatchHex, ignoreCase = true)
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(swatchColor)
                            .border(
                                BorderStroke(
                                    width = if (isSelected) 2.5.dp else 1.dp,
                                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                ),
                                shape = CircleShape,
                            )
                            .clickable(enabled = enabled && !isFrozen) {
                                currentHex = swatchHex
                                session?.editControl(node, FyreControlState.Color(cssValue = swatchHex))
                                if (bindingName != null) {
                                    session?.applyLocalBindingMutation(node, bindingName, swatchHex)
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = "Selected",
                                tint = if (swatchColor.luminance() > 0.5f) Color.Black else Color.White,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun RenderSegmentedButtonRow(
        node: FyreNode,
        modifier: Modifier,
        multiChoice: Boolean,
    ) {
        val session = LocalFyreSession.current
        val isFrozen = LocalFyreIsFrozenSnapshot.current
        val parser = session?.engine?.modifierParser ?: LocalFyreModifierParser.current
        val options = node.renderableNonTemplateChildren()
        if (options.isEmpty()) return

        val selectedValues: Set<String> = when (val cs = node.controlState) {
            is FyreControlState.Selection -> cs.values.toSet()
            else -> {
                val explicit = node.attributeValue("selected")
                    ?.split(',')
                    ?.map { it.trim() }
                    ?.filter { it.isNotEmpty() }
                    ?.toSet()
                if (!explicit.isNullOrEmpty()) {
                    explicit
                } else {
                    options.mapIndexedNotNull { idx, child ->
                        if (resolveCheckedState(child)) {
                            child.attributeValue("value") ?: idx.toString()
                        } else {
                            null
                        }
                    }.toSet()
                }
            }
        }

        if (multiChoice) {
            MultiChoiceSegmentedButtonRow(modifier = modifier) {
                options.forEachIndexed { index, child ->
                    val childStyle = if (child.hasEffectiveStyle) {
                        runCatching { parser.parse(node = child) }.getOrDefault(FyreResolvedStyle.EMPTY)
                    } else {
                        FyreResolvedStyle.EMPTY
                    }
                    val optionValue = child.attributeValue("value") ?: index.toString()
                    val label = child.attributeValue("label")
                        ?: child.attributeValue("text")
                        ?: child.textContent.trim()
                    val checked = optionValue in selectedValues || resolveCheckedState(child)
                    SegmentedButton(
                        checked = checked,
                        onCheckedChange = { next ->
                            if (!isFrozen) {
                                val updated = selectedValues.toMutableSet()
                                if (next) updated.add(optionValue) else updated.remove(optionValue)
                                session?.editControl(child, FyreControlState.Checked(next))
                                session?.editControl(node, FyreControlState.Selection(updated.toList()))
                                session?.activate(child)
                            }
                        },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                        enabled = !child.isDisabled && !node.isDisabled,
                    ) {
                        LayoutViews.ClearLayoutScopes {
                            ApplyResolvedTextStyle(childStyle) {
                                Text(label)
                            }
                        }
                    }
                }
            }
        } else {
            SingleChoiceSegmentedButtonRow(modifier = modifier) {
                options.forEachIndexed { index, child ->
                    val childStyle = if (child.hasEffectiveStyle) {
                        runCatching { parser.parse(node = child) }.getOrDefault(FyreResolvedStyle.EMPTY)
                    } else {
                        FyreResolvedStyle.EMPTY
                    }
                    val optionValue = child.attributeValue("value") ?: index.toString()
                    val label = child.attributeValue("label")
                        ?: child.attributeValue("text")
                        ?: child.textContent.trim()
                    val selected = optionValue in selectedValues ||
                        (selectedValues.isEmpty() && index == 0 && resolveCheckedState(child))
                    SegmentedButton(
                        selected = selected,
                        onClick = {
                            if (!isFrozen) {
                                session?.editControl(child, FyreControlState.Checked(true))
                                session?.editControl(node, FyreControlState.Selection(listOf(optionValue)))
                                session?.activate(child)
                            }
                        },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                        enabled = !child.isDisabled && !node.isDisabled,
                    ) {
                        LayoutViews.ClearLayoutScopes {
                            ApplyResolvedTextStyle(childStyle) {
                                Text(label)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun resolveCheckedState(node: FyreNode): Boolean {
        val cs = node.controlState
        if (cs is FyreControlState.Checked) return cs.isChecked
        return LayoutViews.resolveBoundBoolAttr(
            node = node,
            attrNames = arrayOf("checked", "selected", "isOn"),
            default = false,
        )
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

    internal fun parseIsoDateToUtcMillis(iso: String?): Long? {
        val trimmed = iso?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching {
            LocalDate.parse(trimmed.take(10))
                .atStartOfDay(ZoneOffset.UTC)
                .toInstant()
                .toEpochMilli()
        }.getOrNull()
    }

    internal fun formatUtcMillisToIsoDate(millis: Long): String =
        Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate().toString()

    private val COLOR_PICKER_SWATCHES = listOf(
        "#EF5350",
        "#EC407A",
        "#AB47BC",
        "#7E57C2",
        "#5C6BC0",
        "#42A5F5",
        "#26C6DA",
        "#26A69A",
        "#66BB6A",
        "#D4E157",
        "#FFEE58",
        "#FFA726",
        "#8D6E63",
        "#78909C",
        "#000000",
        "#FFFFFF",
    )
}
