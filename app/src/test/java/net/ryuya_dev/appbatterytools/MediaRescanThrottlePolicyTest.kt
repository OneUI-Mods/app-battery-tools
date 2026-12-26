package net.ryuya_dev.appbatterytools

import android.media.MediaScannerConnection
import org.junit.Assert.*
import org.junit.Test

class MediaRescanThrottlePolicyTest {
    private val root = "/storage/emulated/10"
    private val primary = "/storage/emulated/0"
    private val policy = MediaRescanThrottlePolicy()

    private fun throttled(time: Long, vararg paths: String?) =
        policy.shouldThrottle(paths, "$root/", time)

    @Test
    fun onlyAllowedScansStartTheThirtyMinuteWindow() {
        assertFalse(throttled(0, root))
        assertTrue(throttled(0, "$root/"))
        assertTrue(throttled(1_799_999, "$root///"))
        assertFalse(throttled(1_800_000, "$root/"))
        assertTrue(throttled(1_800_001, root))
        assertFalse(throttled(3_600_001, root))
    }

    @Test
    fun primaryRootIsRecognizedEvenWhenCurrentUserHasADifferentRoot() {
        assertFalse(throttled(100, "$primary/"))
        assertTrue(throttled(101, primary))
        assertTrue(throttled(102, root))
    }

    @Test
    fun unrelatedScansNeitherConsumeNorExtendTheWindow() {
        fun assertAllowed(time: Long) {
            assertFalse(throttled(time))
            assertFalse(throttled(time, null))
            assertFalse(throttled(time, ""))
            assertFalse(throttled(time, "/"))
            assertFalse(throttled(time, "$root/DCIM/Camera/photo.jpg"))
            assertFalse(throttled(time, "$primary/Download/"))
            assertFalse(throttled(time, "$root/."))
            assertFalse(throttled(time, "/storage/emulated/100"))
            assertFalse(throttled(time, root, "$root/DCIM"))
            assertFalse(throttled(time, primary, primary))
        }
        assertAllowed(0)
        assertFalse(throttled(0, root))
        assertAllowed(1)
        assertAllowed(1_799_999)
        assertFalse(throttled(1_800_000, root))
    }

    @Test
    fun clockRollbackAllowsOneNewScan() {
        assertFalse(throttled(500, root))
        assertFalse(throttled(499, root))
        assertTrue(throttled(500, root))
    }

    @Test
    fun onlySkippedScansCompleteTheListenerWithOriginalPathAndNullUri() {
        val results = mutableListOf<Pair<String?, Any?>>()
        val callback = MediaScannerConnection.OnScanCompletedListener { path, uri ->
            results.add(path to uri)
        }
        val paths = arrayOf("$root/")
        assertFalse(policy.completeIfThrottled(paths, root, 0, callback))
        assertFalse(policy.completeIfThrottled(arrayOf("$root/DCIM"), root, 1, callback))
        assertTrue(results.isEmpty())
        assertTrue(policy.completeIfThrottled(paths, root, 2, callback))
        assertEquals(listOf("$root/" to null), results)
        assertTrue(policy.completeIfThrottled(paths, root, 3, null))
        assertTrue(policy.completeIfThrottled(paths, root, 4) { _, _ -> error("完了通知失敗") })
    }
}
