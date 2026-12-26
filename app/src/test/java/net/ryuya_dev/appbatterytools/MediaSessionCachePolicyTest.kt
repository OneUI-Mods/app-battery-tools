package net.ryuya_dev.appbatterytools

import org.junit.Assert.*
import org.junit.Test

class MediaSessionCachePolicyTest {
    private val cache = MediaSessionCachePolicy.Cache<String?, String>()
    private var hits = 0
    private var reads = 0

    private fun read(time: Long, key: String? = null, ttl: Long = 2_000L) =
        cache.read(key, time, { ttl }, { hits++ }) { arrayListOf("session-" + ++reads) }

    @Test
    fun respectsCurrentScreenAndPlaybackStateAtExpiry() {
        for ((on, playing, expected) in
            listOf(
                Triple(false, true, 60_000L),
                Triple(false, false, 60_000L),
                Triple(true, false, 15_000L),
                Triple(true, true, 2_000L),
            )) {
            cache.invalidate()
            val ttl = MediaSessionCachePolicy.ttlMs(on, playing)
            assertEquals(expected, ttl)
            val first = read(0, ttl = ttl)
            assertEquals(first, read(ttl - 1, ttl = ttl))
            assertNotEquals(first, read(ttl, ttl = ttl))
        }
        cache.invalidate()
        assertNotEquals(read(0, ttl = 60_000), read(2_000, ttl = 2_000))
    }

    @Test
    fun sixReadsInFiftyMillisFetchOnlyOnceAndReturnIndependentCopies() {
        (read(0) as MutableList).clear()
        repeat(5) {
            val result = read(10L * (it + 1))
            assertEquals(listOf("session-1"), result)
            (result as MutableList).clear()
        }
        assertEquals(5, hits)
        assertEquals(1, reads)
        assertEquals("session-2", read(51, "service").single())
        cache.invalidate()
        assertEquals("session-3", read(51).single())
    }

    @Test
    fun preservesFailureAndDiscardsInFlightStaleResult() {
        val error = SecurityException()
        val caught =
            assertThrows(SecurityException::class.java) {
                cache.read("a", 0, { 2_000 }, {}) { throw error }
            }
        assertSame(error, caught)
        assertEquals(
            listOf("old"),
            cache.read("a", 1, { 2_000 }, {}) {
                cache.invalidate()
                listOf("old")
            },
        )
        assertEquals(listOf("session-1"), read(1, "a"))
        assertEquals(0, hits)
    }
}
