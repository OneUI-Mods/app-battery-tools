package net.ryuya_dev.appbatterytools

import java.util.concurrent.atomic.AtomicInteger

/** 明示終了と切断通知が競合しても、一つのネイティブ資源を一度だけ閉じる。 */
internal class WindowsNanoLifecycleCleanup(
    private val failed: (Throwable) -> Unit,
    private val changed: () -> Unit,
) {
    private val worker =
        BackgroundExecutors.serial("WindowsNanoClose", daemon = true, idleMillis = 2_000)
    private val pending = AtomicInteger()
    private val closed = WeakIdentitySet()
    private val explicitServer = ThreadLocal<Boolean>()
    private val explicitHandle = ThreadLocal<Any>()
    private val notifying = ThreadLocal<Boolean>()

    fun idle() = pending.get() == 0

    fun retire() = worker.shutdown()

    fun submit(task: () -> Unit) {
        pending.incrementAndGet()
        try {
            worker.execute {
                try {
                    task()
                } catch (error: Throwable) {
                    failed(error)
                } finally {
                    pending.decrementAndGet()
                }
            }
        } catch (error: Exception) {
            pending.decrementAndGet()
            failed(error)
        }
    }

    fun closeLater(handle: Any, close: (Any) -> Unit): Boolean {
        if (!closed.add(handle)) return false
        submit {
            close(handle)
            changed()
        }
        return true
    }

    /** closeAsync は既に CLOSED なら何もしないので、入口では解放済みにしない。 */
    fun <T> explicit(handle: Any, server: Boolean, original: () -> T): T {
        val previousHandle = explicitHandle.get()
        val previousServer = explicitServer.get()
        explicitHandle.set(handle)
        explicitServer.set(server)
        try {
            return original()
        } finally {
            explicitHandle.set(previousHandle)
            explicitServer.set(previousServer)
        }
    }

    fun <T> onClosed(handle: Any, close: (Any) -> Unit, original: () -> T): T {
        val previous = notifying.get()
        notifying.set(true)
        try {
            return original()
        } finally {
            notifying.set(previous)
            // サーバーの close 自身が同じハンドルの OnClosed を呼んだ直後に Close する。
            if (explicitServer.get() != true || explicitHandle.get() !== handle) {
                closeLater(handle, close)
            }
        }
    }

    /** 同じ JNI を使う別機能には介入しない。通知から再入した明示終了もワーカーに移す。 */
    fun nativeClose(handle: Any, close: (Any) -> Unit, original: () -> Any?): Any? {
        if (explicitHandle.get() !== handle) return original()
        if (notifying.get() == true) {
            closeLater(handle, close)
            return null
        }
        return if (closed.add(handle)) original() else null
    }
}
