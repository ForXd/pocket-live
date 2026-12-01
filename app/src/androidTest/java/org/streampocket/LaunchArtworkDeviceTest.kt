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

    @Test fun fullWindowUntilLocalDataIsReady() = verifyPoster(9f / 16f)

    @Test fun landscapePosterFillsTheWindow() = verifyPoster(16f / 9f)

    private fun verifyPoster(aspect: Float) {
        val loading = mutableStateOf(true)
        var clicks = 0
        ui.mainClock.autoAdvance = false
        ui.setContent {
            Box(Modifier.fillMaxSize(), contentAlignment=Alignment.Center) {
                Box(Modifier.aspectRatio(aspect).background(Color.Magenta).testTag("window")) {
                    ColdLaunch(loading.value) {
                        Box(Modifier.fillMaxSize(), contentAlignment=Alignment.Center) {
                            Button(onClick={ clicks++ }) { Text("打开") }
                        }
                    }
                }
            }
        }
        val window = ui.onNodeWithTag("window")
        val poster = ui.onNodeWithTag("coldLaunch")
        ui.onNodeWithContentDescription("正在打开口袋片源").assertExists()
        assertEquals(window.getUnclippedBoundsInRoot(), poster.getUnclippedBoundsInRoot())
        ui.onNodeWithText("打开").assertDoesNotExist()
        val initial = poster.captureToImage()
        val first = initial.toPixelMap()
        assertEquals(aspect, first.width.toFloat() / first.height, .02f)
        // Each outer strip must contain artwork, including before any animated transition.
        assertShading(first, "top", 0f, 0f, 1f, .04f, .009f)
        assertShading(first, "bottom", 0f, .96f, 1f, 1f, .009f)
        assertShading(first, "left", 0f, 0f, .04f, 1f, .009f)
        assertShading(first, "right", .96f, 0f, 1f, 1f, .009f)
        assertShading(first, "interior", .12f, .12f, .88f, .88f, .10f)
        val capture = aspect < 1f && InstrumentationRegistry.getArguments().getString("captureLaunch") == "true"
        val later = if (capture) {
            val files = InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null)
            val dir = File(requireNotNull(files), "launch-preview").apply { mkdirs() }
            savePreviewFrame(dir, 0, initial)
            var comparison = initial
            for (ms in 150..1200 step 150) {
                ui.mainClock.advanceTimeBy(150, ignoreFrameDuration=true)
                val image = poster.captureToImage()
                savePreviewFrame(dir, ms, image)
                if (ms == 600) comparison = image
            }
            comparison.toPixelMap()
        } else {
            ui.mainClock.advanceTimeBy(600)
            poster.captureToImage().toPixelMap()
        }
        assertFilmColors(first)
        assertFilmColors(later)
        val motion = ValueAnimator.areAnimatorsEnabled()
        val change = meanColorDifference(first, later)
        if (motion) assertTrue("The launch artwork should change during a wait: $change", change > .001f)
        else assertEquals("Reduced motion holds the first frame", 0f, change, 0f)

        ui.mainClock.advanceTimeBy(1100)
        val settled = poster.captureToImage().toPixelMap()
        ui.mainClock.advanceTimeBy(250)
        val held = poster.captureToImage().toPixelMap()
        assertEquals("The registered frame should hold still", 0f, meanColorDifference(settled, held), 0f)
        ui.mainClock.advanceTimeBy(2500)
        val next = poster.captureToImage().toPixelMap()
        assertFilmColors(next)
        val frameDifference = meanColorDifference(settled, next)
        if (motion) assertTrue("The next film frame should enter during a longer wait", frameDifference > .025f)
        else assertEquals("Reduced motion keeps the same poster during a longer wait", 0f, frameDifference, 0f)

        ui.runOnIdle { loading.value = false }
        ui.mainClock.advanceTimeByFrame()
        if (!motion) poster.assertDoesNotExist()
        ui.onNodeWithText("打开").performTouchInput { click() }
        ui.runOnIdle { assertEquals(1, clicks) }
        ui.mainClock.advanceTimeBy(400)
        poster.assertDoesNotExist()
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

    private fun assertShading(pixels: PixelMap, region: String, left: Float, top: Float,
        right: Float, bottom: Float, minimumRange: Float) {
        var darkest = 1f
        var brightest = 0f
        for (y in (top * pixels.height).toInt() until (bottom * pixels.height).toInt() step 4) {
            for (x in (left * pixels.width).toInt() until (right * pixels.width).toInt() step 4) {
                val c = pixels[x,y]
                // A hole would expose the solid magenta test window behind the artwork.
                assertTrue("Unpainted launch $region at ($x,$y)",
                    !(c.red > .99f && c.green < .01f && c.blue > .99f))
                val level = .2126f * c.red + .7152f * c.green + .0722f * c.blue
                darkest = minOf(level, darkest)
                brightest = maxOf(level, brightest)
            }
        }
        assertTrue("Insufficient first-frame shading in $region: ${brightest-darkest}",
            brightest - darkest > minimumRange)
    }

    private fun assertFilmColors(pixels: PixelMap) {
        val vertical = pixels.height >= pixels.width
        val length = maxOf(pixels.width, pixels.height)
        val breadth = minOf(pixels.width, pixels.height)
        fun sample(along: Int, across: Int) = if (vertical) pixels[across, along] else pixels[along, across]
        var darkRail = 0
        var lightHoles = 0
        var railSamples = 0
        var blackDividerLines = 0
        var colored = 0
        var pictureSamples = 0
        for (along in 0 until length step maxOf(1, length / 200)) {
            // This line passes through the holes and the stock between them.
            val edge = sample(along, (breadth * .015f).toInt())
            val railPeak = maxOf(edge.red, edge.green, edge.blue)
            val railLow = minOf(edge.red, edge.green, edge.blue)
            assertTrue("The film rail and perforations should be neutral", railPeak - railLow < .025f)
            if (railPeak < .13f) darkRail++
            if (railLow > .55f) lightHoles++
            railSamples++

            var blackAcrossFrame = true
            for (across in (breadth * .08f).toInt() until breadth step maxOf(1, breadth / 96)) {
                val pixel = sample(along, across)
                val peak = maxOf(pixel.red, pixel.green, pixel.blue)
                val chroma = peak - minOf(pixel.red, pixel.green, pixel.blue)
                if (chroma > .08f) colored++
                if (peak > .065f || chroma > .025f) blackAcrossFrame = false
                pictureSamples++
            }
            if (blackAcrossFrame) blackDividerLines++
        }
        assertTrue("The rail should be charcoal between light perforations",
            darkRail > railSamples * .55f && lightHoles > railSamples * .08f)
        assertTrue("A neutral black divider should span the film frames", blackDividerLines > 0)
        assertTrue("Too little of the poster is visibly colored: $colored/$pictureSamples samples",
            colored > pictureSamples * .20f)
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
