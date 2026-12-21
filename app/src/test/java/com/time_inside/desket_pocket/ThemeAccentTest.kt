package com.time_inside.desket_pocket

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeAccentTest {
    @Test
    fun defaultPresetMatchesUnifiedDesketIndigo() {
        val pair = resolveThemeAccentPair(ThemeAccentSettings())
        assertEquals("#4849CD", pair.lightHex)
        assertEquals("#A6ACFF", pair.darkHex)
    }

    @Test
    fun allPresetsProduceReadableLightAndDarkSchemes() {
        for (preset in ThemeAccentPresets) {
            val pair = ThemeAccentHexPair(preset.lightHex, preset.darkHex)
            val light = ThemeAccentColorMath.buildColorScheme(pair, dark = false)
            val dark = ThemeAccentColorMath.buildColorScheme(pair, dark = true)
            assertTrue(
                "Preset ${preset.id} light primary contrast too low",
                ThemeAccentColorMath.contrastRatio(
                    ThemeAccentColorMath.Rgb(light.primary.red.toDouble(), light.primary.green.toDouble(), light.primary.blue.toDouble()),
                    ThemeAccentColorMath.Rgb(light.background.red.toDouble(), light.background.green.toDouble(), light.background.blue.toDouble()),
                ) >= 4.5,
            )
            assertTrue(
                "Preset ${preset.id} dark primary contrast too low",
                ThemeAccentColorMath.contrastRatio(
                    ThemeAccentColorMath.Rgb(dark.primary.red.toDouble(), dark.primary.green.toDouble(), dark.primary.blue.toDouble()),
                    ThemeAccentColorMath.Rgb(dark.background.red.toDouble(), dark.background.green.toDouble(), dark.background.blue.toDouble()),
                ) >= 4.5,
            )
        }
    }

    @Test
    fun counterpartDerivationProducesReadableOppositeColors() {
        val seeds = listOf("#4849CD", "#A6ACFF", "#2563EB", "#E11D48", "#18181B", "#FAFAFA", "#FFCC00", "#00FF88")
        for (seed in seeds) {
            val dark = ThemeAccentColorMath.deriveCounterpartHex(seed, targetDark = true)
            val light = ThemeAccentColorMath.deriveCounterpartHex(seed, targetDark = false)
            assertNotNull(dark)
            assertNotNull(light)
            assertTrue(
                "Derived dark $dark from $seed contrast too low",
                ThemeAccentColorMath.contrastRatio(
                    ThemeAccentColorMath.parseRgb(dark!!),
                    ThemeAccentColorMath.parseRgb("#121318"),
                ) >= 4.5,
            )
            assertTrue(
                "Derived light $light from $seed contrast too low",
                ThemeAccentColorMath.contrastRatio(
                    ThemeAccentColorMath.parseRgb(light!!),
                    ThemeAccentColorMath.parseRgb("#FFFFFF"),
                ) >= 4.5,
            )
        }
        assertNull(ThemeAccentColorMath.deriveCounterpartHex("not-a-hex", targetDark = true))
    }

    @Test
    fun autoPairAndManualPairResolveExpectedHexes() {
        val autoLightAnchor = ThemeAccentSettings(
            mode = ThemeAccentMode.Custom,
            customLightHex = "#E11D48",
            customAutoPair = true,
            customAnchor = ThemeAccentAnchor.Light,
        )
        val autoPair = resolveThemeAccentPair(autoLightAnchor)
        assertEquals("#E11D48", autoPair.lightHex)
        assertEquals(ThemeAccentColorMath.deriveCounterpartHex("#E11D48", targetDark = true), autoPair.darkHex)

        val manual = ThemeAccentSettings(
            mode = ThemeAccentMode.Custom,
            customLightHex = "#0369A1",
            customDarkHex = "#FBBF24",
            customAutoPair = false,
        )
        val manualPair = resolveThemeAccentPair(manual)
        assertEquals("#0369A1", manualPair.lightHex)
        assertEquals("#FBBF24", manualPair.darkHex)
    }
}
