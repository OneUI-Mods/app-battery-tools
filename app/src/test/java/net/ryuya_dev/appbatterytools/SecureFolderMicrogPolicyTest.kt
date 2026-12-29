package net.ryuya_dev.appbatterytools

import android.content.pm.PackageManager
import java.lang.reflect.InvocationTargetException
import net.ryuya_dev.appbatterytools.SecureFolderMicrogPolicy as Policy
import org.junit.Assert.*
import org.junit.Test

class SecureFolderMicrogPolicyTest {
    private val microg = 15_012_345
    private val other = 16_012_345
    private val client = 15_023_456
    private val scheduled = mutableListOf<Policy.Ticket>()
    private val cancelled = mutableListOf<Policy.Ticket>()
    private val stopped = mutableListOf<Int>()
    private val state =
        Policy.State(
                mapOf(150 to microg, 160 to other, 0 to 12_345, 10 to 1_012_345, 151 to microg),
                { scheduled.add(it) },
                { cancelled.add(it) },
            )
            .apply { enabled = true }

    private fun evaluate(
        user: Int = 150,
        interactive: Boolean = true,
        visible: Boolean = false,
        now: Long = 100L,
        screenOff: Boolean = false,
    ) = state.evaluate(user, interactive, visible, now, screenOff)

    private fun expire(
        ticket: Policy.Ticket = scheduled.last(),
        importance: Int = 300,
        interactive: Boolean = true,
        visible: Boolean = false,
    ) = state.expire(ticket, importance, interactive, visible) { stopped.add(it) }

    @Test
    fun missingUsersDoNotDiscardTheInstalledMicrogUid() {
        for (failure in
            listOf(
                PackageManager.NameNotFoundException(),
                SecurityException(),
                IllegalArgumentException(),
                IllegalStateException(),
            )) {
            val uids =
                Policy.users.mapNotNull { user ->
                    resolveMicrogUid(user) {
                        if (user != 150) throw InvocationTargetException(failure)
                        microg
                    }
                }
            assertEquals(listOf(microg), uids)
        }
    }

    @Test
    fun lookupRejectsUnrelatedUsersAndPropagatesUnexpectedFailures() {
        assertNull(resolveMicrogUid(0) { error("対象外のユーザーを照会しました") })
        assertNull(resolveMicrogUid(151) { microg })
        assertEquals(other, resolveMicrogUid(160) { other })
        val failure = InvocationTargetException(UnsupportedOperationException())
        assertSame(
            failure,
            assertThrows(InvocationTargetException::class.java) {
                resolveMicrogUid(150) { throw failure }
            },
        )
    }

    @Test
    fun listenerUsesFirstSupportedCutpointAndPropagatesTotalFailure() {
        val order = listOf(400, 300, 125)
        for ((index, supported) in order.withIndex()) {
            val attempts = mutableListOf<Int>()
            val installed = Policy.listenForRunning { cutpoint ->
                attempts.add(cutpoint)
                require(cutpoint == supported)
                cutpoint
            }
            assertEquals(supported, installed)
            assertEquals(order.take(index + 1), attempts)
        }
        assertThrows(SecurityException::class.java) {
            Policy.listenForRunning<Unit> { throw SecurityException() }
        }
    }

    @Test
    fun uidBoundariesExcludePersonalAndWorkProfilesEvenWithTheSameAppId() {
        for (user in listOf(-1, 0, 10, 149, 161, 999)) assertFalse(Policy.isSecureFolderUser(user))
        for (user in 150..160) {
            assertTrue(Policy.isSecureFolderUser(user))
            assertEquals(user, Policy.userId(user * 100_000))
            assertEquals(user, Policy.userId(user * 100_000 + 99_999))
        }
        for (user in listOf(0, 10, 149, 151, 152, 161)) {
            state.onImportance(user * 100_000 + 12_345, 100)
            assertFalse(state.isMicrogRunning(user))
            assertTrue(state.foregroundUids(user).isEmpty())
            evaluate(user, interactive = false, screenOff = true)
            expire(Policy.Ticket(user, 0))
        }
        assertTrue(scheduled.isEmpty())
        assertTrue(stopped.isEmpty())
    }

    @Test
    fun bothSwitchesAreRequiredAndDisableClearsAllPendingWork() {
        for (master in listOf(true, false)) for (option in listOf(true, false)) {
            state.enabled = Policy.enabled(master, option)
            state.onImportance(microg, 300)
            evaluate()
            assertEquals(master && option, state.isMicrogRunning(150))
        }
        assertEquals(1, scheduled.size)
        assertEquals(scheduled, cancelled)
        expire()
        assertTrue(stopped.isEmpty())
        state.enabled = true
        state.onImportance(microg, 300)
        evaluate()
        expire(scheduled.first())
        assertTrue(stopped.isEmpty())
        expire()
        assertEquals(listOf(150), stopped)
    }

    @Test
    fun runningOnStartupClosesOnceAndIgnoresRepeatedEventsUntilRestart() {
        state.onImportance(microg, 999)
        evaluate()
        val first = scheduled.single()
        assertEquals(4100L, first.deadline)
        repeat(10) { evaluate(now = 200L + it) }
        assertEquals(1, scheduled.size)
        expire(first, 999)
        expire(first)
        assertEquals(listOf(150), stopped)
        assertFalse(state.isMicrogRunning(150))
        repeat(20) {
            state.onImportance(12_345, 100)
            state.onImportance(client, if (it % 2 == 0) 100 else 300)
            evaluate(interactive = false, screenOff = true)
            evaluate()
        }
        assertEquals(1, scheduled.size)
        state.onImportance(microg, 125)
        evaluate()
        assertEquals(2, scheduled.size)
        expire()
        assertEquals(listOf(150, 150), stopped)
    }

    @Test
    fun screenOffOverridesVisibilityAndShortensButNeverExtendsAnExistingDeadline() {
        state.onImportance(microg, 300)
        evaluate()
        val normal = scheduled.single()
        state.onImportance(client, 100)
        evaluate(interactive = false, visible = true, now = 500L, screenOff = true)
        val off = scheduled.last()
        assertEquals(3000L, off.deadline)
        assertEquals(listOf(normal), cancelled)
        evaluate(interactive = false, now = 600L, screenOff = true)
        assertEquals(2, scheduled.size)
        expire(normal, interactive = false)
        assertTrue(stopped.isEmpty())
        expire(off, interactive = false, visible = true)
        assertEquals(listOf(150), stopped)
    }

    @Test
    fun wakingUpWithVisibleWindowCancelsTheScreenOffTimer() {
        state.onImportance(microg, 300)
        evaluate(interactive = false, visible = true, screenOff = true)
        assertEquals(2600L, scheduled.single().deadline)
        evaluate(visible = true)
        assertEquals(scheduled, cancelled)
        expire()
        assertTrue(stopped.isEmpty())
    }

    @Test
    fun microgLoginAndSettingsAreForegroundEvenWithoutAVisibleTaskSnapshot() {
        state.onImportance(microg, 100)
        assertTrue(state.isFolderOpen(150, true, false))
        assertFalse(state.isFolderOpen(150, false, true))
        evaluate()
        assertTrue(scheduled.isEmpty())
        state.onImportance(microg, 101)
        evaluate()
        expire(importance = 100)
        assertTrue(stopped.isEmpty())
        assertTrue(state.isMicrogRunning(150))
        assertEquals(setOf(microg), state.foregroundUids(150))
    }

    @Test
    fun allForegroundUidsMustLeaveAndOneReturningCancelsImmediately() {
        state.onImportance(microg, 400)
        state.onImportance(client, 99)
        state.onImportance(client + 1, 100)
        state.onImportance(client, 100)
        assertEquals(setOf(client, client + 1), state.foregroundUids(150))
        state.onImportance(client, 101)
        evaluate()
        assertTrue(scheduled.isEmpty())
        state.onImportance(client + 1, 1000)
        evaluate()
        val old = scheduled.single()
        state.onImportance(client, 100)
        evaluate()
        assertEquals(listOf(old), cancelled)
        state.onImportance(client, 125)
        evaluate()
        assertNotSame(old, scheduled.last())
        assertEquals(old.deadline, scheduled.last().deadline)
        expire(old)
        assertTrue(stopped.isEmpty())
        expire()
        assertEquals(listOf(150), stopped)
    }

    @Test
    fun visibleSplitScreenOrPopupBlocksBothSchedulingAndExpiry() {
        state.onImportance(microg, 300)
        evaluate(visible = true)
        assertTrue(scheduled.isEmpty())
        evaluate()
        expire(visible = true)
        assertTrue(stopped.isEmpty())
        assertTrue(state.isMicrogRunning(150))
        evaluate()
        state.onImportance(client, 100)
        expire()
        assertTrue(stopped.isEmpty())
    }

    @Test
    fun goneBeforeOrAtExpiryDoesNotForceStopOrAutomaticallyReschedule() {
        state.onImportance(microg, 1000)
        evaluate(interactive = false, screenOff = true)
        assertTrue(scheduled.isEmpty())
        state.onImportance(microg, 300)
        evaluate()
        state.onImportance(microg, 1000)
        assertEquals(scheduled, cancelled)
        expire()
        assertFalse(state.isMicrogRunning(150))
        state.onImportance(microg, 400)
        evaluate()
        expire(importance = 1000)
        assertFalse(state.isMicrogRunning(150))
        evaluate()
        assertTrue(stopped.isEmpty())
        assertEquals(2, scheduled.size)
    }

    @Test
    fun foldersAreIndependentEvenWhenBothAreRunning() {
        state.onImportance(microg, 300)
        state.onImportance(other, 300)
        state.onImportance(client, 100)
        evaluate()
        evaluate(160)
        assertEquals(160, scheduled.single().userId)
        expire()
        assertTrue(state.isMicrogRunning(150))
        assertFalse(state.isMicrogRunning(160))
        assertEquals(listOf(160), stopped)
        state.onImportance(client, 1000)
        evaluate()
        state.enabled = false
        assertEquals(listOf(scheduled.last()), cancelled)
        expire()
        assertEquals(listOf(160), stopped)
    }

    @Test
    fun failedLiveChecksAndStopFailuresNeverCountAsStopped() {
        state.onImportance(microg, 300)
        evaluate()
        state.discard(scheduled.single())
        expire()
        assertTrue(stopped.isEmpty())
        evaluate()
        assertThrows(SecurityException::class.java) {
            state.expire(scheduled.last(), 300, true, false) { throw SecurityException() }
        }
        assertTrue(state.isMicrogRunning(150))
        assertFalse(state.isPending(scheduled.last()))
        assertEquals(2, scheduled.size)
        assertTrue(stopped.isEmpty())
    }
}
