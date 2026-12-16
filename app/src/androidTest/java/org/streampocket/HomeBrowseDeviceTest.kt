package org.streampocket

import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.dp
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
import java.util.concurrent.atomic.AtomicBoolean

class HomeBrowseDeviceTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private lateinit var server:MockWebServer
    private lateinit var model:AppModel
    private val requests=CopyOnWriteArrayList<String>()
    private val failMore=AtomicBoolean(false)
    @Before fun setup() {
        server=MockWebServer().apply { start() }
        val base="http://home.test:${server.port}"
        server.dispatcher=object:Dispatcher() {
            override fun dispatch(request:RecordedRequest):MockResponse {
                val url=request.requestUrl!!
                if(url.encodedPath=="/poster") return MockResponse().setHeader("Content-Type","image/jpeg").setBody(okio.Buffer().write(
                    InstrumentationRegistry.getInstrumentation().context.assets.open("editorial-poster.jpg").use { it.readBytes() }))
                if(url.encodedPath=="/test.mp4") return MockResponse().setHeader("Content-Type","video/mp4").setBody(okio.Buffer().write(
                    InstrumentationRegistry.getInstrumentation().context.assets.open("test.mp4").use { it.readBytes() }))
                requests+=request.path!!
                if(url.encodedPath=="/catalog") {
                    if(url.queryParameter("ids")!=null) return MockResponse().setBody("""{"list":[{"vod_id":"${url.queryParameter("ids")}","vod_name":"片库影片 ${url.queryParameter("ids")}","vod_play_from":"主线路","vod_play_url":"第1集${'$'}$base/test.mp4"}]}""")
                    if(url.queryParameter("ac")=="list") return MockResponse().setBody("""{"class":[{"type_id":1,"type_name":"电影"}],"list":[]}""")
                    val page=url.queryParameter("pg")?.toIntOrNull() ?: 1
                    return MockResponse().setBody("""{"pagecount":2,"list":[${(1..20).joinToString(",") { val id=(page-1)*20+it;"""{"vod_id":"$id","vod_name":"片库影片 $id","type_name":"悬疑","vod_pic":"$base/poster"}""" }}]}""")
                }
                val page=url.queryParameter("page")?.toIntOrNull() ?: 1
                if(page>1 && failMore.get()) return MockResponse().setResponseCode(503)
                // Third page deliberately repeats the second: must stop without an endless request loop.
                val offset=if(page==1) 0 else 20
                return MockResponse().setBody("""{"subjects":[${(1..20).joinToString(",") { val id=offset+it;"""{"id":"$id","title":"${if(id%2==0) "星河深处漫长旅途的故事" else "星河"} $id","rate":"8.5","cover":"$base/poster"}""" }}]}""")
            }
        }
        ui.runOnUiThread { ui.activity.viewModelStore.clear() }
        val source=Source("片库","$base/catalog")
        runBlocking { Storage(ui.activity.application).write(Saved(allowHttp=true,subscriptions=listOf(Subscription("home","片库","$base/sub",1,listOf(source))))) }
        ui.runOnUiThread {
            model=ViewModelProvider(ui.activity,object:ViewModelProvider.Factory {
                override fun <T:ViewModel> create(modelClass:Class<T>):T {
                    @Suppress("UNCHECKED_CAST")
                    return AppModel(ui.activity.application,object:Dns { override fun lookup(hostname:String)=listOf(InetAddress.getByName("127.0.0.1")) },{_,_,page->"$base/recommend?page=$page"}) as T
                }
            })[AppModel::class.java]
            ThemePreference.write(ui.activity,if(InstrumentationRegistry.getArguments().getString("appearance")=="dark") ThemeMode.DARK else ThemeMode.LIGHT)
            ui.activity.setContent { PocketTheme { Pocket(model) } }
        }
        ui.waitUntil(10000) { model.state.value.recommendations.size==20 && !model.state.value.recommendLoading }
    }
    @After fun close() { ui.runOnUiThread { ui.activity.viewModelStore.clear() };server.shutdown() }

    @Test fun spotlightKeepsOneCopyPerFilmAndSearchSuggestsLocally() {
        val fan = ui.onNodeWithTag("posterFan")
        val grid = ui.onNodeWithTag("recommendationGrid")
        val top = ui.onNodeWithTag("recommendation:1").getUnclippedBoundsInRoot()
        val requestsBefore = requests.count { it.startsWith("/recommend") }
        for (id in listOf(2, 3, 4, 5, 1)) {
            fan.performTouchInput { swipe(center, percentOffset(.12f,.5f), 350) }
            ui.onAllNodesWithTag("recommendation:$id").assertCountEquals(1)
            assertEquals(top, ui.onNodeWithTag("recommendation:$id").getUnclippedBoundsInRoot())
            grid.assertIsDisplayed()
        }
        assertEquals(requestsBefore, requests.count { it.startsWith("/recommend") })
        assertNull(model.state.value.recommendPreview)
        ui.onNodeWithTag("openSearch").performClick()
        ui.onNodeWithTag("searchInput").performTextInput("星河 1")
        ui.onNodeWithTag("searchSuggestion:星河 1").assertIsDisplayed()
        ui.onNodeWithTag("searchSuggestion:星河深处漫长旅途的故事 2").assertDoesNotExist()
        assertTrue(model.state.value.searchQuery.isEmpty())
        assertFalse(requests.any { it.contains("wd=") })
        ui.onNodeWithTag("searchSuggestion:星河 1").performClick()
        ui.waitUntil(5000) { model.state.value.searchQuery == "星河 1" && requests.any { it.contains("wd=") } }
    }

    @Test fun pinnedControlsAlignedPostersPaginationRefreshAndReturnToTop() {
        val grid=ui.onNodeWithTag("recommendationGrid")
        val poster=ui.onNodeWithTag("spotlightPoster",useUnmergedTree=true).getUnclippedBoundsInRoot()
        val first=ui.onNodeWithTag("recommendation:1").getUnclippedBoundsInRoot()
        assertEquals((poster.right-poster.left).value*3f/2f,(poster.bottom-poster.top).value,1f)
        assertEquals(first.left.value,poster.left.value,1f)
        assertEquals(first.right.value,poster.right.value,1f)
        ui.onNodeWithTag("spotlightTitle").assertHasClickAction().assertIsDisplayed()
        grid.performScrollToNode(hasTestTag("recommendation:2"))
        val second=ui.onNodeWithTag("recommendation:2").getUnclippedBoundsInRoot()
        val third=ui.onNodeWithTag("recommendation:3").getUnclippedBoundsInRoot()
        assertEquals("Main cover is centered over both columns", (first.right + first.left).value, (second.left + third.right).value, 2f)
        assertEquals(second.top.value,third.top.value,1f)
        for ((id,card) in listOf(2 to second,3 to third)) {
            val title=ui.onNodeWithTag("recommendTitle:$id",useUnmergedTree=true).getUnclippedBoundsInRoot()
            assertEquals("Card wraps the actual title height",8f,(card.bottom-title.bottom).value,1f)
        }
        grid.performScrollToIndex(0)
        captureUi(ui,"home-expanded")
        grid.performTouchInput { swipeUp(durationMillis=600) }
        ui.onNodeWithTag("searchInput").assertIsNotDisplayed()
        ui.onNodeWithTag("openSearch").assertIsDisplayed()
        ui.onNodeWithTag("recommendCategoryPicker").assertIsDisplayed()
        grid.performScrollToIndex(17)
        ui.waitUntil(10000) { model.state.value.recommendations.size==40 && !model.state.value.recommendLoading }
        assertEquals(1,requests.count { it=="/recommend?page=2" })
        captureUi(ui,"home-collapsed-paged")
        val back = ui.onNodeWithTag("backToTop").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val dock = ui.onNodeWithTag("mainNavigation").fetchSemanticsNode().boundsInRoot
        assertFalse("Back to top must clear navigation", back.overlaps(dock))
        val ratings = ui.onAllNodes(hasContentDescription("豆瓣评分 8.5 分"), useUnmergedTree = true)
            .fetchSemanticsNodes().filter { !it.boundsInRoot.isEmpty }
        assertTrue(ratings.isNotEmpty())
        assertTrue("The arrow must not mask a poster rating", ratings.all { it.boundsInRoot.right <= back.left })
        grid.performScrollToIndex(37)
        ui.waitUntil(10000) { !model.state.value.recommendMore && !model.state.value.recommendLoading }
        assertEquals(40,model.state.value.recommendations.size)
        assertEquals(1,requests.count { it=="/recommend?page=3" })
        ui.onNodeWithTag("backToTop").performClick()
        ui.onNodeWithTag("openSearch").assertIsDisplayed()
        ui.onNodeWithTag("recommendation:1").assertIsDisplayed()
        val refreshes=requests.count { it=="/recommend?page=1" }
        grid.performTouchInput { swipeDown(durationMillis=700) }
        ui.waitUntil(10000) { requests.count { it=="/recommend?page=1" }>refreshes && !model.state.value.recommendLoading }
        assertEquals(20,model.state.value.recommendations.size)
        captureUi(ui,"home-refreshed")
        ui.onNodeWithTag("openSearch").performClick()
        ui.onNodeWithTag("searchInput").performClick().performTextInput("星河")
        ui.waitUntil(5000) { androidx.core.view.ViewCompat.getRootWindowInsets(ui.activity.window.decorView)?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime())==true }
        grid.assertDoesNotExist()
        ui.onNodeWithTag("searchInput").assertIsDisplayed().assertTextContains("星河")
        captureUi(ui,"home-keyboard-pinned")
        ui.onNodeWithContentDescription("返回推荐").performClick()
        ui.onNodeWithTag("recommendation:1").assertIsDisplayed()
        ui.onNodeWithTag("searchInput").assertDoesNotExist()
    }
    @Test fun failedAppendRetainsResultsAndRetriesOnlyOnDemand() {
        failMore.set(true)
        val grid=ui.onNodeWithTag("recommendationGrid")
        grid.performScrollToIndex(17)
        ui.waitUntil(10000) { model.state.value.recommendError!=null }
        assertEquals(20,model.state.value.recommendations.size)
        val failures=requests.count { it=="/recommend?page=2" }
        android.os.SystemClock.sleep(800)
        assertEquals(failures,requests.count { it=="/recommend?page=2" })
        failMore.set(false)
        grid.performScrollToNode(hasText("重试推荐"))
        val retry = ui.onNodeWithText("重试推荐").assertIsDisplayed()
        val dock = ui.onNodeWithTag("mainNavigation").fetchSemanticsNode().boundsInRoot
        assertTrue("Retry must be above the dock", retry.fetchSemanticsNode().boundsInRoot.bottom <= dock.top)
        retry.performClick()
        ui.waitUntil(10000) { model.state.value.recommendations.size==40 && !model.state.value.recommendLoading }
        assertNull(model.state.value.recommendError)
    }
    @Test fun catalogFiltersStayPinnedWhileNextPageLoadsAndTopReturns() {
        ui.onNodeWithText("分类").performClick()
        ui.waitUntil(10000) { model.state.value.catalogVideos.size==20 && !model.state.value.catalogLoading }
        val first=ui.onNodeWithTag("catalogVideo:1").getUnclippedBoundsInRoot()
        val second=ui.onNodeWithTag("catalogVideo:2").getUnclippedBoundsInRoot()
        assertEquals(first.top.value,second.top.value,1f)
        assertEquals(first.bottom.value,second.bottom.value,1f)
        val poster=ui.onNodeWithTag("catalogPoster:1",useUnmergedTree=true).getUnclippedBoundsInRoot()
        assertEquals((poster.right-poster.left).value*3f/2f,(poster.bottom-poster.top).value,1f)
        val list=ui.onNodeWithTag("catalogList")
        val filters = ui.onNodeWithTag("catalogToolbar")
        val initial = filters.getUnclippedBoundsInRoot()
        list.performTouchInput { swipeUp(durationMillis=600) }
        assertEquals(initial, filters.getUnclippedBoundsInRoot())
        ui.onNodeWithTag("catalogSourcePicker").assertIsDisplayed()
        ui.onNodeWithTag("catalogGenrePicker").assertIsDisplayed()
        ui.onNodeWithTag("discoverySort").assertIsDisplayed()
        list.performScrollToIndex(18)
        ui.waitUntil(10000) { model.state.value.catalogVideos.size==40 && !model.state.value.catalogLoading }
        assertFalse(model.state.value.catalogMore)
        captureUi(ui,"catalog-pinned-paged")
        ui.onNodeWithTag("backToTop").performClick()
        ui.onNodeWithTag("catalogVideo:1").assertIsDisplayed()
        ui.onNodeWithTag("openSearch").assertIsDisplayed()
    }
    @Test fun searchResultSortAndGenresAlsoRemainPinned() {
        ui.onNodeWithTag("openSearch").performClick()
        ui.onNodeWithTag("searchInput").performTextInput("片库")
        ui.onNodeWithTag("searchInput").performImeAction()
        ui.waitUntil(10000) { !model.state.value.searching && model.state.value.results.size==20 }
        val results=ui.onNodeWithTag("searchResults")
        results.performTouchInput { swipeUp(durationMillis=600) }
        ui.onNodeWithTag("searchSort").assertIsDisplayed()
        ui.onNodeWithTag("searchCategories").assertIsDisplayed()
        val top=ui.onNodeWithTag("searchToolbar").getUnclippedBoundsInRoot().top
        results.performScrollToIndex(15)
        assertEquals(top.value,ui.onNodeWithTag("searchToolbar").getUnclippedBoundsInRoot().top.value,1f)
        captureUi(ui,"search-sticky")
        ui.onNodeWithTag("backToTop").performClick()
        ui.onNodeWithTag("searchVideo:1").assertIsDisplayed()
        ui.onNodeWithTag("searchInput").assertIsDisplayed()
    }

    @Test fun searchPositionSurvivesDetailPlaybackAndReturnWithoutRefetch() {
        ui.onNodeWithTag("openSearch").performClick()
        ui.onNodeWithTag("searchInput").performTextInput("片库")
        ui.onNodeWithTag("searchInput").performImeAction()
        ui.waitUntil(10000) { !model.state.value.searching && model.state.value.results.size==20 }
        ui.onNodeWithTag("searchCategories").performScrollToNode(hasTestTag("searchCategory:MYSTERY"))
        ui.onNodeWithTag("searchCategory:MYSTERY").performClick()
        ui.onNodeWithTag("searchSort").performClick()
        ui.onNodeWithText("高清优先").performClick()
        val results=ui.onNodeWithTag("searchResults")
        ui.waitUntil(5000) { androidx.core.view.ViewCompat.getRootWindowInsets(ui.activity.window.decorView)
            ?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) == false }
        results.performTouchInput { swipeUp(durationMillis=600) }
        results.performScrollToKey(VideoGroups.familyKey(model.state.value.results.first { it.id=="12" }))
        val anchor=ui.onNodeWithTag("searchVideo:12")
        anchor.assertIsDisplayed()
        ui.onNodeWithTag("searchInput").assertIsNotDisplayed()
        val before=anchor.getUnclippedBoundsInRoot().top
        val initialSearch=requests.first { it.contains("wd=") }
        val searches=requests.count { it==initialSearch }
        repeat(3) {
            ui.onNodeWithTag("searchPoster:12").performClick()
            ui.waitUntil(10000) { model.state.value.detail!=null }
            ui.onNodeWithTag("detailPlay").performClick()
            ui.waitUntil(10000) { model.state.value.playback!=null && PlaybackMetrics.created-PlaybackMetrics.released==1L }
            ui.onNodeWithContentDescription("返回选集").performClick()
            ui.waitUntil(10000) { model.state.value.playback==null && PlaybackMetrics.created==PlaybackMetrics.released && PlaybackMetrics.samplers==0 && MediaCallOwner.active.get()==0 }
            ui.onNodeWithContentDescription("关闭详情",useUnmergedTree=true).performClick()
            ui.waitUntil(5000) { model.state.value.detail == null }
            anchor.assertIsDisplayed()
            assertEquals(before.value,anchor.getUnclippedBoundsInRoot().top.value,1f)
            ui.onNodeWithTag("searchInput").assertIsNotDisplayed()
            assertEquals(searches,requests.count { it==initialSearch })
            ui.onNodeWithTag("searchCategory:MYSTERY").assertIsSelected()
            assertEquals(SearchOrder.QUALITY,model.state.value.searchOrder)
        }
        ui.onNodeWithTag("searchSort").performClick()
        ui.onNodeWithText("相关度").performClick()
        ui.onNodeWithTag("searchVideo:1").assertIsDisplayed()
    }

    @Test fun catalogPositionSurvivesPlaybackAndRecommendationPositionSurvivesTabReturn() {
        val recommendations=ui.onNodeWithTag("recommendationGrid")
        recommendations.performTouchInput { swipeUp(durationMillis=600) }
        recommendations.performScrollToIndex(8)
        val recommendation=ui.onNodeWithTag("recommendation:9")
        val recommendationOffset=recommendation.getUnclippedBoundsInRoot().top-recommendations.getUnclippedBoundsInRoot().top
        ui.onNodeWithTag("nav:1").performClick()
        ui.onNodeWithTag("nav:0").performClick()
        recommendation.assertIsDisplayed()
        // Compare the anchor relative to its scroll container.
        assertEquals(recommendationOffset.value,(recommendation.getUnclippedBoundsInRoot().top-recommendations.getUnclippedBoundsInRoot().top).value,1f)
        assertEquals(1,requests.count { it=="/recommend?page=1" })
        recommendations.performTouchInput { swipeDown(durationMillis=500) }
        ui.onNodeWithText("分类").performClick()
        ui.waitUntil(10000) { !model.state.value.catalogLoading && model.state.value.catalogVideos.size==20 }
        val catalog=ui.onNodeWithTag("catalogList")
        catalog.performTouchInput { swipeUp(durationMillis=600) }
        catalog.performScrollToIndex(8)
        val anchor=ui.onNodeWithTag("catalogVideo:9")
        anchor.assertIsDisplayed()
        val before=anchor.getUnclippedBoundsInRoot().top
        val calls=requests.count { it.startsWith("/catalog") && !it.contains("ids=") && !it.contains("wd=") }
        anchor.performClick()
        ui.waitUntil(10000) { model.state.value.detail!=null }
        ui.onNodeWithTag("detailPlay").performClick()
        ui.waitUntil(10000) { model.state.value.playback!=null && PlaybackMetrics.created-PlaybackMetrics.released==1L }
        ui.onNodeWithContentDescription("返回选集").performClick()
        ui.onNodeWithContentDescription("关闭详情",useUnmergedTree=true).performClick()
        anchor.assertIsDisplayed()
        assertEquals(before.value,anchor.getUnclippedBoundsInRoot().top.value,1f)
        assertEquals(calls,requests.count { it.startsWith("/catalog") && !it.contains("ids=") && !it.contains("wd=") })
        catalog.performTouchInput { swipeDown(durationMillis=500) }
        ui.onNodeWithTag("discoverySort").performClick()
        ui.onNodeWithText("评分最高").performClick()
        ui.onNodeWithTag("catalogVideo:1").assertIsDisplayed()
    }

    @Test fun holdingDestinationDoesNotPaintASecondTabIndicator() {
        val destination=ui.onNodeWithTag("nav:3")
        fun background()=destination.captureToImage().toPixelMap().let { it[it.width/2,it.height/4] }
        val before=background()
        destination.performTouchInput { down(center) }
        try {
            ui.mainClock.advanceTimeBy(300)
            destination.assertIsNotSelected()
        } finally { destination.performTouchInput { up() } }
        destination.assertIsSelected()
        ui.waitForIdle()
        assertNotEquals(before,background())
    }

    @Test fun dockSelectionTravelsFromItsCurrentPositionWhileThePageSwitchesImmediately() {
        val home=ui.onNodeWithTag("nav:0")
        val settings=ui.onNodeWithTag("nav:3")
        val indicator=ui.onNodeWithTag("dockSelection",useUnmergedTree=true)
        fun center(node:SemanticsNodeInteraction):Float {
            val bounds=node.getUnclippedBoundsInRoot()
            return (bounds.left.value+bounds.right.value)/2
        }
        val homeCenter=center(home)
        val settingsCenter=center(settings)
        fun offset()=(center(indicator)-homeCenter)/(settingsCenter-homeCenter)
        indicator.assertWidthIsEqualTo(36.dp).assertHeightIsEqualTo(36.dp)
        assertEquals(0f,offset(),.01f)
        val args=InstrumentationRegistry.getArguments()
        val motion=android.animation.ValueAnimator.areAnimatorsEnabled()
        args.getString("dockMotion")?.let { assertEquals(it=="on",motion) }
        ui.mainClock.autoAdvance=false
        try {
            settings.performClick()
            ui.mainClock.advanceTimeByFrame()
            if(!motion) assertEquals("Reduced motion selects on the first frame",1f,offset(),.01f)
            ui.mainClock.advanceTimeBy(64)
            settings.assertIsSelected()
            ui.onNodeWithTag("settingsList").assertIsDisplayed()
            val towardSettings=offset()
            if(motion) {
                assertTrue("Highlight must move between the two tabs: $towardSettings",towardSettings>0f && towardSettings<1f)
                val moving = indicator.getUnclippedBoundsInRoot().let { (it.right-it.left).value }
                assertTrue("Selection stretches within its 8dp allowance: $moving",moving>36f && moving<=44.5f)
                if(args.getString("captureDock")=="true") captureUi(ui,"dock-moving-to-settings")
            } else assertEquals(1f,towardSettings,.01f)

            home.performClick()
            ui.mainClock.advanceTimeBy(128)
            home.assertIsSelected()
            ui.onNodeWithTag("recommendationGrid").assertIsDisplayed()
            val towardHome=offset()
            if(motion) assertTrue("Highlight must reverse from its intermediate position: $towardSettings → $towardHome",
                towardHome>.001f && towardHome<towardSettings)
            else assertEquals(0f,towardHome,.01f)

            // Retarget before the journey back to Home finishes. Subscription is the third visible icon.
            val subscriptions=ui.onNodeWithTag("nav:1")
            subscriptions.performClick()
            ui.mainClock.advanceTimeBy(320)
            subscriptions.assertIsSelected()
            assertEquals(center(subscriptions),center(indicator),1f)
            ui.mainClock.advanceTimeBy(200)
            indicator.assertWidthIsEqualTo(36.dp)
        } finally { ui.mainClock.autoAdvance=true }
    }

    @Test fun drawerTracksScreenDistanceBeforeReleaseAndReverses() {
        ui.onNodeWithTag("recommendCategoryPicker").performClick()
        val handle=ui.onNodeWithTag("pickerDragHandle")
        val capture=InstrumentationRegistry.getArguments().getString("reviewDrag")=="true"
        if(capture) captureUi(ui,"drawer-rest")
        val bounds=handle.getUnclippedBoundsInRoot()
        val owner=(handle.fetchSemanticsNode().root as androidx.compose.ui.platform.ViewRootForTest).view
        val origin=IntArray(2)
        ui.runOnIdle { owner.getLocationOnScreen(origin) }
        val density=owner.resources.displayMetrics.density
        val x=origin[0]+(bounds.left.value+bounds.right.value)*density/2
        val y=origin[1]+(bounds.top.value+bounds.bottom.value)*density/2
        val downTime=android.os.SystemClock.uptimeMillis()
        fun pointer(action:Int,delta:Int) {
            val event=android.view.MotionEvent.obtain(downTime,android.os.SystemClock.uptimeMillis(),action,x,y+delta,0)
            event.source=android.view.InputDevice.SOURCE_TOUCHSCREEN
            try { InstrumentationRegistry.getInstrumentation().uiAutomation.injectInputEvent(event,true) } finally { event.recycle() }
        }
        pointer(android.view.MotionEvent.ACTION_DOWN,0)
        try {
            for(delta in listOf(12,160,20)) {
                pointer(android.view.MotionEvent.ACTION_MOVE,delta)
                ui.waitForIdle()
                val current=IntArray(2)
                ui.runOnIdle { owner.getLocationOnScreen(current) }
                assertEquals("Sheet content follows finger at $delta",delta.toFloat(),(current[1]-origin[1]).toFloat(),2f)
                assertEquals("Window glass follows finger at $delta",delta.toFloat(),owner.rootView.translationY,2f)
                if(capture && delta!=12) captureUi(ui,if(delta==160) "drawer-down" else "drawer-reversed")
            }
        } finally { pointer(android.view.MotionEvent.ACTION_UP,20) }
        handle.assertIsDisplayed()
    }

    @Test fun pickerContentDragDoesNotDismissButHandleDoes() {
        ui.onNodeWithTag("recommendCategoryPicker").performClick()
        ui.onNodeWithTag("recommendCategorySheet").performTouchInput { swipeDown() }
        ui.onNodeWithTag("recommendCategorySheet").assertIsDisplayed()
        ui.onNodeWithTag("pickerDragHandle").performTouchInput { swipe(start=center,end=center.copy(y=center.y+200f),durationMillis=500) }
        ui.onNodeWithTag("recommendCategorySheet").assertDoesNotExist()
        ui.onNodeWithText("分类").performClick()
        ui.waitUntil(10000) { model.state.value.catalogSource!=null }
        ui.onNodeWithTag("catalogGenrePicker").performClick()
        ui.onNodeWithTag("catalogPicker").performTouchInput { swipeDown() }
        ui.onNodeWithTag("catalogPicker").assertIsDisplayed()
        ui.onNodeWithTag("pickerDragHandle").performTouchInput { swipe(start=center,end=center.copy(y=center.y+200f),durationMillis=500) }
        ui.onNodeWithTag("catalogPicker").assertDoesNotExist()
    }

    @Test fun catalogPullRefreshRequestsAnotherPageAndPreservesQuery() {
        ui.onNodeWithText("分类").performClick()
        ui.waitUntil(10000) { !model.state.value.catalogLoading && model.state.value.catalogVideos.size==20 }
        ui.onNodeWithTag("openSearch").performClick()
        ui.onNodeWithTag("searchInput").performTextInput("片库")
        ui.onNodeWithTag("searchInput").performImeAction()
        ui.waitUntil(10000) { !model.state.value.catalogLoading && model.state.value.catalogQuery=="片库" }
        ui.onNodeWithTag("catalogList").performTouchInput { swipeDown(durationMillis=800) }
        ui.waitUntil(10000) { !model.state.value.catalogLoading && model.state.value.catalogVideos.any { it.id=="21" } }
        assertEquals("片库",model.state.value.catalogQuery)
        assertEquals(20,model.state.value.catalogVideos.size)
        assertTrue(requests.any { it.contains("pg=2") && it.contains("wd=") })
        captureUi(ui,"catalog-random")
        ui.onNodeWithContentDescription("返回分类").performClick()
        ui.onNodeWithTag("catalogSourcePicker").assertIsDisplayed()
        ui.onNodeWithTag("openSearch").assertIsDisplayed()
        ui.onNodeWithTag("searchInput").assertDoesNotExist()
        ui.waitUntil(10000) { model.state.value.catalogQuery.isEmpty() && !model.state.value.catalogLoading }
    }

    @Test fun chartDirectorySwitchesImmediatelyAndBothTypesRememberTheirChoices() {
        ui.onNodeWithTag("recommendCategoryPicker").assertTextContains("全部榜单").performClick()
        ui.onNodeWithTag("recommendCategory:tv:热门").assertIsSelected()
        captureUi(ui,"recommend-category-sheet")
        ui.onNodeWithContentDescription("关闭").performClick()
        assertEquals("热门",model.state.value.recommendTag)
        ui.onNodeWithTag("quickChart:美剧").performScrollTo().performClick()
        ui.onNodeWithTag("recommendType:movie").performClick()
        ui.onNodeWithTag("recommendCategoryPicker").performClick()
        ui.onNodeWithTag("recommendCategory:tv:热门").assertDoesNotExist()
        val movieChart = "recommendCategory:movie:经典"
        ui.onNodeWithTag("recommendCategorySheet").performScrollToNode(hasTestTag(movieChart))
        ui.onNodeWithTag(movieChart).performScrollTo().performClick()
        ui.onNodeWithTag("recommendCategorySheet").assertDoesNotExist()
        ui.waitUntil(10000) { model.state.value.recommendTag == "经典" && !model.state.value.recommendLoading }
        ui.onNodeWithTag("recommendType:movie").assertIsSelected()
        ui.onNodeWithTag("quickChart:经典").assertIsSelected().assertIsDisplayed()
        ui.onNodeWithTag("recommendType:tv").performClick()
        ui.onNodeWithTag("quickChart:美剧").assertIsSelected().assertIsDisplayed()
        ui.onNodeWithTag("recommendType:movie").performClick()
        ui.onNodeWithTag("quickChart:经典").assertIsSelected().assertIsDisplayed()
        val tv=ui.onNodeWithTag("recommendType:tv").getUnclippedBoundsInRoot()
        val movie=ui.onNodeWithTag("recommendType:movie").getUnclippedBoundsInRoot()
        assertEquals(tv.top.value,movie.top.value,1f)
        captureUi(ui,"recommend-one-row")
    }


    @Test fun chartBarFollowsTheFanThenPinsBelowTabsWithoutJumping() {
        val heading = ui.onNodeWithTag("chartHeading")
        val grid = ui.onNodeWithTag("recommendationGrid")
        val poster = ui.onNodeWithTag("recommendation:2")
        val initial = heading.getUnclippedBoundsInRoot()
        val top = grid.getUnclippedBoundsInRoot().top
        val gap = poster.getUnclippedBoundsInRoot().top - initial.bottom
        assertTrue(gap >= 11.dp)
        grid.performTouchInput { down(percentOffset(.75f, .8f)) }
        try {
            for (y in listOf(.56f, .19f, .06f, .25f, .61f)) {
                grid.performTouchInput { moveTo(percentOffset(.75f, y), delayMillis = 180) }
                val bar = heading.getUnclippedBoundsInRoot()
                val expected = maxOf(top, poster.getUnclippedBoundsInRoot().top - gap - (initial.bottom - initial.top))
                assertEquals("The heading follows the first row until pinned", expected.value, bar.top.value, 1.2f)
                assertTrue("Tabs must stay uncovered", bar.top >= top)
            }
        } finally { grid.performTouchInput { up() } }
        grid.performScrollToIndex(8)
        assertEquals(top.value, heading.getUnclippedBoundsInRoot().top.value, 1f)
        ui.onNodeWithTag("recommendType:movie").assertIsDisplayed()
        ui.onNodeWithTag("recommendChartStrip").assertIsDisplayed()
        // A tap on the blank part of the bar must not reach an underlying poster.
        heading.performTouchInput { click(percentOffset(.55f, .23f)) }
        assertNull(model.state.value.recommendPreview)
        // A drag originating on a horizontal chart must still move the underlying feed.
        val anchor = ui.onNodeWithTag("recommendation:9")
        val before = anchor.getUnclippedBoundsInRoot().top
        heading.performTouchInput {
            down(percentOffset(.55f, .75f))
            moveBy(Offset(0f, -56.dp.toPx()), 180)
            advanceEventTime(180)
            up()
        }
        assertTrue(anchor.getUnclippedBoundsInRoot().top < before - 24.dp)
        assertEquals(top.value, heading.getUnclippedBoundsInRoot().top.value, 1f)
        grid.performScrollToIndex(0)
        assertEquals(initial, heading.getUnclippedBoundsInRoot())
    }

    @Test fun pinnedChartsStayUsableAfterScrollingAndClosingTheDirectory() {
        val grid = ui.onNodeWithTag("recommendationGrid")
        val open = ui.onNodeWithTag("recommendCategoryPicker")
        val strip = ui.onNodeWithTag("recommendChartStrip")
        grid.performScrollToIndex(7)
        val card = ui.onNodeWithTag("recommendation:8").assertIsDisplayed()
        val original = card.getUnclippedBoundsInRoot()
        strip.assertIsDisplayed()
        open.performTouchInput { click() }
        ui.onNodeWithContentDescription("关闭").performClick()
        assertEquals(original, card.getUnclippedBoundsInRoot())
        ui.onNodeWithTag("openSearch").performClick()
        ui.onNodeWithContentDescription("返回推荐").performClick()
        assertEquals(original, card.getUnclippedBoundsInRoot())
        ui.onNodeWithTag("quickChart:美剧").performScrollTo().performTouchInput { click() }
        ui.waitUntil(10000) { model.state.value.recommendTag == "美剧" && !model.state.value.recommendLoading }
        ui.onNodeWithTag("posterFan").assertIsDisplayed()
        ui.onNodeWithTag("quickChart:美剧").assertIsSelected().assertIsDisplayed()
    }

    @Test fun channelUnderlineTracksAndReversesBeforeFingerLifts() {
        val pages=ui.onNodeWithTag("discoveryPages")
        val grid=ui.onNodeWithTag("recommendationGrid")
        val indicator=ui.onNodeWithTag("discoveryTabIndicator",useUnmergedTree=true)
        val pagerBounds=pages.getUnclippedBoundsInRoot()
        val pageWidth=(pagerBounds.right-pagerBounds.left).value
        val initialRight=grid.getUnclippedBoundsInRoot().right
        val initial=indicator.getUnclippedBoundsInRoot()
        val tabWidth=(initial.right-initial.left).value*2f
        fun checkPosition(range:ClosedFloatingPointRange<Float>) {
            val pageFraction=(initialRight-grid.getUnclippedBoundsInRoot().right).value/pageWidth
            val indicatorFraction=(indicator.getUnclippedBoundsInRoot().left-initial.left).value/tabWidth
            assertTrue("Page must be partway through its drag ($pageFraction)",pageFraction in range)
            assertEquals("Underline follows the visible page displacement",pageFraction,indicatorFraction,.035f)
        }
        pages.performTouchInput { down(percentOffset(.82f,.71f)) }
        try {
            pages.performTouchInput {
                moveTo(percentOffset(.69f,.71f),delayMillis=80)
                moveTo(percentOffset(.31f,.71f),delayMillis=180)
            }
            checkPosition(.35f.. .56f)
            pages.performTouchInput { moveTo(percentOffset(.62f,.71f),delayMillis=180) }
            checkPosition(.08f.. .24f)
        } finally { pages.performTouchInput { up() } }
    }

    @Test fun horizontalPagingKeepsTheFiltersAndRestoresTheFeed() {
        val pages=ui.onNodeWithTag("discoveryPages")
        fun swipePage(left:Boolean) = pages.performTouchInput {
            val start=percentOffset(if(left) .85f else .15f,.5f)
            val end=percentOffset(if(left) .15f else .85f,.5f)
            swipe(start,end,400)
        }
        val search=ui.onNodeWithTag("openSearch").fetchSemanticsNode().boundsInWindow
        val filter=ui.onNodeWithTag("recommendCategoryPicker").fetchSemanticsNode().boundsInWindow
        assertTrue(filter.top >= search.bottom)
        val strip = ui.onNodeWithTag("recommendChartStrip")
        strip.performTouchInput { swipeLeft() }
        ui.onNodeWithText("推荐").assertIsSelected()
        strip.performTouchInput { swipeRight() }
        ui.onNodeWithText("推荐").assertIsSelected()
        val recommended=ui.onNodeWithTag("recommendationGrid")
        recommended.performTouchInput { swipeUp() }
        ui.onNodeWithTag("openSearch").assertIsDisplayed()
        fun scrollPosition()=recommended.fetchSemanticsNode().config[
            androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange].value()
        val position=scrollPosition()
        swipePage(true)
        ui.onNodeWithText("分类").assertIsSelected()
        ui.onNodeWithTag("catalogSourcePicker").assertIsDisplayed()
        val catalog=ui.onNodeWithTag("catalogList")
        catalog.performTouchInput { swipeUp() }
        ui.onNodeWithTag("openSearch").assertIsDisplayed()
        ui.onNodeWithTag("catalogSourcePicker").assertIsDisplayed()
        catalog.performTouchInput { swipeDown() }
        ui.onNodeWithTag("openSearch").assertIsDisplayed()
        ui.onNodeWithTag("catalogSourcePicker").assertIsDisplayed()
        swipePage(true)
        ui.onNodeWithText("分类").assertIsSelected()
        ui.onNodeWithTag("liveChannels").assertDoesNotExist()
        swipePage(false)
        ui.onNodeWithText("推荐").assertIsSelected()
        assertEquals("保留推荐页浏览位置",position,scrollPosition(),.01f)
    }
}
