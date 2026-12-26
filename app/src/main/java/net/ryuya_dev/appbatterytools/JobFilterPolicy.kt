package net.ryuya_dev.appbatterytools

internal object JobFilterPolicy {
    sealed interface Decision

    object Block : Decision

    object Allow : Decision

    data class Defer(
        val service: String,
        val minIntervalMs: Long,
        val backgroundOnly: Boolean = false,
    ) : Decision

    data class Rules(
        val blockedServices: Set<String>,
        val blockReports: Boolean = false,
        val defer: Defer? = null,
        val blockedTraceTags: Set<String> = emptySet(),
    ) {
        fun classify(service: String, traceTag: String? = null): Decision {
            val name = service.substringAfterLast('.')
            if (name in blockedServices || (blockReports && ".bgreports." in service)) return Block
            // 同じサービス内でも、指定したワーカーは再予約の間隔制限より優先して停止する。
            if (traceTag != null && traceTag in blockedTraceTags) return Block
            if (defer != null && (defer.service == service || defer.service == name)) return defer
            return Allow
        }
    }

    data class Key(val namespace: String?, val service: String, val id: Int)

    /** 成功した予約だけを基準にし、スキップが続いても期限を延ばさない。 */
    class History {
        private class Entry(var lastSuccess: Long? = null)

        private val entries = BoundedMemo<Key, Entry>(256)

        fun schedule(
            key: Key,
            rule: Defer,
            now: Long,
            interactive: Boolean,
            startedActivities: Int,
            success: Int,
            skipped: () -> Unit,
            original: () -> Int,
        ): Int {
            val entry = entries.getOrCompute(key) { Entry() }
            synchronized(entry) {
                val previous = entry.lastSuccess
                val restrict = !rule.backgroundOnly || !interactive || startedActivities == 0
                if (restrict && previous != null && now - previous in 0 until rule.minIntervalMs) {
                    skipped()
                    return success
                }
                val result = original()
                if (result == success) entry.lastSuccess = now
                return result
            }
        }
    }
}
