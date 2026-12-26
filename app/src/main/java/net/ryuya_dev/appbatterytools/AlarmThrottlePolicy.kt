package net.ryuya_dev.appbatterytools

import android.app.AlarmManager

internal data class PendingIntentMeta(val action: String?, val component: String?)

/** アラーム種別は変更しても、基準となる時計と既に十分遅い予約は維持する。 */
internal object AlarmThrottlePolicy {
    enum class Group {
        MICROG,
        THREADS,
        INSTAGRAM,
        HEALTH,
        KWGT,
        TRANSPORT,
        SPEEDTEST,
        BACKGROUND,
    }

    sealed interface Decision

    object Allow : Decision

    object Drop : Decision

    data class Rewrite(
        val newType: Int,
        val newTriggerAtMs: Long,
        val downgradeFromExactAllowIdle: Boolean,
    ) : Decision

    private const val SIX_HOURS = 21_600_000L
    private const val HEARTBEAT = "org.microg.gms.gcm.mcs.HEARTBEAT"
    private const val RECONNECT = "org.microg.gms.gcm.RECONNECT"
    private val metaUploads =
        listOf("AlarmBasedUploadService", "UploadAlarm", "DumperUploadService")
    private val healthActions =
        setOf(
            "com.samsung.android.app.shealth.insights.platform.script.ALARM_EVENT",
            "com.samsung.android.app.shealth.intent.action.DA_RECAP_ALARM",
            "com.samsung.android.app.shealth.intent.action.ACTION_FULL_SYNC_TO_HSP",
        )

    fun decide(
        group: Group,
        meta: PendingIntentMeta?,
        type: Int,
        triggerAtMs: Long,
        allowWhileIdle: Boolean,
        interactive: Boolean,
        startedActivities: Int,
        wallTimeMs: Long,
        elapsedTimeMs: Long,
    ): Decision {
        val now =
            when (type) {
                AlarmManager.RTC_WAKEUP,
                AlarmManager.RTC -> wallTimeMs
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                AlarmManager.ELAPSED_REALTIME -> elapsedTimeMs
                else -> return Allow
            }
        val quietType =
            when (type) {
                AlarmManager.RTC_WAKEUP -> AlarmManager.RTC
                AlarmManager.ELAPSED_REALTIME_WAKEUP -> AlarmManager.ELAPSED_REALTIME
                else -> type
            }
        val action = meta?.action
        val component = meta?.component.orEmpty()
        val name = component.substringAfterLast('.')
        val transport = name == "AlarmManagerSchedulerBroadcastReceiver"
        var quiet = true
        val delay =
            when (group) {
                Group.MICROG -> {
                    quiet = !interactive
                    when {
                        action == HEARTBEAT -> 900_000L
                        action == RECONNECT -> 300_000L
                        name == "McsService" -> 900_000L
                        name == "TriggerReceiver" -> 300_000L
                        else -> return Allow
                    }
                }
                Group.THREADS,
                Group.INSTAGRAM -> {
                    if (
                        action != "action_batch_upload" &&
                            metaUploads.none { it in component } &&
                            !(group == Group.THREADS &&
                                "AlarmManagerSchedulerBroadcastReceiver" in component)
                    )
                        return Allow
                    SIX_HOURS
                }
                Group.HEALTH -> {
                    if (action !in healthActions && !transport) return Allow
                    if (interactive) 0L else 14_400_000L
                }
                Group.SPEEDTEST -> {
                    if (
                        !transport &&
                            ".bgreports." !in component &&
                            ".bgreports." !in action.orEmpty()
                    )
                        return Allow
                    SIX_HOURS
                }
                Group.TRANSPORT,
                Group.KWGT,
                Group.BACKGROUND -> {
                    if (group != Group.BACKGROUND && transport) SIX_HOURS
                    else {
                        // メタデータがなくても変更できるのは、明示した全般ルールの起床予約だけ。
                        if (
                            group == Group.TRANSPORT ||
                                startedActivities != 0 ||
                                quietType == type ||
                                (group == Group.KWGT && interactive)
                        )
                            return Allow
                        0L
                    }
                }
            }
        val newType = if (quiet) quietType else type
        val trigger = if (delay > 0) maxOf(triggerAtMs, now + delay) else triggerAtMs
        val downgrade = quiet && allowWhileIdle
        if (newType == type && trigger == triggerAtMs && !downgrade) return Allow
        return Rewrite(newType, trigger, downgrade)
    }
}
