package net.ryuya_dev.appbatterytools

import net.ryuya_dev.appbatterytools.BleScanGatePolicy.Decision
import org.junit.Assert.*
import org.junit.Test

class BleScanGatePolicyTest {
    @Test
    fun everyCombinationHonorsPermanentThenBackgroundThenWifiPriority() {
        for (bits in 0..31) {
            val wifi = bits and 1 != 0
            val foreground = bits and 2 != 0
            val block = bits and 4 != 0
            val connected = bits and 8 != 0
            val interactive = bits and 16 != 0
            for (started in listOf(-1, 0, 1, 2)) {
                val expected =
                    when {
                        block -> Decision(false, "ble_blocked")
                        foreground && (!interactive || started < 1) -> Decision(false, "bg_paused")
                        wifi && !connected -> Decision(false, "wifi_paused")
                        wifi -> Decision(true, "wifi_active")
                        else -> Decision(true, "active")
                    }
                assertEquals(
                    "bits=$bits started=$started",
                    expected,
                    BleScanGatePolicy.decide(
                        wifi,
                        foreground,
                        block,
                        connected,
                        interactive,
                        started,
                    ),
                )
            }
        }
    }

    @Test
    fun goveeStillFollowsOnlyWifiEvenWithScreenOff() {
        fun decide(connected: Boolean) =
            BleScanGatePolicy.decide(true, false, false, connected, false, 0)
        assertEquals(Decision(true, "wifi_active"), decide(true))
        assertEquals(Decision(false, "wifi_paused"), decide(false))
    }

    @Test
    fun bluetoothRestartWhileHiddenDefersNewScanAndChangesReasonWithoutResuming() {
        val scans = ScanRegistry<String, String>()
        fun decide(wifi: Boolean, started: Int, interactive: Boolean = true) =
            BleScanGatePolicy.decide(true, true, false, wifi, interactive, started)
        scans.add("callback", "old", true)
        scans.clear()
        val hidden = decide(true, 0)
        assertEquals("bg_paused", hidden.state)
        scans.add("callback", "new", hidden.allowed)
        val paused = scans.generation("callback")
        assertFalse(checkNotNull(paused).active)
        val offline = decide(false, 1)
        assertEquals("wifi_paused", offline.state)
        assertTrue(scans.transition(offline.allowed).isEmpty())
        assertSame(paused, scans.generation("callback"))
        assertEquals(listOf("callback" to "new"), scans.transition(decide(true, 1).allowed))
        assertTrue(scans.transition(decide(true, 2).allowed).isEmpty())
        assertEquals(1, scans.transition(decide(true, 2, false).allowed).size)
        scans.remove("callback")
        assertTrue(scans.transition(decide(true, 2).allowed).isEmpty())
    }
}
