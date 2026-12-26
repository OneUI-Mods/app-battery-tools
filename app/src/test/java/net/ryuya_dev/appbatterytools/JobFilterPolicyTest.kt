package net.ryuya_dev.appbatterytools

import net.ryuya_dev.appbatterytools.JobFilterPolicy.Allow
import net.ryuya_dev.appbatterytools.JobFilterPolicy.Block
import net.ryuya_dev.appbatterytools.JobFilterPolicy.Defer
import net.ryuya_dev.appbatterytools.JobFilterPolicy.Key
import org.junit.Assert.*
import org.junit.Test

class JobFilterPolicyTest {
    private fun rules(name: String) =
        checkNotNull(FrameworkBatteryPolicy.resolve(checkNotNull(Targets.find(name))) { true }.jobs)

    @Test
    fun exactServiceNamesAndReportNamespacesAreScopedToTheRightApps() {
        val measurement = "AppMeasurementJobService"
        val analytics = "AnalyticsJobService"
        val meta = setOf("DumperUploadService", "IsManagedAppCacheJobService")
        val names = meta + setOf(measurement, analytics)
        val extra =
            mapOf(
                Targets.THREADS to meta,
                Targets.INSTAGRAM to meta,
                Targets.SHEALTH to emptySet(),
                Targets.KWGT to setOf(measurement),
                Targets.CHATGPT to emptySet(),
                Targets.RAINCORD to setOf(analytics),
                Targets.SPEEDTEST to setOf(measurement, analytics),
                Targets.REDDIT to setOf(measurement, analytics),
                Targets.TWITTER to emptySet(),
            )
        for ((app, expected) in extra) {
            val rules = rules(app)
            assertEquals(Block, rules.classify("app.JobInfoSchedulerService"))
            assertEquals(Allow, rules.classify("app.OtherJobInfoSchedulerService"))
            for (name in names) assertEquals(
                if (name in expected) Block else Allow,
                rules.classify("host.$name"),
            )
            for (name in
                listOf(
                    "com.ookla.speedtestengine.reporting.bgreports.BGReportJobServiceImpl",
                    "a.bgreports.Other",
                )) {
                assertEquals(if (app == Targets.SPEEDTEST) Block else Allow, rules.classify(name))
            }
            assertEquals(Allow, rules.classify("host.XPushNotificationService"))
            assertEquals(Allow, rules.classify("other.SystemJobService"))
        }
    }

    private val history = JobFilterPolicy.History()
    private val key = Key(null, "host.IgBgFetchSchedulerService", 7)
    private val instagram = rules(Targets.INSTAGRAM).classify(key.service) as Defer
    private var calls = 0
    private var skipped = 0

    private fun submit(
        time: Long,
        rule: Defer = instagram,
        job: Key = key,
        screen: Boolean = true,
        activities: Int = 1,
        result: Int = 1,
    ): Int =
        history.schedule(job, rule, time, screen, activities, 1, { skipped++ }) {
            calls++
            result
        }

    @Test
    fun onlySuccessfulSchedulesStartTheWindowAndSkipsDoNotExtendIt() {
        assertEquals(7_200_000L, instagram.minIntervalMs)
        assertEquals(0, submit(0, result = 0))
        assertEquals(1, submit(1))
        assertEquals(1, submit(7_200_000))
        assertEquals(1, skipped)
        submit(7_200_001)
        assertEquals(3, calls)
        assertEquals(1, skipped)
        submit(7_200_002, job = key.copy(id = 8))
        submit(7_200_002, job = key.copy(namespace = "other"))
        submit(7_200_002, job = key.copy(service = "other.IgBgFetchSchedulerService"))
        assertEquals(6, calls)
    }

    @Test
    fun twitterAllowsInteractiveForegroundAndThrottlesOnlyRepeatedWork() {
        val job = Key(null, "androidx.work.impl.background.systemjob.SystemJobService", 1)
        val rule = rules(Targets.TWITTER).classify(job.service) as Defer
        assertEquals(1_800_000L, rule.minIntervalMs)
        submit(0, rule, job, screen = false)
        submit(1, rule, job)
        submit(2, rule, job, activities = 0)
        submit(1_800_000L, rule, job, screen = false)
        assertEquals(2, calls)
        assertEquals(2, skipped)
        submit(1_800_001L, rule, job, screen = false, activities = 0)
        assertEquals(3, calls)
    }
}
