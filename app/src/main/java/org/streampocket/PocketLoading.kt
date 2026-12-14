// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import android.animation.ValueAnimator
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** In-page waits use 28dp; feedback inside a row or control uses 18dp. */
@Composable internal fun PocketLoading(modifier: Modifier = Modifier, compact: Boolean = false,
    color: Color = cinemaColors.ice, progress: (() -> Float)? = null) {
    val size = if (compact) 18.dp else 28.dp
    val stroke = if (compact) 2.dp else 3.dp
    when {
        progress != null -> CircularProgressIndicator(progress, modifier.size(size), color=color, strokeWidth=stroke)
        ValueAnimator.areAnimatorsEnabled() -> CircularProgressIndicator(modifier.size(size), color=color, strokeWidth=stroke)
        // Pausing a spinning Material indicator at frame zero can leave just a dot.
        else -> Canvas(modifier.size(size).progressSemantics()) {
            val width = stroke.toPx()
            inset(width / 2) { drawArc(color, -60f, 260f, false, style = Stroke(width, cap = StrokeCap.Round)) }
        }
    }
}

@Composable internal fun LoadingStatus(text: String, modifier: Modifier = Modifier, progress: (() -> Float)? = null) {
    Row(modifier, verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(ActionGap, Alignment.CenterHorizontally)) {
        PocketLoading(compact=true, progress=progress)
        Text(text, style=MaterialTheme.typography.bodyMedium, color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The ring's center stays fixed even if the explanation wraps or a cancel action is present. */
@Composable internal fun PageLoading(text: String, modifier: Modifier = Modifier, progress: (() -> Float)? = null,
    action: (@Composable () -> Unit)? = null) {
    Column(modifier.fillMaxSize(), horizontalAlignment=Alignment.CenterHorizontally) {
        Spacer(Modifier.weight(1f))
        PocketLoading(progress=progress)
        Column(Modifier.weight(1f).padding(horizontal=PageGutter).verticalScroll(rememberScrollState()),
            horizontalAlignment=Alignment.CenterHorizontally, verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Spacer(Modifier.height(4.dp))
            Text(text, style=MaterialTheme.typography.bodyMedium, color=MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign=TextAlign.Center)
            action?.invoke()
        }
    }
}

/** Only the paint interpolates. Accessibility and the numeric readout use the latest sample. */
@Composable internal fun TransferProgress(modifier: Modifier = Modifier, progress: Float? = null) {
    val track = modifier.fillMaxWidth().height(3.dp)
    val colors = cinemaColors
    val rail = MaterialTheme.colorScheme.onSurface.copy(alpha = .14f)
    val motion = ValueAnimator.areAnimatorsEnabled()
    if (progress == null) {
        if (motion) LinearProgressIndicator(track, color = colors.ice, trackColor = rail)
        else Spacer(track.progressSemantics().drawWithCache {
            val radius = CornerRadius(size.height / 2)
            onDrawBehind { drawRoundRect(rail, cornerRadius = radius) }
        })
        return
    }
    val target = progress.coerceIn(0f, 1f)
    val fill = if (motion) animateFloatAsState(target, tween(180, easing = LinearOutSlowInEasing),
        label = "transferProgress") else null
    val glint = MaterialTheme.colorScheme.surface
    Spacer(track.progressSemantics(target).drawWithCache {
        val radius = CornerRadius(size.height / 2)
        val light = Brush.horizontalGradient(colors.tabIndicator)
        onDrawBehind {
            drawRoundRect(rail, cornerRadius = radius)
            // A fresh search or retry can reset progress. Never show the last job's head start.
            val end = size.width * minOf(target, fill?.value ?: target)
            if (end > 0f) {
                inset(0f, 0f, size.width - end, 0f) { drawRoundRect(light, cornerRadius = radius) }
                // The highlight is driven by the remaining distance to the actual sample.
                // Once the network stops, there is no cosmetic animation left running.
                val remaining = size.width * target - end
                if (remaining > 0f && end > size.height) drawCircle(glint, size.height * .28f,
                    Offset(end - size.height / 2, center.y), alpha = (remaining / size.height).coerceIn(0f, .7f))
            }
        }
    })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun PocketRefreshBox(refreshing: Boolean, onRefresh: () -> Unit, modifier: Modifier,
    content: @Composable BoxScope.() -> Unit) {
    val state = rememberPullToRefreshState()
    PullToRefreshBox(refreshing, onRefresh, modifier.clipToBounds(), state=state, indicator={
        if (state.distanceFraction > 0f) {
            Surface(Modifier.align(Alignment.TopCenter).graphicsLayer {
                translationY = (-40.dp + 48.dp * state.distanceFraction.coerceIn(0f, 1f)).toPx()
            }.size(40.dp), shape=CircleShape, color=MaterialTheme.colorScheme.surfaceContainerHigh) {
                Box(contentAlignment=Alignment.Center) {
                    PocketLoading(compact=true, progress=if (refreshing) null else ({ state.distanceFraction.coerceIn(0f, 1f) }))
                }
            }
        }
    }, content=content)
}
