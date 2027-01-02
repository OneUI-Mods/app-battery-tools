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

    private val devUid = 12_345
    private val devCheck =
        Policy.DevCheckState(scheduled::add, cancelled::add).apply { uid = devUid }

    private fun evaluateDevCheck(
        now: Long = 100L,
        visible: Boolean = false,
        screenOff: Boolean = false,
        interactive: Boolean = !screenOff,
    ) = devCheck.evaluate(interactive, visible, now, screenOff)

    private fun expireDevCheck(
        ticket: Policy.Ticket = scheduled.last(),
        importance: Int = 400,
        visible: Boolean = false,
        liveUid: Int? = devUid,
    ) = devCheck.expire(ticket, liveUid, { importance }, { visible }) { stopped.add(ticket.userId) }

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
    fun timerReusesSettingsUntilChangeNotification() {
        var reads = 0
        val cache = SecureFolderMicrogHooks.SettingsCache {
            reads++
            Policy.Settings(master = reads == 1, microg = true, devcheck = true)
        }
        val initial = checkNotNull(cache.current())
        assertTrue(initial.active)
        repeat(4) { assertSame(initial, cache.current()) }
        assertEquals(1, reads)
        cache.invalidate()
        repeat(4) { assertFalse(checkNotNull(cache.current()).active) }
        assertEquals(2, reads)
    }

    @Test
    fun notificationDuringSettingsReadDiscardsStaleResult() {
        var reads = 0
        lateinit var cache: SecureFolderMicrogHooks.SettingsCache
        cache = SecureFolderMicrogHooks.SettingsCache {
            reads++
            if (reads == 1) cache.invalidate()
            Policy.Settings(master = reads == 1, microg = true, devcheck = true)
        }
        assertNull(cache.current())
        assertFalse(checkNotNull(cache.current()).active)
        assertEquals(2, reads)
    }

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
                    resolvePackageUid(Targets.MICROG, user) {
                        if (user != 150) throw InvocationTargetException(failure)
                        microg
                    }
                }
            assertEquals(listOf(microg), uids)
        }
    }

    @Test
    fun lookupRejectsUnrelatedUsersAndPropagatesUnexpectedFailures() {
        assertNull(resolvePackageUid(Targets.MICROG, 0) { error("対象外のユーザーを照会しました") })
        assertNull(resolvePackageUid(Targets.MICROG, 151) { microg })
        assertEquals(other, resolvePackageUid(Targets.MICROG, 160) { other })
        val failure = InvocationTargetException(UnsupportedOperationException())
        assertSame(
            failure,
            assertThrows(InvocationTargetException::class.java) {
                resolvePackageUid(Targets.MICROG, 150) { throw failure }
            },
        )
    }

    @Test
    fun listenerUsesFirstSupportedCutpointAndPropagatesTotalFailure() {
        val order = listOf(350, 400, 300, 125)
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
            state.enabled = Policy.Settings(master, option, false).microgEnabled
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

    @Test
    fun systemUiSwitchesDependOnlyOnTheirOwnOptionAndMaster() {
        for (mask in 0..7) {
            val master = mask and 1 != 0
            val microg = mask and 2 != 0
            val devcheck = mask and 4 != 0
            val settings = Policy.Settings(master, microg, devcheck)
            assertEquals(master && microg, settings.microgEnabled)
            assertEquals(master && devcheck, settings.devcheckEnabled)
            assertEquals(master && (microg || devcheck), settings.active)
        }
    }

    @Test
    fun stopAndUidLookupAllowOnlyTheExactPackageAndUserPairs() {
        assertEquals("flar2.devcheck", Policy.DEVCHECK_PACKAGE)
        for (user in listOf(-1, 0, 1, 10, 149, 150, 155, 160, 161, 999)) {
            for (pkg in
                listOf(
                    Targets.MICROG,
                    "flar2.devcheck",
                    "flar2.devcheck:shzk",
                    Targets.SYSTEMUI,
                    "",
                )) {
                val allowed =
                    (pkg == Targets.MICROG && user in 150..160) ||
                        (pkg == "flar2.devcheck" && user == 0)
                assertEquals(allowed, Policy.canStop(pkg, user))
                val uid = user * Policy.UID_RANGE + devUid
                assertEquals(
                    if (allowed) uid else null,
                    resolvePackageUid(pkg, user) {
                        assertTrue(allowed)
                        uid
                    },
                )
            }
        }
        assertNull(
            resolvePackageUid(Policy.DEVCHECK_PACKAGE, 0) {
                throw PackageManager.NameNotFoundException()
            },
        )
        assertNull(resolvePackageUid(Policy.DEVCHECK_PACKAGE, 0) { throw SecurityException() })
        assertNull(resolvePackageUid(Policy.DEVCHECK_PACKAGE, 0) { -1 })
        assertNull(resolvePackageUid(Policy.DEVCHECK_PACKAGE, 0) { microg })
    }

    @Test
    fun missingDevCheckOtherProfilesAndUnrelatedUidsNeverSchedule() {
        for (uid in listOf(null, -1, 100_000, 1_012_345, microg)) {
            devCheck.uid = uid
            assertNull(devCheck.uid)
            devCheck.onImportance(devUid, 400)
            if (uid != null) devCheck.onImportance(uid, 400)
            evaluateDevCheck(screenOff = true)
            assertFalse(devCheck.running)
        }
        devCheck.uid = devUid
        devCheck.onImportance(devUid + 1, 400)
        devCheck.onImportance(microg, 400)
        evaluateDevCheck()
        assertTrue(scheduled.isEmpty())
    }

    @Test
    fun foregroundFloatingMonitorServiceAndSleepingAppCancelEvenWithScreenOff() {
        for (importance in listOf(100, 125, 200, 230, 300, 325, 350, 399)) {
            devCheck.onImportance(devUid, 400)
            evaluateDevCheck()
            val ticket = scheduled.last()
            devCheck.onImportance(devUid, importance)
            assertSame(ticket, cancelled.last())
            assertFalse(devCheck.isPending(ticket))
            evaluateDevCheck(screenOff = true)
            assertSame(ticket, scheduled.last())
            expireDevCheck(ticket)
            devCheck.onImportance(devUid, 400)
            evaluateDevCheck(screenOff = true)
            expireDevCheck(importance = importance)
            assertFalse(devCheck.cached)
            assertTrue(devCheck.running)
        }
        assertTrue(stopped.isEmpty())
    }

    @Test
    fun devCheckVisibilityMatchesEitherActivityForTheRightUserAndFailsClosed() {
        val pkg = Policy.DEVCHECK_PACKAGE
        fun visible(vararg tasks: Policy.Task) =
            Policy.hasVisibleTaskForPackage(pkg, 0) { tasks.asSequence() }
        assertFalse(visible())
        assertFalse(
            visible(
                Policy.Task(150, true, pkg, pkg),
                Policy.Task(0, false, pkg, pkg),
                Policy.Task(0, true, Targets.SYSTEMUI, Targets.MICROG),
            ),
        )
        assertTrue(visible(Policy.Task(0, true, pkg, Targets.SYSTEMUI)))
        assertTrue(visible(Policy.Task(0, true, Targets.SYSTEMUI, pkg)))
        assertTrue(visible(Policy.Task(0, true, null, null)))
        assertTrue(Policy.hasVisibleTaskForPackage(pkg, 0) { throw SecurityException() })
        assertTrue(
            Policy.hasVisibleTaskForPackage(pkg, 0) { sequence { throw NoSuchFieldException() } },
        )
    }

    @Test
    fun visibleDevCheckTaskBlocksSchedulingAndExpiryRegardlessOfPowerState() {
        devCheck.onImportance(devUid, 400)
        for (off in listOf(true, false)) {
            val count = scheduled.size
            evaluateDevCheck(visible = true, screenOff = off)
            assertEquals(count, scheduled.size)
            evaluateDevCheck(screenOff = off)
            evaluateDevCheck(visible = true, screenOff = off)
            assertSame(scheduled.last(), cancelled.last())
            expireDevCheck()
            evaluateDevCheck(screenOff = off)
            expireDevCheck(visible = true)
            assertFalse(devCheck.isPending(scheduled.last()))
        }
        assertTrue(stopped.isEmpty())
    }

    @Test
    fun devCheckUsesFifteenSecondsOrThreeOnlyAfterNonInteractiveScreenOff() {
        devCheck.onImportance(devUid, 999)
        evaluateDevCheck(screenOff = true, interactive = true)
        val normal = scheduled.single()
        assertEquals(0, normal.userId)
        assertEquals(15_100L, normal.deadline)
        evaluateDevCheck(now = 150L, interactive = false)
        evaluateDevCheck(now = 200L)
        assertSame(normal, scheduled.single())
        evaluateDevCheck(now = 500L, screenOff = true)
        val early = scheduled.last()
        assertEquals(3_500L, early.deadline)
        assertEquals(listOf(normal), cancelled)
        evaluateDevCheck(now = 600L, screenOff = true)
        evaluateDevCheck(now = 700L)
        assertEquals(2, scheduled.size)
        expireDevCheck(normal)
        assertTrue(stopped.isEmpty())
        expireDevCheck(early, importance = 999)
        expireDevCheck(early)
        assertEquals(listOf(0), stopped)
        assertFalse(devCheck.running)
        evaluateDevCheck(screenOff = true)
        assertEquals(2, scheduled.size)
    }

    @Test
    fun devCheckKeepsEarlierDeadlineAndIgnoresStaleTicketsAfterReturn() {
        devCheck.onImportance(devUid, 400)
        evaluateDevCheck()
        val old = scheduled.single()
        evaluateDevCheck(now = 14_000L, screenOff = true)
        assertSame(old, scheduled.single())
        devCheck.onImportance(devUid, 100)
        devCheck.onImportance(devUid, 400)
        evaluateDevCheck()
        val current = scheduled.last()
        assertNotSame(old, current)
        assertEquals(old.deadline, current.deadline)
        devCheck.discard(old)
        expireDevCheck(old)
        assertTrue(devCheck.isPending(current))
        assertTrue(stopped.isEmpty())
        expireDevCheck(current)
        assertEquals(listOf(0), stopped)
    }

    @Test
    fun goneDevCheckClearsTimersAndCannotRestartOnScreenEvents() {
        for (gone in listOf(1000, 1001, Int.MAX_VALUE)) {
            devCheck.onImportance(devUid, 400)
            evaluateDevCheck()
            devCheck.onImportance(devUid, gone)
            assertSame(scheduled.last(), cancelled.last())
            expireDevCheck()
            assertFalse(devCheck.running)
            devCheck.onImportance(devUid, 400)
            evaluateDevCheck()
            expireDevCheck(importance = gone)
            val count = scheduled.size
            repeat(5) {
                evaluateDevCheck(screenOff = true)
                evaluateDevCheck()
            }
            assertEquals(count, scheduled.size)
            assertFalse(devCheck.running)
        }
        assertTrue(stopped.isEmpty())
    }

    @Test
    fun disablingEitherOptionLeavesTheOtherTimerIntact() {
        state.onImportance(microg, 300)
        evaluate()
        val folder = scheduled.single()
        devCheck.onImportance(devUid, 400)
        evaluateDevCheck()
        val first = scheduled.last()
        devCheck.uid = null
        assertEquals(listOf(first), cancelled)
        expireDevCheck(first)
        assertTrue(state.isPending(folder))
        devCheck.uid = devUid
        devCheck.onImportance(devUid, 400)
        evaluateDevCheck()
        val second = scheduled.last()
        state.enabled = false
        expire(folder)
        assertTrue(stopped.isEmpty())
        assertTrue(devCheck.isPending(second))
        expireDevCheck(second)
        assertEquals(listOf(0), stopped)
    }

    @Test
    fun devCheckLiveDisableUninstallOrUidChangeSkipsAllFurtherChecks() {
        for (uid in listOf(null, devUid + 1, microg)) {
            devCheck.uid = devUid
            devCheck.onImportance(devUid, 400)
            evaluateDevCheck()
            val ticket = scheduled.last()
            devCheck.expire(ticket, uid, { error("重要度の照会") }, { error("可視性の照会") }) {
                fail("設定変更または再導入後に停止しました")
            }
            assertNull(devCheck.uid)
            assertFalse(devCheck.isPending(ticket))
            assertFalse(devCheck.running)
        }
    }

    @Test
    fun failedDevCheckChecksOrStopNeverCountAsSuccessOrRetryWithoutAnEvent() {
        devCheck.onImportance(devUid, 400)
        evaluateDevCheck()
        val first = scheduled.single()
        assertThrows(SecurityException::class.java) {
            devCheck.expire(first, devUid, { throw SecurityException() }, { false }) { fail() }
        }
        assertFalse(devCheck.isPending(first))
        assertTrue(devCheck.running)
        evaluateDevCheck()
        val second = scheduled.last()
        assertThrows(SecurityException::class.java) {
            devCheck.expire(second, devUid, { 400 }, { false }) { throw SecurityException() }
        }
        assertTrue(devCheck.running)
        assertFalse(devCheck.isPending(second))
        expireDevCheck(second)
        assertEquals(2, scheduled.size)
        assertTrue(stopped.isEmpty())
    }
}
