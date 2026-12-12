// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test

@androidx.annotation.OptIn(markerClass=[androidx.media3.common.util.UnstableApi::class])
class GestureFeedbackDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun levelPersistsUntilReleaseAndCanBeCancelledOrReplaced() {
        val state = mutableStateOf<PlayerGestureHint?>(null)
        ui.setContent {
            CompositionLocalProvider(LocalAccessibilityManager provides null) {
                Box(Modifier.fillMaxSize()) { GestureHintOverlay(state, Modifier) }
            }
        }
        val view = ui.runOnIdle {
            GesturePlayerView(ui.activity).apply {
                layout(0, 0, 1000, 600)
                verticalGesturesEnabled = true
                adjustVertical = { "亮度 100%" }
                bindGestureHints(state) {}
            }
        }
        var start = SystemClock.uptimeMillis()
        fun event(action: Int, elapsed: Long, y: Float) = ui.runOnIdle {
            if (action == MotionEvent.ACTION_DOWN) start += 2000
            val event = MotionEvent.obtain(start, start + elapsed, action, 120f, y, 0)
            try { view.dispatchTouchEvent(event) } finally { event.recycle() }
        }
        val level = ui.onNodeWithText("亮度 100%")
        ui.mainClock.autoAdvance = false
        try {
            event(MotionEvent.ACTION_DOWN, 0, 400f)
            event(MotionEvent.ACTION_MOVE, 50, 120f)
            ui.mainClock.advanceTimeBy(1600)
            level.assertIsDisplayed()
            event(MotionEvent.ACTION_UP, 1650, 120f)
            ui.mainClock.advanceTimeBy(800)
            level.assertIsDisplayed()
            ui.mainClock.advanceTimeBy(600)
            level.assertDoesNotExist()

            event(MotionEvent.ACTION_DOWN, 0, 400f)
            event(MotionEvent.ACTION_MOVE, 50, 120f)
            ui.mainClock.advanceTimeByFrame()
            level.assertIsDisplayed()
            event(MotionEvent.ACTION_CANCEL, 100, 120f)
            ui.mainClock.advanceTimeByFrame()
            level.assertDoesNotExist()

            repeat(2) {
                ui.runOnIdle { view.feedback("快进 10 秒") }
                ui.mainClock.advanceTimeBy(780)
                ui.onNodeWithText("快进 10 秒").assertIsDisplayed()
            }
            ui.mainClock.advanceTimeBy(600)
            ui.onNodeWithText("快进 10 秒").assertDoesNotExist()
        } finally {
            ui.runOnIdle { view.cancelGestures() }
            ui.mainClock.autoAdvance = true
        }
    }
}
