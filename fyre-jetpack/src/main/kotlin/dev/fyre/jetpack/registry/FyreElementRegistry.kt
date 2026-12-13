package dev.fyre.jetpack.registry

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.fyre.bridge.FyreDialectCapabilities
import dev.fyre.jetpack.core.FyreDiagnostics
import dev.fyre.jetpack.core.FyreNode
import dev.fyre.jetpack.modifiers.ComposeModifiers
import dev.fyre.jetpack.modifiers.FyreModifierApplyContext
import dev.fyre.jetpack.modifiers.FyreModifierHandler
import dev.fyre.jetpack.modifiers.FyreResolvedStyle
import dev.fyre.jetpack.modifiers.FyreStyleBuilder
import dev.fyre.jetpack.modifiers.ModifierSyntaxParser
import dev.fyre.jetpack.views.AnimationViews
import dev.fyre.jetpack.views.CollectionViews
import dev.fyre.jetpack.views.ControlViews
import dev.fyre.jetpack.views.LayoutViews
import dev.fyre.jetpack.views.TextAndMediaViews
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

/** Composable renderer registered for a Jetpack Compose VML element tag. */
typealias FyreElementRenderer = @Composable (
    node: FyreNode,
    modifier: Modifier,
    resolvedStyle: FyreResolvedStyle,
) -> Unit

/**
 * Thread-safe, exact case-sensitive registry of Jetpack Compose VML composables and modifiers.
 *
 * Publishes [FyreDialectCapabilities] to [dev.fyre.bridge.FyreEngineHost] for O(1) VSS 1.0
 * `@supports (...)` evaluation plus memoized signature-level probes.
 */
class FyreElementRegistry {
    private val lock = ReentrantReadWriteLock()
    private val elements = LinkedHashMap<String, FyreElementRenderer>()
    private val elementsLowercaseIndex = HashMap<String, String>()
    private val modifiers = LinkedHashMap<String, FyreModifierHandler>()
    private val modifiersLowercaseIndex = HashMap<String, String>()

    fun registerElement(name: String, renderer: FyreElementRenderer) {
        if (name.isBlank()) return
        lock.write {
            elements[name] = renderer
            elementsLowercaseIndex[name.lowercase()] = name
        }
    }

    fun unregisterElement(name: String) {
        lock.write {
            elements.remove(name)
            elementsLowercaseIndex.entries.removeIf { it.value == name }
        }
    }

    fun registerModifier(name: String, handler: FyreModifierHandler) {
        if (name.isBlank()) return
        lock.write {
            modifiers[name] = handler
            modifiersLowercaseIndex[name.lowercase()] = name
        }
    }

    fun unregisterModifier(name: String) {
        lock.write {
            modifiers.remove(name)
            modifiersLowercaseIndex.entries.removeIf { it.value == name }
        }
    }

    /** Exact case-sensitive lookup for a registered element renderer. */
    fun element(name: String): FyreElementRenderer? = lock.read { elements[name] }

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

    /**
     * Thread-safe VSS 1.0 §9.3 `@supports(...)` signature probe.
     *
     * Verifies that [query] parses as valid Jetpack Compose modifier syntax, that every modifier
     * is registered in this registry, and (when arguments are supplied) that the handler accepts
     * the signature without emitting errors.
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

    companion object {
        const val DIALECT_COMPOSE: String = "jetpack"

        /** Creates a fully populated registry with all built-in Material 3 Compose views & 65+ modifiers. */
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
