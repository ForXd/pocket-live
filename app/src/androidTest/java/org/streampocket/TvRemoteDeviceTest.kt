// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import android.content.pm.PackageManager
import android.view.KeyEvent.*
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.mockwebserver.*
import okio.Buffer
import org.junit.*
import org.junit.Assert.*
import java.net.InetAddress

@androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
class TvRemoteDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val instrument = InstrumentationRegistry.getInstrumentation()
    private val server = MockWebServer()
    private lateinit var model: AppModel
    private lateinit var source: Source

    @Before fun setup() {
        Assume.assumeTrue(ui.activity.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK))
        server.start()
        val base = "http://fixture.test:${server.port}"
        source = Source("家庭影院", "$base/api")
        val live = Source("电视直播", "$base/live.m3u", SourceKind.LIVE)
        val media = instrument.context.assets.open("gestures-video-only.mp4").use { it.readBytes() }
        val urls = (1..80).joinToString("#") { "第${it}集${'$'}$base/test.mp4?e=$it" }
        val feed = (1..12).joinToString(",") { """{"id":"$it","title":"星河漫游 $it","cover":"$base/$it.jpg","rate":"8.6"}""" }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl!!.encodedPath
                return when {
                    path == "/feed" -> MockResponse().setBody("""{"subjects":[$feed]}""")
                    path == "/synopsis" -> MockResponse().setBody("""<span property="v:summary">穿越银河，寻找家园。</span>""")
                    path == "/live.m3u" -> MockResponse().setBody("#EXTM3U\n#EXTINF:-1,新闻频道\n$base/test.mp4?a\n#EXTINF:-1,体育频道\n$base/test.mp4?b\n")
                    path.endsWith(".jpg") -> {
                        val i = path.substringAfter('/').substringBefore('.').toInt() % 3
                        val bytes = instrument.context.assets.open("review-$i.jpg").use { it.readBytes() }
                        MockResponse().setHeader("Content-Type", "image/jpeg").setBody(Buffer().write(bytes))
                    }
                    path == "/test.mp4" -> {
                        val start = request.getHeader("Range")?.removePrefix("bytes=")?.substringBefore('-')?.toIntOrNull() ?: 0
                        MockResponse().setHeader("Content-Type", "video/mp4").apply {
                            if (start > 0) setResponseCode(206).setHeader("Content-Range", "bytes $start-${media.lastIndex}/${media.size}")
                            setBody(Buffer().write(media, start, media.size - start))
                        }
                    }
                    else -> MockResponse().setBody("""{"list":[{"vod_id":"1","vod_name":"星河漫游","vod_pic":"$base/1.jpg","vod_play_from":"高清线路","vod_play_url":"$urls"}]}""")
                }
            }
        }
        ui.runOnUiThread { ui.activity.viewModelStore.clear() }
        runBlocking {
            Storage(ui.activity.application).write(Saved(allowHttp = true,
                subscriptions = listOf(Subscription("tv", "测试片库", "$base/sub", 1, listOf(source, live)))))
        }
        ui.runOnUiThread {
            model = ViewModelProvider(ui.activity, object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T = AppModel(ui.activity.application,
                    object : Dns { override fun lookup(hostname: String) = listOf(InetAddress.getByName("127.0.0.1")) },
                    { _, _, _ -> "$base/feed" }, synopsisUrl = { "$base/synopsis" }) as T
            })[AppModel::class.java]
            val mode = if (InstrumentationRegistry.getArguments().getString("appearance") == "light") ThemeMode.LIGHT else ThemeMode.DARK
            ui.activity.setContent { PocketTheme(mode) { Pocket(model) } }
        }
        ui.waitUntil(15000) { model.state.value.recommendations.isNotEmpty() }
    }

    @After fun close() {
        if (::model.isInitialized) {
            ui.runOnUiThread { ui.activity.viewModelStore.clear() }
            server.shutdown()
        }
    }

    private fun key(code: Int) {
        instrument.sendKeyDownUpSync(code)
        ui.waitForIdle()
    }
    private fun snapshot(name: String) {
        if (InstrumentationRegistry.getArguments().getString("designCapture") == "true") captureUi(ui, "tv-$name")
    }
    private fun playerView(v: View = ui.activity.window.decorView): GesturePlayerView? = when (v) {
        is GesturePlayerView -> v
        is ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { playerView(v.getChildAt(it)) }
        else -> null
    }

    @Test fun choosePosterAndReturnToSameFan() {
        snapshot("home")
        ui.onNodeWithText("推荐").assertIsFocused()
        key(KEYCODE_DPAD_DOWN)
        snapshot("fan")
        ui.onNodeWithTag("tvFan").assertIsFocused()
        key(KEYCODE_DPAD_RIGHT)
        val chosen = ui.onNodeWithTag("spotlightTitle").assertTextContains("星河漫游 2")
        key(KEYCODE_DPAD_CENTER)
        ui.onNodeWithTag("searchRecommendationSources").assertIsFocused()
        snapshot("preview")
        key(KEYCODE_BACK)
        ui.onNodeWithTag("tvFan").assertIsFocused()
        chosen.assertTextContains("星河漫游 2")
        repeat(3) { key(KEYCODE_DPAD_DOWN) }
        val gridPoster = ui.onNode(isFocused()).fetchSemanticsNode().id
        key(KEYCODE_DPAD_RIGHT)
        assertNotEquals(gridPoster, ui.onNode(isFocused()).fetchSemanticsNode().id)
        snapshot("grid")
        key(KEYCODE_DPAD_CENTER)
        ui.onNodeWithTag("searchRecommendationSources").assertIsFocused()
        key(KEYCODE_BACK)
        ui.onNode(isFocused() and hasAnyAncestor(hasTestTag("recommendationGrid"))).assertIsDisplayed()
    }

    @Test fun liveHiddenControlsAndChannelKeys() {
        ui.runOnIdle { model.loadLive() }
        ui.waitUntil(10000) { model.state.value.liveChannels.size == 2 }
        val before = PlaybackMetrics.frames
        ui.runOnIdle { model.playLive(model.state.value.liveChannels.first()) }
        ui.waitUntil(15000) { PlaybackMetrics.frames > before }
        ui.onNodeWithTag("tvTransport").assertIsFocused()
        ui.runOnIdle { assertTrue(playerView()!!.player!!.playWhenReady) }
        ui.mainClock.advanceTimeBy(5500)
        snapshot("hidden")
        ui.onNodeWithTag("tvActions").assertDoesNotExist()
        key(KEYCODE_DPAD_DOWN)
        ui.onNodeWithText("换台").assertIsFocused()
        key(KEYCODE_DPAD_UP)
        key(KEYCODE_DPAD_RIGHT)
        ui.waitUntil(5000) { model.state.value.playback?.video?.title == "体育频道" }
        ui.onNodeWithText("选集").assertDoesNotExist()
        ui.onNodeWithText("换源").assertDoesNotExist()
        snapshot("live")
        key(KEYCODE_DPAD_DOWN)
        key(KEYCODE_DPAD_CENTER)
        ui.onNodeWithTag("playerChannel:1").assertIsFocused()
        key(KEYCODE_DPAD_UP)
        key(KEYCODE_DPAD_CENTER)
        ui.waitUntil(5000) { model.state.value.playback?.video?.title == "新闻频道" }
        key(KEYCODE_BACK)
        ui.onNodeWithText("进入全屏").assertIsDisplayed()
        key(KEYCODE_BACK)
        ui.waitUntil(5000) { model.state.value.playback == null }
    }

    @Test fun searchPlaySeekOpenDrawersAndBackInStages() {
        repeat(2) { key(KEYCODE_DPAD_RIGHT) }
        ui.onNodeWithTag("openSearch").assertIsFocused()
        key(KEYCODE_DPAD_CENTER)
        val field = ui.onNodeWithTag("searchInput").assertIsFocused()
        field.performTextInput("星河漫游")
        snapshot("input")
        field.performImeAction()
        ui.waitUntil(10000) { ui.onAllNodesWithTag("searchVideo:1").fetchSemanticsNodes().isNotEmpty() }
        snapshot("results")
        val header = ui.onNodeWithTag("searchVideo:1").assertIsFocused()
        key(KEYCODE_DPAD_LEFT)
        ui.onNodeWithTag("searchPoster:1").assertIsFocused()
        key(KEYCODE_DPAD_CENTER)
        ui.waitUntil(10000) { model.state.value.detail != null }
        ui.onNodeWithTag("detailPlay").assertIsFocused()
        snapshot("detail")
        key(KEYCODE_BACK)
        ui.waitUntil(5000) { ui.onAllNodesWithTag("searchPoster:1").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("searchPoster:1").assertIsFocused()
        key(KEYCODE_DPAD_RIGHT)
        header.assertIsFocused()
        key(KEYCODE_DPAD_CENTER)
        ui.waitUntil(20000) { ui.onAllNodes(hasTestTag("sourceChoice:${source.key}:1") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        key(KEYCODE_DPAD_DOWN)
        snapshot("source")
        val sourceRow = ui.onNodeWithTag("sourceChoice:${source.key}:1").assertIsFocused()
        val frames = PlaybackMetrics.frames
        key(KEYCODE_DPAD_CENTER)
        ui.waitUntil(20000) { PlaybackMetrics.frames > frames && model.state.value.detail != null }
        val view = ui.runOnIdle { playerView()!! }
        val player = ui.runOnIdle { view.player!! }
        ui.onNodeWithTag("tvTransport").assertIsFocused()
        key(KEYCODE_DPAD_CENTER)
        val start = ui.runOnIdle { assertFalse(player.playWhenReady); player.currentPosition }
        key(KEYCODE_DPAD_RIGHT)
        ui.runOnIdle { assertEquals(start + 10000, player.currentPosition) }
        snapshot("playback")
        key(KEYCODE_DPAD_DOWN)
        ui.onNodeWithText("选集").assertIsFocused()
        key(KEYCODE_DPAD_CENTER)
        snapshot("episodes")
        ui.onNodeWithTag("fullscreenEpisodePanel").assertIsDisplayed()
        ui.onNode(hasText("第1集") and isFocused()).assertIsDisplayed()
        key(KEYCODE_DPAD_RIGHT)
        ui.onNode(hasText("第2集") and isFocused()).assertIsDisplayed()
        key(KEYCODE_BACK)
        ui.onNodeWithTag("tvTransport").assertIsFocused()
        key(KEYCODE_DPAD_DOWN)
        key(KEYCODE_DPAD_RIGHT)
        ui.onNodeWithText("换源").assertIsFocused()
        key(KEYCODE_DPAD_CENTER)
        ui.onNodeWithTag("alternativePanel").assertIsDisplayed()
        key(KEYCODE_BACK)
        key(KEYCODE_BACK)
        snapshot("inline")
        ui.onNodeWithText("进入全屏").assertIsDisplayed()
        ui.runOnIdle {
            assertSame(view, playerView())
            assertSame(player, view.player)
            assertEquals(start + 10000, player.currentPosition)
        }
        key(KEYCODE_DPAD_DOWN)
        key(KEYCODE_DPAD_CENTER)
        ui.onNodeWithText("退出全屏").assertIsDisplayed()
        key(KEYCODE_DPAD_DOWN)
        key(KEYCODE_DPAD_CENTER)
        key(KEYCODE_DPAD_RIGHT)
        key(KEYCODE_DPAD_CENTER)
        ui.waitUntil(5000) { model.state.value.playback?.episode?.name == "第2集" }
        ui.onNodeWithTag("tvTransport").assertIsFocused()
        key(KEYCODE_BACK)
        key(KEYCODE_BACK)
        ui.waitUntil(5000) { model.state.value.playback == null }
        sourceRow.assertIsFocused()
    }
}
