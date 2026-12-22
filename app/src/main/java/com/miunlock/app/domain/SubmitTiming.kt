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

    /** Опережение по RTT уже открытого соединения: путь в одну сторону минус запас. */
    fun advanceFor(warmRttMs: Int): Int = (warmRttMs / 2 - LANDING_MS).coerceIn(0, MAX_ADVANCE_MS)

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
