package net.ryuya_dev.appbatterytools

import org.junit.Assert.*
import org.junit.Test

class IdleTrimTaskTest {
    private val deadlines = mutableListOf<Long>()
    private var now = 0L
    private var removals = 0
    private var trims = 0
    private val task =
        IdleTrimTask({ now }, { _, time -> deadlines.add(time) }, { removals++ }) { trims++ }

    @Test
    fun framesExtendOneReservationWithoutEditingTheQueue() {
        repeat(100) {
            task.schedule(5000)
            now += 10
        }
        assertEquals(listOf(5000L), deadlines)
        assertEquals(0, removals)
        now = 5000
        task.run()
        assertEquals(0, trims)
        assertEquals(listOf(5000L, 5990L), deadlines)
        now = 5990
        task.run()
        task.run()
        assertEquals(1, trims)
    }

    @Test
    fun cancellationAllowsAnotherEventButRetirementIsFinal() {
        task.schedule(5000)
        task.cancel()
        task.run()
        task.schedule(5000)
        task.retire()
        task.schedule(5000)
        now = 5000
        task.run()
        assertEquals(2, removals)
        assertEquals(2, deadlines.size)
        assertEquals(0, trims)
    }
}
