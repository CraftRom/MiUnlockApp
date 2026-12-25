package com.miunlock.app.data

import com.miunlock.app.domain.Credentials
import com.miunlock.app.domain.ProxySettings
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class XiaomiApiConnectionTest {
    private val server = MockWebServer()
    private val credentials = Credentials(serviceToken = "t", deviceId = "d")
    private lateinit var api: XiaomiApi

    @Before
    fun start() {
        server.start()
        api = XiaomiApi(server.url("").toString().trimEnd('/'))
    }

    @After
    fun stop() = server.shutdown()

    @Test
    fun `заявка уходит по прогретому соединению`() = runBlocking {
        repeat(1) { server.enqueue(MockResponse().setBody("""{"code":0,"data":{}}""")) }
        server.enqueue(MockResponse().setBody("""{"code":0,"data":{"apply_result":3,"deadline_format":"12/24"}}"""))

        assertTrue(api.warmUp())
        val result = api.executeApply(api.prepareApply(credentials))

        assertEquals(3, result.code)
        assertFalse(result.successful)
        // sequenceNumber — номер запроса ВНУТРИ соединения: 0 значило бы новое.
        val requests = List(2) { server.takeRequest() }
        assertEquals(listOf(0, 1), requests.map { it.sequenceNumber })
        assertEquals("POST", requests.last().method)
        assertEquals("/bbs/api/global/apply/bl-auth", requests.last().path)
    }

    @Test
    fun `прогрев без ответа не роняет подачу`() = runBlocking {
        server.shutdown()
        assertFalse(api.warmUp(timeoutMs = 300))
        assertEquals(PingSeries(emptyList(), lost = 3), api.roundTrips(ProxySettings(), timeoutMs = 300))
    }

    @Test
    fun `загублений запит рахується, але заміру не обриває`() = runBlocking {
        server.enqueue(MockResponse())
        server.enqueue(MockResponse())
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        repeat(3) { server.enqueue(MockResponse()) }
        val series = api.roundTrips(ProxySettings(), samples = 3, timeoutMs = 400)
        assertEquals(1, series.lost)
        assertEquals(3, series.samplesMs.size)
    }

    @Test
    fun `після зміни мережі з’єднання відкривається наново`() = runBlocking {
        repeat(2) { server.enqueue(MockResponse()) }
        assertTrue(api.warmUp())
        api.dropConnections()
        assertTrue(api.warmUp())
        assertEquals(listOf(0, 0), List(2) { server.takeRequest().sequenceNumber })
    }
}
