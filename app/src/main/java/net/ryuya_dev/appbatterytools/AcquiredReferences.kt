package net.ryuya_dev.appbatterytools

/** この同期開始処理で取得に成功した参照だけを数える。 */
internal class AcquiredReferences<R : Any>(private val expected: R) {
    private var count = 0

    fun acquired(resource: R) {
        if (resource === expected) count++
    }

    fun rollback(completed: Boolean, registered: Boolean, release: (R) -> Unit): Int {
        val owned = count
        count = 0
        if (completed || registered) return 0
        repeat(owned) { release(expected) }
        return owned
    }
}
