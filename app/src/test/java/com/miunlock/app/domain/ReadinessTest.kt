package com.miunlock.app.domain

import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadinessTest {
    private val now = Instant.parse("2026-12-22T11:00:00Z")
    private val nowMs = now.toEpochMilli()
    private val midnightMs = SubmitTiming.nextMidnight(now).toEpochMilli()
    private val hour = Duration.ofHours(1).toMillis()
    private val good = ReadinessFacts(
        account = AccountCheck(AccountCheck.Verdict.CAN_APPLY, nowMs),
        region = "UA",
        session = SessionInfo(nowMs, renewable = true),
        timing = LinkTiming(nowMs, listOf(210, 214), advanceMs = 60, phoneClockMs = 12),
        firmwareRegion = "MI",
        simReady = true,
    )

    private fun ReadinessFacts.level(item: ReadyItem) = checks(now).first { it.item == item }.level

    @Test
    fun `коли все відомо й гаразд, зауважень немає`() {
        assertTrue(good.checks(now).all { it.level == ReadyLevel.OK })
        assertEquals(ReadyItem.entries.toSet(), good.checks(now).map { it.item }.toSet())
    }

    @Test
    fun `неперевірене не видається за справне`() {
        val nothing = ReadinessFacts()
        for (item in listOf(ReadyItem.ACCOUNT, ReadyItem.REGION, ReadyItem.DELAY, ReadyItem.CLOCK)) {
            assertEquals("$item", ReadyLevel.UNKNOWN, nothing.level(item))
        }
    }

    @Test
    fun `перешкоди стоять першими`() {
        val facts = good.copy(region = "cn", network = NetworkConditions(vpn = true))
        assertEquals(listOf(ReadyItem.REGION, ReadyItem.NETWORK), facts.checks(now).take(2).map { it.item })
        assertEquals(ReadyLevel.PROBLEM, facts.level(ReadyItem.REGION))
        assertEquals(ReadyLevel.WARNING, good.copy(region = "IN").level(ReadyItem.REGION))
    }

    @Test
    fun `живлення та вхід у мережу враховано`() {
        assertEquals(ReadyLevel.WARNING, good.copy(power = PowerState(saver = true)).level(ReadyItem.POWER))
        assertEquals(ReadyLevel.WARNING, good.copy(power = PowerState(percent = 20)).level(ReadyItem.POWER))
        assertEquals(ReadyLevel.OK, good.copy(power = PowerState(percent = 20, charging = true)).level(ReadyItem.POWER))
        assertEquals(ReadyLevel.PROBLEM, good.copy(network = NetworkConditions(captive = true)).level(ReadyItem.NETWORK))
        assertEquals(ReadyLevel.PROBLEM, good.copy(network = NetworkConditions(proxy = true, proxyBlocked = true)).level(ReadyItem.NETWORK))
        assertEquals(ReadyLevel.WARNING, good.copy(network = NetworkConditions(mobileMissing = true)).level(ReadyItem.NETWORK))
        val fix = good.copy(region = "CN", power = PowerState(saver = true), network = NetworkConditions(captive = true)).obstacles(now)
        assertEquals("лише те, що можна виправити", listOf(ReadyItem.NETWORK, ReadyItem.POWER), fix)
    }

    @Test
    fun `блокування до найближчої півночі не заважає, довше — заважає`() {
        fun blocked(until: Instant?) = good.copy(account = AccountCheck(AccountCheck.Verdict.BLOCKED, nowMs, until)).level(ReadyItem.ACCOUNT)
        val midnight = SubmitTiming.nextMidnight(now)
        assertEquals(ReadyLevel.OK, blocked(midnight))
        assertEquals(ReadyLevel.PROBLEM, blocked(midnight.plusSeconds(1)))
        assertEquals(ReadyLevel.PROBLEM, blocked(null))
    }

    @Test
    fun `сесія, що скінчилася, — перешкода`() {
        assertEquals("відновиться сама", ReadyLevel.WARNING, good.copy(session = SessionInfo(nowMs, nowMs - 1, renewable = true)).level(ReadyItem.SESSION))
        assertEquals(ReadyLevel.PROBLEM, good.copy(session = SessionInfo(nowMs, nowMs - 1, renewable = true, refused = true)).level(ReadyItem.SESSION))
        assertEquals(ReadyLevel.PROBLEM, good.copy(session = SessionInfo(nowMs, nowMs - 1)).level(ReadyItem.SESSION))
        assertEquals(ReadyLevel.WARNING, good.copy(session = SessionInfo(nowMs, renewable = true, refused = true)).level(ReadyItem.SESSION))
        assertEquals(ReadyLevel.PROBLEM, good.copy(account = AccountCheck(AccountCheck.Verdict.NEEDS_LOGIN, nowMs)).level(ReadyItem.SESSION))
        assertEquals(ReadyLevel.WARNING, good.copy(session = SessionInfo()).level(ReadyItem.SESSION))
    }

    @Test
    fun `сесію продовжуємо, лише коли вона може не дожити`() {
        fun renew(obtained: Long?, expires: Long?, renewable: Boolean = true) =
            SessionInfo(obtained, expires, renewable).shouldRenew(nowMs, midnightMs)
        assertFalse(renew(nowMs - hour, null))
        assertTrue(renew(nowMs - 25 * hour, null))
        assertTrue("вік невідомий після оновлення застосунку", renew(null, null))
        assertFalse("названий строк важливіший за вік", renew(nowMs - 25 * hour, midnightMs + 24 * hour))
        assertTrue(renew(nowMs, midnightMs + hour / 2))
        assertFalse(renew(null, nowMs, renewable = false))
    }

    @Test
    fun `регіон прошивки читається з її назви`() {
        assertEquals("MI", ReadinessFacts.firmwareRegion("OS2.0.5.0.VNCMIXM"))
        assertEquals("CN", ReadinessFacts.firmwareRegion("OS1.0.203.0.UNCCNXM"))
        assertEquals("EU", ReadinessFacts.firmwareRegion("V14.0.3.0.TLFEUXM"))
        assertEquals("HyperOS 4 дописує номер складання", "EU", ReadinessFacts.firmwareRegion("OS4.0.3.0.XPCEUXM.D01"))
        assertEquals("CN", ReadinessFacts.firmwareRegion("OS4.0.12.0.XPCCNXM"))
        assertEquals("", ReadinessFacts.firmwareRegion("eng.builder.20260101"))
    }
}
