package net.ryuya_dev.appbatterytools.startup

import android.content.Context
import android.util.Log
import dev.ryuya.xposedkit.CancelHandle
import dev.ryuya.xposedkit.UnlockGate

/** 初回ロック解除まで設定の読み取りを待ち、退役時に待機を取り消す。 */
internal class FirstUnlockGate {
    private var waiting: CancelHandle? = null
    @Volatile private var cancelled = false

    fun run(context: Context, ready: () -> Unit) {
        synchronized(this) { if (cancelled) return }
        val host = context.applicationContext ?: context
        if (UnlockGate.isUnlocked(host)) {
            val old = synchronized(this) { waiting.also { waiting = null } }
            old?.cancel()
            if (!cancelled) ready()
            return
        }
        synchronized(this) {
            if (cancelled || waiting != null) return
            // 登録中にロックが解除され、ハンドルが返る前に通知される場合もある。
            waiting = CancelHandle.NO_OP
        }
        // UnlockGate とのロック順序の逆転を避け、登録・取り消し・初期化はロック外で行う。
        val registration =
            try {
                UnlockGate.whenUnlocked(host) {
                    val shouldRun =
                        synchronized(this) {
                            val pending = !cancelled && waiting != null
                            if (pending) waiting = null
                            pending
                        }
                    if (shouldRun) {
                        // ブロードキャスト経由の例外がホストまで伝わらないようにする。
                        try {
                            ready()
                        } catch (error: Throwable) {
                            Log.e("FirstUnlockGate", "ロック解除後の初期化に失敗しました", error)
                        }
                    }
                }
            } catch (error: Throwable) {
                synchronized(this) { if (waiting === CancelHandle.NO_OP) waiting = null }
                throw error
            }
        val shouldCancel =
            synchronized(this) {
                if (!cancelled && waiting === CancelHandle.NO_OP) {
                    waiting = registration
                    false
                } else true
            }
        if (shouldCancel) registration.cancel()
    }

    fun cancel() {
        val old =
            synchronized(this) {
                cancelled = true
                waiting.also { waiting = null }
            }
        old?.cancel()
    }
}
