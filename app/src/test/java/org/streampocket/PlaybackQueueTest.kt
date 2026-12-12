// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import kotlinx.coroutines.*
import okhttp3.Dns
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.TimeUnit

class PlaybackQueueTest {
    @Test fun activeMediaStartsEvenWhenEveryCatalogSlotIsBlocked() = runBlocking {
        val server = MockWebServer().apply { start() }
        val base = "http://fixture.test:${server.port}"
        val network = Network({ true }, object : Dns {
            override fun lookup(hostname: String) = listOf(InetAddress.getByName("127.0.0.1"))
        })
        val limit = network.client.dispatcher.maxRequests
        val media = network.playbackClient
        val owner = MediaCallOwner(media)
        try {
            assertSame(network.client.dispatcher.executorService, media.dispatcher.executorService)
            assertSame(network.client.connectionPool, media.connectionPool)
            assertEquals(limit, media.dispatcher.maxRequests)
            repeat(limit) { server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)) }
            server.enqueue(MockResponse().setBody("#EXTM3U\n"))
            repeat(limit) { index ->
                launch {
                    try { network.text("$base/catalog$index") }
                    catch (_: IOException) { /* cancelled when the network closes */ }
                }
            }
            withContext(Dispatchers.IO) {
                repeat(limit) { assertNotNull(server.takeRequest(2, TimeUnit.SECONDS)) }
            }
            val probe = PlaybackProbe(owner)
            withTimeout(2000) { assertEquals("application/x-mpegURL", probe.mediaType("$base/clip")) }
            assertEquals(limit, network.client.dispatcher.runningCallsCount())

            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val waiting = async {
                try { probe.mediaType("$base/stalled"); false } catch (_: IOException) { true }
            }
            withContext(Dispatchers.IO) {
                assertEquals("/clip", server.takeRequest(2, TimeUnit.SECONDS)?.path)
                assertEquals("/stalled", server.takeRequest(2, TimeUnit.SECONDS)?.path)
            }
            network.cancelAll()
            withTimeout(2000) {
                assertTrue(waiting.await())
                while (network.client.dispatcher.runningCallsCount() + media.dispatcher.runningCallsCount() > 0) delay(10)
            }
            assertEquals(0, MediaCallOwner.active.get())
        } finally {
            owner.close()
            network.close()
            server.shutdown()
        }
    }
}
