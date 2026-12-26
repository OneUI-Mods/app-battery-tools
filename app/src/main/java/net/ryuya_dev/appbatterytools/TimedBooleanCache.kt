package net.ryuya_dev.appbatterytools

/** 成功した判定だけを保存し、同時に期限切れを検出した呼び出しでも再取得を一度にまとめる。 */
internal class TimedBooleanCache(private val ttlMs: Long = 60_000L) {
    private var cachedAt = 0L
    private var cached: Boolean? = null

    @Synchronized
    fun getOrCompute(nowMs: Long, onHit: () -> Unit, compute: () -> Boolean): Boolean {
        val value = cached
        if (value != null && nowMs >= cachedAt && nowMs - cachedAt in 0 until ttlMs) {
            onHit()
            return value
        }
        val result = compute()
        cached = result
        cachedAt = nowMs
        return result
    }
}
