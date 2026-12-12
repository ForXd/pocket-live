// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import java.io.EOFException
import java.io.InterruptedIOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class SegmentBufferTest {
    @Test fun firstBytesCanBeConsumedBeforeTheTailArrives() {
        val segment = SegmentBuffer(32)
        assertNull(segment.claim(0))
        assertTrue(segment.append(byteArrayOf(1, 2), 2, 4L))
        assertEquals(4L, segment.claim(0))
        val packet = ByteArray(5)
        assertEquals(2, segment.read(packet, 1, 4))
        assertTrue(segment.append(byteArrayOf(3, 4), 2, 4L))
        segment.finish()
        assertEquals(2, segment.read(packet, 3, 2))
        assertArrayEquals(byteArrayOf(0, 1, 2, 3, 4), packet)
        assertEquals(0, segment.read(packet, 0, 0))
        assertEquals(-1, segment.read(packet, 0, 1))
    }

    @Test fun oversizedSpeculationDropsBeforeHandoffButAnActiveReaderStreamsWithinBudget() {
        val dropped = SegmentBuffer(4)
        val chunk = byteArrayOf(1, 2, 3, 4)
        assertTrue(dropped.append(chunk, 4, -1))
        assertFalse(dropped.append(chunk, 1, -1))
        assertNull(dropped.claim(0))

        val active = SegmentBuffer(4)
        val worker = Executors.newSingleThreadExecutor()
        try {
            active.append(chunk, 4, -1)
            assertEquals(-1L, active.claim(0))
            val writer = worker.submit {
                repeat(500) { assertTrue(active.append(chunk, 4, -1)) }
                active.finish()
            }
            val received = ByteArray(4)
            repeat(501) {
                assertEquals(4, active.read(received, 0, 4))
                assertArrayEquals(chunk, received)
            }
            writer.get(2, TimeUnit.SECONDS)
            assertEquals(-1, active.read(received, 0, 4))
        } finally {
            active.cancel()
            worker.shutdownNow()
        }
    }

    @Test fun partialFailureCannotBecomeCleanEof() {
        val segment = SegmentBuffer(8)
        segment.append(byteArrayOf(1), 1, 3)
        assertEquals(3L, segment.claim(0))
        segment.finish(EOFException())
        val bytes = ByteArray(3)
        assertEquals(1, segment.read(bytes, 0, 3))
        assertThrows(EOFException::class.java) { segment.read(bytes, 0, 3) }

        val failed = SegmentBuffer(8)
        failed.append(bytes, 1, 3)
        failed.finish(EOFException())
        assertNull(failed.claim(0))
    }

    @Test fun closingDuringReadOrHandoffUnblocksBothWaiters() {
        val worker = Executors.newFixedThreadPool(2)
        val reader = SegmentBuffer(8)
        val loader = SegmentBuffer(8)
        try {
            val reading = worker.submit { assertThrows(InterruptedIOException::class.java) { reader.read(ByteArray(8), 0, 8) } }
            val handoff = worker.submit { assertNull(loader.claim(60_000)) }
            reader.cancel()
            loader.cancel()
            reading.get(2, TimeUnit.SECONDS)
            handoff.get(2, TimeUnit.SECONDS)
        } finally {
            worker.shutdownNow()
        }
    }
}
