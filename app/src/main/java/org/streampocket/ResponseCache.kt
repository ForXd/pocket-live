// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import java.io.*

object StorageBudget {
    const val MIB = 1024 * 1024L
    const val MEMORY_RESPONSES = 2 * MIB
    const val DISK_RESPONSES = 8 * MIB
    const val CONFIG = 2 * MIB
    const val HISTORY = MIB
    const val STATE = 4 * MIB
    const val FREE_RESERVE = 16 * MIB
    const val RESPONSE_TTL = 60_000L
    const val POSTERS = 20_000_000L
    const val TOTAL_DISK = 50_000_000L // Includes atomic staging; no persistent media.
    const val POSTER_MEMORY = 6_000_000
    const val VIDEO_DISK = 0L // Streaming only; no SimpleCache/download service.
    fun recordBytes(p: Playback): Long {
        // Conservative UTF-8 JSON upper bound: every UTF-16 char may need a 6-byte escape.
        val v = p.video; val s = v.source
        return 1536L + 6L * (v.id.length + v.title.length + v.subtitle.length + p.episode.name.length + p.episode.url.length +
            s.name.length + s.url.length + (s.detail?.length ?: 0) + (s.epg?.length ?: 0))
    }
}
data class CacheUsage(val memoryBytes: Long, val diskBytes: Long, val entries: Int)

/** App-private cache. Filenames are SHA256 only; no URL/headers stored in cache metadata.
 * All entrypoints run on IO (or tests), serialized by one monitor. Disk cache is expendable.
 * No stale-on-error. TTL and LRU are both enforced, including after restart. */
class ResponseCache(private val directory: File, private val now: () -> Long = System::currentTimeMillis,
    private val diskLimit: Long = StorageBudget.DISK_RESPONSES,
    private val memoryLimit: Long = StorageBudget.MEMORY_RESPONSES,
    private val available: () -> Long = { android.os.StatFs(directory.absolutePath).availableBytes }) {
    private data class Entry(val value: String, val created: Long, val expires: Long) {
        val weight: Long get() = value.length * 2L + 256 // logical UTF-16 payload plus accounting allowance
    }
    private val memory = LinkedHashMap<String, Entry>(16,0.75f,true)
    private val generation = java.util.concurrent.atomic.AtomicLong()
    fun generation(): Long = generation.get()
    fun invalidate() { generation.incrementAndGet() }
    private fun bytes() = memory.values.sumOf { it.weight }
    private fun files() = directory.listFiles()?.filter { it.isFile }.orEmpty()
    private fun delete(file: File) { if(file.exists() && !file.delete()) throw IOException("Cache cleanup failed") }
    private val keyPattern = Regex("[a-f0-9]{64}")
    private val filePattern = Regex("[a-f0-9]{64}\\.cache")
    private val fileSizes = 16L..(JsonData.LIMIT + 16L)
    private data class DiskEntry(val file: File, val size: Long, val modified: Long)

    private fun valid(created: Long, expires: Long, time: Long) =
        created <= time && time < expires && expires - created in 1..StorageBudget.RESPONSE_TTL

    // Only maintenance and writes need a global view. Use the same snapshot for TTL, LRU and usage.
    private fun sweep(incoming: Long = 0): CacheUsage {
        directory.mkdirs()
        val time = now()
        memory.entries.removeAll { !valid(it.value.created, it.value.expires, time) }
        val entries = files().mapNotNull { file ->
            val size = file.length()
            val live = size in fileSizes && filePattern.matches(file.name) && try {
                DataInputStream(file.inputStream()).use { valid(it.readLong(), it.readLong(), time) }
            } catch (_: IOException) { false }
            if (live) DiskEntry(file, size, file.lastModified()) else {
                delete(file) // Includes abandoned staging files.
                null
            }
        }
        var count = entries.size
        var total = entries.sumOf { it.size }
        val limit = if (incoming > 0) 63 else 64
        if (count > limit || total + incoming > diskLimit) {
            for (oldest in entries.sortedBy { it.modified }) {
                delete(oldest.file)
                count--
                total -= oldest.size
                if (count <= limit && total + incoming <= diskLimit) break
            }
        }
        return CacheUsage(bytes(), total, count)
    }

    @Synchronized fun maintain() { sweep() }

    @Synchronized fun get(key: String): String? {
        require(keyPattern.matches(key))
        val file = File(directory, "$key.cache")
        val time = now()
        memory[key]?.let {
            if (valid(it.created, it.expires, time)) {
                file.setLastModified(time)
                return it.value
            }
            memory.remove(key)
        }
        if (!file.isFile) return null
        val size = file.length()
        val entry = if (size !in fileSizes) null else try {
            DataInputStream(file.inputStream()).use { input ->
                val created = input.readLong()
                val expires = input.readLong()
                if (!valid(created, expires, time)) return@use null
                val data = ByteArray((size - 16).toInt())
                input.readFully(data)
                val value = Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(data)).toString()
                Entry(value, created, expires)
            }
        } catch (_: IOException) { null }
        if (entry == null) {
            delete(file)
            return null
        }
        putMemory(key, entry)
        file.setLastModified(time)
        return entry.value
    }
    private fun putMemory(key: String, value: Entry) {
        memory.remove(key)
        if(value.weight > 256*1024L || value.weight > memoryLimit) return
        memory[key]=value
        while(bytes() > memoryLimit || memory.size > 16) memory.remove(memory.keys.first())
    }
    @Synchronized fun put(key: String, value: String, owner: Long, ttl: Long = StorageBudget.RESPONSE_TTL) {
        require(keyPattern.matches(key))
        if(owner != generation.get() || ttl <= 0) return // Clear pressed while this network request was in flight.
        val data=value.toByteArray(Charsets.UTF_8)
        if(data.size > JsonData.LIMIT || data.size+16L > diskLimit) return
        val time=now(); val entry=Entry(value,time,time+ttl.coerceAtMost(StorageBudget.RESPONSE_TTL))
        putMemory(key, entry)
        if (!directory.isDirectory && !directory.mkdirs()) return
        val final=File(directory,"$key.cache"); val temp=File(directory,"$key.tmp")
        delete(final)
        val required = StorageBudget.FREE_RESERVE + data.size + 16L
        if (available() < required) {
            sweep() // Recover space from expired entries before falling back to memory only.
            if (available() < required) return
        }
        sweep(data.size + 16L) // Reserve staging space before writing.
        try {
            FileOutputStream(temp).use { stream ->
                val output=DataOutputStream(stream)
                output.writeLong(entry.created); output.writeLong(entry.expires); output.write(data); output.flush()
                stream.fd.sync()
            }
            if(!temp.renameTo(final)) throw IOException("Cache commit failed")
            final.setLastModified(time)
        } finally { if(temp.exists()) delete(temp) }
    }
    @Synchronized fun clear() {
        invalidate(); memory.clear(); files().forEach(::delete)
    }
    @Synchronized fun trimMemory() { memory.clear() }
    @Synchronized fun usage(): CacheUsage = sweep()
}
