// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import android.animation.ValueAnimator
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class SourceTrialFeedbackDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun onlyVerifiedSourcesUseReadableGreenInBothThemes() {
        val video = Video(Source("片库", "https://fixture.test/api"), "1", "星河漫游")
        var mode by mutableStateOf(ThemeMode.LIGHT)
        var status by mutableStateOf(ProbeStatus.UNCHECKED)
        ui.runOnUiThread {
            ui.activity.setContent {
                PocketTheme(mode) {
                    Surface(Modifier.fillMaxWidth().safeDrawingPadding()) {
                        SourceChoices(listOf(video), null, mapOf(video.probeKey() to status), emptyMap(),
                            choose = {}, searchResults = true, allowUncheckedDetails = true)
                    }
                }
            }
        }
        val badge = ui.onNodeWithTag("probe:1", useUnmergedTree = true)
        for (theme in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
            for (trial in ProbeStatus.entries) {
                ui.runOnIdle { mode = theme; status = trial }
                badge.assertTextEquals(if (trial == ProbeStatus.UNCHECKED) "未试播" else trial.label)
                val pixels = badge.captureToImage().toPixelMap()
                val background = pixels[0, 0].luminance()
                var verifiedPixels = 0
                for (y in 0 until pixels.height) for (x in 0 until pixels.width) {
                    val ink = pixels[x, y]
                    if (ink.green - ink.red < .15f || ink.green - ink.blue < .08f) continue
                    val luma = ink.luminance()
                    if ((maxOf(background, luma) + .05f) / (minOf(background, luma) + .05f) >= 4.5f) verifiedPixels++
                }
                if (trial == ProbeStatus.READY) assertTrue("$theme needs legible green success text", verifiedPixels > 5)
                else assertEquals("$theme $trial must not suggest success", 0, verifiedPixels)
            }
        }
    }

    @Test fun confirmationFadesOnceAndKeepsSourceInPlace() {
        val video = Video(Source("星河片库", "https://fixture.test/api"), "1", "星河漫游")
        val key = video.probeKey()
        var status by mutableStateOf(ProbeStatus.CHECKING)
        var expanded by mutableStateOf(true)
        var fresh by mutableStateOf(true)
        var chosen: Video? = null
        ui.runOnUiThread {
            ui.activity.setContent {
                PocketTheme {
                    Surface {
                        Box(Modifier.fillMaxWidth().safeDrawingPadding()) {
                            if (expanded) SourceChoices(listOf(video), null, mapOf(key to status), emptyMap(),
                                choose = { chosen = it }, searchResults = true, freshSearchTrials = if (fresh) setOf(key) else emptySet(),
                                playbackLabel={ _, _ -> if(status==ProbeStatus.READY) "继续第3集" else null },
                                playbackInfo={ if(status==ProbeStatus.READY) "已看到 01:12 · 高清线路" else null })
                        }
                    }
                }
            }
        }
        val source = ui.onNodeWithTag("sourceChoice:${video.source.key}:1")
        val badge = ui.onNodeWithTag("probe:1", useUnmergedTree=true)
        fun image() = source.captureToImage().asAndroidBitmap()
        fun textBounds() = ui.onNodeWithText(video.source.name, useUnmergedTree=true).getUnclippedBoundsInRoot()
        val before = textBounds()
        val touchBounds = source.assertIsNotEnabled().getUnclippedBoundsInRoot()
        badge.assertTextEquals("试播中")

        ui.mainClock.autoAdvance = false
        try {
            ui.runOnUiThread { status = ProbeStatus.READY }
            ui.mainClock.advanceTimeBy(64)
            val midway = image()
            source.assertIsEnabled()
            badge.assertTextEquals("可播放")
            ui.mainClock.advanceTimeBy(192)
            val complete = image()
            if (ValueAnimator.areAnimatorsEnabled()) {
                assertFalse("Live success changes pixels during the confirmation", midway.sameAs(complete))
            } else {
                assertTrue("Disabled motion shows the final badge immediately", midway.sameAs(complete))
            }
            assertEquals(touchBounds, source.getUnclippedBoundsInRoot())
            assertEquals(before, textBounds())
            captureUi(ui, "search-source-confirmed")
            ui.runOnUiThread { expanded = false }
            ui.mainClock.advanceTimeByFrame()
            source.assertDoesNotExist()
            ui.runOnUiThread { expanded = true }
            ui.mainClock.advanceTimeByFrame()
            assertTrue("Restored rows are already fully visible", image().sameAs(complete))
            ui.runOnUiThread { status = ProbeStatus.CHECKING; fresh = false }
            ui.mainClock.advanceTimeBy(64)
            ui.runOnUiThread { status = ProbeStatus.READY }
            ui.mainClock.advanceTimeByFrame()
            assertTrue("Ready data from cache skips the confirmation", image().sameAs(complete))
            source.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            assertEquals(video, chosen)
        } finally {
            ui.mainClock.autoAdvance = true
        }
    }
}
