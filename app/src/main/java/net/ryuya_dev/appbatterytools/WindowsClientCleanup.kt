package net.ryuya_dev.appbatterytools

import java.lang.reflect.Method
import java.util.concurrent.CompletableFuture

/** 引き渡し完了後に引き取り手がいないことを確認した受信クライアントだけを閉じる。 */
internal class WindowsClientCleanup(
    private val futureGetter: Method,
    private val dataGetter: Method,
    private val close: Method,
    private val lifecycle: WindowsNanoLifecycleCleanup? = null,
) {
    private val closed = WeakIdentitySet()

    fun afterOpened(adapter: Any, client: Any): Boolean {
        val future = futureGetter.invoke(adapter) as CompletableFuture<*>
        if (!future.isDone || future.isCompletedExceptionally || future.isCancelled) return false
        val result = future.getNow(null) ?: return false
        if (!LateClientPolicy.shouldClose(true, false, dataGetter.invoke(result), client))
            return false
        if (lifecycle != null) return lifecycle.closeLateClient(client) { close.invoke(it) }
        if (!closed.add(client)) return false
        close.invoke(client)
        return true
    }
}
