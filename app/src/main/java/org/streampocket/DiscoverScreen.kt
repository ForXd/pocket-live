// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.compose.ui.res.painterResource
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.lazy.staggeredgrid.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.LineBreak

@OptIn(ExperimentalMaterial3Api::class,ExperimentalLayoutApi::class)
@Composable fun DiscoverScreen(s:UiState,model:AppModel,addSource:()->Unit,searchTitle:(String)->Unit,
    recommendations:MutableState<Boolean> = rememberSaveable { mutableStateOf(true) },catalogQuery:String=s.catalogQuery,onTop:()->Unit={},
    manageSources:()->Unit=addSource,onOpenSearch:()->Unit={},showHeader:Boolean=true,trialVisible:Boolean=true) {
    val sources = remember(s.saved.subscriptions, s.saved.disabled) { s.saved.enabledSources(SourceKind.VOD) }
    val chartDirectoryOpen=rememberSaveable { mutableStateOf(false) }
    val recommendationDemand = remember(s.recommendType,s.recommendTag) { mutableIntStateOf(-1) }
    fun refreshRecommendations() {
        if (!s.recommendLoading) {
            recommendationDemand.intValue=-1
            model.recommend()
        }
    }
    var recommendationSort by rememberSaveable { mutableStateOf(DiscoverySort.DEFAULT) }
    var catalogSort by rememberSaveable { mutableStateOf(DiscoverySort.DEFAULT) }
    val sortedCatalog=remember(s.catalogVideos,catalogSort) { catalogSort.apply(s.catalogVideos) }
    val catalogVideos=remember(sortedCatalog,s.probes,catalogSort) {
        if(catalogSort==DiscoverySort.DEFAULT || s.probes.isEmpty()) sortedCatalog
        else sortedCatalog.partition { s.probes[it.probeKey()]==ProbeStatus.READY }.let { (ready,remaining) -> ready+remaining }
    }
    var picker by rememberSaveable { mutableStateOf<String?>(null) }
    var draftGenres by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var draftSources by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var draftCategory by rememberSaveable { mutableStateOf<String?>(null) }
    val catalogProbeVisible=!recommendations.value && s.catalogQuery.isNotBlank()
    SourceTrialLifecycle(model,trialVisible && catalogProbeVisible,catalog=true)
    val keyboard=LocalSoftwareKeyboardController.current
    val focus=androidx.compose.ui.platform.LocalFocusManager.current
    fun openPicker(value:String) {
        focus.clearFocus();keyboard?.hide()
        val applied=model.state.value
        draftGenres=applied.catalogGenres.map { it.name }
        draftCategory=applied.catalogCategory
        draftSources=applied.catalogSourceKeys.toList()
        picker=value
    }
    LaunchedEffect(sources.map { it.key }) { if(sources.isNotEmpty() && s.catalogSource==null) model.browseSources(emptySet()) }
    if (picker != null) HandleOnlySheet(onDismissRequest = { picker = null }) {
        val choosingSource = picker == "source"
        SheetFrame(if (choosingSource) "选择片库" else "筛选题材", { picker = null }, footer = {
            SheetActions(primary = "应用", onPrimary = {
                if (choosingSource) model.browseSources(draftSources.toSet(), query = catalogQuery.trim(), genres = s.catalogGenres)
                else model.browseSources(s.catalogSourceKeys, draftCategory, catalogQuery.trim(),
                    genres = draftGenres.map { Genre.valueOf(it) }.toSet())
                picker = null
            }, secondary = "重置", onSecondary = {
                if (choosingSource) draftSources = emptyList()
                else { draftGenres = emptyList(); draftCategory = null }
            }, primaryModifier = Modifier.testTag("applyCatalogFilters"), secondaryModifier = Modifier.testTag("clearCatalogFilters"))
        }) {
            LazyColumn(Modifier.fillMaxWidth().testTag("catalogPicker")) {
                if (choosingSource) {
                    item {
                        SheetChoiceRow("全部来源", draftSources.isEmpty(), multiple = true) { draftSources = emptyList() }
                    }
                    items(sources, key = { it.key }) { source ->
                        SheetChoiceRow(source.name, source.key in draftSources, Modifier.testTag("catalogSource:${source.key}"),
                            multiple = true) {
                            draftSources = if (source.key in draftSources) draftSources - source.key else draftSources + source.key
                        }
                    }
                } else {
                    item {
                        Text("可多选，匹配任一题材即可", Modifier.padding(bottom = ActionGap),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Box(Modifier.testTag("catalogGenres")) {
                            ChoiceGrid(Genre.entries.filter { it != Genre.UNKNOWN }, { if (it == Genre.ALL) "全部" else it.label },
                                { if (it == Genre.ALL) draftGenres.isEmpty() && draftCategory == null else it.name in draftGenres },
                                { "catalogGenre:${it.name}" }, multiple = true) { option ->
                                draftCategory = null
                                draftGenres = when {
                                    option == Genre.ALL -> emptyList()
                                    option.name in draftGenres -> draftGenres - option.name
                                    else -> draftGenres + option.name
                                }
                            }
                        }
                    }
                    if (s.categories.isNotEmpty()) item {
                        SheetSection("片库分类", "单选，替代上方题材")
                        ChoiceGrid(s.categories, { it.name }, { it.id == draftCategory }, { "sourceCategory:${it.id}" }) { category ->
                            draftGenres = emptyList()
                            draftCategory = category.id.takeUnless { it == draftCategory }
                        }
                    }
                }
            }
        }
    }
    val catalogState=rememberLazyStaggeredGridState()
    val scope=rememberCoroutineScope()
    val latest by rememberUpdatedState(s)
    ScrollToTopOnChange(s.catalogSourceKeys.sorted().toString(),s.catalogCategory.orEmpty(),s.catalogGenres.sortedBy { it.ordinal }.toString(),s.catalogQuery,catalogSort.name) { catalogState.scrollToItem(0) }
    var catalogDemand by remember(s.catalogSourceKeys,s.catalogCategory,s.catalogGenres,s.catalogQuery) { mutableIntStateOf(-1) }
    // Request each result boundary once; sparse pages remain manually resumable.
    LaunchedEffect(recommendations.value,s.catalogVideos.size,s.catalogLoading,s.catalogSourceKeys,s.catalogCategory,s.catalogGenres,s.catalogQuery) {
        if(!recommendations.value && s.catalogVideos.isNotEmpty()) snapshotFlow {
            val layout=catalogState.layoutInfo
            catalogState.firstVisibleItemIndex>0 && layout.totalItemsCount>s.catalogVideos.size &&
                (layout.visibleItemsInfo.maxOfOrNull { it.index } ?: 0)>=layout.totalItemsCount-3
        }.distinctUntilChanged().collect { nearEnd ->
            val current=latest
            if(nearEnd && current.catalogMore && !current.catalogLoading && current.catalogError==null && catalogDemand!=current.catalogVideos.size) {
                catalogDemand=current.catalogVideos.size
                model.browseSources(current.catalogSourceKeys,current.catalogCategory,current.catalogQuery,true,current.catalogGenres)
            }
        }
    }
    val selectedTab = if (recommendations.value) 0 else 1
    val pager = rememberPagerState(initialPage = selectedTab, pageCount = { 2 })
    val toolbarScroll = rememberSaveable(saver = HomeSearchScroll.Saver) { HomeSearchScroll() }
    if (showHeader) LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.collect { page ->
            if (recommendations.value != (page == 0)) {
                recommendations.value = page == 0
                toolbarScroll.reveal()
            }
        }
    }
    val revealTop = { toolbarScroll.reveal(); onTop() }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val filterPane = maxWidth >= (if (isTelevision) 840.dp else 960.dp) && maxHeight >= 500.dp && LocalDensity.current.fontScale <= 1.3f
        val compact = maxHeight < 480.dp
        // Start with the inset viewport, before the compact header can slide away.
        val feedHeight = maxHeight - LocalDockInset.current - if (showHeader) HomeHeadingHeight else 0.dp
        val singleRow = compact && maxWidth >= 480.dp && LocalDensity.current.fontScale <= 1.3f
        val collapse = !isTelevision && showHeader && compact
        val connection = rememberSearchScrollConnection(toolbarScroll, collapse)
        Column(Modifier.fillMaxSize().nestedScroll(connection)) {
            val heading: @Composable () -> Unit = {
                if (showHeader) DiscoveryHeading(
                    selected = selectedTab,
                    position = { pager.currentPage + pager.currentPageOffsetFraction },
                    select = { scope.launch { pager.animateScrollToPage(it) } },
                    search = onOpenSearch
                )
            }
            if (collapse) CollapsingHomeSearch(toolbarScroll, statusBars = false, content = heading) else heading()
            if (selectedTab == 1 && s.catalogSource != null) {
                CatalogFilters(s, model, sources, catalogQuery, catalogSort, { catalogSort = it }, ::openPicker)
            }
            val pageContent: @Composable (Int) -> Unit = { page ->
                if (page == 0) RecommendationList(s, model, recommendationSort, { recommendationSort = it }, revealTop,
                    chartDirectoryOpen, filterPane, feedHeight, singleRow, recommendationDemand, ::refreshRecommendations, searchTitle)
                else CatalogList(s, model, sources, catalogVideos, catalogState, addSource, manageSources,
                    searchTitle, ::openPicker, { catalogSort = DiscoverySort.DEFAULT }, revealTop)
            }
            if (showHeader) HorizontalPager(state = pager, modifier = Modifier.fillMaxSize().testTag("discoveryPages"),
                pageContent = { pageContent(it) })
            else pageContent(selectedTab)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun CatalogFilters(s:UiState,model:AppModel,sources:List<Source>,catalogQuery:String,
    catalogSort:DiscoverySort,onSort:(DiscoverySort)->Unit,openPicker:(String)->Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal=PageGutter,vertical=ActionGap).testTag("catalogToolbar")) {
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(ActionGap),verticalAlignment=Alignment.Top) {
            FlowRow(Modifier.weight(1f),horizontalArrangement=Arrangement.spacedBy(ActionGap),
                verticalArrangement=Arrangement.spacedBy(4.dp)) {
                FilterSelector(if(s.catalogSourceKeys.isEmpty()) "全部来源" else "来源 · ${s.catalogSourceKeys.size}",
                    {openPicker("source")},Modifier.testTag("catalogSourcePicker"))
                FilterSelector(s.categories.find { it.id==s.catalogCategory }?.name
                    ?: if(s.catalogGenres.isEmpty()) "题材 · 不限" else "题材 · ${s.catalogGenres.size}",
                    {openPicker("genre")},Modifier.testTag("catalogGenrePicker"))
            }
            CatalogSortButton(catalogSort, onSort)
        }
        if(s.catalogSourceKeys.isNotEmpty() || s.catalogGenres.isNotEmpty() || s.catalogCategory!=null) {
            val colors = MaterialTheme.colorScheme
            val selectedColors = InputChipDefaults.inputChipColors(selectedContainerColor = colors.tertiaryContainer,
                selectedLabelColor = colors.onTertiaryContainer, selectedTrailingIconColor = colors.tertiary)
            LazyRow(Modifier.fillMaxWidth().testTag("activeCatalogFilters"),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                items(sources.filter { it.key in s.catalogSourceKeys },key={it.key}) { selected ->
                    InputChip(selected=true,colors=selectedColors,border=null,onClick={model.browseSources(s.catalogSourceKeys-selected.key,query=catalogQuery.trim(),genres=s.catalogGenres)},
                        label={Text(selected.name,maxLines=1,overflow=TextOverflow.Ellipsis)},trailingIcon={Icon(painterResource(R.drawable.ic_close),"取消${selected.name}",Modifier.size(16.dp))},
                        modifier=Modifier.widthIn(max=200.dp).testTag("activeSource:${selected.key}"))
                }
                items(s.catalogGenres.sortedBy { it.ordinal },key={it.name}) { genre ->
                    InputChip(selected=true,colors=selectedColors,border=null,onClick={model.browseSources(s.catalogSourceKeys,query=catalogQuery.trim(),genres=s.catalogGenres-genre)},
                        label={Text(genre.label)},trailingIcon={Icon(painterResource(R.drawable.ic_close),"取消${genre.label}",Modifier.size(16.dp))},
                        modifier=Modifier.testTag("activeGenre:${genre.name}"))
                }
                s.categories.find { it.id==s.catalogCategory }?.let { category -> item {
                    InputChip(selected=true,colors=selectedColors,border=null,onClick={model.browseSources(s.catalogSourceKeys,query=catalogQuery.trim())},label={Text(category.name)},
                        trailingIcon={Icon(painterResource(R.drawable.ic_close),"取消${category.name}",Modifier.size(16.dp))})
                } }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun CatalogList(s:UiState,model:AppModel,sources:List<Source>,catalogVideos:List<Video>,
    catalogState:LazyStaggeredGridState,addSource:()->Unit,manageSources:()->Unit,searchAll:(String)->Unit,openPicker:(String)->Unit,resetSort:()->Unit,onTop:()->Unit) {
    val scope=rememberCoroutineScope()
    val showTop by remember { derivedStateOf { catalogState.firstVisibleItemIndex>2 } }
    var refreshing by remember { mutableStateOf(false) }
    LaunchedEffect(s.catalogLoading) { if(!s.catalogLoading) refreshing=false }
    val firstLoad = s.catalogLoading && catalogVideos.isEmpty()
    val completed = s.catalogCompleted
    val progress: (() -> Float)? = if(completed > 0 && s.catalogTotal > 0) ({ completed.toFloat()/s.catalogTotal }) else null
    val status = if(s.catalogTotal > 1) "正在查找片库 · $completed/${s.catalogTotal}" else "正在加载片库…"
    if(firstLoad) {
        PageLoading(status, Modifier.padding(bottom=LocalDockInset.current), progress) {
            GlassTextButton(onClick=model::cancelCatalog) { Text("取消") }
        }
        return
    }
    PocketRefreshBox(refreshing=refreshing && s.catalogLoading,onRefresh={if(!s.catalogLoading && sources.isNotEmpty()) {
        refreshing=true;resetSort();model.shuffleCatalog();scope.launch { catalogState.scrollToItem(0) }
    }},modifier=Modifier.fillMaxSize().testTag("catalogRefresh")) {
        LazyVerticalStaggeredGrid(columns=posterColumns(),modifier=Modifier.fillMaxSize().testTag("catalogList"),state=catalogState,contentPadding=PaddingValues(start=PageGutter,end=PageGutter,top=8.dp,bottom=16.dp+LocalDockInset.current),horizontalArrangement=Arrangement.spacedBy(12.dp),verticalItemSpacing=12.dp) {
            if(sources.isEmpty()) item(span=StaggeredGridItemSpan.FullLine) {
                Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    EmptyPanel("从你的订阅开始","添加点播来源即可浏览分类。",R.drawable.ic_library)
                    val hasDisabled=s.saved.subscriptions.any { sub -> sub.sources.any { it.kind==SourceKind.VOD } }
                    GlassButton(onClick=if(hasDisabled) manageSources else addSource) { Text(if(hasDisabled) "启用来源" else "添加订阅") }
                }
            }
            if(s.catalogSource!=null) {
                if(!s.catalogLoading && catalogVideos.isEmpty() && s.catalogError==null) item(span=StaggeredGridItemSpan.FullLine) {
                    Column(Modifier.padding(vertical=16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        Text(if(s.catalogMore) "还没有找到匹配影片" else "当前片库未找到匹配影片",style=MaterialTheme.typography.titleMedium)
                        Text(if(s.catalogMore) "已查找 ${s.catalogScanned} 页，可继续查找。" else if(sources.size>1) "可切换题材或片库；部分来源不提供题材信息。" else "可更换题材；部分来源不提供题材信息。",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        GlassTextButton(onClick={openPicker("genre")}) { Text("更换题材") }
                        if(s.catalogQuery.isNotBlank()) GlassButton(onClick={searchAll(s.catalogQuery)}) { Text("搜索全部内容") }
                    }
                }
                if(catalogVideos.isNotEmpty()) item(span=StaggeredGridItemSpan.FullLine) { Text("全部作品",style=MaterialTheme.typography.titleLarge) }
                items(catalogVideos,key={it.source.key+":"+it.id},contentType={"catalogPoster"}) { video ->
                    PosterGridCard(video,model,Modifier.testTag("catalogVideo:${video.id}"),"catalog",probe=s.probes[video.probeKey()],showProbe=s.catalogQuery.isNotBlank()) { model.open(video) }
                }

                if(s.catalogLoading || s.catalogError!=null || s.catalogMore) item(span=StaggeredGridItemSpan.FullLine) {
                    Column(Modifier.fillMaxWidth().padding(end=if(showTop) IconTarget+ActionGap else 0.dp),
                        verticalArrangement=Arrangement.spacedBy(6.dp)) {
                        if(s.catalogLoading) {
                            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                if(!refreshing) LoadingStatus(status, Modifier.weight(1f), progress)
                                GlassTextButton(onClick=model::cancelCatalog) { Text("取消") }
                            }
                        } else {
                            s.catalogError?.let { Text(it,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant) }
                            val refreshOnly=!s.catalogMore && catalogVideos.isNotEmpty()
                            val label=when {
                                refreshOnly -> "刷新分类"
                                s.catalogError!=null && catalogVideos.isEmpty() -> "重试"
                                s.catalogGenres.isNotEmpty() || s.catalogError!=null -> "继续查找"
                                else -> "加载更多"
                            }
                            GlassButton(onClick={
                                if(refreshOnly) model.shuffleCatalog()
                                else model.browseSources(s.catalogSourceKeys,s.catalogCategory,s.catalogQuery,more=s.catalogMore,genres=s.catalogGenres)
                            },modifier=Modifier.fillMaxWidth().testTag("catalogMore")) { Text(label) }
                        }
                    }
                }
            }
        }
        BackToTop(showTop,Modifier.align(Alignment.BottomEnd)) { scope.launch { catalogState.animateScrollToItem(0);onTop() } }
    }
}

@OptIn(ExperimentalMaterial3Api::class,ExperimentalLayoutApi::class)
@Composable private fun RecommendationList(s:UiState,model:AppModel,sort:DiscoverySort,onSort:(DiscoverySort)->Unit,onTop:()->Unit,chartDirectoryOpen:MutableState<Boolean>,filterPane:Boolean,
    feedHeight: Dp, singleRow: Boolean, recommendationDemand:MutableIntState, refresh:()->Unit, searchTitle:(String)->Unit) {
    val videos=remember(s.recommendations,sort) { sort.apply(s.recommendations) }
    val spotlight = remember(s.saved, videos) { spotlightItems(s.saved, videos) }
    val newest = spotlight.firstOrNull()?.history?.updated
    var spotlightId by rememberSaveable(s.recommendType, s.recommendTag, sort.name, newest) { mutableStateOf<String?>(null) }
    val index = spotlight.indexOfFirst { it.key == spotlightId }.coerceAtLeast(0)
    val featured = spotlight.getOrNull(index)
    val skip = if (featured != null && featured.history == null) videos.indexOf(featured.video) else -1
    fun gridVideo(i: Int) = videos[if (skip < 0 || i < skip) i else i + 1]
    val grid=rememberLazyStaggeredGridState()
    val launchPosters = LocalFirstViewportPosters.current
    if (launchPosters != null) {
        LaunchedEffect(launchPosters, grid, spotlight) {
            snapshotFlow { grid.layoutInfo }.collect { layout ->
                if (layout.totalItemsCount > 0) {
                    launchPosters.visibleIds = layout.visibleItemsInfo
                        .filter { it.contentType == "featured" || it.contentType == "recommendation" }
                        .flatMap { cell ->
                            if (cell.contentType == "featured") spotlight.filter { it.history == null }.map { it.video.id }
                            else listOfNotNull(cell.key as? String)
                        }.toSet()
                }
            }
        }
    }
    val scope=rememberCoroutineScope()
    val latest by rememberUpdatedState(s)
    ScrollToTopOnChange(s.recommendType, s.recommendTag, sort.name) {
        onTop()
        grid.scrollToItem(0)
    }
    LaunchedEffect(s.recommendations.size,s.recommendLoading,s.recommendType,s.recommendTag) {
        if(s.recommendations.isNotEmpty()) snapshotFlow {
            grid.firstVisibleItemIndex>0 && (grid.layoutInfo.visibleItemsInfo.maxOfOrNull { it.index } ?: 0)>=grid.layoutInfo.totalItemsCount-5
        }.distinctUntilChanged().collect { nearEnd ->
            val current=latest
            if(nearEnd && current.recommendMore && !current.recommendLoading && current.recommendError==null && recommendationDemand.intValue!=current.recommendations.size) {
                recommendationDemand.intValue=current.recommendations.size;model.recommend(more=true)
            }
        }
    }
    val closePicker = { chartDirectoryOpen.value=false }
    val filters: @Composable () -> Unit = {
        ChartDirectory(s, sort, onSort, model::selectChart, refresh, if (filterPane) null else closePicker,
            changeType = { model.selectChart(it) })
    }
    val barHeight = if (filterPane) 0.dp else if (singleRow) IconTarget else IconTarget * 2
    val charts: @Composable (Modifier) -> Unit = { modifier ->
        RecommendationHeading(s, sort, singleRow, chartDirectoryOpen.value,
            open = { chartDirectoryOpen.value = true },
            onType = { model.selectChart(it) }, onChart = { model.selectChart(s.recommendType, it) },
            modifier = modifier)
    }
    if (!filterPane && chartDirectoryOpen.value) HandleOnlySheet(onDismissRequest=closePicker) {
        filters()
    }
    Row(Modifier.fillMaxSize(), horizontalArrangement=Arrangement.Center) {
        if (filterPane) {
            LaunchedEffect(Unit) { closePicker() }
            Surface(Modifier.widthIn(max=1200.dp).fillMaxWidth(.35f)
                .padding(start=PageGutter, top=12.dp, bottom=16.dp).testTag("recommendFilterPane"),
                shape=MaterialTheme.shapes.large, color=MaterialTheme.colorScheme.surfaceContainerLow) {
                filters()
            }
        }
        Column(Modifier.widthIn(max=760.dp).fillMaxSize()) {
            val firstLoad = s.recommendLoading && videos.isEmpty()
            if(firstLoad && spotlight.isEmpty()) {
                if (!filterPane) charts(Modifier)
                PageLoading("正在加载推荐…", Modifier.padding(bottom=LocalDockInset.current).testTag("recommendFirstLoad"))
                return@Column
            }
            PocketRefreshBox(refreshing=s.recommendLoading && !s.recommendAppending && !firstLoad,onRefresh={refresh()},modifier=Modifier.weight(1f).testTag("recommendRefresh")) {
                // A partially visible retry must not accept taps through the floating navigation bar.
                val dock = LocalDockInset.current
                val reserved = if (s.recommendError != null) dock else 0.dp
                LazyVerticalStaggeredGrid(columns=posterColumns(),state=grid,
                    modifier=Modifier.fillMaxSize().padding(bottom=reserved).testTag("recommendationGrid"),
                    contentPadding=PaddingValues(start=PageGutter,end=PageGutter,top=12.dp,bottom=16.dp+dock-reserved),
                    horizontalArrangement=Arrangement.spacedBy(12.dp),verticalItemSpacing=12.dp) {
                    // The empty, retry and loaded states share the same leading key. Otherwise
                    // a lazy grid pins the chart title and scrolls the newly inserted fan offscreen.
                    item(key="home:spotlight", span=StaggeredGridItemSpan.FullLine, contentType="featured") {
                        Column {
                            if (featured != null) key(spotlight.map { it.key }, newest, sort, s.recommendTag, s.recommendType) {
                                PosterFan(spotlight, index, model, searchTitle, feedHeight - barHeight - 12.dp) {
                                    spotlightId = spotlight[it].key
                                }
                            }
                            if (!filterPane) Spacer(Modifier.height(barHeight))
                        }
                    }
                    if (firstLoad) item(span=StaggeredGridItemSpan.FullLine) {
                        LoadingStatus("正在加载推荐…", Modifier.fillMaxWidth().testTag("recommendFirstLoad"))
                    } else if (videos.isEmpty()) item(span=StaggeredGridItemSpan.FullLine) {
                        val error = s.recommendError
                        Column(Modifier.fillMaxWidth(), horizontalAlignment=Alignment.CenterHorizontally) {
                            if (error == null) {
                                EmptyPanel("暂无推荐", "这个榜单暂无内容，可以看看其他榜单。", R.drawable.ic_poster)
                            } else {
                                EmptyPanel("推荐加载失败", error, R.drawable.ic_home)
                                GlassButton(onClick = { onTop(); refresh() }) { Text("重试推荐") }
                            }
                            if (!filterPane) GlassTextButton(onClick={ chartDirectoryOpen.value=true }) { Text("切换榜单") }
                        }
                    }
                    items(videos.size - if (skip >= 0) 1 else 0, key = { gridVideo(it).id }, contentType = { "recommendation" }) { i ->
                        val video = gridVideo(i)
                        PosterGridCard(video,model,Modifier.animateItem(
                            fadeInSpec = tween(200), placementSpec = tween(290),
                            fadeOutSpec = tween(140)
                        ).testTag("recommendation:${video.id}"),"recommend") { model.openRecommendation(video) }
                    }

                    if(s.recommendLoading && s.recommendAppending) item(span=StaggeredGridItemSpan.FullLine) { LoadingStatus("正在加载更多…",Modifier.fillMaxWidth()) }
                    if (videos.isNotEmpty() && !s.recommendLoading) item(span=StaggeredGridItemSpan.FullLine) {
                        val error = s.recommendError
                        when {
                            error != null -> Column(Modifier.fillMaxWidth().padding(vertical=8.dp),
                                horizontalAlignment=Alignment.CenterHorizontally, verticalArrangement=Arrangement.spacedBy(8.dp)) {
                                Text(error,style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                GlassButton(onClick={model.recommend(more=s.recommendAppending)}) { Text("重试推荐") }
                            }
                            s.recommendMore -> GlassButton(onClick={model.recommend(more=true)}) { Text("更多推荐") }
                            else -> Row(Modifier.fillMaxWidth().padding(vertical=16.dp),
                                horizontalArrangement=Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                                verticalAlignment=Alignment.CenterVertically) {
                                HorizontalDivider(Modifier.width(24.dp))
                                Text("共 ${videos.size} 部",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                HorizontalDivider(Modifier.width(24.dp))
                            }
                        }
                    }
                }
                if (!filterPane) charts(Modifier.pinToSpotlight(grid))
                val showTop by remember { derivedStateOf { grid.firstVisibleItemIndex>3 } }
                BackToTop(showTop,Modifier.align(Alignment.BottomEnd)) { scope.launch { grid.animateScrollToItem(0);onTop() } }
            }
        }
    }
}

@Composable internal fun BackToTop(visible:Boolean,modifier:Modifier=Modifier,onClick:()->Unit) {
    AnimatedVisibility(visible,modifier.padding(bottom=LocalDockInset.current).padding(16.dp),
        enter=fadeIn(tween(120))+scaleIn(tween(160),initialScale=.9f),
        exit=fadeOut(tween(100))+scaleOut(tween(110),targetScale=.9f)) {
        val interactions = remember { MutableInteractionSource() }
        IconButton(onClick = onClick, enabled = visible, interactionSource = interactions,
            modifier = Modifier.size(IconTarget).testTag("backToTop")) {
            // Unlike a toolbar icon, this control crosses arbitrary artwork and rating badges.
            Surface(Modifier.size(42.dp).pressFeedback(interactions), shape = CircleShape,
                color = Color(0xF2171A20), contentColor = Color.White, shadowElevation = 4.dp,
                border = BorderStroke(1.dp, Color.White.copy(alpha = .45f))) {
                Icon(painterResource(R.drawable.ic_collapse), "回到顶部", Modifier.padding(9.dp))
            }
        }
    }
}

@Composable private fun RowScope.DiscoveryTab(label:String,selected:Boolean,modifier:Modifier=Modifier,onClick:()->Unit) {
    Tab(selected=selected,onClick=onClick,modifier=modifier.weight(1f).heightIn(min=IconTarget).clip(MaterialTheme.shapes.medium),
        selectedContentColor=MaterialTheme.colorScheme.onSurface,unselectedContentColor=MaterialTheme.colorScheme.onSurfaceVariant) {
        Text(label,style=MaterialTheme.typography.titleLarge,
            fontSize=if (LocalDensity.current.fontScale > 1.3f) 16.sp else 20.sp,
            fontWeight=if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines=1,overflow=TextOverflow.Ellipsis)
    }
}

/** The artwork and its caption share the card outline. */
@Composable private fun DiscoveryCard(modifier:Modifier=Modifier,onClick:()->Unit,content:@Composable ColumnScope.()->Unit) {
    val interaction=remember { MutableInteractionSource() }
    val shape = MaterialTheme.shapes.medium
    val dark = LocalPocketDark.current
    val shade = if (dark) Color.Black else Color(0xff1b3152)
    Card(onClick=onClick, modifier=modifier.pressFeedback(interaction)
        .shadow(if (dark) 10.dp else 5.dp, shape, clip = false, ambientColor = shade, spotColor = shade),
        interactionSource=interaction, shape=shape,
        border = if (dark) BorderStroke(.6.dp, Color.White.copy(alpha = .11f)) else null,
        colors=CardDefaults.cardColors(containerColor=if (dark) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surface),
        elevation=CardDefaults.cardElevation(defaultElevation=0.dp,pressedElevation=0.dp),content=content)
}

@Composable internal fun RecommendationRating(video:Video,modifier:Modifier=Modifier,prefix:String="recommend") {
    val rating=video.rating?.toString()
    val provider = if (video.source == Recommendations.source) "豆瓣" else "来源"
    if(rating!=null) Surface(modifier=modifier.testTag("${prefix}Rating:${video.id}").semantics { contentDescription="${provider}评分 $rating 分" },
        shape=RoundedCornerShape(7.dp),color=Color(0xf2222933),contentColor=Color.White) {
        Row(Modifier.padding(horizontal=7.dp,vertical=2.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)) {
            Icon(painterResource(R.drawable.ic_rating),null,Modifier.size(15.dp).testTag("${prefix}Star:${video.id}"),tint=RatingGold)
            Text(rating,style=MaterialTheme.typography.labelMedium, fontWeight=androidx.compose.ui.text.font.FontWeight.Bold)
        }
    }
}

@Composable private fun CatalogSortButton(selected: DiscoverySort, onSelect: (DiscoverySort) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    GlassIconButton(onClick = { expanded = true }, modifier = Modifier.size(IconTarget).testTag("discoverySort")) {
        Icon(painterResource(R.drawable.ic_sort), "排序：${selected.label}", tint = accentIcon)
    }
    GlassMenu(title = "排序", expanded = expanded, onDismissRequest = { expanded = false }) {
        DiscoverySort.entries.forEach { option ->
            SheetChoiceRow(option.label, option == selected) {
                onSelect(option)
                expanded = false
            }
        }
    }
}

@Composable private fun posterColumns() = if (isTelevision) StaggeredGridCells.Adaptive(134.dp) else StaggeredGridCells.Fixed(2)

@Composable private fun PosterGridCard(video:Video,model:AppModel,modifier:Modifier,prefix:String,probe:ProbeStatus?=null,showProbe:Boolean=false,onClick:()->Unit) {
    val anchor = rememberPosterAnchor(video, model)
    DiscoveryCard(onClick={ if(!showProbe || !model.playVerifiedSource(video)) anchor.open(video, onClick) },modifier=modifier.fillMaxWidth().tvItem("$prefix:${video.probeKey()}")) {
        Box(anchor.modifier) {
            LoadedPoster(video,anchor.artwork,Modifier.fillMaxWidth().aspectRatio(2f / 3f).testTag("${prefix}Poster:${video.id}"),shape=RectangleShape,containerColor=MaterialTheme.colorScheme.surfaceContainer,contentScale=ContentScale.Crop)
            // Leave the trailing edge clear for the floating return-to-top control.
            RecommendationRating(video,Modifier.align(Alignment.TopStart).padding(8.dp),prefix)
        }
        Column(Modifier.fillMaxWidth().padding(horizontal=10.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(2.dp)) {
            if(showProbe) MediaProbeIndicator(probe)
            Text(video.title,modifier=Modifier.testTag("${prefix}Title:${video.id}"),
                style=MaterialTheme.typography.titleMedium.copy(lineBreak=LineBreak.Heading),
                color=MaterialTheme.colorScheme.onSurface,maxLines=2,overflow=TextOverflow.Ellipsis)
            val metadata = remember(video.typeName, video.subtitle) {
                listOf(video.typeName, video.subtitle).filter { it.isNotBlank() }.distinct().joinToString(" · ")
            }
            if(metadata.isNotBlank()) Text(metadata,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
        }
    }
}

internal val HomeHeadingHeight = 56.dp

@Composable private fun DiscoveryHeading(
    selected: Int, position: () -> Float, select: (Int) -> Unit, search: () -> Unit
) {
    val cell = with(LocalDensity.current) { maxOf(64.dp, 16.sp.toDp() * 2 + 24.dp) }
    Row(Modifier.fillMaxWidth().heightIn(min = HomeHeadingHeight)
        .padding(start = 8.dp, end = PageGutter).testTag("recommendToolbar"),
        verticalAlignment = Alignment.CenterVertically) {
        // Align the TV toolbar with the posters so Down enters the reel, clear of the chart pane.
        if (isTelevision) Spacer(Modifier.weight(1.6f))
        SlidingTabs(position, 2, Modifier.width(cell * 2)) {
            DiscoveryTab("推荐", selected == 0, Modifier.tvItem("recommend", initial = selected == 0)) { select(0) }
            DiscoveryTab("分类", selected == 1, Modifier.tvItem("catalog", initial = selected == 1)) { select(1) }
        }
        if (isTelevision) {
            GlassTextButton(onClick = search, modifier = Modifier.tvItem("search").testTag("openSearch")) {
                Icon(painterResource(R.drawable.ic_search), null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("搜索", style = MaterialTheme.typography.titleMedium)
            }
            Spacer(Modifier.weight(1f))
        } else {
            Spacer(Modifier.weight(1f))
            GlassIconButton(onClick = search, accent = true, modifier = Modifier.testTag("openSearch")) {
                Icon(painterResource(R.drawable.ic_search), "搜索")
            }
        }
    }
}
