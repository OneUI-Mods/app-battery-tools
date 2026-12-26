package net.ryuya_dev.appbatterytools

import org.junit.Assert.assertEquals
import org.junit.Test

class BackgroundJobFilterHooksTest {
    private val work = "androidx.work.systemjobscheduler"
    private val service = "androidx.work.impl.background.systemjob.SystemJobService"
    private val rules =
        JobFilterPolicy.Rules(
            blockedServices = setOf("Upload"),
            defer = JobFilterPolicy.Defer(service, 1_800_000L),
            blockedTraceTags = setOf("ScribesWorker"),
        )

    private data class Job(val id: Int, val service: String, val tag: String? = null)

    private val attempts = mutableListOf<Pair<String, Int>>()
    private var changes = 0
    private var defaultQueries = 0

    private fun cancelPending(
        all: () -> Map<String?, List<Job>>,
        fallback: () -> List<Job> = { emptyList() },
    ) {
        cancelBlockedPendingJobs(
            allNamespaces = all,
            defaultJobs = {
                defaultQueries++
                fallback()
            },
            classify = { rules.classify(it.service, it.tag) },
            cancel = { namespace, job ->
                attempts.add(namespace to job.id)
                if (job.id == 99) error("取り消し失敗")
            },
            changed = { changes++ },
        )
    }

    @Test
    fun onlyBlockedJobsAreCanceledInTheirOwnNamespaceEvenAfterFailure() {
        cancelPending(
            all = {
                mapOf(
                    null to listOf(Job(7, "app.Sync"), Job(8, "app.Upload")),
                    work to
                        listOf(
                            Job(99, service, "ScribesWorker"),
                            Job(7, service, "ScribesWorker"),
                            Job(8, service, "PushCheckinWorker"),
                            Job(9, service),
                        ),
                    "other" to listOf(Job(7, "app.Upload")),
                )
            },
        )
        assertEquals(0, defaultQueries)
        assertEquals(listOf("" to 8, work to 99, work to 7, "other" to 7), attempts)
        assertEquals(3, changes)
    }

    @Test
    fun emptyNamespaceUsesDefaultAndEmptyResultDoesNotRetry() {
        cancelPending(all = { mapOf("" to listOf(Job(7, "app.Upload"))) })
        cancelPending(all = { emptyMap() })
        assertEquals(0, defaultQueries)
        assertEquals(listOf("" to 7), attempts)
        assertEquals(1, changes)
    }

    @Test
    fun failedEnumerationFallsBackOnceAndToleratesBothQueriesFailing() {
        cancelPending(
            all = { error("全名前空間の取得失敗") },
            fallback = {
                listOf(Job(1, service), Job(2, service, "ScribesWorker"), Job(3, "app.Sync"))
            },
        )
        assertEquals(1, defaultQueries)
        assertEquals(listOf("" to 2), attempts)
        cancelPending(all = { error("全名前空間の取得失敗") }, fallback = { error("既定の予約の取得失敗") })
        assertEquals(2, defaultQueries)
        assertEquals(1, changes)
    }
}
