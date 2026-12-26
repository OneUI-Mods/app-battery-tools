package net.ryuya_dev.appbatterytools

/** 外部ストレージ全体の単独スキャンだけを対象に、前回許可した時刻から間隔を測る。 */
internal class MediaRescanThrottlePolicy(private val minIntervalMs: Long = 1_800_000L) {
    private var lastScan: Long? = null

    @Synchronized
    fun shouldThrottle(paths: Array<out String?>, rootPath: String, nowMs: Long): Boolean {
        val path = paths.singleOrNull()?.trimEnd('/') ?: return false
        if (path.isEmpty() || (path != "/storage/emulated/0" && path != rootPath.trimEnd('/')))
            return false

        val last = lastScan
        if (last != null && nowMs >= last && nowMs - last in 0 until minIntervalMs) return true
        lastScan = nowMs
        return false
    }
}
