// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.isVisible
import androidx.media3.ui.DefaultTimeBar
import androidx.media3.ui.TimeBar
import kotlin.math.roundToInt

/** A visual companion to the native time bar. Media3 retains all input, seeking and accessibility. */
@androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
internal class TimelineScrubBubble(
    private val controls: FrameLayout,
    private val bar: DefaultTimeBar,
    private val thumbInset: Int,
    private val scrubDuration: () -> Long
) : TimeBar.OnScrubListener {
    private val track = Rect()
    private val density = controls.resources.displayMetrics.density
    private fun dp(value: Int) = (value * density).roundToInt()
    private val label = TextView(controls.context).apply {
        tag = "timelineScrubBubble"
        visibility = View.INVISIBLE
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        textDirection = View.TEXT_DIRECTION_LTR
        setTextColor(NightColors.onSurface.toArgb())
        setSingleLine()
        includeFontPadding = false
        textSize = 14f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        fontFeatureSettings = "tnum"
        background = GradientDrawable().apply {
            setColor(NightColors.surfaceContainerHigh.toArgb())
            setStroke(dp(1), NightColors.primary.toArgb())
            cornerRadius = dp(24).toFloat()
        }
        setPadding(dp(10), dp(5), dp(10), dp(5))
    }
    private var duration = 0L
    private var shownSecond = -1L
    private var trackWidth = 0
    private var targetX = 0f

    init {
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        controls.addView(label, FrameLayout.LayoutParams(wrap, wrap, Gravity.START or Gravity.TOP))
        // The thumb has physical coordinates even in RTL. A longer timestamp can move
        // the label's layout origin after a measure, so restore its absolute position.
        label.addOnLayoutChangeListener { view, left, _, _, _, oldLeft, _, _, _ ->
            if (left != oldLeft && view.isVisible) view.x = targetX
        }
        bar.addListener(this)
    }

    override fun onScrubStart(timeBar: TimeBar, position: Long) {
        duration = scrubDuration()
        onScrubMove(timeBar, position)
    }

    override fun onScrubMove(timeBar: TimeBar, position: Long) {
        if (duration <= 0) return
        bar.getDrawingRect(track)
        controls.offsetDescendantRectToMyCoords(bar, track)
        track.left += bar.paddingLeft + thumbInset
        track.right -= bar.paddingRight + thumbInset
        if (track.width() <= 0) return

        // Round to the same second displayed by Media3 in its native timestamp.
        val second = (position.coerceIn(0, duration) + 500L) / 1000L
        if (second != shownSecond || trackWidth != track.width()) {
            shownSecond = second
            trackWidth = track.width()
            label.text = DateUtils.formatElapsedTime(second)
            label.measure(View.MeasureSpec.makeMeasureSpec(track.width(), View.MeasureSpec.AT_MOST),
                View.MeasureSpec.UNSPECIFIED)
        }
        val center = track.left + track.width() * (position.toDouble() / duration).coerceIn(0.0, 1.0)
        val left = (center.roundToInt() - label.measuredWidth / 2)
            .coerceIn(track.left, track.right - label.measuredWidth)
        targetX = left.toFloat()
        label.x = targetX
        label.y = (track.top - dp(4) - label.measuredHeight).toFloat()
        label.visibility = View.VISIBLE
    }

    override fun onScrubStop(timeBar: TimeBar, position: Long, canceled: Boolean) = hide()

    fun hide() {
        duration = 0
        shownSecond = -1
        label.visibility = View.INVISIBLE
    }
}
