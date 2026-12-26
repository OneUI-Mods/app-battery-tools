package net.ryuya_dev.appbatterytools

import java.lang.ref.PhantomReference
import java.lang.ref.ReferenceQueue
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicInteger

/** 明示終了と切断通知が競合しても、一つのネイティブ資源を一度だけ閉じる。 */
internal class WindowsNanoLifecycleCleanup(
    private val failed: (Throwable) -> Unit,
    private val changed: () -> Unit,
    private val serverClose: (Any) -> Unit,
    private val serverFinalize: ((Any) -> Unit)? = null,
    private val clientFinalize: ((Any) -> Unit)? = null,
) {
    private val worker =
        BackgroundExecutors.serial("WindowsNanoClose", daemon = true, idleMillis = 2_000)
    private val pending = AtomicInteger()
    private val closed = WeakIdentitySet()
    private val nativeClosing = WeakIdentitySet()
    private val finalized = WeakIdentitySet()
    private val collected = ReferenceQueue<Any>()
    private val gcGuards = HashSet<PhantomReference<Any>>()
    private val servers = WeakIdentityMap<WeakReference<Any>>()
    private val explicitServer = ThreadLocal<Boolean>()
    private val explicitHandle = ThreadLocal<Any>()
    private val notifying = ThreadLocal<Boolean>()
    private val workerClosing = ThreadLocal<Any>()
    private val workerFinalizing = ThreadLocal<Any>()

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
        closeLater(server, serverClose, serverFinalize)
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

    // 受け渡しに失敗したクライアントには OnClosed が届かないことがある。
    fun closeLateClient(handle: Any, close: (Any) -> Unit) =
        closeLater(handle, close, clientFinalize)

    @Synchronized
    fun closeLater(
        handle: Any,
        close: (Any) -> Unit,
        finalize: ((Any) -> Unit)? = null,
    ): Boolean {
        if (!closed.add(handle)) return false
        submit {
            workerClosing.set(handle)
            try {
                close(handle)
            } finally {
                workerClosing.remove()
            }
            try {
                finalizeOnWorker(handle, finalize)
            } finally {
                releaseServer(handle)
                changed()
            }
        }
        return true
    }

    /** Close だけでは JNI の参照が残る。通知元のスレッドでネイティブの終了を待たない。 */
    @Synchronized
    fun finalizeLater(handle: Any, finalize: ((Any) -> Unit)?): Boolean {
        if (finalize == null || !finalized.add(handle)) return false
        submit {
            runFinalize(handle, finalize)
            changed()
        }
        return true
    }

    private fun finalizeOnWorker(handle: Any, finalize: ((Any) -> Unit)?) {
        if (finalize == null || !finalized.add(handle)) return
        runFinalize(handle, finalize)
    }

    private fun runFinalize(handle: Any, finalize: (Any) -> Unit) {
        workerFinalizing.set(handle)
        try {
            finalize(handle)
            rememberForGc(handle)
        } finally {
            workerFinalizing.remove()
        }
    }

    // GC は FinalizerDaemon が呼び出す前に弱参照を消す。実体を保持せず、その時点でも
    // 同一性を照合できるファントム参照を残し、回収済みのものは次の解放時に取り除く。
    @Synchronized
    private fun rememberForGc(handle: Any) {
        while (true) gcGuards.remove(collected.poll() ?: break)
        gcGuards.add(PhantomReference(handle, collected))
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

    fun <T> onClosed(
        handle: Any,
        close: (Any) -> Unit,
        finalize: ((Any) -> Unit)? = null,
        original: () -> T,
    ): T {
        val previous = notifying.get()
        notifying.set(true)
        try {
            return original()
        } finally {
            notifying.set(previous)
            // サーバーの close 自身が同じハンドルの OnClosed を呼んだ直後に Close する。
            if (explicitServer.get() != true || explicitHandle.get() !== handle) {
                val scheduled = closeLater(handle, close, finalize)
                // アダプターを経由しない Close や別スレッドからの通知では、明示終了の
                // スレッドローカルを参照できない。実行中の Close が戻るまで解放を任せる。
                if (!scheduled && explicitHandle.get() !== handle && handle !in nativeClosing) {
                    finalizeLater(handle, finalize)
                    releaseServer(handle)
                }
            }
        }
    }

    /** 同じ JNI を使う別機能には介入しない。通知から再入した明示終了もワーカーに移す。 */
    fun nativeClose(
        handle: Any,
        close: (Any) -> Unit,
        finalize: ((Any) -> Unit)? = null,
        original: () -> Any?,
    ): Any? {
        // ワーカーが予約済みの Close を実行するときだけ、一度限りで JNI へ通す。
        if (workerClosing.get() === handle) {
            workerClosing.remove()
            return original()
        }
        if (explicitHandle.get() !== handle && handle !in servers)
            return if (handle in closed) null else original()
        if (notifying.get() == true) {
            closeLater(handle, close, finalize)
            return null
        }
        synchronized(this) {
            if (!closed.add(handle)) return null
            nativeClosing.add(handle)
        }
        val result =
            try {
                original()
            } finally {
                nativeClosing.remove(handle)
            }
        finalizeLater(handle, finalize)
        releaseServer(handle)
        return result
    }

    /** ワーカーからの呼び出しは一度だけ通し、管理外のハンドルには介入しない。 */
    fun nativeFinalize(handle: Any, original: () -> Any?): Any? {
        if (workerFinalizing.get() === handle) {
            workerFinalizing.remove()
            return original()
        }
        if (handle in finalized) return null
        if (synchronized(this) { gcGuards.any { it.refersTo(handle) } }) return null
        return original()
    }
}
