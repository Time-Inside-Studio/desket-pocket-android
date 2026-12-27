package app.desket.pocket

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

internal const val DefaultThemeAccentLightHex = "#3B322C"
internal const val DefaultThemeAccentDarkHex = "#DDD2C4"

internal enum class ThemeAccentMode {
    Preset,
    System,
    Custom,
}

internal enum class ThemeAccentAnchor {
    Light,
    Dark,
}

internal data class ThemeAccentPreset(
    val id: String,
    val label: String,
    val source: String,
    val lightHex: String,
    val darkHex: String,
)

internal data class ThemeAccentSettings(
    val mode: ThemeAccentMode = ThemeAccentMode.Preset,
    val presetId: String = "default",
    val customLightHex: String = DefaultThemeAccentLightHex,
    val customDarkHex: String = DefaultThemeAccentDarkHex,
    val customAutoPair: Boolean = true,
    val customAnchor: ThemeAccentAnchor = ThemeAccentAnchor.Light,
)

internal data class ThemeAccentHexPair(
    val lightHex: String,
    val darkHex: String,
)

internal val ThemeAccentPresets: List<ThemeAccentPreset> = listOf(
    ThemeAccentPreset("default", "暖碳石墨", "Desket", "#3B322C", "#DDD2C4"),
    ThemeAccentPreset("desket-caramel", "暖棕", "Desket", "#9B5722", "#E4A972"),
    ThemeAccentPreset("desket-indigo", "靛蓝", "Desket", "#4849CD", "#A6ACFF"),
    ThemeAccentPreset("tailwind-blue", "晴空蓝", "Tailwind Blue", "#2563EB", "#60A5FA"),
    ThemeAccentPreset("tailwind-sky", "天青", "Tailwind Sky", "#0369A1", "#38BDF8"),
    ThemeAccentPreset("tailwind-teal", "青碧", "Tailwind Teal", "#0F766E", "#2DD4BF"),
    ThemeAccentPreset("tailwind-emerald", "翡翠绿", "Tailwind Emerald", "#047857", "#34D399"),
    ThemeAccentPreset("tailwind-amber", "琥珀金", "Tailwind Amber", "#B45309", "#FBBF24"),
    ThemeAccentPreset("tailwind-orange", "暖橙", "Tailwind Orange", "#C2410C", "#FB923C"),
    ThemeAccentPreset("tailwind-rose", "玫瑰红", "Tailwind Rose", "#BE123C", "#FB7185"),
    ThemeAccentPreset("tailwind-violet", "紫罗兰", "Tailwind Violet", "#7C3AED", "#A78BFA"),
    ThemeAccentPreset("shadcn-zinc", "极简石墨", "shadcn/ui Zinc", "#18181B", "#FAFAFA"),
)

internal object ThemeAccentColorMath {
    private val sixDigitHex = Regex("^#[0-9A-Fa-f]{6}$")
    private val threeDigitHex = Regex("^#[0-9A-Fa-f]{3}$")
    private const val MinTextContrast = 4.5

    data class Rgb(val r: Double, val g: Double, val b: Double)
    data class Lab(val l: Double, val a: Double, val b: Double)
    data class Hsl(val h: Float, val s: Float, val l: Float)

    fun normalizeHex(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val candidate = if (trimmed.startsWith("#")) trimmed else "#$trimmed"
        if (threeDigitHex.matches(candidate)) {
            val r = candidate[1]
            val g = candidate[2]
            val b = candidate[3]
            return "#$r$r$g$g$b$b".uppercase()
        }
        return if (sixDigitHex.matches(candidate)) candidate.uppercase() else null
    }

    fun parseRgb(hex: String): Rgb {
        val clean = normalizeHex(hex) ?: DefaultThemeAccentLightHex
        val value = clean.substring(1).toInt(16)
        return Rgb(
            ((value shr 16) and 0xFF) / 255.0,
            ((value shr 8) and 0xFF) / 255.0,
            (value and 0xFF) / 255.0,
        )
    }

    fun formatHex(rgb: Rgb): String {
        val r = (rgb.r.coerceIn(0.0, 1.0) * 255.0).roundToInt()
        val g = (rgb.g.coerceIn(0.0, 1.0) * 255.0).roundToInt()
        val b = (rgb.b.coerceIn(0.0, 1.0) * 255.0).roundToInt()
        return String.format("#%02X%02X%02X", r, g, b)
    }

    fun toArgbInt(hex: String): Int {
        val clean = normalizeHex(hex) ?: DefaultThemeAccentLightHex
        return (0xFF000000L or clean.substring(1).toLong(16)).toInt()
    }

    fun toComposeColor(hex: String): Color = Color(toArgbInt(hex))

    private fun toComposeColor(rgb: Rgb): Color = Color(
        red = rgb.r.coerceIn(0.0, 1.0).toFloat(),
        green = rgb.g.coerceIn(0.0, 1.0).toFloat(),
        blue = rgb.b.coerceIn(0.0, 1.0).toFloat(),
        alpha = 1f,
    )

    private fun linearize(channel: Double): Double =
        if (channel <= 0.04045) channel / 12.92 else ((channel + 0.055) / 1.055).pow(2.4)

    private fun encode(channel: Double): Double {
        val clamped = channel.coerceIn(0.0, 1.0)
        val srgb = if (clamped <= 0.0031308) 12.92 * clamped else 1.055 * clamped.pow(1.0 / 2.4) - 0.055
        return (srgb.coerceIn(0.0, 1.0) * 255.0).roundToInt() / 255.0
    }

    fun relativeLuminance(rgb: Rgb): Double =
        0.2126 * linearize(rgb.r) + 0.7152 * linearize(rgb.g) + 0.0722 * linearize(rgb.b)

    fun contrastRatio(first: Rgb, second: Rgb): Double {
        val a = relativeLuminance(first)
        val b = relativeLuminance(second)
        return (max(a, b) + 0.05) / (min(a, b) + 0.05)
    }

    fun toLab(rgb: Rgb): Lab {
        val r = linearize(rgb.r)
        val g = linearize(rgb.g)
        val b = linearize(rgb.b)
        val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
        val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
        val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
        return Lab(
            0.2104542553 * l + 0.793617785 * m - 0.0040720468 * s,
            1.9779984951 * l - 2.428592205 * m + 0.4505937099 * s,
            0.0259040371 * l + 0.7827717662 * m - 0.808675766 * s,
        )
    }

    private fun fromLab(lab: Lab): Rgb {
        val l = (lab.l + 0.3963377774 * lab.a + 0.2158037573 * lab.b).pow(3.0)
        val m = (lab.l - 0.1055613458 * lab.a - 0.0638541728 * lab.b).pow(3.0)
        val s = (lab.l - 0.0894841775 * lab.a - 1.291485548 * lab.b).pow(3.0)
        return Rgb(
            4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
            -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
            -0.0041960863 * l - 0.7034186147 * m + 1.707614701 * s,
        )
    }

    private fun inGamut(rgb: Rgb): Boolean =
        rgb.r in 0.0..1.0 && rgb.g in 0.0..1.0 && rgb.b in 0.0..1.0

    fun tone(seed: Lab, lightness: Double, maxChroma: Double = 0.16): Rgb {
        val chroma = hypot(seed.a, seed.b)
        var high = if (chroma <= 1e-6) 0.0 else min(1.0, maxChroma / chroma)
        var low = 0.0
        var candidate = fromLab(Lab(lightness, seed.a * high, seed.b * high))
        if (!inGamut(candidate)) {
            repeat(14) {
                val scale = (low + high) / 2.0
                val test = fromLab(Lab(lightness, seed.a * scale, seed.b * scale))
                if (inGamut(test)) low = scale else high = scale
            }
            candidate = fromLab(Lab(lightness, seed.a * low, seed.b * low))
        }
        return Rgb(encode(candidate.r), encode(candidate.g), encode(candidate.b))
    }

    private fun rotateHue(seed: Lab, radians: Double): Lab {
        val c = cos(radians)
        val s = sin(radians)
        return Lab(seed.l, seed.a * c - seed.b * s, seed.a * s + seed.b * c)
    }

    fun deriveCounterpartHex(sourceHex: String, targetDark: Boolean): String? {
        val clean = normalizeHex(sourceHex) ?: return null
        val seed = toLab(parseRgb(clean))
        val chroma = hypot(seed.a, seed.b)
        val achromatic = chroma < 0.015
        if (achromatic) {
            return formatHex(tone(seed, if (targetDark) 0.96 else 0.21, 0.008))
        }
        val surfaces = if (targetDark) {
            listOf(parseRgb("#121318"), parseRgb("#29292F"))
        } else {
            listOf(parseRgb("#FBF8FD"), parseRgb("#FFFFFF"))
        }
        val preferredLightness = if (targetDark) 0.78 else 0.50
        val stepDir = if (targetDark) 1.0 else -1.0
        val maxChroma = if (targetDark) 0.15 else 0.18
        for (step in 0 until 80) {
            val lightness = preferredLightness + stepDir * step * 0.01
            if (lightness <= 0.05 || lightness >= 0.98) break
            val candidate = tone(seed, lightness, maxChroma)
            if (surfaces.all { contrastRatio(candidate, it) >= MinTextContrast }) {
                return formatHex(candidate)
            }
        }
        return if (targetDark) DefaultThemeAccentDarkHex else DefaultThemeAccentLightHex
    }

    fun rgbToHsl(hex: String): Hsl {
        val rgb = parseRgb(hex)
        val maxC = max(rgb.r, max(rgb.g, rgb.b))
        val minC = min(rgb.r, min(rgb.g, rgb.b))
        val l = (maxC + minC) / 2.0
        val d = maxC - minC
        if (d < 1e-6) return Hsl(0f, 0f, l.toFloat())
        val s = if (l > 0.5) d / (2.0 - maxC - minC) else d / (maxC + minC)
        val h = when (maxC) {
            rgb.r -> ((rgb.g - rgb.b) / d + (if (rgb.g < rgb.b) 6.0 else 0.0)) * 60.0
            rgb.g -> ((rgb.b - rgb.r) / d + 2.0) * 60.0
            else -> ((rgb.r - rgb.g) / d + 4.0) * 60.0
        }
        return Hsl(h.toFloat().coerceIn(0f, 360f), s.toFloat().coerceIn(0f, 1f), l.toFloat().coerceIn(0f, 1f))
    }

    fun hslToHex(h: Float, s: Float, l: Float): String {
        val hue = ((h % 360f) + 360f) % 360f / 360.0
        val sat = s.coerceIn(0f, 1f).toDouble()
        val light = l.coerceIn(0f, 1f).toDouble()
        if (sat <= 1e-6) return formatHex(Rgb(light, light, light))
        val q = if (light < 0.5) light * (1.0 + sat) else light + sat - light * sat
        val p = 2.0 * light - q
        fun hueToRgb(tRaw: Double): Double {
            var t = tRaw
            if (t < 0.0) t += 1.0
            if (t > 1.0) t -= 1.0
            return when {
                t < 1.0 / 6.0 -> p + (q - p) * 6.0 * t
                t < 1.0 / 2.0 -> q
                t < 2.0 / 3.0 -> p + (q - p) * (2.0 / 3.0 - t) * 6.0
                else -> p
            }
        }
        return formatHex(Rgb(hueToRgb(hue + 1.0 / 3.0), hueToRgb(hue), hueToRgb(hue - 1.0 / 3.0)))
    }

    private fun pickReadableForeground(background: Rgb, seed: Lab, achromatic: Boolean): Rgb {
        val white = Rgb(1.0, 1.0, 1.0)
        val black = Rgb(0.0, 0.0, 0.0)
        val darkInk = if (achromatic) Rgb(0.09, 0.09, 0.11) else tone(seed, 0.19, 0.09)
        return if (contrastRatio(white, background) >= contrastRatio(black, background)) {
            white
        } else if (contrastRatio(darkInk, background) >= MinTextContrast) {
            darkInk
        } else {
            black
        }
    }

    private fun ensureReadableAccent(input: Rgb, seed: Lab, achromatic: Boolean, surfaces: List<Rgb>, dark: Boolean): Rgb {
        if (surfaces.all { contrastRatio(input, it) >= MinTextContrast }) return input
        val start = if (achromatic) (if (dark) 0.94 else 0.22) else (if (dark) 0.78 else 0.50)
        val dir = if (dark) 1.0 else -1.0
        for (step in 0 until 80) {
            val l = start + dir * step * 0.01
            if (l <= 0.05 || l >= 0.98) break
            val candidate = tone(seed, l, if (achromatic) 0.01 else 0.16)
            if (surfaces.all { contrastRatio(candidate, it) >= MinTextContrast }) return candidate
        }
        return if (dark) Rgb(0.95, 0.95, 0.98) else Rgb(0.12, 0.12, 0.16)
    }

    fun buildColorScheme(pair: ThemeAccentHexPair, dark: Boolean): ColorScheme {
        val rawHex = if (dark) pair.darkHex else pair.lightHex
        val rawRgb = parseRgb(rawHex)
        val seed = toLab(rawRgb)
        val chroma = hypot(seed.a, seed.b)
        val achromatic = chroma < 0.015
        val tertiarySeed = rotateHue(seed, 0.95)
        val neutralChroma = if (achromatic) 0.0 else 0.012
        val secondaryChroma = if (achromatic) 0.004 else 0.045
        val tertiaryChroma = if (achromatic) 0.004 else 0.08

        if (dark) {
            val background = tone(seed, 0.175, neutralChroma * 0.7)
            val surfaceLow = tone(seed, 0.22, neutralChroma * 0.75)
            val surface = tone(seed, 0.24, neutralChroma * 0.8)
            val surfaceHigh = tone(seed, 0.28, neutralChroma * 0.85)
            val surfaceHighest = tone(seed, 0.33, neutralChroma * 0.9)
            val primary = ensureReadableAccent(rawRgb, seed, achromatic, listOf(background, surfaceHigh), dark = true)
            val onPrimary = pickReadableForeground(primary, seed, achromatic)
            val primaryContainer = tone(seed, if (achromatic) 0.30 else 0.36, if (achromatic) 0.008 else 0.11)
            val onPrimaryContainer = tone(seed, 0.92, if (achromatic) 0.006 else 0.06)
            val secondary = tone(seed, 0.81, secondaryChroma)
            val onSecondary = tone(seed, 0.26, secondaryChroma)
            val secondaryContainer = tone(seed, 0.34, secondaryChroma)
            val onSecondaryContainer = tone(seed, 0.91, secondaryChroma)
            val tertiary = tone(tertiarySeed, 0.81, tertiaryChroma)
            val onTertiary = tone(tertiarySeed, 0.25, tertiaryChroma)
            val tertiaryContainer = tone(tertiarySeed, 0.35, tertiaryChroma)
            val onTertiaryContainer = tone(tertiarySeed, 0.91, tertiaryChroma)
            val onSurface = tone(seed, 0.91, neutralChroma * 0.4)
            val onSurfaceVariant = tone(seed, 0.80, neutralChroma * 0.8)
            val outline = tone(seed, 0.65, neutralChroma * 0.8)
            val outlineVariant = tone(seed, 0.38, neutralChroma * 0.8)

            return darkColorScheme(
                primary = toComposeColor(primary),
                onPrimary = toComposeColor(onPrimary),
                primaryContainer = toComposeColor(primaryContainer),
                onPrimaryContainer = toComposeColor(onPrimaryContainer),
                secondary = toComposeColor(secondary),
                onSecondary = toComposeColor(onSecondary),
                secondaryContainer = toComposeColor(secondaryContainer),
                onSecondaryContainer = toComposeColor(onSecondaryContainer),
                tertiary = toComposeColor(tertiary),
                onTertiary = toComposeColor(onTertiary),
                tertiaryContainer = toComposeColor(tertiaryContainer),
                onTertiaryContainer = toComposeColor(onTertiaryContainer),
                background = toComposeColor(background),
                onBackground = toComposeColor(onSurface),
                surface = toComposeColor(background),
                onSurface = toComposeColor(onSurface),
                surfaceVariant = toComposeColor(outlineVariant),
                onSurfaceVariant = toComposeColor(onSurfaceVariant),
                surfaceContainerLowest = toComposeColor(tone(seed, 0.14, neutralChroma * 0.6)),
                surfaceContainerLow = toComposeColor(surfaceLow),
                surfaceContainer = toComposeColor(surface),
                surfaceContainerHigh = toComposeColor(surfaceHigh),
                surfaceContainerHighest = toComposeColor(surfaceHighest),
                outline = toComposeColor(outline),
                outlineVariant = toComposeColor(outlineVariant),
            )
        } else {
            val background = tone(seed, 0.985, neutralChroma * 0.5)
            val surfaceLow = tone(seed, 0.965, neutralChroma * 0.6)
            val surface = tone(seed, 0.948, neutralChroma * 0.7)
            val surfaceHigh = tone(seed, 0.930, neutralChroma * 0.75)
            val surfaceHighest = tone(seed, 0.912, neutralChroma * 0.8)
            val primary = ensureReadableAccent(rawRgb, seed, achromatic, listOf(background, surfaceHigh), dark = false)
            val onPrimary = pickReadableForeground(primary, seed, achromatic)
            val primaryContainer = tone(seed, if (achromatic) 0.90 else 0.91, if (achromatic) 0.008 else 0.065)
            val onPrimaryContainer = tone(seed, 0.22, if (achromatic) 0.008 else 0.11)
            val secondary = tone(seed, 0.46, secondaryChroma)
            val onSecondary = Rgb(1.0, 1.0, 1.0)
            val secondaryContainer = tone(seed, 0.91, secondaryChroma * 0.9)
            val onSecondaryContainer = tone(seed, 0.23, secondaryChroma)
            val tertiary = tone(tertiarySeed, 0.46, tertiaryChroma)
            val onTertiary = Rgb(1.0, 1.0, 1.0)
            val tertiaryContainer = tone(tertiarySeed, 0.91, tertiaryChroma * 0.85)
            val onTertiaryContainer = tone(tertiarySeed, 0.24, tertiaryChroma)
            val onSurface = tone(seed, 0.22, neutralChroma * 0.5)
            val onSurfaceVariant = tone(seed, 0.40, neutralChroma * 0.8)
            val outline = tone(seed, 0.56, neutralChroma * 0.8)
            val outlineVariant = tone(seed, 0.83, neutralChroma * 0.8)

            return lightColorScheme(
                primary = toComposeColor(primary),
                onPrimary = toComposeColor(onPrimary),
                primaryContainer = toComposeColor(primaryContainer),
                onPrimaryContainer = toComposeColor(onPrimaryContainer),
                secondary = toComposeColor(secondary),
                onSecondary = toComposeColor(onSecondary),
                secondaryContainer = toComposeColor(secondaryContainer),
                onSecondaryContainer = toComposeColor(onSecondaryContainer),
                tertiary = toComposeColor(tertiary),
                onTertiary = toComposeColor(onTertiary),
                tertiaryContainer = toComposeColor(tertiaryContainer),
                onTertiaryContainer = toComposeColor(onTertiaryContainer),
                background = toComposeColor(background),
                onBackground = toComposeColor(onSurface),
                surface = toComposeColor(background),
                onSurface = toComposeColor(onSurface),
                surfaceVariant = toComposeColor(surfaceHighest),
                onSurfaceVariant = toComposeColor(onSurfaceVariant),
                surfaceContainerLowest = Color.White,
                surfaceContainerLow = toComposeColor(surfaceLow),
                surfaceContainer = toComposeColor(surface),
                surfaceContainerHigh = toComposeColor(surfaceHigh),
                surfaceContainerHighest = toComposeColor(surfaceHighest),
                outline = toComposeColor(outline),
                outlineVariant = toComposeColor(outlineVariant),
            )
        }
    }
}

internal fun resolveThemeAccentPair(settings: ThemeAccentSettings): ThemeAccentHexPair {
    return when (settings.mode) {
        ThemeAccentMode.Preset, ThemeAccentMode.System -> {
            val preset = ThemeAccentPresets.find { it.id == settings.presetId } ?: ThemeAccentPresets.first()
            ThemeAccentHexPair(preset.lightHex, preset.darkHex)
        }
        ThemeAccentMode.Custom -> {
            if (settings.customAutoPair) {
                if (settings.customAnchor == ThemeAccentAnchor.Dark) {
                    val dark = ThemeAccentColorMath.normalizeHex(settings.customDarkHex) ?: DefaultThemeAccentDarkHex
                    val light = ThemeAccentColorMath.deriveCounterpartHex(dark, targetDark = false) ?: DefaultThemeAccentLightHex
                    ThemeAccentHexPair(light, dark)
                } else {
                    val light = ThemeAccentColorMath.normalizeHex(settings.customLightHex) ?: DefaultThemeAccentLightHex
                    val dark = ThemeAccentColorMath.deriveCounterpartHex(light, targetDark = true) ?: DefaultThemeAccentDarkHex
                    ThemeAccentHexPair(light, dark)
                }
            } else {
                ThemeAccentHexPair(
                    ThemeAccentColorMath.normalizeHex(settings.customLightHex) ?: DefaultThemeAccentLightHex,
                    ThemeAccentColorMath.normalizeHex(settings.customDarkHex) ?: DefaultThemeAccentDarkHex,
                )
            }
        }
    }
}

internal fun resolveThemeAccentLabel(settings: ThemeAccentSettings): String = when (settings.mode) {
    ThemeAccentMode.System -> "系统取色"
    ThemeAccentMode.Custom -> "自定义"
    ThemeAccentMode.Preset -> ThemeAccentPresets.find { it.id == settings.presetId }?.label ?: "暖碳石墨"
}

internal fun readThemeAccentSettings(prefs: SharedPreferences): ThemeAccentSettings {
    val mode = ThemeAccentMode.entries.find { it.name == prefs.getString("themeAccentMode", null) }
        ?: ThemeAccentMode.Preset
    val presetId = prefs.getString("themeAccentPreset", "default")
        ?.takeIf { id -> ThemeAccentPresets.any { it.id == id } }
        ?: "default"
    val customLight = ThemeAccentColorMath.normalizeHex(prefs.getString("themeAccentCustomLight", null))
        ?: DefaultThemeAccentLightHex
    val customDark = ThemeAccentColorMath.normalizeHex(prefs.getString("themeAccentCustomDark", null))
        ?: DefaultThemeAccentDarkHex
    val customAutoPair = prefs.getBoolean("themeAccentCustomAutoPair", true)
    val customAnchor = ThemeAccentAnchor.entries.find { it.name == prefs.getString("themeAccentCustomAnchor", null) }
        ?: ThemeAccentAnchor.Light
    return ThemeAccentSettings(
        mode = mode,
        presetId = presetId,
        customLightHex = customLight,
        customDarkHex = customDark,
        customAutoPair = customAutoPair,
        customAnchor = customAnchor,
    )
}

internal fun writeThemeAccentSettings(prefs: SharedPreferences, settings: ThemeAccentSettings) {
    prefs.edit {
        putString("themeAccentMode", settings.mode.name)
        putString("themeAccentPreset", settings.presetId)
        putString("themeAccentCustomLight", ThemeAccentColorMath.normalizeHex(settings.customLightHex) ?: DefaultThemeAccentLightHex)
        putString("themeAccentCustomDark", ThemeAccentColorMath.normalizeHex(settings.customDarkHex) ?: DefaultThemeAccentDarkHex)
        putBoolean("themeAccentCustomAutoPair", settings.customAutoPair)
        putString("themeAccentCustomAnchor", settings.customAnchor.name)
    }
}

internal fun resolveAppColorScheme(
    context: Context,
    settings: ThemeAccentSettings,
    dark: Boolean,
): ColorScheme {
    if (settings.mode == ThemeAccentMode.System && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        return if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    }
    return ThemeAccentColorMath.buildColorScheme(resolveThemeAccentPair(settings), dark)
}

internal fun resolveAppAccentArgb(context: Context, dark: Boolean = false): Int {
    val prefs = context.getSharedPreferences("pocket-display", Context.MODE_PRIVATE)
    val settings = readThemeAccentSettings(prefs)
    if (settings.mode == ThemeAccentMode.System && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        return runCatching { context.getColor(android.R.color.system_accent1_500) }
            .getOrDefault(ThemeAccentColorMath.toArgbInt(DefaultThemeAccentLightHex))
    }
    val pair = resolveThemeAccentPair(settings)
    return ThemeAccentColorMath.toArgbInt(if (dark) pair.darkHex else pair.lightHex)
}

@Composable
private fun SplitAccentDot(
    lightColor: Color,
    darkColor: Color,
    selected: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(28.dp)
            .clip(CircleShape)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.matchParentSize()) {
            drawRect(color = lightColor)
            val path = Path().apply {
                moveTo(size.width, 0f)
                lineTo(size.width, size.height)
                lineTo(0f, size.height)
                close()
            }
            drawPath(path, color = darkColor)
        }
        if (selected) {
            Box(
                modifier = Modifier
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = "已选择",
                    modifier = Modifier.size(11.dp),
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@Composable
private fun ThemeAccentSwatchChip(
    modifier: Modifier = Modifier,
    label: String,
    subtitle: String,
    lightColor: Color,
    darkColor: Color,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = containerColor,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            SplitAccentDot(lightColor = lightColor, darkColor = darkColor, selected = selected)
            Column {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun AccentHexEditor(
    title: String,
    hex: String,
    onHexChange: (String) -> Unit,
    onAutoDerive: (() -> Unit)? = null,
    autoDeriveLabel: String? = null,
) {
    val focusManager = LocalFocusManager.current
    val hsl = remember(hex) { ThemeAccentColorMath.rgbToHsl(hex) }
    var draft by remember(hex) { mutableStateOf(hex) }
    LaunchedEffect(hex) { draft = hex }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(ThemeAccentColorMath.toComposeColor(hex))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
                )
                Text(title, style = MaterialTheme.typography.labelLarge)
            }
            if (onAutoDerive != null && autoDeriveLabel != null) {
                TextButton(onClick = onAutoDerive) {
                    Text(autoDeriveLabel, style = MaterialTheme.typography.labelMedium)
                }
            }
        }

        // Hue rainbow slider
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("色相", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("${hsl.h.roundToInt()}°", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.horizontalGradient(
                            listOf(
                                Color(0xFFFF3B30),
                                Color(0xFFFFCC00),
                                Color(0xFF34C759),
                                Color(0xFF00C7BE),
                                Color(0xFF007AFF),
                                Color(0xFFAF52DE),
                                Color(0xFFFF3B30),
                            )
                        )
                    ),
            )
            Slider(
                value = hsl.h,
                valueRange = 0f..360f,
                onValueChange = { nextH ->
                    onHexChange(ThemeAccentColorMath.hslToHex(nextH, max(hsl.s, 0.12f), hsl.l))
                },
            )
        }

        // Saturation & Lightness sliders
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("饱和度", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("${(hsl.s * 100f).roundToInt()}%", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                }
                Slider(
                    value = hsl.s,
                    valueRange = 0f..1f,
                    onValueChange = { nextS ->
                        onHexChange(ThemeAccentColorMath.hslToHex(hsl.h, nextS, hsl.l))
                    },
                )
            }
            Column(Modifier.weight(1f)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("明度", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("${(hsl.l * 100f).roundToInt()}%", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                }
                Slider(
                    value = hsl.l,
                    valueRange = 0.08f..0.95f,
                    onValueChange = { nextL ->
                        onHexChange(ThemeAccentColorMath.hslToHex(hsl.h, hsl.s, nextL))
                    },
                )
            }
        }

        OutlinedTextField(
            value = draft,
            onValueChange = { input ->
                val clean = input.take(7)
                draft = clean
                val valid = ThemeAccentColorMath.normalizeHex(clean)
                if (valid != null && (clean.trim().length == 7 || (clean.trim().length == 6 && !clean.trim().startsWith("#")))) {
                    onHexChange(valid)
                }
            },
            label = { Text("HEX 色值") },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = {
                val valid = ThemeAccentColorMath.normalizeHex(draft)
                if (valid != null) onHexChange(valid) else draft = hex
                focusManager.clearFocus()
            }),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
internal fun ThemeAccentSettingsCard(model: PocketViewModel) {
    val settings = model.themeAccent
    val supportsDynamic = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val resolvedPair = remember(settings) { resolveThemeAccentPair(settings) }
    val lightPreview = remember(resolvedPair) { ThemeAccentColorMath.buildColorScheme(resolvedPair, dark = false) }
    val darkPreview = remember(resolvedPair) { ThemeAccentColorMath.buildColorScheme(resolvedPair, dark = true) }
    val isDefault = settings.mode == ThemeAccentMode.Preset && settings.presetId == "default"
    var manualEditingTarget by remember { mutableStateOf(ThemeAccentAnchor.Light) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("主题色", style = MaterialTheme.typography.titleSmall)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (!isDefault) {
                    TextButton(onClick = { model.updateThemeAccent(ThemeAccentSettings()) }) {
                        Text("恢复默认", style = MaterialTheme.typography.labelMedium)
                    }
                }
                StatusPill(
                    text = resolveThemeAccentLabel(settings),
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
        }

        val dynamicLight = if (supportsDynamic) dynamicLightColorScheme(androidx.compose.ui.platform.LocalContext.current).primary else Color.Unspecified
        val dynamicDark = if (supportsDynamic) dynamicDarkColorScheme(androidx.compose.ui.platform.LocalContext.current).primary else Color.Unspecified
        val optionCount = ThemeAccentPresets.size + 1 + if (supportsDynamic) 1 else 0
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            (0 until optionCount).chunked(2).forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    row.forEach { index ->
                        val presetIndex = index - if (supportsDynamic) 1 else 0
                        when {
                            supportsDynamic && index == 0 -> ThemeAccentSwatchChip(
                                modifier = Modifier.weight(1f),
                                label = "系统取色",
                                subtitle = "Material You",
                                lightColor = dynamicLight,
                                darkColor = dynamicDark,
                                selected = settings.mode == ThemeAccentMode.System,
                                onClick = { model.updateThemeAccent(settings.copy(mode = ThemeAccentMode.System)) },
                            )
                            presetIndex < ThemeAccentPresets.size -> {
                                val preset = ThemeAccentPresets[presetIndex]
                                ThemeAccentSwatchChip(
                                    modifier = Modifier.weight(1f),
                                    label = preset.label,
                                    subtitle = preset.source,
                                    lightColor = ThemeAccentColorMath.toComposeColor(preset.lightHex),
                                    darkColor = ThemeAccentColorMath.toComposeColor(preset.darkHex),
                                    selected = settings.mode == ThemeAccentMode.Preset && settings.presetId == preset.id,
                                    onClick = {
                                        model.updateThemeAccent(settings.copy(mode = ThemeAccentMode.Preset, presetId = preset.id))
                                    },
                                )
                            }
                            else -> ThemeAccentSwatchChip(
                                modifier = Modifier.weight(1f),
                                label = "自定义取色",
                                subtitle = "自由配色",
                                lightColor = ThemeAccentColorMath.toComposeColor(resolvedPair.lightHex),
                                darkColor = ThemeAccentColorMath.toComposeColor(resolvedPair.darkHex),
                                selected = settings.mode == ThemeAccentMode.Custom,
                                onClick = {
                                    model.updateThemeAccent(
                                        settings.copy(
                                            mode = ThemeAccentMode.Custom,
                                            customLightHex = if (settings.mode == ThemeAccentMode.Custom) settings.customLightHex else resolvedPair.lightHex,
                                            customDarkHex = if (settings.mode == ThemeAccentMode.Custom) settings.customDarkHex else resolvedPair.darkHex,
                                        )
                                    )
                                },
                            )
                        }
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }

        AnimatedVisibility(
            visible = settings.mode == ThemeAccentMode.Custom,
            enter = PocketMotion.expandReveal(),
            exit = PocketMotion.shrinkConceal(),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = settings.customAutoPair,
                        onClick = { model.updateThemeAccent(settings.copy(customAutoPair = true)) },
                        label = { Text("算法推算另一模式") },
                    )
                    FilterChip(
                        selected = !settings.customAutoPair,
                        onClick = {
                            model.updateThemeAccent(
                                settings.copy(
                                    customAutoPair = false,
                                    customLightHex = resolvedPair.lightHex,
                                    customDarkHex = resolvedPair.darkHex,
                                )
                            )
                        },
                        label = { Text("手动分别设置") },
                    )
                }

                if (settings.customAutoPair) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = settings.customAnchor == ThemeAccentAnchor.Light,
                            onClick = {
                                model.updateThemeAccent(
                                    settings.copy(
                                        customAnchor = ThemeAccentAnchor.Light,
                                        customLightHex = resolvedPair.lightHex,
                                    )
                                )
                            },
                            label = { Text("浅色基准") },
                        )
                        FilterChip(
                            selected = settings.customAnchor == ThemeAccentAnchor.Dark,
                            onClick = {
                                model.updateThemeAccent(
                                    settings.copy(
                                        customAnchor = ThemeAccentAnchor.Dark,
                                        customDarkHex = resolvedPair.darkHex,
                                    )
                                )
                            },
                            label = { Text("深色基准") },
                        )
                    }

                    val editingDark = settings.customAnchor == ThemeAccentAnchor.Dark
                    val activeHex = if (editingDark) resolvedPair.darkHex else resolvedPair.lightHex
                    val derivedHex = if (editingDark) resolvedPair.lightHex else resolvedPair.darkHex
                    AccentHexEditor(
                        title = if (editingDark) "深色模式（基准取色）" else "浅色模式（基准取色）",
                        hex = activeHex,
                        onHexChange = { nextHex ->
                            if (editingDark) {
                                val nextLight = ThemeAccentColorMath.deriveCounterpartHex(nextHex, targetDark = false)
                                    ?: settings.customLightHex
                                model.updateThemeAccent(settings.copy(customDarkHex = nextHex, customLightHex = nextLight))
                            } else {
                                val nextDark = ThemeAccentColorMath.deriveCounterpartHex(nextHex, targetDark = true)
                                    ?: settings.customDarkHex
                                model.updateThemeAccent(settings.copy(customLightHex = nextHex, customDarkHex = nextDark))
                            }
                        },
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = if (editingDark) "自动推算的浅色模式" else "自动推算的深色模式",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(18.dp)
                                    .clip(CircleShape)
                                    .background(ThemeAccentColorMath.toComposeColor(derivedHex))
                                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
                            )
                            Text(
                                text = derivedHex,
                                style = MaterialTheme.typography.labelMedium,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = manualEditingTarget == ThemeAccentAnchor.Light,
                            onClick = { manualEditingTarget = ThemeAccentAnchor.Light },
                            label = { Text("浅色 ${resolvedPair.lightHex}") },
                        )
                        FilterChip(
                            selected = manualEditingTarget == ThemeAccentAnchor.Dark,
                            onClick = { manualEditingTarget = ThemeAccentAnchor.Dark },
                            label = { Text("深色 ${resolvedPair.darkHex}") },
                        )
                    }
                    if (manualEditingTarget == ThemeAccentAnchor.Light) {
                        AccentHexEditor(
                            title = "浅色模式颜色",
                            hex = resolvedPair.lightHex,
                            onHexChange = { model.updateThemeAccent(settings.copy(customLightHex = it)) },
                            onAutoDerive = {
                                val derived = ThemeAccentColorMath.deriveCounterpartHex(resolvedPair.darkHex, targetDark = false)
                                if (derived != null) model.updateThemeAccent(settings.copy(customLightHex = derived))
                            },
                            autoDeriveLabel = "从深色推算",
                        )
                    } else {
                        AccentHexEditor(
                            title = "深色模式颜色",
                            hex = resolvedPair.darkHex,
                            onHexChange = { model.updateThemeAccent(settings.copy(customDarkHex = it)) },
                            onAutoDerive = {
                                val derived = ThemeAccentColorMath.deriveCounterpartHex(resolvedPair.lightHex, targetDark = true)
                                if (derived != null) model.updateThemeAccent(settings.copy(customDarkHex = derived))
                            },
                            autoDeriveLabel = "从浅色推算",
                        )
                    }
                }
            }
        }

        if (settings.mode != ThemeAccentMode.System) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ThemePreviewChip(
                    label = "浅色",
                    hex = resolvedPair.lightHex,
                    scheme = lightPreview,
                    modifier = Modifier.weight(1f),
                )
                ThemePreviewChip(
                    label = "深色",
                    hex = resolvedPair.darkHex,
                    scheme = darkPreview,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun ThemePreviewChip(
    label: String,
    hex: String,
    scheme: ColorScheme,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = scheme.background,
        border = BorderStroke(1.dp, scheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text(label, style = MaterialTheme.typography.labelMedium, color = scheme.onBackground, fontWeight = FontWeight.Medium)
                Text(hex, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, fontFamily = FontFamily.Monospace)
            }
            Spacer(Modifier.width(4.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(scheme.primary)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Text("按钮", style = MaterialTheme.typography.labelSmall, color = scheme.onPrimary)
            }
        }
    }
}
