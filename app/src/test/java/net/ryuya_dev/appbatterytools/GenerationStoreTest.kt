package net.ryuya_dev.appbatterytools

import java.io.File
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

class GenerationStoreTest {
    private fun <T> directory(run: (File) -> T): T {
        val file = Files.createTempDirectory("battery-cache-").toFile()
        try {
            return run(file)
        } finally {
            file.deleteRecursively()
        }
    }

    @Test
    fun normalProcessRestartsDoNotRepeatExploration() = directory { dir ->
        var runs = 0
        repeat(4) {
            assertEquals(
                "ready",
                GenerationStore(dir)
                    .readOrExplore("apk-a") {
                        runs++
                        mapOf("remove" to "d")
                    }
                    .state,
            )
        }
        assertEquals(1, runs)
    }

    @Test
    fun targetUpdateOwnsOneNewDiscovery() = directory { dir ->
        var runs = 0
        val store = GenerationStore(dir)
        for (apk in listOf("apk-a", "apk-a", "apk-b", "apk-b")) store.readOrExplore(apk) {
            runs++
            emptyMap()
        }
        assertEquals(2, runs)
    }

    @Test
    fun failedSearchIsTerminalForThatGeneration() = directory { dir ->
        var runs = 0
        val store = GenerationStore(dir)
        repeat(3) {
            assertEquals(
                "failed",
                store
                    .readOrExplore("apk-a") {
                        runs++
                        error("Ambiguous methods")
                    }
                    .state,
            )
        }
        assertEquals(1, runs)
    }

    @Test
    fun concurrentConsumersStillRunOneExploration() = directory { dir ->
        val count = AtomicInteger()
        val pool = Executors.newFixedThreadPool(4)
        try {
            val jobs =
                (1..12).map {
                    pool.submit<String> {
                        GenerationStore(dir)
                            .readOrExplore("apk-a") {
                                count.incrementAndGet()
                                mapOf("service" to "AreaService")
                            }
                            .state
                    }
                }
            assertTrue(jobs.all { it.get() == "ready" })
            assertEquals(1, count.get())
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun interruptedNativeSearchRetriesUpToLimitAndRecoversOnSuccess() = directory { dir ->
        val store = GenerationStore(dir)
        // 1 回目は中断する
        try {
            store.readOrExplore("apk-a") { throw AssertionError("Process aborted") }
        } catch (_: AssertionError) {}
        val afterFirst = store.readExisting("apk-a")
        assertNotNull(afterFirst)
        assertEquals("interrupted", afterFirst!!.state)
        assertTrue(GenerationStore.isRetryable(afterFirst))

        // 2 回目で成功すれば ready に回復する
        val recovered = store.readOrExplore("apk-a") { mapOf("service" to "AreaService") }
        assertEquals("ready", recovered.state)
        assertEquals("AreaService", recovered.bindings["service"])
    }

    @Test
    fun interruptedNativeSearchStopsAfterMaxAttempts() = directory { dir ->
        val store = GenerationStore(dir)
        repeat(GenerationStore.MAX_INTERRUPTED_ATTEMPTS) {
            try {
                store.readOrExplore("apk-a") { throw AssertionError("Process aborted") }
            } catch (_: AssertionError) {}
        }
        val afterLimit = store.readExisting("apk-a")
        assertNotNull(afterLimit)
        assertEquals("interrupted", afterLimit!!.state)
        assertFalse(GenerationStore.isRetryable(afterLimit))
        // 上限到達後は再探索を実行せず interrupted を返す
        assertEquals(
            "interrupted",
            GenerationStore(dir).readOrExplore("apk-a") { error("Must not retry") }.state,
        )
    }

    @Test
    fun clearAllowsRecoveryFromFailedAndInterruptedCaches() = directory { dir ->
        val store = GenerationStore(dir)
        assertEquals("failed", store.readOrExplore("apk-a") { error("Boom") }.state)
        store.clear()
        assertNull(store.readExisting("apk-a"))
        assertEquals("ready", store.readOrExplore("apk-a") { mapOf("ok" to "1") }.state)
    }

    @Test
    fun savingNewGenerationPrunesOldGenerationFiles() = directory { dir ->
        val store = GenerationStore(dir)
        assertEquals("ready", store.readOrExplore("apk-old") { mapOf("v" to "1") }.state)
        val oldKey = GenerationStore.digest("apk-old")
        assertTrue(File(dir, "$oldKey.bin").exists())

        assertEquals("ready", store.readOrExplore("apk-new") { mapOf("v" to "2") }.state)
        val newKey = GenerationStore.digest("apk-new")
        assertTrue(File(dir, "$newKey.bin").exists())
        assertFalse(File(dir, "$oldKey.bin").exists())
        assertFalse(File(dir, "$oldKey.lock").exists())
    }

    @Test
    fun corruptResultsDoNotCauseAnEndlessSearchLoop() = directory { dir ->
        File(dir, GenerationStore.digest("apk-a") + ".bin").writeText("broken")
        assertEquals(
            "corrupt",
            GenerationStore(dir).readOrExplore("apk-a") { error("Must not retry") }.state,
        )
    }
}
