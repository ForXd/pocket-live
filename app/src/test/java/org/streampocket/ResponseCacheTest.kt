package org.streampocket

import java.nio.file.Files
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class ResponseCacheTest {
    private class CountingDirectory(dir: File) : File(dir.path) {
        var scans = 0
        override fun listFiles(): Array<File>? {
            scans++
            return super.listFiles()
        }
    }

    @Test fun lookupsOnlyReadTheirOwnFileAndCleanupScansOnce() = fixture { dir ->
        val root = CountingDirectory(dir)
        var time = 1_000L
        val cache = ResponseCache(root, { time }, memoryLimit = 0, available = { Long.MAX_VALUE })
        repeat(32) { cache.put(hash("$it"), "payload", cache.generation()) }
        root.scans = 0
        repeat(16) {
            assertEquals("payload", cache.get(hash("$it")))
            assertNull(cache.get(hash("absent-$it")))
        }
        assertEquals(0, root.scans)
        time += StorageBudget.RESPONSE_TTL
        assertNull(cache.get(hash("0")))
        assertFalse(File(root, hash("0") + ".cache").exists())
        assertEquals(0, cache.usage().entries)
        assertEquals(1, root.scans)
    }

    @Test fun directLookupRejectsBrokenHeadersInvalidTextAndClockRollback() = fixture { dir ->
        val cache = ResponseCache(dir, { 1_000L }, available = { Long.MAX_VALUE })
        val key = hash("bad")
        val file = File(dir, "$key.cache")
        fun invalid(created: Long, expires: Long, data: ByteArray = "ok".toByteArray()) {
            java.io.DataOutputStream(file.outputStream()).use {
                it.writeLong(created)
                it.writeLong(expires)
                it.write(data)
            }
            assertNull(cache.get(key))
            assertFalse(file.exists())
        }
        invalid(1_001, 2_000)
        invalid(1, 60_002)
        invalid(1, 1_000)
        invalid(1, 2_000, byteArrayOf(-1))
        file.writeText("short")
        assertNull(cache.get(key))
        assertFalse(file.exists())
    }
    private fun fixture(test: (File)->Unit) {
        val root=Files.createTempDirectory("pocket-cache-").toFile()
        try { test(root) } finally { root.deleteRecursively() }
    }
    @Test fun firstWriteCreatesDirectoryAndLowSpaceCannotReviveOlderResult() = fixture { root ->
        val dir = File(root, "responses")
        var free = Long.MAX_VALUE
        val cache = ResponseCache(dir, available = { check(dir.isDirectory); free })
        val key = hash("film")
        cache.put(key, "older", cache.generation())
        cache.trimMemory()
        assertEquals("older", cache.get(key))
        free = 0
        cache.put(key, "newer", cache.generation())
        assertEquals("newer", cache.get(key))
        cache.trimMemory()
        assertNull(cache.get(key))
    }
    @Test fun lowDiskWriteCanReclaimAnExpiredEntry() = fixture { dir ->
        var time = 1_000L
        val cache = ResponseCache(dir, { time }, available = {
            StorageBudget.FREE_RESERVE + 24 - dir.listFiles()!!.sumOf { it.length() }
        })
        cache.put(hash("older"), "12345678", cache.generation(), ttl = 10)
        time += 10
        cache.put(hash("newer"), "12345678", cache.generation())
        cache.trimMemory()
        assertEquals("12345678", cache.get(hash("newer")))
        assertEquals(1, cache.usage().entries)
    }
    @Test fun ttlLruAndRestartStayBounded()=fixture { dir ->
        var time=1000L
        val c=ResponseCache(dir,{time},diskLimit=100,memoryLimit=0,available={Long.MAX_VALUE})
        c.put(hash("a"),"a".repeat(20),c.generation());time++
        c.put(hash("b"),"b".repeat(20),c.generation());time++
        assertNotNull(c.get(hash("a")));time++
        c.put(hash("c"),"c".repeat(20),c.generation())
        assertNull(c.get(hash("b")));assertNotNull(c.get(hash("a")))
        assertTrue(c.usage().diskBytes<=100)
        val restarted=ResponseCache(dir,{time},diskLimit=100,memoryLimit=0,available={Long.MAX_VALUE})
        assertNotNull(restarted.get(hash("a")))
        time+=60_001;assertNull(restarted.get(hash("a")));assertEquals(0L,restarted.usage().diskBytes)
    }
    @Test fun clearRejectsInFlightOwnerAndPreservesUnrelatedConfiguration()=fixture { dir ->
        val config=File(dir.parentFile,dir.name+"-state.json");config.writeText("user config")
        try {
            val c=ResponseCache(dir,available={Long.MAX_VALUE});val old=c.generation()
            c.put(hash("a"),"{}",old);c.clear();c.put(hash("late"),"{}",old)
            assertNull(c.get(hash("late")));assertEquals("user config",config.readText())
            repeat(100) { c.clear() };assertEquals(0,c.usage().entries)
        } finally { config.delete() }
    }
    @Test fun repeatedOperationsMemoryAndDiskCaps()=fixture { dir ->
        var time=1000L
        val c=ResponseCache(dir,{time},diskLimit=4096,memoryLimit=1024,available={Long.MAX_VALUE})
        repeat(300) { i ->
            c.put(hash("$i"),"x".repeat(64),c.generation());time++
            val u=c.usage();assertTrue(u.diskBytes<=4096);assertTrue(u.memoryBytes<=1024);assertTrue(u.entries<=64)
        }
        c.trimMemory();assertEquals(0L,c.usage().memoryBytes)
    }
    @Test fun lowSpaceOversizeCorruptionAndTemporaryCleanup()=fixture { dir ->
        val c=ResponseCache(dir,available={0})
        c.put(hash("x"),"{}",c.generation());assertEquals(0L,c.usage().diskBytes)
        c.put(hash("large"),"x".repeat(JsonData.LIMIT+1),c.generation());assertNull(c.get(hash("large")))
        File(dir,"interrupted.tmp").writeText("temporary")
        File(dir,hash("bad")+".cache").writeText("bad header")
        c.maintain();assertEquals(0,dir.listFiles()!!.size)
    }
    @Test fun serverShorterTtlAndBackwardsClockExpire()=fixture { dir ->
        var time=1000L;val c=ResponseCache(dir,{time},available={Long.MAX_VALUE})
        c.put(hash("short"),"{}",c.generation(),ttl=100);time+=101
        assertNull(c.get(hash("short")))
        c.put(hash("clock"),"{}",c.generation());time=0
        assertNull(c.get(hash("clock")))
    }
    @Test fun productionByteAndEntryBudgets()=fixture { dir ->
        var time=1000L
        val c=ResponseCache(dir,{time},available={Long.MAX_VALUE})
        repeat(70) { c.put(hash("small-$it"),"x".repeat(100),c.generation());time++ }
        assertEquals(64,c.usage().entries)
        assertNull(c.get(hash("small-0")))
        repeat(12) {
            c.put(hash("large-$it"),"x".repeat(JsonData.LIMIT-16),c.generation());time++
            assertTrue(c.usage().diskBytes<=StorageBudget.DISK_RESPONSES)
            assertTrue(c.usage().memoryBytes<=StorageBudget.MEMORY_RESPONSES)
        }
        c.clear();assertEquals(0L,c.usage().diskBytes)
    }

}
