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

/** A cross section through the glass. The mesh bends this small texture around the moving crest. */
private fun opticalMaterial(): Bitmap {
    val width = 320
    val height = 480
    val argb = IntArray(width * height)
    for (i in 0 until width) {
        val x = i.toFloat() / (width - 1)
        val violet = bell(x - .25f, .27f)
        val cyan = bell(x - .84f, .23f)
        val coral = bell(x - .595f, .075f)
        val flank = bell(x, .036f) + bell(1f - x, .043f)
        val rimWidth = .027f + .020f * violet + .011f * cyan
        val innerOffset = .13f + .16f * bell(x - .55f, .23f)
        val diagonal = .07f + .78f * (x - .56f)
        val reflection = bell(x - .79f, .17f)
        val glint = .10f + .47f * bell(x - .385f, .16f) + .27f * bell(x - .89f, .10f)
        for (j in 0 until height) {
            val d = MaterialTop + MaterialSpan * j / (height - 1)
            val air = bell(d + .17f, .22f)
            val rim = bell(d, rimWidth)
            val outer = bell(d + .047f + .025f * violet, .062f)
            val inner = bell(d - .054f + .016f * cyan, .055f)
            val wall = bell(d - innerOffset, .14f + .08f * violet)
            val ray = reflection * bell(d - diagonal, .044f + .055f * x)
            val sharp = glint * bell(d - .008f + .006f * x, .0065f + .006f * coral)
            val glancing = flank * bell(d - .09f, .25f)
            val depth = bell(d - .44f, .29f) * (.28f + .72f * cyan)
            // Violet outside the curve, blue-green within it. A local warm reflection crosses
            // the crown and dies out before the cyan shoulder.
            val r = 7f + air * (7f + 18f * violet) + rim * (81f + 37f * violet + 41f * coral) +
                outer * (16f + 58f * violet + 83f * coral) + inner * (6f + 33f * coral) +
                wall * (5f + 27f * violet) + sharp * 71f + glancing * (16f + 36f * violet) + depth * 6f + ray * 17f
            val g = 11f + air * (6f + 9f * cyan) + rim * (78f + 43f * cyan + 18f * coral) +
                outer * (8f + 10f * violet + 30f * coral) + inner * (18f + 53f * cyan) +
                wall * (7f + 57f * cyan) + sharp * 67f + glancing * (8f + 32f * cyan) + depth * 18f + ray * 25f
            val b = 25f + air * (15f + 23f * violet) + rim * (66f + 27f * violet) +
                outer * (24f + 52f * violet - 18f * coral) + inner * (34f + 27f * cyan) +
                wall * (16f + 40f * cyan + 37f * violet) + sharp * 50f + glancing * 29f + depth * 22f + ray * 43f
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
        val edgeLight = Brush.horizontalGradient(listOf(
            Color(0xFF8D76D7), Color(0xFFD4BAF7), Color(0xFFFFC1B3), Color(0xFF9AEAD5),
        ))
        val softLip = Stroke(width = size.minDimension * .014f)
        val fineLip = Stroke(width = maxOf(1f, size.minDimension * .003f))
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
            val materialOffset = minOf(0f, boundaryOffset) - .025f * exit
            mask.reset()
            edge.reset()
            mask.moveTo(0f, 0f)
            for (column in 0..MeshColumns) {
                val u = column.toFloat() / MeshColumns
                val x = u + 4f * u * (1f - u) * lightDrift
                val crest = crestHeight(x, drift, tide)
                val front = (crest + boundaryOffset) * height
                val along = x * width
                mask.lineTo(along, front)
                if (column == 0) edge.moveTo(along, front) else edge.lineTo(along, front)
                val spread = 1f + .16f * drift * (x - .36f) + .13f * tide * (1f - x)
                for (row in 0..MeshRows) {
                    val d = MaterialTop + MaterialSpan * row / MeshRows
                    val index = (row * (MeshColumns + 1) + column) * 2
                    vertices[index] = along
                    vertices[index + 1] = (crest + materialOffset + d * spread) * height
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
                drawPath(edge, edgeLight, alpha = .16f * catchLight, style = softLip)
                drawPath(edge, edgeLight, alpha = .57f * catchLight, style = fineLip)
            }
        }
    })
}
