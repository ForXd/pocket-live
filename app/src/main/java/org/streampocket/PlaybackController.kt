// SPDX-License-Identifier: AGPL-3.0-or-later
// Modified 2026-10-24: one owner for player, view binding and sampling job.
package org.streampocket

import androidx.core.net.toUri

import android.content.Context
import androidx.media3.common.*
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.*
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.*

/** All methods and callbacks are main-thread confined. No Activity is stored here. */
@androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
class PlaybackController(
    private val context: Context,
    private val network: Network,
    private val session: Playback,
    private val checkpoint: (Long, Boolean) -> Unit,
    private val intent: (Boolean) -> Unit,
    private val playing: (Boolean) -> Unit,
    private val failed: (String) -> Unit,
    private val cleanupFailed: (String) -> Unit,
    private val videoSize: (Int,Int) -> Unit = { _,_ -> },
    private val automaticAds:Boolean = false,
    private val adPaths:Set<String> = emptySet(),
    private val filterReport:(String)->Unit = {},
    private val health:(PlaybackHealth)->Unit = {},
    private var smoothMode:Boolean = false,
    private val durationChanged:(Long)->Unit = {},
    private val recoveredDecoder: RecoveredVideoDecoder? = null,
    private val playbackConfirmed: (RecoveredVideoDecoder?) -> Unit = {},
    private val bufferingChanged:(Boolean)->Unit = {},
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var mediaCalls:MediaCallOwner?=null
    private var lookAhead:HlsLookAhead?=null
    private var sample: Job? = null
    private var recovery: Job? = null
    private var preparation: Job? = null
    private var player: ExoPlayer? = null
    private var view: PlayerView? = null
    private var listener: Player.Listener? = null
    private var outputObserver:PlaybackOutputObserver?=null
    private var liveMedia = session.video.source.kind == SourceKind.LIVE
    private var position = resumePosition(liveMedia,session.position)
    @Volatile private var hlsEdit=HlsEdit("")
    private var initialSeek=true
    private var autoStart = session.autoPlay
    private var closed = false
    private var failedDecoder: String? = null
    private val excludedDecoders=linkedSetOf<String>()
    fun attach(next: PlayerView) {
        if(view !== next) view?.player = null
        view = next
        next.player = player
    }
    fun detach(old: PlayerView) { old.player = null; if(view === old) view = null }
    private var resumeAfterBackground: Boolean? = null

    fun background() {
        val p = player ?: return
        if (resumeAfterBackground != null) return
        checkpointNow()
        resumeAfterBackground = p.playWhenReady && p.playbackState != Player.STATE_ENDED
        p.pause()
        sample?.cancel()
        sample = null
    }

    fun foreground() {
        val resume = resumeAfterBackground
        resumeAfterBackground = null
        val p = player
        if (p == null) start()
        else if (resume != null) {
            if (resume) p.play()
            startSampling(p)
        }
    }

    fun start() {
        if(closed || player != null) return
        try {
            val load = playbackLoadControl()
            val calls=MediaCallOwner(network.playbackClient);mediaCalls=calls
            val upstream=OkHttpDataSource.Factory(calls)
            val memory=context.getSystemService(android.app.ActivityManager::class.java)
            val segmentBudget=if(memory.isLowRamDevice) 4*1024*1024 else minOf(32,(memory.memoryClass/8).coerceAtLeast(1))*1024*1024
            val prefetch=HlsLookAhead(upstream,network.playbackClient,segmentBudget).also { lookAhead=it }
            val dataSource=prefetch.factory
            val loadPolicy=PlaybackLoadPolicy()
            val factory = DefaultMediaSourceFactory(dataSource).setLoadErrorHandlingPolicy(loadPolicy)
            hlsEdit=HlsEdit("");initialSeek=true
            val rejected=excludedDecoders.toSet() // Codec selection runs on the playback thread.
            val diagnosticOwner=++PlaybackMetrics.nextDiagnosticOwner
            val reportCleanup=cleanupFailed // AppModel-only callback, never retain the screen/controller.
            val preferred = recoveredDecoder?.takeIf { it.smoothMode == smoothMode }
            val renderers=playbackRenderers(context,rejected,diagnosticOwner,preferred) { failure ->
                PlaybackMetrics.cleanupFailures++
                PlaybackMetrics.recordRelease("renderer-cleanup-failure class=${failure.javaClass.name} suppressed=${failure.suppressed.size}")
                androidx.media3.common.util.Log.e("RendererCleanup","Final renderer cleanup failed",failure)
                android.os.Handler(android.os.Looper.getMainLooper()).post { reportCleanup("播放器资源清理出现异常，请重新打开播放") }
            }
            // API32+ Spatializer listeners retained a released player in the API37 heap.
            // This phone player does not offer spatial audio: prefer stereo without registering
            // the dynamic spatializer listener. Keep the default fallback for multichannel-only media.
            val tracks=if(BuildConfig.DEBUG && PlaybackMetrics.diagnosticEnabled) DiagnosticTrackSelector(context.applicationContext,diagnosticOwner) else DefaultTrackSelector(context.applicationContext)
            tracks.configurePlaybackChannels()
            val p = ExoPlayer.Builder(context.applicationContext,renderers).setTrackSelector(tracks)
                .setLoadControl(load).setMediaSourceFactory(factory).build()
            player = p // Transfer ownership before any operation that can fail.
            setSmoothMode(smoothMode)
            (tracks as? DiagnosticTrackSelector)?.playerRef=java.lang.ref.WeakReference(p)
            PlaybackMetrics.recordRelease("player-created owner=$diagnosticOwner playerIdentity=${System.identityHashCode(p)}")
            PlaybackMetrics.created++
            val events = object : Player.Listener {
                override fun onEvents(eventPlayer: Player, events: Player.Events) {
                    if(player === p && !closed && events.containsAny(Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_PLAY_WHEN_READY_CHANGED)) {
                        bufferingChanged(p.playWhenReady && p.playbackState == Player.STATE_BUFFERING)
                    }
                }
                override fun onRenderedFirstFrame() { if(player===p && !closed) PlaybackMetrics.frames++ }
                override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                    // The initial masking timeline precedes playlist parsing. Wait for the
                    // real source timeline so HLS cuts exist before translating resume time.
                    if(player===p && !closed && !timeline.isEmpty && initialSeek &&
                        reason==Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE && !timeline.getWindow(0,Timeline.Window()).isPlaceholder) {
                        initialSeek=false
                        // prepare() already started at the requested position. A second seek
                        // can discard the first samples and restart a slow segment download.
                        if (!p.isCurrentMediaItemLive) {
                            val filtered = hlsEdit.filteredPosition(position)
                            if (filtered != position) p.seekTo(filtered)
                        }
                        filterReport(if(hlsEdit.removed>0) "已移除 ${hlsEdit.removed} 个疑似广告切片 · ${hlsEdit.removedMs/1000} 秒" else "未移除切片（无匹配或不满足安全条件）")
                    }
                    // Some VOD APIs also return live media. Detect it once without resetting
                    // the live edge on each playlist refresh or disturbing an intentional pause.
                    if(player===p && !closed && !timeline.isEmpty && p.isCurrentMediaItemLive && !liveMedia) {
                        liveMedia=true;position=0;p.seekToDefaultPosition()
                    }
                }
                override fun onVideoSizeChanged(size:VideoSize) { if(player===p && !closed) videoSize(size.width,size.height) }
                override fun onPlayWhenReadyChanged(value: Boolean, reason: Int) { if(player===p && !closed) { prefetch.setActive(value);if(resumeAfterBackground==null) intent(value) } }
                override fun onPlayerError(error: PlaybackException) {
                    if(player!==p || closed) return
                    PlaybackMetrics.errorDiagnostic=playbackErrorDiagnostic(error)
                    failedDecoder=error.failedDecoderName()
                    if(failedDecoder!=null && excludedDecoders.size<4) {
                        val shouldPlay=p.playWhenReady
                        recovery?.cancel()
                        recovery=scope.launch {
                            yield() // Leave the Player callback before replacing its owner.
                            recovery=null
                            if(player===p && !closed) recoverDecoder(shouldPlay)
                        }
                    } else failed(playbackFailureText(error,liveMedia))
                }
                override fun onIsPlayingChanged(value: Boolean) { if(player===p && !closed) playing(value) }
                override fun onPlaybackStateChanged(state: Int) {
                    if(player===p && !closed && state==Player.STATE_READY && !liveMedia && p.duration>0) durationChanged(hlsEdit.originalPosition(p.duration))
                    if(player===p && !closed && state == Player.STATE_ENDED) { position=resumePosition(liveMedia,hlsEdit.originalPosition(if(p.duration>0) p.duration else p.currentPosition)); saveCheckpoint(p,position,false) }
                }
            }
            listener=events; p.addListener(events)
            outputObserver = PlaybackOutputObserver(p) { video ->
                if (player === p && !closed) {
                    val recovered = video && (preferred != null || rejected.isNotEmpty())
                    playbackConfirmed(if (recovered) outputObserver?.confirmedDecoder(smoothMode) else null)
                }
            }.also(p::addAnalyticsListener)
            p.setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .setSpatializationBehavior(C.SPATIALIZATION_BEHAVIOR_NEVER).build(),true)
            p.setHandleAudioBecomingNoisy(true)
            view?.player=p
            p.playWhenReady=autoStart;autoStart=false
            preparation=scope.launch {
            try {
            val item=playbackMediaItem(PlaybackProbe(calls),session.episode)
            ensureActive()
            if(closed || player!==p) return@launch
            p.setMediaSource(playbackMediaSource(item,factory,dataSource,loadPolicy,automaticAds && !liveMedia,
                if(liveMedia) emptySet() else adPaths,prefetch) { hlsEdit=it })
            if(liveMedia) p.seekToDefaultPosition() else p.seekTo(position)
            prefetch.setActive(p.playWhenReady)
            p.prepare()
            } catch(e:CancellationException) { throw e }
            catch(_:Exception) { if(player===p && !closed) { stop(false);failed("播放器初始化失败") } }
            }
            startSampling(p)
        } catch(e: Exception) { stop(false); failed("播放器初始化失败") }
    }
    private fun startSampling(p: ExoPlayer) {
        sample=scope.launch {
            PlaybackMetrics.samplers++
            var bufferingSince=0L
            var lastCheckpoint=0L
            var lastHealth:PlaybackHealth?=null
            try {
                while(isActive && player===p) {
                    delay(1000)
                    val now=android.os.SystemClock.elapsedRealtime()
                    val waiting=p.playbackState==Player.STATE_BUFFERING && p.playWhenReady
                    if(!waiting) bufferingSince=0L else if(bufferingSince==0L) bufferingSince=now
                    val status=PlaybackHealth(waiting,waiting && now-bufferingSince>=PlaybackPolicy.SLOW_MS,(p.totalBufferedDuration/1000).coerceAtLeast(0))
                    if(status!=lastHealth) { health(status);lastHealth=status }
                    if(p.isPlaying && now-lastCheckpoint>=5000) {
                        lastCheckpoint=now
                        PlaybackMetrics.samples++
                        position=resumePosition(liveMedia,hlsEdit.originalPosition(p.currentPosition))
                        saveCheckpoint(p,position,p.playWhenReady)
                    }
                }
            } finally { PlaybackMetrics.samplers-- }
        }
    }
    private fun saveCheckpoint(p:Player,at:Long,autoPlay:Boolean) {
        if(!liveMedia && p.duration>0) durationChanged(hlsEdit.originalPosition(p.duration))
        checkpoint(at,autoPlay)
    }
    fun checkpointNow() {
        val p=player ?: return
        if(closed || initialSeek) return
        position=resumePosition(liveMedia,hlsEdit.originalPosition(p.currentPosition))
        saveCheckpoint(p,position,p.playWhenReady)
    }
    fun setSmoothMode(enabled:Boolean) {
        smoothMode=enabled
        val p=player ?: return
        p.configurePlaybackVideo(enabled)
    }
    fun seekRelative(delta:Long):String {
        val p=player ?: return "当前不可跳转"
        if(closed || p.currentTimeline.isEmpty || !p.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)) return "当前不可跳转"
        val target=boundedSeek(p.currentPosition,delta,p.duration,p.isCurrentMediaItemSeekable) ?: return "当前直播或媒体不可跳转"
        if(target!=p.currentPosition) p.seekTo(target)
        return "${if(delta<0) "后退" else "前进"} · ${target/60000}:${(target/1000%60).toString().padStart(2,'0')}"
    }
    fun retry() {
        if(closed) return
        outputObserver?.reset()
        val decoder=failedDecoder
        if(decoder!=null && excludedDecoders.size<4) {
            recoverDecoder(true)
        } else if(player == null) { autoStart=true;start() } else {
            val p=player ?: return
            if(p.playerError==null && p.playbackState==Player.STATE_BUFFERING) {
                stop(false);autoStart=true;start();return
            }
            // One recovery per explicit user action, no timer/reconnect loop or new player.
            if(liveMedia || p.isCurrentMediaItemLive ||
                p.playerError?.errorCode==PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                liveMedia=true;position=0;p.seekToDefaultPosition()
            }
            p.prepare();p.play()
        }
    }
    private fun recoverDecoder(play: Boolean) {
        val decoder=failedDecoder ?: return
        excludedDecoders.add(decoder);failedDecoder=null
        PlaybackMetrics.decoderFallbacks++
        stop(false);autoStart=play;start()
    }
    fun stop(rotating: Boolean) {
        (view as? GesturePlayerView)?.cancelGestures()
        preparation?.cancel();preparation=null
        recovery?.cancel();recovery=null
        sample?.cancel(); sample=null // Synchronous cancellation before touching the player.
        val p=player
        player=null
        view?.player=null
        lookAhead?.close();lookAhead=null
        mediaCalls?.close();mediaCalls=null
        bufferingChanged(false)
        health(PlaybackHealth())
        try {
            if(p != null) {
                position=if(initialSeek) position else resumePosition(liveMedia,hlsEdit.originalPosition(p.currentPosition))
                autoStart=rotating && (resumeAfterBackground ?: p.playWhenReady)
                saveCheckpoint(p,position,autoStart)
            }
        } finally {
            try {
                if(p != null) {
                    listener?.let(p::removeListener)
                    outputObserver?.let(p::removeAnalyticsListener)
                    try { p.clearVideoSurface() } finally {
                        val releaseStart=android.os.SystemClock.elapsedRealtime()
                        val releaseObserver=object:Player.Listener {
                            override fun onPlayerError(error:PlaybackException) {
                                if(error.errorCode==PlaybackException.ERROR_CODE_TIMEOUT) PlaybackMetrics.releaseTimeouts++
                            }
                        }
                        p.addListener(releaseObserver)
                        PlaybackMetrics.recordRelease("player-release-enter identity=${System.identityHashCode(p)}")
                        try { p.release(); PlaybackMetrics.released++ }
                        catch(e:Exception) { PlaybackMetrics.releaseFailures++;throw e }
                        finally {
                            p.removeListener(releaseObserver)
                            PlaybackMetrics.lastReleaseElapsed=android.os.SystemClock.elapsedRealtime()
                            PlaybackMetrics.maxReleaseMs=maxOf(PlaybackMetrics.maxReleaseMs,PlaybackMetrics.lastReleaseElapsed-releaseStart)
                            PlaybackMetrics.recordRelease("player-release-exit identity=${System.identityHashCode(p)} duration=${PlaybackMetrics.lastReleaseElapsed-releaseStart}")
                        }
                    }
                }
            } finally { listener=null; outputObserver=null; playing(false) }
        }
    }
    fun close(rotating: Boolean) {
        try { stop(rotating) } finally { closed=true; view=null;failedDecoder=null;excludedDecoders.clear();scope.cancel() }
    }
}

@androidx.annotation.OptIn(markerClass=[androidx.media3.common.util.UnstableApi::class])
internal fun playbackRenderers(context:Context,rejected:Set<String> = emptySet(),diagnosticOwner:Long?=null,
    preferred: RecoveredVideoDecoder? = null, onCleanupFailure:(RuntimeException)->Unit):DefaultRenderersFactory {
    return object:DefaultRenderersFactory(context.applicationContext) {
        override fun createRenderers(eventHandler:android.os.Handler,videoListener:androidx.media3.exoplayer.video.VideoRendererEventListener,audioListener:androidx.media3.exoplayer.audio.AudioRendererEventListener,textOutput:androidx.media3.exoplayer.text.TextOutput,metadataOutput:androidx.media3.exoplayer.metadata.MetadataOutput):Array<Renderer> {
            val delegates=super.createRenderers(eventHandler,videoListener,audioListener,textOutput,metadataOutput)
            val inject:(Renderer)->Unit = { renderer ->
                if(diagnosticOwner!=null && BuildConfig.DEBUG && renderer.trackType==C.TRACK_TYPE_VIDEO && ReleaseFaultInjection.pending.compareAndSet(true,false)) {
                    ReleaseFaultInjection.triggered.incrementAndGet()
                    ReleaseFaultInjection.videoState=renderer.state
                    ReleaseFaultInjection.audioState=delegates.firstOrNull { it.trackType==C.TRACK_TYPE_AUDIO }?.state ?: -1
                    PlaybackMetrics.recordRelease("injected-video-disable videoState=${ReleaseFaultInjection.videoState} audioState=${ReleaseFaultInjection.audioState}")
                    throw InjectedVideoDisableFailure()
                }
            }
            if(diagnosticOwner!=null && BuildConfig.DEBUG && ReleaseFaultInjection.useOriginalRelease) return delegates.map { delegate ->
                object:ForwardingRenderer(delegate) { override fun disable() { super.disable();inject(delegate) } }
            }.toTypedArray()
            return RendererReleaseGroup(delegates,if(diagnosticOwner==null) null else inject,onCleanupFailure).wrapped
        }
        override fun buildAudioSink(context:Context,enableFloatOutput:Boolean,enableAudioTrackPlaybackParams:Boolean):androidx.media3.exoplayer.audio.AudioSink? {
            val sink=super.buildAudioSink(context,enableFloatOutput,enableAudioTrackPlaybackParams) ?: return null
            return if(diagnosticOwner!=null && BuildConfig.DEBUG && PlaybackMetrics.diagnosticEnabled) DiagnosticAudioSink(sink,diagnosticOwner) else sink
        }
    }.setEnableDecoderFallback(true)
        .setMediaCodecSelector { mime,secure,tunnel ->
            val candidates = androidx.media3.exoplayer.mediacodec.MediaCodecSelector.DEFAULT
                .getDecoderInfos(mime, secure, tunnel)
            val available = if (rejected.isEmpty()) candidates else candidates.filterNot { it.name in rejected }
            // Move the proven decoder first, preserving Media3's other candidates and fallback order.
            if (preferred == null || !preferred.matches(mime, secure, tunnel) || available.size < 2) available
            else available.sortedBy { if (it.name == preferred.name) 0 else 1 }
        }
}

/** A probed HLS URL can be extensionless. Use the same source selection for trial and playback. */
@androidx.annotation.OptIn(markerClass=[androidx.media3.common.util.UnstableApi::class])
internal suspend fun playbackMediaItem(probe:PlaybackProbe,episode:Episode):MediaItem {
    val uri=episode.url.toUri()
    val inferred=androidx.media3.common.util.Util.inferContentType(uri)
    val mime=episode.mimeType ?: when {
        inferred==C.CONTENT_TYPE_HLS -> MimeTypes.APPLICATION_M3U8
        inferred!=C.CONTENT_TYPE_OTHER || uri.path.orEmpty().endsWith(".mp4",true) -> null
        else -> try { withTimeoutOrNull(5_000) { probe.mediaType(episode.url) } }
            catch(e:CancellationException) { throw e }
            catch(_:Exception) { null }
    }
    return MediaItem.Builder().setUri(uri).setMimeType(mime).build()
}

@androidx.annotation.OptIn(markerClass=[androidx.media3.common.util.UnstableApi::class])
internal fun playbackMediaSource(item:MediaItem,factory:DefaultMediaSourceFactory,dataSource:androidx.media3.datasource.DataSource.Factory,
    loadPolicy:PlaybackLoadPolicy,automaticAds:Boolean,adPaths:Set<String>,prefetch:HlsLookAhead?=null,
    edited:(HlsEdit)->Unit={}):androidx.media3.exoplayer.source.MediaSource {
    val media=checkNotNull(item.localConfiguration)
    if(media.mimeType!=MimeTypes.APPLICATION_M3U8 && androidx.media3.common.util.Util.inferContentType(media.uri)!=C.CONTENT_TYPE_HLS)
        return factory.createMediaSource(item)
    val parser=if(automaticAds || adPaths.isNotEmpty()) SafeHlsParserFactory(media.uri.toString(),adPaths,automaticAds,edited)
        else androidx.media3.exoplayer.hls.playlist.DefaultHlsPlaylistParserFactory()
    return androidx.media3.exoplayer.hls.HlsMediaSource.Factory(dataSource).setLoadErrorHandlingPolicy(loadPolicy)
        .setPlaylistParserFactory(prefetch?.parser(parser) ?: parser).createMediaSource(item)
}

@androidx.annotation.OptIn(markerClass=[androidx.media3.common.util.UnstableApi::class])
internal fun DefaultTrackSelector.configurePlaybackChannels() {
    if(android.os.Build.VERSION.SDK_INT>=32) parameters=buildUponParameters()
        .setConstrainAudioChannelCountToDeviceCapabilities(false).setMaxAudioChannelCount(2).build()
}

internal fun ExoPlayer.configurePlaybackVideo(smooth:Boolean) {
    trackSelectionParameters=trackSelectionParameters.buildUpon()
        .setMaxVideoSize(if(smooth) 1280 else Int.MAX_VALUE,if(smooth) 720 else Int.MAX_VALUE)
        .setMaxVideoBitrate(if(smooth) 2_000_000 else Int.MAX_VALUE).build()
}

/** Bounded counters, no object references, URLs, logs or durable storage. */
internal object PlaybackMetrics {
    @Volatile var cleanupFailures=0L
    var created=0L; var released=0L; var samples=0L; var samplers=0; var frames=0L
    var errorDiagnostic=""
    var decoderFallbacks=0L
    var releaseTimeouts=0L;var releaseFailures=0L;var maxReleaseMs=0L;var lastReleaseElapsed=0L
    var nextDiagnosticOwner=0L
    @Volatile var diagnosticEnabled=false
    private val releaseEvents=java.util.ArrayDeque<String>()
    private var droppedReleaseEvents=0
    @Synchronized fun recordRelease(value:String) {
        if(!BuildConfig.DEBUG || !diagnosticEnabled) return
        releaseEvents.addLast("${android.os.SystemClock.elapsedRealtime()} ${Thread.currentThread().name} $value".take(2048))
        while(releaseEvents.size>1024) { releaseEvents.removeFirst();droppedReleaseEvents++ }
    }
    @Synchronized fun releaseEvidence()="dropped_events=$droppedReleaseEvents\n"+releaseEvents.joinToString("\n")
}

/** Opt-in test observation through the supported forwarding API; release behavior is unchanged. */
@androidx.annotation.OptIn(markerClass=[androidx.media3.common.util.UnstableApi::class])
internal class DiagnosticAudioSink(sink:androidx.media3.exoplayer.audio.AudioSink,val diagnosticOwner:Long):androidx.media3.exoplayer.audio.ForwardingAudioSink(sink) {
    private val diagnosticSink=sink
    private val sinkIdentity=System.identityHashCode(sink)
    @Volatile private var releaseEntered=false
    private val observed=java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    init { PlaybackMetrics.recordRelease("sink-created owner=$diagnosticOwner sinkIdentity=$sinkIdentity") }
    private fun probe(method:String) {
        if(observed.add(method) || releaseEntered) PlaybackMetrics.recordRelease("sink-$method owner=$diagnosticOwner afterRelease=$releaseEntered stack="+Thread.currentThread().stackTrace.drop(2).take(10).joinToString(" <- "))
    }
    override fun supportsFormat(format:Format):Boolean { probe("supportsFormat");return super.supportsFormat(format) }
    override fun getFormatSupport(format:Format):Int { probe("getFormatSupport");return super.getFormatSupport(format) }
    override fun configure(inputFormat:Format,specifiedBufferSize:Int,outputChannels:IntArray?) { probe("configure");super.configure(inputFormat,specifiedBufferSize,outputChannels) }
    override fun release() {
        releaseEntered=true
        PlaybackMetrics.recordRelease("sink-release-enter owner=$diagnosticOwner sinkIdentity=$sinkIdentity")
        receiverSnapshot("before")
        try { super.release();receiverSnapshot("after-return");PlaybackMetrics.recordRelease("sink-release-success owner=$diagnosticOwner") }
        catch(e:Exception) { receiverSnapshot("after-exception");PlaybackMetrics.recordRelease("sink-release-exception owner=$diagnosticOwner class=${e.javaClass.name}");throw e }
    }
    // Read-only private-field observation for the pinned 1.6.1 debug diagnosis. Never mutate
    // registrations or retain the receiver. These are release-boundary snapshots, not hooks
    // inside unregister(). Release builds cannot construct this diagnostic wrapper.
    private fun receiverSnapshot(boundary:String) {
        if(!BuildConfig.DEBUG || !PlaybackMetrics.diagnosticEnabled) return
        try {
            val field=androidx.media3.exoplayer.audio.DefaultAudioSink::class.java.getDeclaredField("audioCapabilitiesReceiver").apply { isAccessible=true }
            val receiver=field.get(diagnosticSink)
            if(receiver==null) PlaybackMetrics.recordRelease("receiver-$boundary owner=$diagnosticOwner null")
            else {
                val registered=receiver.javaClass.getDeclaredField("registered").apply { isAccessible=true }.getBoolean(receiver)
                val capabilities=receiver.javaClass.getDeclaredField("audioCapabilities").apply { isAccessible=true }.get(receiver)
                PlaybackMetrics.recordRelease("receiver-$boundary owner=$diagnosticOwner receiverIdentity=${System.identityHashCode(receiver)} registered=$registered capabilitiesNull=${capabilities==null}")
            }
        } catch(e:Exception) { PlaybackMetrics.recordRelease("receiver-$boundary owner=$diagnosticOwner unavailable=${e.javaClass.name}") }
    }
}

@androidx.annotation.OptIn(markerClass=[androidx.media3.common.util.UnstableApi::class])
internal fun playbackFailureText(error:PlaybackException,live:Boolean):String {
    val response=generateSequence(error.cause) { it.cause }.take(8)
        .filterIsInstance<androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException>()
        .firstOrNull()?.responseCode
    return when {
        response==404 || response==410 -> "播放失败 · 播放地址已失效"
        response==401 || response==403 -> "播放失败 · 来源拒绝访问"
        error.errorCode==PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "播放失败 · 连接超时"
        error.errorCode==PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED -> "播放失败 · 网络连接中断"
        error.errorCode==PlaybackException.ERROR_CODE_DECODING_FAILED -> "播放失败 · 视频解码失败"
        error.errorCode==PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
            error.errorCode==PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED -> "播放失败 · 暂不支持该格式"
        live -> "直播播放失败"
        else -> "播放失败"
    }
}

@androidx.annotation.OptIn(markerClass=[androidx.media3.common.util.UnstableApi::class])
internal fun PlaybackException.failedDecoderName():String? =
    if(errorCode==PlaybackException.ERROR_CODE_DECODING_FAILED)
        generateSequence(this as Throwable?) { it.cause }.take(6)
            .filterIsInstance<androidx.media3.exoplayer.mediacodec.MediaCodecDecoderException>()
            .firstOrNull()?.codecInfo?.name
    else null

/** Bounded technical fields only: no exception objects, URLs, headers or arbitrary messages. */
@androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
internal fun playbackErrorDiagnostic(error: PlaybackException): String {
    val format=(error as? ExoPlaybackException)?.rendererFormat
    val causes=generateSequence(error as Throwable?) { it.cause }.take(6).map {
        when(it) {
            is android.media.MediaCodec.CodecException -> "${it.javaClass.simpleName}:${it.diagnosticInfo}"
            is androidx.media3.exoplayer.mediacodec.MediaCodecDecoderException -> "${it.javaClass.simpleName}:${it.codecInfo?.name}:${it.diagnosticInfo}"
            else -> it.javaClass.simpleName
        }
    }.joinToString(" > ")
    return "code=${error.errorCode};mime=${format?.sampleMimeType};codecs=${format?.codecs};size=${format?.width}x${format?.height};causes=$causes".take(1024)
}

/** Debug-only observer; does not keep a player alive and never writes private fields. */
@androidx.annotation.OptIn(markerClass=[androidx.media3.common.util.UnstableApi::class])
internal class DiagnosticTrackSelector(context:Context,private val owner:Long):DefaultTrackSelector(context) {
    var playerRef:java.lang.ref.WeakReference<ExoPlayer>?=null
    override fun release() {
        super.release()
        if(!BuildConfig.DEBUG || !PlaybackMetrics.diagnosticEnabled) return
        try {
            fun field(target:Any,type:Class<*>,name:String):Any?=type.getDeclaredField(name).apply { isAccessible=true }.get(target)
            val base=androidx.media3.exoplayer.trackselection.TrackSelector::class.java
            val listenerNull=field(this,base,"listener")==null
            val bandwidthNull=field(this,base,"bandwidthMeter")==null
            val p=playerRef?.get()
            val internal=p?.let { field(it,it.javaClass,"internalPlayer") }
            val focus=internal?.let { field(it,it.javaClass,"audioFocusManager") }
            val controlNull=focus?.let { field(it,it.javaClass,"playerControl")==null }
            val focusState=focus?.let { field(it,it.javaClass,"audioFocusState") }
            PlaybackMetrics.recordRelease("track-selector-released owner=$owner listenerNull=$listenerNull bandwidthNull=$bandwidthNull focusControlNull=$controlNull focusState=$focusState")
        } catch(e:Exception) { PlaybackMetrics.recordRelease("track-selector-observation owner=$owner unavailable=${e.javaClass.name}") }
        finally { playerRef=null }
    }
}

/** Live offsets are relative to a moving window and must not become resume timestamps. */
internal fun resumePosition(live:Boolean,position:Long):Long = if(live) 0 else position.coerceAtLeast(0)
