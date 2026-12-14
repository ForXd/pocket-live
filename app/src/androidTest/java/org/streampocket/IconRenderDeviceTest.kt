// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import androidx.core.graphics.createBitmap
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class IconRenderDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val controls = listOf(
        R.drawable.ic_home, R.drawable.ic_history, R.drawable.ic_library, R.drawable.ic_settings,
        R.drawable.ic_home_solid, R.drawable.ic_history_solid, R.drawable.ic_library_solid, R.drawable.ic_settings_solid,
        R.drawable.ic_back, R.drawable.ic_forward, R.drawable.ic_chevron_right, R.drawable.ic_chevron_down,
        R.drawable.ic_refresh, R.drawable.ic_replay, R.drawable.ic_collapse, R.drawable.ic_shuffle,
        R.drawable.ic_add, R.drawable.ic_close, R.drawable.ic_check, R.drawable.ic_more,
        R.drawable.ic_share, R.drawable.ic_delete, R.drawable.ic_search, R.drawable.ic_stop_search,
        R.drawable.ic_live, R.drawable.ic_vod, R.drawable.ic_poster, R.drawable.ic_rating,
        R.drawable.ic_network, R.drawable.ic_storage, R.drawable.ic_rules, R.drawable.ic_sort,
        R.drawable.ic_previous, R.drawable.ic_play, R.drawable.ic_pause, R.drawable.ic_next,
        R.drawable.ic_episodes, R.drawable.ic_locate, R.drawable.ic_switch_source, R.drawable.ic_speed,
        R.drawable.ic_brightness, R.drawable.ic_volume, R.drawable.ic_mute, R.drawable.ic_locked,
        R.drawable.ic_fullscreen_enter, R.drawable.ic_pip, R.drawable.ic_download, R.drawable.ic_appearance,
        R.drawable.ic_alert, R.drawable.ic_palette, R.drawable.ic_moon, R.drawable.ic_resume, R.drawable.ic_search_history
    )

    @Test fun launcherAndThemedMaskKeepTheSamePocketAndPlayCutout() {
        val launcher = context.getDrawable(R.mipmap.ic_launcher) as AdaptiveIconDrawable
        val mono = checkNotNull(context.getDrawable(R.drawable.pocket_mono))
        for (side in listOf(16, 20, 24, 64)) {
            // Android displays the middle 72dp of each 108dp adaptive layer.
            fun layer(drawable: Drawable) = createBitmap(side, side).also {
                val inset = side / 4
                drawable.setBounds(-inset, -inset, side + inset, side + inset)
                drawable.draw(Canvas(it))
            }
            val foreground = layer(launcher.foreground)
            val mask = layer(mono)
            var mismatch = 0
            var blue = 0
            var offHue = 0
            for (y in 0 until side) for (x in 0 until side) {
                val pixel = foreground.getPixel(x, y)
                val filled = Color.alpha(pixel) >= 128
                if (filled != (Color.alpha(mask.getPixel(x, y)) >= 128)) mismatch++
                if (filled && Color.blue(pixel) - Color.red(pixel) > 32 && Color.blue(pixel) >= Color.green(pixel)) blue++
                if (filled && maxOf(Color.red(pixel), Color.green(pixel)) - Color.blue(pixel) > 16) offHue++
            }
            assertTrue("Adaptive mask deviates by $mismatch pixels at $side", mismatch <= side / 2)
            assertTrue("Empty play aperture at $side", Color.alpha(mask.getPixel(side / 2, side / 2)) < 64)
            assertTrue("Solid pocket at $side", Color.alpha(mask.getPixel(side / 4, side / 2)) > 192)
            if (side == 64) assertTrue("Launcher should stay blue and pearl", blue > 48 && offHue == 0)
            foreground.recycle()
            mask.recycle()
        }
    }

    @Test fun glyphsRenderAtSmallSizesWithClearEdges() {
        val sheet = createBitmap(960, 1140)
        val canvas = Canvas(sheet)
        canvas.drawColor(0xff101115.toInt())
        val glyph = createBitmap(64, 64)
        val scratch = Canvas(glyph)
        controls.forEachIndexed { index, id ->
            val icon = checkNotNull(context.getDrawable(id)).mutate()
            val label = context.resources.getResourceEntryName(id)
            for (side in listOf(16, 20, 24, 64)) {
                glyph.eraseColor(Color.TRANSPARENT)
                icon.setBounds(0, 0, side, side)
                icon.draw(scratch)
                var filled = 0
                var outer = 0
                for (x in 0 until side) for (y in 0 until side) {
                    if (Color.alpha(glyph.getPixel(x, y)) >= 96) {
                        filled++
                        if (x == 0 || x == side - 1 || y == 0 || y == side - 1) outer++
                    }
                }
                assertTrue("$label disappearing at $side px", filled > side * side / 24)
                assertTrue("$label clipped at $side px", outer < side / 2)
            }
            val x = (index % 8) * 120f
            val y = (index / 8) * 120f
            canvas.drawBitmap(glyph, x + 28, y + 28, null)
        }
        fun draw(id: Int, rect: Rect) {
            checkNotNull(context.getDrawable(id)).apply { bounds = rect; draw(canvas) }
        }
        draw(R.mipmap.ic_launcher, Rect(52, 874, 276, 1098))
        draw(R.drawable.pocket_mono, Rect(264, 833, 570, 1139))
        draw(R.drawable.ic_transport_rewind, Rect(595, 862, 740, 1007))
        draw(R.drawable.ic_transport_advance, Rect(748, 862, 893, 1007))
        draw(R.drawable.ic_transport_play, Rect(606, 1001, 728, 1123))
        draw(R.drawable.ic_transport_pause, Rect(759, 1001, 881, 1123))
        File(context.getExternalFilesDir(null), "pocket-icons.png").outputStream().use {
            assertTrue(sheet.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
        glyph.recycle()
        sheet.recycle()
    }
}
