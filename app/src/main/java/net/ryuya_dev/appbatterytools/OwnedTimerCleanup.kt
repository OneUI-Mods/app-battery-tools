package net.ryuya_dev.appbatterytools

import java.lang.reflect.Field
import java.util.Timer

/** 確認済みの所有者のタイマーだけを扱う。フィールドの消去は元の処理に任せる。 */
internal class OwnedTimerCleanup(private val field: Field) {
    init {
        require(field.type == Timer::class.java)
        field.isAccessible = true
    }

    fun beforeStop(owner: Any?): Boolean {
        val timer = field.get(owner) as? Timer ?: return false
        timer.cancel()
        return true
    }
}
