package net.ryuya_dev.appbatterytools

/** キーごとに成功した結果だけを保存し、同時に届いた同じ問い合わせを一度にまとめる。 */
internal class TimedKeyedCache<K : Any, V : Any>(
    private val ttlMs: Long = 600_000L,
    private val maxEntries: Int = 64,
) {
    init {
        require(maxEntries > 0)
    }

    private class Entry<V>(val cachedAt: Long, val value: V) {
        fun isFresh(nowMs: Long, ttlMs: Long) =
            nowMs >= cachedAt && nowMs - cachedAt in 0 until ttlMs
    }

    private val entries = LinkedHashMap<K, Entry<V>>()

    @Synchronized
    fun getOrCompute(key: K, nowMs: Long, onHit: () -> Unit, compute: () -> V?): V? {
        val entry = entries[key]
        if (entry != null && entry.isFresh(nowMs, ttlMs)) {
            onHit()
            return entry.value
        }

        // 取得に失敗したときは既存の値も保存順も変えない。
        val result = compute() ?: return null
        entries.values.removeAll { !it.isFresh(nowMs, ttlMs) }
        if (entries.size >= maxEntries) entries.remove(entries.keys.first())
        entries[key] = Entry(nowMs, result)
        return result
    }
}
