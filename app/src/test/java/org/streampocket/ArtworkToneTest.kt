// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import org.junit.Assert.*
import org.junit.Test

class ArtworkToneTest {
    private fun artworkToneArgb(width: Int, height: Int, pixels: ArtworkPixels) =
        sampleArtwork(width, height, pixels).caption

    @Test fun ambientLightUsesStableCoolAndWarmSidesFromOnePass() {
        for (split in listOf(90, 220)) {
            var reads = 0
            val tones = sampleArtwork(320, 180) { x, _ ->
                reads++
                if (x < split) 0xff34506c.toInt() else 0xff714a31.toInt()
            }
            assertEquals(24 * 14, reads)
            assertEquals(ArtworkGlow(FilmHue.BLUE, FilmHue.AMBER), tones.glow)
            assertNotNull(tones.caption)
        }
    }

    @Test fun mutedGreensCanLightTheStageWithoutChangingCaptionFilters() {
        val forest = sampleArtwork(320, 180) { x, _ ->
            if (x < 240) 0xff657975.toInt() else 0xff35231f.toInt()
        }
        assertNull(forest.caption)
        assertEquals(ArtworkGlow(FilmHue.PINE, FilmHue.CLAY), forest.glow)
        val night = sampleArtwork(320, 180) { x, _ ->
            if (x < 20) 0xffff8833.toInt() else 0xff1d2e41.toInt()
        }
        assertEquals(ArtworkGlow(FilmHue.INDIGO, FilmHue.BLUE), night.glow)
    }

    @Test fun ignoreTransparentNeutralNeonAndIsolatedBackdropColours() {
        for (argb in listOf(0x60ef3322L, 0xff17100aL, 0xffbabbbdL, 0xff00ff22L)) {
            assertNull(sampleArtwork(320, 180) { _, _ -> argb.toInt() }.glow)
        }
        assertNull(sampleArtwork(320, 180) { x, _ -> if (x < 25) 0xffe35227.toInt() else -1 }.glow)
        assertNull(sampleArtwork(0, 0) { _, _ -> error("no image") }.glow)
    }

    private fun solid(argb: Long) = artworkToneArgb(320, 180) { _, _ -> argb.toInt() }

    @Test fun transparentDarkNeutralAndGreenArtworkHasNoAccent() {
        listOf(0x00ff6060L, 0x60ff6060L, 0xff17030cL, 0xff0c173cL, 0xffbabbbdL,
            0xffffffffL, 0xff00ff00L, 0xff88de32L, 0xff10a18dL, 0xff00ffffL)
            .forEach { assertNull(it.toString(16), solid(it)) }
        assertNull(artworkToneArgb(320, 180) { x, y -> if (x < 12 && y < 12) 0xffe35227.toInt() else -1 })
    }

    @Test fun aWarmSupportingColourCanWinOverGreenAndAnIsolatedSaturatedLogo() {
        val tone = artworkToneArgb(320, 180) { x, _ ->
            when {
                x < 200 -> 0xff329b51.toInt()
                x < 300 -> 0xffbe7144.toInt()
                else -> 0xff0000ff.toInt()
            }
        }
        assertEquals(solid(0xffbe7144), tone)
    }

    @Test fun redsStraddlingZeroBeatTheMinorityBlueWithoutTurningPurple() {
        val tone = checkNotNull(artworkToneArgb(320, 180) { x, _ ->
            when {
                x < 100 -> 0xffdc3540.toInt()
                x < 200 -> 0xffdc4035.toInt()
                else -> 0xff2444ed.toInt()
            }
        })
        assertTrue((tone ushr 16 and 255) > 180)
        assertTrue((tone and 255) < 100)
        assertTrue((tone ushr 8 and 255) < 100)
    }

    @Test fun darkBlueIsLiftedAndNeonRedIsSoftened() {
        val blue = checkNotNull(solid(0xff1a2b5c))
        assertTrue((blue and 255) > 160)
        assertTrue((blue ushr 8 and 255) > (blue ushr 16 and 255))
        val red = checkNotNull(solid(0xffff0000))
        assertEquals(255, red ushr 24)
        assertTrue((red ushr 16 and 255) in 180..225)
        assertTrue((red and 255) in 50..100)
    }

    @Test fun onlyVisiblePixelsAreReadAndWorkIsIndependentOfPosterSize() {
        var samples = 0
        assertEquals(solid(0xff6644bc), artworkToneArgb(1600, 2400) { x, y ->
            samples++
            assertTrue(x in 0 until 1600 && y in 750 until 1650)
            0xff6644bc.toInt()
        })
        assertTrue(samples in 1..336)
        assertNotNull(artworkToneArgb(3200, 900) { x, y ->
            assertTrue(x in 800 until 2400 && y in 0 until 900)
            0xff7642ac.toInt()
        })
        assertEquals(solid(0xff80428c), artworkToneArgb(1, 1) { x, y ->
            assertEquals(0, x)
            assertEquals(0, y)
            0xff80428c.toInt()
        })
        assertNull(artworkToneArgb(0, 120) { _, _ -> error("Empty images have no pixels") })
    }
}
