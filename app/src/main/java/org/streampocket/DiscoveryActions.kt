// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Use the newest episode of each work. A finished episode must not resurrect an earlier one. */
internal fun Saved.homeResume(): History? {
    if (!showContinueWatching || history.isEmpty()) return null
    val enabled = enabledSources(SourceKind.VOD).filterNot { it.adult }.mapTo(mutableSetOf()) { it.key }
    val seen = mutableSetOf<String>()
    return history.sortedByDescending { it.updated }.firstOrNull { record ->
        val p = record.playback
        p.video.source.kind == SourceKind.VOD && !p.video.source.adult &&
            seen.add(VideoGroups.familyKey(p.video)) && p.video.source.key in enabled &&
            p.canResume
    }
}

@Composable
internal fun ContinueWatching(history: History, model: AppModel) {
    val playback = history.playback
    val colors = MaterialTheme.colorScheme
    val largeText = LocalDensity.current.fontScale > 1.3f
    ContentCard(Modifier.fillMaxWidth().testTag("homeResume"), onClick = { model.resume(history) }) {
        Row(Modifier.fillMaxWidth().background(Brush.horizontalGradient(
            listOf(colors.surfaceContainerLow, colors.secondaryContainer.copy(alpha = .44f), colors.primaryContainer.copy(alpha = .78f))))
            .padding(start = 10.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Poster(playback.video, model, Modifier.size(48.dp, 62.dp), shape = MaterialTheme.shapes.medium)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(playback.video.title, style = MaterialTheme.typography.titleMedium, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
                val details = listOf(playback.episode.name, HistoryGroups.progress(history)).filter { it.isNotBlank() }
                val lines = if (largeText) details else listOf(details.joinToString(" · "))
                lines.forEach { line ->
                    Text(line, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                        maxLines = if (largeText) 1 else 2, overflow = TextOverflow.Ellipsis)
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
                    watchFraction(playback)?.let { fraction ->
                        CircularProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxSize(),
                            color = colors.primary, trackColor = colors.primary.copy(alpha = .2f), strokeWidth = 2.dp)
                    }
                    Icon(painterResource(R.drawable.ic_play), if (largeText) "继续观看" else null, Modifier.size(20.dp), tint = colors.primary)
                }
                if (!largeText) Text("继续观看", style = MaterialTheme.typography.labelMedium, color = colors.primary)
            }
        }
    }
}

/** Tap to advance. Horizontal drags continue to belong to the three discovery tabs. */
@Composable
internal fun SpotlightControls(index: Int, count: Int, next: () -> Unit) {
    if (count <= 1) return
    val narrow = LocalDensity.current.fontScale > 1.3f
    Row(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color(0x77050505), Color.Transparent)))
        .padding(start = 20.dp, end = 8.dp, top = 4.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        // Keep the indicator footprint fixed. Changing the active slot only invalidates drawing.
        val weights = List(count) { i ->
            animateFloatAsState(if (i == index) 1f else 0f, tween(180), label = "spotlightPage")
        }
        Spacer(Modifier.size(18.dp + 9.dp * (count - 1), 4.dp).drawBehind {
            val radius = CornerRadius(size.height / 2)
            var x = 0f
            for (i in weights.indices) {
                val amount = weights[i].value
                val width = (5 + 13 * amount).dp.toPx()
                val left = if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) size.width - x - width else x
                drawRoundRect(Color.White.copy(alpha = .64f + .36f * amount), Offset(left, 0f), Size(width, size.height), radius)
                x += width + 4.dp.toPx()
            }
        })
        SpotlightButton(onClick = next, modifier = Modifier.testTag("nextSpotlight").semantics {
            stateDescription = "第 ${index + 1} 部，共 $count 部"
        }) {
            Icon(painterResource(R.drawable.ic_shuffle), if (narrow) "换一部" else null, Modifier.size(16.dp), tint = Color.White)
            if (!narrow) Text("换一部", style = MaterialTheme.typography.labelMedium, color = Color.White)
        }
    }
}
