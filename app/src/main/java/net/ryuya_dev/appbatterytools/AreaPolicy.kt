package net.ryuya_dev.appbatterytools

/** 設定を取得できない場合や未確認の場合は機能を無効にしない。 */
internal object AreaPolicy {
    fun shouldSuppress(reviewed: Boolean, stored: Boolean?): Boolean = reviewed && stored == false
}
