// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo

/** The ready screen receives input underneath the draw-only curtain throughout its fade. */
@Composable internal fun ColdLaunch(loading: Boolean, content: @Composable () -> Unit) {
    val motion = ValueAnimator.areAnimatorsEnabled()
    var finished by remember { mutableStateOf(false) }
    val opacity = remember { Animatable(1f) }
    LaunchedEffect(loading, motion) {
        if (!loading) {
            if (motion) opacity.animateTo(0f, tween(320, easing = FastOutLinearInEasing))
            finished = true
        }
    }
    Box(Modifier.fillMaxSize()) {
        if (!loading) content()
        if (!finished && (motion || loading)) {
            val movement = remember { Animatable(0f) }
            LaunchedEffect(motion) {
                if (motion) movement.animateTo(1f, tween(1550, easing = LinearOutSlowInEasing))
                else movement.snapTo(0f)
            }
            Box(Modifier.fillMaxSize().clipToBounds().graphicsLayer { alpha = opacity.value }
                .testTag("coldLaunch").clearAndSetSemantics {
                    if (loading) {
                        contentDescription = "正在打开口袋片源"
                        progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
                    }
                }) {
                SilverCurtain { movement.value }
            }
        }
    }
}
