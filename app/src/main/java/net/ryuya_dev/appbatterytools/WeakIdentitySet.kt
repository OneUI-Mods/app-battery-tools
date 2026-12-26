package net.ryuya_dev.appbatterytools

import java.lang.ref.ReferenceQueue
import java.lang.ref.WeakReference

/** 参照先を保持せずに同一インスタンスへの重複処理を防ぐ。 */
internal class WeakIdentitySet {
    private val entries = WeakIdentityMap<Unit>()

    fun isEmpty() = !entries.anyValue { true }

    fun add(value: Any) = entries.putIfAbsent(value, Unit)

    operator fun contains(value: Any) = value in entries

    fun remove(value: Any) = entries.remove(value) != null
}

/** キーだけを弱参照にする。値からもキーの実体を強く参照しないこと。 */
internal class WeakIdentityMap<V : Any> {
    private class Key(value: Any, queue: ReferenceQueue<Any>? = null) :
        WeakReference<Any>(value, queue) {
        private val hash = System.identityHashCode(value)

        override fun hashCode() = hash

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            val referent = get() ?: return false
            return other is Key && referent === other.get()
        }
    }

    private val queue = ReferenceQueue<Any>()
    private val entries = HashMap<Key, V>()

    private fun drain() {
        while (true) {
            val dead = queue.poll() ?: break
            entries.remove(dead)
        }
    }

    @Synchronized
    fun anyValue(matches: (V) -> Boolean): Boolean {
        drain()
        // 弱参照のクリアからキュー投入までの間も判定できるようにする。
        return entries.any { (key, value) -> key.get() != null && matches(value) }
    }

    @Synchronized
    fun putIfAbsent(key: Any, value: V): Boolean {
        drain()
        return entries.putIfAbsent(Key(key, queue), value) == null
    }

    @Synchronized
    operator fun contains(key: Any): Boolean {
        drain()
        return entries.containsKey(Key(key))
    }

    @Synchronized
    fun remove(key: Any): V? {
        drain()
        return entries.remove(Key(key))
    }
}
