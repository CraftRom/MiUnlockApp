package com.miunlock.app.service

import com.miunlock.app.data.NightQuota
import com.miunlock.app.data.XiaomiApi
import com.miunlock.app.domain.ApplyResult
import com.miunlock.app.domain.Credentials
import com.miunlock.app.domain.ProxySettings
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SubmitterTest {
    private val server = MockWebServer()
    private val credentials = Credentials(serviceToken = "t", deviceId = "d")
    private val arrivals = CopyOnWriteArrayList<Long>()

    @Before
    fun start() = server.start()

    @After
    fun stop() = server.shutdown()

    private fun answer(result: Int, delayMs: Long = 0) =
        MockResponse().setBody("""{"code":0,"data":{"apply_result":$result}}""").setHeadersDelay(delayMs, TimeUnit.MILLISECONDS)

    /** @param replies відповіді на заявки за порядком; прогрів відповідає завжди. */
    private fun send(vararg replies: MockResponse, retryForMs: Long = 60_000): Pair<ApplyResult, Long> = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method != "POST") return MockResponse().setBody("{}")
                arrivals += System.nanoTime()
                return replies[minOf(arrivals.size, replies.size) - 1]
            }
        }
        val api = XiaomiApi(server.url("").toString().trimEnd('/'))
        api.warmUp()
        api.warmUp(samples = 1, lane = XiaomiApi.BACKUP_LANE)
        val target = System.nanoTime() + 200_000_000
        Submitter(api, retryForMs).send(credentials, ProxySettings(), backupAfterMs = 300) { target - System.nanoTime() } to target
    }

    @Test
    fun `вчасна відповідь — одна заявка, і не раніше розрахунку`() {
        val (result, target) = send(answer(3))
        assertEquals(3, result.code)
        assertEquals(1, arrivals.size)
        assertTrue("раніше на ${target - arrivals[0]} нс", arrivals[0] >= target)
    }

    @Test
    fun `завмерле з’єднання перекриває запасна заявка`() {
        val (result, target) = send(answer(6, delayMs = 1_500), answer(1))
        assertTrue(result.successful)
        assertEquals(2, arrivals.size)
        assertTrue((arrivals[1] - target) / 1_000_000 in 290..1_000)
    }

    @Test
    fun `повтори не чекають на завмерле з’єднання, якщо запасне впало`() {
        val (result, target) = send(answer(3, delayMs = 4_000), MockResponse().setResponseCode(502), answer(1))
        assertTrue(result.successful)
        assertEquals(3, arrivals.size)
        assertTrue((arrivals[2] - target) / 1_000_000 < 2_000)
        assertTrue("чекали на завмерле", (System.nanoTime() - target) / 1_000_000 < 2_500)
    }

    @Test
    fun `відповідь основної завершує повтори`() {
        val broken = MockResponse().setResponseCode(502)
        val (result, _) = send(answer(3, delayMs = 1_200), broken)
        assertEquals(3, result.code)
        val sent = arrivals.size
        Thread.sleep(1_500)
        assertEquals(sent, arrivals.size)
    }

    @Test
    fun `спроби, що не дійшли до сервера, межі не вичерпують`() = runBlocking {
        val quota = NightQuota()
        val closed = MockWebServer().apply { start() }
        val url = closed.url("").toString().trimEnd('/')
        closed.shutdown()
        runCatching { Submitter(XiaomiApi(url), retryForMs = 1_500, quota = quota).resend(credentials, ProxySettings()) }
        assertFalse(quota.isSpent)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = answer(1)
        }
        val api = XiaomiApi(server.url("").toString().trimEnd('/'))
        repeat(3) { assertTrue(Submitter(api, quota = quota).resend(credentials, ProxySettings()).successful) }
        assertTrue(quota.isSpent)
    }

    @Test
    fun `вирок першої важливіший за «спробуйте за хвилину» запасної`() {
        assertEquals(3, send(answer(3, delayMs = 1_000), answer(6)).first.code)
    }

    @Test
    fun `після помилок сервера заявка повторюється`() {
        val broken = MockResponse().setResponseCode(502)
        assertTrue(send(broken, broken, answer(1)).first.successful)
        assertEquals(3, arrivals.size)
    }

    @Test
    fun `повтори не тривають вічно`() {
        val failure = runCatching { send(MockResponse().setResponseCode(502), retryForMs = 1_000) }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertEquals("сервер не має отримати більше трьох заявок", 3, arrivals.size)
    }
}
