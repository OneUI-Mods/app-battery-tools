package net.ryuya_dev.appbatterytools

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

class TimedBooleanCacheTest {
    private val cache = TimedBooleanCache()
    private var hits = 0

    private fun read(time: Long, compute: () -> Boolean) =
        cache.getOrCompute(time, { hits++ }, compute)

    @Test
    fun cachesBothValuesWithoutExtendingExpiryOnHits() {
        assertFalse(read(0) { false })
        assertFalse(read(0) { error("同時刻で再取得") })
        assertFalse(read(59_999) { error("期限前に再取得") })
        assertTrue(read(60_000) { true })
        assertTrue(read(119_999) { error("期限前に再取得") })
        assertFalse(read(120_001) { false })
        assertEquals(3, hits)
    }

    @Test
    fun propagatesTheSameExceptionAndRetriesEvenAtTheSameTime() {
        val failure = IllegalStateException("判定失敗")
        for (time in listOf(0L, 60_000L)) {
            val thrown =
                assertThrows(IllegalStateException::class.java) {
                    read(time) { throw failure }
                }
            assertSame(failure, thrown)
            assertTrue(read(time) { true })
        }
        assertEquals(0, hits)
    }

    @Test
    fun clockRollbackStartsANewWindow() {
        assertTrue(read(500) { true })
        assertFalse(read(499) { false })
        assertFalse(read(500) { error("巻き戻り後の値を再取得") })
        assertEquals(1, hits)
    }

    @Test
    fun concurrentRequestsShareOneComputation() {
        val pool = Executors.newFixedThreadPool(8)
        val start = CountDownLatch(1)
        val computations = AtomicInteger()
        try {
            val requests =
                List(8) {
                    pool.submit<Boolean> {
                        start.await()
                        read(42) { computations.incrementAndGet() == 1 }
                    }
                }
            start.countDown()
            for (request in requests) assertTrue(request.get(3, TimeUnit.SECONDS))
            assertEquals(1, computations.get())
            assertEquals(7, hits)
        } finally {
            pool.shutdownNow()
        }
    }
}
