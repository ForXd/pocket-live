package org.streampocket

import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.media3.ui.DefaultTimeBar
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import okhttp3.Dns
import okhttp3.mockwebserver.*
import okio.Buffer
import org.junit.*
import org.junit.Assert.*
import java.net.InetAddress

@androidx.annotation.OptIn(markerClass=[androidx.media3.common.util.UnstableApi::class])
class PlayerLayoutDeviceTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private fun view(v:View):GesturePlayerView? = if(v is GesturePlayerView) v else if(v is ViewGroup) (0 until v.childCount).firstNotNullOfOrNull { view(v.getChildAt(it)) } else null
    @Test fun timestampFollowsPhysicalThumbWhenItGainsAnHourInRtl() {
        ui.runOnIdle {
            for (direction in listOf(View.LAYOUT_DIRECTION_LTR, View.LAYOUT_DIRECTION_RTL)) {
                val panel = FrameLayout(ui.activity).apply { layoutDirection = direction }
                val bar = DefaultTimeBar(ui.activity)
                panel.addView(bar, FrameLayout.LayoutParams(1080, 120, android.view.Gravity.BOTTOM))
                val duration = 7_200_000L
                val bubble = TimelineScrubBubble(panel, bar, 0) { duration }
                val label = panel.findViewWithTag<View>("timelineScrubBubble")
                fun layoutPanel() {
                    panel.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(560, View.MeasureSpec.EXACTLY))
                    panel.layout(0, 0, 1080, 560)
                }
                layoutPanel()
                bubble.onScrubStart(bar, duration / 4)
                layoutPanel()
                assertEquals(270f, label.x + label.width / 2f, 1f)
                bubble.onScrubMove(bar, duration * 3 / 4)
                layoutPanel()
                assertEquals(810f, label.x + label.width / 2f, 1f)
                bubble.onScrubStop(bar, duration * 3 / 4, false)
                assertEquals(View.INVISIBLE, label.visibility)
            }
        }
    }

    @Test fun nativePictureInPictureParamsMatchVideoAndAndroidLimits() {
        fun ratio(width:Int,height:Int,pixelRatio:Float=1f)=pictureInPictureAspect(width,height,pixelRatio).also {
            android.app.PictureInPictureParams.Builder().setAspectRatio(it).build()
        }
        assertEquals(android.util.Rational(16,9),ratio(1920,1080))
        assertEquals(android.util.Rational(4,3),ratio(720,576,16f/15f))
        assertEquals(android.util.Rational(9,16),ratio(1080,1920))
        assertEquals(android.util.Rational(16,9),ratio(0,0))
        assertEquals(android.util.Rational(239,100),ratio(3000,600))
        assertEquals(android.util.Rational(100,239),ratio(600,3000))
    }
    @Test fun portraitAndLandscapeActionsKeepPlayerSession() {
        ui.runOnUiThread { ui.activity.viewModelStore.clear() }
        kotlinx.coroutines.runBlocking { Storage(ui.activity.application).write(Saved(allowHttp=true)) }
        val server=MockWebServer();server.start()
        val base="http://fixture.test:${server.port}"
        val assets=InstrumentationRegistry.getInstrumentation().context.assets
        val reference = InstrumentationRegistry.getArguments().getString("referenceVideo") == "true"
        val videoBytes = if(reference) java.io.File(ui.activity.getExternalFilesDir(null),"design-reference.mp4").readBytes()
            else assets.open("test.mp4").use { it.readBytes() }
        val probeCapture=InstrumentationRegistry.getArguments().getString("alternativeProbeCapture")=="true"
        val separator="${'$'}${'$'}${'$'}"
        val lineNames="高清线路${separator}备用 A${separator}备用 B"
        val playUrls=(1..500).joinToString("#") { "第${it}集${'$'}$base/test.mp4?e=$it" }+
            "${separator}第1集${'$'}$base/test.mp4?alt=a${separator}第1集${'$'}$base/test.mp4?alt=b"
        server.dispatcher=object:Dispatcher() {
            override fun dispatch(request:RecordedRequest):MockResponse = if(request.requestUrl!!.encodedPath=="/api") MockResponse().setBody("""{"list":[{"vod_play_from":"$lineNames","vod_play_url":"$playUrls"}]}""")
                else MockResponse().setBody(Buffer().write(videoBytes)).setHeader("Content-Type","video/mp4")
        }
        lateinit var model:AppModel
        ui.runOnUiThread {
            ui.activity.viewModelStore.clear()
            ui.activity.requestedOrientation=if (InstrumentationRegistry.getArguments().getString("widePlayer")=="true") android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            model=ViewModelProvider(ui.activity,object:ViewModelProvider.Factory {
                override fun <T:ViewModel> create(modelClass:Class<T>):T {
                    @Suppress("UNCHECKED_CAST") return AppModel(ui.activity.application,object:Dns { override fun lookup(hostname:String)=listOf(InetAddress.getByName("127.0.0.1")) }) as T
                }
            })[AppModel::class.java]
            if(reference) ThemePreference.write(ui.activity,ThemeMode.DARK)
            ui.activity.setContent { PocketTheme { Pocket(model) } }
        }
        try {
            ui.waitUntil(10000) { !model.state.value.loading }
            assertTrue(model.state.value.saved.allowHttp)
            ui.runOnIdle { model.open(Video(Source("我的影视来源","$base/api"),"1","星河漫游")) }
            ui.waitUntil(10000) { model.state.value.detail!=null || (!model.state.value.detailLoading && model.state.value.detailError!=null) }
            assertNotNull("Detail failure: ${model.state.value.detailError}; message: ${model.state.value.message}",model.state.value.detail)
            val beforeFrames=PlaybackMetrics.frames
            ui.runOnIdle { val d=model.state.value.detail!!;model.play(d.video,d.lines[0].episodes[0]) }
            ui.waitUntil(20000) { PlaybackMetrics.frames>beforeFrames }
            ui.runOnIdle { view(ui.activity.window.decorView)!!.apply { player!!.pause();controllerShowTimeoutMs=0;showController() } }
            if(probeCapture) {
                ui.runOnIdle { model.openAlternatives(model.state.value.playback!!.sessionId) }
                ui.waitUntil(30000) { !model.state.value.alternativesLoading && model.state.value.alternatives.size==2 && model.state.value.alternatives.all { it.probeStatus==ProbeStatus.READY } }
                ui.onNodeWithTag("playingSource").assertExists()
                captureUi(ui,"player-alternatives-verified")
                val target=model.state.value.alternatives.last()
                val row=hasTestTag("alternative:${target.episode.url}")
                ui.onNodeWithTag("playbackAlternatives").performScrollToNode(row)
                ui.onNode(row).assertTextContains("可播放")
                captureUi(ui,"player-alternatives-scrolled")
                val frames=PlaybackMetrics.frames
                ui.onNode(row).performClick()
                ui.waitUntil(10000) { model.state.value.playback?.episode?.url==target.episode.url && PlaybackMetrics.frames>frames }
                ui.runOnIdle { model.stopPlayback() }
                ui.waitUntil(5000) { PlaybackMetrics.created==PlaybackMetrics.released && model.activeAlternativeProbeCalls()==0 }
                return
            }
            if (InstrumentationRegistry.getArguments().getString("widePlayer")=="true") {
                val created=PlaybackMetrics.created
                val fallbacks=PlaybackMetrics.decoderFallbacks
                ui.onNodeWithTag("playerSidePanel").assertIsDisplayed()
                captureUi(ui,"player-wide")
                ui.onNode(hasText("第1集") and isSelected()).performClick()
                assertEquals(created,PlaybackMetrics.created)
                ui.onNodeWithContentDescription("横屏全屏").performClick()
                ui.runOnIdle { view(ui.activity.window.decorView)!!.apply { controllerShowTimeoutMs=0;showController() } }
                ui.onNodeWithContentDescription("退出全屏").performClick()
                ui.onNodeWithTag("playerSidePanel").assertIsDisplayed()
                assertEquals(created,PlaybackMetrics.created)
                val frames=PlaybackMetrics.frames
                ui.onNodeWithText("第2集").performClick()
                ui.waitUntil(20000) { model.state.value.playback?.episode?.name=="第2集" && PlaybackMetrics.frames>frames }
                // The software emulator may recover a decoder after resizing its surface.
                assertEquals(created+1+PlaybackMetrics.decoderFallbacks-fallbacks,PlaybackMetrics.created)
                assertEquals(1L,PlaybackMetrics.created-PlaybackMetrics.released)
                ui.onNodeWithContentDescription("返回选集").performClick()
                ui.waitUntil(10000) { model.state.value.playback==null && PlaybackMetrics.created==PlaybackMetrics.released }
                return
            }
            ui.onNodeWithText("上一集").assertIsNotEnabled()
            ui.onNodeWithText("下一集").assertHeightIsAtLeast(48.dp)
            ui.onNodeWithText("全部选集").assertHeightIsAtLeast(48.dp)
            val previousButton = ui.onNodeWithText("上一集").fetchSemanticsNode().boundsInWindow
            val nextButton = ui.onNodeWithText("下一集").fetchSemanticsNode().boundsInWindow
            assertEquals("Previous and next must stay on the same row", previousButton.center.y, nextButton.center.y, 1f)
            assertEquals("Balance the paired step controls", previousButton.width, nextButton.width, 1f)
            ui.runOnIdle {
                val playerView=view(ui.activity.window.decorView)!!
                assertTrue("Native timestamp must remain visible at large font size",playerView.findViewById<View>(androidx.media3.ui.R.id.exo_position).isShown)
                assertFalse("Use the single toolbar settings action",playerView.findViewById<View>(androidx.media3.ui.R.id.exo_settings).isShown)
            }
            val hasPip=ui.activity.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)
            val fullTarget=ui.onNodeWithContentDescription("横屏全屏").fetchSemanticsNode().boundsInWindow
            val quickStart=if(hasPip) {
                val pipTarget=ui.onNodeWithContentDescription("进入画中画").assertHeightIsEqualTo(48.dp).fetchSemanticsNode().boundsInWindow
                assertEquals(fullTarget.top,pipTarget.top,1f)
                assertTrue("Separate PiP and fullscreen targets",pipTarget.right<fullTarget.left)
                pipTarget.left
            } else fullTarget.left
            ui.runOnIdle {
                val pv=view(ui.activity.window.decorView)!!
                fun bounds(id:Int):android.graphics.Rect {
                    val v=pv.findViewById<View>(id)
                    val xy=IntArray(2);v.getLocationInWindow(xy)
                    return android.graphics.Rect(xy[0],xy[1],xy[0]+v.width,xy[1]+v.height)
                }
                val player = checkNotNull(pv.player)
                val minimum = (48 * pv.resources.displayMetrics.density).toInt()
                val intervals = mapOf(androidx.media3.ui.R.id.exo_rew_with_amount to player.seekBackIncrement,
                    androidx.media3.ui.R.id.exo_ffwd_with_amount to player.seekForwardIncrement)
                for ((id, increment) in intervals) {
                    val button = pv.findViewById<android.widget.TextView>(id)
                    assertEquals("Media3 seek duration", increment / 1000, button.text.toString().toLong())
                    assertTrue("Seek touch target", button.isShown && button.height >= minimum && button.width >= minimum)
                    assertFalse("Seek action needs an accessible name", button.contentDescription.isNullOrBlank())
                }
                val center = pv.findViewById<android.widget.ImageButton>(androidx.media3.ui.R.id.exo_play_pause)
                assertTrue("Play/pause touch target", center.height >= minimum && center.width >= minimum)
                assertNotNull("Transport follows the selected palette", center.colorFilter)
                val symbol = center.drawable.constantState!!.newDrawable()
                val plate = android.graphics.Bitmap.createBitmap(48, 48, android.graphics.Bitmap.Config.ARGB_8888)
                symbol.setBounds(0, 0, 48, 48)
                symbol.draw(android.graphics.Canvas(plate))
                for (y in 13..34) for (x in 13..34) {
                    assertEquals("Video cannot bleed through the transport icon", 255, android.graphics.Color.alpha(plate.getPixel(x, y)))
                }
                plate.recycle()
                val time=bounds(androidx.media3.ui.R.id.exo_time)
                assertTrue("Quick actions clear seek target",bounds(androidx.media3.ui.R.id.exo_progress).bottom<=fullTarget.top+1)
                assertTrue("Timestamps clear quick actions",time.right<=quickStart || time.bottom<=fullTarget.top+1)
            }
            captureUi(ui,"player-portrait")
            val initialSession = model.state.value.playback!!.sessionId
            val originalPlayer = ui.runOnIdle { view(ui.activity.window.decorView)!!.player!! }
            ui.onNodeWithTag("quickPlayerSpeed").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
            ui.onNodeWithTag("quickSpeed:1.0").assertIsSelected()
            ui.onNodeWithTag("quickSpeed:1.25").performScrollTo().performClick()
            ui.runOnIdle { assertEquals(1.25f, originalPlayer.playbackParameters.speed) }
            ui.onNodeWithTag("inlineEpisodeStrip").performScrollTo().performScrollToIndex(499)
            ui.onNodeWithTag("inlineEpisode:499").assertIsDisplayed().assertIsNotSelected()
            ui.onNodeWithTag("inlineEpisodeLocate").assertHeightIsAtLeast(48.dp).performClick()
            ui.onNodeWithTag("inlineEpisode:0").assertIsDisplayed().assertIsSelected().performClick()
            val wasSmooth = model.state.value.smoothPlayback
            ui.onNodeWithTag("quickSmooth").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
            ui.waitUntil(5000) { model.state.value.smoothPlayback != wasSmooth }
            ui.onNodeWithTag("playerBufferMeter").assertExists()
            ui.onNodeWithTag("quickSmooth").performClick()
            ui.waitUntil(5000) { model.state.value.smoothPlayback == wasSmooth }
            ui.runOnIdle { assertSame(originalPlayer, view(ui.activity.window.decorView)!!.player) }
            assertEquals(initialSession, model.state.value.playback!!.sessionId)
            ui.onNodeWithText("全部选集").performScrollTo()
            ui.onNodeWithText("全部选集").performClick()
            ui.onNodeWithText("已看 0%").assertDoesNotExist()
            captureUi(ui,"player-portrait-episodes")
            ui.onNodeWithContentDescription("关闭").performClick()
            ui.runOnIdle { view(ui.activity.window.decorView)!!.apply { controllerShowTimeoutMs=0;showController() } }
            val session=model.state.value.playback!!.sessionId
            val created=PlaybackMetrics.created
            ui.onNodeWithContentDescription("更多播放选项").performClick()
            captureUi(ui,"player-options")
            val smooth=model.state.value.smoothPlayback
            ui.onNodeWithText("流畅优先").performClick()
            ui.waitUntil(5000) { model.state.value.smoothPlayback!=smooth }
            ui.onNodeWithContentDescription("关闭").performClick()
            assertEquals(session,model.state.value.playback!!.sessionId)
            assertEquals(created,PlaybackMetrics.created)
            ui.onNodeWithContentDescription("横屏全屏").assertDoesNotExist()
            ui.onNodeWithTag("videoViewport").performTouchInput { click(center) }
            ui.waitUntil(5000) { ui.onAllNodesWithContentDescription("横屏全屏").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithContentDescription("横屏全屏").performClick()
            ui.waitUntil(5000) { ui.activity.window.decorView.width>ui.activity.window.decorView.height }
            ui.runOnIdle { view(ui.activity.window.decorView)!!.apply { controllerShowTimeoutMs=0;showController() } }
            ui.onNodeWithContentDescription("退出全屏").assertIsDisplayed()
            ui.onNodeWithTag("fullscreenTitle").assertTextEquals("第1集 · 星河漫游").assertIsDisplayed()
            ui.runOnIdle {
                val pv=view(ui.activity.window.decorView)!!
                val layer=checkNotNull(pv.overlayFrameLayout)
                assertEquals(pv.width,layer.width)
                val shade=checkNotNull(layer.background?.constantState?.newDrawable())
                val pixels=android.graphics.Bitmap.createBitmap(1,100,android.graphics.Bitmap.Config.ARGB_8888)
                shade.setBounds(0,0,1,100)
                shade.draw(android.graphics.Canvas(pixels))
                fun alphaAt(y:Int)=android.graphics.Color.alpha(pixels.getPixel(0,y))
                assertTrue("Top controls have a shaded background",alphaAt(5)>128)
                assertEquals("Video center keeps its brightness",0,alphaAt(50))
                assertTrue("The native timeline has a shaded background",alphaAt(95)>128)
                pixels.recycle()
                pv.hideController()
            }
            ui.onNodeWithTag("fullscreenTitle").assertDoesNotExist()
            ui.runOnIdle { assertNull(view(ui.activity.window.decorView)!!.overlayFrameLayout?.background) }
            val initialBrightness=ui.activity.window.attributes.screenBrightness
            ui.runOnIdle {
                val pv=view(ui.activity.window.decorView)!!
                assertTrue(pv.verticalGesturesEnabled)
                pv.hideController()
                val now=android.os.SystemClock.uptimeMillis()
                listOf(android.view.MotionEvent.ACTION_DOWN to pv.height*.7f,
                    android.view.MotionEvent.ACTION_MOVE to pv.height*.2f,
                    android.view.MotionEvent.ACTION_UP to pv.height*.2f).forEachIndexed { index,(action,y) ->
                    val event=android.view.MotionEvent.obtain(now,now+index*60L,action,pv.width*.25f,y,0)
                    pv.dispatchTouchEvent(event);event.recycle()
                }
                assertTrue(ui.activity.window.attributes.screenBrightness>=.5f)
                pv.showController()
            }
            ui.mainClock.autoAdvance = false
            try {
                ui.mainClock.advanceTimeBy(48)
                ui.onNodeWithTag("gestureLevel").assertIsDisplayed()
                captureUi(ui, "player-level")
                ui.mainClock.advanceTimeBy(1200)
                ui.onNodeWithTag("gestureLevel").assertDoesNotExist()
            } finally { ui.mainClock.autoAdvance = true }
            captureUi(ui,"player-landscape")
            val viewport = ui.onNodeWithTag("videoViewport").getUnclippedBoundsInRoot()
            val playerWidth = viewport.right - viewport.left
            if (playerWidth >= 720.dp && ui.activity.resources.configuration.fontScale <= 1.3f) {
                val speed = ui.onNodeWithTag("quickPlayerSpeed").assertHeightIsAtLeast(48.dp).assertIsDisplayed()
                val speedBounds = speed.fetchSemanticsNode().boundsInWindow
                if (hasPip) assertTrue(speedBounds.right < ui.onNodeWithContentDescription("进入画中画").fetchSemanticsNode().boundsInWindow.left)
                ui.runOnIdle { view(ui.activity.window.decorView)!!.controllerShowTimeoutMs = 3000 }
                speed.performClick()
                ui.onNodeWithTag("quickSpeed:1.25").assertIsSelected()
                ui.runOnIdle { assertEquals(0, view(ui.activity.window.decorView)!!.controllerShowTimeoutMs) }
                ui.onNodeWithTag("quickSpeed:1.0").performScrollTo().performClick()
                ui.runOnIdle {
                    val currentView = view(ui.activity.window.decorView)!!
                    assertEquals(3000, currentView.controllerShowTimeoutMs)
                    assertSame(originalPlayer, currentView.player)
                    assertEquals(1f, currentView.player!!.playbackParameters.speed)
                    currentView.controllerShowTimeoutMs = 0
                }
            }
            val actions = ui.onNodeWithText("换源").fetchSemanticsNode().boundsInRoot
            val leftControl=ui.onNodeWithContentDescription("退出全屏").fetchSemanticsNode().boundsInWindow
            val rightControl=ui.onNodeWithContentDescription("更多播放选项").fetchSemanticsNode().boundsInWindow
            ui.runOnIdle {
                val player = view(ui.activity.window.decorView)!!
                val progress = player.findViewById<View>(androidx.media3.ui.R.id.exo_progress)
                assertTrue("Native timeline remains visible", progress.isShown)
                val xy = IntArray(2)
                progress.getLocationInWindow(xy)
                val thumb=(player.resources.getDimensionPixelSize(R.dimen.player_dragged_thumb_size)+1)/2
                val inset=6f*player.resources.displayMetrics.density
                assertEquals("Left visible button aligns with track start",xy[0]+progress.paddingLeft+thumb.toFloat(),leftControl.left+inset,2f)
                assertEquals("Right visible button aligns with track end",xy[0]+progress.width-progress.paddingRight-thumb.toFloat(),rightControl.right-inset,2f)
                assertTrue("Extra actions belong above the native timeline", actions.bottom < xy[1])
                val settings = player.findViewById<View>(androidx.media3.ui.R.id.exo_settings)
                assertFalse("Duplicate settings are hidden", settings.isShown)
            }
            ui.onNodeWithContentDescription("更多播放选项").performClick()
            ui.onNodeWithTag("playbackOptions").assertIsDisplayed()
            ui.onNodeWithTag("speed:1.5").performClick()
            ui.runOnIdle { assertEquals(1.5f,view(ui.activity.window.decorView)!!.player!!.playbackParameters.speed) }
            captureUi(ui,"player-fullscreen-options")
            ui.onNodeWithContentDescription("关闭").performClick()
            ui.runOnIdle { view(ui.activity.window.decorView)!!.apply { controllerShowTimeoutMs=0;showController() } }
            ui.onNodeWithText("换源").performClick()
            ui.waitUntil(30000) { !model.state.value.alternativesLoading && model.state.value.alternatives.size==2 && model.state.value.alternatives.all { it.probeStatus==ProbeStatus.READY } }
            captureUi(ui,"player-fullscreen-alternatives")
            ui.onNodeWithContentDescription("关闭").performClick()
            ui.runOnIdle { view(ui.activity.window.decorView)!!.apply { controllerShowTimeoutMs=0;showController() } }

            assertEquals(created,PlaybackMetrics.created)
            val windowsBefore=if(android.os.Build.VERSION.SDK_INT>=29) android.view.inspector.WindowInspector.getGlobalWindowViews().size else 0
            ui.onNodeWithText("全部选集").performClick()
            ui.onNodeWithTag("fullscreenEpisodePanel").assertIsDisplayed()
            val panel=ui.onNodeWithTag("fullscreenEpisodePanel").getUnclippedBoundsInRoot()
            val surface=ui.onNodeWithTag("playbackSurface").getUnclippedBoundsInRoot()
            assertEquals((surface.right-surface.left).value*.5f,(panel.right-panel.left).value,2f)
            repeat(10) { iteration ->
                val instrument=InstrumentationRegistry.getInstrumentation()
                if(iteration<2) {
                    // The panel can have Compose semantics before its native window receives
                    // input focus. Send Back / outside taps only once the system targets it.
                    ui.waitUntil(5000) {
                        ui.runOnUiThread {
                            val activityRoot = ui.activity.window.decorView
                            if(android.os.Build.VERSION.SDK_INT>=29)
                                android.view.inspector.WindowInspector.getGlobalWindowViews().any { it!==activityRoot && it.hasWindowFocus() }
                            else !activityRoot.hasWindowFocus()
                        }
                    }
                }
                instrument.sendStatus(0,android.os.Bundle().apply { putString("stage","closing-episode-panel-$iteration") })
                when(iteration) {
                    0 -> instrument.uiAutomation.executeShellCommand("input keyevent 4").use { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes() }
                    1 -> {
                        waitForPlayerWindowTransition()
                        val decor=ui.activity.window.decorView
                        val xy=IntArray(2)
                        ui.runOnIdle { decor.getLocationOnScreen(xy) }
                        val command="input tap ${xy[0]+decor.width/4} ${xy[1]+decor.height/2}"
                        instrument.uiAutomation.executeShellCommand(command).use { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes() }
                    }
                    else -> ui.onNodeWithContentDescription("关闭").performClick()
                }
                ui.waitUntil(5000) { ui.onAllNodesWithTag("fullscreenEpisodePanel").fetchSemanticsNodes().isEmpty() }
                if(android.os.Build.VERSION.SDK_INT>=29) ui.waitUntil(5000) {
                    android.view.inspector.WindowInspector.getGlobalWindowViews().size==windowsBefore
                }
                ui.runOnIdle { view(ui.activity.window.decorView)!!.apply { controllerShowTimeoutMs=0;showController() } }
                ui.onNodeWithText("全部选集").performClick()
                ui.onNodeWithTag("fullscreenEpisodePanel").assertIsDisplayed()
            }
            assertEquals("Opening the glass panel must not recreate playback",created,PlaybackMetrics.created)
            ui.onNodeWithTag("playbackEpisodeRanges").performScrollToNode(hasTestTag("playbackRange:9"))
            ui.onNodeWithTag("playbackRange:9").performClick()
            ui.onNodeWithTag("playbackEpisodes").assertHeightIsAtLeast(48.dp)
            ui.onNodeWithText("第451集").assertIsDisplayed()
            ui.onNodeWithTag("playbackEpisodes").performScrollToIndex(49)
            ui.onNodeWithText("第500集").assertIsDisplayed()
            captureUi(ui,"player-episodes-500")
            ui.onNodeWithTag("playbackCurrent").performClick()
            ui.onNodeWithText("第1集").assertIsDisplayed().assertIsSelected()
            captureUi(ui,"player-episodes")
            ui.onNodeWithTag("playbackEpisodeRanges").performScrollToNode(hasTestTag("playbackRange:9"))
            ui.onNodeWithTag("playbackRange:9").performClick()
            ui.onNodeWithTag("playbackEpisodes").performScrollToIndex(49)
            val nextFrames=PlaybackMetrics.frames
            ui.onNodeWithText("第500集").performClick()
            ui.waitUntil(20000) { model.state.value.playback?.episode?.name=="第500集" && PlaybackMetrics.frames>nextFrames }
            // A new session intentionally hides controls. Wait for that effect, then reveal them.
            ui.waitUntil(5000) {
                ui.runOnUiThread { view(ui.activity.window.decorView)?.apply { player?.pause();controllerShowTimeoutMs=0;showController() } }
                ui.onAllNodesWithContentDescription("上一集").fetchSemanticsNodes().isNotEmpty()
            }
            ui.onNodeWithTag("fullscreenTitle").assertTextEquals("第500集 · 星河漫游").assertIsDisplayed()
            ui.onNodeWithText("全部选集").performClick()
            ui.onNodeWithText("第500集").assertIsDisplayed().assertIsSelected()
            ui.onNodeWithContentDescription("关闭").performClick()
            ui.runOnIdle { view(ui.activity.window.decorView)!!.apply { controllerShowTimeoutMs=0;showController() } }
            ui.onNodeWithContentDescription("上一集").assertIsEnabled()
            ui.onNodeWithContentDescription("退出全屏").performClick()
            if(ui.activity.resources.configuration.smallestScreenWidthDp<600) {
                ui.waitUntil(5000) { ui.activity.window.decorView.width<ui.activity.window.decorView.height }
            } else {
                // Large-screen Android may retain landscape after leaving fullscreen.
                ui.onNodeWithTag("playerSidePanel").assertIsDisplayed()
            }
            ui.runOnIdle {
                assertEquals(initialBrightness,ui.activity.window.attributes.screenBrightness,0f)
                assertFalse(view(ui.activity.window.decorView)!!.verticalGesturesEnabled)
            }
            ui.runOnIdle { view(ui.activity.window.decorView)!!.player!!.apply { seekTo(duration);play() } }
            ui.waitUntil(10000) { model.state.value.playback?.let { it.duration>0 && it.position>=it.duration }==true }
            val completedKey=model.state.value.playback!!.key
            ui.onNodeWithContentDescription("返回选集").performClick()
            ui.waitUntil(10000) { model.state.value.playback==null && PlaybackMetrics.created==PlaybackMetrics.released }
            ui.waitUntil(10000) { model.state.value.saved.history.any { it.playback.key==completedKey && watchFraction(it.playback)==1f } }
            kotlinx.coroutines.runBlocking {
                val persisted=Storage(ui.activity.application).read().history.first { it.playback.key==completedKey }
                assertEquals(1f,watchFraction(persisted.playback)!!,0f)
                assertEquals(0L,HistoryGroups.resume(persisted).position)
            }
        } finally { ui.runOnUiThread { ui.activity.viewModelStore.clear() };server.shutdown() }
    }
}
