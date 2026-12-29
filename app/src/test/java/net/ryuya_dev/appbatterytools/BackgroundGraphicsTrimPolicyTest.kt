package net.ryuya_dev.appbatterytools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** バックグラウンドGPU解放ポリシーの単体テスト。 */
class BackgroundGraphicsTrimPolicyTest {
    private class Legacy {
        fun handleAppVisibility(visible: Boolean) = Unit
    }

    private class Current {
        fun handleAppVisibility(visible: Boolean, reason: Int) = Unit

        fun dispatchAppVisibility(visible: Boolean, reason: Int) = Unit
    }

    private class Fallback {
        fun handleAppVisibility(reason: Int) = Unit

        fun dispatchAppVisibility(visible: Boolean, reason: Int) = Unit
    }

    @Test
    fun visibilityUsesOnlyKnownSignaturesAndPrefersTheHandler() {
        assertEquals(
            1,
            BackgroundGraphicsTrimPolicy.visibilityMethod(Legacy::class.java)?.parameterCount,
        )
        val current = BackgroundGraphicsTrimPolicy.visibilityMethod(Current::class.java)
        assertEquals(2, current?.parameterCount)
        assertEquals("handleAppVisibility", current?.name)
        assertEquals(
            "dispatchAppVisibility",
            BackgroundGraphicsTrimPolicy.visibilityMethod(Fallback::class.java)?.name,
        )
        assertTrue(BackgroundGraphicsTrimPolicy.visibilityMethod(Any::class.java) == null)
    }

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
                Targets.SYSTEMUI,
                Targets.LANDROP,
            )) {
            assertTrue(checkNotNull(Targets.find(name)).backgroundGraphicsOption == null)
        }
        val graphicsOnly = Targets.all.filter { it.rule == BackgroundGraphicsTrimPolicy.RULE }
        assertEquals(
            setOf(
                Targets.GOOGLE_APP,
                Targets.SMARTCAPTURE,
                Targets.SETTINGS,
                Targets.MACRODROID,
                Targets.SAMSUNG_EMAIL,
                Targets.ONEDRIVE,
                Targets.UGREEN,
                Targets.TELEGRAM,
                Targets.NATURE_REMO,
                Targets.GITHUB,
                Targets.GOOGLE_PHOTOS,
                Targets.MUSE,
            ),
            graphicsOnly.map { it.packageName }.toSet(),
        )
        for (target in graphicsOnly) {
            assertEquals(target.options.single(), target.backgroundGraphicsOption)
            assertEquals(
                mapOf("contract" to BackgroundGraphicsTrimPolicy.CONTRACT),
                ExtraDiscovery.explore(target.packageName, "missing.apk"),
            )
        }
    }
}
