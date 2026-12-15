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

    @Test fun chartsApplyOnDemandKeepProviderDetailsSeparateAndSearchOnlyOnRequest() {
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
                    "/bangumi" -> MockResponse().setBody("""{"data":[
                        {"type":6,"platform":"日剧","nsfw":false,"id":1,"name_cn":"海边来信","eps":12,
                         "date":"2020-03-12","rating":{"score":8.4,"total":315},"summary":"跨越十二年的一封信。"},
                        {"type":6,"platform":"电影","nsfw":false,"id":2,"name_cn":"电影","eps":1,
                         "rating":{"score":9.9,"total":1000}}]}""")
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
                        { _, tag, _ -> base + when (tag) {
                            "9分佳作" -> "/high"
                            "剧集榜" -> "/bangumi"
                            else -> "/hot"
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
            fun choose(tag: String) {
                if (ui.onAllNodesWithTag("recommendFilterPane").fetchSemanticsNodes().isEmpty()) {
                    ui.onNodeWithTag("recommendCategoryPicker").performClick()
                }
                val target = "recommendCategory:$tag"
                ui.onNodeWithTag("recommendCategorySheet").performScrollToNode(hasTestTag(target))
                ui.onNodeWithTag(target).performScrollTo().assertIsDisplayed().assertTouchHeightIsEqualTo(48.dp).performClick()
                ui.onNodeWithTag(target).assertIsSelected()
            }
            fun apply() = ui.onNodeWithTag("applyRecommendCategory").assertIsDisplayed().performClick()
            awaitTitle("热门剧场")
            choose("9分佳作")
            assertEquals("热门", model.state.value.recommendTag)
            assertEquals(listOf("/hot"), paths.toList())
            ui.onNodeWithText("9 分起 · 至少 100 人评分").assertExists()
            captureUi(ui, "chart-options")
            apply()
            awaitTitle("九分剧场")
            ui.onNodeWithText("不足九分").assertDoesNotExist()
            val label = hasText("9分佳作") and hasAnyAncestor(hasTestTag("recommendCategoryPicker"))
            if (ui.onAllNodes(label, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()) {
                val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                ui.onNode(label, useUnmergedTree = true)
                    .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { it(layouts) }
                assertFalse("Chart label was truncated", layouts.single().isLineEllipsized(0))
            }
            captureUi(ui, "chart-selected")
            choose("剧集榜")
            assertEquals("9分佳作", model.state.value.recommendTag)
            captureUi(ui, "chart-bangumi")
            fail.set(true)
            apply()
            ui.waitUntil(10_000) { model.state.value.recommendError != null }
            assertTrue(model.state.value.recommendations.isEmpty())
            assertEquals(0, model.state.value.recommendPage)
            assertFalse(model.state.value.recommendMore)
            fail.set(false)
            if (ui.onAllNodesWithTag("recommendFilterPane").fetchSemanticsNodes().isEmpty()) {
                ui.onNodeWithTag("recommendationGrid").performScrollToNode(hasText("切换分类"))
                ui.onNodeWithText("切换分类").assertIsDisplayed().performClick()
                ui.onNodeWithTag("recommendCategorySheet").assertIsDisplayed()
                apply()
                assertEquals(3, paths.size)
            }
            ui.onNodeWithTag("recommendationGrid").performScrollToNode(hasText("重试推荐"))
            ui.onNodeWithText("重试推荐").performClick()
            awaitTitle("海边来信")
            ui.onNodeWithTag("recommendRating:1", useUnmergedTree = true)
                .assertContentDescriptionEquals("Bangumi评分 8.4 分")
            ui.onNodeWithTag("recommendation:1").performClick()
            ui.onNodeWithText("跨越十二年的一封信。").performScrollTo().assertIsDisplayed()
            ui.onNodeWithText("Bangumi 番组计划 · 315 人评分").assertExists()
            ui.onNodeWithText("CC BY-SA 3.0", substring = true).assertExists()
            assertEquals(listOf("/hot", "/high", "/bangumi", "/bangumi"), paths.toList())
            captureUi(ui, "chart-preview")
            ui.onNodeWithTag("searchRecommendationSources").assertIsDisplayed().performClick()
            ui.waitUntil(10_000) { "/search/海边来信" in paths && !model.state.value.searching }
            ui.onNodeWithTag("searchInput").assertTextContains("海边来信")
            ui.onNodeWithContentDescription("返回推荐").performClick()
            ui.onNodeWithTag("recommendationPreview").assertDoesNotExist()
            ui.onNodeWithTag("recommendation:1").assertIsDisplayed()
            assertEquals("剧集榜", model.state.value.recommendTag)
            assertFalse(paths.any { it.startsWith("/douban/") })
        } finally {
            ui.runOnUiThread { ui.activity.viewModelStore.clear() }
            server.shutdown()
            runBlocking { store.write(previous) }
        }
    }
}
