package net.ryuya_dev.appbatterytools

/** パッケージごとに通常の省電力設定と描画キャッシュの設定を独立に適用する。 */
internal object FrameworkBatteryPolicy {
    const val RULE = "android-framework-battery-v1"
    const val CONTRACT = "android-framework-battery"

    data class Profile(
        val alarms: AlarmThrottlePolicy.Group? = null,
        val jobs: JobFilterPolicy.Rules? = null,
        val mediaCache: Boolean = false,
        val locationGuard: Boolean = false,
        val blockLogcat: Boolean = false,
        val trimGraphics: Boolean = false,
    )

    private val transport = setOf("JobInfoSchedulerService")
    private val meta = transport + setOf("DumperUploadService", "IsManagedAppCacheJobService")
    private val analytics = transport + setOf("AppMeasurementJobService", "AnalyticsJobService")

    private val profiles =
        mapOf(
            Targets.OTORA to Profile(mediaCache = true),
            Targets.MICROG to Profile(alarms = AlarmThrottlePolicy.Group.MICROG),
            Targets.THREADS to
                Profile(AlarmThrottlePolicy.Group.THREADS, JobFilterPolicy.Rules(meta)),
            Targets.INSTAGRAM to
                Profile(
                    AlarmThrottlePolicy.Group.INSTAGRAM,
                    JobFilterPolicy.Rules(
                        meta,
                        defer = JobFilterPolicy.Defer("IgBgFetchSchedulerService", 7_200_000L),
                    ),
                ),
            Targets.SHEALTH to
                Profile(AlarmThrottlePolicy.Group.HEALTH, JobFilterPolicy.Rules(transport)),
            Targets.KWGT to
                Profile(
                    AlarmThrottlePolicy.Group.KWGT,
                    JobFilterPolicy.Rules(transport + "AppMeasurementJobService"),
                ),
            Targets.CHATGPT to
                Profile(
                    AlarmThrottlePolicy.Group.TRANSPORT,
                    JobFilterPolicy.Rules(transport),
                    locationGuard = true,
                ),
            Targets.RAINCORD to
                Profile(
                    jobs = JobFilterPolicy.Rules(transport + "AnalyticsJobService"),
                    blockLogcat = true,
                ),
            Targets.SPEEDTEST to
                Profile(
                    AlarmThrottlePolicy.Group.SPEEDTEST,
                    JobFilterPolicy.Rules(analytics, blockReports = true),
                ),
            Targets.REDDIT to
                Profile(AlarmThrottlePolicy.Group.BACKGROUND, JobFilterPolicy.Rules(analytics)),
            Targets.TWITTER to
                Profile(
                    AlarmThrottlePolicy.Group.BACKGROUND,
                    JobFilterPolicy.Rules(
                        transport,
                        defer =
                            JobFilterPolicy.Defer(
                                "androidx.work.impl.background.systemjob.SystemJobService",
                                1_800_000L,
                                backgroundOnly = true,
                            ),
                    ),
                ),
        )

    fun resolve(target: Targets.Target, enabled: (String) -> Boolean): Profile {
        require(target.rule == RULE)
        val graphics = target.backgroundGraphicsOption
        val option = target.options.single { it != graphics }
        val selected = if (enabled(option.key)) profiles.getValue(target.packageName) else Profile()
        return selected.copy(trimGraphics = graphics != null && enabled(graphics.key))
    }
}
