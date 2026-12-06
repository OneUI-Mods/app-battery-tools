package net.ryuya_dev.appbatterytools

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** バックグラウンドGPU解放ポリシーの単体テスト。 */
class BackgroundGraphicsTrimPolicyTest {
    @Test
    fun trimsOnlyWhenNoActivityOrWindowIsVisible() {
        assertTrue(
            BackgroundGraphicsTrimPolicy.shouldTrim(
                startedActivities = 0,
                hasVisibleWindow = false,
            ),
        )
        assertFalse(
            BackgroundGraphicsTrimPolicy.shouldTrim(
                startedActivities = 1,
                hasVisibleWindow = false,
            ),
        )
        assertFalse(
            BackgroundGraphicsTrimPolicy.shouldTrim(
                startedActivities = 0,
                hasVisibleWindow = true,
            ),
        )
    }
}
