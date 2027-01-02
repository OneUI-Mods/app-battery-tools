package net.ryuya_dev.appbatterytools

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import java.util.concurrent.atomic.AtomicBoolean

/** アプリ側で API 102 に接続する。フックの設定と適用範囲は既存の経路で管理する。 */
object FrameworkServiceConnection {
    private const val TAG = "OneUIModsBinder"
    private val registered = AtomicBoolean()
    private val worker by lazy {
        BackgroundExecutors.serial("XposedServiceMetadata", daemon = true, idleMillis = 1_000)
    }
    // 接続と確認済み世代の反映は同じ直列ワーカーで処理する。
    private var connected: XposedService? = null
    private var approvals: SharedPreferences? = null

    internal fun publishApproval(previous: String?, token: String?) {
        worker.execute {
            runCatching {
                val editor = approvals?.edit() ?: return@execute
                if (previous != null) editor.remove(previous)
                if (token != null) editor.putBoolean(token, true)
                editor.apply()
            }
                .onFailure { Log.w(TAG, "起動前の検査結果を共有できませんでした", it) }
        }
    }

    private fun syncApprovals(context: Context, service: XposedService) {
        connected = service
        approvals = null
        val group = ProtectedAppDetector.CHECKED_APKS
        val remote = service.getRemotePreferences(group)
        // ホストからほかの導入済みパッケージ名を読み取れないよう、ハッシュだけを共有する。
        val stored =
            context
                .getSharedPreferences(group, Context.MODE_PRIVATE)
                .all
                .values
                .filterIsInstance<String>()
                .toSet()
        val current = remote.all.keys
        if (stored != current) {
            val editor = remote.edit()
            for (token in current - stored) editor.remove(token)
            for (token in stored - current) editor.putBoolean(token, true)
            editor.apply()
        }
        approvals = remote
    }

    fun register(context: Context) {
        if (!registered.compareAndSet(false, true)) return
        val applicationId = context.packageName
        XposedServiceHelper.registerListener(
            object : XposedServiceHelper.OnServiceListener {
                override fun onServiceBind(service: XposedService) {
                    // Vector のプロバイダー呼び出し中に通知される場合があるため、すぐに制御を返す。
                    // デーモンへの応答を遅らせないよう、メタデータは別スレッドで取得する。
                    worker.execute {
                        try {
                            val api = service.apiVersion
                            val framework = service.frameworkName
                            val version = service.frameworkVersionCode
                            Log.i(
                                TAG,
                                "CONNECTED $applicationId api=$api framework=$framework version=$version",
                            )
                        } catch (error: RuntimeException) {
                            Log.w(TAG, "METADATA_UNAVAILABLE $applicationId", error)
                        }
                        // リモート設定が使えない環境ではアプリ生成後にプロバイダーで確認する。
                        runCatching { syncApprovals(context, service) }
                            .onFailure { Log.w(TAG, "起動前の検査結果を同期できませんでした", it) }
                    }
                }

                override fun onServiceDied(service: XposedService) {
                    worker.execute {
                        if (connected === service) {
                            connected = null
                            approvals = null
                        }
                    }
                    Log.w(TAG, "DISCONNECTED $applicationId")
                }
            },
        )
    }
}
