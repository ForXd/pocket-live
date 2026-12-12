// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle

private val Subscription.updateLabel: String get() = if (isLocalJson) "重新选择 JSON 文件" else "更新订阅"
private fun Subscription.summary(disabled: Set<String>): String {
    val origin = if (isLocalJson) "本地 JSON · " else ""
    val enabled = sources.count { it.key !in disabled }
    return "${origin}${sources.size} 个源 · 已启用 $enabled 个"
}

private fun Subscription.listSummary(disabled: Set<String>): String {
    val live = sources.count { it.kind == SourceKind.LIVE }
    val enabled = sources.count { it.key !in disabled }
    return listOfNotNull(
        "本地 JSON".takeIf { isLocalJson },
        "点播 ${sources.size - live}".takeIf { live < sources.size },
        "直播 $live".takeIf { live > 0 },
        when (enabled) {
            0 -> "全部停用"
            sources.size -> "全部启用"
            else -> "已启用 $enabled 个"
        }
    ).joinToString(" · ")
}

private enum class SourceView(val label: String) {
    ALL("全部"), ENABLED("已启用"), DISABLED("已停用"), FAILED("搜索失败");

    fun includes(source: Source, disabled: Set<String>, availability: Map<String, Boolean>) = when (this) {
        ALL -> true
        ENABLED -> source.key !in disabled
        DISABLED -> source.key in disabled
        FAILED -> availability[source.key] == false
    }
}

/** The two arcs describe the same deduplicated source counts as the adjacent text. */
@Composable private fun SourceMix(total: Int, live: Int) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.size(44.dp).drawBehind {
        val stroke = 3.dp.toPx()
        val origin = Offset(stroke / 2, stroke / 2)
        val bounds = Size(size.width - stroke, size.height - stroke)
        val vodArc = if (total == 0) 0f else 360f * (total - live) / total
        val outline = Stroke(stroke)
        if (total == 0) drawCircle(colors.outlineVariant, bounds.width / 2, style = outline)
        else {
            if (total > live) drawArc(colors.primary, -90f, vodArc, false, origin, bounds, style = outline)
            if (live > 0) drawArc(colors.secondary, vodArc - 90f, 360f - vodArc, false, origin, bounds, style = outline)
        }
    }, contentAlignment = Alignment.Center) {
        Icon(painterResource(R.drawable.ic_library_solid), null, Modifier.size(22.dp),
            tint = if (total == 0) colors.onSurfaceVariant else colors.onSurface)
    }
}

private val groupStartShape = ContentCardShape.copy(bottomStart = CornerSize(0.dp), bottomEnd = CornerSize(0.dp))
private val groupEndShape = ContentCardShape.copy(topStart = CornerSize(0.dp), topEnd = CornerSize(0.dp))

internal fun groupRowShape(index: Int, lastIndex: Int): Shape = when {
    lastIndex == 0 -> ContentCardShape
    index == 0 -> groupStartShape
    index == lastIndex -> groupEndShape
    else -> RectangleShape
}

@Composable internal fun GroupRow(shape: Shape, showDivider: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(modifier = modifier.fillMaxWidth(), shape = shape, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column {
            content()
            if (showDivider) ContentDivider(Modifier.padding(horizontal = 16.dp))
        }
    }
}

@Composable internal fun SubscriptionList(
    state: UiState,
    listState: LazyListState,
    onOpen: (Subscription) -> Unit,
    onAdd: () -> Unit,
    onExport: () -> Unit,
    canShare: Boolean,
    addedId: String?,
    onUpdate: (Subscription) -> Unit,
    onCancel: (String) -> Unit,
    onDelete: (Subscription) -> Unit
) {
    val rows = rememberSwipeRows(listState)
    val activeSources = remember(state.saved.subscriptions, state.saved.disabled) { state.saved.enabledSources() }
    val liveCount = remember(activeSources) { activeSources.count { it.kind == SourceKind.LIVE } }
    LazyColumn(
        modifier = Modifier.listPage().testTag("subscriptionsList").dismissSwipeOnBlankTap(rows),
        state = listState,
        contentPadding = PaddingValues(start = PageGutter, end = PageGutter, bottom = 20.dp + LocalDockInset.current)
    ) {
        item(key = "header") {
            PageHeading("订阅", inset = 0.dp) {
                GlassIconButton(onClick = { rows.close(); onAdd() },
                    colors = IconButtonDefaults.filledIconButtonColors()) { Icon(Icons.Default.Add, "添加订阅") }
            }
        }
        if (state.saved.subscriptions.isNotEmpty()) item(key = "actions") {
            FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 20.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(ActionGap)) {
                Row(Modifier.padding(end = ActionGap), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val colors = MaterialTheme.colorScheme
                    val total = activeSources.size
                    if (LocalDensity.current.fontScale <= 1.3f) SourceMix(total, liveCount)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("已启用 $total 个源", style = MaterialTheme.typography.titleLarge)
                        Text(buildAnnotatedString {
                            if (total == 0) append("点开订阅即可启用来源")
                            else {
                                withStyle(SpanStyle(color = colors.primary)) { append("点播 ${total - liveCount}") }
                                append("  ·  ")
                                withStyle(SpanStyle(color = colors.secondary)) { append("直播 $liveCount") }
                            }
                        }, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                    }
                }
                if (canShare) GlassButton(onClick = { rows.close(); onExport() }) {
                    Icon(Icons.Default.Share, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(ActionGap))
                    Text("分享片源")
                }
            }
        }
        if (state.saved.subscriptions.isEmpty()) item {
            Column(horizontalAlignment=Alignment.CenterHorizontally,modifier=Modifier.fillMaxWidth()) {
                EmptyPanel("还没有订阅", "添加订阅后，在首页搜索或浏览内容。", R.drawable.ic_library)
                GlassButton(onClick=onAdd, colors=ButtonDefaults.buttonColors()) { Text("添加订阅") }
            }
        }
        itemsIndexed(state.saved.subscriptions, key = { _, sub -> "subscription:${sub.id}" }) { index, sub ->
            val lastIndex = state.saved.subscriptions.lastIndex
            val shape = groupRowShape(index, lastIndex)
            val importing = sub.id in state.importing
            GroupRow(shape, index < lastIndex, Modifier.rowPlacement(this)) {
                SwipeActionCard(
                    "swipeSubscription:${sub.id}", rows.openId == sub.id, { rows.setOpen(sub.id, it) },
                    SwipeSlot * 2 + ActionGap, if (importing) "显示取消和删除" else "显示更新和删除",
                    onDragStart = { if (rows.openId != sub.id) rows.close() },
                    actions = { enabled ->
                        SwipeTile(enabled, grouped = true, onClick = { rows.close(); if (importing) onCancel(sub.id) else onUpdate(sub) }) {
                            if (importing) Icon(Icons.Default.Close, "取消更新") else Icon(Icons.Default.Refresh, sub.updateLabel)
                        }
                        SwipeTile(enabled, grouped = true, modifier = Modifier.padding(end = ActionGap),
                            onClick = { rows.close(); onDelete(sub) }, destructive = true) {
                            Icon(Icons.Default.Delete, "删除订阅")
                        }
                    }
                ) { reveal ->
                    val summary = when {
                        importing -> "正在更新订阅…"
                        sub.id == addedId -> "刚刚添加 · ${sub.listSummary(state.saved.disabled)}"
                        else -> sub.listSummary(state.saved.disabled)
                    }
                    PreferenceRow(sub.name, summary, { rows.activate { onOpen(sub) } },
                        Modifier.testTag("subscription:${sub.id}"), reveal, leading = {
                            val kind = sub.sources.firstOrNull()?.kind
                            when {
                                sub.sources.any { it.kind != kind } -> LibraryGlyph(R.drawable.ic_library)
                                kind == SourceKind.LIVE -> LibraryGlyph(R.drawable.ic_live, secondary = true)
                                else -> LibraryGlyph(R.drawable.ic_play)
                            }
                        }) {
                        if (importing) PocketLoading(compact = true)
                        else Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable internal fun SubscriptionDetail(
    sub: Subscription,
    state: UiState,
    listState: LazyListState,
    onBack: () -> Unit,
    onUpdate: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    onToggle: (Source) -> Unit
) {
    val importing = sub.id in state.importing
    val sources = remember(sub.sources, state.sourceAvailability) {
        sub.sources.sortedBy { when (state.sourceAvailability[it.key]) { true -> 0; null -> 1; false -> 2 } }
    }
    var showActions by remember(sub.id) { mutableStateOf(false) }
    var query by rememberSaveable(sub.id) { mutableStateOf("") }
    var view by rememberSaveable(sub.id) { mutableStateOf(SourceView.ALL) }
    val keyboard = LocalSoftwareKeyboardController.current
    val matching = remember(sources, query) {
        val term = query.trim()
        if (term.isEmpty()) sources else sources.filter { it.name.contains(term, ignoreCase = true) }
    }
    val disabled = state.saved.disabled
    val counts = remember(matching, disabled, state.sourceAvailability, view) {
        SourceView.entries.associateWith { option ->
            matching.count { option.includes(it, disabled, state.sourceAvailability) }
        }.filter { (option, count) -> option != SourceView.FAILED || option == view || count > 0 }
    }
    val filtered = remember(matching, disabled, state.sourceAvailability, view) {
        if (view == SourceView.ALL) matching else matching.filter { view.includes(it, disabled, state.sourceAvailability) }
    }
    fun search(text: String) {
        query = text.take(100)
        listState.requestScrollToItem(0)
    }
    Column(Modifier.listPage()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = PageGutter),
            horizontalArrangement = Arrangement.spacedBy(ActionGap), verticalAlignment = Alignment.CenterVertically) {
            PocketBack(onBack, label = "返回订阅")
            if (sources.size > 1 || query.isNotEmpty()) {
                ContentSearchField(query, ::search, "搜索来源", { keyboard?.hide() },
                    modifier = Modifier.weight(1f).testTag("subscriptionSearch")
                        .semantics { contentDescription = "按来源名称搜索" }) {
                    if (query.isNotEmpty()) GlassIconButton(onClick = { search("") }) {
                        Icon(Icons.Default.Close, "清空来源关键词")
                    }
                }
            } else Spacer(Modifier.weight(1f))
            Box {
                GlassIconButton(onClick = { keyboard?.hide(); showActions = true }) { Icon(Icons.Default.MoreVert, "订阅选项") }
                GlassMenu(title="订阅选项",expanded = showActions, onDismissRequest = { showActions = false }) {
                    DropdownMenuItem(text = { Text(if (importing) "取消更新" else sub.updateLabel) },
                        onClick = { showActions = false; if (importing) onCancel() else onUpdate() })
                    DropdownMenuItem(text = { Text("删除订阅", color = MaterialTheme.colorScheme.error) },
                        onClick = { showActions = false; onDelete() })
                }
            }
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize().testTag("subscriptionSources"),
            state = listState,
            contentPadding = PaddingValues(start = PageGutter, end = PageGutter, bottom = 20.dp + LocalDockInset.current)
        ) {
            item(key = "summary") {
                Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp)) {
                    Text(sub.name, style = MaterialTheme.typography.titleLarge, maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    Spacer(Modifier.height(8.dp))
                    Text(sub.summary(state.saved.disabled), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(2.dp))
                    if(importing) LoadingStatus("正在更新订阅…") else Text("更新于 ${historyTime(sub.updated)}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (sources.size > 1 || view != SourceView.ALL) {
                        Spacer(Modifier.height(8.dp))
                        LibraryFilters(counts, view, SourceView::label, "sourceView") { selection ->
                            keyboard?.hide()
                            view = selection
                            listState.requestScrollToItem(0)
                        }
                    }
                }
            }
            if (filtered.isEmpty()) item(key = "empty") {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("没有匹配的来源", style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    GlassTextButton(onClick = {
                        keyboard?.hide()
                        view = SourceView.ALL
                        search("")
                    }) { Text("显示全部来源") }
                }
            }
            itemsIndexed(filtered, key = { _, source -> source.key }) { index, source ->
                GroupRow(groupRowShape(index, filtered.lastIndex), index < filtered.lastIndex) {
                    SubscriptionSourceRow(source, source.key !in state.saved.disabled,
                        { onToggle(source) }, state.sourceAvailability[source.key])
                }
            }
        }
    }
}

@Composable private fun SubscriptionSourceRow(source: Source, enabled: Boolean, onToggle: () -> Unit, availability: Boolean?) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().heightIn(min = 72.dp)
        .toggleable(value = enabled, role = Role.Switch, onValueChange = { onToggle() })
        .semantics { contentDescription = "启用或停用 ${source.name}" }
        .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(source.name, style = MaterialTheme.typography.titleMedium, maxLines = 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            val summary = buildAnnotatedString {
                val live = source.kind == SourceKind.LIVE
                withStyle(SpanStyle(color = when {
                    !enabled -> colors.onSurfaceVariant
                    live -> colors.secondary
                    else -> colors.primary
                })) { append(if (live) "直播 M3U" else "点播 API") }
                append("  ")
                when (availability) {
                    true -> {
                        withStyle(SpanStyle(color = colors.primary)) { append("●") }
                        append(" 最近搜索成功")
                    }
                    false -> {
                        withStyle(SpanStyle(color = colors.error)) { append("●") }
                        append(" 最近搜索失败")
                    }
                    null -> append("·  暂无搜索记录")
                }
            }
            Text(summary, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        PocketSwitch(enabled)
    }
}

/** Keep only the parsed hostname visible, with one output character per input character. */
internal val MaskSubscriptionAddress = androidx.compose.ui.text.input.VisualTransformation { value ->
    val raw = value.text
    val uri = runCatching { java.net.URI(raw) }.getOrNull()
    val host = uri?.host
    val authorityStart = raw.indexOf("://") + 3
    val start = if(host!=null && uri.rawAuthority!=null && authorityStart>=3)
        authorityStart + uri.rawAuthority.lastIndexOf('@') + 1 else -1
    val masked = raw.mapIndexed { index, char ->
        if(start >= 0 && index in start until start + host.orEmpty().length) char else '•'
    }.joinToString("")
    androidx.compose.ui.text.input.TransformedText(androidx.compose.ui.text.AnnotatedString(masked),androidx.compose.ui.text.input.OffsetMapping.Identity)
}
