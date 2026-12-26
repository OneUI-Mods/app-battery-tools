package net.ryuya_dev.appbatterytools

import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicInteger

/** 明示終了と切断通知が競合しても、一つのネイティブ資源を一度だけ閉じる。 */
internal class WindowsNanoLifecycleCleanup(
    private val failed: (Throwable) -> Unit,
    private val changed: () -> Unit,
    private val serverClose: (Any) -> Unit,
) {
    private val worker =
        BackgroundExecutors.serial("WindowsNanoClose", daemon = true, idleMillis = 2_000)
    private val pending = AtomicInteger()
    private val closed = WeakIdentitySet()
    private val servers = WeakIdentityMap<WeakReference<Any>>()
    private val explicitServer = ThreadLocal<Boolean>()
    private val explicitHandle = ThreadLocal<Any>()
    private val notifying = ThreadLocal<Boolean>()
    private val workerClosing = ThreadLocal<Any>()

    // 接続中に世代を交代すると、対応する OnOpened を新しい世代から参照できない。
    fun idle() = pending.get() == 0 && !servers.anyValue { it.get() != null }

    @Synchronized
    fun associateServer(client: Any, server: Any) {
        if (client in closed || server in closed) return
        servers.putIfAbsent(client, WeakReference(server))
    }

    @Synchronized
    private fun releaseServer(client: Any) {
        val server = servers.remove(client)?.get() ?: return
        // 同じサーバーに遅着した別クライアントの切断で、使用中の接続を閉じない。
        if (servers.anyValue { it.get() === server }) return
        closeLater(server, serverClose)
    }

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
            workerClosing.set(handle)
            try {
                close(handle)
            } finally {
                workerClosing.remove()
            }
            // 遅着したクライアントなど、終了通知のない場合も実際の終了後に解放する。
            releaseServer(handle)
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
                // JNI の明示終了と競合していても、切断通知だけでサーバーの解放を確定できる。
                releaseServer(handle)
            }
        }
    }

    /** 同じ JNI を使う別機能には介入しない。通知から再入した明示終了もワーカーに移す。 */
    fun nativeClose(handle: Any, close: (Any) -> Unit, original: () -> Any?): Any? {
        // ワーカーが予約済みの Close を実行するときだけ、一度限りで JNI へ通す。
        if (workerClosing.get() === handle) {
            workerClosing.remove()
            return original()
        }
        if (explicitHandle.get() !== handle && handle !in servers)
            return if (handle in closed) null else original()
        if (notifying.get() == true) {
            closeLater(handle, close)
            return null
        }
        if (!closed.add(handle)) return null
        val result = original()
        releaseServer(handle)
        return result
    }
}
