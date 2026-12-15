// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.*
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Stable internal class HomeSearchScroll {
    companion object {
        val Saver=listSaver<HomeSearchScroll,Float>(
            save={listOf(it.hidden,it.height)},
            restore={HomeSearchScroll().apply { hidden=it[0];height=it[1] }})
    }
    var hidden by mutableFloatStateOf(0f)
    var height by mutableFloatStateOf(0f)
    private var settling: Job? = null

    fun reveal() {
        settling?.cancel()
        hidden = 0f
    }
    fun scroll(delta:Float):Float {
        if (delta == 0f) return 0f
        settling?.cancel()
        val before=hidden
        hidden=(hidden-delta).coerceIn(0f,height)
        return before-hidden
    }
    fun settle(scope: CoroutineScope, velocity: Float, threshold: Float) {
        if (hidden <= 0f || hidden >= height) return
        settling?.cancel()
        val collapse = when {
            velocity < -threshold -> true
            velocity > threshold -> false
            else -> hidden > height / 2
        }
        animateTo(scope, if (collapse) height else 0f, velocity)
    }

    // A programmatic reveal can consume part of the header without dispatching a fling.
    fun finishSourceReveal(scope: CoroutineScope) {
        if (hidden > 0f && hidden < height) animateTo(scope, height, 0f)
    }

    private fun animateTo(scope: CoroutineScope, target: Float, velocity: Float) {
        if (!android.animation.ValueAnimator.areAnimatorsEnabled()) {
            hidden = target
            return
        }
        settling = scope.launch {
            animate(hidden, target, initialVelocity = -velocity,
                animationSpec = spring(stiffness = 1200f, visibilityThreshold = .5f)) { value, _ ->
                hidden = value.coerceIn(0f, height)
            }
        }
    }
}

@Composable internal fun rememberSearchScrollConnection(state:HomeSearchScroll,enabled:Boolean):NestedScrollConnection {
    val canScroll by rememberUpdatedState(enabled)
    val scope = rememberCoroutineScope()
    val threshold = with(LocalDensity.current) { 300.dp.toPx() }
    return remember(state, threshold) { object:NestedScrollConnection {
        override fun onPreScroll(available:Offset,source:NestedScrollSource):Offset =
            if(canScroll && source==NestedScrollSource.UserInput) Offset(0f,state.scroll(available.y)) else Offset.Zero
        // Settle alongside the list fling, without waiting for it to run to completion.
        override suspend fun onPreFling(available:Velocity):Velocity {
            if (canScroll && (available.y != 0f || available.x == 0f))
                state.settle(scope, available.y, threshold)
            return Velocity.Zero
        }
    } }
}

/** Collapse actual layout space, not just opacity, while keeping status-bar insets outside. */
@Composable internal fun CollapsingHomeSearch(state:HomeSearchScroll,statusBars:Boolean=true,content:@Composable ()->Unit) {
    Box(if(statusBars) Modifier.fillMaxWidth().statusBarsPadding() else Modifier.fillMaxWidth()) {
        Layout(content=content,modifier=Modifier.fillMaxWidth().clipToBounds()) { measurables,constraints ->
            val child=measurables.single().measure(constraints.copy(minHeight=0))
            state.height=child.height.toFloat()
            val hidden=state.hidden.coerceIn(0f,state.height).roundToInt()
            layout(child.width,child.height-hidden) { child.placeRelative(0,-hidden) }
        }
    }
}
