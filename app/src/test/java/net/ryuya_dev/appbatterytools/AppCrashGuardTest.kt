package net.ryuya_dev.appbatterytools

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** [AppCrashGuard] のクラッシュ検知・自動解除・プロセス分離・破損耐性を検証するテスト。 */
class AppCrashGuardTest {
    private fun <T> withTempDir(block: (File) -> T): T {
        val dir = Files.createTempDirectory("app-crash-guard-").toFile()
        try {
            return block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun threeConsecutiveCrashesWithinWindowBlockHost() = withTempDir { dir ->
        var now = 1_000_000L
        val guard = AppCrashGuard(dir, "com.example.host") { now }

        // 1 回目起動 → healthy 未到達で終了（クラッシュ 1）
        val first = guard.arm(45, 100L, "fp-1", 0L, pid = 1001)
        assertTrue(first.allowed)
        assertEquals(0, first.crashes)

        // 2 回目起動（クラッシュ 1 回目検知）→ 再度 healthy 未到達で終了（クラッシュ 2）
        now += 10_000L
        val second = guard.arm(45, 100L, "fp-1", 0L, pid = 1002)
        assertTrue(second.allowed)
        assertEquals(1, second.crashes)

        // 3 回目起動（クラッシュ 2 回目検知）→ 再度 healthy 未到達で終了（クラッシュ 3）
        now += 10_000L
        val third = guard.arm(45, 100L, "fp-1", 0L, pid = 1003)
        assertTrue(third.allowed)
        assertEquals(2, third.crashes)

        // 4 回目起動（3 回連続クラッシュ確定）→ 自動抑止
        now += 10_000L
        val fourth = guard.arm(45, 100L, "fp-1", 0L, pid = 1004)
        assertFalse(fourth.allowed)
        assertTrue(fourth.blocked)
        assertEquals(3, fourth.crashes)

        // ブロック後の次回起動も抑止を維持する
        now += 10_000L
        val fifth = guard.arm(45, 100L, "fp-1", 0L, pid = 1005)
        assertFalse(fifth.allowed)
        assertTrue(fifth.blocked)
    }

    @Test
    fun healthyClearsPendingAndResetsCrashCount() = withTempDir { dir ->
        var now = 2_000_000L
        val guard = AppCrashGuard(dir, "com.example.host") { now }

        assertTrue(guard.arm(45, 100L, "fp-1", 0L, pid = 2001).allowed)
        now += 10_000L
        val second = guard.arm(45, 100L, "fp-1", 0L, pid = 2002)
        assertEquals(1, second.crashes)
        // 15 秒安定確認で healthy を記録
        assertTrue(guard.healthy(pid = 2002))

        // 次回起動時は連続クラッシュ回数が 0 に戻っている
        now += 20_000L
        val third = guard.arm(45, 100L, "fp-1", 0L, pid = 2003)
        assertTrue(third.allowed)
        assertEquals(0, third.crashes)
    }

    @Test
    fun crashesOutside600SecondWindowResetCounter() = withTempDir { dir ->
        var now = 3_000_000L
        val guard = AppCrashGuard(dir, "com.example.host") { now }

        assertTrue(guard.arm(45, 100L, "fp-1", 0L, pid = 3001).allowed)
        now += 20_000L
        assertEquals(1, guard.arm(45, 100L, "fp-1", 0L, pid = 3002).crashes)
        // 600 秒超の経過後に起動した場合は時間窓外としてリセットされる
        now += AppCrashGuard.CRASH_WINDOW_MS + 1_000L
        val afterWindow = guard.arm(45, 100L, "fp-1", 0L, pid = 3003)
        assertTrue(afterWindow.allowed)
        assertEquals(0, afterWindow.crashes)
    }

    @Test
    fun hotReloadWithSamePidDoesNotCountAsCrash() = withTempDir { dir ->
        var now = 4_000_000L
        val guard = AppCrashGuard(dir, "com.example.host") { now }

        assertTrue(guard.arm(45, 100L, "fp-1", 0L, pid = 4001).allowed)
        now += 5_000L
        val reloaded = guard.arm(45, 100L, "fp-1", 0L, pid = 4001)
        assertTrue(reloaded.allowed)
        assertEquals(0, reloaded.crashes)
    }

    @Test
    fun disarmClearsPendingWithoutCountingCrash() = withTempDir { dir ->
        var now = 5_000_000L
        val guard = AppCrashGuard(dir, "com.example.host") { now }

        assertTrue(guard.arm(45, 100L, "fp-1", 0L, pid = 5001).allowed)
        assertTrue(guard.disarm(pid = 5001))
        now += 5_000L
        val next = guard.arm(45, 100L, "fp-1", 0L, pid = 5002)
        assertTrue(next.allowed)
        assertEquals(0, next.crashes)
    }

    @Test
    fun updatesAndResetEpochAutomaticallyClearBlockedState() = withTempDir { dir ->
        fun createBlocked(subName: String): AppCrashGuard {
            var now = 6_000_000L
            val subDir = File(dir, subName)
            val guard = AppCrashGuard(subDir, "com.example.host") { now }
            for (pid in 6001..6004) {
                guard.arm(45, 100L, "fp-1", 10L, pid = pid)
                now += 5_000L
            }
            assertFalse(guard.arm(45, 100L, "fp-1", 10L, pid = 6005).allowed)
            return guard
        }

        // モジュール版更新で解除
        val modGuard = createBlocked("mod")
        assertTrue(modGuard.arm(46, 100L, "fp-1", 10L, pid = 6100).allowed)

        // ホスト版更新で解除
        val hostGuard = createBlocked("host")
        assertTrue(hostGuard.arm(45, 101L, "fp-1", 10L, pid = 6100).allowed)

        // OS フィンガープリント更新で解除
        val fpGuard = createBlocked("fp")
        assertTrue(fpGuard.arm(45, 100L, "fp-2", 10L, pid = 6100).allowed)

        // resetEpoch 更新で解除
        val epochGuard = createBlocked("epoch")
        assertTrue(epochGuard.arm(45, 100L, "fp-1", 11L, pid = 6100).allowed)
    }

    @Test
    fun separateProcessesUseIsolatedGuardFiles() = withTempDir { dir ->
        var now = 7_000_000L
        val mainGuard = AppCrashGuard(dir, "com.example.host") { now }
        val remoteGuard = AppCrashGuard(dir, "com.example.host:remote") { now }

        for (pid in 7001..7004) {
            mainGuard.arm(45, 100L, "fp-1", 0L, pid = pid)
            now += 5_000L
        }
        assertFalse(mainGuard.arm(45, 100L, "fp-1", 0L, pid = 7005).allowed)
        // 別プロセスは影響を受けずに許可される
        assertTrue(remoteGuard.arm(45, 100L, "fp-1", 0L, pid = 7101).allowed)
    }

    @Test
    fun corruptStateFileRecoversSafely() = withTempDir { dir ->
        File(dir, "guard_com.example.host.properties").writeText("\u0000\u0001broken===corrupt")
        val guard = AppCrashGuard(dir, "com.example.host") { 8_000_000L }
        val decision = guard.arm(45, 100L, "fp-1", 0L, pid = 8001)
        assertTrue(decision.allowed)
        assertEquals(0, decision.crashes)
    }
}
