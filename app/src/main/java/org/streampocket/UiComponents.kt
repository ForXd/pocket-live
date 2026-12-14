// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable fun QualityBadge(quality:VideoQuality,lastPlayback:Boolean=false,reserveLines:Int=1) {
    val reservedHeight=with(androidx.compose.ui.platform.LocalDensity.current) { MaterialTheme.typography.labelSmall.lineHeight.toDp()*2+8.sp.toDp() }+10.dp
    val badge:@Composable ()->Unit = {
        Surface(shape=RoundedCornerShape(8.dp),color=if(quality.evidence==QualityEvidence.MEASURED) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant) {
            Text((if(lastPlayback && quality.evidence==QualityEvidence.MEASURED) "最近播放 · " else "")+quality.label,Modifier.padding(horizontal=8.dp,vertical=5.dp).widthIn(max=176.dp),style=MaterialTheme.typography.labelSmall,maxLines=2,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
    }
    if(reserveLines>1) Box(Modifier.height(reservedHeight)) { badge() } else badge()
}
@Composable fun EmptyPanel(title:String,body:String,icon:Int) {
    Column(Modifier.fillMaxWidth().padding(horizontal=PageGutter,vertical=24.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(12.dp)) {
        val colors = MaterialTheme.colorScheme
        val accent = cinemaColors
        // A small stack of film cards. The two background cards need no layouts or image assets.
        Box(Modifier.size(96.dp, 64.dp).drawWithCache {
            val leaf = Size(41.dp.toPx(), 49.dp.toPx())
            val radius = CornerRadius(11.dp.toPx())
            onDrawBehind {
                for (side in -1..1 step 2) {
                    val pivot = center + Offset(side * 17.dp.toPx(), 2.dp.toPx())
                    rotate(14f * side, pivot) {
                        val ink = if (side < 0) accent.ice else accent.apricot
                        drawRoundRect(lerp(colors.surfaceContainerHigh, ink, .38f), pivot - Offset(leaf.width / 2, leaf.height / 2), leaf, radius)
                    }
                }
            }
        }, contentAlignment = Alignment.Center) {
            Box(Modifier.size(50.dp, 57.dp).background(
                Brush.linearGradient(listOf(colors.onSurface, colors.secondary)), MaterialTheme.shapes.large),
                contentAlignment = Alignment.Center) {
                Icon(painterResource(icon), null, Modifier.size(26.dp), tint = colors.surface)
            }
        }
        Text(title,style=MaterialTheme.typography.titleMedium,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
        Text(body,style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable fun SettingsGroup(title:String,summary:String,content:@Composable ColumnScope.()->Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val rotation by animateFloatAsState(if(expanded) 180f else 0f,tween(220),label="settingsChevron")
    ContentCard(Modifier.fillMaxWidth()) {
        GlassTextButton(onClick={expanded=!expanded},modifier=Modifier.fillMaxWidth().heightIn(min=64.dp),shape=MaterialTheme.shapes.large,contentPadding=PaddingValues(16.dp)) {
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                Text(title,style=MaterialTheme.typography.titleMedium,color=MaterialTheme.colorScheme.onSurface)
                Text(summary.replace(" · "," / "),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(painterResource(R.drawable.ic_chevron_down),if(expanded) "收起$title" else "展开$title",Modifier.graphicsLayer { rotationZ=rotation })
        }
        AnimatedVisibility(expanded,enter=expandVertically(tween(220))+fadeIn(tween(150)),exit=shrinkVertically(tween(180))+fadeOut(tween(100))) {
            Column(Modifier.padding(start=16.dp,end=16.dp,bottom=16.dp),verticalArrangement=Arrangement.spacedBy(12.dp),content=content)
        }
    }
}

@Composable fun SettingSwitch(title:String,description:String,checked:Boolean,onCheckedChange:(Boolean)->Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked,role=Role.Switch,onValueChange=onCheckedChange).padding(vertical=8.dp).heightIn(min=56.dp),
        horizontalArrangement=Arrangement.spacedBy(16.dp),verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
            Text(title,style=MaterialTheme.typography.bodyLarge)
            Text(description,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        PocketSwitch(checked)
    }
}

// Keep single-column controls within reach on tablets and in landscape.
internal val ListPageMaxWidth = 720.dp
internal fun Modifier.listPage(): Modifier =
    fillMaxWidth().wrapContentWidth().widthIn(max = ListPageMaxWidth).fillMaxSize()

internal val MediaCardInset = 12.dp
internal val ContentCardShape = RoundedCornerShape(22.dp)

/** Shared quiet surface for discovery, search and viewing history. */
@Composable fun ContentCard(modifier:Modifier=Modifier,onClick:(()->Unit)?=null,containerColor:androidx.compose.ui.graphics.Color=MaterialTheme.colorScheme.surfaceContainerLow,content:@Composable ColumnScope.()->Unit) {
    val colors=CardDefaults.cardColors(containerColor=containerColor)
    val elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    if(onClick==null) Card(modifier=modifier,shape=ContentCardShape,elevation=elevation,colors=colors,content=content)
    else {
        val interactions=remember { MutableInteractionSource() }
        Card(onClick=onClick,modifier=modifier.pressFeedback(interactions),interactionSource=interactions,shape=ContentCardShape,elevation=elevation,colors=colors,content=content)
    }
}
/** Settings destinations and subscription disclosure rows share one full-width touch target. */
@Composable internal fun PreferenceRow(
    title: String,
    summary: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    reveal: SwipeReveal? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: @Composable () -> Unit
) {
    val trailingSpace = 32.dp
    val lines = if (reveal == null) Modifier else Modifier.preserveSwipeLines(reveal, trailingSpace)
    Surface(onClick=onClick, modifier=modifier.fillMaxWidth(), color=androidx.compose.ui.graphics.Color.Transparent) {
        Row(
            Modifier.fillMaxWidth().heightIn(min=if (summary == null) 56.dp else 72.dp).padding(horizontal=16.dp,vertical=12.dp),
            verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(if (reveal == null) 12.dp else 0.dp)
        ) {
            // Decide from font scale, never from the shrinking width during a swipe.
            if (leading != null && androidx.compose.ui.platform.LocalDensity.current.fontScale <= 1.3f) {
                leading()
                if (reveal != null) Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                Text(title,lines,style=MaterialTheme.typography.titleMedium,maxLines=2,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                if (summary != null) Text(summary,lines,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant,
                    overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
            if (reveal == null) trailing()
            else Box(Modifier.swipeTrailing(reveal, trailingSpace)) { trailing() }
        }
    }
}

@Composable fun ContentDivider(modifier:Modifier=Modifier) {
    HorizontalDivider(modifier,color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.35f))
}

@Composable fun ContentFilterChip(selected:Boolean,onClick:()->Unit,modifier:Modifier=Modifier,reserveSelectionSpace:Boolean=true,label:@Composable ()->Unit) {
    val check = animateFloatAsState(if (selected) 1f else 0f, tween(145), label = "filterCheck")
    FilterChip(selected=selected,onClick=onClick,label=label,modifier=modifier.minimumInteractiveComponentSize(),shape=androidx.compose.foundation.shape.CircleShape,
        border=null,
        leadingIcon=if (selected || reserveSelectionSpace) { {
            if (selected) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(14.dp).graphicsLayer {
                alpha = check.value
                scaleX = .65f + .35f * check.value
                scaleY = scaleX
            }) else Spacer(Modifier.size(14.dp))
        } } else null,
        colors=FilterChipDefaults.filterChipColors(containerColor=androidx.compose.ui.graphics.Color.Transparent,
            labelColor=MaterialTheme.colorScheme.onSurfaceVariant,selectedContainerColor=MaterialTheme.colorScheme.primaryContainer,
            selectedLabelColor=MaterialTheme.colorScheme.onPrimaryContainer,selectedLeadingIconColor=MaterialTheme.colorScheme.primary))
}

/** Shared filled search surface used by home and history, without a decorative outline. */
@Composable internal fun contentSearchColors()=TextFieldDefaults.colors(
    focusedContainerColor=MaterialTheme.colorScheme.surfaceContainer,
    unfocusedContainerColor=MaterialTheme.colorScheme.surfaceContainer,
    focusedIndicatorColor=androidx.compose.ui.graphics.Color.Transparent,
    unfocusedIndicatorColor=androidx.compose.ui.graphics.Color.Transparent)

/** One search field geometry and keyboard contract; callers supply their own action. */
@Composable internal fun ContentSearchField(value:String,onValueChange:(String)->Unit,placeholder:String,
    onSearch:()->Unit,modifier:Modifier=Modifier,showSearchIcon:Boolean=true,trailingIcon:@Composable ()->Unit) {
    val interactions=remember { MutableInteractionSource() }
    val focused by interactions.collectIsFocusedAsState()
    androidx.compose.foundation.text.BasicTextField(value=value,onValueChange=onValueChange,modifier=modifier,
        singleLine=true,interactionSource=interactions,
        textStyle=MaterialTheme.typography.bodyMedium.copy(color=MaterialTheme.colorScheme.onSurface),
        cursorBrush=androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions=androidx.compose.foundation.text.KeyboardOptions(imeAction=androidx.compose.ui.text.input.ImeAction.Search),
        keyboardActions=androidx.compose.foundation.text.KeyboardActions(onSearch={onSearch()}),
        decorationBox={input ->
            Surface(shape=MaterialTheme.shapes.extraLarge,shadowElevation=0.dp,color=MaterialTheme.colorScheme.surfaceContainerLow,
                border=androidx.compose.foundation.BorderStroke(1.dp,if(focused) MaterialTheme.colorScheme.primary.copy(alpha=.75f) else MaterialTheme.colorScheme.outlineVariant)) {
                Row(Modifier.fillMaxWidth().heightIn(min=52.dp).padding(start=16.dp,end=4.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    if (showSearchIcon) {
                        val focus = animateFloatAsState(if (focused) 1f else 0f, tween(205), label = "searchFocus")
                        Icon(painterResource(R.drawable.ic_search), null, Modifier.size(20.dp).graphicsLayer {
                            val lift = 4 * focus.value * (1 - focus.value)
                            scaleX = 1f + lift * .12f
                            scaleY = scaleX
                            rotationZ = -12f * lift
                        }, tint = if (focused) cinemaColors.apricot else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Box(Modifier.weight(1f).padding(vertical=12.dp)) {
                        if(value.isEmpty()) Text(placeholder,style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        input()
                    }

                    trailingIcon()
                }
            }
        })
}

/** Current activity window in dp, including when Android resizes a split-screen window. */
@Composable internal fun windowSizeDp(): androidx.compose.ui.unit.DpSize {
    val pixels = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
    return with(androidx.compose.ui.platform.LocalDensity.current) {
        androidx.compose.ui.unit.DpSize(pixels.width.toDp(), pixels.height.toDp())
    }
}
