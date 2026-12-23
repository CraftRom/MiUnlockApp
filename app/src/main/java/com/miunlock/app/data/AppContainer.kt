package com.miunlock.app.data

import android.content.Context
import com.miunlock.app.auth.CommunitySession
import com.miunlock.app.domain.AccountCheck
import com.miunlock.app.domain.LinkTiming
import com.miunlock.app.unlock.SessionRefresher
import com.miunlock.app.unlock.UnlockStore
import kotlinx.coroutines.flow.MutableStateFlow

class AppContainer(context: Context) {
    val settingsStore = SettingsStore(context)
    // Сервер і годинник підміняються в наскрізних тестах служби.
    var api = XiaomiApi()
        internal set
    var timeSync = TimeSync()
        internal set
    val serverClock get() = ServerClock(api)
    val communitySession = CommunitySession(context, settingsStore) { credentials, proxy ->
        api.checkState(credentials, proxy).code in KNOWN_STATES
    }

    /** Остання відповідь про акаунт і останній замір затримки: їх оновлюють і служба, і кнопка «Перевірити». */
    val account = MutableStateFlow<AccountCheck?>(null)
    val timing = MutableStateFlow<LinkTiming?>(null)
    val updates = Updates(context, settingsStore)

    /** Сессия режима разблокировки — отдельно от сессии заявки. */
    val unlockStore = UnlockStore(context)
    /** Обновление сервисной сессии: токен unlock-домена живёт около часа. */
    val sessionRefresher = SessionRefresher(context, unlockStore)

    private companion object {
        /** Сервер упізнав акаунт і назвав його стан. */
        val KNOWN_STATES = 1..4
    }
}
