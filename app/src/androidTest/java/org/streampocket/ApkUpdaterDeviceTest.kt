package org.streampocket

import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.mockwebserver.*
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import org.junit.*
import org.junit.Assert.*
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class ApkUpdaterDeviceTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private val instrument get()=InstrumentationRegistry.getInstrumentation()
    private fun release(bytes:ByteArray)=AppRelease("9.0.0","https://github.com/ForXd/pocket-live/releases/download/v9.0.0/pocket-live-9.0.0-release.apk","https://github.com/ForXd/pocket-live/releases/tag/v9.0.0","测试应用内更新",bytes.size.toLong(),MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) })
    private fun shell(command:String) { instrument.uiAutomation.executeShellCommand(command).use { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes() } }
    @Test fun downloadVerifyRestorePermissionAndInstallerUseContentUri() {
        val bytes=instrument.context.assets.open("update-fixture.apk").use { it.readBytes() }
        val server=MockWebServer();server.start()
        // Only this test transport rewrites the already-validated official URL to a local fixture.
        val client=OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY).addInterceptor { chain -> chain.proceed(chain.request().newBuilder().url(server.url("/update.apk")).build()) }.build()
        var scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
        lateinit var model:AppModel
        ui.runOnUiThread { ui.activity.viewModelStore.clear();model=ViewModelProvider(ui.activity)[AppModel::class.java] }
        File(ui.activity.cacheDir,"updates").deleteRecursively()
        var updater=ApkUpdater(ui.activity.application,client,scope)
        val release=release(bytes)
        try {
            ui.waitUntil(5000) { scope.coroutineContext[Job]!!.children.none() }
            server.enqueue(MockResponse().setBody(Buffer().write(bytes)))
            updater.download(release)
            ui.waitUntil(10000) { updater.state.value.phase in listOf(UpdatePhase.READY,UpdatePhase.ERROR) }
            assertEquals(updater.state.value.error,UpdatePhase.READY,updater.state.value.phase)
            assertEquals(1,server.requestCount)
            // Simulate a verified download left by 0.22/0.23 before restoring the updater.
            val readyDir = File(ui.activity.cacheDir, "updates/ready")
            assertTrue(readyDir.listFiles()!!.single().renameTo(File(readyDir, "update.apk")))
            runBlocking { scope.coroutineContext[Job]!!.cancelAndJoin() }
            scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
            updater=ApkUpdater(ui.activity.application,client,scope)
            ui.waitUntil(5000) { updater.state.value.phase==UpdatePhase.READY }
            val intent=runBlocking { updater.installIntent() }
            assertEquals("content",intent.data!!.scheme)
            assertEquals("${ui.activity.packageName}.updates",intent.data!!.authority)
            assertEquals("application/vnd.android.package-archive",intent.type)
            assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
            assertEquals("pocket-live-${release.version}-${release.sha256}.apk", intent.data!!.lastPathSegment)
            val actual=ui.activity.contentResolver.openInputStream(intent.data!!)!!.use { it.readBytes() }
            assertArrayEquals(bytes,actual)
            val access = InstrumentationRegistry.getArguments().getString("installerAccess", "roundTrip")
            val launched=AtomicReference<Intent>()
            val grantOnReturn = java.util.concurrent.atomic.AtomicBoolean(false)
            val monitor=object:android.app.Instrumentation.ActivityMonitor() {
                override fun onStartActivity(intent:Intent):android.app.Instrumentation.ActivityResult? {
                    if(intent.action !in listOf(Intent.ACTION_VIEW,android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)) return null
                    launched.set(intent)
                    if (intent.action == android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES && grantOnReturn.get()) {
                        shell("appops set ${instrument.targetContext.packageName} REQUEST_INSTALL_PACKAGES allow")
                    }
                    return android.app.Instrumentation.ActivityResult(android.app.Activity.RESULT_CANCELED,null)
                }
            }
            instrument.addMonitor(monitor)
            try {
                // On older Android, changing this permission kills the instrumented UID.
                // The device script runs separate denied and granted passes on those devices.
                assertEquals("Run via scripts/device-test.sh to prepare installer access",
                    access == "granted", ui.activity.packageManager.canRequestPackageInstalls())
                ui.runOnUiThread { ui.activity.setContent { PocketTheme { UpdateDialog(UiState(appRelease=release),model,updater,{}) } } }
                if (access != "granted") {
                    ui.onNodeWithText("安装更新").performClick()
                    ui.waitUntil(5000) { launched.get()!=null }
                    assertEquals(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,launched.get().action)
                    ui.waitUntil(5000) { updater.state.value.error?.contains("尚未允许")==true }
                }
                if (access != "denied") {
                    grantOnReturn.set(access == "roundTrip")
                    launched.set(null)
                    ui.onNodeWithText("安装更新").performClick()
                    ui.waitUntil(5000) { launched.get()?.action == Intent.ACTION_VIEW }
                    assertEquals("content",launched.get().data!!.scheme)
                    assertEquals("application/vnd.android.package-archive",launched.get().type)
                    captureUi(ui,"verified-update")
                }
            } finally { instrument.removeMonitor(monitor) }
            if(access != "denied" && InstrumentationRegistry.getArguments().getString("actualInstaller")=="true") {
                ui.runOnUiThread { ui.activity.startActivity(intent) }
                android.os.SystemClock.sleep(1500)
                val root=instrument.uiAutomation.rootInActiveWindow
                assertTrue("Expected Android installer, got ${root?.packageName}", root?.packageName?.contains("packageinstaller")==true)
                val output=File(ui.activity.getExternalFilesDir(null),"actual-installer.png")
                instrument.uiAutomation.takeScreenshot().let { bitmap -> output.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) };bitmap.recycle() }
                shell("input keyevent 4")
                ui.waitForIdle()
            }
            // Tampering after permission/settings return is caught before the installer sees a URI.
            File(ui.activity.cacheDir, "updates/ready/${intent.data!!.lastPathSegment}").appendText("tampered")
            try { runBlocking { updater.installIntent() };fail("Modified APK accepted") } catch(_:UserError) {}
            assertEquals(UpdatePhase.ERROR,updater.state.value.phase)
        } finally {
            runBlocking { scope.coroutineContext[Job]!!.cancelAndJoin() }
            ui.runOnUiThread { ui.activity.viewModelStore.clear() }
            File(ui.activity.cacheDir,"updates").deleteRecursively()
            client.dispatcher.cancelAll();client.connectionPool.evictAll();client.dispatcher.executorService.shutdown()
            server.shutdown() // Restore app-op outside instrumentation: Android kills the UID on revocation.
        }
    }
    @Test fun collapsingPreservesTheTransferAndNeverOpensAnInstallerBehindTheSheet() = exerciseDownload(collapse = true)

    @Test fun foregroundRetryAfterAnHttpFailureContinuesToTheInstallerOnlyOnce() = exerciseDownload(collapse = false)

    private fun exerciseDownload(collapse: Boolean) {
        val bytes = instrument.context.assets.open("update-fixture.apk").use { it.readBytes() }
        val server = MockWebServer().apply { start() }
        val collapsed = CountDownLatch(1)
        val client = OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY).addInterceptor { chain ->
            val response = chain.proceed(chain.request().newBuilder().url(server.url("/update.apk")).build())
            if (!collapse) return@addInterceptor response
            // Synchronize with the UI instead of racing a tiny fixture against Compose's idle wait.
            val body = checkNotNull(response.body)
            val source = object : ForwardingSource(body.source()) {
                private var first = true
                override fun read(sink: Buffer, byteCount: Long): Long {
                    if (first) {
                        first = false
                        return super.read(sink, minOf(byteCount, 1024L))
                    }
                    if (!collapsed.await(30, TimeUnit.SECONDS)) throw IOException("Update sheet did not close")
                    return super.read(sink, byteCount)
                }
            }
            response.newBuilder().body(source.buffer().asResponseBody(body.contentType(), body.contentLength())).build()
        }.build()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val visible = mutableStateOf(true)
        val state = UiState(appRelease = release(bytes))
        val launches = java.util.concurrent.atomic.AtomicInteger()
        val monitor = object : android.app.Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): android.app.Instrumentation.ActivityResult? {
                if (intent.action !in listOf(Intent.ACTION_VIEW, android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)) return null
                launches.incrementAndGet()
                return android.app.Instrumentation.ActivityResult(android.app.Activity.RESULT_CANCELED, null)
            }
        }
        ui.runOnUiThread { ui.activity.viewModelStore.clear() }
        File(ui.activity.cacheDir, "updates").deleteRecursively()
        val updater = ApkUpdater(ui.activity.application, client, scope)
        instrument.addMonitor(monitor)
        try {
            if (!collapse) server.enqueue(MockResponse().setResponseCode(503))
            val ok = MockResponse().setBody(Buffer().write(bytes))
            if (collapse) ok.throttleBody(1024, 125, TimeUnit.MILLISECONDS)
            server.enqueue(ok)
            ui.runOnUiThread {
                val model = ViewModelProvider(ui.activity)[AppModel::class.java]
                ui.activity.setContent {
                    PocketTheme {
                        UpdateEntry(state, updater) { visible.value = true }
                        if (visible.value) UpdateDialog(state, model, updater) { visible.value = false }
                    }
                }
            }
            ui.onNodeWithText("下载并安装").performClick()
            if (collapse) {
                ui.waitUntil(5_000) { updater.state.value.received > 0 }
                ui.onNodeWithTag("updateProgress").assertIsDisplayed()
                ui.onNodeWithText("收起").performClick()
                ui.onNodeWithTag("glassDialog").assertDoesNotExist()
                ui.onNodeWithTag("settingsUpdates").assert(hasText("正在下载", substring = true))
                assertTrue(updater.state.value.received in 1L until bytes.size.toLong())
                collapsed.countDown()
                ui.waitUntil(12_000) { updater.state.value.phase == UpdatePhase.READY }
                ui.onNodeWithTag("settingsUpdates").assert(hasStateDescription("可安装更新")).performClick()
                ui.onNodeWithText("安装包已就绪").assertIsDisplayed()
                assertEquals(0, launches.get())
                ui.onNodeWithText("安装更新").performClick()
            } else {
                ui.waitUntil(5_000) { updater.state.value.phase == UpdatePhase.ERROR }
                ui.onNodeWithText("下载失败：HTTP 503").assertIsDisplayed()
                assertEquals(0, launches.get())
                ui.onNodeWithText("重新下载").performClick()
            }
            ui.waitUntil(5_000) { launches.get() == 1 }
            ui.waitForIdle()
            assertEquals(UpdatePhase.READY, updater.state.value.phase)
            assertEquals(1, launches.get())
            assertEquals(if (collapse) 1 else 2, server.requestCount)
        } finally {
            collapsed.countDown()
            instrument.removeMonitor(monitor)
            runBlocking { scope.coroutineContext[Job]!!.cancelAndJoin() }
            ui.runOnUiThread { ui.activity.viewModelStore.clear() }
            File(ui.activity.cacheDir, "updates").deleteRecursively()
            client.dispatcher.cancelAll()
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
            server.shutdown()
        }
    }

    @Test fun failedAndCancelledDownloadsAreBoundedAndLeaveNoPartialFiles() {
        val bytes=ByteArray(500_000) { 7 }
        val server=MockWebServer();server.start()
        val client=OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY).addInterceptor { chain -> chain.proceed(chain.request().newBuilder().url(server.url("/update.apk")).build()) }.build()
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
        ui.runOnUiThread { ui.activity.viewModelStore.clear() }
        File(ui.activity.cacheDir,"updates").deleteRecursively()
        val updater=ApkUpdater(ui.activity.application,client,scope)
        try {
            ui.waitUntil(5000) { scope.coroutineContext[Job]!!.children.none() }
            server.enqueue(MockResponse().setBody(Buffer().write(bytes)).throttleBody(1024,100,TimeUnit.MILLISECONDS))
            updater.download(release(bytes))
            ui.waitUntil(5000) { updater.state.value.received>0 }
            updater.cancel()
            ui.waitUntil(5000) { scope.coroutineContext[Job]!!.children.none() && client.dispatcher.runningCallsCount()==0 }
            assertEquals(UpdatePhase.IDLE,updater.state.value.phase)
            assertTrue(File(ui.activity.cacheDir,"updates").walkTopDown().none { it.isFile && it.name.endsWith(".part") })
            server.enqueue(MockResponse().setBody("abc"))
            updater.download(release("abc".toByteArray()).copy(sha256="0".repeat(64)))
            ui.waitUntil(5000) { updater.state.value.phase==UpdatePhase.ERROR && scope.coroutineContext[Job]!!.children.none() }
            assertTrue(updater.state.value.error!!.contains("校验失败"))
            assertTrue(File(ui.activity.cacheDir, "updates/ready").listFiles().isNullOrEmpty())
            assertEquals(0,client.dispatcher.runningCallsCount())
        } finally {
            runBlocking { scope.coroutineContext[Job]!!.cancelAndJoin() }
            client.dispatcher.cancelAll();client.connectionPool.evictAll();client.dispatcher.executorService.shutdown();server.shutdown()
            File(ui.activity.cacheDir,"updates").deleteRecursively()
        }
    }
}
