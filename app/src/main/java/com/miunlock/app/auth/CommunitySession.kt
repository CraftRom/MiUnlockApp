package com.miunlock.app.auth

import android.content.Context
import com.miunlock.app.data.DebugLog
import com.miunlock.app.data.LogTag
import com.miunlock.app.data.SettingsStore

/**
 * Продовжує сесію Mi Community без пароля й коду — за cookies останнього входу.
 *
 * Очікування квоти триває добами, а сесія може скінчитися будь-якої миті:
 * тоді о півночі сервер відповів би «потрібен вхід» замість розгляду заявки.
 */
class CommunitySession(context: Context, private val store: SettingsStore) {
    private val auth by lazy { PythonMiAuth(context.applicationContext) }

    suspend fun renew(): Boolean {
        val settings = store.current()
        val cookies = store.loginCookies(settings.credentials.serviceToken)
        if (cookies.isEmpty()) {
            DebugLog.warn(LogTag.AUTH, "сесію Mi Community не продовжити: немає даних входу, потрібен новий вхід")
            return false
        }
        runCatching { auth.setProxy(settings.proxy) }
        val token = auth.refresh(SID, cookies)?.token.orEmpty()
        if (token.isBlank()) return false
        // Поки оновлювали, людина могла ввійти іншим акаунтом — його не чіпаємо.
        if (!store.replaceToken(settings.credentials.serviceToken, token)) return false
        DebugLog.add("Сесію Mi Community продовжено без входу")
        return true
    }

    companion object {
        const val SID = "18n_bbs_global"
    }
}
