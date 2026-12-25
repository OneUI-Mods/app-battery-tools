package net.ryuya_dev.appbatterytools

import android.os.Handler
import android.os.SystemClock

/** 描画中は期限だけ延ばし、予約済みの処理が届いたときに残り時間分だけ待ち直す。 */
internal class IdleTrimTask(
    private val now: () -> Long,
    private val post: (Runnable, Long) -> Boolean,
    private val remove: (Runnable) -> Unit,
    private val trim: Runnable,
) : Runnable {
    constructor(
        handler: Handler,
        trim: Runnable,
    ) : this(SystemClock::uptimeMillis, handler::postAtTime, handler::removeCallbacks, trim)

    private var deadline = 0L
    private var retired = false

    @Synchronized
    fun schedule(delay: Long) {
        if (retired) return
        val time = now() + delay
        if (deadline != 0L || post(this, time)) deadline = time
    }

    @Synchronized
    fun cancel() {
        if (deadline != 0L) remove(this)
        deadline = 0L
    }

    @Synchronized
    fun retire() {
        retired = true
        cancel()
    }

    override fun run() {
        synchronized(this) {
            val time = deadline
            if (time == 0L) return
            if (now() < time) {
                if (!post(this, time)) deadline = 0L
                return
            }
            deadline = 0L
        }
        trim.run()
    }
}
