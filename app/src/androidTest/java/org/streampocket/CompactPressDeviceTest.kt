// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class CompactPressDeviceTest {
    @get:Rule val ui = createComposeRule()

    @Test fun lightFaces() = checkFaces(ThemeMode.LIGHT)
    @Test fun darkFaces() = checkFaces(ThemeMode.DARK)

    private fun checkFaces(mode: ThemeMode) {
        var clicks = 0
        ui.setContent {
            PocketTheme(mode) {
                // Keep the sampled control away from the test window’s antialiased outer edge.
                Column(Modifier.background(MaterialTheme.colorScheme.surface).padding(8.dp)) {
                    RecommendationTypes("tv", 48.dp) { clicks++ }
                    AllChartsButton(DiscoverySort.DEFAULT) { clicks++ }
                    ChartStrip("tv", "热门", false, Modifier.width(270.dp)) { clicks++ }
                    FilterSelector("全部来源", { clicks++ }, Modifier.testTag("sources"))
                    GlassIconButton({ clicks++ }, Modifier.testTag("icon")) { Text("×") }
                }
            }
        }
        ui.waitForIdle()
        val controls = mapOf("recommendType:tv" to 28, "recommendType:movie" to 28,
            "recommendCategoryPicker" to 32, "quickChart:豆瓣高分" to 32, "sources" to 36, "icon" to 36)
        for ((tag, height) in controls) {
            val node = ui.onNodeWithTag(tag).assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            val idle = node.captureToImage().toPixelMap()
            node.performTouchInput { down(center) }
            ui.waitForIdle()
            ui.mainClock.advanceTimeBy(400)
            val held = node.captureToImage().toPixelMap()
            node.performTouchInput { cancel() }
            ui.waitForIdle()
            ui.mainClock.advanceTimeBy(600)
            val restored = node.captureToImage().toPixelMap()
            val margin = (idle.height - with(ui.density) { height.dp.roundToPx() }) / 2 - 1
            var changed = 0
            for (y in 0 until idle.height) for (x in 0 until idle.width) {
                if (idle[x,y] != held[x,y]) {
                    assertTrue("$tag overflow at $x,$y", y in margin until idle.height - margin)
                    changed++
                }
                if (idle[x,y] != restored[x,y]) fail("$tag cancellation left a mark at $x,$y")
            }
            assertTrue("$tag needs visible feedback", changed > idle.width)
        }
        assertEquals(0, clicks)
        ui.onNodeWithTag("recommendType:movie").performTouchInput { click(topCenter.copy(y = 2f)) }
        ui.onNodeWithTag("recommendCategoryPicker").performTouchInput { click(topCenter.copy(y = 2f)) }
        ui.runOnIdle { assertEquals(2, clicks) }
    }
}
