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
import androidx.compose.foundation.border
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

internal enum class SettingsPage(val title:String) { NETWORK("播放与网络"), STORAGE("存储与缓存"), RULES("来源广告规则") }

@Composable internal fun SettingsScreen(s:UiState,model:AppModel,page:SettingsPage?,navigate:(SettingsPage?)->Unit,appearance:()->Unit,updates:()->Unit,sourceRules:(Source)->Unit) {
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
                            Text(Formatter.formatShortFileSize(context, bytes),
                                style = MaterialTheme.typography.headlineLarge.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.primary)
                            StorageMeter("封面缓存", usage.posterBytes, StorageBudget.POSTERS)
                            StorageMeter("响应缓存", usage.responseBytes, StorageBudget.DISK_RESPONSES, cinemaColors.apricot)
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
                                    StorageMeter("响应内存", usage.memoryBytes, StorageBudget.MEMORY_RESPONSES, cinemaColors.apricot)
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
            SettingsEntry("外观设置",null,appearance,"settingsAppearance") { LibraryGlyph(R.drawable.ic_appearance, warm = true) }
            ThemeChoices()
            ContentDivider(Modifier.padding(horizontal=16.dp))
            UpdateEntry(s, model.updater, updates) } }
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
            }
        }
        item(key="destinations") {
            ContentCard(Modifier.fillMaxWidth()) {
                SettingsPage.entries.forEachIndexed { index, destination ->
                    if (index > 0) ContentDivider(Modifier.padding(horizontal=16.dp))
                    val (summary,tag)=when(destination) {
                        SettingsPage.NETWORK -> (if(s.saved.allowHttp) "已允许未加密 HTTP" else "仅允许 HTTPS") to "settingsNetwork"
                        SettingsPage.STORAGE -> (s.storageUsage?.let {
                            "缓存占用 ${Formatter.formatShortFileSize(context, it.responseBytes + it.posterBytes)}"
                        } ?: "查看用量与清理缓存") to "settingsStorage"
                        SettingsPage.RULES -> (if(s.saved.adFilter) "已开启 HLS 广告过滤" else "已关闭 HLS 广告过滤") to "settingsSourceRules"
                    }
                    SettingsEntry(destination.title,summary,{navigate(destination)},tag) {
                        when (destination) {
                            SettingsPage.NETWORK -> LibraryGlyph(R.drawable.ic_network)
                            SettingsPage.STORAGE -> LibraryGlyph(R.drawable.ic_storage, warm = true)
                            SettingsPage.RULES -> LibraryGlyph(R.drawable.ic_rules)
                        }
                    }
                }
            }
        }
    }
    }
    }
}

@Composable private fun StorageMeter(name: String, bytes: Long, limit: Long, tint: Color = cinemaColors.ice) {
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
            color = tint, trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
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
            val interactions = remember { MutableInteractionSource() }
            Column(
                Modifier.weight(1f).testTag("themeChoice:$mode").clip(shape)
                    .selectable(active, interactionSource = interactions, indication = LocalIndication.current,
                        role = Role.RadioButton, onClick = { ThemePreference.write(context, mode) })
                    .semantics { contentDescription = mode.title },
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Spacer(Modifier.fillMaxWidth().height(48.dp).pressFeedback(interactions).clip(shape)
                    .border(if (active) 2.dp else 1.dp, if (active) colors.primary else colors.outlineVariant, shape)
                    .themeLandscape(mode))
                Text(when (mode) {
                    ThemeMode.SYSTEM -> "自动"
                    ThemeMode.LIGHT -> "日间"
                    ThemeMode.DARK -> "夜间"
                }, style = MaterialTheme.typography.labelLarge, color = if (active) colors.primary else colors.onSurfaceVariant)
            }
        }
    }
}

/** One mountain silhouette across the three swatches. Automatic mode shows both skies. */
private fun Modifier.themeLandscape(mode: ThemeMode) = drawWithCache {
    val w = size.width
    val h = size.height
    val far = Path().apply {
        moveTo(0f, .62f * h)
        lineTo(.19f * w, .44f * h)
        lineTo(.35f * w, .58f * h)
        lineTo(.55f * w, .36f * h)
        lineTo(.82f * w, .64f * h)
        lineTo(w, .46f * h)
        lineTo(w, h)
        lineTo(0f, h)
        close()
    }
    val near = Path().apply {
        moveTo(0f, .52f * h)
        cubicTo(.22f * w, .63f * h, .29f * w, .89f * h, .48f * w, .78f * h)
        cubicTo(.74f * w, .59f * h, .8f * w, .56f * h, w, .74f * h)
        lineTo(w, h)
        lineTo(0f, h)
        close()
    }
    val nightBounds = Path().apply {
        moveTo(if (mode == ThemeMode.SYSTEM) w * .60f else 0f, 0f)
        lineTo(w, 0f)
        lineTo(w, h)
        lineTo(if (mode == ThemeMode.SYSTEM) w * .40f else 0f, h)
        close()
    }
    val sun = Offset(.31f * w, .35f * h)
    val moon = Offset(.73f * w, .30f * h)
    val crescent = Path.combine(PathOperation.Difference,
        Path().apply { addOval(Rect(moon, .135f * h)) },
        Path().apply { addOval(Rect(moon + Offset(.06f * h, -.05f * h), .12f * h)) })
    val daySky = Brush.verticalGradient(listOf(DayColors.secondaryContainer, DayColors.background, DayColors.tertiaryContainer),
        endY = h * .6f)
    val nightSky = Brush.verticalGradient(listOf(NightColors.background, NightColors.primaryContainer, NightColors.secondary),
        endY = h * .85f)
    val moonlight = Brush.radialGradient(listOf(NightColors.primary.copy(alpha = .54f), NightColors.primary.copy(alpha = 0f)),
        center = moon, radius = (.55f * h).coerceAtLeast(1f))
    onDrawBehind {
        if (mode != ThemeMode.DARK) {
            drawRect(daySky)
            drawCircle(NightColors.tertiary, radius = h * .15f, center = sun)
            drawPath(far, lerp(DayColors.primaryContainer, DayColors.secondary, .35f))
            drawPath(near, lerp(DayColors.secondary, DayColors.primary, .62f))
        }
        if (mode != ThemeMode.LIGHT) {
            clipPath(nightBounds) {
                drawRect(nightSky)
                drawRect(moonlight)
                drawPath(crescent, NightColors.onSurface)
                drawCircle(NightColors.onSurface, .7.dp.toPx(), Offset(.15f * w, .24f * h))
                drawCircle(NightColors.onSurface, .5.dp.toPx(), Offset(.42f * w, .14f * h))
                drawCircle(NightColors.onSurface, .7.dp.toPx(), Offset(.91f * w, .34f * h))
                drawPath(far, NightColors.secondaryContainer)
                drawPath(near, NightColors.background)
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
        Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}


@Composable internal fun UpdateEntry(state: UiState, updater: ApkUpdater, open: () -> Unit) {
    val transfer by updater.state.collectAsStateWithLifecycle()
    val status = UpdateStatus(state, transfer)
    SettingsEntry("应用更新", status.summary, open, "settingsUpdates") { UpdateGlyph(status) }
}
