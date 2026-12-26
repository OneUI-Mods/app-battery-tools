package net.ryuya_dev.appbatterytools

import java.lang.ref.ReferenceQueue
import java.lang.ref.WeakReference

/** 参照先を保持せずに同一インスタンスへの重複処理を防ぐ。 */
internal class WeakIdentitySet {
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
    private val keys = HashSet<Key>()

    private fun drain() {
        while (true) {
            val dead = queue.poll() ?: break
            keys.remove(dead)
        }
    }

    @Synchronized
    fun isEmpty(): Boolean {
        drain()
        // 弱参照のクリアからキュー投入までの間も判定できるようにする。
        return keys.none { it.get() != null }
    }

    @Synchronized
    fun add(value: Any): Boolean {
        drain()
        return keys.add(Key(value, queue))
    }

    @Synchronized
    fun remove(value: Any): Boolean {
        drain()
        return keys.remove(Key(value))
    }
}
