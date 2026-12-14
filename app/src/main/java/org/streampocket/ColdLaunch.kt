// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import android.animation.ValueAnimator
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.core.view.WindowCompat
import kotlinx.coroutines.delay

// A slow feed or image host must not keep local history, subscriptions or search out of reach.
private const val NETWORK_GRACE_MS = 1_600L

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

/** The destination receives input as soon as it is ready, including during the wave reveal. */
@Composable internal fun ColdLaunch(
    loading: Boolean,
    enabled: Boolean = true,
    waitingForFeed: Boolean = false,
    waitForPosters: Boolean = false,
    content: @Composable () -> Unit
) {
    val motion = ValueAnimator.areAnimatorsEnabled()
    // Once the first destination is available, retries and navigation belong to that page.
    var handedOff by rememberSaveable { mutableStateOf(!enabled) }
    val posters = remember { FirstViewportPosters() }
    var graceExpired by remember { mutableStateOf(false) }
    if (!handedOff && !loading) {
        // One deadline across both phases. Composing the first grid must not reset it.
        LaunchedEffect(Unit) {
            delay(NETWORK_GRACE_MS)
            graceExpired = true
        }
    }
    val canShowPage = !loading && (graceExpired || !waitingForFeed)
    val preparingPosters = !handedOff && canShowPage && !graceExpired && waitForPosters && !posters.ready
    val ready = handedOff || (canShowPage && !preparingPosters)
    var finished by remember { mutableStateOf(handedOff) }
    var reveal by remember { mutableFloatStateOf(0f) }
    // Day mode also starts on a dark stage. Switch the system icons as each edge is uncovered.
    if (!finished && !LocalPocketDark.current) {
        val window = LocalActivity.current?.window
        val bottomVisible by remember { derivedStateOf { reveal > .26f } }
        val topVisible by remember { derivedStateOf { reveal > .91f } }
        if (window != null) {
            val bars = remember(window) { WindowCompat.getInsetsController(window, window.decorView) }
            SideEffect {
                bars.isAppearanceLightNavigationBars = bottomVisible
                bars.isAppearanceLightStatusBars = topVisible
            }
            DisposableEffect(bars) {
                onDispose {
                    bars.isAppearanceLightNavigationBars = true
                    bars.isAppearanceLightStatusBars = true
                }
            }
        }
    }
    LaunchedEffect(ready, motion) {
        if (ready && !finished) {
            handedOff = true
            if (motion) {
                // Absorb a late first grid frame without skipping the whole reveal. Cap total
                // drift as well, so a slow renderer cannot keep stretching the transition.
                val duration = 500_000_000.0 * (coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f)
                val start = withFrameNanos { it }
                var last = start
                var elapsed = 0.0
                while (elapsed < duration) {
                    withFrameNanos { now ->
                        elapsed = maxOf(elapsed + (now - last).coerceIn(0L, 48_000_000L), now - start - duration * .36)
                        last = now
                        reveal = FastOutSlowInEasing.transform((elapsed / duration).toFloat().coerceAtMost(1f))
                    }
                }
            }
            finished = true
        }
    }
    Box(Modifier.fillMaxSize()) {
        if (handedOff || canShowPage) {
            // Lay out the real grid beneath the wave so its own image requests supply the first frame.
            CompositionLocalProvider(LocalFirstViewportPosters provides posters.takeIf { preparingPosters }) {
                val inputGuard = if (preparingPosters) Modifier
                    .clearAndSetSemantics {}
                    .onPreviewKeyEvent { it.key in launchNavigationKeys }
                else Modifier
                val lens = if (motion && !finished) Modifier.waveRefraction { reveal } else Modifier
                Box(inputGuard.then(lens)) { content() }
            }
        }
        if (!finished && (motion || !ready)) {
            val blockTouches = if (preparingPosters) Modifier.pointerInput(Unit) {
                awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } }
            } else Modifier
            Box(Modifier.fillMaxSize().clipToBounds().then(blockTouches)
                .testTag("coldLaunch").clearAndSetSemantics {
                    if (!ready) {
                        contentDescription = "正在打开口袋片源"
                        progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
                    }
                }) {
                LaunchWave(motion) { reveal }
            }
        }
    }
}
