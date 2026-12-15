// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SwitchAppearanceDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun searchHistoryUsesAccentOnlyWhenEnabledInDayMode() {
        verifySwitch(ThemeMode.LIGHT, AccentChoice().pair.dayAction, Color.White, Color(0xffe0e3ea), Color(0xff747987))
    }

    @Test fun searchHistoryUsesAccentOnlyWhenEnabledInNightMode() {
        verifySwitch(ThemeMode.DARK, AccentChoice().pair.night, NightColors.onPrimary, Color(0xff33353c), Color(0xff9499a6))
    }

    private fun verifySwitch(mode: ThemeMode, active: Color, thumb: Color, inactive: Color, outline: Color) {
        ui.runOnUiThread {
            ui.activity.setContent {
                PocketTheme(mode) {
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        var enabled by remember { mutableStateOf(true) }
                        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Surface { SettingSwitch("搜索历史", "在本机保留搜索词", enabled) { enabled = it } }
                        }
                    }
                }
            }
        }
        val row = ui.onNodeWithText("搜索历史")
        fun assertCenters(left: Color, right: Color) {
            ui.waitForIdle()
            val image = row.captureToImage().toPixelMap()
            // Sample the two thumb positions on the 52dp track, away from antialiased edges.
            fun center(fromEnd: Int) = image[image.width - with(ui.density) { fromEnd.dp.roundToPx() }, image.height / 2]
            val start = center(36)
            val end = center(16)
            assertPixel("Start of the track", left, start)
            assertPixel("End of the track", right, end)
            val lighter = maxOf(start.luminance(), end.luminance())
            val darker = minOf(start.luminance(), end.luminance())
            assertTrue("Thumb and track should have 3:1 contrast", (lighter + .05f) / (darker + .05f) >= 3f)
        }
        row.assertIsOn()
        assertCenters(active, thumb)
        // The row's native touch ripple uses the device clock and tints both samples.
        // Invoke the same toggle action without pressing while checking the resting colors.
        row.performSemanticsAction(SemanticsActions.OnClick).assertIsOff()
        ui.mainClock.advanceTimeBy(750L)
        assertCenters(outline, inactive)
        row.performClick().assertIsOn()
    }

    private fun assertPixel(label: String, expected: Color, actual: Color) {
        val message = "$label: expected %08x, sampled %08x".format(expected.toArgb(), actual.toArgb())
        assertEquals(message, expected.green, actual.green, 3.1f / 255f)
        assertEquals(message, expected.blue, actual.blue, 3.1f / 255f)
        assertEquals(message, expected.red, actual.red, 3.1f / 255f)
        assertEquals(message, 1f, actual.alpha, 0f)
    }
}
