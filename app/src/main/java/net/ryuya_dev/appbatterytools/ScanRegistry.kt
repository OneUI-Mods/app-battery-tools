package net.ryuya_dev.appbatterytools

/** Wi-Fi 切断時は要求を残し、明示停止と現在の登録の失敗時にだけ破棄する。 */
internal class ScanRegistry<K, V>(private val capacity: Int = 32) {
    class Entry<V>(val request: V, val active: Boolean)

    private val entries = linkedMapOf<K, Entry<V>>()

    fun contains(key: K) = entries.containsKey(key)

    /** 同じコールバックの再利用や Wi-Fi 復帰でも、登録ごとに別の参照で照合する。 */
    fun generation(key: K): Entry<V>? = entries[key]

    fun removeIfCurrent(key: K, expected: Entry<V>): Boolean {
        if (entries[key] !== expected) return false
        entries.remove(key)
        return true
    }

    fun isCurrent(key: K, request: V, active: Boolean): Boolean {
        val entry = entries[key] ?: return false
        return entry.request === request && entry.active == active
    }

    fun canAdd() = entries.size < capacity

    fun add(key: K, value: V, active: Boolean) {
        check(!entries.containsKey(key) && canAdd())
        entries[key] = Entry(value, active)
    }

    fun remove(key: K) = entries.remove(key)

    fun transition(connected: Boolean): List<Pair<K, V>> = entries.mapNotNull { (key, entry) ->
        if (entry.active == connected) null
        else {
            entries[key] = Entry(entry.request, connected)
            key to entry.request
        }
    }

    fun clear() = entries.clear()

    val size
        get() = entries.size
}
