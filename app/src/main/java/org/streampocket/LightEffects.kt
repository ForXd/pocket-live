// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import android.animation.ValueAnimator
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/** Only the visible pill compresses. The 48dp target and the horizontal pager stay stationary. */
@Composable
internal fun SpotlightButton(modifier: Modifier, onClick: () -> Unit, content: @Composable RowScope.() -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focus by source.collectIsFocusedAsState()
    var touchX by remember { mutableFloatStateOf(.5f) }
    var down by remember { mutableStateOf(false) }
    var tap by remember { mutableIntStateOf(0) }
    val pressure = animateFloatAsState(if (down) 1f else 0f, tween(if (down) 95 else 140), label = "shufflePress")
    val release = remember(tap) { Animatable(if (tap == 0) 1f else 0f) }
    LaunchedEffect(release) {
        if (release.value < 1f) release.animateTo(1f, tween(430, easing = LinearEasing))
    }
    Box(modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
        .pointerInput(Unit) {
            // Observe only. Clickable owns activation and a cancelled drag never emits a wave.
            awaitEachGesture {
                val first = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                down = true
                touchX = (first.position.x / size.width).coerceIn(.16f, .84f)
                try {
                    while (true) {
                        val change = awaitPointerEvent(PointerEventPass.Final).changes.firstOrNull { it.id == first.id } ?: break
                        if (!change.pressed || (change.isConsumed && change.position != change.previousPosition)) break
                        touchX = (change.position.x / size.width).coerceIn(.16f, .84f)
                    }
                } finally { down = false }
            }
        }
        .clickable(source, indication = null, role = Role.Button) {
            if (ValueAnimator.areAnimatorsEnabled()) tap++
            onClick()
        }, contentAlignment = Alignment.Center
    ) {
        Row(Modifier.graphicsLayer {
            val t = release.value
            val bounce = if (t < .35f) t / .35f else (1f - t) / .65f
            scaleX = 1f - .065f * pressure.value + .027f * bounce * bounce
            scaleY = scaleX
        }.drawWithCache {
            val r = minOf(32.dp.toPx(), size.width * .6f)
            fun bloom(tint: Color) = Brush.radialGradient(
                0f to Color(0xffeef4ff), .32f to tint.copy(alpha = .67f),
                .72f to tint.copy(alpha = .14f), 1f to Color.Transparent, center = Offset.Zero, radius = r
            )
            val ice = bloom(Color(0xffacccff))
            val lilac = bloom(Color(0xffc4baff))
            onDrawBehind {
                val t = release.value
                val hold = pressure.value
                if (hold == 0f && t >= 1f) return@onDrawBehind
                val x = touchX * size.width
                val travel = LinearOutSlowInEasing.transform(t)
                val fade = (1f - t) * (1f - t)
                val y = size.height - 2.dp.toPx()
                translate(x, y) {
                    scale(1f + .33f * travel, .52f, Offset.Zero) {
                        drawCircle(ice, r, Offset.Zero, alpha = maxOf(.6f * hold, .79f * fade))
                    }
                }
                if (t < 1f) {
                    val wave = minOf(t * 5f, (1f - t) * 1.3f, 1f) * .82f
                    for (side in 0..1) {
                        val edge = size.width * if (side == 0) .09f else .91f
                        translate(x + (edge - x) * travel, y - 5.dp.toPx() * travel * travel) {
                            scale(.8f, .36f + .18f * travel, Offset.Zero) {
                                drawCircle(if (side == 0) ice else lilac, r, Offset.Zero, alpha = wave)
                            }
                        }
                    }
                }
            }
        }.background(if (focus) Color(0xe0454545) else Color(0xc7101014), CircleShape)
            .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
            content = content)
    }
}
