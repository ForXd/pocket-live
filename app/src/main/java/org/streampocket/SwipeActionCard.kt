// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.ripple
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import kotlin.math.abs
import kotlin.math.roundToInt

private val ActionWidth = 56.dp
internal val SwipeSlot = ActionWidth + ActionGap

/** The exposed row belongs to this visit to the list, never to saved navigation state. */
@Stable internal class SwipeRows {
    var openId by mutableStateOf<String?>(null)
        private set

    fun close() { openId = null }
    fun setOpen(id: String, open: Boolean) {
        if (open) openId = id else if (openId == id) close()
    }
    fun activate(action: () -> Unit) {
        if (openId != null) close() else action()
    }
}

@Composable internal fun rememberSwipeRows(list: LazyListState): SwipeRows {
    val rows = remember(list) { SwipeRows() }
    val route = LocalCardReturn.current
    BackHandler(enabled = rows.openId != null) {
        // A touch-driven edge return may have already started previewing the parent.
        if (route?.returning == true) route.cancel()
        rows.close()
    }
    LaunchedEffect(list) {
        snapshotFlow { list.isScrollInProgress }.collect { if (it) rows.close() }
    }
    return rows
}

// Observe unclaimed taps without consuming a down or detaching a pointer handler
// when a second row takes over the current gesture.
internal fun Modifier.dismissSwipeOnBlankTap(rows: SwipeRows): Modifier = pointerInput(rows) {
    awaitEachGesture {
        awaitFirstDown()
        if (rows.openId != null && waitForUpOrCancellation() != null) rows.close()
    }
}

/** Measure the body from its original leading edge. The trailing affordance yields its
 * own space first, so the artwork, text and progress bar need not move during the drag. */
@Stable internal class SwipeReveal(val extent: Float, open: Boolean) {
    var distance by mutableFloatStateOf(if (open) extent else 0f)
    val pixels get() = distance.roundToInt()
    val visible by derivedStateOf { pixels > 0 }
    val fullyOpen by derivedStateOf { pixels == extent.roundToInt() }
}

internal fun Modifier.swipeTrailing(reveal: SwipeReveal, space: Dp): Modifier = clipToBounds().layout { measurable, constraints ->
    val slot = space.roundToPx()
    val child = measurable.measure(constraints.copy(minWidth = 0, maxWidth = slot))
    val remaining = (slot - reveal.pixels).coerceAtLeast(0)
    layout(remaining, child.height) {
        if (remaining > slot / 2) child.placeRelativeWithLayer((remaining - child.width).coerceAtLeast(0), 0) {
            alpha = (1f - 2f * reveal.distance / slot).coerceIn(0f, 1f)
        }
    }
}

// Limit each text block to its original line count, even with large system fonts.
// The narrower subscription can ellipsize without pushing neighbouring rows down.
internal fun Modifier.preserveSwipeLines(reveal: SwipeReveal, trailingSpace: Dp): Modifier = layout { measurable, constraints ->
    val lost = (reveal.pixels - trailingSpace.roundToPx()).coerceAtLeast(0)
    val bounds = if (lost == 0) constraints else constraints.copy(
        maxHeight = measurable.maxIntrinsicHeight(constraints.maxWidth + lost)
            .coerceIn(constraints.minHeight, constraints.maxHeight)
    )
    val child = measurable.measure(bounds)
    layout(child.width, child.height) { child.placeRelative(0, 0) }
}

@Composable internal fun SwipeTile(enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier,
    destructive: Boolean = false, grouped: Boolean = false, icon: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val accent = if (destructive) colors.error else colors.onSurface
    val fill = if (destructive) accent.copy(alpha = .10f).compositeOver(colors.surfaceContainerLow)
        else colors.surfaceContainer
    val interactions = remember { MutableInteractionSource() }
    // A grouped row keeps its continuous divider. Inset only the face, never its hit area.
    Box(modifier.fillMaxHeight().width(ActionWidth).clickable(
        interactionSource = interactions, indication = null, role = Role.Button, enabled = enabled, onClick = onClick
    ).padding(vertical = if (grouped) ActionGap else 0.dp)) {
        Surface(Modifier.fillMaxSize().clip(ContentCardShape).indication(interactions, ripple()),
            shape = ContentCardShape, border = BorderStroke(1.dp, accent.copy(alpha = if (destructive) .26f else .12f)),
            color = fill, contentColor = accent) {
            Box(contentAlignment = Alignment.Center) { icon() }
        }
    }
}

@Composable internal fun SwipeActionCard(
    tag: String, revealed: Boolean, onReveal: (Boolean) -> Unit,
    actionWidth: Dp, actionLabel: String, modifier: Modifier = Modifier,
    onDragStart: () -> Unit = {}, actions: @Composable RowScope.(Boolean) -> Unit,
    content: @Composable (SwipeReveal) -> Unit
) {
    val threshold = with(LocalDensity.current) { 600.dp.toPx() }
    val width = with(LocalDensity.current) { actionWidth.toPx() }
    val reveal = remember(tag, width) { SwipeReveal(width, revealed) }
    var release by remember { mutableIntStateOf(0) }
    var releaseVelocity by remember { mutableFloatStateOf(0f) }
    var settling by remember { mutableStateOf(false) }
    val drag = rememberDraggableState { reveal.distance = (reveal.distance - it).coerceIn(0f, width) }
    LaunchedEffect(revealed, reveal, release) {
        val target = if (revealed) width else 0f
        val velocity = releaseVelocity
        releaseVelocity = 0f
        if (!android.animation.ValueAnimator.areAnimatorsEnabled()) {
            reveal.distance = target
        } else if (reveal.distance != target) {
            settling = true
            try {
                drag.drag {
                    animate(reveal.distance, target, initialVelocity = velocity,
                        animationSpec = spring(stiffness = 760f, visibilityThreshold = .5f)) { value, _ ->
                        dragBy(reveal.distance - value)
                    }
                }
            } finally { settling = false }
        }
    }
    Box(modifier.fillMaxWidth().clipToBounds().testTag(tag).semantics {
        customActions = listOf(CustomAccessibilityAction(if (revealed) "收起操作" else actionLabel) {
            onReveal(!revealed)
            true
        })
    }.draggable(
        state = drag, orientation = Orientation.Horizontal, startDragImmediately = settling,
        onDragStarted = { onDragStart() },
        onDragStopped = { velocity ->
            val open = if (abs(velocity) > threshold) velocity < 0 else reveal.distance > width / 2
            releaseVelocity = -velocity
            onReveal(open)
            release++
        }
    )) {
        Box(Modifier.layout { measurable, constraints ->
            val available = (constraints.maxWidth - reveal.pixels).coerceAtLeast(0)
            val child = measurable.measure(constraints.copy(minWidth = available, maxWidth = available))
            layout(constraints.maxWidth, child.height) { child.placeRelative(0, 0) }
        }) { content(reveal) }
        if (reveal.visible) {
            val interactive = revealed && reveal.fullyOpen
            Row(Modifier.matchParentSize().offset { IntOffset(width.roundToInt() - reveal.pixels, 0) }
                .graphicsLayer { alpha = (reveal.distance / width * 2f).coerceAtMost(1f) }
                .then(if (interactive) Modifier else Modifier.clearAndSetSemantics {}),
                horizontalArrangement = Arrangement.spacedBy(ActionGap, Alignment.End)) {
                actions(interactive)
            }
        }
    }
}
