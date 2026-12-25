// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Dp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private val ResultInset = 12.dp
private val resultCoverWidth
    @Composable get() = if (LocalDensity.current.fontScale > 1.3f || windowSizeDp().height < 480.dp) 60.dp else 80.dp

@Composable internal fun SearchResultPlaceholder() {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().background(colors.surfaceContainerLow, ContentCardShape)
        .padding(ResultInset).testTag("searchResultPlaceholder"),
        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Spacer(Modifier.width(resultCoverWidth).aspectRatio(2f/3f)
            .background(colors.surfaceContainerHigh, MaterialTheme.shapes.medium))
        Column(Modifier.weight(1f).padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            for (width in listOf(.7f, .5f, .32f)) {
                Spacer(Modifier.fillMaxWidth(width).height(12.dp).background(colors.surfaceContainerHigh, MaterialTheme.shapes.small))
            }
        }
    }
}

@Composable internal fun SearchWorkCard(
    group: List<Video>, state: UiState, model: AppModel, expandedWork: String?,
    expand: (String?) -> Unit, modifier: Modifier = Modifier, bottomInset: Dp = 0.dp, initialFocus: Boolean = false, onRevealed: () -> Unit = {}
) {
    val family = VideoGroups.familyKey(group.first())
    var selectedWork by rememberSaveable(family) {
        mutableStateOf(state.probeWork?.takeIf { key -> group.any { VideoGroups.workKey(it) == key } }
            ?: VideoGroups.workKey(group.first()))
    }
    LaunchedEffect(state.detail?.video) {
        state.detail?.video?.takeIf { VideoGroups.familyKey(it) == family }?.let { selectedWork = VideoGroups.workKey(it) }
    }
    val options = remember(selectedWork, group) { VideoGroups.searchSources(selectedWork, group).ifEmpty { listOf(group.first()) } }
    val expanded = expandedWork != null && options.any { VideoGroups.workKey(it) == expandedWork }
    var reveal by remember(selectedWork) { mutableStateOf(false) }
    val video = options.first()
    val anchor = rememberPosterAnchor(video, model)
    val playable = state.readySourceCount(options)
    val failed = options.count { state.probes[it.probeKey()] == ProbeStatus.FAILED }
    val running = state.probeRunning && state.probeWork == selectedWork
    val limitReached = playable >= ProbePolicy.SEARCH_READY_LIMIT
    val summary = when {
        !expanded || options.size == 1 -> null
        playable == options.size -> "均可播放"
        playable > 0 -> "$playable 个可播放"
        failed == options.size -> "均不可播放"
        running -> "正在试播"
        else -> "还有未试播的来源"
    }
    val colors = MaterialTheme.colorScheme
    val sourceFocus = if (isTelevision) remember { FocusRequester() } else null
    Column(modifier.fillMaxWidth().testTag("searchGroup:$family").clip(ContentCardShape)
        .background(colors.surfaceContainerLow)) {
        ResultHeader(video, anchor, options.size, summary, playable > 0, expanded, initialFocus, sourceFocus.takeIf { expanded && playable > 0 },
            open = { anchor.open(video) { model.open(video) } },
            toggle = {
                model.pinSearchOrder()
                reveal = !expanded
                expand(if (expanded) null else selectedWork)
            })
        SeasonChips(group, video, { selectedWork = VideoGroups.workKey(it); expand(null) },
            Modifier.padding(horizontal = ResultInset).padding(bottom = 8.dp), search = true)
        SourceDisclosure(selectedWork, expanded, gap = 0.dp) { settled ->
            // Reveal only the first action after a deliberate tap, never on playback return or a probe update.
            val firstSource = remember { BringIntoViewRequester() }
            val density = LocalDensity.current
            LaunchedEffect(settled, reveal) {
                if (settled && reveal) {
                    val visible = with(density) { ((if (fontScale > 1.3f) 220.dp else 80.dp) + bottomInset).toPx() }
                    firstSource.bringIntoView(Rect(0f, 0f, 1f, visible))
                    onRevealed()
                    reveal = false
                }
            }
            // Preserve focus and row order as late providers join an already open result.
            var previousKeys by rememberSaveable(selectedWork) { mutableStateOf<List<String>>(emptyList()) }
            val byKey = remember(options) { options.associateBy { it.probeKey() } }
            val orderedKeys = remember(previousKeys, byKey) {
                (previousKeys.filter { it in byKey } + byKey.keys).distinct()
            }
            SideEffect { if (previousKeys != orderedKeys) previousKeys = orderedKeys }
            val ordered = remember(orderedKeys, byKey) { orderedKeys.map { byKey.getValue(it) } }
            HorizontalDivider(Modifier.bringIntoViewRequester(firstSource).padding(horizontal = 16.dp), color = colors.outlineVariant.copy(alpha = .65f))
            SourceChoices(ordered, state.detail?.video, state.probes, state.probeResolutions,
                { choice -> if (!model.playVerifiedSource(choice)) anchor.open(choice) { model.open(choice) } },
                rowInset = 16.dp, searchResults = true, sourceFocus = sourceFocus, allowUncheckedDetails = limitReached,
                freshSearchTrials = state.freshSearchTrials, interactive = expanded,
                playbackInfo = { state.probeLines[it.probeKey()] },
                playbackRecord = { choice ->
                    val key = choice.probeKey()
                    val url = state.probeEpisodes[key]?.url
                    state.saved.history.firstOrNull { it.playback.video.probeKey() == key && it.playback.episode.url == url }?.playback
                },
                playbackLabel = { choice, record ->
                    state.probeEpisodes[choice.probeKey()]?.let { episodeAction(choice, it, record) }
                })
            if (failed > 0 && !limitReached && (!running || playable + failed == options.size)) {
                ContentDivider(Modifier.padding(horizontal = 16.dp))
                GlassTextButton(onClick = { model.requestSourceProbe(selectedWork, retry = true) },
                    modifier = Modifier.fillMaxWidth(), enabled = expanded,
                    colors = ButtonDefaults.textButtonColors(contentColor = colors.tertiary)) {
                    Icon(painterResource(R.drawable.ic_refresh), null, Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("重新试播")
                }
            }
        }
    }
}

@Composable private fun ResultHeader(
    video: Video, anchor: PosterAnchor, count: Int, summary: String?, playable: Boolean, expanded: Boolean, initialFocus: Boolean, downTarget: FocusRequester?,
    open: () -> Unit, toggle: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val large = LocalDensity.current.fontScale > 1.3f
    val short = windowSizeDp().height < 480.dp
    val interactions = remember { MutableInteractionSource() }
    // Only sample the selected cover. The fade is confined to its header, independent of list height.
    val tone = if (expanded) rememberArtworkTones(anchor.artwork.bitmap ?: anchor.artwork.thumbnail)?.caption else null
    val ink = tone?.let { Color(it) } ?: colors.tertiary
    val wash = animateColorAsState(ink.copy(alpha = if (!expanded) 0f else if (LocalPocketDark.current) .26f else .15f),
        tween(220), label = "searchCoverLight")
    Box(Modifier.fillMaxWidth().drawWithCache {
        val light = Brush.radialGradient(listOf(wash.value, wash.value.copy(alpha = 0f)),
            center = Offset(size.width * .16f, size.height * .16f), radius = size.height * .84f)
        onDrawBehind { drawRect(light) }
    }.padding(ResultInset)) {
        val tv = isTelevision
        val poster = remember { FocusRequester() }
        val header = remember { FocusRequester() }
        val direction = if (tv) Modifier.focusRequester(header).focusProperties {
            left = poster
            if (downTarget != null) down = downTarget
        } else Modifier
        Row(Modifier.fillMaxWidth().then(direction).tvItem(VideoGroups.familyKey(video), initialFocus).testTag("searchVideo:${video.id}")
            .clickable(interactions, indication = null, role = Role.Button,
                onClickLabel = if (expanded) "收起片源" else "展开片源", onClick = toggle)
            .semantics { stateDescription = if (expanded) "已展开" else "已收起" },
            horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            LoadedPoster(video, anchor.artwork, Modifier.width(resultCoverWidth).aspectRatio(2f/3f)
                .then(if (tv) Modifier.focusRequester(poster).focusProperties { right = header } else Modifier)
                .then(anchor.modifier).tvItem("poster:${video.probeKey()}").testTag("searchPoster:${video.id}")
                .clip(MaterialTheme.shapes.medium).clickable(onClickLabel = "查看详情", onClick = open),
                shape = MaterialTheme.shapes.medium, containerColor = colors.surfaceContainerHighest,
                contentScale = ContentScale.Crop)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(video.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val metadata = remember(video) { SearchRules.metadata(video) }
                if (metadata.isNotEmpty()) Text(metadata, style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant, maxLines = if (large || short) 1 else 2, overflow = TextOverflow.Ellipsis)
                if (!short) video.rating?.let { rating ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(painterResource(R.drawable.ic_rating), null, Modifier.size(16.dp), tint = RatingGold)
                        Text(rating.toString(), style = MaterialTheme.typography.titleMedium)
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(ActionGap)) {
                    if (short && video.rating != null) {
                        Icon(painterResource(R.drawable.ic_rating), null, Modifier.size(15.dp), tint = RatingGold)
                        Text(video.rating.toString(), style = MaterialTheme.typography.titleSmall)
                    }
                    Text("$count 个来源", style = MaterialTheme.typography.labelLarge, color = if (expanded) colors.onSurface else colors.onSurfaceVariant)
                    if (!large && summary != null) Text(summary, Modifier.weight(1f), maxLines = 1,
                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium,
                        color = if (playable) playbackSuccess else colors.onSurfaceVariant)
                    else Spacer(Modifier.weight(1f))
                    Box(Modifier.size(30.dp).compactFeedback(interactions, androidx.compose.foundation.shape.CircleShape,
                        if (expanded) colors.tertiaryContainer else colors.surfaceContainer),
                        contentAlignment = Alignment.Center) {
                        CompositionLocalProvider(LocalContentColor provides if (expanded) colors.tertiary else colors.onSurfaceVariant) {
                            SourceChevron(expanded, Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}

/** Only a single matching work leaves space for another search. Each tile submits its own visible title. */
@Composable internal fun SearchTitleShelf(films: List<Video>, model: AppModel, split: Boolean, search: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().wrapContentWidth().widthIn(max = 620.dp)
        .padding(top = if (split) 0.dp else 12.dp, start = if (split) 12.dp else 0.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("推荐片名", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        BoxWithConstraints(Modifier.fillMaxWidth().testTag("suggestedSearchTitles")) {
            val columns = if (LocalDensity.current.fontScale > 1.3f || maxWidth < 300.dp) 2 else 3
            val width = minOf(160.dp, (maxWidth - 12.dp * (columns - 1)) / columns)
            if (split) {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    films.chunked(columns).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            row.forEach { film -> SuggestedTitle(film, width, model, search) }
                        }
                    }
                }
            } else {
                LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(films, key = { it.id }) { film -> SuggestedTitle(film, width, model, search) }
                }
            }
        }
    }
}

@Composable private fun SuggestedTitle(film: Video, width: Dp, model: AppModel, search: (String) -> Unit) {
    val interactions = remember { MutableInteractionSource() }
    Column(Modifier.width(width).testTag("suggestedSearch:${film.id}")
        .clickable(interactions, indication = null, role = Role.Button, onClickLabel = "搜索片源") {
            search(film.title)
        }.pressFeedback(interactions), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Poster(film, model, Modifier.fillMaxWidth().aspectRatio(2f/3f), shape = MaterialTheme.shapes.medium)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(painterResource(R.drawable.ic_search), null, Modifier.size(15.dp), tint = accentIcon)
            Text(film.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
