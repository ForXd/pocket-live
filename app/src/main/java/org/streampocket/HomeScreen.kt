// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.launch
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp

/** Search remains a single input while its parent handles scroll-driven visibility. */
@Composable fun HomeSearchBar(query:String,onQuery:(String)->Unit,searchMode:Boolean,submit:()->Unit,clear:()->Unit,placeholder:String="搜索影片、剧集或频道",clearLabel:String="清空并返回推荐",allowEmpty:Boolean=false,focusOnOpen:Boolean=false,onFocused:()->Unit={},cancelSearch:(()->Unit)?=null) {
    val requester=remember { FocusRequester() }
    LaunchedEffect(focusOnOpen) { if(focusOnOpen) { requester.requestFocus();onFocused() } }
    Surface(color=Color.Transparent) {
        Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center) {
            val tight = windowSizeDp().width < 360.dp || androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f
            ContentSearchField(query,onQuery,placeholder,showSearchIcon=!tight,onSearch={if(allowEmpty || query.isNotBlank()) submit()},modifier=Modifier.widthIn(max=1100.dp).fillMaxWidth().padding(vertical=4.dp)
                .focusRequester(requester).testTag("searchInput").semantics { contentDescription="影片或频道名称" },trailingIcon={
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(if (tight) 0.dp else 8.dp)) {
                        AnimatedVisibility(query.isNotEmpty() || searchMode,enter=fadeIn(tween(120))+expandHorizontally(tween(180)),exit=fadeOut(tween(90))+shrinkHorizontally(tween(150))) {
                            GlassIconButton(onClick=clear) { Icon(painterResource(R.drawable.ic_close),clearLabel) }
                        }
                        if (cancelSearch != null) {
                            GlassIconButton(onClick=cancelSearch) { Icon(painterResource(R.drawable.ic_stop_search),"取消搜索") }
                        } else GlassIconButton(onClick=submit,accent=true,enabled=allowEmpty || query.isNotBlank(),
                            colors=accentButtonColors()) { Icon(painterResource(R.drawable.ic_forward),"开始搜索") }
                    }
                })
        }
    }
}

/** Keep completed results for Back while releasing the media trial when its list loses focus. */
@Composable internal fun SourceTrialLifecycle(model:AppModel,visible:Boolean,catalog:Boolean=false) {
    if(visible) androidx.lifecycle.compose.LifecycleResumeEffect(model,catalog) {
        model.setSearchProbeActive(true,catalog)
        onPauseOrDispose { model.setSearchProbeActive(false,catalog) }
    }
}

@Composable fun SearchResultsScreen(s:UiState,model:AppModel,query:String,compact:Boolean,back:()->Unit,subscriptions:()->Unit,addSubscription:()->Unit=subscriptions,onTop:()->Unit={},trialVisible:Boolean=true) {
    var category by rememberSaveable(query) { mutableStateOf(Genre.ALL) }

    var showOthers by rememberSaveable(query) { mutableStateOf(false) }
    SourceTrialLifecycle(model,trialVisible)
    var sortMenu by remember { mutableStateOf(false) }
    val presentation by androidx.compose.runtime.produceState(remember(query) { SearchPresentation(emptyList(),query,false) },s.results,query,showOthers) {
        value=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { SearchPresentation(s.results,query,showOthers) }
    }
    val waitingForResults = (s.searching && s.results.isEmpty()) || (s.results.isNotEmpty() && presentation.rows.isEmpty())
    val counts=presentation.counts
    val candidateGroups=presentation.groups
    val groups=remember(presentation,category) { presentation.groupsFor(category) }
    val grid=rememberLazyGridState()
    // The short skeleton must not clamp a restored result position while grouping finishes.
    val displayedGrid = if (waitingForResults) rememberLazyGridState() else grid
    val scope=rememberCoroutineScope()
    ScrollToTopOnChange(category.name,showOthers.toString(),s.searchOrder.name) { grid.scrollToItem(0) }
    val largeTypeLayout = windowSizeDp().width < 300.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale
    val dockInset = LocalDockInset.current
    Column(Modifier.fillMaxSize().padding(bottom=if(largeTypeLayout) dockInset else 0.dp)) {
        if(s.searching || s.results.isNotEmpty()) Column(Modifier.fillMaxWidth().padding(horizontal=PageGutter).testTag("searchToolbar")) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                LazyRow(Modifier.weight(1f).testTag("searchCategories"),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    items(Genre.entries.filter { it != Genre.UNKNOWN || it == category || (counts[it] ?: 0) > 0 },
                        key = { it.name }) { option ->
                        ContentFilterChip(selected=category==option,onClick={category=option;model.requestSourceProbe(null)},
                            modifier=Modifier.testTag("searchCategory:${option.name}"),
                            label={Text(if(waitingForResults) option.label else "${option.label} ${if(option==Genre.ALL) candidateGroups.size else counts[option] ?: 0}")})
                    }
                }
                Box {
                    GlassIconButton(onClick={sortMenu=true},modifier=Modifier.testTag("searchSort")) {
                        Icon(painterResource(R.drawable.ic_sort),"排序：${s.searchOrder.label}", tint = accentIcon)
                    }
                    GlassMenu(title="排序",expanded=sortMenu,onDismissRequest={sortMenu=false}) {
                        SearchOrder.entries.forEach { order -> DropdownMenuItem(text={Text(order.label)},
                            onClick={model.sortSearch(order);sortMenu=false},trailingIcon={if(order==s.searchOrder) Text("已选")}) }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().heightIn(min=48.dp), verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) {
                    SearchProgress(s.completed,s.total,s.searching,largeTypeLayout)
                }
                if(presentation.matchCount < presentation.rows.size) {
                    GlassTextButton(onClick={showOthers=!showOthers;model.requestSourceProbe(null)},modifier=Modifier.testTag("showOtherResults")) {
                        Text(if(showOthers) "仅看匹配" else "其他结果 · ${presentation.rows.size-presentation.matchCount}")
                    }
                }
            }
        }
        Box(Modifier.weight(1f)) {
    LazyVerticalGrid(columns=GridCells.Adaptive(320.dp),state=displayedGrid,contentPadding=PaddingValues(start=PageGutter,end=PageGutter,top=8.dp,bottom=16.dp+(if(largeTypeLayout) 0.dp else dockInset)),horizontalArrangement=Arrangement.spacedBy(12.dp),
        verticalArrangement=Arrangement.spacedBy(12.dp),modifier=Modifier.fillMaxSize().testTag("searchResults").pointerInput(model) {
            awaitPointerEventScope { while(true) { if(awaitPointerEvent().type==PointerEventType.Press) model.pinSearchOrder() } }
        }) {
        if(waitingForResults) items(3,contentType={"searchPlaceholder"}) {
            SearchResultPlaceholder()
        }
        if(groups.isEmpty() && !s.searching && presentation.rows === s.results) item(span={GridItemSpan(maxLineSpan)}) {
            Column {
                val unavailable=s.results.isEmpty() && s.failures>0
                val stopped=s.results.isEmpty() && s.completed<s.total
                val title=when {
                    stopped -> "搜索已停止"
                    s.total==0 -> "还没有可搜索的来源"
                    s.results.isNotEmpty() -> "没有匹配的影片"
                    unavailable && s.failures==s.total -> "片源暂时无法响应"
                    unavailable -> "已响应的片源暂无匹配"
                    else -> "暂未找到结果"
                }
                val hint=when {
                    stopped -> "已查找 ${s.completed}/${s.total} 个片源，可重新搜索。"
                    s.total==0 -> "添加订阅或启用来源后，再搜索这部影片。"
                    s.results.isNotEmpty() -> "当前已加载结果没有该题材，可切换题材或查看其他源站结果。"
                    unavailable && s.nonPublicDnsFailures>0 -> "${s.nonPublicDnsFailures} 个片源域名解析到非公网地址，请检查片源地址或代理的 DNS 设置。"
                    unavailable -> "${s.failures} 个片源请求失败，可重新搜索。"
                    else -> "试试其他关键词，或检查已启用的订阅来源。"
                }
                if(compact) { Text(title);if(unavailable || stopped) Text(hint,style=MaterialTheme.typography.bodySmall) } else EmptyPanel(title,hint,R.drawable.ic_search)
                if(unavailable || stopped) GlassTextButton(onClick={model.search(query)}) { Text("重新搜索") }
                when {
                    s.total==0 && s.saved.subscriptions.isEmpty() -> GlassButton(onClick=addSubscription) { Text("添加订阅") }
                    s.total==0 -> GlassButton(onClick=subscriptions) { Text("启用来源") }
                    s.results.isNotEmpty() -> GlassButton(onClick={category=Genre.ALL;showOthers=true}) { Text("重置筛选") }
                    !unavailable && !stopped -> GlassTextButton(onClick=back) { Text("更换关键词") }
                }
            }
        }
        if(!waitingForResults) items(groups,key={VideoGroups.familyKey(it.first())}) { group ->
            SearchWorkCard(group,s,model,s.probeWork,{model.requestSourceProbe(it)},Modifier.animateItem(fadeInSpec=tween(140),placementSpec=null,fadeOutSpec=null))
        }
        if (s.results.size == QualityRules.RESULT_LIMIT) item(span={GridItemSpan(maxLineSpan)}) {
            Text("已显示前 1000 条，可细化关键词", style = MaterialTheme.typography.bodySmall)
        }
    }
    val showTop by remember { derivedStateOf { grid.firstVisibleItemIndex>3 } }
    BackToTop(!waitingForResults && showTop,Modifier.align(Alignment.BottomEnd)) { scope.launch { grid.animateScrollToItem(0);onTop() } }
        }
    }
}

@Composable private fun SearchProgress(completed:Int,total:Int,searching:Boolean,largeType:Boolean) {
    val tones = MaterialTheme.colorScheme
    val label = when {
        searching && completed==0 -> "正在查找片源…"
        searching -> "已查找 $completed/$total 个片源"
        completed<total -> "已停止 · 已查找 $completed/$total 个片源"
        else -> "已查找 $completed 个片源"
    }
    Column(Modifier.fillMaxWidth().padding(vertical=4.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
        val lines = if(largeType) 2 else 1
        Text(label,style=MaterialTheme.typography.labelMedium,color=tones.onSurfaceVariant,
            minLines=lines,maxLines=lines,overflow=TextOverflow.Ellipsis)
        val track=Modifier.fillMaxWidth().height(3.dp)
        if(!searching) Spacer(track)
        else TransferProgress(Modifier.testTag("searchProgress"), if(completed==0) null else completed.toFloat()/total.coerceAtLeast(1))
    }
}

/** Match a result's cover and text column without exposing decorative nodes. */
@Composable private fun SearchResultPlaceholder() {
    val tones=MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(vertical=6.dp).testTag("searchResultPlaceholder"),
        horizontalArrangement=Arrangement.spacedBy(14.dp)) {
        Spacer(Modifier.size(82.dp,123.dp).clip(MaterialTheme.shapes.small).background(tones.surfaceContainerHigh))
        Column(Modifier.weight(1f).padding(top=4.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Spacer(Modifier.fillMaxWidth(.68f).height(15.dp).clip(MaterialTheme.shapes.small).background(tones.surfaceContainerHigh))
            Spacer(Modifier.fillMaxWidth(.45f).height(10.dp).clip(MaterialTheme.shapes.small).background(tones.surfaceContainer))
            Spacer(Modifier.width(46.dp).height(10.dp).clip(MaterialTheme.shapes.small).background(tones.surfaceContainer))
        }
    }
}

@Composable private fun SearchWorkCard(group:List<Video>,state:UiState,model:AppModel,expandedWork:String?,expand:(String?)->Unit,modifier:Modifier) {
    var selectedWork by rememberSaveable(VideoGroups.familyKey(group.first())) { mutableStateOf(state.probeWork?.takeIf { key -> group.any { VideoGroups.workKey(it)==key } } ?: VideoGroups.workKey(group.first())) }
    LaunchedEffect(state.detail?.video) { state.detail?.video?.takeIf { VideoGroups.familyKey(it)==VideoGroups.familyKey(group.first()) }?.let { selectedWork=VideoGroups.workKey(it) } }
    val options=remember(selectedWork,group) { VideoGroups.searchSources(selectedWork,group).ifEmpty { listOf(group.first()) } }
    val expanded=expandedWork!=null && options.any { VideoGroups.workKey(it)==expandedWork }
    val playable=state.readySourceCount(options)
    val probeLimitReached=playable>=ProbePolicy.SEARCH_READY_LIMIT
    val running=state.probeRunning && state.probeWork==selectedWork
    val video=options.first()
    val anchor = rememberPosterAnchor(video,model)
    val largeText = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f
    Column(modifier.fillMaxWidth().testTag("searchGroup:${VideoGroups.familyKey(video)}")) {
        Column(Modifier.padding(vertical=6.dp)) {
            Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable { model.pinSearchOrder(); expand(if(expanded) null else selectedWork) }.testTag("searchVideo:${video.id}"),
                horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically) {
                LoadedPoster(video,anchor.artwork,Modifier.then(if (largeText) Modifier.size(60.dp,90.dp) else Modifier.size(82.dp,123.dp)).then(anchor.modifier).testTag("searchPoster:${video.id}")
                    .clip(MaterialTheme.shapes.small).clickable(onClickLabel="查看详情") { anchor.open(video) { model.open(video) } },
                    shape=MaterialTheme.shapes.small,containerColor=MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentScale=ContentScale.Crop)
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(7.dp)) {
                    Text(video.title,style=MaterialTheme.typography.titleLarge,maxLines=2,overflow=TextOverflow.Ellipsis)
                    val metadata=SearchRules.metadata(video)
                    if(metadata.isNotEmpty()) Text(metadata,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=2,overflow=TextOverflow.Ellipsis)
                    video.rating?.let { rating ->
                        Row(verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                            Icon(painterResource(R.drawable.ic_rating),null,Modifier.size(16.dp),tint=RatingGold)
                            Text(rating.toString(),style=MaterialTheme.typography.titleMedium)
                        }
                    }
                    val summary = when {
                        !expanded || options.size == 1 -> "${options.size} 个来源"
                        playable > 0 -> "${options.size} 个来源 · $playable 个可播放"
                        options.all { state.probes[it.probeKey()] == ProbeStatus.FAILED } -> "${options.size} 个来源 · 均不可播放"
                        running -> "${options.size} 个来源 · 正在试播"
                        else -> "${options.size} 个来源 · 尚有来源未试播"
                    }
                    Text(summary,style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines=if (largeText) 3 else 1,overflow=TextOverflow.Ellipsis)
                }
                Column(horizontalAlignment=Alignment.End) {
                    SourceChevron(expanded)
                    if (!largeText) Text(if (expanded) "收起" else "片源",style=MaterialTheme.typography.labelMedium,
                        color=MaterialTheme.colorScheme.tertiary)
                }
            }
            SeasonChips(group,video,{selectedWork=VideoGroups.workKey(it);expand(null)},search=true,
                modifier=Modifier.padding(top=ActionGap))
            SourceDisclosure(selectedWork,expanded) {
                // Search can append better-ranked providers or enrich missing metadata while a row is focused.
                var previousKeys by rememberSaveable(selectedWork) { mutableStateOf<List<String>>(emptyList()) }
                val byKey = remember(options) { options.associateBy { it.probeKey() } }
                val orderedKeys = remember(previousKeys,byKey) {
                    (previousKeys.filter { it in byKey } + byKey.keys).distinct()
                }
                SideEffect { if(previousKeys!=orderedKeys) previousKeys=orderedKeys }
                val orderedSources = remember(orderedKeys,byKey) { orderedKeys.map { byKey.getValue(it) } }
                Surface(Modifier.fillMaxWidth(), shape=MaterialTheme.shapes.large,
                    color=MaterialTheme.colorScheme.surfaceContainerLow,
                    border=androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                SourceChoices(orderedSources,state.detail?.video,state.probes,state.probeResolutions,
                    { choice -> if(!model.playVerifiedSource(choice)) anchor.open(choice) { model.open(choice) } },
                    rowInset=12.dp,searchResults=true,allowUncheckedDetails=probeLimitReached,freshSearchTrials=state.freshSearchTrials,interactive=expanded,
                    playbackInfo={ choice ->
                        val key=choice.probeKey()
                        val record=state.saved.history.find { it.playback.video.probeKey()==key && it.playback.episode.url==state.probeEpisodes[key]?.url }
                        listOfNotNull(record?.takeIf { it.playback.position>0 }?.let(HistoryGroups::progress),state.probeLines[key]).joinToString(" · ").ifBlank { null }
                    },
                    playbackLabel={ choice -> val key=choice.probeKey()
                        state.probeEpisodes[key]?.let { episode ->
                            val record = state.saved.history.find { it.playback.video.probeKey() == key && it.playback.episode.url == episode.url }?.playback
                            episodeAction(choice, episode, record)
                        } })
                }
                val failed = options.count { state.probes[it.probeKey()]==ProbeStatus.FAILED }
                // The search may still be waiting for other providers after all visible trials finish.
                if(failed>0 && !probeLimitReached && (!running || playable+failed==options.size)) {
                    GlassTextButton(onClick={model.requestSourceProbe(selectedWork,retry=true)},enabled=expanded) { Text("重新试播") }
                }
            }
        }
    }
}

/** Suggestions come only from the current feed. No provider receives keystrokes. */
@Composable
internal fun SearchLanding(s: UiState, query: String, posters: PosterStore, submit: (String) -> Unit) {
    val text = query.trim()
    val recent = if (s.saved.searchHistoryEnabled) s.saved.recentSearches else emptyList()
    val terms = remember(recent, text) { recent.filter { it.contains(text, ignoreCase = true) } }
    val suggestions = remember(s.recommendations, text, terms) {
        s.recommendations.asSequence()
            .filter { it.title.isNotBlank() && it.title.contains(text, ignoreCase = true) && it.title.trim() !in terms }
            .distinctBy { it.title.trim() }.take(8).toList()
    }
    val colors = MaterialTheme.colorScheme
    androidx.compose.foundation.lazy.LazyColumn(Modifier.listPage().testTag("searchLanding"),
        contentPadding = PaddingValues(start = PageGutter, end = PageGutter, top = 8.dp, bottom = 16.dp + LocalDockInset.current)) {
        if (terms.isNotEmpty()) {
            item { Text("最近搜索", style = MaterialTheme.typography.titleMedium) }
            item {
                LazyRow(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(terms, key = { it }) { term ->
                        SuggestionChip(onClick = { submit(term) }, border = null, shape = RoundedCornerShape(50),
                            colors = SuggestionChipDefaults.suggestionChipColors(containerColor = colors.surfaceContainer),
                            label = { Text(term, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            modifier = Modifier.widthIn(max = 200.dp).testTag("recentSearch:$term"))
                    }
                }
            }
        }
        if (suggestions.isNotEmpty()) {
            item {
                Text(if (text.isEmpty()) "推荐片名" else "匹配的片名", Modifier.padding(vertical = 8.dp),
                    style = MaterialTheme.typography.titleMedium)
            }
            items(suggestions, key = { "suggest:${it.title.trim()}" }) { film ->
                val title = film.title.trim()
                // Suggestions use memory only. A keystroke never schedules artwork or provider requests.
                val cover = remember(posters,film.poster) {
                    posters.cached(film.poster) ?: posters.cached(film.poster, large = true)
                }
                Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(onClickLabel = "搜索片源") {
                    submit(title)
                }.heightIn(min = 60.dp).padding(vertical = 8.dp).testTag("searchSuggestion:$title"),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val frame = Modifier.size(39.dp, 52.dp).clip(MaterialTheme.shapes.small)
                    if (cover != null) Image(cover.asImageBitmap(), null, frame, contentScale = ContentScale.Crop)
                    else Box(frame.background(colors.secondaryContainer), contentAlignment = Alignment.Center) {
                        Icon(painterResource(R.drawable.ic_search), null, Modifier.size(18.dp), tint = colors.secondary)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (film.subtitle.isNotBlank()) Text(film.subtitle, style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    RecommendationRating(film, prefix="suggestion")
                    Icon(painterResource(R.drawable.ic_forward), null, Modifier.size(18.dp), tint = colors.primary)
                }
                ContentDivider()
            }
        } else if (terms.isEmpty() && text.isNotEmpty()) {
            item {
                GlassButton(onClick = { submit(text) }, modifier = Modifier.fillMaxWidth().testTag("searchTypedText"),
                    colors = accentActionColors()) {
                    Text("搜索“$text”", maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        } else if (terms.isEmpty()) {
            item { EmptyPanel("搜索片源", "输入片名，查找已启用的订阅来源。", R.drawable.ic_search) }
        }
    }
}
