package net.ryuya_dev.appbatterytools

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** 起動理由に応じて準備する。明示要求では送信元と同じ UID の対象にだけ許可する。 */
open class ConfigurationAccessReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        val request = action == ConfigurationAccess.REQUEST
        if (!request && !BootSettings.shouldPrepare(context, intent.action)) return
        val uid = sentFromUid
        val pending = goAsync()
        ConfigurationAccess.worker.execute {
            try {
                if (request) {
                    context.packageManager
                        .getPackagesForUid(uid)
                        .orEmpty()
                        .mapNotNull(Targets::find)
                        .forEach {
                            // 明示要求でも保護機構と署名の確認を経てから許可する。
                            context.contentResolver.call(
                                ModuleProvider.URI,
                                "prepare",
                                it.packageName,
                                null,
                            )
                        }
                } else {
                    if (action == Intent.ACTION_MY_PACKAGE_REPLACED)
                        BootSettings.syncReceiver(context)
                    context.contentResolver.call(ModuleProvider.URI, "prepare", null, null)
                }
            } catch (error: Throwable) {
                android.util.Log.w("AppBatteryTools", "設定の準備に失敗しました", error)
            } finally {
                pending.finish()
            }
        }
    }
}

/** 自動起動を無効にしたとき、端末の起動通知だけでプロセスが生成されるのを防ぐ。 */
class BootReceiver : ConfigurationAccessReceiver()
