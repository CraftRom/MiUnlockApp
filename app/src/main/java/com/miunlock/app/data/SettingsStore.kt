package com.miunlock.app.data

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.miunlock.app.domain.Credentials
import com.miunlock.app.domain.LastAnswer
import com.miunlock.app.domain.ProxySettings
import com.miunlock.app.domain.ProxyType
import com.miunlock.app.domain.SessionInfo
import com.miunlock.app.domain.SubmitTiming
import com.miunlock.app.domain.UserSettings
import com.miunlock.app.domain.supportedLanguage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONObject

private val Context.dataStore by preferencesDataStore("mi_unlock_settings", corruptionHandler = startOver("налаштування"))

/** Пошкоджений файл (телефон вимкнувся посеред запису) інакше обривав би застосунок під час кожного запуску. */
internal fun startOver(what: String) = ReplaceFileCorruptionHandler {
    DebugLog.error(LogTag.APP, "сховище «$what» пошкоджено, починаю з порожнього: ${it.message}")
    emptyPreferences()
}

class SettingsStore(private val context: Context) {
    private object Keys {
        val token = stringPreferencesKey("service_token")
        val deviceId = stringPreferencesKey("device_id")
        val versionName = stringPreferencesKey("version_name")
        val versionCode = intPreferencesKey("version_code")
        val userId = stringPreferencesKey("account_user_id")
        // Новый ключ: прежние значения `delay_ms` измерены вместе с открытием
        // соединения и для прогретого завышены в несколько раз.
        val delayMs = intPreferencesKey("advance_ms")
        val autoDelay = booleanPreferencesKey("auto_advance")
        // Новий ключ: старий зберігав «вимкнено», хоча людина його не обирала.
        val repeatDaily = booleanPreferencesKey("repeat_until_granted")
        val preferMobile = booleanPreferencesKey("prefer_mobile")
        val proxyType = stringPreferencesKey("proxy_type")
        val proxyHost = stringPreferencesKey("proxy_host")
        val proxyPort = intPreferencesKey("proxy_port")
        val proxyUsername = stringPreferencesKey("proxy_username")
        val proxyPassword = stringPreferencesKey("proxy_password")
        val httpProxyHost = stringPreferencesKey("http_proxy_host")
        val httpProxyPort = intPreferencesKey("http_proxy_port")
        val httpProxyUsername = stringPreferencesKey("http_proxy_username")
        val httpProxyPassword = stringPreferencesKey("http_proxy_password")
        val autoResume = booleanPreferencesKey("auto_resume")
        val vibration = booleanPreferencesKey("vibration")
        val statusNotifications = booleanPreferencesKey("status_notifications")
        val language = stringPreferencesKey("language")
        val hideRetryLaterHint = booleanPreferencesKey("hide_retry_later_hint")
        val wasRunning = booleanPreferencesKey("was_running")
        val armedFor = longPreferencesKey("armed_for")
        val interruptedAt = longPreferencesKey("interrupted_at")
        /** Північ, за яку рахуємо заявки, і скільки їх уже пішло. */
        val quotaNight = longPreferencesKey("quota_night")
        val quotaSent = intPreferencesKey("quota_sent")
        val loginCookies = stringPreferencesKey("login_cookies")
        /** Токен, разом із яким отримано [loginCookies]: чужі cookies не підставляємо. */
        val loginToken = stringPreferencesKey("login_token")
        val loginAt = longPreferencesKey("login_token_at")
        val loginExpires = longPreferencesKey("login_token_expires")
        val loginRefused = booleanPreferencesKey("login_refused")
        val accountRegion = stringPreferencesKey("account_region")
        val autoUpdateCheck = booleanPreferencesKey("auto_update_check")
        val updateCheckedAt = longPreferencesKey("update_checked_at")
        val updateSeen = stringPreferencesKey("update_seen")
        val landingMs = intPreferencesKey("landing_ms")
        val answerAt = longPreferencesKey("last_answer_at")
        val answerText = stringPreferencesKey("last_answer_text")
        val answerUnexplained = booleanPreferencesKey("last_answer_unexplained")
    }

    val settings: Flow<UserSettings> = context.dataStore.data.map(::read)

    private fun read(p: Preferences): UserSettings {
        val proxyType = runCatching { ProxyType.valueOf(p[Keys.proxyType] ?: ProxyType.NONE.name) }
            .getOrDefault(ProxyType.NONE)
        val legacyProxy = ProxySettings(
            type = proxyType,
            host = p[Keys.proxyHost].orEmpty(),
            port = p[Keys.proxyPort] ?: 0,
            username = p[Keys.proxyUsername].orEmpty(),
            password = p[Keys.proxyPassword].orEmpty(),
        )
        // Вік і регіон належать саме тому токену, з яким їх отримали.
        val ownLogin = p[Keys.loginToken] != null && p[Keys.loginToken] == p[Keys.token]
        return UserSettings(
            credentials = Credentials(
                serviceToken = p[Keys.token].orEmpty(),
                deviceId = p[Keys.deviceId].orEmpty(),
                versionName = p[Keys.versionName] ?: "5.4.11",
                versionCode = p[Keys.versionCode] ?: 500411,
                userId = p[Keys.userId].orEmpty(),
            ),
            delayMs = (p[Keys.delayMs] ?: SubmitTiming.DEFAULT_ADVANCE_MS).coerceIn(0, SubmitTiming.MAX_ADVANCE_MS),
            autoDelay = p[Keys.autoDelay] ?: true,
            repeatDaily = p[Keys.repeatDaily] ?: true,
            preferMobile = p[Keys.preferMobile] ?: false,
            proxyType = proxyType,
            httpProxy = ProxySettings(
                type = ProxyType.HTTP,
                host = p[Keys.httpProxyHost] ?: if (proxyType == ProxyType.HTTP) legacyProxy.host else "",
                port = p[Keys.httpProxyPort] ?: if (proxyType == ProxyType.HTTP) legacyProxy.port else 0,
                username = p[Keys.httpProxyUsername] ?: if (proxyType == ProxyType.HTTP) legacyProxy.username else "",
                password = p[Keys.httpProxyPassword] ?: if (proxyType == ProxyType.HTTP) legacyProxy.password else "",
            ),
            autoResume = p[Keys.autoResume] ?: true,
            interruptedAt = p[Keys.interruptedAt],
            lastAnswer = p[Keys.answerAt]?.let {
                LastAnswer(it, p[Keys.answerText].orEmpty(), p[Keys.answerUnexplained] ?: false)
            },
            accountRegion = p[Keys.accountRegion].orEmpty().takeIf { ownLogin }.orEmpty(),
            session = if (ownLogin) SessionInfo(
                p[Keys.loginAt], p[Keys.loginExpires], renewable = true, refused = p[Keys.loginRefused] ?: false,
            ) else SessionInfo(),
            vibration = p[Keys.vibration] ?: true,
            statusNotifications = p[Keys.statusNotifications] ?: true,
            language = supportedLanguage(p[Keys.language]),
            hideRetryLaterHint = p[Keys.hideRetryLaterHint] ?: false,
            autoUpdateCheck = p[Keys.autoUpdateCheck] ?: true,
        )
    }

    suspend fun current() = settings.first()

    /**
     * Меняет настройки одной транзакцией. Раздельные чтение и запись теряли
     * правки, если между ними успевала пройти другая (быстрый ввод, вход).
     */
    suspend fun update(transform: UserSettings.() -> UserSettings) {
        context.dataStore.edit { p ->
            val settings = read(p).transform()
            p[Keys.token] = settings.credentials.serviceToken.trim()
            p[Keys.deviceId] = settings.credentials.deviceId.trim()
            p[Keys.versionName] = settings.credentials.versionName
            p[Keys.versionCode] = settings.credentials.versionCode
            p[Keys.userId] = settings.credentials.userId
            p[Keys.delayMs] = settings.delayMs.coerceIn(0, SubmitTiming.MAX_ADVANCE_MS)
            p[Keys.autoDelay] = settings.autoDelay
            p[Keys.repeatDaily] = settings.repeatDaily
            p[Keys.preferMobile] = settings.preferMobile
            p[Keys.proxyType] = settings.proxyType.name
            p[Keys.httpProxyHost] = settings.httpProxy.host.trim()
            p[Keys.httpProxyPort] = settings.httpProxy.port.coerceIn(0, 65535)
            p[Keys.httpProxyUsername] = settings.httpProxy.username.trim()
            p[Keys.httpProxyPassword] = settings.httpProxy.password
            p[Keys.autoResume] = settings.autoResume
            p[Keys.vibration] = settings.vibration
            p[Keys.statusNotifications] = settings.statusNotifications
            p[Keys.language] = settings.language
            p[Keys.hideRetryLaterHint] = settings.hideRetryLaterHint
            p[Keys.autoUpdateCheck] = settings.autoUpdateCheck
        }
    }

    suspend fun updateCheckedAt(): Long? = context.dataStore.data.first()[Keys.updateCheckedAt]

    suspend fun setUpdateCheckedAt(epochMs: Long) {
        context.dataStore.edit { it[Keys.updateCheckedAt] = epochMs }
    }

    /** Версія, про яку людина вже знає: двічі про неї не сповіщаємо. */
    suspend fun updateSeen(): String? = context.dataStore.data.first()[Keys.updateSeen]

    suspend fun setUpdateSeen(version: String) {
        context.dataStore.edit { it[Keys.updateSeen] = version }
    }

    suspend fun markRunning(value: Boolean) {
        context.dataStore.edit {
            it[Keys.wasRunning] = value
            if (!value) it.remove(Keys.armedFor)
        }
    }

    suspend fun shouldResume(): Boolean {
        val p = context.dataStore.data.first()
        return (p[Keys.autoResume] ?: true) && (p[Keys.wasRunning] ?: false)
    }

    /** Подачу заплановано, і людина її не зупиняла. */
    suspend fun isArmed(): Boolean = context.dataStore.data.first()[Keys.wasRunning] ?: false

    /** Північ, на яку заплановано подачу; переживає смерть процесу. */
    suspend fun armedFor(): Long? = context.dataStore.data.first()[Keys.armedFor]

    suspend fun setArmedFor(epochMs: Long) {
        context.dataStore.edit { it[Keys.armedFor] = epochMs }
    }

    /** Скільки заявок уже пішло за ніч [midnightMs]; переживає смерть процесу. */
    suspend fun sentAt(midnightMs: Long): Int = sentAt(context.dataStore.data.first(), midnightMs)

    private fun sentAt(p: Preferences, midnightMs: Long): Int =
        if (p[Keys.quotaNight] == midnightMs) p[Keys.quotaSent] ?: 0 else 0

    /** Записи можуть прийти не по черзі, тож лічильник лише зростає. */
    suspend fun setSentAt(midnightMs: Long, count: Int) {
        context.dataStore.edit {
            val known = sentAt(it, midnightMs)
            it[Keys.quotaNight] = midnightMs
            it[Keys.quotaSent] = maxOf(known, count)
        }
    }

    /** Дані входу, за якими сесію [token] можна продовжити без пароля. */
    suspend fun loginCookies(token: String): Map<String, String> {
        val p = context.dataStore.data.first()
        if (token.isBlank() || p[Keys.loginToken] != token) return emptyMap()
        return runCatching {
            val json = JSONObject(p[Keys.loginCookies].orEmpty())
            json.keys().asSequence().associateWith { json.getString(it) }
        }.getOrDefault(emptyMap())
    }

    suspend fun saveLoginCookies(token: String, cookies: Map<String, String>, region: String = "", expiresAtMs: Long? = null) {
        context.dataStore.edit {
            it[Keys.loginToken] = token.trim()
            it[Keys.accountRegion] = region
            it.stampToken(expiresAtMs)
            it[Keys.loginCookies] = JSONObject(cookies as Map<*, *>).toString()
        }
    }

    private fun MutablePreferences.stampToken(expiresAtMs: Long?) {
        this[Keys.loginAt] = System.currentTimeMillis()
        remove(Keys.loginRefused)
        if (expiresAtMs == null) remove(Keys.loginExpires) else this[Keys.loginExpires] = expiresAtMs
    }

    /** Xiaomi не продовжує сесію [token] без пароля; новий вхід це скасовує. */
    suspend fun setLoginRefused(token: String) {
        context.dataStore.edit { if (it[Keys.loginToken] == token) it[Keys.loginRefused] = true }
    }

    /** Регіон іншого акаунта не записуємо: [token] міг змінитися, поки його питали. */
    suspend fun setAccountRegion(token: String, region: String) {
        context.dataStore.edit { if (it[Keys.loginToken] == token) it[Keys.accountRegion] = region }
    }

    /** @return false, якщо поточний токен уже не [old]. */
    suspend fun replaceToken(old: String, new: String, expiresAtMs: Long? = null): Boolean {
        var replaced = false
        context.dataStore.edit {
            replaced = it[Keys.token] == old
            if (replaced) {
                it[Keys.token] = new.trim()
                it[Keys.loginToken] = new.trim()
                it.stampToken(expiresAtMs)
            }
        }
        return replaced
    }

    /** На скільки після півночі має прийти заявка; підлаштовується за відповідями. */
    suspend fun landingMs(): Int = context.dataStore.data.first()[Keys.landingMs] ?: SubmitTiming.LANDING_MS

    suspend fun setLandingMs(value: Int) {
        context.dataStore.edit { it[Keys.landingMs] = value }
    }

    suspend fun setLastAnswer(answer: LastAnswer?) {
        context.dataStore.edit {
            if (answer == null) {
                it.remove(Keys.answerAt)
                it.remove(Keys.answerText)
                it.remove(Keys.answerUnexplained)
            } else {
                it[Keys.answerAt] = answer.atMs
                it[Keys.answerText] = answer.message
                it[Keys.answerUnexplained] = answer.unexplained
            }
        }
    }

    suspend fun markAnswerExplained() {
        context.dataStore.edit { it[Keys.answerUnexplained] = false }
    }

    suspend fun setInterruptedAt(epochMs: Long?) {
        context.dataStore.edit {
            if (epochMs == null) it.remove(Keys.interruptedAt) else it[Keys.interruptedAt] = epochMs
        }
    }
}
