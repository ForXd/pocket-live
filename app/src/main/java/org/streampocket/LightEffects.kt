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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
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
    val animate = ValueAnimator.areAnimatorsEnabled()
    val pressure = animateFloatAsState(if (animate && down) 1f else 0f, tween(if (down) 95 else 140), label = "shufflePress")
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
        }.background(if (focus) Color(0xe0454545) else Color(0xbc091018), CircleShape)
        .drawWithCache {
            val r = minOf(29.dp.toPx(), size.width * .47f)
            val h = size.height
            val w = size.width
            val bottom = h - 1.dp.toPx()
            val ice = Color(0xff7cc5ff)
            val lilac = Color(0xffbacbff)
            val pearl = Color(0xfffff4d8)
            val amber = Color(0xffffb26f)
            fun bloom(tint: Color) = Brush.radialGradient(
                0f to lerp(tint, Color.White, .55f), .17f to tint.copy(alpha = .81f),
                .53f to tint.copy(alpha = .32f), .79f to tint.copy(alpha = .09f),
                1f to tint.copy(alpha = 0f), center = Offset.Zero, radius = r
            )
            val core = bloom(pearl)
            val coolEdge = bloom(ice)
            val coolTrail = bloom(lilac)
            val warmEdge = bloom(amber)
            val line = Brush.horizontalGradient(
                .04f to ice.copy(alpha = 0f), .19f to ice, .34f to lilac, .50f to Color(0xffebffff),
                .65f to pearl, .82f to amber, .96f to amber.copy(alpha = 0f)
            )
            val arc = Path().apply {
                moveTo(.033f * w, .70f * h)
                cubicTo(.068f * w, .94f * h, .12f * w, bottom, .202f * w, bottom)
                lineTo(w * .798f, bottom)
                cubicTo(.88f * w, bottom, .932f * w, .94f * h, .967f * w, .70f * h)
            }
            val rim = Stroke(width = 1.15.dp.toPx())
            val ray = Brush.horizontalGradient(
                listOf(pearl.copy(alpha = 0f), Color(0xfff1ffff), pearl.copy(alpha = 0f)),
                startX = -r * .61f, endX = r * .61f
            )
            onDrawBehind {
                val t = release.value
                val hold = pressure.value
                if (!animate || (hold == 0f && t >= 1f)) return@onDrawBehind
                val x = touchX * w
                val travel = LinearOutSlowInEasing.transform(t)
                val fade = (1f - t) * (1f - t)
                val y = bottom - 1.dp.toPx()
                val hot = maxOf(.61f * hold, .8f * fade)
                translate(x, y) {
                    scale(.85f + .42f * travel, .37f, Offset.Zero) { drawCircle(core, r, Offset.Zero, alpha = hot) }
                    scale(.9f, .083f, Offset.Zero) { drawCircle(core, r, Offset.Zero, alpha = hot) }
                    drawLine(ray, Offset(-r * .61f, 0f), Offset(r * .61f, 0f), 1.dp.toPx(), alpha = hot)
                }
                if (t >= 1f) return@onDrawBehind
                val wave = minOf(t * 7f, (1f - t) * 1.55f, 1f)
                for (side in 0..1) {
                    val end = w * if (side == 0) .08f else .92f
                    val distance = (end - x) * travel
                    translate(x + distance, y - 4.dp.toPx() * travel * travel) {
                        val edge = if (side == 0) coolEdge else warmEdge
                        scale(.91f, .39f, Offset.Zero) { drawCircle(edge, r, Offset.Zero, alpha = wave * .83f) }
                        scale(.62f, .105f, Offset.Zero) { drawCircle(edge, r, Offset.Zero, alpha = wave) }
                    }
                    translate(x + distance * .52f, y) {
                        scale(.78f, .34f, Offset.Zero) {
                            drawCircle(if (side == 0) coolTrail else core, r, Offset.Zero, alpha = wave * .76f)
                        }
                    }
                }
                drawPath(arc, line, alpha = wave, style = rim)
            }
        }.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
            content = content)
    }
}
