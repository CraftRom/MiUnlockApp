package com.miunlock.app.data

import com.miunlock.app.domain.ApplyResult
import com.miunlock.app.domain.Credentials
import com.miunlock.app.domain.FollowUp
import com.miunlock.app.domain.ProxySettings
import com.miunlock.app.domain.StateResult
import com.miunlock.app.domain.SubmitTiming
import com.miunlock.app.domain.isNearbyHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Dns
import okhttp3.EventListener
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Credentials as OkHttpCredentials
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import android.os.SystemClock
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

/** @param route мережа для основного з’єднання; null — звичайна для телефона. */
class XiaomiApi(baseUrl: String = "https://sgp-api.buy.mi.com", private val route: () -> Route? = { null }) {
    private val stateUrl = "$baseUrl/bbs/api/global/user/bl-switch/state"
    /** Порожня відповідь без сесії та бази: її час — це майже чистий шлях мережею. */
    private val pingUrl = "$baseUrl/"
    private val applyUrl = "$baseUrl/bbs/api/global/apply/bl-auth"

    /**
     * Статус аккаунта в Mi Community.
     *
     * Только общий путь `bbs/api/global`: региональные (`/ru/`, `/in/`…)
     * существуют, но нашу сессию не принимают — отвечают `100004 need login`,
     * потому что она выдана под `18n_bbs_global`. Проверено на живом ответе.
     */
    suspend fun checkState(
        credentials: Credentials,
        proxy: ProxySettings = ProxySettings(),
    ): StateResult = withContext(Dispatchers.IO) {
        // Отпечаток сессии: по нему видно, ТОЙ ЛИ учёткой спросили статус.
        DebugLog.add(
            "state сесія: deviceId …${credentials.deviceId.takeLast(6)}, " +
                "uid ${credentials.userId.ifBlank { "?" }}, " +
                "токен ${credentials.serviceToken.length} симв., клієнт ${credentials.versionName}/${credentials.versionCode}",
        )
        DebugLog.add("Xiaomi state request через ${routeName(proxy)}")
        val request = Request.Builder().url(stateUrl).headers(credentials).get().build()
        client(proxy).newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            // Тело — единственное, что объясняет статус: без него приходится
            // гадать по коду, а человеку нечего показать.
            DebugLog.add("Xiaomi state response: HTTP ${response.code}, ${raw.length} байт: ${raw.take(300)}")
            if (!response.isSuccessful) {
                DebugLog.error(LogTag.API, "state HTTP ${response.code}: ${raw.take(400)}")
                error("HTTP ${response.code}")
            }
            parseState(JSONObject(raw))
        }
    }

    /**
     * Відкриває з’єднання заздалегідь: воно лишається в пулі, і заявка йде без DNS, TCP і TLS.
     * Замірів не робить; якщо з’єднання виявилося мертвим, один раз відкриває нове.
     */
    suspend fun warmUp(
        proxy: ProxySettings = ProxySettings(),
        timeoutMs: Long = 2_500,
        lane: Int = MAIN_LANE,
    ): Boolean = withContext(Dispatchers.IO) {
        repeat(2) { if (tryPing(proxy, timeoutMs, lane) != null) return@withContext true }
        false
    }

    /**
     * Заміри по відкритому з’єднанню. Загублений запит заміру не обриває: втрати
     * кажуть про мережу не менше, ніж сама затримка.
     * @param budgetMs після цього часу нових запитів не починаємо.
     */
    suspend fun roundTrips(
        proxy: ProxySettings,
        samples: Int = CHECK_SAMPLES,
        timeoutMs: Long = 2_500,
        budgetMs: Long = 6_000,
    ): PingSeries = withContext(Dispatchers.IO) {
        val rtts = mutableListOf<Int>()
        var lost = 0
        var opened = false
        val started = System.nanoTime()
        while (rtts.size < samples && lost <= MAX_LOST && (System.nanoTime() - started) / 1_000_000 < budgetMs) {
            val rtt = tryPing(proxy, timeoutMs, MAIN_LANE)
            when {
                rtt == null -> {
                    lost++
                    // Після збою наступний запит відкриє з’єднання наново.
                    opened = false
                }
                // Перший запит відкриває з’єднання, його час у розрахунок не йде.
                !opened -> opened = true
                else -> rtts += rtt
            }
        }
        DebugLog.add("Замір через ${routeName(proxy)}: RTT ${rtts.joinToString(", ").ifEmpty { "немає" }} мс, втрачено $lost")
        PingSeries(rtts, lost)
    }

    private fun tryPing(proxy: ProxySettings, timeoutMs: Long, lane: Int): Int? = runCatching { ping(proxy, timeoutMs, lane) }
        .onFailure { DebugLog.warn(LogTag.API, "запит без відповіді: ${it.message}") }
        .getOrNull()

    /** Мережу змінено: старі з’єднання мертві, і чекати на їхній тайм-аут не можна. */
    @Synchronized
    fun dropConnections(lane: Int? = null) = cachedClients.forEach { (key, cached) ->
        if (lane == null || lane == key) cached.second.connectionPool.evictAll()
    }

    /** Чи йдуть запити через мобільну мережу замість звичайної. */
    fun usesMobile(proxy: ProxySettings): Boolean = routeFor(proxy) != null

    private fun routeFor(proxy: ProxySettings): Route? = route().takeUnless { proxy.isEnabled && isNearbyHost(proxy.host) }

    /**
     * RTT ділиться навпіл, щоб дізнатися шлях до сервера. Час обробки в ньому
     * завищив би цей шлях, і заявка прийшла б раніше розрахунку — тому не `state`.
     */
    private fun ping(proxy: ProxySettings, timeoutMs: Long, lane: Int = MAIN_LANE): Int {
        val request = Request.Builder().url(pingUrl).get().build()
        val call = client(proxy, lane).newCall(request)
        call.timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS)
        val started = System.nanoTime()
        // Тело дочитываем до конца: иначе соединение не вернётся в пул.
        call.execute().use { it.body?.string() }
        return ((System.nanoTime() - started) / 1_000_000).toInt()
    }

    /**
     * Один замір годинника сервера: коли питали, скільки це тривало й яку
     * секунду сервер назвав. Сесія не потрібна — заголовок `Date` є в будь-якій відповіді.
     */
    suspend fun serverDate(proxy: ProxySettings, timeoutMs: Long): ServerDate? = withContext(Dispatchers.IO) {
        val call = client(proxy).newCall(Request.Builder().url(pingUrl).get().build())
        call.timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS)
        runCatching {
            val sent = SystemClock.elapsedRealtimeNanos()
            call.execute().use { response ->
                val received = SystemClock.elapsedRealtimeNanos()
                response.body?.string()
                response.headers.getDate("Date")?.let { ServerDate(sent, received, it.time) }
            }
        }.getOrNull()
    }

    /** Готовая к отправке заявка: собирается заранее, чтобы в полночь остался только `execute`. */
    fun prepareApply(credentials: Credentials, proxy: ProxySettings = ProxySettings(), lane: Int = MAIN_LANE, quota: NightQuota = NightQuota()): Call {
        val body = "{\"is_retry\":true}".toRequestBody(JSON)
        val request = Request.Builder().url(applyUrl).headers(credentials).post(body).tag(NightQuota::class.java, quota).build()
        return client(proxy, lane).newCall(request)
    }

    /** Отправляет заявку в текущем потоке. До ухода запроса ничего не пишет в журнал. */
    fun executeApply(call: Call): ApplyResult = call.execute().use { response ->
        val raw = response.body?.string().orEmpty()
        DebugLog.add("Відповідь на заявку Xiaomi: HTTP ${response.code}, ${raw.length} байт")
        if (!response.isSuccessful) {
            DebugLog.error(LogTag.API, "apply HTTP ${response.code}: ${raw.take(400)}")
            error("HTTP ${response.code}")
        }
        DebugLog.trace(LogTag.API, "apply body: ${raw.take(600)}")
        parseApply(JSONObject(raw))
    }

    suspend fun measureState(
        credentials: Credentials,
        proxy: ProxySettings,
        landingMs: Int = SubmitTiming.LANDING_MS,
    ): ConnectionCheck = withContext(Dispatchers.IO) {
        require(proxy.isValid) { "Вкажіть правильні адресу й порт проксі" }
        val state = checkState(credentials, proxy)
        val series = roundTrips(proxy, budgetMs = 15_000)
        if (series.samplesMs.isEmpty()) error("Xiaomi не відповідає")
        ConnectionCheck(state, SubmitTiming.advanceFor(series.samplesMs.min(), landingMs), series)
    }

    suspend fun checkProxy(proxy: ProxySettings): Boolean = withContext(Dispatchers.IO) {
        require(proxy.isEnabled && proxy.isValid) { "Вкажіть правильні адресу й порт проксі" }
        val request = Request.Builder().url(stateUrl).get().build()
        client(proxy).newCall(request).execute().use { response -> response.code in 100..599 }
    }

    private fun routeName(proxy: ProxySettings) = if (proxy.isEnabled) "${proxy.type.name} proxy" else "без проксі"

    /**
     * Один клиент на маршрут. Новый клиент на каждый запрос означал бы новый
     * пул соединений — и прогрев ничего бы не давал.
     *
     * [lane] — окреме з’єднання: HTTP/2 зводить усі запити клієнта в одне, і
     * якщо воно завмре, запасна заявка застрягла б разом з основною. Запасне завжди
     * у звичайній мережі телефона: якщо підведе мобільна, друга заявка піде через Wi-Fi.
     */
    private val cachedClients = HashMap<Int, Pair<ClientKey, OkHttpClient>>()

    private data class ClientKey(val proxy: ProxySettings, val route: Route?)

    @Synchronized
    private fun client(proxy: ProxySettings, lane: Int = MAIN_LANE): OkHttpClient {
        val key = ClientKey(proxy, if (lane == MAIN_LANE) routeFor(proxy) else null)
        cachedClients[lane]?.let { (known, client) ->
            if (known == key) return client
            client.connectionPool.evictAll()
        }
        return buildClient(key).also { cachedClients[lane] = key to it }
    }

    private fun buildClient(key: ClientKey): OkHttpClient {
        val proxy = key.proxy
        val builder = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .eventListener(SENT_COUNTER)
        key.route?.let { route ->
            builder.socketFactory(route.sockets).dns(object : Dns {
                override fun lookup(hostname: String) = route.resolve(hostname)
            })
        }
        if (!proxy.isEnabled) {
            return builder.build()
        }
        require(proxy.isValid) { "Вкажіть правильні адресу й порт проксі" }
        builder.proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress(proxy.host.trim(), proxy.port)))
        if (proxy.username.isNotBlank()) {
            builder.proxyAuthenticator { _, response ->
                if (response.request.header("Proxy-Authorization") != null) null
                else response.request.newBuilder()
                    .header("Proxy-Authorization", OkHttpCredentials.basic(proxy.username, proxy.password))
                    .build()
            }
        }
        return builder.build()
    }

    private fun Request.Builder.headers(c: Credentials): Request.Builder = apply {
        header("User-Agent", "okhttp/4.12.0")
        header("Accept", "application/json")
        header("Content-Type", "application/json; charset=utf-8")
        header(
            "Cookie",
            "new_bbs_serviceToken=${c.serviceToken};versionCode=${c.versionCode};" +
                "versionName=${c.versionName};deviceId=${c.deviceId};"
        )
    }

    internal fun parseState(root: JSONObject): StateResult {
        val code = root.optInt("code", -1)
        if (code != 0) return StateResult(-1, errorMessage(code, serverMessage(root)))
        val data = root.optJSONObject("data") ?: return StateResult(-1, "Порожня відповідь сервера")
        val deadline = deadlineText(data)
        // Xiaomi отвечает парой is_pass + button_state. Разбираем все
        // сочетания явно: домысливать статус нельзя, иначе человеку
        // показывается причина, которой сервер не называл.
        val isPass = data.optInt("is_pass", -1)
        val buttonState = data.optInt("button_state", -1)
        return when {
            isPass == 1 -> StateResult(1, "Доступ до розблокування вже отримано до $deadline", deadline, isPass, buttonState)
            isPass == 4 && buttonState == 1 -> StateResult(2, "Можна подати заявку", deadline, isPass, buttonState)
            isPass == 4 && buttonState == 2 -> StateResult(3, "Помилка акаунта. Повторіть після $deadline", deadline, isPass, buttonState, deadlineOf(data))
            isPass == 4 && buttonState == 3 -> StateResult(4, "Акаунт створено менше 30 днів тому", deadline, isPass, buttonState)
            else -> StateResult(
                5,
                "Xiaomi повернула незнайомий статус (is_pass=$isPass, button_state=$buttonState). Перевірте заявку в Mi Community",
                deadline,
                isPass,
                buttonState,
            )
        }
    }

    internal fun parseApply(root: JSONObject): ApplyResult {
        val serverTime = root.optLong("ts", 0).takeIf { it > 0 }?.let(Instant::ofEpochSecond)
        val code = root.optInt("code", -1)
        // 100003 Xiaomi отдаёт, когда заявка, вероятно, уже принята: явного
        // подтверждения нет, но и отказа тоже. Это не ошибка — настоящий
        // ответ даёт проверка статуса аккаунта.
        if (code == CODE_MAYBE_APPLIED) {
            return ApplyResult(
                code = 7,
                message = "Xiaomi не підтвердила заявку явно. Перевіряю статус акаунта…",
                serverTime = serverTime,
                needsStateCheck = true,
                followUp = FollowUp.AFTER_PAUSE,
            )
        }
        if (code != 0) {
            return ApplyResult(
                code = -1,
                message = errorMessage(code, serverMessage(root)),
                serverTime = serverTime,
                followUp = if (code in REJECTED_CODES) FollowUp.NONE else FollowUp.AT_ONCE,
                banned = code == CODE_BANNED,
            )
        }
        val data = root.optJSONObject("data")
            ?: return ApplyResult(-1, "Порожня відповідь сервера", serverTime, followUp = FollowUp.AT_ONCE)
        val applyResult = data.optInt("apply_result", -1)
        return when (applyResult) {
            1 -> ApplyResult(1, "Заявку успішно подано", serverTime, true)
            2, 4 -> ApplyResult(2, "Помилка акаунта. Повторіть після ${deadlineText(data)}", serverTime, blockedUntil = deadlineOf(data))
            3 -> ApplyResult(3, "Ліміт заявок вичерпано. Повторіть після ${deadlineText(data).removeSuffix(BEIJING_MARK)}$BEIJING_MARK", serverTime)
            // Остальные значения Xiaomi не описал. Гадать «отклонена» или
            // «повторите позже» нельзя — отправляем человека к статусу заявки.
            else -> ApplyResult(
                6,
                "Xiaomi не назвала результат (apply_result=$applyResult). Перевіряю статус акаунта…",
                serverTime,
                needsStateCheck = true,
                followUp = FollowUp.AFTER_PAUSE,
            )
        }
    }

    private fun deadlineOf(data: JSONObject): Instant? =
        data.optLong("deadline", 0).takeIf { it > 0 }?.let(Instant::ofEpochSecond)

    /** Xiaomi пише «01/03» про 3 січня, а в нас це читається як 1 березня: беремо повну дату з мітки часу. */
    private fun deadlineText(data: JSONObject): String =
        deadlineOf(data)?.atZone(SubmitTiming.BEIJING)?.format(DEADLINE_FORMAT)?.plus(BEIJING_MARK)
            ?: data.optString("deadline_format")

    /** Текст ошибки Xiaomi: в разных ответах он лежит в `msg` или `message`. */
    private fun serverMessage(root: JSONObject): String =
        root.optString("msg").ifBlank { root.optString("message") }.ifBlank { "Помилка API" }

    private fun errorMessage(code: Int, fallback: String): String = when (code) {
        100001 -> "Помилка параметрів"
        100002 -> "Помилка CSRF-токена"
        100003 -> "Операцію не виконано"
        100004, 10004 -> NEEDS_LOGIN
        CODE_BANNED -> "Акаунт заблоковано"
        else -> "$fallback (код $code)"
    }

    companion object {
        /** Сесія Mi Community скінчилася; за цим текстом її впізнають служба та екран. */
        const val NEEDS_LOGIN = "Потрібен повторний вхід"
        const val MAIN_LANE = 0
        const val BACKUP_LANE = 1
        private const val CODE_MAYBE_APPLIED = 100003
        private const val CODE_BANNED = 100009

        /** Сервер розглянув запит і відмовив: та сама заявка вдруге дасть те саме. */
        private val REJECTED_CODES = setOf(100001, 100002, CODE_BANNED)
        private const val BEIJING_MARK = " (GMT+8)"
        private val DEADLINE_FORMAT = DateTimeFormatter.ofPattern("dd.MM.yyyy")

        /** Рахує в клієнті, а не поруч із викликом: OkHttp уміє повторити запит сам. */
        private val SENT_COUNTER = object : EventListener() {
            override fun requestBodyEnd(call: Call, byteCount: Long) {
                call.request().tag(NightQuota::class.java)?.onSent()
            }
        }
        private const val CHECK_SAMPLES = 8
        private const val MAX_LOST = 2
        private val JSON = "application/json; charset=utf-8".toMediaType()
    }
}

data class ConnectionCheck(val state: StateResult, val recommendedDelayMs: Int, val series: PingSeries)

/** @param lost запити, на які відповіді не було. */
data class PingSeries(val samplesMs: List<Int>, val lost: Int = 0)
