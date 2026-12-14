package dev.fyre.jetpack.registry

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.fyre.bridge.FyreClientProfile
import dev.fyre.bridge.FyreControlStateSchema
import dev.fyre.bridge.FyreDialectCapabilities
import dev.fyre.bridge.FyreDialectManifest
import dev.fyre.bridge.FyreElementDefinitionSpec
import dev.fyre.jetpack.core.FyreDiagnostics
import dev.fyre.jetpack.core.FyreNode
import dev.fyre.jetpack.core.FyreTabSession
import dev.fyre.jetpack.modifiers.ComposeModifiers
import dev.fyre.jetpack.modifiers.FyreModifierApplyContext
import dev.fyre.jetpack.modifiers.FyreModifierHandler
import dev.fyre.jetpack.modifiers.FyreModifierTarget
import dev.fyre.jetpack.modifiers.FyreResolvedStyle
import dev.fyre.jetpack.modifiers.FyreStyleBuilder
import dev.fyre.jetpack.modifiers.ModifierSyntaxParser
import dev.fyre.jetpack.views.AnimationViews
import dev.fyre.jetpack.views.CollectionViews
import dev.fyre.jetpack.views.ControlViews
import dev.fyre.jetpack.views.LayoutViews
import dev.fyre.jetpack.views.TextAndMediaViews
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

/** Composable renderer registered for a Jetpack Compose VML element tag. */
typealias FyreElementRenderer = @Composable (
    node: FyreNode,
    modifier: Modifier,
    resolvedStyle: FyreResolvedStyle,
) -> Unit

/** Pre-composition validation/preparation hook that may throw; caught cleanly with `FYRE-VIEW-001`. */
typealias FyreElementThrowingPrep = (node: FyreNode) -> Unit

/** Native element function callable from the JS engine via `crane-mock` native function hooks. */
typealias FyreNativeFunctionHandler = suspend (
    session: FyreTabSession,
    node: FyreNode,
    argumentJson: String?,
) -> String?

/** Declarative metadata describing a registered Jetpack Compose VML element for boot-time manifests. */
data class FyreElementDescriptor(
    val tagName: String,
    val observedAttributes: List<String> = emptyList(),
    val formAssociated: Boolean = false,
    val controlStateSchema: FyreControlStateSchema = FyreControlStateSchema.NONE,
    val defaultAriaRole: String = "",
    val templateSlots: List<String> = emptyList(),
    val contextSpecificModifiers: Boolean = false,
    val modifierTarget: FyreModifierTarget = FyreModifierTarget.VIEW,
    val jsProperties: List<String> = emptyList(),
    val jsMethods: List<String> = emptyList(),
    val dispatchedEvents: List<String> = emptyList(),
) {
    fun toDefinitionSpec(): FyreElementDefinitionSpec = FyreElementDefinitionSpec(
        tagName = tagName,
        observedAttributes = observedAttributes,
        formAssociated = formAssociated,
        controlStateSchema = controlStateSchema,
        defaultAriaRole = defaultAriaRole,
        templateSlots = templateSlots,
        contextSpecificModifiers = contextSpecificModifiers || modifierTarget != FyreModifierTarget.VIEW,
        jsProperties = jsProperties,
        jsMethods = jsMethods,
        dispatchedEvents = dispatchedEvents,
    )
}

/**
 * Thread-safe, exact case-sensitive registry of Jetpack Compose VML composables, descriptors,
 * throwing pre-composition validators, modifiers, and native element functions.
 *
 * Publishes both [FyreDialectCapabilities] (for O(1) VSS `@supports(...)` evaluation) and the
 * full boot-time [FyreDialectManifest] to [dev.fyre.bridge.FyreEngineHost].
 */
class FyreElementRegistry {
    private val lock = ReentrantReadWriteLock()
    private val elements = LinkedHashMap<String, FyreElementRenderer>()
    private val descriptors = LinkedHashMap<String, FyreElementDescriptor>()
    private val throwingPreps = HashMap<String, FyreElementThrowingPrep>()
    private val elementsLowercaseIndex = HashMap<String, String>()
    private val modifiers = LinkedHashMap<String, FyreModifierHandler>()
    private val modifiersLowercaseIndex = HashMap<String, String>()
    private val nativeFunctions = LinkedHashMap<String, FyreNativeFunctionHandler>()
    private val modifierGenCounter = AtomicLong(0L)

    /** Monotonically incremented whenever any modifier is registered or unregistered. */
    val modifierGeneration: Long
        get() = modifierGenCounter.get()

    fun registerElement(name: String, renderer: FyreElementRenderer) {
        registerElement(name = name, descriptor = null, renderer = renderer)
    }

    fun registerElement(
        name: String,
        descriptor: FyreElementDescriptor?,
        renderer: FyreElementRenderer,
    ) {
        if (name.isBlank()) return
        if (name in RESERVED_ENVELOPE_TAGS) {
            FyreDiagnostics.reservedTag(name)
            return
        }
        lock.write {
            elements[name] = renderer
            elementsLowercaseIndex[name.lowercase()] = name
            descriptors[name] = descriptor ?: defaultDescriptorFor(name)
        }
    }

    /** Registers or updates metadata [descriptor] for an existing element tag. */
    fun registerDescriptor(descriptor: FyreElementDescriptor) {
        if (descriptor.tagName.isBlank()) return
        lock.write {
            descriptors[descriptor.tagName] = descriptor
        }
    }

    /**
     * Registers a pre-composition throwing preparation hook for [tagName].
     *
     * Because Jetpack Compose forbids `try/catch` around `@Composable` invocations, [NodeView]
     * invokes [prepareElement] before entering composition. If [prep] throws, `FYRE-VIEW-001` is
     * emitted and children render transparently so sibling views stay interactive.
     */
    fun registerThrowingPrep(tagName: String, prep: FyreElementThrowingPrep) {
        if (tagName.isBlank()) return
        lock.write {
            throwingPreps[tagName] = prep
        }
    }

    fun unregisterThrowingPrep(tagName: String) {
        lock.write {
            throwingPreps.remove(tagName)
        }
    }

    /**
     * Executes any registered throwing pre-composition hook for [node].
     * Returns `true` if preparation succeeded (or none is registered), or `false` if it threw
     * (after emitting `FYRE-VIEW-001`).
     */
    fun prepareElement(node: FyreNode): Boolean {
        val prep = lock.read { throwingPreps[node.tagName] } ?: return true
        return try {
            prep(node)
            true
        } catch (t: Throwable) {
            FyreDiagnostics.viewBuildError(
                detail = t.message ?: t::class.simpleName ?: "Element preparation threw",
                tagName = node.tagName.ifEmpty { null },
                nodeID = node.id,
            )
            false
        }
    }

    fun unregisterElement(name: String) {
        lock.write {
            elements.remove(name)
            descriptors.remove(name)
            throwingPreps.remove(name)
            elementsLowercaseIndex.entries.removeIf { it.value == name }
        }
    }

    fun registerModifier(name: String, handler: FyreModifierHandler) {
        if (name.isBlank()) return
        lock.write {
            modifiers[name] = handler
            modifiersLowercaseIndex[name.lowercase()] = name
        }
        modifierGenCounter.incrementAndGet()
    }

    fun unregisterModifier(name: String) {
        var removed = false
        lock.write {
            removed = modifiers.remove(name) != null
            modifiersLowercaseIndex.entries.removeIf { it.value == name }
        }
        if (removed) {
            modifierGenCounter.incrementAndGet()
        }
    }

    /** Registers a native element function callable via `crane-mock` / Crane JS bridge. */
    fun registerFunction(name: String, handler: FyreNativeFunctionHandler) {
        if (name.isBlank()) return
        lock.write {
            nativeFunctions[name] = handler
        }
    }

    fun unregisterFunction(name: String) {
        lock.write {
            nativeFunctions.remove(name)
        }
    }

    /** Invokes a registered native element function by exact [name], returning its JSON result or `null`. */
    suspend fun invokeFunction(
        session: FyreTabSession,
        node: FyreNode,
        name: String,
        argumentJson: String? = null,
    ): String? {
        val handler = lock.read { nativeFunctions[name] } ?: return null
        return handler(session, node, argumentJson)
    }

    /** Exact case-sensitive lookup for a registered element renderer. */
    fun element(name: String): FyreElementRenderer? = lock.read { elements[name] }

    /** Lookup for a registered element's [FyreElementDescriptor]. */
    fun descriptor(name: String): FyreElementDescriptor? = lock.read { descriptors[name] }

    /** Returns the VSS §11 [FyreModifierTarget] context for [tagName]. */
    fun modifierTargetForElement(tagName: String): FyreModifierTarget = lock.read {
        descriptors[tagName]?.modifierTarget ?: inferModifierTarget(tagName)
    }

    /** Exact case-sensitive lookup for a registered modifier handler. */
    fun modifier(name: String): FyreModifierHandler? = lock.read { modifiers[name] }

    /** Returns the canonical element tag name if [name] differs only in casing (for `FYRE-TAG-002`). */
    fun caseInsensitiveElementMatch(name: String): String? = lock.read {
        val exact = elements[name]
        if (exact != null) return@read name
        elementsLowercaseIndex[name.lowercase()]
    }

    /** Returns the canonical modifier name if [name] differs only in casing. */
    fun caseInsensitiveModifierMatch(name: String): String? = lock.read {
        val exact = modifiers[name]
        if (exact != null) return@read name
        modifiersLowercaseIndex[name.lowercase()]
    }

    val registeredElementNames: Set<String>
        get() = lock.read { elements.keys.toSet() }

    val registeredModifierNames: Set<String>
        get() = lock.read { modifiers.keys.toSet() }

    val registeredFunctionNames: Set<String>
        get() = lock.read { nativeFunctions.keys.toSet() }

    /**
     * Thread-safe VSS 1.0 §9.3 `@supports(...)` signature probe.
     */
    fun supportsModifierSignature(query: String): Boolean {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return false
        val parsed = ModifierSyntaxParser.parse(trimmed)
        if (parsed.error != null || parsed.calls.isEmpty()) return false

        for (call in parsed.calls) {
            val handler = modifier(call.name) ?: return false
            if (!handler.validateSignature(call)) return false
            if (call.arguments.isNotEmpty()) {
                val (ok, _) = FyreDiagnostics.withDiagnosticsCapture {
                    runCatching {
                        handler.apply(call, FyreStyleBuilder(), FyreModifierApplyContext())
                    }.getOrDefault(false)
                }
                if (!ok) return false
            }
        }
        return true
    }

    /** Builds the VSS 1.0 §9.3 dialect capability manifest (`dialect = "jetpack"`). */
    fun makeDialectCapabilities(): FyreDialectCapabilities = FyreDialectCapabilities(
        dialect = DIALECT_COMPOSE,
        supportedElements = registeredElementNames,
        supportedModifiers = registeredModifierNames,
        supportsModifierSignature = { query -> supportsModifierSignature(query) },
    )

    /** Builds the full boot-time [FyreDialectManifest] published to `crane-mock` / Crane. */
    fun makeDialectManifest(capabilityIds: List<String> = emptyList()): FyreDialectManifest = lock.read {
        val elemSpecs = elements.keys.map { tag ->
            (descriptors[tag] ?: defaultDescriptorFor(tag)).toDefinitionSpec()
        }
        FyreDialectManifest(
            dialect = DIALECT_COMPOSE,
            contentType = FyreClientProfile.MEDIA_TYPE,
            vssMediaType = VSS_MEDIA_TYPE,
            elements = elemSpecs,
            modifiers = modifiers.keys.toList(),
            nativeFunctions = nativeFunctions.keys.toList(),
            capabilityIds = capabilityIds.distinct(),
        )
    }

    companion object {
        const val DIALECT_COMPOSE: String = "jetpack"
        const val VSS_MEDIA_TYPE: String = "text/jetpack+vss"

        /** The 9 exact lowercase reserved VML 2.1.0 envelope tags (`FYRE-TAG-004`). */
        val RESERVED_ENVELOPE_TAGS: Set<String> = setOf(
            "vml", "head", "body", "title", "meta", "link", "script", "style", "template",
        )

        private val TEXT_CONTEXT_TAGS = setOf(
            "Text",
            "AnimatedCounter",
            "TextField",
            "OutlinedTextField",
            "Button",
            "FilledTonalButton",
            "OutlinedButton",
            "TextButton",
            "ElevatedButton",
            "Badge",
            "FilterChip",
            "AssistChip",
            "InputChip",
            "SuggestionChip",
            "Tab",
            "ListItem",
            "Link",
            "NavigationLink",
            "ContentUnavailableView",
            "DisclosureGroup",
            "GroupBox",
            "Section",
            "Snackbar",
            "SegmentedButton",
            "Stepper",
        )

        private val IMAGE_CONTEXT_TAGS = setOf("Image", "AsyncImage", "Icon")
        private val SHAPE_CONTEXT_TAGS = setOf("Rectangle", "RoundedRectangle", "Circle", "Capsule")

        internal fun inferModifierTarget(tagName: String): FyreModifierTarget = when (tagName) {
            in TEXT_CONTEXT_TAGS -> FyreModifierTarget.TEXT
            in IMAGE_CONTEXT_TAGS -> FyreModifierTarget.IMAGE
            in SHAPE_CONTEXT_TAGS -> FyreModifierTarget.SHAPE
            else -> FyreModifierTarget.VIEW
        }

        internal fun defaultDescriptorFor(tagName: String): FyreElementDescriptor {
            val target = inferModifierTarget(tagName)
            return when (tagName) {
                "TextField", "OutlinedTextField" -> FyreElementDescriptor(
                    tagName = tagName,
                    observedAttributes = listOf("value", "text", "label", "placeholder", "disabled", "readOnly", "singleLine", "isError", "password"),
                    formAssociated = true,
                    controlStateSchema = FyreControlStateSchema.TEXT,
                    defaultAriaRole = "textbox",
                    templateSlots = listOf("label", "placeholder", "supportingText", "leadingIcon", "trailingIcon"),
                    contextSpecificModifiers = true,
                    modifierTarget = FyreModifierTarget.TEXT,
                    jsProperties = listOf("value", "selectionStart", "selectionEnd"),
                    jsMethods = listOf("focus", "blur"),
                    dispatchedEvents = listOf("input", "change", "submit"),
                )

                "Switch", "Checkbox", "RadioButton", "TriStateCheckbox", "FilterChip", "InputChip", "DisclosureGroup" -> FyreElementDescriptor(
                    tagName = tagName,
                    observedAttributes = listOf("checked", "selected", "isOn", "isExpanded", "expanded", "disabled"),
                    formAssociated = tagName != "DisclosureGroup",
                    controlStateSchema = FyreControlStateSchema.CHECKED,
                    defaultAriaRole = when (tagName) {
                        "Switch" -> "switch"
                        "RadioButton" -> "radio"
                        "DisclosureGroup" -> "button"
                        else -> "checkbox"
                    },
                    contextSpecificModifiers = target != FyreModifierTarget.VIEW,
                    modifierTarget = target,
                    jsProperties = listOf("checked"),
                    dispatchedEvents = listOf("change", "click"),
                )

                "Slider", "RangeSlider", "Stepper" -> FyreElementDescriptor(
                    tagName = tagName,
                    observedAttributes = listOf("value", "min", "max", "step", "steps", "valueRange", "disabled"),
                    formAssociated = true,
                    controlStateSchema = FyreControlStateSchema.NUMERIC,
                    defaultAriaRole = if (tagName == "Stepper") "spinbutton" else "slider",
                    contextSpecificModifiers = target != FyreModifierTarget.VIEW,
                    modifierTarget = target,
                    jsProperties = listOf("value", "min", "max", "step"),
                    dispatchedEvents = listOf("input", "change"),
                )

                "DatePicker" -> FyreElementDescriptor(
                    tagName = tagName,
                    observedAttributes = listOf("date", "value", "label", "disabled"),
                    formAssociated = true,
                    controlStateSchema = FyreControlStateSchema.DATE,
                    defaultAriaRole = "combobox",
                    jsProperties = listOf("value"),
                    dispatchedEvents = listOf("change"),
                )

                "ColorPicker" -> FyreElementDescriptor(
                    tagName = tagName,
                    observedAttributes = listOf("value", "color", "label", "disabled"),
                    formAssociated = true,
                    controlStateSchema = FyreControlStateSchema.COLOR,
                    defaultAriaRole = "combobox",
                    jsProperties = listOf("value"),
                    dispatchedEvents = listOf("change"),
                )

                "TabRow", "SecondaryTabRow", "SingleChoiceSegmentedButtonRow", "MultiChoiceSegmentedButtonRow" -> FyreElementDescriptor(
                    tagName = tagName,
                    observedAttributes = listOf("selectedTabIndex", "selected", "values"),
                    formAssociated = tagName.contains("Segmented"),
                    controlStateSchema = FyreControlStateSchema.SELECTION,
                    defaultAriaRole = if (tagName.contains("Tab")) "tablist" else "radiogroup",
                    dispatchedEvents = listOf("change"),
                )

                "Button", "FilledTonalButton", "OutlinedButton", "TextButton", "ElevatedButton", "IconButton",
                "FilledIconButton", "FilledTonalIconButton", "OutlinedIconButton",
                "FloatingActionButton", "SmallFloatingActionButton", "LargeFloatingActionButton", "ExtendedFloatingActionButton",
                "Link", "NavigationLink",
                -> FyreElementDescriptor(
                    tagName = tagName,
                    observedAttributes = listOf("text", "title", "disabled", "action", "href", "destination", "url"),
                    defaultAriaRole = if (tagName == "Link" || tagName == "NavigationLink") "link" else "button",
                    contextSpecificModifiers = target != FyreModifierTarget.VIEW,
                    modifierTarget = target,
                    dispatchedEvents = listOf("click"),
                )

                "ScrollView", "LazyColumn", "LazyRow", "LazyVerticalGrid", "LazyHorizontalGrid" -> FyreElementDescriptor(
                    tagName = tagName,
                    observedAttributes = listOf("axis", "spacing", "contentPadding", "reverseLayout", "userScrollEnabled"),
                    jsMethods = listOf("scrollTo", "scrollIntoView"),
                    dispatchedEvents = listOf("scroll"),
                )

                "Scaffold" -> FyreElementDescriptor(
                    tagName = tagName,
                    templateSlots = listOf("topBar", "bottomBar", "floatingActionButton"),
                )

                "TopAppBar", "CenterAlignedTopAppBar", "LargeTopAppBar", "MediumTopAppBar" -> FyreElementDescriptor(
                    tagName = tagName,
                    observedAttributes = listOf("title", "containerColor", "titleContentColor"),
                    templateSlots = listOf("title", "navigationIcon", "actions"),
                )

                "ListItem" -> FyreElementDescriptor(
                    tagName = tagName,
                    observedAttributes = listOf("headline", "supporting", "overline"),
                    templateSlots = listOf("headlineContent", "supportingContent", "overlineContent", "leadingContent", "trailingContent"),
                    contextSpecificModifiers = true,
                    modifierTarget = FyreModifierTarget.TEXT,
                )

                "Image", "AsyncImage" -> FyreElementDescriptor(
                    tagName = tagName,
                    observedAttributes = listOf("src", "url", "alt", "contentDescription", "contentScale", "alpha"),
                    defaultAriaRole = "img",
                    templateSlots = listOf("loading", "placeholder", "error"),
                    contextSpecificModifiers = true,
                    modifierTarget = FyreModifierTarget.IMAGE,
                    dispatchedEvents = listOf("load", "error"),
                )

                "FontFace" -> FyreElementDescriptor(
                    tagName = tagName,
                    observedAttributes = listOf("family", "src", "url", "weight", "style", "fontStyle", "display"),
                    dispatchedEvents = listOf("load", "error"),
                )

                "ModalBottomSheet", "FullScreenDialog", "DropdownMenu" -> FyreElementDescriptor(
                    tagName = tagName,
                    observedAttributes = listOf("open", "visible", "isPresented", "expanded"),
                    defaultAriaRole = "dialog",
                    dispatchedEvents = listOf("dismiss"),
                )

                else -> FyreElementDescriptor(
                    tagName = tagName,
                    contextSpecificModifiers = target != FyreModifierTarget.VIEW,
                    modifierTarget = target,
                )
            }
        }

        /** Creates a fully populated registry with all 85+ built-in Material 3 Compose views & 80+ modifiers. */
        fun standard(): FyreElementRegistry = FyreElementRegistry().apply {
            LayoutViews.register(this)
            CollectionViews.register(this)
            TextAndMediaViews.register(this)
            ControlViews.register(this)
            AnimationViews.register(this)
            for ((name, handler) in ComposeModifiers.builtInModifiers()) {
                registerModifier(name, handler)
            }
        }
    }
}
