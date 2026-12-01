// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import android.animation.ValueAnimator
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LaunchArtworkDeviceTest {
    @get:Rule val ui = createComposeRule()

    @Test fun fullWindowUntilLocalDataIsReady() {
        val loading = mutableStateOf(true)
        var clicks = 0
        ui.mainClock.autoAdvance = false
        ui.setContent {
            Box(Modifier.fillMaxSize().testTag("window")) {
                ColdLaunch(loading.value) {
                    Box(Modifier.fillMaxSize(), contentAlignment=Alignment.Center) {
                        androidx.compose.material3.Button(onClick={ clicks++ }) { Text("打开") }
                    }
                }
            }
        }
        ui.onNodeWithContentDescription("正在打开口袋片源").assertExists()
        assertEquals(ui.onNodeWithTag("window").getUnclippedBoundsInRoot(), ui.onNodeWithTag("coldLaunch").getUnclippedBoundsInRoot())
        val poster = ui.onNodeWithTag("coldLaunch")
        if (ValueAnimator.areAnimatorsEnabled()) {
            val start = poster.captureToImage().toPixelMap()
            ui.mainClock.advanceTimeBy(360)
            val open = poster.captureToImage().toPixelMap()
            // A point beside the narrow system frame is covered by the stage before the
            // curtain opens. The wider landscape must actually illuminate this point.
            val x = (start.width * .3f).toInt()
            val y = start.height / 2
            assertTrue(open[x,y].red - start[x,y].red > .08f)
        }
        ui.onNodeWithText("打开").assertDoesNotExist()
        ui.runOnIdle { loading.value = false }
        ui.mainClock.advanceTimeByFrame()
        ui.onNodeWithText("打开").performTouchInput { click() }
        ui.runOnIdle { assertEquals(1, clicks) }
        ui.mainClock.advanceTimeBy(400)
        ui.onNodeWithTag("coldLaunch").assertDoesNotExist()
    }
}
