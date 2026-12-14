// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.math.abs

/** Inspect the painted row. A bare vector can still acquire a tinted surface from its parent. */
class PreferenceIconDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun dayIconsSitDirectlyOnTheCard() = checkIcons(ThemeMode.LIGHT)
    @Test fun nightIconsSitDirectlyOnTheCard() = checkIcons(ThemeMode.DARK)

    private fun checkIcons(mode: ThemeMode) {
        val scheme = if (mode == ThemeMode.DARK) NightColors else DayColors
        ui.runOnUiThread {
            val model = ViewModelProvider(ui.activity)[AppModel::class.java]
            ui.activity.setContent {
                PocketTheme(mode) {
                    Surface(Modifier.fillMaxSize().safeDrawingPadding(), color = scheme.background) {
                        Column {
                            GlassIconButton({}, Modifier.testTag("searchTool"), colors = accentButtonColors()) {
                                Icon(painterResource(R.drawable.ic_search), "搜索")
                            }
                            SettingsScreen(UiState(), model, null, {}, {}, {})
                        }
                    }
                }
            }
        }

        val tool = ui.onNodeWithTag("searchTool").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        // A hardware Tab key can leave Android in keyboard navigation mode. Park focus
        // on a different control so the intentional focus highlight is outside the sample.
        ui.onNodeWithTag("themeChoice:LIGHT").performSemanticsAction(SemanticsActions.RequestFocus)
        verifyGlyph(tool.assertIsNotFocused(), 24, scheme.background)
        val enlarged = ui.density.fontScale > 1.3f
        for ((tag, title) in listOf("settingsUpdates" to "应用更新",
            "settingsNetwork" to "播放与网络", "settingsStorage" to "存储与缓存", "settingsSourceRules" to "来源广告规则")) {
            ui.onNodeWithTag("settingsList").performScrollToNode(hasTestTag(tag))
            val row = ui.onNodeWithTag(tag).performScrollTo().assertIsDisplayed().assertHasClickAction().assertHeightIsAtLeast(48.dp)
            val titleBounds = ui.onNodeWithText(title, useUnmergedTree = true).getUnclippedBoundsInRoot()
            val indent = titleBounds.left - row.getUnclippedBoundsInRoot().left
            assertEquals("$title text inset", if (enlarged) 16f else 58f, indent.value, 1f)
            if (!enlarged) verifyGlyph(row, 29, scheme.surfaceContainerLow)
        }
    }

    private fun verifyGlyph(node: SemanticsNodeInteraction, centerDp: Int, background: Color) {
        val pixels = node.captureToImage().toPixelMap()
        val cx = with(ui.density) { centerDp.dp.roundToPx() }
        val cy = pixels.height / 2
        val radius = with(ui.density) { 13.dp.roundToPx() }
        var ink = 0
        var clear = 0
        for (y in cy - radius until cy + radius) for (x in cx - radius until cx + radius) {
            val c = pixels[x, y]
            if (maxOf(abs(c.red - background.red), abs(c.green - background.green), abs(c.blue - background.blue)) < .015f) clear++
            if (c.blue - c.red > .20f && c.blue > c.green) {
                val a = c.luminance()
                val b = background.luminance()
                if ((maxOf(a, b) + .05f) / (minOf(a, b) + .05f) >= 3f) ink++
            }
        }
        val area = 4 * radius * radius
        assertTrue("Expected a legible blue glyph, got $ink / $area pixels", ink > area * .05f)
        assertTrue("Expected open space, got $clear / $area pixels of the surrounding surface", clear > area * .45f)
    }
}
