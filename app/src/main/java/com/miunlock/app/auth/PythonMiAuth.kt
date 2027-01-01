package com.miunlock.app.auth

import android.content.Context
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import com.miunlock.app.data.DebugLog
import com.miunlock.app.data.LogLevel
import com.miunlock.app.data.LogTag
import com.miunlock.app.domain.ProxySettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Credentials as OkHttpCredentials
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.json.JSONArray
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

data class PythonLoginResult(
    val needsVerification: Boolean = false,
    val verificationMethods: List<String> = emptyList(),
)

/** Данные сервисной сессии Mi Account. */
data class ServiceLogin(
    val serviceToken: String,
    val deviceId: String,
    val userId: String,
    val ssecurity: String,
    val cookies: Map<String, String>,
    /** Домен сервиса, который Xiaomi назвал в STS. Токен привязан к нему. */
    val stsDomain: String = "",
    /** Строк токена, якщо Xiaomi його назвала. */
    val expiresAtMs: Long? = null,
)

/** Cookies входу відкривають акаунт, тож надсилаємо їх лише Xiaomi й лише зашифровано. */
internal fun isXiaomiUrl(url: String): Boolean {
    val parsed = url.toHttpUrlOrNull() ?: return false
    return parsed.isHttps && listOf("xiaomi.com", "mi.com", "miui.com").any { parsed.host == it || parsed.host.endsWith(".$it") }
}

data class QrLoginData(
    val loginUrl: String,
    val lp: String,
    val timeoutMs: Long,
    val tips: String,
    val cookieNames: List<String>,
    val cookieHeader: String,
)

data class QrAuthData(
    val value: String,
    val cookieNames: List<String>,
)

data class QrPollResult(
    val scanned: Boolean,
    val expired: Boolean,
)

/**
 * Вхід Xiaomi. Сесія та проксі в модулі Python спільні для всіх, а користуються ними і екрани, і служба:
 * тому виклики йдуть по одному, і кожен — через проксі свого власника.
 */
class PythonMiAuth(context: Context) {
    private val app = context.applicationContext

    @Volatile
    private var proxy = ProxySettings()

    private companion object {
        val turn = Mutex()
        var module: PyObject? = null
        var applied: ProxySettings? = null
    }

    /**
     * @param safeAddress включает проверку безопасного адреса. Сервис
     * разблокировки требует её включённой: от этого зависят `serviceParam`
     * и `_sign`, а с ними и приём кода подтверждения.
     */
    suspend fun login(
        user: String,
        password: String,
        sid: String,
        language: String,
        safeAddress: Boolean = false,
    ): PythonLoginResult {
        call("set_language", language)
        return callLogin("login", user, password, sid, if (safeAddress) "true" else "false")
    }

    /** Діє на всі наступні виклики цього об’єкта. */
    fun setProxy(value: ProxySettings) {
        proxy = value
    }

    suspend fun sendCode(method: String): JSONObject {
        val result = call("send_code", method)
        // Ответ проверки квоты пишем в лог целиком: без него не понять,
        // это настоящий лимит или сервер ответил ошибкой, а мы приняли её за ноль.
        if (result.has("quota")) {
            DebugLog.add(LogLevel.INFO, LogTag.AUTH, "квота $method: ${result.getJSONObject("quota")}")
        }
        // Запрет частых попыток отдаём наверх: там покажем, сколько ждать.
        if (result.optInt("retryAfter", 0) > 0) {
            DebugLog.add(LogLevel.WARN, LogTag.AUTH, "надсилання $method відкладено: ${result.optString("error")}")
            return result
        }
        requireOk(result)
        return result
    }

    /**
     * Остаток попыток по способам подтверждения. Сервер считает почту и SMS
     * отдельно, поэтому выбирать способ вслепую нельзя.
     */
    suspend fun quotas(methods: List<String>): Map<String, Int> = withContext(Dispatchers.IO) {
        val result = call("quotas", *methods.toTypedArray())
        requireOk(result)
        val raw = result.optJSONObject("quotas") ?: return@withContext emptyMap()
        buildMap {
            raw.keys().forEach { key ->
                val quota = raw.optJSONObject(key)
                DebugLog.add(LogLevel.INFO, LogTag.AUTH, "квота $key: $quota")
                val info = quota?.optString("info").orEmpty()
                put(key, info.toIntOrNull() ?: -1)
            }
        }
    }

    suspend fun verifyCode(method: String, code: String, sid: String): PythonLoginResult =
        callLogin("verify_code", method, code, sid)

    /** Страна аккаунта и его дата-центр — из официального ответа Xiaomi. */
    data class AccountZone(val region: String, val zone: String, val userId: String = "")

    /** @param cookies збережена сесія; без них — сесія щойно виконаного входу. */
    suspend fun accountZone(cookies: Map<String, String> = emptyMap()): AccountZone = withContext(Dispatchers.IO) {
        val result = call("account_zone", if (cookies.isEmpty()) "" else JSONObject(cookies as Map<*, *>).toString())
        if (!result.optBoolean("ok")) {
            DebugLog.warn(LogTag.AUTH, "регіон акаунта не отримано: ${result.optString("error")}")
            return@withContext AccountZone("", "")
        }
        AccountZone(result.optString("region"), result.optString("zone"), result.optString("userId"))
    }

    /** Новые cookies сервиса по сохранённой сессии: токен живёт около часа. */
    data class RefreshedSession(
        val cookies: Map<String, String>,
        val ssecurity: String,
        val token: String,
        val stsDomain: String = "",
        val expiresAtMs: Long? = null,
    )

    /** @throws SessionRefusedException Xiaomi вимагає новий вхід; null — не вдалося з іншої причини. */
    suspend fun refresh(sid: String, cookies: Map<String, String>): RefreshedSession? = withContext(Dispatchers.IO) {
        val payload = JSONObject(cookies as Map<*, *>).toString()
        val result = runCatching { call("refresh", sid, payload) }.getOrElse { error ->
            DebugLog.warn(LogTag.AUTH, "оновлення сесії не вдалося: ${error.message}")
            return@withContext null
        }
        if (!result.optBoolean("ok")) {
            val sts = result.optJSONArray("sts")
            val detail = (0 until (sts?.length() ?: 0)).mapNotNull { i ->
                sts!!.optJSONObject(i)?.let { e ->
                    "STS ${e.optString("variant")}: ${e.optInt("status")} → ${e.optString("finalHost")}" +
                        (if (e.optString("wwwAuth").isNotBlank()) " «${e.optString("wwwAuth")}»" else "") +
                        ", Set-Cookie [${e.optJSONArray("setCookie")?.let { a -> List(a.length()) { a.optString(it) } }?.joinToString().orEmpty()}]"
                }
            }
            DebugLog.warn(LogTag.AUTH, "сесію не оновлено: ${result.optString("error")}")
            detail.forEach { DebugLog.add(LogLevel.TRACE, LogTag.AUTH, it) }
            if (result.optBoolean("refused")) throw SessionRefusedException()
            return@withContext null
        }
        val fresh = result.optJSONObject("cookies")?.let { obj ->
            obj.keys().asSequence().associateWith { obj.optString(it) }
        }.orEmpty()
        val stsNames = result.optJSONArray("stsCookies")?.let { a ->
            List(a.length()) { a.optString(it) }
        }?.joinToString().orEmpty()
        DebugLog.add(
            LogLevel.INFO, LogTag.AUTH,
            "сесію оновлено: cookies ${fresh.size}, " +
                "токен ${if (result.optString("token").isEmpty()) "немає" else "є"}, " +
                "видав [$stsNames], домен ${result.optString("stsDomain").ifBlank { "?" }}",
        )
        RefreshedSession(fresh, result.optString("ssecurity"), result.optString("token"), result.optString("stsDomain"), result.expiry())
    }

    /** Полный набор данных сервисной сессии — нужен режиму разблокировки. */
    suspend fun exchangeFull(sid: String): ServiceLogin {
        val result = call("exchange", sid)
        // Диагностика обмена: какие варианты запроса пробовали и что ответил сервер.
        result.optJSONObject("debug")?.let { d ->
            val attempts = d.optJSONArray("attempts")?.let { arr ->
                (0 until arr.length()).joinToString("; ") { i ->
                    val a = arr.optJSONObject(i)
                    if (a == null) "" else {
                        "${a.optString("variant")}: код ${a.opt("code")} " +
                            "nonce ${a.optBoolean("nonce")} ssecurity ${a.optBoolean("ssecurity")} " +
                            "result ${a.opt("result")}"
                    }
                }
            }.orEmpty()
            DebugLog.add(
                LogLevel.INFO,
                LogTag.AUTH,
                "обмін $sid: ключ ${d.optString("keySource")}, cookies ${d.opt("cookies")} | $attempts",
            )
            DebugLog.add(
                LogLevel.INFO,
                LogTag.AUTH,
                "перевірка особи: securityStatus ${d.optInt("securityStatus")}, " +
                    "потрібне підтвердження " +
                    if (d.optString("notification").isBlank()) "немає" else "так — ${d.optString("notification")}",
            )
            if (d.has("stsStatus") || d.has("sts")) {
                val names = d.optJSONArray("stsCookies")?.let { a -> List(a.length()) { a.optString(it) } }
                    ?.joinToString().orEmpty()
                val params = d.optJSONArray("locationParams")?.let { a ->
                    List(a.length()) { a.optString(it) }
                }?.joinToString().orEmpty()
                DebugLog.add(
                    LogLevel.INFO, LogTag.AUTH,
                    "STS $sid: HTTP ${d.optInt("stsStatus")}, cookies [$names], " +
                        "токен сервісу ${if (d.optBoolean("serviceToken")) "є" else "немає"}, " +
                        "хост ${d.optString("locationHost")}${d.optString("locationPath")}, параметри [$params]",
                )
                d.optJSONObject("locationFlags")?.let { flags ->
                    val list = flags.keys().asSequence().sorted()
                        .joinToString(", ") { "$it=${flags.optString(it)}" }
                    if (list.isNotBlank()) {
                        DebugLog.add(LogLevel.INFO, LogTag.AUTH, "прапорці входу $sid: $list")
                    }
                }
                val sts = d.optJSONArray("sts")
                for (i in 0 until (sts?.length() ?: 0)) {
                    val e = sts!!.optJSONObject(i) ?: continue
                    if (e.has("error")) {
                        DebugLog.warn(LogTag.AUTH, "STS ${e.optString("variant")}: ${e.optString("error")}")
                        continue
                    }
                    val set = e.optJSONArray("setCookie")?.let { a ->
                        List(a.length()) { a.optString(it) }
                    }?.joinToString().orEmpty()
                    val sent = e.optJSONArray("sentMasked")?.let { a ->
                        List(a.length()) { a.optString(it) }
                    }?.joinToString().orEmpty()
                    DebugLog.add(
                        LogLevel.TRACE, LogTag.AUTH,
                        "STS ${e.optString("variant")}: ${e.optInt("status")} → ${e.optString("finalHost")}" +
                            (if (e.optString("wwwAuth").isNotBlank()) ", вимагає авторизацію «${e.optString("wwwAuth")}»" else "") +
                            ", тіло ${e.optInt("len")} байт, Set-Cookie [$set]",
                    )
                    // Отдельной строкой: что именно ушло на сервер. Без этого
                    // «401» не отличить от «cookie не та».
                    DebugLog.add(
                        LogLevel.TRACE, LogTag.AUTH,
                        "  надіслано [$sent], Cookie ${e.optInt("requestCookieLen")} байт, " +
                            "Location «${e.optString("location")}», тип «${e.optString("contentType")}»",
                    )
                    if (e.optString("body").isNotBlank()) {
                        DebugLog.add(LogLevel.TRACE, LogTag.AUTH, "  відповідь: ${e.optString("body")}")
                    }
                    e.optJSONObject("headers")?.let { headers ->
                        val list = headers.keys().asSequence()
                            .sorted()
                            .map { "$it=${headers.optString(it)}" }
                            .joinToString("; ")
                        if (list.isNotBlank()) {
                            DebugLog.add(LogLevel.TRACE, LogTag.AUTH, "  заголовки: $list")
                        }
                    }
                }
            }
            if (!d.optBoolean("hasNonce")) {
                DebugLog.warn(
                    LogTag.AUTH,
                    "поля відповіді: ${d.optJSONArray("keys")?.let { a -> List(a.length()) { a.optString(it) } }}",
                )
            }
        }
        requireOk(result)
        val cookies = result.optJSONObject("cookies")?.let { obj ->
            obj.keys().asSequence().associateWith { obj.optString(it) }
        }.orEmpty()
        return ServiceLogin(
            serviceToken = result.getString("token"),
            deviceId = result.getString("deviceId"),
            userId = result.optString("userId"),
            ssecurity = result.optString("ssecurity"),
            cookies = cookies,
            stsDomain = result.optString("stsDomain"),
            expiresAtMs = result.expiry(),
        )
    }

    private fun JSONObject.expiry(): Long? = optLong("tokenExpires", 0).takeIf { it > 0 }?.times(1_000)

    suspend fun qrLogin(authDataJson: String): QrLoginData {
        val result = call("qr_request", authDataJson)
        requireOk(result)
        return QrLoginData(
            loginUrl = result.getString("loginUrl"),
            lp = result.getString("lp"),
            timeoutMs = result.getInt("timeout") * 1000L,
            tips = result.optString("tips"),
            cookieNames = result.optJSONArray("cookieNames")
                ?.let { items -> List(items.length()) { items.getString(it) } }
                .orEmpty(),
            cookieHeader = result.optString("cookieHeader"),
        )
    }

    suspend fun qrAuthData(sid: String): QrAuthData {
        val result = call("qr_auth_data", sid)
        requireOk(result)
        return QrAuthData(
            value = result.getString("authData"),
            cookieNames = result.optJSONArray("cookieNames")
                ?.let { items -> List(items.length()) { items.getString(it) } }
                .orEmpty(),
        )
    }

    suspend fun qrPoll(
        lp: String,
        timeoutMs: Long,
        cookieHeader: String,
        proxy: ProxySettings,
    ): QrPollResult = withContext(Dispatchers.IO) {
        require(isXiaomiUrl(lp)) { "QR: адреса не належить Xiaomi" }
        val request = Request.Builder()
            .url(lp)
            .header("User-Agent", "offici5l/migate")
            .header("Accept", "application/json;charset=UTF-8")
            .apply { if (cookieHeader.isNotBlank()) header("Cookie", cookieHeader) }
            .get()
            .build()
        try {
            qrClient(proxy, timeoutMs).newCall(request).execute().use { response ->
                if (!response.isSuccessful) error("QR long-poll HTTP ${response.code}")
                val raw = response.body?.string().orEmpty()
                JSONObject(raw.removePrefix("&&&START&&&"))
                val setCookies = JSONArray(response.headers.values("Set-Cookie"))
                val result = call("qr_apply_cookies", setCookies.toString())
                requireOk(result)
                QrPollResult(scanned = true, expired = false)
            }
        } catch (timeout: java.net.SocketTimeoutException) {
            // Long-poll просто истёк — это штатно: покажем новый QR, а не ошибку.
            QrPollResult(scanned = false, expired = true)
        }
    }

    /** Рядки QR-коду: `1` — темна клітинка. */
    suspend fun qrMatrix(url: String): List<String> {
        val result = call("qr_matrix", url)
        requireOk(result)
        val rows = result.getJSONArray("rows")
        return List(rows.length()) { rows.getString(it) }
    }

    private suspend fun callLogin(name: String, vararg args: String): PythonLoginResult {
        val result = call(name, *args)
        requireOk(result)
        val methods = result.optJSONArray("verification")
            ?.let { array -> List(array.length()) { array.getString(it) } }
            .orEmpty()
        return PythonLoginResult(methods.isNotEmpty(), methods)
    }

    private suspend fun call(name: String, vararg args: String): JSONObject = withContext(Dispatchers.IO) {
        turn.withLock {
            // Перший запуск Python триває секунди: у головному потоці застосунок завмер би.
            val python = module ?: start().also { module = it }
            val route = proxy
            if (route != applied) {
                python.callAttr(
                    "set_proxy",
                    if (route.isEnabled) route.host else "",
                    if (route.isEnabled) route.port.toString() else "",
                    if (route.isEnabled) route.username else "",
                    if (route.isEnabled) route.password else "",
                )
                applied = route
            }
            JSONObject(python.callAttr(name, *args).toString())
        }
    }

    private fun start(): PyObject {
        if (!Python.isStarted()) Python.start(AndroidPlatform(app))
        return Python.getInstance().getModule("mi_auth")
    }

    private fun requireOk(result: JSONObject) {
        if (!result.optBoolean("ok")) error(result.optString("error", "Xiaomi error"))
    }

    /** Клиент переиспользуется: long-poll идёт циклом, новый пул на каждый круг — утечка потоков. */
    private var qrClientCache: Pair<String, OkHttpClient>? = null

    private fun qrClient(proxy: ProxySettings, timeoutMs: Long): OkHttpClient {
        val key = "${proxy.type}|${proxy.host}|${proxy.port}|${proxy.username}|$timeoutMs"
        qrClientCache?.let { (cachedKey, client) -> if (cachedKey == key) return client }
        val builder = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(timeoutMs + 5_000L, TimeUnit.MILLISECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
        if (proxy.isEnabled) {
            require(proxy.isValid) { "Вкажіть правильні адресу й порт проксі" }
            builder.proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress(proxy.host, proxy.port)))
            if (proxy.username.isNotBlank()) {
                builder.proxyAuthenticator { _, response ->
                    if (response.request.header("Proxy-Authorization") != null) null
                    else response.request.newBuilder()
                        .header("Proxy-Authorization", OkHttpCredentials.basic(proxy.username, proxy.password))
                        .build()
                }
            }
        }
        val client = builder.build()
        qrClientCache = key to client
        return client
    }
}
