package com.miunlock.app.domain

import com.miunlock.app.update.Release
import com.miunlock.app.update.UpdateState
import java.time.Instant

data class Credentials(
    val serviceToken: String = "",
    val deviceId: String = "",
    val versionName: String = "5.4.11",
    val versionCode: Int = 500411,
    /** uid аккаунта: по нему видно, ЧЬЁ разрешение показывает статус. */
    val userId: String = "",
) {
    val isValid: Boolean get() = serviceToken.isNotBlank() && deviceId.isNotBlank()
}

enum class ProxyType { NONE, HTTP }

data class ProxySettings(
    val type: ProxyType = ProxyType.NONE,
    val host: String = "",
    val port: Int = 0,
    val username: String = "",
    val password: String = "",
) {
    val isEnabled: Boolean get() = type != ProxyType.NONE
    val isValid: Boolean get() = !isEnabled || (host.isNotBlank() && port in 1..65535)
}

data class UserSettings(
    val credentials: Credentials = Credentials(),
    val delayMs: Int = SubmitTiming.DEFAULT_ADVANCE_MS,
    /** Опережение считается по RTT прямо перед отправкой; ползунок это отключает. */
    val autoDelay: Boolean = true,
    /** Квота исчерпана — ждать следующей полуночи, а не останавливаться. */
    val repeatDaily: Boolean = true,
    /** Слати заявку через мобільний інтернет, навіть коли телефон у Wi-Fi. */
    val preferMobile: Boolean = false,
    val proxyType: ProxyType = ProxyType.NONE,
    val httpProxy: ProxySettings = ProxySettings(type = ProxyType.HTTP),
    val autoResume: Boolean = true,
    /** Коли система востаннє обірвала очікування; лише для показу. */
    val interruptedAt: Long? = null,
    /** Остання відповідь Xiaomi на заявку; переживає перехід до очікування й перезапуск. */
    val lastAnswer: LastAnswer? = null,
    /** Країна акаунта за відповіддю Xiaomi; лише для показу. */
    val accountRegion: String = "",
    /** Вік і строк сесії; змінюється разом із токеном, а не з налаштуваннями. */
    val session: SessionInfo = SessionInfo(),
    val vibration: Boolean = true,
    val statusNotifications: Boolean = true,
    val language: String = "uk",
    /** Пользователь нажал «Принять» с галочкой — окно про «попробуйте завтра» больше не показываем. */
    val hideRetryLaterHint: Boolean = false,
    val autoUpdateCheck: Boolean = true,
) {
    val proxy: ProxySettings
        get() = when (proxyType) {
            ProxyType.HTTP -> httpProxy
            ProxyType.NONE -> ProxySettings()
        }

    val wantsMobile: Boolean get() = preferMobile && !(proxy.isEnabled && isNearbyHost(proxy.host))
}

/** @param unexplained відповідь ще не пояснено людині: «спробуйте завтра» — не відмова. */
data class LastAnswer(val atMs: Long, val message: String, val unexplained: Boolean = false)

enum class RunPhase {
    IDLE, CHECKING, WAITING, WARMING, SENDING, SUCCESS, ERROR, STOPPED;

    /** Фонова подача триває. */
    val isRunning: Boolean
        get() = this == CHECKING || this == WAITING || this == WARMING || this == SENDING
}

data class ServiceSnapshot(
    val phase: RunPhase = RunPhase.IDLE,
    val message: String = "Готово до запуску",
    val target: Instant? = null,
    val lastServerTime: Instant? = null,
    val lastUpdated: Instant = Instant.now(),
    val attempt: Int = 0,
    /** Xiaomi ответил «попробуйте позже»: это не отказ, разрешение могло быть выдано. */
    val retryLater: Boolean = false,
)

data class StateResult(
    val code: Int,
    val message: String,
    val deadline: String = "",
    /** Сырые поля ответа: нужны, чтобы разбирать чужие статусы без гадания. */
    val isPass: Int = -1,
    val buttonState: Int = -1,
    /** Кінець блокування за відповіддю сервера. */
    val blockedUntil: Instant? = null,
)

/** Чи надсилати заявку ще раз тієї ж ночі. */
enum class FollowUp {
    /** Вирок або пряма відмова: повтор сьогодні нічого не змінить. */
    NONE,

    /** Сесія скінчилася або стався збій: заявку не розглянуто, а квота ще може бути. */
    AT_ONCE,

    /** Відповідь без вироку: сервер приймає наступну заявку не раніше ніж за хвилину. */
    AFTER_PAUSE,
}

data class ApplyResult(
    val code: Int,
    val message: String,
    val serverTime: Instant? = null,
    val successful: Boolean = false,
    /** Xiaomi не подтвердил результат явно: правду даст только проверка статуса. */
    val needsStateCheck: Boolean = false,
    val followUp: FollowUp = FollowUp.NONE,
    /** Акаунт заблоковано назавжди: щоденне повторення не має сенсу. */
    val banned: Boolean = false,
    /** Подачу з цього акаунта призупинено до вказаного моменту. */
    val blockedUntil: Instant? = null,
) {
    companion object {
        /**
         * З відповідей на основну й запасну заявки: Xiaomi розглядає одну, на
         * іншу каже «спробуйте за хвилину», тож важить та, де є вирок.
         */
        fun best(answers: List<ApplyResult>): ApplyResult? =
            answers.firstOrNull { it.successful } ?: answers.firstOrNull { !it.needsStateCheck } ?: answers.firstOrNull()
    }
}

sealed interface AppIntent {
    data class SetToken(val value: String) : AppIntent
    data class SetDeviceId(val value: String) : AppIntent
    data class SetDelay(val value: Int) : AppIntent
    data object EnableAutoDelay : AppIntent
    data class SetRepeatDaily(val value: Boolean) : AppIntent
    data class SetPreferMobile(val value: Boolean) : AppIntent
    data class SetProxy(val value: ProxySettings) : AppIntent
    data class SetAutoResume(val value: Boolean) : AppIntent
    data class SetVibration(val value: Boolean) : AppIntent
    data class SetHideRetryLaterHint(val value: Boolean) : AppIntent
    data class SetStatusNotifications(val value: Boolean) : AppIntent
    data class SetLanguage(val value: String) : AppIntent
    data object Save : AppIntent
    data object Start : AppIntent
    data object Stop : AppIntent
    data object CheckNow : AppIntent
    data object AnswerExplained : AppIntent
    data object CheckProxy : AppIntent
    data class SetAutoUpdateCheck(val value: Boolean) : AppIntent
    data object CheckUpdate : AppIntent
    data object CancelUpdate : AppIntent
    data class InstallUpdate(val release: Release) : AppIntent

    /** Системне вікно встановлення ще раз: попереднє могли закрити. */
    data object OpenInstaller : AppIntent
    data object DismissMessage : AppIntent
}

data class AppState(
    val settings: UserSettings = UserSettings(),
    val draftToken: String = "",
    val draftDeviceId: String = "",
    val snapshot: ServiceSnapshot = ServiceSnapshot(),
    val isBusy: Boolean = false,
    val proxyStatus: String? = null,
    val snackbar: String? = null,
    /** Сохранён ли токен телефона: без него часы ожидания не прочитать. */
    val hasDeviceToken: Boolean = false,
    /** Остання відповідь Xiaomi про акаунт; null — ще не питали. */
    val account: AccountCheck? = null,
    val timing: LinkTiming? = null,
    val links: Map<Transport, LinkTiming> = emptyMap(),
    val update: UpdateState = UpdateState(),
)
