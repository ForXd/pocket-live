// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.lifecycle.compose.collectAsStateWithLifecycle

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable fun DetailScreen(detail:Detail,model:AppModel,searchSources:(String)->Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val progress = remember(detail.video,state.saved.history) { episodeProgress(detail.video,state.saved.history) }
    val key = detail.video.probeKey()
    val verified = state.probeEpisodes[key]
    val recent = remember(detail,state.saved.history,state.lineTrials[key]) {
        detailResume(detail,state.saved.history)?.playback?.takeUnless {
            state.lineTrials[key]?.get(it.episode.url)?.status == ProbeStatus.FAILED
        }
    }
    val lines = remember(detail) { detail.lines.filter { it.episodes.isNotEmpty() } }
    val primary = recent?.episode ?: verified?.let { match -> lines.firstNotNullOfOrNull { l -> l.episodes.find { it.url==match.url } } }
        ?: lines.firstOrNull { it.name == state.probeLines[detail.video.probeKey()] }?.episodes?.firstOrNull()
        ?: lines.firstOrNull()?.episodes?.firstOrNull()
    var choosing by rememberSaveable(detail.video.id,detail.video.source.key) { mutableStateOf(false) }
    var expanded by rememberSaveable(detail.video.id,detail.video.source.key) { mutableStateOf(false) }
    val synopsis = remember(detail.description) { detail.description.replace("&nbsp;"," ",ignoreCase=true).replace('\u00a0',' ').trim() }

    if(choosing) HandleOnlySheet(onDismissRequest={choosing=false}) {
        var selected by rememberSaveable { mutableIntStateOf(lines.indexOfFirst { line -> line.episodes.any { it.url==primary?.url } }.coerceAtLeast(0)) }
        Column(Modifier.fillMaxWidth().padding(horizontal=PageGutter,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            SheetHeading("选集") { choosing=false }
            if(lines.size>1) LazyRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                items(lines.size) { i ->
                    val line=lines[i]
                    val status=state.lineTrials[detail.video.probeKey()]?.get(line.episodes.first().url)?.status
                    ContentFilterChip(i==selected,{selected=i},modifier=Modifier.testTag("detailLine:$i"),
                        label={Text(listOfNotNull(line.name,status?.label).joinToString(" · "))})
                }
            }
            PlaybackEpisodeGrid(lines.getOrNull(selected)?.episodes.orEmpty(),primary?.url.orEmpty(),{ episode ->
                choosing=false
                model.play(detail.video,episode)
            },progress,Modifier.weight(1f,false))
        }
    }
    val motion=LocalCardReturn.current
    val film = lines.singleOrNull()?.episodes?.singleOrNull()?.name in listOf("正片", "电影", "播放")
    WorkPage(detail.video, model, { motion.commit(model::closeDetail) }, modifier=Modifier.testTag("detailGrid"),
        detail=detail.facts.ifBlank { SearchRules.metadata(detail.video) },
        ratingSource=if (film) detail.video.source.name else "片源评分") {
        val quality = primary?.quality
        val resolution = when {
            quality?.evidence == QualityEvidence.MEASURED -> quality.label
            primary != null && verified?.url == primary.url && state.probeResolutions[detail.video.probeKey()] != null ->
                state.probeResolutions.getValue(detail.video.probeKey())
            quality != null && quality.evidence != QualityEvidence.UNKNOWN -> quality.label
            else -> detail.video.quality.takeIf {
                it.evidence == QualityEvidence.SOURCE_LABEL || it.evidence == QualityEvidence.API_DIMENSIONS
            }?.label
        }
        val resume = recent != null && !recent.watchedToEnd && recent.position > 0 && detail.video.source.kind != SourceKind.LIVE
        val playLabel = primary?.let { episodeAction(detail.video,it,recent) } ?: "暂无可播放剧集"
        val standardText = androidx.compose.ui.platform.LocalDensity.current.fontScale <= 1.3f
        val inlineSearch = standardText && (film || windowSizeDp().width >= 360.dp)
        val metadata = listOfNotNull(
            recent?.takeIf { resume }?.let { if (film) it.timeLabel() else HistoryGroups.breakpointLabel(it.position) },
            detail.video.source.name.takeIf { it.isNotBlank() && (!film || detail.video.rating == null) }, resolution
        ).joinToString(" · ")
        if (primary == null) {
            Text("暂无可播放剧集", style=MaterialTheme.typography.bodyMedium)
            SourceSearch("查找其他片源", Modifier.testTag("detailSearchSources")) { searchSources(detail.video.title) }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.spacedBy(8.dp),
                verticalAlignment=Alignment.CenterVertically) {
                val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                Row(Modifier.weight(1f).heightIn(min=IconTarget).testTag("detailPlay")
                    .clickable(interaction, indication=null, role=androidx.compose.ui.semantics.Role.Button) {
                        model.play(detail.video, primary)
                    }, verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(9.dp)) {
                    val replay = recent?.watchedToEnd == true
                    PlayDisc(48.dp,
                        Modifier.pressFeedback(interaction).then(if (resume) Modifier.testTag("detailProgress") else Modifier),
                        playback = recent,
                        label = when { replay -> "重新播放"; resume -> "继续观看"; else -> "立即播放" },
                        icon = if (replay) R.drawable.ic_replay else R.drawable.ic_play)
                    Column(Modifier.weight(1f), verticalArrangement=Arrangement.spacedBy(2.dp)) {
                        Text(playLabel, style=MaterialTheme.typography.titleMedium, maxLines=2, overflow=TextOverflow.Ellipsis)
                        if (metadata.isNotBlank()) Text(metadata, style=MaterialTheme.typography.bodySmall,
                            color=MaterialTheme.colorScheme.onSurfaceVariant, maxLines=2, overflow=TextOverflow.Ellipsis)
                    }
                }
                if (!film) GlassButton(onClick = { choosing = true }, modifier = Modifier.testTag("detailEpisodes"),
                    contentPadding = PaddingValues(horizontal = 12.dp), colors = sourceButtonColors()) {
                    if (standardText) {
                        Icon(painterResource(R.drawable.ic_episodes), null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text("选集")
                }
                if (inlineSearch) {
                    if (film) SourceSearch("搜索片源", Modifier.testTag("detailSearchSources")) { searchSources(detail.video.title) }
                    else GlassIconButton(onClick = { searchSources(detail.video.title) },
                        modifier = Modifier.testTag("detailSearchSources"), accent = true,
                        colors = accentButtonColors()) { Icon(painterResource(R.drawable.ic_search), "搜索片源") }
                }
            }
            if (!inlineSearch) SourceSearch("搜索片源", Modifier.fillMaxWidth().testTag("detailSearchSources")) {
                searchSources(detail.video.title)
            }
        }
        if(synopsis.isNotEmpty()) Column(Modifier.fillMaxWidth()) {
            ContentDivider()
            var overflow by remember(synopsis) { mutableStateOf(false) }
            Row(verticalAlignment=Alignment.CenterVertically,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)) {
                Text("剧情简介",Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
                if(expanded || overflow) GlassTextButton(onClick={expanded=!expanded}) { Text(if(expanded) "收起简介" else "展开简介") }
            }
            Text(synopsis,
                maxLines=if(expanded) Int.MAX_VALUE else 5,overflow=TextOverflow.Ellipsis,
                onTextLayout={if(!expanded) overflow=it.hasVisualOverflow},style=MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.secondary)

        }
    }
}
