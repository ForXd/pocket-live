// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.drawBehind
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

private val typeCell: Dp
    @Composable get() = maxOf(56.dp, with(LocalDensity.current) { MaterialTheme.typography.labelLarge.fontSize.toDp() * 2 } + 14.dp)

// LazyVerticalStaggeredGrid has no sticky header. One real bar follows the space reserved
// at the end of the full-width first item. Only placement and drawing depend on scroll.
private fun LazyStaggeredGridState.chartTop(height: Int): Int {
    val info = layoutInfo
    val hero = info.visibleItemsInfo.firstOrNull { it.index == 0 } ?: return 0
    return (info.beforeContentPadding + hero.offset.y + hero.size.height - height).coerceAtLeast(0)
}

@Composable
internal fun Modifier.pinToSpotlight(grid: LazyStaggeredGridState): Modifier {
    val background = homeBackground
    val divider = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .6f)
    return layout { measurable, constraints ->
        val child = measurable.measure(constraints)
        layout(child.width, child.height) {
            child.placeWithLayer(0, grid.chartTop(child.height))
        }
    }.drawBehind {
        if (grid.chartTop(size.height.roundToInt()) == 0) {
            drawRect(background)
            drawLine(divider, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
        }
    }.scrollable(grid, Orientation.Vertical, reverseDirection = true)
}

@Composable
internal fun RecommendationHeading(
    state: UiState, sort: DiscoverySort, singleRow: Boolean, directoryOpen: Boolean,
    open: () -> Unit, onType: (String) -> Unit, onChart: (String) -> Unit, modifier: Modifier = Modifier
) {
    val strip: @Composable (Modifier) -> Unit = {
        ChartStrip(state.recommendType, state.recommendTag, directoryOpen, it, onChart)
    }
    Column(modifier.fillMaxWidth().testTag("chartHeading").padding(horizontal = PageGutter)) {
        Row(Modifier.fillMaxWidth().height(IconTarget), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(ActionGap)) {
            RecommendationTypes(state.recommendType, typeCell, onType)
            if (singleRow) strip(Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
            AllChartsButton(sort, open)
        }
        if (!singleRow) strip(Modifier.fillMaxWidth().height(IconTarget))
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
                .width(cell).fillMaxHeight().padding(3.dp).background(colors.tertiary, CircleShape))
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
                            color = if (selected) colors.onTertiary else colors.onSurfaceVariant)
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
            ChoiceCell(label, selected, measure.testTag("quickChart:$label"), quick = true) { if (!selected) select(label) }
        }
    }
}

@Composable
internal fun ChartDirectory(
    state: UiState, sort: DiscoverySort, changeSort: (DiscoverySort) -> Unit,
    choose: (String, String) -> Unit, refresh: () -> Unit, close: (() -> Unit)?, changeType: (String) -> Unit
) {
    val type = state.recommendType
    val series = type == "tv"
    val categories = if (series) Recommendations.tvCategories else Recommendations.tags(type)
    // In short windows start at the group that contains the current selection.
    // On a larger screen the list naturally lays out the preceding rows as well.
    val section = if (series && state.recommendTag in SeriesChart.tags) 1 else 0
    val scroll = key(type) { rememberLazyListState(initialFirstVisibleItemIndex = section) }
    val pane = close == null
    @Composable fun charts(options: List<String>) {
        ChoiceGrid(options, { it }, { it == state.recommendTag }, { "recommendCategory:$type:$it" }) { tag ->
            close?.invoke()
            choose(type, tag)
        }
    }
    val title = if (pane) "全部榜单" else if (series) "剧集榜单" else "电影榜单"
    SheetFrame(title, close, modifier = Modifier.padding(top = if (pane) 8.dp else 0.dp), actions = {
        GlassIconButton(onClick = { close?.invoke(); refresh() }, enabled = !state.recommendLoading,
            colors = accentButtonColors()) { Icon(painterResource(R.drawable.ic_refresh), "刷新推荐") }
    }) {
        if (pane) RecommendationTypes(type, typeCell, changeType)
        LazyColumn(Modifier.fillMaxWidth().testTag("recommendCategorySheet"), state = scroll) {
            item {
                SheetSection(if (series) "剧集分类" else "电影分类")
                charts(categories)
            }
            if (series) item {
                SheetSection("高分剧集", "8 分起 · 至少 ${SeriesChart.MIN_VOTES} 人评分")
                charts(SeriesChart.tags)
            }
            item {
                ContentDivider(Modifier.padding(top = 12.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("排序", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    GlassTextButton(onClick = {
                        close?.invoke()
                        changeSort(DiscoverySort.DEFAULT)
                        choose(type, "热门")
                    }, enabled = state.recommendTag != "热门" || sort != DiscoverySort.DEFAULT,
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.tertiary)) {
                        Text("重置")
                    }
                }
                ChoiceGrid(DiscoverySort.entries.filter { it != DiscoverySort.UPDATED }, { it.label },
                    { it == sort }, { "chartSort:${it.name}" }) {
                    close?.invoke()
                    changeSort(it)
                }
            }
        }
    }
}
