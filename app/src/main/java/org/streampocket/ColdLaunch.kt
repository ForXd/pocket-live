// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo

// Only posters inside the first measured recommendation viewport participate in the handoff.
internal class FirstViewportPosters {
    var visibleIds by mutableStateOf<Set<String>?>(null)
    private val settledIds = mutableStateMapOf<String, Boolean>()
    fun settled(id: String) { settledIds[id] = true }
    val ready: Boolean get() = visibleIds?.all { it in settledIds } == true
}
internal val LocalFirstViewportPosters = compositionLocalOf<FirstViewportPosters?> { null }

private val launchNavigationKeys = setOf(
    Key.Tab, Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight,
    Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.Spacebar,
)

/** The ready screen receives input underneath the draw-only film strip throughout its fade. */
@Composable internal fun ColdLaunch(loading: Boolean, enabled: Boolean = true, waitForPosters: Boolean = false, content: @Composable () -> Unit) {
    val motion = ValueAnimator.areAnimatorsEnabled()
    // Once the first destination is available, retries and navigation belong to that page.
    var handedOff by rememberSaveable { mutableStateOf(!enabled) }
    val posters = remember { FirstViewportPosters() }
    val preparingPosters = !handedOff && !loading && waitForPosters && !posters.ready
    val ready = handedOff || (!loading && !preparingPosters)
    var finished by remember { mutableStateOf(handedOff) }
    val opacity = remember { Animatable(1f) }
    LaunchedEffect(ready, motion) {
        if (ready && !finished) {
            handedOff = true
            if (motion) opacity.animateTo(0f, tween(320, easing = FastOutLinearInEasing))
            finished = true
        }
    }
    Box(Modifier.fillMaxSize()) {
        if (handedOff || !loading) {
            // Lay out the real grid beneath the film so its own image requests supply the first frame.
            CompositionLocalProvider(LocalFirstViewportPosters provides posters.takeIf { preparingPosters }) {
                val inputGuard = if (preparingPosters) Modifier
                    .clearAndSetSemantics {}
                    .onPreviewKeyEvent { it.key in launchNavigationKeys }
                else Modifier
                Box(inputGuard) { content() }
            }
        }
        if (!finished && (motion || !ready)) {
            val blockTouches = if (preparingPosters) Modifier.pointerInput(Unit) {
                awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } }
            } else Modifier
            Box(Modifier.fillMaxSize().clipToBounds().then(blockTouches).graphicsLayer { alpha = opacity.value }
                .testTag("coldLaunch").clearAndSetSemantics {
                    if (!ready) {
                        contentDescription = "正在打开口袋片源"
                        progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
                    }
                }) {
                LaunchFilmStrip(motion)
            }
        }
    }
}
