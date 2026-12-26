package net.ryuya_dev.appbatterytools

/** SDK 内の綴りをそのまま使い、他のアラームは通す。 */
internal object KeikyuMarketingAlarms {
    private const val PREFIX = "jp.iridge.appbox.marketing.sdk.action."

    fun shouldCancel(action: Any?): Boolean =
        action == "${PREFIX}CHECK_UPDATE_STATUS" || action == "${PREFIX}ACTION_CHECK_ALARM_STATAUS"
}
