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

    @Test
    fun unknownWindowNeverAllowsFullTrim() {
        assertFalse(BackgroundGraphicsTrimPolicy.shouldTrim(0, null))
        assertFalse(KeyboardTrimPolicy.canTrim(false, null))
        assertFalse(KeyboardTrimPolicy.canTrim(null, false))
        assertFalse(KeyboardTrimPolicy.canTrim(true, false))
        assertTrue(KeyboardTrimPolicy.canTrim(false, false))
        assertTrue(KeyboardTrimPolicy.canTrim(false, true))
    }

    @Test
    fun backgroundHooksRequireExplicitGraphicsSetting() {
        for (name in
            listOf(
                Targets.WINDOWS,
                Targets.GOVEE,
                Targets.SESAME,
                Targets.ECOVACS,
                Targets.LANDROP,
                Targets.WEATHER,
                Targets.SMARTTHINGS,
                Targets.TAPO,
            )) {
            assertTrue(checkNotNull(Targets.find(name)).backgroundGraphicsOption == null)
        }
        assertTrue(
            Targets.all
                .filter { it.rule == BackgroundGraphicsTrimPolicy.RULE }
                .all { it.backgroundGraphicsOption != null },
        )
    }
}
