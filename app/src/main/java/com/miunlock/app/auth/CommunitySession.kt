package com.miunlock.app.auth

import android.content.Context
import com.miunlock.app.data.DebugLog
import com.miunlock.app.data.LogTag
import com.miunlock.app.data.SettingsStore
import com.miunlock.app.domain.Credentials
import com.miunlock.app.domain.ProxySettings
import kotlinx.coroutines.CancellationException

/** Те, що сесії потрібно від входу Xiaomi; у тестах підміняється. */
interface SessionSource {
    suspend fun refresh(cookies: Map<String, String>, proxy: ProxySettings): RenewedToken?

    /** Країна акаунта; порожньо — не дізналися. */
    suspend fun region(cookies: Map<String, String>, proxy: ProxySettings): String
}

data class RenewedToken(val token: String, val expiresAtMs: Long?)

private class XiaomiSessionSource(context: Context) : SessionSource {
    private val auth by lazy { PythonMiAuth(context.applicationContext) }

    override suspend fun refresh(cookies: Map<String, String>, proxy: ProxySettings): RenewedToken? {
        runCatching { auth.setProxy(proxy) }
        return auth.refresh(CommunitySession.SID, cookies)?.takeIf { it.token.isNotBlank() }
            ?.let { RenewedToken(it.token, it.expiresAtMs) }
    }

    override suspend fun region(cookies: Map<String, String>, proxy: ProxySettings): String {
        runCatching { auth.setProxy(proxy) }
        return auth.accountZone(cookies).region
    }
}

/**
 * Продовжує сесію Mi Community без пароля й коду — за cookies останнього входу.
 *
 * Очікування квоти триває добами, а сесія може скінчитися будь-якої миті:
 * тоді о півночі сервер відповів би «потрібен вхід» замість розгляду заявки.
 *
 * @param accepted чи приймає Mi Community ці дані входу.
 */
class CommunitySession(
    context: Context,
    private val store: SettingsStore,
    private val source: SessionSource = XiaomiSessionSource(context),
    private val accepted: suspend (Credentials, ProxySettings) -> Boolean,
) {
    /** Сервер уже відповів «потрібен вхід»: втрачати нічого, новий токен беремо одразу. */
    suspend fun renew(): Boolean = replace(verify = false)

    /**
     * Завчасне продовження: старий токен ще може працювати, тому новий
     * займає його місце, лише коли Mi Community його прийняла.
     */
    suspend fun renewIfAging(neededUntilMs: Long): Boolean {
        val session = store.current().session
        if (!session.shouldRenew(System.currentTimeMillis(), neededUntilMs)) return false
        DebugLog.add("Сесія Mi Community може не дожити до подачі — продовжую завчасно")
        return replace(verify = true)
    }

    /** Дізнається країну акаунта, якщо під час входу її не збережено. */
    suspend fun learnRegion() {
        val settings = store.current()
        if (settings.accountRegion.isNotBlank()) return
        val token = settings.credentials.serviceToken
        val cookies = store.loginCookies(token).ifEmpty { return }
        val region = attempt { source.region(cookies, settings.proxy) }.orEmpty()
        if (region.isNotBlank()) store.setAccountRegion(token, region)
    }

    private suspend fun replace(verify: Boolean): Boolean {
        val settings = store.current()
        val old = settings.credentials
        val cookies = store.loginCookies(old.serviceToken)
        if (cookies.isEmpty()) {
            DebugLog.warn(LogTag.AUTH, "сесію Mi Community не продовжити: немає даних входу, потрібен новий вхід")
            return false
        }
        val fresh = attempt { source.refresh(cookies, settings.proxy) } ?: return false
        if (verify && attempt { accepted(old.copy(serviceToken = fresh.token), settings.proxy) } != true) {
            DebugLog.warn(LogTag.AUTH, "новий токен Mi Community не підтверджено — лишаю попередній")
            return false
        }
        // Поки оновлювали, людина могла ввійти іншим акаунтом — його не чіпаємо.
        if (!store.replaceToken(old.serviceToken, fresh.token, fresh.expiresAtMs)) return false
        DebugLog.add("Сесію Mi Community продовжено без входу")
        return true
    }

    private suspend fun <T> attempt(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        DebugLog.warn(LogTag.AUTH, "сесія Mi Community: ${e.message}")
        null
    }

    companion object {
        const val SID = "18n_bbs_global"
    }
}
