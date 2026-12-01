// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import android.animation.ValueAnimator
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp

/** The ready screen receives input even while the last pixels of the launch poster fade away. */
@Composable internal fun ColdLaunch(loading: Boolean, content: @Composable () -> Unit) {
    val motion = ValueAnimator.areAnimatorsEnabled()
    var finished by remember { mutableStateOf(false) }
    val opacity = remember { Animatable(1f) }
    LaunchedEffect(loading) {
        if (!loading) {
            if (motion) opacity.animateTo(0f, tween(320, easing=FastOutLinearInEasing))
            finished = true
        }
    }
    Box(Modifier.fillMaxSize()) {
        if (!loading) content()
        if (!finished && (motion || loading)) {
            val reveal = remember { Animatable(if (motion) 0f else 1f) }
            LaunchedEffect(motion) {
                if (motion) reveal.animateTo(1f, tween(300)) else reveal.snapTo(1f)
            }
            val glow = if (motion && loading) {
                rememberInfiniteTransition(label="projector").animateFloat(
                    initialValue=0f, targetValue=1f,
                    animationSpec=infiniteRepeatable(tween(1900), RepeatMode.Reverse), label="light")
            } else null
            val landscape = painterResource(R.drawable.launch_landscape)
            val stage = colorResource(R.color.launch_stage)
            Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = opacity.value }.testTag("coldLaunch")
                .clearAndSetSemantics {
                    if (loading) {
                        contentDescription = "正在打开口袋片源"
                        progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
                    }
                }) {
                val progress = reveal.value
                val width = minOf(size.width * .94f, size.height * 1.62f, 920.dp.toPx())
                // The same 176 × 78 frame sits at the center of the platform's 288 × 288 artwork.
                val frameWidth = lerp(minOf(176.dp.toPx(), width), width, progress)
                val frameHeight = frameWidth * (78f / 176f)
                val square = frameWidth * (288f / 176f)
                val initialMask = if (Build.VERSION.SDK_INT >= 31) .32f else .62f
                val halfOpening = frameWidth * .5f * (1f - initialMask * (1f - progress))
                drawRect(stage)
                val light = glow?.value ?: 0f
                drawRect(Brush.radialGradient(
                    listOf(Color(0xff38454b), Color(0xff222b30), stage),
                    center=Offset(size.width * (.48f + .04f * light), center.y),
                    radius=minOf(size.maxDimension, width * (1.13f + .08f * light))))
                clipRect(left=center.x-halfOpening, right=center.x+halfOpening,
                    top=center.y-frameHeight/2, bottom=center.y+frameHeight/2) {
                    translate(center.x-square/2, center.y-square/2) {
                        with(landscape) { draw(Size(square, square)) }
                    }
                }
            }
        }
    }
}
