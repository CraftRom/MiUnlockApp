package com.miunlock.app.data

import java.time.Instant
import com.miunlock.app.domain.FollowUp
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class XiaomiApiTest {
    private val api = XiaomiApi()

    @Test
    fun testParseStateIsPass() {
        val json = JSONObject("""
            {
                "code": 0,
                "data": {
                    "is_pass": 1,
                    "button_state": 1,
                    "deadline_format": "2027-08-06 00:00"
                }
            }
        """.trimIndent())
        val result = api.parseState(json)
        assertEquals(1, result.code)
        assertTrue(result.message.contains("вже отримано"))
    }

    @Test
    fun testParseStateKeepsRawFields() {
        // Поля сохраняются как есть: по ним разбираются чужие статусы,
        // и в журнал они попадают без догадок.
        val json = JSONObject("""{"code": 0, "data": {"is_pass": 1, "button_state": 1, "deadline_format": "2027-08-06 00:00"}}""")
        val result = api.parseState(json)
        assertEquals(1, result.isPass)
        assertEquals(1, result.buttonState)
        assertEquals("2027-08-06 00:00", result.deadline)
    }

    @Test
    fun testParseStateNotAppliedKeepsRawFields() {
        // «Можно подать заявку» — это is_pass=4/button_state=1, а не разрешение.
        val json = JSONObject("""{"code": 0, "data": {"is_pass": 4, "button_state": 1}}""")
        val result = api.parseState(json)
        assertEquals(2, result.code)
        assertEquals(4, result.isPass)
        assertEquals(1, result.buttonState)
    }

    @Test
    fun testParseApplyQuotaReached() {
        val json = JSONObject("""
            {
                "code": 0,
                "data": {
                    "apply_result": 3,
                    "deadline_format": "2026-08-07 00:00"
                },
                "ts": 1722979200
            }
        """.trimIndent())
        val result = api.parseApply(json)
        assertEquals(3, result.code)
        assertFalse(result.successful)
        assertTrue(result.message.contains("Ліміт заявок вичерпано"))
    }

    @Test
    fun testParseApplySuccess() {
        val json = JSONObject("""
            {
                "code": 0,
                "data": {
                    "apply_result": 1
                },
                "ts": 1722979200
            }
        """.trimIndent())
        val result = api.parseApply(json)
        assertEquals(1, result.code)
        assertTrue(result.successful)
        assertEquals("Заявку успішно подано", result.message)
    }

    /** 100003 — не отказ: Xiaomi не подтвердил и не отказал, правду даст статус. */
    @Test
    fun testParseApplyMaybeApplied() {
        val json = JSONObject("""{"code": 100003, "message": "system busy"}""")
        val result = api.parseApply(json)
        assertEquals(7, result.code)
        assertFalse(result.successful)
        assertTrue(result.needsStateCheck)
        assertTrue(result.message.contains("не підтвердила"))
    }

    /** Незнакомый apply_result нельзя называть отказом — только «проверяю статус». */
    @Test
    fun testParseApplyUnknownResultAsksForState() {
        val json = JSONObject("""{"code": 0, "data": {"apply_result": 9}}""")
        val result = api.parseApply(json)
        assertEquals(6, result.code)
        assertFalse(result.successful)
        assertTrue(result.needsStateCheck)
        assertTrue(result.message.contains("apply_result=9"))
    }

    /** Неизвестный код: текст берём из `message`, если `msg` нет. */
    @Test
    fun testParseApplyErrorUsesMessageField() {
        val json = JSONObject("""{"code": 100500, "message": "system busy"}""")
        val result = api.parseApply(json)
        assertEquals(-1, result.code)
        assertFalse(result.successful)
        assertTrue(result.message.contains("system busy"))
    }

    @Test
    fun testParseStateBlockedAccount() {
        val json = JSONObject("""
            {"code": 0, "data": {"is_pass": 4, "button_state": 2, "deadline_format": "2026-12-01 00:00"}}
        """.trimIndent())
        val result = api.parseState(json)
        assertEquals(3, result.code)
        assertTrue(result.message.contains("2026-12-01"))
    }

    /** Справжня відповідь: «01/03» — це 3 січня, північ за Пекіном. */
    @Test
    fun `блокування має повну дату й точний кінець`() {
        val data = """"deadline":1798905600,"deadline_format":"01/03""""
        val end = Instant.parse("2027-01-02T16:00:00Z")
        val answer = api.parseApply(JSONObject("""{"code":0,"data":{"apply_result":4,$data},"ts":1798041601}"""))
        assertEquals("Помилка акаунта. Повторіть після 03.01.2027 (GMT+8)", answer.message)
        assertEquals(end, answer.blockedUntil)
        val state = api.parseState(JSONObject("""{"code":0,"data":{"button_state":2,"is_pass":4,$data}}"""))
        assertEquals("Помилка акаунта. Повторіть після 03.01.2027 (GMT+8)", state.message)
        assertEquals(end, state.blockedUntil)
        val limit = api.parseApply(JSONObject("""{"code":0,"data":{"apply_result":3,$data}}"""))
        assertEquals("Ліміт заявок вичерпано. Повторіть після 03.01.2027 (GMT+8)", limit.message)
        assertEquals(null, limit.blockedUntil)
    }

    @Test
    fun testParseStateNewAccount() {
        val json = JSONObject("""{"code": 0, "data": {"is_pass": 4, "button_state": 3}}""")
        val result = api.parseState(json)
        assertEquals(4, result.code)
        assertTrue(result.message.contains("менше 30 днів"))
    }

    /** Незнакомое сочетание — это не «аккаунт молодой», а именно незнакомый статус. */
    @Test
    fun testParseStateUnknownCombination() {
        val json = JSONObject("""{"code": 0, "data": {"is_pass": 7, "button_state": 9}}""")
        val result = api.parseState(json)
        assertEquals(5, result.code)
        assertTrue(result.message.contains("is_pass=7"))
        assertTrue(result.message.contains("button_state=9"))
    }

    @Test
    fun `повторюємо лише нерозглянуті заявки`() {
        fun followUp(body: String) = api.parseApply(JSONObject(body)).followUp
        assertEquals(FollowUp.AT_ONCE, followUp("""{"code": 100004}"""))
        assertEquals(FollowUp.AT_ONCE, followUp("""{"code": 500, "msg": "busy"}"""))
        assertEquals(FollowUp.AT_ONCE, followUp("""{"code": 0}"""))
        assertEquals(FollowUp.AFTER_PAUSE, followUp("""{"code": 100003}"""))
        assertEquals(FollowUp.AFTER_PAUSE, followUp("""{"code": 0, "data": {"apply_result": 6}}"""))
        for (verdict in 1..4) assertEquals(FollowUp.NONE, followUp("""{"code": 0, "data": {"apply_result": $verdict}}"""))
        assertEquals(FollowUp.NONE, followUp("""{"code": 100001}"""))
        assertTrue(api.parseApply(JSONObject("""{"code": 100009}""")).banned)
    }
}
