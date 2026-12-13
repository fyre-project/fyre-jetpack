package dev.fyre.jetpack.core

import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import dev.fyre.bridge.LocalVMLParser

/** Parsed WAI-ARIA + Compose accessibility metadata extracted from a [FyreNode]'s attributes. */
data class FyreAccessibilitySpec(
    val label: String? = null,
    val roleDescription: String? = null,
    val describedBy: String? = null,
    val role: Role? = null,
    val isHeading: Boolean = false,
    val headingLevel: Int? = null,
    val isHidden: Boolean = false,
    val toggleableState: ToggleableState? = null,
    val selected: Boolean? = null,
    val expanded: Boolean? = null,
    val disabled: Boolean = false,
    val liveRegion: LiveRegionMode? = null,
    val valueMin: Float? = null,
    val valueMax: Float? = null,
    val valueNow: Float? = null,
    val valueText: String? = null,
    val testTag: String? = null,
) {
    val isEmpty: Boolean
        get() = label == null &&
            roleDescription == null &&
            describedBy == null &&
            role == null &&
            !isHeading &&
            headingLevel == null &&
            !isHidden &&
            toggleableState == null &&
            selected == null &&
            expanded == null &&
            !disabled &&
            liveRegion == null &&
            valueNow == null &&
            valueText == null &&
            testTag == null

    companion object {
        val EMPTY = FyreAccessibilitySpec()
    }
}

/** Parses WAI-ARIA and Compose accessibility attributes and applies them to Compose [Modifier.semantics]. */
object FyreAccessibility {
    fun parse(attributes: Map<String, String>): FyreAccessibilitySpec {
        if (attributes.isEmpty()) return FyreAccessibilitySpec.EMPTY

        val label = attributes["aria-label"]?.takeIf { it.isNotBlank() }
            ?: attributes["contentDescription"]?.takeIf { it.isNotBlank() }
        val roleDescription = attributes["aria-roledescription"]?.takeIf { it.isNotBlank() }
        val describedBy = attributes["aria-describedby"]?.takeIf { it.isNotBlank() }

        val rawRole = attributes["role"]?.trim()?.lowercase()
        val headingLevel = attributes["aria-level"]?.trim()?.toIntOrNull()?.takeIf { it in 1..6 }
        val isHeading = rawRole == "heading" || headingLevel != null
        val role = when (rawRole) {
            "button" -> Role.Button
            "checkbox" -> Role.Checkbox
            "switch" -> Role.Switch
            "radio" -> Role.RadioButton
            "tab" -> Role.Tab
            "image", "img" -> Role.Image
            "dropdownlist", "combobox", "listbox" -> Role.DropdownList
            "progressbar", "slider" -> Role.ValuePicker
            else -> null
        }

        val isHidden = attributes["aria-hidden"]?.let { LocalVMLParser.boolAttributeValue(it) } == true

        val toggleableState = when (attributes["aria-checked"]?.trim()?.lowercase()) {
            "true", "1" -> ToggleableState.On
            "false", "0" -> ToggleableState.Off
            "mixed", "indeterminate" -> ToggleableState.Indeterminate
            else -> null
        }

        val selected = attributes["aria-selected"]?.let { LocalVMLParser.boolAttributeValue(it) }
        val expanded = attributes["aria-expanded"]?.let { LocalVMLParser.boolAttributeValue(it) }
        val disabled = attributes["aria-disabled"]?.let { LocalVMLParser.boolAttributeValue(it) } == true

        val liveRegion = when (attributes["aria-live"]?.trim()?.lowercase()) {
            "polite" -> LiveRegionMode.Polite
            "assertive" -> LiveRegionMode.Assertive
            else -> null
        }

        val valueMin = LocalVMLParser.parseFiniteDouble(attributes["aria-valuemin"])?.toFloat()
        val valueMax = LocalVMLParser.parseFiniteDouble(attributes["aria-valuemax"])?.toFloat()
        val valueNow = LocalVMLParser.parseFiniteDouble(attributes["aria-valuenow"])?.toFloat()
        val valueText = attributes["aria-valuetext"]?.takeIf { it.isNotBlank() }

        val testTag = attributes["testTag"]?.takeIf { it.isNotBlank() }
            ?: attributes["id"]?.takeIf { it.isNotBlank() }

        val spec = FyreAccessibilitySpec(
            label = label,
            roleDescription = roleDescription,
            describedBy = describedBy,
            role = role,
            isHeading = isHeading,
            headingLevel = headingLevel,
            isHidden = isHidden,
            toggleableState = toggleableState,
            selected = selected,
            expanded = expanded,
            disabled = disabled,
            liveRegion = liveRegion,
            valueMin = valueMin,
            valueMax = valueMax,
            valueNow = valueNow,
            valueText = valueText,
            testTag = testTag,
        )
        return if (spec.isEmpty) FyreAccessibilitySpec.EMPTY else spec
    }
}

/** Applies parsed WAI-ARIA and Compose semantics metadata to a [Modifier]. */
fun Modifier.applyFyreAccessibility(
    spec: FyreAccessibilitySpec,
    explicitDisabled: Boolean = false,
): Modifier {
    if (spec.isEmpty && !explicitDisabled) return this
    var mod = this
    if (spec.testTag != null) {
        mod = mod.testTag(spec.testTag)
    }
    val hasSemantics = spec.label != null ||
        spec.roleDescription != null ||
        spec.describedBy != null ||
        spec.role != null ||
        spec.isHeading ||
        spec.headingLevel != null ||
        spec.isHidden ||
        spec.toggleableState != null ||
        spec.selected != null ||
        spec.expanded != null ||
        spec.disabled ||
        explicitDisabled ||
        spec.liveRegion != null ||
        spec.valueNow != null ||
        spec.valueText != null

    if (hasSemantics) {
        mod = mod.semantics {
            spec.label?.let { contentDescription = it }
            spec.role?.let { role = it }
            if (spec.isHeading) heading()
            if (spec.isHidden) hideFromAccessibility()
            spec.toggleableState?.let { toggleableState = it }
            spec.selected?.let { selected = it }
            if (spec.disabled || explicitDisabled) disabled()
            spec.liveRegion?.let { liveRegion = it }

            val stateParts = buildList {
                spec.valueText?.let(::add)
                spec.expanded?.let { add(if (it) "expanded" else "collapsed") }
                spec.headingLevel?.let { add("Heading level $it") }
                spec.roleDescription?.let(::add)
                spec.describedBy?.let(::add)
            }
            if (stateParts.isNotEmpty()) {
                stateDescription = stateParts.joinToString(", ")
            }

            val now = spec.valueNow
            if (now != null && now.isFinite()) {
                val minV = spec.valueMin?.takeIf { it.isFinite() } ?: 0f
                val maxV = spec.valueMax?.takeIf { it.isFinite() } ?: 1f
                if (minV < maxV) {
                    val clamped = now.coerceIn(minV, maxV)
                    progressBarRangeInfo = ProgressBarRangeInfo(clamped, minV..maxV)
                }
            }
        }
    }
    return mod
}
