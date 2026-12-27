package net.ryuya_dev.appbatterytools

import net.ryuya_dev.appbatterytools.AlarmThrottlePolicy.Allow
import net.ryuya_dev.appbatterytools.AlarmThrottlePolicy.Group
import net.ryuya_dev.appbatterytools.AlarmThrottlePolicy.Rewrite
import org.junit.Assert.*
import org.junit.Test

class AlarmThrottlePolicyTest {
    private val heartbeat = "org.microg.gms.gcm.mcs.HEARTBEAT"
    private val reconnect = "org.microg.gms.gcm.RECONNECT"
    private val transport = "com.example.AlarmManagerSchedulerBroadcastReceiver"

    private fun decide(
        group: Group,
        action: String? = null,
        component: String? = null,
        type: Int = 2,
        at: Long = 42L,
        idle: Boolean = true,
        on: Boolean = false,
        started: Int = 0,
    ) =
        AlarmThrottlePolicy.decide(
            group,
            if (action == null && component == null) null else PendingIntentMeta(action, component),
            type,
            at,
            idle,
            on,
            started,
            wallTimeMs = 1_000_000L,
            elapsedTimeMs = 100L,
        )

    @Test
    fun microgExtendsDelaysAndSuppressesWakeupsWithScreenOff() {
        assertEquals(Rewrite(1, 2_800_000, true), decide(Group.MICROG, heartbeat, type = 0))
        assertEquals(
            Rewrite(3, 1_800_100, true),
            decide(Group.MICROG, component = "gcm.McsService"),
        )
        assertEquals(Rewrite(3, 900_100, true), decide(Group.MICROG, reconnect))
        assertEquals(
            Rewrite(1, 1_900_000, false),
            decide(Group.MICROG, component = "gcm.TriggerReceiver", type = 1, idle = false),
        )
    }

    @Test
    fun microgKeepsShorterDelaysAndWakeupsWithScreenOn() {
        assertEquals(Rewrite(2, 900_100, false), decide(Group.MICROG, heartbeat, on = true))
        assertEquals(
            Rewrite(0, 1_900_000, false),
            decide(Group.MICROG, component = "gcm.McsService", type = 0, on = true),
        )
        assertEquals(Rewrite(2, 300_100, false), decide(Group.MICROG, reconnect, on = true))
        assertEquals(
            Rewrite(0, 1_300_000, false),
            decide(Group.MICROG, component = "gcm.TriggerReceiver", type = 0, on = true),
        )
    }

    @Test
    fun microgNeverShortensExistingAlarms() {
        assertEquals(Allow, decide(Group.MICROG, heartbeat, at = 900_100, on = true))
        for (action in listOf(heartbeat, reconnect)) {
            assertEquals(Allow, decide(Group.MICROG, action, at = 2_000_000, on = true))
            assertEquals(Rewrite(3, 2_000_000, true), decide(Group.MICROG, action, at = 2_000_000))
            assertEquals(
                Rewrite(3, 2_000_000, false),
                decide(Group.MICROG, action, at = 2_000_000, idle = false),
            )
            assertEquals(
                Allow,
                decide(Group.MICROG, action, type = 3, at = 2_000_000, idle = false),
            )
        }
    }

    @Test
    fun microgPrefersRecognizedActionsAndIgnoresUnrelatedAlarms() {
        assertEquals(Rewrite(3, 900_100, true), decide(Group.MICROG, reconnect, "gcm.McsService"))
        assertEquals(Allow, decide(Group.MICROG, heartbeat + ".x", "gcm.NotMcsService"))
    }

    @Test
    fun metaOnlyTouchesTheSpecifiedUploads() {
        val rewrite = Rewrite(3, 21_600_100, true)
        for (group in listOf(Group.THREADS, Group.INSTAGRAM)) {
            assertEquals(rewrite, decide(group, "action_batch_upload"))
            for (service in
                listOf(
                    "AlarmBasedUploadService",
                    "SomeUploadAlarmReceiver",
                    "DumperUploadService",
                )) {
                assertEquals(
                    rewrite,
                    decide(group, component = "app.$service", on = true, started = 1),
                )
            }
            assertEquals(Allow, decide(group, "action_batch_upload_other"))
        }
        assertEquals(rewrite, decide(Group.THREADS, component = transport))
        assertEquals(Allow, decide(Group.INSTAGRAM, component = transport))
    }

    @Test
    fun healthOnlyDelaysWhenScreenIsOff() {
        for (action in
            listOf(
                "com.samsung.android.app.shealth.insights.platform.script.ALARM_EVENT",
                "com.samsung.android.app.shealth.intent.action.DA_RECAP_ALARM",
                "com.samsung.android.app.shealth.intent.action.ACTION_FULL_SYNC_TO_HSP",
            )) {
            assertEquals(Rewrite(1, 15_400_000, true), decide(Group.HEALTH, action, type = 0))
            assertEquals(Rewrite(3, 42, true), decide(Group.HEALTH, action, on = true))
        }
        assertEquals(Rewrite(3, 14_400_100, true), decide(Group.HEALTH, component = transport))
        assertEquals(Allow, decide(Group.HEALTH, "ACTION_MANUAL_SYNC"))
    }

    @Test
    fun onlyBackgroundRulesCanChangeUnknownWakeupsWithNoStartedActivities() {
        for (group in Group.entries - Group.BACKGROUND) {
            assertEquals(Allow, decide(group))
            assertEquals(Allow, decide(group, "unrelated", "app.Other"))
        }
        assertEquals(Rewrite(3, 42, true), decide(Group.BACKGROUND))
        assertEquals(Rewrite(1, 42, true), decide(Group.BACKGROUND, type = 0, on = true))
        assertEquals(Allow, decide(Group.BACKGROUND, started = 1))
        assertEquals(Allow, decide(Group.BACKGROUND, component = transport, started = 1))
        for (type in listOf(1, 3, 4)) assertEquals(Allow, decide(Group.BACKGROUND, type = type))
    }

    @Test
    fun transportAndSpeedtestDoNotShortenLongDelays() {
        for (group in listOf(Group.SPEEDTEST, Group.TRANSPORT)) {
            assertEquals(
                Rewrite(1, 22_600_000, true),
                decide(group, component = transport, type = 0, on = true, started = 1),
            )
            assertEquals(
                Rewrite(3, 30_000_000, true),
                decide(group, component = transport, type = 3, at = 30_000_000),
            )
            assertEquals(
                Allow,
                decide(group, component = transport, type = 3, at = 30_000_000, idle = false),
            )
        }
        assertEquals(
            Rewrite(3, 21_600_100, true),
            decide(Group.SPEEDTEST, component = "engine.bgreports.Alarm"),
        )
        assertEquals(
            Rewrite(3, 21_600_100, true),
            decide(Group.SPEEDTEST, action = "engine.bgreports.UPLOAD"),
        )
        assertEquals(Allow, decide(Group.TRANSPORT, component = "engine.bgreports.Alarm"))
    }
}
