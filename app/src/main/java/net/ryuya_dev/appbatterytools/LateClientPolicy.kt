package net.ryuya_dev.appbatterytools

/** 引き渡し失敗が確定した後に開かれたネイティブクライアントには引き取り手がいない。 */
internal object LateClientPolicy {
    fun shouldClose(
        completed: Boolean,
        failedCompletion: Boolean,
        adopted: Any?,
        incoming: Any,
    ): Boolean = completed && !failedCompletion && adopted == null
}
