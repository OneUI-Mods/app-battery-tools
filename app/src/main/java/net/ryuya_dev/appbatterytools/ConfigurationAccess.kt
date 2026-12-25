package net.ryuya_dev.appbatterytools

import android.content.Context
import android.content.Intent

/** 対象に設定プロバイダーの可視性を付与する。 */
internal object ConfigurationAccess {
    const val REQUEST = "net.ryuya_dev.appbatterytools.REQUEST_CONFIGURATION_ACCESS"
    val worker = BackgroundExecutors.serial("BatteryConfiguration", idleMillis = 1_000)

    fun grant(context: Context, target: Targets.Target) {
        context.grantUriPermission(
            target.packageName,
            ModuleProvider.URI,
            Intent.FLAG_GRANT_READ_URI_PERMISSION,
        )
    }
}
