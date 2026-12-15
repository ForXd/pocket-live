// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import android.graphics.Bitmap
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.TimeUnit

class ColdRecommendationDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val server = MockWebServer()
    private lateinit var storage: Storage
    private lateinit var previous: Saved
    private lateinit var model: AppModel
    private val success = """{"subjects":[{"id":"qa-film","title":"冷启动测试影片"}]}"""

    @Before fun start() {
        server.start()
        val app = ui.activity.application
        storage = Storage(app)
        runBlocking {
            previous = storage.read()
            storage.write(Saved(allowHttp = true))
        }
        val dns = object : Dns {
            override fun lookup(hostname: String) = listOf(InetAddress.getByName("127.0.0.1"))
        }
        model = ui.runOnUiThread {
            // Match MainActivity on releases that still fit the host window to system bars.
            ui.activity.enableEdgeToEdge()
            ViewModelProvider(ui.activity, object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    AppModel(app, dns, { _, _, page -> "http://fixture.test:${server.port}/recommend?page=$page" }) as T
            })[AppModel::class.java]
        }
        ui.setContent { PocketTheme { Pocket(model, coldStart = true) } }
        // MockWebServer holds the actual request until the test provides its response.
        awaitFirstPageRequest()
        ui.onNodeWithTag("coldLaunch").assertIsDisplayed()
        ui.onNodeWithTag("recommendFirstLoad").assertDoesNotExist()
        ui.onNodeWithTag("recommendationGrid").assertDoesNotExist()
        ui.onNodeWithTag("mainNavigation").assertDoesNotExist()
    }

    @After fun stop() {
        ui.runOnUiThread { ui.activity.viewModelStore.clear() }
        server.shutdown()
        if (::previous.isInitialized) runBlocking { storage.write(previous) }
    }

    @Test fun firstPageRevealsTheFeaturedFilm() {
        server.enqueue(MockResponse().setBody(success))
        awaitHome()
        ui.onNodeWithTag("recommendation:qa-film").assertIsDisplayed()
        assertEquals(1, server.requestCount)
    }

    @Test fun slowFeedLeavesNavigationUsableAndCompletesWithoutRestart() {
        ui.waitUntil(5_000) { ui.onAllNodesWithTag("coldLaunch").fetchSemanticsNodes().isEmpty() }
        ui.onNodeWithTag("recommendFirstLoad").assertIsDisplayed()
        ui.onNodeWithTag("nav:2").performClick()
        ui.onNodeWithTag("recommendFirstLoad").assertDoesNotExist()
        server.enqueue(MockResponse().setBody(success))
        ui.waitUntil(5_000) { model.state.value.recommendations.isNotEmpty() }
        ui.onNodeWithTag("nav:0").performClick()
        awaitHome()
        ui.onNodeWithTag("recommendation:qa-film").assertIsDisplayed()
        assertEquals(1, server.requestCount)
    }

    @Test fun slowCoverContinuesInsideTheVisibleGrid() {
        holdFeaturedPoster()
        awaitHome()
        ui.onNodeWithTag("recommendation:qa-film").assertIsDisplayed()
        server.enqueue(MockResponse().setResponseCode(404))
        ui.waitUntil(5_000) {
            ui.onAllNodesWithContentDescription("暂无封面", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(2, server.requestCount)
    }

    @Test fun coldLaunchCoversTheFirstPosterUntilItDecodes() {
        holdFeaturedPoster()
        val png = Buffer()
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(android.graphics.Color.GRAY)
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, png.outputStream()))
        } finally {
            bitmap.recycle()
        }
        server.enqueue(MockResponse().setHeader("Content-Type", "image/png").setBody(png))
        awaitHome()
        ui.onNodeWithContentDescription("冷启动测试影片 封面", useUnmergedTree = true).assertIsDisplayed()
        assertEquals(2, server.requestCount)
    }

    @Test fun failedFirstPosterRevealsItsFallbackAndTheFilm() {
        holdFeaturedPoster()
        server.enqueue(MockResponse().setResponseCode(404))
        awaitHome()
        ui.onNodeWithTag("recommendation:qa-film").assertIsDisplayed()
        ui.onNodeWithContentDescription("暂无封面", useUnmergedTree = true).assertIsDisplayed()
        assertEquals(2, server.requestCount)
    }

    @Test fun emptyPageRevealsTheEmptyState() {
        server.enqueue(MockResponse().setBody("""{"subjects":[]}"""))
        awaitHome()
        ui.onNodeWithText("这个榜单暂无内容，可以看看其他榜单。").assertIsDisplayed()
        assertEquals(1, server.requestCount)
    }

    @Test fun failureRevealsRetryAndRetryLoadsWithinThePage() {
        server.enqueue(MockResponse().setResponseCode(500))
        awaitHome()
        ui.onNodeWithText("重试推荐").assertIsDisplayed().performClick()
        awaitFirstPageRequest()
        ui.onNodeWithTag("recommendFirstLoad").assertIsDisplayed()
        ui.onNodeWithTag("coldLaunch").assertDoesNotExist()
        ui.onNodeWithTag("mainNavigation").assertIsDisplayed()
        server.enqueue(MockResponse().setBody(success))
        awaitHome()
        ui.onNodeWithTag("recommendation:qa-film").assertIsDisplayed()
        assertEquals(2, server.requestCount)
    }

    private fun awaitFirstPageRequest() {
        assertEquals("/recommend?page=1", server.takeRequest(8, TimeUnit.SECONDS)?.path)
    }

    private fun holdFeaturedPoster() {
        val path = "/cover/${UUID.randomUUID()}.png"
        val url = "http://fixture.test:${server.port}$path"
        server.enqueue(MockResponse().setBody(
            """{"subjects":[{"id":"qa-film","title":"冷启动测试影片","cover":"$url"}]}"""
        ))
        // Completing the JSON schedules a composition and lazy-grid measure on the test clock.
        // Pump frames until that grid's Poster has issued its own network request.
        ui.waitUntil(8_000) { server.requestCount >= 2 }
        assertEquals(url, model.state.value.recommendations.single().poster)
        assertEquals(path, server.takeRequest(1, TimeUnit.SECONDS)?.path)
        ui.onNodeWithTag("coldLaunch").assertIsDisplayed()
        ui.onNodeWithTag("recommendFirstLoad").assertDoesNotExist()
        val input = InstrumentationRegistry.getInstrumentation()
        input.sendKeyDownUpSync(KeyEvent.KEYCODE_TAB)
        input.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER)
        ui.onNodeWithTag("coldLaunch").assertIsDisplayed()
        ui.onNode(isDialog()).assertDoesNotExist()
    }

    private fun awaitHome() {
        ui.waitUntil(10_000) {
            ui.onAllNodesWithTag("coldLaunch").fetchSemanticsNodes().isEmpty() &&
                ui.onAllNodesWithTag("recommendationGrid").fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithTag("recommendFirstLoad").assertDoesNotExist()
        ui.onNodeWithTag("mainNavigation").assertIsDisplayed()
    }
}
