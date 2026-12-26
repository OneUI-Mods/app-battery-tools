package net.ryuya_dev.appbatterytools

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

class TimedKeyedCacheTest {
    private val cache = TimedKeyedCache<String, Int>()
    private var hits = 0

    private fun read(key: String, time: Long, compute: () -> Int? = { error("不要な再取得") }) =
        cache.getOrCompute(key, time, { hits++ }, compute)

    @Test
    fun checksEachKeyOnceDuringStartup() {
        val computations = mutableListOf<String>()
        fun query(method: String, version: Int) =
            read(method, 42) {
                computations.add(method)
                version
            }
        repeat(2_926) { assertEquals(0, query("capability_pre_granted_permissions", 0)) }
        repeat(20) { assertEquals(3, query("capability_recent_apps_R2_3", 3)) }
        assertEquals(
            listOf("capability_pre_granted_permissions", "capability_recent_apps_R2_3"),
            computations,
        )
        assertEquals(2_944, hits)
    }

    @Test
    fun keysExpireIndependentlyAtAndAfterTtlWithoutExtendingOnHit() {
        assertEquals(1, read("a", 0) { 1 })
        assertEquals(2, read("b", 1) { 2 })
        assertEquals(1, read("a", 599_999))
        assertEquals(3, read("a", 600_000) { 3 })
        assertEquals(2, read("b", 600_000))
        assertEquals(4, read("b", 600_002) { 4 })
        assertEquals(3, read("a", 600_002))
        assertEquals(3, hits)
    }

    @Test
    fun clockRollbackStartsANewWindow() {
        assertEquals(1, read("a", 500) { 1 })
        assertEquals(2, read("a", 499) { 2 })
        assertEquals(2, read("a", 500))
        assertEquals(1, hits)
    }

    @Test
    fun nullAndExceptionsLeaveTheCacheUnchangedAndAllowImmediateRetry() {
        val failure = IllegalStateException("取得失敗")
        assertEquals(1, read("a", 100) { 1 })
        for (key in listOf("a", "b")) {
            assertNull(read(key, 99) { null })
            val thrown =
                assertThrows(IllegalStateException::class.java) {
                    read(key, 99) { throw failure }
                }
            assertSame(failure, thrown)
        }
        assertEquals(1, read("a", 100))
        assertEquals(2, read("b", 100) { 2 })
        assertNull(read("a", 600_100) { null })
        assertEquals(3, read("a", 600_100) { 3 })
        assertEquals(1, hits)
    }

    @Test
    fun evictsExpiredEntriesBeforeRemovingTheOldestStoredKey() {
        val small = TimedKeyedCache<String, Int>(ttlMs = 10, maxEntries = 2)
        fun get(key: String, time: Long, compute: () -> Int? = { error("不要な再取得") }) =
            small.getOrCompute(key, time, { hits++ }, compute)

        assertEquals(1, get("a", 0) { 1 })
        assertEquals(2, get("b", 5) { 2 })
        assertEquals(3, get("a", 10) { 3 })
        assertEquals(2, get("b", 11))
        assertNull(get("c", 11) { null })
        assertEquals(2, get("b", 11))
        assertEquals(4, get("c", 12) { 4 })
        assertEquals(3, get("a", 12))
        assertEquals(4, get("c", 12))
        assertEquals(5, get("b", 12) { 5 })
        assertEquals(4, hits)
    }

    @Test
    fun defaultCapacityKeepsTheLast64InsertionsEvenAtTheSameTime() {
        repeat(65) { key -> assertEquals(key, read(key.toString(), 42) { key }) }
        for (key in 1..64) assertEquals(key, read(key.toString(), 42))
        assertEquals(-1, read("0", 42) { -1 })
        assertEquals(64, hits)
    }

    @Test
    fun concurrentCallsForOneKeyShareTheComputation() {
        val pool = Executors.newFixedThreadPool(8)
        val start = CountDownLatch(1)
        val computations = AtomicInteger()
        try {
            val requests =
                List(8) {
                    pool.submit<Int?> {
                        start.await()
                        read("a", 42) { computations.incrementAndGet() }
                    }
                }
            start.countDown()
            for (request in requests) assertEquals(1, request.get(3, TimeUnit.SECONDS))
            assertEquals(1, computations.get())
            assertEquals(7, hits)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun onlyBareCapabilityQueriesOnTheExactProviderAreEligible() {
        val provider = "content://com.samsung.android.mdx.windowslink.Capability.Provider"
        val method = "capability_pre_granted_permissions"
        assertTrue(isCacheableCapabilityCall(provider, method, false))
        assertTrue(isCacheableCapabilityCall(provider, "capability_recent_apps_R2_3", false))
        assertFalse(isCacheableCapabilityCall(provider, method, true))
        for (uri in
            listOf(
                null,
                "",
                "$provider/",
                "$provider?x=1",
                "$provider.other",
                "content://com.samsung.android.mdx.windowslink.Compatibility.Provider",
            )) {
            assertFalse(uri, isCacheableCapabilityCall(uri, method, false))
        }
        for (command in
            listOf(null, "", "  ", "triggerAppUpdateUI", "Compatibility@triggerAppUpdateUI")) {
            assertFalse(command, isCacheableCapabilityCall(provider, command, false))
        }
    }
}
