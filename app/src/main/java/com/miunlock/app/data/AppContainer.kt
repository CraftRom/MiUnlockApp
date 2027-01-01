package com.miunlock.app.data

import android.content.Context
import com.miunlock.app.auth.CommunitySession
import com.miunlock.app.domain.AccountCheck
import com.miunlock.app.domain.LinkTiming
import com.miunlock.app.domain.Transport
import com.miunlock.app.service.UnlockService
import com.miunlock.app.unlock.AccountStatusChecker
import com.miunlock.app.unlock.SessionRefresher
import com.miunlock.app.unlock.UnlockStore
import com.miunlock.app.update.Updater
import com.miunlock.app.update.allowsInstall
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

class AppContainer(context: Context) {
    val settingsStore = SettingsStore(context)
    // Сервер і годинник підміняються в наскрізних тестах служби.
    var mobile = MobileLink(context)
        internal set
    var api = XiaomiApi { mobile.route }
        internal set
    var timeSync = TimeSync()
        internal set
    val serverClock get() = ServerClock(api)
    var communitySession = CommunitySession(context, settingsStore) { credentials, proxy ->
        val state = api.checkState(credentials, proxy)
        val known = state.code in KNOWN_STATES
        // «Увійдіть знову» вже неправда: сервер прийняв новий токен і назвав стан акаунта.
        if (known && account.value?.verdict == AccountCheck.Verdict.NEEDS_LOGIN) {
            account.value = AccountStatusChecker.fromState(state).toCheck()
        }
        known
    }
        internal set

    /** Остання відповідь про акаунт і останній замір затримки: їх оновлюють і служба, і кнопка «Перевірити». */
    val account = MutableStateFlow<AccountCheck?>(null)
    val timing = MutableStateFlow<LinkTiming?>(null)

    /** Найсвіжіший замір у кожній мережі: за ними видно, яка з них краща. */
    val links = MutableStateFlow<Map<Transport, LinkTiming>>(emptyMap())

    fun record(link: LinkTiming) {
        timing.value = link
        link.transport?.let { transport -> links.update { it + (transport to link) } }
    }

    val updater = Updater(context, settingsStore) { UnlockService.snapshot.value.allowsInstall(Instant.now()) }

    /** Сессия режима разблокировки — отдельно от сессии заявки. */
    val unlockStore = UnlockStore(context)
    /** Обновление сервисной сессии: токен unlock-домена живёт около часа. */
    val sessionRefresher = SessionRefresher(context, unlockStore)

    private companion object {
        /** Сервер упізнав акаунт і назвав його стан. */
        val KNOWN_STATES = 1..4
    }
}
