// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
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

// Sample a smooth Gaussian from a small table when laying out the optical material once.
private val bellTable = FloatArray(1025) { i -> exp(-.5 * i * i / (256.0 * 256.0)).toFloat() }
private fun bell(distance: Float, spread: Float): Float {
    val t = abs(distance) / spread * 256f
    if (t >= 1024f) return 0f
    val i = t.toInt()
    return bellTable[i] + (bellTable[i + 1] - bellTable[i]) * (t - i)
}

private fun smoothStep(value: Float): Float {
    val t = value.coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/** Two overlapping faces of the same fold. Only the near shoulder catches a silver reflection. */
private fun opticalMaterial(): Bitmap {
    val width = 320
    val height = 480
    val argb = IntArray(width * height)
    for (i in 0 until width) {
        val x = i.toFloat() / (width - 1)
        val blend = smoothStep(x)
        val farEdge = -.32f + .51f * x - .028f * sin(5f * x)
        val farLight = .35f + .63f * bell(x - .32f, .38f)
        val farGlint = bell(x - .22f, .20f)
        val nearWidth = .075f + .16f * smoothStep((x - .16f) / .75f)
        val nearOffset = .038f + .068f * smoothStep((x - .21f) / .72f)
        val nearEdge = .005f * sin(8f * x)
        val nearLight = .73f + .27f * bell(x - .65f, .4f)
        val shoulder = bell(x - .69f, .28f)
        val glint = bell(x - .66f, .12f)
        val glintWidth = .008f + .014f * (1f - bell(x - .66f, .18f))
        val blueShadow = bell(x - .84f, .31f)

        for (j in 0 until height) {
            val d = MaterialTop + MaterialSpan * j / (height - 1)
            val far = d - farEdge
            val near = d + nearEdge
            val backFace = farLight * smoothStep((far + .035f) / (.045f + .040f * x)) *
                bell(far - .025f, .16f + .032f * x)
            val backReflection = farGlint * smoothStep((far + .012f) / .023f) * bell(far, .038f)
            val frontFace = nearLight * smoothStep((near + .011f + .014f * (1f - x)) / (.038f + .018f * x)) *
                bell(near + nearOffset, nearWidth)
            val grazingLight = shoulder * bell(near + .020f, .050f + .075f * blend)
            val silver = glint * bell(near - .006f, glintWidth)
            val shadow = blueShadow * bell(d - .25f, .24f)

            val r = 7f + backFace * (68f - 47f * blend) + frontFace * (92f - 19f * blend) +
                grazingLight * (48f + 19f * blend) + 54f * silver + 28f * backReflection + 9f * shadow
            val g = 11f + backFace * (59f + 13f * blend) + frontFace * (86f + 41f * blend) +
                grazingLight * (46f + 39f * blend) + 64f * silver + 25f * backReflection + 23f * shadow
            val b = 23f + backFace * (96f - 3f * blend) + frontFace * (141f + 7f * blend) +
                grazingLight * (67f + 21f * blend) + 61f * silver + 36f * backReflection + 38f * shadow
            val grain = (((i * 97 + j * 61 + i * j * 17) and 15) - 7.5f) * .11f
            argb[j * width + i] = android.graphics.Color.rgb(
                (r + grain).roundToInt().coerceIn(0, 255),
                (g + grain).roundToInt().coerceIn(0, 255),
                (b + grain).roundToInt().coerceIn(0, 255),
            )
        }
    }
    return Bitmap.createBitmap(argb, width, height, Bitmap.Config.ARGB_8888)
}

@Composable
internal fun LaunchWave(motion: Boolean, reveal: () -> Float) {
    val phase = if (motion) {
        rememberInfiniteTransition(label = "launchWave").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(6400, easing = LinearEasing)),
            label = "wavePhase",
        )
    } else null
    val material = remember { opticalMaterial().apply { prepareToDraw() } }
    Spacer(Modifier.fillMaxSize().drawWithCache {
        val width = size.width
        val height = size.height
        val vertices = FloatArray((MeshColumns + 1) * (MeshRows + 1) * 2)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG or Paint.ANTI_ALIAS_FLAG)
        val mask = Path()
        val edge = Path()
        val edgeLight = Brush.horizontalGradient(
            0f to Color.Transparent, .36f to Color.Transparent, .67f to Color(0xFFBAD7E3),
            .86f to Color(0x665B8299), 1f to Color.Transparent,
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
                val fold = .70f - .46f * x + .072f * sin(5.86f * x + .32f * drift) +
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
                drawRect(Color(0xFF070B19))
                drawIntoCanvas { canvas ->
                    canvas.nativeCanvas.drawBitmapMesh(material, MeshColumns, MeshRows, vertices, 0, null, 0, paint)
                }
            }
            if (exit > 0f) {
                val catchLight = sin(PI.toFloat() * exit)
                drawPath(edge, edgeLight, alpha = .35f * catchLight, style = lip)
            }
        }
    })
}
