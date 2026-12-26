package net.ryuya_dev.appbatterytools

import java.util.concurrent.RejectedExecutionException
import org.junit.Assert.*
import org.junit.Test

class BackgroundLocationGuardPolicyTest {
    @Test
    fun targetsOnlyNewRequestsWhenFullyInBackground() {
        for (name in
            listOf("getCurrentLocation", "requestLocationUpdates", "requestSingleUpdate")) {
            assertTrue(BackgroundLocationGuardPolicy.shouldSuppress(name, 0))
            for (count in listOf(-1, 1, 2)) assertFalse(
                BackgroundLocationGuardPolicy.shouldSuppress(name, count),
            )
        }
        for (name in listOf("removeUpdates", "getLastKnownLocation", "addProximityAlert")) {
            assertFalse(BackgroundLocationGuardPolicy.shouldSuppress(name, 0))
        }
    }

    @Test
    fun missingLocationIsReportedOnceOnTheSuppliedExecutor() {
        val tasks = mutableListOf<Runnable>()
        val results = mutableListOf<String?>()
        BackgroundLocationGuardPolicy.unavailable<String>({ tasks.add(it) }) { results += it }
        assertTrue(results.isEmpty())
        tasks.single().run()
        assertEquals(listOf(null), results)
        BackgroundLocationGuardPolicy.unavailable<String>({ throw RejectedExecutionException() }) {
            results += it
        }
        assertEquals(listOf(null, null), results)
    }
}
