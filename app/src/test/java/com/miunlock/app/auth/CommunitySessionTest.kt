package com.miunlock.app.auth

import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.miunlock.app.MiUnlockApp
import com.miunlock.app.domain.Credentials
import com.miunlock.app.domain.ProxySettings
import java.time.Duration
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Робочий токен не можна втратити через невдале продовження. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CommunitySessionTest {
    private val app = ApplicationProvider.getApplicationContext<MiUnlockApp>()
    private val store = app.container.settingsStore
    private val now = System.currentTimeMillis()
    private val soon = now + Duration.ofHours(1).toMillis()
    private var fresh: RenewedToken? = RenewedToken("new", now + Duration.ofDays(30).toMillis())
    private var accepts = true
    private var refreshes = 0
    private val source = object : SessionSource {
        override suspend fun refresh(cookies: Map<String, String>, proxy: ProxySettings): RenewedToken? {
            refreshes++
            return fresh
        }
        override suspend fun region(cookies: Map<String, String>, proxy: ProxySettings) = "UA"
    }
    private val session = CommunitySession(app, store, source) { credentials, _ ->
        assertEquals("new", credentials.serviceToken)
        accepts
    }

    private fun token() = runBlocking { store.current().credentials.serviceToken }

    @Before
    fun signIn() = runBlocking {
        store.update { copy(credentials = Credentials("old", "wb_1")) }
        store.saveLoginCookies("old", mapOf("passToken" to "p"), expiresAtMs = soon)
    }

    @Test
    fun `токен, що не доживе до подачі, замінено, а новий строк збережено`() = runBlocking {
        assertTrue(session.renewIfAging(soon))
        assertEquals("new", token())
        assertEquals(fresh?.expiresAtMs, store.current().session.expiresAtMs)
        assertFalse(session.renewIfAging(soon))
        assertEquals(1, refreshes)
    }

    @Test
    fun `неприйнятий новий токен не витісняє старого`() = runBlocking {
        accepts = false
        assertFalse(session.renewIfAging(soon))
        assertEquals("old", token())
        fresh = null
        assertFalse(session.renewIfAging(soon))
        assertEquals("old", token())
    }

    @Test
    fun `регіон дочитується один раз і не переходить до чужого токена`() = runBlocking {
        session.learnRegion()
        assertEquals("UA", store.current().accountRegion)
        store.update { copy(credentials = Credentials("other", "wb_2")) }
        assertEquals("", store.current().accountRegion)
        assertFalse(store.current().session.renewable)
    }

    @Test
    fun `довіряємо лише адресам Xiaomi`() {
        assertTrue(isXiaomiUrl("https://c3.lp.account.xiaomi.com/lp/s?k=1"))
        assertFalse(isXiaomiUrl("http://account.xiaomi.com/"))
        assertFalse(isXiaomiUrl("https://xiaomi.com.example.org/"))
        assertFalse(isXiaomiUrl("https://notmi.com/"))
    }

    @Test
    fun `QR-код малюється за клітинками`() {
        val bitmap = qrBitmap(listOf("01", "10"), scale = 3)
        assertEquals(6, bitmap.width)
        assertEquals(Color.WHITE, bitmap.getPixel(2, 2))
        assertEquals(Color.BLACK, bitmap.getPixel(3, 2))
        assertEquals(Color.BLACK, bitmap.getPixel(2, 3))
        assertEquals(Color.WHITE, bitmap.getPixel(5, 5))
    }
}
