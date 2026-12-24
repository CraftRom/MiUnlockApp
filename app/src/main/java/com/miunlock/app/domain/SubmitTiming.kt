package com.miunlock.app.domain

import java.time.Instant
import java.time.ZoneId

/** Расчёт момента отправки. Без Android и сети, чтобы проверялось тестами. */
object SubmitTiming {
    val BEIJING: ZoneId = ZoneId.of("Asia/Shanghai")

    /**
     * Заявка должна дойти чуть ПОСЛЕ полуночи: пришедшая раньше попадает
     * во вчерашнюю, уже исчерпанную квоту. Запас покрывает погрешность NTP
     * и несимметричность маршрута.
     */
    const val LANDING_MS = 40

    /** Если измерить RTT перед отправкой не удалось. */
    const val DEFAULT_ADVANCE_MS = 60

    const val MAX_ADVANCE_MS = 3_000

    /** Межі самопідлаштування запасу: ближче — ризик прийти вчора, далі — квота вже тане. */
    val LANDING_RANGE = 25..160

    /**
     * Випередження за RTT відкритого з’єднання: шлях в один бік мінус запас.
     * На швидкій мережі воно від’ємне — заявка вирушає вже після півночі.
     */
    fun advanceFor(warmRttMs: Int, landingMs: Int = LANDING_MS): Int =
        (warmRttMs / 2 - landingMs).coerceIn(-LANDING_RANGE.last, MAX_ADVANCE_MS)

    /**
     * Запас на завтра за сьогоднішньою відповіддю. Час сервера відомий лише до
     * секунди, тож «прийшла зарано» — факт, а «запізно» — тільки припущення:
     * назад відступаємо широко, вперед — потроху.
     */
    fun nextLanding(landingMs: Int, arrivedEarly: Boolean, quotaFull: Boolean): Int = when {
        arrivedEarly -> landingMs + 40
        quotaFull -> landingMs - 5
        else -> landingMs
    }.coerceIn(LANDING_RANGE)

    /** Перша пекінська північ не раніше за [moment]: блокування часто закінчується рівно опівночі. */
    fun firstMidnightFrom(moment: Instant): Instant = nextMidnight(moment.minusMillis(1))

    /**
     * Ближайшая полночь по Пекину. [previous] — уже использованная: сразу после
     * отправки точные часы могут ещё показывать прошлые сутки.
     */
    fun nextMidnight(now: Instant, previous: Instant? = null): Instant {
        var day = now.atZone(BEIJING).toLocalDate().plusDays(1)
        while (previous != null && !day.atStartOfDay(BEIJING).toInstant().isAfter(previous)) {
            day = day.plusDays(1)
        }
        return day.atStartOfDay(BEIJING).toInstant()
    }
}
