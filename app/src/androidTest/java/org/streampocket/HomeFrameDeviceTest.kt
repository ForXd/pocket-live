// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.InputDevice
import android.view.MotionEvent
import android.view.Window
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import java.net.InetAddress
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt in with -e measureHome true on a portrait phone. No Compose test clock or screen recorder. */
class HomeFrameDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val ui get() = instrumentation.uiAutomation

    private fun nodes(root: AccessibilityNodeInfo?): List<AccessibilityNodeInfo> = if (root == null) emptyList()
        else listOf(root) + (0 until root.childCount).flatMap { nodes(root.getChild(it)) }

    private fun freshNodes(): List<AccessibilityNodeInfo> {
        if (Build.VERSION.SDK_INT >= 33) ui.clearCache()
        return nodes(ui.rootInActiveWindow)
    }

    private fun heroTitle(): String? = freshNodes()
        .filter { it.text?.toString()?.startsWith("推荐作品") == true }
        .minByOrNull { Rect().apply { it.getBoundsInScreen(this) }.top }?.text?.toString()

    private fun control(label: String): AccessibilityNodeInfo {
        val deadline = SystemClock.uptimeMillis() + 10000
        do {
            val visible = freshNodes().filter { it.isVisibleToUser }
            val match = visible.firstOrNull { it.contentDescription?.toString() == label }
                ?: visible.firstOrNull { it.text?.toString() == label }
            generateSequence(match) { it.parent }.firstOrNull { it.isClickable || it.isSelected }?.let { return it }
            SystemClock.sleep(75)
        } while (SystemClock.uptimeMillis() < deadline)
        error("Control missing: $label in " + nodes(ui.rootInActiveWindow).joinToString { "${it.text}/${it.contentDescription}" })
    }

    private fun tap(target: Rect) {
        val start = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action,
                target.exactCenterX(), target.exactCenterY(), 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try { assertTrue(ui.injectInputEvent(event, true)) } finally { event.recycle() }
            SystemClock.sleep(if (action == MotionEvent.ACTION_DOWN) 55 else 530)
        }
    }

    private fun sample(scenario: ActivityScenario<MainActivity>, name: String, action: () -> Unit) {
        val thread = HandlerThread("measure-frames").apply { start() }
        val frames = ConcurrentLinkedQueue<LongArray>()
        val listener = Window.OnFrameMetricsAvailableListener { _, f, lost ->
            frames.add(longArrayOf(f.getMetric(FrameMetrics.TOTAL_DURATION),
                f.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION), f.getMetric(FrameMetrics.DRAW_DURATION), lost.toLong(),
                f.getMetric(FrameMetrics.ANIMATION_DURATION), f.getMetric(FrameMetrics.SYNC_DURATION),
                f.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION), f.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP),
                if (Build.VERSION.SDK_INT >= 31) f.getMetric(FrameMetrics.GPU_DURATION) else -1L))
        }
        scenario.onActivity { it.window.addOnFrameMetricsAvailableListener(listener, Handler(thread.looper)) }
        try { action() } finally {
            scenario.onActivity { it.window.removeOnFrameMetricsAvailableListener(listener) }
            thread.quitSafely()
            thread.join(3000)
        }
        assertTrue("No frame metrics", frames.isNotEmpty())
        val report = File(instrumentation.targetContext.getExternalFilesDir(null), "frames-$name.csv")
        report.bufferedWriter().use { writer ->
            writer.appendLine("total,layout,draw,lost,animation,sync,issue,vsync,gpu")
            frames.forEach { writer.appendLine(it.joinToString(",")) }
        }
        val totals = frames.map { it[0] }.sorted()
        fun percentile(p: Int) = totals[(totals.size * p - 1) / 100] / 1_000_000.0
        instrumentation.sendStatus(0, Bundle().apply {
            putString("case", name)
            putInt("frames", totals.size)
            putLong("lost", frames.sumOf { it[3] })
            putDouble("p50_ms", percentile(50))
            putDouble("p95_ms", percentile(95))
            putDouble("layout_ms", frames.map { it[1] }.average() / 1_000_000)
            putDouble("draw_ms", frames.map { it[2] }.average() / 1_000_000)
            putInt("above_32ms", totals.count { it > 32_000_000L })
        })
    }

    @Test fun warmedPosterAndNavigationFrames() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("measureHome") == "true")
        MockWebServer().use { server ->
            server.start()
            val base = "http://fixture.test:${server.port}"
            val images = (0..2).map { i ->
                instrumentation.context.assets.open("review-$i.jpg").use { it.readBytes() }
            }
            val subjects = images.indices.joinToString(",") { i ->
                """{"id":"$i","title":"推荐作品$i","rate":"8.5","cover":"$base/$i.jpg"}"""
            }
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val index = request.requestUrl?.encodedPath?.removePrefix("/")?.removeSuffix(".jpg")?.toIntOrNull()
                    return if (index != null) MockResponse().setHeader("Content-Type", "image/jpeg")
                        .setBody(okio.Buffer().write(images[index]))
                    else MockResponse().setBody("""{"subjects":[$subjects]}""")
                }
            }
            runBlocking { Storage(instrumentation.targetContext).write(Saved(allowHttp = true)) }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.viewModelStore.clear()
                    val model = ViewModelProvider(activity, object : ViewModelProvider.Factory {
                        @Suppress("UNCHECKED_CAST")
                        override fun <T: ViewModel> create(modelClass: Class<T>): T =
                            AppModel(activity.application, object : Dns {
                                override fun lookup(hostname: String) = listOf(InetAddress.getByName("127.0.0.1"))
                            }, { _, _, _ -> "$base/recommend" }) as T
                    })[AppModel::class.java]
                    activity.setContent { PocketTheme(ThemeMode.DARK) { Pocket(model) } }
                }
                // Tap the exposed strip of the next poster. The same coordinates remain valid after rotation.
                val next = "下一部海报"
                val cover = Rect().apply { control("推荐作品0 封面").getBoundsInScreen(this) }
                val side = Rect(cover).apply { offset((width() * .63f).toInt(), 0) }
                val tabs = listOf("历史", "订阅", "设置", "首页")
                val bounds = tabs.associateWith { Rect().apply { control(it).getBoundsInScreen(this) } } + (next to side)
                fun select(label: String) = tap(bounds.getValue(label))
                SystemClock.sleep(1000)
                repeat(3) {
                    val before = heroTitle()
                    select(next)
                    val after = heroTitle()
                    assertTrue("The featured film must advance: $before → $after (${bounds[next]})",
                        before != null && after != null && before != after)
                }
                tabs.forEach {
                    select(it)
                    assertTrue("Navigation did not select $it", control(it).isSelected)
                }
                sample(scenario, "poster") {
                    repeat(12) { select(next) }
                }
                val selectedTitle = checkNotNull(heroTitle())
                sample(scenario, "tabs") {
                    repeat(3) { tabs.forEach(::select) }
                }
                assertTrue(control("首页").isSelected)
                assertTrue("Navigation should preserve the selected cover", heroTitle() == selectedTitle)
            }
        }
    }
}
