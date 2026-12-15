// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Keep a quiet gap between the face and the progress arc. No arc for unknown durations. */
@Composable internal fun PlayDisc(
    size: Dp, modifier: Modifier = Modifier, playback: Playback? = null,
    label: String? = null, icon: Int = R.drawable.ic_play
) {
    val colors = MaterialTheme.colorScheme
    val accent = accentIcon
    val fraction = playback?.let(::watchFraction)?.takeIf { it > 0f && it < 1f }
    Box(modifier.size(size).semantics {
        if (fraction != null) {
            stateDescription = watchDescription(fraction)
            progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
        }
    }.drawBehind {
        val unit = this.size.minDimension / 56f
        drawCircle(colors.primary, unit * if (fraction == null) 26f else 22f)
        if (fraction != null) {
            val radius = 26.6f * unit
            drawCircle(colors.onSurfaceVariant.copy(alpha=.19f), radius, style=Stroke(1.8f * unit))
            drawArc(accent, -90f, 360f * fraction, false, center - Offset(radius, radius),
                Size(radius * 2, radius * 2), style=Stroke(2.6f * unit, cap=StrokeCap.Round))
        }
    }, contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), label, Modifier.size(size * .46f), tint = colors.onPrimary)
    }
}

@Composable internal fun DiscButton(
    label: String, size: Dp, playback: Playback?, modifier: Modifier = Modifier,
    icon: Int = R.drawable.ic_play, onClick: () -> Unit
) {
    val interactions = remember { MutableInteractionSource() }
    Box(modifier.sizeIn(minWidth = IconTarget, minHeight = IconTarget)
        .clickable(interactions, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center) {
        PlayDisc(size, Modifier.pressFeedback(interactions), playback, label, icon)
    }
}
