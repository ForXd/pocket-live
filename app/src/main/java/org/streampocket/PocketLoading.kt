// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** In-page waits use 28dp; feedback inside a row or control uses 18dp. */
@Composable internal fun PocketLoading(modifier: Modifier = Modifier, compact: Boolean = false,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant, progress: (() -> Float)? = null) {
    val size = if (compact) 18.dp else 28.dp
    val stroke = if (compact) 2.dp else 3.dp
    if (progress == null) CircularProgressIndicator(modifier.size(size), color=color, strokeWidth=stroke)
    else CircularProgressIndicator(progress, modifier.size(size), color=color, strokeWidth=stroke)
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

@Composable internal fun TransferProgress(modifier: Modifier = Modifier, progress: (() -> Float)? = null) {
    val track = modifier.fillMaxWidth().height(3.dp)
    val colors = MaterialTheme.colorScheme
    if (progress == null) LinearProgressIndicator(track, color=colors.onSurfaceVariant, trackColor=colors.outlineVariant)
    else LinearProgressIndicator(progress, track, color=colors.onSurfaceVariant, trackColor=colors.outlineVariant)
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
