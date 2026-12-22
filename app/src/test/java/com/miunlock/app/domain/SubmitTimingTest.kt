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
    fun `на швидкій мережі заявка вирушає вже після півночі`() {
        assertEquals(-30, SubmitTiming.advanceFor(20))
    }

    @Test
    fun `прихід зарано відсуває завтрашню заявку, вичерпана квота трохи наближає`() {
        assertEquals(80, SubmitTiming.nextLanding(40, arrivedEarly = true, quotaFull = true))
        assertEquals(35, SubmitTiming.nextLanding(40, arrivedEarly = false, quotaFull = true))
        assertEquals(40, SubmitTiming.nextLanding(40, arrivedEarly = false, quotaFull = false))
        assertEquals(SubmitTiming.LANDING_RANGE.first, SubmitTiming.nextLanding(26, arrivedEarly = false, quotaFull = true))
        assertEquals(SubmitTiming.LANDING_RANGE.last, SubmitTiming.nextLanding(150, arrivedEarly = true, quotaFull = false))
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
