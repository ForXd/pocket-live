// SPDX-License-Identifier: AGPL-3.0-or-later
// Regenerate from the repository root: kotlinc -script scripts/generate-launch-wave.kts
// Verify without writing: kotlinc -script scripts/generate-launch-wave.kts -- --check
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

// Match the vertical extent of the animated mesh in LaunchWave.kt.
val MaterialTop = -1.08f
val MaterialSpan = 2.25f
val width = 320
val height = 480

// Sample a smooth Gaussian from a small table when laying out the optical material once.
val bellTable = FloatArray(1025) { i -> exp(-.5 * i * i / (256.0 * 256.0)).toFloat() }
fun bell(distance: Float, spread: Float): Float {
    val t = abs(distance) / spread * 256f
    if (t >= 1024f) return 0f
    val i = t.toInt()
    return bellTable[i] + (bellTable[i + 1] - bellTable[i]) * (t - i)
}

fun smoothStep(value: Float): Float {
    val t = value.coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

/** Two overlapping faces of the same fold. Only the near shoulder catches a silver reflection. */
fun opticalMaterial(): IntArray {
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
            argb[j * width + i] = rgb(
                (r + grain).roundToInt().coerceIn(0, 255),
                (g + grain).roundToInt().coerceIn(0, 255),
                (b + grain).roundToInt().coerceIn(0, 255),
            )
        }
    }
    return argb
}

val output = File("app/src/main/res/drawable-nodpi/launch_wave.png")
val pixels = opticalMaterial()
if (args.isEmpty()) {
    val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
    image.setRGB(0, 0, width, height, pixels, 0, width)
    check(ImageIO.write(image, "png", output))
} else {
    require(args.contentEquals(arrayOf("--check"))) { "Expected --check or no arguments" }
}
val saved = ImageIO.read(output)
check(saved.width == width && saved.height == height)
check(saved.getRGB(0, 0, width, height, null, 0, width).contentEquals(pixels)) {
    "Regenerate $output to match the launch wave"
}
println("$output matches all ${pixels.size} pixels (${output.length()} bytes)")
