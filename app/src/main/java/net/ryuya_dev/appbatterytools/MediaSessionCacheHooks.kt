package net.ryuya_dev.appbatterytools

import android.app.Application
import android.content.ComponentName
import android.media.AudioManager
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.MediaSessionManager.OnActiveSessionsChangedListener
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.WeakHashMap

internal object MediaSessionCachePolicy {
    fun ttlMs(interactive: Boolean, playing: Boolean): Long =
        when {
            !interactive -> 60_000L
            playing -> 2_000L
            else -> 15_000L
        }

    /** 取得中に届いた変更通知は古い世代を切り離す。例外や取得元の可変リストは保存しない。 */
    class Cache<K, V> {
        private class Entry<V> {
            var time = 0L
            var values: List<V>? = null
        }

        @Volatile private var entries = BoundedMemo<K, Entry<V>>(8)

        fun invalidate() {
            entries = BoundedMemo(8)
        }

        fun read(
            key: K,
            now: Long,
            ttl: () -> Long,
            hit: () -> Unit,
            fetch: () -> List<V>,
        ): List<V> {
            val entry = entries.getOrCompute(key) { Entry() }
            synchronized(entry) {
                val cached = entry.values
                val age = now - entry.time
                // 最短の有効期間内は画面や再生状態の問い合わせも不要。
                if (cached != null && age >= 0 && (age < ttlMs(true, true) || age < ttl())) {
                    hit()
                    return ArrayList(cached)
                }
                entry.values = null
                val result = fetch()
                entry.values = ArrayList(result)
                entry.time = now
                return result
            }
        }
    }
}

internal class MediaSessionCacheHooks(
    private val module: BatteryHookSession,
    app: Application,
    private val interactive: () -> Boolean,
    private val changed: () -> Unit,
) {
    private val manager = runCatching {
        app.getSystemService(MediaSessionManager::class.java)
    }
        .getOrNull()
    private val audio = runCatching { app.getSystemService(AudioManager::class.java) }.getOrNull()
    private val owners = WeakHashMap<MediaSessionManager, Any>()
    private val cache = MediaSessionCachePolicy.Cache<Pair<Any, ComponentName?>, MediaController>()
    private val observer = OnActiveSessionsChangedListener { cache.invalidate() }
    private val listeners = WeakIdentitySet()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var observing = false

    fun install() {
        val type = MediaSessionManager::class.java
        module.onRetire {
            stopObserving()
            main.removeCallbacksAndMessages(null)
        }
        for (method in type.declaredMethods) {
            val add = method.name == "addOnActiveSessionsChangedListener"
            if (!add && method.name != "removeOnActiveSessionsChangedListener") continue
            val listenerIndex =
                method.parameterTypes.indexOf(OnActiveSessionsChangedListener::class.java)
            if (listenerIndex < 0) continue
            val componentIndex = method.parameterTypes.indexOf(ComponentName::class.java)
            module.hook(method).interceptUntilRetirement { chain ->
                val listener = chain.args[listenerIndex]
                if (listener == null || listener === observer)
                    return@interceptUntilRetirement chain.proceed()
                // ホストのコールバックが一覧を再取得する前に無効化通知を受け取れるよう先に登録する。
                if (add && !observing)
                    observe(chain.args.getOrNull(componentIndex) as? ComponentName)
                val result =
                    try {
                        chain.proceed()
                    } catch (error: Throwable) {
                        if (add && listeners.isEmpty()) stopObserving()
                        throw error
                    }
                if (add) {
                    if (listeners.add(listener)) cache.invalidate()
                } else {
                    listeners.remove(listener)
                    cache.invalidate()
                    if (listeners.isEmpty()) stopObserving()
                }
                result
            }
        }
        module
            .hook(type.getMethod("getActiveSessions", ComponentName::class.java))
            .interceptUntilRetirement { chain ->
                // サービスが取得した別インスタンスも扱い、コンテキスト間で結果を混ぜない。
                val owner = chain.thisObject as MediaSessionManager
                val token = synchronized(owners) { owners.getOrPut(owner) { Any() } }
                val key = chain.args[0] as? ComponentName
                // 再読み込み前にホストが登録済みの場合も、最初の取得から監視を再開する。
                if (!observing && !observe(key)) return@interceptUntilRetirement chain.proceed()
                cache.read(token to key, SystemClock.elapsedRealtime(), ::ttl, changed) {
                    @Suppress("UNCHECKED_CAST") (chain.proceed() as List<MediaController>)
                }
            }
    }

    private fun ttl(): Long {
        val screenOn = interactive()
        val playing = screenOn && runCatching { audio?.isMusicActive }.getOrNull() != false
        return MediaSessionCachePolicy.ttlMs(screenOn, playing)
    }

    /** ホストのリスナーや実行先を置き換えず、同じ通知を標準 API で一度だけ購読する。 */
    @Synchronized
    private fun observe(key: ComponentName?): Boolean {
        if (observing) return true
        val owner = manager ?: return false
        observing =
            runCatching {
                owner.addOnActiveSessionsChangedListener(observer, key, main)
            }
                .isSuccess
        return observing
    }

    @Synchronized
    private fun stopObserving() {
        if (observing) {
            observing =
                runCatching { manager?.removeOnActiveSessionsChangedListener(observer) }.isFailure
        }
        cache.invalidate()
    }
}
