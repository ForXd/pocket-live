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
internal fun episodeProgress(video:Video,history:List<History>):Map<String,Playback> = history
    .filter { it.playback.video.source.key==video.source.key && it.playback.video.id==video.id }
    .sortedBy { it.updated }.associate { it.playback.episode.url to it.playback }

/** Unknown legacy durations never imply an invented percentage or a loading animation. */
@Composable internal fun WatchProgress(playback:Playback,modifier:Modifier=Modifier) {
    val fraction = watchFraction(playback) ?: return
    if (playback.watchedToEnd) return
    LinearProgressIndicator(
        progress = { fraction }, modifier = modifier.fillMaxWidth().height(3.dp)
            .semantics { stateDescription = "已看 ${(fraction * 100).toInt()}%" },
        color = MaterialTheme.colorScheme.primary,
        trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha=.12f),
        gapSize = 0.dp, drawStopIndicator = {}
    )
}

/** Keep watch progress separate from selection and the episode title. */
@Composable internal fun EpisodeProgressButton(episode:Episode,playback:Playback?,selected:Boolean,onClick:()->Unit,
    modifier:Modifier=Modifier,showQuality:Boolean=false) {
    val fraction=playback?.let(::watchFraction)
    val label=playback?.let { if(fraction==null) "已看过" else if(fraction>=1f) "已看完" else "已看 ${(fraction*100).toInt()}%" }
    val colors = MaterialTheme.colorScheme
    Surface(onClick=onClick,shadowElevation=2.dp,shape=MaterialTheme.shapes.medium,
        color=if (selected) colors.primaryContainer else colors.surfaceContainerLow,
        border=BorderStroke(1.dp, if(selected) colors.primary else colors.outlineVariant.copy(alpha=.45f)),
        contentColor=if (selected) colors.onPrimaryContainer else colors.onSurface,
        modifier=modifier.semantics { this.selected=selected; if(label!=null) stateDescription=label }) {
        val fillColor=(if (selected) colors.primary else colors.onSurface).copy(alpha=.10f)
        Column(Modifier.fillMaxWidth().drawBehind {
            if(fraction!=null && fraction>0f) drawRect(fillColor,size=androidx.compose.ui.geometry.Size(size.width*fraction,size.height))
        }.padding(horizontal=8.dp,vertical=8.dp),
            verticalArrangement=Arrangement.spacedBy(4.dp,androidx.compose.ui.Alignment.CenterVertically)) {
            Text(episode.name,style=MaterialTheme.typography.labelLarge,maxLines=2,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            val quality=episode.quality.takeIf { showQuality && it.evidence!=QualityEvidence.UNKNOWN }
            val secondary=label ?: quality?.let { if(it.pixels>0) "${it.pixels}p" else it.sourceLabel }
                ?: if (selected) "当前集" else ""
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (selected) Icon(painterResource(R.drawable.ic_play), null, Modifier.size(14.dp))
                Text(secondary,modifier=Modifier.semantics { quality?.let { stateDescription=it.label } },
                    style=MaterialTheme.typography.labelSmall,color=if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
                    minLines=1,maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
        }
    }
}
