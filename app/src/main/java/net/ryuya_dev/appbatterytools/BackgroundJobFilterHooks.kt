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

    private fun classify(job: JobInfo): JobFilterPolicy.Decision =
        if (job.service.packageName == app.packageName) rules.classify(job.service.className)
        else JobFilterPolicy.Allow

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
        // 古い予約はブロック対象だけを取り消す。失敗してもほかの予約の判定を続ける。
        val pending = runCatching { scheduler.allPendingJobs }.getOrNull() ?: return
        for (job in pending) {
            if (
                classify(job) == JobFilterPolicy.Block &&
                    runCatching { scheduler.cancel(job.id) }.isSuccess
            ) {
                changed()
            }
        }
    }
}
