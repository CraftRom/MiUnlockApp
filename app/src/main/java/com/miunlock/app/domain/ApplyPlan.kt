package com.miunlock.app.domain

import java.time.Instant

/** Що зараз найважливіше для дозволу. Далі кроки описує екран. */
enum class PlanStage {
    /** Стану акаунта ще не знаємо. */
    CHECK,
    SIGN_IN,

    /** Акаунт зареєстровано в Китаї: глобальної заявки для нього немає. */
    WRONG_REGION,

    /** Xiaomi не приймає заявок від цього акаунта: діяти зарано. */
    HOLD,
    READY,
    GRANTED,
}

data class ApplyPlan(
    val stage: PlanStage,
    /** Ніч, коли заявка справді матиме сенс; null — Xiaomi строку не назвала. */
    val night: Instant?,
)

fun applyPlan(account: AccountCheck?, region: String, now: Instant): ApplyPlan {
    val next = SubmitTiming.nextMidnight(now)
    val until = account?.blockedUntil
    return when (account?.verdict) {
        AccountCheck.Verdict.GRANTED -> ApplyPlan(PlanStage.GRANTED, null)
        AccountCheck.Verdict.NEEDS_LOGIN -> ApplyPlan(PlanStage.SIGN_IN, next)
        else -> when {
            region.equals(ReadinessFacts.MAINLAND, ignoreCase = true) -> ApplyPlan(PlanStage.WRONG_REGION, null)
            account?.verdict == AccountCheck.Verdict.CAN_APPLY -> ApplyPlan(PlanStage.READY, next)
            account?.verdict == AccountCheck.Verdict.BLOCKED || account?.verdict == AccountCheck.Verdict.TOO_NEW -> when {
                until == null -> ApplyPlan(PlanStage.HOLD, null)
                // Блокування скінчиться до квоти або рівно з нею: ця ніч уже наша.
                !until.isAfter(next) -> ApplyPlan(PlanStage.READY, next)
                else -> ApplyPlan(PlanStage.HOLD, SubmitTiming.firstMidnightFrom(until))
            }
            else -> ApplyPlan(PlanStage.CHECK, next)
        }
    }
}
