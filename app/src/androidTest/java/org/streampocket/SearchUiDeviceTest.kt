package org.streampocket

import androidx.compose.ui.graphics.asAndroidBitmap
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

class SearchUiDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    @Test fun relevanceCategoriesAliasesAndCatalogSearch() {
        val server = MockWebServer().apply { start() }
        val base = "http://search.test:${server.port}"
        val source = Source("光影片库", "$base/api")
        val slow = Source("慢速直播", "http://slow.test:${server.port}/playlist", SourceKind.LIVE)
        ui.runOnUiThread { ui.activity.viewModelStore.clear() }
        runBlocking { Storage(ui.activity.application).write(Saved(allowHttp=true, subscriptions=listOf(
            Subscription("search", "我的片库", "$base/sub", 1, listOf(source,slow))))) }
        val requests = java.util.concurrent.CopyOnWriteArrayList<RecordedRequest>()
        val slowSearch=java.util.concurrent.CountDownLatch(1)
        val firstSearch=java.util.concurrent.CountDownLatch(1)
        server.dispatcher = object:Dispatcher() {
            override fun dispatch(request:RecordedRequest):MockResponse {
                requests.add(request)
                val url=request.requestUrl!!
                if(url.encodedPath=="/playlist") {
                    slowSearch.await(20,java.util.concurrent.TimeUnit.SECONDS)
                    return MockResponse().setBody("#EXTM3U")
                }
                if(url.queryParameter("wd")!=null) firstSearch.await(20,java.util.concurrent.TimeUnit.SECONDS)
                if(url.encodedPath=="/poster") return MockResponse().setHeader("Content-Type","image/jpeg").setBody(okio.Buffer().write(
                    InstrumentationRegistry.getInstrumentation().context.assets.open("editorial-poster.jpg").use { it.readBytes() }))
                if(url.encodedPath=="/recommend") return MockResponse().setBody("""{"subjects":[]}""")
                if(url.queryParameter("ids")!=null) return MockResponse().setBody("""{"list":[{"vod_content":"星河故事","vod_play_from":"线路一","vod_play_url":"正片${'$'}$base/movie.mp4"}]}""")
                if(url.queryParameter("t")=="7") return MockResponse().setBody("""{"list":[{"vod_id":"love","vod_name":"星河之恋","type_id":7,"vod_pic":"$base/poster"}]}""")
                if(url.queryParameter("t")=="2") return MockResponse().setBody("""{"list":[{"vod_id":"series","vod_name":"星河 第二季","type_id":2,"type_name":"国产剧","vod_class":"悬疑,犯罪","vod_pic":"$base/poster"}]}""")
                return MockResponse().setBody("""{"class":[{"type_id":1,"type_name":"电影"},{"type_id":2,"type_name":"电视剧"},{"type_id":7,"type_name":"爱情片"}],"list":[
                    {"vod_id":"noise","vod_name":"山海之间","type_name":"动作片","vod_width":3840,"vod_height":2160,"vod_pic":"$base/poster"},
                    {"vod_id":"series","vod_name":"星河 第二季","type_id":2,"type_name":"国产剧","vod_class":"悬疑,犯罪","vod_remarks":"更新至12集","vod_pic":"$base/poster"},
                    {"vod_id":"exact","vod_name":"星河","type_id":1,"type_name":"电影","vod_class":"爱情","vod_year":"2026","vod_remarks":"1080p","vod_pic":"$base/poster"},
                    {"vod_id":"alias","vod_name":"Galaxy","vod_sub":"星河","vod_pic":"$base/poster"}]}""")
            }
        }
        lateinit var model:AppModel
        ui.runOnUiThread {
            model=ViewModelProvider(ui.activity,object:ViewModelProvider.Factory {
                override fun <T:ViewModel> create(modelClass:Class<T>):T {
                    @Suppress("UNCHECKED_CAST")
                    return AppModel(ui.activity.application,object:Dns { override fun lookup(hostname:String)=listOf(InetAddress.getByName("127.0.0.1")) },{_,_,_->"$base/recommend"}) as T
                }
            })[AppModel::class.java]
            ThemePreference.write(ui.activity,if(InstrumentationRegistry.getArguments().getString("appearance")=="dark") ThemeMode.DARK else ThemeMode.LIGHT)
            ui.activity.setContent { PocketTheme { Pocket(model) } }
        }
        fun capture(name:String) {
            ui.waitForIdle(); android.os.SystemClock.sleep(400)
            val instrument=InstrumentationRegistry.getInstrumentation()
            val dir=java.io.File(instrument.targetContext.getExternalFilesDir(null),"search-v026-${InstrumentationRegistry.getArguments().getString("appearance","light")}").apply { mkdirs() }
            instrument.uiAutomation.takeScreenshot()?.let { b -> try { java.io.File(dir,"$name.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) } } finally { b.recycle() } }
        }
        fun top() { ui.onNodeWithTag("searchResults").performScrollToIndex(0) }
        try {
            ui.waitUntil(10000) { !model.state.value.loading }
            assertFalse(model.state.value.saved.searchHistoryEnabled)
            ui.onNodeWithTag("nav:3").performClick()
            ui.onNodeWithTag("settingsList").performScrollToNode(hasText("搜索历史"))
            ui.onNodeWithText("搜索历史").performClick()
            ui.waitUntil(10000) { model.state.value.saved.searchHistoryEnabled }
            ui.onNodeWithTag("nav:0").performClick()
            ui.onNodeWithTag("openSearch").performClick()
            ui.onNodeWithTag("searchInput").performTextReplacement("星河")
            // Commit the text edit and settle the trailing controls before freezing animation time.
            ui.onNodeWithContentDescription("开始搜索").assertIsEnabled()
            ui.mainClock.autoAdvance=false
            ui.onNodeWithContentDescription("开始搜索").performClick()
            ui.mainClock.advanceTimeBy(300)
            ui.onAllNodesWithTag("searchResultPlaceholder").onFirst().assertIsDisplayed()
            ui.onNodeWithContentDescription("取消搜索").assertIsDisplayed()
            ui.onNodeWithTag("searchProgress").assertIsDisplayed()
            ui.onNodeWithText("正在查找片源…").assertIsDisplayed()
            ui.onNodeWithText("暂未找到结果").assertDoesNotExist()
            val bar=ui.onNodeWithTag("searchProgress")
            assertTrue("Progress has its own row above the first skeleton",
                bar.getUnclippedBoundsInRoot().bottom < ui.onAllNodesWithTag("searchResultPlaceholder").onFirst().getUnclippedBoundsInRoot().top)
            val skeleton = ui.onAllNodesWithTag("searchResultPlaceholder").onFirst()
            val placeholderTop = skeleton.getUnclippedBoundsInRoot().top
            val skeletonFrame = skeleton.captureToImage().asAndroidBitmap()
            val firstFrame=bar.captureToImage().asAndroidBitmap()
            ui.mainClock.advanceTimeBy(420)
            assertFalse("Waiting indicator advances before the first response",firstFrame.sameAs(bar.captureToImage().asAndroidBitmap()))
            assertTrue("List slots stay still while search progress animates", skeletonFrame.sameAs(skeleton.captureToImage().asAndroidBitmap()))
            capture("00-first-search")
            ui.mainClock.autoAdvance=true
            firstSearch.countDown()
            ui.waitUntil(10000) { model.state.value.searching && model.state.value.completed==1 && model.state.value.results.size==4 }
            ui.onAllNodesWithTag("searchResultPlaceholder").assertCountEquals(0)
            ui.onNodeWithText("已查找 1/2 个片源").assertIsDisplayed()
            val firstResult = ui.onNodeWithTag("searchVideo:exact")
            assertEquals("First result replaces its placeholder in place",placeholderTop.value,
                firstResult.getUnclippedBoundsInRoot().top.value,1f)
            firstResult.performClick()
            val sourceRow = ui.onNodeWithTag("sourceChoice:${source.key}:exact")
            val partialRow = sourceRow.getUnclippedBoundsInRoot()
            capture("00-partial-search")
            slowSearch.countDown()
            ui.waitUntil(10000) { !model.state.value.searching && model.state.value.results.size==4 }
            ui.onAllNodesWithTag("searchResultPlaceholder").assertCountEquals(0)
            ui.onNodeWithTag("searchProgress").assertDoesNotExist()
            ui.onNodeWithText("已查找 2 个片源").assertIsDisplayed()
            assertEquals("Completing search leaves the selected source in place",partialRow,sourceRow.getUnclippedBoundsInRoot())
            ui.waitUntil(10000) { model.state.value.saved.recentSearches == listOf("星河") }
            assertEquals(listOf("星河"), kotlinx.coroutines.runBlocking { Storage(ui.activity.application).read() }.recentSearches)
            ui.onNodeWithTag("searchInput").performTextReplacement("")
            ui.onNodeWithText("最近搜索").assertExists()
            // Let the IME move the phone dock before tapping. A rail or a hardware keyboard keeps navigation visible.
            val config = ui.activity.resources.configuration
            if (config.screenWidthDp < 840 && config.keyboard == android.content.res.Configuration.KEYBOARD_NOKEYS) {
                ui.waitUntil(5000) { ui.onAllNodesWithTag("nav:0").fetchSemanticsNodes().isEmpty() }
            }
            ui.onNodeWithTag("recentSearch:星河").assertIsDisplayed().performClick()
            ui.waitUntil(5000) { model.state.value.searchQuery == "星河" }
            ui.waitUntil(10000) { !model.state.value.searching && model.state.value.results.size==4 }
            ui.onNodeWithTag("nav:3").performClick()
            ui.onNodeWithTag("settingsList").performScrollToNode(hasText("搜索历史"))
            ui.onNodeWithContentDescription("清空搜索历史").performTouchInput { click() }
            ui.onNodeWithText("清空搜索历史？").assertIsDisplayed()
            ui.onNodeWithText("取消").performClick()
            assertTrue(model.state.value.saved.searchHistoryEnabled)
            assertEquals(listOf("星河"), model.state.value.saved.recentSearches)
            ui.onNodeWithText("搜索历史").performClick()
            ui.onNodeWithText("关闭并清空搜索历史？").assertIsDisplayed()
            ui.onNodeWithText("将删除 1 个最近搜索词。").assertIsDisplayed()
            assertTrue(model.state.value.saved.searchHistoryEnabled)
            assertEquals(listOf("星河"), model.state.value.saved.recentSearches)
            ui.onNodeWithText("关闭并清空").performClick()
            ui.waitUntil(10000) { !model.state.value.saved.searchHistoryEnabled && model.state.value.saved.recentSearches.isEmpty() }
            ui.onNodeWithTag("nav:0").performClick()
            assertEquals("exact",model.state.value.results.first().id)
            ui.onNodeWithTag("searchVideo:noise").assertDoesNotExist()
            ui.onNodeWithTag("searchVideo:exact").assertExists()
            capture("01-results")
            ui.onNodeWithTag("searchCategories").performScrollToNode(hasTestTag("searchCategory:MYSTERY"))
            ui.onNodeWithTag("searchCategory:MYSTERY").performClick()
            ui.onNodeWithTag("searchVideo:exact").assertDoesNotExist()
            ui.onNodeWithTag("searchVideo:series").assertExists()
            capture("02-mystery")
            ui.onNodeWithTag("searchVideo:series").performClick()
            ui.onNodeWithTag("searchPoster:series").performScrollTo().performClick()
            ui.waitUntil(10000) { model.state.value.detail!=null }
            ui.onNodeWithContentDescription("关闭详情",useUnmergedTree=true).performClick()
            ui.onNodeWithTag("searchCategory:MYSTERY").assertIsSelected()
            ui.onNodeWithTag("searchCategories").performScrollToNode(hasTestTag("searchCategory:ALL"))
            ui.onNodeWithTag("searchCategory:ALL").performClick()
            ui.onNodeWithTag("searchResults").performScrollToNode(hasTestTag("searchVideo:alias"))
            ui.onNodeWithTag("searchVideo:alias").assertExists()
            top()
            ui.onNodeWithTag("showOtherResults").performClick()
            ui.onNodeWithTag("searchSort").performClick()
            ui.onNodeWithText("高清优先",useUnmergedTree=true).performClick()
            assertEquals("noise",model.state.value.results.first().id)
            ui.onNodeWithTag("searchVideo:noise").assertExists()
            // The search bar collapses after scrolling; reveal it before physical touch.
            ui.onNodeWithTag("searchResults").performTouchInput { swipeDown() }
            ui.onNodeWithContentDescription("返回推荐").assertIsDisplayed().performClick()
            capture("03-returned-home")
            ui.onNodeWithTag("browseChannels").performClick()
            ui.onNodeWithText("分类").performClick()
            ui.waitUntil(10000) { model.state.value.categories.isNotEmpty() }
            ui.onNodeWithTag("openSearch").performClick()
            ui.onNodeWithTag("searchInput").performTextReplacement("星河")
            ui.onNodeWithTag("catalogGenrePicker").performClick()
            ui.onNodeWithTag("catalogPicker").performScrollToNode(hasTestTag("sourceCategory:2"))
            ui.onNodeWithTag("sourceCategory:2").performClick()
            ui.onNodeWithTag("applyCatalogFilters").performClick()
            ui.waitUntil(10000) { !model.state.value.catalogLoading && model.state.value.catalogQuery=="星河" }
            assertTrue(requests.any { it.requestUrl?.queryParameter("t")=="2" && it.requestUrl?.queryParameter("wd")=="星河" })
            ui.onNodeWithTag("catalogList").performScrollToNode(hasTestTag("catalogVideo:series"))
            ui.onAllNodes(hasSetTextAction()).assertCountEquals(1)
            capture("03-catalog")
            ui.onNodeWithTag("catalogList").performScrollToIndex(0)
            ui.onNodeWithTag("catalogGenrePicker").performClick()
            capture("04-genre-picker")
            val genrePositions=Genre.entries.filter { it!=Genre.UNKNOWN }.associateWith { ui.onNodeWithTag("catalogGenre:${it.name}").getUnclippedBoundsInRoot() }
            ui.onNodeWithTag("catalogGenre:ROMANCE").performClick()
            ui.waitForIdle()
            genrePositions.forEach { (option,before) ->
                val after=ui.onNodeWithTag("catalogGenre:${option.name}").getUnclippedBoundsInRoot()
                assertEquals("Genre selection must not move options horizontally",before.left.value,after.left.value,1f)
                assertEquals("Genre selection must not reflow rows",before.top.value,after.top.value,1f)
            }
            ui.onNodeWithTag("applyCatalogFilters").performClick()
            ui.waitUntil(10000) { !model.state.value.catalogLoading && model.state.value.catalogGenres==setOf(Genre.ROMANCE) }
            assertTrue(requests.any { it.requestUrl?.queryParameter("t")=="7" && it.requestUrl?.queryParameter("wd")=="星河" })
            ui.onNodeWithTag("catalogList").performScrollToNode(hasTestTag("catalogVideo:love"))
            ui.onNodeWithTag("catalogVideo:series").assertDoesNotExist()
            capture("04-romance")
            ui.onNodeWithTag("catalogList").performScrollToIndex(0)
            ui.onNodeWithTag("searchInput").performTextReplacement("")
            ui.onNodeWithTag("searchInput").performImeAction()
            ui.waitUntil(10000) { !model.state.value.catalogLoading && model.state.value.catalogQuery.isEmpty() }
            assertEquals(setOf(Genre.ROMANCE),model.state.value.catalogGenres)
            assertTrue(requests.any { it.requestUrl?.queryParameter("t")=="7" && it.requestUrl?.queryParameter("wd")==null })
            ui.onNodeWithTag("catalogList").performScrollToIndex(0)
            ui.onNodeWithTag("catalogGenrePicker").performClick()
            ui.onNodeWithTag("catalogGenre:ROMANCE").assertIsSelected().performClick()
            ui.onNodeWithTag("catalogGenre:ROMANCE").assertIsNotSelected()
            ui.onNodeWithTag("catalogGenre:MYSTERY").assertIsNotSelected().performClick()
            ui.onNodeWithTag("catalogGenre:MYSTERY").assertIsSelected()
            ui.onNodeWithTag("applyCatalogFilters").performClick()
            ui.waitUntil(10000) { !model.state.value.catalogLoading && model.state.value.catalogGenres==setOf(Genre.MYSTERY) }
            ui.onNodeWithTag("catalogList").performScrollToNode(hasTestTag("catalogVideo:series"))
            ui.onNodeWithTag("catalogVideo:exact").assertDoesNotExist()
            capture("05-mystery-catalog")
            ui.onNodeWithTag("catalogList").performScrollToIndex(0)
            ui.onNodeWithTag("catalogGenrePicker").performClick()
            ui.onNodeWithTag("catalogGenre:ROMANCE").performClick()
            ui.onNodeWithTag("catalogGenre:MYSTERY").assertIsSelected()
            capture("06-multi-picker")
            ui.onNodeWithTag("applyCatalogFilters").performClick()
            ui.waitUntil(10000) { !model.state.value.catalogLoading && model.state.value.catalogGenres.size==2 }
            assertTrue(model.state.value.catalogVideos.any { it.id=="series" })
            assertTrue(model.state.value.catalogVideos.any { it.id=="love" })
            assertTrue(model.state.value.catalogVideos.none { it.id=="noise" })
            capture("07-multi-results")
            // Dismissal discards edits; applying no selections means no genre restriction.
            ui.onNodeWithTag("catalogGenrePicker").performClick()
            ui.onNodeWithTag("clearCatalogFilters").performClick()
            ui.onNodeWithContentDescription("关闭").performClick()
            assertEquals(setOf(Genre.ROMANCE,Genre.MYSTERY),model.state.value.catalogGenres)
            ui.onNodeWithTag("activeGenre:ROMANCE").performClick()
            ui.waitUntil(10000) { !model.state.value.catalogLoading && model.state.value.catalogGenres==setOf(Genre.MYSTERY) }
            ui.onNodeWithTag("activeGenre:MYSTERY").performClick()
            ui.waitUntil(10000) { !model.state.value.catalogLoading && model.state.value.catalogGenres.isEmpty() }
            assertTrue(model.state.value.catalogVideos.any { it.id=="noise" })
            ui.onNodeWithTag("catalogGenrePicker").performClick()
            ui.onNodeWithTag("catalogGenre:ROMANCE").performClick()
            ui.onNodeWithTag("catalogGenre:ROMANCE").performClick()
            ui.onNodeWithTag("applyCatalogFilters").performClick()
            ui.waitUntil(10000) { !model.state.value.catalogLoading }
            assertTrue(model.state.value.catalogGenres.isEmpty())
            capture("08-unrestricted")
            if(InstrumentationRegistry.getArguments().getString("reviewSession")=="true") {
                // Optional manual review keeps the controlled source reachable; ordinary tests never wait here.
                val done=java.io.File(ui.activity.filesDir,"search-review-done").apply { delete() }
                val deadline=android.os.SystemClock.elapsedRealtime()+300_000
                while(!done.exists() && android.os.SystemClock.elapsedRealtime()<deadline) {
                    ui.waitForIdle()
                    android.os.SystemClock.sleep(100)
                }
            }
        } finally { ui.mainClock.autoAdvance=true;firstSearch.countDown();slowSearch.countDown();ui.runOnUiThread { ui.activity.viewModelStore.clear() }; server.shutdown() }
    }
}
