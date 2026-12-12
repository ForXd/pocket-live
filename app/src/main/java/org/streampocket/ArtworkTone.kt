// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Only accessed on the UI thread. Do not extend the lifetime of a bitmap evicted by PosterStore.
private val sampledTones = java.util.WeakHashMap<Bitmap, SampledTone>()
private class SampledTone(val generation: Int, val color: Color?)

/** Use the image already displayed by the hero. Never decode, scale or copy a poster here. */
@Composable
internal fun rememberArtworkTone(bitmap: Bitmap?): Color? {
    if (bitmap == null || bitmap.isRecycled) return null
    val generation = bitmap.generationId
    var sample by remember(bitmap, generation) {
        mutableStateOf(sampledTones[bitmap]?.takeIf { it.generation == generation })
    }
    if (sample == null) LaunchedEffect(bitmap, generation) {
        val tone = withContext(Dispatchers.Default) {
            try {
                if (bitmap.isRecycled || bitmap.config == Bitmap.Config.HARDWARE) null
                else artworkToneArgb(bitmap.width, bitmap.height, bitmap::getPixel)?.let { Color(it) }
            } catch (_: IllegalStateException) {
                // A caller may recycle a bitmap between the guard and a pixel read.
                null
            }
        }
        if (!bitmap.isRecycled && generation == bitmap.generationId) {
            val ready = SampledTone(generation, tone)
            sampledTones[bitmap] = ready
            sample = ready
        }
    }
    return sample?.color
}

/** Integrate nearby hues without averaging opposing colours into grey. */
private class HueBand {
    var count = 0
    var weight = 0
    private var red = 0
    private var green = 0
    private var blue = 0

    fun add(r: Int, g: Int, b: Int, strength: Int) {
        count++
        weight += strength
        red += r * strength
        green += g * strength
        blue += b * strength
    }

    fun argb(): Int {
        val r = red / weight
        val g = green / weight
        val b = blue / weight
        val low = minOf(r, g, b)
        val high = maxOf(r, g, b)
        // Lift dark accents and soften neon highlights, preserving the hue.
        val floor = 92 - (high - low) / 10
        val ceiling = 172 + high / 6
        fun channel(value: Int) = floor + (value - low) * (ceiling - floor) / (high - low)
        return (0xff shl 24) or (channel(r) shl 16) or (channel(g) shl 8) or channel(b)
    }
}

// Primitive parameters and result keep the sampling loop free of boxed integers.
internal fun interface ArtworkPixels {
    operator fun get(x: Int, y: Int): Int
}

/** Sample at most 24 × 14 pixel centres in the visible 16:9 centre crop. */
internal fun artworkToneArgb(width: Int, height: Int, pixels: ArtworkPixels): Int? {
    if (width <= 0 || height <= 0) return null
    val cropWidth = minOf(width.toLong(), height * 16L / 9).toInt()
    val cropHeight = minOf(height.toLong(), width * 9L / 16).toInt().coerceAtLeast(1)
    val columns = minOf(cropWidth, 24)
    val rows = minOf(cropHeight, 14)
    val bands = Array(18) { HueBand() }
    for (row in 0 until rows) {
        val y = (height - cropHeight) / 2 + ((2L * row + 1) * cropHeight / (2 * rows)).toInt()
        for (column in 0 until columns) {
            val x = (width - cropWidth) / 2 + ((2L * column + 1) * cropWidth / (2 * columns)).toInt()
            val pixel = pixels[x, y]
            if (pixel ushr 24 < 192) continue
            val r = pixel ushr 16 and 255
            val g = pixel ushr 8 and 255
            val b = pixel and 255
            val high = maxOf(r, g, b)
            val chroma = high - minOf(r, g, b)
            if (high < 62 || chroma < 28 || chroma * 6 < high) continue
            val hue = when (high) {
                r -> (360 + (g - b) * 60 / chroma) % 360
                g -> 120 + (b - r) * 60 / chroma
                else -> 240 + (r - g) * 60 / chroma
            }
            if (hue in 52..192) continue // Exclude yellow-green through teal, including neon accents.
            // Split a sample across adjacent 20° bands, including the red wraparound.
            val band = hue / 20
            val offset = hue % 20
            val strength = 32 + minOf(chroma, 160)
            bands[band].add(r, g, b, strength * (20 - offset))
            if (offset > 0) bands[(band + 1) % bands.size].add(r, g, b, strength * offset)
        }
    }
    // A tiny logo or isolated bright speck should not tint an otherwise neutral poster.
    val minimum = (columns * rows + 31) / 32
    return bands.filter { it.count >= minimum }.maxByOrNull { it.weight }?.argb()
}
