// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable internal fun LiveFilters(s:UiState,model:AppModel,group:String?,recent:List<Video>,selectGroup:(String?)->Unit) {
    val sources=remember(s.saved.subscriptions,s.saved.disabled) { s.saved.enabledSources(SourceKind.LIVE) }
    var picker by remember { mutableStateOf(false) }
    val groups=remember(s.liveChannels) { s.liveChannels.map { it.typeName }.filter { it.isNotBlank() }.distinct() }
    if(picker) HandleOnlySheet(onDismissRequest={picker=false}) {
        SheetSystemBars()
        Column(Modifier.padding(horizontal=PageGutter,vertical=20.dp)) {
            SheetHeading("直播来源") { picker=false }
            LazyColumn(Modifier.weight(1f,false).selectableGroup()) {
            items(sources,key={it.key}) { source -> ListItem(colors=ListItemDefaults.colors(containerColor=androidx.compose.ui.graphics.Color.Transparent),headlineContent={Text(source.name)},leadingContent={RadioButton(source.key==s.liveSourceKey,onClick=null)},modifier=Modifier.selectable(selected=source.key==s.liveSourceKey,role=Role.RadioButton,onClick={ model.loadLive(source.key);picker=false }).testTag("liveSource:${source.key}")) }
            }
        }
    }
    Column(Modifier.fillMaxWidth()) {
        if(sources.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(horizontal=PageGutter,vertical=8.dp),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                FilterSelector(sources.find { it.key==s.liveSourceKey }?.name ?: "选择直播来源",
                    {picker=true},Modifier.testTag("liveSourcePicker"))
            }
            GlassIconButton(onClick={model.loadLive(refresh=true)}, enabled=!s.liveLoading,
                modifier=Modifier.testTag("liveRefresh").semantics {
                    contentDescription = "刷新频道"
                    if (s.liveLoading) stateDescription = "正在加载频道"
                }) {
                if (s.liveLoading && s.liveChannels.isNotEmpty()) PocketLoading(compact=true)
                else Icon(Icons.Default.Refresh, null)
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
    LaunchedEffect(sources.map { it.key }) { model.loadLive() }
    DisposableEffect(model) { onDispose { model.cancelLive() } }
    ScrollToTopOnChange(s.liveSourceKey.orEmpty(),query,group.orEmpty(),(group == null).toString()) { list.scrollToItem(0) }
    Box(Modifier.fillMaxSize()) {
        if(s.liveLoading && s.liveChannels.isEmpty()) {
            PageLoading("正在加载频道…", Modifier.padding(bottom=LocalDockInset.current).testTag("liveLoading"))
            return@Box
        }
        LazyColumn(state=list,modifier=Modifier.fillMaxSize().testTag("liveChannels"),contentPadding=PaddingValues(start=PageGutter,end=PageGutter,top=12.dp,bottom=20.dp+LocalDockInset.current),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            if(sources.isEmpty()) item { EmptyPanel("还没有直播来源","添加或启用 IPTV / M3U 订阅后即可观看。",R.drawable.ic_library);val hasLive=s.saved.subscriptions.any { sub -> sub.sources.any { it.kind==SourceKind.LIVE } }
                GlassTextButton(onClick=if(hasLive) subscriptions else addSource,modifier=Modifier.fillMaxWidth()) { Text(if(hasLive) "启用来源" else "添加订阅") } }
            s.liveError?.let { error -> item { Text(error,color=MaterialTheme.colorScheme.error);GlassTextButton(onClick={model.loadLive(refresh=true)}) { Text("重试") } } }
            if(sources.isNotEmpty() && !s.liveLoading && s.liveError==null && channels.isEmpty()) item {
                Column {
                    Text(if(query.isNotBlank() || group != "") "没有匹配频道" else "此来源没有可用频道",color=MaterialTheme.colorScheme.onSurfaceVariant)
                    if(query.isNotBlank() || group != "") GlassTextButton(onClick=reset) { Text("查看全部频道") }
                    if(query.isNotBlank()) GlassButton(onClick={searchAll(query)}) { Text("搜索全部内容") }
                }
            }
            if(channels.isNotEmpty()) item { Row(verticalAlignment=Alignment.CenterVertically) { Text("频道",Modifier.weight(1f),style=MaterialTheme.typography.titleLarge);Text("${channels.size} 个",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant) } }
            items(channels,key={it.source.key+":"+it.id}) { channel -> ContentCard(onClick={model.playLive(channel)},modifier=Modifier.fillMaxWidth().testTag("liveChannel:${channel.title}")) {
                Row(Modifier.padding(12.dp),horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically) {
                    Surface(shape=MaterialTheme.shapes.medium,color=MaterialTheme.colorScheme.primaryContainer) {
                        Icon(painterResource(R.drawable.ic_live),null,Modifier.padding(10.dp).size(22.dp), tint=MaterialTheme.colorScheme.primary)
                    }
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                        Text(channel.title,style=MaterialTheme.typography.titleMedium,maxLines=2,overflow=TextOverflow.Ellipsis)
                        Text(channel.typeName.ifBlank { channel.source.name },style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(painterResource(R.drawable.ic_play), null, Modifier.size(20.dp), tint=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } }
        }
        BackToTop(showTop,Modifier.align(Alignment.BottomEnd)) {
            scope.launch { list.animateScrollToItem(0);onTop() }
        }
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
