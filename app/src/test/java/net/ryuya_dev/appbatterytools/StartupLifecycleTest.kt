package net.ryuya_dev.appbatterytools

import java.lang.reflect.InvocationTargetException
import java.util.concurrent.atomic.AtomicInteger
import net.ryuya_dev.appbatterytools.startup.guardStartup
import org.junit.Assert.*
import org.junit.Test

class StartupLifecycleTest {
    @Test
    fun hookErrorLogsAndDescribesTheSameCauseThroughNestedInvocations() {
        val cause = IllegalStateException("初期化失敗", IllegalArgumentException())
        val error = InvocationTargetException(InvocationTargetException(cause))
        val logged = mutableListOf<Throwable>()
        assertEquals("IllegalStateException: 初期化失敗", describeHookError(error) { logged.add(it) })
        assertEquals(listOf(cause), logged)
    }

    @Test
    fun hookErrorOmitsBlankMessagesAndLimitsOnlyTheStoredText() {
        for (message in listOf(null, "", "  \n")) {
            val error = SecurityException(message)
            assertEquals("SecurityException", describeHookError(error) { assertSame(error, it) })
        }
        val message = "あ".repeat(250)
        val error = IllegalArgumentException(message)
        val description = describeHookError(error) { assertEquals(message, it.message) }
        assertEquals("IllegalArgumentException: $message".take(200), description)
    }

    @Test
    fun attachUsesReceiverBeforeApplicationContextExists() {
        val attached = Any()
        assertSame(attached, startupApplication(attached) { error("まだ参照できない") })
        assertNull(startupApplication<Any>(null) { null })
        assertSame(attached, startupApplication(null) { attached })
    }

    @Test
    fun accessRetryContainsBothExceptionAndLinkageError() {
        val failures = mutableListOf<Throwable>()
        val denied = SecurityException()
        val missing = NoClassDefFoundError()
        for (failure in listOf(denied, missing)) {
            guardStartup({ failures.add(it) }) { throw failure }
        }
        assertEquals(listOf(denied, missing), failures)
        assertThrows(AssertionError::class.java) {
            guardStartup({ failures.add(it) }) { throw AssertionError() }
        }
    }

    @Test
    fun timedOutInstallStaysQueuedExactlyOnceAfter750Milliseconds() {
        val tasks = mutableListOf<Runnable>()
        val installs = AtomicInteger()
        assertTrue(
            MainThreadReload.postInstall(tasks::add, { true }) { installs.incrementAndGet() },
        )
        assertEquals(0, installs.get())
        repeat(2) { tasks.single().run() }
        assertEquals(1, installs.get())
    }

    @Test
    fun retiredGenerationCannotReconnectAfterTimeout() {
        val tasks = mutableListOf<Runnable>()
        var current = true
        var installed = false
        assertTrue(MainThreadReload.postInstall(tasks::add, { current }) { installed = true })
        current = false
        tasks.single().run()
        assertFalse(installed)
    }

    @Test
    fun retirementCanOnlyBeCancelledBeforeItStarts() {
        val tasks = mutableListOf<Runnable>()
        var started = false
        assertFalse(
            MainThreadReload.dispatch(tasks::add, true, 0L) {
                started = true
                true
            },
        )
        tasks.single().run()
        assertFalse(started)
        assertTrue(
            MainThreadReload.dispatch(
                {
                    it.run()
                    true
                },
                true,
                0L,
            ) {
                true
            },
        )
        assertFalse(MainThreadReload.postInstall({ false }, { true }) { error("未受理") })
    }
}
