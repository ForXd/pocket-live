package org.streampocket

import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import okhttp3.Dns
import okhttp3.mockwebserver.*
import org.junit.*
import org.junit.Assert.*
import java.net.InetAddress
import java.util.concurrent.TimeUnit

class QualityUiDeviceTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    @Test fun labelsStableQualityOrderAndScreens() {
        androidx.test.espresso.IdlingPolicies.setMasterPolicyTimeout(120,TimeUnit.SECONDS)
        val server=MockWebServer();server.start()
        val base="http://quality.test:${server.port}"
        server.dispatcher=object:Dispatcher() {
            override fun dispatch(request:RecordedRequest):MockResponse {
                val path=request.requestUrl!!.encodedPath
                return when(path) {
                    "/recommend" -> MockResponse().setBody("""{"subjects":[]}""")
                    "/sub" -> MockResponse().setBody("""{"name":"公开演示片源","sources":[{"name":"山野纪录","url":"$base/720"},{"name":"城市光影","url":"$base/1080"},{"name":"开放影像","url":"$base/unknown"}]}""")
                    "/720" -> MockResponse().setBody("""{"list":[{"vod_id":"720","vod_name":"山野之间","vod_remarks":"720p"}]}""")
                    "/1080" -> MockResponse().setBody("""{"list":[{"vod_id":"1080","vod_name":"城市的清晨","vod_width":1920,"vod_height":1080}]}""")
                    else -> MockResponse().setBody("""{"list":[{"vod_id":"unknown","vod_name":"4K 是片名，不是清晰度","vod_remarks":"更新至第3集"}]}""")
                }
            }
        }
        ui.runOnUiThread { ui.activity.viewModelStore.clear() }
        kotlinx.coroutines.runBlocking { Storage(ui.activity.application).write(Saved()) }
        lateinit var model:AppModel
        ui.runOnUiThread {
            ui.activity.viewModelStore.clear()
            model=ViewModelProvider(ui.activity,object:ViewModelProvider.Factory {
                override fun <T:ViewModel> create(modelClass:Class<T>):T {
                    @Suppress("UNCHECKED_CAST")
                    return AppModel(ui.activity.application,object:Dns { override fun lookup(hostname:String)=listOf(InetAddress.getByName("127.0.0.1")) },{_,_,_->"$base/recommend"}) as T
                }
            })[AppModel::class.java]
            ui.activity.setContent { PocketTheme { Pocket(model) } }
        }
        try {
            ui.waitUntil(60000) { !model.state.value.loading }
            ui.onNodeWithTag("openSearch").performClick()
            ui.onNodeWithTag("searchInput").performTextReplacement("演示")
            ui.onNodeWithContentDescription("开始搜索").performClick()
            ui.onNodeWithText("还没有可搜索的来源").assertIsDisplayed()
            capture("search-empty")
            ui.runOnIdle { model.allowHttp(true) }
            ui.waitUntil(60000) { model.state.value.saved.allowHttp }
            ui.onNodeWithTag("nav:1").performClick()
            capture("subscriptions-empty")
            ui.onNodeWithContentDescription("添加订阅").performClick()
            ui.onNodeWithTag("subscriptionInput").performTextReplacement("$base/sub")
            ui.onNode(hasText("添加订阅") and hasClickAction() and hasAnyAncestor(hasTestTag("glassSheet"))).performScrollTo().performClick()
            ui.waitUntil(60000) { model.state.value.saved.subscriptions.size==1 }
            // Closing the import sheet and restoring the dock after IME dismissal follow the saved-data update.
            ui.waitUntil(10_000) {
                ui.onAllNodesWithTag("subscriptionInput").fetchSemanticsNodes().isEmpty() &&
                    ui.onAllNodesWithTag("nav:0").fetchSemanticsNodes().size == 1
            }
            capture("subscriptions")
            ui.onNodeWithTag("nav:0").assertIsDisplayed().performClick()
            ui.onNodeWithTag("searchInput").assertTextContains("演示")
            ui.onNodeWithText("还没有可搜索的来源").assertDoesNotExist()
            ui.onNodeWithText("已启用 3 个来源").assertIsDisplayed()
            ui.onNodeWithContentDescription("开始搜索").assertIsEnabled()
            capture("search-ready")
            ui.onNodeWithText("重新搜索").assertIsDisplayed().performClick()
            ui.waitUntil(60000) { !model.state.value.searching && model.state.value.results.size==3 }
            assertEquals("演示",model.state.value.searchQuery)
            assertEquals(listOf("1080","720","unknown"),model.state.value.results.map { it.id })
            ui.onNodeWithTag("showOtherResults").performClick()
            fun openSource(id:String):SemanticsMatcher {
                val target=hasTestTag("searchVideo:$id")
                ui.onNodeWithTag("searchResults").performScrollToNode(target)
                ui.onNode(target).performClick()
                val sourceKey=model.state.value.results.first { it.id==id }.source.key
                val row=hasTestTag("sourceChoice:$sourceKey:$id")
                ui.onNode(row).performScrollTo().assertIsDisplayed()
                return hasAnyAncestor(row)
            }
            val api=openSource("1080")
            ui.onNode(api and hasText("1920×1080 · 接口自报"),useUnmergedTree=true).assertIsDisplayed()
            ui.waitUntil(10_000) { model.state.value.probes.values.contains(ProbeStatus.FAILED) }
            ui.onNodeWithText("重新试播").performScrollTo().assertIsDisplayed()
            val site=openSource("720")
            ui.onNode(site and hasText("720p · 源站自报"),useUnmergedTree=true).assertIsDisplayed()
            capture("quality-results")
            val unknown=openSource("unknown")
            ui.onNode(unknown and hasText("更新至第3集"),useUnmergedTree=true).assertIsDisplayed()
            assertEquals(QualityEvidence.UNKNOWN,model.state.value.results.first { it.id=="unknown" }.quality.evidence)
            ui.onAllNodes(unknown and hasText("自报",substring=true),useUnmergedTree=true).assertCountEquals(0)
            capture("quality-unknown")
            ui.onNodeWithTag("nav:2").performClick()
            capture("history-empty")
        } finally { ui.runOnUiThread { ui.activity.viewModelStore.clear() };server.shutdown() }
    }
    private fun capture(name:String) {
        val instrument=InstrumentationRegistry.getInstrumentation()
        val dir=java.io.File(instrument.targetContext.getExternalFilesDir(null),"ui-quality").apply { mkdirs() }
        instrument.uiAutomation.takeScreenshot()?.let { b ->
            try { java.io.File(dir,"$name.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) } } finally { b.recycle() }
        }
    }
}
