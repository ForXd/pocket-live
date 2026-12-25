// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.compose.ui.res.painterResource
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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

private const val SourceOpenMillis = 255
private const val SourceCloseMillis = 190

@Composable internal fun SourceChevron(expanded:Boolean, modifier:Modifier=Modifier) {
    val angle = animateFloatAsState(if (expanded) 180f else 0f,
        animationSpec=if (android.animation.ValueAnimator.areAnimatorsEnabled())
            tween(if (expanded) SourceOpenMillis else SourceCloseMillis) else snap(),
        label="sourceChevron")
    Icon(painterResource(R.drawable.ic_chevron_down),if(expanded) "收起来源" else "查看来源",
        modifier.graphicsLayer { rotationZ=angle.value })
}

/** Keep the gap and divider inside the reveal. Never animate the new season's rows out with the old one. */
@Composable internal fun SourceDisclosure(
    workKey: String, expanded: Boolean, gap: Dp = ActionGap,
    content: @Composable ColumnScope.(settled: Boolean) -> Unit
) {
    val panel: @Composable (Boolean) -> Unit = { settled ->
        Column(Modifier.fillMaxWidth().padding(top = gap), verticalArrangement = Arrangement.spacedBy(gap)) {
            content(settled)
        }
    }
    if (!android.animation.ValueAnimator.areAnimatorsEnabled()) {
        if (expanded) panel(true)
    } else key(workKey) {
        val visibility = remember { MutableTransitionState(expanded) }
        visibility.targetState = expanded
        AnimatedVisibility(visibleState = visibility,
            enter = expandVertically(tween(SourceOpenMillis), expandFrom = Alignment.Top) + fadeIn(tween(165, delayMillis = 35)),
            exit = shrinkVertically(tween(SourceCloseMillis), shrinkTowards = Alignment.Top) + fadeOut(tween(115))
        ) { panel(expanded && visibility.isIdle) }
    }
}

/** Shared source rows for search/detail and player; availability never inferred from metadata. */
@Composable fun SourceChoices(
    videos: List<Video>, selected: Video?, probes: Map<String, ProbeStatus>, resolutions: Map<String, String>,
    choose: (Video) -> Unit, limit: Int = Int.MAX_VALUE, rowInset: Dp = 12.dp, searchResults: Boolean = false,
    sourceFocus: FocusRequester? = null, allowUncheckedDetails: Boolean = false, freshSearchTrials: Set<String> = emptySet(), interactive: Boolean = true,
    playbackInfo: (Video) -> String? = { null }, playbackRecord: (Video) -> Playback? = { null },
    playbackLabel: (Video, Playback?) -> String? = { _, _ -> null }
) {
    val rows = videos.take(limit)
    val sourceRow: @Composable (Video) -> Unit = { video ->
        val key = video.probeKey()
        val status = probes[key]
        val resolution = resolutions[key]?.takeIf { status == ProbeStatus.READY }
        val quality = when {
            resolution != null -> "实测 · $resolution"
            video.quality.evidence == QualityEvidence.MEASURED -> "最近播放 · ${video.quality.label}"
            video.quality.evidence != QualityEvidence.UNKNOWN -> video.quality.label
            else -> null
        }
        val target = Modifier.fillMaxWidth().then(if (searchResults) Modifier.tvItem("source:$key") else Modifier).testTag("sourceChoice:${video.source.key}:${video.id}")
        if (searchResults) {
            val saved = playbackRecord(video)
            SearchSourceRow(video, status, quality, resolution != null, key in freshSearchTrials,
                allowUncheckedDetails && (status == null || status == ProbeStatus.UNCHECKED),
                saved, playbackLabel(video, saved), playbackInfo(video), rowInset, interactive, target, choose)
        } else {
            val current = selected?.probeKey() == key
            val label = if (current) "当前来源" else video.subtitle.split(" · ").map { it.trim() }
                .filterNot { quality != null && SearchRules.qualityOnly.matches(it) }.joinToString(" · ")
            Surface(onClick = { choose(video) }, enabled = interactive, modifier = target,
                color = if (current) MaterialTheme.colorScheme.tertiaryContainer else Color.Transparent,
                shape = MaterialTheme.shapes.medium) {
                Row(Modifier.heightIn(min=56.dp).padding(horizontal = rowInset, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(video.source.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (resolution != null) Text("实测 · $resolution", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("probeResolution:${video.id}"))
                        else if (quality != null) QualityBadge(video.quality, lastPlayback = true)
                        if (label.isNotEmpty()) Text(label, style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    MediaProbeIndicator(status, textModifier = Modifier.testTag("probe:${video.id}"))
                }
            }
        }
    }
    if (searchResults || rows.size > 3) {
        // Keep the same keyed list when a fourth provider arrives during an open search.
        val maxHeight = if (LocalDensity.current.fontScale > 1.3f) 384.dp else 304.dp
        val list = rememberLazyListState()
        // Attach to the list, not a row which may be outside the lazy viewport.
        val focus = if (sourceFocus != null) {
            val ready = rows.indexOfFirst { probes[it.probeKey()] == ProbeStatus.READY }
            LaunchedEffect(ready >= 0) {
                if (ready >= 0 && list.firstVisibleItemIndex == 0 &&
                    list.layoutInfo.visibleItemsInfo.none { it.index == ready }) list.scrollToItem(ready)
            }
            Modifier.focusRequester(sourceFocus)
        } else Modifier
        androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxWidth().heightIn(max = maxHeight).then(focus), state = list) {
            items(rows, key = { it.probeKey() }) { video ->
                if (searchResults && video != rows.first()) ContentDivider(Modifier.padding(horizontal = rowInset))
                sourceRow(video)
            }
        }
    } else rows.forEach { video -> key(video.probeKey()) { sourceRow(video) } }
}

/** Reserve the action and status slots while a trial runs. A result never moves the next tap target. */
@Composable private fun SearchSourceRow(
    video: Video, status: ProbeStatus?, quality: String?, measured: Boolean, fresh: Boolean,
    unchecked: Boolean, record: Playback?, action: String?, line: String?, inset: Dp,
    interactive: Boolean, modifier: Modifier, choose: (Video) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val ready = status == ProbeStatus.READY
    val interactions = remember { MutableInteractionSource() }
    val progress = record?.takeIf { it.canResume }?.let { HistoryGroups.breakpointLabel(it.position) }
    val track = line?.takeUnless { it == video.source.name || it.isBlank() }
    val description = listOfNotNull(quality, track).joinToString(" · ")
    Surface(onClick = { choose(video) }, enabled = interactive && (ready || unchecked),
        color = Color.Transparent, interactionSource = interactions, modifier = modifier) {
        BoxWithConstraints(Modifier.padding(horizontal = inset, vertical = 12.dp)) {
            val stacked = maxWidth < 264.dp * LocalDensity.current.fontScale
            val detail = listOfNotNull(progress, description.ifEmpty { null })
                .joinToString(if (stacked) "\n" else " · ").ifEmpty { SearchRules.metadata(video) }
            val nameStyle = MaterialTheme.typography.titleMedium
            val actionStyle = MaterialTheme.typography.titleSmall
            val infoStyle = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum")
            val info = Modifier.heightIn(min = sourceTextHeight("实测", infoStyle))
            val badge: @Composable () -> Unit = {
                SearchTrialBadge(status, fresh, unchecked, Modifier.testTag("probe:${video.id}"))
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (stacked) Text(action.orEmpty(), Modifier.heightIn(min = sourceTextHeight("继续第3集", actionStyle)),
                        style = actionStyle, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(video.source.name, style = nameStyle, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(detail, if (measured) info.testTag("probeResolution:${video.id}") else info,
                        style = infoStyle, color = colors.onSurfaceVariant, minLines = if (stacked) 2 else 1,
                        maxLines = if (stacked) 2 else 1, overflow = TextOverflow.Ellipsis)
                    if (stacked) badge()
                }
                if (!stacked) Column(Modifier.widthIn(max = 108.dp), horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(action.orEmpty(), Modifier.heightIn(min = sourceTextHeight("继续第3集", actionStyle)),
                        style = actionStyle, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    badge()
                }
                Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                    when {
                        ready -> PlayDisc(36.dp, Modifier.pressFeedback(interactions), record,
                            icon = if (record?.watchedToEnd == true) R.drawable.ic_replay else R.drawable.ic_play)
                        unchecked -> Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(20.dp), tint = colors.onSurfaceVariant)
                        status == ProbeStatus.CHECKING -> PocketLoading(compact = true)
                        status == ProbeStatus.FAILED -> Icon(painterResource(R.drawable.ic_alert), null, Modifier.size(19.dp), tint = colors.error)
                    }
                }
            }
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
        status == null || status == ProbeStatus.UNCHECKED -> "未试播"
        else -> status.label
    }
    val style = MaterialTheme.typography.labelMedium
    val activeTint = playbackSuccess
    Row(Modifier.graphicsLayer { alpha = if (animate) reveal.value else 1f }
        .heightIn(min=sourceTextHeight("试播中", style)), verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(3.dp)) {
        if (ready) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(12.dp), tint=activeTint)
        else Spacer(Modifier.size(12.dp))
        Text(label, modifier, style=style,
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
