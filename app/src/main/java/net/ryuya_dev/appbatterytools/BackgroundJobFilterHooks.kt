package net.ryuya_dev.appbatterytools

import android.app.Application
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.app.job.JobWorkItem
import android.os.SystemClock

internal class BackgroundJobFilterHooks(
    private val module: BatteryHookSession,
    private val app: Application,
    private val rules: JobFilterPolicy.Rules,
    private val interactive: () -> Boolean,
    private val startedActivities: () -> Int,
    private val changed: () -> Unit,
) {
    private val history = JobFilterPolicy.History()

    private fun classify(job: JobInfo): JobFilterPolicy.Decision {
        if (job.service.packageName != app.packageName) return JobFilterPolicy.Allow
        val traceTag = runCatching { job.traceTag }.getOrNull()
        return rules.classify(job.service.className, traceTag)
    }

    fun install() {
        val scheduler = app.getSystemService(JobScheduler::class.java) ?: return
        val type = scheduler.javaClass
        val schedule = type.getMethod("schedule", JobInfo::class.java)
        val enqueue = runCatching {
            type.getMethod("enqueue", JobInfo::class.java, JobWorkItem::class.java)
        }
            .getOrNull()
        for (method in listOfNotNull(schedule, enqueue)) {
            module.hook(method).interceptUntilRetirement { chain ->
                val job =
                    chain.args[0] as? JobInfo ?: return@interceptUntilRetirement chain.proceed()
                when (val decision = classify(job)) {
                    JobFilterPolicy.Block -> {
                        changed()
                        JobScheduler.RESULT_SUCCESS
                    }
                    JobFilterPolicy.Allow -> chain.proceed()
                    is JobFilterPolicy.Defer -> {
                        // 新しい作業データを持つ enqueue は再予約とはみなさない。
                        if (method == enqueue) return@interceptUntilRetirement chain.proceed()
                        val owner = chain.thisObject as JobScheduler
                        history.schedule(
                            JobFilterPolicy.Key(owner.namespace, job.service.className, job.id),
                            decision,
                            SystemClock.elapsedRealtime(),
                            decision.backgroundOnly && interactive(),
                            startedActivities(),
                            JobScheduler.RESULT_SUCCESS,
                            changed,
                        ) {
                            chain.proceed() as Int
                        }
                    }
                }
            }
        }
        // 新しい予約のフックを登録した後で、既存の予約を一度だけ確認する。
        cancelBlockedPendingJobs(
            allNamespaces = { scheduler.pendingJobsInAllNamespaces },
            defaultJobs = { scheduler.allPendingJobs },
            classify = ::classify,
            cancel = { namespace, job ->
                if (namespace.isEmpty()) scheduler.cancel(job.id)
                else scheduler.forNamespace(namespace).cancel(job.id)
            },
            changed = changed,
        )
    }
}

/** ジョブ ID は名前空間ごとに独立している。取得に失敗した場合だけ既定の予約に絞る。 */
internal inline fun <J> cancelBlockedPendingJobs(
    allNamespaces: () -> Map<out String?, List<J>>,
    defaultJobs: () -> List<J>,
    classify: (J) -> JobFilterPolicy.Decision,
    cancel: (String, J) -> Unit,
    changed: () -> Unit,
) {
    val pending =
        runCatching(allNamespaces).getOrNull()
            ?: mapOf("" to (runCatching(defaultJobs).getOrNull() ?: return))
    for ((namespace, jobs) in pending) {
        for (job in jobs) {
            if (classify(job) != JobFilterPolicy.Block) continue
            // 既定の名前空間は null の場合もある。取り消しに失敗しても次の予約を処理する。
            if (runCatching { cancel(namespace.orEmpty(), job) }.isSuccess) changed()
        }
    }
}
