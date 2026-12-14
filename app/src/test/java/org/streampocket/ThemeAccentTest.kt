// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class ThemeAccentTest {
    private fun contrast(a: Color, b: Color): Float {
        val x = a.luminance()
        val y = b.luminance()
        return (maxOf(x, y) + .05f) / (minOf(x, y) + .05f)
    }

    private fun checkContrast(pair: AccentPair) {
        assertTrue(contrast(pair.day, DayColors.surfaceContainerHighest) >= 3f)
        assertTrue(contrast(pair.dayAction, DayColors.surfaceContainerHighest) >= 4.5f)
        assertTrue(contrast(pair.night, NightColors.surfaceContainerHighest) >= 4.5f)
        assertTrue(contrast(pair.dayAction, Color.White) >= 4.5f)
        assertTrue(contrast(pair.night, NightColors.onPrimary) >= 4.5f)
    }

    @Test fun curatedPairsAreDistinctAndKeepNeutralSurfaces() {
        val pairs = AccentPreset.entries.map { AccentChoice(it).pair }
        assertEquals(5, pairs.toSet().size)
        assertEquals(AccentPreset.BLUE, AccentChoice().preset)
        for (pair in pairs) {
            checkContrast(pair)
            for (dark in listOf(true, false)) {
                val base = if (dark) NightColors else DayColors
                val scheme = pair.scheme(dark)
                assertEquals(base.background, scheme.background)
                assertEquals(base.surfaceContainerLow, scheme.surfaceContainerLow)
                assertEquals(base.onSurface, scheme.onSurface)
                assertEquals(base.error, scheme.error)
                assertTrue(contrast(scheme.tertiary, scheme.onTertiary) >= 4.5f)
            }
        }
    }

    @Test fun customTonesKeepHueAndContrastAcrossTheSrgbCube() {
        for (r in 0..255 step 17) for (g in 0..255 step 17) for (b in 0..255 step 17) {
            val seed = Color(r, g, b)
            val original = seed.toHsv()
            val pair = AccentPair.fromSeed(seed)
            checkContrast(pair)
            if (seed.luminance() <= .19f) assertEquals(seed, pair.day)
            val hsv = pair.night.toHsv()
            if (original.saturation > .25f) {
                val delta = abs(original.hue - hsv.hue)
                assertTrue("Hue changed for ${seed.hex()} → ${pair.night.hex()}", minOf(delta, 360f - delta) <= 2f)
            }
            assertEquals(seed.toArgb(), Color.hsv(original.hue, original.saturation, original.value).toArgb())
        }
    }

    @Test fun nearWhiteAndBlackStayLegibleWithoutChangingTheSavedSeed() {
        for (seed in listOf(Color.White, Color.Black, Color(0xfffffbef), Color(0xff07060e))) {
            val choice = AccentChoice(null, seed.toArgb())
            checkContrast(choice.pair)
            assertEquals(seed, choice.seed)
            assertTrue(choice.pair.night.luminance() > choice.pair.day.luminance())
            if (seed == Color.White || seed == Color.Black) {
                assertEquals(0f, choice.pair.night.toHsv().saturation, 0f)
            }
        }
    }
}
