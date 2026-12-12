// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import android.text.format.Formatter
import androidx.lifecycle.compose.collectAsStateWithLifecycle

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp

internal enum class SettingsPage(val title:String) { NETWORK("播放与网络"), STORAGE("存储与缓存"), RULES("来源广告规则") }

@Composable internal fun SettingsScreen(s:UiState,model:AppModel,page:SettingsPage?,navigate:(SettingsPage?)->Unit,appearance:()->Unit,updates:()->Unit,sourceRules:(Source)->Unit) {
    val transfer by model.updater.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val sources=remember(s.saved.subscriptions) { s.saved.subscriptions.flatMap { it.sources }.filter { it.kind==SourceKind.VOD }.distinctBy { it.key } }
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
        null -> 8.dp
        SettingsPage.RULES -> 0.dp
        else -> 12.dp
    }
    LazyColumn(Modifier.widthIn(max=ListPageMaxWidth).fillMaxSize().testTag("settingsList"),
        contentPadding=PaddingValues(start=PageGutter,end=PageGutter,bottom=20.dp+LocalDockInset.current),
        verticalArrangement=Arrangement.spacedBy(sectionSpacing)) {
        if(page!=null) {
            item {
                val motion=LocalCardReturn.current
                BackHeading(page.title,"返回设置",{ motion.commit { navigate(null) } },inset=0.dp)
                if (page==SettingsPage.RULES) Spacer(Modifier.height(12.dp))
            }
            when(page) {
                SettingsPage.NETWORK -> item {
                    SettingsPanel {
                        SettingSwitch("允许未加密 HTTP","可能被监听或篡改，仅用于可信源",s.saved.allowHttp,model::allowHttp)
                    }
                }
                SettingsPage.STORAGE -> item {
                    SettingsPanel {
                        s.storageUsage?.let { usage ->
                            val bytes = usage.responseBytes + usage.posterBytes
                            Text("缓存占用", style = MaterialTheme.typography.titleMedium)
                            Text(Formatter.formatShortFileSize(context, bytes), style = MaterialTheme.typography.headlineLarge,
                                color = MaterialTheme.colorScheme.primary)
                            StorageMeter("封面缓存", usage.posterBytes, StorageBudget.POSTERS)
                            StorageMeter("响应缓存", usage.responseBytes, StorageBudget.DISK_RESPONSES)
                            GlassTextButton(onClick={showUsage=!showUsage}) { Text(if(showUsage) "收起用量明细" else "查看用量明细") }
                            if(showUsage) {
                                Text("响应记录  ${usage.entries} / 64 条", style = MaterialTheme.typography.bodyMedium)
                                Text("用户数据  ${Formatter.formatShortFileSize(context, usage.userDataBytes)}", style = MaterialTheme.typography.bodyMedium)
                                StorageMeter("响应内存", usage.memoryBytes, StorageBudget.MEMORY_RESPONSES)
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
                    item { SettingsPanel { SettingSwitch("自动 HLS 广告过滤","仅过滤匹配明确广告路径的片段",s.saved.adFilter,model::filterAds) } }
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
        item { ContentCard(Modifier.fillMaxWidth()) {
            SettingsEntry("外观设置",null,appearance,"settingsAppearance")
            ThemeChoices()
            ContentDivider(Modifier.padding(horizontal=16.dp))
            SettingsEntry("应用更新",when {
            transfer.phase==UpdatePhase.DOWNLOADING -> "正在下载 · ${transfer.received/1024} KiB"
            transfer.phase==UpdatePhase.VERIFYING -> "正在校验安装包"
            transfer.phase==UpdatePhase.READY -> "可安装更新"
            transfer.phase==UpdatePhase.ERROR -> "下载未完成"
            s.updateChecking -> "正在检查更新…"
            s.appRelease!=null -> "新版 ${s.appRelease.version}"
            s.updateError!=null -> "检查失败"
            else -> "当前版本 ${BuildConfig.VERSION_NAME}"
        },updates,"settingsUpdates") } }
        item { Text("偏好与数据", Modifier.semantics { heading() }, style=MaterialTheme.typography.titleMedium) }
        item(key="searchHistory") {
            ContentCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal=16.dp)) {
                    SettingSwitch("首页续播", "在推荐页显示最近未看完的作品", s.saved.showContinueWatching, model::setContinueWatching)
                    ContentDivider()
                    SettingSwitch("搜索历史","在本机保留最近 12 个搜索词，关闭时清空记录",s.saved.searchHistoryEnabled) { enabled ->
                        if(!enabled && s.saved.recentSearches.isNotEmpty()) { disableHistory=true;clearTerms=true }
                        else model.setSearchHistory(enabled)
                    }
                    if(s.saved.recentSearches.isNotEmpty()) GlassTextButton(onClick={disableHistory=false;clearTerms=true},colors=ButtonDefaults.textButtonColors(contentColor=MaterialTheme.colorScheme.error)) { Text("清空搜索历史") }
                }
                SettingsPage.entries.forEach { destination ->
                    ContentDivider(Modifier.padding(horizontal=16.dp))
                    val (summary,tag)=when(destination) {
                        SettingsPage.NETWORK -> (if(s.saved.allowHttp) "已允许未加密 HTTP" else "仅允许 HTTPS") to "settingsNetwork"
                        SettingsPage.STORAGE -> (s.storageUsage?.let {
                            "缓存占用 ${Formatter.formatShortFileSize(context, it.responseBytes + it.posterBytes)}"
                        } ?: "查看用量与清理缓存") to "settingsStorage"
                        SettingsPage.RULES -> (if(s.saved.adFilter) "已开启 HLS 广告过滤" else "已关闭 HLS 广告过滤") to "settingsSourceRules"
                    }
                    SettingsEntry(destination.title,summary,{navigate(destination)},tag)
                }
            }
        }
    }
    }
    }
}

@Composable private fun StorageMeter(name: String, bytes: Long, limit: Long) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(name, Modifier.padding(end = 8.dp), style = MaterialTheme.typography.bodyMedium)
            Text("${Formatter.formatShortFileSize(context, bytes)} / ${Formatter.formatShortFileSize(context, limit)}",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LinearProgressIndicator(
            progress = { (bytes.toFloat() / limit).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(6.dp),
            color = MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            gapSize = 0.dp, drawStopIndicator = {}
        )
    }
}

@Composable private fun ThemeChoices() {
    val selected = rememberThemeMode()
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.medium
    Row(Modifier.selectableGroup().fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(ActionGap)) {
        ThemeMode.entries.forEach { mode ->
            val active = mode == selected
            Column(
                Modifier.weight(1f).testTag("themeChoice:$mode").clip(shape)
                    .selectable(active, role = Role.RadioButton, onClick = { ThemePreference.write(context, mode) })
                    .semantics { contentDescription = mode.title },
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Canvas(Modifier.fillMaxWidth().height(48.dp).clip(shape)
                    .border(if (active) 2.dp else 1.dp, if (active) colors.primary else colors.outlineVariant, shape)) {
                    when (mode) {
                        ThemeMode.LIGHT -> drawThemeSample(DayColors)
                        ThemeMode.DARK -> drawThemeSample(NightColors)
                        ThemeMode.SYSTEM -> {
                            drawThemeSample(DayColors)
                            clipRect(left = size.width / 2) { drawThemeSample(NightColors) }
                        }
                    }
                }
                Text(when (mode) {
                    ThemeMode.SYSTEM -> "自动"
                    ThemeMode.LIGHT -> "日间"
                    ThemeMode.DARK -> "夜间"
                }, style = MaterialTheme.typography.labelLarge, color = if (active) colors.primary else colors.onSurfaceVariant)
            }
        }
    }
}

/** Preview the actual theme palette without composing three additional screens. */
private fun DrawScope.drawThemeSample(colors: ColorScheme) {
    val radius = CornerRadius(4.dp.toPx())
    val inset = 9.dp.toPx()
    val gap = 4.dp.toPx()
    val width = (size.width - inset * 2 - gap) / 2
    drawRect(colors.background)
    drawRoundRect(colors.onSurface, Offset(inset, inset), Size(width * .7f, gap), radius)
    drawCircle(colors.primary, gap * .7f, Offset(size.width - inset - gap, inset + gap / 2))
    for (index in 0..1) {
        drawRoundRect(if (index == 0) colors.primaryContainer else colors.surfaceContainerHighest,
            Offset(inset + index * (width + gap), inset + gap * 2), Size(width, size.height - 2 * (inset + gap)), radius)
    }
}

@Composable private fun SettingsPanel(content:@Composable ColumnScope.()->Unit) {
    ContentCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(8.dp),content=content)
    }
}

@Composable private fun SettingsEntry(title: String, summary: String?, action: () -> Unit, tag: String) {
    PreferenceRow(title, summary, action, Modifier.testTag(tag).semantics {
        contentDescription = title
        if (summary != null) stateDescription = summary
    }) {
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
