package com.miunlock.app.domain

import kotlin.math.abs

enum class Transport { WIFI, CELLULAR, ETHERNET, OTHER }

/** Умови мережі, через які Xiaomi відповідає «помилка акаунта» або заявка не доходить. */
data class NetworkConditions(
    val offline: Boolean = false,
    val vpn: Boolean = false,
    val privateDns: Boolean = false,
    val proxy: Boolean = false,
    /** Проксі стоїть у домашній мережі, а дозволу на неї Android 17 ще не має. */
    val proxyBlocked: Boolean = false,
    /** null — система не назвала. */
    val transport: Transport? = null,
    /** Людина сама обрала мобільний інтернет, хоч телефон у Wi-Fi. */
    val mobileByChoice: Boolean = false,
    /** Мобільний інтернет обрано, але він недоступний. */
    val mobileMissing: Boolean = false,
    /** Мережа чекає на вхід через свою сторінку: готель, кафе. */
    val captive: Boolean = false,
    /** Android не підтвердив, що в цій мережі є інтернет. */
    val unverified: Boolean = false,
    val weakSignal: Boolean = false,
    /** Wi-Fi у перевантаженому діапазоні 2,4 ГГц. */
    val slowBand: Boolean = false,
)

/**
 * Чи лежить адреса в локальній мережі: до таких Android 17 пускає лише з дозволом.
 * Сам телефон (`127.0.0.1`) — не локальна мережа, дозвіл для нього не потрібен.
 */
fun isLocalHost(host: String): Boolean {
    val name = host.trim().trim('[', ']').lowercase()
    val octets = name.split('.').map { it.toIntOrNull() ?: -1 }
    if (octets.size == 4 && octets.all { it in 0..255 }) {
        val (first, second) = octets
        return first == 10 || (first == 192 && second == 168) || (first == 172 && second in 16..31) ||
            (first == 169 && second == 254) || (first == 100 && second in 64..127)
    }
    if (':' in name) return LOCAL_IPV6.containsMatchIn(name)
    return name.isNotEmpty() && name != "localhost" && ('.' !in name || LOCAL_ZONES.any(name::endsWith))
}

/** Проксі на самому телефоні або в домашній мережі: через мобільний інтернет до нього не дістатися. */
fun isNearbyHost(host: String): Boolean {
    val name = host.trim().trim('[', ']').lowercase()
    return isLocalHost(name) || name == "localhost" || name == "::1" || name.startsWith("127.")
}

private val LOCAL_IPV6 = Regex("^f(e[89ab]|[cd])")
private val LOCAL_ZONES = listOf(".local", ".lan", ".home", ".home.arpa", ".internal")

/** Живлення: телефон, що розрядився або береже заряд, півночі не дочекається. */
data class PowerState(val saver: Boolean = false, val percent: Int? = null, val charging: Boolean = false) {
    val isLow: Boolean get() = !charging && percent != null && percent < LOW_PERCENT

    private companion object {
        const val LOW_PERCENT = 30
    }
}

enum class LinkGrade { EXCELLENT, GOOD, FAIR, POOR }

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
    /** Скільки запитів лишилося без відповіді. */
    val lost: Int = 0,
    val transport: Transport? = null,
) {
    /** Найшвидша відповідь — це сам шлях, без випадкових затримок. */
    val rttMs: Int get() = samplesMs.min()

    /** Типова різниця між сусідніми відповідями: один випадковий сплеск її не визначає. */
    val jitterMs: Int
        get() = if (samplesMs.size < 2) 0 else samplesMs.zipWithNext { a, b -> abs(a - b) }.average().toInt()

    val lossPercent: Int get() = lost * 100 / (lost + samplesMs.size)

    /**
     * Сама затримка не страшна: на неї є поправка. Заважає мінливість — її
     * передбачити не можна, тож межі для розкиду значно вужчі.
     */
    val grade: LinkGrade
        get() = when {
            lossPercent >= 20 || rttMs > 800 || jitterMs > 150 -> LinkGrade.POOR
            lost > 0 || rttMs > 450 || jitterMs > 60 -> LinkGrade.FAIR
            rttMs > 250 || jitterMs > 20 -> LinkGrade.GOOD
            else -> LinkGrade.EXCELLENT
        }
}

sealed interface LinkTip {
    /** Мережу змінено після заміру: його результат уже не про неї. */
    data object Remeasure : LinkTip

    /** В іншій мережі цього телефона з’єднання було кращим. */
    data class Switch(val better: LinkTiming) : LinkTip
    data object WeakSignal : LinkTip
    data object SlowBand : LinkTip

    /** Другу мережу ще не міряли: порівняти ні з чим. */
    data class Compare(val with: Transport) : LinkTip
}

/** Що людина може зробити зі з’єднанням; порожньо — воно й так добре. */
fun linkTips(timing: LinkTiming?, network: NetworkConditions, links: Map<Transport, LinkTiming>): List<LinkTip> {
    if (timing == null || network.offline) return emptyList()
    if (timing.isAbout(network) == false) return listOf(LinkTip.Remeasure)
    if (timing.grade <= LinkGrade.GOOD) return emptyList()
    val other = when (network.transport) {
        Transport.WIFI -> Transport.CELLULAR
        Transport.CELLULAR -> Transport.WIFI
        else -> null
    }
    val known = other?.let(links::get)
    return listOfNotNull(
        known?.takeIf { it.grade < timing.grade }?.let(LinkTip::Switch),
        LinkTip.WeakSignal.takeIf { network.weakSignal },
        LinkTip.SlowBand.takeIf { network.slowBand },
        // Через обрану мобільну мережу Wi-Fi не виміряти, хоч увімкни його, хоч ні.
        other?.takeIf { known == null && !network.mobileByChoice }?.let(LinkTip::Compare),
    )
}

/** Чи зроблено замір у теперішній мережі; null — невідомо. */
fun LinkTiming.isAbout(network: NetworkConditions): Boolean? =
    if (transport == null || network.transport == null) null else transport == network.transport
