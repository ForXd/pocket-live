// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import android.animation.ValueAnimator
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.math.abs
import kotlin.math.roundToInt

class LaunchArtworkDeviceTest {
    @get:Rule val ui = createComposeRule()

    @Test fun portraitLightWavesRevealTheReadyPage() = verifyLaunch(9f / 16f)

    @Test fun landscapeLightWavesRevealTheReadyPage() = verifyLaunch(16f / 9f)

    private fun verifyLaunch(aspect: Float) {
        val destination = Color(0xFF24E542)
        val loading = mutableStateOf(true)
        var clicks = 0
        ui.mainClock.autoAdvance = false
        ui.setContent {
            Box(Modifier.fillMaxSize(), contentAlignment=Alignment.Center) {
                Box(Modifier.aspectRatio(aspect).background(Color.Magenta).testTag("window")) {
                    ColdLaunch(loading.value) {
                        Box(Modifier.fillMaxSize().background(destination), contentAlignment=Alignment.BottomCenter) {
                            Button(onClick={ clicks++ }) { Text("打开") }
                        }
                    }
                }
            }
        }
        val window = ui.onNodeWithTag("window")
        val artwork = ui.onNodeWithTag("coldLaunch")
        ui.onNodeWithContentDescription("正在打开口袋片源").assertExists()
        assertEquals(window.getUnclippedBoundsInRoot(), artwork.getUnclippedBoundsInRoot())
        ui.onNodeWithText("打开").assertDoesNotExist()
        val initial = artwork.captureToImage()
        val first = initial.toPixelMap()
        assertEquals(aspect, first.width.toFloat() / first.height, .02f)
        assertPocketMark(first)
        val capture = aspect < 1f && InstrumentationRegistry.getArguments().getString("captureLaunch") == "true"
        val later = if (capture) {
            val files = InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null)
            val dir = File(requireNotNull(files), "launch-preview").apply { mkdirs() }
            savePreviewFrame(dir, 0, initial)
            var comparison = initial
            for (ms in 150..1200 step 150) {
                ui.mainClock.advanceTimeBy(150, ignoreFrameDuration=true)
                val image = artwork.captureToImage()
                savePreviewFrame(dir, ms, image)
                if (ms == 600) comparison = image
            }
            comparison.toPixelMap()
        } else {
            ui.mainClock.advanceTimeBy(600)
            artwork.captureToImage().toPixelMap()
        }
        val motion = ValueAnimator.areAnimatorsEnabled()
        assertPocketMark(later)
        assertWaveField(later)
        assertMotion(first, later, motion)
        ui.mainClock.advanceTimeBy(2_500)
        val waiting = artwork.captureToImage().toPixelMap()
        ui.mainClock.advanceTimeBy(400)
        val stillWaiting = artwork.captureToImage().toPixelMap()
        assertMotion(waiting, stillWaiting, motion)
        ui.onNodeWithText("打开").assertDoesNotExist()

        ui.runOnIdle { loading.value = false }
        ui.mainClock.advanceTimeByFrame()
        if (motion) {
            ui.mainClock.advanceTimeBy(260)
            val reveal = window.captureToImage().toPixelMap()
            val bottom = destinationFraction(reveal, destination, .82f, .93f)
            val top = destinationFraction(reveal, destination, .06f, .17f)
            assertTrue("The lower edge should reveal the destination first: bottom=$bottom, top=$top",
                bottom > .70f && top < .25f)
        } else {
            artwork.assertDoesNotExist()
        }
        ui.onNodeWithText("打开").performTouchInput { click() }
        ui.runOnIdle { assertEquals(1, clicks) }
        ui.mainClock.advanceTimeBy(650)
        artwork.assertDoesNotExist()
        assertTrue(destinationFraction(window.captureToImage().toPixelMap(), destination, .05f, .95f) > .98f)
    }

    private fun assertMotion(first: PixelMap, next: PixelMap, motion: Boolean) {
        val difference = meanColorDifference(first, next)
        if (motion) {
            assertTrue("The light waves should keep moving throughout the wait: $difference", difference > .001f)
        } else {
            assertEquals("Reduced motion holds the first frame", 0f, difference, 0f)
        }
    }

    // Sample away from the button so the same comparison works for both orientations.
    private fun destinationFraction(frame: PixelMap, expected: Color, minY: Float, maxY: Float): Float {
        var matches = 0
        var samples = 0
        for (y in (frame.height * minY).toInt() until (frame.height * maxY).toInt() step 3) {
            for (x in (frame.width * .04f).toInt() until (frame.width * .96f).toInt() step 3) {
                if (x in (frame.width * .30f).toInt()..(frame.width * .70f).toInt()) continue
                val pixel = frame[x, y]
                if (abs(pixel.red - expected.red) < .05f && abs(pixel.green - expected.green) < .05f &&
                    abs(pixel.blue - expected.blue) < .05f) matches++
                samples++
            }
        }
        return matches.toFloat() / samples
    }

    private fun savePreviewFrame(dir: File, ms: Int, image: ImageBitmap) {
        val bitmap = image.asAndroidBitmap()
        val width = minOf(400, bitmap.width)
        val height = (bitmap.height * (width.toFloat() / bitmap.width)).roundToInt()
        val frame = Bitmap.createScaledBitmap(bitmap, width, height, true)
        try {
            val name = "launch-" + ms.toString().padStart(4, '0') + ".png"
            File(dir, name).outputStream().use {
                check(frame.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally { if (frame !== bitmap) frame.recycle() }
    }

    private fun assertPocketMark(pixels: PixelMap) {
        val side = minOf(with(ui.density) { 192.dp.toPx() }, minOf(pixels.width, pixels.height) * .68f)
        val cx = pixels.width / 2
        val cy = pixels.height / 2
        val left = pixels[cx - (.14f * side).roundToInt(), cy]
        assertTrue("Pearl pocket must be centred", minOf(left.red, left.green, left.blue) > .78f)
        val cutout = pixels[cx, cy]
        assertTrue("Play aperture must stay dark", maxOf(cutout.red, cutout.green, cutout.blue) < .21f)
    }

    private fun assertWaveField(pixels: PixelMap) {
        var darkest = 1f
        var brightest = 0f
        var left = pixels.width
        var right = -1
        var lit = 0
        var blueLeft = 0
        var blueRight = 0
        var samples = 0
        for (y in 0 until pixels.height step 4) {
            for (x in 0 until pixels.width step 4) {
                val color = pixels[x, y]
                assertTrue("The magenta test window is visible at ($x, $y)",
                    !(color.red > .99f && color.green < .01f && color.blue > .99f))
                val high = maxOf(color.red, color.green, color.blue)
                brightest = maxOf(brightest, high)
                darkest = minOf(darkest, high)
                if (color.blue - color.red > .12f && color.blue > color.green) {
                    if (x < pixels.width * .34f) blueLeft++
                    if (x > pixels.width * .66f) blueRight++
                }
                if (high > .25f) {
                    left = minOf(left, x)
                    right = maxOf(right, x)
                    lit++
                }
                samples++
            }
        }
        assertTrue("Blue reflections on both sides: $blueLeft / $blueRight of $samples",
            blueLeft > samples * .004f && blueRight > samples * .004f)
        assertTrue("The reflections should span the screen: $left..$right of ${pixels.width}",
            right - left > pixels.width * .65f)
        assertTrue("Too little reflected light: $lit of $samples", lit > samples * .035f)
        assertTrue("The waves should be distinct from the dark background", brightest - darkest > .18f)
    }

    private fun meanColorDifference(a: PixelMap, b: PixelMap): Float {
        assertEquals(a.width, b.width)
        assertEquals(a.height, b.height)
        var error = 0f
        var samples = 0
        for (y in 0 until a.height step 4) {
            for (x in 0 until a.width step 4) {
                val first = a[x,y]
                val second = b[x,y]
                error += abs(first.red-second.red) + abs(first.green-second.green) + abs(first.blue-second.blue)
                samples++
            }
        }
        return error / (3 * samples)
    }
}
