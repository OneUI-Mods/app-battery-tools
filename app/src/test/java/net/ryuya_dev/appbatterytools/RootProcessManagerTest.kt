package net.ryuya_dev.appbatterytools

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RootProcessManagerTest {
    // シェルを置き換え、強制終了後に子プロセスを残さない。
    private val hangingCommand = listOf("/bin/sh", "-c", "exec sleep 30")

    @Test(timeout = 4_000)
    fun timeoutDoesNotWaitForOutputToClose() {
        val start = System.nanoTime()
        val result = RootProcessManager.runProcess(hangingCommand, timeoutMillis = 200)
        val elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)

        assertTrue("経過時間 ${elapsed}ms", elapsed < 3_000)
        assertEquals(-1, result.exitCode)
        assertEquals("timeout", result.stderr)
        assertFalse(result.rootUnavailable)
    }

    @Test(timeout = 4_000)
    fun closesInputAndCollectsBothOutputStreams() {
        val result =
            RootProcessManager.runProcess(
                listOf("/bin/sh", "-c", "if read line; then exit 1; fi; echo out1; echo err1 >&2"),
            )

        assertEquals(0, result.exitCode)
        assertEquals("out1\n", result.stdout)
        assertEquals("err1", result.stderr)
        assertFalse(result.rootUnavailable)
    }

    @Test(timeout = 5_000)
    fun interruptStopsTheProcessAndRestoresTheInterruptFlag() {
        val entered = CountDownLatch(1)
        lateinit var result: RootProcessManager.CommandOutput
        var interrupted = false
        val worker =
            thread(isDaemon = true) {
                entered.countDown()
                result = RootProcessManager.runProcess(hangingCommand, timeoutMillis = 30_000)
                interrupted = Thread.currentThread().isInterrupted
            }
        assertTrue(entered.await(1, TimeUnit.SECONDS))
        worker.join(200)
        assertTrue(worker.isAlive)
        worker.interrupt()
        worker.join(2_500)

        assertFalse(worker.isAlive)
        assertEquals(-1, result.exitCode)
        assertEquals("", result.stdout)
        assertEquals("interrupted", result.stderr)
        assertFalse(result.rootUnavailable)
        assertTrue(interrupted)
    }
}
