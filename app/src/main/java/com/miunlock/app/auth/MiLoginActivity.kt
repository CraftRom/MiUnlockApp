package com.miunlock.app.auth

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.miunlock.app.MiUnlockApp
import com.miunlock.app.data.DebugLog
import com.miunlock.app.data.LogLevel
import com.miunlock.app.data.LogTag
import com.miunlock.app.domain.Credentials
import com.miunlock.app.domain.defaultLanguage
import com.miunlock.app.service.QrLoginService
import com.miunlock.app.ui.LocalLanguage
import com.miunlock.app.ui.LoginScreen
import com.miunlock.app.ui.QrLoginScreen
import com.miunlock.app.ui.pickLang
import com.miunlock.app.ui.theme.MiUnlockTheme
import com.miunlock.app.unlock.UnlockApi
import java.util.UUID
import kotlinx.coroutines.launch

class MiLoginActivity : ComponentActivity() {
    private val auth by lazy { PythonMiAuth(this) }
    private var account by mutableStateOf("")
    private var password by mutableStateOf("")
    private var verificationCode by mutableStateOf("")
    private var status by mutableStateOf("Введіть Xiaomi ID, email або телефон і пароль.")
    private var working by mutableStateOf(false)
    private var verificationMethods by mutableStateOf(emptyList<String>())
    private var selectedMethod by mutableStateOf<String?>(null)
    private var codeSent by mutableStateOf(false)

    /** Способ, по которому Xiaomi отказал из-за частых попыток: даём кнопку «получить код снова». */
    private var retryMethod by mutableStateOf<String?>(null)
    private var language = "uk"
    private var qrMode by mutableStateOf(false)
    private var qrBitmap by mutableStateOf<Bitmap?>(null)
    private var qrStatus by mutableStateOf("")

    /** `apply` — режим заявки, `unlock` — режим разблокировки со своей сессией. */
    private var mode = MODE_APPLY

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        language = savedInstanceState?.getString("language") ?: intent.getStringExtra("language") ?: defaultLanguage()
        mode = savedInstanceState?.getString("mode") ?: intent.getStringExtra("mode") ?: MODE_APPLY
        account = savedInstanceState?.getString("account").orEmpty()
        status = savedInstanceState?.getString("status") ?: t(
            "Введіть Xiaomi ID, email або телефон і пароль.",
            "Enter Xiaomi ID, email or phone and password.",
            "请输入小米 ID、邮箱或手机号及密码。",
        )
        verificationMethods = savedInstanceState?.getStringArrayList("verificationMethods")?.toList().orEmpty()
        selectedMethod = savedInstanceState?.getString("selectedMethod")
        codeSent = savedInstanceState?.getBoolean("codeSent") ?: false
        retryMethod = savedInstanceState?.getString("retryMethod")
        setContent {
            MiUnlockTheme {
                CompositionLocalProvider(LocalLanguage provides language) {
                    BackHandler(enabled = qrMode) { cancelQr() }
                    if (qrMode) {
                        QrLoginScreen(bitmap = qrBitmap, status = qrStatus, onCancel = ::cancelQr)
                    } else {
                        LoginScreen(
                            account = account,
                            password = password,
                            code = verificationCode,
                            status = status,
                            working = working,
                            codeSent = codeSent,
                            canResend = retryMethod != null,
                            // Сервіс розблокування не приймає QR-сесію: у ній немає
                            // позначки підтвердження входу (tsl=0), STS відповідає 401.
                            showQr = mode != MODE_UNLOCK,
                            onAccountChange = { account = it },
                            onPasswordChange = { password = it },
                            onCodeChange = { verificationCode = it },
                            onLogin = ::login,
                            onResend = { retryMethod?.let(::resendCode) },
                            onQr = ::startQrLogin,
                            onClose = ::finish,
                        )
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("account", account)
        outState.putString("status", status)
        outState.putStringArrayList("verificationMethods", ArrayList(verificationMethods))
        outState.putString("selectedMethod", selectedMethod)
        outState.putBoolean("codeSent", codeSent)
        outState.putString("retryMethod", retryMethod)
        outState.putString("language", language)
        outState.putString("mode", mode)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        // Окно закрыли или пересоздали во время QR: иначе уведомление
        // «ожидание входа» осталось бы висеть навсегда.
        if (qrMode) QrLoginService.stop(this)
        super.onDestroy()
    }

    private fun login() {
        if (codeSent) {
            verifyCode()
            return
        }
        if (account.isBlank() || password.isBlank()) {
            status = t(
                "Введіть Xiaomi ID, email або телефон і пароль.",
                "Enter Xiaomi ID, email or phone and password.",
                "请输入小米 ID、邮箱或手机号及密码。",
            )
            return
        }
        lifecycleScope.launch {
            try {
                working = true
                retryMethod = null
                status = t("Перевіряю Xiaomi Account...", "Checking Xiaomi Account...", "正在验证小米账号...")
                configureAuthProxy()
                // Прежнюю сессию не трогаем до успеха: опечатка в пароле не
                // должна выкидывать человека из уже рабочего входа.
                val result = auth.login(
                    account,
                    password,
                    currentSid(),
                    language,
                    safeAddress = mode == MODE_UNLOCK,
                )
                if (result.needsVerification) {
                    verificationMethods = result.verificationMethods
                    // Почта и SMS считаются отдельно: у аккаунта может быть ноль
                    // на почте и пять на SMS. Берём тот способ, где есть остаток.
                    val method = chooseMethod(result.verificationMethods)
                    if (method == null) {
                        DebugLog.error(LogTag.AUTH, "немає спроб для жодного способу")
                        status = exhaustedCodesText()
                        return@launch
                    }
                    sendCode(method)
                } else {
                    finishLogin()
                }
            } catch (e: Exception) {
                DebugLog.error(LogTag.AUTH, "вхід ${currentSid()}: ${e.message ?: e::class.simpleName}")
                status = friendlyError(t("Помилка входу", "Sign in error", "登录失败"), e)
            } finally {
                working = false
            }
        }
    }

    private fun resendCode(method: String) {
        lifecycleScope.launch {
            try {
                working = true
                configureAuthProxy()
                sendCode(method)
            } catch (e: Exception) {
                DebugLog.error(LogTag.AUTH, "повторний код ${currentSid()}: ${e.message ?: e::class.simpleName}")
                status = friendlyError(t("Код не надіслано", "Code was not sent", "验证码未发送"), e)
            } finally {
                working = false
            }
        }
    }

    private suspend fun sendCode(method: String) {
        selectedMethod = method
        status = t("Запитую код Xiaomi...", "Requesting Xiaomi code...", "正在请求小米验证码...")
        val result = auth.sendCode(method)
        val wait = result.optInt("retryAfter", 0)
        if (wait > 0) {
            // Сервер не отправил ни одного кода: говорить «код отправлен» нельзя.
            // Показываем кнопку повторной отправки, чтобы человеку было что нажать.
            codeSent = false
            retryMethod = method
            status = t(
                "Xiaomi не надіслала код: надто часті спроби. Зачекайте $wait с і натисніть «Отримати код знову».",
                "Xiaomi did not send the code: too many attempts. Wait $wait s and tap Send code again.",
                "小米未发送验证码：操作过于频繁。请等待 $wait 秒后点击“重新获取验证码”。",
            )
            return
        }
        retryMethod = null
        verificationCode = "" // новый код — прежний ввод уже не подойдёт
        codeSent = true
        status = if (method == "PH") {
            t(
                "Код надіслано через SMS. Якщо SMS не надійшло — Xiaomi може зателефонувати й продиктувати код голосом, перевірте блокувальник дзвінків. Введіть код у поле під паролем і натисніть «Перевірити код».",
                "Code sent by SMS. If no SMS arrives, Xiaomi may call and read the code aloud — check your call blocker. Enter the code below the password and tap Verify code.",
                "验证码已通过短信发送。如果未收到短信，小米可能会通过语音电话播报验证码，请检查骚扰拦截设置。请在密码下方输入验证码并点击“验证”。",
            )
        } else {
            t(
                "Код надіслано на email. Введіть його в поле під паролем і натисніть «Перевірити код».",
                "Code sent by email. Enter it below the password and tap Verify code.",
                "验证码已发送至邮箱。请在密码下方输入验证码并点击“验证”。",
            )
        }
    }

    /**
     * Способ подтверждения с остатком попыток. Почта и SMS считаются отдельно:
     * у аккаунта может быть ноль на почте и несколько на SMS.
     */
    private suspend fun chooseMethod(methods: List<String>): String? {
        if (methods.isEmpty()) return null
        val quotas = runCatching { auth.quotas(methods) }.getOrDefault(emptyMap())
        // Отрицательное значение — сервер не назвал остаток, это не «ноль»:
        // такой способ считаем доступным, иначе заблокируем вход на ровном месте.
        val available = methods.filter { method ->
            val left = quotas[method]
            left == null || left < 0 || left > 0
        }
        DebugLog.add(
            LogLevel.INFO, LogTag.AUTH,
            "способи $methods, залишки " + quotas.entries.joinToString(", ") { "${it.key}=${it.value}" } +
                ", вибрано ${available.firstOrNull { it == "EM" } ?: available.firstOrNull() ?: "немає"}",
        )
        return available.firstOrNull { it == "EM" } ?: available.firstOrNull()
    }

    private fun verifyCode() {
        val method = selectedMethod ?: verificationMethods.singleOrNull()
        if (method == null || verificationCode.isBlank()) {
            status = t("Спочатку введіть код підтвердження.", "Enter the verification code first.", "请先输入验证码。")
            return
        }
        lifecycleScope.launch {
            try {
                working = true
                status = t("Підтверджую код Xiaomi...", "Verifying Xiaomi code...", "正在核验小米验证码...")
                // Вікно могли перестворити, поки людина чекала на код.
                configureAuthProxy()
                val result = auth.verifyCode(method, verificationCode, currentSid())
                if (result.needsVerification) {
                    verificationMethods = result.verificationMethods
                    codeSent = false
                    val nextMethod = chooseMethod(result.verificationMethods)
                    if (nextMethod == null) {
                        status = exhaustedCodesText()
                        return@launch
                    }
                    sendCode(nextMethod)
                } else {
                    finishLogin()
                }
            } catch (e: Exception) {
                DebugLog.error(LogTag.AUTH, "перевірка коду ${currentSid()}: ${e.message ?: e::class.simpleName}")
                status = friendlyError(t("Код не прийнято", "Code was rejected", "验证码未通过"), e)
            } finally {
                working = false
            }
        }
    }

    /** У разблокировки свой сервис: от него зависит ключ подписи запросов. */
    private fun currentSid(): String = if (mode == MODE_UNLOCK) SID_UNLOCK else SID_APPLY

    private suspend fun finishLogin() {
        status = t("Отримую Mi Community token...", "Getting Mi Community token...", "正在获取小米社区令牌...")
        if (mode == MODE_UNLOCK) {
            finishUnlockLogin()
            return
        }
        val login = auth.exchangeFull(SID_APPLY)
        val (token, deviceId) = login.serviceToken to login.deviceId
        require(token.isNotBlank()) { t("Xiaomi не видала токен Mi Community", "Xiaomi did not return a Mi Community token", "小米未返回社区令牌") }
        DebugLog.add("Mi Community session exchanged")
        // uid и регион нужны, чтобы показать, ПО КАКОМУ аккаунту читается
        // статус: у людей по два-три аккаунта, и статус чужого читается
        // как «разрешения нет» на своём.
        val account = runCatching { auth.accountZone() }.getOrNull()
        DebugLog.add(
            "Акаунт Mi Community: uid ${account?.userId?.ifBlank { "?" } ?: "?"}, " +
                "регіон ${account?.region?.ifBlank { "?" } ?: "?"}",
        )
        val store = (application as MiUnlockApp).container.settingsStore
        // Відповідь стосувалася іншого акаунта — до нового вона не має стосунку.
        if (store.current().credentials.userId != account?.userId.orEmpty()) store.setLastAnswer(null)
        store.update {
            copy(
                credentials = Credentials(
                    serviceToken = token,
                    deviceId = deviceId.ifBlank { "wb_" + UUID.randomUUID().toString().replace("-", "") },
                    versionName = credentials.versionName,
                    versionCode = credentials.versionCode,
                    userId = account?.userId.orEmpty(),
                ),
            )
        }
        // За ними сесію можна продовжити під час багатоденного очікування.
        store.saveLoginCookies(token, login.cookies, account?.region.orEmpty(), login.expiresAtMs)
        // Попередня перевірка могла стосуватися іншого акаунта.
        (application as MiUnlockApp).container.account.value = null
        DebugLog.add("Mi Community session saved")
        password = ""
        Toast.makeText(this, t("Сесію Mi Community отримано", "Mi Community session obtained", "已获取小米社区会话"), Toast.LENGTH_LONG).show()
        setResult(RESULT_OK)
        finish()
    }

    /**
     * Вход в режиме разблокировки: сессия ложится в отдельное хранилище
     * и не трогает сессию заявки.
     */
    private suspend fun finishUnlockLogin() {
        val login = auth.exchangeFull(SID_UNLOCK)
        if (login.ssecurity.isBlank() || login.userId.isBlank()) {
            error(t("Сервер не видав ssecurity", "Server did not provide ssecurity", "服务器未返回 ssecurity"))
        }
        // Зона данных — из ответа самого аккаунта. Домен unlock.update.*
        // зависит от дата-центра, и запрос в чужой отклоняется сервером.
        val account = auth.accountZone()
        val zone = account.zone.ifBlank { UnlockApi.ZONE_SINGAPORE }
        DebugLog.add(
            "Розблокування: регіон акаунта ${account.region.ifBlank { "?" }}, зона $zone",
        )
        val container = (application as MiUnlockApp).container
        val current = container.unlockStore.session()
        container.unlockStore.saveSession(
            current.copy(
                serviceToken = login.serviceToken,
                ssecurity = login.ssecurity,
                userId = login.userId,
                deviceId = login.deviceId,
                cookies = login.cookies,
                sid = SID_UNLOCK,
                zone = zone,
                stsDomain = login.stsDomain,
            ),
        )
        DebugLog.add("Розблокування: сесію Mi Account отримано")
        password = ""
        Toast.makeText(this, t("Вхід виконано", "Signed in", "登录成功"), Toast.LENGTH_LONG).show()
        setResult(RESULT_OK)
        finish()
    }

    private suspend fun configureAuthProxy(): com.miunlock.app.domain.ProxySettings {
        val container = (application as MiUnlockApp).container
        val proxy = if (mode == MODE_UNLOCK) container.unlockStore.proxy() else container.settingsStore.current().proxy
        auth.setProxy(proxy)
        DebugLog.add(if (proxy.isEnabled) "Авторизація Xiaomi через HTTP-проксі" else "Авторизація Xiaomi без проксі")
        return proxy
    }

    private fun startQrLogin() {
        lifecycleScope.launch {
            try {
                qrMode = true
                QrLoginService.start(
                    this@MiLoginActivity,
                    t("Вхід за QR-кодом", "QR sign-in", "扫码登录"),
                    t("Очікування входу Xiaomi за QR-кодом", "Waiting for Xiaomi QR sign-in", "正在等待小米扫码登录"),
                )
                val proxy = configureAuthProxy()
                // QR есть только в подаче: сервис разблокировки QR-сессию не
                // принимает (у неё нет отметки подтверждения входа), там вход
                // по коду. passToken привязан к sid — берём сервис подачи.
                DebugLog.add("QR: сервіс входу $SID_APPLY")
                val authData = auth.qrAuthData(SID_APPLY)
                DebugLog.add("QR serviceLogin cookies: ${authData.cookieNames.joinToString().ifBlank { "none" }}")
                while (qrMode) {
                    try {
                        working = true
                        qrStatus = t("Запитую QR-код Xiaomi...", "Requesting Xiaomi QR code...", "正在请求小米二维码...")
                        val qrData = auth.qrLogin(authData.value)
                        qrBitmap = qrBitmap(auth.qrMatrix(qrData.loginUrl))
                        val timeoutSeconds = qrData.timeoutMs / 1_000
                        qrStatus = t(
                            "Відскануйте QR-код через Xiaomi Account. Чекаю на підтвердження...",
                            "Scan the QR code with Xiaomi Account. Waiting for confirmation...",
                            "请使用小米账号扫描二维码，正在等待确认...",
                        ).trim()
                        DebugLog.add("QR-код Xiaomi отримано; long-poll timeout $timeoutSeconds с")
                        DebugLog.add("QR session cookies: ${qrData.cookieNames.joinToString().ifBlank { "none" }}")
                        if (qrData.tips.isNotBlank()) DebugLog.add("QR tips: ${qrData.tips.take(120)}")
                        working = false
                        DebugLog.add("QR long-poll запущено")
                        val poll = auth.qrPoll(qrData.lp, qrData.timeoutMs, qrData.cookieHeader, proxy)
                        if (poll.scanned) {
                            if (!qrMode) return@launch
                            working = true
                            DebugLog.add("QR-вхід підтверджено Xiaomi")
                            qrStatus = t("QR відскановано! Отримую токен...", "QR scanned! Getting token...", "已扫描二维码！正在获取令牌...")
                            qrMode = false
                            DebugLog.add("QR: отримую сесію сервісу $SID_APPLY")
                            // qrMode уже снят, поэтому общий catch ниже ошибку
                            // промолчит: ловим её здесь, в лог и на экран.
                            try {
                                finishLogin()
                            } catch (e: Exception) {
                                DebugLog.error(LogTag.AUTH, "QR: сесію $SID_APPLY не отримано: ${e.message ?: e::class.simpleName}")
                                qrStatus = friendlyError(t("Помилка входу", "Sign in error", "登录失败"), e)
                                status = qrStatus
                            }
                            return@launch
                        }
                        if (poll.expired) {
                            DebugLog.add("QR long-poll timeout; запитую новий QR")
                            continue
                        }
                    } catch (e: Exception) {
                        if (!qrMode) return@launch
                        DebugLog.add("QR long-poll помилка: ${e.message ?: e::class.simpleName ?: "помилка"}")
                        showQrError(e)
                        return@launch
                    }
                }
            } catch (e: Exception) {
                DebugLog.error(LogTag.AUTH, "QR: ${e.message ?: e::class.simpleName}")
                showQrError(e)
            } finally {
                working = false
                if (!qrMode) QrLoginService.stop(this@MiLoginActivity)
            }
        }
    }

    /** Екран QR закривається, тож причину має показати звичайний екран входу. */
    private fun showQrError(error: Exception) {
        qrMode = false
        status = friendlyError(t("Помилка QR", "QR error", "二维码登录错误"), error)
    }

    private fun cancelQr() {
        qrMode = false
        qrBitmap = null
        qrStatus = ""
        QrLoginService.stop(this)
    }

    private fun friendlyError(prefix: String, error: Exception): String {
        val message = error.message.orEmpty()
        return if (message.contains("Unable to resolve host", ignoreCase = true)) {
            t(
                "$prefix: немає DNS-з’єднання з account.xiaomi.com. Перевірте інтернет і повторіть.",
                "$prefix: no DNS connection to account.xiaomi.com. Check the internet and retry.",
                "$prefix: 无法连接到 account.xiaomi.com（DNS 解析失败），请检查网络后重试。",
            )
        } else "$prefix: $message"
    }

    private fun t(uk: String, en: String, zh: String = en) = pickLang(language, uk, en, zh)

    /**
     * Коды кончились. В подаче остаётся QR, в разблокировке его нет —
     * там советовать QR нельзя, человек будет искать кнопку, которой нет.
     */
    private fun exhaustedCodesText(): String =
        if (mode == MODE_UNLOCK) {
            t(
                "Коди для цього акаунта закінчилися і на пошті, і в SMS — Xiaomi їх не надішле. Зачекайте добу або ввійдіть з іншого акаунта.",
                "Codes are used up for both email and SMS on this account — Xiaomi will not send them. Wait a day or sign in with another account.",
                "该账号的邮箱和短信验证码次数均已用尽，小米暂时不会发送新验证码。请等待 24 小时或更换其他账号登录。",
            )
        } else {
            t(
                "Коди для цього акаунта закінчилися і на пошті, і в SMS — Xiaomi їх не надішле. Увійдіть через QR (акаунт уже відкрито на іншому пристрої) або з іншого акаунта.",
                "Codes are used up for both email and SMS on this account — Xiaomi will not send them. Sign in via QR (the account is already open on another device) or use another account.",
                "该账号的邮箱和短信验证码次数均已用尽，小米暂时不会发送新验证码。请使用扫码登录（需在另一台已登录设备上扫描）或更换其他账号。",
            )
        }

    companion object {
        const val MODE_APPLY = "apply"
        const val MODE_UNLOCK = "unlock"

        /** Mi Community — нужен только режиму подачи заявки. */
        private const val SID_APPLY = CommunitySession.SID

        /**
         * Сервис разблокировки. Вход идёт с `checkSafeAddress=true`:
         * без него Xiaomi принимает пароль, но не принимает код
         * подтверждения и не выдаёт ключ подписи.
         */
        private const val SID_UNLOCK = "unlockApi"

    }
}

/** Малює QR-код за клітинками: по [scale] точок на кожну. */
internal fun qrBitmap(rows: List<String>, scale: Int = 14): Bitmap {
    val size = rows.size * scale
    val pixels = IntArray(size * size) { if (rows[it / size / scale][it % size / scale] == '1') Color.BLACK else Color.WHITE }
    return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
}
