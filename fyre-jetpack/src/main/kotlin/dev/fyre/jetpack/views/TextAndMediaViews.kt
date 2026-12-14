package dev.fyre.jetpack.views

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.Help
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Tablet
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.fyre.bridge.FyreFontDisplay
import dev.fyre.bridge.FyreFontFaceDescriptor
import dev.fyre.bridge.FyreFontStyle
import dev.fyre.bridge.FyreFontWeight
import dev.fyre.bridge.FyreNodeKind
import dev.fyre.bridge.LocalVMLParser
import dev.fyre.jetpack.core.FyreEngine
import dev.fyre.jetpack.core.FyreImageLoadState
import dev.fyre.jetpack.core.FyreNode
import dev.fyre.jetpack.core.FyreUrlContext
import dev.fyre.jetpack.core.LocalFyreEngine
import dev.fyre.jetpack.core.LocalFyreIsFrozenSnapshot
import dev.fyre.jetpack.core.LocalFyreLifecycleContext
import dev.fyre.jetpack.core.LocalFyreModifierParser
import dev.fyre.jetpack.core.LocalFyreSession
import dev.fyre.jetpack.core.NodeView
import dev.fyre.jetpack.core.SafeAttributes
import dev.fyre.jetpack.modifiers.FyreResolvedStyle
import dev.fyre.jetpack.modifiers.ModifierParser
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseColorString
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseDpString
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseFontStyleName
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseFontWeightName
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseSpString
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseTextAlignName
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseTextOverflowName
import dev.fyre.jetpack.registry.FyreElementRegistry
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Currency
import java.util.Locale
import kotlin.math.abs

/** Text, Material Icons, AsyncImage/Image, and declarative Shape views for Jetpack Compose VML. */
object TextAndMediaViews {

    fun register(registry: FyreElementRegistry) {
        registry.registerElement("FontFace") { node, _, _ ->
            RenderFontFace(node = node)
        }

        registry.registerElement("Text") { node, modifier, resolvedStyle ->
            RenderText(node = node, modifier = modifier, resolvedStyle = resolvedStyle)
        }

        registry.registerElement("Icon") { node, modifier, resolvedStyle ->
            val iconName = node.attributeValue("name")
                ?: node.attributeValue("imageVector")
                ?: node.attributeValue("systemName")
                ?: "Info"
            val tint = resolvedStyle.textStyle.color
                ?: parseColorString(node.attributeValue("tint") ?: node.attributeValue("color"))
                ?: LocalContentColor.current
            val desc = node.attributeValue("contentDescription")
            RenderMaterialIconByName(
                name = iconName,
                contentDescription = desc,
                tint = tint,
                modifier = modifier,
            )
        }

        registry.registerElement("Image") { node, modifier, resolvedStyle ->
            RenderRemoteImage(node = node, modifier = modifier, resolvedStyle = resolvedStyle)
        }

        registry.registerElement("AsyncImage") { node, modifier, resolvedStyle ->
            RenderRemoteImage(node = node, modifier = modifier, resolvedStyle = resolvedStyle)
        }

        registry.registerElement("Rectangle") { node, modifier, resolvedStyle ->
            RenderShapeView(
                node = node,
                modifier = modifier,
                resolvedStyle = resolvedStyle,
                kind = FyreShapeKind.RECTANGLE,
                shape = RectangleShape,
            )
        }

        registry.registerElement("RoundedRectangle") { node, modifier, resolvedStyle ->
            val radius = (parseDpString(node.attributeValue("cornerRadius")) ?: 12.dp).coerceAtLeast(0.dp)
            RenderShapeView(
                node = node,
                modifier = modifier,
                resolvedStyle = resolvedStyle,
                kind = FyreShapeKind.ROUNDED_RECTANGLE,
                shape = RoundedCornerShape(radius),
                cornerRadius = radius,
            )
        }

        registry.registerElement("Circle") { node, modifier, resolvedStyle ->
            RenderShapeView(
                node = node,
                modifier = modifier,
                resolvedStyle = resolvedStyle,
                kind = FyreShapeKind.CIRCLE,
                shape = CircleShape,
            )
        }

        registry.registerElement("Capsule") { node, modifier, resolvedStyle ->
            RenderShapeView(
                node = node,
                modifier = modifier,
                resolvedStyle = resolvedStyle,
                kind = FyreShapeKind.CAPSULE,
                shape = RoundedCornerShape(percent = 50),
            )
        }
    }

    @Composable
    private fun RenderFontFace(node: FyreNode) {
        val engine = LocalFyreEngine.current
        val session = LocalFyreSession.current
        val isFrozen = LocalFyreIsFrozenSnapshot.current
        val family = node.attributeValue("family")?.trim()
        val src = (node.attributeValue("src") ?: node.attributeValue("url"))?.trim()
        val weightRaw = node.attributeValue("weight")
        val styleRaw = node.attributeValue("fontStyle") ?: node.attributeValue("style")
        val displayRaw = node.attributeValue("display")
        val baseURL = session?.currentURL

        LaunchedEffect(engine, family, src, weightRaw, styleRaw, displayRaw, baseURL, isFrozen) {
            if (engine != null && !family.isNullOrEmpty() && !src.isNullOrEmpty()) {
                val descriptor = FyreFontFaceDescriptor(
                    family = family,
                    sourceURL = src,
                    weight = FyreFontWeight.parse(weightRaw),
                    style = FyreFontStyle.parse(styleRaw),
                    display = FyreFontDisplay.parse(displayRaw),
                )
                val loaded = engine.fontRegistry.loadNow(descriptor, baseURL)
                if (!isFrozen && session != null) {
                    if (loaded) {
                        session.dispatchCustomEvent(
                            node = node,
                            name = "load",
                            detail = mapOf(
                                "family" to family,
                                "weight" to descriptor.weight.numericValue,
                                "style" to descriptor.style.wireValue,
                            ),
                        )
                    } else {
                        session.dispatchCustomEvent(
                            node = node,
                            name = "error",
                            detail = mapOf(
                                "family" to family,
                                "src" to src,
                            ),
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun RenderText(
        node: FyreNode,
        modifier: Modifier,
        resolvedStyle: FyreResolvedStyle,
    ) {
        val engine = LocalFyreEngine.current
        val session = LocalFyreSession.current
        val lifecycle = LocalFyreLifecycleContext.current
        val parser = engine?.modifierParser ?: LocalFyreModifierParser.current

        // Observe fontRevision so remote `@font-face` / `<FontFace>` fonts recompose immediately upon load.
        val fontRevision = engine?.fontRegistry?.fontRevision ?: 0L

        val overrides = resolvedStyle.textStyle
        val baseTypography = resolveTypographyPreset(
            node.attributeValue("textStyle")
                ?: node.attributeValue("typography")
                ?: node.attributeValue("variant"),
        )
        val tabularFigures = node.boolAttribute("tabularFigures", default = false)
        val effectiveStyle = if (tabularFigures) {
            baseTypography.copy(fontFeatureSettings = "tnum")
        } else {
            baseTypography
        }

        val fontSize = overrides.fontSize
            ?: parseSpString(node.attributeValue("fontSize"))
            ?: TextUnit.Unspecified
        val fontWeight = overrides.fontWeight
            ?: parseFontWeightName(node.attributeValue("fontWeight"))
        val fontStyle = overrides.fontStyle
            ?: parseFontStyleName(node.attributeValue("fontStyle"))
        val lineHeight = overrides.lineHeight
            ?: parseSpString(node.attributeValue("lineHeight"))
            ?: TextUnit.Unspecified
        val letterSpacing = overrides.letterSpacing
            ?: parseSpString(node.attributeValue("letterSpacing"))
            ?: TextUnit.Unspecified
        val textDecoration = overrides.textDecoration
            ?: parseTextDecorationName(node.attributeValue("textDecoration"))
        val textAlign = overrides.textAlign
            ?: parseTextAlignName(node.attributeValue("textAlign"))
        val textColor = overrides.color
            ?: parseColorString(node.attributeValue("color"))
            ?: Color.Unspecified
        val maxLines = overrides.maxLines
            ?: node.intAttribute("maxLines")?.takeIf { it > 0 }
            ?: Int.MAX_VALUE
        val overflow = overrides.overflow
            ?: parseTextOverflowName(node.attributeValue("overflow"))
            ?: if (maxLines < Int.MAX_VALUE) TextOverflow.Ellipsis else TextOverflow.Clip
        val softWrap = overrides.softWrap
            ?: node.boolAttribute("softWrap", default = true)

        val familyName = overrides.fontFamilyName ?: node.attributeValue("fontFamily")
        val resolvedFontFamily = remember(familyName, fontWeight, fontStyle, fontRevision, engine) {
            resolveFontFamily(
                name = familyName,
                weight = fontWeight,
                style = fontStyle,
                engine = engine,
            )
        }

        val hasInlineRichChildren = node.children.any {
            it.kind == FyreNodeKind.ELEMENT && (it.tagName == "Text" || it.tagName == "Icon")
        }
        val markdownAttr = node.attributeValue("markdown")
        val codeBackground = MaterialTheme.colorScheme.surfaceVariant
        val linkColor = MaterialTheme.colorScheme.primary

        if (hasInlineRichChildren) {
            val inlineContent = LinkedHashMap<String, InlineTextContent>()
            val annotated = buildInlineRichAnnotatedString(
                parentNode = node,
                parentWeight = fontWeight,
                parentStyle = fontStyle,
                parentColor = textColor,
                parentFontSize = fontSize,
                engine = engine,
                parser = parser,
                codeBackground = codeBackground,
                linkColor = linkColor,
                inlineContent = inlineContent,
            )
            SideEffect {
                session?.geometry?.updateRenderedText(node.id, annotated.text)
            }
            Text(
                text = annotated,
                modifier = modifier,
                color = textColor,
                fontSize = fontSize,
                fontStyle = fontStyle,
                fontWeight = fontWeight,
                fontFamily = resolvedFontFamily,
                letterSpacing = letterSpacing,
                textDecoration = textDecoration,
                textAlign = textAlign,
                lineHeight = lineHeight,
                overflow = overflow,
                softWrap = softWrap,
                maxLines = maxLines,
                inlineContent = inlineContent,
                style = effectiveStyle,
            )
            return
        }

        if (markdownAttr != null) {
            val annotated = remember(markdownAttr, codeBackground, linkColor) {
                parseInlineMarkdown(
                    input = markdownAttr,
                    codeBackground = codeBackground,
                    linkColor = linkColor,
                )
            }
            SideEffect {
                session?.geometry?.updateRenderedText(node.id, annotated.text)
            }
            Text(
                text = annotated,
                modifier = modifier,
                color = textColor,
                fontSize = fontSize,
                fontStyle = fontStyle,
                fontWeight = fontWeight,
                fontFamily = resolvedFontFamily,
                letterSpacing = letterSpacing,
                textDecoration = textDecoration,
                textAlign = textAlign,
                lineHeight = lineHeight,
                overflow = overflow,
                softWrap = softWrap,
                maxLines = maxLines,
                style = effectiveStyle,
            )
            return
        }

        val contextText = lifecycle.resolveTextContext(node.attributeValue("context"))
        val formattedText = formatTextAttribute(node)
        val displayText = contextText
            ?: formattedText
            ?: node.attributeValue("text")
            ?: node.textContent

        SideEffect {
            session?.geometry?.updateRenderedText(node.id, displayText)
        }

        Text(
            text = displayText,
            modifier = modifier,
            color = textColor,
            fontSize = fontSize,
            fontStyle = fontStyle,
            fontWeight = fontWeight,
            fontFamily = resolvedFontFamily,
            letterSpacing = letterSpacing,
            textDecoration = textDecoration,
            textAlign = textAlign,
            lineHeight = lineHeight,
            overflow = overflow,
            softWrap = softWrap,
            maxLines = maxLines,
            style = effectiveStyle,
        )
    }

    private fun buildInlineRichAnnotatedString(
        parentNode: FyreNode,
        parentWeight: FontWeight?,
        parentStyle: FontStyle?,
        parentColor: Color,
        parentFontSize: TextUnit,
        engine: FyreEngine?,
        parser: ModifierParser,
        codeBackground: Color,
        linkColor: Color,
        inlineContent: MutableMap<String, InlineTextContent>,
    ): AnnotatedString {
        var inlineIndex = 0

        fun AnnotatedString.Builder.appendNodeChildren(
            container: FyreNode,
            inheritedWeight: FontWeight?,
            inheritedStyle: FontStyle?,
            depth: Int,
        ) {
            if (depth > MAX_INLINE_TEXT_DEPTH) return
            val kids = container.children
            for (idx in kids.indices) {
                val child = kids[idx]
                when (child.kind) {
                    FyreNodeKind.TEXT -> {
                        val cleaned = normalizeInlineWhitespace(
                            raw = child.textValue,
                            isFirst = idx == 0 && depth == 0,
                            isLast = idx == kids.lastIndex && depth == 0,
                        )
                        if (cleaned.isNotEmpty()) {
                            append(cleaned)
                        }
                    }

                    FyreNodeKind.ELEMENT -> {
                        if (child.templateName != null) continue
                        when (child.tagName) {
                            "Text" -> {
                                val childResolved = if (child.hasEffectiveStyle) {
                                    runCatching { parser.parse(node = child) }.getOrDefault(FyreResolvedStyle.EMPTY)
                                } else {
                                    FyreResolvedStyle.EMPTY
                                }
                                val cOverrides = childResolved.textStyle
                                val cWeight = cOverrides.fontWeight
                                    ?: parseFontWeightName(child.attributeValue("fontWeight"))
                                val cStyle = cOverrides.fontStyle
                                    ?: parseFontStyleName(child.attributeValue("fontStyle"))
                                val cColor = cOverrides.color
                                    ?: parseColorString(child.attributeValue("color"))
                                    ?: Color.Unspecified
                                val cFontSize = cOverrides.fontSize
                                    ?: parseSpString(child.attributeValue("fontSize"))
                                    ?: TextUnit.Unspecified
                                val cLetterSpacing = cOverrides.letterSpacing
                                    ?: parseSpString(child.attributeValue("letterSpacing"))
                                    ?: TextUnit.Unspecified
                                val cDecoration = cOverrides.textDecoration
                                    ?: parseTextDecorationName(child.attributeValue("textDecoration"))
                                val cBackground = childResolved.containerColor
                                    ?: parseColorString(child.attributeValue("backgroundColor"))
                                    ?: Color.Unspecified
                                val cFamilyName = cOverrides.fontFamilyName ?: child.attributeValue("fontFamily")
                                val cFontFamily = resolveFontFamily(
                                    name = cFamilyName,
                                    weight = cWeight ?: inheritedWeight,
                                    style = cStyle ?: inheritedStyle,
                                    engine = engine,
                                )
                                val cFeatureSettings = if (child.boolAttribute("tabularFigures", default = false)) {
                                    "tnum"
                                } else {
                                    null
                                }
                                val spanStyle = SpanStyle(
                                    color = cColor,
                                    fontSize = cFontSize,
                                    fontWeight = cWeight,
                                    fontStyle = cStyle,
                                    fontFamily = cFontFamily,
                                    fontFeatureSettings = cFeatureSettings,
                                    letterSpacing = cLetterSpacing,
                                    background = cBackground,
                                    textDecoration = cDecoration,
                                )
                                withStyle(spanStyle) {
                                    val cMarkdown = child.attributeValue("markdown")
                                    val cFormatted = formatTextAttribute(child)
                                    val cHasRichKids = child.children.any {
                                        it.kind == FyreNodeKind.ELEMENT && (it.tagName == "Text" || it.tagName == "Icon")
                                    }
                                    when {
                                        cHasRichKids -> appendNodeChildren(
                                            container = child,
                                            inheritedWeight = cWeight ?: inheritedWeight,
                                            inheritedStyle = cStyle ?: inheritedStyle,
                                            depth = depth + 1,
                                        )

                                        cMarkdown != null -> appendMarkdownSlice(
                                            source = cMarkdown,
                                            start = 0,
                                            end = cMarkdown.length,
                                            codeBackground = codeBackground,
                                            linkColor = linkColor,
                                            depth = 0,
                                        )

                                        cFormatted != null -> append(cFormatted)
                                        else -> append(child.attributeValue("text") ?: child.textContent)
                                    }
                                }
                            }

                            "Icon" -> {
                                val iconName = child.attributeValue("name")
                                    ?: child.attributeValue("imageVector")
                                    ?: child.attributeValue("systemName")
                                    ?: "Info"
                                val iconResolved = if (child.hasEffectiveStyle) {
                                    runCatching { parser.parse(node = child) }.getOrDefault(FyreResolvedStyle.EMPTY)
                                } else {
                                    FyreResolvedStyle.EMPTY
                                }
                                val explicitTint = iconResolved.textStyle.color
                                    ?: parseColorString(child.attributeValue("tint") ?: child.attributeValue("color"))
                                val iconDesc = child.attributeValue("contentDescription")
                                val iconSize = parseSpString(child.attributeValue("size"))
                                    ?: parseDpString(child.attributeValue("size"))?.value?.sp
                                    ?: if (parentFontSize != TextUnit.Unspecified) parentFontSize else 1.15.em

                                val inlineId = "fyre-inline-icon-${child.id}-${inlineIndex++}"
                                appendInlineContent(id = inlineId, alternateText = iconDesc ?: "[icon]")
                                inlineContent[inlineId] = InlineTextContent(
                                    placeholder = Placeholder(
                                        width = iconSize,
                                        height = iconSize,
                                        placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter,
                                    ),
                                ) {
                                    val effectiveTint = explicitTint
                                        ?: if (parentColor != Color.Unspecified) parentColor else LocalContentColor.current
                                    RenderMaterialIconByName(
                                        name = iconName,
                                        contentDescription = iconDesc,
                                        tint = effectiveTint,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                            }

                            else -> {
                                val fallbackText = child.textContent
                                if (fallbackText.isNotEmpty()) append(fallbackText)
                            }
                        }
                    }

                    else -> Unit
                }
            }
        }

        return buildAnnotatedString {
            appendNodeChildren(
                container = parentNode,
                inheritedWeight = parentWeight,
                inheritedStyle = parentStyle,
                depth = 0,
            )
        }
    }

    private fun normalizeInlineWhitespace(raw: String, isFirst: Boolean, isLast: Boolean): String {
        if (!raw.contains('\n') && !raw.contains('\r')) return raw
        if (raw.isBlank()) {
            return if (isFirst || isLast) "" else " "
        }
        var result = INLINE_NEWLINE_WHITESPACE_REGEX.replace(raw, " ")
        if (isFirst && raw.first().isWhitespace()) {
            result = result.trimStart()
        }
        if (isLast && raw.last().isWhitespace()) {
            result = result.trimEnd()
        }
        return result
    }

    internal fun formatTextAttribute(node: FyreNode, now: Instant = Instant.now()): String? {
        val formatKind = node.attributeValue("format")?.trim()?.lowercase()
        if (!formatKind.isNullOrEmpty()) {
            val numeric = node.doubleAttribute("value")
                ?: LocalVMLParser.parseFiniteDouble(node.textContent)
            if (numeric != null) {
                return formatNumericValue(
                    format = formatKind,
                    value = numeric,
                    currencyCode = node.attributeValue("currencyCode"),
                )
            }
        }
        val dateRaw = node.attributeValue("date")?.trim()
        if (!dateRaw.isNullOrEmpty()) {
            return formatIsoDateValue(
                isoDate = dateRaw,
                dateStyle = node.attributeValue("dateStyle"),
                now = now,
            )
        }
        return null
    }

    internal fun formatNumericValue(
        format: String,
        value: Double,
        currencyCode: String? = null,
        locale: Locale = Locale.getDefault(),
    ): String = when (format.trim().lowercase()) {
        "currency" -> {
            val nf = NumberFormat.getCurrencyInstance(locale)
            val code = currencyCode?.trim()?.uppercase()?.takeIf { it.isNotEmpty() } ?: "USD"
            try {
                nf.currency = Currency.getInstance(code)
            } catch (_: Throwable) {
            }
            nf.format(value)
        }

        "percent" -> {
            val nf = NumberFormat.getPercentInstance(locale)
            nf.maximumFractionDigits = 1
            nf.format(value)
        }

        "number" -> NumberFormat.getNumberInstance(locale).format(value)
        else -> value.toString()
    }

    internal fun formatIsoDateValue(
        isoDate: String,
        dateStyle: String?,
        now: Instant = Instant.now(),
        locale: Locale = Locale.getDefault(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): String {
        val instant = parseIsoInstantSafely(isoDate, zoneId) ?: return isoDate
        return when (dateStyle?.trim()?.lowercase()) {
            "time" -> DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
                .withLocale(locale)
                .withZone(zoneId)
                .format(instant)

            "relative" -> formatRelativeTime(target = instant, now = now)

            "datetime", "date_time", "full" -> DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
                .withLocale(locale)
                .withZone(zoneId)
                .format(instant)

            else -> DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
                .withLocale(locale)
                .withZone(zoneId)
                .format(instant)
        }
    }

    internal fun formatRelativeTime(target: Instant, now: Instant = Instant.now()): String {
        val diffSeconds = target.epochSecond - now.epochSecond
        val absSeconds = abs(diffSeconds)
        if (absSeconds < 45L) return "just now"
        val isFuture = diffSeconds > 0L
        val (amount, unit) = when {
            absSeconds < 3_600L -> ((absSeconds + 30L) / 60L).coerceAtLeast(1L) to "min"
            absSeconds < 86_400L -> ((absSeconds + 1_800L) / 3_600L).coerceAtLeast(1L) to "hr"
            absSeconds < 86_400L * 30L -> {
                val days = ((absSeconds + 43_200L) / 86_400L).coerceAtLeast(1L)
                days to if (days == 1L) "day" else "days"
            }

            absSeconds < 86_400L * 365L -> (absSeconds / (86_400L * 30L)).coerceAtLeast(1L) to "mo"
            else -> (absSeconds / (86_400L * 365L)).coerceAtLeast(1L) to "yr"
        }
        return if (isFuture) "in $amount $unit" else "$amount $unit ago"
    }

    private fun parseIsoInstantSafely(raw: String, zoneId: ZoneId): Instant? {
        try {
            return Instant.parse(raw)
        } catch (_: Throwable) {
        }
        try {
            return OffsetDateTime.parse(raw).toInstant()
        } catch (_: Throwable) {
        }
        try {
            return LocalDate.parse(raw).atStartOfDay(zoneId).toInstant()
        } catch (_: Throwable) {
        }
        return null
    }

    internal fun parseInlineMarkdown(
        input: String,
        codeBackground: Color,
        linkColor: Color,
    ): AnnotatedString = buildAnnotatedString {
        appendMarkdownSlice(
            source = input,
            start = 0,
            end = input.length,
            codeBackground = codeBackground,
            linkColor = linkColor,
            depth = 0,
        )
    }

    private fun AnnotatedString.Builder.appendMarkdownSlice(
        source: String,
        start: Int,
        end: Int,
        codeBackground: Color,
        linkColor: Color,
        depth: Int,
    ) {
        var i = start
        while (i < end) {
            val ch = source[i]

            // Backslash escape for inline syntax characters.
            if (ch == '\\' && i + 1 < end && source[i + 1] in MARKDOWN_ESCAPABLE_CHARS) {
                append(source[i + 1])
                i += 2
                continue
            }

            // Inline `code`
            if (ch == '`') {
                val close = source.indexOf('`', startIndex = i + 1)
                if (close in (i + 2) until end) {
                    withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBackground)) {
                        append(source.substring(i + 1, close))
                    }
                    i = close + 1
                    continue
                }
            }

            // **bold**
            if (depth < MAX_MARKDOWN_DEPTH && ch == '*' && i + 1 < end && source[i + 1] == '*') {
                val close = findClosingDoubleMarker(source, '*', i + 2, end)
                if (close > i + 2) {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                        appendMarkdownSlice(source, i + 2, close, codeBackground, linkColor, depth + 1)
                    }
                    i = close + 2
                    continue
                }
            }

            // ~~strikethrough~~
            if (depth < MAX_MARKDOWN_DEPTH && ch == '~' && i + 1 < end && source[i + 1] == '~') {
                val close = findClosingDoubleMarker(source, '~', i + 2, end)
                if (close > i + 2) {
                    withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) {
                        appendMarkdownSlice(source, i + 2, close, codeBackground, linkColor, depth + 1)
                    }
                    i = close + 2
                    continue
                }
            }

            // *italic*
            if (depth < MAX_MARKDOWN_DEPTH && ch == '*' && (i + 1 >= end || source[i + 1] != '*')) {
                val close = findClosingSingleAsterisk(source, i + 1, end)
                if (close > i + 1) {
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                        appendMarkdownSlice(source, i + 1, close, codeBackground, linkColor, depth + 1)
                    }
                    i = close + 1
                    continue
                }
            }

            // [label](https://...)
            if (depth < MAX_MARKDOWN_DEPTH && ch == '[') {
                val closeBracket = source.indexOf(']', startIndex = i + 1)
                if (closeBracket in (i + 2) until (end - 2) && source[closeBracket + 1] == '(') {
                    val closeParen = source.indexOf(')', startIndex = closeBracket + 2)
                    if (closeParen in (closeBracket + 3) until end) {
                        val rawUrl = source.substring(closeBracket + 2, closeParen).trim()
                        val safeUrl = SafeAttributes.sanitizeUrl(
                            raw = rawUrl,
                            context = FyreUrlContext.LINK,
                            emitDiagnostic = true,
                            attributeName = "markdown",
                            tagName = "Text",
                        )
                        if (safeUrl != null) {
                            withLink(
                                LinkAnnotation.Url(
                                    url = safeUrl,
                                    styles = TextLinkStyles(
                                        style = SpanStyle(
                                            color = linkColor,
                                            textDecoration = TextDecoration.Underline,
                                        ),
                                    ),
                                ),
                            ) {
                                appendMarkdownSlice(source, i + 1, closeBracket, codeBackground, linkColor, depth + 1)
                            }
                        } else {
                            // Unsafe URL stripped — render link label as inert plain text.
                            appendMarkdownSlice(source, i + 1, closeBracket, codeBackground, linkColor, depth + 1)
                        }
                        i = closeParen + 1
                        continue
                    }
                }
            }

            append(ch)
            i += 1
        }
    }

    private fun findClosingDoubleMarker(source: String, marker: Char, from: Int, end: Int): Int {
        var idx = from
        while (idx + 1 < end) {
            if (source[idx] == '\\') {
                idx += 2
                continue
            }
            if (source[idx] == marker && source[idx + 1] == marker) {
                // For ***bold italic***, prefer the final two asterisks so inner *...* closes cleanly.
                if (marker == '*' && idx + 2 < end && source[idx + 2] == '*') {
                    return idx + 1
                }
                return idx
            }
            idx += 1
        }
        return -1
    }

    private fun findClosingSingleAsterisk(source: String, from: Int, end: Int): Int {
        var idx = from
        while (idx < end) {
            if (source[idx] == '\\') {
                idx += 2
                continue
            }
            if (source[idx] == '*') {
                val isDouble = (idx + 1 < end && source[idx + 1] == '*')
                if (!isDouble) return idx
                idx += 2
                continue
            }
            idx += 1
        }
        return -1
    }

    private fun parseTextDecorationName(raw: String?): TextDecoration? =
        when (raw?.trim()?.removePrefix("TextDecoration.")?.lowercase()) {
            "none" -> TextDecoration.None
            "underline" -> TextDecoration.Underline
            "linethrough", "line-through", "strikethrough" -> TextDecoration.LineThrough
            else -> null
        }

    @Composable
    private fun resolveTypographyPreset(raw: String?): TextStyle {
        val typography = MaterialTheme.typography
        return when (raw?.trim()?.removePrefix("MaterialTheme.typography.")?.lowercase()) {
            "displaylarge" -> typography.displayLarge
            "displaymedium" -> typography.displayMedium
            "displaysmall" -> typography.displaySmall
            "headlinelarge" -> typography.headlineLarge
            "headlinemedium" -> typography.headlineMedium
            "headlinesmall" -> typography.headlineSmall
            "titlelarge" -> typography.titleLarge
            "titlemedium" -> typography.titleMedium
            "titlesmall" -> typography.titleSmall
            "bodylarge" -> typography.bodyLarge
            "bodymedium" -> typography.bodyMedium
            "bodysmall" -> typography.bodySmall
            "labellarge" -> typography.labelLarge
            "labelmedium" -> typography.labelMedium
            "labelsmall" -> typography.labelSmall
            else -> androidx.compose.material3.LocalTextStyle.current
        }
    }

    internal fun resolveFontFamily(
        name: String?,
        weight: FontWeight?,
        style: FontStyle?,
        engine: FyreEngine?,
    ): FontFamily? {
        val trimmed = name?.trim()?.removePrefix("FontFamily.")?.trim('"', '\'') ?: return null
        if (trimmed.isEmpty()) return null
        when (trimmed.lowercase()) {
            "default" -> return FontFamily.Default
            "sansserif", "sans-serif", "sans" -> return FontFamily.SansSerif
            "serif" -> return FontFamily.Serif
            "monospace", "mono" -> return FontFamily.Monospace
            "cursive" -> return FontFamily.Cursive
        }
        val fyreWeight = weight?.let { w ->
            FyreFontWeight.entries.minByOrNull { abs(it.numericValue - w.weight) }
        } ?: FyreFontWeight.REGULAR
        val fyreStyle = if (style == FontStyle.Italic) FyreFontStyle.ITALIC else FyreFontStyle.NORMAL
        return engine?.fontRegistry?.resolve(trimmed, fyreWeight, fyreStyle)
    }

    private const val MAX_MARKDOWN_DEPTH = 6
    private const val MAX_INLINE_TEXT_DEPTH = 16
    private const val MARKDOWN_ESCAPABLE_CHARS = "*~`[]()\\"
    private val INLINE_NEWLINE_WHITESPACE_REGEX = Regex("[ \\t]*\\r?\\n[ \\t]*")

    @Composable
    private fun RenderRemoteImage(
        node: FyreNode,
        modifier: Modifier,
        resolvedStyle: FyreResolvedStyle,
    ) {
        val engine = LocalFyreEngine.current
        val session = LocalFyreSession.current
        val isFrozen = LocalFyreIsFrozenSnapshot.current
        val url = node.attributeValue("src")
            ?: node.attributeValue("url")
            ?: node.attributeValue("model")
        val contentDesc = node.attributeValue("contentDescription")
            ?: node.attributeValue("alt")
        val explicitScale = resolvedStyle.imageStyle.contentScale
            ?: node.attributeValue("contentScale")?.let(::parseContentScale)
        val contentScale = explicitScale
            ?: if (resolvedStyle.imageStyle.resizable) ContentScale.FillBounds else ContentScale.Fit
        val renderingMode = resolvedStyle.imageStyle.renderingMode
            ?: node.attributeValue("renderingMode")
        val tintColor = resolvedStyle.textStyle.color
            ?: parseColorString(node.attributeValue("tint") ?: node.attributeValue("color"))
            ?: LocalContentColor.current
        val colorFilter = if (renderingMode?.trim()?.equals("template", ignoreCase = true) == true) {
            ColorFilter.tint(tintColor)
        } else {
            null
        }
        val alpha = node.doubleAttribute("alpha")?.toFloat()?.coerceIn(0f, 1f) ?: 1f

        val loadingSlot = node.templateChild("loading")
            ?: node.templateChild("placeholder")
            ?: node.templateChild("phase.empty")
        val errorSlot = node.templateChild("error")
            ?: node.templateChild("phase.failure")

        if (url.isNullOrBlank()) {
            if (errorSlot != null) {
                NodeView(errorSlot, modifier = modifier)
            } else {
                Box(modifier = modifier, contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Filled.Image,
                        contentDescription = contentDesc,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            return
        }

        val baseURL = session?.currentURL
        var loadState by remember(url, baseURL, engine) {
            val cached = engine?.imageLoader?.cached(url, baseURL = baseURL)
            mutableStateOf<FyreImageLoadState>(
                if (cached != null) FyreImageLoadState.Success(cached) else FyreImageLoadState.Loading,
            )
        }
        var dispatchedResultForKey by remember(node.id, url, baseURL) { mutableStateOf(false) }

        LaunchedEffect(url, engine, baseURL, isFrozen) {
            if (engine == null) {
                loadState = FyreImageLoadState.Failure("No FyreEngine available")
                return@LaunchedEffect
            }
            val current = loadState
            if (current is FyreImageLoadState.Success) {
                if (!dispatchedResultForKey && !isFrozen && session != null) {
                    dispatchedResultForKey = true
                    session.dispatchCustomEvent(
                        node = node,
                        name = "load",
                        detail = mapOf("src" to url),
                    )
                }
                return@LaunchedEffect
            }
            val next = engine.imageLoader.load(url, baseURL = baseURL)
            loadState = next
            if (!dispatchedResultForKey && !isFrozen && session != null) {
                dispatchedResultForKey = true
                when (next) {
                    is FyreImageLoadState.Success -> session.dispatchCustomEvent(
                        node = node,
                        name = "load",
                        detail = mapOf("src" to url),
                    )

                    is FyreImageLoadState.Failure -> session.dispatchCustomEvent(
                        node = node,
                        name = "error",
                        detail = mapOf("src" to url, "message" to next.message),
                    )

                    FyreImageLoadState.Loading -> Unit
                }
            }
        }

        when (val state = loadState) {
            is FyreImageLoadState.Success -> {
                Image(
                    bitmap = state.bitmap,
                    contentDescription = contentDesc,
                    modifier = modifier,
                    contentScale = contentScale,
                    alpha = alpha,
                    colorFilter = colorFilter,
                )
            }

            is FyreImageLoadState.Loading -> {
                if (loadingSlot != null) {
                    NodeView(loadingSlot, modifier = modifier)
                } else {
                    Box(modifier = modifier, contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                    }
                }
            }

            is FyreImageLoadState.Failure -> {
                if (errorSlot != null) {
                    NodeView(errorSlot, modifier = modifier)
                } else {
                    Box(modifier = modifier, contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.Image,
                            contentDescription = contentDesc ?: state.message,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }

    private enum class FyreShapeKind { RECTANGLE, ROUNDED_RECTANGLE, CIRCLE, CAPSULE }

    @Composable
    private fun RenderShapeView(
        node: FyreNode,
        modifier: Modifier,
        resolvedStyle: FyreResolvedStyle,
        kind: FyreShapeKind,
        shape: Shape,
        cornerRadius: Dp = 12.dp,
    ) {
        val shapeStyle = resolvedStyle.shapeStyle
        val fillColor = shapeStyle.fillColor
            ?: resolvedStyle.containerColor
            ?: resolvedStyle.textStyle.color
            ?: parseColorString(node.attributeValue("fill") ?: node.attributeValue("color"))
            ?: MaterialTheme.colorScheme.primary
        val strokeColor = shapeStyle.strokeColor ?: parseColorString(node.attributeValue("stroke"))
        val strokeWidth = (shapeStyle.strokeWidth ?: parseDpString(node.attributeValue("strokeWidth")) ?: 2.dp).coerceAtLeast(0.dp)

        val onlyStroke = strokeColor != null &&
            shapeStyle.fillColor == null &&
            node.attributeValue("fill") == null &&
            node.attributeValue("color") == null &&
            resolvedStyle.containerColor == null

        if (onlyStroke) {
            // Render a single crisp vector stroke (no double .border() + Canvas overlay).
            Canvas(modifier = modifier.clip(shape)) {
                val strokePx = strokeWidth.toPx().coerceAtLeast(0f)
                val half = strokePx / 2f
                val insetW = (size.width - strokePx).coerceAtLeast(0f)
                val insetH = (size.height - strokePx).coerceAtLeast(0f)
                val strokeStyle = Stroke(width = strokePx)
                when (kind) {
                    FyreShapeKind.CIRCLE -> {
                        val radius = (minOf(size.width, size.height) - strokePx).coerceAtLeast(0f) / 2f
                        drawCircle(color = strokeColor, radius = radius, style = strokeStyle)
                    }

                    FyreShapeKind.RECTANGLE -> {
                        drawRect(
                            color = strokeColor,
                            topLeft = Offset(half, half),
                            size = Size(insetW, insetH),
                            style = strokeStyle,
                        )
                    }

                    FyreShapeKind.ROUNDED_RECTANGLE -> {
                        val r = (cornerRadius.toPx() - half).coerceAtLeast(0f)
                        drawRoundRect(
                            color = strokeColor,
                            topLeft = Offset(half, half),
                            size = Size(insetW, insetH),
                            cornerRadius = CornerRadius(r, r),
                            style = strokeStyle,
                        )
                    }

                    FyreShapeKind.CAPSULE -> {
                        val pillR = minOf(insetW, insetH) / 2f
                        drawRoundRect(
                            color = strokeColor,
                            topLeft = Offset(half, half),
                            size = Size(insetW, insetH),
                            cornerRadius = CornerRadius(pillR, pillR),
                            style = strokeStyle,
                        )
                    }
                }
            }
        } else {
            var shapeMod = modifier.clip(shape)
            if (strokeColor != null) {
                shapeMod = shapeMod.border(strokeWidth, strokeColor, shape)
            }
            Box(modifier = shapeMod.background(fillColor, shape))
        }
    }

    private fun parseContentScale(raw: String?): ContentScale =
        when (raw?.trim()?.removePrefix("ContentScale.")?.lowercase()) {
            "crop" -> ContentScale.Crop
            "fit" -> ContentScale.Fit
            "fillbounds" -> ContentScale.FillBounds
            "fillwidth" -> ContentScale.FillWidth
            "fillheight" -> ContentScale.FillHeight
            "inside" -> ContentScale.Inside
            "none" -> ContentScale.None
            else -> ContentScale.Fit
        }
}

/** Resolves 55+ built-in Material Icons by Compose PascalCase or kebab/dot name. */
fun resolveMaterialIcon(name: String): ImageVector {
    val key = name.trim()
        .removePrefix("Icons.Filled.")
        .removePrefix("Icons.Default.")
        .removePrefix("Icons.Rounded.")
        .removePrefix("Icons.AutoMirrored.Filled.")
        .replace("-", "")
        .replace("_", "")
        .replace(".", "")
        .lowercase()

    return when (key) {
        "add", "plus" -> Icons.Filled.Add
        "remove", "minus" -> Icons.Filled.Remove
        "home", "house" -> Icons.Filled.Home
        "settings", "gear", "gearshape" -> Icons.Filled.Settings
        "search", "magnifyingglass" -> Icons.Filled.Search
        "check", "checkmark" -> Icons.Filled.Check
        "checkcircle", "checkmarkcircle" -> Icons.Filled.CheckCircle
        "close", "xmark", "cancel" -> Icons.Filled.Close
        "warning", "exclamationmarktriangle" -> Icons.Filled.Warning
        "error" -> Icons.Filled.Error
        "erroroutline" -> Icons.Filled.ErrorOutline
        "refresh", "reload", "arrowclockwise" -> Icons.Filled.Refresh
        "arrowback", "back", "chevronleft" -> Icons.AutoMirrored.Filled.ArrowBack
        "arrowforward", "forward", "chevronright" -> Icons.AutoMirrored.Filled.ArrowForward
        "star" -> Icons.Filled.Star
        "favorite", "heart" -> Icons.Filled.Favorite
        "favoriteborder", "heartoutline" -> Icons.Filled.FavoriteBorder
        "share" -> Icons.Filled.Share
        "info", "infocircle" -> Icons.Filled.Info
        "build", "wrench" -> Icons.Filled.Build
        "palette", "paintpalette" -> Icons.Filled.Palette
        "phoneandroid", "phone", "smartphone" -> Icons.Filled.PhoneAndroid
        "tablet", "ipad" -> Icons.Filled.Tablet
        "watch", "wearos" -> Icons.Filled.Watch
        "tv", "androidtv" -> Icons.Filled.Tv
        "wifi" -> Icons.Filled.Wifi
        "wifioff", "wifislash" -> Icons.Filled.WifiOff
        "bolt", "flash", "lightning" -> Icons.Filled.Bolt
        "layers", "stack" -> Icons.Filled.Layers
        "code", "terminal" -> Icons.Filled.Code
        "playarrow", "play" -> Icons.Filled.PlayArrow
        "pause" -> Icons.Filled.Pause
        "autoawesome", "sparkles" -> Icons.Filled.AutoAwesome
        "tune", "sliders" -> Icons.Filled.Tune
        "notifications", "bell" -> Icons.Filled.Notifications
        "person", "user" -> Icons.Filled.Person
        "accountcircle", "personcircle" -> Icons.Filled.AccountCircle
        "lock" -> Icons.Filled.Lock
        "lockopen", "unlock" -> Icons.Filled.LockOpen
        "visibility", "eye" -> Icons.Filled.Visibility
        "visibilityoff", "eyeslash" -> Icons.Filled.VisibilityOff
        "brush", "paintbrush" -> Icons.Filled.Brush
        "speed", "gauge" -> Icons.Filled.Speed
        "menu", "hamburger" -> Icons.Filled.Menu
        "morevert", "ellipsis" -> Icons.Filled.MoreVert
        "edit", "pencil" -> Icons.Filled.Edit
        "delete", "trash" -> Icons.Filled.Delete
        "email", "mail", "envelope" -> Icons.Filled.Email
        "send", "paperplane" -> Icons.AutoMirrored.Filled.Send
        "list", "bulletlist" -> Icons.AutoMirrored.Filled.List
        "help", "questionmark" -> Icons.AutoMirrored.Filled.Help
        "exittoapp", "logout" -> Icons.AutoMirrored.Filled.ExitToApp
        "darkmode", "moon" -> Icons.Filled.DarkMode
        "lightmode", "sun" -> Icons.Filled.LightMode
        "cloud" -> Icons.Filled.Cloud
        "cloudoff" -> Icons.Filled.CloudOff
        "download" -> Icons.Filled.Download
        "upload" -> Icons.Filled.Upload
        "filterlist", "filter" -> Icons.Filled.FilterList
        "image", "photo" -> Icons.Filled.Image
        "link" -> Icons.Filled.Link
        "locationon", "location", "pin" -> Icons.Filled.LocationOn
        "shoppingcart", "cart" -> Icons.Filled.ShoppingCart
        "keyboardarrowdown", "chevrondown" -> Icons.Filled.KeyboardArrowDown
        "keyboardarrowup", "chevronup" -> Icons.Filled.KeyboardArrowUp
        else -> Icons.Filled.Info
    }
}

@Composable
internal fun RenderMaterialIconByName(
    name: String,
    contentDescription: String? = null,
    tint: Color = LocalContentColor.current,
    modifier: Modifier = Modifier,
) {
    Icon(
        imageVector = resolveMaterialIcon(name),
        contentDescription = contentDescription,
        tint = tint,
        modifier = modifier,
    )
}
