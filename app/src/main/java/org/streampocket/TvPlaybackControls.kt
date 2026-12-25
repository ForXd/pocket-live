// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import android.text.format.DateUtils
import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import kotlinx.coroutines.delay

/** The transport keeps focus when it fades, so the first remote press still acts on the video. */
@Composable internal fun TvPlaybackControls(
    player: Player?, title: String, live: Boolean, full: Boolean, problem: String?,
    seek: (Long) -> String, retry: () -> Unit, episodes: (() -> Unit)?, sources: (() -> Unit)?,
    previous: (() -> Unit)?, next: (() -> Unit)?, options: () -> Unit, toggleFullscreen: () -> Unit
) {
    val transport = remember { FocusRequester() }
    val actions = remember { FocusRequester() }
    var moveToActions by remember { mutableStateOf(false) }
    var onTransport by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(true) }
    var interaction by remember { mutableIntStateOf(0) }
    var playing by remember(player) { mutableStateOf(player?.playWhenReady == true) }
    var ended by remember(player) { mutableStateOf(player?.playbackState == Player.STATE_ENDED) }
    var feedback by remember { mutableStateOf<String?>(null) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                playing = player.playWhenReady
                ended = player.playbackState == Player.STATE_ENDED
            }
        }
        player?.addListener(listener)
        onDispose { player?.removeListener(listener) }
    }
    LaunchedEffect(full) { transport.requestFocus() }
    LaunchedEffect(moveToActions) {
        if (moveToActions) {
            actions.requestFocus()
            moveToActions = false
        }
    }
    LaunchedEffect(interaction, playing, ended, problem, onTransport, full) {
        visible = true
        if (full && playing && !ended && problem == null && onTransport) {
            delay(5000)
            visible = false
        }
    }
    fun play() {
        if (ended) player?.seekToDefaultPosition()
        player?.play()
    }
    fun toggle() {
        when {
            problem != null -> retry()
            playing && !ended -> player?.pause()
            else -> play()
        }
    }
    val remote = Modifier.onPreviewKeyEvent { key ->
        val event = key.nativeKeyEvent
        val code = event.keyCode
        val down = event.action == KeyEvent.ACTION_DOWN
        val once = down && event.repeatCount == 0
        if (down) {
            interaction++
            feedback = null
        }
        when (code) {
            KeyEvent.KEYCODE_MEDIA_PLAY -> if (once) play()
            KeyEvent.KEYCODE_MEDIA_PAUSE -> if (once) player?.pause()
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> if (once) toggle()
            KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_CHANNEL_DOWN -> if (once) previous?.invoke()
            KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_CHANNEL_UP -> if (once) next?.invoke()
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                val left = code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_MEDIA_REWIND
                if (!onTransport && (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT))
                    return@onPreviewKeyEvent false
                if (live) {
                    if (once) (if (left) previous else next)?.invoke()
                } else if (down) feedback = seek(if (left) -10000L else 10000L)
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (!onTransport) return@onPreviewKeyEvent false
                if (once) {
                    visible = true
                    moveToActions = true
                }
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (onTransport && !full) return@onPreviewKeyEvent false
                if (once) transport.requestFocus()
            }
            else -> return@onPreviewKeyEvent false
        }
        true
    }
    val label = when {
        problem != null -> if (live) "重新连接" else "重试"
        ended -> "重播"
        playing -> "暂停"
        else -> "播放"
    }
    val shade = Brush.verticalGradient(
        0f to Color.Transparent, .32f to Color.Black.copy(alpha = .73f), 1f to Color.Black.copy(alpha = .94f)
    )
    Box(Modifier.fillMaxSize().then(remote), contentAlignment = Alignment.BottomCenter) {
        Column(Modifier.fillMaxWidth().then(if (visible) Modifier.background(shade)
            .padding(horizontal = if (full) 36.dp else 16.dp, vertical = if (full) 24.dp else 12.dp) else Modifier)) {
            if (visible) {
                if (full) Text(title, Modifier.padding(top = 32.dp), color = Color.White, style = MaterialTheme.typography.headlineMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (problem != null) Text(problem, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(8.dp))
            }
            Row(Modifier.then(if (visible) Modifier.fillMaxWidth().heightIn(min = 54.dp) else Modifier.size(1.dp))
                .focusRequester(transport).onFocusChanged { onTransport = it.isFocused }
                .clickable { interaction++; feedback = null; toggle() }.testTag("tvTransport")
                .then(if (visible) Modifier.padding(horizontal = 14.dp) else Modifier),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (visible) {
                    Icon(painterResource(if (problem != null || ended) R.drawable.ic_replay
                        else if (playing) R.drawable.ic_pause else R.drawable.ic_play), null, tint = Color.White)
                    Text(label, color = Color.White, style = MaterialTheme.typography.titleMedium)
                    if (!live) TvTimeline(player, interaction, Modifier.weight(1f))
                    else Spacer(Modifier.weight(1f))
                    if (full) Text(feedback ?: when {
                        !live -> "左右快退快进 10 秒"
                        next != null || previous != null -> "左右换台"
                        else -> "直播"
                    }, color = Color.White, style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (visible) {
                Spacer(Modifier.height(10.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier
                    .focusRequester(actions).testTag("tvActions")) {
                    if (full) {
                        if (episodes != null) item { TvAction(if (live) "换台" else "选集", episodes) }
                        if (sources != null) item { TvAction("换源", sources) }
                        if (previous != null) item { TvAction(if (live) "上一台" else "上一集", previous) }
                        if (next != null) item { TvAction(if (live) "下一台" else "下一集", next) }
                        item { TvAction("播放选项", options) }
                    }
                    item { TvAction(if (full) "退出全屏" else "进入全屏", toggleFullscreen) }
                }
            }
        }
    }
}

@Composable private fun TvAction(label: String, action: () -> Unit) {
    GlassButton(onClick = action, colors = sourceButtonColors()) { Text(label) }
}

@Composable private fun TvTimeline(player: Player?, interaction: Int, modifier: Modifier) {
    var position by remember(player) { mutableLongStateOf(0L) }
    var duration by remember(player) { mutableLongStateOf(0L) }
    LaunchedEffect(player, interaction) {
        if (player != null) while (true) {
            position = player.currentPosition.coerceAtLeast(0)
            duration = player.duration
            delay(500)
        }
    }
    Text(DateUtils.formatElapsedTime(position / 1000), color = Color.White)
    LinearProgressIndicator(progress = { if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f },
        modifier = modifier, color = MaterialTheme.colorScheme.tertiary, trackColor = Color.White.copy(alpha = .35f))
    Text(if (duration > 0) DateUtils.formatElapsedTime(duration / 1000) else "--:--", color = Color.White)
}
