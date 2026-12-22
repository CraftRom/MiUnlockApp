package com.miunlock.app.data

import android.content.Context
import com.miunlock.app.auth.CommunitySession
import com.miunlock.app.unlock.SessionRefresher
import com.miunlock.app.unlock.UnlockStore

class AppContainer(context: Context) {
    val settingsStore = SettingsStore(context)
    // Сервер і годинник підміняються в наскрізних тестах служби.
    var api = XiaomiApi()
        internal set
    var timeSync = TimeSync()
        internal set
    val serverClock get() = ServerClock(api)
    val communitySession = CommunitySession(context, settingsStore)
    /** Сессия режима разблокировки — отдельно от сессии заявки. */
    val unlockStore = UnlockStore(context)
    /** Обновление сервисной сессии: токен unlock-домена живёт около часа. */
    val sessionRefresher = SessionRefresher(context, unlockStore)
}
