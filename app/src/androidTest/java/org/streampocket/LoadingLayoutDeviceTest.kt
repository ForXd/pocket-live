package org.streampocket

import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import okhttp3.Dns
import okhttp3.mockwebserver.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class LoadingLayoutDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun recommendationWaitCentersTheRingThenPaginatesInPlace() {
        val first = CountDownLatch(1)
        val second = CountDownLatch(1)
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val page = request.requestUrl?.queryParameter("page")
                if(page == null) return MockResponse().setResponseCode(404)
                val gate = if(page == "1") first else second
                if(!gate.await(18, TimeUnit.SECONDS)) return MockResponse().setResponseCode(504)
                val items = if(page == "1") 1..Recommendations.PAGE_SIZE else 21..21
                return MockResponse().setBody(items.joinToString(prefix="""{"subjects":[""", postfix="]}") {
                    """{"id":"$it","title":"影片 $it"}"""
                })
            }
        }
        server.start()
        try {
            ui.runOnUiThread { ui.activity.viewModelStore.clear() }
            kotlinx.coroutines.runBlocking { Storage(ui.activity.application).write(Saved(allowHttp=true)) }
            lateinit var model: AppModel
            ui.runOnUiThread {
                model = ViewModelProvider(ui.activity, object : ViewModelProvider.Factory {
                    @Suppress("UNCHECKED_CAST")
                    override fun <T : ViewModel> create(modelClass: Class<T>): T = AppModel(
                        ui.activity.application, object : Dns { override fun lookup(hostname: String) = listOf(InetAddress.getByName("127.0.0.1")) },
                        { _, _, page -> "http://fixture.test:${server.port}/recommend?page=$page" }
                    ) as T
                })[AppModel::class.java]
                ui.activity.setContent { PocketTheme { Pocket(model) } }
            }
            val firstLoad = hasTestTag("recommendFirstLoad")
            ui.waitUntil(10_000) { ui.onAllNodes(firstLoad).fetchSemanticsNodes().isNotEmpty() }
            val viewport = ui.onNode(firstLoad).getUnclippedBoundsInRoot()
            val ring = ui.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate) and hasAnyAncestor(firstLoad)).getUnclippedBoundsInRoot()
            assertEquals((viewport.left+viewport.right).value/2, (ring.left+ring.right).value/2, 1f)
            assertEquals((viewport.top+viewport.bottom).value/2, (ring.top+ring.bottom).value/2, 1f)
            val dock = ui.onNodeWithTag("mainNavigation").getUnclippedBoundsInRoot()
            if(dock.right-dock.left > dock.bottom-dock.top) assertTrue("Loading region clears the floating bottom bar",viewport.bottom <= dock.top)
            captureUi(ui, "recommendation-first-load")

            first.countDown()
            ui.waitUntil(10_000) { model.state.value.recommendations.size == Recommendations.PAGE_SIZE }
            ui.onNode(firstLoad).assertDoesNotExist()
            ui.runOnIdle { model.recommend(more=true) }
            ui.onNodeWithTag("recommendation:1").assertExists()
            ui.onNode(firstLoad).assertDoesNotExist()
            ui.onNodeWithTag("recommendationGrid").performScrollToIndex(Recommendations.PAGE_SIZE + 1)
            ui.onNodeWithText("正在加载更多…").assertIsDisplayed()
            second.countDown()
            ui.waitUntil(10_000) { model.state.value.recommendations.size == 21 }
            ui.onNodeWithText("正在加载更多…").assertDoesNotExist()
        } finally {
            first.countDown()
            second.countDown()
            ui.runOnUiThread { ui.activity.viewModelStore.clear() }
            server.shutdown()
        }
    }
}
