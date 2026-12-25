// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.*

/** Three or more covers form a loop. Fade the outermost layer at the wrap point. */
internal fun fanOffset(index: Int, cursor: Float, count: Int): Float {
    val distance = index - cursor
    return if (count >= 3) distance - count * floor(distance / count + .5f) else distance
}

internal fun fanTarget(cursor: Float, origin: Int, count: Int): Int {
    val delta = cursor - origin
    val step = when {
        abs(delta) < .3f -> 0
        abs(delta) < 1f -> delta.sign.toInt()
        else -> delta.roundToInt()
    }
    return if (count >= 3) origin + step else (origin + step).coerceIn(0, count - 1)
}

@Composable internal fun PosterFan(
    items: List<Spotlight>, index: Int, model: AppModel, searchTitle: (String) -> Unit,
    availableHeight: Dp, select: (Int) -> Unit
) {
    val current = items[index]
    val video = current.video
    val playback = current.history?.playback
    val count = items.size
    val scope = rememberCoroutineScope()
    var cursor by remember { mutableFloatStateOf(index.toFloat()) }
    var settling by remember { mutableStateOf<Job?>(null) }
    val latestIndex by rememberUpdatedState(index)
    val latestSelect by rememberUpdatedState(select)
    val motion = android.animation.ValueAnimator.areAnimatorsEnabled()
    fun move(target: Int) {
        settling?.cancel()
        val destination = target.mod(count)
        latestSelect(destination)
        if (!motion) {
            cursor = destination.toFloat()
            return
        }
        settling = scope.launch {
            animate(cursor, target.toFloat(), animationSpec = tween(360, easing = LinearOutSlowInEasing)) { v, _ -> cursor = v }
            cursor = destination.toFloat()
        }
    }
    fun step(delta: Int): Boolean {
        val from = (cursor + fanOffset(latestIndex, cursor, count)).roundToInt()
        val to = from + delta
        if (count < 3 && to !in items.indices) return false
        move(to)
        return true
    }
    val anchors = items.map { entry -> key(entry.key) { rememberPosterAnchor(entry.video, model) } }
    val anchor = anchors[index]
    val art = anchor.artwork
    val tones = rememberArtworkTones(art.bitmap ?: art.thumbnail)
    val glow = LocalArtworkGlow.current
    DisposableEffect(glow, tones?.glow) {
        glow?.value = tones?.glow
        onDispose { glow?.value = null }
    }
    val open = {
        anchor.open(video) {
            if (playback == null) model.openRecommendation(video) else model.open(video)
        }
    }
    val colors = MaterialTheme.colorScheme
    val dark = LocalPocketDark.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val landscape = availableHeight < 320.dp && maxWidth >= 440.dp
        // Account for the two filter rows and the dock before sizing a small portrait cover.
        val caption = with(LocalDensity.current) {
            maxOf(54.dp, MaterialTheme.typography.headlineMedium.lineHeight.toDp() +
                MaterialTheme.typography.bodyMedium.lineHeight.toDp())
        }
        // Dots, caption padding, divider and breathing room above the floating dock.
        val reelHeight = availableHeight - 15.dp - 8.dp - if (landscape) 0.dp else caption + 24.dp + 9.dp
        val minReel = if (landscape) 112.dp else 160.dp
        val tight = !landscape && reelHeight < minReel * .74f
        val maxReel = (reelHeight / .74f).coerceAtLeast(minReel)
        val width = if (landscape) minOf(maxWidth * .40f, maxReel, 264.dp)
            else minOf(maxWidth + PageGutter * 2, 462.dp, maxReel)
        val cover = width * .445f
        val stride = with(LocalDensity.current) { width.toPx() * .34f }
        val shape = MaterialTheme.shapes.medium
        val reel: @Composable () -> Unit = {
            val drag = if (count == 1 || stride <= 0f) Modifier else Modifier.pointerInput(count, stride, motion) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var over = 0f
                    val start = awaitHorizontalTouchSlopOrCancellation(down.id) { change, dx ->
                        change.consume()
                        over = dx
                    } ?: return@awaitEachGesture
                    settling?.cancel()
                    val origin = latestIndex
                    // Normalize a wrap in progress before applying the new drag.
                    cursor = origin - fanOffset(origin, cursor, count)
                    fun dragBy(dx: Float) {
                        val next = cursor - dx / stride
                        cursor = if (count >= 3) next else next.coerceIn(-.12f, count - .88f)
                    }
                    dragBy(over)
                    val finished = horizontalDrag(start.id) { change ->
                        dragBy(change.positionChange().x)
                        change.consume()
                    }
                    move(if (finished) fanTarget(cursor, origin, count) else origin)
                }
            }
            val tv = isTelevision
            Box(Modifier.width(width).height(width * .74f).then(drag).testTag("posterFan")
                .drawWithCache {
                    // Lift only the wall behind the covers. The light follows the reel in split layouts.
                    val center = Offset(size.width * .5f, size.height * .72f)
                    val radius = size.width * .64f
                    val tone = if (dark) Color(0xffb1c5e0) else Color.White
                    val light = Brush.radialGradient(
                        listOf(tone.copy(alpha = if (dark) .31f else .46f), tone.copy(alpha = 0f)), center, radius)
                    val contact = Offset(size.width * .5f, size.height * .91f)
                    val spread = size.width * .30f
                    val ink = if (dark) Color.Black else Color(0xff152944)
                    val shadow = Brush.radialGradient(
                        listOf(ink.copy(alpha = if (dark) .72f else .28f), ink.copy(alpha = 0f)), contact, spread)
                    onDrawBehind {
                        drawCircle(light, radius, center)
                        scale(1f, .18f, contact) { drawCircle(shadow, spread, contact) }
                    }
                }
                .onPreviewKeyEvent {
                    if (it.type != KeyEventType.KeyDown) false else when (it.key) {
                        Key.DirectionRight -> step(1)
                        Key.DirectionLeft -> step(-1)
                        else -> false
                    }
                }.semantics {
                    stateDescription = "第 ${index + 1} 部，共 $count 部"
                    customActions = buildList {
                        if (count >= 3 || index > 0) add(CustomAccessibilityAction("上一部") { step(-1) })
                        if (count >= 3 || index < count - 1) add(CustomAccessibilityAction("下一部") { step(1) })
                    }
                }, contentAlignment = Alignment.TopCenter) {
                if (tv) {
                    // The focus target stays centered while the covers move underneath it.
                    Box(Modifier.padding(top = width * .015f).width(cover).aspectRatio(2f / 3f)
                        .tvItem("fan").testTag("tvFan")
                        .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button,
                            onClickLabel = "查看详情", onClick = open))
                }
                items.forEachIndexed { i, entry ->
                    key(entry.key) {
                        val active = i == index
                        val interactions = remember { MutableInteractionSource() }
                        // Reorder only when covers cross. Continuous movement stays in the render layer.
                        val depth by remember(i, count) { derivedStateOf { -abs(fanOffset(i, cursor, count)).roundToInt() } }
                        val tag = if (active && playback == null) "recommendation:${video.id}" else "fanPoster:$i"
                        Box(Modifier.width(cover).aspectRatio(2f / 3f).zIndex(depth.toFloat())
                            .graphicsLayer {
                                val d = fanOffset(i, cursor, count)
                                val t = abs(d)
                                val spread = sin(PI.toFloat() * t).let { it * it }
                                val outer = max(0f, t - 1f)
                                val x = min(1f, t) * .184f + outer * .176f +
                                    .106f * spread * min(1f, 2.6f * t) * (1 + outer * .36f)
                                translationX = sign(d) * x * width.toPx()
                                translationY = .015f * width.toPx() + t * t * .0185f * size.height
                                rotationZ = d * 9f
                                scaleX = 1f - .118f * t - .058f * spread
                                scaleY = scaleX
                                alpha = if (count < 3) 1f else (count - 2f * t).coerceIn(0f, 1f)
                                shadowElevation = (19f - min(t, 2f) * 5f).dp.toPx()
                                ambientShadowColor = if (dark) Color.Black else Color(0xff344566)
                                spotShadowColor = if (dark) Color.Black else Color(0xff0a1931)
                                this.shape = shape
                                clip = true
                            }
                            .then(if (active) anchor.modifier else Modifier)
                            .testTag(tag).then(if (tv) Modifier.focusProperties { canFocus = false } else Modifier)
                            .clickable(interactions, null, role = Role.Button,
                                onClickLabel = if (active) "查看详情" else "选中${entry.video.title}") {
                                if (active) open() else move((cursor + fanOffset(i, cursor, count)).roundToInt())
                            }) {
                            LoadedPoster(entry.video, anchors[i].artwork,
                                Modifier.fillMaxSize().pressFeedback(interactions)
                                    .border(.7.dp, Color.White.copy(alpha = if (dark) .20f else .13f), shape)
                                    .then(if (active) Modifier.testTag("spotlightPoster") else Modifier),
                                shape, colors.surfaceContainer, ContentScale.Crop)
                        }
                    }
                }
            }
            if (count > 1) Row(Modifier.height(15.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                repeat(count) { i ->
                    val selected = i == index
                    val length by animateDpAsState(if (selected) 15.dp else 5.dp, tween(190), label = "indicator")
                    Spacer(Modifier.size(length, 5.dp).background(
                        if (selected) accentIcon else colors.onSurfaceVariant.copy(alpha=.32f), CircleShape))
                }
            }
        }
        val controls: @Composable () -> Unit = {
            Row(Modifier.fillMaxWidth().padding(top = if (landscape || tight) 0.dp else 8.dp,
                bottom = if (landscape || tight) 4.dp else 16.dp),
                horizontalArrangement=Arrangement.spacedBy(8.dp), verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f).heightIn(min=48.dp).clip(shape).clickable(onClickLabel="查看详情", onClick=open)
                    .testTag("spotlightTitle"), verticalArrangement=Arrangement.Center) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Text(video.title, Modifier.weight(1f, fill=false), style=MaterialTheme.typography.headlineMedium,
                            fontSize=(width.value * .064f).coerceIn(21f,25f).sp,
                            maxLines=2, overflow=TextOverflow.Ellipsis)
                        Icon(painterResource(R.drawable.ic_chevron_right),null,Modifier.size(19.dp),tint=colors.onSurfaceVariant)
                    }
                    if (playback != null) {
                        val episode = playback.episode.name.takeUnless { it in listOf("", "正片", "电影", video.title) }
                        Text(listOfNotNull(episode, playback.timeLabel()).joinToString("   "),
                            color=colors.onSurfaceVariant, style=MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings="tnum"))
                    } else Row(verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                        video.rating?.let {
                            Icon(painterResource(R.drawable.ic_rating),null,
                                Modifier.size(16.dp).testTag("recommendStar:${video.id}"), tint=RatingGold)
                            Text(it.toString(),Modifier.testTag("recommendRating:${video.id}").semantics {
                                contentDescription="豆瓣评分 $it 分"
                            },style=MaterialTheme.typography.titleSmall)
                        }
                        Text(listOf(video.source.name, video.subtitle).filter { it.isNotBlank() }.joinToString(" · "),
                            style=MaterialTheme.typography.bodyMedium, color=colors.onSurfaceVariant,
                            maxLines=1, overflow=TextOverflow.Ellipsis)
                    }
                }
                if (current.history != null) {
                    DiscButton("继续观看", 54.dp, playback, Modifier.testTag("homeResume")) { model.resume(current.history) }
                } else {
                    DiscButton("搜索片源", 48.dp, null, Modifier.testTag("spotlightSearch"), R.drawable.ic_search) {
                        searchTitle(video.title)
                    }
                }
            }
        }
        Column(Modifier.fillMaxWidth(), horizontalAlignment=Alignment.CenterHorizontally) {
            if (landscape) Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(32.dp)) {
                Column(horizontalAlignment=Alignment.CenterHorizontally) { reel() }
                Column(Modifier.weight(1f)) { controls() }
            } else {
                reel()
                controls()
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = .74f))
                if (!tight) Spacer(Modifier.height(8.dp))
            }
        }
    }
}
