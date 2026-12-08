package org.streampocket

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PosterCacheDeviceTest {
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
