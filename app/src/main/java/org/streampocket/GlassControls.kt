// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.compose.ui.res.painterResource
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.drawscope.translate
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterIsInstance
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.round

internal val PageGutter = 20.dp
internal val ActionGap = 8.dp
internal val IconTarget = 48.dp
internal val IconFace = 36.dp
internal val IconFaceInset = (IconTarget - IconFace) / 2

internal val LocalDockInset = androidx.compose.runtime.compositionLocalOf { 0.dp }

@Composable internal fun GlassTextButton(onClick:()->Unit,modifier:Modifier=Modifier,enabled:Boolean=true,
    shape:Shape=MaterialTheme.shapes.medium, colors:ButtonColors=ButtonDefaults.textButtonColors(),
    contentPadding:PaddingValues=ButtonDefaults.TextButtonContentPadding,content:@Composable RowScope.()->Unit) {
    TextButton(onClick=onClick,modifier=modifier.sizeIn(minWidth=48.dp,minHeight=48.dp),enabled=enabled,shape=shape,
        colors=colors,contentPadding=contentPadding,content=content)
}

/** Controls share the parent backdrop, using light translucent tint rather than opaque paint. */
@Composable internal fun glassFill(selected:Boolean=false)=MaterialTheme.colorScheme.primary.copy(alpha=if(MaterialTheme.colorScheme.surface.luminance()<.5f) { if(selected) .20f else .10f } else { if(selected) .12f else .04f })
@Composable internal fun GlassButton(onClick:()->Unit,modifier:Modifier=Modifier,enabled:Boolean=true,
    shape:Shape=MaterialTheme.shapes.medium,border:BorderStroke?=null,
    colors:ButtonColors=ButtonDefaults.filledTonalButtonColors(containerColor=MaterialTheme.colorScheme.surfaceContainerHigh,contentColor=MaterialTheme.colorScheme.onSurface),
    contentPadding:PaddingValues=PaddingValues(horizontal=16.dp,vertical=12.dp),content:@Composable RowScope.()->Unit) {
    val interactions = remember { MutableInteractionSource() }
    FilledTonalButton(onClick, modifier.heightIn(min = IconTarget), enabled, shape, colors,
        border = border, contentPadding = contentPadding, interactionSource = interactions) {
        // Keep the outer hit bounds fixed even for a full-width action.
        Row(Modifier.pressFeedback(interactions), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center, content = content)
    }
}
@Composable internal fun GlassIconButton(onClick:()->Unit,modifier:Modifier=Modifier,enabled:Boolean=true,
    shape:Shape=CircleShape,
    colors:IconButtonColors=IconButtonDefaults.iconButtonColors(contentColor=MaterialTheme.colorScheme.onSurface),
    border:BorderStroke?=null,accent:Boolean=false,content:@Composable ()->Unit) {
    val target = if (border == null) modifier else modifier.border(border, shape)
    val fill = if(enabled) colors.containerColor else colors.disabledContainerColor
    val interactions = remember { MutableInteractionSource() }
    val ink = if (enabled) colors.contentColor else colors.disabledContentColor
    Box(target.size(IconTarget).clickable(interactions, indication = null, enabled = enabled,
        role = androidx.compose.ui.semantics.Role.Button, onClick = onClick),
        contentAlignment = androidx.compose.ui.Alignment.Center) {
        androidx.compose.runtime.CompositionLocalProvider(LocalContentColor provides ink) {
            val face = if (enabled && accent && android.animation.ValueAnimator.areAnimatorsEnabled())
                Modifier.actionLight(interactions, fill, shape)
                    .background(if (interactions.collectIsFocusedAsState().value) ink.copy(alpha = .12f) else Color.Transparent, shape)
            else Modifier.compactFeedback(interactions, shape, fill, ink)
            Box(Modifier.size(IconFace).then(face),contentAlignment=androidx.compose.ui.Alignment.Center) {
                Box(Modifier.size(if (fill == Color.Transparent) 23.dp else 20.dp),propagateMinConstraints=true) { content() }
            }
        }
    }
}

/** Draw feedback on the inner face only. Its parent owns the full touch target. */
@Composable internal fun Modifier.compactFeedback(source: MutableInteractionSource, shape: Shape,
    fill: Color = Color.Transparent, ink: Color = MaterialTheme.colorScheme.onSurface): Modifier {
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    val hovered by source.collectIsHoveredAsState()
    val opacity by animateFloatAsState(when {
        pressed -> .16f
        focused -> .12f
        hovered -> .08f
        else -> 0f
    }, tween(if (pressed) 60 else 130), label = "compactFeedback")
    return pressScale(pressed).background(fill, shape).background(ink.copy(alpha = opacity), shape)
}

@Composable internal fun CompactAction(onClick: () -> Unit, modifier: Modifier, content: @Composable (MutableInteractionSource) -> Unit) {
    val source = remember { MutableInteractionSource() }
    Box(modifier.sizeIn(minWidth = IconTarget, minHeight = IconTarget)
        .clickable(source, indication = null, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick),
        contentAlignment = androidx.compose.ui.Alignment.Center) { content(source) }
}

/** The selector and neighbouring icon have the same visual height and a full touch target. */
@Composable internal fun FilterSelector(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    CompactAction(onClick, modifier) { interactions ->
        Row(Modifier.compactFeedback(interactions, MaterialTheme.shapes.medium, MaterialTheme.colorScheme.surfaceContainer)
            .heightIn(min=IconFace).padding(horizontal=12.dp,vertical=4.dp),
            horizontalArrangement=Arrangement.spacedBy(4.dp),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
            Text(text,Modifier.weight(1f,fill=false),maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.onSurface)
            Icon(painterResource(R.drawable.ic_chevron_down),null,Modifier.size(16.dp),tint=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Color supplements an explicit label, so availability is never conveyed by color alone. */
@Composable internal fun MediaProbeIndicator(status:ProbeStatus?,modifier:Modifier=Modifier,textModifier:Modifier=Modifier) {
    if(status==null || status==ProbeStatus.UNCHECKED) return
    val ready=status==ProbeStatus.READY
    val activeTint=MaterialTheme.colorScheme.tertiary
    val foreground=if(ready) activeTint else MaterialTheme.colorScheme.onSurfaceVariant
    Row(modifier.background(if(ready) activeTint.copy(alpha=.10f) else Color.Transparent,MaterialTheme.shapes.small).padding(horizontal=8.dp,vertical=4.dp),
        verticalAlignment=androidx.compose.ui.Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        if(ready) Box(Modifier.size(6.dp).background(activeTint,androidx.compose.foundation.shape.CircleShape))
        Text(status.label,textModifier,style=MaterialTheme.typography.labelMedium,color=foreground)
    }
}

// Scale a cached unit gradient to each indicator as it stretches.
@Composable private fun selectionLight(): Brush {
    val tint = accentIcon
    return remember(tint) {
        Brush.radialGradient(
            0f to tint.copy(alpha = .64f),
            .52f to tint.copy(alpha = .20f),
            1f to tint.copy(alpha = 0f),
            center = Offset.Zero, radius = 1f
        )
    }
}

private fun DrawScope.drawSelectionLight(light: Brush, alpha: Float, radiusX: Float, radiusY: Float) {
    if (alpha <= 0f) return
    withTransform({
        translate(center.x, center.y)
        scale(radiusX, radiusY, Offset.Zero)
    }) {
        drawCircle(light, radius = 1f, center = Offset.Zero, alpha = alpha)
    }
}

/** Local response for a few high-value actions. No animation while idle or after a cancelled drag. */
@Composable
private fun Modifier.actionLight(interactions: MutableInteractionSource, fill: Color, shape: Shape): Modifier {
    val light = selectionLight()
    val pressure = remember(interactions) { Animatable(0f) }
    val flash = remember(interactions) { Animatable(0f) }
    LaunchedEffect(interactions) {
        interactions.interactions.filterIsInstance<PressInteraction>().collectLatest { event ->
            when (event) {
                is PressInteraction.Press -> {
                    flash.snapTo(0f)
                    pressure.animateTo(1f, tween(90))
                }
                is PressInteraction.Release -> {
                    pressure.snapTo(0f)
                    flash.snapTo(1f)
                    flash.animateTo(0f, tween(290, easing = LinearOutSlowInEasing))
                }
                is PressInteraction.Cancel -> {
                    flash.snapTo(0f)
                    pressure.animateTo(0f, tween(100))
                }
            }
        }
    }
    return graphicsLayer {
        scaleX = 1f - pressure.value * .08f + flash.value * .045f
        scaleY = scaleX
    }.background(fill, shape).drawBehind {
        // Let a small crescent reach the lower rim, leaving the glyph itself neutral.
        val strength = maxOf(pressure.value * .68f, flash.value * .86f)
        if (strength > 0f) translate(0f, size.height * .41f) {
            drawSelectionLight(light, strength, 21.dp.toPx(), 10.dp.toPx())
        }
    }
}

@Composable internal fun DockDestinations(
    selectedIndex: Int,
    count: Int,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit
) {
    Box(modifier) {
        val target = selectedIndex.toFloat()
        val enabled = android.animation.ValueAnimator.areAnimatorsEnabled()
        val head = if (enabled) animateFloatAsState(target, spring(stiffness=1000f), label="dockLeadingEdge") else null
        val tail = if (enabled) animateFloatAsState(target, spring(stiffness=630f), label="dockTrailingEdge") else null
        val light = selectionLight()
        val mark = accentIcon
        // The two edges share a target. Their separation drives the light, including on reversals.
        androidx.compose.ui.layout.Layout(modifier = Modifier.matchParentSize(), content = {
            Spacer(Modifier.testTag("dockSelection")
                .drawBehind {
                    val separation = abs((head?.value ?: target) - (tail?.value ?: target))
                    // The solid glyph and label carry the settled state. The line only guides the eye in transit.
                    val height = 2.dp.toPx()
                    drawRoundRect(mark, Offset(center.x - 7.dp.toPx(), size.height - height),
                        Size(14.dp.toPx(), height), CornerRadius(height / 2), alpha = (separation * 9f).coerceAtMost(1f))
                    drawSelectionLight(light, (separation * 4f).coerceAtMost(.66f),
                        size.width / 2 + 10.dp.toPx(), size.height / 2 + 6.dp.toPx())
                })
        }) { children, constraints ->
            val cellWidth = constraints.maxWidth.toFloat() / count
            val face = IconFace.roundToPx().coerceAtMost(minOf(constraints.maxWidth, constraints.maxHeight))
            val indicator = children.single().measure(androidx.compose.ui.unit.Constraints.fixed(face, face))
            val sign = if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) -1f else 1f
            val limit = 8.dp.toPx()
            layout(constraints.maxWidth, constraints.maxHeight) {
                // Animate one layer. Neither the dock nor the indicator is remeasured as the edges move.
                indicator.placeRelativeWithLayer(0, 2.dp.roundToPx()) {
                    val leading = head?.value ?: target
                    val trailing = tail?.value ?: target
                    val lag = (cellWidth * (leading - trailing)).coerceIn(-limit, limit)
                    translationX = sign * (cellWidth * (leading + .5f) - face / 2f - lag / 2)
                    scaleX = 1f + abs(lag) / face.coerceAtLeast(1)
                }
            }
        }
        Row(Modifier.fillMaxWidth().selectableGroup(), content = content)
    }
}

private val dockIconArrival = keyframes<Float> {
    durationMillis = 320
    0.88f at 0 using FastOutSlowInEasing
    1.08f at 170 using LinearOutSlowInEasing
}

/** Compact phone destinations use a single named, selectable touch target. */
@Composable internal fun DockDestination(selected:Boolean,label:String,onClick:()->Unit,modifier:Modifier=Modifier,icon:@Composable ()->Unit) {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val focused by interactions.collectIsFocusedAsState()
    val enabled = android.animation.ValueAnimator.areAnimatorsEnabled()
    val opacity = animateFloatAsState(if (pressed) .65f else 1f,
        if (pressed || !enabled) snap() else tween(110),
        label = "dockPress")
    val iconScale = animateFloatAsState(if (selected) 1f else .88f,
        if (enabled && selected) dockIconArrival else snap(), label = "dockIconArrival")
    Column(modifier.heightIn(min=48.dp)
        .selectable(selected=selected,role=androidx.compose.ui.semantics.Role.Tab,onClick=onClick,
            interactionSource=interactions,indication=null)
        .semantics { contentDescription=label }.graphicsLayer { alpha = opacity.value }
        .padding(top=2.dp,bottom=3.dp),
        horizontalAlignment=androidx.compose.ui.Alignment.CenterHorizontally) {
        val tint=if(selected) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant
        androidx.compose.runtime.CompositionLocalProvider(LocalContentColor provides tint) {
            Box(Modifier.size(IconFace).graphicsLayer {
                val scale = if (selected && enabled) iconScale.value else 1f
                scaleX = scale
                scaleY = scale
                translationY = (1f - scale).coerceAtMost(0f) * 20.dp.toPx()
            },contentAlignment=androidx.compose.ui.Alignment.Center) {
                icon()
            }
            Text(label,style=MaterialTheme.typography.labelMedium,maxLines=1,
                textDecoration=if(focused) TextDecoration.Underline else null,
                modifier=Modifier.clearAndSetSemantics {})
        }
    }
}

/** A single accessible tab target for both icon and label. */
@Composable internal fun PocketNavigationItem(selected:Boolean,label:String,onClick:()->Unit,
    modifier:Modifier=Modifier,compact:Boolean=false,icon:@Composable ()->Unit) {
    val tint by androidx.compose.animation.animateColorAsState(
        if (selected) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec=tween(160), label="navigationSelection")
    val shape=androidx.compose.foundation.shape.RoundedCornerShape(22.dp)
    androidx.compose.runtime.CompositionLocalProvider(LocalContentColor provides tint) {
        Column(modifier.heightIn(min=if (compact) 48.dp else 64.dp)
            .clip(shape)
            .selectable(selected=selected,role=androidx.compose.ui.semantics.Role.Tab,onClick=onClick,
                interactionSource=androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication=androidx.compose.foundation.LocalIndication.current)
            .padding(horizontal=6.dp,vertical=8.dp),horizontalAlignment=androidx.compose.ui.Alignment.CenterHorizontally,
            verticalArrangement=Arrangement.spacedBy(4.dp,androidx.compose.ui.Alignment.CenterVertically)) {
            icon()
            Text(label,style=MaterialTheme.typography.labelMedium,fontWeight=if(selected) androidx.compose.ui.text.font.FontWeight.Bold else androidx.compose.ui.text.font.FontWeight.Normal,maxLines=1)
        }
    }
}

/** A single underline follows the active home tab. */
@Composable internal fun SlidingTabs(pagePosition:()->Float,count:Int,modifier:Modifier=Modifier,
    content:@Composable RowScope.()->Unit) {
    BoxWithConstraints(modifier) {
        val cell = maxWidth/count
        val enabled = android.animation.ValueAnimator.areAnimatorsEnabled()
        val light = selectionLight()
        val ink = accentIcon
        Box(Modifier.matchParentSize()) {
            Box(Modifier.align(androidx.compose.ui.Alignment.BottomStart)
                .offset { androidx.compose.ui.unit.IntOffset((cell*(pagePosition()+.25f)).roundToPx(),0) }
                .width(cell*.5f).height(3.dp).testTag("discoveryTabIndicator")
                .drawBehind {
                    val page = pagePosition()
                    val fraction = if (enabled) abs(page - round(page)) else 0f
                    val intensity = 4f * fraction * (1f - fraction)
                    val extension = size.width * .18f * intensity
                    drawSelectionLight(light, intensity, size.width + extension, 11.dp.toPx())
                    drawRoundRect(ink, Offset(-extension, 0f), Size(size.width + 2 * extension, size.height),
                        cornerRadius = CornerRadius(size.height / 2))
                })
        }
        Row(Modifier.fillMaxWidth().selectableGroup(),
            verticalAlignment=androidx.compose.ui.Alignment.CenterVertically,content=content)
    }
}


/** Static tinted surfaces stay inexpensive over the video and during list scrolling. */
@Composable internal fun Modifier.smokeGlass(shape: Shape, outlined: Boolean = true): Modifier {
    val dark = LocalPocketDark.current
    val top = if (dark) Color(0xff2c2e36) else Color.White
    val bottom = if (dark) Color(0xff1c1e24) else Color(0xfff1f3f8)
    val tint = androidx.compose.runtime.remember(top, bottom) { Brush.linearGradient(listOf(top, bottom)) }
    val surface = clip(shape).background(tint, shape)
    return if (outlined) surface.border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha=.34f), shape) else surface
}

@Composable internal fun PocketBack(onClick: () -> Unit, modifier: Modifier = Modifier, label: String = "返回", overVideo: Boolean = false) {
    GlassIconButton(onClick=onClick,modifier=modifier.then(if(overVideo) Modifier else Modifier.offset(x=-IconFaceInset)),colors=IconButtonDefaults.filledTonalIconButtonColors(
        containerColor=if(overVideo) Color.Black.copy(alpha=.50f) else Color.Transparent,
        contentColor=if(overVideo) Color.White else MaterialTheme.colorScheme.onSurface)) {
        Icon(painterResource(R.drawable.ic_back),label)
    }
}

@Composable internal fun PocketClose(onClick: () -> Unit) {
    GlassIconButton(onClick = onClick, shape = androidx.compose.foundation.shape.CircleShape,
        colors = IconButtonDefaults.iconButtonColors(containerColor = glassFill(),
            contentColor = MaterialTheme.colorScheme.onSurface)) {
        Icon(painterResource(R.drawable.ic_close), "关闭")
    }
}

@Composable internal fun SheetHeading(title:String, close:()->Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style=MaterialTheme.typography.titleLarge)
        PocketClose(close)
    }
}

@Composable internal fun PageHeading(title: String, inset: androidx.compose.ui.unit.Dp = PageGutter, actions: @Composable RowScope.() -> Unit = {}) {
    val height = if (windowSizeDp().height < 500.dp) IconTarget else 60.dp
    Row(Modifier.fillMaxWidth().heightIn(min=height).padding(horizontal=inset),
        horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
        Text(title,Modifier.weight(1f).testTag("pageHeading"),style=MaterialTheme.typography.headlineMedium, color=MaterialTheme.colorScheme.onSurface)
        actions()
    }
}

@Composable internal fun PocketSwitch(checked: Boolean) {
    val colors = MaterialTheme.colorScheme
    Switch(
        checked = checked,
        onCheckedChange = null,
        colors = SwitchDefaults.colors(
            checkedTrackColor = colors.tertiary,
            checkedThumbColor = colors.onTertiary,
            checkedBorderColor = Color.Transparent,
            uncheckedTrackColor = colors.surfaceVariant,
            uncheckedThumbColor = colors.outline,
            uncheckedBorderColor = colors.outline,
        ),
    )
}

@Composable internal fun BackHeading(title:String, backLabel:String, back:()->Unit,
    inset:androidx.compose.ui.unit.Dp=PageGutter, action:(@Composable ()->Unit)?=null) {
    Row(Modifier.fillMaxWidth().heightIn(min=60.dp).padding(horizontal=inset),
        verticalAlignment=androidx.compose.ui.Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(ActionGap)) {
        PocketBack(back,label=backLabel)
        Text(title,Modifier.weight(1f),style=MaterialTheme.typography.titleLarge,maxLines=2,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        if(action!=null) Box(Modifier.offset(x=IconFaceInset)) { action() }
    }
}

@Composable internal fun SearchHeader(back: (() -> Unit)? = null, backLabel: String = "返回", trailing: (@Composable () -> Unit)? = null, field: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min=64.dp).padding(horizontal=PageGutter),
        verticalAlignment=androidx.compose.ui.Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        if(back!=null) PocketBack(back, label=backLabel)
        Box(Modifier.weight(1f)) { field() }
        trailing?.invoke()
    }
}
