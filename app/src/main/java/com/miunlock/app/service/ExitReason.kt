package com.miunlock.app.service

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.SystemClock
import androidx.annotation.RequiresApi

/** Чому завершився попередній процес, за даними системи (Android 11+). */
internal object ExitReason {
    /** @param expected процес зупинило оновлення або перезавантаження, а не обмеження прошивки. */
    data class Info(val atMs: Long, val text: String, val expected: Boolean)

    private const val UPDATE_WINDOW_MS = 60_000L

    /** Зупинка поряд із моментом встановлення — оновлення; раніша за ввімкнення телефона — перезавантаження. */
    fun isExpected(exitMs: Long, updatedMs: Long, bootedMs: Long): Boolean =
        exitMs < bootedMs || kotlin.math.abs(exitMs - updatedMs) < UPDATE_WINDOW_MS

    fun last(context: Context): Info? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val exit = runCatching {
            context.getSystemService(ActivityManager::class.java)
                .getHistoricalProcessExitReasons(context.packageName, 0, 1).firstOrNull()
        }.getOrNull() ?: return null
        val updated = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
        }.getOrDefault(0L)
        val booted = System.currentTimeMillis() - SystemClock.elapsedRealtime()
        return Info(
            atMs = exit.timestamp,
            text = listOfNotNull(name(exit.reason, exit.description), exit.description).joinToString(" · "),
            expected = exit.reason == ApplicationExitInfo.REASON_PACKAGE_UPDATED || isExpected(exit.timestamp, updated, booted),
        )
    }

    /** Перші випуски Android 17 не мають окремого коду для межі пам’яті: про неї каже лише опис. */
    private const val MEMORY_LIMITER = "MemoryLimiter"

    /** `REASON_MEMORY_LIMITER` з Android 17 QPR2: у compileSdk 37.0 назви ще немає. */
    private const val MEMORY_LIMIT = 17

    @RequiresApi(Build.VERSION_CODES.R)
    internal fun name(reason: Int, description: String?): String = when (reason) {
        ApplicationExitInfo.REASON_LOW_MEMORY -> "бракувало пам’яті"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "примусова зупинка"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "надмірне споживання ресурсів"
        ApplicationExitInfo.REASON_SIGNALED -> "процес убито системою"
        ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE -> "збій застосунку"
        ApplicationExitInfo.REASON_ANR -> "застосунок не відповідав"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "змінено дозволи"
        ApplicationExitInfo.REASON_USER_STOPPED -> "зупинено користувача телефона"
        ApplicationExitInfo.REASON_FREEZER -> "система зупинила заморожений застосунок"
        ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE -> "змінено стан застосунку"
        ApplicationExitInfo.REASON_PACKAGE_UPDATED -> "оновлення застосунку"
        MEMORY_LIMIT -> "перевищено межу пам’яті"
        else -> if (description.orEmpty().startsWith(MEMORY_LIMITER)) "перевищено межу пам’яті" else "зупинено системою (код $reason)"
    }
}
