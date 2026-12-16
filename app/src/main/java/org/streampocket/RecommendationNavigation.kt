// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Transition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

private val typeCell: Dp
    @Composable get() = maxOf(56.dp, with(LocalDensity.current) { MaterialTheme.typography.labelLarge.fontSize.toDp() * 2 } + 24.dp)

/** The type and quick charts filter the poster grid. Keep them together at the top of that grid. */
@Composable
internal fun RecommendationHeading(
    state: UiState, sort: DiscoverySort, visibility: Transition<Boolean>, hasPane: Boolean, directoryOpen: Boolean,
    open: () -> Unit, onType: (String) -> Unit, onChart: (String) -> Unit
) {
    Column(Modifier.fillMaxWidth().testTag("chartHeading")) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (visibility.targetState) {
                RecommendationTypes(state.recommendType, typeCell, onType)
                Spacer(Modifier.weight(1f))
            } else {
                val tag = state.recommendTag
                val label = when (tag) {
                    "热门", "经典", "最新", "豆瓣高分" -> tag + if (state.recommendType == "tv") "剧集" else "电影"
                    else -> tag
                }
                Text(label, Modifier.weight(1f).semantics { heading() },
                    style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (!hasPane) AllChartsButton(sort, open)
        }
        visibility.AnimatedVisibility(
            visible = { it },
            enter = expandVertically(tween(190), expandFrom = Alignment.Top) + fadeIn(tween(170)),
            exit = shrinkVertically(tween(160), shrinkTowards = Alignment.Top) + fadeOut(tween(100))
        ) {
            ChartStrip(state.recommendType, state.recommendTag, directoryOpen, Modifier.fillMaxWidth()) {
                if (visibility.targetState) onChart(it)
            }
        }
    }
}

@Composable
internal fun RecommendationTypes(type: String, cell: Dp, onChange: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.labelLarge
    val face = maxOf(34.dp, with(LocalDensity.current) { style.lineHeight.toDp() } + 10.dp)
    val thumb by animateDpAsState(if (type == "tv") 0.dp else cell, tween(180), label = "mediaType")
    Box(Modifier.width(cell * 2).heightIn(min = IconTarget).testTag("recommendTypes"),
        contentAlignment = Alignment.CenterStart) {
        Box(Modifier.fillMaxWidth().height(face).background(colors.surfaceContainerHigh, CircleShape)) {
            Box(Modifier.offset { IntOffset(thumb.roundToPx(), 0) }
                .width(cell).fillMaxHeight().padding(3.dp).background(colors.surfaceContainerLowest, CircleShape))
        }
        Row(Modifier.selectableGroup()) {
            for ((id, name) in listOf("tv" to "剧集", "movie" to "电影")) {
                val selected = type == id
                val interactions = remember { MutableInteractionSource() }
                Box(Modifier.width(cell).height(maxOf(face, IconTarget))
                    .testTag("recommendType:$id")
                    .selectable(selected, interactions, indication = null, role = Role.Tab, onClick = { if (!selected) onChange(id) }),
                    contentAlignment = Alignment.Center) {
                    Box(Modifier.width(cell).height(face).padding(3.dp).compactFeedback(interactions, CircleShape),
                        contentAlignment = Alignment.Center) {
                        Text(name, style = style, maxLines = 1, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) colors.onSurface else colors.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
internal fun AllChartsButton(sort: DiscoverySort, open: () -> Unit) {
    CompactAction(open, Modifier.testTag("recommendCategoryPicker").semantics { stateDescription = sort.label }) { source ->
        Row(Modifier.heightIn(min = 32.dp).compactFeedback(source, RoundedCornerShape(12.dp)).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("全部榜单", style = MaterialTheme.typography.labelLarge, maxLines = 1, color = MaterialTheme.colorScheme.tertiary)
            Spacer(Modifier.width(2.dp))
            Icon(painterResource(if (sort == DiscoverySort.DEFAULT) R.drawable.ic_chevron_down else R.drawable.ic_sort),
                null, Modifier.size(18.dp), tint = accentIcon)
        }
    }
}

// At either end, a horizontal swipe still belongs to the charts. Vertical scroll goes to the feed.
private object ChartScrollBoundary : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) =
        Offset(available.x, 0f)

    override suspend fun onPostFling(consumed: Velocity, available: Velocity) = Velocity(available.x, 0f)
}

@Composable
internal fun ChartStrip(type: String, tag: String, directoryOpen: Boolean, modifier: Modifier = Modifier, select: (String) -> Unit) {
    val scroll = rememberScrollState()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var center by remember(type, tag) { mutableFloatStateOf(-1f) }
    val viewport = scroll.viewportSize
    LaunchedEffect(type, tag, center, viewport, directoryOpen) {
        if (directoryOpen || center < 0f || viewport == 0) return@LaunchedEffect
        val fromStart = if (rtl) viewport + scroll.maxValue - center else center
        val target = (fromStart - viewport / 2f).roundToInt().coerceIn(0, scroll.maxValue)
        if (target == scroll.value) return@LaunchedEffect
        if (android.animation.ValueAnimator.areAnimatorsEnabled()) scroll.animateScrollTo(target, tween(210))
        else scroll.scrollTo(target)
    }
    // Fade only the chips. The artwork tint behind this row varies with the current poster.
    Row(modifier.testTag("recommendChartStrip").graphicsLayer {
        compositingStrategy = CompositingStrategy.Offscreen
    }.drawWithCache {
        val edge = 8.dp.toPx()
        val left = Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), endX = edge)
        val right = Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), startX = size.width - edge)
        onDrawWithContent {
            drawContent()
            if (scroll.canScrollBackward) drawRect(if (rtl) right else left, blendMode = BlendMode.DstIn)
            if (scroll.canScrollForward) drawRect(if (rtl) left else right, blendMode = BlendMode.DstIn)
        }
    }.nestedScroll(ChartScrollBoundary).horizontalScroll(scroll).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(ActionGap),
        verticalAlignment = Alignment.CenterVertically) {
        for (label in Recommendations.tags(type)) {
            val selected = tag == label
            val measure = if (selected) Modifier.onPlaced {
                center = it.positionInParent().x + it.size.width / 2f
            } else Modifier
            ChartOption(label, selected, measure.testTag("quickChart:$label")) { if (!selected) select(label) }
        }
    }
}

@Composable
private fun ChartOption(label: String, selected: Boolean, modifier: Modifier, fillCell: Boolean = false, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val interactions = remember { MutableInteractionSource() }
    Box(modifier.heightIn(min = IconTarget)
        .selectable(selected, interactions, indication = null, role = Role.RadioButton, onClick = onClick),
        contentAlignment = Alignment.Center) {
        val face = if (fillCell) Modifier.fillMaxWidth() else Modifier
        Box(face
            .compactFeedback(interactions, RoundedCornerShape(12.dp),
                if (selected) colors.tertiary else if (fillCell) colors.surfaceContainerHigh else Color.Transparent,
                if (selected) colors.onTertiary else colors.onSurface)
            .sizeIn(minWidth = IconTarget, minHeight = if (fillCell) IconFace else 32.dp)
            .padding(horizontal = if (fillCell) 6.dp else 10.dp, vertical = 2.dp), contentAlignment = Alignment.Center) {
            Text(label, maxLines = 1, style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) colors.onTertiary else if (fillCell) colors.onSurface else colors.onSurfaceVariant)
        }
    }
}

private data class ChartSection(val title: String, val type: String, val tags: List<String>, val hint: String? = null)
private val chartSections = listOf(
    ChartSection("高分剧集", "tv", SeriesChart.tags, "8 分起 · 至少 ${SeriesChart.MIN_VOTES} 人评分"),
    ChartSection("剧集分类", "tv", Recommendations.tvCategories),
    ChartSection("电影分类", "movie", Recommendations.tags("movie"))
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChartDirectory(
    state: UiState, sort: DiscoverySort, changeSort: (DiscoverySort) -> Unit,
    choose: (String, String) -> Unit, refresh: () -> Unit, close: (() -> Unit)?, changeType: ((String) -> Unit)? = null
) {
    val inset = if (windowSizeDp().width < 376.dp) 16.dp else PageGutter
    val scroll = rememberLazyListState()
    // Put the current type first on opening the sheet. Keep targets stationary in the permanent pane.
    val sections = remember(close == null, state.recommendType) {
        if (close == null) chartSections else chartSections.sortedByDescending { it.type == state.recommendType }
    }
    if (close == null) LaunchedEffect(state.recommendType, state.recommendTag) {
        val index = sections.indexOfFirst { it.type == state.recommendType && state.recommendTag in it.tags }
        val layout = scroll.layoutInfo
        val section = layout.visibleItemsInfo.find { it.index == index }
        if (index >= 0 && (section == null || section.offset < 0 || section.offset + section.size > layout.viewportEndOffset)) {
            scroll.scrollToItem(index)
        }
    }
    fun select(type: String, tag: String) {
        close?.invoke()
        choose(type, tag)
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = inset)) {
        Row(Modifier.fillMaxWidth().padding(top = if (close == null) 8.dp else 0.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("全部榜单", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            GlassIconButton(onClick = { close?.invoke(); refresh() }, enabled = !state.recommendLoading,
                colors = accentButtonColors()) {
                Icon(painterResource(R.drawable.ic_refresh), "刷新推荐")
            }
            if (close != null) PocketClose(close)
        }
        if (changeType != null) RecommendationTypes(state.recommendType, typeCell, changeType)
        LazyColumn(Modifier.fillMaxWidth().testTag("recommendCategorySheet"), state = scroll,
            contentPadding = PaddingValues(bottom = 12.dp)) {
            for (section in sections) item(key = section.title) {
                val active = state.recommendTag.takeIf { section.type == state.recommendType }
                ChartGroup(section, active) { tag -> select(section.type, tag) }
            }
            item {
                ContentDivider(Modifier.padding(top = 12.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("排序", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleSmall)
                    GlassTextButton(onClick = {
                        changeSort(DiscoverySort.DEFAULT)
                        select(state.recommendType, "热门")
                    }) { Text("重置") }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(ActionGap)) {
                    for (option in DiscoverySort.entries.filter { it != DiscoverySort.UPDATED }) {
                        ContentFilterChip(selected = sort == option, onClick = {
                            close?.invoke()
                            changeSort(option)
                        }, label = { Text(option.label) })
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChartGroup(section: ChartSection, active: String?, select: (String) -> Unit) {
    FlowRow(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(section.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
        section.hint?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
        val longest = section.tags.maxOf { it.length }
        val minWidth = with(LocalDensity.current) { MaterialTheme.typography.labelLarge.fontSize.toDp() * longest } + 18.dp
        val capacity = ((maxWidth + ActionGap) / (minWidth + ActionGap)).toInt().coerceAtLeast(1)
        // Keep groups of six and ten balanced when three or five columns fit.
        val count = section.tags.size
        val columns = if (capacity >= count) count else minOf(capacity, (count + 1) / 2)
        Column {
            for (row in section.tags.chunked(columns)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ActionGap)) {
                    for (label in row) {
                        ChartOption(label, label == active, Modifier.weight(1f)
                            .testTag("recommendCategory:${section.type}:$label"), fillCell = true) { select(label) }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}
