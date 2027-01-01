package com.miunlock.app.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.SystemClock
import java.net.InetAddress
import javax.net.SocketFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Мережа, якою йдуть запити замість типової для телефона. */
interface Route {
    val sockets: SocketFactory
    fun resolve(host: String): List<InetAddress>
}

private data class NetworkRoute(val network: Network) : Route {
    override val sockets: SocketFactory get() = network.socketFactory
    override fun resolve(host: String): List<InetAddress> = network.getAllByName(host).toList()
}

/**
 * Мобільний інтернет поряд із Wi-Fi.
 *
 * За наявності Wi-Fi Android мобільну мережу вимикає, тож її треба попросити. Вона витрачає батарею,
 * тому тримаємо її, лише доки є власник: служба в активні хвилини або перевірка на екрані.
 */
open class MobileLink(context: Context) {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private val owners = mutableSetOf<Any>()
    private val opened = MutableStateFlow<Route?>(null)
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var heldAt = 0L

    /** Мережа є, але не відповідає: до наступного разу йдемо звичайною. */
    @Volatile
    private var skipped = false

    /** null — запити йдуть звичайною мережею телефона. */
    val route: Route? get() = opened.value.takeUnless { skipped }

    /** Просить мережу й чекає на неї, але недовго: кожен наступний виклик уже не чекає. */
    suspend fun hold(owner: Any): Route? {
        val waitMs = synchronized(this) {
            if (owners.isEmpty()) {
                heldAt = SystemClock.elapsedRealtime()
                skipped = false
                runCatching(::open).onFailure {
                    skipped = true
                    DebugLog.warn(LogTag.API, "мобільну мережу не запитано: ${it.message}")
                }
            }
            owners += owner
            heldAt + OPEN_MS - SystemClock.elapsedRealtime()
        }
        if (route == null && !skipped && waitMs > 0) {
            val ready = withTimeoutOrNull(waitMs) { opened.first { it != null } }
            DebugLog.add(if (ready != null) "Мобільну мережу ввімкнено для заявки" else "Мобільна мережа недоступна — іду звичайною")
        }
        return route
    }

    fun release(owner: Any) = synchronized(this) {
        if (!owners.remove(owner) || owners.isNotEmpty()) return@synchronized
        runCatching(::close)
        opened.value = null
    }

    fun skip() {
        skipped = true
    }

    protected fun publish(route: Route?) {
        opened.value = route
    }

    protected open fun open() {
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        val fresh = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (callback === this) publish(NetworkRoute(network))
            }

            override fun onLost(network: Network) {
                if (callback === this && opened.value == NetworkRoute(network)) publish(null)
            }
        }
        callback = fresh
        manager.requestNetwork(request, fresh)
    }

    protected open fun close() {
        val old = callback ?: return
        callback = null
        manager.unregisterNetworkCallback(old)
    }

    private companion object {
        /** Зазвичай мережа з’являється за секунду-дві. */
        const val OPEN_MS = 8_000L
    }
}
