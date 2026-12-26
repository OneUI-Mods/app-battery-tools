package net.ryuya_dev.appbatterytools

import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DiscoverySlotTest {
    @get:Rule val folder = TemporaryFolder()

    private val store by lazy { GenerationStore(folder.root) }
    private val tasks = ArrayDeque<Runnable>()
    private val events = mutableListOf<String>()
    private val slot: DiscoverySlot = DiscoverySlot({ tasks.addLast(it) }, { store }, ::record)

    private fun record() {
        events += slot.snapshot().discoveryState
    }

    @Test
    fun protectedHostInvalidatesQueuedDiscoveryAndNeverExposesOldBindings() {
        slot.prepare("old") { error("予約済みの探索") }
        for (mechanism in Protection.entries) {
            val result =
                slot.prepare(null, constantContract = true, protection = mechanism) {
                    error("保護対象への固定契約の適用")
                }
            assertEquals(mechanism.state, result.discoveryState)
            assertEquals(mechanism, Protection.fromState(result.discoveryState))
            assertFalse(DiscoveryReadiness.pending(result.discoveryState))
            while (tasks.isNotEmpty()) tasks.removeFirst().run()
            assertEquals(result, slot.snapshot())
            assertTrue(result.bindings.isEmpty())
            assertEquals(0, slot.searches.get())
        }
        assertEquals("ready", slot.prepare("clean", true) { mapOf("apk" to "new") }.state)
        slot.prepare(null, protection = Protection.PAIRIP) { error("探索不要") }
        assertEquals("protected_pairip", slot.snapshot().state)
        assertTrue(slot.snapshot().bindings.isEmpty())
        assertEquals("not_installed_or_untrusted", slot.prepare(null) { error("未導入") }.state)
    }

    @Test
    fun protectionDuringDiscoveryPreventsSavingOrPublishingItsResult() {
        slot.prepare("old") {
            slot.prepare(null, protection = Protection.PAIRIP) { error("保護対象の探索") }
            mapOf("apk" to "old")
        }
        tasks.removeFirst().run()
        assertEquals("protected_pairip", slot.snapshot().state)
        assertTrue(slot.snapshot().bindings.isEmpty())
        assertEquals("interrupted", store.readExisting("old")?.state)
        assertTrue(events.isEmpty())
        assertTrue(tasks.isEmpty())
    }

    @Test
    fun resetDoesNotReenableAProtectedHost() {
        fun prepare() = slot.prepare(null, protection = Protection.LSPATCH) { error("探索不要") }
        prepare()
        slot.reset { prepare() }
        assertEquals("protected_lspatch", slot.snapshot().state)
        tasks.removeFirst().run()
        assertEquals(listOf("protected_lspatch"), events)
        assertTrue(tasks.isEmpty())
    }

    @Test
    fun fixedContractIsReadyAtAttachWithoutDiskOrWorker() {
        val fixed = DiscoverySlot({ error("不要なワーカー") }, { error("不要なファイル操作") }) {}
        val bindings = mapOf("contract" to FrameworkBatteryPolicy.CONTRACT)
        assertEquals("not_installed_or_untrusted", fixed.prepare(null, true) { error("対象外") }.state)
        assertEquals("ready", fixed.prepare("host", true) { bindings }.state)
        assertEquals(bindings, fixed.snapshot().bindings)
        assertEquals(bindings, fixed.prepare("host", true) { error("再探索") }.bindings)
        assertEquals(0, fixed.searches.get())
        assertEquals(
            "new",
            fixed.prepare("updated", true) { mapOf("apk" to "new") }.bindings["apk"],
        )
    }

    @Test
    fun resetDuringSearchNeitherCommitsNorPublishesOldBindings() {
        slot.prepare("host") {
            slot.reset {
                slot.prepare("host") { mapOf("method" to "new") }
            }
            mapOf("method" to "old")
        }
        tasks.removeFirst().run()
        assertEquals("interrupted", store.readExisting("host")?.state)
        assertTrue(events.isEmpty())
        assertEquals("preparing", slot.prepare("host") { error("リセット中") }.state)
        tasks.removeFirst().run()
        assertNull(store.readExisting("host"))
        tasks.removeFirst().run()
        assertEquals(listOf("preparing", "ready"), events)
        assertEquals("new", store.readExisting("host")?.bindings?.get("method"))
        assertEquals("new", slot.snapshot().bindings["method"])
        assertTrue(tasks.isEmpty())
    }

    @Test
    fun resetInvalidatesAnInFlightWorkerWithoutWaitingForDexAnalysis() {
        val worker = BackgroundExecutors.serial("DiscoveryTest")
        val started = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val ready = CountDownLatch(1)
        val live = DiscoverySlot(worker, { store }) { ready.countDown() }
        try {
            live.prepare("host") {
                started.countDown()
                resume.await(5, TimeUnit.SECONDS)
                mapOf("value" to "old")
            }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            live.reset { live.prepare("host") { mapOf("value" to "new") } }
            resume.countDown()
            assertTrue(ready.await(5, TimeUnit.SECONDS))
            worker.submit {}.get(5, TimeUnit.SECONDS)
            assertEquals("new", live.snapshot().bindings["value"])
            assertEquals("new", store.readExisting("host")?.bindings?.get("value"))
        } finally {
            resume.countDown()
            worker.shutdownNow()
            worker.awaitTermination(5, TimeUnit.SECONDS)
        }
    }

    @Test
    fun onlyLastQueuedResetCanPrepare() {
        slot.prepare("host") { error("旧世代") }
        slot.reset { error("旧リセット") }
        slot.reset { slot.prepare("host") { emptyMap() } }
        while (tasks.isNotEmpty()) tasks.removeFirst().run()
        assertEquals(1, slot.searches.get())
        assertEquals(listOf("preparing", "ready"), events)
    }

    @Test
    fun writeFailureClearsPendingAndPublishesOneTerminalFailure() {
        slot.prepare("host") {
            // 中断記録を書き込んだ後で、最終ファイルの一時書き込みだけを失敗させる。
            File(folder.root, GenerationStore.digest("host") + ".bin.tmp").mkdir()
            emptyMap()
        }
        tasks.removeFirst().run()
        assertEquals(listOf("failed"), events)
        assertEquals("failed", slot.prepare("host") { error("再解析不可") }.state)
        assertTrue(tasks.isEmpty())
        slot.reset { slot.prepare("host") { emptyMap() } }
        while (tasks.isNotEmpty()) tasks.removeFirst().run()
        assertEquals("ready", slot.snapshot().state)
    }

    @Test
    fun failedClearNeverUsesPreviousCacheAndCanBeRetried() {
        store.readOrExplore("host") { mapOf("value" to "old") }
        val invalid = folder.newFolder("invalid.tmp")
        File(invalid, "child").writeText("x")
        slot.reset { error("削除に失敗したため再探索しない") }
        tasks.removeFirst().run()
        assertEquals("failed", slot.prepare("host") { emptyMap() }.state)
        assertEquals(listOf("failed"), events)
        invalid.deleteRecursively()
        slot.reset { slot.prepare("host") { emptyMap() } }
        while (tasks.isNotEmpty()) tasks.removeFirst().run()
        assertEquals("ready", slot.snapshot().state)
    }

    @Test
    fun rejectedAndUnavailableWorkersPublishFailureEvenWhenNotificationFails() {
        for (worker in
            listOf(Executor { throw RejectedExecutionException() }, Executor { it.run() })) {
            var notifications = 0
            val unavailable =
                DiscoverySlot(worker, { throw IOException() }) {
                    notifications++
                    throw IllegalStateException()
                }
            assertEquals("failed", unavailable.prepare("host") { emptyMap() }.state)
            assertEquals("failed", unavailable.snapshot().state)
            assertEquals(1, notifications)
        }
    }

    @Test
    fun missingCacheDirectoryPublishesFailureBeforeStartingDiscovery() {
        val file = folder.newFile("file")
        val broken =
            DiscoverySlot(Executor { it.run() }, { GenerationStore(file) }) {
                events.add("changed")
            }
        assertEquals("failed", broken.prepare("host") { emptyMap() }.state)
        assertEquals("failed", broken.snapshot().state)
        assertEquals(0, broken.searches.get())
        assertEquals(listOf("changed"), events)
    }

    @Test
    fun idleWorkerReleasesThreadAndAcceptsNewTasks() {
        val worker = BackgroundExecutors.serial("DiscoveryIdleTest")
        try {
            assertEquals(1000L, worker.getKeepAliveTime(TimeUnit.MILLISECONDS))
            val thread = worker.submit<Thread> { Thread.currentThread() }.get(5, TimeUnit.SECONDS)
            thread.join(5000)
            assertFalse(thread.isAlive)
            val replacement =
                worker.submit<Thread> { Thread.currentThread() }.get(5, TimeUnit.SECONDS)
            assertNotSame(thread, replacement)
        } finally {
            worker.shutdownNow()
        }
    }

    @Test
    fun thirdInterruptionIsTerminalUntilReset() {
        repeat(GenerationStore.MAX_INTERRUPTED_ATTEMPTS) {
            assertThrows(AssertionError::class.java) {
                store.readOrExplore("host") { throw AssertionError() }
            }
        }
        val state = slot.prepare("host") { error("上限を超えている") }.discoveryState
        assertEquals("interrupted_limit", state)
        assertFalse(DiscoveryReadiness.pending(state))
        assertTrue(tasks.isEmpty())
        slot.reset { slot.prepare("host") { emptyMap() } }
        while (tasks.isNotEmpty()) tasks.removeFirst().run()
        assertEquals("ready", slot.snapshot().state)
    }
}
