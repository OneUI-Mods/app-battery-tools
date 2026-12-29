package net.ryuya_dev.appbatterytools

/** 複数の制限が重なる場合も、解除に必要な条件を優先順に一つだけ表示する。 */
internal object BleScanGatePolicy {
    data class Decision(val allowed: Boolean, val state: String)

    fun decide(
        requireWifi: Boolean,
        requireForeground: Boolean,
        alwaysBlock: Boolean,
        wifiConnected: Boolean,
        interactive: Boolean,
        startedActivities: Int,
    ) =
        when {
            alwaysBlock -> Decision(false, "ble_blocked")
            requireForeground && (!interactive || startedActivities <= 0) ->
                Decision(false, "bg_paused")
            requireWifi && !wifiConnected -> Decision(false, "wifi_paused")
            else -> Decision(true, if (requireWifi) "wifi_active" else "active")
        }
}
