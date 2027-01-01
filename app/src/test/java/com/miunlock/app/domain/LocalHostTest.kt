package com.miunlock.app.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalHostTest {
    @Test
    fun `домашні адреси потребують дозволу на локальну мережу`() {
        for (host in listOf("192.168.1.5", "10.0.0.2", "172.16.0.1", "172.31.9.9", "169.254.3.4", "100.64.1.1", "nas", "pc.local", "proxy.lan", "fe80::1", "[fd00::7]")) {
            assertTrue(host, isLocalHost(host))
        }
    }

    @Test
    fun `проксі поруч вимикає мобільний інтернет для заявки`() {
        fun wants(host: String, type: ProxyType = ProxyType.HTTP) =
            UserSettings(preferMobile = true, proxyType = type, httpProxy = ProxySettings(ProxyType.HTTP, host, 8080)).wantsMobile
        for (host in listOf("192.168.1.5", "127.0.0.1", "localhost", "::1")) assertFalse(host, wants(host))
        assertTrue(wants("proxy.example.com"))
        assertTrue("вимкнений проксі ні на що не впливає", wants("192.168.1.5", ProxyType.NONE))
        assertFalse(UserSettings().wantsMobile)
    }

    @Test
    fun `зовнішні адреси й сам телефон — ні`() {
        for (host in listOf("", " ", "localhost", "127.0.0.1", "::1", "8.8.8.8", "172.32.0.1", "100.128.0.1", "192.169.1.1", "proxy.example.com", "fast.example.net", "2001:db8::1")) {
            assertFalse(host, isLocalHost(host))
        }
    }
}
