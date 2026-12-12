// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.*
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Delete
import androidx.compose.ui.res.painterResource
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

private enum class HistoryView(val label: String) {
    ALL("全部"), RESUME("可续播"), FINISHED("已看完"), LIVE("直播");

    fun includes(group: HistoryGroup): Boolean {
        val playback = group.latest.playback
        return when (this) {
            ALL -> true
            RESUME -> playback.canResume
            FINISHED -> playback.watchedToEnd
            LIVE -> playback.video.source.kind == SourceKind.LIVE
        }
    }
}

@OptIn(ExperimentalLayoutApi::class,ExperimentalMaterial3Api::class)
@Composable fun HistoryScreen(history:List<History>,resume:(History)->Unit,remove:(HistoryGroupKey)->Unit,clear:()->Unit,model:AppModel?=null,searchState:MutableState<Boolean> = rememberSaveable { mutableStateOf(false) }) {
    // This screen is not composed during playback. At most 100 records are grouped
    // once per changed snapshot, never on the player's position sampling tick.
    val keyboard=androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val imeVisible=WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current)>0
    var searchOpen by searchState
    val fieldFocus=remember { FocusRequester() }
    var focusOnOpen by remember { mutableStateOf(false) }
    LaunchedEffect(searchOpen,focusOnOpen) {
        if(searchOpen && focusOnOpen) { fieldFocus.requestFocus();focusOnOpen=false }
    }
    var filtersOpen by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val returnMotion = LocalCardReturn.current
    val closeSearch = { searchOpen=false; query="" }
    CardBackHandler(enabled=searchOpen && !filtersOpen && !imeVisible, onBack=closeSearch)
    var period by rememberSaveable { mutableStateOf(HistoryPeriod.ALL) }
    var kind by rememberSaveable { mutableStateOf(HistoryKind.ALL) }
    var source by rememberSaveable { mutableStateOf<String?>(null) }
    var manageOpen by remember { mutableStateOf(false) }
    val now=remember(history) { System.currentTimeMillis() }
    val filtered=remember(history,query,source,period,kind,now) { queryHistory(history,query,source,period,kind,now) }
    // Classify the latest matching episode of each work. Filtering the individual episodes first
    // would resurrect older, unfinished episodes when the latest one has already ended.
    var view by rememberSaveable { mutableStateOf(HistoryView.ALL) }
    val works = remember(filtered) { HistoryGroups.group(filtered) }
    val counts = remember(works, view) {
        HistoryView.entries.associateWith { option -> works.count(option::includes) }
            .filter { (option, count) -> option == HistoryView.ALL || option == view || count > 0 }
    }
    val groups = remember(works, view) { if (view == HistoryView.ALL) works else works.filter(view::includes) }
    val featured = remember(groups) { groups.firstOrNull { it.latest.playback.canResume }?.key }
    val sources=remember(history) { history.map { it.playback.video.source }.distinctBy { it.key } }

    val listState = rememberLazyListState()
    val rows = rememberSwipeRows(listState)
    LaunchedEffect(query, period, source, kind, view, searchOpen, filtersOpen, manageOpen) { rows.close() }
    var pendingRemoval by remember { mutableStateOf<HistoryGroup?>(null) }
    var clearing by remember { mutableStateOf(false) }
    val searchScroll=rememberSaveable(saver=HomeSearchScroll.Saver) { HomeSearchScroll() }
    val hasResults = groups.isNotEmpty()
    LaunchedEffect(imeVisible,hasResults) { if(imeVisible || !hasResults) searchScroll.reveal() }
    val scrollConnection=rememberSearchScrollConnection(searchScroll,searchOpen && !imeVisible && hasResults)
    val appliedFilters = remember(period, source, kind, sources) {
        listOfNotNull(
            period.takeUnless { it == HistoryPeriod.ALL }?.label,
            source?.let { key -> sources.firstOrNull { it.key == key }?.name ?: "指定来源" },
            kind.takeUnless { it == HistoryKind.ALL }?.label
        )
    }
    Column(Modifier.listPage().nestedScroll(scrollConnection).dismissSwipeOnBlankTap(rows)) {
    Column(Modifier.fillMaxWidth()) {
        val filterAction: @Composable () -> Unit = {
            Box {
                GlassIconButton(onClick={keyboard?.hide();filtersOpen=true}, modifier=Modifier.semantics {
                    stateDescription = if (appliedFilters.isEmpty()) "未筛选" else appliedFilters.joinToString("、")
                }) {
                    Icon(painterResource(R.drawable.ic_sort),"筛选历史",
                        if (appliedFilters.isEmpty()) Modifier else Modifier.offset(x=(-3).dp,y=3.dp))
                }
                if (appliedFilters.isNotEmpty()) {
                    Badge(modifier=Modifier.align(Alignment.TopEnd).offset(x=3.dp,y=(-3).dp).clearAndSetSemantics {},
                        containerColor=MaterialTheme.colorScheme.primary,contentColor=MaterialTheme.colorScheme.onPrimary) {
                        Text(appliedFilters.size.toString())
                    }
                }
            }
        }
        if(!searchOpen) PageHeading("历史") {
            GlassIconButton(onClick={ searchScroll.reveal();focusOnOpen=true;searchOpen=true }) { Icon(painterResource(R.drawable.ic_search),"搜索历史") }
            filterAction()
            if (history.isNotEmpty()) GlassIconButton(onClick={manageOpen=true}) { Icon(Icons.Default.MoreVert, "管理观看历史") }
        }
        if(manageOpen) GlassMenu(true, {manageOpen=false}, "管理观看历史") {
            DropdownMenuItem(text={Text("清空全部观看历史",color=MaterialTheme.colorScheme.error)},onClick={manageOpen=false;clearing=true})
        }
        if(searchOpen) CollapsingHomeSearch(searchScroll,statusBars=false) {
            SearchHeader(back={keyboard?.hide(); returnMotion.commit(closeSearch)},backLabel="返回观看历史",trailing=filterAction) {
                ContentSearchField(query,{ query=it.take(100);listState.requestScrollToItem(0) },"搜索片名、来源或集数",onSearch={keyboard?.hide()},showSearchIcon=false,
                    modifier=Modifier.fillMaxWidth().padding(vertical=4.dp).focusRequester(fieldFocus).testTag("historySearch")
                        .semantics { contentDescription="按片名、来源或集数搜索观看历史" }) {
                    if(query.isNotEmpty()) GlassIconButton(onClick={query="";listState.requestScrollToItem(0)}) { Icon(Icons.Default.Close,"清空历史关键词") }
                }
            }
        }
        if(filtersOpen) HandleOnlySheet(onDismissRequest={filtersOpen=false}) {
            SheetSystemBars()
            var draftPeriod by rememberSaveable { mutableStateOf(period) }
            var draftKind by rememberSaveable { mutableStateOf(kind) }
            var draftSource by rememberSaveable { mutableStateOf(source) }
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal=PageGutter,vertical=16.dp)) {
                SheetHeading("筛选历史") { filtersOpen=false }
                Text("时间",style=MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    HistoryPeriod.entries.forEach { option ->
                        ContentFilterChip(draftPeriod==option,{draftPeriod=option},label={Text(option.label)},modifier=Modifier.testTag("historyPeriod:${option.name}"))
                    }
                }
                Text("来源",style=MaterialTheme.typography.titleSmall)
                LazyRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    item { ContentFilterChip(draftSource==null,{draftSource=null},label={Text("全部来源")},modifier=Modifier.testTag("historySource")) }
                    items(sources,key={it.key}) { item -> ContentFilterChip(draftSource==item.key,{draftSource=item.key},label={Text(item.name)}) }
                }
                Text("类型",style=MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    HistoryKind.entries.forEach { option -> ContentFilterChip(draftKind==option,{draftKind=option},label={Text(option.label)}) }
                }
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    GlassTextButton(onClick={draftSource=null;draftPeriod=HistoryPeriod.ALL;draftKind=HistoryKind.ALL}) { Text("重置筛选") }
                    GlassButton(onClick={
                        if (kind != draftKind) view = HistoryView.ALL
                        period=draftPeriod;source=draftSource;kind=draftKind;filtersOpen=false
                        listState.requestScrollToItem(0)
                    },modifier=Modifier.weight(1f)) { Text("应用") }
                }
            }
        }
    }
    val datedGroups=remember(groups,now) {
        val zone=java.time.ZoneId.systemDefault()
        val today=java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        groups.groupBy { group ->
            when(java.time.Instant.ofEpochMilli(group.latest.updated).atZone(zone).toLocalDate()) {
                today -> "今天"
                today.minusDays(1) -> "昨天"
                else -> "更早"
            }
        }
    }
    val showViews = history.isNotEmpty() && (view != HistoryView.ALL ||
        (!searchOpen && counts.values.any { it in 1 until works.size }))
    LazyColumn(state=listState,contentPadding=PaddingValues(start=PageGutter,end=PageGutter,top=if(showViews) 4.dp else 12.dp,bottom=20.dp+LocalDockInset.current),verticalArrangement=Arrangement.spacedBy(12.dp),modifier=Modifier.weight(1f).testTag("historyGroups")) {
        if (showViews) item(key = "views") {
            LibraryFilters(counts, view, HistoryView::label, "historyView") { selection ->
                view = selection
                listState.requestScrollToItem(0)
            }
        }
        if(groups.isEmpty()) item { Column(horizontalAlignment = Alignment.CenterHorizontally) { EmptyPanel(if(history.isEmpty()) "还没有观看记录" else "没有匹配记录",if(history.isEmpty()) "播放影片后，可在这里继续观看。" else "试试其他关键词或重置筛选。",R.drawable.ic_history)
            if(history.isNotEmpty()) GlassTextButton(onClick={query="";source=null;period=HistoryPeriod.ALL;kind=HistoryKind.ALL;view=HistoryView.ALL}) { Text("清除搜索与筛选") }
        } }
        datedGroups.forEach { (day,entries) ->
        item(key="day:$day") { Text(day,Modifier.rowPlacement(this).semantics { heading() },style=MaterialTheme.typography.titleMedium) }
        items(entries,key={it.key.stableKey}) { group ->
            val shown = group.latest
            val id = group.key.stableKey
            val playback = shown.playback
            val title = VideoGroups.familyTitle(playback.video)
            val live = playback.video.source.kind == SourceKind.LIVE
            val finished = playback.watchedToEnd
            val colors = MaterialTheme.colorScheme
            val highlight = group.key == featured
            val surface = if (highlight) Modifier.background(Brush.horizontalGradient(
                listOf(colors.primaryContainer, colors.surfaceContainerLow)
            )) else Modifier.background(colors.surfaceContainerLow)
            val activate = { rows.activate { resume(shown) } }
            SwipeHistoryCard(Modifier.rowPlacement(this), id, rows, { rows.close(); pendingRemoval=group }) { reveal ->
                Column(Modifier.fillMaxWidth().clip(ContentCardShape).then(surface).clickable(onClick=activate).testTag("historyGroup:$id").padding(MediaCardInset)) {
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.Top) {
                        if(model!=null) {
                            val art = Modifier.size(68.dp, 88.dp)
                            if (live && playback.video.poster.isNullOrBlank()) {
                                Box(art.background(Brush.linearGradient(listOf(colors.secondaryContainer, colors.primaryContainer)),
                                    MaterialTheme.shapes.small),
                                    contentAlignment = Alignment.Center) {
                                    Icon(painterResource(R.drawable.ic_live), null, Modifier.size(28.dp), tint = colors.secondary)
                                }
                            } else Poster(playback.video, model, art, shape = MaterialTheme.shapes.small, contentScale = ContentScale.Crop)
                            Spacer(Modifier.width(12.dp))
                        }
                        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(5.dp)) {
                            Text(title,style=MaterialTheme.typography.titleMedium,maxLines=2,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            val season=VideoGroups.identity(shown.playback.video).season
                            val description = listOfNotNull(season?.let { "第 $it 季" }, playback.episode.name.takeUnless { live && it == title }, playback.video.source.name)
                                .filter { it.isNotBlank() }.joinToString(" · ")
                            Text(description,
                                style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=2,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            Text(HistoryGroups.progress(shown), style=MaterialTheme.typography.labelMedium.copy(fontFeatureSettings="tnum"),
                                color=when {
                                    live -> colors.secondary
                                    playback.canResume -> colors.primary
                                    else -> colors.onSurfaceVariant
                                })
                            WatchProgress(shown.playback)
                        }
                        Box(Modifier.swipeTrailing(reveal, SwipeSlot).align(Alignment.CenterVertically)) {
                            GlassIconButton(onClick=activate,modifier=Modifier.testTag("continue:$id"),
                                colors=IconButtonDefaults.filledTonalIconButtonColors(
                                    containerColor=if(highlight) colors.primary else colors.surfaceContainerHighest,
                                    contentColor=if(highlight) colors.onPrimary else colors.onSurface
                                )) {
                                if (finished) Icon(Icons.Default.Refresh, "重新播放")
                                else Icon(painterResource(R.drawable.ic_play), if (live) "打开直播" else "继续观看")
                            }
                        }
                    }
                }
            }
        }
    }
    }
    }
    pendingRemoval?.let { group ->
        GlassAlertDialog(onDismissRequest={pendingRemoval=null},title={Text("删除此作品的观看记录？")},
            text={Text("将删除《${VideoGroups.familyTitle(group.latest.playback.video)}》的观看断点。")},
            confirmButton={GlassTextButton(colors=ButtonDefaults.textButtonColors(contentColor=MaterialTheme.colorScheme.error),onClick={remove(group.key);pendingRemoval=null}) { Text("删除") }},
            dismissButton={GlassTextButton(onClick={pendingRemoval=null}) { Text("取消") }})
    }
    if(clearing) GlassAlertDialog(onDismissRequest={clearing=false},title={Text("清空全部观看历史？")},text={Text("将删除全部 ${history.size} 条观看记录及其断点。")},confirmButton={GlassTextButton(colors=ButtonDefaults.textButtonColors(contentColor=MaterialTheme.colorScheme.error),onClick={clear();clearing=false}) { Text("清空") }},dismissButton={GlassTextButton(onClick={clearing=false}) { Text("取消") }})
}

internal fun Modifier.rowPlacement(scope: androidx.compose.foundation.lazy.LazyItemScope): Modifier =
    if (android.animation.ValueAnimator.areAnimatorsEnabled()) with(scope) {
        this@rowPlacement.animateItem(fadeInSpec = null, fadeOutSpec = null)
    } else this

/** A swipe only reveals the action; deleting always requires an explicit tap. */
@Composable private fun SwipeHistoryCard(modifier:Modifier,id:String,rows:SwipeRows,onDelete:()->Unit,content:@Composable (SwipeReveal)->Unit) {
    val haptic=androidx.compose.ui.platform.LocalHapticFeedback.current
    SwipeActionCard("swipeHistory:$id",rows.openId==id,{ rows.setOpen(id,it) },SwipeSlot,"显示删除按钮",
        modifier=modifier,onDragStart={ if(rows.openId!=id) rows.close() },actions={ enabled ->
            SwipeTile(enabled, onClick={
                haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                onDelete()
            },modifier=Modifier.testTag("deleteHistory:$id"),destructive=true) { Icon(Icons.Default.Delete,"删除") }
        },content=content)
}
