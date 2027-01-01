package com.miunlock.app.data

import android.net.ConnectivityManager
import androidx.test.core.app.ApplicationProvider
import com.miunlock.app.MiUnlockApp
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31, 37])
class MobileLinkTest {
    private val app = ApplicationProvider.getApplicationContext<MiUnlockApp>()
    private val requests get() = shadowOf(app.getSystemService(ConnectivityManager::class.java)).networkCallbacks
    private val link = MobileLink(app)

    @Test
    fun `мережу тримаємо, доки є хоч один власник`() = runBlocking {
        val idle = requests.size
        val waiting = async { link.hold("служба") }
        while (requests.size == idle) delay(10)
        val callback = requests.last()
        val network = ShadowNetwork.newInstance(7)
        callback.onAvailable(network)
        assertNotNull(waiting.await())
        assertNotNull(link.hold("екран"))
        assertEquals("друге прохання нової мережі не просить", idle + 1, requests.size)
        link.release("екран")
        assertNotNull(link.route)
        link.release("служба")
        assertNull(link.route)
        assertEquals(idle, requests.size)
        callback.onAvailable(network)
        assertNull("запізніла відповідь системи вже ні до чого", link.route)
    }

    @Test
    fun `мережу, що не відповідає, пропускаємо до наступного разу`() = runBlocking {
        val first = async { link.hold(this@MobileLinkTest) }
        while (requests.isEmpty()) delay(10)
        requests.last().onAvailable(ShadowNetwork.newInstance(7))
        first.await()
        link.skip()
        assertNull(link.hold(this@MobileLinkTest))
        link.release(this@MobileLinkTest)
        val again = async { link.hold(this@MobileLinkTest) }
        while (requests.isEmpty()) delay(10)
        requests.last().onAvailable(ShadowNetwork.newInstance(8))
        assertNotNull(again.await())
        link.release(this@MobileLinkTest)
    }
}
