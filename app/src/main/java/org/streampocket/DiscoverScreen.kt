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
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.*
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.LineBreak

@OptIn(ExperimentalMaterial3Api::class,ExperimentalLayoutApi::class)
@Composable fun DiscoverScreen(s:UiState,model:AppModel,addSource:()->Unit,searchTitle:(String)->Unit,
    recommendations:MutableState<Boolean> = rememberSaveable { mutableStateOf(true) },catalogQuery:String=s.catalogQuery,liveTab:MutableState<Boolean> = rememberSaveable { mutableStateOf(false) },liveQuery:String="",onTop:()->Unit={},
    manageSources:()->Unit=addSource,clearLiveSearch:()->Unit={},onOpenSearch:()->Unit={},showHeader:Boolean=true,trialVisible:Boolean=true) {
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
    val catalogProbeVisible=!recommendations.value && !liveTab.value && s.catalogQuery.isNotBlank()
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
    if(picker!=null) HandleOnlySheet(onDismissRequest={picker=null}) {
        SheetSystemBars()
        Column(Modifier.fillMaxWidth()) {
        LazyColumn(Modifier.fillMaxWidth().weight(1f,fill=false).testTag("catalogPicker"),contentPadding=PaddingValues(start=PageGutter,end=PageGutter,bottom=24.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            item { Row(verticalAlignment=Alignment.CenterVertically) {
                Text(if(picker=="source") "选择片库" else "筛选题材",Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
                PocketClose { picker=null }
            } }
            if(picker=="source") {
                item {
                    ListItem(headlineContent={Text("全部来源")}, leadingContent={Checkbox(draftSources.isEmpty(),onCheckedChange=null)},
                        colors=ListItemDefaults.colors(containerColor=androidx.compose.ui.graphics.Color.Transparent),
                        modifier=Modifier.toggleable(draftSources.isEmpty(),role=androidx.compose.ui.semantics.Role.Checkbox) { draftSources=emptyList() })
                }
                items(sources,key={it.key}) { source ->
                    ListItem(colors=ListItemDefaults.colors(containerColor=androidx.compose.ui.graphics.Color.Transparent),headlineContent={Text(source.name)},leadingContent={Checkbox(checked=source.key in draftSources,onCheckedChange=null)},
                        modifier=Modifier.fillMaxWidth().toggleable(value=source.key in draftSources,role=androidx.compose.ui.semantics.Role.Checkbox) {
                            draftSources=if(source.key in draftSources) draftSources-source.key else draftSources+source.key
                        }.testTag("catalogSource:${source.key}"))
                }
            } else {
                item { Text("多选取并集，不选即不限",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant) }
                item { FlowRow(Modifier.fillMaxWidth().testTag("catalogGenres"),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    Genre.entries.filter { it!=Genre.UNKNOWN }.forEach { option ->
                        ContentFilterChip(selected=if(option==Genre.ALL) draftGenres.isEmpty() && draftCategory==null else option.name in draftGenres,
                            onClick={
                                draftCategory=null
                                draftGenres=if(option==Genre.ALL) emptyList() else if(option.name in draftGenres) draftGenres-option.name else draftGenres+option.name
                            },
                            modifier=Modifier.testTag("catalogGenre:${option.name}"),reserveSelectionSpace=true,label={Text(option.label)})
                    }
                } }
                if(s.categories.isNotEmpty()) {
                    item { Text("片库分类",style=MaterialTheme.typography.titleSmall) }
                    item { FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        s.categories.forEach { category ->
                            ContentFilterChip(selected=draftCategory==category.id,
                                onClick={draftGenres=emptyList();draftCategory=if(draftCategory==category.id) null else category.id},
                                modifier=Modifier.testTag("sourceCategory:${category.id}"),reserveSelectionSpace=true,label={Text(category.name)})
                        }
                    } }
                }
            }
        }
        run {
            HorizontalDivider()
            Row(Modifier.fillMaxWidth().padding(horizontal=PageGutter,vertical=12.dp),horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically) {
                GlassTextButton(onClick={if(picker=="source") draftSources=emptyList() else { draftGenres=emptyList();draftCategory=null }},modifier=Modifier.testTag("clearCatalogFilters")) { Text("重置") }
                GlassButton(shape=MaterialTheme.shapes.medium,onClick={
                    if(picker=="source") model.browseSources(draftSources.toSet(),query=catalogQuery.trim(),genres=s.catalogGenres)
                    else model.browseSources(s.catalogSourceKeys,draftCategory,catalogQuery.trim(),genres=draftGenres.map { Genre.valueOf(it) }.toSet())
                    picker=null
                },modifier=Modifier.weight(1f).heightIn(min=48.dp).testTag("applyCatalogFilters")) { Text("应用") }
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
    LaunchedEffect(recommendations.value,liveTab.value,s.catalogVideos.size,s.catalogLoading,s.catalogSourceKeys,s.catalogCategory,s.catalogGenres,s.catalogQuery) {
        if(!recommendations.value && !liveTab.value && s.catalogVideos.isNotEmpty()) snapshotFlow {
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
    fun selectedTabFromState()=if(liveTab.value) 2 else if(recommendations.value) 0 else 1
    val selectedTab=selectedTabFromState()
    val pager=rememberPagerState(initialPage=selectedTab,pageCount={3})
    val toolbarScroll=rememberSaveable(saver=HomeSearchScroll.Saver) { HomeSearchScroll() }
    val connection=rememberSearchScrollConnection(toolbarScroll,showHeader)
    // null selects recent channels. Empty selects all, even for providers with a group named “最近看过”.
    var liveGroup by rememberSaveable(s.liveSourceKey) { mutableStateOf<String?>("") }
    val recent = remember(s.liveChannels, s.saved.history) { recentLiveChannels(s.liveChannels, s.saved.history) }
    LaunchedEffect(recent.isEmpty(), liveGroup) { if (recent.isEmpty() && liveGroup == null) liveGroup = "" }
    if(showHeader) LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.collect { page ->
            if(page!=selectedTabFromState()) {
                liveTab.value=page==2
                recommendations.value=page==0
                toolbarScroll.reveal()
            }
        }
    }
    val revealTop={ toolbarScroll.reveal();onTop() }
    BoxWithConstraints(Modifier.fillMaxSize()) {
    val density = LocalDensity.current
    val inset = if (maxWidth < 360.dp) 12.dp else PageGutter
    val gap = if (maxWidth < 360.dp) 4.dp else ActionGap
    val filterPane = maxWidth >= 960.dp && maxHeight >= 500.dp && density.fontScale <= 1.3f
    val typeWidth = maxOf(IconTarget, with(density) { MaterialTheme.typography.labelLarge.fontSize.toDp() * 2 } + 20.dp)
    val tabStyle = if (density.fontScale > 1.3f) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium
    val minTabs = maxOf(IconTarget, with(density) { tabStyle.fontSize.toDp() * 2 } + 6.dp) * 3
    val available = maxWidth - inset * 2 - (IconTarget + gap) * 2 - if (filterPane) IconTarget + gap else 0.dp
    val short = maxHeight < 440.dp
    val inlineTypes = available >= minTabs + typeWidth * 2 + gap
    val tabsWidth = if (density.fontScale > 1.3f) 236.dp else 192.dp
    var navigationOpen by rememberSaveable { mutableStateOf(false) }
    val mediaTypes: @Composable () -> Unit = {
        RecommendationTypes(s.recommendType, typeWidth) { model.selectChart(it) }
    }
    Column(Modifier.fillMaxSize().nestedScroll(connection)) {
        val header:@Composable ()->Unit = {
            Column(Modifier.fillMaxWidth()) {
                if (showHeader && selectedTab == 0 && !navigationOpen) {
                    DiscoveryHeading(onOpenSearch) { navigationOpen = true }
                }
                if(showHeader && (selectedTab != 0 || navigationOpen)) Row(Modifier.fillMaxWidth().padding(horizontal=inset).testTag("recommendToolbar"),
                    horizontalArrangement=Arrangement.spacedBy(gap),verticalAlignment=Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        SlidingTabs({ pager.currentPage + pager.currentPageOffsetFraction },3,Modifier.width(tabsWidth)) {
                            listOf("推荐","分类","直播").forEachIndexed { index,label ->
                                DiscoveryTab(label,selectedTab==index,if(index==2) Modifier.testTag("liveTab") else Modifier) {
                                    scope.launch { pager.animateScrollToPage(index) }
                                }
                            }
                        }
                    }
                    // Reserve the same measured width on every page, including at fractional densities.
                    if (inlineTypes) Box(Modifier.width(typeWidth * 2)) {
                        if (selectedTab == 0) mediaTypes()
                    }
                    if (selectedTab == 0 && filterPane) {
                        GlassIconButton(onClick = ::refreshRecommendations, accent = true,
                            enabled = !s.recommendLoading, colors = accentButtonColors()) {
                            Icon(painterResource(R.drawable.ic_refresh), "刷新推荐")
                        }
                    }
                    GlassIconButton(onClick=onOpenSearch,accent=true,
                        modifier=Modifier.testTag("openSearch"),colors=accentButtonColors()) {
                        Icon(painterResource(R.drawable.ic_search),"搜索")
                    }
                    if (selectedTab == 0) GlassIconButton(onClick={navigationOpen=false}, modifier=Modifier.testTag("closeChannels")) {
                        Icon(painterResource(R.drawable.ic_close),"收起频道与榜单")
                    }
                }
                if (showHeader && navigationOpen && selectedTab == 0 && !filterPane) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = inset), verticalAlignment=Alignment.CenterVertically,
                        horizontalArrangement=Arrangement.SpaceBetween) {
                        if (!inlineTypes) mediaTypes()
                        if (inlineTypes || short) {
                            ChartStrip(s.recommendType,s.recommendTag,chartDirectoryOpen.value, Modifier.weight(1f)) {
                                model.selectChart(s.recommendType,it)
                            }
                        }
                        AllChartsButton(recommendationSort) { chartDirectoryOpen.value = true }
                    }
                    if (!inlineTypes && !short) {
                        ChartStrip(s.recommendType, s.recommendTag, chartDirectoryOpen.value,
                            Modifier.fillMaxWidth().padding(horizontal = inset)) { tag ->
                            model.selectChart(s.recommendType, tag)
                        }
                    }
                }
                if(selectedTab==2) LiveFilters(s,model,liveGroup,recent) { liveGroup=it }
                if(selectedTab==1 && s.catalogSource!=null) {
                    CatalogFilters(s,model,sources,catalogQuery,catalogVideos,catalogSort,{catalogSort=it},::openPicker)
                }
            }
        }
        if(showHeader) CollapsingHomeSearch(toolbarScroll,statusBars=false,content=header) else header()
        val pageContent:@Composable (Int)->Unit = { page ->
            when(page) {
                0 -> RecommendationList(s,model,recommendationSort,{recommendationSort=it},revealTop,chartDirectoryOpen,filterPane,recommendationDemand,::refreshRecommendations,navigationOpen,searchTitle)
                2 -> LiveScreen(s,model,liveQuery,liveGroup,recent,manageSources,addSource,{liveGroup="";clearLiveSearch()},searchTitle,revealTop)
                else -> CatalogList(s,model,sources,catalogVideos,catalogState,addSource,manageSources,searchTitle,::openPicker,{catalogSort=DiscoverySort.DEFAULT},revealTop)
            }
        }
        if(showHeader) HorizontalPager(state=pager,modifier=Modifier.fillMaxSize().testTag("discoveryPages"),pageContent={ pageContent(it) })
        else pageContent(selectedTab)
    }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun CatalogFilters(s:UiState,model:AppModel,sources:List<Source>,catalogQuery:String,
    catalogVideos:List<Video>,catalogSort:DiscoverySort,onSort:(DiscoverySort)->Unit,openPicker:(String)->Unit) {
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
            DiscoverySortControl(catalogSort,onSort,catalogVideos,false,compact=true)
        }
        if(s.catalogSourceKeys.isNotEmpty() || s.catalogGenres.isNotEmpty() || s.catalogCategory!=null) {
            LazyRow(Modifier.fillMaxWidth().testTag("activeCatalogFilters"),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                items(sources.filter { it.key in s.catalogSourceKeys },key={it.key}) { selected ->
                    InputChip(selected=true,border=null,onClick={model.browseSources(s.catalogSourceKeys-selected.key,query=catalogQuery.trim(),genres=s.catalogGenres)},
                        label={Text(selected.name,maxLines=1,overflow=TextOverflow.Ellipsis)},trailingIcon={Icon(painterResource(R.drawable.ic_close),"取消${selected.name}",Modifier.size(16.dp))},
                        modifier=Modifier.widthIn(max=200.dp).testTag("activeSource:${selected.key}"))
                }
                items(s.catalogGenres.sortedBy { it.ordinal },key={it.name}) { genre ->
                    InputChip(selected=true,border=null,onClick={model.browseSources(s.catalogSourceKeys,query=catalogQuery.trim(),genres=s.catalogGenres-genre)},
                        label={Text(genre.label)},trailingIcon={Icon(painterResource(R.drawable.ic_close),"取消${genre.label}",Modifier.size(16.dp))},
                        modifier=Modifier.testTag("activeGenre:${genre.name}"))
                }
                s.categories.find { it.id==s.catalogCategory }?.let { category -> item {
                    InputChip(selected=true,border=null,onClick={model.browseSources(s.catalogSourceKeys,query=catalogQuery.trim())},label={Text(category.name)},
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
        LazyVerticalStaggeredGrid(columns=StaggeredGridCells.Fixed(2),modifier=Modifier.fillMaxSize().testTag("catalogList"),state=catalogState,contentPadding=PaddingValues(start=PageGutter,end=PageGutter,top=8.dp,bottom=16.dp+LocalDockInset.current),horizontalArrangement=Arrangement.spacedBy(12.dp),verticalItemSpacing=12.dp) {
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
    recommendationDemand:MutableIntState, refresh:()->Unit, navigationOpen:Boolean, searchTitle:(String)->Unit) {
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
        ChartDirectory(s, sort, onSort, model::selectChart, refresh, if (filterPane) null else closePicker)
    }
    if (!filterPane && chartDirectoryOpen.value) HandleOnlySheet(onDismissRequest=closePicker) {
        SheetSystemBars()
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
                PageLoading("正在加载推荐…", Modifier.padding(bottom=LocalDockInset.current).testTag("recommendFirstLoad"))
                return@Column
            }
            PocketRefreshBox(refreshing=s.recommendLoading && !s.recommendAppending && !firstLoad,onRefresh={refresh()},modifier=Modifier.weight(1f).testTag("recommendRefresh")) {
                // A partially visible retry must not accept taps through the floating navigation bar.
                val dock = LocalDockInset.current
                val reserved = if (s.recommendError != null) dock else 0.dp
                LazyVerticalStaggeredGrid(columns=StaggeredGridCells.Fixed(2),state=grid,
                    modifier=Modifier.fillMaxSize().padding(bottom=reserved).testTag("recommendationGrid"),
                    contentPadding=PaddingValues(start=PageGutter,end=PageGutter,top=12.dp,bottom=16.dp+dock-reserved),
                    horizontalArrangement=Arrangement.spacedBy(12.dp),verticalItemSpacing=12.dp) {
                    // The empty, retry and loaded states share the same leading key. Otherwise
                    // a lazy grid pins the chart title and scrolls the newly inserted fan offscreen.
                    item(key="home:spotlight", span=StaggeredGridItemSpan.FullLine, contentType="featured") {
                        Column(Modifier.fillMaxWidth(), verticalArrangement=Arrangement.spacedBy(8.dp)) {
                            if (featured != null) key(spotlight.map { it.key }, newest, sort, s.recommendTag, s.recommendType) {
                                PosterFan(spotlight, index, model, searchTitle) { spotlightId = spotlight[it].key }
                            }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                val tag = s.recommendTag
                                val label = when {
                                    tag in listOf("热门","经典","最新","豆瓣高分") ->
                                        tag + if (s.recommendType == "tv") "剧集" else "电影"
                                    else -> tag
                                }
                                Text(label, Modifier.weight(1f).semantics { heading() },
                                    style=MaterialTheme.typography.titleLarge, maxLines=2, overflow=TextOverflow.Ellipsis)
                                if (!filterPane && !navigationOpen) AllChartsButton(sort) { chartDirectoryOpen.value = true }
                            }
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
                        PosterGridCard(video,model,Modifier.animateItem(fadeInSpec=tween(200),placementSpec=tween(290),
                            fadeOutSpec=tween(140)).testTag("recommendation:${video.id}"),"recommend") { model.openRecommendation(video) }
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
        Text(label,style=if (LocalDensity.current.fontScale > 1.3f) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
            maxLines=1,overflow=TextOverflow.Ellipsis)
    }
}

/** The artwork and its caption share the card outline. */
@Composable private fun DiscoveryCard(modifier:Modifier=Modifier,onClick:()->Unit,content:@Composable ColumnScope.()->Unit) {
    val interaction=remember { MutableInteractionSource() }
    Card(onClick=onClick,modifier=modifier.pressFeedback(interaction),interactionSource=interaction,
        shape=MaterialTheme.shapes.medium,
        colors=CardDefaults.cardColors(containerColor=Color.Transparent),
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

@Composable private fun DiscoverySortControl(selected:DiscoverySort,onSelect:(DiscoverySort)->Unit,videos:List<Video>,recommendation:Boolean,compact:Boolean=false) {
    var expanded by remember { mutableStateOf(false) }
    val count: @Composable () -> Unit = {
        Text("${videos.size} 部",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
    val menu: @Composable () -> Unit = {
        Box {
            if(compact) GlassIconButton(onClick={expanded=true},modifier=Modifier.size(48.dp).testTag("discoverySort")) { Icon(painterResource(R.drawable.ic_sort),"排序：${selected.label}",tint=accentIcon) }
            else GlassTextButton(onClick={expanded=true},modifier=Modifier.heightIn(min=48.dp).testTag("discoverySort")) { Text("排序：${selected.label}");Icon(painterResource(R.drawable.ic_chevron_down),null) }
            GlassMenu(title="排序",expanded=expanded,onDismissRequest={expanded=false}) {
                DiscoverySort.entries.forEach { option ->
                    DropdownMenuItem(text={Text(option.label)},onClick={onSelect(option);expanded=false},
                        enabled=option!=DiscoverySort.UPDATED || !recommendation,
                        trailingIcon={if(option==selected) Text("已选")})
                }
            }
        }
    }
    if(compact) menu()
    else if(LocalDensity.current.fontScale>1.3f) {
        Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)) { count();menu() }
    } else {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
            count();menu()
        }
    }
}

/** Material 3 1.3 dialogs do not inherit the activity's explicit day/night system-bar appearance. */
@Composable internal fun SheetSystemBars() {
    val view=androidx.compose.ui.platform.LocalView.current
    val dark=LocalPocketDark.current
    DisposableEffect(view,dark) {
        val update=Runnable {
            val window=generateSequence(view.parent) { it.parent }
                .filterIsInstance<androidx.compose.ui.window.DialogWindowProvider>().firstOrNull()?.window
            window?.let {
                androidx.core.view.WindowCompat.getInsetsController(it,it.decorView).apply {
                    isAppearanceLightStatusBars=!dark;isAppearanceLightNavigationBars=!dark
                }
                if(android.os.Build.VERSION.SDK_INT>=29) it.isNavigationBarContrastEnforced=false
            }
        }
        view.post(update)
        onDispose { view.removeCallbacks(update) }
    }
}

@Composable private fun PosterGridCard(video:Video,model:AppModel,modifier:Modifier,prefix:String,probe:ProbeStatus?=null,showProbe:Boolean=false,onClick:()->Unit) {
    val anchor = rememberPosterAnchor(video, model)
    DiscoveryCard(onClick={ if(!showProbe || !model.playVerifiedSource(video)) anchor.open(video, onClick) },modifier=modifier.fillMaxWidth()) {
        Box(anchor.modifier.clip(MaterialTheme.shapes.medium)) {
            LoadedPoster(video,anchor.artwork,Modifier.fillMaxWidth().aspectRatio(2f / 3f).testTag("${prefix}Poster:${video.id}"),shape=RectangleShape,containerColor=MaterialTheme.colorScheme.surfaceContainer,contentScale=ContentScale.Crop)
            // Leave the trailing edge clear for the floating return-to-top control.
            RecommendationRating(video,Modifier.align(Alignment.TopStart).padding(8.dp),prefix)
        }
        Column(Modifier.fillMaxWidth().padding(horizontal=2.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(2.dp)) {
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

@Composable private fun DiscoveryHeading(search: () -> Unit, toggle: () -> Unit) {
    val ink = MaterialTheme.colorScheme.onSurface
    val accent = accentIcon
    Row(Modifier.fillMaxWidth().heightIn(min=56.dp).padding(start=PageGutter, end=8.dp),
        verticalAlignment=Alignment.CenterVertically) {
        Box(Modifier.size(29.dp).clip(RoundedCornerShape(7.dp))) {
            Image(painterResource(R.drawable.pocket_background), null, Modifier.fillMaxSize())
            Image(painterResource(R.drawable.pocket_mark), null,
                Modifier.fillMaxSize().graphicsLayer { scaleX=1.28f; scaleY=1.28f })
        }
        Spacer(Modifier.width(9.dp))
        Text("口袋片源", Modifier.weight(1f), style=MaterialTheme.typography.titleLarge,
            maxLines=1, overflow=TextOverflow.Ellipsis, fontWeight=FontWeight.Bold)
        GlassIconButton(onClick=search, accent=true, modifier=Modifier.testTag("openSearch")) {
            Icon(painterResource(R.drawable.ic_search),"搜索")
        }
        GlassIconButton(onClick=toggle, modifier=Modifier.testTag("browseChannels").semantics {
            stateDescription="已收起"
            contentDescription="频道与榜单"
        }) {
            Canvas(Modifier.fillMaxSize()) {
                val unit = size.minDimension / 24
                repeat(4) { i ->
                    val corner = Offset((6.5f + (i % 2) * 11) * unit, (6.5f + (i / 2) * 11) * unit)
                    val stroke = Stroke(unit * 1.8f)
                    if (i == 1) drawCircle(accent, 3.5f * unit, corner, style = stroke)
                    else drawRoundRect(ink, corner - Offset(3.5f * unit, 3.5f * unit),
                        Size(7f * unit, 7f * unit), CornerRadius(1.9f * unit), style = stroke)
                }
            }
        }
    }
}
