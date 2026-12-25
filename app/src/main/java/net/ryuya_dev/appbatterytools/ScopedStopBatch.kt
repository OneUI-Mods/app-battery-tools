package net.ryuya_dev.appbatterytools

import java.util.Collections
import java.util.IdentityHashMap

/** 確認済みの所有者からの停止要求に限り、個々のプラットフォームエラーから復帰する。 */
internal class ScopedStopBatch<S : Any, C : Any>(private val scanner: S, callbacks: Collection<C>) {
    private val owned =
        Collections.newSetFromMap(IdentityHashMap<C, Boolean>()).apply { addAll(callbacks) }
    var failures: Int = 0
        private set

    var requested: Int = 0
        private set

    var firstFailure: Exception? = null
        private set

    fun <T> attempt(actualScanner: S?, callback: C?, stop: () -> T): T? {
        if (actualScanner !== scanner || callback == null || !owned.contains(callback))
            return stop()
        requested++
        return try {
            stop()
        } catch (error: Exception) {
            failures++
            if (firstFailure == null) firstFailure = error
            null
        }
    }
}
