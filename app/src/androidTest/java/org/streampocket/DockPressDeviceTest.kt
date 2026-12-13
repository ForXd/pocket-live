package org.streampocket

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class DockPressDeviceTest {
    @get:Rule val ui = createComposeRule()
    private val labels = listOf("首页", "历史", "订阅", "设置")
    private val icons = listOf(R.drawable.ic_home_solid, R.drawable.ic_history, R.drawable.ic_library, R.drawable.ic_settings)

    @Test fun darkActionLightIsLocalAndResetsOnCancel() = checkActionLight(ThemeMode.DARK)
    @Test fun lightActionLightIsLocalAndResetsOnCancel() = checkActionLight(ThemeMode.LIGHT)

    private fun checkActionLight(mode: ThemeMode) {
        var clicks = 0
        ui.setContent {
            PocketTheme(mode) {
                Box(Modifier.size(76.dp).background(MaterialTheme.colorScheme.surface).testTag("region"),
                    contentAlignment = Alignment.Center) {
                    GlassIconButton(accent = true, onClick = { clicks++ }, modifier = Modifier.testTag("action")) {
                        Icon(painterResource(R.drawable.ic_search), "搜索")
                    }
                }
            }
        }
        val action = ui.onNodeWithTag("action").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        val region = ui.onNodeWithTag("region")
        val idle = region.captureToImage().toPixelMap()
        fun litPixels(): Int {
            val pixels = region.captureToImage().toPixelMap()
            var lit = 0
            for (y in 0 until pixels.height) for (x in 0 until pixels.width) {
                val c = pixels[x, y]
                val resting = idle[x, y]
                if (c.blue - c.red - (resting.blue - resting.red) > .055f) {
                    assertTrue("Accent must stay at the bottom of the pressed face",
                        y in pixels.height / 2..pixels.height * 4 / 5 &&
                        x in pixels.width / 5..pixels.width * 4 / 5)
                    lit++
                }
            }
            return lit
        }
        ui.mainClock.autoAdvance = false
        try {
            action.performTouchInput { down(center) }
            ui.mainClock.advanceTimeBy(160)
            val held = litPixels()
            if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
                assertTrue("Visible press feedback should reach the rim", held > idle.width * idle.height / 300)
            } else assertEquals(0, held)
            action.performTouchInput { cancel() }
            ui.mainClock.advanceTimeBy(400)
            assertEquals(0, clicks)
            assertEquals(0, litPixels())
            action.performTouchInput { click() }
            ui.mainClock.advanceTimeBy(420)
            assertEquals(1, clicks)
            assertEquals(0, litPixels())
        } finally {
            ui.mainClock.autoAdvance = true
        }
    }

    @Test fun spotlightLightSplitsAfterClickAndStaysOffAfterCancellation() {
        var switches = 0
        ui.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Box(Modifier.width(320.dp).background(Color(0xff111111))) {
                    SpotlightControls(0, 3) { switches++ }
                }
            }
        }
        val button = ui.onNodeWithTag("nextSpotlight").assertHeightIsAtLeast(48.dp)
        val idle = button.captureToImage().toPixelMap()
        fun lights(): Pair<Int, Int> {
            val frame = button.captureToImage().toPixelMap()
            var ice = 0
            var amber = 0
            for (y in frame.height * 2 / 3 until frame.height) for (x in 0 until frame.width) {
                val pixel = frame[x, y]
                val start = idle[x, y]
                val blueShift = (pixel.blue - pixel.red) - (start.blue - start.red)
                if (x < frame.width / 2 && blueShift > .10f) ice++
                if (x >= frame.width / 2 && blueShift < -.10f) amber++
            }
            return ice to amber
        }
        ui.mainClock.autoAdvance = false
        try {
            button.performTouchInput { down(center) }
            ui.mainClock.advanceTimeBy(130)
            button.performTouchInput { cancel() }
            ui.mainClock.advanceTimeBy(180)
            assertEquals(0, switches)
            assertEquals(0 to 0, lights())
            button.performTouchInput { click() }
            ui.mainClock.advanceTimeBy(128)
            assertEquals(1, switches)
            val (ice, amber) = lights()
            if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
                assertTrue("Cool and warm light on opposite sides: $ice / $amber", ice > 0 && amber > 0)
            } else assertEquals(0 to 0, ice to amber)
            ui.mainClock.advanceTimeBy(370)
            assertEquals(0 to 0, lights())
        } finally {
            ui.mainClock.autoAdvance = true
        }
    }

    @Test fun pressingDockDestinationChangesOnlyItsContent() {
        ui.setContent {
            MaterialTheme(colorScheme=darkColorScheme()) {
                Box(Modifier.fillMaxSize().background(Color.DarkGray),contentAlignment=Alignment.Center) {
                    var selected by remember { mutableIntStateOf(0) }
                    DockDestinations(selected, labels.size, Modifier.width(272.dp).background(Color.Black)) {
                        labels.forEachIndexed { index, label ->
                            DockDestination(selected==index, label, { selected=index }, Modifier.weight(1f).testTag("nav:$index")) {
                                Icon(painterResource(icons[index]), contentDescription=null)
                            }
                        }
                    }
                }
            }
        }
        val home = ui.onNodeWithTag("nav:0")
        val settings = ui.onNodeWithTag("nav:3")
        ui.mainClock.autoAdvance = false
        try {
            for (item in listOf(home, settings)) {
                val idle = item.captureToImage().toPixelMap()
                item.performTouchInput { down(center) }
                ui.mainClock.advanceTimeBy(240)
                val held = item.captureToImage().toPixelMap()
                val y = idle.height / 2
                for (x in listOf(idle.width / 8, idle.width * 7 / 8)) {
                    assertEquals("Press must preserve the dock background", idle[x,y], held[x,y])
                }
                val contentChanged = (idle.height / 8 until idle.height * 7 / 8).any { row ->
                    (idle.width / 3 until idle.width * 2 / 3).any { col -> idle[col,row] != held[col,row] }
                }
                assertTrue("Press must give visible feedback on the icon or label", contentChanged)
                item.performTouchInput { cancel() }
                ui.mainClock.advanceTimeByFrame()
                home.assertIsSelected()
                settings.assertIsNotSelected()
            }
        } finally {
            ui.mainClock.autoAdvance = true
        }
    }
}
