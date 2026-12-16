package org.streampocket

import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.mockwebserver.*
import org.junit.*
import org.junit.Assert.*
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList

@androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
class LiveDeviceTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    @Test fun liveEntrySearchGroupsSourceSwitchPlaybackAndRelease() {
        val server=MockWebServer().apply { start() }
        val base="http://live.test:${server.port}"
        val calls=CopyOnWriteArrayList<String>()
        val assets=InstrumentationRegistry.getInstrumentation().context.assets
        server.dispatcher=object:Dispatcher() {
            override fun dispatch(request:RecordedRequest):MockResponse {
                val path=request.requestUrl!!.encodedPath;calls+=path
                return when(path) {
                    "/recommend" -> MockResponse().setBody("{\"subjects\":[]}")
                    "/one.m3u" -> MockResponse().setBody("#EXTM3U\n#EXTINF:-1 group-title=\"新闻\",新闻频道\n$base/test.m3u8\n#EXTINF:-1 group-title=\"体育\",体育频道\n$base/test.m3u8?channel=2\n")
                    "/two.m3u" -> MockResponse().setBody("#EXTM3U\n#EXTINF:-1,文化频道\n$base/test.m3u8?channel=3\n")
                    "/bad.m3u" -> MockResponse().setResponseCode(503)
                    "/slow.m3u" -> MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
                    else -> try { MockResponse().setBody(okio.Buffer().write(assets.open(path.removePrefix("/")).use { it.readBytes() })) } catch(_:Exception) { MockResponse().setResponseCode(404) }
                }
            }
        }
        val first=Source("电视直播","$base/one.m3u",SourceKind.LIVE)
        val second=Source("地方频道","$base/two.m3u",SourceKind.LIVE)
        val bad=Source("暂时不可用","$base/bad.m3u",SourceKind.LIVE)
        val slow=Source("加载中的来源","$base/slow.m3u",SourceKind.LIVE)
        val disabled=Source("停用来源","$base/disabled.m3u",SourceKind.LIVE)
        ui.runOnUiThread { ui.activity.viewModelStore.clear() }
        runBlocking { Storage(ui.activity.application).write(Saved(allowHttp=true,subscriptions=listOf(Subscription("live","IPTV","$base/sub",1,listOf(first,second,bad,slow,disabled))),disabled=setOf(disabled.key))) }
        lateinit var model:AppModel
        ui.runOnUiThread {
            model=ViewModelProvider(ui.activity,object:ViewModelProvider.Factory {
                override fun <T:ViewModel> create(modelClass:Class<T>):T {
                    @Suppress("UNCHECKED_CAST") return AppModel(ui.activity.application,object:Dns { override fun lookup(hostname:String)=listOf(InetAddress.getByName("127.0.0.1")) },{_,_,_->"$base/recommend"}) as T
                }
            })[AppModel::class.java]
            ThemePreference.write(ui.activity,if(InstrumentationRegistry.getArguments().getString("appearance")=="dark") ThemeMode.DARK else ThemeMode.LIGHT)
            ui.activity.setContent { PocketTheme { Pocket(model) } }
        }
        try {
            ui.waitUntil(10000) { !model.state.value.loading }
            ui.onNodeWithText("直播").assertDoesNotExist()
            ui.onNodeWithTag("nav:1").performClick()
            ui.onNodeWithTag("openLive").assertIsDisplayed().performClick()
            ui.waitUntil(10000) { !model.state.value.liveLoading && model.state.value.liveChannels.size==2 }
            ui.onNodeWithTag("liveChannel:新闻频道").assertIsDisplayed()
            val heading = ui.onNodeWithTag("liveHeading").fetchSemanticsNode().boundsInRoot
            val picker = ui.onNodeWithTag("liveSourcePicker").fetchSemanticsNode().boundsInRoot
            val refresh = ui.onNodeWithTag("liveRefresh").fetchSemanticsNode().boundsInRoot
            assertTrue("Live actions must clear the title", heading.bottom < refresh.top)
            assertTrue("Source and refresh targets must be separate", picker.right < refresh.left)
            captureUi(ui,"live-channels")
            ui.onNodeWithTag("openSearch").performClick()
            ui.onNodeWithTag("searchInput").performTextInput("体育")
            ui.onNodeWithTag("searchInput").performImeAction()
            ui.onNodeWithTag("liveChannel:新闻频道").assertDoesNotExist()
            // Filtering must keep the original playlist number used by the player and its channel picker.
            ui.onNodeWithTag("liveChannel:体育频道").assertIsDisplayed().assert(hasText("频道序号 2") and hasText("体育频道"))
            assertFalse(model.state.value.searching)
            ui.onNodeWithContentDescription("清空频道搜索").performClick()
            ui.onNodeWithTag("liveGroup:新闻").performClick()
            ui.onNodeWithTag("liveChannel:体育频道").assertDoesNotExist()
            val frames=PlaybackMetrics.frames
            ui.onNodeWithTag("liveChannel:新闻频道").performClick()
            ui.waitUntil(30000) { PlaybackMetrics.frames>frames }
            assertEquals(SourceKind.LIVE,model.state.value.playback?.video?.source?.kind)
            fun player(v: android.view.View = ui.activity.window.decorView): GesturePlayerView? =
                if (v is GesturePlayerView) v else if (v is android.view.ViewGroup)
                    (0 until v.childCount).firstNotNullOfOrNull { player(v.getChildAt(it)) } else null
            fun awaitChannel(title: String, beforeFrames: Long) {
                // The previous player's ready state can overlap the new model for one frame.
                ui.waitUntil(15000) {
                    ui.runOnUiThread {
                        val current = model.state.value.playback
                        val p = player()?.player
                        current?.video?.title == title && PlaybackMetrics.frames > beforeFrames &&
                            p?.playbackState == androidx.media3.common.Player.STATE_READY &&
                            p.currentMediaItem?.localConfiguration?.uri?.toString() == current.episode.url &&
                            ui.activity.hasWindowFocus()
                    }
                }
                ui.runOnIdle {
                    assertFalse(player()!!.player!!.playWhenReady)
                    assertFalse(model.state.value.playback!!.autoPlay)
                    assertEquals(1L, PlaybackMetrics.created - PlaybackMetrics.released)
                }
            }
            val firstSession = model.state.value.playback!!.sessionId
            ui.onNodeWithText("上一台").assertIsNotEnabled()
            ui.onNodeWithText("换台").performScrollTo().performClick()
            ui.onNodeWithTag("playerChannel:0").assertIsSelected().performClick()
            waitForPlayerWindowTransition()
            assertEquals(firstSession, model.state.value.playback!!.sessionId)
            ui.runOnIdle { player()!!.player!!.pause() }
            val newsFrames = PlaybackMetrics.frames
            ui.onNodeWithText("下一台").performScrollTo().performClick()
            awaitChannel("体育频道", newsFrames)
            ui.onNodeWithText("下一台").assertIsNotEnabled()
            fun revealControl(description:String) {
                if(ui.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isEmpty()) {
                    ui.onNodeWithTag("videoViewport").performTouchInput { click(percentOffset(.25f, .33f)) }
                }
                ui.waitUntil(5000) { ui.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty() }
            }
            revealControl("横屏全屏")
            ui.onNodeWithContentDescription("横屏全屏").performClick()
            ui.waitUntil(5000) { ui.activity.window.decorView.width>ui.activity.window.decorView.height }
            waitForPlayerWindowTransition()
            revealControl("退出全屏")
            ui.onNodeWithTag("fullscreenTitle").assertTextEquals("体育频道").assertIsDisplayed()
            ui.onNodeWithText("换台").performClick()
            ui.onNodeWithTag("playerChannel:1").assertIsSelected().assert(hasText("频道序号 2") and hasText("体育频道"))
            captureUi(ui,"live-player-channels")
            val sportsFrames = PlaybackMetrics.frames
            ui.onNodeWithTag("playerChannel:0").performClick()
            awaitChannel("新闻频道", sportsFrames)
            waitForPlayerWindowTransition()
            ui.runOnIdle { player()!!.player!!.play() }
            revealControl("退出全屏")
            ui.onNodeWithTag("fullscreenTitle").assertTextEquals("新闻频道").assertIsDisplayed()
            ui.onNodeWithText("全部选集").assertDoesNotExist()
            ui.onNodeWithContentDescription("退出全屏").performClick()
            ui.onNodeWithContentDescription("返回频道").performClick()
            ui.waitUntil(15000) { model.state.value.playback==null && PlaybackMetrics.created==PlaybackMetrics.released && PlaybackMetrics.samplers==0 && MediaCallOwner.active.get()==0 }
            ui.onNodeWithTag("liveChannel:新闻频道").assertIsDisplayed()
            assertEquals(1,calls.count { it=="/one.m3u" })
            ui.onNodeWithTag("liveSourcePicker").performClick()
            ui.onNodeWithTag("liveSource:${disabled.key}").assertDoesNotExist()
            captureUi(ui,"live-sources")
            ui.onNodeWithTag("liveSource:${second.key}").performClick()
            ui.waitUntil(10000) { !model.state.value.liveLoading && model.state.value.liveSourceKey==second.key }
            ui.onNodeWithTag("liveChannel:文化频道").assertIsDisplayed()
            ui.onNodeWithTag("liveRefresh").performClick()
            ui.waitUntil(10000) { !model.state.value.liveLoading && calls.count { it=="/two.m3u" }==2 }
            ui.onNodeWithTag("liveSourcePicker").performClick();ui.onNodeWithTag("liveSource:${bad.key}").performClick()
            ui.waitUntil(10000) { model.state.value.liveError!=null }
            ui.onNodeWithText("重试").assertIsDisplayed()
            assertFalse(calls.contains("/disabled.m3u"))
            ui.onNodeWithTag("liveSourcePicker").performClick();ui.onNodeWithTag("liveSource:${slow.key}").performClick()
            ui.waitUntil(5000) { calls.contains("/slow.m3u") && model.state.value.liveLoading }
            ui.onNodeWithContentDescription("返回直播").performClick()
            ui.onNodeWithContentDescription("返回订阅").performClick()
            ui.onNodeWithTag("openLive").assertIsDisplayed()
            ui.waitUntil(5000) { !model.state.value.liveLoading && model.activeSearchCalls()==0 }
        } finally { ui.runOnUiThread { model.stopPlayback();ui.activity.viewModelStore.clear() };server.shutdown() }
    }
}
