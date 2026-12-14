// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import android.graphics.BitmapFactory
import android.graphics.Paint
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private const val Turn = 6.2831855f
private const val MeshColumns = 64
private const val MeshRows = 18
private const val MaterialTop = -1.08f
private const val MaterialSpan = 2.25f

// An off-centre lens, with a steep left shoulder and a long, nearly level right lip.
private fun crestHeight(x: Float, drift: Float, tide: Float): Float {
    val centre = .60f + .079f * drift
    val radius = .63f + .052f * tide
    val u = (x - centre) / radius
    val u2 = u * u
    return .355f + .345f * u2 + .135f * u2 * u2 - .055f * x +
        .057f * tide + .035f * drift * (x - .5f)
}

// The lower edge starts below the window. The lens thins before its remaining crown
// lifts away, so the middle of the transition shows both the wave and the destination.
private fun frontOffset(reveal: Float): Float {
    val square = reveal * reveal
    val fourth = square * square
    val depth = .85f * (1f - reveal) * (1f - .15f * reveal)
    return depth - .18f * square - .65f * fourth * fourth
}

/** Normalized lower boundary of the opaque wave. The real destination is visible below it. */
internal fun waveFrontY(x: Float, reveal: Float, phase: Float = 0f): Float {
    val amplitude = (1f - reveal) * (1f - reveal)
    val drift = sin(phase * Turn) * amplitude
    val tide = cos(phase * Turn) * amplitude
    return crestHeight(x, drift, tide) + frontOffset(reveal)
}

private fun smoothStep(value: Float): Float {
    val t = value.coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

@Composable
internal fun LaunchWave(motion: Boolean, reveal: () -> Float) {
    val phase = if (motion) {
        rememberInfiniteTransition(label = "launchWave").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(5200, easing = LinearEasing)),
            label = "wavePhase",
        )
    } else null
    // The mesh moves, but its texture is fixed. See scripts/generate-launch-wave.kts.
    val context = LocalContext.current
    val resources = context.resources
    val stage = colorResource(R.color.launch_stage)
    val mark = remember(context) { checkNotNull(context.getDrawable(R.drawable.pocket_mark)).mutate() }
    val entrance = remember(motion) { Animatable(if (motion) 0f else 1f) }
    LaunchedEffect(entrance) { if (motion) entrance.animateTo(1f, tween(380)) }
    val material = remember(resources) {
        BitmapFactory.decodeResource(resources, R.drawable.launch_wave).apply { prepareToDraw() }
    }
    Spacer(Modifier.fillMaxSize().drawWithCache {
        val width = size.width
        val height = size.height
        val vertices = FloatArray((MeshColumns + 1) * (MeshRows + 1) * 2)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG or Paint.ANTI_ALIAS_FLAG)
        val mask = Path()
        val edge = Path()
        val markSize = minOf(192.dp.toPx(), size.minDimension * .68f).roundToInt()
        val shadow = Brush.radialGradient(
            0f to stage, .22f to stage.copy(alpha = .94f), .60f to stage.copy(alpha = .38f),
            1f to stage.copy(alpha = 0f), radius = maxOf(markSize * .64f, size.minDimension * .54f)
        )
        mark.setBounds(0, 0, markSize, markSize)
        val edgeLight = Brush.horizontalGradient(
            0f to Color.Transparent, .23f to Color(0xff82c7ff), .58f to Color.White,
            .85f to Color(0xffffbd78), 1f to Color.Transparent,
        )
        val lip = Stroke(width = maxOf(1f, size.minDimension * .003f))
        onDrawBehind {
            val exit = reveal().coerceIn(0f, 1f)
            if (exit >= 1f || width <= 0f || height <= 0f) return@onDrawBehind
            val angle = (phase?.value ?: 0f) * Turn
            val amplitude = (1f - exit) * (1f - exit)
            val drift = sin(angle) * amplitude
            val tide = cos(angle) * amplitude
            // Reflections drift over the curved surface with a slight lag behind its tilt.
            // Both side edges stay pinned; as the wave opens the moving light settles.
            val lightDrift = .088f * sin(angle - .58f) * amplitude
            val boundaryOffset = frontOffset(exit)
            val joinFront = smoothStep(exit / .9f)
            val materialOffset = minOf(0f, boundaryOffset) - .025f * exit
            mask.reset()
            edge.reset()
            mask.moveTo(0f, 0f)
            for (column in 0..MeshColumns) {
                val u = column.toFloat() / MeshColumns
                val x = u + 4f * u * (1f - u) * lightDrift
                val crest = crestHeight(x, drift, tide)
                // The waiting fold and the reveal mask have independent shapes. Bring the
                // light back to the original arc as the underlying page opens.
                val fold = .82f - .46f * x + .072f * sin(5.86f * x + .32f * drift) +
                    .060f * cos(angle - 3.1f * x)
                val lightHeight = fold + (crest - fold) * joinFront
                val front = (crest + boundaryOffset) * height
                val along = x * width
                mask.lineTo(along, front)
                if (column == 0) edge.moveTo(along, front) else edge.lineTo(along, front)
                val spread = 1f + .16f * drift * (x - .36f) + .13f * tide * (1f - x)
                for (row in 0..MeshRows) {
                    val d = MaterialTop + MaterialSpan * row / MeshRows
                    val index = (row * (MeshColumns + 1) + column) * 2
                    vertices[index] = along
                    vertices[index + 1] = (lightHeight + materialOffset + d * spread) * height
                }
            }
            mask.lineTo(width, 0f)
            mask.close()
            clipPath(mask) {
                drawRect(stage)
                drawIntoCanvas { canvas ->
                    canvas.nativeCanvas.drawBitmapMesh(material, MeshColumns, MeshRows, vertices, 0, null, 0, paint)
                }
                val hold = 1f - smoothStep(exit / .54f)
                if (hold > 0f) {
                    drawRect(stage, alpha = (1f - entrance.value) * hold)
                    drawRect(shadow, alpha = hold)
                }
            }
            // The system splash and first frame share one stationary mark. Release it before
            // the moving edge reaches the centre, without waiting for a minimum display time.
            val lift = smoothStep(exit / .48f)
            if (lift < 1f) {
                mark.alpha = ((1f - lift) * 255).roundToInt()
                scale(1f - .11f * lift) {
                    translate(center.x - markSize / 2f, center.y - markSize / 2f - 16.dp.toPx() * lift) {
                        drawIntoCanvas { mark.draw(it.nativeCanvas) }
                    }
                }
            }
            if (exit > 0f) {
                val catchLight = sin(PI.toFloat() * exit)
                drawPath(edge, edgeLight, alpha = .78f * catchLight, style = lip)
            }
        }
    })
}
