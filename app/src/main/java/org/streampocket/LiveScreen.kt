// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** A subscribed playlist has its own search, back stack and scroll position. */
@Composable internal fun LiveDirectory(
    s: UiState, model: AppModel, searching: MutableState<Boolean>,
    subscriptions: () -> Unit, addSource: () -> Unit, searchAll: (String) -> Unit
) {
    var query by rememberSaveable { mutableStateOf("") }
    var requestFocus by remember { mutableStateOf(false) }
    var group by rememberSaveable(s.liveSourceKey) { mutableStateOf<String?>("") }
    val recent = remember(s.liveChannels, s.saved.history) { recentLiveChannels(s.liveChannels, s.saved.history) }
    LaunchedEffect(recent.isEmpty(), group) { if (recent.isEmpty() && group == null) group = "" }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val motion = LocalCardReturn.current
    val toolbar = rememberSaveable(saver = HomeSearchScroll.Saver) { HomeSearchScroll() }
    fun closeSearch() {
        focus.clearFocus()
        keyboard?.hide()
        searching.value = false
        query = ""
        toolbar.reveal()
    }
    CardBackHandler(searching.value, ::closeSearch)
    Column(Modifier.fillMaxSize().nestedScroll(rememberSearchScrollConnection(toolbar, !searching.value))) {
        if (searching.value) {
            SearchHeader(back = { motion.commit(::closeSearch) }, backLabel = "返回直播") {
                HomeSearchBar(query, { query = it.take(100) }, searchMode = false,
                    submit = { focus.clearFocus(); keyboard?.hide() }, clear = { query = "" },
                    placeholder = "搜索当前来源的直播频道", clearLabel = "清空频道搜索", allowEmpty = true,
                    focusOnOpen = requestFocus, onFocused = { requestFocus = false })
            }
        } else Box(Modifier.testTag("liveHeading")) {
            BackHeading("直播", "返回订阅", { motion.commit(subscriptions) }) {
                GlassIconButton(onClick = { toolbar.reveal(); requestFocus = true; searching.value = true },
                    accent = true, modifier = Modifier.testTag("openSearch")) {
                    Icon(painterResource(R.drawable.ic_search), "搜索频道")
                }
            }
        }
        CollapsingHomeSearch(toolbar, statusBars = false) {
            LiveFilters(s, model, group, recent) { group = it }
        }
        LiveScreen(s, model, query, group, recent, subscriptions, addSource,
            reset = { group = ""; query = "" }, searchAll = searchAll, onTop = toolbar::reveal)
    }
}

@Composable internal fun LiveFilters(s:UiState,model:AppModel,group:String?,recent:List<Video>,selectGroup:(String?)->Unit) {
    val sources=remember(s.saved.subscriptions,s.saved.disabled) { s.saved.enabledSources(SourceKind.LIVE) }
    var picker by remember { mutableStateOf(false) }
    val groups=remember(s.liveChannels) { s.liveChannels.map { it.typeName }.filter { it.isNotBlank() }.distinct() }
    if(picker) HandleOnlySheet(onDismissRequest={picker=false}) {
        SheetFrame("直播来源", { picker = false }) {
            LazyColumn(Modifier.selectableGroup()) {
                items(sources, key = { it.key }) { source ->
                    SheetChoiceRow(source.name, source.key == s.liveSourceKey, Modifier.testTag("liveSource:${source.key}")) {
                        model.loadLive(source.key)
                        picker = false
                    }
                }
            }
        }
    }
    Column(Modifier.fillMaxWidth()) {
        if(sources.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(horizontal=PageGutter,vertical=8.dp),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                FilterSelector(sources.find { it.key==s.liveSourceKey }?.name ?: "选择直播来源",
                    {picker=true},Modifier.testTag("liveSourcePicker"))
            }
            GlassIconButton(onClick={model.loadLive(refresh=true)}, accent=true, enabled=!s.liveLoading,
                colors=accentButtonColors(),
                modifier=Modifier.offset(x = IconFaceInset).testTag("liveRefresh").semantics {
                    contentDescription = "刷新频道"
                    if (s.liveLoading) stateDescription = "正在加载频道"
                }) {
                if (s.liveLoading && s.liveChannels.isNotEmpty()) PocketLoading(compact=true)
                else Icon(painterResource(R.drawable.ic_refresh), null)
            }
        }
        if(groups.isNotEmpty() || recent.isNotEmpty()) LazyRow(contentPadding=PaddingValues(horizontal=PageGutter),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            item { ContentFilterChip(group=="",{selectGroup("")},label={Text("全部")}) }
            if (recent.isNotEmpty()) item {
                ContentFilterChip(group == null, { selectGroup(null) }, Modifier.testTag("liveRecent"),
                    label = { Text("最近看过") })
            }
            items(groups) { item -> ContentFilterChip(group==item,{selectGroup(item)},modifier=Modifier.testTag("liveGroup:$item"),label={Text(item)}) }
        }
    }
}

@Composable internal fun LiveScreen(s:UiState,model:AppModel,query:String,group:String?,recent:List<Video>,subscriptions:()->Unit,addSource:()->Unit,reset:()->Unit,searchAll:(String)->Unit,onTop:()->Unit) {
    val sources=remember(s.saved.subscriptions,s.saved.disabled) { s.saved.enabledSources(SourceKind.LIVE) }
    val list=rememberLazyListState()
    val scope=rememberCoroutineScope()
    val showTop by remember { derivedStateOf { list.firstVisibleItemIndex>3 } }
    val candidates = if (group == null) recent else s.liveChannels
    val channels=remember(candidates,query,group) {
        if (group.isNullOrEmpty() && query.isBlank()) candidates
        else candidates.filter { (group.isNullOrEmpty() || it.typeName==group) &&
            (query.isBlank() || it.title.contains(query,true) || it.typeName.contains(query,true)) }
    }
    // Number by playlist order, including in filtered results and recently viewed channels.
    val numbers = remember(s.liveChannels) {
        s.liveChannels.indices.associateBy({ s.liveChannels[it].id }, { it + 1 })
    }
    val colors = MaterialTheme.colorScheme
    LaunchedEffect(sources.map { it.key }) { model.loadLive() }
    DisposableEffect(model) { onDispose { model.cancelLive() } }
    ScrollToTopOnChange(s.liveSourceKey.orEmpty(),query,group.orEmpty(),(group == null).toString()) { list.scrollToItem(0) }
    Box(Modifier.fillMaxSize()) {
        if(s.liveLoading && s.liveChannels.isEmpty()) {
            PageLoading("正在加载频道…", Modifier.padding(bottom=LocalDockInset.current).testTag("liveLoading"))
            return@Box
        }
        LazyColumn(state=list,modifier=Modifier.fillMaxSize().testTag("liveChannels"),contentPadding=PaddingValues(start=PageGutter,end=PageGutter,top=12.dp,bottom=20.dp+LocalDockInset.current),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            if(sources.isEmpty()) item { EmptyPanel("还没有直播来源","添加或启用 IPTV / M3U 订阅后即可观看。",R.drawable.ic_live);val hasLive=s.saved.subscriptions.any { sub -> sub.sources.any { it.kind==SourceKind.LIVE } }
                GlassTextButton(onClick=if(hasLive) subscriptions else addSource,modifier=Modifier.fillMaxWidth()) { Text(if(hasLive) "启用来源" else "添加订阅") } }
            s.liveError?.let { error -> item { Text(error,color=MaterialTheme.colorScheme.error);GlassTextButton(onClick={model.loadLive(refresh=true)}) { Text("重试") } } }
            if(sources.isNotEmpty() && !s.liveLoading && s.liveError==null && channels.isEmpty()) item {
                Column {
                    Text(if(query.isNotBlank() || group != "") "没有匹配频道" else "此来源没有可用频道",color=MaterialTheme.colorScheme.onSurfaceVariant)
                    if(query.isNotBlank() || group != "") GlassTextButton(onClick=reset) { Text("查看全部频道") }
                    if(query.isNotBlank()) GlassButton(onClick={searchAll(query)}) { Text("搜索全部内容") }
                }
            }
            if(channels.isNotEmpty()) item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("频道", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = colors.onBackground)
                    Text("${channels.size} 个", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                }
            }
            items(channels,key={it.source.key+":"+it.id}) { channel -> ContentCard(onClick={model.playLive(channel)},modifier=Modifier.fillMaxWidth().tvItem("live:${channel.probeKey()}").testTag("liveChannel:${channel.title}")) {
                Row(Modifier.padding(12.dp),horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically) {
                    ChannelBadge(numbers[channel.id])
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                        Text(channel.title,style=MaterialTheme.typography.titleMedium,maxLines=2,overflow=TextOverflow.Ellipsis)
                        Text(channel.typeName.ifBlank { channel.source.name }, style=MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    PlayDisc(36.dp)
                }
            } }
        }
        BackToTop(showTop,Modifier.align(Alignment.BottomEnd)) {
            scope.launch { list.animateScrollToItem(0);onTop() }
        }
    }
}

/** Tabular figures keep the channel column stable without a separate badge. */
@Composable internal fun ChannelBadge(number: Int?) {
    Box(Modifier.sizeIn(minWidth = 40.dp, minHeight = 48.dp).padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center) {
        if (number != null) {
            val label = number.toString().padStart(2, '0')
            // Keep the number in the row's spoken text alongside the title and group.
            Text(label, Modifier.clearAndSetSemantics { text = AnnotatedString("频道序号 $number") }, color = MaterialTheme.colorScheme.tertiary,
                style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum", fontWeight = FontWeight.Bold))
        } else Icon(painterResource(R.drawable.ic_live), null, Modifier.size(24.dp), tint = accentIcon)
    }
}

// Never replay a stale URL from history. Match within the current source and use the current playlist.
internal fun recentLiveChannels(channels: List<Video>, history: List<History>): List<Video> {
    val source = channels.firstOrNull()?.source ?: return emptyList()
    val recent = history.asSequence().filter { it.playback.video.source.key == source.key }
        .sortedByDescending { it.updated }.map { it.playback.video.id }.distinct().toList()
    if (recent.isEmpty()) return emptyList()
    val ids = recent.toHashSet()
    val available = channels.asSequence().filter { it.id in ids && it.source.key == source.key }.associateBy { it.id }
    return recent.mapNotNull(available::get)
}
