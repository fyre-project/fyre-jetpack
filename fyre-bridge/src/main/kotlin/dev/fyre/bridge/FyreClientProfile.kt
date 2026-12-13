package dev.fyre.bridge

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/** Device family targets for RFC 9110 `Accept: text/jetpack+vml; target=...` negotiation (VML 2.0 §4). */
enum class FyreTargetPlatform(val wireValue: String) {
    ANDROID("android"),
    TABLET("tablet"),
    FOLDABLE("foldable"),
    WEAR_OS("wearos"),
    ANDROID_TV("androidtv"),
    ANDROID_XR("xr");

    val defaultPrimaryInput: FyrePrimaryInput
        get() = when (this) {
            ANDROID, TABLET, FOLDABLE -> FyrePrimaryInput.TOUCH
            WEAR_OS -> FyrePrimaryInput.CROWN
            ANDROID_TV -> FyrePrimaryInput.FOCUS
            ANDROID_XR -> FyrePrimaryInput.GAZE
        }

    companion object {
        fun fromWireValue(raw: String?): FyreTargetPlatform? {
            val normalized = raw?.trim()?.lowercase() ?: return null
            return entries.firstOrNull { it.wireValue == normalized }
        }
    }
}

enum class FyrePrimaryInput(val wireValue: String) {
    TOUCH("touch"),
    POINTER("pointer"),
    FOCUS("focus"),
    CROWN("crown"),
    GAZE("gaze");

    companion object {
        fun fromWireValue(raw: String?): FyrePrimaryInput? {
            val normalized = raw?.trim()?.lowercase() ?: return null
            return entries.firstOrNull { it.wireValue == normalized }
        }
    }
}

enum class FyreSpatialMode(val wireValue: String) {
    NONE("none"),
    WINDOW("window"),
    VOLUME("volume"),
    IMMERSIVE("immersive");

    companion object {
        fun fromWireValue(raw: String?): FyreSpatialMode? {
            val normalized = raw?.trim()?.lowercase() ?: return null
            return entries.firstOrNull { it.wireValue == normalized }
        }
    }
}

enum class FyreInterfaceOrientation(val wireValue: String) {
    PORTRAIT("portrait"),
    LANDSCAPE("landscape");

    companion object {
        fun fromWireValue(raw: String?): FyreInterfaceOrientation? {
            val normalized = raw?.trim()?.lowercase() ?: return null
            return entries.firstOrNull { it.wireValue == normalized }
        }
    }
}

enum class FyreSizeClass(val wireValue: String) {
    COMPACT("compact"),
    REGULAR("regular");

    companion object {
        fun fromWireValue(raw: String?): FyreSizeClass? {
            val normalized = raw?.trim()?.lowercase() ?: return null
            return entries.firstOrNull { it.wireValue == normalized }
        }
    }
}

enum class FyreColorGamut(val wireValue: String) {
    SRGB("srgb"),
    P3("p3");

    companion object {
        fun fromWireValue(raw: String?): FyreColorGamut? {
            val normalized = raw?.trim()?.lowercase() ?: return null
            return entries.firstOrNull { it.wireValue == normalized }
        }
    }
}

enum class FyreContrastMode(val wireValue: String) {
    STANDARD("standard"),
    INCREASED("increased");

    companion object {
        fun fromWireValue(raw: String?): FyreContrastMode? {
            val normalized = raw?.trim()?.lowercase() ?: return null
            return entries.firstOrNull { it.wireValue == normalized }
        }
    }
}

enum class FyreLayoutDirection(val wireValue: String) {
    LTR("ltr"),
    RTL("rtl");

    companion object {
        fun fromWireValue(raw: String?): FyreLayoutDirection? {
            val normalized = raw?.trim()?.lowercase() ?: return null
            return entries.firstOrNull { it.wireValue == normalized }
        }
    }
}

enum class FyreMeasurementSystem(val wireValue: String) {
    METRIC("metric"),
    US("us"),
    UK("uk");

    companion object {
        fun fromWireValue(raw: String?): FyreMeasurementSystem? {
            val normalized = raw?.trim()?.lowercase() ?: return null
            return entries.firstOrNull { it.wireValue == normalized }
        }
    }
}

enum class FyreHourCycle(val wireValue: String) {
    H12("h12"),
    H23("h23");

    companion object {
        fun fromWireValue(raw: String?): FyreHourCycle? {
            val normalized = raw?.trim()?.lowercase() ?: return null
            return entries.firstOrNull { it.wireValue == normalized }
        }
    }
}

/**
 * Full VML 2.0 §4 RFC 9110 platform & environment negotiation profile serialized into
 * `Accept: text/jetpack+vml; target=...; os=...; ...` (all 21 parameters).
 */
data class FyreClientProfile(
    val target: FyreTargetPlatform = FyreTargetPlatform.ANDROID,
    val osVersion: String = "15.0",
    val input: FyrePrimaryInput = target.defaultPrimaryInput,
    val spatial: FyreSpatialMode = if (target == FyreTargetPlatform.ANDROID_XR) FyreSpatialMode.WINDOW else FyreSpatialMode.NONE,
    val orientation: FyreInterfaceOrientation = FyreInterfaceOrientation.PORTRAIT,
    val horizontalSizeClass: FyreSizeClass = FyreSizeClass.COMPACT,
    val verticalSizeClass: FyreSizeClass = FyreSizeClass.REGULAR,
    val scale: Double = 3.0,
    val gamut: FyreColorGamut = FyreColorGamut.P3,
    val colorScheme: FyreColorScheme = FyreColorScheme.LIGHT,
    val contrast: FyreContrastMode = FyreContrastMode.STANDARD,
    val reducedMotion: Boolean = false,
    val reducedTransparency: Boolean = false,
    val dynamicType: String = "large",
    val boldText: Boolean = false,
    val locale: String = "en-US",
    val layoutDirection: FyreLayoutDirection = FyreLayoutDirection.LTR,
    val timeZone: String = "UTC",
    val calendar: String = "gregorian",
    val measurementSystem: FyreMeasurementSystem = FyreMeasurementSystem.US,
    val hourCycle: FyreHourCycle = FyreHourCycle.H12,
) {
    val acceptHeaderValue: String
        get() {
            val parts = listOf(
                MEDIA_TYPE,
                "target=${target.wireValue}",
                "os=${formatTokenOrQuoted(osVersion)}",
                "input=${input.wireValue}",
                "spatial=${spatial.wireValue}",
                "orientation=${orientation.wireValue}",
                "h-size=${horizontalSizeClass.wireValue}",
                "v-size=${verticalSizeClass.wireValue}",
                "scale=${formatScale(scale)}",
                "gamut=${gamut.wireValue}",
                "color-scheme=${colorScheme.wireValue}",
                "contrast=${contrast.wireValue}",
                "reduced-motion=$reducedMotion",
                "reduced-transparency=$reducedTransparency",
                "dynamic-type=${formatTokenOrQuoted(dynamicType)}",
                "bold-text=$boldText",
                "locale=${formatTokenOrQuoted(locale)}",
                "dir=${layoutDirection.wireValue}",
                "tz=${formatTokenOrQuoted(timeZone)}",
                "calendar=${formatTokenOrQuoted(calendar)}",
                "measure=${measurementSystem.wireValue}",
                "hour-cycle=${hourCycle.wireValue}",
            )
            return parts.joinToString("; ")
        }

    companion object {
        const val MEDIA_TYPE: String = "text/jetpack+vml"
        const val LEGACY_MEDIA_TYPE: String = "application/jetpack+vml"

        fun currentSystemDefault(
            target: FyreTargetPlatform = FyreTargetPlatform.ANDROID,
            osVersion: String = "15.0",
        ): FyreClientProfile {
            val loc = Locale.getDefault()
            val langTag = loc.toLanguageTag().ifBlank { "en-US" }
            val tz = TimeZone.getDefault().id.ifBlank { "UTC" }
            val calType = Calendar.getInstance(loc).calendarType.lowercase().ifBlank { "gregorian" }
            val country = loc.country.uppercase()
            val measure = when (country) {
                "US", "LR", "MM" -> FyreMeasurementSystem.US
                "GB" -> FyreMeasurementSystem.UK
                else -> FyreMeasurementSystem.METRIC
            }
            val rtlLanguages = setOf("ar", "he", "iw", "fa", "ur", "yi", "ps", "sd", "ug")
            val dir = if (loc.language.lowercase() in rtlLanguages) {
                FyreLayoutDirection.RTL
            } else {
                FyreLayoutDirection.LTR
            }
            val isLandscapeDefault = target == FyreTargetPlatform.ANDROID_TV ||
                target == FyreTargetPlatform.TABLET ||
                target == FyreTargetPlatform.ANDROID_XR
            return FyreClientProfile(
                target = target,
                osVersion = osVersion,
                input = target.defaultPrimaryInput,
                spatial = if (target == FyreTargetPlatform.ANDROID_XR) FyreSpatialMode.WINDOW else FyreSpatialMode.NONE,
                orientation = if (isLandscapeDefault) FyreInterfaceOrientation.LANDSCAPE else FyreInterfaceOrientation.PORTRAIT,
                horizontalSizeClass = if (isLandscapeDefault) FyreSizeClass.REGULAR else FyreSizeClass.COMPACT,
                verticalSizeClass = FyreSizeClass.REGULAR,
                locale = langTag,
                layoutDirection = dir,
                timeZone = tz,
                calendar = calType,
                measurementSystem = measure,
            )
        }

        /** Maps an Android `fontScale` float (0.85..2.0+) to a VML 2.0 dynamic-type bucket. */
        fun dynamicTypeToken(fontScale: Float): String = when {
            fontScale < 0.85f -> "xSmall"
            fontScale < 0.95f -> "small"
            fontScale < 1.05f -> "large"
            fontScale < 1.15f -> "xLarge"
            fontScale < 1.30f -> "xxLarge"
            fontScale < 1.50f -> "xxxLarge"
            fontScale < 1.75f -> "accessibility1"
            fontScale < 2.00f -> "accessibility2"
            else -> "accessibility3"
        }

        /** Parses an RFC 9110 `Accept` header carrying `text/jetpack+vml; ...` parameters. */
        fun parse(acceptHeader: String): FyreClientProfile? {
            val mediaRanges = splitOutsideQuotes(acceptHeader, ',')
            for (range in mediaRanges) {
                val segments = splitOutsideQuotes(range, ';')
                val mediaType = segments.firstOrNull()?.trim()?.lowercase() ?: continue
                if (mediaType != MEDIA_TYPE && mediaType != LEGACY_MEDIA_TYPE) continue

                val params = mutableMapOf<String, String>()
                for (i in 1 until segments.size) {
                    val seg = segments[i].trim()
                    val eqIdx = seg.indexOf('=')
                    if (eqIdx <= 0) continue
                    val key = seg.substring(0, eqIdx).trim().lowercase()
                    val rawVal = seg.substring(eqIdx + 1).trim()
                    params[key] = unquoteRFC9110(rawVal)
                }

                val target = FyreTargetPlatform.fromWireValue(params["target"]) ?: FyreTargetPlatform.ANDROID
                val colorScheme = when (params["color-scheme"]?.lowercase()) {
                    "dark" -> FyreColorScheme.DARK
                    else -> FyreColorScheme.LIGHT
                }
                return FyreClientProfile(
                    target = target,
                    osVersion = params["os"]?.takeIf { it.isNotBlank() } ?: "15.0",
                    input = FyrePrimaryInput.fromWireValue(params["input"]) ?: target.defaultPrimaryInput,
                    spatial = FyreSpatialMode.fromWireValue(params["spatial"])
                        ?: if (target == FyreTargetPlatform.ANDROID_XR) FyreSpatialMode.WINDOW else FyreSpatialMode.NONE,
                    orientation = FyreInterfaceOrientation.fromWireValue(params["orientation"])
                        ?: FyreInterfaceOrientation.PORTRAIT,
                    horizontalSizeClass = FyreSizeClass.fromWireValue(params["h-size"]) ?: FyreSizeClass.COMPACT,
                    verticalSizeClass = FyreSizeClass.fromWireValue(params["v-size"]) ?: FyreSizeClass.REGULAR,
                    scale = params["scale"]?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 } ?: 3.0,
                    gamut = FyreColorGamut.fromWireValue(params["gamut"]) ?: FyreColorGamut.P3,
                    colorScheme = colorScheme,
                    contrast = FyreContrastMode.fromWireValue(params["contrast"]) ?: FyreContrastMode.STANDARD,
                    reducedMotion = params["reduced-motion"]?.equals("true", ignoreCase = true) == true,
                    reducedTransparency = params["reduced-transparency"]?.equals("true", ignoreCase = true) == true,
                    dynamicType = params["dynamic-type"]?.takeIf { it.isNotBlank() } ?: "large",
                    boldText = params["bold-text"]?.equals("true", ignoreCase = true) == true,
                    locale = params["locale"]?.takeIf { it.isNotBlank() } ?: "en-US",
                    layoutDirection = FyreLayoutDirection.fromWireValue(params["dir"]) ?: FyreLayoutDirection.LTR,
                    timeZone = params["tz"]?.takeIf { it.isNotBlank() } ?: "UTC",
                    calendar = params["calendar"]?.takeIf { it.isNotBlank() } ?: "gregorian",
                    measurementSystem = FyreMeasurementSystem.fromWireValue(params["measure"])
                        ?: FyreMeasurementSystem.US,
                    hourCycle = FyreHourCycle.fromWireValue(params["hour-cycle"]) ?: FyreHourCycle.H12,
                )
            }
            return null
        }

        private fun formatScale(scale: Double): String {
            if (!scale.isFinite() || scale <= 0.0) return "1"
            val rounded = kotlin.math.round(scale * 100.0) / 100.0
            val asInt = rounded.toInt()
            return if (rounded == asInt.toDouble()) asInt.toString() else rounded.toString()
        }

        private fun isRFC9110Token(value: String): Boolean {
            if (value.isEmpty()) return false
            for (ch in value) {
                val ok = ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' ||
                    ch in "!#$%&'*+-.^_`|~"
                if (!ok) return false
            }
            return true
        }

        private fun formatTokenOrQuoted(raw: String): String {
            val cleaned = raw.filter { it.code >= 0x20 && it.code != 0x7F }
            if (isRFC9110Token(cleaned)) return cleaned
            val escaped = buildString(cleaned.length + 2) {
                append('"')
                for (ch in cleaned) {
                    if (ch == '"' || ch == '\\') append('\\')
                    append(ch)
                }
                append('"')
            }
            return escaped
        }

        private fun unquoteRFC9110(raw: String): String {
            if (raw.length >= 2 && raw.first() == '"' && raw.last() == '"') {
                val inner = raw.substring(1, raw.length - 1)
                return buildString(inner.length) {
                    var i = 0
                    while (i < inner.length) {
                        if (inner[i] == '\\' && i + 1 < inner.length) {
                            append(inner[i + 1])
                            i += 2
                        } else {
                            append(inner[i])
                            i += 1
                        }
                    }
                }
            }
            return raw
        }

        private fun splitOutsideQuotes(input: String, delimiter: Char): List<String> {
            val out = mutableListOf<String>()
            val current = StringBuilder()
            var inQuotes = false
            var escaped = false
            for (ch in input) {
                if (escaped) {
                    current.append(ch)
                    escaped = false
                    continue
                }
                if (inQuotes && ch == '\\') {
                    current.append(ch)
                    escaped = true
                    continue
                }
                if (ch == '"') {
                    inQuotes = !inQuotes
                    current.append(ch)
                    continue
                }
                if (!inQuotes && ch == delimiter) {
                    out.add(current.toString())
                    current.clear()
                } else {
                    current.append(ch)
                }
            }
            out.add(current.toString())
            return out
        }
    }
}
