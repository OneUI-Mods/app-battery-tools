package net.ryuya_dev.appbatterytools

import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger

/** すべての対象で一つの直列ワーカーを共有し、公開状態と保存の可否を対象ごとに同期する。 */
internal class DiscoverySlot(
    private val worker: Executor,
    private val store: () -> GenerationStore,
    private val changed: () -> Unit,
) {
    private var resetGeneration = 0L
    private var clearing = false
    private var clearFailed = false
    private var generation: String? = null
    private var protection: Protection? = null
    private var pending = false
    private var result: GenerationStore.Result? = null
    val searches = AtomicInteger()

    /** 通知を受けた画面ではパッケージ情報の再照会も探索の再予約も行わない。 */
    @Synchronized
    fun snapshot(): GenerationStore.Result {
        protection?.let {
            return GenerationStore.Result(it.state)
        }
        return when {
            clearing || pending -> GenerationStore.Result("preparing")
            clearFailed -> GenerationStore.Result("failed")
            generation == null -> GenerationStore.Result("not_installed_or_untrusted")
            else -> result ?: GenerationStore.Result("preparing")
        }
    }

    @Synchronized
    fun reset(prepare: () -> Unit) {
        val expected = ++resetGeneration
        clearing = true
        pending = false
        result = null
        BackgroundExecutors.execute(worker, { publishFailure(expected, clearingCache = true) }) {
            if (synchronized(this) { expected != resetGeneration }) return@execute
            store().clear()
            synchronized(this) {
                if (expected != resetGeneration) return@execute
                clearFailed = false
                clearing = false
            }
            prepare()
            notifyChanged()
        }
    }

    @Synchronized
    fun prepare(
        key: String?,
        constantContract: Boolean = false,
        protection: Protection? = null,
        explore: () -> Map<String, String?>,
    ): GenerationStore.Result {
        if (generation != key || this.protection != protection) {
            // 同じキーに戻った場合にも途中の旧処理を識別する。
            if (!clearing) resetGeneration++
            generation = key
            this.protection = protection
            result = null
            pending = false
        }
        if (
            protection != null ||
                clearing ||
                clearFailed ||
                key == null ||
                pending ||
                result != null
        )
            return snapshot()
        // 固定の契約は世代ごとにメモリへ直接保存し、他アプリの探索待ちやファイル操作を避ける。
        if (constantContract) return GenerationStore.Result("ready", explore()).also { result = it }
        // attach 内からは確定済みのファイルだけを読み、探索と書き込みはワーカーに任せる。
        val cached = runCatching { store().readExisting(key) }.getOrNull()
        if (cached != null && !GenerationStore.isRetryable(cached)) {
            result = cached
            return cached
        }
        val expected = resetGeneration
        pending = true
        BackgroundExecutors.execute(worker, { publishFailure(expected, clearingCache = false) }) {
            if (synchronized(this) { expected != resetGeneration }) return@execute
            val resolved =
                store().readOrExploreIfCurrent(
                    key,
                    { save ->
                        synchronized(this) {
                            if (expected != resetGeneration) false
                            else {
                                save()
                                true
                            }
                        }
                    },
                ) {
                    searches.incrementAndGet()
                    explore()
                } ?: return@execute
            synchronized(this) {
                if (expected != resetGeneration) return@execute
                pending = false
                result = resolved
            }
            notifyChanged()
        }
        return snapshot()
    }

    private fun publishFailure(expected: Long, clearingCache: Boolean) {
        synchronized(this) {
            if (expected != resetGeneration) return
            clearing = false
            clearFailed = clearingCache
            pending = false
            result = GenerationStore.Result("failed")
        }
        notifyChanged()
    }

    private fun notifyChanged() {
        runCatching { changed() }
    }
}
