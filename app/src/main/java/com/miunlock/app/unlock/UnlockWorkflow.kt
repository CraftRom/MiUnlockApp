package com.miunlock.app.unlock

import android.hardware.usb.UsbDevice
import com.miunlock.app.data.DebugLog
import com.miunlock.app.data.LogLevel
import com.miunlock.app.data.LogTag
import com.miunlock.app.fastboot.CommandNotSentException
import com.miunlock.app.fastboot.FastbootCodec
import com.miunlock.app.fastboot.FastbootUsb
import kotlinx.coroutines.CancellationException

/** Шаги разблокировки, в порядке выполнения. */
enum class UnlockStep {
    DEVICE, PRODUCT, TOKEN, NONCE, CLEAR, AHA, STAGE, UNLOCK, DONE,
}

/** Сообщение шага сразу на трёх языках: интерфейс выбирает нужный при отрисовке. */
data class UnlockProgress(
    val step: UnlockStep,
    val uk: String,
    val en: String,
    val zh: String = en,
)

/** Результат всей операции. */
/** Ответ `oem unlock`, которого не было: телефон ушёл в перезагрузку. */
const val DISCONNECTED = "disconnected"

/**
 * Успех разблокировки. Ответ загрузчика может не дойти: телефон стирает данные
 * и уходит в перезагрузку. Тогда успех — если ответа нет, а устройство ушло
 * с шины. Явный `FAIL` и живое устройство успехом не считаются.
 */
internal fun unlockSucceeded(reply: Boolean, stillConnected: Boolean): Boolean =
    reply || !stillConnected

sealed class UnlockOutcome {
    data class Success(val message: String) : UnlockOutcome()
    data class Failure(
        val step: UnlockStep,
        val message: String,
        val code: Int? = null,
        /** Остаток обязательного ожидания, если сервер его назвал (`data.waitHour`). */
        val waitHours: Int? = null,
    ) : UnlockOutcome()
    data object Cancelled : UnlockOutcome()
}

/** Команды fastboot, нужные для разблокировки. */
class FastbootCommands(private val usb: FastbootUsb) {

    fun product(): Result<String> {
        val res = usb.execute("getvar:product")
            .getOrElse { return Result.failure(it) }
        if (res.status != FastbootCodec.STATUS_OKAY) {
            return Result.failure(IllegalStateException("getvar:product: ${res.payload}"))
        }
        val name = FastbootCodec.parseProduct(res.payload, res.infoLines)
        return if (name.isEmpty()) {
            Result.failure(IllegalStateException("завантажувач не віддав codename"))
        } else {
            Result.success(name)
        }
    }

    /**
     * Токен устройства. Сначала `oem get_token`, если команда не поддерживается —
     * `getvar:token`. HyperOS отвечает на первую `FAILunknown command`, это норма.
     */
    fun token(): Result<String> {
        val oem = usb.execute("oem get_token").getOrNull()
        if (oem != null) {
            val fromOem = FastbootCodec.parseToken(oem.payload, oem.infoLines)
            if (fromOem.isNotEmpty()) {
                DebugLog.trace(LogTag.FASTBOOT, "токен отримано через oem get_token")
                return Result.success(fromOem)
            }
            DebugLog.trace(LogTag.FASTBOOT, "oem get_token не дав токена: ${oem.status} ${oem.payload}")
        }

        val getvar = usb.execute("getvar:token").getOrNull()
        if (getvar != null) {
            val fromGetvar = FastbootCodec.parseToken(getvar.payload, getvar.infoLines)
            if (fromGetvar.isNotEmpty()) {
                DebugLog.trace(LogTag.FASTBOOT, "токен отримано через getvar:token, ${fromGetvar.length} символів")
                return Result.success(fromGetvar)
            }
            DebugLog.warn(LogTag.FASTBOOT, "getvar:token не дав токена: ${getvar.status} ${getvar.payload}")
        }
        return Result.failure(IllegalStateException("пристрій не віддав токен"))
    }

    /**
     * Передаёт подпись в память загрузчика.
     *
     * В провод уходит `download:%08x` — это команда протокола fastboot.
     * `fastboot stage <файл>` на стороне ПК — лишь обёртка: официальный клиент
     * (AOSP `fastboot.cpp`, ветка `command == "stage"`) внутри вызывает
     * `fb->Download()`, а тот посылает устройству именно `download:`.
     * Слать в устройство `stage:` нельзя — такой команды в протоколе нет,
     * загрузчик отвечает `FAIL unknown command`.
     */
    fun stage(data: ByteArray): Result<Unit> {
        val hex = FastbootCodec.hexLength(data.size)
        val res = usb.execute("download:$hex").getOrElse { return Result.failure(it) }
        if (res.status != FastbootCodec.STATUS_DATA) {
            return Result.failure(IllegalStateException("download відхилено: ${res.status} ${res.payload}"))
        }
        usb.sendData(data).getOrElse { return Result.failure(it) }
        val confirm = usb.readUntilFinal().getOrElse { return Result.failure(it) }
        return if (confirm.isOkay) {
            Result.success(Unit)
        } else {
            Result.failure(IllegalStateException("download не прийнято: ${confirm.payload}"))
        }
    }

    /**
     * `oem unlock` запускает стирание данных и перезагрузку. Телефон успевает
     * исчезнуть с шины раньше, чем отдаст `OKAY`, — это не ошибка, а признак
     * того, что разблокировка пошла. Ответ `FAIL` от загрузчика остаётся
     * ошибкой всегда: там устройство на связи и прямо отказывает.
     */
    fun oemUnlock(): Result<String> {
        val res = usb.execute("oem unlock")
        val reply = res.getOrNull()
        if (reply != null) {
            return if (reply.isOkay) {
                Result.success(reply.payload.ifEmpty { "OKAY" })
            } else {
                Result.failure(IllegalStateException("oem unlock: ${reply.payload}"))
            }
        }
        val error = res.exceptionOrNull()
        // Команда не ушла — значит до загрузчика она не дошла, и пропажа
        // устройства тут ничего не доказывает.
        if (error is CommandNotSentException) {
            DebugLog.error(LogTag.FASTBOOT, "oem unlock: команду не надіслано — ${error.message}")
            return Result.failure(error)
        }
        val gone = waitUntilDisconnected()
        if (unlockSucceeded(reply = false, stillConnected = !gone)) {
            DebugLog.warn(
                LogTag.FASTBOOT,
                "oem unlock: відповіді немає, пристрій зник із шини — вважаю розблокованим" +
                    " (${error?.message})",
            )
            return Result.success(DISCONNECTED)
        }
        DebugLog.error(LogTag.FASTBOOT, "oem unlock: відповіді немає, пристрій на зв’язку — помилка")
        return Result.failure(error ?: IllegalStateException("oem unlock: немає відповіді"))
    }

    /** Ждёт до трёх секунд, пока устройство исчезнет с шины. */
    private fun waitUntilDisconnected(): Boolean {
        repeat(12) {
            if (!usb.isStillConnected()) return true
            Thread.sleep(250)
        }
        return !usb.isStillConnected()
    }

    fun reboot(): Result<Unit> = usb.execute("reboot").map { }
}

/**
 * Вся последовательность разблокировки.
 *
 * Порядок жёсткий: nonce одноразовый и `device/clear` его съедает, поэтому перед
 * `ahaUnlock` запрашивается новый. deviceToken живёт до перезагрузки целевого
 * устройства, поэтому вся цепочка идёт за один сеанс.
 */
class UnlockWorkflow(
    private val usb: FastbootUsb,
    private val api: UnlockApi,
) {

    fun interface Listener {
        fun onProgress(progress: UnlockProgress)
    }

    /**
     * Коды сервера, при которых имеет смысл пробовать другую зону дата-центра.
     *
     * `20031` — «привяжите аккаунт»: на привязанном устройстве Xiaomi отвечает
     * так при неверной зоне (это описано в справочнике кодов MiForge).
     * `20045` — «не тот дата-центр» прямо. `30002` — отсылка в Mi Community,
     * лечится тем же перебором зон.
     */
    internal companion object {
        const val CODE_INVALID_NONCE = 10005
        val ZONE_CODES = setOf(20031, 20045, 30002)
    }

    /** Один вызов ahaUnlock с заданным nonce. */
    private suspend fun requestAha(
        domain: String,
        product: String,
        token: String,
        nonce: String,
        session: UnlockSession,
    ): UnlockApiResult = api.ahaUnlock(
        domain = domain,
        product = product,
        deviceToken = token,
        nonce = nonce,
        ssecurity = session.ssecurity,
        deviceId = session.deviceId,
        userId = session.userId,
        cookies = session.cookies,
    )

    /**
     * Подпись в одной зоне: nonce и ahaUnlock, при устаревшем nonce — ещё раз.
     * null — зона не выдала nonce.
     */
    private suspend fun signAt(
        domain: String,
        product: String,
        token: String,
        session: UnlockSession,
    ): UnlockApiResult? {
        // nonce одноразовый: device/clear его уже израсходовал, поэтому
        // перед каждым ahaUnlock берётся новый — иначе гарантированный 10005.
        var fresh = api.nonce(domain, session.ssecurity, session.cookies)
        if (!fresh.isOk) {
            DebugLog.warn(LogTag.API, "nonce на $domain не отримано: ${fresh.code} ${fresh.desc}")
            return null
        }
        var attempt = requestAha(domain, product, token, fresh.json.optString("nonce"), session)
        if (attempt.code == CODE_INVALID_NONCE) {
            DebugLog.warn(LogTag.API, "ahaUnlock: nonce використано, беру новий")
            fresh = api.nonce(domain, session.ssecurity, session.cookies)
            if (fresh.isOk) {
                attempt = requestAha(domain, product, token, fresh.json.optString("nonce"), session)
            }
        }
        return attempt
    }

    /**
     * @param session авторизованная сессия разблокировки
     * @param device  уже выбранное USB-устройство (разрешение должно быть получено)
     * @param onConfirmClear вызывается перед необратимым шагом; false — отмена
     */
    suspend fun run(
        session: UnlockSession,
        device: UsbDevice,
        listener: Listener,
        onConfirmClear: suspend (cleanOrNot: Boolean, notice: String) -> Boolean = { _, _ -> true },
        /** Токен прочитан: его сохраняют, чтобы дальше спрашивать статус без телефона. */
        onToken: suspend (product: String, token: String) -> Unit = { _, _ -> },
    ): UnlockOutcome {
        // Текущий шаг: при исключении важно сказать, где именно встало,
        // а не валить всё на «DEVICE».
        var current = UnlockStep.DEVICE
        fun step(s: UnlockStep, uk: String, en: String, zh: String = en) {
            current = s
            DebugLog.add(LogLevel.INFO, LogTag.APP, "крок $s: $uk")
            listener.onProgress(UnlockProgress(s, uk, en, zh))
        }

        step(UnlockStep.DEVICE, "Відкриваю USB-пристрій", "Opening the USB device", "正在打开 USB 设备")
        DebugLog.add(
            LogLevel.INFO,
            LogTag.AUTH,
            "сесія: ssecurity ${session.ssecurity.length} симв., uid ${session.userId.length} симв., " +
                "deviceId ${session.deviceId.length} симв., cookies ${session.cookies.size}, " +
                "token ${session.serviceToken.length} симв., зона ${session.zone}",
        )
        // Имена cookie без значений: по ним видно, чего сервер не выдал.
        DebugLog.trace(LogTag.AUTH, "cookies сесії: ${session.cookies.keys.sorted().joinToString()}")
        usb.open(device).getOrElse {
            return UnlockOutcome.Failure(UnlockStep.DEVICE, it.message ?: "не вдалося відкрити пристрій")
        }
        try {
            step(UnlockStep.PRODUCT, "Читаю codename пристрою", "Reading the device codename", "正在读取设备代号")
            val product = FastbootCommands(usb).product().getOrElse {
                return UnlockOutcome.Failure(UnlockStep.PRODUCT, it.message ?: "немає codename")
            }
            listener.onProgress(UnlockProgress(UnlockStep.PRODUCT, "Пристрій: $product", "Device: $product", "设备：$product"))

            step(UnlockStep.TOKEN, "Читаю токен пристрою", "Reading the device token", "正在读取设备令牌")
            val token = FastbootCommands(usb).token().getOrElse {
                return UnlockOutcome.Failure(UnlockStep.TOKEN, it.message ?: "немає токена")
            }
            listener.onProgress(UnlockProgress(UnlockStep.TOKEN, "Токен отримано, ${token.length} символів", "Token received, ${token.length} chars", "已获取令牌，共 ${token.length} 个字符"))
            runCatching { onToken(product, token) }
                .onFailure { DebugLog.warn(LogTag.APP, "токен не збережено: ${it.message}") }

            // Домен сервиса Xiaomi называет сам в STS — токен привязан к нему.
            // Но `ahaUnlock` смотрит не на регион аккаунта, а на дата-центр,
            // которому принадлежит uid. Это разные вещи: аккаунт с регионом LV
            // может обслуживаться Сингапуром, и тогда честный запрос к eu-
            // получает «привяжите аккаунт» (20031) при живой привязке.
            // Поэтому дата-центр по uid идёт первым, дальше — STS и регион.
            val dataCenter = DataCenter.zoneForUid(session.userId)
            val domains = buildList {
                if (dataCenter != null) {
                    val byUid = UnlockApi.domainForZone(dataCenter)
                    if (byUid !in this) add(byUid)
                }
                if (session.stsDomain.isNotBlank()) add(session.stsDomain)
                val zoned = UnlockApi.domainForZone(session.zone)
                if (zoned !in this) add(zoned)
            }
            DebugLog.add(
                LogLevel.INFO,
                LogTag.API,
                "зона ${session.zone}, дата-центр ${dataCenter ?: "невідомий"}, " +
                    "домени ${domains.joinToString(" → ")}",
            )

            step(UnlockStep.NONCE, "Запитую nonce", "Requesting a nonce", "正在请求 nonce")
            var nonce1: UnlockApiResult? = null
            var domain = domains.first()
            var lastError: Throwable? = null
            for (candidate in domains) {
                try {
                    nonce1 = api.nonce(candidate, session.ssecurity, session.cookies)
                    domain = candidate
                    break
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    // 401 или домен недоступен — пробуем следующий.
                    lastError = error
                }
            }
            if (nonce1 == null) {
                val hint = if (lastError?.message?.contains("401") == true) {
                    "сервер відхилив сесію на всіх доменах (${domains.joinToString()}) — " +
                        "увійдіть у Mi Account заново"
                } else {
                    lastError?.message ?: "запит не пройшов"
                }
                return UnlockOutcome.Failure(UnlockStep.NONCE, hint)
            }
            DebugLog.trace(LogTag.API, "nonce: код ${nonce1.code} ${nonce1.desc}")
            if (!nonce1.isOk) {
                return UnlockOutcome.Failure(UnlockStep.NONCE, nonce1.desc, nonce1.code)
            }
            val nonce = nonce1.json.optString("nonce")
            if (nonce.isEmpty()) {
                return UnlockOutcome.Failure(UnlockStep.NONCE, "сервер повернув порожній nonce")
            }

            step(UnlockStep.CLEAR, "Перевіряю, чи буде стерто дані", "Checking whether data will be wiped", "正在检查是否会清除数据")
            val clear = api.deviceClear(domain, product, nonce, session.ssecurity, session.cookies)
            DebugLog.trace(LogTag.API, "device/clear: код ${clear.code} ${clear.desc}")
            if (!clear.isOk) {
                // Отказ на этом шаге не приговор: сервер отвечает так и на уже
                // разблокированном устройстве, и на неподходящей зоне. Идём
                // дальше — ответ ahaUnlock скажет точнее.
                DebugLog.warn(LogTag.API, "device/clear відмовив: ${clear.code} ${clear.desc}")
            }
            val info = api.parseClear(clear)
            listener.onProgress(
                UnlockProgress(
                    UnlockStep.CLEAR,
                    info.notice.ifEmpty { "перевірку пройдено" },
                    info.notice.ifEmpty { "check passed" },
                    info.notice.ifEmpty { "检查通过" },
                ),
            )
            if (!onConfirmClear(info.cleanOrNot, info.notice)) {
                return UnlockOutcome.Cancelled
            }

            step(UnlockStep.AHA, "Запитую підпис у Xiaomi", "Requesting the Xiaomi signature", "正在向小米请求解锁签名")
            // ahaUnlock привязан к дата-центру: при неверной зоне Xiaomi
            // отвечает 20031/20045 даже на привязанное устройство. В справочнике
            // кодов MiForge это прямо указано: «если аккаунт уже привязан,
            // выберите дата-центр вручную». Поэтому перебираем зоны, начиная
            // с той, где сработал nonce.
            val ahaDomains = buildList {
                add(domain)
                for (zone in listOf(
                    UnlockApi.ZONE_EUROPE,
                    UnlockApi.ZONE_SINGAPORE,
                    UnlockApi.ZONE_RUSSIA,
                    UnlockApi.ZONE_INDIA,
                    UnlockApi.ZONE_CHINA,
                )) {
                    val candidate = UnlockApi.domainForZone(zone)
                    if (candidate !in this) add(candidate)
                }
            }
            var aha: UnlockApiResult? = null
            for (candidate in ahaDomains) {
                val attempt = try {
                    signAt(candidate, product, token, session)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    // Недоступная зона не отменяет остальных и не затирает
                    // понятный ответ, уже полученный от другой.
                    DebugLog.warn(LogTag.API, "ahaUnlock на $candidate: ${error.message}")
                    lastError = error
                    continue
                } ?: continue
                DebugLog.add(
                    LogLevel.INFO, LogTag.API,
                    "ahaUnlock на $candidate: код ${attempt.code} ${attempt.desc}",
                )
                aha = attempt
                // Менять зону имеет смысл только при отказе «не та зона / не привязан».
                if (attempt.isOk || attempt.code !in ZONE_CODES) break
            }
            val result = aha ?: return UnlockOutcome.Failure(
                UnlockStep.AHA,
                "не вдалося отримати nonce в жодній зоні" + (lastError?.message?.let { " ($it)" } ?: ""),
            )
            if (!result.isOk) {
                // Тело отказа — единственный источник подробностей. Сервер
                // кладёт туда не только текст, поэтому печатаем все ключи,
                // кроме зашифрованных, чтобы не гадать.
                val fields = result.json.keys().asSequence()
                    .filter { it != "encryptData" }
                    .joinToString(", ") { key ->
                        val value = result.json.opt(key)
                        "$key=${value.toString().take(60)}"
                    }
                DebugLog.add(
                    LogLevel.INFO, LogTag.API,
                    "ahaUnlock: відмова ${result.code}, поля відповіді: $fields",
                )
                // Сервер называет uid, под которым оценивал запрос. Если он
                // расходится с uid сессии — устройство привязано к другому
                // аккаунту, и привязку надо делать тем, что в приложении.
                val answered = result.json.optString("uid")
                if (answered.isNotBlank()) {
                    val same = answered == session.userId
                    DebugLog.add(
                        LogLevel.INFO, LogTag.API,
                        "ahaUnlock: uid сервера $answered, uid сесії ${session.userId} — " +
                            if (same) "збігаються" else "РІЗНІ акаунти",
                    )
                }
                // Остаток ожидания. Сервер называет его в data.waitHour — это
                // единственное место, где вообще есть часы. Проверено на живом
                // ответе 20036: data={"waitHour":66}.
                val waitHours = result.json.optJSONObject("data")?.optInt("waitHour", 0)
                    ?.takeIf { it > 0 }
                if (waitHours != null) {
                    DebugLog.add(
                        LogLevel.INFO, LogTag.API,
                        "ahaUnlock: сервер назвав залишок очікування — $waitHours год",
                    )
                }
                return UnlockOutcome.Failure(UnlockStep.AHA, result.desc, result.code, waitHours)
            }
            val encryptData = result.json.optString("encryptData")
            if (encryptData.isEmpty()) {
                return UnlockOutcome.Failure(UnlockStep.AHA, "сервер повернув порожній encryptData")
            }

            step(UnlockStep.STAGE, "Передаю підпис у завантажувач", "Uploading the signature to the bootloader", "正在将签名写入引导加载程序")
            DebugLog.trace(LogTag.APP, "encryptData: ${encryptData.length} символів hex")
            val bytes = runCatching { UnlockCrypto.hexToBytes(encryptData) }.getOrElse {
                return UnlockOutcome.Failure(UnlockStep.STAGE, "encryptData не hex")
            }
            FastbootCommands(usb).stage(bytes).getOrElse {
                return UnlockOutcome.Failure(UnlockStep.STAGE, it.message ?: "stage відхилено")
            }

            step(UnlockStep.UNLOCK, "Розблоковую", "Unlocking", "正在解锁")
            val unlock = FastbootCommands(usb).oemUnlock().getOrElse {
                return UnlockOutcome.Failure(UnlockStep.UNLOCK, it.message ?: "oem unlock відхилено")
            }

            step(UnlockStep.DONE, "Готово", "Done", "完成")
            DebugLog.add(
                LogLevel.INFO,
                LogTag.APP,
                if (unlock == DISCONNECTED) {
                    "oem unlock: телефон пішов у перезавантаження — розблокування виконано"
                } else {
                    "oem unlock: завантажувач відповів «$unlock»"
                },
            )
            return UnlockOutcome.Success(unlock)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            // Любое исключение внутри шага: сеть, разбор ответа, USB.
            // В журнал — полный стек, на экран — понятная строка.
            DebugLog.error(
                LogTag.APP,
                "виняток на кроці $current: ${error::class.simpleName}: ${error.message}",
            )
            DebugLog.error(LogTag.APP, error.stackTraceToString().takeLast(3000))
            return UnlockOutcome.Failure(current, error.message ?: error::class.simpleName ?: "помилка")
        } finally {
            usb.close()
        }
    }
}
