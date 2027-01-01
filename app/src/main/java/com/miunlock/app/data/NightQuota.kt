package com.miunlock.app.data

import java.util.concurrent.atomic.AtomicInteger

/**
 * Скільки заявок сервер отримав за ніч.
 *
 * Багато заявок поспіль Xiaomi може сприйняти як зловживання й призупинити
 * акаунт. Рахуються лише ті, що пішли в мережу: спроба, яка не дісталася
 * сервера, нічим не шкодить.
 *
 * @param already скільки заявок цієї ночі вже пішло: прошивка могла вбити процес посеред подачі.
 * @param onCount нова кількість; викликається з мережевого потоку, коли заявка вже пішла.
 */
class NightQuota(
    private val limit: Int = LIMIT,
    already: Int = 0,
    private val onCount: (Int) -> Unit = {},
) {
    private val sent = AtomicInteger(already)

    val isSpent: Boolean get() = sent.get() >= limit

    internal fun onSent() {
        onCount(sent.incrementAndGet())
    }

    private companion object {
        const val LIMIT = 3
    }
}
