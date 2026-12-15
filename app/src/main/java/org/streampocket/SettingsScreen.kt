// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import android.text.format.Formatter
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

internal enum class SettingsPage(val title:String) { ACCENT("自定义主题色"), NETWORK("播放与网络"), STORAGE("存储与缓存"), RULES("来源广告规则") }

@Composable internal fun SettingsScreen(s:UiState,model:AppModel,page:SettingsPage?,navigate:(SettingsPage?)->Unit,updates:()->Unit,sourceRules:(Source)->Unit,accentDraft:AccentDraft?=null) {
    val context = LocalContext.current

    val sources = remember(page, s.saved.subscriptions) {
        if (page == SettingsPage.RULES) s.saved.subscriptions.asSequence().flatMap { it.sources }
            .filter { it.kind == SourceKind.VOD }.distinctBy { it.key }.toList() else emptyList()
    }
    var clearTerms by rememberSaveable { mutableStateOf(false) }
    var disableHistory by rememberSaveable { mutableStateOf(false) }
    var showUsage by rememberSaveable { mutableStateOf(false) }
    if (clearTerms) GlassAlertDialog(onDismissRequest={clearTerms=false},title={Text(if(disableHistory) "关闭并清空搜索历史？" else "清空搜索历史？")},
        text={Text("将删除 ${s.saved.recentSearches.size} 个最近搜索词。")},
        confirmButton={GlassTextButton(colors=ButtonDefaults.textButtonColors(contentColor=MaterialTheme.colorScheme.error),onClick={if(disableHistory) model.setSearchHistory(false) else model.clearSearchHistory();clearTerms=false}) { Text(if(disableHistory) "关闭并清空" else "清空搜索词") }},
        dismissButton={GlassTextButton(onClick={clearTerms=false}) { Text("取消") }})
    val pages=androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    Box(Modifier.fillMaxSize(), contentAlignment=Alignment.TopCenter) {
    pages.SaveableStateProvider(page?.name ?: "root") {
    val sectionSpacing = when (page) {
        null -> 12.dp
        SettingsPage.RULES -> 0.dp
        else -> 12.dp
    }
    // Keep every editor action above the floating dock when scrolled into view by focus.
    val dock = LocalDockInset.current
    val short = windowSizeDp().height < 500.dp
    val reserve = if (page == SettingsPage.ACCENT || short || !showPreferenceIcon) dock else 0.dp
    // Clip at draw time. A second graphics layer can retain the last page on large-type devices.
    LazyColumn(Modifier.widthIn(max=ListPageMaxWidth).fillMaxSize().padding(bottom=reserve)
        .drawWithContent { clipRect { this@drawWithContent.drawContent() } }.testTag("settingsList"),
        contentPadding=PaddingValues(start=PageGutter,end=PageGutter,bottom=20.dp+dock-reserve),
        verticalArrangement=Arrangement.spacedBy(sectionSpacing)) {
        if(page!=null) {
            item {
                val motion=LocalCardReturn.current
                BackHeading(page.title,"返回设置",{ motion.commit { navigate(null) } },inset=0.dp)
                if (page==SettingsPage.RULES) Spacer(Modifier.height(12.dp))
            }
            when(page) {
                SettingsPage.ACCENT -> item {
                    AccentEditor(checkNotNull(accentDraft)) { navigate(null) }
                }
                SettingsPage.NETWORK -> item {
                    SettingsPanel {
                        SettingSwitch("允许未加密 HTTP","可能被监听或篡改，仅用于可信源",s.saved.allowHttp,onCheckedChange=model::allowHttp)
                    }
                }
                SettingsPage.STORAGE -> item {
                    SettingsPanel {
                        s.storageUsage?.let { usage ->
                            val bytes = usage.responseBytes + usage.posterBytes
                            Text("缓存占用", style = MaterialTheme.typography.titleMedium)
                            Text(Formatter.formatShortFileSize(context, bytes),
                                style = MaterialTheme.typography.headlineLarge.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.primary)
                            StorageMeter("封面缓存", usage.posterBytes, StorageBudget.POSTERS)
                            StorageMeter("响应缓存", usage.responseBytes, StorageBudget.DISK_RESPONSES)
                            val angle by animateFloatAsState(if (showUsage) 180f else 0f, tween(190), label = "usageArrow")
                            GlassTextButton(onClick = { showUsage = !showUsage }) {
                                Text(if (showUsage) "收起用量明细" else "查看用量明细")
                                Spacer(Modifier.width(ActionGap))
                                Icon(painterResource(R.drawable.ic_chevron_down), null,
                                    Modifier.size(18.dp).graphicsLayer { rotationZ = angle })
                            }
                            AnimatedVisibility(showUsage, enter = expandVertically(tween(210)) + fadeIn(tween(150)),
                                exit = shrinkVertically(tween(170)) + fadeOut(tween(100))) {
                                Column(verticalArrangement = Arrangement.spacedBy(ActionGap)) {
                                    Text("响应记录  ${usage.entries} / 64 条", style = MaterialTheme.typography.bodyMedium)
                                    Text("用户数据  ${Formatter.formatShortFileSize(context, usage.userDataBytes)}", style = MaterialTheme.typography.bodyMedium)
                                    StorageMeter("响应内存", usage.memoryBytes, StorageBudget.MEMORY_RESPONSES)
                                }
                            }
                        }
                        Text("清理缓存会保留订阅和观看记录。", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            GlassButton(onClick={model.clearCache()},modifier=Modifier.heightIn(min=48.dp)) { Text("清理缓存") }
                            GlassTextButton(onClick=model::refreshStorage,modifier=Modifier.heightIn(min=48.dp)) { Text("刷新用量") }
                        }
                    }
                }
                SettingsPage.RULES -> {
                    item { SettingsPanel { SettingSwitch("自动 HLS 广告过滤","仅过滤匹配明确广告路径的片段",s.saved.adFilter,onCheckedChange=model::filterAds) } }
                    if(sources.isEmpty()) item { Text("在订阅页添加点播来源后，可在这里配置规则。",Modifier.padding(horizontal=16.dp,vertical=12.dp)) }
                    else item {
                        Text("按来源配置精确路径规则", Modifier.padding(horizontal=16.dp,vertical=12.dp),
                            style=MaterialTheme.typography.bodyMedium, color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    itemsIndexed(sources, key = { _, source -> "rules:${source.key}" }) { index, source ->
                        val count = s.saved.adRules[source.key].orEmpty().size
                        GroupRow(groupRowShape(index, sources.lastIndex), index < sources.lastIndex) {
                            SettingsEntry(source.name, if (count > 0) "已配置 ${count} 条规则" else null,
                                { sourceRules(source) }, "settingsRule:${source.key}")
                        }
                    }
                }
            }
            return@LazyColumn
        }
        item { PageHeading("设置",inset=0.dp) }
        item(key = "appearance") {
            ContentCard(Modifier.fillMaxWidth().testTag("settingsAppearance")) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    if (short && maxWidth >= 500.dp && showPreferenceIcon) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(2f)) { ThemeChoices() }
                            VerticalDivider(Modifier.height(80.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .35f))
                            Column(Modifier.weight(3f)) { AccentChoices { navigate(SettingsPage.ACCENT) } }
                        }
                    } else {
                        Column {
                            ThemeChoices()
                            ContentDivider(Modifier.padding(horizontal = 16.dp))
                            AccentChoices { navigate(SettingsPage.ACCENT) }
                        }
                    }
                }
            }
        }
        item(key="searchHistory") {
            ContentCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal=16.dp)) {
                    SettingSwitch("首页续播", "在推荐页显示最近未看完的作品", s.saved.showContinueWatching, icon = R.drawable.ic_resume, onCheckedChange = model::setContinueWatching)
                    ContentDivider(Modifier.padding(start = preferenceIndent))
                    SettingSwitch("搜索历史", "本机保留 12 条，关闭即清空", s.saved.searchHistoryEnabled,
                        icon = R.drawable.ic_search_history, action = {
                            if (s.saved.recentSearches.isNotEmpty()) {
                                GlassTextButton(onClick = { disableHistory = false; clearTerms = true },
                                    modifier = Modifier.semantics { contentDescription = "清空搜索历史" },
                                    contentPadding = PaddingValues(0.dp),
                                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.tertiary)
                                ) { Text("清空") }
                            }
                        }) { enabled ->
                        if (!enabled && s.saved.recentSearches.isNotEmpty()) { disableHistory = true; clearTerms = true }
                        else model.setSearchHistory(enabled)
                    }
                }
            }
        }
        item(key="destinations") {
            ContentCard(Modifier.fillMaxWidth()) {
                UpdateEntry(s, model.updater, updates)
                @Composable fun destination(page: SettingsPage, summary: String, tag: String, icon: Int) {
                    ContentDivider(Modifier.padding(start = 16.dp + preferenceIndent, end = 16.dp))
                    SettingsEntry(page.title, summary, { navigate(page) }, tag) { LibraryGlyph(icon) }
                }
                destination(SettingsPage.NETWORK, if (s.saved.allowHttp) "已允许未加密 HTTP" else "仅允许 HTTPS",
                    "settingsNetwork", R.drawable.ic_network)
                destination(SettingsPage.STORAGE, s.storageUsage?.let {
                    "缓存占用 ${Formatter.formatShortFileSize(context, it.responseBytes + it.posterBytes)}"
                } ?: "查看用量与清理缓存", "settingsStorage", R.drawable.ic_storage)
                destination(SettingsPage.RULES, if (s.saved.adFilter) "已开启 HLS 广告过滤" else "已关闭 HLS 广告过滤",
                    "settingsSourceRules", R.drawable.ic_rules)
            }
        }
    }
    }
    }
}

@Composable private fun StorageMeter(name: String, bytes: Long, limit: Long) {
    val context = LocalContext.current
    val usage by animateFloatAsState((bytes.toFloat() / limit).coerceIn(0f, 1f), tween(220), label = "storageUsage")
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(name, Modifier.padding(end = 8.dp), style = MaterialTheme.typography.bodyMedium)
            Text("${Formatter.formatShortFileSize(context, bytes)} / ${Formatter.formatShortFileSize(context, limit)}",
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LinearProgressIndicator(
            progress = { usage }, modifier = Modifier.fillMaxWidth().height(6.dp),
            color = accentIcon, trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            gapSize = 0.dp, drawStopIndicator = {}
        )
    }
}

@Composable private fun ThemeChoices() {
    val selected = LocalThemeMode.current
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    Row(Modifier.selectableGroup().fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(ActionGap)) {
        ThemeMode.entries.forEach { mode ->
            val active = mode == selected
            val interactions = remember { MutableInteractionSource() }
            val ink = if (active) colors.tertiary else colors.onSurfaceVariant
            val underline = animateFloatAsState(if (active) 1f else 0f, tween(160), label = "themeSelection")
            Column(
                Modifier.weight(1f).testTag("themeChoice:$mode").clip(MaterialTheme.shapes.medium)
                    .background(if (active) colors.tertiaryContainer.copy(alpha = .55f) else androidx.compose.ui.graphics.Color.Transparent)
                    .selectable(active, interactionSource = interactions, indication = LocalIndication.current,
                        role = Role.RadioButton, onClick = { ThemePreference.write(context, mode) })
                    .semantics { contentDescription = mode.title }
                    .heightIn(min = 48.dp).padding(top = 8.dp, bottom = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(painterResource(mode.icon), null, Modifier.size(23.dp).pressFeedback(interactions), tint = ink)
                Text(mode.label, style = MaterialTheme.typography.labelLarge, color = ink)
                Spacer(Modifier.size(20.dp, 3.dp).graphicsLayer { scaleX = underline.value }
                    .background(colors.tertiary, androidx.compose.foundation.shape.CircleShape))
            }
        }
    }
}

@Composable private fun SettingsPanel(content:@Composable ColumnScope.()->Unit) {
    ContentCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(8.dp),content=content)
    }
}

@Composable private fun SettingsEntry(title: String, summary: String?, action: () -> Unit, tag: String,
    leading: (@Composable () -> Unit)? = null) {
    PreferenceRow(title, summary, action, Modifier.testTag(tag).semantics {
        contentDescription = title
        if (summary != null) stateDescription = summary
    }, leading = leading) {
        PreferenceChevron()
    }
}


@Composable internal fun UpdateEntry(state: UiState, updater: ApkUpdater, open: () -> Unit) {
    val transfer by updater.state.collectAsStateWithLifecycle()
    val status = UpdateStatus(state, transfer)
    SettingsEntry("应用更新", status.summary, open, "settingsUpdates") { UpdateGlyph(status) }
}
