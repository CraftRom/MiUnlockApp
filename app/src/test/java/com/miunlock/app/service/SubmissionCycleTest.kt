package com.miunlock.app.service

import android.content.Intent
import android.os.Looper
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import com.miunlock.app.MiUnlockApp
import com.miunlock.app.auth.CommunitySession
import com.miunlock.app.auth.RenewedToken
import com.miunlock.app.auth.SessionSource
import com.miunlock.app.data.ClockAnchor
import com.miunlock.app.data.FakeMobileLink
import com.miunlock.app.data.FakeRoute
import com.miunlock.app.data.TimeSync
import com.miunlock.app.data.XiaomiApi
import com.miunlock.app.domain.AccountCheck
import com.miunlock.app.domain.Credentials
import com.miunlock.app.domain.ProxySettings
import com.miunlock.app.domain.RunPhase
import com.miunlock.app.domain.SubmitTiming
import com.miunlock.app.domain.Transport
import java.time.Duration
import java.time.Instant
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
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

/**
 * Справжня служба від запуску до відповіді Xiaomi; підмінено лише сервер і точний час.
 *
 * Не sdk 34: тест веде системний годинник уперед, і в спільному середовищі
 * тести екранів після нього не отримували б кадрів.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class SubmissionCycleTest {
    private val app = ApplicationProvider.getApplicationContext<MiUnlockApp>()
    private val store = app.container.settingsStore
    private val server = MockWebServer()
    private val midnight = Instant.parse("2026-12-23T16:00:00Z")
    private lateinit var clock: ClockAnchor
    private var startedAt = Instant.MAX
    private val cookies = CopyOnWriteArrayList<String>()
    private lateinit var service: ServiceController<UnlockService>

    /** Момент приходу кожної заявки відносно півночі, мс. */
    private val arrivals = CopyOnWriteArrayList<Long>()
    /** Скільки лишалося до півночі, коли приходив кожен запит для заміру, мс. */
    private val pings = CopyOnWriteArrayList<Long>()
    @Volatile private var state = CAN_APPLY
    @Volatile private var answerDelayMs = 0L
    @Volatile private var stateBroken = false
    /** Відповіді на перші заявки; далі діє [verdict]. */
    private val firstAnswers = CopyOnWriteArrayList<String>()
    @Volatile private var verdict = """{"apply_result":3,"deadline_format":"12/25"}"""

    @Before
    fun prepare() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (stateBroken && request.path.orEmpty().endsWith("/state")) return MockResponse().setBody("""{"code":100004}""")
                if (request.path == "/") pings += clock.nanosUntil(midnight) / 1_000_000
                if (request.method != "POST") return MockResponse().setBody("""{"code":0,"data":$state}""")
                cookies += request.getHeader("Cookie").orEmpty()
                arrivals += -clock.nanosUntil(midnight) / 1_000_000
                firstAnswers.getOrNull(arrivals.size - 1)?.let { return MockResponse().setBody(it) }
                return MockResponse().setBody("""{"code":0,"ts":${midnight.epochSecond},"data":$verdict}""")
                    .setHeadersDelay(answerDelayMs, TimeUnit.MILLISECONDS)
            }
        }
        server.start()
        app.container.api = XiaomiApi(server.url("").toString().trimEnd('/'))
        app.container.timeSync = object : TimeSync() {
            override suspend fun sync() = clock
        }
        runBlocking {
            store.markRunning(false)
            store.setLandingMs(40)
            // Лічильник ночі переживає службу, а сховище тут спільне для всіх тестів.
            store.setSentAt(0, 0)
            store.setLastAnswer(null)
            store.update { copy(credentials = Credentials("token", "device"), repeatDaily = true, preferMobile = false) }
        }
    }

    @After
    fun finish() {
        service.get().onStartCommand(Intent(app, UnlockService::class.java).setAction(UnlockService.ACTION_STOP), 0, 9)
        await(5) { !runBlocking { store.isArmed() } }
        service.destroy()
        server.shutdown()
    }

    private fun startBefore(secondsLeft: Long, action: String = UnlockService.ACTION_START) {
        startedAt = Instant.now()
        val start = midnight.minusSeconds(secondsLeft)
        clock = ClockAnchor(start.epochSecond * 1_000_000_000L, SystemClock.elapsedRealtimeNanos(), synchronized = true)
        service = Robolectric.buildService(
            UnlockService::class.java, Intent(app, UnlockService::class.java).setAction(action),
        ).create()
        service.startCommand(0, 1)
    }

    /** Годинник Robolectric стоїть сам по собі — ведемо його разом зі справжнім. */
    private fun await(seconds: Int, done: () -> Boolean): Boolean {
        var last = System.nanoTime()
        val end = last + seconds * 1_000_000_000L
        while (System.nanoTime() < end) {
            Thread.sleep(2)
            val now = System.nanoTime()
            ShadowSystemClock.advanceBy(Duration.ofNanos(now - last))
            last = now
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return true
        }
        return false
    }

    private val phase get() = UnlockService.snapshot.value

    /** Стан служби статичний і міг лишитися від попереднього тесту, тому дивимося й на час. */
    private fun waitingForNextDay() = phase.lastUpdated > startedAt && phase.phase == RunPhase.WAITING &&
        phase.target?.isAfter(midnight) == true

    @Test
    fun `заявка приходить одразу після півночі, а після «ліміту» чекає завтра`() {
        startBefore(12)
        assertTrue("${phase.phase} ${phase.message}", await(25) { arrivals.isNotEmpty() && waitingForNextDay() })
        assertEquals(1, arrivals.size)
        assertTrue("прийшла через ${arrivals[0]} мс", arrivals[0] in 10..150)
        assertEquals(35, runBlocking { store.landingMs() })
        assertTrue(runBlocking { store.isArmed() })
        val answer = runBlocking { store.current() }.lastAnswer
        assertEquals("Ліміт заявок вичерпано. Повторіть після 12/25 (GMT+8)", answer?.message)
        assertEquals(true, answer?.unexplained)
    }

    @Test
    fun `нерозглянуту заявку надсилає ще раз тієї ж ночі`() {
        firstAnswers += """{"code":100004,"msg":"need login"}"""
        verdict = """{"apply_result":1}"""
        startBefore(12)
        assertTrue("${phase.phase} ${phase.message}", await(30) { arrivals.size == 2 && phase.phase == RunPhase.SUCCESS })
    }

    @Test
    fun `ліміт до півночі за часом сервера — вчорашній, заявка йде знову`() {
        firstAnswers += """{"code":0,"ts":${midnight.epochSecond - 1},"data":$verdict}"""
        verdict = """{"apply_result":1}"""
        startBefore(12)
        assertTrue("${phase.phase} ${phase.message}", await(30) { arrivals.size == 2 && phase.phase == RunPhase.SUCCESS })
        assertEquals(80, runBlocking { store.landingMs() })
    }

    @Test
    fun `дві ранні відповіді поспіль не з’їдають спробу`() {
        repeat(2) { firstAnswers += """{"code":0,"ts":${midnight.epochSecond - 1},"data":$verdict}""" }
        verdict = """{"apply_result":1}"""
        startBefore(12)
        assertTrue("${phase.phase} ${phase.message}", await(30) { arrivals.size == 3 && phase.phase == RunPhase.SUCCESS })
        assertTrue("остання через ${arrivals[2]} мс", arrivals[2] < 2_000)
    }

    @Test
    fun `вхід перед самою північчю враховано`() {
        startBefore(12)
        assertTrue(await(5) { phase.lastUpdated > startedAt && phase.phase == RunPhase.WAITING })
        runBlocking { store.update { copy(credentials = Credentials("fresh", "device")) } }
        assertTrue(await(25) { arrivals.isNotEmpty() && waitingForNextDay() })
        assertTrue(cookies[0], "new_bbs_serviceToken=fresh;" in cookies[0])
    }

    @Test
    fun `служба, що ожила щойно після півночі, подає заявку одразу`() {
        runBlocking {
            store.markRunning(true)
            store.setArmedFor(System.currentTimeMillis() - 5_000)
        }
        verdict = """{"apply_result":1}"""
        startBefore(-5, UnlockService.ACTION_WAKE)
        assertTrue("${phase.phase} ${phase.message}", await(15) { arrivals.size == 1 && phase.phase == RunPhase.SUCCESS })
    }

    @Test
    fun `вбита посеред подачі служба продовжує рахунок заявок, а не починає новий`() {
        runBlocking {
            store.markRunning(true)
            store.setArmedFor(System.currentTimeMillis() - 5_000)
            store.setSentAt(midnight.toEpochMilli(), 2)
        }
        repeat(9) { firstAnswers += """{"code":500,"msg":"busy"}""" }
        startBefore(-5, UnlockService.ACTION_WAKE)
        assertTrue("${phase.phase} ${phase.message}", await(25) { waitingForNextDay() })
        assertEquals("третя заявка ночі — остання", 1, arrivals.size)
        assertEquals(3, runBlocking { store.sentAt(midnight.toEpochMilli()) })
    }

    @Test
    fun `вичерпаної ночі заявка більше не йде`() {
        runBlocking {
            store.markRunning(true)
            store.setArmedFor(System.currentTimeMillis() - 5_000)
            store.setSentAt(midnight.toEpochMilli(), 3)
        }
        startBefore(-5, UnlockService.ACTION_WAKE)
        assertTrue("${phase.phase} ${phase.message}", await(15) { waitingForNextDay() })
        assertEquals(0, arrivals.size)
        assertTrue(runBlocking { store.isArmed() })
    }

    @Test
    fun `випадкова помилка не скасовує плану`() {
        var failures = 2
        val exact = app.container.timeSync
        app.container.timeSync = object : TimeSync() {
            override suspend fun sync(): ClockAnchor = if (failures-- > 0) error("збій диска") else exact.sync()
        }
        startBefore(120)
        assertTrue("${phase.phase} ${phase.message}", await(60) { phase.lastUpdated > startedAt && phase.phase == RunPhase.WAITING })
        assertTrue(runBlocking { store.isArmed() })
    }

    @Test
    fun `давно пропущена північ — чекаємо наступної`() {
        runBlocking {
            store.markRunning(true)
            store.setArmedFor(System.currentTimeMillis() - 3_600_000)
        }
        startBefore(-3_600, UnlockService.ACTION_WAKE)
        assertTrue("${phase.phase} ${phase.message}", await(15) { waitingForNextDay() })
        assertEquals(0, arrivals.size)
    }

    @Test
    fun `збій сервера не припиняє щоденних спроб, а повторів небагато`() {
        repeat(9) { firstAnswers += """{"code":500,"msg":"busy"}""" }
        startBefore(12)
        assertTrue("${phase.phase} ${phase.message}", await(40) { arrivals.isNotEmpty() && waitingForNextDay() })
        assertEquals(3, arrivals.size)
        assertTrue(runBlocking { store.isArmed() })
    }

    @Test
    fun `дозвіл завершує роботу`() {
        verdict = """{"apply_result":1}"""
        startBefore(12)
        assertTrue("${phase.phase} ${phase.message}", await(25) { arrivals.isNotEmpty() && phase.lastUpdated > startedAt && phase.phase == RunPhase.SUCCESS })
        assertTrue(await(5) { !runBlocking { store.isArmed() } })
    }

    @Test
    fun `під час блокування заявка не йде, а очікування триває`() {
        state = """{"is_pass":4,"button_state":2,"deadline_format":"2027/01/04"}"""
        startBefore(303)
        assertTrue("${phase.phase} ${phase.message}", await(20) { waitingForNextDay() })
        assertEquals(0, arrivals.size)
        assertTrue(runBlocking { store.isArmed() })
    }

    @Test
    fun `за хвилини до подачі затримка вимірюється й видна`() {
        app.container.timing.value = null
        app.container.account.value = null
        startBefore(122)
        assertTrue("${phase.phase} ${phase.message}", await(15) { app.container.timing.value != null })
        val timing = app.container.timing.value!!
        assertEquals(5, timing.samplesMs.size)
        assertEquals(SubmitTiming.advanceFor(timing.rttMs, 40), timing.advanceMs)
        assertEquals(AccountCheck.Verdict.CAN_APPLY, app.container.account.value?.verdict)
        assertEquals(0, arrivals.size)
    }

    @Test
    fun `перед самим надсиланням затримку вже не міряють`() {
        startBefore(39)
        assertTrue("${phase.phase} ${phase.message}", await(55) { arrivals.isNotEmpty() && waitingForNextDay() })
        assertTrue("прийшла через ${arrivals[0]} мс", arrivals[0] in 10..150)
        // Лишаються два запити, що тримають відкритими основне й запасне з’єднання.
        assertEquals("$pings", 2, pings.count { it in 1..15_000 })
        assertTrue("$pings", pings.any { it > 20_000 })
    }

    @Test
    fun `дозвіл, що з’явився після «ліміту», помічено без нової заявки`() {
        startBefore(12)
        assertTrue("${phase.phase} ${phase.message}", await(25) { arrivals.isNotEmpty() && waitingForNextDay() })
        state = """{"is_pass":1,"button_state":0,"deadline_format":"2027/01/05"}"""
        ShadowSystemClock.advanceBy(Duration.ofMinutes(11))
        // Телефон спав, таймери стояли: очікування будить сторожовий будильник.
        service.get().onStartCommand(Intent(app, UnlockService::class.java).setAction(UnlockService.ACTION_WAKE), 0, 2)
        assertTrue("${phase.phase} ${phase.message}", await(25) { phase.phase == RunPhase.SUCCESS })
        assertEquals(1, arrivals.size)
    }

    private fun applyOverMobile(route: FakeRoute?): FakeMobileLink {
        runBlocking { store.update { copy(preferMobile = true) } }
        val link = FakeMobileLink(app, route)
        app.container.mobile = link
        app.container.api = XiaomiApi(server.url("").toString().trimEnd('/')) { link.route }
        return link
    }

    @Test
    fun `заявка йде мобільною мережею, а на час сну її відпущено`() {
        val mobile = FakeRoute()
        val link = applyOverMobile(mobile)
        startBefore(12)
        assertTrue("${phase.phase} ${phase.message}", await(25) { arrivals.isNotEmpty() && waitingForNextDay() })
        assertTrue("прийшла через ${arrivals[0]} мс", arrivals[0] in 10..150)
        assertEquals(1, arrivals.size)
        assertTrue(mobile.opened.get() > 0)
        assertEquals(Transport.CELLULAR, app.container.timing.value?.transport)
        assertTrue("мережа марно витрачає батарею", await(10) { !link.isOpen })
    }

    @Test
    fun `мобільна мережа, що зникла перед північчю, заявки не зриває`() {
        val mobile = FakeRoute()
        applyOverMobile(mobile)
        startBefore(25)
        assertTrue(await(12) { phase.lastUpdated > startedAt && phase.phase == RunPhase.WAITING })
        mobile.alive = false
        app.container.api.dropConnections()
        assertTrue("${phase.phase} ${phase.message}", await(35) { arrivals.isNotEmpty() && waitingForNextDay() })
        assertTrue("прийшла через ${arrivals[0]} мс", arrivals[0] in 10..150)
        assertEquals(1, arrivals.size)
    }

    @Test
    fun `без мобільного інтернету заявка йде звичайною мережею`() {
        applyOverMobile(null)
        startBefore(20)
        assertTrue("${phase.phase} ${phase.message}", await(35) { arrivals.isNotEmpty() && waitingForNextDay() })
        assertTrue("прийшла через ${arrivals[0]} мс", arrivals[0] in 10..150)
    }

    @Test
    fun `повільна відповідь сервера не дублює заявку`() {
        answerDelayMs = 2_400
        startBefore(12)
        assertTrue("${phase.phase} ${phase.message}", await(25) { waitingForNextDay() })
        assertEquals(1, arrivals.size)
    }

    @Test
    fun `після блокування показує ніч, коли заявка піде справді`() {
        val end = midnight.plus(Duration.ofDays(10))
        verdict = """{"apply_result":4,"deadline":${end.epochSecond},"deadline_format":"01/03"}"""
        startBefore(12)
        assertTrue("${phase.phase} ${phase.message}", await(25) { waitingForNextDay() && phase.target == end })
        assertTrue(phase.message, "03.01.2027" in phase.message)
        assertEquals(1, arrivals.size)
    }

    @Test
    fun `блокування, що закінчується цієї півночі, подачі не заважає`() {
        state = """{"is_pass":4,"button_state":2,"deadline":${midnight.epochSecond},"deadline_format":"12/24"}"""
        startBefore(12)
        assertTrue("${phase.phase} ${phase.message}", await(25) { arrivals.isNotEmpty() })
        assertTrue("прийшла через ${arrivals[0]} мс", arrivals[0] in 200..450)
    }

    @Test
    fun `сесія, яку застосунок відновив сам, блокування не скасовує`() {
        val end = midnight.plus(Duration.ofDays(10))
        state = """{"is_pass":4,"button_state":2,"deadline":${end.epochSecond}}"""
        runBlocking { store.saveLoginCookies("token", mapOf("passToken" to "p"), expiresAtMs = 1_000) }
        app.container.communitySession = CommunitySession(app, store, object : SessionSource {
            override suspend fun refresh(cookies: Map<String, String>, proxy: ProxySettings) = RenewedToken("renewed", null)
            override suspend fun region(cookies: Map<String, String>, proxy: ProxySettings) = "UA"
        }) { _, _ -> true }
        startBefore(4 * 3_600)
        assertTrue("сесію не відновлено", await(15) { runBlocking { store.current() }.credentials.serviceToken == "renewed" })
        assertFalse("блокування забуто", await(2) { phase.target != end })
        assertEquals(0, arrivals.size)
    }

    @Test
    fun `невдала перевірка не скасовує відомого блокування`() {
        state = """{"is_pass":4,"button_state":2,"deadline":${midnight.epochSecond + 864_000},"deadline_format":"01/03"}"""
        startBefore(303)
        assertTrue(await(5) { phase.lastUpdated > startedAt && phase.phase == RunPhase.WAITING })
        stateBroken = true
        assertTrue("${phase.phase} ${phase.message}", await(20) { (runBlocking { store.armedFor() } ?: 0) > System.currentTimeMillis() + 3_600_000 })
        assertEquals(0, arrivals.size)
    }

    private companion object {
        const val CAN_APPLY = """{"is_pass":4,"button_state":1}"""
    }
}
