package com.miunlock.app.data

import androidx.test.core.app.ApplicationProvider
import com.miunlock.app.MiUnlockApp
import com.miunlock.app.domain.Credentials
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Продовження сесії не повинно змішати акаунти. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LoginCookiesTest {
    private val store = ApplicationProvider.getApplicationContext<MiUnlockApp>().container.settingsStore
    private val cookies = mapOf("passToken" to "p=1;x", "userId" to "7", "deviceId" to "wb_1")

    @Test
    fun `дані входу діють лише для свого токена`() = runBlocking {
        store.update { copy(credentials = Credentials("first", "wb_1")) }
        store.saveLoginCookies("first", cookies)
        assertEquals(cookies, store.loginCookies("first"))
        assertTrue(store.loginCookies("other").isEmpty())

        assertTrue(store.replaceToken("first", "second"))
        assertEquals("second", store.current().credentials.serviceToken)
        assertEquals(cookies, store.loginCookies("second"))

        store.update { copy(credentials = Credentials("another account", "wb_2")) }
        assertFalse(store.replaceToken("second", "third"))
        assertEquals("another account", store.current().credentials.serviceToken)
    }
}
