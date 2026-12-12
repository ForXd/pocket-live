// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride

private val playbackSpeeds = listOf(.5f, .75f, 1f, 1.25f, 1.5f, 2f)

@androidx.annotation.OptIn(markerClass=[androidx.media3.common.util.UnstableApi::class])
@Composable internal fun QuickSpeedControl(view: GesturePlayerView, fullscreen: Boolean) {
    val speed = view.quickSpeed ?: return
    var expanded by remember(view, fullscreen) { mutableStateOf(false) }
    if (expanded && fullscreen) DisposableEffect(view) {
        // Keep Media3's anchor in place until selection or dismissal, then restart its own timeout.
        val timeout = view.controllerShowTimeoutMs
        view.controllerShowTimeoutMs = 0
        onDispose { view.controllerShowTimeoutMs = timeout }
    }
    val colors = MaterialTheme.colorScheme
    Box {
        TextButton(onClick = { expanded = true }, contentPadding = PaddingValues(0.dp),
            modifier = Modifier.heightIn(min = IconTarget).testTag("quickPlayerSpeed")
                .semantics { contentDescription = "切换倍速，当前 ${formatBoost(speed)}" }) {
            val ink = if (fullscreen) Color.White else colors.onSecondaryContainer
            val fill = if (fullscreen) Color.Black.copy(alpha = .65f) else colors.secondaryContainer
            val arrow = animateFloatAsState(if (expanded) 180f else 0f, tween(160), label = "speedMenu")
            Row(Modifier.background(fill, MaterialTheme.shapes.medium).padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(formatBoost(speed), style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                    color = ink, maxLines = 1)
                Icon(painterResource(R.drawable.ic_chevron_down), null,
                    Modifier.size(14.dp).graphicsLayer { rotationZ = arrow.value }, tint = ink)
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false },
            shape = MaterialTheme.shapes.large, containerColor = colors.surfaceContainerHigh) {
            playbackSpeeds.forEach { value ->
                DropdownMenuItem(
                    text = { Text(formatBoost(value), color = if (speed == value) colors.primary else colors.onSurface) },
                    trailingIcon = { if (speed == value) Icon(painterResource(R.drawable.ic_check), null, tint = colors.primary) },
                    modifier = Modifier.heightIn(min = IconTarget).testTag("quickSpeed:$value").semantics { selected = speed == value },
                    onClick = { expanded = false; view.chooseSpeed(value) }
                )
            }
        }
    }
}

/** Replaces Media3's opaque popup while retaining speed, audio and subtitle selection. */
@androidx.annotation.OptIn(markerClass=[androidx.media3.common.util.UnstableApi::class])
@Composable internal fun PlaybackTrackSettings(player:Player?, live:Boolean,chooseSpeed:(Float)->Unit) {
    if(player==null) return
    var revision by remember(player) { mutableIntStateOf(0) }
    DisposableEffect(player) {
        val listener=object:Player.Listener { override fun onEvents(player:Player,events:Player.Events) { revision++ } }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    val speed=remember(player,revision) { player.playbackParameters.speed }
    if (player.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH) && (!live || (player.isCurrentMediaItemLive && player.isCurrentMediaItemSeekable))) {
        Text("播放速度",style=MaterialTheme.typography.titleSmall)
        FlowRow(maxItemsInEachRow=3,horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            playbackSpeeds.forEach { value ->
                ContentFilterChip(selected=speed==value,onClick={chooseSpeed(value)},modifier=Modifier.weight(1f).testTag("speed:$value")) { Text(formatBoost(value)) }
            }
        }
    }
    val tracks=remember(player,revision) { player.currentTracks.groups }
    listOf(C.TRACK_TYPE_AUDIO to "音轨",C.TRACK_TYPE_TEXT to "字幕").forEach { (type,title) ->
        val groups=tracks.filter { it.type==type }
        val formats = groups.flatMap { group -> (0 until group.length).filter { group.isTrackSupported(it) }.map { group.getTrackFormat(it) } }
        if (type == C.TRACK_TYPE_AUDIO && formats.size == 1) {
            val format = formats.single()
            Text("音轨 · " + (format.label ?: format.language?.takeUnless { it=="und" } ?: "默认"), style=MaterialTheme.typography.bodyMedium)
            return@forEach
        }
        if(formats.isNotEmpty()) {
            Text(title,style=MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                val params=player.trackSelectionParameters
                ContentFilterChip(selected=if(type==C.TRACK_TYPE_TEXT) type in params.disabledTrackTypes else groups.none { params.overrides.containsKey(it.mediaTrackGroup) },onClick={
                    player.trackSelectionParameters=params.buildUpon().clearOverridesOfType(type).setTrackTypeDisabled(type,type==C.TRACK_TYPE_TEXT).build()
                }) { Text(if(type==C.TRACK_TYPE_TEXT) "关闭" else "自动") }
                groups.forEachIndexed { groupIndex,group ->
                    for(index in 0 until group.length) if(group.isTrackSupported(index)) {
                        val format=group.getTrackFormat(index)
                        ContentFilterChip(selected=group.isTrackSelected(index) && params.overrides.containsKey(group.mediaTrackGroup),onClick={
                            player.trackSelectionParameters=player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(type,false).setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup,index)).build()
                        }) { Text(format.label?.takeIf { it.isNotBlank() } ?: format.language?.takeIf { it.isNotBlank() && it!="und" } ?: "$title ${groupIndex+1}-${index+1}") }
                    }
                }
            }
        }
    }
}
