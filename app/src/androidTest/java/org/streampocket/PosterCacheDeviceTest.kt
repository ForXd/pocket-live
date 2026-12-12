package org.streampocket

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.net.InetAddress
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import okhttp3.Dns
import okhttp3.mockwebserver.*
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class PosterCacheDeviceTest {
    private fun withServer(
        diskBlocked: Boolean = false,
        block: suspend CoroutineScope.(PosterStore, Network, MockWebServer, ByteArray) -> Unit,
    ) {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val image = instrument.context.assets.open("review-0.jpg").use { it.readBytes() }
        val directory = Files.createTempDirectory(instrument.targetContext.cacheDir.toPath(), "poster-cache").toFile()
        val server = MockWebServer().apply { start() }
        val network = Network({ true }, object : Dns {
            override fun lookup(hostname: String) = listOf(InetAddress.getByName("127.0.0.1"))
        })
        try {
            // A regular file at the directory path makes writes fail even on a rooted emulator.
            val cache = if (diskBlocked) File(directory, "blocked").apply { createNewFile() } else directory
            runBlocking { block(PosterStore(cache), network, server, image) }
        } finally {
            network.close()
            server.shutdown()
            directory.deleteRecursively()
        }
    }

    @Test fun sameCoverSharesOneDownloadAndLeavesRoomForUnrelatedPosters() = checkSharedCover(diskBlocked = false)

    @Test fun thumbnailAndHeroShareOneDownloadWhenDiskWritesFail() = checkSharedCover(diskBlocked = true)

    private fun checkSharedCover(diskBlocked: Boolean) = withServer(diskBlocked) { store, network, server, image ->
        val shared = "http://poster.test:${server.port}/shared"
        val gate = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path == "/shared") gate.await(6, TimeUnit.SECONDS)
                return MockResponse().setBody(Buffer().write(image))
            }
        }
        val first = async(start = CoroutineStart.UNDISPATCHED) { store.load(shared, network) }
        val cards = List(8) { async(start = CoroutineStart.UNDISPATCHED) { store.load(shared, network) } }
        val hero = async(start = CoroutineStart.UNDISPATCHED) { store.load(shared, network, large = true) }
        try {
            assertEquals("/shared", server.takeRequest(3, TimeUnit.SECONDS)?.path)
            first.cancelAndJoin()
            assertNotNull(withTimeout(3000) { store.load("http://poster.test:${server.port}/other", network) })
        } finally {
            gate.countDown()
        }
        val thumbnail = cards.first().await()!!
        cards.forEach { assertSame(thumbnail, it.await()) }
        val full = hero.await()!!
        assertTrue(thumbnail.width < full.width)
        assertTrue(thumbnail.width.toLong() * thumbnail.height <= PosterLimits.DECODE_PIXELS)
        assertTrue(full.width.toLong() * full.height <= PosterLimits.HERO_PIXELS)
        assertSame(full, store.cached(shared, large = true))
        assertEquals("one shared cover and one independent cover", 2, server.requestCount)
        assertEquals(if (diskBlocked) 0L else 2L * image.size, store.usage())
    }

    @Test fun memoryHitBypassesBusySlotsAndFinalCancellationStopsDownloads() = withServer { store, network, server, image ->
        val base = "http://poster.test:${server.port}"
        server.enqueue(MockResponse().setBody(Buffer().write(image)))
        val cached = store.load("$base/warm", network)!!
        assertEquals("/warm", server.takeRequest(3, TimeUnit.SECONDS)?.path)
        val slow = List(2) { index ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            async(start = CoroutineStart.UNDISPATCHED) { store.load("$base/slow$index", network) }
        }
        repeat(2) { assertNotNull(server.takeRequest(3, TimeUnit.SECONDS)) }
        assertSame(cached, withTimeout(1000) { store.load("$base/warm", network) })
        slow.forEach { it.cancelAndJoin() }
        withTimeout(3000) {
            while (network.client.dispatcher.runningCallsCount() != 0) delay(10)
        }
        assertNull(store.cached("$base/slow0"))
        server.enqueue(MockResponse().setBody(Buffer().write(image)))
        assertNotNull(store.load("$base/slow0", network))
    }

    @Test fun clearingCacheSeparatesOldAndNewRequestsForTheSameCover() = withServer { store, network, server, image ->
        val url = "http://poster.test:${server.port}/cover"
        val started = CountDownLatch(1)
        val gate = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (server.requestCount == 1) {
                    started.countDown()
                    gate.await(6, TimeUnit.SECONDS)
                }
                return MockResponse().setBody(Buffer().write(image))
            }
        }
        val old = async(start = CoroutineStart.UNDISPATCHED) { store.load(url, network) }
        val oldHero = async(start = CoroutineStart.UNDISPATCHED) { store.load(url, network, large = true) }
        val current = try {
            assertTrue(started.await(3, TimeUnit.SECONDS))
            store.clear()
            withTimeout(3000) { store.load(url, network) }!!
        } finally {
            gate.countDown()
        }
        assertNotSame(current, old.await()!!)
        assertTrue(oldHero.await()!!.width > current.width)
        assertNull(store.cached(url, large = true))
        assertSame(current, store.cached(url))
        assertEquals(2, server.requestCount)
    }

    @Test fun chunkedDownloadRejectsAnExtraByteAndAllowsRetryAtTheLimit() = withServer { store, network, server, image ->
        val url = "http://poster.test:${server.port}/chunked"
        fun response(length: Int) = MockResponse().setChunkedBody(Buffer().write(image.copyOf(length)), 8192)
        server.enqueue(response(PosterLimits.DOWNLOAD + 1))
        server.enqueue(response(PosterLimits.DOWNLOAD))
        assertNull(store.load(url, network))
        assertNull(store.cached(url))
        assertEquals(0L, store.usage())
        assertNotNull(store.load(url, network))
        assertEquals(PosterLimits.DOWNLOAD.toLong(), store.usage())
        assertEquals(2, server.requestCount)
    }

    @Test fun diskHitsReadOnlyTheRequestedCoverAndRejectStaleEntries() = runBlocking {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val temp = Files.createTempDirectory(instrument.targetContext.cacheDir.toPath(), "poster-cache").toFile()
        val directory = object : File(temp.path) {
            var scans = 0
            override fun listFiles(): Array<File>? {
                scans++
                return super.listFiles()
            }
        }
        val store = PosterStore(directory)
        val network = Network({ false })
        val image = instrument.context.assets.open("review-0.jpg").use { it.readBytes() }
        fun url(index: Int) = "http://poster.test/$index.jpg"
        fun entry(index: Int) = File(directory, "${hash(url(index))}.img")
        try {
            repeat(12) { entry(it).writeBytes(image) }
            repeat(12) { assertNotNull(store.load(url(it), network)) }
            assertEquals("directory scans for 12 disk hits", 0, directory.scans)

            store.trimMemory()
            assertTrue(entry(0).setLastModified(System.currentTimeMillis() - PosterLimits.TTL - 1000))
            assertNull(store.load(url(0), network))
            assertFalse(entry(0).exists())
            File(directory, "interrupted.tmp").writeBytes(image)
            assertEquals(11L * image.size, store.usage())
            assertFalse(File(directory, "interrupted.tmp").exists())

            // Reaching the entry limit is valid. A usage check should not evict a cover.
            for (index in 12..100) entry(index).writeBytes(image)
            assertEquals(100L * image.size, store.usage())
            assertTrue(entry(1).setLastModified(System.currentTimeMillis() - 60_000))
            entry(101).writeBytes(image)
            assertEquals(100L * image.size, store.usage())
            assertFalse(entry(1).exists())
        } finally {
            network.close()
            temp.deleteRecursively()
        }
    }
}
