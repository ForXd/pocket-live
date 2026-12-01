// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.delay
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

@Composable
internal fun LaunchFilmStrip(motion: Boolean) {
    val cinema = ImageBitmap.imageResource(R.drawable.launch_cinema)
    val lighthouse = ImageBitmap.imageResource(R.drawable.launch_lighthouse)
    val platform = ImageBitmap.imageResource(R.drawable.launch_platform)
    val posters = remember(cinema, lighthouse, platform) { listOf(cinema, lighthouse, platform) }
    val restingPosition = .065f
    val position = remember(motion) { Animatable(if (motion) -.25f else restingPosition) }
    LaunchedEffect(motion) {
        if (!motion) return@LaunchedEffect
        position.animateTo(restingPosition, tween(780, easing = LinearOutSlowInEasing))
        while (true) {
            delay(2600)
            position.animateTo(position.value + 1f, tween(780, easing = FastOutSlowInEasing))
            if (position.value >= posters.size) position.snapTo(restingPosition)
        }
    }

    Spacer(Modifier.fillMaxSize().drawWithCache {
        if (size.width < 1f || size.height < 1f) return@drawWithCache onDrawBehind {}
        val vertical = size.height >= size.width
        val length = if (vertical) size.height else size.width
        val breadth = if (vertical) size.width else size.height
        val pitch = if (vertical) length * .665f else maxOf(breadth * .77f, length * .32f)
        val rail = breadth * .050f
        val gap = pitch * .036f
        val width = if (vertical) breadth - rail else pitch - gap
        val height = if (vertical) pitch - gap else breadth - rail
        val destination = IntSize(width.roundToInt().coerceAtLeast(1), height.roundToInt().coerceAtLeast(1))
        val crops = posters.map { image ->
            val scale = maxOf(width / image.width, height / image.height)
            val w = (width / scale).roundToInt().coerceIn(1, image.width)
            val h = (height / scale).roundToInt().coerceIn(1, image.height)
            IntOffset((image.width - w) / 2, ((image.height - h) * .46f).roundToInt()) to IntSize(w, h)
        }
        val perforationPitch = pitch / 4f
        val perforation = if (vertical) Size(rail * .9f, perforationPitch * .22f)
            else Size(perforationPitch * .22f, rail * .9f)
        val radius = CornerRadius(rail * .17f)
        val railSize = if (vertical) Size(rail, length) else Size(length, rail)
        val hairlineEnd = if (vertical) Offset(rail, length) else Offset(length, rail)
        onDrawBehind {
            drawRect(Color(0xFF080808))
            val frames = position.value
            val first = floor(-frames).toInt()
            val end = ceil(length / pitch - frames).toInt()
            val drag = (position.velocity * .025f).coerceIn(0f, .043f)
            for (index in first until end) {
                val poster = Math.floorMod(index, posters.size)
                val (source, dimensions) = crops[poster]
                val origin = (frames + index) * pitch
                translate(if (vertical) rail else origin, if (vertical) origin else rail) {
                    drawImage(posters[poster], source, dimensions, dstSize = destination)
                    // A brief double exposure resolves as the film seats in the gate.
                    if (drag > .001f) clipRect(right = width, bottom = height) {
                        translate(-breadth * drag * .4f, -breadth * drag) {
                            drawImage(posters[poster], source, dimensions, dstSize = destination,
                                alpha = drag * 3.6f)
                        }
                    }
                }
            }
            drawRect(Color(0xFF101010), size = railSize)
            val hairlineStart = if (vertical) Offset(rail, 0f) else Offset(0f, rail)
            drawLine(Color(0xFF595959), hairlineStart, hairlineEnd, maxOf(1f, rail * .045f))
            // The holes share the frame pitch, including when the three-film sequence wraps.
            var along = (frames * pitch) % perforationPitch - perforationPitch + perforationPitch * .18f
            while (along < length) {
                val at = if (vertical) Offset(-rail * .27f, along) else Offset(along, -rail * .27f)
                drawRoundRect(Color(0xFFC3C3C3), at, perforation, radius)
                along += perforationPitch
            }
        }
    })
}
