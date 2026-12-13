package dev.fyre.jetpack.modifiers

import androidx.compose.ui.Modifier
import dev.fyre.jetpack.core.FyreDiagnostics
import dev.fyre.jetpack.core.FyreNode
import dev.fyre.jetpack.registry.FyreElementRegistry

/**
 * Bounded LRU-cached Jetpack Compose modifier parser and evaluator.
 *
 * Features:
 * - O(1) per-statement LRU cache (capacity 512) automatically invalidated whenever
 *   [FyreElementRegistry.modifierGeneration] advances.
 * - VSS 1.0 §11 cross-statement context partitioning (`Text` / `Image` / `Shape` modifiers
 *   evaluated before general `View` modifiers across separate statements, emitting `FYRE-MOD-003`
 *   on incompatible context targets or intra-statement post-View context violations).
 * - Per-statement fault isolation (`FYRE-MOD-001`, `FYRE-MOD-002`, `FYRE-MOD-003`, `FYRE-MOD-004`).
 */
class ModifierParser(
    val registry: FyreElementRegistry,
    private val maxCacheEntries: Int = DEFAULT_CACHE_CAPACITY,
) {
    private val cacheLock = Any()
    private var lastObservedGeneration: Long = registry.modifierGeneration
    private val statementCache = object : LinkedHashMap<String, ModifierChainParseResult>(maxCacheEntries, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, ModifierChainParseResult>?,
        ): Boolean = size > maxCacheEntries
    }

    val cacheSize: Int
        get() = synchronized(cacheLock) {
            syncGenerationLocked()
            statementCache.size
        }

    fun clearCache() {
        synchronized(cacheLock) {
            statementCache.clear()
            lastObservedGeneration = registry.modifierGeneration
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
     * per-statement LRU caching, VSS §11 cross-statement context partitioning, and per-statement
     * fault isolation.
     */
    fun parse(
        statements: List<String>,
        node: FyreNode? = null,
        baseModifier: Modifier = Modifier,
        context: FyreModifierApplyContext = FyreModifierApplyContext(node = node),
    ): FyreResolvedStyle {
        if (statements.isEmpty()) return FyreResolvedStyle(modifier = baseModifier)

        val effectiveContext = if (context.node == null && node != null) context.copy(node = node) else context
        val targetNode = effectiveContext.node
        val elementTarget = targetNode?.tagName?.takeIf { it.isNotEmpty() }?.let {
            registry.modifierTargetForElement(it)
        }

        val builder = FyreStyleBuilder(initialModifier = baseModifier)
        val contextSpecificPhase = mutableListOf<Pair<ModifierCall, FyreModifierHandler>>()
        val viewPhase = mutableListOf<Pair<ModifierCall, FyreModifierHandler>>()
        var totalModifiers = 0
        var budgetExceeded = false

        for (rawStatement in statements) {
            if (budgetExceeded) break
            val trimmed = rawStatement.trim()
            if (trimmed.isEmpty()) continue

            val parsed = parseStatementCached(trimmed)
            if (parsed.error != null) {
                FyreDiagnostics.modifierSyntaxError(
                    detail = parsed.error.message ?: "Syntax error in modifier statement '$trimmed'.",
                    tagName = targetNode?.tagName?.ifEmpty { null },
                    nodeID = targetNode?.id,
                )
                continue
            }

            var seenViewModifierInStatement = false
            for (call in parsed.calls) {
                totalModifiers += 1
                if (totalModifiers > ModifierSyntaxParser.MAX_MODIFIERS) {
                    FyreDiagnostics.modifierSyntaxError(
                        detail = "Element exceeded maximum of ${ModifierSyntaxParser.MAX_MODIFIERS} modifiers.",
                        tagName = targetNode?.tagName?.ifEmpty { null },
                        nodeID = targetNode?.id,
                    )
                    budgetExceeded = true
                    break
                }

                val handler = registry.modifier(call.name)
                if (handler == null) {
                    FyreDiagnostics.unknownModifier(
                        modifierName = call.name,
                        suggestion = registry.caseInsensitiveModifierMatch(call.name),
                        tagName = targetNode?.tagName?.ifEmpty { null },
                        nodeID = targetNode?.id,
                    )
                    continue
                }

                val modTarget = handler.target
                if (elementTarget != null && modTarget != FyreModifierTarget.VIEW) {
                    // VSS §11: verify context compatibility for Text / Image / Shape modifiers
                    if (modTarget != elementTarget) {
                        FyreDiagnostics.modifierOrderViolation(
                            modifierName = call.name,
                            detail = "${modTarget.name.lowercase()}-only modifier cannot be applied to <${targetNode.tagName}> (${elementTarget.name.lowercase()} context).",
                            hint = "Apply '${call.name}' only to ${modTarget.name.lowercase()} elements.",
                            tagName = targetNode.tagName,
                            nodeID = targetNode.id,
                        )
                        continue
                    }
                    // Intra-statement ordering: context-specific call chained after a View modifier
                    // emits FYRE-MOD-003 while still partitioning cleanly into contextSpecificPhase.
                    if (seenViewModifierInStatement) {
                        FyreDiagnostics.modifierOrderViolation(
                            modifierName = call.name,
                            detail = "${modTarget.name.lowercase()} modifier '${call.name}' chained after a View modifier in the same statement.",
                            hint = "Place '${call.name}' before View modifiers or in a separate semicolon-delimited VSS statement.",
                            tagName = targetNode.tagName,
                            nodeID = targetNode.id,
                        )
                    }
                    contextSpecificPhase.add(call to handler)
                } else {
                    if (modTarget == FyreModifierTarget.VIEW) {
                        seenViewModifierInStatement = true
                    }
                    viewPhase.add(call to handler)
                }
            }
        }

        // VSS §11: evaluate context-specific modifiers BEFORE general View modifiers.
        for ((call, handler) in contextSpecificPhase) {
            applySafely(call, handler, builder, effectiveContext)
        }
        for ((call, handler) in viewPhase) {
            applySafely(call, handler, builder, effectiveContext)
        }

        return builder.build()
    }

    private fun applySafely(
        call: ModifierCall,
        handler: FyreModifierHandler,
        builder: FyreStyleBuilder,
        context: FyreModifierApplyContext,
    ) {
        val applied = try {
            handler.apply(call, builder, context)
        } catch (e: Exception) {
            FyreDiagnostics.invalidModifierArgs(
                modifierName = call.name,
                detail = e.message ?: e::class.simpleName ?: "Modifier execution failed",
                tagName = context.node?.tagName?.ifEmpty { null },
                nodeID = context.node?.id,
            )
            false
        }
        if (applied) {
            builder.appliedCount += 1
        }
    }

    internal fun parseStatementCached(statement: String): ModifierChainParseResult {
        synchronized(cacheLock) {
            syncGenerationLocked()
            statementCache[statement]?.let { return it }
        }
        val parsed = ModifierSyntaxParser.parse(statement)
        synchronized(cacheLock) {
            syncGenerationLocked()
            statementCache[statement] = parsed
        }
        return parsed
    }

    private fun syncGenerationLocked() {
        val currentGen = registry.modifierGeneration
        if (currentGen != lastObservedGeneration) {
            statementCache.clear()
            lastObservedGeneration = currentGen
        }
    }

    companion object {
        const val DEFAULT_CACHE_CAPACITY: Int = 512
    }
}
