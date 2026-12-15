// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.compose.ui.res.painterResource
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable fun SeasonChips(videos:List<Video>,selected:Video,choose:(Video)->Unit,modifier:Modifier=Modifier,search:Boolean=false) {
    val seasons=remember(videos,search) { if(search) VideoGroups.searchSeasons(videos) else VideoGroups.seasons(videos) }
    val seasonCounts = remember(seasons) { seasons.groupingBy { VideoGroups.identity(it.first()).season }.eachCount() }
    if(seasons.size>1) LazyRow(horizontalArrangement=Arrangement.spacedBy(8.dp),modifier=modifier.fillMaxWidth().testTag("seasonPicker")) {
        items(seasons,key={VideoGroups.workKey(it.first())}) { options ->
            val video=options.first();val identity=VideoGroups.identity(video)
            ContentFilterChip(selected=VideoGroups.sameWork(video,selected),onClick={choose(if(search) video else options.firstOrNull { it.source.key==selected.source.key } ?: video)},
                label={Text(identity.label+(if(seasonCounts.getValue(identity.season)>1 && identity.year.isNotEmpty()) " · ${identity.year}" else ""))},
                modifier=Modifier.testTag("season:${identity.season}:${identity.year}"))
        }
    }
}

private const val SourceOpenMillis = 190
private const val SourceCloseMillis = 155

@Composable internal fun SourceChevron(expanded:Boolean, modifier:Modifier=Modifier) {
    val angle = animateFloatAsState(if (expanded) 180f else 0f,
        animationSpec=if (android.animation.ValueAnimator.areAnimatorsEnabled())
            tween(if (expanded) SourceOpenMillis else SourceCloseMillis) else snap(),
        label="sourceChevron")
    Icon(painterResource(R.drawable.ic_chevron_down),if(expanded) "收起来源" else "查看来源",
        modifier.graphicsLayer { rotationZ=angle.value })
}

/** Keep the gap and divider inside the reveal. Never animate the new season's rows out with the old one. */
@Composable internal fun SourceDisclosure(workKey:String, expanded:Boolean, content:@Composable ColumnScope.()->Unit) {
    val panel: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().padding(top=ActionGap),
            verticalArrangement=Arrangement.spacedBy(ActionGap),content=content)
    }
    if (!android.animation.ValueAnimator.areAnimatorsEnabled()) {
        if (expanded) panel()
    } else key(workKey) {
        AnimatedVisibility(visible=expanded,
            enter=expandVertically(tween(SourceOpenMillis),expandFrom=Alignment.Top)+fadeIn(tween(130)),
            exit=shrinkVertically(tween(SourceCloseMillis),shrinkTowards=Alignment.Top)+fadeOut(tween(120))
        ) { panel() }
    }
}

/** Shared source rows for search/detail and player; availability never inferred from metadata. */
@Composable fun SourceChoices(videos:List<Video>,selected:Video?,probes:Map<String,ProbeStatus>,resolutions:Map<String,String>,choose:(Video)->Unit,limit:Int=Int.MAX_VALUE,rowInset:androidx.compose.ui.unit.Dp=12.dp,searchResults:Boolean=false,allowUncheckedDetails:Boolean=false,freshSearchTrials:Set<String> = emptySet(),interactive:Boolean=true,playbackInfo:(Video)->String?={null},playbackLabel:(Video)->String?={null}) {
    val rows = videos.take(limit)
    val sourceRow: @Composable (Video) -> Unit = { video ->
        val key = video.probeKey()
        val status = probes[key]
        SourceChoiceRow(video, status, resolutions[key]?.takeIf { status==ProbeStatus.READY },
            selected?.probeKey()==key, searchResults, key in freshSearchTrials, allowUncheckedDetails && (status==null || status==ProbeStatus.UNCHECKED),
            rowInset, playbackLabel(video),playbackInfo(video), interactive, choose)
    }
    if(searchResults || rows.size>3) {
        // Keep the same keyed list when a fourth provider arrives during an open search.
        androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxWidth().heightIn(max=280.dp)) {
            items(rows,key={it.probeKey()}) { video ->
                if (searchResults && video != rows.first()) HorizontalDivider(Modifier.padding(horizontal=rowInset))
                sourceRow(video)
            }
        }
    } else rows.forEach { video -> key(video.probeKey()) { sourceRow(video) } }
}

@Composable private fun SourceChoiceRow(video:Video,status:ProbeStatus?,resolution:String?,selected:Boolean,
    searchResults:Boolean,freshSearchTrial:Boolean,uncheckedDetails:Boolean,rowInset:androidx.compose.ui.unit.Dp,playbackLabel:String?,playbackInfo:String?,interactive:Boolean,choose:(Video)->Unit) {
    val enabled = !searchResults || status==ProbeStatus.READY || uncheckedDetails
    val qualityText = when {
        resolution!=null -> "实测 · $resolution"
        video.quality.evidence==QualityEvidence.MEASURED -> "最近播放 · ${video.quality.label}"
        video.quality.evidence!=QualityEvidence.UNKNOWN -> video.quality.label
        else -> null
    }
    val label = if(selected) "当前来源" else playbackLabel ?: video.subtitle.split(" · ")
        .map { it.trim() }.filterNot { qualityText!=null && SearchRules.qualityOnly.matches(it) }.joinToString(" · ")
    Surface(onClick={choose(video)},enabled=enabled && interactive,color=if(selected) glassFill(true) else androidx.compose.ui.graphics.Color.Transparent,
        shape=MaterialTheme.shapes.small,modifier=Modifier.fillMaxWidth().testTag("sourceChoice:${video.source.key}:${video.id}")) {
        Row(Modifier.fillMaxWidth().heightIn(min=56.dp).padding(horizontal=rowInset,vertical=8.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                if (searchResults && LocalDensity.current.fontScale > 1.3f) {
                    val style = MaterialTheme.typography.titleSmall
                    Text(playbackLabel.orEmpty(), Modifier.heightIn(min=sourceTextHeight("第3集", style)), style=style)
                }
                Text(video.source.name,style=MaterialTheme.typography.titleSmall,maxLines=2,overflow=TextOverflow.Ellipsis)
                if(searchResults) {
                    val info = listOfNotNull(qualityText, playbackInfo).joinToString(" · ")
                    val style = MaterialTheme.typography.labelSmall
                    val metadata = Modifier.heightIn(min=sourceTextHeight("已看到 01:12", style))
                    Text(info, style=style, color=MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier=if(resolution!=null) metadata.testTag("probeResolution:${video.id}") else metadata)
                } else {
                    if(resolution!=null) Text("实测 · $resolution",style=MaterialTheme.typography.labelSmall,
                        color=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.testTag("probeResolution:${video.id}"))
                    else if(qualityText!=null) QualityBadge(video.quality,lastPlayback=true)
                    if(label.isNotEmpty()) Text(label,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines=1,overflow=TextOverflow.Ellipsis)
                }
            }
            if (searchResults) Column(horizontalAlignment=Alignment.End, modifier=Modifier.widthIn(max=98.dp)) {
                if (LocalDensity.current.fontScale <= 1.3f && playbackLabel != null) Text(playbackLabel,
                    style=MaterialTheme.typography.titleSmall, maxLines=2, overflow=TextOverflow.Ellipsis)
                SearchTrialBadge(status, freshSearchTrial, uncheckedDetails, Modifier.testTag("probe:${video.id}"))
            }
            else MediaProbeIndicator(status,textModifier=Modifier.testTag("probe:${video.id}"))
            if (searchResults && enabled && status == ProbeStatus.READY) PlayDisc(30.dp)
            else if(enabled) Icon(painterResource(R.drawable.ic_chevron_right),null,Modifier.size(18.dp),tint=MaterialTheme.colorScheme.onSurfaceVariant)
            else if (searchResults) Spacer(Modifier.size(30.dp))
        }
    }
}

// Empty text uses different font metrics from the Chinese action and status at large system sizes.
@Composable private fun sourceTextHeight(sample: String, style: androidx.compose.ui.text.TextStyle): androidx.compose.ui.unit.Dp {
    val measurer = rememberTextMeasurer()
    return with(LocalDensity.current) { measurer.measure(sample, style).size.height.toDp() }
}

/** A newly composed READY row starts at full opacity, including rows restored by the lazy list. */
@Composable private fun SearchTrialBadge(status: ProbeStatus?, fresh: Boolean, uncheckedDetails: Boolean, modifier: Modifier) {
    val ready = status == ProbeStatus.READY
    val animate = ready && fresh && android.animation.ValueAnimator.areAnimatorsEnabled()
    val reveal = animateFloatAsState(
        targetValue = if (status == ProbeStatus.CHECKING) 0f else 1f,
        animationSpec = if (animate) tween(150) else snap(),
        label = "sourceVerified"
    )
    val label = when {
        uncheckedDetails -> "未试播"
        status == null || status == ProbeStatus.UNCHECKED -> ""
        else -> status.label
    }
    val style = MaterialTheme.typography.labelMedium
    val measurer = rememberTextMeasurer()
    val textWidth = with(LocalDensity.current) {
        measurer.measure(ProbeStatus.FAILED.label, style).size.width.toDp()
    }
    val activeTint = MaterialTheme.colorScheme.tertiary
    Row(Modifier.graphicsLayer { alpha = if (animate) reveal.value else 1f }
        .padding(vertical=3.dp), verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(3.dp)) {
        if (ready) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(12.dp), tint=activeTint)
        else Spacer(Modifier.size(12.dp))
        Text(label, modifier.widthIn(min=textWidth), style=style,
            color=if (ready) activeTint else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines=1, overflow=TextOverflow.Ellipsis)
    }
}

@Composable internal fun CollectionControls(current:Video,state:PlayerUiState,model:AppModel,choose:(Video)->Unit) {
    val options=remember(current,state.relatedVideos) { VideoGroups.options(current,state.relatedVideos) }
    var sourcesOpen by remember(current.probeKey()) { mutableStateOf(false) }
    Column {
        SeasonChips(options,current,choose,modifier=Modifier.padding(bottom=ActionGap))
        val sources=remember(options,current) { options.filter { VideoGroups.sameWork(it,current) } }
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            GlassTextButton(onClick={sourcesOpen=!sourcesOpen},modifier=Modifier.weight(1f,false).testTag("collectionSources")) { Text(if(sourcesOpen) "收起来源" else "${sources.size} 个来源",maxLines=1) }
            GlassTextButton(onClick={model.related(current,true)},enabled=!state.relatedLoading,modifier=Modifier.testTag("findSeasons")) { if(state.relatedLoading) LoadingStatus("查找中…") else Text("查找更多") }
        }
        SourceDisclosure(current.probeKey(),sourcesOpen) {
            SourceChoices(sources,current,state.probes,state.probeResolutions,choose,interactive=sourcesOpen)
        }
        state.relatedError?.let { Text(it,Modifier.padding(top=ActionGap),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}
