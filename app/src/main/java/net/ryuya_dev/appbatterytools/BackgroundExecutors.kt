package net.ryuya_dev.appbatterytools

import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** 直列処理の待ち行列を維持し、指定時間アイドルになったスレッドを解放する。 */
internal object BackgroundExecutors {
    /** 投入の拒否とワーカー上の失敗を同じ経路で処理し、未完了のまま残さない。 */
    fun execute(worker: Executor, failed: (Throwable) -> Unit, task: () -> Unit) {
        try {
            worker.execute { runCatching(task).onFailure(failed) }
        } catch (error: Exception) {
            failed(error)
        }
    }

    fun serial(
        name: String,
        daemon: Boolean = false,
        idleMillis: Long = 1_000,
    ): ThreadPoolExecutor =
        ThreadPoolExecutor(
                1,
                1,
                idleMillis,
                TimeUnit.MILLISECONDS,
                LinkedBlockingQueue<Runnable>(),
                { task -> Thread(task, name).apply { isDaemon = daemon } },
            )
            .apply { allowCoreThreadTimeOut(true) }
}
