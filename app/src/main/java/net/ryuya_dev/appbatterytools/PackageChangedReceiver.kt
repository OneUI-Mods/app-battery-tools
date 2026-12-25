package net.ryuya_dev.appbatterytools

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter

/** プロセス生存中の更新だけを監視する。停止中の変更は次回の設定取得で検出する。 */
internal class PackageChangedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // 更新に伴う削除と追加は最後の置換通知にまとめる。
        if (
            intent.action != Intent.ACTION_PACKAGE_REPLACED &&
                intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
        )
            return
        val name = intent.data?.schemeSpecificPart ?: return
        if (Targets.find(name) == null) return
        val pending = goAsync()
        ConfigurationAccess.worker.execute {
            try {
                context.contentResolver.call(ModuleProvider.URI, "prepare", name, null)
            } catch (error: Throwable) {
                android.util.Log.w("AppBatteryTools", "対象アプリの更新確認に失敗しました", error)
            } finally {
                pending.finish()
            }
        }
    }

    fun register(context: Context) {
        val filter =
            IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_REPLACED)
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addDataScheme("package")
            }
        context.registerReceiver(this, filter, Context.RECEIVER_NOT_EXPORTED)
    }
}
