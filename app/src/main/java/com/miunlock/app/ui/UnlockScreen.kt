package com.miunlock.app.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.hardware.usb.UsbDevice
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.miunlock.app.auth.PythonMiAuth
import com.miunlock.app.data.AuthDump
import com.miunlock.app.data.DebugLog
import com.miunlock.app.data.LogLevel
import com.miunlock.app.data.LogTag
import com.miunlock.app.domain.ProxySettings
import com.miunlock.app.domain.ProxyType
import com.miunlock.app.fastboot.FastbootUsb
import com.miunlock.app.unlock.DISCONNECTED
import com.miunlock.app.unlock.FastbootCommands
import com.miunlock.app.unlock.SessionRefresher
import com.miunlock.app.unlock.UnlockApi
import com.miunlock.app.unlock.UnlockOutcome
import com.miunlock.app.unlock.UnlockSession
import com.miunlock.app.unlock.UnlockStep
import com.miunlock.app.unlock.UnlockStore
import com.miunlock.app.unlock.UnlockWorkflow
import com.miunlock.app.ui.theme.MiOrange
import com.miunlock.app.ui.theme.MiOrangeSoft
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Текст на доступных языках: выбор делается при отрисовке, а не при записи. */
data class Bilingual(val uk: String, val en: String, val zh: String = en) {
    fun pick(language: String): String = pickLang(language, uk, en, zh)
    val isEmpty: Boolean get() = uk.isEmpty() && en.isEmpty() && zh.isEmpty()
}

/** Состояние экрана разблокировки. */
data class UnlockUiState(
    val session: UnlockSession = UnlockSession(),
    val proxy: ProxySettings = ProxySettings(),
    val deviceLabel: String = "",
    val device: UsbDevice? = null,
    val product: String = "",
    val tokenLength: Int = 0,
    val running: Boolean = false,
    val step: UnlockStep? = null,
    val status: Bilingual = Bilingual("", ""),
    val error: String? = null,
    /** Код ответа сервера, если он был: 10005, 20036 и т. п. */
    val errorCode: Int? = null,
    /** Понятное объяснение известного кода ответа сервера. */
    val errorHint: Bilingual? = null,
    /** Сколько часов ждать, если сервер назвал срок в тексте отказа. */
    val waitHours: Int? = null,
    val confirm: ClearConfirm? = null,
    /** Предупреждение о fastboot и кабеле уже скрыто человеком. */
    val hideFastbootHint: Boolean = false,
) {
    data class ClearConfirm(val cleanOrNot: Boolean, val notice: String)
}

private val HOURS = Regex("""(?<!\d)(\d{1,4})(?!\d)\s*(?:hour|hr|год|个小时|小时)""", RegexOption.IGNORE_CASE)

/** Срок ожидания из текста ответа сервера: «wait 71 hours», «71 час», «66 个小时». */
internal fun waitHoursIn(message: String): Int? =
    HOURS.find(message)?.groupValues?.getOrNull(1)?.toIntOrNull()?.takeIf { it in 1..10_000 }

/**
 * Известные коды ответа unlock.update.*. Сервер отвечает по-английски и общо,
 * человеку нужно объяснение: это не сбой приложения, а правило Xiaomi.
 */
internal fun unlockHint(code: Int?): Bilingual? = when (code) {
    10023, 20030 -> Bilingual(
        "В акаунта закінчився ліміт розблокувань. З 2025 року Xiaomi дозволяє один пристрій на рік на акаунт (у старому FAQ — один на місяць і до чотирьох на рік).",
        "This account has used up its unlock quota. Since 2025 Xiaomi allows one device per year per account (the older FAQ says one per month, up to four per year).",
        "该账号的解锁额度已用尽。自 2025 年起，小米规定每个账号每年只能解锁一台设备（旧版说明为每月一台、每年最多四台）。",
    )
    10005 -> Bilingual(
        "Сервер вважає запит застарілим. Натисніть «Розблокувати» ще раз.",
        "The server treated the request as stale. Tap “Unlock” again.",
        "服务器认为请求已过期，请再次点击“解锁”。",
    )
    20031 -> Bilingual(
        "Xiaomi не бачить прив’язки акаунта до цього пристрою. Застосунок уже перебрав усі " +
            "дата-центри Xiaomi, тож залишається прив’язка. На телефоні: Налаштування → " +
            "Додаткові налаштування → Для розробників → Статус розблокування Mi → " +
            "«Додати акаунт і пристрій». Акаунт має бути той самий, що й тут.",
        "Xiaomi does not see the account bound to this device. The app has already tried " +
            "every Xiaomi data centre, so what remains is the binding. On the phone: Settings → " +
            "Additional settings → Developer options → Mi Unlock status → " +
            "“Add account and device”. It must be the same account as here.",
        "小米未检测到该设备与账号的绑定记录（应用已尝试所有小米数据中心）。请在目标手机上打开“设置 → 更多设置 → 开发者选项 → 设备解锁状态”，点击“绑定账号和设备”，且必须使用与本应用相同的账号。",
    )
    20032 -> Bilingual(
        "Xiaomi не прийняла прив’язку. Перевірте, що на телефоні ввімкнено той самий акаунт, " +
            "що й у застосунку, вставлено SIM-карту та є інтернет.",
        "Xiaomi rejected the binding. Make sure the phone is signed in to the same account " +
            "as the app, with a SIM card inserted and internet available.",
        "小米未接受绑定。请确认目标手机已登录与本应用相同的账号、已插入 SIM 卡并开启移动数据网络。",
    )
    20036 -> Bilingual(
        "Триває обов’язковий відлік. Xiaomi рахує його за парою «акаунт + пристрій» " +
            "і не дає розблокувати раніше строку. Не додавайте акаунт заново — " +
            "відлік почнеться з нуля.",
        "The mandatory waiting period is running. Xiaomi counts it per account-and-device " +
            "pair and will not unlock earlier. Do not add the account again — the countdown " +
            "would restart from zero.",
        "正处于强制等待期。小米按“账号 + 设备”计算等待时间，未到期无法提前解锁。期间请勿在手机上重复绑定账号，否则倒计时将从头重新计算。",
    )
    20033 -> Bilingual(
        "Xiaomi обмежила акаунт через підозрілу активність. Спробуйте ввімкнути " +
            "«Знайти пристрій» у налаштуваннях; якщо не допоможе — потрібен інший акаунт.",
        "Xiaomi restricted this account for suspicious activity. Try enabling “Find device” " +
            "in settings; if that does not help, another account is required.",
        "该账号因异常活动被小米限制。请尝试在手机设置中开启“查找设备”；若仍无法解决，需更换其他账号。",
    )
    20035 -> Bilingual(
        "Xiaomi вимагає новішу версію програми. Оновіть застосунок.",
        "Xiaomi requires a newer version of the tool. Update the app.",
        "小米要求使用更新版本的解锁工具，请更新本应用。",
    )
    20038 -> Bilingual(
        "Пристрій заблоковано акаунтом через «Знайти пристрій». Зайдіть на " +
            "i.mi.com/mobile/find, виберіть цей пристрій і вимкніть пошук.",
        "The device is locked by an account through “Find device”. Open " +
            "i.mi.com/mobile/find, select this device and turn off locating.",
        "设备已被“查找设备”锁定。请访问 i.mi.com/mobile/find，选择该设备并关闭查找功能。",
    )
    20039 -> Bilingual(
        "Токен пристрою неповний — у ньому немає всіх потрібних даних. Перезавантажте " +
            "телефон у fastboot заново й повторіть.",
        "The device token is incomplete — it lacks required data. Reboot the phone " +
            "into fastboot again and retry.",
        "设备令牌不完整，缺少必要信息。请将手机重新进入 fastboot 模式后重试。",
    )
    20041 -> Bilingual(
        "До акаунта не прив’язано номер телефону. Додайте номер: " +
            "account.xiaomi.com/pass/serviceLogin?checkSafePhone=true",
        "The account has no phone number linked. Add one: " +
            "account.xiaomi.com/pass/serviceLogin?checkSafePhone=true",
        "该账号未绑定安全手机号。请前往绑定：account.xiaomi.com/pass/serviceLogin?checkSafePhone=true",
    )
    20045 -> Bilingual(
        "Не збігається регіон: акаунт і пристрій продано в різних країнах. " +
            "Для китайського пристрою потрібен китайський акаунт, для глобального — глобальний.",
        "Region mismatch: the account and the device come from different markets. " +
            "A Chinese device needs a Chinese account, a global device a global one.",
        "账号与设备的销售地区不匹配：国行设备需要使用国区小米账号，国际版设备需要使用国际区账号。",
    )
    30002 -> Bilingual(
        "Акаунт не прив’язано в статусі розблокування на пристрої. " +
            "Налаштування → Для розробників → Статус розблокування Mi → «Додати акаунт і пристрій».",
        "The account is not bound in Mi Unlock status on the device. " +
            "Settings → Developer options → Mi Unlock status → “Add account and device”.",
        "设备尚未在解锁状态中绑定账号。请前往“设置 → 开发者选项 → 设备解锁状态”，点击“绑定账号和设备”。",
    )
    10013 -> Bilingual(
        "Пристрій активовано надто недавно або не активовано. Потрібна SIM-карта " +
            "з інтернетом і близько 7 днів від моменту активації.",
        "The device was activated too recently or not activated at all. A SIM card with " +
            "internet is required, and about 7 days since activation.",
        "设备激活时间过短或尚未激活。需插入可联网的 SIM 卡并自激活起满约 7 天。",
    )
    10000 -> Bilingual(
        "Сервер не прийняв параметри: неправильний токен пристрою або codename. " +
            "Перезапустіть застосунок і повторіть.",
        "The server rejected the parameters: bad device token or codename. " +
            "Restart the app and retry.",
        "服务器拒绝了请求参数：设备令牌或代号无效。请重启应用后重试。",
    )
    else -> null
}

class UnlockViewModel(app: Application) : AndroidViewModel(app) {

    private val store = UnlockStore(app)
    private val refresher = SessionRefresher(app, store)
    private val usb = FastbootUsb(app)

    var state by mutableStateOf(UnlockUiState())
        private set

    /** Язык интерфейса: ViewModel не может читать CompositionLocal. */
    private var lang = "uk"

    fun setLanguage(value: String) {
        lang = value
    }

    private fun t(uk: String, en: String, zh: String = en) = pickLang(lang, uk, en, zh)

    private var confirmDeferred: CompletableDeferred<Boolean>? = null

    init {
        viewModelScope.launch {
            // Начальное состояние читаем напрямую: так экран не зависит от того,
            // успел ли поток хранилища отдать первое значение при холодном старте.
            val saved = store.session()
            state = state.copy(
                session = saved,
                proxy = store.proxy(),
                hideFastbootHint = store.hideFastbootHint(),
            )
        }
        // Дальше следим за хранилищем: вход на отдельном экране сразу виден здесь.
        viewModelScope.launch {
            store.sessionFlow().collect { session ->
                if (session != state.session) {
                    state = state.copy(session = session)
                }
            }
        }
    }

    /**
     * Человек закрыл предупреждение о fastboot и кабеле. Галочка «больше не
     * показывать» сохраняется, иначе предупреждение вылезет при следующем входе.
     */
    fun dismissFastbootHint(remember: Boolean) {
        state = state.copy(hideFastbootHint = remember)
        if (remember) viewModelScope.launch { store.setHideFastbootHint(true) }
    }

    fun saveSession(session: UnlockSession) {
        viewModelScope.launch {
            store.saveSession(session)
            state = state.copy(session = session)
        }
    }

    /**
     * Готовит сессию к запуску: обновляет cookies сервиса и уточняет зону.
     *
     * Токен unlock-домена живёт около часа — с истёкшим сервер отвечает 401
     * на первый же запрос. Обновление идёт по сохранённым cookies, поэтому
     * пароль и код не нужны. Зона определяет домен unlock.update.*.
     */
    private suspend fun prepareSession(session: UnlockSession): UnlockSession {
        if (session.cookies.isEmpty()) return session
        val auth = PythonMiAuth(getApplication())
        // Обновление cookies — общим компонентом: тот же путь нужен проверке
        // статуса в режиме подачи заявки.
        var prepared = refresher.refresh(session)
        auth.applySession(prepared.cookies)
        val account = auth.accountZone()
        if (account.zone.isNotBlank() && account.zone != prepared.zone) {
            DebugLog.add(
                t("Розблокування: зону уточнено — ", "Unlock: zone resolved — ") +
                    "${prepared.zone} → ${account.zone} (регіон ${account.region})",
            )
            prepared = prepared.copy(zone = account.zone)
        }
        if (prepared != session) store.saveSession(prepared)
        return prepared
    }

    fun logout() {
        viewModelScope.launch {
            store.clearSession()
            state = state.copy(session = UnlockSession(), product = "", tokenLength = 0)
            DebugLog.add(t("Розблокування: сесію очищено", "Unlock: session cleared"))
        }
    }

    fun setZone(zone: String) {
        val next = state.session.copy(zone = zone)
        saveSession(next)
    }

    fun saveProxy(proxy: ProxySettings) {
        viewModelScope.launch {
            store.saveProxy(proxy)
            state = state.copy(proxy = proxy)
        }
    }

    /** Ищет телефон в fastboot и запрашивает доступ. */
    fun scanDevice() {
        val found = usb.candidates()
        if (found.isEmpty()) {
            state = state.copy(
                device = null,
                deviceLabel = "",
                product = "",
                error = null,
                errorCode = null,
                errorHint = null,
                waitHours = null,
                status = Bilingual("Пристрій не знайдено", "No device found", "未找到设备"),
            )
            DebugLog.add(t("Розблокування: пристроїв у fastboot не знайдено", "Unlock: no fastboot devices found", "解锁：未找到处于 fastboot 模式的设备"))
            DebugLog.add(usb.allDevicesDiagnostics())
            return
        }
        val dev = found.first()
        DebugLog.add(t("Розблокування: знайдено ${usb.deviceLabel(dev)}", "Unlock: found ${usb.deviceLabel(dev)}", "解锁：已发现 ${usb.deviceLabel(dev)}"))
        usb.requestPermission(dev) { granted ->
            if (!granted) {
                state = state.copy(
                    device = null,
                    deviceLabel = "",
                    product = "",
                    error = t("Немає доступу до USB-пристрою", "No USB permission", "未获得 USB 设备访问权限"),
                    status = Bilingual("Доступ до USB відхилено", "USB access denied", "USB 访问被拒绝"),
                )
                return@requestPermission
            }
            state = state.copy(
                device = dev,
                deviceLabel = usb.deviceLabel(dev),
                error = null,
                status = Bilingual("Читаю пристрій…", "Reading the device…", "正在读取设备…"),
            )
            // Codename читаем сразу: в fastboot USB-имена бесполезны — там
            // у всех «Google Android», а человеку нужно название модели.
            viewModelScope.launch {
                val codename = withContext(Dispatchers.IO) {
                    runCatching {
                        usb.open(dev).getOrThrow()
                        FastbootCommands(usb).product().getOrNull()
                    }.also { usb.close() }.getOrNull().orEmpty()
                }
                state = state.copy(
                    product = codename,
                    deviceLabel = usb.friendlyLabel(dev, codename),
                    status = Bilingual("Пристрій підключено", "Device connected", "设备已连接"),
                )
                DebugLog.add(
                    t(
                        "Розблокування: codename $codename",
                        "Unlock: codename $codename",
                        "解锁：设备代号 $codename",
                    ),
                )
            }
        }
    }

    fun clearError() {
        state = state.copy(error = null, errorCode = null, errorHint = null, waitHours = null)
    }

    fun answerConfirm(ok: Boolean) {
        state = state.copy(confirm = null)
        confirmDeferred?.complete(ok)
        confirmDeferred = null
    }

    /** Полный цикл: устройство, токен, подпись, stage, unlock. */
    fun startUnlock() {
        val dev = state.device
        if (dev == null) {
            state = state.copy(error = t("Спочатку підключіть телефон", "Connect a phone first", "请先连接手机"))
            return
        }
        if (!state.session.isValid) {
            state = state.copy(error = t("Спочатку ввійдіть у Mi Account", "Sign in to Mi Account first", "请先登录小米账号"))
            return
        }
        if (state.running) return

        state = state.copy(
            running = true,
            error = null,
            errorCode = null,
            waitHours = null,
            status = Bilingual("Підготовка…", "Preparing…", "准备中…"),
        )
        DebugLog.add(t("Розблокування: старт", "Unlock: started", "解锁：开始"))

        viewModelScope.launch {
            val session = runCatching { prepareSession(state.session) }.getOrDefault(state.session)
            if (session !== state.session) state = state.copy(session = session)
            DebugLog.setAuthDump(AuthDump.forUnlock(session, store.deviceToken(), state.proxy))
            val workflow = UnlockWorkflow(usb, UnlockApi(state.proxy))
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    workflow.run(
                        session = session,
                        device = dev,
                        listener = { p ->
                            viewModelScope.launch {
                                state = state.copy(step = p.step, status = Bilingual(p.uk, p.en, p.zh))
                                DebugLog.add(t("Розблокування: ", "Unlock: ", "解锁：") + t(p.uk, p.en, p.zh))
                            }
                        },
                        onConfirmClear = { clean, notice ->
                            val d = CompletableDeferred<Boolean>()
                            confirmDeferred = d
                            viewModelScope.launch {
                                state = state.copy(confirm = UnlockUiState.ClearConfirm(clean, notice))
                            }
                            d.await()
                        },
                        // Токен сохраняем сразу: по нему статус потом спрашивается
                        // без телефона, в том числе из режима подачи заявки.
                        onToken = { product, token ->
                            store.saveDeviceToken(product, token, session.userId)
                            DebugLog.add(t("Токен пристрою збережено", "Device token saved", "设备令牌已保存"))
                        },
                    )
                }.getOrElse { UnlockOutcome.Failure(UnlockStep.DEVICE, it.message ?: "помилка") }
            }

            state = when (outcome) {
                is UnlockOutcome.Success -> state.copy(
                    running = false,
                    status = if (outcome.message == DISCONNECTED) {
                        Bilingual(
                            "Розблоковано — телефон перезавантажується",
                            "Unlocked — the phone is rebooting",
                            "已解锁 — 手机正在重启",
                        )
                    } else {
                        Bilingual("Розблоковано", "Unlocked", "已解锁")
                    },
                    step = UnlockStep.DONE,
                )
                is UnlockOutcome.Cancelled -> state.copy(
                    running = false,
                    status = Bilingual("Скасовано", "Cancelled", "已取消"),
                )
                is UnlockOutcome.Failure -> state.copy(
                    running = false,
                    status = Bilingual(
                        "Зупинено на кроці ${outcome.step.name}",
                        "Stopped at ${outcome.step.name}",
                        "在步骤 ${outcome.step.name} 停止",
                    ),
                    error = outcome.message,
                    errorCode = outcome.code,
                    errorHint = unlockHint(outcome.code),
                    // Срок приходит двумя путями: структурно в data.waitHour
                    // (так отвечает 20036) и текстом «you can unlock in 71 hours».
                    // Структурное поле надёжнее — текст разбираем как запасной.
                    waitHours = outcome.waitHours ?: waitHoursIn(outcome.message),
                )
            }
            DebugLog.add(t("Розблокування: ", "Unlock: ", "解锁：") + state.status.pick(lang))
        }
    }
}

@Composable
fun UnlockScreen(onBack: () -> Unit, onLanguage: (String) -> Unit = {}) {
    val vm: UnlockViewModel = viewModel()
    val context = LocalContext.current
    val language = LocalLanguage.current
    LaunchedEffect(language) { vm.setLanguage(language) }
    UnlockScreenContent(
        state = vm.state,
        language = language,
        onBack = onBack,
        onLogin = {
            context.startActivity(
                Intent(context, com.miunlock.app.auth.MiLoginActivity::class.java)
                    .putExtra("mode", "unlock")
                    .putExtra("language", language),
            )
        },
        onScan = vm::scanDevice,
        onUnlock = vm::startUnlock,
        onAnswerConfirm = vm::answerConfirm,
        onFastbootHint = vm::dismissFastbootHint,
        onZone = vm::setZone,
        onProxy = vm::saveProxy,
        onLanguage = onLanguage,
        onLogout = vm::logout,
        onGitHub = { openLink(context, REPO_URL) },
        onForum = { openLink(context, FORUM_URL) },
    )
}
