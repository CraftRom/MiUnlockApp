package com.miunlock.app.domain

import java.time.Instant

/** Що відомо про сесію Mi Community. Строк є, лише якщо його назвала Xiaomi. */
data class SessionInfo(
    val obtainedAtMs: Long? = null,
    val expiresAtMs: Long? = null,
    /** Є дані входу, за якими сесію можна продовжити без пароля. */
    val renewable: Boolean = false,
) {
    fun isExpired(nowMs: Long) = expiresAtMs != null && expiresAtMs <= nowMs

    /** Чи продовжувати сесію зараз, щоб вона точно дожила до [neededUntilMs]. */
    fun shouldRenew(nowMs: Long, neededUntilMs: Long): Boolean = when {
        !renewable -> false
        expiresAtMs != null -> expiresAtMs < neededUntilMs + RESERVE_MS
        else -> obtainedAtMs == null || nowMs - obtainedAtMs !in 0 until MAX_AGE_MS
    }

    private companion object {
        /** Після півночі ще йдуть повтори та перевірка підсумку. */
        const val RESERVE_MS = 60 * 60_000L

        /** Коли строку не названо, оновлюємо раз на добу. */
        const val MAX_AGE_MS = 24 * 60 * 60_000L
    }
}

/** Останній замір шляху до Xiaomi: з нього рахується момент надсилання. */
data class LinkTiming(
    val atMs: Long,
    val samplesMs: List<Int>,
    /** На скільки раніше півночі піде заявка; від’ємне — вже після неї. */
    val advanceMs: Int,
    /** Поправка на годинник Xiaomi; null — ще не звіряли. */
    val clockShiftMs: Int? = null,
    /** Наскільки годинник телефона випереджає точний час; null — NTP не відповів. */
    val phoneClockMs: Long? = null,
) {
    val rttMs: Int get() = samplesMs.min()
    val jitterMs: Int get() = samplesMs.max() - samplesMs.min()
}

/** Що Xiaomi каже про акаунт. */
data class AccountCheck(val verdict: Verdict, val atMs: Long, val blockedUntil: Instant? = null) {
    enum class Verdict { GRANTED, CAN_APPLY, BLOCKED, TOO_NEW, NEEDS_LOGIN, UNKNOWN }
}

enum class ReadyItem { ACCOUNT, REGION, SESSION, NETWORK, DELAY, CLOCK, BACKGROUND, FIRMWARE, SIM }

/** [INFO] — заявці не заважає, але знадобиться згодом. */
enum class ReadyLevel { PROBLEM, WARNING, UNKNOWN, INFO, OK }

data class ReadyCheck(val item: ReadyItem, val level: ReadyLevel)

/** Усе, з чого складається готовність. Невідоме так і лишається невідомим. */
data class ReadinessFacts(
    val account: AccountCheck? = null,
    /** Країна акаунта за відповіддю Xiaomi. */
    val region: String = "",
    val session: SessionInfo = SessionInfo(),
    val offline: Boolean = false,
    val vpn: Boolean = false,
    val privateDns: Boolean = false,
    val proxy: Boolean = false,
    val timing: LinkTiming? = null,
    val backgroundReady: Boolean = true,
    /** Регіон прошивки цього телефона; порожньо — не Xiaomi або назва незвична. */
    val firmwareRegion: String = "",
    val simReady: Boolean? = null,
) {
    fun checks(now: Instant): List<ReadyCheck> = listOf(
        ReadyCheck(ReadyItem.ACCOUNT, accountLevel(now)),
        ReadyCheck(ReadyItem.REGION, regionLevel()),
        ReadyCheck(ReadyItem.SESSION, sessionLevel(now)),
        ReadyCheck(ReadyItem.NETWORK, networkLevel()),
        ReadyCheck(ReadyItem.DELAY, delayLevel()),
        ReadyCheck(ReadyItem.CLOCK, clockLevel()),
        ReadyCheck(ReadyItem.BACKGROUND, if (backgroundReady) ReadyLevel.OK else ReadyLevel.WARNING),
        ReadyCheck(ReadyItem.FIRMWARE, firmwareLevel()),
        ReadyCheck(ReadyItem.SIM, if (simReady == true) ReadyLevel.OK else ReadyLevel.INFO),
    ).sortedBy { it.level }

    private fun accountLevel(now: Instant) = when (account?.verdict) {
        null, AccountCheck.Verdict.UNKNOWN, AccountCheck.Verdict.NEEDS_LOGIN -> ReadyLevel.UNKNOWN
        AccountCheck.Verdict.GRANTED, AccountCheck.Verdict.CAN_APPLY -> ReadyLevel.OK
        AccountCheck.Verdict.TOO_NEW -> ReadyLevel.PROBLEM
        AccountCheck.Verdict.BLOCKED ->
            if (account.blockedUntil?.isAfter(SubmitTiming.nextMidnight(now)) == false) ReadyLevel.OK else ReadyLevel.PROBLEM
    }

    private fun regionLevel() = when (region.uppercase()) {
        "" -> ReadyLevel.UNKNOWN
        MAINLAND -> ReadyLevel.PROBLEM
        INDIA -> ReadyLevel.WARNING
        else -> ReadyLevel.OK
    }

    private fun sessionLevel(now: Instant) = when {
        account?.verdict == AccountCheck.Verdict.NEEDS_LOGIN || session.isExpired(now.toEpochMilli()) -> ReadyLevel.PROBLEM
        !session.renewable -> ReadyLevel.WARNING
        else -> ReadyLevel.OK
    }

    private fun networkLevel() = when {
        offline -> ReadyLevel.PROBLEM
        vpn || privateDns || proxy -> ReadyLevel.WARNING
        else -> ReadyLevel.OK
    }

    private fun delayLevel() = when {
        timing == null -> ReadyLevel.UNKNOWN
        timing.rttMs > SLOW_RTT_MS || timing.jitterMs > UNSTABLE_MS -> ReadyLevel.WARNING
        else -> ReadyLevel.OK
    }

    private fun clockLevel() = when {
        timing == null -> ReadyLevel.UNKNOWN
        timing.phoneClockMs == null -> ReadyLevel.WARNING
        else -> ReadyLevel.OK
    }

    private fun firmwareLevel() = when (firmwareRegion) {
        "" -> ReadyLevel.INFO
        MAINLAND -> ReadyLevel.WARNING
        else -> ReadyLevel.OK
    }

    companion object {
        const val MAINLAND = "CN"
        const val INDIA = "IN"
        private const val SLOW_RTT_MS = 800
        private const val UNSTABLE_MS = 200
        private val FIRMWARE = Regex("""\.[A-Z]{3}([A-Z]{2})[A-Z]{2}$""")

        /** Регіон у назві прошивки MIUI та HyperOS: `OS2.0.5.0.VNCMIXM` — MI, `…UNCCNXM` — CN. */
        fun firmwareRegion(incremental: String): String = FIRMWARE.find(incremental.trim())?.groupValues?.get(1).orEmpty()
    }
}
