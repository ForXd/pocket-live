// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import android.view.WindowManager
import android.content.pm.ActivityInfo
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import kotlinx.coroutines.launch
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.semantics.*
import kotlin.math.abs
import androidx.compose.ui.platform.testTag
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.isVisible
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay

internal data class PlayerUiState(
    val detail:Detail?, val detailLoading:Boolean, val detailError:String?,
    val alternativeSession:String?, val alternatives:List<PlaybackAlternative>, val alternativesLoading:Boolean,
    val alternativesError:String?, val smoothPlayback:Boolean, val saved:Saved,
    val relatedVideos:List<Video>, val relatedLoading:Boolean, val relatedError:String?,
    val probes:Map<String,ProbeStatus>, val probeResolutions:Map<String,String>, val directPlayback:Boolean,
    val channels: List<Video>
)
internal fun UiState.playerUiState()=PlayerUiState(detail,detailLoading,detailError,alternativeSession,alternatives,
    alternativesLoading,alternativesError,smoothPlayback,saved,relatedVideos,relatedLoading,relatedError,probes,probeResolutions,directPlayback,
    if (liveSourceKey != null && liveSourceKey == playback?.video?.source?.key) liveChannels else emptyList())

@androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun PlaybackScreen(playback: Playback, model: AppModel,state:PlayerUiState) {
    val context = LocalContext.current
    val activity = context as androidx.activity.ComponentActivity
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var pip by remember { mutableStateOf(activity.isInPictureInPictureMode) }
    DisposableEffect(activity, model, playback.sessionId) {
        fun updatePip(active: Boolean) {
            pip = active
            if (active) model.closeAlternatives(playback.sessionId)
        }
        val listener = androidx.core.util.Consumer<androidx.core.app.PictureInPictureModeChangedInfo> { updatePip(it.isInPictureInPictureMode) }
        updatePip(activity.isInPictureInPictureMode)
        activity.addOnPictureInPictureModeChangedListener(listener)
        onDispose { activity.removeOnPictureInPictureModeChangedListener(listener) }
    }

    var playerView by remember(playback.sessionId) { mutableStateOf<GesturePlayerView?>(null) }
    var controlsVisible by remember(playback.sessionId) { mutableStateOf(false) }
    var knownDuration by remember(playback.sessionId) { mutableLongStateOf(playback.duration) }
    val scrub=remember(playback.sessionId) { mutableStateOf<ScrubPreview?>(null) }
    val gestureHint = remember(playback.sessionId) { mutableStateOf<PlayerGestureHint?>(null) }
    var lockedSpeed by remember(playback.sessionId) { mutableStateOf<Float?>(null) }
    var episodesOpen by remember { mutableStateOf(false) }
    var optionsOpen by remember { mutableStateOf(false) }
    var filterSummary by remember(playback.sessionId) { mutableStateOf("") }
    var buffering by remember(playback.sessionId) { mutableStateOf(false) }
    var health by remember(playback.sessionId) { mutableStateOf(PlaybackHealth()) }
    var keepPosition by remember { mutableStateOf(true) }
    var error by remember(playback.sessionId) { mutableStateOf<String?>(null) }
    var requestFull by rememberSaveable { mutableStateOf(false) }
    var entryOrientation by rememberSaveable { mutableIntStateOf(activity.resources.configuration.orientation) }
    val orientation = LocalConfiguration.current.orientation
    var rotatingBack by rememberSaveable { mutableStateOf(false) }
    val full = requestFull || (rotatingBack && orientation != entryOrientation)
    fun exitFullscreen() {
        rotatingBack = true
        requestFull = false
    }
    LaunchedEffect(rotatingBack, orientation) {
        if (rotatingBack) {
            // An unlocked phone may remain landscape after restoring its orientation policy.
            if (orientation != entryOrientation) delay(600)
            rotatingBack = false
        }
    }
    val levels=remember(activity) { PlaybackLevels(activity) }
    DisposableEffect(full,pip,levels) {
        onDispose { levels.restoreBrightness() }
    }
    val originalOrientation = rememberSaveable { activity.requestedOrientation }
    // Configuration changes resize the existing player instead of releasing/recreating it.
    // Restore the caller's policy (including unlocked/tablet layouts), not a portrait lock.
    LaunchedEffect(requestFull, pip) {
        if(!pip) activity.requestedOrientation = if(requestFull) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else originalOrientation
    }
    DisposableEffect(activity) {
        onDispose {
            if(!activity.isChangingConfigurations) activity.requestedOrientation = originalOrientation
        }
    }
    val controller = remember(playback.sessionId) {
        PlaybackController(context.applicationContext,model.network,playback,
            checkpoint={ position,autoPlay -> model.checkpoint(playback,position,autoPlay,knownDuration) },
            intent={ model.playbackIntent(playback.sessionId,it) },
            playing={ if(it) activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) },
            failed={ error=it;model.playbackFailed(playback.sessionId) },cleanupFailed=model::message,
            videoSize={ width,height -> model.measuredQuality(playback.sessionId,width,height) },
            automaticAds=state.saved.adFilter,
            adPaths=if(state.saved.adFilter) state.saved.adRules[playback.video.source.key].orEmpty().toSet() else emptySet(),
            filterReport={filterSummary=it},health={health=it},smoothMode=state.smoothPlayback,durationChanged={knownDuration=it},
            recoveredDecoder = model.recoveredDecoder(playback),
            playbackConfirmed = { model.playbackConfirmed(playback.sessionId, it) },
            bufferingChanged={ waiting ->
                buffering=waiting
                // A seek can invalidate the previous queue before the next one-second sample.
                if (waiting && !health.buffering) health = PlaybackHealth(buffering = true)
                if (!waiting) health = PlaybackHealth(bufferedSeconds =
                    ((playerView?.player?.totalBufferedDuration ?: 0L) / 1000).coerceAtLeast(0))
            })
    }
    LaunchedEffect(controller,state.smoothPlayback) { controller.setSmoothMode(state.smoothPlayback) }
    fun showAlternatives() {
        if (activity.isInPictureInPictureMode || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        episodesOpen=false
        optionsOpen=false
        playerView?.cancelGestures(keepLockedSpeed=true)
        playerView?.hideController()
        controller.checkpointNow()
        model.openAlternatives(playback.sessionId)
    }
    LaunchedEffect(full,pip,playerView,playback.sessionId) {
        gestureHint.value=null
        playerView?.cancelGestures()
        playerView?.gesturesEnabled=!pip
        playerView?.verticalGesturesEnabled=full && !pip
        playerView?.beginVertical=levels::begin
        playerView?.adjustVertical=levels::adjust
        // A paused channel opens on a still frame. Keep the resume action discoverable.
        if (!pip && playback.video.source.kind == SourceKind.LIVE && !playback.autoPlay) playerView?.showController()
        else if(full || pip) playerView?.hideController()
    }
    val returningFromPlayer = !full && !pip && state.alternativeSession==null && !episodesOpen && !optionsOpen
    val motion=LocalCardReturn.current
    CardBackHandler(enabled=returningFromPlayer) { playerView?.cancelGestures();model.stopPlayback() }
    BackHandler(enabled=!returningFromPlayer) { playerView?.cancelGestures(keepLockedSpeed=state.alternativeSession!=null || episodesOpen || optionsOpen); if(state.alternativeSession!=null) model.closeAlternatives(playback.sessionId) else if(episodesOpen) episodesOpen=false else if(optionsOpen) optionsOpen=false else if(full) exitFullscreen() else model.stopPlayback() }
    val darkTheme=LocalPocketDark.current
    LaunchedEffect(full, pip,darkTheme) {
        val bars=WindowCompat.getInsetsController(activity.window,activity.window.decorView)
        bars.isAppearanceLightStatusBars=!(full || pip || darkTheme)
        bars.isAppearanceLightNavigationBars=!(full || pip || darkTheme)
        if(full && !pip) { bars.systemBarsBehavior=WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE; bars.hide(WindowInsetsCompat.Type.systemBars()) }
        else bars.show(WindowInsetsCompat.Type.systemBars())
    }
    DisposableEffect(activity,darkTheme) {
        val bars=WindowCompat.getInsetsController(activity.window,activity.window.decorView)
        onDispose { bars.show(WindowInsetsCompat.Type.systemBars());bars.isAppearanceLightStatusBars=!darkTheme;bars.isAppearanceLightNavigationBars=!darkTheme }
    }
    DisposableEffect(controller,lifecycle) {
        val observer=LifecycleEventObserver { _,event -> when(event) {
            Lifecycle.Event.ON_START -> controller.foreground()
            Lifecycle.Event.ON_STOP -> { model.pauseRelatedDiscovery();model.closeAlternatives(playback.sessionId);playerView?.cancelGestures();levels.restoreBrightness();controller.background() }
            else -> Unit
        } }
        lifecycle.addObserver(observer)
        if(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) controller.foreground()
        onDispose {
            lifecycle.removeObserver(observer)
            model.closeAlternatives(playback.sessionId)
            controller.close(activity.isChangingConfigurations)
        }
    }
    val windowSize = windowSizeDp()
    // Media3 needs room for both center transport and its bottom time/settings bar.
    // Keep those controls available at 320dp, instead of entering minimal mode at 180dp high.
    val inlineVideoHeight=(windowSize.width.value / (16f/9f)).coerceAtLeast(224f).coerceAtMost(windowSize.height.value * 0.42f).dp
    val matchingDetail=state.detail?.takeIf { it.video.source.key==playback.video.source.key && it.video.id==playback.video.id }
    val currentLine=remember(matchingDetail,playback.episode.url) { matchingDetail?.lines?.firstOrNull { line -> line.episodes.any { it.url==playback.episode.url } } }
    val isLive=playback.video.source.kind==SourceKind.LIVE
    val currentChannel = remember(state.channels, playback.video.id, isLive) {
        if (isLive) state.channels.indexOfFirst { it.id == playback.video.id }.takeIf { it >= 0 } else null
    }
    val channelIndex = if (state.channels.size > 1) currentChannel ?: -1 else -1
    fun tune(channel: Video) {
        episodesOpen = false
        if (channel.id == playback.video.id || channel.source.key != playback.video.source.key) return
        playerView?.cancelGestures()
        model.playLive(channel, autoPlay = playerView?.player?.playWhenReady ?: playback.autoPlay)
    }
    val hasEpisodes=currentLine!=null
    val previous=remember(state.detail,playback.sessionId,playback.episode) { adjacentEpisode(state.detail,playback,-1) }
    val next=remember(state.detail,playback.sessionId,playback.episode) { adjacentEpisode(state.detail,playback,1) }
    val slowBuffering by remember(playback.sessionId) { derivedStateOf { buffering && health.slow } }
    val openEpisodes={ controller.checkpointNow();playerView?.cancelGestures(keepLockedSpeed=true);playerView?.hideController();episodesOpen=true }
    val openOptions={ playerView?.cancelGestures(keepLockedSpeed=true);playerView?.hideController();optionsOpen=true }
    val leavePlayback={ playerView?.cancelGestures();motion.commit(model::stopPlayback) }
    val stepPrevious={ playerView?.cancelGestures();previous?.let { model.play(playback.video,it) };Unit }
    val stepNext={ playerView?.cancelGestures();next?.let { model.play(playback.video,it) };Unit }
    val supportsPip = activity.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)
    fun enterPip() {
        optionsOpen=false
        playerView?.cancelGestures()
        if(!supportsPip) { android.widget.Toast.makeText(activity,"设备不支持画中画",android.widget.Toast.LENGTH_SHORT).show();return }
        try {
            if(!activity.enterPictureInPictureMode(android.app.PictureInPictureParams.Builder().apply {
                val view=playerView
                val size=view?.player?.videoSize
                setAspectRatio(pictureInPictureAspect(size?.width ?: 0,size?.height ?: 0,size?.pixelWidthHeightRatio ?: 1f))
                val bounds=android.graphics.Rect()
                if(view?.videoSurfaceView?.getGlobalVisibleRect(bounds)==true) setSourceRectHint(bounds)
                // Home backgrounds playback. PiP is explicitly requested by the player button.
                if (android.os.Build.VERSION.SDK_INT >= 31) setAutoEnterEnabled(false)
            }.build())) android.widget.Toast.makeText(activity,"设备当前不允许画中画",android.widget.Toast.LENGTH_SHORT).show()
        } catch(_:IllegalStateException) { android.widget.Toast.makeText(activity,"设备当前不允许画中画",android.widget.Toast.LENGTH_SHORT).show() }
    }
    val density = LocalDensity.current
    val quickWidth = if(supportsPip) IconTarget * 2 + ActionGap else IconTarget
    val cutout = WindowInsets.displayCutout
    val horizontalInset = maxOf(cutout.getLeft(density, androidx.compose.ui.unit.LayoutDirection.Ltr),
        cutout.getRight(density, androidx.compose.ui.unit.LayoutDirection.Ltr))
    val fullscreenPadding = Modifier.windowInsetsPadding(cutout.only(WindowInsetsSides.Vertical))
        .padding(horizontal=with(density) { horizontalInset.toDp() })
    val usableWidth = windowSize.width - with(density) { (horizontalInset * 2).toDp() }
    val timestampWidth = 144.dp * density.fontScale.coerceAtLeast(1f)
    val speedWidth = 96.dp * density.fontScale.coerceAtLeast(1f)
    val pipWidth = if (supportsPip) IconTarget + ActionGap else 0.dp
    val showFullscreenSpeed = full && !isLive && usableWidth >= PageGutter * 2 + timestampWidth + speedWidth + pipWidth
    val fullscreenActions = pipWidth + if (showFullscreenSpeed) speedWidth else 0.dp
    val pair = LocalAccent.current.pair
    val darkControls = remember(pair) { pair.scheme(dark = true) }
    val transportAccent = pair.night.toArgb()
    val showFullscreenHeader=full && !pip && !episodesOpen && !optionsOpen && state.alternativeSession == null &&
        (controlsVisible || error!=null || slowBuffering)
    MaterialTheme(colorScheme=if(full || pip) darkControls else MaterialTheme.colorScheme) {
    if(optionsOpen && !pip) {
        FrostedDialog(onDismissRequest={optionsOpen=false},placement=if(full) GlassPlacement.SIDE else GlassPlacement.BOTTOM,immersive=full,tag="playbackOptions") {
            BackHandler { optionsOpen=false }
            Surface(shape=MaterialTheme.shapes.extraLarge,color=Color.Transparent) {
                Column(Modifier.fillMaxWidth().then(if(full) Modifier.fillMaxHeight() else Modifier.heightIn(max=(windowSize.height.value*.88f).dp)).padding(20.dp)) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Text("播放选项",Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
                        PocketClose({optionsOpen=false})
                    }
                    Column(Modifier.weight(1f,false).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                        PlaybackTrackSettings(playerView?.player,isLive || playerView?.player?.isCurrentMediaItemLive==true) { speed -> playerView?.chooseSpeed(speed) }
                        var showGestures by remember { mutableStateOf(false) }
                        GlassTextButton(onClick={showGestures=!showGestures}) { Text(if(showGestures) "收起手势说明" else "全屏手势说明") }
                        if(showGestures) Text(fullscreenGestureHelp(isLive || playerView?.player?.isCurrentMediaItemLive==true),
                            style=MaterialTheme.typography.bodyMedium)
                        SettingSwitch("流畅优先",if (isLive) "有多种清晰度时优先选择 720p 及以下" else "优先选择 720p 及以下。仅有一种清晰度时可尝试换源。",state.smoothPlayback,onCheckedChange=model::smoothPlayback)
                        BufferingLabel { health }
                        if(state.saved.adFilter) Text(filterSummary.ifBlank { "广告过滤已启用" }+" · 可在设置页关闭",style=MaterialTheme.typography.bodySmall)
                        if(!isLive && state.detailLoading) LoadingStatus("正在加载选集…")
                        else if(!isLive && !hasEpisodes) {
                            Text("选集暂不可用",style=MaterialTheme.typography.bodySmall)
                            GlassTextButton(onClick=model::retryPlaybackDetail) { Text("重试选集") }
                        }

                    }
                }
            }
        }
    }
    if(state.alternativeSession==playback.sessionId && !pip) {
        PlaybackSourcesSheet(playback, state.alternatives, state.alternativesLoading, state.alternativesError,
            full, keepPosition, { keepPosition = it }, { option ->
                controller.checkpointNow()
                model.chooseAlternative(option, keepPosition)
            }, ::showAlternatives, { model.closeAlternatives(playback.sessionId) })
    }
    if (episodesOpen && !pip && isLive) {
        PlayerChannels(state.channels, channelIndex, full, ::tune) { episodesOpen = false }
    }
    if(episodesOpen && !pip && !full && !isLive) {
        LaunchedEffect(episodesOpen) { playerView?.cancelGestures(keepLockedSpeed=true) }
        FrostedDialog(onDismissRequest={episodesOpen=false}) {
            BackHandler { episodesOpen=false }
            Surface(modifier=Modifier.widthIn(max=600.dp).fillMaxWidth(.94f),shape=MaterialTheme.shapes.extraLarge,color=Color.Transparent) {
                Column(Modifier.heightIn(max=(windowSize.height.value*.8f).dp).padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                            Text("选集",style=MaterialTheme.typography.titleLarge)
                            Text("正在播放 · ${playback.video.title}",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
                        }
                        PocketClose({episodesOpen=false})
                    }
                    PlayerCollectionBrowser(playback,matchingDetail,state,model,{playerView?.cancelGestures(keepLockedSpeed=true);episodesOpen=false},Modifier.weight(1f,false))
                }
            }
        }
    }
    val recovery = error ?: if (slowBuffering) "缓冲较慢" else null
    val infoScroll = rememberScrollState()
    LaunchedEffect(playback.sessionId) { infoScroll.scrollTo(0) }
    LaunchedEffect(recovery) {
        // A stalled stream must never put the recovery controls above the visible part of a scrolled page.
        if (recovery != null) infoScroll.scrollTo(0)
    }
    val sidePanelWidth = 340.dp
    val playbackInformation: @Composable (Boolean, Dp) -> Unit = { wide, width ->
        val colors = MaterialTheme.colorScheme
        Column(Modifier.fillMaxWidth().padding(PageGutter),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (recovery != null) {
                PlaybackNotice(recovery, error == null, playback.video.source.name, isLive,
                    code = playerView?.player?.playerError?.errorCode, retry = { error = null; controller.retry() },
                    alternatives = ::showAlternatives)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(ActionGap)) {
                if (isLive) ChannelBadge(currentChannel?.plus(1))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(playback.video.title, style = MaterialTheme.typography.headlineSmall,
                        maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                    val caption = if (isLive) playback.video.typeName.ifBlank { "直播频道" }
                        else listOfNotNull(playback.episode.name.takeUnless { it == playback.video.title },
                            currentLine?.episodes?.size?.takeIf { it > 1 }?.let { "共 ${it} 集" }).joinToString(" · ")
                    if (caption.isNotBlank()) Text(caption, style = MaterialTheme.typography.titleSmall,
                        color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (!isLive) playerView?.let { QuickSpeedControl(it, fullscreen = false) }
            }
            if (channelIndex >= 0 || (!isLive && currentLine != null)) {
                PlaybackSteps(
                    available = width - PageGutter * 2, live = isLive, open = openEpisodes,
                    previous = if (isLive) state.channels.getOrNull(channelIndex - 1)?.let { channel -> { tune(channel) } }
                        else stepPrevious.takeIf { previous != null },
                    next = if (isLive) state.channels.getOrNull(channelIndex + 1)?.let { channel -> { tune(channel) } }
                        else stepNext.takeIf { next != null }
                )
                if (!isLive && !wide && currentLine != null && currentLine.episodes.size > 3) {
                    InlineEpisodes(currentLine.episodes, playback, state.saved.history) { episode ->
                        playerView?.cancelGestures()
                        model.play(playback.video, episode)
                    }
                }
            }
            PlayerSourceCard(playback, currentLine?.name, state.smoothPlayback, model::smoothPlayback,
                readHealth = { health }, canSwitch = !isLive && recovery == null, onSwitch = ::showAlternatives,
                failed = error != null)
            if (!isLive && state.detailLoading) LoadingStatus("正在加载选集…")
            else if (!isLive && !hasEpisodes) {
                Text(state.detailError?.let { "选集暂不可用：$it" } ?: "当前集不在可用线路中，选集暂不可用",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                GlassTextButton(onClick = model::retryPlaybackDetail) { Text("重试选集") }
            }
        }
    }
    MaterialTheme(colorScheme=if(full || pip) darkControls else MaterialTheme.colorScheme) {
    CompositionLocalProvider(LocalContentColor provides if(full || pip) Color.White else MaterialTheme.colorScheme.onSurface) {
    Box(Modifier.fillMaxSize().background(if(full || pip) Color.Black else MaterialTheme.colorScheme.surface).testTag("playbackSurface")) {
        BoxWithConstraints(Modifier.fillMaxSize().then(if(full || pip) Modifier else Modifier.safeDrawingPadding())) {
        val wide=maxWidth>=840.dp && maxHeight>=480.dp && !full && !pip
        // Reserve space for two hour-long timestamps at the user's text scale.
        val separateActions = !wide && !full && !pip &&
            maxWidth < PageGutter + quickWidth + ActionGap + IconTarget + 120.dp * density.fontScale
        Row(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxHeight()) {
            if(!full && !pip) {
                BackHeading("播放",if(state.directPlayback) "返回列表" else if(isLive) "返回频道" else "返回选集",leavePlayback) {
                    GlassIconButton(onClick=openOptions,modifier=Modifier.size(48.dp)) { Icon(painterResource(R.drawable.ic_more),"更多播放选项") }
                }
            }
            Box((if(full || pip || wide) Modifier.weight(1f).fillMaxWidth() else Modifier.fillMaxWidth().height(inlineVideoHeight + if(separateActions) IconTarget else 0.dp)).background(Color.Black).testTag("videoViewport")) {
            AndroidView(
                factory={ GesturePlayerView.inflateForCompose(it).apply {
                    setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                    resizeMode=AspectRatioFrameLayout.RESIZE_MODE_FIT
                }},
                update={
                    controller.attach(it)
                    it.setTransportAccent(transportAccent)
                    it.liveSource=isLive
                    it.bindGestureHints(gestureHint, levels) { lockedSpeed=it }
                    it.onScrub={ preview -> if(preview!=null) gestureHint.value=null; scrub.value=preview }
                    it.seekRelative=controller::seekRelative
                    // AndroidView may survive an episode change: rebind the listener to
                    // this session's Compose state, just like the seek/feedback callbacks.
                    it.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility -> controlsVisible=visibility==android.view.View.VISIBLE })
                    controlsVisible=it.findViewById<android.view.View>(androidx.media3.ui.R.id.exo_controller).isVisible
                    it.setControlGeometry(full && !pip, horizontalInset,
                        with(density) { when { pip || separateActions -> 0; full -> fullscreenActions.roundToPx(); else -> (PageGutter + quickWidth + ActionGap).roundToPx() } })
                    it.setFullscreenControlShading(showFullscreenHeader,full && !pip && controlsVisible && !episodesOpen)
                    it.findViewById<android.view.View>(androidx.media3.ui.R.id.exo_settings)?.visibility = android.view.View.GONE
                    playerView=it;it.useController=!pip
                },
                onReset=null,onRelease={it.cancelGestures();controller.detach(it);if(playerView===it) playerView=null},
                modifier=Modifier.fillMaxSize().padding(bottom=if(separateActions) IconTarget else 0.dp)
            )
            if(buffering && error==null && (pip || !slowBuffering)) Box(Modifier.matchParentSize().padding(bottom=if(separateActions) IconTarget else 0.dp),contentAlignment=Alignment.Center) {
                PocketLoading(Modifier.background(Color.Black.copy(alpha = .68f), MaterialTheme.shapes.extraLarge).padding(10.dp), color = NightColors.primary)
            }
            if(!pip && controlsVisible && (!full || supportsPip || showFullscreenSpeed) && !episodesOpen) {
                Row(Modifier.align(Alignment.BottomEnd).then(if(full) fullscreenPadding.padding(end=PageGutter-IconFaceInset) else Modifier.padding(end=PageGutter)),
                    horizontalArrangement=Arrangement.spacedBy(ActionGap),verticalAlignment=Alignment.CenterVertically) {
                    val colors=IconButtonDefaults.filledTonalIconButtonColors(containerColor=Color.Transparent,contentColor=Color.White)
                    if (showFullscreenSpeed) playerView?.let { QuickSpeedControl(it, fullscreen = true) }
                    if(supportsPip) GlassIconButton(onClick=::enterPip,colors=colors) {
                        Icon(painterResource(R.drawable.ic_pip),"进入画中画")
                    }
                    if(!full) GlassIconButton(modifier=Modifier.testTag("fullscreenToggle"),accent=true,colors=colors,
                        onClick={playerView?.cancelGestures();entryOrientation=orientation;rotatingBack=false;requestFull=true}) {
                        Icon(painterResource(R.drawable.ic_fullscreen_enter),"横屏全屏")
                    }
                }
            }
            if(full && !pip) ScrubIndicator(scrub,Modifier.align(Alignment.Center))
            if(full && !pip && lockedSpeed!=null && !episodesOpen && !optionsOpen && state.alternativeSession==null) {
                val top=if(showFullscreenHeader && (windowSize.width<760.dp || density.fontScale>1.3f) && !isLive) 110.dp else if(showFullscreenHeader) 58.dp else 8.dp
                val label=formatBoost(lockedSpeed!!)
                Box(Modifier.align(Alignment.TopEnd).then(fullscreenPadding).padding(top=top,end=PageGutter)
                    .sizeIn(minWidth=48.dp,minHeight=48.dp).clickable(role=Role.Button) { playerView?.unlockSpeed() }
                    .semantics { contentDescription="已锁定 $label，恢复原倍速" }.testTag("lockedSpeed"),
                    contentAlignment=Alignment.Center) {
                    Row(Modifier.background(NightColors.primary, MaterialTheme.shapes.large).padding(horizontal=10.dp,vertical=6.dp),
                        verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                        Icon(painterResource(R.drawable.ic_locked), null, Modifier.size(15.dp), tint=NightColors.onPrimary)
                        Text(label, color=NightColors.onPrimary, style=MaterialTheme.typography.labelLarge)
                    }
                }
            }
            if(!pip && !episodesOpen && !optionsOpen && state.alternativeSession==null)
                GestureHintOverlay(gestureHint,fullscreenPadding)
            }
            if(!full && !pip && !wide) {
                Column(Modifier.weight(1f).verticalScroll(infoScroll)) { playbackInformation(false, this@BoxWithConstraints.maxWidth) }
            }
        }
        if(wide) {
            Surface(Modifier.width(sidePanelWidth).fillMaxHeight().testTag("playerSidePanel"),color=MaterialTheme.colorScheme.surfaceContainerLow) {
                Column {
                    Column(Modifier.weight(1f).verticalScroll(infoScroll)) { playbackInformation(true, sidePanelWidth) }
                    if(!isLive) HorizontalDivider(Modifier.padding(horizontal=PageGutter),color=MaterialTheme.colorScheme.outlineVariant)
                    if(!isLive) Column(Modifier.weight(1f).padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                        Text("本线路选集",style=MaterialTheme.typography.titleMedium)
                        PlayerCollectionBrowser(playback,matchingDetail,state,model,{playerView?.cancelGestures(keepLockedSpeed=true);episodesOpen=false},Modifier.weight(1f))
                    }
                }
            }
        }
        }
        }

        if(full && episodesOpen && !pip && !isLive) FrostedSidePanel(onDismiss={episodesOpen=false}) {
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                    Text("选集",style=MaterialTheme.typography.titleLarge)
                    Text("正在播放 · ${playback.video.title}",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
                PocketClose({episodesOpen=false})
            }
            PlayerCollectionBrowser(playback,matchingDetail,state,model,{playerView?.cancelGestures(keepLockedSpeed=true);episodesOpen=false},Modifier.weight(1f))
        }
        if(showFullscreenHeader) {
            val oneRow = usableWidth >= 760.dp && density.fontScale <= 1.3f
            FullscreenHeader(
                title = fullscreenPlaybackTitle(playback.video.title, playback.episode.name, isLive),
                singleRow = oneRow,
                onExit = { playerView?.cancelGestures(); exitFullscreen() },
                onOptions = openOptions,
                modifier = Modifier.align(Alignment.TopCenter).then(fullscreenPadding),
            ) {
                if (channelIndex >= 0) TextButton(onClick = openEpisodes, modifier = Modifier.heightIn(min = IconTarget)) {
                    Text("换台", color = NightColors.primary)
                } else if (!isLive) FullscreenEpisodeActions(
                    compact = !oneRow,
                    hasPrevious = previous != null,
                    hasNext = next != null,
                    hasEpisodes = hasEpisodes,
                    showSources = playback.video.source.kind == SourceKind.VOD && error == null && !slowBuffering,
                    onPrevious = stepPrevious,
                    onNext = stepNext,
                    onEpisodes = openEpisodes,
                    onSources = ::showAlternatives,
                )
            }
        }
        // Recovery must remain reachable even with hidden controls or no initialized player.
        if(full && !pip && !optionsOpen && !episodesOpen && state.alternativeSession == null) {
            recovery?.let { problem ->
                PlaybackNotice(problem, error==null, playback.video.source.name, isLive,
                    code=playerView?.player?.playerError?.errorCode,retry={error=null;controller.retry()}, alternatives=::showAlternatives,
                    modifier=Modifier.align(Alignment.BottomCenter).then(fullscreenPadding)
                        .padding(start=PageGutter,end=PageGutter,bottom=76.dp).heightIn(max=windowSize.height*.55f))
            }
        }
    }
    }
}
}

}

internal fun videoDisplayAspect(width:Int,height:Int,pixelRatio:Float):Float {
    if(width<=0 || height<=0 || !pixelRatio.isFinite() || pixelRatio<=0f) return 16f/9f
    return width.toFloat()/height*pixelRatio
}

internal fun pictureInPictureAspect(width:Int,height:Int,pixelRatio:Float):android.util.Rational {
    val aspect=videoDisplayAspect(width,height,pixelRatio)
    // Android accepts ratios from 1:2.39 through 2.39:1. The common 4:3, 16:9
    // and 9:16 formats can all be represented exactly with this denominator.
    return when {
        aspect<=100f/239f -> android.util.Rational(100,239)
        aspect>=2.39f -> android.util.Rational(239,100)
        else -> android.util.Rational(kotlin.math.round(aspect*90_000).toInt(),90_000)
    }
}

/** Keep previous and next paired, even at the largest accessibility text size. */
@Composable private fun PlaybackSteps(
    available: Dp, live: Boolean, open: () -> Unit, previous: (() -> Unit)?, next: (() -> Unit)?
) {
    val canStep = live || previous != null || next != null
    val font = MaterialTheme.typography.labelLarge.fontSize
    val em = with(LocalDensity.current) { font.toDp() }
    val slot = (available - ActionGap * 2) / 3
    val textWidth = em * (if (live) 3 else 4) + 20.dp
    val stacked = canStep && slot < textWidth
    val showIcons = (if (stacked) (available - ActionGap) / 2 else slot) >= em * 3 + 44.dp
    val picker: @Composable (Modifier) -> Unit = { modifier ->
        GlassButton(onClick = open, modifier = modifier,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 12.dp),
            colors = accentActionColors()) {
            if (!canStep || stacked || slot >= textWidth + 24.dp) {
                Icon(painterResource(if (live) R.drawable.ic_live else R.drawable.ic_episodes), null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
            }
            Text(if (live) "换台" else "全部选集")
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(ActionGap)) {
        if (!canStep) picker(Modifier)
        else {
            if (stacked) picker(Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ActionGap)) {
                PlaybackStep(if (live) "上一台" else "上一集", if (showIcons) R.drawable.ic_previous else null,
                    previous != null, previous ?: {}, Modifier.weight(1f))
                if (!stacked) picker(Modifier.weight(1f))
                PlaybackStep(if (live) "下一台" else "下一集", if (showIcons) R.drawable.ic_next else null,
                    next != null, next ?: {}, Modifier.weight(1f))
            }
        }
    }
}

@Composable private fun PlaybackStep(label: String, icon: Int?, enabled: Boolean, action: () -> Unit, modifier: Modifier) {
    GlassButton(onClick=action, enabled=enabled, modifier=modifier, shape=MaterialTheme.shapes.medium,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 12.dp)) {
        if (icon == R.drawable.ic_previous) {
            Icon(painterResource(icon), null, Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
        }
        Text(label)
        if (icon == R.drawable.ic_next) {
            Spacer(Modifier.width(4.dp))
            Icon(painterResource(icon), null, Modifier.size(18.dp))
        }
    }
}

/** The playlist already in memory owns channel order. Opening the picker never reloads it. */
@Composable private fun PlayerChannels(
    channels: List<Video>, current: Int, full: Boolean, tune: (Video) -> Unit, close: () -> Unit
) {
    val height = if (full) Modifier.fillMaxHeight() else Modifier.heightIn(max = windowSizeDp().height * .8f)
    FrostedDialog(close, placement = if (full) GlassPlacement.SIDE else GlassPlacement.BOTTOM,
        immersive = full, tag = "playerChannels") {
        Column(Modifier.fillMaxWidth().then(height).padding(horizontal = PageGutter, vertical = 12.dp)) {
            SheetHeading("频道 · ${channels.size}", close)
            val list = rememberLazyListState(initialFirstVisibleItemIndex = current.coerceAtLeast(0))
            LazyColumn(state = list, modifier = Modifier.weight(1f, fill = full)) {
                items(channels.size) { i ->
                    val channel = channels[i]
                    val active = i == current
                    val colors = MaterialTheme.colorScheme
                    Surface(onClick = { tune(channel) }, shape = MaterialTheme.shapes.medium,
                        color = if (active) colors.surfaceContainer else Color.Transparent,
                        border = if (active) BorderStroke(1.dp, colors.tertiary) else null,
                        contentColor = colors.onSurface,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("playerChannel:$i")
                            .semantics { selected = active }) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            ChannelBadge(i + 1)
                            Column(Modifier.weight(1f)) {
                                Text(channel.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                if (channel.typeName.isNotBlank()) Text(channel.typeName, style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (active) Icon(painterResource(R.drawable.ic_live), null, Modifier.size(22.dp), tint = colors.tertiary)
                        }
                    }
                }
            }
        }
    }
}

/** Browse the complete line without seeking or replacing the active session until a tap. */
@Composable private fun InlineEpisodes(
    episodes: List<Episode>, playback: Playback, history: List<History>, select: (Episode) -> Unit
) {
    val index = remember(episodes, playback.episode.url) { episodes.indexOfFirst { it.url == playback.episode.url } }
    if (index < 0) return
    val progress = remember(playback.video.source.key, playback.video.id, history) { episodeProgress(playback.video, history) }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = index)
    LaunchedEffect(episodes, index) { list.requestScrollToItem(index) }
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(ActionGap)) {
        LazyRow(state = list, horizontalArrangement = Arrangement.spacedBy(ActionGap),
            modifier = Modifier.weight(1f).testTag("inlineEpisodeStrip").drawWithCache {
                val edge = 14.dp.toPx()
                val clear = colors.surface.copy(alpha = 0f)
                val left = Brush.horizontalGradient(listOf(colors.surface, clear), endX = edge)
                val right = Brush.horizontalGradient(listOf(clear, colors.surface), startX = size.width - edge)
                val rtl = layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl
                onDrawWithContent {
                    drawContent()
                    if (list.canScrollBackward) drawRect(if (rtl) right else left)
                    if (list.canScrollForward) drawRect(if (rtl) left else right)
                }
            }) {
            items(episodes.size) { i ->
                val episode = episodes[i]
                val active = i == index
                val fraction = progress[episode.url]?.let(::watchFraction)
                Surface(onClick = { if (!active) select(episode) },
                    shape = MaterialTheme.shapes.medium,
                    color = if (active) colors.primaryContainer else colors.surfaceContainer,
                    contentColor = if (active) colors.onPrimaryContainer else colors.onSurface,
                    border = if (active) BorderStroke(1.dp, colors.tertiary) else null,
                    modifier = Modifier.widthIn(min = 64.dp, max = 148.dp).heightIn(min = IconTarget)
                        .testTag("inlineEpisode:$i").semantics {
                            selected = active
                            if (active) stateDescription = "当前集"
                            else if (fraction != null && fraction > 0f) stateDescription = watchDescription(fraction)
                        }) {
                    Row(Modifier.drawBehind {
                        if (fraction != null && fraction > 0 && !active) {
                            val y = size.height - 2.dp.toPx()
                            drawLine(colors.tertiary, Offset(0f, y), Offset(size.width * fraction, y), 3.dp.toPx(), StrokeCap.Round)
                        }
                    }.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)) {
                        if (active) Icon(painterResource(R.drawable.ic_play), null, Modifier.size(14.dp), tint = colors.tertiary)
                        Text(episode.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        GlassIconButton(accent = true, onClick = { list.requestScrollToItem(index) }, modifier = Modifier.testTag("inlineEpisodeLocate"),
            colors = accentButtonColors()) {
            Icon(painterResource(R.drawable.ic_locate), "定位当前集 · ${episodes[index].name}")
        }
    }
}

@Composable private fun PlayerSourceCard(
    playback: Playback, line: String?, smooth: Boolean, changeSmooth: (Boolean) -> Unit,
    readHealth: () -> PlaybackHealth, canSwitch: Boolean, onSwitch: () -> Unit, failed: Boolean
) {
    val colors = MaterialTheme.colorScheme
    val source = playback.video.source
    val quality = playback.episode.quality.takeUnless { it.evidence == QualityEvidence.UNKNOWN }?.label
    val metadata = listOfNotNull(line?.takeUnless { it.isBlank() || it == source.name }, quality).joinToString(" · ")
    Surface(shape = MaterialTheme.shapes.extraLarge, color = colors.surfaceContainerLow,
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = .55f))) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = IconTarget), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(ActionGap)) {
                if (LocalDensity.current.fontScale <= 1.3f) {
                    Icon(painterResource(R.drawable.ic_library), null, Modifier.size(24.dp), tint = colors.onSurfaceVariant)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(source.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (metadata.isNotBlank()) Text(metadata, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (canSwitch) GlassButton(onClick = onSwitch,
                    colors = ButtonDefaults.filledTonalButtonColors(containerColor = colors.primaryContainer,
                        contentColor = colors.onPrimaryContainer)) {
                    if (LocalDensity.current.fontScale <= 1.12f) {
                        Icon(painterResource(R.drawable.ic_switch_source), null, Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text("换源")
                }
            }
            ContentDivider()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(ActionGap)) {
                Column(Modifier.weight(1f)) {
                    if (failed) Text("播放中断", style = MaterialTheme.typography.bodySmall, color = colors.error)
                    else BufferingLabel(meter = true, readHealth = readHealth)
                }
                Row(Modifier.heightIn(min = IconTarget).testTag("quickSmooth")
                    .toggleable(value = smooth, role = Role.Switch, onValueChange = changeSmooth)
                    .semantics { contentDescription = "流畅优先，优先选择 720p 及以下画质" },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(ActionGap)) {
                    Text("流畅优先", Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.labelLarge)
                    PocketSwitch(smooth)
                }
            }
        }
    }
}

/** Presentation only; selection delegates to the existing session owner. */
@Composable internal fun PlaybackEpisodeGrid(episodes:List<Episode>,currentUrl:String,select:(Episode)->Unit,history:Map<String,Playback>,modifier:Modifier=Modifier) {
    val playingIndex=remember(episodes,currentUrl) { episodes.indexOfFirst { it.url==currentUrl } }
    val selected=playingIndex.coerceAtLeast(0)
    val pageSize = 50
    val currentRange = selected / pageSize
    var range by remember(episodes,currentUrl) { mutableIntStateOf(currentRange) }
    val start = range * pageSize
    val visible = remember(episodes, start) { episodes.subList(start, minOf(start + pageSize, episodes.size)) }
    val target = if (range == currentRange) selected - start else 0
    val grid = rememberLazyGridState(initialFirstVisibleItemIndex = target)
    val rangeList = rememberLazyListState(initialFirstVisibleItemIndex = range)
    // Opening the side panel can subcompose this grid during measure. Never force a
    // second synchronous layout from the first composition or on a channel change.
    LaunchedEffect(episodes, currentUrl, range) {
        if (visible.isNotEmpty()) grid.requestScrollToItem(target)
        if (episodes.size > pageSize) rangeList.requestScrollToItem(range)
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val shortPanel = maxHeight < 384.dp || LocalDensity.current.fontScale > 1.3f
        Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            if(episodes.size>pageSize) {
                val locate = {
                    if (range != currentRange) range = currentRange else grid.requestScrollToItem(target)
                }
                val currentLabel = if(playingIndex>=0) "定位当前集 · ${episodes[selected].name}" else "回到开头"
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(ActionGap),verticalAlignment=Alignment.CenterVertically) {
                    LazyRow(state=rangeList,horizontalArrangement=Arrangement.spacedBy(8.dp),modifier=Modifier.weight(1f).testTag("playbackEpisodeRanges")) {
                        items((episodes.size+pageSize-1)/pageSize) { index ->
                            ContentFilterChip(selected=index==range,onClick={range=index},modifier=Modifier.testTag("playbackRange:$index"),
                                label={Text("${index*pageSize+1}–${minOf((index+1)*pageSize,episodes.size)}")})
                        }
                    }
                    if(shortPanel) GlassIconButton(accent=true,onClick=locate,modifier=Modifier.testTag("playbackCurrent")) {
                        Icon(painterResource(R.drawable.ic_locate),currentLabel)
                    }
                }
                if (!shortPanel) GlassTextButton(onClick = locate, modifier = Modifier.testTag("playbackCurrent")) {
                    Icon(painterResource(R.drawable.ic_locate), null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(currentLabel)
                }
            }
            LazyVerticalGrid(columns=GridCells.Adaptive(if(LocalDensity.current.fontScale>1.3f) 144.dp else 100.dp),state=grid,
                modifier=Modifier.weight(1f,false).fillMaxWidth().testTag("playbackEpisodes"),verticalArrangement=Arrangement.spacedBy(8.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                itemsIndexed(visible,key={index,episode->"$index:${episode.url}"}) { _,episode ->
                    val playing=episode.url==currentUrl
                    EpisodeProgressButton(episode,history[episode.url],playing,{select(episode)},Modifier.fillMaxWidth().heightIn(min=52.dp))
                }
            }
        }
    }
}

/** Browsing another season/source is isolated from the active Media3 session until an episode is chosen. */
@Composable private fun PlayerCollectionBrowser(current:Playback,detail:Detail?,state:PlayerUiState,model:AppModel,close:()->Unit,modifier:Modifier=Modifier) {
    var chosen by remember(current.sessionId) { mutableStateOf(current.video) }
    var browsing by remember(current.sessionId) { mutableStateOf(detail) }
    var loading by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var lineIndex by remember(chosen) { mutableIntStateOf(if(chosen.probeKey()==current.video.probeKey()) detail?.lines?.indexOfFirst { line -> line.episodes.any { it.url==current.episode.url } }?.coerceAtLeast(0) ?: 0 else 0) }
    LaunchedEffect(current.video) { model.related(current.video) }
    LaunchedEffect(chosen,attempt,detail) {
        problem=null
        if(chosen.probeKey()==detail?.video?.probeKey()) { browsing=detail;loading=false }
        else {
            loading=true;browsing=null
            try { browsing=model.browseDetail(chosen) }
            catch(e:kotlinx.coroutines.TimeoutCancellationException) { problem="加载超时，请重试或选择其他来源" }
            catch(e:kotlinx.coroutines.CancellationException) { throw e }
            catch(e:Exception) { problem=safeError(e) }
            finally { loading=false }
        }
    }
    val shown=browsing
    val selectedLine=shown?.lines?.getOrNull(lineIndex)
    val entries=selectedLine?.episodes.orEmpty()
    val progress=remember(chosen,state.saved.history,current) { episodeProgress(chosen,state.saved.history).toMutableMap().apply { if(chosen.probeKey()==current.video.probeKey() && current.duration>0) put(current.episode.url,current) } }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val shortPanel=maxHeight<384.dp && LocalDensity.current.fontScale>1.3f
        Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            // Limit the source/season header's height so the episode grid always retains room.
            val browseLabel = "正在浏览 · ${chosen.title}" + (if(loading || problem!=null) "" else " · ${entries.size} 集")
            Column(Modifier.heightIn(max=if(shortPanel) 56.dp else if(LocalDensity.current.fontScale>1.3f) 104.dp else 160.dp).verticalScroll(rememberScrollState())) {
                CollectionControls(chosen,state,model,{chosen=it})
                if((shown?.lines?.size ?: 0)>1) LazyRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    items(shown!!.lines.size) { index -> ContentFilterChip(selected=index==lineIndex,onClick={lineIndex=index},label={Text(shown.lines[index].name)}) }
                }
                if(shortPanel) Text(browseLabel,style=MaterialTheme.typography.labelMedium)
            }
            if(!shortPanel) Text(browseLabel,style=MaterialTheme.typography.labelMedium,maxLines=2,overflow=TextOverflow.Ellipsis)
            when {
                loading -> LoadingStatus("正在加载 ${chosen.title}…")
                problem!=null -> { Text(problem!!,style=MaterialTheme.typography.bodySmall);TextButton(onClick={attempt++}) { Text("重试") } }
                entries.isEmpty() -> Text("当前来源暂无剧集，可选择其他来源",style=MaterialTheme.typography.bodySmall)
                else -> PlaybackEpisodeGrid(entries,current.episode.url,{episode -> shown?.let { if(it.video.probeKey()!=current.video.probeKey() || episode.url!=current.episode.url) model.playDetail(it,episode);close() }},progress,Modifier.weight(1f))
            }
        }
    }
}


/** The meter shows queued media, not network throughput. Only this leaf reads the 1 Hz sample. */
@Composable private fun BufferingLabel(meter: Boolean = false, readHealth: () -> PlaybackHealth) {
    val status = readHealth()
    val prefix = if (status.buffering) "正在缓冲 ·" else "已缓冲"
    Text("$prefix ${status.bufferedSeconds} 秒", style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (meter) {
        val colors = MaterialTheme.colorScheme
        val fraction = (status.bufferedSeconds * 1000f / PlaybackPolicy.MAX_BUFFER_MS).coerceIn(0f, 1f)
        val fill = remember(colors) { Brush.horizontalGradient(listOf(colors.primary, colors.secondary)) }
        Spacer(Modifier.padding(top = 5.dp).width(112.dp).height(4.dp).testTag("playerBufferMeter").drawBehind {
            val line = size.height
            val start = Offset(line / 2, line / 2)
            val width = (size.width - line).coerceAtLeast(0f)
            drawLine(colors.onSurface.copy(alpha = .14f), start, start.copy(x = start.x + width), line, StrokeCap.Round)
            if (fraction > 0f) drawLine(fill, start, start.copy(x = start.x + width * fraction), line, StrokeCap.Round)
        })
    }
}

// Each release starts a fresh timeout, even for two identical messages in succession.
internal class PlayerGestureHint(
    val text: String,
    val position: Alignment = Alignment.Center,
    val held: Boolean = false,
    val icon: Int? = null,
    val percent: Int? = null
)

@androidx.annotation.OptIn(markerClass=[androidx.media3.common.util.UnstableApi::class])
internal fun GesturePlayerView.bindGestureHints(
    state: MutableState<PlayerGestureHint?>, levels: PlaybackLevels? = null, onLock: (Float?) -> Unit
) {
    feedback = { message ->
        val icon = when (message) {
            "播放" -> R.drawable.ic_play
            "暂停" -> R.drawable.ic_pause
            "倍速已锁定" -> R.drawable.ic_locked
            else -> null
        }
        state.value = PlayerGestureHint(message, icon = icon)
    }
    onSpeedHint={ hint, locked ->
        state.value=if(hint.isEmpty()) null else PlayerGestureHint(hint, Alignment.TopCenter, held = true, icon = R.drawable.ic_speed)
        onLock(locked)
    }
    verticalFeedback={ left,message ->
        val position=if(left) androidx.compose.ui.AbsoluteAlignment.CenterLeft else androidx.compose.ui.AbsoluteAlignment.CenterRight
        val current=state.value
        if (current?.held != true || current.position != position || current.text != message) {
            val icon = when {
                left -> R.drawable.ic_brightness
                levels?.percent == 0 -> R.drawable.ic_mute
                else -> R.drawable.ic_volume
            }
            state.value = PlayerGestureHint(message, position, held = true, icon = icon, percent = levels?.percent)
        }
    }
    onVerticalEnd={ canceled ->
        val current=state.value
        state.value=if(canceled || current==null) null else PlayerGestureHint(current.text, current.position, icon = current.icon, percent = current.percent)
    }
}

@Composable internal fun BoxScope.GestureHintOverlay(state:MutableState<PlayerGestureHint?>,modifier:Modifier) {
    DisposableEffect(state) { onDispose { state.value=null } }
    val hint=state.value ?: return
    // Holding a level at its limit is still an active gesture. Only time out after release.
    val opacity=if(hint.held) null else remember(hint) { Animatable(1f) }
    if(opacity!=null) {
        val accessibility=LocalAccessibilityManager.current
        LaunchedEffect(hint) {
            delay(accessibility?.calculateRecommendedTimeoutMillis(1000,containsText=true) ?: 1000)
            if(android.animation.ValueAnimator.areAnimatorsEnabled()) opacity.animateTo(0f,tween(120))
            if(state.value===hint) state.value=null
        }
    }
    val inset=when(hint.position) {
        Alignment.TopCenter -> Modifier.padding(top=60.dp)
        Alignment.Center -> Modifier.offset(y=(-64).dp)
        else -> Modifier.padding(horizontal=PageGutter)
    }
    val announce=if(hint.text=="倍速已锁定" || hint.text=="已恢复原倍速") Modifier.semantics { liveRegion=LiveRegionMode.Polite } else Modifier
    Row(modifier.align(hint.position).then(inset).then(announce)
        .graphicsLayer { alpha = opacity?.value ?: 1f }
        .background(Color(0xD916171B), MaterialTheme.shapes.large).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        hint.icon?.let { Icon(painterResource(it), null, Modifier.size(21.dp), tint = Color.White) }
        val meter = hint.percent?.let { percent ->
            Modifier.widthIn(min = 84.dp).testTag("gestureLevel").drawBehind {
                val stroke = 3.dp.toPx()
                val start = Offset(stroke / 2, size.height - stroke / 2)
                val length = size.width - stroke
                drawLine(Color(0x54FFFFFF), start, start.copy(x = start.x + length), stroke, StrokeCap.Round)
                if (percent > 0) drawLine(Color.White, start, start.copy(x = start.x + length * percent / 100f),
                    stroke, StrokeCap.Round)
            }.padding(bottom = 8.dp)
        } ?: Modifier
        Text(hint.text, meter, color = Color.White, style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"))
    }
}

private data class ScrubTime(val position: Long, val duration: Long, val delta: Long, val returning: Boolean, val backwards: Boolean)

@Composable private fun ScrubIndicator(state: State<ScrubPreview?>, modifier: Modifier) {
    // Only the line needs sub-second updates. Don't format strings or lay out text on every MOVE.
    val clock by remember(state) { derivedStateOf {
        state.value?.let { ScrubTime(it.position / 1000, it.duration / 1000,
            abs(it.position - it.origin) / 1000, it.atOrigin, it.position < it.origin) }
    } }
    val preview = clock ?: return
    fun time(seconds: Long) = android.text.format.DateUtils.formatElapsedTime(seconds)
    Surface(modifier.padding(horizontal = 24.dp).width(280.dp).testTag("scrubPreview"),
        shape = MaterialTheme.shapes.extraLarge, color = Color(0xED16171B), contentColor = NightColors.onSurface) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val title = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(time(preview.position), style = title, color = NightColors.primary)
                Text(time(preview.duration), style = MaterialTheme.typography.labelMedium, color = NightColors.onSurfaceVariant)
            }
            LinearProgressIndicator(progress = {
                state.value?.let { it.position.toFloat() / it.duration.coerceAtLeast(1) } ?: 0f
            }, modifier = Modifier.fillMaxWidth(), color = LocalAccent.current.pair.night, trackColor = NightColors.outlineVariant,
                gapSize = 0.dp, drawStopIndicator = {})
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!preview.returning) Icon(painterResource(R.drawable.ic_speed), null,
                    Modifier.size(16.dp).graphicsLayer { scaleX = if (preview.backwards) -1f else 1f })
                Text(if (preview.returning) "松手取消" else (if (preview.backwards) "−" else "+") + time(preview.delta),
                    style = MaterialTheme.typography.labelLarge, color = Color.White)
            }
        }
    }
}

@Composable private fun PlaybackNotice(problem:String,buffering:Boolean,source:String,live:Boolean,code:Int?,
    retry:()->Unit,alternatives:()->Unit,modifier:Modifier=Modifier) {
    Surface(modifier.widthIn(max=480.dp).fillMaxWidth().heightIn(max=240.dp).testTag("playbackError"),
        shape=MaterialTheme.shapes.large,color=NightColors.surfaceContainerHigh.copy(alpha=.96f),contentColor=NightColors.onSurface,
        border=BorderStroke(1.dp, (if (buffering) NightColors.secondary else NightColors.error).copy(alpha=.36f))) {
        BoxWithConstraints(Modifier.verticalScroll(rememberScrollState()).padding(horizontal=16.dp,vertical=8.dp)) {
            val label:@Composable (Modifier)->Unit={ area ->
                Row(area,verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    if(buffering) PocketLoading(compact=true, color=NightColors.primary)
                    Column {
                        Text(problem,Modifier.semantics { liveRegion=LiveRegionMode.Polite },style=MaterialTheme.typography.titleSmall)
                        Text(source,style=MaterialTheme.typography.bodySmall,color=NightColors.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
                        if(code!=null && !buffering) {
                            var expanded by remember(problem,code) { mutableStateOf(false) }
                            TextButton(onClick={expanded=!expanded}) {
                                Text(if(expanded) "错误码 $code" else "错误详情",color=Color.White)
                            }
                        }
                    }
                }
            }
            val actions:@Composable ()->Unit={
                TextButton(onClick=retry,colors=ButtonDefaults.textButtonColors(contentColor=Color.White)) {
                    Text(if(buffering || live) "重新连接" else "重试播放")
                }
                if(!live) FilledTonalButton(onClick=alternatives,colors=ButtonDefaults.filledTonalButtonColors(
                    containerColor=NightColors.primary,contentColor=NightColors.onPrimary)) { Text("换源") }
            }
            if(maxWidth>=340.dp*LocalDensity.current.fontScale) {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) { label(Modifier.weight(1f));actions() }
            } else Column {
                label(Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End,verticalAlignment=Alignment.CenterVertically) { actions() }
            }
        }
    }
}
