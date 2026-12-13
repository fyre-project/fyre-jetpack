package dev.fyre.jetpack.core

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.compositionLocalOf
import dev.fyre.jetpack.modifiers.FyreResolvedStyle
import dev.fyre.jetpack.modifiers.ModifierParser
import dev.fyre.jetpack.registry.FyreElementRegistry

/**
 * Runtime context active exclusively when rendering a VML §5 `<head>` lifecycle template
 * (`launch`, `connecting`, `disconnected`, `error`).
 *
 * Powers zero-JS declarative hooks:
 * - `<Text context="errorMessage|statusCode|failedURL"/>`
 * - `<Button action="retry|reload|back"/>`
 */
data class FyreLifecycleContext(
    val isLifecycleTemplate: Boolean = false,
    val errorMessage: String? = null,
    val statusCode: Int? = null,
    val failedURL: String? = null,
    val onRetry: (() -> Unit)? = null,
    val onReload: (() -> Unit)? = null,
    val onBack: (() -> Unit)? = null,
) {
    fun resolveTextContext(key: String?): String? {
        if (!isLifecycleTemplate || key.isNullOrBlank()) return null
        return when (key.trim()) {
            "errorMessage" -> errorMessage?.takeIf { it.isNotBlank() }
            "statusCode" -> statusCode?.toString()
            "failedURL" -> failedURL?.takeIf { it.isNotBlank() }
            else -> null
        }
    }

    fun handleButtonAction(action: String?): Boolean {
        if (!isLifecycleTemplate || action.isNullOrBlank()) return false
        return when (action.trim().lowercase()) {
            "retry" -> {
                onRetry?.invoke()
                true
            }

            "reload" -> {
                onReload?.invoke()
                true
            }

            "back" -> {
                onBack?.invoke()
                true
            }

            else -> false
        }
    }

    companion object {
        val NONE = FyreLifecycleContext()
    }
}

val LocalFyreEngine = compositionLocalOf<FyreEngine?> { null }
val LocalFyreSession = compositionLocalOf<FyreTabSession?> { null }
val LocalFyreModifierParser = compositionLocalOf<ModifierParser> {
    ModifierParser(FyreElementRegistry.standard())
}
val LocalFyreNode = compositionLocalOf<FyreNode?> { null }
val LocalFyreRowScope = compositionLocalOf<RowScope?> { null }
val LocalFyreColumnScope = compositionLocalOf<ColumnScope?> { null }
val LocalFyreBoxScope = compositionLocalOf<BoxScope?> { null }
val LocalFyreLifecycleContext = compositionLocalOf { FyreLifecycleContext.NONE }
val LocalFyreResolvedStyle = compositionLocalOf { FyreResolvedStyle.EMPTY }
val LocalFyreParentZOrder = compositionLocalOf { 0 }

/** `true` when rendering a cached frozen [FyreNodeSnapshot] (suppresses interactive event dispatch). */
val LocalFyreIsFrozenSnapshot = compositionLocalOf { false }

/** `true` when OS reduced motion (`ANIMATOR_DURATION_SCALE == 0f`) or a test override is active. */
val LocalFyreReducedMotion = compositionLocalOf { false }

/** Optional submit callback wired by `.onSubmit(...)` modifier into child controls like `<TextField>`. */
val LocalFyreOnSubmit = compositionLocalOf<(() -> Unit)?> { null }
