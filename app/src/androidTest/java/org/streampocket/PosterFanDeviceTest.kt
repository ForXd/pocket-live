// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.net.InetAddress
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.mockwebserver.*
import org.junit.*
import org.junit.Assert.*

class PosterFanDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val server = MockWebServer()
    private lateinit var model: AppModel
    private val args = InstrumentationRegistry.getArguments()
    private val capture = args.getString("designCapture") == "true"
    private val history = listOf(42 to "盗梦空间", 31 to "天使爱美丽", 7 to "隐秘的角落", 39 to "小森林 夏秋篇", 1 to "请回答1988")
    private val feed = listOf(16 to "情书", 9 to "霸王别姬", 8 to "肖申克的救赎", 0 to "漫长的季节", 3 to "甄嬛传", 4 to "琅琊榜", 12 to "星际穿越")

    @Before fun setup() {
        server.start()
        val base = "http://fixture.test:${server.port}"
        val source = Source("高清片库", "$base/api")
        val sources = listOf(source,Source("家庭影院","$base/other"))
        val records = history.mapIndexed { i, (id, title) ->
            val video = Video(source, id.toString(), title, if(i==0) "2010   美国 英国   148 分钟" else "",
                poster="$base/$id.jpg",rating=if (i==0) 9.4 else null)
            val episode = Episode(if (i==2) "第5集" else "正片","$base/$id.mp4")
            History(Playback(video, episode, listOf(2912L,2178L,1104L,723L,890L)[i]*1000,
                duration=listOf(8880L,7320L,3000L,6660L,4900L)[i]*1000), System.currentTimeMillis()-i*46000000L)
        }
        val dir=File(ui.activity.getExternalFilesDir(null),"fan")
        val assets=InstrumentationRegistry.getInstrumentation().context.assets
        server.dispatcher=object: Dispatcher() {
            override fun dispatch(request:RecordedRequest):MockResponse {
                val url=request.requestUrl!!
                val path=url.encodedPath
                val id=url.queryParameter("ids") ?: "42"
                val title=(history+feed).find { it.first.toString()==id }?.second ?: "盗梦空间"
                val file=File(dir,path.substringAfterLast('/'))
                return when {
                    path.endsWith(".jpg") -> {
                        val bytes=if(capture && file.isFile) file.readBytes() else assets.open("editorial-poster.jpg").use { it.readBytes() }
                        MockResponse().setHeader("Content-Type","image/jpeg").setBody(okio.Buffer().write(bytes))
                    }
                    path.endsWith(".mp4") -> MockResponse().setHeader("Content-Type","video/mp4")
                        .setBody(okio.Buffer().write(assets.open("test.mp4").use { it.readBytes() }))
                    path=="/feed" -> MockResponse().setBody("""{"subjects":[${feed.mapIndexed { i,(key,name) ->
                        """{"id":"$key","title":"$name","rate":"${listOf("8.9","9.2","9.7","9.4","9.3","9.4","9.4")[i]}","cover":"$base/$key.jpg"}"""
                    }.joinToString(",")}]}""")
                    path=="/synopsis" -> MockResponse().setBody("""<span property="v:summary">一封寄往旧址的信，意外地等来了回音。两个人在往来的信件中，逐渐拼凑出各自记忆里的往事。</span>""")
                    else -> MockResponse().setBody("""{"list":[{"vod_id":"$id","vod_name":"$title","vod_year":"2010","vod_class":"剧情,科幻,悬疑","vod_score":"9.4","vod_pic":"$base/$id.jpg","vod_content":"柯布擅长潜入梦境，窃取藏在潜意识深处的秘密。这一次，他要在层层相扣的梦里，悄悄种下一个念头。随着梦境越来越深，记忆与现实的边界也越来越模糊。","vod_play_from":"高清线路","vod_play_url":"正片${'$'}$base/$id.mp4"}]}""")
                }
            }
        }
        ui.runOnUiThread { ui.activity.viewModelStore.clear() }
        runBlocking { Storage(ui.activity.application).write(Saved(
            subscriptions=listOf(Subscription("fixture","测试片库","$base/sub",1,sources)),history=records,allowHttp=true)) }
        ui.runOnUiThread {
            model=ViewModelProvider(ui.activity, object: ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T: ViewModel> create(modelClass: Class<T>): T = AppModel(ui.activity.application,
                    object: Dns { override fun lookup(hostname: String) = listOf(InetAddress.getByName("127.0.0.1")) },
                    {_,_,_->"$base/feed"},synopsisUrl={"$base/synopsis"}) as T
            })[AppModel::class.java]
            val mode=if(args.getString("appearance")=="dark") ThemeMode.DARK else ThemeMode.LIGHT
            ui.activity.setContent { PocketTheme(mode) { Pocket(model) } }
        }
        ui.waitUntil(10000) { model.state.value.recommendations.isNotEmpty() }
    }

    @After fun close() {
        ui.runOnUiThread { ui.activity.viewModelStore.clear() }
        server.shutdown()
    }

    private fun snapshot(name: String) { if (capture) captureUi(ui, name) }

    @Test fun homeShowsBothTabsAndFiltersWithoutMovingThePoster() {
        val poster = ui.onNodeWithTag("spotlightPoster", useUnmergedTree = true)
        val search = ui.onNodeWithTag("openSearch")
        ui.onNodeWithTag("browseChannels").assertDoesNotExist()
        ui.onNodeWithText("口袋片源").assertDoesNotExist()
        ui.onNodeWithText("直播").assertDoesNotExist()
        val coverBounds = poster.getUnclippedBoundsInRoot()
        val searchBounds = search.getUnclippedBoundsInRoot()
        snapshot("home")
        ui.onNodeWithText("分类").assertIsDisplayed().assertIsNotSelected()
        val channel = ui.onNodeWithText("推荐").assertIsSelected().getUnclippedBoundsInRoot()
        assertEquals(coverBounds, poster.getUnclippedBoundsInRoot())
        assertEquals(searchBounds, search.getUnclippedBoundsInRoot())
        ui.onNodeWithTag("recommendType:tv").assertIsDisplayed().assertIsSelected()
        val strip = ui.onNodeWithTag("recommendChartStrip")
        if (ui.onAllNodesWithTag("recommendFilterPane").fetchSemanticsNodes().isEmpty()) {
            val title = ui.onNodeWithTag("spotlightTitle").getUnclippedBoundsInRoot()
            val types = ui.onNodeWithTag("recommendTypes").getUnclippedBoundsInRoot()
            val quick = strip.assertIsDisplayed().getUnclippedBoundsInRoot()
            val dock = ui.onNodeWithTag("mainNavigation").getUnclippedBoundsInRoot()
            assertTrue("Channels stay above the poster", channel.bottom <= coverBounds.top)
            assertTrue("Types follow the title", title.bottom <= types.top)
            assertTrue("Separate the quick charts from the types", types.bottom <= quick.top || types.right <= quick.left)
            val grid = ui.onNodeWithTag("recommendationGrid").getUnclippedBoundsInRoot()
            val limit = if (dock.top > channel.bottom) minOf(dock.top, grid.bottom) else grid.bottom
            assertTrue("Charts $quick must clear the dock and system bars ($limit)", quick.bottom <= limit)
            assertTrue("Charts must stay inside the feed", quick.left >= grid.left && quick.right <= grid.right)
        } else {
            strip.assertDoesNotExist()
        }
        if (ui.onAllNodesWithTag("recommendFilterPane").fetchSemanticsNodes().isEmpty()) {
            ui.onNodeWithTag("recommendCategoryPicker").assertIsDisplayed().performClick()
            ui.onNodeWithTag("recommendCategory:movie:热门").assertDoesNotExist()
            ui.onNodeWithTag("recommendCategory:tv:热门").assertIsSelected()
            snapshot("directory")
            ui.onNodeWithContentDescription("关闭").performClick()
            strip.assertIsDisplayed()
        }
        assertEquals(searchBounds, search.getUnclippedBoundsInRoot())
        assertEquals(coverBounds, poster.getUnclippedBoundsInRoot())
        ui.onNodeWithTag("spotlightTitle").assertTextContains("盗梦空间")
        assertNull(model.state.value.playback)
        if (capture) {
            ui.onNodeWithTag("posterFan").performTouchInput { swipeLeft() }
            snapshot("secondary")
            ui.onNodeWithTag("recommendationGrid").performTouchInput { swipeUp() }
            snapshot("grid")
        }
    }

    @Test fun changeCoverCancelAndResumeTheSelectedWork() {
        val fan=ui.onNodeWithTag("posterFan")
        val title=ui.onNodeWithTag("spotlightTitle")
        title.assertTextContains("盗梦空间")
        snapshot("home")
        fan.performTouchInput { down(center); moveBy(Offset(-width * .31f,0f)); cancel() }
        title.assertTextContains("盗梦空间")
        fan.performTouchInput { swipe(center, center - Offset(width * .36f, 0f), 350) }
        title.assertTextContains("天使爱美丽")
        fan.performTouchInput { click(Offset(width * .16f,centerY)) }
        title.assertTextContains("盗梦空间")
        fan.performTouchInput { swipe(center, center + Offset(width * .36f, 0f), 350) }
        title.assertTextContains("请回答1988")
        val play=ui.onNodeWithTag("homeResume").assertHeightIsAtLeast(48.dp)
        play.performScrollTo().performClick()
        ui.waitUntil(5000) { model.state.value.playback?.video?.id=="1" }
        assertEquals("正片",model.state.value.playback?.episode?.name)
    }

    @Test fun suggestedTitleStartsAnotherSearchOnlyOnTap() {
        ui.onNodeWithTag("spotlightTitle").performClick()
        ui.waitUntil(8000) { model.state.value.detail != null }
        ui.onNodeWithTag("detailSearchSources").performScrollTo().performClick()
        ui.waitUntil(10000) { !model.state.value.searching && model.state.value.results.isNotEmpty() }
        ui.onNodeWithTag("searchResults").performScrollToNode(hasTestTag("suggestedSearchTitles"))
        assertEquals("盗梦空间", model.state.value.searchQuery)
        ui.onNodeWithTag("suggestedSearch:16").performScrollTo().performClick()
        ui.waitUntil(8000) { model.state.value.searchQuery == "情书" }
        assertNull(model.state.value.playback)
        assertNull(model.state.value.detail)
    }

    @Test fun detailSearchHistoryAndDisabledResume() {
        ui.onNodeWithTag("spotlightTitle").performClick()
        ui.waitUntil(8000) { model.state.value.detail!=null }
        snapshot("detail")
        ui.onNodeWithTag("detailSearchSources").performScrollTo().performClick()
        ui.waitUntil(10000) { model.state.value.results.isNotEmpty() }
        snapshot("collapsed")
        ui.onNodeWithTag("searchVideo:42").performClick()
        ui.waitUntil(12000) { model.state.value.probes.isNotEmpty() && !model.state.value.probeRunning }
        snapshot("search")
        ui.onNodeWithTag("nav:2").performClick()
        ui.onNodeWithTag("historyGroups").assertIsDisplayed()
        snapshot("history")
        ui.runOnIdle { model.setContinueWatching(false) }
        ui.waitUntil(5000) { !model.state.value.saved.showContinueWatching }
        ui.onNodeWithTag("nav:0").performClick()
        ui.onNodeWithContentDescription("返回推荐").assertIsDisplayed().performClick()
        ui.waitUntil(5000) { ui.onAllNodesWithTag("spotlightTitle").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("homeResume").assertDoesNotExist()
        ui.onNodeWithTag("spotlightTitle").assertTextContains("情书")
        snapshot("recommend")
        ui.onNodeWithTag("spotlightTitle").performClick()
        ui.waitUntil(5000) { model.state.value.recommendPreview!=null }
        snapshot("preview")
        ui.onNodeWithTag("searchRecommendationSources").performScrollTo().assertIsDisplayed()
        assertNull(model.state.value.playback)
    }
}
