// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.compose.ui.res.painterResource
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asImageBitmap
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
import androidx.compose.ui.semantics.stateDescription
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
    val recommendationFilters=rememberSaveable { mutableStateOf(false) }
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
    // Keep the same tab centers when the recommendation tools leave the row on page settle.
    val toolGap=4.dp
    val toolbarSpace=maxWidth-PageGutter*2-(IconTarget+toolGap)*2
    // Allow for four full-width glyphs and the dropdown arrow even with larger system text.
    val styles = MaterialTheme.typography
    val density = LocalDensity.current
    val normalTag = with(density) { styles.labelLarge.fontSize.toDp() * 4 } + 18.dp
    val smallTag = with(density) { styles.labelMedium.fontSize.toDp() * 4 } + 18.dp
    val tagWidth=(toolbarSpace-IconTarget*3-toolGap).coerceIn(IconTarget,normalTag+10.dp)
    val compactTools=maxWidth < 360.dp || density.fontScale>1.3f || tagWidth < smallTag
    val filterPane = !compactTools && maxWidth >= 960.dp && maxHeight >= 500.dp
    val tabsWidth=(toolbarSpace - if(compactTools || filterPane) 0.dp else tagWidth+toolGap)
        .coerceIn(IconTarget*3,if(LocalDensity.current.fontScale>1.3f) 236.dp else 198.dp)
    Column(Modifier.fillMaxSize().nestedScroll(connection)) {
        val header:@Composable ()->Unit = {
            Column(Modifier.fillMaxWidth()) {
                if(showHeader) Row(Modifier.fillMaxWidth().padding(horizontal=PageGutter).testTag("recommendToolbar"),
                    horizontalArrangement=Arrangement.spacedBy(toolGap),verticalAlignment=Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        SlidingTabs({ pager.currentPage + pager.currentPageOffsetFraction },3,Modifier.width(tabsWidth)) {
                            listOf("推荐","分类","直播").forEachIndexed { index,label ->
                                DiscoveryTab(label,selectedTab==index,if(index==2) Modifier.testTag("liveTab") else Modifier) {
                                    scope.launch { pager.animateScrollToPage(index) }
                                }
                            }
                        }
                    }
                    if(selectedTab==0) {
                        val picker=Modifier.testTag("recommendCategoryPicker").semantics {
                            contentDescription="筛选推荐"
                            stateDescription=s.recommendTag
                        }
                        if (compactTools) {
                            GlassIconButton(onClick={recommendationFilters.value=true},modifier=picker) {
                                Icon(painterResource(R.drawable.ic_sort),null,tint=accentIcon)
                            }
                        } else {
                            if (!filterPane) GlassTextButton(onClick={recommendationFilters.value=true},modifier=picker.widthIn(max=tagWidth),
                                contentPadding=PaddingValues(horizontal=if(tagWidth >= normalTag+8.dp) 4.dp else 0.dp)) {
                                val tight = s.recommendTag.length >= 4 && tagWidth < normalTag
                                Text(s.recommendTag,Modifier.weight(1f,fill=false),style=if(tight) styles.labelMedium else styles.labelLarge,
                                    maxLines=1,overflow=TextOverflow.Ellipsis)
                                Icon(painterResource(R.drawable.ic_chevron_down),null,Modifier.size(16.dp))
                            }
                            GlassIconButton(onClick=::refreshRecommendations,accent=true,enabled=!s.recommendLoading,
                                colors=accentButtonColors()) {
                                Icon(painterResource(R.drawable.ic_refresh),"刷新推荐")
                            }
                        }
                    }
                    GlassIconButton(onClick=onOpenSearch,accent=true,modifier=Modifier.testTag("openSearch"),
                        colors=accentButtonColors()) {
                        Icon(painterResource(R.drawable.ic_search),"搜索")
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
                0 -> RecommendationList(s,model,recommendationSort,{recommendationSort=it},revealTop,recommendationFilters,compactTools,filterPane,recommendationDemand,::refreshRecommendations)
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
@Composable private fun RecommendationList(s:UiState,model:AppModel,sort:DiscoverySort,onSort:(DiscoverySort)->Unit,onTop:()->Unit,categoryPicker:MutableState<Boolean>,compactTools:Boolean,filterPane:Boolean,
    recommendationDemand:MutableIntState,refresh:()->Unit) {
    val videos=remember(s.recommendations,sort) { sort.apply(s.recommendations) }
    val spotlightCount = minOf(5, videos.size)
    var spotlightId by rememberSaveable(s.recommendType, s.recommendTag, sort.name) { mutableStateOf<String?>(null) }
    val index = (0 until spotlightCount).firstOrNull { videos[it].id == spotlightId } ?: 0
    val featured = videos.getOrNull(index)
    // The grid shares the original list. A shuffle only changes the single index it skips.
    fun gridVideo(i: Int) = videos[if (i < index) i else i + 1]
    val resume = remember(s.saved) { s.saved.homeResume() }
    val grid=rememberLazyStaggeredGridState()
    val launchPosters = LocalFirstViewportPosters.current
    if (launchPosters != null) {
        LaunchedEffect(launchPosters, grid, featured?.id) {
            snapshotFlow { grid.layoutInfo }.collect { layout ->
                if (layout.totalItemsCount > 0) {
                    launchPosters.visibleIds = layout.visibleItemsInfo
                        .filter { it.contentType == "featured" || it.contentType == "recommendation" }
                        .mapNotNull { if (it.contentType == "featured") featured?.id else it.key as? String }.toSet()
                }
            }
        }
    }
    val scope=rememberCoroutineScope()
    val latest by rememberUpdatedState(s)
    ScrollToTopOnChange(s.recommendType,s.recommendTag,sort.name) { grid.scrollToItem(0) }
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
    val closePicker = { categoryPicker.value=false }
    val filters: @Composable () -> Unit = {
        RecommendationFilters(s, model, sort, onSort, compactTools, filterPane, refresh, closePicker)
    }
    if (!filterPane && categoryPicker.value) HandleOnlySheet(onDismissRequest=closePicker) {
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
            if(firstLoad) {
                if (resume != null) Box(Modifier.padding(horizontal = PageGutter, vertical = 12.dp)) {
                    ContinueWatching(resume, model)
                }
                PageLoading("正在加载推荐…", Modifier.padding(bottom=LocalDockInset.current).testTag("recommendFirstLoad"))
                return@Column
            }
            PocketRefreshBox(refreshing=s.recommendLoading && !s.recommendAppending,onRefresh={refresh()},modifier=Modifier.weight(1f).testTag("recommendRefresh")) {
                // A partially visible retry must not accept taps through the floating navigation bar.
                val dock = LocalDockInset.current
                val reserved = if (s.recommendError != null) dock else 0.dp
                LazyVerticalStaggeredGrid(columns=StaggeredGridCells.Fixed(2),state=grid,
                    modifier=Modifier.fillMaxSize().padding(bottom=reserved).testTag("recommendationGrid"),
                    contentPadding=PaddingValues(start=PageGutter,end=PageGutter,top=12.dp,bottom=16.dp+dock-reserved),
                    horizontalArrangement=Arrangement.spacedBy(12.dp),verticalItemSpacing=12.dp) {
                    if (videos.isEmpty()) item(span=StaggeredGridItemSpan.FullLine) {
                        val error = s.recommendError
                        Column(Modifier.fillMaxWidth(), horizontalAlignment=Alignment.CenterHorizontally) {
                            if (error == null) {
                                EmptyPanel("暂无推荐", "当前分类暂无推荐，请切换分类。", R.drawable.ic_poster)
                            } else {
                                EmptyPanel("推荐加载失败", error, R.drawable.ic_home)
                                GlassButton(onClick=refresh) { Text("重试推荐") }
                            }
                            if (!filterPane) GlassTextButton(onClick={ categoryPicker.value=true }) { Text("切换分类") }
                        }
                    }
                    // Keep a stable full-width slot so swapping the feature never scrolls to its old grid position.
                    if (featured != null) item(key="home:spotlight", span=StaggeredGridItemSpan.FullLine, contentType="featured") {
                        FeaturedRecommendation(featured, model, index, spotlightCount) {
                            spotlightId = videos[(index + 1) % spotlightCount].id
                        }
                    }
                    if (resume != null) item(key="home:resume", span=StaggeredGridItemSpan.FullLine, contentType="continue") {
                        ContinueWatching(resume, model)
                    }
                    items((videos.size - 1).coerceAtLeast(0), key = { gridVideo(it).id }, contentType = { "recommendation" }) { i ->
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

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun RecommendationFilters(
    s: UiState, model: AppModel, sort: DiscoverySort, onSort: (DiscoverySort) -> Unit,
    compactTools: Boolean, filterPane: Boolean, refresh: () -> Unit, close: () -> Unit
) {
    var draftType by rememberSaveable { mutableStateOf(s.recommendType) }
    var draftTag by rememberSaveable { mutableStateOf(s.recommendTag) }
    var draftSort by rememberSaveable { mutableStateOf(sort) }
    val gutter = if (windowSizeDp().width < 376.dp) 16.dp else PageGutter
    Column(Modifier.fillMaxWidth()) {
        LazyColumn(Modifier.fillMaxWidth().weight(1f,fill=false).testTag("recommendCategorySheet"),contentPadding=PaddingValues(horizontal=gutter,vertical=12.dp)) {
            item { Row(verticalAlignment=Alignment.CenterVertically) {
                Text("推荐分类",Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
                if (compactTools) GlassIconButton(onClick={close();refresh()},enabled=!s.recommendLoading,
                    colors=accentButtonColors()) {
                    Icon(painterResource(R.drawable.ic_refresh),"刷新推荐")
                }
                if (!filterPane) PocketClose(close)
            } }
            item { Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                listOf("tv" to "剧集","movie" to "电影").forEach { (type,label) -> ContentFilterChip(selected=draftType==type,onClick={if(draftType!=type) { draftType=type;draftTag="热门" }},modifier=Modifier.testTag("recommendType:$type"),label={Text(label)}) }
            } }
            item { Text("排序",Modifier.padding(top=8.dp),style=MaterialTheme.typography.titleSmall) }
            item { FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                DiscoverySort.entries.filter { it!=DiscoverySort.UPDATED }.forEach { option ->
                    ContentFilterChip(selected=draftSort==option,onClick={draftSort=option},label={Text(option.label)})
                }
            } }
            if (draftType == "tv") {
                item {
                    RecommendationTagGroup("豆瓣高分剧集", SeriesChart.doubanTags, draftTag, ranked = true) { draftTag = it }
                }
                item {
                    RecommendationTagGroup("Bangumi 高分榜", SeriesChart.bangumiTags, draftTag, ranked = true) { draftTag = it }
                }
            }
            item {
                val tags = if (draftType == "tv") Recommendations.tvCategories else Recommendations.tags(draftType)
                RecommendationTagGroup("地区与类型", tags, draftTag) { draftTag = it }
            }
        }
        ContentDivider()
        Row(Modifier.fillMaxWidth().padding(horizontal=gutter,vertical=12.dp),horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically) {
            GlassTextButton(onClick={draftTag="热门";draftSort=DiscoverySort.DEFAULT}) { Text("重置") }
            GlassButton(shape=MaterialTheme.shapes.medium,onClick={
                close()
                onSort(draftSort)
                if(draftType!=s.recommendType || draftTag!=s.recommendTag) model.recommend(draftType,draftTag)
            },modifier=Modifier.weight(1f).testTag("applyRecommendCategory")) { Text("应用") }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun RecommendationTagGroup(title: String, tags: List<String>, selected: String,
    ranked: Boolean = false, onSelect: (String) -> Unit) {
    FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        if (ranked) {
            val minimum = SeriesChart.find("tv", selected)?.takeIf { it.tag in tags }?.minimum ?: SeriesChart.POPULAR.minimum
            Text("$minimum 分起 · 至少 ${SeriesChart.MIN_VOTES} 人评分", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(ActionGap)) {
        tags.forEach { tag ->
            ContentFilterChip(selected = selected == tag, onClick = { onSelect(tag) },
                modifier = Modifier.testTag("recommendCategory:$tag"), label = { Text(tag) })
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
@Composable private fun DiscoveryCard(modifier:Modifier=Modifier,featured:Boolean=false,onClick:()->Unit,content:@Composable ColumnScope.()->Unit) {
    val interaction=remember { MutableInteractionSource() }
    Card(onClick=onClick,modifier=modifier.pressFeedback(interaction),interactionSource=interaction,
        shape=if (featured) MaterialTheme.shapes.extraLarge else MaterialTheme.shapes.large,
        colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surfaceContainerLow),
        elevation=CardDefaults.cardElevation(defaultElevation=0.dp,pressedElevation=0.dp),content=content)
}

@Composable internal fun RecommendationRating(video:Video,modifier:Modifier=Modifier,prefix:String="recommend") {
    val rating=video.rating?.toString()
    val provider = when (video.source) {
        Recommendations.source -> "豆瓣"
        Bangumi.source -> "Bangumi"
        else -> "来源"
    }
    if(rating!=null) Surface(modifier=modifier.testTag("${prefix}Rating:${video.id}").semantics { contentDescription="${provider}评分 $rating 分" },
        shape=RoundedCornerShape(50),color=Color(0xd9050a0f),contentColor=Color.White) {
        Row(Modifier.padding(horizontal=8.dp,vertical=4.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)) {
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
        Box(anchor.modifier) {
            LoadedPoster(video,anchor.artwork,Modifier.fillMaxWidth().aspectRatio(2f / 3f).testTag("${prefix}Poster:${video.id}"),shape=RectangleShape,containerColor=MaterialTheme.colorScheme.surfaceContainer,contentScale=ContentScale.Crop)
            // Leave the trailing edge clear for the floating return-to-top control.
            RecommendationRating(video,Modifier.align(Alignment.TopStart).padding(8.dp),prefix)
        }
        Column(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(2.dp)) {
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

/** Keep the artwork, scrim and captions together throughout the poster transition. */
@Composable private fun FeaturedRecommendation(video:Video,model:AppModel,index:Int,count:Int,next:()->Unit) {
    val anchor = rememberPosterAnchor(video, model, large=true)
    val artwork = anchor.artwork
    val tones = rememberArtworkTones(artwork.bitmap ?: artwork.thumbnail)
    val glow = LocalArtworkGlow.current
    DisposableEffect(glow, tones?.glow) {
        glow?.value = tones?.glow
        onDispose { glow?.value = null }
    }
    // The first render, a scroll back to the card, and background refreshes stay still.
    var swap by remember { mutableIntStateOf(0) }
    var outgoing by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    val reveal = remember(swap) { Animatable(if (swap == 0) 1f else 0f) }
    LaunchedEffect(reveal) {
        if (reveal.value < 1f) {
            reveal.animateTo(1f, tween(380, easing = androidx.compose.animation.core.LinearOutSlowInEasing))
            outgoing = null
        }
    }
    DiscoveryCard(modifier=Modifier.fillMaxWidth().testTag("recommendation:${video.id}"), featured=true,
        onClick={ anchor.open(video) { model.openRecommendation(video) } }) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).then(anchor.modifier)) {
            LoadedPoster(video, artwork, Modifier.matchParentSize().testTag("recommendPoster:${video.id}")
                .graphicsLayer {
                    val progress = reveal.value
                    scaleX = 1f + .075f * (1f - progress)
                    scaleY = scaleX
                    translationX = size.width * .025f * (1f - progress)
                }, RectangleShape, MaterialTheme.colorScheme.surfaceContainer, ContentScale.Crop)
            outgoing?.let { bitmap ->
                Image(remember(bitmap) { bitmap.asImageBitmap() }, null, Modifier.matchParentSize().graphicsLayer {
                    // The outgoing layer draws just one bitmap. Fade it directly instead of
                    // allocating an intermediate surface the size of the entire hero.
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                    alpha = 1f - reveal.value
                    scaleX = 1f + .05f * reveal.value
                    scaleY = scaleX
                    translationX = -size.width * .022f * reveal.value
                }, contentScale = ContentScale.Crop)
            }
            CoverCaption(video, Modifier.matchParentSize(), featured = true, hasControls = count > 1, tone = tones?.caption?.let { Color(it) },
                captionModifier = Modifier.graphicsLayer {
                    alpha = ((reveal.value - .22f) / .78f).coerceIn(0f,1f)
                    translationY = 11.dp.toPx() * (1f - alpha)
                })
            SpotlightControls(index,count) {
                if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
                    outgoing = artwork.bitmap ?: artwork.thumbnail
                    swap++
                }
                next()
            }
        }
    }
}
