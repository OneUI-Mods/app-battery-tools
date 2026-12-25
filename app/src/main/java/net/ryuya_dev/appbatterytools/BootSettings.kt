package net.ryuya_dev.appbatterytools

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

/** 自動準備の設定は端末起動時にのみ適用する。 */
internal object BootSettings {
    private const val PREFERENCES = "startup"
    private const val ENABLED = "start_on_boot"

    fun enabled(context: Context): Boolean =
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getBoolean(ENABLED, true)

    fun shouldPrepare(context: Context, action: String?): Boolean =
        action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            (action == Intent.ACTION_BOOT_COMPLETED && enabled(context))

    /** 起動時の受信だけを切り替え、明示要求とモジュール更新の受信は維持する。 */
    fun syncReceiver(context: Context, enabled: Boolean = enabled(context)) {
        val component = ComponentName(context, BootReceiver::class.java)
        val state =
            if (enabled) PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
            else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        val manager = context.packageManager
        if (manager.getComponentEnabledSetting(component) != state) {
            manager.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
        }
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        syncReceiver(context, enabled)
        context
            .getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(ENABLED, enabled)
            .apply()
    }
}
