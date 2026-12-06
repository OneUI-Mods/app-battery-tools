package net.ryuya_dev.appbatterytools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ZombieProcessDetectorのps解析・重複残留検知・安全ガードの単体テスト。 */
class ZombieProcessDetectorTest {
    @Test
    fun parsesElapsedSecondsAcrossAllFormats() {
        assertEquals(65L, ZombieProcessDetector.parseElapsedSeconds("01:05"))
        assertEquals(3661L, ZombieProcessDetector.parseElapsedSeconds("01:01:01"))
        assertEquals(
            86400L + 3600L + 120L + 5L,
            ZombieProcessDetector.parseElapsedSeconds("1-01:02:05"),
        )
        assertEquals(0L, ZombieProcessDetector.parseElapsedSeconds("invalid"))
    }

    @Test
    fun detectsDuplicateAndOrphanedShizukuServicesWhileProtectingSystemDaemons() {
        val sample =
            """
              PID  PPID   UID STAT     RSS     ELAPSED ARGS
                1     0     0 S       5888  1-13:57:36 init second_stage
            30497 29944  1000 S     600000  1-13:57:00 system_server
            12239     1     0 Ss     64508    15:21:58 shizuku_server
            32714     1     0 S      43572    13:40:00 sui
             4716 29944 10374 S     163924    15:22:18 com.arlosoft.macrodroid
            12784     1     0 S      59216    15:21:54 com.arlosoft.macrodroid:shizuku
            10298 29944 10441 S      90000    00:05:00 flar2.devcheck
            10626     1     0 S      48000    00:04:59 flar2.devcheck:shzk
              959     1     0 S      47576    00:25:00 flar2.devcheck:shzk
            13812     1     0 S      46709    15:10:00 flar2.devcheck:shzk
            22222     1     0 S      51200    02:00:00 com.example.closed:user_service
            33333  4716 10374 Z          0    00:10:00 com.example.dead
            """
                .trimIndent()

        val entries = ZombieProcessDetector.parsePsOutput(sample)
        val report = ZombieProcessDetector.analyze(entries)

        assertEquals(12, report.totalProcesses)

        // 重複残留した古いflar2.devcheck:shzk (959, 13812) + 親アプリ終了済みの22222 + Defunct 33333の4件。
        assertEquals(4, report.zombies.size)
        val duplicatePids =
            report.zombies
                .filter { it.reason == ZombieReason.DUPLICATE_ROOT_SERVICE }
                .map { it.process.pid }
                .toSet()
        assertEquals(setOf(959, 13812), duplicatePids)

        val orphanPids =
            report.zombies
                .filter { it.reason == ZombieReason.ORPHAN_USER_SERVICE }
                .map { it.process.pid }
                .toSet()
        assertEquals(setOf(22222), orphanPids)

        val defunct = report.zombies.single { it.reason == ZombieReason.DEFUNCT }
        assertEquals(33333, defunct.process.pid)
        assertFalse(defunct.killable)

        // 最新1件のflar2.devcheck:shzk (10626) と稼働中のmacrodroid:shizuku (12784) は稼働中補助一覧に入る。
        assertEquals(setOf(10626, 12784), report.activeHelpers.map { it.process.pid }.toSet())
        assertEquals(3, report.killableZombies.size)

        // システム基盤プロセスは絶対にkillableにならない。
        for (name in listOf("init", "system_server", "shizuku_server", "sui")) {
            val entry = entries.single { it.name == name }
            assertFalse("$name must not be killable", ZombieProcessDetector.isSafeToKill(entry))
        }
        assertTrue(ZombieProcessDetector.isSafeToKill(entries.single { it.pid == 959 }))
    }

    @Test
    fun formatsMemoryUnits() {
        assertEquals("0 KB", ZombieProcessDetector.formatMemoryKb(0))
        assertEquals("512 KB", ZombieProcessDetector.formatMemoryKb(512))
        assertEquals("47.5 MB", ZombieProcessDetector.formatMemoryKb(48640))
    }
}
