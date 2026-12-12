// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import android.animation.ValueAnimator
import androidx.activity.BackEventCompat
import androidx.activity.ComponentDialog
import androidx.activity.findViewTreeOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import kotlin.math.abs

class PanelMotionDeviceTest {
    @get:Rule val ui = createComposeRule()
    private var dismissals = 0

    private fun open(placement: GlassPlacement): ComponentDialog {
        var visible by mutableStateOf(true)
        ui.setContent {
            if (visible) FrostedDialog({ dismissals++; visible = false }, placement) {
                Spacer(Modifier.height(180.dp))
            }
        }
        val root = ui.onNodeWithTag("glassDialog").fetchSemanticsNode().root as ViewRootForTest
        return ui.runOnIdle { root.view.findViewTreeOnBackPressedDispatcherOwner() as ComponentDialog }
    }

    @Test fun cancellingOrAddingAFingerRestoresTheSheetEvenBeyondThreshold() {
        val window = checkNotNull(open(GlassPlacement.BOTTOM).window)
        val handle = ui.onNodeWithTag("pickerDragHandle")
        val travel = 72f * window.context.resources.displayMetrics.density
        val dim = window.attributes.dimAmount
        for (secondFinger in listOf(false, true)) {
            handle.performTouchInput {
                down(center)
                moveBy(Offset(0f, travel))
                if (secondFinger) {
                    down(1, center)
                    up(0)
                    moveBy(1, Offset(0f, travel))
                    up(1)
                } else cancel()
            }
            handle.assertIsDisplayed()
            ui.runOnIdle {
                assertEquals(0, dismissals)
                assertEquals(0f, window.decorView.translationY, .5f)
                assertEquals(dim, window.attributes.dimAmount, .001f)
            }
        }
    }

    @Test fun sheetBackPreviewCanReverseCancelAndCommit() = checkBack(GlassPlacement.BOTTOM)
    @Test fun sidePanelBackPreviewCanReverseCancelAndCommit() = checkBack(GlassPlacement.SIDE)

    private fun checkBack(placement: GlassPlacement) {
        val dialog = open(placement)
        val dispatcher = dialog.onBackPressedDispatcher
        val window = checkNotNull(dialog.window)
        val layer = window.decorView
        val dim = window.attributes.dimAmount
        val enabled = ValueAnimator.areAnimatorsEnabled()
        fun event(progress: Float) = BackEventCompat(progress * layer.width, 0f, progress, BackEventCompat.EDGE_LEFT)
        fun checkProgress(progress: Float) {
            val fraction = if (enabled) progress else 0f
            val side = placement == GlassPlacement.SIDE
            assertEquals(if (side) layer.width * fraction else 0f, abs(layer.translationX), 1f)
            assertEquals(if (side) 0f else layer.height * fraction, layer.translationY, 1f)
            assertEquals(dim * (1f - fraction), window.attributes.dimAmount, .005f)
            assertEquals(0, dismissals)
        }
        ui.runOnIdle {
            if (!enabled) assertEquals(0, window.attributes.windowAnimations)
            dispatcher.dispatchOnBackStarted(event(0f))
            for (progress in listOf(.6f, .25f)) {
                dispatcher.dispatchOnBackProgressed(event(progress))
                checkProgress(progress)
            }
            dispatcher.dispatchOnBackCancelled()
        }
        ui.runOnIdle {
            checkProgress(0f)
            dispatcher.dispatchOnBackStarted(event(0f))
            dispatcher.dispatchOnBackProgressed(event(.5f))
            dispatcher.onBackPressed()
        }
        ui.onNodeWithTag("glassDialog").assertDoesNotExist()
        assertEquals(1, dismissals)
    }
}
