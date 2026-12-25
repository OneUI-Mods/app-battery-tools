package net.ryuya_dev.appbatterytools

import org.junit.Assert.*
import org.junit.Test

class DiscoveryBindingsTest {
    @Test(expected = IllegalArgumentException::class)
    fun descriptorCannotReplaceAnEnabledFlag() {
        DiscoveryBindings.checked(
            mapOf("weather_timer" to "Lowner;->timer:Ljava/util/Timer;"),
            setOf("enabled", "weather_timer"),
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun descriptorCannotReplaceReadiness() {
        DiscoveryBindings.checked(mapOf("ready" to "wrong type"), setOf("enabled"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun descriptorCannotReplaceResetEpoch() {
        DiscoveryBindings.checked(mapOf(ModuleProvider.KEY_RESET_EPOCH to "1"), emptySet())
    }

    @Test
    fun distinctDescriptorKeysRetainTheirValue() {
        val bindings = mapOf("weather_timer_field" to "Lowner;->timer:Ljava/util/Timer;")
        assertEquals(
            bindings,
            DiscoveryBindings.checked(bindings, setOf("enabled", "weather_timer")),
        )
    }
}
