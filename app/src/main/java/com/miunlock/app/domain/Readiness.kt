package com.miunlock.app.domain

import java.time.Instant

/** Що відомо про сесію Mi Community. Строк є, лише якщо його назвала Xiaomi. */
data class SessionInfo(
    val obtainedAtMs: Long? = null,
    val expiresAtMs: Long? = null,
    /** Є дані входу, за якими сесію можна продовжити без пароля. */
    val renewable: Boolean = false,
    /** Xiaomi вже відмовилася продовжити її без пароля. */
    val refused: Boolean = false,
) {
    val canRenew: Boolean get() = renewable && !refused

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

/** Що Xiaomi каже про акаунт. */
data class AccountCheck(val verdict: Verdict, val atMs: Long, val blockedUntil: Instant? = null) {
    enum class Verdict { GRANTED, CAN_APPLY, BLOCKED, TOO_NEW, NEEDS_LOGIN, UNKNOWN }
}

enum class ReadyItem { ACCOUNT, REGION, SESSION, NETWORK, DELAY, CLOCK, BACKGROUND, POWER, FIRMWARE, SIM }

/** [INFO] — заявці не заважає, але знадобиться згодом. */
enum class ReadyLevel { PROBLEM, WARNING, UNKNOWN, INFO, OK }

data class ReadyCheck(val item: ReadyItem, val level: ReadyLevel)

/** Усе, з чого складається готовність. Невідоме так і лишається невідомим. */
data class ReadinessFacts(
    val account: AccountCheck? = null,
    /** Країна акаунта за відповіддю Xiaomi. */
    val region: String = "",
    val session: SessionInfo = SessionInfo(),
    val network: NetworkConditions = NetworkConditions(),
    val timing: LinkTiming? = null,
    /** Останній замір у кожній мережі цього телефона. */
    val links: Map<Transport, LinkTiming> = emptyMap(),
    val power: PowerState = PowerState(),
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
        ReadyCheck(ReadyItem.POWER, if (power.saver || power.isLow) ReadyLevel.WARNING else ReadyLevel.OK),
        ReadyCheck(ReadyItem.FIRMWARE, firmwareLevel()),
        ReadyCheck(ReadyItem.SIM, if (simReady == true) ReadyLevel.OK else ReadyLevel.INFO),
    ).sortedBy { it.level }

    /** Те, що людина може виправити перед запуском; найважливіше — перше. */
    fun obstacles(now: Instant): List<ReadyItem> = checks(now)
        .filter { it.level <= ReadyLevel.WARNING && it.item in FIXABLE }.map { it.item }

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
        account?.verdict == AccountCheck.Verdict.NEEDS_LOGIN -> ReadyLevel.PROBLEM
        session.isExpired(now.toEpochMilli()) -> if (session.canRenew) ReadyLevel.WARNING else ReadyLevel.PROBLEM
        !session.canRenew -> ReadyLevel.WARNING
        else -> ReadyLevel.OK
    }

    private fun networkLevel() = when {
        network.offline || network.captive || network.proxyBlocked -> ReadyLevel.PROBLEM
        network.vpn || network.privateDns || network.proxy || network.unverified || network.mobileMissing -> ReadyLevel.WARNING
        else -> ReadyLevel.OK
    }

    private fun delayLevel() = when {
        timing == null || timing.isAbout(network) == false -> ReadyLevel.UNKNOWN
        timing.grade >= LinkGrade.FAIR -> ReadyLevel.WARNING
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
        private val FIXABLE = setOf(ReadyItem.SESSION, ReadyItem.NETWORK, ReadyItem.DELAY, ReadyItem.BACKGROUND, ReadyItem.POWER)
        private val FIRMWARE = Regex("""\.[A-Z]{3}([A-Z]{2})[A-Z]{2}(?:\.[A-Z0-9]+)?$""")

        /**
         * Регіон у назві прошивки MIUI та HyperOS: `OS2.0.5.0.VNCMIXM` — MI, `…UNCCNXM` — CN.
         * HyperOS 4 дописує ще номер складання: `OS4.0.3.0.XPCEUXM.D01`.
         */
        fun firmwareRegion(incremental: String): String = FIRMWARE.find(incremental.trim())?.groupValues?.get(1).orEmpty()
    }
}
