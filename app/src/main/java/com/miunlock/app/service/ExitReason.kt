package com.miunlock.app.service

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi

/** Чому завершився попередній процес, за даними системи (Android 11+). */
internal object ExitReason {
    data class Info(val atMs: Long, val text: String)

    fun last(context: Context): Info? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val exit = runCatching {
            context.getSystemService(ActivityManager::class.java)
                .getHistoricalProcessExitReasons(context.packageName, 0, 1).firstOrNull()
        }.getOrNull() ?: return null
        return Info(exit.timestamp, listOfNotNull(name(exit.reason), exit.description).joinToString(" · "))
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun name(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_LOW_MEMORY -> "бракувало пам’яті"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "примусова зупинка"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "надмірне споживання ресурсів"
        ApplicationExitInfo.REASON_SIGNALED -> "процес убито системою"
        ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE -> "збій застосунку"
        ApplicationExitInfo.REASON_ANR -> "застосунок не відповідав"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "змінено дозволи"
        else -> "зупинено системою (код $reason)"
    }
}
