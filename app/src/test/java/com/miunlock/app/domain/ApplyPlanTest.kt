package com.miunlock.app.domain

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class ApplyPlanTest {
    private val now = Instant.parse("2026-12-24T10:00:00Z")
    private val tonight = Instant.parse("2026-12-24T16:00:00Z")

    private fun plan(verdict: AccountCheck.Verdict?, until: String? = null, region: String = "UA") =
        applyPlan(verdict?.let { AccountCheck(it, 0, until?.let(Instant::parse)) }, region, now)

    @Test
    fun `готовий акаунт подає найближчої ночі`() =
        assertEquals(ApplyPlan(PlanStage.READY, tonight), plan(AccountCheck.Verdict.CAN_APPLY))

    @Test
    fun `блокування до півночі включно цієї ночі не заважає`() =
        assertEquals(ApplyPlan(PlanStage.READY, tonight), plan(AccountCheck.Verdict.BLOCKED, "2026-12-24T16:00:00Z"))

    @Test
    fun `довше блокування переносить на першу північ після нього`() {
        val end = Instant.parse("2027-01-02T16:00:00Z")
        assertEquals(ApplyPlan(PlanStage.HOLD, end), plan(AccountCheck.Verdict.BLOCKED, "2027-01-02T16:00:00Z"))
        assertEquals(ApplyPlan(PlanStage.HOLD, end), plan(AccountCheck.Verdict.TOO_NEW, "2027-01-02T09:00:00Z"))
        assertEquals(ApplyPlan(PlanStage.HOLD, null), plan(AccountCheck.Verdict.BLOCKED))
    }

    @Test
    fun `без перевірки, входу чи з китайським акаунтом план інший`() {
        assertEquals(PlanStage.CHECK, plan(null).stage)
        assertEquals(PlanStage.SIGN_IN, plan(AccountCheck.Verdict.NEEDS_LOGIN).stage)
        assertEquals(PlanStage.WRONG_REGION, plan(AccountCheck.Verdict.CAN_APPLY, region = "cn").stage)
        assertEquals(PlanStage.GRANTED, plan(AccountCheck.Verdict.GRANTED, region = "CN").stage)
    }
}
