package net.ryuya_dev.appbatterytools

/** 解析中に限り完了通知を待つ。失敗が確定した世代では監視を残さない。 */
internal object DiscoveryReadiness {
    fun pending(state: String?): Boolean =
        state == null || state == "waiting" || state == "preparing"
}
