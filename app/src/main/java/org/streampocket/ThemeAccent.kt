// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb

/** Presets are art-directed pairs. Custom pairs are always derived from the saved sRGB seed. */
internal enum class AccentPreset(val title: String, val day: Color, val night: Color) {
    BLUE("钴蓝", Color(0xff3864e9), Color(0xff94b1ff)),
    VIOLET("藤紫", Color(0xff7a4bd5), Color(0xffc0a5ff)),
    ROSE("玫瑰", Color(0xffc53670), Color(0xffff9dbf)),
    AMBER("琥珀", Color(0xffb75c0b), Color(0xffffbe73)),
    MONO("黑白", Color(0xff23252b), Color(0xfff0f1f5))
}

@Immutable
internal data class AccentChoice(
    val preset: AccentPreset? = AccentPreset.BLUE,
    val custom: Int? = null
) {
    val seed = Color(custom ?: (preset ?: AccentPreset.BLUE).day.toArgb())
    val pair = if (preset == null) AccentPair.fromSeed(seed) else AccentPair(preset.day, preset.night)
}

@Immutable
internal data class AccentPair(val day: Color, val night: Color) {
    // Leave enough contrast for small text even on the darkest light-theme control.
    val dayAction = day.adjustLuminance(.125f, lighten = false)

    companion object {
        fun fromSeed(color: Color): AccentPair {
            // Preserve the chosen RGB when it already works as a standalone icon. On dark
            // surfaces use the same hue with a softer chroma, then bound perceived brightness.
            val hsv = color.toHsv()
            val night = Color.hsv(hsv.hue, hsv.saturation * .48f, .98f)
                .adjustLuminance(.43f, lighten = true)
                .adjustLuminance(.58f, lighten = false)
            return AccentPair(color.adjustLuminance(.19f, lighten = false), night)
        }
    }
}

// Interpolating toward white or black in sRGB retains the HSV hue. Pick the closest
// representable shade on the safe side of the bound, including near black and white.
private fun Color.adjustLuminance(limit: Float, lighten: Boolean): Color {
    fun allowed(color: Color) = if (lighten) color.luminance() >= limit else color.luminance() <= limit
    if (allowed(this)) return this
    val end = if (lighten) Color.White else Color.Black
    var safe = end
    var low = 0f
    var high = 1f
    repeat(10) {
        val t = (low + high) / 2f
        val candidate = Color(red + (end.red - red) * t, green + (end.green - green) * t, blue + (end.blue - blue) * t)
        if (allowed(candidate)) {
            high = t
            safe = candidate
        } else low = t
    }
    return safe
}

internal data class Hsv(val hue: Float, val saturation: Float, val value: Float)

internal fun Color.toHsv(): Hsv {
    val max = maxOf(red, green, blue)
    val range = max - minOf(red, green, blue)
    if (range == 0f) return Hsv(0f, 0f, max)
    val sector = when (max) {
        red -> (green - blue) / range
        green -> (blue - red) / range + 2f
        else -> (red - green) / range + 4f
    }
    return Hsv((sector * 60f + 360f) % 360f, range / max, max)
}

internal fun Color.hex() = (toArgb() and 0xffffff).toString(16).padStart(6, '0').uppercase()
