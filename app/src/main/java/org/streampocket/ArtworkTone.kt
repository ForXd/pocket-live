// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Only accessed on the UI thread. Do not extend the lifetime of a bitmap evicted by PosterStore.
private val sampledTones = java.util.WeakHashMap<Bitmap, SampledTone>()
private class SampledTone(val generation: Int, val tones: ArtworkTones?)
internal data class ArtworkTones(val caption: Int?, val glow: ArtworkGlow?)
internal data class ArtworkGlow(val left: FilmHue, val right: FilmHue)
// Declaration order places cooler hues on the left when pairing two colours.
internal enum class FilmHue { BLUE, PINE, INDIGO, PLUM, CLAY, AMBER }

/** Use the image already displayed by the hero. Never decode, scale or copy a poster here. */
@Composable
internal fun rememberArtworkTones(bitmap: Bitmap?): ArtworkTones? {
    if (bitmap == null || bitmap.isRecycled) return null
    val generation = bitmap.generationId
    var sample by remember(bitmap, generation) {
        mutableStateOf(sampledTones[bitmap]?.takeIf { it.generation == generation })
    }
    if (sample == null) LaunchedEffect(bitmap, generation) {
        val tone = withContext(Dispatchers.Default) {
            try {
                if (bitmap.isRecycled || bitmap.config == Bitmap.Config.HARDWARE) null
                else sampleArtwork(bitmap.width, bitmap.height, bitmap::getPixel)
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
    return sample?.tones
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

// Recognise forest artwork separately, so the backdrop can map it to slate instead of green.
// Map hues to controlled day/night inks instead of placing raw poster colours under text.
private fun filmHue(hue: Int): FilmHue = when (hue) {
    in 17..65 -> FilmHue.AMBER
    in 66..193 -> FilmHue.PINE
    in 194..225 -> FilmHue.BLUE
    in 226..269 -> FilmHue.INDIGO
    in 270..344 -> FilmHue.PLUM
    else -> FilmHue.CLAY
}

private fun backdrop(counts: IntArray, total: Int): ArtworkGlow? {
    // Neither an isolated logo nor a few specular highlights should light the screen.
    val hues = FilmHue.entries.filter { counts[it.ordinal] * 10 >= total }
        .sortedByDescending { counts[it.ordinal] }
    val first = hues.firstOrNull() ?: return null
    val second = hues.getOrNull(1)
    if (second == null) return when (first) {
        FilmHue.BLUE, FilmHue.INDIGO -> ArtworkGlow(FilmHue.INDIGO, FilmHue.BLUE)
        FilmHue.PINE -> ArtworkGlow(FilmHue.PINE, FilmHue.BLUE)
        FilmHue.PLUM -> ArtworkGlow(FilmHue.INDIGO, FilmHue.PLUM)
        FilmHue.CLAY, FilmHue.AMBER -> ArtworkGlow(FilmHue.CLAY, FilmHue.AMBER)
    }
    // Keep cool light at the left even if the two leading colours exchange ranks on a thumbnail.
    return if (first < second) ArtworkGlow(first, second) else ArtworkGlow(second, first)
}

/** Sample at most 14 × 24 pixel centres in the visible 2:3 centre crop. */
internal fun sampleArtwork(width: Int, height: Int, pixels: ArtworkPixels): ArtworkTones {
    if (width <= 0 || height <= 0) return ArtworkTones(null, null)
    val cropWidth = minOf(width.toLong(), height * 2L / 3).toInt().coerceAtLeast(1)
    val cropHeight = minOf(height.toLong(), width * 3L / 2).toInt().coerceAtLeast(1)
    val columns = minOf(cropWidth, 14)
    val rows = minOf(cropHeight, 24)
    val counts = IntArray(FilmHue.entries.size)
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
            if (high < 31 || chroma < 13) continue
            val hue = when (high) {
                r -> (360 + (g - b) * 60 / chroma) % 360
                g -> 120 + (b - r) * 60 / chroma
                else -> 240 + (r - g) * 60 / chroma
            }
            if (hue !in 66..193 || chroma * 4 <= high * 3) counts[filmHue(hue).ordinal]++
            if (high < 62 || chroma < 28 || chroma * 6 < high) continue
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
    val caption = bands.filter { it.count >= minimum }.maxByOrNull { it.weight }?.argb()
    return ArtworkTones(caption, backdrop(counts, columns * rows))
}
