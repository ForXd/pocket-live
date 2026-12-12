// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp

internal val Playback.watchedToEnd: Boolean
    get() = video.source.kind != SourceKind.LIVE && duration > 0 && position >= duration

internal val Playback.canResume: Boolean
    get() = video.source.kind == SourceKind.VOD && position > 0 && !watchedToEnd

internal fun watchFraction(p:Playback):Float? = if(p.video.source.kind==SourceKind.LIVE || p.duration<=0) null
    else (p.position.toDouble()/p.duration).coerceIn(0.0,1.0).toFloat()
internal fun watchDescription(fraction: Float) = when {
    fraction >= 1f -> "已看完"
    fraction < .01f -> "已开始"
    else -> "已看 ${(fraction * 100).toInt()}%"
}

internal fun episodeProgress(video:Video,history:List<History>):Map<String,Playback> = history
    .filter { it.playback.video.source.key==video.source.key && it.playback.video.id==video.id }
    .sortedBy { it.updated }.associate { it.playback.episode.url to it.playback }

/** Unknown legacy durations never imply an invented percentage or a loading animation. */
@Composable internal fun WatchProgress(playback:Playback,modifier:Modifier=Modifier) {
    val fraction = watchFraction(playback) ?: return
    if (playback.watchedToEnd || fraction <= 0f) return
    LinearProgressIndicator(
        progress = { fraction }, modifier = modifier.fillMaxWidth().height(3.dp)
            .semantics { stateDescription = watchDescription(fraction) },
        color = MaterialTheme.colorScheme.primary,
        trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha=.12f),
        gapSize = 0.dp, drawStopIndicator = {}
    )
}

/** Keep watch progress separate from selection and the episode title. */
@Composable internal fun EpisodeProgressButton(episode:Episode,playback:Playback?,selected:Boolean,onClick:()->Unit,
    modifier:Modifier=Modifier,showQuality:Boolean=false) {
    val fraction=playback?.let(::watchFraction)
    val label = when {
        playback == null || playback.position <= 0L -> null
        fraction == null -> "已看过"
        fraction < .01f && selected -> null
        else -> watchDescription(fraction)
    }
    val colors = MaterialTheme.colorScheme
    Surface(onClick=onClick,shadowElevation=0.dp,shape=MaterialTheme.shapes.medium,
        color=if (selected) colors.primaryContainer else colors.surfaceContainerLow,
        border=BorderStroke(1.dp, if(selected) colors.primary else colors.outlineVariant.copy(alpha=.45f)),
        contentColor=if (selected) colors.onPrimaryContainer else colors.onSurface,
        modifier=modifier.semantics { this.selected=selected; if(label!=null) stateDescription=label }) {
        val secondary = label ?: if (selected) "当前集" else null
        val quality = episode.quality.takeIf { showQuality && it.evidence != QualityEvidence.UNKNOWN }
        val info = secondary ?: quality?.let { if (it.pixels > 0) "${it.pixels}p" else it.sourceLabel }
        Column(Modifier.fillMaxWidth().drawBehind {
            if (fraction != null && fraction > 0 && fraction < 1) {
                val start = 10.dp.toPx()
                val y = size.height - 4.dp.toPx()
                val stop = start + (size.width - 2 * start).coerceAtLeast(0f) * fraction
                drawLine(colors.onSurfaceVariant, androidx.compose.ui.geometry.Offset(start, y),
                    androidx.compose.ui.geometry.Offset(stop, y), 2.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
            }
        }.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)) {
            Text(episode.name,style=MaterialTheme.typography.labelLarge,maxLines=2,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            if (info != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (selected) Icon(painterResource(R.drawable.ic_play), null, Modifier.size(13.dp))
                Text(info, modifier=Modifier.semantics { quality?.let { stateDescription=it.label } },
                    style=MaterialTheme.typography.labelSmall,color=if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
                    maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
        }
    }
}
