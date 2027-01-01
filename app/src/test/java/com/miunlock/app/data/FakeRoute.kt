package com.miunlock.app.data

import android.content.Context
import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger
import javax.net.SocketFactory

/** Мобільна мережа для тестів: рахує відкриті через неї з’єднання, а мертва їх не відкриває. */
class FakeRoute(@Volatile var alive: Boolean = true) : Route {
    val opened = AtomicInteger()

    override val sockets = object : SocketFactory() {
        override fun createSocket(): Socket {
            if (!alive) throw IOException("мобільної мережі немає")
            opened.incrementAndGet()
            return Socket()
        }
        override fun createSocket(host: String, port: Int) = throw UnsupportedOperationException()
        override fun createSocket(host: String, port: Int, local: InetAddress, localPort: Int) = throw UnsupportedOperationException()
        override fun createSocket(host: InetAddress, port: Int) = throw UnsupportedOperationException()
        override fun createSocket(host: InetAddress, port: Int, local: InetAddress, localPort: Int) = throw UnsupportedOperationException()
    }

    override fun resolve(host: String): List<InetAddress> = InetAddress.getAllByName(host).toList()
}

/** @param network null — людина ввімкнула налаштування, а мобільного інтернету немає. */
class FakeMobileLink(context: Context, private val network: Route?) : MobileLink(context) {
    @Volatile
    var isOpen = false
        private set

    override fun open() {
        isOpen = true
        publish(network)
    }

    override fun close() {
        isOpen = false
    }
}
