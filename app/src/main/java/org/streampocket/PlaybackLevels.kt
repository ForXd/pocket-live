// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import android.app.Activity
import android.media.AudioManager
import android.provider.Settings
import kotlin.math.roundToInt

/** Window-only brightness; media volume follows the device's normal stream limits. */
internal class PlaybackLevels(private val activity: Activity) {
    private val audio = activity.getSystemService(AudioManager::class.java)
    private var original: Float? = null
    private var brightness = true
    private var start = 0f
    private var volumeSteps = 1
    private var fixedVolume = false
    private var lastStep = -1
    private var message = ""
    var percent: Int? = null
        private set

    fun begin(left: Boolean) {
        brightness = left
        lastStep = -1
        percent = null
        start = if (left) {
            val value = activity.window.attributes.screenBrightness
            if (original == null) original = value
            if (value >= 0) value else Settings.System.getInt(
                activity.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128
            ) / 255f
        } else {
            fixedVolume = audio.isVolumeFixed
            volumeSteps = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / volumeSteps
        }
    }

    fun adjust(delta: Float): String {
        val value = (start + delta).coerceIn(if (brightness) .05f else 0f, 1f)
        val step = (value * if (brightness) 100 else volumeSteps).roundToInt()
        // Consecutive MOVE events in the same step don't need another window update or audio IPC.
        if (lastStep == step) return message
        lastStep = step
        percent = if (brightness) {
            val attributes = activity.window.attributes
            val newLevel = step / 100f
            if (attributes.screenBrightness != newLevel) {
                attributes.screenBrightness = newLevel
                activity.window.attributes = attributes
            }
            step
        } else if (fixedVolume) null else {
            try {
                val before = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                val actual = if (before == step) before else {
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, step, 0)
                    // Show the system's actual level, even if the requested level was limited.
                    audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                }
                (actual * 100f / volumeSteps).roundToInt().coerceIn(0, 100)
            } catch (_: SecurityException) { null }
        }
        message = when {
            brightness -> "亮度 $percent%"
            fixedVolume -> "此设备音量固定"
            percent == null -> "音量由系统管理"
            else -> "音量 $percent%"
        }
        return message
    }

    fun restoreBrightness() {
        original?.let { value -> activity.window.attributes = activity.window.attributes.apply { screenBrightness = value } }
        original = null
    }
}
