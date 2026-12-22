package com.miunlock.app.data

import com.miunlock.app.domain.Credentials
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
        repeat(5) { server.enqueue(MockResponse().setBody("""{"code":0,"data":{}}""")) }
        server.enqueue(MockResponse().setBody("""{"code":0,"data":{"apply_result":3,"deadline_format":"12/24"}}"""))

        assertNotNull(api.warmUp(credentials))
        val result = api.executeApply(api.prepareApply(credentials))

        assertEquals(3, result.code)
        assertFalse(result.successful)
        // sequenceNumber — номер запроса ВНУТРИ соединения: 0 значило бы новое.
        val requests = List(6) { server.takeRequest() }
        assertEquals(listOf(0, 1, 2, 3, 4, 5), requests.map { it.sequenceNumber })
        assertEquals("POST", requests.last().method)
        assertEquals("/bbs/api/global/apply/bl-auth", requests.last().path)
    }

    @Test
    fun `прогрев без ответа не роняет подачу`() = runBlocking {
        server.shutdown()
        assertNull(api.warmUp(credentials, timeoutMs = 300))
    }
}
