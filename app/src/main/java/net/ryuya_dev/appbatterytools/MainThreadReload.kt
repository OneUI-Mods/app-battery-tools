package net.ryuya_dev.appbatterytools

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** 退役は開始前に限って取り消せる。新世代は待ち時間を超えても同じ予約を一度だけ実行する。 */
internal object MainThreadReload {
    private const val TIMEOUT_MS = 750L

    fun retire(main: Handler, action: () -> Boolean): Boolean =
        if (Looper.myLooper() === main.looper) action()
        else dispatch(main::post, cancelOnTimeout = true, action = action)

    fun install(main: Handler, current: () -> Boolean, action: () -> Unit): Boolean {
        if (Looper.myLooper() !== main.looper) return postInstall(main::post, current, action)
        if (current()) action()
        return true
    }

    internal fun postInstall(
        post: (Runnable) -> Boolean,
        current: () -> Boolean,
        action: () -> Unit,
    ): Boolean =
        dispatch(post, cancelOnTimeout = false) {
            if (current()) action()
            true
        }

    internal fun dispatch(
        post: (Runnable) -> Boolean,
        cancelOnTimeout: Boolean,
        timeoutMs: Long = TIMEOUT_MS,
        action: () -> Boolean,
    ): Boolean {
        val waiting = AtomicBoolean(true)
        val complete = CountDownLatch(1)
        var result = false
        var failure: Throwable? = null
        val task = Runnable {
            if (!waiting.compareAndSet(true, false)) return@Runnable
            try {
                result = action()
            } catch (error: Throwable) {
                failure = error
            } finally {
                complete.countDown()
            }
        }
        if (!post(task)) return false
        var interrupted = false
        try {
            val completed =
                try {
                    complete.await(timeoutMs, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    interrupted = true
                    false
                }
            if (!completed) {
                if (!cancelOnTimeout) return true
                if (waiting.compareAndSet(true, false)) return false
                // 退役開始後は必ず結果を返し、停止済みの世代が稼働中と判定されるのを防ぐ。
                while (complete.count != 0L) {
                    try {
                        complete.await()
                    } catch (_: InterruptedException) {
                        interrupted = true
                    }
                }
            }
            failure?.let { throw it }
            return result
        } finally {
            if (interrupted) Thread.currentThread().interrupt()
        }
    }
}
