package com.miunlock.app.update

import com.miunlock.app.BuildConfig
import com.miunlock.app.domain.RunPhase
import com.miunlock.app.domain.ServiceSnapshot
import java.time.Duration
import java.time.Instant

/** [BUSY] — ось-ось подача заявки: файл завантажено, а встановлення перезапустило б застосунок. */
enum class UpdateProblem { NETWORK, LIMIT, SERVER, DAMAGED, OTHER_KEY, WRONG_APP, INSTALL, BUSY }

enum class UpdateStep { NONE, DOWNLOADING, INSTALLING }

data class UpdateState(
    val releases: List<Release> = emptyList(),
    val checkedAt: Long = 0L,
    val isChecking: Boolean = false,
    val step: UpdateStep = UpdateStep.NONE,
    val percent: Int = 0,
    val problem: UpdateProblem? = null,
    /** Пояснення системи, якщо воно є. */
    val details: String? = null,
) {
    /** Нові випуски, від найновішого: журнал показуємо й за пропущені версії. */
    fun newer(installed: Int = BuildConfig.VERSION_CODE): List<Release> =
        releases.filter { !it.isPrerelease && it.versionCode > installed }
}

/** Встановлення перезапускає застосунок, тож перед подачею й під час неї його не починаємо. */
fun ServiceSnapshot.allowsInstall(now: Instant): Boolean = when {
    !phase.isRunning -> true
    phase != RunPhase.WAITING -> false
    else -> target == null || Duration.between(now, target) > INSTALL_MARGIN
}

private val INSTALL_MARGIN: Duration = Duration.ofMinutes(15)
