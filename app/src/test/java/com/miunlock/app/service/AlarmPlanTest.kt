package com.miunlock.app.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlarmPlanTest {
    private val times = listOf(100L, 200L, 300L)

    @Test
    fun permissionRevokedDuringScheduling() {
        val scheduled = mutableListOf<Pair<Int, Long>>()
        var rejected = 0
        val precise = AlarmPlan.schedule(times, true,
            exact = { index, time ->
                if (index == 1) throw SecurityException()
                assertEquals(0, index)
                scheduled += index to time
            },
            approximate = { index, time -> scheduled += index to time },
            rejected = { rejected++ },
        )
        assertFalse(precise)
        assertEquals(1, rejected)
        assertEquals(listOf(0 to 100L, 1 to 200L, 2 to 300L), scheduled)
    }

    @Test
    fun noPermissionUsesOnlyApproximateAlarms() {
        val scheduled = mutableListOf<Long>()
        assertFalse(AlarmPlan.schedule(times, false, { _, _ -> error("exact") },
            { _, time -> scheduled += time }, { throw it }))
        assertEquals(times, scheduled)
    }

    @Test
    fun onlyNonemptyExactScheduleAllowsSleep() {
        fun schedule(values: List<Long>) = AlarmPlan.schedule(values, true,
            { _, _ -> }, { _, _ -> error("approximate") }, { throw it })
        assertTrue(schedule(times))
        assertFalse(schedule(emptyList()))
    }
}
