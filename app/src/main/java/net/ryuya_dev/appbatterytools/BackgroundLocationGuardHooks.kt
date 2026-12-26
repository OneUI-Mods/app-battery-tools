package net.ryuya_dev.appbatterytools

import android.location.Location
import android.location.LocationManager
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException
import java.util.function.Consumer

/** 完全にバックグラウンドへ移行した後の新規要求だけを抑止する。 */
internal object BackgroundLocationGuardPolicy {
    const val CURRENT = "getCurrentLocation"
    val methods = setOf("requestLocationUpdates", "requestSingleUpdate", CURRENT)

    fun shouldSuppress(method: String, startedActivities: Int) =
        startedActivities == 0 && method in methods

    /** 待ち側へ取得不能を通知する。実行先が既に終了していても要求を再発行しない。 */
    fun <T> unavailable(executor: Executor, consumer: Consumer<T?>) {
        val complete = Runnable {
            try {
                consumer.accept(null)
            } catch (_: RuntimeException) {
                // 終了した呼び出し元に同じ結果を再配信しない。
            }
        }
        try {
            executor.execute(complete)
        } catch (_: RejectedExecutionException) {
            complete.run()
        }
    }
}

internal class BackgroundLocationGuardHooks(
    private val module: BatteryHookSession,
    private val startedActivities: () -> Int,
    private val changed: () -> Unit,
) {
    fun install() {
        for (method in LocationManager::class.java.declaredMethods) {
            if (
                method.name !in BackgroundLocationGuardPolicy.methods ||
                    method.returnType != Void.TYPE
            )
                continue
            val executorIndex = method.parameterTypes.indexOf(Executor::class.java)
            val consumerIndex = method.parameterTypes.indexOf(Consumer::class.java)
            module.hook(method).interceptUntilRetirement { chain ->
                if (
                    !BackgroundLocationGuardPolicy.shouldSuppress(method.name, startedActivities())
                ) {
                    return@interceptUntilRetirement chain.proceed()
                }
                if (method.name == BackgroundLocationGuardPolicy.CURRENT) {
                    val executor = chain.args.getOrNull(executorIndex) as? Executor
                    @Suppress("UNCHECKED_CAST")
                    val consumer = chain.args.getOrNull(consumerIndex) as? Consumer<Location?>
                    if (executor == null || consumer == null)
                        return@interceptUntilRetirement chain.proceed()
                    BackgroundLocationGuardPolicy.unavailable(executor, consumer)
                }
                changed()
                null
            }
        }
    }
}
