package dev.fyre.jetpack.modifiers

import androidx.compose.ui.Modifier
import dev.fyre.jetpack.core.FyreDiagnostics
import dev.fyre.jetpack.core.FyreNode
import dev.fyre.jetpack.registry.FyreElementRegistry

/**
 * Bounded LRU-cached Jetpack Compose modifier parser and evaluator.
 *
 * Implements O(1) per-statement caching (capacity 512) so VSS 1.0 interned style tables
 * (`node.resolvedStyleStatements`) hit cache independently per modifier statement across frames.
 * Invalid individual statements emit structured diagnostics (`FYRE-MOD-001`, `FYRE-MOD-002`,
 * `FYRE-MOD-004`) and are skipped cleanly while all remaining valid statements still apply.
 */
class ModifierParser(
    val registry: FyreElementRegistry,
    private val maxCacheEntries: Int = DEFAULT_CACHE_CAPACITY,
) {
    private val cacheLock = Any()
    private val statementCache = object : LinkedHashMap<String, ModifierChainParseResult>(maxCacheEntries, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, ModifierChainParseResult>?,
        ): Boolean = size > maxCacheEntries
    }

    val cacheSize: Int
        get() = synchronized(cacheLock) { statementCache.size }

    fun clearCache() {
        synchronized(cacheLock) {
            statementCache.clear()
        }
    }

    /**
     * Parses and evaluates the effective style of [node] (`node.resolvedStyleStatements` if set,
     * otherwise `node.style`) into a [FyreResolvedStyle].
     */
    fun parse(
        node: FyreNode,
        baseModifier: Modifier = Modifier,
        context: FyreModifierApplyContext = FyreModifierApplyContext(node = node),
    ): FyreResolvedStyle {
        val resolvedStatements = node.resolvedStyleStatements
        if (resolvedStatements != null) {
            return parse(resolvedStatements, baseModifier = baseModifier, context = context.copy(node = node))
        }
        val inlineStyle = node.style
        if (inlineStyle.isNullOrBlank()) {
            return FyreResolvedStyle(modifier = baseModifier)
        }
        return parse(inlineStyle, baseModifier = baseModifier, context = context.copy(node = node))
    }

    /** Parses and evaluates a raw inline `style="..."` string by splitting into cacheable top-level statements. */
    fun parse(
        style: String,
        node: FyreNode? = null,
        baseModifier: Modifier = Modifier,
        context: FyreModifierApplyContext = FyreModifierApplyContext(node = node),
    ): FyreResolvedStyle {
        if (style.isBlank()) return FyreResolvedStyle(modifier = baseModifier)
        val byteLen = style.toByteArray(Charsets.UTF_8).size
        if (byteLen > ModifierSyntaxParser.MAX_INPUT_BYTES) {
            FyreDiagnostics.modifierSyntaxError(
                detail = "Style attribute ($byteLen bytes) exceeds ${ModifierSyntaxParser.MAX_INPUT_BYTES}-byte limit.",
                tagName = context.node?.tagName?.ifEmpty { null },
                nodeID = context.node?.id,
            )
            return FyreResolvedStyle(modifier = baseModifier)
        }
        val statements = ModifierSyntaxParser.splitTopLevelStatements(style)
        return parse(statements, baseModifier = baseModifier, context = context)
    }

    /**
     * Parses and evaluates a list of VSS / inline modifier statements using independent O(1)
     * per-statement LRU caching and per-statement fault isolation.
     */
    fun parse(
        statements: List<String>,
        node: FyreNode? = null,
        baseModifier: Modifier = Modifier,
        context: FyreModifierApplyContext = FyreModifierApplyContext(node = node),
    ): FyreResolvedStyle {
        if (statements.isEmpty()) return FyreResolvedStyle(modifier = baseModifier)

        val effectiveContext = if (context.node == null && node != null) context.copy(node = node) else context
        val builder = FyreStyleBuilder(initialModifier = baseModifier)
        var totalModifiers = 0

        for (rawStatement in statements) {
            val trimmed = rawStatement.trim()
            if (trimmed.isEmpty()) continue

            val parsed = parseStatementCached(trimmed)
            if (parsed.error != null) {
                FyreDiagnostics.modifierSyntaxError(
                    detail = parsed.error.message ?: "Syntax error in modifier statement '$trimmed'.",
                    tagName = effectiveContext.node?.tagName?.ifEmpty { null },
                    nodeID = effectiveContext.node?.id,
                )
                continue
            }

            for (call in parsed.calls) {
                totalModifiers += 1
                if (totalModifiers > ModifierSyntaxParser.MAX_MODIFIERS) {
                    FyreDiagnostics.modifierSyntaxError(
                        detail = "Element exceeded maximum of ${ModifierSyntaxParser.MAX_MODIFIERS} modifiers.",
                        tagName = effectiveContext.node?.tagName?.ifEmpty { null },
                        nodeID = effectiveContext.node?.id,
                    )
                    return builder.build()
                }

                val handler = registry.modifier(call.name)
                if (handler == null) {
                    FyreDiagnostics.unknownModifier(
                        modifierName = call.name,
                        suggestion = registry.caseInsensitiveModifierMatch(call.name),
                        tagName = effectiveContext.node?.tagName?.ifEmpty { null },
                        nodeID = effectiveContext.node?.id,
                    )
                    continue
                }

                val applied = try {
                    handler.apply(call, builder, effectiveContext)
                } catch (e: Exception) {
                    FyreDiagnostics.invalidModifierArgs(
                        modifierName = call.name,
                        detail = e.message ?: e::class.simpleName ?: "Modifier execution failed",
                        tagName = effectiveContext.node?.tagName?.ifEmpty { null },
                        nodeID = effectiveContext.node?.id,
                    )
                    false
                }
                if (applied) {
                    builder.appliedCount += 1
                }
            }
        }

        return builder.build()
    }

    internal fun parseStatementCached(statement: String): ModifierChainParseResult {
        synchronized(cacheLock) {
            statementCache[statement]?.let { return it }
        }
        val parsed = ModifierSyntaxParser.parse(statement)
        synchronized(cacheLock) {
            statementCache[statement] = parsed
        }
        return parsed
    }

    companion object {
        const val DEFAULT_CACHE_CAPACITY: Int = 512
    }
}
