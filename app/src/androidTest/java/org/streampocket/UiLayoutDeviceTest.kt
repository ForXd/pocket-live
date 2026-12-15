package org.streampocket

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModel
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.mockwebserver.*
import org.junit.*
import org.junit.Assert.*
import java.net.InetAddress
import kotlin.math.roundToInt

class UiLayoutDeviceTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    @Test fun primaryActionsAndSettingsRemainReachable() {
        val server=MockWebServer();server.start()
        val base="http://fixture.test:${server.port}"
        val review=InstrumentationRegistry.getArguments().getString("designCapture")=="true"
        val portraitHero = InstrumentationRegistry.getArguments().getString("portraitHero") == "true"
        val missingHero = InstrumentationRegistry.getArguments().getString("missingHero") == "true"
        val source=Source(if(review) "溪山源" else "示例来源","$base/api")
        val video=Video(source,"1","星河漫游", "更新至第12集",poster="$base/poster.png")
        val history=History(Playback(video,Episode("第3集","$base/video3.mp4"),72000,duration=180_000),System.currentTimeMillis())
        ui.runOnUiThread { ui.activity.viewModelStore.clear() }
        val subscriptions=buildList {
            add(Subscription("fixture",if(review) "山海片库" else "我的订阅","$base/sub",System.currentTimeMillis(),listOf(source)))
            if(review) add(Subscription("tv","城市频道","$base/tv",System.currentTimeMillis(),listOf(Source("山海频道","$base/live",SourceKind.LIVE))))
        }
        val records=buildList {
            add(history)
            add(history.copy(playback=history.playback.copy(episode=Episode("第2集","$base/video2.mp4"),position=45_000),updated=history.updated-1))
            add(history.copy(playback=history.playback.copy(episode=Episode("第1集","$base/video.mp4"),position=180_000),updated=history.updated-2))
            if(review) add(History(Playback(Video(source,"2","山海之间",poster="$base/forest.jpg"),Episode("第1集","$base/video.mp4"),501000,duration=2607000),history.updated-86400000L))
        }
        runBlocking { Storage(ui.activity.application).write(Saved(
            subscriptions=subscriptions,history=records,searchHistoryEnabled=review,
            recentSearches=if(review) listOf("星河漫游","夜航") else emptyList(),allowHttp=true)) }
        val referenceVideo=java.io.File(ui.activity.getExternalFilesDir(null),"design-reference.mp4")
        val media=if(review && referenceVideo.isFile) referenceVideo.readBytes()
            else InstrumentationRegistry.getInstrumentation().context.assets.open("test.mp4").use { it.readBytes() }
        server.dispatcher=object:Dispatcher() {
            override fun dispatch(request:RecordedRequest):MockResponse = if(missingHero && request.path=="/poster.png") MockResponse().setResponseCode(404)
            else if(request.path in listOf("/forest.jpg","/sea.jpg") || (review && request.path=="/poster.png")) {
                val index=listOf("/poster.png","/forest.jpg","/sea.jpg").indexOf(request.path)
                val asset = if (portraitHero && index == 0) "editorial-poster.jpg" else "review-$index.jpg"
                MockResponse().setHeader("Content-Type","image/jpeg").setBody(okio.Buffer().write(InstrumentationRegistry.getInstrumentation().context.assets.open(asset).use { it.readBytes() }))
            } else if(request.path=="/live") MockResponse().setBody("#EXTM3U\n#EXTINF:-1 group-title=\"综合\",山海综合\n$base/video.mp4\n#EXTINF:-1 group-title=\"纪录\",人文纪实\n$base/video2.mp4\n#EXTINF:-1 group-title=\"影视\",城市影院\n$base/video3.mp4")
            else if(request.path=="/poster.png") MockResponse().setHeader("Content-Type","image/jpeg").setBody(okio.Buffer().write(InstrumentationRegistry.getInstrumentation().context.assets.open("editorial-poster.jpg").use { it.readBytes() }))
            else if(request.requestUrl?.encodedPath?.endsWith(".mp4")==true) MockResponse().setHeader("Content-Type","video/mp4").setBody(okio.Buffer().write(media))
            else if(request.path!!.startsWith("/synopsis")) MockResponse().setBody("<span property=\"v:summary\">一次穿越群星的旅程。每个故事，都值得被认真观看。</span>")
            else if(review && request.path!!.startsWith("/recommend")) MockResponse().setBody("""{"subjects":[{"id":"1","title":"星河漫游","card_subtitle":"2026 / 中国大陆 / 科幻 冒险 / 导演","rate":"8.5","cover":"$base/poster.png"},{"id":"2","title":"山海之间","rate":"8.2","cover":"$base/forest.jpg","episodes_info":"更新至第 6 集"},{"id":"3","title":"夜航","cover":"$base/sea.jpg","episodes_info":"悬疑 · 电影"}]}""")
            else if(request.path!!.startsWith("/recommend")) MockResponse().setBody("""{"subjects":[{"id":"1","title":"星河漫游","rate":"8.5","cover":"$base/poster.png"},{"id":"2","title":"山海之间","rate":"8.2","cover":"$base/forest.jpg"},{"id":"3","title":"一段跨越山河与四季的漫长旅程：我们的故事还没有结束","rate":"","cover":"$base/sea.jpg"},{"id":"4","title":"雨","rate":"9.1","episodes_info":"更新至第十二集 · 特别篇与幕后故事持续更新","cover":"$base/poster.png"},{"id":"5","title":"风","rate":"","cover":"$base/sea.jpg"}]}""")
            else if(request.requestUrl!!.queryParameter("ids")!=null) MockResponse().setBody("""{"list":[{"vod_content":"一次穿越群星的旅程。每个故事，都值得被认真观看。","vod_play_from":"高清线路","vod_play_url":"第1集${'$'}$base/video.mp4#第2集${'$'}$base/video2.mp4#第3集${'$'}$base/video3.mp4#第4集${'$'}$base/video4.mp4#第5集${'$'}$base/video5.mp4#第6集${'$'}$base/video6.mp4"}]}""")
            else if(review && request.requestUrl?.queryParameter("wd")==null) MockResponse().setBody("""{"list":[{"vod_id":"2","vod_name":"山海之间","type_name":"剧情","vod_pic":"$base/forest.jpg"},{"vod_id":"3","vod_name":"夜航","type_name":"悬疑","vod_pic":"$base/sea.jpg"}]}""")
            else if(review) MockResponse().setBody("""{"list":[{"vod_id":"1","vod_name":"星河漫游","vod_score":"8.5","vod_pic":"$base/poster.png"},{"vod_id":"3","vod_name":"星河之夜","type_name":"电影","vod_pic":"$base/sea.jpg"}]}""")
            else MockResponse().setBody("""{"list":[{"vod_id":"1","vod_name":"星河漫游","vod_remarks":"更新至第12集","vod_pic":"$base/poster.png"},{"vod_id":"2","vod_name":"山海之间","vod_remarks":"高清","vod_pic":"$base/poster.png"}]}""")
        }
        lateinit var model:AppModel
        ui.runOnUiThread {
            ui.activity.viewModelStore.clear()
            model=ViewModelProvider(ui.activity,object:ViewModelProvider.Factory {
                override fun <T:ViewModel> create(modelClass:Class<T>):T {
                    @Suppress("UNCHECKED_CAST")
                    return AppModel(ui.activity.application,object:Dns { override fun lookup(hostname:String)=listOf(InetAddress.getByName("127.0.0.1")) },{_,_,_->"$base/recommend"},synopsisUrl={"$base/synopsis/$it"}) as T
                }
            })[AppModel::class.java]
            ThemePreference.write(ui.activity,if(InstrumentationRegistry.getArguments().getString("appearance")=="dark") ThemeMode.DARK else ThemeMode.LIGHT)
            ui.activity.setContent { PocketTheme { Pocket(model) } }
        }
        val instrument=InstrumentationRegistry.getInstrumentation()
        fun assertGoldStar(tag: String, preview: Boolean = false) {
            val matcher = if (preview) hasTestTag(tag) and hasAnyAncestor(hasTestTag("recommendationPreview"))
                else hasTestTag(tag)
            val pixels = ui.onNode(matcher, useUnmergedTree=true).assertIsDisplayed().captureToImage().toPixelMap()
            var gold = 0
            for (y in 0 until pixels.height) for (x in 0 until pixels.width) {
                val c = pixels[x,y]
                if (c.red > .93f && c.green in .68f.. .86f && c.blue < .4f) gold++
            }
            assertTrue("$tag should contain a solid gold star", gold > pixels.width * pixels.height / 8)
        }
        fun assertHeadingContrast() {
            val pixels = ui.onNodeWithTag("pageHeading", useUnmergedTree = true).captureToImage().toPixelMap()
            var min = 1f
            var max = 0f
            for (y in 0 until pixels.height step 2) for (x in 0 until pixels.width step 2) {
                val value = pixels[x,y].luminance()
                min = minOf(min, value)
                max = maxOf(max, value)
            }
            assertTrue("Heading should contrast with the backdrop", (max+.05f)/(min+.05f) >= 4.5f)
        }
        fun capture(name:String) {
            ui.waitForIdle()
            android.os.SystemClock.sleep(450) // Let platform IME/inset and navigation animations settle before pixels.
            ui.waitForIdle()
            instrument.waitForIdleSync()
            val dir=java.io.File(instrument.targetContext.getExternalFilesDir(null),"ui-v0100-${InstrumentationRegistry.getArguments().getString("appearance","light")}").apply { mkdirs() }
            val image = checkNotNull(instrument.uiAutomation.takeScreenshot()) { "Missing screenshot for $name" }
            try {
                java.io.File(dir, "$name.png").outputStream().use {
                    check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) { "Could not save $name" }
                }
            } finally { image.recycle() }
        }
        try {
            ui.waitUntil(10000) { !model.state.value.loading }
            if(InstrumentationRegistry.getArguments().getString("compactHome")=="true") {
                ui.waitUntil(10000) { !model.state.value.recommendLoading && model.state.value.recommendations.isNotEmpty() }
                ui.onNodeWithTag("recommendCategoryPicker").assertHeightIsAtLeast(48.dp).performClick()
                ui.onNodeWithContentDescription("刷新推荐").assertIsDisplayed().performClick()
                ui.onNodeWithTag("openSearch").assertIsDisplayed()
                capture("compact-home")
                return
            }
            if(InstrumentationRegistry.getArguments().getString("motionReview")=="true") {
                ui.waitUntil(10000) { model.state.value.recommendations.isNotEmpty() }
                ui.mainClock.autoAdvance=false
                val marker=java.io.File(instrument.targetContext.getExternalFilesDir(null),"motion-ready")
                marker.createNewFile()
                try {
                    val end=android.os.SystemClock.elapsedRealtime()+11000
                    while(android.os.SystemClock.elapsedRealtime()<end) {
                        ui.mainClock.advanceTimeByFrame()
                        android.os.SystemClock.sleep(16)
                    }
                } finally { marker.delete();ui.mainClock.autoAdvance=true }
                return
            }
            if(InstrumentationRegistry.getArguments().getString("manualDesignReview")=="true") {
                if (InstrumentationRegistry.getArguments().getString("startFullscreen") == "true") {
                    ui.runOnIdle { model.open(video) }
                    ui.waitUntil(10000) { model.state.value.detail?.video?.id == video.id }
                    ui.runOnIdle { model.play(video, Episode("第2集", "$base/video2.mp4")) }
                    ui.onNodeWithContentDescription("横屏全屏").performClick()
                }
                // Keep the fixture server and Activity available for the entire human review.
                // The reviewer can end the session by closing the preview emulator.
                while(!ui.activity.isFinishing) {
                    ui.mainClock.advanceTimeBy(16)
                    android.os.SystemClock.sleep(16)
                }
                return
            }
            if(InstrumentationRegistry.getArguments().getString("uxReview")=="true") {
                ui.waitUntil(10000) { model.state.value.recommendations.isNotEmpty() }
                val done=java.io.File(ui.activity.filesDir,"ui-review-done");done.delete()
                val deadline=android.os.SystemClock.elapsedRealtime()+180000
                while(!done.exists() && android.os.SystemClock.elapsedRealtime()<deadline) {
                    ui.mainClock.advanceTimeBy(100);ui.waitForIdle();android.os.SystemClock.sleep(100)
                }
                return
            }

            if(InstrumentationRegistry.getArguments().getString("designCapture")=="true") {
                ui.waitUntil(10000) { !model.state.value.recommendLoading && model.state.value.recommendations.isNotEmpty() }
                fun back() { instrument.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK) }
                fun noHomeBack() {
                    ui.onNodeWithContentDescription("返回推荐").assertDoesNotExist()
                    ui.onNodeWithContentDescription("返回").assertDoesNotExist()
                }
                fun assertRightRail(tag: String) {
                    val search=ui.onNodeWithTag("openSearch").getUnclippedBoundsInRoot()
                    val action=ui.onNodeWithTag(tag).assertHeightIsEqualTo(48.dp).getUnclippedBoundsInRoot()
                    assertEquals("Right hit edge of $tag",search.right.value,action.right.value,1f)
                    assertEquals("Center of $tag",(search.left.value+search.right.value)/2,(action.left.value+action.right.value)/2,1f)
                }
                ui.onNodeWithContentDescription("豆瓣评分 8.2 分").assertExists()
                ui.onNodeWithText("更新至第 6 集").assertExists()
                ui.onNodeWithText("豆瓣 8.2",substring=true).assertDoesNotExist()
                val card=ui.onNodeWithTag("recommendation:1").assertHasClickAction()
                val coverLabel=if(missingHero) "暂无封面" else "星河漫游 封面"
                val artwork=hasContentDescription(coverLabel) and hasAnyAncestor(hasTestTag("recommendation:1"))
                ui.waitUntil(10_000) { ui.onAllNodes(artwork,useUnmergedTree=true).fetchSemanticsNodes().isNotEmpty() }
                if (InstrumentationRegistry.getArguments().getString("posterMotion") == "true") {
                    verifyPosterReturn(model, ::capture)
                    return
                }
                val hero=ui.onNodeWithTag("recommendPoster:1",useUnmergedTree=true).getUnclippedBoundsInRoot()
                val title=ui.onNodeWithTag("recommendTitle:1",useUnmergedTree=true).assertTextEquals("星河漫游").getUnclippedBoundsInRoot()
                val arrow=ui.onNodeWithContentDescription("查看简介",useUnmergedTree=true).getUnclippedBoundsInRoot()
                assertEquals("Hero keeps its frame for every cover",16f/9f,(hero.right-hero.left)/(hero.bottom-hero.top),.03f)
                assertEquals("Artwork frame fills the clickable card",card.getUnclippedBoundsInRoot(),hero)
                if(!missingHero) assertEquals("Decoded artwork fills the frame",hero,ui.onNode(artwork,useUnmergedTree=true).getUnclippedBoundsInRoot())
                assertEquals("Title left inset",20f,(title.left-hero.left).value,1f)
                assertEquals("Title bottom inset",20f,(hero.bottom-title.bottom).value,1f)
                val next = ui.onNodeWithTag("nextSpotlight").assertHasClickAction().assertHeightIsAtLeast(48.dp).getUnclippedBoundsInRoot()
                assertTrue("Title clears the controls",title.top >= next.bottom && arrow.left >= title.right && arrow.bottom <= hero.bottom)
                val rating = ui.onNodeWithTag("recommendRating:1",useUnmergedTree=true)
                if ((hero.right-hero.left) <= 285.dp && ui.activity.resources.configuration.fontScale >= 1.9f) {
                    // At double size the title and shuffle button take priority over the metadata row.
                    rating.assertDoesNotExist()
                    ui.onNodeWithTag("coverFacts",useUnmergedTree=true).assertDoesNotExist()
                } else {
                    val badge=rating.assertContentDescriptionEquals("豆瓣评分 8.5 分").getUnclippedBoundsInRoot()
                    assertEquals("Rating is aligned above the title",title.left.value,badge.left.value,1f)
                    val facts=ui.onNodeWithTag("coverFacts", useUnmergedTree=true).assertTextContains("2026", substring=true).getUnclippedBoundsInRoot()
                    assertTrue("Caption does not overlap rating or title",facts.left>=badge.right+7.dp && facts.bottom<=title.top)
                    assertTrue("Rating stays above the title",badge.bottom<=title.top)
                    assertGoldStar("recommendStar:1")
                }
                ui.onNodeWithText("为你推荐").assertDoesNotExist()
                val firstPoster=ui.onNodeWithTag("recommendation:2").getUnclippedBoundsInRoot()
                val resume = ui.onNodeWithTag("homeResume").assertHasClickAction().assertHeightIsAtLeast(48.dp)
                    .assert(hasText("第3集", substring = true) and hasText("已看到 01:12", substring = true))
                    .getUnclippedBoundsInRoot()
                assertEquals("Resume follows hero",12f,(resume.top-card.getUnclippedBoundsInRoot().bottom).value,1f)
                assertEquals("Grid follows resume at the normal row gap",12f,(firstPoster.top-resume.bottom).value,1f)
                capture("design-home")
                assertGoldStar("recommendStar:2")
                if (InstrumentationRegistry.getArguments().getString("artworkLight") == "true") {
                    // Sample bare margins, not the poster. Tapping must relight the same 16:9 slot.
                    fun sampleEdges(): List<androidx.compose.ui.graphics.Color> {
                        val grid = ui.onNodeWithTag("recommendationGrid").captureToImage().toPixelMap()
                        val row = grid.width / 5
                        return listOf(grid[2, row], grid[grid.width - 3, row]).onEach { c ->
                            val spread = maxOf(c.red, c.green, c.blue) - minOf(c.red, c.green, c.blue)
                            assertTrue("The cast should stay subtle at the edge: $c", spread < .12f)
                        }
                    }
                    val train = sampleEdges()
                    assertTrue("Blue and amber should flank the first poster",
                        train[0].blue > train[0].red && train[1].red > train[1].blue)
                    for (id in listOf("2", "3", "1")) {
                        ui.onNodeWithTag("nextSpotlight").performTouchInput { click() }
                        val tag = "recommendPoster:$id"
                        val target = hasTestTag(tag) and hasAnyAncestor(hasTestTag("recommendation:$id"))
                        ui.onNodeWithTag("nextSpotlight").assert(hasStateDescription("第 $id 部，共 3 部"))
                        capture("design-light-$id")
                        assertEquals(hero, ui.onNode(target, useUnmergedTree = true).getUnclippedBoundsInRoot())
                        val edges = sampleEdges()
                        when (id) {
                            "2" -> assertTrue("Forest should cast a slate shadow", edges[0].blue > edges[0].green && edges[0].blue > edges[0].red)
                            "3" -> assertTrue("Sea should have a blue right margin", edges[1].blue > edges[1].red)
                            else -> assertEquals("Loop should restore the initial colours", train, edges)
                        }
                    }
                    return
                }
                for(label in listOf("推荐","分类","直播")) {
                    val results=mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                    ui.onNodeWithText(label,useUnmergedTree=true).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { it(results) }
                    val layout=results.single()
                    assertTrue("$label: ${layout.size}, ${layout.lineCount} lines, ellipsized=${layout.isLineEllipsized(0)}", layout.lineCount==1 && !layout.isLineEllipsized(0))
                }
                if (InstrumentationRegistry.getArguments().getString("resumeOnly")=="true") {
                    ui.onNodeWithTag("homeResume").performClick()
                    ui.waitUntil(5000) { model.state.value.playback?.episode == history.playback.episode }
                    assertEquals(history.playback.position,model.state.value.playback!!.position)
                    return
                }
                val searchTarget=ui.onNodeWithTag("openSearch").assertWidthIsEqualTo(48.dp).getUnclippedBoundsInRoot()
                val hasPane=ui.onAllNodesWithTag("recommendFilterPane").fetchSemanticsNodes().isNotEmpty()
                if (hasPane) {
                    val pane=ui.onNodeWithTag("recommendFilterPane").getUnclippedBoundsInRoot()
                    assertTrue("Separate pane and poster lanes", pane.right+12.dp<=hero.left)
                    assertEquals(hero.left.value,firstPoster.left.value,1f)
                    assertEquals(hero.right.value,ui.onNodeWithTag("recommendation:3").getUnclippedBoundsInRoot().right.value,1f)
                    ui.onNodeWithTag("recommendType:movie").performClick()
                    ui.onNodeWithTag("recommendCategorySheet").performScrollToNode(hasTestTag("recommendCategory:movie:经典"))
                    ui.onNodeWithTag("recommendCategory:movie:经典").performClick()
                    assertEquals("movie",model.state.value.recommendType)
                    ui.waitUntil(10000) { !model.state.value.recommendLoading && model.state.value.recommendTag=="经典" }
                    ui.onNodeWithTag("recommendCategory:movie:经典").assertIsSelected()
                    if(InstrumentationRegistry.getArguments().getString("homeOnly")=="true") return
                } else {
                    val filterTarget=ui.onNodeWithTag("recommendCategoryPicker").assertWidthIsAtLeast(48.dp).getUnclippedBoundsInRoot()
                    assertTrue("Chart directory is below search", filterTarget.top >= searchTarget.bottom)
                    val strip = ui.onNodeWithTag("recommendChartStrip").getUnclippedBoundsInRoot()
                    assertTrue("Charts have a separate hit area", strip.right <= filterTarget.left || strip.top >= filterTarget.bottom)
                    ui.onNodeWithTag("quickChart:热门").assertIsDisplayed().assertIsSelected()
                    ui.onNodeWithText("口袋片源").assertDoesNotExist()
                    noHomeBack()
                    if(InstrumentationRegistry.getArguments().getString("homeOnly")=="true") return
                    ui.onNodeWithTag("recommendCategoryPicker").performClick(); capture("sheet-recommend"); back()
                }
                ui.onNodeWithText("分类").performClick()
                ui.waitUntil(10000) { model.state.value.catalogVideos.size==2 }
                noHomeBack()
                assertRightRail("discoverySort")
                // The previously visible home channel must never appear behind a subscription.
                fun routeFrame():android.graphics.Bitmap {
                    val image=ui.onRoot().captureToImage().asAndroidBitmap()
                    return android.graphics.Bitmap.createScaledBitmap(image,80,120,true)
                }
                fun distance(a:android.graphics.Bitmap,b:android.graphics.Bitmap):Long {
                    var sum=0L
                    for(y in 6 until 95) for(x in 2 until 70) {
                        val lhs=a.getPixel(x,y)
                        val rhs=b.getPixel(x,y)
                        for(shift in listOf(0,8,16)) sum+=kotlin.math.abs(((lhs shr shift) and 255)-((rhs shr shift) and 255))
                    }
                    return sum
                }
                val catalogFrame=routeFrame()
                ui.onNodeWithTag("nav:1").performClick()
                ui.onNodeWithTag("subscription:fixture").assertIsDisplayed()
                val subscriptionsFrame=routeFrame()
                val dispatch=ui.activity.onBackPressedDispatcher
                fun previewEnd() {
                    ui.runOnIdle {
                        val width=ui.activity.window.decorView.width.toFloat()
                        dispatch.dispatchOnBackStarted(androidx.activity.BackEventCompat(0f,0f,0f,0))
                        dispatch.dispatchOnBackProgressed(androidx.activity.BackEventCompat(width,0f,1f,0))
                    }
                    ui.mainClock.advanceTimeByFrame()
                }
                previewEnd()
                assertTrue("Root destination stays still during Back",distance(routeFrame(),subscriptionsFrame)<distance(catalogFrame,subscriptionsFrame)/2)
                ui.runOnIdle { dispatch.dispatchOnBackCancelled() }
                ui.onNodeWithTag("subscription:fixture").performClick()
                ui.waitUntil(5000) { ui.onAllNodesWithTag("subscriptionSources").fetchSemanticsNodes().isNotEmpty() }
                val detailFrame=routeFrame()
                if(InstrumentationRegistry.getArguments().getString("physicalBack")=="true") {
                    val display=ui.activity.window.decorView
                    val w=display.width.toFloat()
                    var reference=detailFrame
                    var scene="subscription"
                    val y=display.height*(InstrumentationRegistry.getArguments().getString("touchHeight")?.toFloat() ?: .5f)
                    val automation=instrument.uiAutomation
                    if (InstrumentationRegistry.getArguments().getString("flingBack")=="true") {
                        // Timed touch events keep identical travel distances comparable regardless of host load.
                        fun stroke(right:Boolean, vararg segments:Pair<Float,Int>) {
                            val start=android.os.SystemClock.uptimeMillis()
                            var elapsed=0
                            fun send(action:Int,fraction:Float) {
                                val time=start+elapsed
                                android.os.SystemClock.sleep((time-android.os.SystemClock.uptimeMillis()).coerceAtLeast(0))
                                val x=if(right) w-3f-w*fraction else 3f+w*fraction
                                val e=android.view.MotionEvent.obtain(start,time,action,x,y,0)
                                try {
                                    e.source=android.view.InputDevice.SOURCE_TOUCHSCREEN
                                    assertTrue(automation.injectInputEvent(e,false))
                                } finally { e.recycle() }
                            }
                            send(android.view.MotionEvent.ACTION_DOWN,0f)
                            var previous=0f
                            for ((end,duration) in segments) {
                                val begin=elapsed
                                val steps=(duration/8).coerceAtLeast(1)
                                for (step in 1..steps) {
                                    elapsed=begin+duration*step/steps
                                    send(android.view.MotionEvent.ACTION_MOVE,previous+(end-previous)*step/steps)
                                }
                                previous=end
                            }
                            elapsed++
                            send(android.view.MotionEvent.ACTION_UP,previous)
                            android.os.SystemClock.sleep(300)
                        }
                        val platformEdge=InstrumentationRegistry.getArguments().getString("touchHeight")!=null
                        for(right in listOf(false,true)) {
                            if (!platformEdge) {
                                stroke(right,.14f to 360)
                                ui.onNodeWithTag("subscriptionSources").assertIsDisplayed()
                                stroke(right,.14f to 48,.14f to 160)
                                ui.onNodeWithTag("subscriptionSources").assertIsDisplayed()
                                stroke(right,.60f to 330,.38f to 48)
                                ui.onNodeWithTag("subscriptionSources").assertIsDisplayed()
                            }
                            stroke(right,.14f to 48)
                            ui.onNodeWithTag("subscription:fixture").assertIsDisplayed()
                            if (!right) {
                                ui.onNodeWithTag("subscription:fixture").performClick()
                                ui.onNodeWithTag("subscriptionSources").assertIsDisplayed()
                            }
                        }
                        return
                    }
                    fun swipe(right:Boolean, commit:Boolean) {
                        val down=android.os.SystemClock.uptimeMillis()
                        val sign=if(right) -1 else 1
                        fun touch(action:Int, fraction:Float) {
                            val x=(if(right) w-3f else 3f)+sign*fraction*w
                            val event=android.view.MotionEvent.obtain(down,android.os.SystemClock.uptimeMillis(),action,x,y,0)
                            try {
                                event.source=android.view.InputDevice.SOURCE_TOUCHSCREEN
                                assertTrue(automation.injectInputEvent(event,true))
                            } finally { event.recycle() }
                        }
                        fun move(from:Float,to:Float) {
                            for(step in 1..8) {
                                touch(android.view.MotionEvent.ACTION_MOVE,from+(to-from)*step/8)
                                android.os.SystemClock.sleep(12)
                            }
                        }
                        fun assertDisplacement(fraction:Float) {
                            android.os.SystemClock.sleep(120)
                            val frame=routeFrame()
                            val samples= (0..55).map { shift ->
                                var error=0L
                                // Match the moving detail toolbar and source rows inside the visible slice.
                                for(y0 in 8..42) for(x0 in 2 until 76-shift) {
                                    val x=if(right) 79-x0 else x0
                                    val a=frame.getPixel(x+sign*shift,y0)
                                    val b=reference.getPixel(x,y0)
                                    for(c in listOf(0,8,16)) error+=kotlin.math.abs(((a shr c) and 255)-((b shr c) and 255))
                                }
                                error.toDouble()/(74-shift)
                            }
                            val shift=samples.indices.minBy { samples[it] }
                            val file=java.io.File(instrument.targetContext.getExternalFilesDir(null),"physical-$scene-$right-$fraction.png")
                            file.outputStream().use { frame.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
                            assertEquals("Visible displacement while finger held, right=$right",fraction,shift/80f,.09f)
                        }
                        touch(android.view.MotionEvent.ACTION_DOWN,0f)
                        try {
                            move(0f,.25f); assertDisplacement(.25f)
                            move(.25f,.50f); assertDisplacement(.50f)
                            move(.50f,.20f); assertDisplacement(.20f)
                            val end=if(commit) .63f else .01f
                            move(.20f,end); touch(android.view.MotionEvent.ACTION_UP,end)
                        } catch (failure:Throwable) {
                            touch(android.view.MotionEvent.ACTION_CANCEL,0f)
                            throw failure
                        }
                        android.os.SystemClock.sleep(300)
                    }
                    swipe(false,false)
                    ui.onNodeWithTag("subscriptionSources").assertIsDisplayed()
                    assertTrue(distance(routeFrame(),detailFrame)<distance(subscriptionsFrame,detailFrame)/4)
                    swipe(true,true)
                    ui.waitUntil(5000) { ui.onAllNodesWithTag("subscription:fixture").fetchSemanticsNodes().isNotEmpty() }
                    ui.onNodeWithTag("nav:3").performClick()
                    ui.onNodeWithTag("settingsList").performScrollToNode(hasTestTag("settingsNetwork"))
                    ui.onNodeWithTag("settingsNetwork").performClick()
                    ui.onNodeWithContentDescription("返回设置").assertIsDisplayed()
                    reference=routeFrame()
                    scene="settings"
                    swipe(true,false)
                    ui.onNodeWithContentDescription("返回设置").assertIsDisplayed()
                    swipe(false,true)
                    ui.waitUntil(5000) { ui.onAllNodesWithTag("settingsNetwork").fetchSemanticsNodes().isNotEmpty() }
                    ui.onNodeWithTag("nav:0").performClick()
                    ui.onNodeWithText("推荐").performClick()
                    ui.onNodeWithTag("openSearch").performClick()
                    ui.onNodeWithTag("searchInput").performTextInput("星河")
                    ui.onNodeWithTag("searchInput").performImeAction()
                    ui.waitUntil(10000) { !model.state.value.searching && model.state.value.results.size==2 }
                    capture("physical-search-ready")
                    reference=routeFrame()
                    scene="search"
                    swipe(false,false)
                    ui.onNodeWithTag("searchResults").assertIsDisplayed()
                    swipe(true,true)
                    ui.onNodeWithTag("recommendationGrid").assertIsDisplayed()
                    return
                }
                previewEnd()
                val preview=routeFrame()
                for((name,image) in mapOf("catalog" to catalogFrame,"parent" to subscriptionsFrame,"detail" to detailFrame,"preview" to preview)) {
                    java.io.File(instrument.targetContext.getExternalFilesDir(null),"route-$name.png").outputStream().use { image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
                }
                assertTrue("Detail reveals subscriptions, including after visiting the catalog",
                    distance(preview,subscriptionsFrame)<minOf(distance(preview,catalogFrame),distance(preview,detailFrame)))
                ui.runOnIdle { dispatch.onBackPressed() }
                ui.waitUntil(5000) { ui.onAllNodesWithTag("subscription:fixture").fetchSemanticsNodes().isNotEmpty() }
                ui.onNodeWithTag("nav:0").performClick()
                if(InstrumentationRegistry.getArguments().getString("routeOnly")=="true") return
                val tabs=ui.onNodeWithTag("recommendToolbar").getUnclippedBoundsInRoot()
                val sourceButton=ui.onNodeWithTag("catalogSourcePicker").assertHeightIsAtLeast(48.dp).getUnclippedBoundsInRoot()
                val genreButton=ui.onNodeWithTag("catalogGenrePicker").assertHeightIsAtLeast(48.dp).getUnclippedBoundsInRoot()
                val sortButton=ui.onNodeWithTag("discoverySort").getUnclippedBoundsInRoot()
                assertTrue("Space below tabs",sourceButton.top >= tabs.bottom + 7.dp)
                assertTrue("Filters can wrap without intersecting",genreButton.left >= sourceButton.right + 7.dp || genreButton.top >= sourceButton.bottom)
                assertTrue("Sort has a separate hit area",maxOf(sourceButton.right,genreButton.right) <= sortButton.left - 7.dp)
                capture("design-catalog")
                if(InstrumentationRegistry.getArguments().getString("catalogOnly")=="true") return
                for((tag,name) in listOf("catalogSourcePicker" to "catalog-source","catalogGenrePicker" to "genre","discoverySort" to "sort")) {
                    ui.onNodeWithTag(tag).performClick();capture("sheet-$name");back()
                }
                ui.onNodeWithTag("liveTab").performClick()
                ui.waitUntil(10000) { model.state.value.liveChannels.size==3 }
                noHomeBack();assertRightRail("liveRefresh");capture("design-live")
                ui.onNodeWithTag("liveSourcePicker").performClick();capture("sheet-live-source");back()
                val frames=PlaybackMetrics.frames
                ui.onNodeWithTag("liveChannel:山海综合").performClick()
                ui.waitUntil(20000) { PlaybackMetrics.frames>frames }
                ui.onNodeWithText("全部选集").assertDoesNotExist()
                ui.onNodeWithText("上一集").assertDoesNotExist()
                ui.onNodeWithText("下一集").assertDoesNotExist()
                ui.onNodeWithText("重试选集").assertDoesNotExist()
                val backTarget=ui.onNodeWithContentDescription("返回频道").assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp).getUnclippedBoundsInRoot()
                val moreTarget=ui.onNodeWithContentDescription("更多播放选项").assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp).getUnclippedBoundsInRoot()
                assertEquals(backTarget.top.value,moreTarget.top.value,1f)
                capture("design-live-player")
                ui.onNodeWithContentDescription("更多播放选项").performClick();capture("sheet-live-options")
                ui.onNodeWithContentDescription("关闭").performClick()
                ui.onNodeWithContentDescription("返回频道").performClick()
                ui.onNodeWithText("推荐").performClick()
                ui.onNodeWithTag("recommendation:1").performClick()
                ui.waitUntil(10000) { model.state.value.recommendSynopsis!=null }
                assertTrue(model.state.value.searchQuery.isEmpty())
                ui.onNodeWithTag("searchRecommendationSources").assertIsDisplayed()
                capture("design-recommendation-preview")
                assertGoldStar("recommendStar:1", preview = true)
                ui.onNodeWithContentDescription("关闭详情").performClick()
                ui.onNodeWithTag("recommendation:1").assertIsDisplayed()
                ui.onNodeWithTag("recommendation:1").performClick()
                ui.onNodeWithTag("searchRecommendationSources").performClick()
                ui.waitUntil(10000) { model.state.value.searchQuery=="星河漫游" && !model.state.value.searching }
                assertNull(model.state.value.recommendPreview)
                ui.onNodeWithContentDescription("返回推荐").performClick()


                ui.onNodeWithTag("openSearch").performClick()
                ui.onNodeWithContentDescription("返回推荐").assertIsDisplayed()
                ui.onNodeWithTag("recommendationGrid").assertDoesNotExist()
                ui.onNodeWithTag("searchSuggestion:山海之间").assertHeightIsAtLeast(48.dp)
                capture("design-search-input")
                assertGoldStar("suggestionStar:2")
                ui.onNodeWithTag("searchInput").performTextInput("星河")
                ui.onNodeWithTag("searchInput").performImeAction()
                ui.waitUntil(10000) { !model.state.value.searching && model.state.value.results.size==2 }
                capture("design-search")
                ui.onNodeWithText("星河漫游").performClick()
                val resumeAction=ui.onNodeWithText("继续第3集",useUnmergedTree=true)
                ui.waitUntil(15000) { model.state.value.probeEpisodes[video.probeKey()]?.name=="第3集" }
                resumeAction.assertIsDisplayed()
                capture("design-search-expanded")
                ui.onNodeWithTag("sourceChoice:${source.key}:1").performClick()
                ui.waitUntil(10000) { model.state.value.playback?.episode?.name=="第3集" }
                assertTrue(model.state.value.playback!!.position>=72000)
                ui.onNodeWithContentDescription("返回列表").performClick()
                ui.onNodeWithTag("searchPoster:1").performClick()
                ui.waitUntil(10000) { model.state.value.detail!=null }
                capture("design-detail")
                ui.onNodeWithTag("detailPlay").assertIsDisplayed()
                ui.onNodeWithTag("detailEpisodes").performClick();capture("sheet-detail-episodes");back()
                ui.onNodeWithContentDescription("关闭详情").performClick()
                ui.onNodeWithTag("nav:1").performClick()
                capture("design-subscriptions")
                assertHeadingContrast()
                ui.onNodeWithTag("swipeSubscription:fixture").performTouchInput { swipeLeft() }
                capture("design-subscription-swipe")
                ui.onNodeWithContentDescription("删除订阅").performClick()
                capture("sheet-subscription-delete")
                ui.onNodeWithText("取消").performClick()
                ui.onNodeWithTag("swipeSubscription:fixture").performTouchInput { swipeRight() }
                ui.onNodeWithText("分享片源").performClick();capture("sheet-share");back()
                ui.onNodeWithTag("subscription:fixture").performClick()
                ui.waitUntil(5000) { ui.onAllNodesWithTag("subscriptionSources").fetchSemanticsNodes().isNotEmpty() }
                ui.onNodeWithTag("subscriptionsList").assertDoesNotExist()
                ui.onNodeWithTag("subscriptionSources").assertIsDisplayed()
                capture("design-subscription-detail")
                ui.onNodeWithContentDescription("返回订阅").performClick()
                ui.waitUntil(5000) { ui.onAllNodesWithTag("subscription:fixture").fetchSemanticsNodes().isNotEmpty() }
                ui.onNodeWithTag("subscription:fixture").assertIsDisplayed()
                ui.onNodeWithTag("nav:2").performClick()
                capture("design-history")
                assertHeadingContrast()
                ui.onNodeWithContentDescription("搜索历史").performClick()
                ui.onNodeWithTag("historySearch").performTextInput("山海")
                ui.onNodeWithTag("historySearch").performImeAction()
                capture("design-history-search")
                ui.onNodeWithContentDescription("返回历史").assertDoesNotExist()
                ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
                val id=HistoryGroups.key(video).stableKey
                ui.onNodeWithTag("swipeHistory:$id").performTouchInput { swipeLeft() }
                capture("design-history-swipe")
                ui.onNodeWithTag("deleteHistory:$id").performClick()
                capture("sheet-history-delete")
                ui.onNodeWithText("取消").performClick()
                ui.onNodeWithTag("nav:3").performClick()
                capture("design-settings")
                assertHeadingContrast()
                for((tag,name) in listOf("settingsNetwork" to "network","settingsStorage" to "storage")) {
                    ui.onNodeWithTag("settingsList").performScrollToNode(hasTestTag(tag))
                    ui.onNodeWithTag(tag).performClick()
                    capture("design-$name")
                    if (tag == "settingsStorage") {
                        ui.onNodeWithText("查看用量明细").assertHeightIsAtLeast(48.dp).performClick()
                        ui.onNodeWithText("响应内存").assertIsDisplayed()
                        capture("design-storage-details")
                        ui.onNodeWithText("收起用量明细").performClick()
                        ui.onNodeWithText("响应内存").assertDoesNotExist()
                        ui.onNodeWithText("清理缓存").assertHeightIsAtLeast(48.dp)
                    }
                    ui.onNodeWithContentDescription("返回设置").performClick()
                }
                ui.onNodeWithTag("settingsList").performScrollToNode(hasTestTag("settingsAppearance"))
                ui.onNodeWithTag("customAccent").performClick()
                ui.onNodeWithTag("colorPlane").assertIsDisplayed()
                capture("design-theme-color")
                instrument.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                ui.onNodeWithTag("settingsList").performScrollToNode(hasTestTag("settingsUpdates"))
                ui.onNodeWithTag("settingsUpdates").performClick()
                capture("sheet-update")
                instrument.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                ui.onNodeWithTag("settingsList").performScrollToNode(hasTestTag("settingsSourceRules"))
                ui.onNodeWithTag("settingsSourceRules").performClick()
                ui.onNodeWithTag("settingsList").performScrollToNode(hasTestTag("settingsRule:${source.key}"))
                capture("design-rules")
                ui.onNodeWithTag("settingsRule:${source.key}").performClick()
                capture("sheet-source-rules")
                instrument.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                ui.onNodeWithTag("nav:2").performClick()
                ui.onNodeWithContentDescription("筛选历史").performClick()
                capture("sheet-history-filter")
                ui.onNodeWithContentDescription("关闭").performClick()
                ui.onNodeWithContentDescription("管理观看历史").performClick()
                ui.onNodeWithText("清空全部观看历史").performClick()
                capture("sheet-history-clear")
                instrument.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                ui.onNodeWithTag("nav:1").performClick()
                ui.onNodeWithContentDescription("添加订阅").performClick()
                capture("sheet-add-subscription")
                ui.onNodeWithText("粘贴 JSON").performClick()
                capture("sheet-json")
                instrument.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                instrument.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                return
            }
            assertEquals("History artwork survives persistence",video.poster,model.state.value.saved.history.first().playback.video.poster)
            ui.onNodeWithTag("mainNavigation").assertExists()
            ui.onNodeWithTag("recommendationGrid").assertExists()
            ui.onNodeWithContentDescription("外观设置").assertDoesNotExist()
            val navOrder = listOf(0,2,1,3).map { ui.onNodeWithTag("nav:$it").getUnclippedBoundsInRoot() }
            val rail = ui.activity.resources.configuration.screenWidthDp >= 840
            assertTrue("Destination order follows the active navigation axis",navOrder.zipWithNext().all { (a,b) ->
                if(rail) a.bottom<=b.top else a.right<=b.left
            })
            if (!rail) listOf("首页","历史","订阅","设置").forEach {
                ui.onNodeWithContentDescription(it).assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            }
            ui.onNodeWithTag("openSearch").performClick()
            ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
            ui.onNodeWithTag("openSearch").assertIsDisplayed().performClick()
            ui.onNodeWithTag("searchInput").performTextInput("星河")
            capture("00-keyboard")
            ui.onNodeWithContentDescription("开始搜索").assertHeightIsAtLeast(48.dp).performClick()
            ui.waitUntil(10000) { !model.state.value.searching && model.state.value.results.size==2 }
            ui.onNodeWithTag("searchResults").performScrollToNode(hasText("星河漫游"))
            ui.waitUntil(10000) { ui.onAllNodesWithContentDescription("星河漫游 封面").fetchSemanticsNodes().isNotEmpty() }
            val result = ui.onNodeWithTag("searchVideo:1", useUnmergedTree=true).getUnclippedBoundsInRoot()
            val cover = ui.onNodeWithContentDescription("星河漫游 封面", useUnmergedTree=true).getUnclippedBoundsInRoot()
            ui.onNodeWithText("搜索结果").assertDoesNotExist()
            val card = ui.onNodeWithTag("searchGroup:${VideoGroups.familyKey(video)}").getUnclippedBoundsInRoot()
            assertEquals(MediaCardInset.value, (cover.left-card.left).value, 1f)
            assertEquals(MediaCardInset.value, (cover.top-card.top).value, 1f)
            assertEquals(result.left.value, cover.left.value, 1f)
            assertEquals(result.top.value, cover.top.value, 1f)
            if (ui.activity.resources.configuration.screenWidthDp < 600) {
                // The dock is deliberately absent until the platform keyboard finishes closing.
                ui.waitUntil(5_000) { ui.onAllNodesWithTag("nav:0").fetchSemanticsNodes().isNotEmpty() }
                val first = ui.onNodeWithTag("nav:0").getUnclippedBoundsInRoot()
                val last = ui.onNodeWithTag("nav:3").getUnclippedBoundsInRoot()
                val field = ui.onNodeWithTag("searchInput").getUnclippedBoundsInRoot()
                assertEquals((first.right-first.left).value, (last.right-last.left).value, 1f)
                val arrow=ui.onNodeWithContentDescription("返回推荐").getUnclippedBoundsInRoot()
                assertTrue(arrow.right < field.left)
                assertEquals((arrow.top.value+arrow.bottom.value)/2,(field.top.value+field.bottom.value)/2,1f)
                assertEquals(first.top.value, last.top.value, 1f)
            }
            capture("01-search")
            ui.onNodeWithText("星河漫游").performClick()
            ui.onNodeWithTag("searchPoster:1").performScrollTo().performClick()
            ui.waitUntil(10000) { model.state.value.detail!=null }
            ui.onNodeWithTag("detailPlay").assertIsDisplayed()
            ui.onNodeWithTag("detailPlay").assertContentDescriptionContains("继续观看")
            capture("06-detail")
            val warmCover = requireNotNull(model.posters.cached(video.poster))
            ui.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
            ui.runOnUiThread { ui.activity.application.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) }
            ui.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
            ui.waitForIdle()
            assertSame("Previous page artwork stays warm through ordinary backgrounding",warmCover,model.posters.cached(video.poster))
            ui.onNodeWithContentDescription("关闭详情",useUnmergedTree=true).performClick()
            ui.waitUntil(5000) { model.state.value.detail==null }
            ui.onNodeWithTag("nav:1").performClick()
            ui.onNodeWithText("订阅管理").assertDoesNotExist()
            capture("02-subscriptions")
            ui.onNodeWithTag("subscription:fixture").performClick()
            ui.onNodeWithTag("subscriptionSources").assertIsDisplayed()
            ui.onNodeWithContentDescription("启用或停用 示例来源").assertIsDisplayed()
            capture("02-subscription-detail")
            ui.onNodeWithContentDescription("返回订阅").performClick()
            ui.onNodeWithText("播放与网络").assertDoesNotExist()
            ui.onNodeWithTag("nav:3").performClick()
            ui.onNodeWithTag("settingsAppearance").assertIsDisplayed()
            ui.onNodeWithTag("settingsUpdates").assertIsDisplayed()
            ui.onNodeWithTag("settingsList").performScrollToNode(hasText("播放与网络"))
            ui.onNodeWithText("播放与网络").performClick()
            ui.onNodeWithTag("settingsList").performScrollToNode(hasText("允许未加密 HTTP"))
            ui.onNodeWithText("允许未加密 HTTP").assertIsDisplayed()
            capture("03-settings")
            ui.onNodeWithText("自动 HLS 广告过滤").assertDoesNotExist()
            ui.onNodeWithContentDescription("返回设置").performClick()
            ui.onNodeWithTag("settingsList").performScrollToNode(hasTestTag("settingsSourceRules"))
            ui.onNodeWithTag("settingsSourceRules").performClick()
            ui.onNodeWithTag("settingsList").performScrollToNode(hasText("自动 HLS 广告过滤"))
            ui.onNodeWithText("自动 HLS 广告过滤").performClick()
            ui.waitUntil(5000) { model.state.value.saved.adFilter }
            ui.onNodeWithText("自动 HLS 广告过滤").performClick()
            ui.waitUntil(5000) { !model.state.value.saved.adFilter }
            ui.onNodeWithContentDescription("返回设置").performClick()
            ui.onNodeWithTag("settingsList").performScrollToNode(hasText("存储与缓存"))
            ui.onNodeWithText("存储与缓存").performClick()
            ui.onNodeWithTag("settingsList").performScrollToNode(hasText("清理缓存"))
            ui.onNodeWithText("清理缓存").assertHeightIsAtLeast(48.dp)
            ui.onNodeWithTag("nav:2").performClick()
            ui.onNodeWithTag("historyGroups").performScrollToNode(hasTestTag("continue:${HistoryGroups.key(video).stableKey}"))
            ui.onNodeWithTag("continue:${HistoryGroups.key(video).stableKey}").assertHeightIsAtLeast(48.dp)
            ui.waitUntil(10000) { ui.onAllNodesWithContentDescription("星河漫游 封面").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("观看历史").assertDoesNotExist()
            capture("04-history")

            ui.onNodeWithTag("nav:0").performClick()
            if(ui.onAllNodesWithContentDescription("返回推荐").fetchSemanticsNodes().isNotEmpty()) ui.onNodeWithContentDescription("返回推荐").performClick()
            ui.waitUntil(10000) { !model.state.value.recommendLoading && model.state.value.recommendations.size==5 }
            ui.waitUntil(10000) { ui.onAllNodesWithContentDescription("星河漫游 封面").fetchSemanticsNodes().isNotEmpty() }
            capture("05-discovery")
            ui.onNodeWithText("最近观看").assertDoesNotExist()
            ui.onNodeWithTag("nav:2").performClick()
            ui.onNodeWithContentDescription("搜索历史").performClick()
            ui.onNodeWithTag("historySearch").performTextInput("星河")
            ui.onNodeWithTag("historySearch").performImeAction()
            ui.onNodeWithTag("historyGroups").performScrollToNode(hasTestTag("continue:${HistoryGroups.key(video).stableKey}"))
            ui.onNodeWithTag("continue:${HistoryGroups.key(video).stableKey}").assertIsDisplayed()
            ui.onNodeWithTag("historySearch").performTextReplacement("不存在")
            ui.onNodeWithText("没有匹配记录").assertIsDisplayed()
            ui.onNodeWithTag("historySearch").performTextClearance()
            instrument.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            capture("08-history-query")
            if(InstrumentationRegistry.getArguments().getString("uxReview")=="true") {
                val done=java.io.File(ui.activity.filesDir,"history-review-done");done.delete()
                val deadline=android.os.SystemClock.elapsedRealtime()+180000
                while(!done.exists() && android.os.SystemClock.elapsedRealtime()<deadline) {
                    ui.mainClock.advanceTimeBy(100);ui.waitForIdle();android.os.SystemClock.sleep(100)
                }
            }

            ui.onNodeWithTag("nav:0").performClick()
            ui.onNodeWithText("推荐",useUnmergedTree=true).performClick()
            val grid=ui.onNodeWithTag("recommendationGrid")
            var expectedTitleOffset:Float?=null

            for(id in listOf("2","3","4","5")) {
                grid.performScrollToNode(hasTestTag("recommendation:$id"))
                val card=ui.onNodeWithTag("recommendation:$id").getUnclippedBoundsInRoot()
                val title=ui.onNodeWithTag("recommendTitle:$id",useUnmergedTree=true).getUnclippedBoundsInRoot()
                val poster=ui.onNodeWithTag("recommendPoster:$id",useUnmergedTree=true).getUnclippedBoundsInRoot()
                assertEquals("Poster touches left edge",card.left.value,poster.left.value,1f)
                if((card.right-card.left).value<240f) assertEquals("Poster touches right edge",card.right.value,poster.right.value,1f)
                assertEquals("Poster touches top edge",card.top.value,poster.top.value,1f)
                if(id in listOf("3","5")) ui.onNodeWithTag("recommendRating:$id",useUnmergedTree=true).assertDoesNotExist()
                else ui.onNodeWithTag("recommendRating:$id",useUnmergedTree=true).assertExists()
                if(expectedTitleOffset==null) expectedTitleOffset=title.top.value-card.top.value
                assertEquals("Title anchor",expectedTitleOffset!!,(title.top-card.top).value,1f)
                val bottomInset=(card.bottom-title.bottom).value
                if(id=="4") assertTrue("Episode metadata has a line below the title",bottomInset>10f)
                else assertEquals("Title-only card has no reserved metadata slot",8f,bottomInset,1f)
            }
            grid.performScrollToIndex(1)
            fun bounds(id:String)=ui.onNodeWithTag("recommendation:$id").getUnclippedBoundsInRoot()
            val short=bounds("2")
            val long=bounds("3")
            val nextLeft=bounds("4")
            val nextRight=bounds("5")
            assertEquals(short.left.value,nextLeft.left.value,1f)
            assertEquals(long.left.value,nextRight.left.value,1f)
            assertEquals(short.bottom.value+12f,nextLeft.top.value,1f)
            assertEquals(long.bottom.value+12f,nextRight.top.value,1f)
            assertTrue("The next two covers begin at different heights",nextLeft.top < nextRight.top)
            val dispatcher=ui.activity.onBackPressedDispatcher
            fun drag(edge:Int, fraction:Float=.5f) {
                val width=ui.activity.window.decorView.width.toFloat()
                ui.runOnIdle {
                    val start=if(edge==androidx.activity.BackEventCompat.EDGE_LEFT) 0f else width
                    dispatcher.dispatchOnBackStarted(androidx.activity.BackEventCompat(start,0f,0f,edge))
                    val x=if(edge==androidx.activity.BackEventCompat.EDGE_LEFT) width*fraction else width*(1f-fraction)
                    dispatcher.dispatchOnBackProgressed(androidx.activity.BackEventCompat(x,0f,fraction,edge))
                }
                ui.mainClock.advanceTimeByFrame()
            }
            fun crop(rect:androidx.compose.ui.geometry.Rect):android.graphics.Bitmap {
                val image=ui.onRoot().captureToImage().asAndroidBitmap()
                return android.graphics.Bitmap.createBitmap(image,rect.left.roundToInt(),rect.top.roundToInt(),
                    rect.width.roundToInt(),rect.height.roundToInt())
            }
            capture("waterfall")
            val ratingBounds=ui.onNodeWithTag("recommendRating:4",useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
            val originalBadge=crop(ratingBounds)
            ui.mainClock.autoAdvance=false
            try {
                ui.onNodeWithTag("recommendation:4").performClick()
                ui.mainClock.advanceTimeBy(144)
                capture("poster-expanding")
                ui.mainClock.advanceTimeBy(480)
                ui.onNodeWithTag("recommendationPreview").assertIsDisplayed()
                capture("poster-expanded")
                drag(androidx.activity.BackEventCompat.EDGE_RIGHT)
                capture("poster-return-half")
                ui.runOnIdle { dispatcher.dispatchOnBackCancelled() }
                ui.mainClock.advanceTimeBy(250)
                ui.onNodeWithContentDescription("关闭详情").assertIsDisplayed()
                assertEquals("4", model.state.value.recommendPreview?.id)
                capture("poster-return-cancelled")
                drag(androidx.activity.BackEventCompat.EDGE_LEFT,1f)
                capture("poster-at-origin")
                assertTrue("Original thumbnail rating is visible before the overlay is disposed",originalBadge.sameAs(crop(ratingBounds)))
                ui.runOnIdle { dispatcher.onBackPressed() }
                ui.mainClock.advanceTimeBy(350)
                assertNull(model.state.value.recommendPreview)
                ui.onNodeWithTag("expandedPoster").assertDoesNotExist()
                assertEquals(nextLeft,bounds("4"))
                capture("poster-returned")
                ui.onNodeWithTag("recommendation:4").performClick()
                ui.mainClock.advanceTimeBy(350)
                ui.onNodeWithContentDescription("关闭详情").performClick()
                ui.mainClock.advanceTimeBy(350)
                assertNull(model.state.value.recommendPreview)
                assertEquals(nextLeft,bounds("4"))
            } finally { ui.mainClock.autoAdvance=true }
            grid.performTouchInput { swipeUp(durationMillis=600) }
            ui.onNodeWithTag("searchInput").assertIsNotDisplayed()
            capture("08-aligned-grid")
            grid.performScrollToIndex(0)
            ui.onNodeWithTag("recommendationGrid").performScrollToIndex(0)
            if (ui.onAllNodesWithContentDescription("刷新推荐").fetchSemanticsNodes().isEmpty()) ui.onNodeWithTag("recommendCategoryPicker").performClick()
            ui.onNodeWithContentDescription("刷新推荐").assertHeightIsAtLeast(48.dp).performClick()
            ui.waitUntil(10000) { !model.state.value.recommendLoading }
            ui.onNode(hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange))
                .performScrollToNode(hasTestTag("recommendation:1"))
            ui.onNodeWithTag("recommendation:1").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            capture("07-discovery-action")
            fun smallFrame()=android.graphics.Bitmap.createScaledBitmap(
                ui.onRoot().captureToImage().asAndroidBitmap(),32,64,true)
            val homeFrame=smallFrame()
            val featuredBounds=bounds("1")
            ui.onNodeWithTag("recommendation:1").performClick()
            ui.onNodeWithTag("searchRecommendationSources").performClick()
            ui.waitUntil(10000) { !model.state.value.searching && model.state.value.results.size==2 }
            ui.onNodeWithTag("searchInput").assertTextContains("星河漫游")
            ui.onNodeWithTag("expandedPoster").assertDoesNotExist()
            assertNull(model.state.value.recommendPreview)
            ui.mainClock.autoAdvance=false
            try {
                drag(androidx.activity.BackEventCompat.EDGE_LEFT,1f)
                val preview=smallFrame()
                var channelError=0L
                for(y in 0 until preview.height) for(x in 0 until preview.width) {
                    val home=homeFrame.getPixel(x,y)
                    val actual=preview.getPixel(x,y)
                    for(shift in 0..16 step 8) {
                        channelError+=kotlin.math.abs(((home shr shift) and 255)-((actual shr shift) and 255))
                    }
                }
                val meanError=channelError.toFloat()/(preview.width*preview.height*3)
                assertTrue("Search back preview must match home before expansion (mean RGB error $meanError)",meanError<7f)
                capture("recommendation-search-back-preview")
                ui.runOnIdle { dispatcher.onBackPressed() }
                ui.mainClock.advanceTimeBy(240)
                ui.onNodeWithTag("recommendationGrid").assertIsDisplayed()
                ui.onNodeWithTag("expandedPoster").assertDoesNotExist()
                assertEquals("Returning home preserves the toolbar and scroll offset",featuredBounds,bounds("1"))
                capture("recommendation-search-return")
            } finally { ui.mainClock.autoAdvance=true }
            ui.onNodeWithTag("recommendation:1").performClick()
            ui.onNodeWithTag("searchRecommendationSources").performClick()
            ui.onNodeWithTag("nav:3").performClick()
            ui.onNodeWithTag("searchInput").assertDoesNotExist()
            ui.onNodeWithTag("nav:0").performClick()
            ui.onNodeWithTag("searchResults").assertExists()
            ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
            ui.onNodeWithTag("recommendationGrid").assertExists()
            assertFalse(model.state.value.searching)
            ui.onNodeWithTag("nav:0").performClick()
            if(ui.onAllNodesWithContentDescription("返回推荐").fetchSemanticsNodes().isNotEmpty()) ui.onNodeWithContentDescription("返回推荐").performClick()
            ui.onNodeWithTag("continueWatching").assertDoesNotExist()
            ui.onNodeWithTag("nav:2").performClick()
            ui.onNodeWithTag("historyGroups").performScrollToNode(hasTestTag("continue:${HistoryGroups.key(video).stableKey}"))
            ui.onNodeWithTag("continue:${HistoryGroups.key(video).stableKey}").performClick()
            ui.waitUntil(5000) { model.state.value.playback!=null }
            assertEquals(72000L,model.state.value.playback!!.position)
            ui.runOnIdle { model.stopPlayback() }
            ui.waitUntil(10000) { PlaybackMetrics.created==PlaybackMetrics.released }

        } finally { ui.runOnUiThread { ui.activity.viewModelStore.clear() };server.shutdown() }
    }

    // Run with -e designCapture true -e posterMotion true on the portrait phone fixture.
    // Eviction must not remove the pixels already displayed by either end of the transition.
    private fun verifyPosterReturn(model: AppModel, capture: (String) -> Unit) {
        val dispatcher = ui.activity.onBackPressedDispatcher
        fun drag(right: Boolean, fraction: Float) {
            val edge = if (right) androidx.activity.BackEventCompat.EDGE_RIGHT else androidx.activity.BackEventCompat.EDGE_LEFT
            ui.runOnIdle {
                val width = ui.activity.window.decorView.width.toFloat()
                dispatcher.dispatchOnBackStarted(androidx.activity.BackEventCompat(if (right) width else 0f, 0f, 0f, edge))
                val x = width * if (right) 1f - fraction else fraction
                dispatcher.dispatchOnBackProgressed(androidx.activity.BackEventCompat(x, 0f, fraction, edge))
            }
            ui.mainClock.advanceTimeBy(48)
        }
        for ((id, label) in listOf("1" to "星河漫游", "2" to "山海之间")) {
            val poster = ui.onNodeWithTag("recommendPoster:$id", useUnmergedTree = true)
            val source = poster.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            ui.onNode(hasContentDescription("$label 封面") and hasAnyAncestor(hasTestTag("recommendation:$id")),
                useUnmergedTree = true).assertIsDisplayed()
            ui.runOnIdle { model.posters.trimMemory() }
            ui.onNodeWithTag("recommendation:$id").performClick()
            val shown = hasContentDescription("$label 封面") and hasAnyAncestor(hasTestTag("recommendationPreview"))
            ui.waitUntil(5000) { ui.onAllNodes(shown, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            val end = ui.onNode(shown, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            ui.runOnIdle { model.posters.trimMemory() }
            ui.mainClock.autoAdvance = false
            try {
                drag(true, .5f)
                capture("poster-$id-half")
                val pixels = ui.onRoot().captureToImage().toPixelMap()
                fun checkTexture(area: androidx.compose.ui.geometry.Rect, y: Float, where: String) {
                    val row = (area.top + y * area.height).roundToInt()
                    val values = (20..72).map { x ->
                        val c = pixels[(area.left + area.width * x / 100).roundToInt(), row]
                        c.red + c.green + c.blue
                    }
                    assertTrue("$label $where must show artwork, not a flat placeholder",
                        values.max() - values.min() > .055f)
                }
                // Narrow exposed band of the source, and the centre of the moving photo.
                checkTexture(source, if (id == "1") .055f else .84f, "home")
                checkTexture(androidx.compose.ui.geometry.lerp(source, end, .5f), .43f, "in transit")
                ui.runOnIdle { dispatcher.dispatchOnBackCancelled() }
                ui.mainClock.advanceTimeBy(350)
                ui.onNode(shown, useUnmergedTree = true).assertIsDisplayed()
                assertEquals(id, model.state.value.recommendPreview?.id)
                capture("poster-$id-cancel")
                drag(false, .92f)
                capture("poster-$id-end")
                ui.runOnIdle { dispatcher.onBackPressed() }
                ui.mainClock.advanceTimeBy(350)
                ui.onNodeWithTag("expandedPoster").assertDoesNotExist()
                assertNull(model.state.value.recommendPreview)
                assertEquals(source, poster.fetchSemanticsNode().boundsInRoot)
            } finally { ui.mainClock.autoAdvance = true }
        }
    }
}
