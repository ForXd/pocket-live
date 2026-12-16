// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

class SeriesChartDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun visibleChartsSwitchImmediatelyPreserveChoicesAndSearchOnlyOnRequest() {
        val server = MockWebServer()
        val paths = CopyOnWriteArrayList<String>()
        val fail = AtomicBoolean()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                // The adjacent catalogue also loads its category list from this endpoint.
                val query = url.queryParameter("wd")
                if (url.encodedPath != "/search") paths += url.encodedPath
                else if (!query.isNullOrEmpty()) paths += "/search/$query"
                if (fail.get()) return MockResponse().setResponseCode(503)
                return when (url.encodedPath) {
                    "/high" -> MockResponse().setBody("""{"items":[
                        {"id":"1","title":"九分剧场","rating":{"count":1520,"value":9.2}},
                        {"id":"2","title":"不足九分","rating":{"count":502,"value":8.8}}]}""")
                    "/movie" -> MockResponse().setBody("""{"items":[{"id":"3","title":"热门影片"}]}""")
                    "/classic" -> MockResponse().setBody("""{"items":[{"id":"4","title":"经典影片"}]}""")
                    "/doc" -> MockResponse().setBody("""{"items":[{"id":"5","title":"山河纪实"}]}""")
                    "/slow" -> MockResponse().setBody("""{"items":[{"id":"6","title":"慢请求",
                        "rating":{"count":182,"value":8.8}}]}""").setBodyDelay(1, java.util.concurrent.TimeUnit.SECONDS)
                    "/douban/1" -> MockResponse().setBody(if (url.queryParameter("abstract") != null)
                        """{"subject":{"release_year":"2025"}}""" else """<span property="v:summary">跨越十二年的一封信。</span>""")
                    "/search" -> MockResponse().setBody("""{"list":[]}""")
                    "/hot" -> MockResponse().setBody("""{"items":[{"id":"1","title":"热门剧场"}]}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        val base = "http://series.test:${server.port}"
        val source = Source("测试片库", "$base/search")
        val app = ui.activity.application
        val store = Storage(app)
        ui.runOnUiThread { ui.activity.viewModelStore.clear() }
        val previous = runBlocking { store.read() }
        try {
            runBlocking {
                store.write(Saved(allowHttp = true, subscriptions = listOf(
                    Subscription("test", "测试", "$base/sub", 1, listOf(source)))))
            }
            val model = ui.runOnUiThread {
                val factory = object : ViewModelProvider.Factory {
                    @Suppress("UNCHECKED_CAST")
                    override fun <T : ViewModel> create(modelClass: Class<T>): T = AppModel(app,
                        object : Dns { override fun lookup(hostname: String) = listOf(InetAddress.getByName("127.0.0.1")) },
                        { type, tag, _ -> base + when (tag) {
                            "9分佳作", "豆瓣高分" -> "/high"
                            "近期高分" -> "/slow"
                            "纪录片" -> "/doc"
                            "经典" -> "/classic"
                            else -> if (type == "movie") "/movie" else "/hot"
                        } }, synopsisUrl = { "$base/douban/$it" }) as T
                }
                val instance = ViewModelProvider(ui.activity, factory)[AppModel::class.java]
                val dark = InstrumentationRegistry.getArguments().getString("appearance") == "dark"
                ui.activity.setContent { PocketTheme(if (dark) ThemeMode.DARK else ThemeMode.LIGHT) { Pocket(instance) } }
                instance
            }
            fun awaitTitle(title: String) = ui.waitUntil(10_000) {
                val current = model.state.value
                !current.recommendLoading && current.recommendations.singleOrNull()?.title == title
            }
            awaitTitle("热门剧场")
            val pane = ui.onAllNodesWithTag("recommendFilterPane").fetchSemanticsNodes().isNotEmpty()
            val directory = ui.onNodeWithTag("recommendCategorySheet")
            val all = ui.onNodeWithTag("recommendCategoryPicker")
            val rail = ui.onNodeWithTag("recommendChartStrip")
            fun open() {
                if (!pane) all.assertIsDisplayed().assertTextContains("全部榜单").performClick()
                directory.assertIsDisplayed()
            }
            fun checkLabel(target: String, label: String) {
                val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                ui.onNode(hasText(label) and hasAnyAncestor(hasTestTag(target)), useUnmergedTree = true)
                    .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { it(layouts) }
                val text = layouts.single()
                val last = text.getBoundingBox(label.lastIndex)
                val report = "$label ${text.size} (${text.lineCount} lines, last=$last)"
                assertTrue(report, text.lineCount == 1 && !text.isLineEllipsized(0) && text.getLineEnd(0, true) == label.length &&
                    last.right <= text.size.width + 1 && last.bottom <= text.size.height + 1)
            }
            fun choose(type: String, tag: String) {
                val target = "recommendCategory:$type:$tag"
                directory.performScrollToNode(hasTestTag(target))
                val choice = ui.onNodeWithTag(target).performScrollTo().assertIsDisplayed().assertTouchHeightIsEqualTo(48.dp)
                checkLabel(target, tag)
                choice.performClick()
                if (!pane) directory.assertDoesNotExist()
            }
            fun quick(tag: String) {
                if (pane) choose("tv", tag)
                else ui.onNodeWithTag("quickChart:$tag").performScrollTo().assertIsDisplayed()
                    .assertTouchHeightIsEqualTo(48.dp).performClick()
            }
            fun selected(type: String, tag: String) {
                // Cached feeds can update the model synchronously before the next UI frame.
                val active = hasTestTag("recommendType:$type") and isSelected()
                ui.waitUntil(3_000) { ui.onAllNodes(active).fetchSemanticsNodes().isNotEmpty() }
                ui.onNode(active).assertIsDisplayed()
                if (pane) {
                    ui.onNodeWithTag("recommendCategory:$type:$tag").assertIsSelected().assertIsDisplayed()
                } else {
                    val choice = ui.onNodeWithTag("quickChart:$tag").assertIsSelected().assertIsDisplayed()
                    checkLabel("quickChart:$tag", tag)
                    val box = choice.getUnclippedBoundsInRoot()
                    val strip = rail.getUnclippedBoundsInRoot()
                    assertTrue("Full label for $tag must be visible ($box in $strip)",
                        box.left >= strip.left - 1.dp && box.right <= strip.right + 1.dp)
                }
            }
            selected("tv", "热门")
            ui.onNodeWithTag("recommendType:movie").assertTouchHeightIsEqualTo(48.dp)
            if (!pane) {
                ui.onNodeWithTag("quickChart:豆瓣高分").assertIsDisplayed()
                all.assertIsDisplayed().assertTouchHeightIsEqualTo(48.dp)
                checkLabel("recommendCategoryPicker", "全部榜单")
            }
            checkLabel("recommendType:tv", "剧集")
            checkLabel("recommendType:movie", "电影")
            captureUi(ui, "chart-home")
            quick("9分佳作")
            awaitTitle("九分剧场")
            selected("tv", "9分佳作")
            ui.onNodeWithText("不足九分").assertDoesNotExist()
            captureUi(ui, "chart-selected")
            quick("9分佳作")
            assertEquals(listOf("/hot", "/high"), paths.toList())
            ui.onNodeWithTag("recommendType:movie").performClick()
            awaitTitle("热门影片")
            selected("movie", "热门")
            open()
            choose("movie", "经典")
            awaitTitle("经典影片")
            selected("movie", "经典")
            captureUi(ui, "chart-movie")
            ui.onNodeWithTag("recommendType:tv").performClick()
            awaitTitle("九分剧场")
            selected("tv", "9分佳作")
            ui.onNodeWithTag("recommendType:movie").performClick()
            awaitTitle("经典影片")
            selected("movie", "经典")
            ui.onNodeWithTag("recommendType:tv").performClick()
            awaitTitle("九分剧场")
            assertEquals(listOf("/hot", "/high", "/movie", "/classic"), paths.toList())
            open()
            if (!pane) {
                ui.onNodeWithText("8 分起 · 至少 100 人评分").assertIsDisplayed()
                ui.onNodeWithTag("recommendCategory:tv:9分佳作").assertIsSelected().assertIsDisplayed()
            }
            captureUi(ui, "chart-options")
            ui.onNodeWithContentDescription("刷新推荐").assertIsDisplayed().performClick()
            awaitTitle("九分剧场")
            assertEquals(2, paths.count { it == "/high" })
            open()
            fail.set(true)
            choose("tv", "纪录片")
            ui.waitUntil(10_000) { model.state.value.recommendError != null }
            selected("tv", "纪录片")
            assertTrue(model.state.value.recommendations.isEmpty())
            assertEquals(0, model.state.value.recommendPage)
            assertFalse(model.state.value.recommendMore)
            fail.set(false)
            if (!pane) {
                ui.onNodeWithTag("recommendationGrid").performScrollToNode(hasText("切换榜单"))
                ui.onNodeWithText("切换榜单").assertIsDisplayed().performClick()
                directory.assertIsDisplayed()
                ui.onNodeWithContentDescription("关闭").performClick()
            }
            ui.onNodeWithTag("recommendationGrid").performScrollToNode(hasText("重试推荐"))
            ui.onNodeWithText("重试推荐").performClick()
            awaitTitle("山河纪实")
            selected("tv", "纪录片")
            if (!pane) {
                rail.performTouchInput { swipeLeft() }
                ui.onNodeWithText("推荐").assertIsSelected()
                rail.performTouchInput { swipeRight() }
                ui.onNodeWithText("推荐").assertIsSelected()
                assertEquals("纪录片", model.state.value.recommendTag)
            }
            quick("近期高分")
            ui.waitUntil(5_000) { "/slow" in paths }
            quick("豆瓣高分")
            ui.waitUntil(10_000) { !model.state.value.recommendLoading && model.state.value.recommendations.size == 2 }
            selected("tv", "豆瓣高分")
            quick("9分佳作")
            awaitTitle("九分剧场")
            assertEquals(3, paths.count { it == "/high" })
            ui.onNodeWithTag("recommendRating:1", useUnmergedTree = true)
                .assertContentDescriptionEquals("豆瓣评分 9.2 分")
            // The bottom navigation floats over the center of a partially visible landscape card.
            ui.onNodeWithTag("recommendation:1").assertIsDisplayed()
                .performTouchInput { click(percentOffset(.2f, .2f)) }
            ui.waitUntil(10_000) {
                model.state.value.recommendPreview?.id == "1" && !model.state.value.recommendPreviewLoading
            }
            ui.onNodeWithText("跨越十二年的一封信。").performScrollTo().assertIsDisplayed()
            assertFalse(paths.any { it.startsWith("/search/") })
            captureUi(ui, "chart-preview")
            ui.onNodeWithTag("searchRecommendationSources").assertIsDisplayed().performClick()
            ui.waitUntil(10_000) { "/search/九分剧场" in paths && !model.state.value.searching }
            ui.onNodeWithTag("searchInput").assertTextContains("九分剧场")
            ui.onNodeWithContentDescription("返回推荐").performClick()
            ui.onNodeWithTag("recommendationPreview").assertDoesNotExist()
            ui.onNodeWithTag("recommendation:1").assertIsDisplayed()
            assertEquals("9分佳作", model.state.value.recommendTag)
            assertEquals("九分剧场", model.state.value.recommendations.single().title)
        } finally {
            ui.runOnUiThread { ui.activity.viewModelStore.clear() }
            server.shutdown()
            runBlocking { store.write(previous) }
        }
    }
}
