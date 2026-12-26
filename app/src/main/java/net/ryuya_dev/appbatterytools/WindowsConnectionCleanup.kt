package net.ryuya_dev.appbatterytools

import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.concurrent.CompletableFuture

/** 通常版の接続サービスだけを扱う。採用されたハンドルと接続中のクライアントを保護する。 */
internal class WindowsConnectionCleanup(
    private val cleanup: WindowsNanoLifecycleCleanup,
    private val client: Field,
    method: (String) -> Method,
    field: (String) -> Field,
    private val failed: (Throwable) -> Unit,
    private val changed: () -> Unit,
) {
    private val register = method("nano_register")
    private val options = field("nano_options")
    private val id = method("nano_id")
    private val winner = method("nano_winner")
    private val connected = method("nano_connected")
    private val stop = method("nano_stop")
    private val serverAdapter = field("nano_server")
    private val clientAdapter = field("nano_client")
    private val handleClose = method("nano_handle_close")
    private val disconnect = method("nano_disconnect")
    private val serverConnect = field("server_connect_field")
    private val opened = method("opened_future")
    private val data = method("result_data")
    private val stopped = WeakIdentitySet()
    private val released = WeakIdentitySet()

    private class PendingStop(val instance: Any, val server: Any, val opened: CompletableFuture<*>)

    private val stopping = ThreadLocal<PendingStop>()

    fun install(module: BatteryHookSession) {
        module.hook(stop).intercept { chain ->
            chain.thisObject?.let { stopped.add(it) }
            chain.proceed()
        }
        module.hook(register).intercept { chain ->
            val owner = chain.thisObject ?: return@intercept chain.proceed()
            val trace = chain.args[1] ?: return@intercept chain.proceed()
            registering(owner, trace) { chain.proceed() }
        }
        module.hook(connected).intercept { chain ->
            val result = chain.proceed()
            val args = chain.args
            if (args.all { it != null }) afterConnected(args[0]!!, args[1]!!, args[2]!!, args[3]!!)
            result
        }
    }

    /** ホストの処理中にロックを保持せず、同じ ID の入れ替えだけを確認する。 */
    fun registering(owner: Any, trace: Any, original: () -> Any?): Any? {
        val map = options.get(owner) as? Map<*, *> ?: return original()
        val before = HashMap(map)
        val replacement = original() ?: return null
        try {
            val key = id.invoke(replacement)
            val current = map[key]
            val old = before[key]
            if (old != null && old !== replacement && old !== current) {
                displaced(owner, map, key, old, trace)
            }
            // 並行した登録が今回の戻り値まで上書きしていた場合も拾う。
            if (current != null && current !== replacement) {
                displaced(owner, map, key, replacement, trace)
            }
        } catch (error: Exception) {
            failed(error)
        }
        return replacement
    }

    private fun displaced(owner: Any, map: Map<*, *>, key: Any?, instance: Any, trace: Any) {
        cleanup.submit {
            if (map[key] === instance) return@submit
            val handle = clientAdapter.get(instance)
            if (handle != null) {
                releaseLoser(owner, instance, trace, handle)
                return@submit
            }
            val server = serverAdapter.get(instance) ?: return@submit
            val future = opened.invoke(server) as CompletableFuture<*>
            // OnOpened からクライアントの構築を終えるまでの間は、接続先の決定を待つ。
            val pending = PendingStop(instance, checkNotNull(serverConnect.get(server)), future)
            if (hasClient(future) || !stopped.add(instance)) return@submit
            stopping.set(pending)
            try {
                stop.invoke(instance, trace)
                // 接続が先着して終了を見送った場合は、選出結果が出てから改めて判定する。
                if (hasClient(future)) stopped.remove(instance) else changed()
            } finally {
                stopping.remove()
            }
        }
    }

    private fun hasClient(future: CompletableFuture<*>): Boolean {
        if (!future.isDone) return false
        if (future.isCompletedExceptionally) return true
        val result = future.getNow(null) ?: return true
        return data.invoke(result) != null
    }

    // 停止直前の確認後に OnOpened が先着する場合がある。ホストの OnClosed が同じ
    // Future の完了を試みた直後に再確認し、採用され得るサーバーとクライアントを守る。
    fun protectServer(handle: Any): Boolean {
        val pending = stopping.get() ?: return false
        return handle === pending.server && hasClient(pending.opened)
    }

    fun protectedDisconnect(adapter: Any): Any? {
        val pending = stopping.get() ?: return null
        if (clientAdapter.get(pending.instance) !== adapter || !hasClient(pending.opened))
            return null
        return disconnect.invoke(adapter)
    }

    fun afterConnected(owner: Any, instance: Any, trace: Any, handle: Any) {
        // ホストの選出後に判定することで、同時に接続した二候補の勝者も保護する。
        cleanup.submit { releaseLoser(owner, instance, trace, handle) }
    }

    private fun releaseLoser(owner: Any, instance: Any, trace: Any, handle: Any) {
        val future = winner.invoke(owner) as CompletableFuture<*>
        if (!future.isDone || future.isCompletedExceptionally) return
        val selected = future.getNow(null) ?: return
        if (
            selected === handle ||
                !client.declaringClass.isInstance(selected) ||
                !client.declaringClass.isInstance(handle) ||
                client.get(selected) === client.get(handle)
        )
            return
        val attached = clientAdapter.get(instance)
        if (attached != null && attached !== handle) return
        if (!released.add(handle)) return
        // この版の stopServerAsync は装着済みハンドルの closeAsync まで実行する。
        // 先に旧候補の停止が済んだ後で届いたハンドルは、それ自身を閉じる。
        val shouldStop = stopped.add(instance)
        if (shouldStop) stop.invoke(instance, trace)
        if (!shouldStop || attached == null) handleClose.invoke(handle)
        changed()
    }
}
