// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.VertexMode
import androidx.compose.ui.graphics.Vertices
import androidx.compose.ui.graphics.drawscope.withTransform
import android.os.Build
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Two cubic rails trace a piece of silk. The strips interpolate between the rails; their
 * highlights bunch together at a turn and broaden again where the fabric faces the light. */
private class SilkSheet(
    val upper: List<Offset>, val lower: List<Offset>, val exposure: Float,
    val lightAxis: Offset, val travel: Offset, val turn: Float
) {
    private fun point(index: Int, across: Float): Offset {
        val fold = sin((PI * across).toFloat()) * sin(index * 1.37f) * .13f
        return upper[index] + (lower[index] - upper[index]) * (across + fold)
    }

    private fun strip(start: Float, end: Float): Path = Path().apply {
        val first = point(0, start)
        moveTo(first.x, first.y)
        for (i in 1 until upper.size step 3) {
            val a = point(i, start); val b = point(i + 1, start); val c = point(i + 2, start)
            cubicTo(a.x, a.y, b.x, b.y, c.x, c.y)
        }
        val last = point(upper.lastIndex, end)
        lineTo(last.x, last.y)
        for (i in upper.lastIndex - 1 downTo 2 step 3) {
            val a = point(i, end); val b = point(i - 1, end); val c = point(i - 2, end)
            cubicTo(a.x, a.y, b.x, b.y, c.x, c.y)
        }
        close()
    }

    private fun tone(across: Float): Float {
        val crest = .5f - .5f * cos((2f * PI * (across * 1.56f - .02f)).toFloat())
        val reflection = .5f + .5f * cos((2f * PI * (across * 3.7f + .05f)).toFloat())
        return (21f + exposure * (193f * crest + 35f * reflection * crest)) / 255f
    }

    private val stops = floatArrayOf(0f, .23f, .43f, .68f, .86f, 1f)
    private val brightness = floatArrayOf(.28f, .72f, 1.07f, .54f, .96f, .48f)

    private fun grey(level: Float): Color {
        val v = level.coerceIn(.026f, .986f)
        return Color(v, v, v)
    }

    private fun light(point: Offset): Float {
        val t = ((point.x * lightAxis.x + point.y * lightAxis.y) / lightAxis.getDistanceSquared()).coerceIn(0f, 1f)
        val end = (1 until stops.size).first { t <= stops[it] }
        val fraction = (t - stops[end-1]) / (stops[end] - stops[end-1])
        return brightness[end-1] + (brightness[end] - brightness[end-1]) * fraction
    }

    // Skia interpolates the intensity across triangles, including across the folds.
    private fun makeMesh(): Vertices {
        val rows = 64
        val samplesPerCurve = 24
        val columns = (upper.size - 1) / 3 * samplesPerCurve
        val positions = ArrayList<Offset>((rows+1)*(columns+1))
        val colors = ArrayList<Color>((rows+1)*(columns+1))
        val indices = ArrayList<Int>(rows*columns*6)
        for (row in 0..rows) {
            val v = row.toFloat() / rows
            val controls = List(upper.size) { point(it, v) }
            val silver = tone(v)
            for (column in 0..columns) {
                val segment = (column / samplesPerCurve).coerceAtMost((upper.size-1)/3 - 1)
                val u = (column - segment*samplesPerCurve).toFloat() / samplesPerCurve
                val q = 1f - u
                val i = segment * 3
                val position = controls[i]*(q*q*q) + controls[i+1]*(3*q*q*u) +
                    controls[i+2]*(3*q*u*u) + controls[i+3]*(u*u*u)
                positions.add(position)
                colors.add(grey(silver * light(position)))
                if (row > 0 && column > 0) {
                    val br = positions.lastIndex
                    val tr = br - columns - 1
                    indices.add(tr-1); indices.add(tr); indices.add(br)
                    indices.add(tr-1); indices.add(br); indices.add(br-1)
                }
            }
        }
        return Vertices(VertexMode.Triangles, positions, positions, colors, indices)
    }

    val mesh = if (Build.VERSION.SDK_INT >= 29) makeMesh() else null
    // API 26–28 hardware canvases need paths. Overlap each narrow facet to cover
    // antialiasing at shared edges; the geometry and shaders are reused on every frame.
    val bands = if (mesh != null) emptyList() else List(128) { i ->
        val silver = tone((i + .5f) / 128f)
        val shades = Array(stops.size) { j -> stops[j] to grey(silver * brightness[j]) }
        strip(i / 128f, ((i + 2f) / 128f).coerceAtMost(1f)) to
            Brush.linearGradient(*shades, start=Offset.Zero, end=lightAxis)
    }

}

private fun rail(vararg coordinates: Int) = List(coordinates.size / 2) { index ->
    Offset(coordinates[index * 2].toFloat(), coordinates[index * 2 + 1].toFloat())
}

private fun curtains() = listOf(
    // A broad, shaded turn behind the two illuminated sheets.
    SilkSheet(
        rail(-320,-180, 115,-16, 68,290, 342,357, 535,401, 841,327, 1150,604),
        rail(-190,310, 88,356, 130,512, 405,508, 692,504, 781,422, 1230,835),
        .85f, Offset(860f, 410f), Offset(-.055f, .074f), -5f),
    // A face of platinum folds back on itself, then crosses the entire pane diagonally.
    SilkSheet(
        rail(548,-360, 457,-38, 1124,120, 968,305, 869,417, 421,337, 246,520, 98,673, 330,814, -201,826),
        rail(1175,-365, 684,4, 1199,255, 1032,439, 879,610, 640,453, 447,674, 284,859, 271,1022, -160,1230),
        1.04f, Offset(740f, 950f), Offset(-.105f, .10f), 8f),
    // A low foreground sweep catches the reflected light of the first fold.
    SilkSheet(
        rail(-360,924, 141,1056, 320,1024, 566,841, 760,696, 942,664, 1370,661),
        rail(-360,1260, 123,1191, 416,1195, 712,1051, 959,930, 922,846, 1380,928),
        .98f, Offset(1080f, 230f), Offset(.085f, -.080f), -6f)
)

@Composable internal fun SilverCurtain(progress: () -> Float) {
    val sheets = remember { curtains() }
    Box(Modifier.fillMaxSize()) {
        val ambient = remember { Brush.radialGradient(
            listOf(Color(0xff696969), Color(0xff363636), Color(0xff171717), Color(0xff0a0a0a)),
            center = Offset(595f, 363f), radius = 885f
        ) }
        Canvas(Modifier.fillMaxSize()) {
            scale(size.width / 1000f, size.height / 1000f, Offset.Zero) {
                drawRect(ambient, size = androidx.compose.ui.geometry.Size(1000f, 1000f))
            }
        }
        val paint = remember { Paint().apply { color = Color.White } }
        Canvas(Modifier.fillMaxSize()) {
            val amount = progress()
            scale(size.width / 1000f, size.height / 1000f, Offset.Zero) {
                for (sheet in sheets) {
                    // Transform the overscanned paths inside the viewport. Moving a clipped
                    // screen-sized render layer would carry its hard edges into the picture.
                    withTransform({
                        translate(sheet.travel.x * 1000f * amount, sheet.travel.y * 1000f * amount)
                        rotate(sheet.turn * amount, Offset(500f, 500f))
                        scale(1f+.042f*amount, 1f+.07f*amount, Offset(500f, 500f))
                    }) {
                        if (sheet.mesh != null) {
                            drawContext.canvas.drawVertices(sheet.mesh, BlendMode.Modulate, paint)
                        } else {
                            for ((path, sheen) in sheet.bands) drawPath(path, sheen)
                        }
                    }
                }
            }
        }
    }
}
