// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import android.animation.ValueAnimator
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.math.ceil

private const val LightScale = 8

internal val homeBackground: Color
    @Composable get() = if (LocalPocketDark.current) Color(0xff191f2b) else Color(0xfff3f6fb)

// The visible hero owns the light. Keep the sampled bitmap and per-frame reads out of the route host.
internal val LocalArtworkGlow = staticCompositionLocalOf<MutableState<ArtworkGlow?>?> { null }

private fun FilmHue.ink(dark: Boolean) = when (this) {
    FilmHue.BLUE -> if (dark) Color(0xff295372) else Color(0xffb4d3e7)
    FilmHue.AMBER -> if (dark) Color(0xff73472b) else Color(0xfff6d5af)
    // Forest artwork casts a neutral slate shadow, keeping green out of the controls.
    FilmHue.PINE -> if (dark) Color(0xff444d63) else Color(0xffcbd1dd)
    FilmHue.CLAY -> if (dark) Color(0xff62372d) else Color(0xffeccdc2)
    FilmHue.INDIGO -> if (dark) Color(0xff393562) else Color(0xffd1c9ec)
    FilmHue.PLUM -> if (dark) Color(0xff633855) else Color(0xffeac8de)
}

@Composable
internal fun ArtworkLight(glow: State<ArtworkGlow?>, modifier: Modifier) {
    val colors = glow.value
    val dark = LocalPocketDark.current
    // Keep the feed slightly above black at night so the black contact shadows have room to fall off.
    val base = homeBackground
    val duration = if (ValueAnimator.areAnimatorsEnabled()) 390 else 0
    // Keep poster colour at the edges faint enough for the toolbar to read as one surface.
    fun reflection(hue: FilmHue?) = if (hue == null) base else lerp(base, hue.ink(dark), .52f)
    val left = animateColorAsState(reflection(colors?.left), tween(duration), label = "heroLeft")
    val right = animateColorAsState(reflection(colors?.right), tween(duration), label = "heroRight")
    Spacer(modifier
        .drawWithCache {
            val top = lightHeight(size)
            onDrawBehind {
                drawRect(base, topLeft = Offset(0f, top), size = Size(size.width, size.height - top))
            }
        }
        // This layer contains only broad, smooth colour fields. Rasterise one texel per 8×8
        // screen pixels and let the compositor interpolate. Posters, text and icons stay native.
        .layout { child, constraints ->
            val width = constraints.maxWidth
            val height = constraints.maxHeight
            val band = lightHeight(Size(width.toFloat(), height.toFloat())).toInt()
            fun scaled(px: Int) = (px + LightScale - 1) / LightScale
            val layer = child.measure(Constraints.fixed(scaled(width), scaled(band)))
            layout(width, height) {
                if (layer.width > 0 && layer.height > 0) layer.placeWithLayer(0, 0) {
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = width.toFloat() / layer.width
                    scaleY = band.toFloat() / layer.height
                    compositingStrategy = CompositingStrategy.Offscreen
                }
            }
        }
        .drawWithCache {
            val a = left.value
            val b = right.value
            if (a == base && b == base) return@drawWithCache onDrawBehind { drawRect(base) }
            val span = minOf(size.width, 580.dp.toPx() / LightScale)
            val first = Brush.radialGradient(listOf(a, base),
                Offset(size.width * .34f, 220.dp.toPx() / LightScale), span * .65f)
            val second = Brush.radialGradient(listOf(b.copy(alpha = .84f), b.copy(alpha = .33f), b.copy(alpha = 0f)),
                Offset(size.width * .80f, 210.dp.toPx() / LightScale), span * .61f)
            onDrawBehind {
                drawRect(first)
                drawRect(second)
            }
        })
}

private fun Density.lightHeight(size: Size): Float {
    val span = minOf(size.width, 580.dp.toPx())
    return minOf(size.height, ceil(maxOf(220.dp.toPx() + span * .65f, 210.dp.toPx() + span * .61f)))
}
