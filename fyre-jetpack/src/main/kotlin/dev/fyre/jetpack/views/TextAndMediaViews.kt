package dev.fyre.jetpack.views

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import dev.fyre.bridge.FyreFontStyle
import dev.fyre.bridge.FyreFontWeight
import dev.fyre.jetpack.core.FyreImageLoadState
import dev.fyre.jetpack.core.FyreNode
import dev.fyre.jetpack.core.LocalFyreEngine
import dev.fyre.jetpack.core.LocalFyreLifecycleContext
import dev.fyre.jetpack.core.LocalFyreSession
import dev.fyre.jetpack.core.NodeView
import dev.fyre.jetpack.modifiers.FyreResolvedStyle
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseColorString
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseDpString
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseFontStyleName
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseFontWeightName
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseSpString
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseTextAlignName
import dev.fyre.jetpack.modifiers.ModifierValueResolvers.parseTextOverflowName
import dev.fyre.jetpack.registry.FyreElementRegistry

/** Text, Material Icons, AsyncImage/Image, and declarative Shape views for Jetpack Compose VML. */
object TextAndMediaViews {

    fun register(registry: FyreElementRegistry) {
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

        registry.registerElement("Image") { node, modifier, _ ->
            RenderRemoteImage(node = node, modifier = modifier)
        }

        registry.registerElement("AsyncImage") { node, modifier, _ ->
            RenderRemoteImage(node = node, modifier = modifier)
        }

        registry.registerElement("Rectangle") { node, modifier, resolvedStyle ->
            RenderShapeView(
                node = node,
                modifier = modifier,
                resolvedStyle = resolvedStyle,
                shape = RectangleShape,
            )
        }

        registry.registerElement("RoundedRectangle") { node, modifier, resolvedStyle ->
            val radius = parseDpString(node.attributeValue("cornerRadius")) ?: 12.dp
            RenderShapeView(
                node = node,
                modifier = modifier,
                resolvedStyle = resolvedStyle,
                shape = RoundedCornerShape(radius),
            )
        }

        registry.registerElement("Circle") { node, modifier, resolvedStyle ->
            RenderShapeView(
                node = node,
                modifier = modifier,
                resolvedStyle = resolvedStyle,
                shape = CircleShape,
            )
        }

        registry.registerElement("Capsule") { node, modifier, resolvedStyle ->
            RenderShapeView(
                node = node,
                modifier = modifier,
                resolvedStyle = resolvedStyle,
                shape = CircleShape,
            )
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

        // Observe fontRevision so remote `@font-face` / `<FontFace>` fonts recompose immediately upon load.
        val fontRevision = engine?.fontRegistry?.fontRevision ?: 0L

        val contextText = lifecycle.resolveTextContext(node.attributeValue("context"))
        val displayText = contextText
            ?: node.attributeValue("text")
            ?: node.textContent

        SideEffect {
            session?.geometry?.updateRenderedText(node.id, displayText)
        }

        val overrides = resolvedStyle.textStyle
        val baseTypography = resolveTypographyPreset(
            node.attributeValue("textStyle")
                ?: node.attributeValue("typography")
                ?: node.attributeValue("variant"),
        )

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

        Text(
            text = displayText,
            modifier = modifier,
            color = textColor,
            fontSize = fontSize,
            fontStyle = fontStyle,
            fontWeight = fontWeight,
            fontFamily = resolvedFontFamily,
            letterSpacing = letterSpacing,
            textDecoration = overrides.textDecoration,
            textAlign = textAlign,
            lineHeight = lineHeight,
            overflow = overflow,
            softWrap = softWrap,
            maxLines = maxLines,
            style = baseTypography,
        )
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

    private fun resolveFontFamily(
        name: String?,
        weight: FontWeight?,
        style: FontStyle?,
        engine: dev.fyre.jetpack.core.FyreEngine?,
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
            FyreFontWeight.entries.minByOrNull { kotlin.math.abs(it.numericValue - w.weight) }
        } ?: FyreFontWeight.REGULAR
        val fyreStyle = if (style == FontStyle.Italic) FyreFontStyle.ITALIC else FyreFontStyle.NORMAL
        return engine?.fontRegistry?.resolve(trimmed, fyreWeight, fyreStyle)
    }

    @Composable
    private fun RenderRemoteImage(node: FyreNode, modifier: Modifier) {
        val engine = LocalFyreEngine.current
        val session = LocalFyreSession.current
        val url = node.attributeValue("src")
            ?: node.attributeValue("url")
            ?: node.attributeValue("model")
        val contentDesc = node.attributeValue("contentDescription")
            ?: node.attributeValue("alt")
        val contentScale = parseContentScale(node.attributeValue("contentScale"))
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

        var loadState by remember(url, engine) {
            val cached = engine?.imageLoader?.cached(url)
            mutableStateOf<FyreImageLoadState>(
                if (cached != null) FyreImageLoadState.Success(cached) else FyreImageLoadState.Loading,
            )
        }

        LaunchedEffect(url, engine, session?.currentURL) {
            if (engine == null) {
                loadState = FyreImageLoadState.Failure("No FyreEngine available")
            } else if (loadState !is FyreImageLoadState.Success) {
                loadState = engine.imageLoader.load(url, baseURL = session?.currentURL)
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

    @Composable
    private fun RenderShapeView(
        node: FyreNode,
        modifier: Modifier,
        resolvedStyle: FyreResolvedStyle,
        shape: Shape,
    ) {
        val fillColor = resolvedStyle.containerColor
            ?: resolvedStyle.textStyle.color
            ?: parseColorString(node.attributeValue("fill") ?: node.attributeValue("color"))
            ?: MaterialTheme.colorScheme.primary
        val strokeColor = parseColorString(node.attributeValue("stroke"))
        val strokeWidth = parseDpString(node.attributeValue("strokeWidth")) ?: 2.dp

        var shapeMod = modifier.clip(shape)
        if (strokeColor != null) {
            shapeMod = shapeMod.border(strokeWidth, strokeColor, shape)
        }
        val onlyStroke = strokeColor != null &&
            node.attributeValue("fill") == null &&
            node.attributeValue("color") == null &&
            resolvedStyle.containerColor == null

        if (onlyStroke) {
            Canvas(modifier = shapeMod) {
                val strokePx = strokeWidth.toPx()
                when (shape) {
                    CircleShape -> drawCircle(color = strokeColor, style = Stroke(width = strokePx))
                    RectangleShape -> drawRect(color = strokeColor, style = Stroke(width = strokePx))
                    else -> drawRoundRect(
                        color = strokeColor,
                        cornerRadius = CornerRadius(12.dp.toPx()),
                        style = Stroke(width = strokePx),
                    )
                }
            }
        } else {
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
