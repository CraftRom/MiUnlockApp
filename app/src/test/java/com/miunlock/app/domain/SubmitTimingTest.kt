package com.miunlock.app.domain

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class SubmitTimingTest {
    @Test
    fun `заявка приходит после полуночи, а не до`() {
        for (rtt in listOf(100, 220, 400, 900)) {
            val arrival = rtt / 2 - SubmitTiming.advanceFor(rtt)
            assertEquals("RTT $rtt", SubmitTiming.LANDING_MS, arrival)
        }
    }

    @Test
    fun `на быстрой сети опережение не становится отрицательным`() {
        assertEquals(0, SubmitTiming.advanceFor(20))
    }

    @Test
    fun `полночь считается по Пекину`() {
        assertEquals(
            Instant.parse("2026-12-22T16:00:00Z"),
            SubmitTiming.nextMidnight(Instant.parse("2026-12-22T15:59:59.900Z")),
        )
        assertEquals(
            Instant.parse("2026-12-23T16:00:00Z"),
            SubmitTiming.nextMidnight(Instant.parse("2026-12-22T16:00:00Z")),
        )
    }

    @Test
    fun `использованная полночь второй раз не выбирается`() {
        val used = Instant.parse("2026-12-22T16:00:00Z")
        assertEquals(
            Instant.parse("2026-12-23T16:00:00Z"),
            SubmitTiming.nextMidnight(used.minusMillis(5), previous = used),
        )
    }
}
