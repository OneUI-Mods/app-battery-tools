package net.ryuya_dev.appbatterytools

import org.junit.Assert.assertEquals
import org.junit.Test

/** 画像メモリキャッシュ上限ポリシーの単体テスト。 */
class MemoryCacheCapPolicyTest {
    @Test
    fun capsLargeLongCacheRequest() {
        val requested = 102L * 1024L * 1024L
        assertEquals(
            MemoryCacheCapPolicy.MAX_CACHE_BYTES_LONG,
            MemoryCacheCapPolicy.capBytes(requested),
        )
    }

    @Test
    fun preservesSmallLongCacheRequest() {
        val requested = 8L * 1024L * 1024L
        assertEquals(requested, MemoryCacheCapPolicy.capBytes(requested))
    }

    @Test
    fun capsLargeIntCacheRequest() {
        val requested = 54 * 1024 * 1024
        assertEquals(
            MemoryCacheCapPolicy.MAX_CACHE_BYTES_INT,
            MemoryCacheCapPolicy.capBytes(requested),
        )
    }

    @Test
    fun preservesSmallIntCacheRequest() {
        val requested = 10 * 1024 * 1024
        assertEquals(requested, MemoryCacheCapPolicy.capBytes(requested))
    }
}
