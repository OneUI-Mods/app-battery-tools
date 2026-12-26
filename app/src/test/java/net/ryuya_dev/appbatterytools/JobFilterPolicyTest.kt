package net.ryuya_dev.appbatterytools

import net.ryuya_dev.appbatterytools.JobFilterPolicy.Allow
import net.ryuya_dev.appbatterytools.JobFilterPolicy.Block
import net.ryuya_dev.appbatterytools.JobFilterPolicy.Defer
import net.ryuya_dev.appbatterytools.JobFilterPolicy.Key
import org.junit.Assert.*
import org.junit.Test

class JobFilterPolicyTest {
    private val systemJob = "androidx.work.impl.background.systemjob.SystemJobService"

    private fun rules(name: String) =
        if (name == Targets.WINDOWS) ExtraHooks.windowsTelemetryJobs()
        else
            checkNotNull(
                FrameworkBatteryPolicy.resolve(checkNotNull(Targets.find(name))) { true }.jobs,
            )

    @Test
    fun exactServiceNamesAndReportNamespacesAreScopedToTheRightApps() {
        val measurement = "AppMeasurementJobService"
        val analytics = "AnalyticsJobService"
        val meta = setOf("DumperUploadService", "IsManagedAppCacheJobService")
        val names = meta + setOf(measurement, analytics)
        val extra =
            mapOf(
                Targets.LINE to emptySet(),
                Targets.WINDOWS to emptySet(),
                Targets.YOUTUBE to emptySet(),
                Targets.YOUTUBE_MORPHE to emptySet(),
                Targets.THREADS to meta,
                Targets.INSTAGRAM to meta,
                Targets.SHEALTH to emptySet(),
                Targets.CHATGPT to emptySet(),
                Targets.SPEEDTEST to setOf(measurement, analytics),
                Targets.REDDIT to setOf(measurement, analytics),
                Targets.TWITTER to emptySet(),
            )
        for ((app, expected) in extra) {
            val rules = rules(app)
            assertEquals(expected + "JobInfoSchedulerService", rules.blockedServices)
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

    @Test
    fun exactTraceTagsOverrideAllowAndDeferWithoutWeakeningServiceBlocks() {
        val defer = Defer(systemJob, 1000L)
        val policy =
            JobFilterPolicy.Rules(
                blockedServices = setOf("Upload"),
                blockReports = true,
                defer = defer,
                blockedTraceTags = setOf("LogWorker"),
            )
        assertEquals(Block, policy.classify("app.Upload", "KeepWorker"))
        assertEquals(Block, policy.classify("app.bgreports.Report", "KeepWorker"))
        assertEquals(Block, policy.classify("app.Other", "LogWorker"))
        assertEquals(Block, policy.classify(systemJob, "LogWorker"))
        for (tag in listOf(null, "", "logworker", "app.LogWorker", "LogWorker2", " LogWorker")) {
            assertEquals(defer, policy.classify(systemJob, tag))
            assertEquals(Allow, policy.classify("app.Other", tag))
        }
        for (name in listOf(Targets.THREADS, Targets.CHATGPT, Targets.SPEEDTEST)) {
            assertTrue(rules(name).blockedTraceTags.isEmpty())
            assertEquals(Allow, rules(name).classify(systemJob, "ScribesWorker"))
        }
    }

    // 停止対象は一覧全体を照合する。対象外には機能を表すテスト用のタグも含める。
    private fun checkTags(app: String, blocked: Set<String>, vararg kept: String) {
        val rules = rules(app)
        assertEquals(app, blocked, rules.blockedTraceTags)
        for (tag in blocked) assertEquals("$app/$tag", Block, rules.classify(systemJob, tag))
        val fallback =
            if (app == Targets.TWITTER) Defer(systemJob, 1_800_000L, backgroundOnly = true)
            else Allow
        assertEquals(app, fallback, rules.classify(systemJob))
        for (tag in kept) assertEquals("$app/$tag", fallback, rules.classify(systemJob, tag))
    }

    @Test
    fun socialAppsKeepMessagesPushAndRegularFeedWork() {
        checkTags(
            Targets.INSTAGRAM,
            setOf(
                "ClipsTabBackgroundPrefetchWorker",
                "EmergencyPushPeriodicFetchWorker",
                "IGFamilyAppLastUsedStatesLogWorker",
                "OnDeviceDerivedAppHistoryWorker",
                "SimCarrierInfoLogWorker",
            ),
            "KeyAttestationWorker",
            "DirectMessageNotificationWorker",
            "FeedFetchWorker",
        )
        checkTags(
            Targets.TWITTER,
            setOf("ScribesWorker", "InstalledAppsWorker", "AnalyticsCleanupWorker"),
            "PushCheckinWorker",
            "DatabaseCleanupWorker",
            "DirectMessageSyncWorker",
        )
        checkTags(
            Targets.REDDIT,
            setOf(
                "EventBackgroundSenderWorker",
                "ExperimentsSyncWorker",
                "AppMetricsWorker",
                "SystemEnablementMetricsWorker",
                "CommentsAnalyticsCleanupWorker",
                "PublishCubesRecommendationsWorker",
            ),
            "ChatSyncWorker",
            "PushNotificationWorker",
            "FeedSyncWorker",
        )
    }

    @Test
    fun healthKeepsDataSyncAndSensorWork() {
        checkTags(
            Targets.SHEALTH,
            setOf(
                "SyncTelemetryWorker",
                "SyncLoggingWorker",
                "StepDaySummaryRemoteLogWorker",
                "LoggingFileDeleteWorker",
                "WaterAiSuggestionWorker",
                "HomeReportWorker",
                "FoodBadgeWorker",
                "WaterBadgeWorker",
            ),
            "DataSyncFromHspWorkManager",
            "DataSyncToHspWorkManager",
            "ExerciseRestingHeartRateWorker",
            "SnoreRecordingSettingWorker",
            "StepSensorWorker",
        )
    }

    @Test
    fun lineKeepsCallsChatBackupsAndMaintenance() {
        checkTags(
            Targets.LINE,
            setOf(
                "DailyAccessibilityConfigUtsLoggerWorker",
                "DeviceStorageLogWorker",
                "EncryptedDatabaseErrorLogSender",
                "GeminiNanoUtsLogWorker",
                "LegyStatisticsFlushWorker",
                "OperationProcessingStatisticsUtsEventSenderWorker",
                "PremiumCommonDataStorePerfFlushWorker",
                "FreeTrialRegularSyncWorker",
                "LFLSuggestionRegularSyncWorker",
            ),
            "IncomingCallWorker",
            "MessageNotificationWorker",
            "ChatBackupWorker",
            "E2EEKeyVerificationWorker",
            "GroupRepairWorker",
            "ProfileRepairWorker",
            "TalkSearchIndexUpdateWorker",
        )
    }

    @Test
    fun bothYoutubeVariantsKeepNotificationsOfflineVideosAndSync() {
        for (app in listOf(Targets.YOUTUBE, Targets.YOUTUBE_MORPHE)) {
            checkTags(
                app,
                setOf(
                    "des_dispatch_all_task",
                    "mdx_background_scanner",
                    "OnDeviceSuggestIndexFetcher",
                ),
                "NotificationRegistrationWorker",
                "OfflineVideoDownloadWorker",
                "SettingsSyncWorker",
            )
        }
    }

    @Test
    fun windowsKeepsConnectionsRegistrationAndSync() {
        checkTags(
            Targets.WINDOWS,
            setOf("TelemetryCensusWorker", "EventAggregatorWorker", "BeaconWorker"),
            "ConnectionWorker",
            "RegistrationWorker",
            "DeviceInfoSyncWorker",
            "NotificationSyncWorker",
        )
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
        val job = Key(null, systemJob, 1)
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
