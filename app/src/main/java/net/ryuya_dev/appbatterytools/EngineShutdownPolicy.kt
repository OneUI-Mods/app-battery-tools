package net.ryuya_dev.appbatterytools

/** ライフサイクル情報が不明なら、資源の管理を元の所有者に任せる。 */
internal object EngineShutdownPolicy {
    fun mayRelease(
        destroyWithHost: Boolean?,
        completed: Boolean,
        attached: Boolean?,
        sameLock: Boolean,
    ) = destroyWithHost == true && completed && attached == false && sameLock
}
