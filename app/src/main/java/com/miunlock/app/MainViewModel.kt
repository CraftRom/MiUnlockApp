package com.miunlock.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.miunlock.app.domain.ProxyType
import com.miunlock.app.domain.AppIntent
import com.miunlock.app.domain.AppState
import com.miunlock.app.domain.Credentials
import com.miunlock.app.domain.Transport
import com.miunlock.app.data.AuthDump
import com.miunlock.app.data.DebugLog
import com.miunlock.app.data.XiaomiApi
import com.miunlock.app.data.linkTiming
import com.miunlock.app.data.readNetwork
import com.miunlock.app.unlock.AccountStatus
import com.miunlock.app.unlock.AccountStatusChecker
import com.miunlock.app.unlock.StatusCheck
import com.miunlock.app.unlock.UnlockApi
import com.miunlock.app.unlock.UnlockOutcome
import com.miunlock.app.data.LogTag
import com.miunlock.app.service.UnlockService
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as MiUnlockApp
    private val drafts = MutableStateFlow(DraftState())
    private val snackbar = MutableStateFlow<String?>(null)
    private val busy = MutableStateFlow(false)
    private val proxyStatus = MutableStateFlow<String?>(null)
    /** Есть ли сохранённый токен телефона: по нему читаются часы ожидания. */
    private val hasDeviceToken = MutableStateFlow(false)

    init {
        viewModelScope.launch {
            hasDeviceToken.value = app.container.unlockStore.deviceToken() != null
            // Дамп собираем сразу: лог копируют и без нажатия «Проверить»,
            // а без сессии в нём нечего разбирать.
            refreshAuthDump()
        }
    }

    /** Прошивка вбила службу під час очікування: продовжуємо щоразу, коли застосунок відкрили. */
    fun resumeInterrupted() {
        viewModelScope.launch {
            if (UnlockService.isScheduling || !app.container.settingsStore.isArmed()) return@launch
            runCatching { UnlockService.wake(app) }
                .onFailure { DebugLog.error(LogTag.APP, "очікування не відновлено: ${it.message}") }
        }
    }

    /** Строк сесії минув, але пароль для нової не потрібен: відновлюємо, щойно застосунок відкрили. */
    fun renewSession() {
        viewModelScope.launch {
            if (app.container.communitySession.renewIfExpired()) refreshAuthDump()
        }
    }

    /** Обновляет блок сессии в журнале: по нему видно, полна ли сессия и тот ли это аккаунт. */
    suspend fun refreshAuthDump() {
        val settings = app.container.settingsStore.current()
        val unlock = app.container.unlockStore.session()
        val saved = app.container.unlockStore.deviceToken()
        val dump = buildString {
            if (settings.credentials.isValid) {
                appendLine(AuthDump.forApply(settings.credentials, settings.proxy))
            }
            if (unlock.isValid) {
                appendLine(AuthDump.forUnlock(unlock, saved, app.container.unlockStore.proxy()))
            }
        }.trimEnd()
        if (dump.isNotBlank()) DebugLog.setAuthDump(dump)
    }

    val state = combine(
        app.container.settingsStore.settings,
        UnlockService.snapshot,
        drafts,
        snackbar,
        busy,
    ) { settings, snapshot, draft, message, isBusy ->
        AppState(
            settings = settings,
            draftToken = draft.token ?: settings.credentials.serviceToken,
            draftDeviceId = draft.deviceId ?: settings.credentials.deviceId,
            snapshot = snapshot,
            isBusy = isBusy,
            snackbar = message,
        )
    }.combine(proxyStatus) { appState, currentProxyStatus ->
        appState.copy(proxyStatus = currentProxyStatus)
    }.combine(hasDeviceToken) { appState, token ->
        appState.copy(hasDeviceToken = token)
    }.combine(app.container.account) { appState, account ->
        appState.copy(account = account)
    }.combine(app.container.timing) { appState, timing ->
        appState.copy(timing = timing)
    }.combine(app.container.links) { appState, links ->
        appState.copy(links = links)
    }.combine(app.container.updater.state) { appState, update ->
        appState.copy(update = update)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppState())

    fun dispatch(intent: AppIntent) {
        when (intent) {
            is AppIntent.SetToken -> drafts.value = drafts.value.copy(token = intent.value)
            is AppIntent.SetDeviceId -> drafts.value = drafts.value.copy(deviceId = intent.value)
            is AppIntent.SetDelay -> updateSettings { copy(delayMs = intent.value, autoDelay = false) }
            AppIntent.EnableAutoDelay -> updateSettings { copy(autoDelay = true) }
            is AppIntent.SetRepeatDaily -> updateSettings { copy(repeatDaily = intent.value) }
            is AppIntent.SetPreferMobile -> updateSettings { copy(preferMobile = intent.value) }
            is AppIntent.SetProxy -> {
                // Адресу зберігаємо й для вимкненого проксі, щоб не вводити її знову.
                updateSettings { copy(proxyType = intent.value.type, httpProxy = intent.value.copy(type = ProxyType.HTTP)) }
                proxyStatus.value = "Проксі не перевірено"
            }
            is AppIntent.SetAutoResume -> updateSettings { copy(autoResume = intent.value) }
            is AppIntent.SetVibration -> updateSettings { copy(vibration = intent.value) }
            is AppIntent.SetHideRetryLaterHint -> updateSettings { copy(hideRetryLaterHint = intent.value) }
            is AppIntent.SetStatusNotifications -> updateSettings { copy(statusNotifications = intent.value) }
            is AppIntent.SetLanguage -> updateSettings { copy(language = intent.value) }
            AppIntent.Save -> saveCredentials()
            AppIntent.Start -> start()
            AppIntent.Stop -> UnlockService.stop(getApplication())
            AppIntent.AnswerExplained -> viewModelScope.launch { app.container.settingsStore.markAnswerExplained() }
            AppIntent.CheckNow -> checkNow()
            AppIntent.CheckProxy -> checkProxy()
            is AppIntent.SetAutoUpdateCheck -> updateSettings { copy(autoUpdateCheck = intent.value) }
            AppIntent.CheckUpdate -> app.container.updater.check()
            is AppIntent.InstallUpdate -> app.container.updater.downloadAndInstall(intent.release)
            AppIntent.CancelUpdate -> app.container.updater.cancel()
            AppIntent.OpenInstaller -> app.container.updater.openInstaller()
            AppIntent.DismissMessage -> snackbar.value = null
        }
    }

    private fun saveCredentials() = viewModelScope.launch {
        val current = state.value
        app.container.settingsStore.update {
            copy(
                credentials = credentials.copy(
                    serviceToken = current.draftToken.trim(),
                    deviceId = current.draftDeviceId.trim(),
                ),
            )
        }
        drafts.value = DraftState()
        snackbar.value = "Дані збережено локально"
    }

    private fun start() = viewModelScope.launch {
        saveDraftSilently()
        if (!state.value.settings.credentials.isValid &&
            (state.value.draftToken.isBlank() || state.value.draftDeviceId.isBlank())) {
            snackbar.value = "Спочатку вкажіть serviceToken і deviceId"
            return@launch
        }
        DebugLog.add("Запуск фонового подання заявки")
        // Поки зберігали дані, застосунок могли згорнути, а з фону Android службу не запускає.
        runCatching { UnlockService.start(getApplication()) }.onFailure {
            DebugLog.error(LogTag.APP, "службу не запущено: ${it.message}")
            snackbar.value = UnlockService.NOT_ALLOWED_MESSAGE
        }
    }

    /**
     * Проверка при нажатии «Проверить»: измеряет задержку и ставит смещение.
     * Если телефон уже подключали и сохранён токен — дополнительно спрашивает
     * остаток ожидания. Mi Community как источник статуса не используется:
     * при пустом uid он отвечает дефолтом и вводит в заблуждение.
     */
    private fun checkNow() = viewModelScope.launch {
        busy.value = true
        DebugLog.add("Запуск перевірки")
        saveDraftSilently()
        val savedSettings = app.container.settingsStore.current()
        val credentials = savedSettings.credentials.takeIf { it.isValid }
            ?: Credentials(state.value.draftToken, state.value.draftDeviceId)
        if (!credentials.isValid) {
            snackbar.value = "Спочатку вкажіть дані акаунта"
            busy.value = false
            return@launch
        }
        try {
            DebugLog.setAuthDump(AuthDump.forApply(credentials, savedSettings.proxy))
            val landing = app.container.settingsStore.landingMs()
            if (savedSettings.wantsMobile) app.container.mobile.hold(this@MainViewModel)
            val clock = async { app.container.timeSync.sync() }
            var check = app.container.api.measureState(credentials, savedSettings.proxy, landing)
            // Сесію часто можна продовжити без пароля — тоді новий вхід не потрібен.
            if (check.state.message == XiaomiApi.NEEDS_LOGIN && app.container.communitySession.renew()) {
                check = app.container.api.measureState(app.container.settingsStore.current().credentials, savedSettings.proxy, landing)
            }
            app.container.account.value = AccountStatusChecker.fromState(check.state).toCheck()
            val transport = if (app.container.api.usesMobile(savedSettings.proxy)) {
                Transport.CELLULAR
            } else {
                readNetwork(app, savedSettings.proxy).transport
            }
            app.container.record(linkTiming(check.series, check.recommendedDelayMs, clock.await(), transport))
            app.container.communitySession.learnRegion()
            // Під час очікування ручне випередження лишаємо за людиною.
            if (!state.value.snapshot.phase.isRunning) {
                app.container.settingsStore.update { copy(delayMs = check.recommendedDelayMs, autoDelay = true) }
            }
            if (savedSettings.proxy.isEnabled) proxyStatus.value = "Проксі підключено"
            DebugLog.add("Випередження: ${check.recommendedDelayMs} мс (RTT / 2 мінус запас на прихід після півночі)")

            // Часы знает только unlock-сервер и только по токену устройства.
            // Нет токена — не гадаем, показываем одно смещение.
            val saved = app.container.unlockStore.deviceToken()
            val stored = app.container.unlockStore.session()
            val status = if (saved != null && stored.isValid) {
                val session = app.container.sessionRefresher.refresh(stored)
                if (saved.uid.isNotBlank() && session.userId.isNotBlank() && saved.uid != session.userId) {
                    // Токен читали под другим аккаунтом: ответ был бы про чужой.
                    DebugLog.add("токен від uid ${saved.uid}, сесія ${session.userId} — години не запитую")
                    null
                } else {
                    val outcome = StatusCheck(UnlockApi(app.container.unlockStore.proxy())).byToken(session, saved)
                    val hours = (outcome as? UnlockOutcome.Failure)?.waitHours
                    when {
                        hours != null -> AccountStatus(granted = true, waitHours = hours, source = "token")
                        outcome is UnlockOutcome.Success -> AccountStatus(granted = true, source = "token")
                        else -> null
                    }
                }
            } else {
                DebugLog.add("токена телефона немає — залишок очікування не запитую")
                null
            }
            snackbar.value = when {
                status == null -> "${check.state.message}. Випередження: ${check.recommendedDelayMs} мс"
                status.waitHours != null -> "Залишилося ${status.waitHours} год · випередження ${check.recommendedDelayMs} мс"
                status.granted -> "Дозвіл є · випередження ${check.recommendedDelayMs} мс"
                // Токен телефона дозволу не підтвердив — говоримо, що каже Mi Community.
                else -> "${check.state.message}. Випередження: ${check.recommendedDelayMs} мс"
            }
            hasDeviceToken.value = app.container.unlockStore.deviceToken() != null
        } catch (error: Exception) {
            if (state.value.settings.proxy.isEnabled) proxyStatus.value = "Проксі недоступний"
            DebugLog.error(LogTag.API, "Помилка перевірки: ${errorSummary(error)}")
            snackbar.value = "Помилка перевірки: ${proxyError(error)}"
        } finally {
            app.container.mobile.release(this@MainViewModel)
            busy.value = false
        }
    }

    private fun checkProxy() = viewModelScope.launch {
        val proxy = state.value.settings.proxy
        busy.value = true
        DebugLog.add("Перевірка ${proxy.type.name} проксі")
        try {
            app.container.api.checkProxy(proxy)
            proxyStatus.value = "Проксі підключено"
            DebugLog.add("Проксі підключено")
        } catch (error: Exception) {
            proxyStatus.value = "Проксі недоступний"
            DebugLog.error(LogTag.API, "Помилка проксі: ${errorSummary(error)}")
            snackbar.value = "Помилка проксі: ${proxyError(error)}"
        } finally {
            busy.value = false
        }
    }

    private suspend fun saveDraftSilently() {
        val s = state.value
        if (s.draftToken != s.settings.credentials.serviceToken ||
            s.draftDeviceId != s.settings.credentials.deviceId) {
            app.container.settingsStore.update {
                copy(
                    credentials = credentials.copy(
                        serviceToken = s.draftToken.trim(),
                        deviceId = s.draftDeviceId.trim(),
                    ),
                )
            }
            drafts.value = DraftState()
        }
    }

    private fun updateSettings(transform: com.miunlock.app.domain.UserSettings.() -> com.miunlock.app.domain.UserSettings) {
        // База — из хранилища, а не из state: до первой эмиссии там дефолты,
        // и сохранение затёрло бы токен и deviceId.
        viewModelScope.launch { app.container.settingsStore.update(transform) }
    }

    private fun proxyError(error: Exception): String = error.message ?: "невідома"

    private fun errorSummary(error: Exception): String = error::class.simpleName ?: "невідома помилка"

    private data class DraftState(val token: String? = null, val deviceId: String? = null)
}
