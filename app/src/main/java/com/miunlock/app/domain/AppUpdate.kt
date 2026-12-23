package com.miunlock.app.domain

import java.time.Duration
import java.time.Instant

/** Номер версії з тега `v1.6.2` або назви збірки `v1.6.2-build4`. */
data class AppVersion(val major: Int, val minor: Int, val patch: Int) : Comparable<AppVersion> {
    override fun compareTo(other: AppVersion) = compareValuesBy(this, other, { it.major }, { it.minor }, { it.patch })
    override fun toString() = "$major.$minor.$patch"

    companion object {
        private val FORMAT = Regex("""^v?(\d{1,5})\.(\d{1,5})\.(\d{1,5})(?:-.*)?$""")

        fun parse(text: String): AppVersion? = FORMAT.find(text.trim())?.destructured
            ?.let { (major, minor, patch) -> AppVersion(major.toInt(), minor.toInt(), patch.toInt()) }
    }
}

/** Випуск на GitHub, готовий до завантаження. */
data class AppRelease(
    val version: AppVersion,
    val publishedAt: Instant?,
    val notes: String,
    val sizeBytes: Long,
    val url: String,
    /** Контрольна сума файлу за даними GitHub; null — її не названо. */
    val sha256: String?,
)

enum class UpdatePhase { IDLE, CHECKING, UP_TO_DATE, AVAILABLE, DOWNLOADING, READY }

enum class UpdateProblem {
    CHECK_FAILED, DOWNLOAD_FAILED,

    /** Файл не той, який опубліковано: встановлювати його не можна. */
    CORRUPTED,

    /** Встановлену версію підписано іншим ключем: система не поставить оновлення поверх. */
    OTHER_SIGNATURE,
    NO_INSTALLER,
}

data class UpdateState(
    val phase: UpdatePhase = UpdatePhase.IDLE,
    val release: AppRelease? = null,
    val percent: Int = 0,
    val checkedAtMs: Long? = null,
    val problem: UpdateProblem? = null,
    /** Щойно завантажено: встановлення відкривається саме, один раз. */
    val installRequested: Boolean = false,
)

/** Встановлення перезапускає застосунок, тож перед подачею й під час неї його не починаємо. */
fun ServiceSnapshot.allowsInstall(now: Instant): Boolean = when {
    !phase.isRunning -> true
    phase != RunPhase.WAITING -> false
    else -> target == null || Duration.between(now, target) > INSTALL_MARGIN
}

private val INSTALL_MARGIN: Duration = Duration.ofMinutes(15)
