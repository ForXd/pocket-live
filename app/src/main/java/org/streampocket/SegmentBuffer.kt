// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import okio.Buffer
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Single producer (HTTP), single consumer (Media3). While speculative, reaching
 * the byte limit drops the segment. Once claimed, the same limit applies to
 * unread bytes, with back pressure instead of losing an in-progress stream.
 */
internal class SegmentBuffer(private val limit: Int) {
    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private val data = Buffer()
    private var expected = -1L
    private var claimed = false
    private var finished = false
    private var failure: IOException? = null

    private fun waitForChange(nanos: Long = Long.MAX_VALUE): Long = try {
        changed.awaitNanos(nanos)
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        throw InterruptedIOException("Interrupted while waiting for HLS data")
    }

    /** False means an unknown-length speculative response exceeded the budget. */
    fun append(bytes: ByteArray, count: Int, length: Long): Boolean = lock.withLock {
        require(count in 1..limit)
        while (!finished && data.size + count > limit) {
            if (!claimed) {
                cancel()
                return false
            }
            waitForChange()
        }
        if (finished) throw InterruptedIOException("HLS request closed")
        expected = length
        data.write(bytes, 0, count)
        changed.signalAll()
        true
    }

    /** A null hand-off leaves the caller free to use its ordinary upstream. */
    fun claim(timeoutMs: Long): Long? = lock.withLock {
        var remaining = TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (!finished && data.size == 0L && remaining > 0) remaining = waitForChange(remaining)
        if (failure != null || data.size == 0L) return null
        claimed = true
        if (finished) data.size else expected
    }

    fun read(bytes: ByteArray, offset: Int, length: Int): Int = lock.withLock {
        if (length == 0) return 0
        while (!finished && data.size == 0L) waitForChange()
        if (data.size == 0L) failure?.let { throw it }
        data.read(bytes, offset, length).also { changed.signalAll() }
    }

    fun finish(error: IOException? = null) = lock.withLock {
        if (!finished) {
            failure = error
            finished = true
            changed.signalAll()
        }
    }

    fun cancel() = lock.withLock {
        data.clear()
        finish(InterruptedIOException("HLS request closed"))
    }

    /** Inspect size and lifetime together without retaining any media. */
    internal fun completedBuffer() = lock.withLock {
        if (finished && failure == null) data.size to java.lang.ref.WeakReference(data) else null
    }
}
