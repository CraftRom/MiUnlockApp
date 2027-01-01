package com.miunlock.app.auth

import android.content.Context
import com.miunlock.app.data.DebugLog
import com.miunlock.app.data.LogTag
import com.miunlock.app.data.SettingsStore
import com.miunlock.app.domain.Credentials
import com.miunlock.app.domain.ProxySettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Те, що сесії потрібно від входу Xiaomi; у тестах підміняється. */
interface SessionSource {
    /** @throws SessionRefusedException Xiaomi вимагає новий вхід. */
    suspend fun refresh(cookies: Map<String, String>, proxy: ProxySettings): RenewedToken?

    /** Країна акаунта; порожньо — не дізналися. */
    suspend fun region(cookies: Map<String, String>, proxy: ProxySettings): String
}

/** Xiaomi відповіла, що без пароля сесії вже не дасть. Збій мережі сюди не належить. */
class SessionRefusedException : Exception("Xiaomi вимагає новий вхід")

data class RenewedToken(val token: String, val expiresAtMs: Long?)

private class XiaomiSessionSource(context: Context) : SessionSource {
    private val auth by lazy { PythonMiAuth(context.applicationContext) }

    override suspend fun refresh(cookies: Map<String, String>, proxy: ProxySettings): RenewedToken? {
        auth.setProxy(proxy)
        return auth.refresh(CommunitySession.SID, cookies)?.takeIf { it.token.isNotBlank() }
            ?.let { RenewedToken(it.token, it.expiresAtMs) }
    }

    override suspend fun region(cookies: Map<String, String>, proxy: ProxySettings): String {
        auth.setProxy(proxy)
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
    /** Продовжують і служба, і відкритий застосунок: два запити водночас ні до чого. */
    private val turn = Mutex()

    /** Токен, який застосунок отримав сам: акаунт той самий, людина не входила. */
    @Volatile
    var renewedToken: String? = null
        private set

    /** Сервер уже відповів «потрібен вхід»: втрачати нічого, новий токен беремо одразу. */
    suspend fun renew(): Boolean {
        val rejected = store.current().credentials.serviceToken
        return turn.withLock {
            // Поки чекали черги, токен могли вже замінити.
            store.current().credentials.serviceToken != rejected || replace(verify = false)
        }
    }

    /** Строк минув: не чекаємо до подачі, щоб відмову Xiaomi людина побачила завчасно. */
    suspend fun renewIfExpired(): Boolean = turn.withLock {
        val session = store.current().session
        if (!session.isExpired(System.currentTimeMillis()) || !session.canRenew) return false
        DebugLog.add("Строк сесії Mi Community минув — відновлюю без пароля")
        replace(verify = true)
    }

    /**
     * Завчасне продовження: старий токен ще може працювати, тому новий
     * займає його місце, лише коли Mi Community його прийняла.
     */
    suspend fun renewIfAging(neededUntilMs: Long): Boolean = turn.withLock {
        val session = store.current().session
        if (!session.shouldRenew(System.currentTimeMillis(), neededUntilMs)) return false
        DebugLog.add("Сесія Mi Community може не дожити до подачі — продовжую завчасно")
        replace(verify = true)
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
        val fresh = try {
            attempt { source.refresh(cookies, settings.proxy) } ?: return false
        } catch (_: SessionRefusedException) {
            DebugLog.warn(LogTag.AUTH, "Xiaomi не продовжує сесію Mi Community без пароля — потрібен новий вхід")
            store.setLoginRefused(old.serviceToken)
            return false
        }
        if (verify && attempt { accepted(old.copy(serviceToken = fresh.token), settings.proxy) } != true) {
            DebugLog.warn(LogTag.AUTH, "новий токен Mi Community не підтверджено — лишаю попередній")
            return false
        }
        renewedToken = fresh.token.trim()
        // Поки оновлювали, людина могла ввійти іншим акаунтом — його не чіпаємо.
        if (!store.replaceToken(old.serviceToken, fresh.token, fresh.expiresAtMs)) return false
        DebugLog.add("Сесію Mi Community продовжено без входу")
        return true
    }

    private suspend fun <T> attempt(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: SessionRefusedException) {
        throw e
    } catch (e: Exception) {
        DebugLog.warn(LogTag.AUTH, "сесія Mi Community: ${e.message}")
        null
    }

    companion object {
        const val SID = "18n_bbs_global"
    }
}
