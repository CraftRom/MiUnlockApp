package com.miunlock.app.domain

import org.junit.Assert.assertEquals
import org.junit.Test

/** Якість з’єднання та поради до неї. */
class LinkTimingTest {
    private fun link(vararg rtt: Int, lost: Int = 0, transport: Transport? = Transport.WIFI) =
        LinkTiming(0, rtt.toList(), 0, lost = lost, transport = transport)

    private val steady = link(210, 214, 209, 212)
    private val shaky = link(210, 320, 215, 330)
    private val wifi = NetworkConditions(transport = Transport.WIFI)

    @Test
    fun `рівна затримка — добре з’єднання, навіть коли до сервера далеко`() {
        assertEquals(LinkGrade.EXCELLENT, steady.grade)
        assertEquals(LinkGrade.GOOD, link(420, 425, 421).grade)
        assertEquals(LinkGrade.FAIR, shaky.grade)
        assertEquals(LinkGrade.POOR, link(200, 600, 210, 700).grade)
        assertEquals(LinkGrade.POOR, link(900, 905).grade)
    }

    @Test
    fun `один сплеск не робить мережу поганою, а втрати роблять`() {
        assertEquals(LinkGrade.GOOD, link(210, 212, 211, 330, 212, 210, 213, 211).grade)
        assertEquals(LinkGrade.FAIR, link(210, 212, 211, 210, 212, 210, 213, 211, lost = 1).grade)
        val lossy = link(210, 212, 211, lost = 2)
        assertEquals(40, lossy.lossPercent)
        assertEquals(LinkGrade.POOR, lossy.grade)
    }

    @Test
    fun `гарній мережі порад не треба`() = assertEquals(emptyList<LinkTip>(), linkTips(steady, wifi.copy(slowBand = true), emptyMap()))

    @Test
    fun `кращу мережу названо, невиміряну радимо порівняти`() {
        val mobile = steady.copy(transport = Transport.CELLULAR)
        assertEquals(listOf(LinkTip.Switch(mobile)), linkTips(shaky, wifi, mapOf(Transport.CELLULAR to mobile)))
        assertEquals(
            listOf(LinkTip.WeakSignal, LinkTip.SlowBand, LinkTip.Compare(Transport.CELLULAR)),
            linkTips(shaky, wifi.copy(weakSignal = true, slowBand = true), emptyMap()),
        )
        // Обрана мобільна мережа працює поряд із Wi-Fi: порівняти їх перемиканням не вийде.
        val chosen = NetworkConditions(transport = Transport.CELLULAR, mobileByChoice = true)
        assertEquals(emptyList<LinkTip>(), linkTips(shaky.copy(transport = Transport.CELLULAR), chosen, emptyMap()))
        // Друга мережа гірша: перемикатися нема куди.
        assertEquals(emptyList<LinkTip>(), linkTips(shaky, wifi, mapOf(Transport.CELLULAR to link(900, 905, transport = Transport.CELLULAR))))
    }

    @Test
    fun `замір з іншої мережі не видається за теперішній`() {
        val mobile = NetworkConditions(transport = Transport.CELLULAR)
        assertEquals(listOf(LinkTip.Remeasure), linkTips(steady, mobile, emptyMap()))
        val facts = ReadinessFacts(network = mobile, timing = steady)
        assertEquals(ReadyLevel.UNKNOWN, facts.checks(java.time.Instant.EPOCH).first { it.item == ReadyItem.DELAY }.level)
    }
}
