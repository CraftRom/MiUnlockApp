package com.miunlock.app.data

import java.util.concurrent.atomic.AtomicInteger

/**
 * Скільки заявок сервер отримав за ніч.
 *
 * Багато заявок поспіль Xiaomi може сприйняти як зловживання й призупинити
 * акаунт. Рахуються лише ті, що пішли в мережу: спроба, яка не дісталася
 * сервера, нічим не шкодить.
 */
class NightQuota(private val limit: Int = LIMIT) {
    private val sent = AtomicInteger()

    val isSpent: Boolean get() = sent.get() >= limit

    internal fun onSent() {
        sent.incrementAndGet()
    }

    private companion object {
        const val LIMIT = 3
    }
}
