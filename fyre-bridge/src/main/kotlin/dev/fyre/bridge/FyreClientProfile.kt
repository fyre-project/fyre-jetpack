package dev.fyre.bridge

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.round

/** Device family targets for RFC 9110 `Accept: text/jetpack+vml; target=...` negotiation (client-spec v1.2.0 §2.2). */
enum class FyreTargetPlatform(val wireValue: String) {
    ANDROID("android"),
    TABLET("tablet"),
    FOLDABLE("foldable"),
    WEAR_OS("wear-os"),
    ANDROID_TV("android-tv"),
    ANDROID_XR("android-xr");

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
            return when (normalized) {
                "android" -> ANDROID
                "tablet" -> TABLET
                "foldable" -> FOLDABLE
                "wear-os", "wearos" -> WEAR_OS
                "android-tv", "androidtv" -> ANDROID_TV
                "android-xr", "androidxr", "xr" -> ANDROID_XR
                else -> entries.firstOrNull { it.wireValue == normalized }
            }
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
 * `Accept: text/jetpack+vml; target=...; os=...; ...` (all 21 parameters) via `crane-mock`.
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
    internal fun toWireProfile(): CraneWireCodec.WireClientProfile = CraneWireCodec.WireClientProfile(
        dialect = DIALECT,
        mediaType = MEDIA_TYPE,
        params = listOf(
            "target" to target.wireValue,
            "os" to sanitizeControlChars(osVersion),
            "input" to input.wireValue,
            "spatial" to spatial.wireValue,
            "orientation" to orientation.wireValue,
            "h-size" to horizontalSizeClass.wireValue,
            "v-size" to verticalSizeClass.wireValue,
            "scale" to formatScale(scale),
            "gamut" to gamut.wireValue,
            "color-scheme" to colorScheme.wireValue,
            "contrast" to contrast.wireValue,
            "reduced-motion" to reducedMotion.toString(),
            "reduced-transparency" to reducedTransparency.toString(),
            "dynamic-type" to sanitizeControlChars(dynamicType),
            "bold-text" to boldText.toString(),
            "locale" to sanitizeControlChars(locale),
            "dir" to layoutDirection.wireValue,
            "tz" to sanitizeControlChars(timeZone),
            "calendar" to sanitizeControlChars(calendar),
            "measure" to measurementSystem.wireValue,
            "hour-cycle" to hourCycle.wireValue,
        ),
    )

    val acceptHeaderValue: String
        get() {
            val wireBytes = CraneWireCodec.encodeClientProfile(toWireProfile())
            return NativeCraneMock.nativeAcceptFormat(wireBytes)
                ?: error("NativeCraneMock.nativeAcceptFormat failed")
        }

    companion object {
        const val DIALECT: String = "jetpack"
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

        /** Parses an RFC 9110 `Accept` header carrying `text/jetpack+vml; ...` parameters via `crane-mock`. */
        fun parse(acceptHeader: String): FyreClientProfile? {
            val wireBytes = NativeCraneMock.nativeAcceptParse(acceptHeader, DIALECT) ?: return null
            val wire = CraneWireCodec.decodeClientProfile(wireBytes)
            return fromWireProfile(wire)
        }

        internal fun fromWireProfile(wire: CraneWireCodec.WireClientProfile): FyreClientProfile {
            val params = wire.paramsMapLower()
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

        private fun formatScale(scale: Double): String {
            if (!scale.isFinite() || scale <= 0.0) return "1"
            val rounded = round(scale * 100.0) / 100.0
            val asInt = rounded.toInt()
            return if (rounded == asInt.toDouble()) asInt.toString() else rounded.toString()
        }

        private fun sanitizeControlChars(raw: String): String =
            raw.filter { it.code >= 0x20 && it.code != 0x7F }
    }
}
