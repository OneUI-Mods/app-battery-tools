package net.ryuya_dev.appbatterytools

import android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED
import android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
import android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE
import android.app.ApplicationExitInfo
import java.io.File
import java.nio.file.Files
import java.util.Properties
import net.ryuya_dev.appbatterytools.AppCrashGuard.ExitRecord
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

    @Test
    fun repeatedBenignExitsBeforeHealthyNeverBlock() = withTempDir { dir ->
        val reasons =
            listOf(
                ApplicationExitInfo.REASON_EXIT_SELF,
                ApplicationExitInfo.REASON_LOW_MEMORY,
                ApplicationExitInfo.REASON_USER_REQUESTED,
                ApplicationExitInfo.REASON_USER_STOPPED,
                ApplicationExitInfo.REASON_DEPENDENCY_DIED,
                ApplicationExitInfo.REASON_PERMISSION_CHANGE,
                ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE,
                ApplicationExitInfo.REASON_PACKAGE_UPDATED,
                ApplicationExitInfo.REASON_OTHER,
                ApplicationExitInfo.REASON_FREEZER,
                ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE,
                ApplicationExitInfo.REASON_ANR,
            )
        for (reason in reasons) {
            var now = 1_000_000L
            val guard = AppCrashGuard(dir, "host_$reason") { now }
            guard.arm(50, 100L, "fp", 0L, pid = 1001)
            for (pid in 1001..1006) {
                now += 5_000L
                val exit = ExitRecord(pid, reason, IMPORTANCE_CACHED, now - 100L)
                assertFalse(exit.toString(), AppCrashGuard.isCrashExit(exit))
                assertTrue(exit.toString(), AppCrashGuard.isBenignExit(exit))
                val decision = guard.arm(50, 100L, "fp", 0L, pid + 1, listOf(exit))
                assertEquals(exit.toString(), AppCrashGuard.Decision(true, 0, false), decision)
            }
        }
    }

    @Test
    fun repeatedSigkillAndSigtermBeforeHealthyNeverBlock() = withTempDir { dir ->
        for (status in listOf(9, 15)) {
            var now = 1_000_000L
            val guard = AppCrashGuard(dir, "host:worker_$status") { now }
            guard.arm(50, 100L, "fp", 0L, pid = 1001)
            for (pid in 1001..1004) {
                now += 5_000L
                val exit =
                    ExitRecord(
                        pid,
                        ApplicationExitInfo.REASON_SIGNALED,
                        IMPORTANCE_CACHED,
                        now - 100L,
                        status,
                    )
                assertTrue(exit.toString(), AppCrashGuard.isBenignExit(exit))
                val decision = guard.arm(50, 100L, "fp", 0L, pid + 1, listOf(exit))
                assertEquals(exit.toString(), AppCrashGuard.Decision(true, 0, false), decision)
            }
        }
    }

    @Test
    fun unknownOrFatalSignalsAndCrashesBeforeHealthyBlockOnThirdExit() = withTempDir { dir ->
        val cases =
            listOf(
                ApplicationExitInfo.REASON_SIGNALED to 0,
                ApplicationExitInfo.REASON_SIGNALED to 4,
                ApplicationExitInfo.REASON_SIGNALED to 6,
                ApplicationExitInfo.REASON_SIGNALED to 7,
                ApplicationExitInfo.REASON_SIGNALED to 8,
                ApplicationExitInfo.REASON_SIGNALED to 11,
                // 終了理由がクラッシュなら、シグナル番号と同じ値でも除外しない。
                ApplicationExitInfo.REASON_CRASH to 9,
                ApplicationExitInfo.REASON_CRASH_NATIVE to 15,
            )
        for ((reason, status) in cases) {
            var now = 1_000_000L
            val guard = AppCrashGuard(dir, "host_${reason}_$status") { now }
            guard.arm(50, 100L, "fp", 0L, pid = 1001)
            for (count in 1..3) {
                now += 5_000L
                val pid = 1000 + count
                val exit = ExitRecord(pid, reason, IMPORTANCE_CACHED, now - 100L, status)
                assertFalse(exit.toString(), AppCrashGuard.isBenignExit(exit))
                val decision = guard.arm(50, 100L, "fp", 0L, pid + 1, listOf(exit))
                assertEquals(
                    exit.toString(),
                    AppCrashGuard.Decision(count < 3, count, count == 3),
                    decision,
                )
            }
        }
    }

    @Test
    fun runtimeCrashAfterHealthyStartsSequenceThatBlocksOnThirdCrash() = withTempDir { dir ->
        val cases =
            listOf(
                ApplicationExitInfo.REASON_CRASH to IMPORTANCE_CACHED,
                ApplicationExitInfo.REASON_CRASH_NATIVE to IMPORTANCE_CACHED,
                ApplicationExitInfo.REASON_ANR to IMPORTANCE_FOREGROUND,
                ApplicationExitInfo.REASON_ANR to IMPORTANCE_FOREGROUND_SERVICE,
            )
        for ((reason, importance) in cases) {
            var now = 1_000_000L
            val guard = AppCrashGuard(dir, "host_${reason}_$importance") { now }
            guard.arm(50, 100L, "fp", 0L, pid = 2000)
            now += AppCrashGuard.HEALTHY_DELAY_MS
            assertTrue(guard.healthy(2000))
            for (count in 1..3) {
                now += 5_000L
                val pid = 2000 + count
                val exit = ExitRecord(pid - 1, reason, importance, now - 100L)
                assertTrue(exit.toString(), AppCrashGuard.isCrashExit(exit))
                assertFalse(exit.toString(), AppCrashGuard.isBenignExit(exit))
                val decision = guard.arm(50, 100L, "fp", 0L, pid, listOf(exit))
                assertEquals(
                    exit.toString(),
                    AppCrashGuard.Decision(count < 3, count, count == 3),
                    decision,
                )
            }
        }
    }

    @Test
    fun benignExitsPreserveOnlyRealCrashesWithinWindow() = withTempDir { dir ->
        var now = 1_000_000L
        var pid = 3000
        val guard = AppCrashGuard(dir, "host") { now }
        guard.arm(50, 100L, "fp", 0L, pid)

        fun restart(reason: Int, status: Int = 0): AppCrashGuard.Decision {
            now += 5_000L
            val exit = ExitRecord(pid, reason, IMPORTANCE_CACHED, now - 100L, status)
            pid++
            return guard.arm(50, 100L, "fp", 0L, pid, listOf(exit))
        }

        assertEquals(1, restart(ApplicationExitInfo.REASON_CRASH).crashes)
        assertEquals(1, restart(ApplicationExitInfo.REASON_SIGNALED, 9).crashes)
        assertEquals(1, restart(ApplicationExitInfo.REASON_OTHER).crashes)
        assertEquals(1, restart(ApplicationExitInfo.REASON_USER_REQUESTED).crashes)
        assertEquals(2, restart(ApplicationExitInfo.REASON_CRASH_NATIVE).crashes)
        assertEquals(2, restart(ApplicationExitInfo.REASON_SIGNALED, 15).crashes)
        assertEquals(
            AppCrashGuard.Decision(false, 3, true),
            restart(ApplicationExitInfo.REASON_CRASH),
        )
    }

    @Test
    fun generationChangeIgnoresExistingHistoryEvenWhenPidIsReused() = withTempDir { dir ->
        var now = 1_000_000L
        val guard = AppCrashGuard(dir, "host") { now }
        guard.arm(49, 100L, "fp", 0L, pid = 4000)
        now += 5_000L
        val history =
            listOf(
                ExitRecord(
                    4001,
                    ApplicationExitInfo.REASON_CRASH,
                    IMPORTANCE_FOREGROUND,
                    now - 100L,
                ),
                ExitRecord(
                    4000,
                    ApplicationExitInfo.REASON_CRASH_NATIVE,
                    IMPORTANCE_CACHED,
                    now - 200L,
                ),
            )
        val reset = guard.arm(50, 100L, "fp", 0L, 4001, history)
        assertTrue(reset.resetByUpdate)
        assertEquals(0, reset.crashes)
        val state = Properties()
        File(dir, "guard_host.properties").inputStream().use { state.load(it) }
        assertEquals((now - 100L).toString(), state.getProperty("lastExitTimestamp"))

        // 安定確認後に同じ履歴を再取得しても、更新前の終了は計上しない。
        now += AppCrashGuard.HEALTHY_DELAY_MS
        assertTrue(guard.healthy(4001))
        val restarted = AppCrashGuard(dir, "host") { now }
        assertEquals(
            AppCrashGuard.Decision(true, 0, false),
            restarted.arm(50, 100L, "fp", 0L, 4002, history),
        )
    }

    @Test
    fun latestExitOfPreviousPidWinsAndBenignExitDoesNotExtendWindow() = withTempDir { dir ->
        var now = 1_000_000L
        val guard = AppCrashGuard(dir, "host") { now }
        guard.arm(50, 100L, "fp", 0L, 5000)
        val crashTime = now + 1_000L
        now += 5_000L
        val crash = ExitRecord(5000, ApplicationExitInfo.REASON_CRASH, IMPORTANCE_CACHED, crashTime)
        assertEquals(1, guard.arm(50, 100L, "fp", 0L, 5001, listOf(crash)).crashes)
        now = crashTime + AppCrashGuard.CRASH_WINDOW_MS
        val history =
            listOf(
                crash.copy(pid = 5001, timestampMs = now - 300L),
                ExitRecord(5001, ApplicationExitInfo.REASON_OTHER, IMPORTANCE_CACHED, now - 200L),
                crash.copy(pid = 5999, timestampMs = now - 100L),
            )
        assertEquals(1, guard.arm(50, 100L, "fp", 0L, 5002, history).crashes)
        now += 2L
        val benign =
            ExitRecord(5002, ApplicationExitInfo.REASON_FREEZER, IMPORTANCE_CACHED, now - 1L)
        assertEquals(0, guard.arm(50, 100L, "fp", 0L, 5003, listOf(benign)).crashes)
    }

    @Test
    fun unknownExitRequiresPendingAndStaleCrashDoesNotCount() = withTempDir { dir ->
        var now = 1_000_000L
        val guard = AppCrashGuard(dir, "host") { now }
        guard.arm(50, 100L, "fp", 0L, 6000)
        now += 5_000L
        val unknown =
            ExitRecord(6000, ApplicationExitInfo.REASON_UNKNOWN, IMPORTANCE_CACHED, now - 100L)
        assertEquals(1, guard.arm(50, 100L, "fp", 0L, 6001, listOf(unknown)).crashes)
        assertTrue(guard.disarm(6001))
        now += 5_000L
        val next = unknown.copy(pid = 6001, timestampMs = now - 100L)
        assertEquals(0, guard.arm(50, 100L, "fp", 0L, 6002, listOf(next)).crashes)
        val crash =
            ExitRecord(6002, ApplicationExitInfo.REASON_CRASH, IMPORTANCE_CACHED, now + 100L)
        now = crash.timestampMs + AppCrashGuard.CRASH_WINDOW_MS + 1L
        assertEquals(0, guard.arm(50, 100L, "fp", 0L, 6003, listOf(crash)).crashes)
    }

    @Test
    fun delayedCompletionCannotDisarmNewerAttemptWithSamePidAndClock() = withTempDir { dir ->
        val old = AppCrashGuard(dir, "host") { 9_000_000L }
        val current = AppCrashGuard(dir, "host") { 9_000_000L }
        assertTrue(old.arm(55, 1L, "fp", 0L, 101).allowed)
        assertTrue(current.arm(55, 1L, "fp", 0L, 101).allowed)
        assertFalse(old.healthy(101))
        assertFalse(old.disarm(101))
        assertTrue(current.healthy(101))
    }
}
