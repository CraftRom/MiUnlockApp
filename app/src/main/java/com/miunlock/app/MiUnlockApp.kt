package com.miunlock.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import com.miunlock.app.data.AppContainer
import com.miunlock.app.data.DebugLog
import com.miunlock.app.data.LogLevel
import com.miunlock.app.data.LogTag
import com.miunlock.app.domain.defaultLanguage
import com.miunlock.app.service.UnlockService
import com.miunlock.app.ui.pickLang
import java.io.File

class MiUnlockApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        DebugLog.attach(File(filesDir, "log.txt"))
        container = AppContainer(this)
        createChannels()
        installCrashHandler()
        reportPreviousCrash()
    }

    /**
     * Ловит падения. Без этого тестер видит только «приложение закрылось»,
     * а причина пропадает вместе с процессом. Лог и стектрейс пишутся в файл
     * и попадут в журнал при следующем запуске.
     */
    private fun installCrashHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val report = DebugLog.exportText() +
                    "\n--- crash ---\n${thread.name}\n" + error.stackTraceToString()
                crashFile().writeText(report)
            }.onFailure { Log.e("MiUnlockApp", "не вдалося зберегти звіт про збій", it) }
            previous?.uncaughtException(thread, error)
        }
    }

    /** Отчёт о прошлом падении переносится в журнал и удаляется с диска. */
    private fun reportPreviousCrash() {
        val file = crashFile()
        if (!file.exists()) return
        runCatching {
            val text = file.readText()
            file.delete()
            DebugLog.add(
                LogLevel.ERROR,
                LogTag.APP,
                "попередній запуск завершився збоєм:\n${text.takeLast(4000)}",
            )
        }
    }

    /** Службу не можна запустити з фону: просимо відкрити застосунок. */
    fun notifyNeedsOpening() {
        val language = defaultLanguage()
        notifyToOpen(
            NEEDS_OPENING_ID,
            pickLang(language, "Відкрийте MiUnlockApp", "Open MiUnlockApp", "请打开 MiUnlockApp"),
            pickLang(
                language,
                "Телефон зупинив очікування квоти.",
                "The phone stopped waiting for the quota.",
                "手机中止了名额等待。",
            ),
        )
    }

    fun notifyUpdate(version: String, language: String) = notifyToOpen(
        UPDATE_ID,
        pickLang(language, "Доступна версія $version", "Version $version is available", "新版本 $version 可用"),
        pickLang(language, "Відкрийте застосунок, щоб оновити.", "Open the app to update.", "打开应用进行更新。"),
    )

    private fun notifyToOpen(id: Int, title: String, text: String) {
        val notification = NotificationCompat.Builder(this, UnlockService.RESULT_CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    this, 0, Intent(this, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .build()
        getSystemService(NotificationManager::class.java).notify(id, notification)
    }

    private fun crashFile() = File(filesDir, "last_crash.txt")

    private fun createChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(
                    UnlockService.STATUS_CHANNEL,
                    getString(R.string.channel_status_name),
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply { description = getString(R.string.channel_status_desc) }
            )
            manager.createNotificationChannel(
                NotificationChannel(
                    UnlockService.RESULT_CHANNEL,
                    getString(R.string.channel_result_name),
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply { description = getString(R.string.channel_result_desc) }
            )
            manager.createNotificationChannel(
                NotificationChannel(
                    UnlockService.STATUS_INDICATOR_CHANNEL,
                    getString(R.string.channel_status_name),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply {
                    description = getString(R.string.channel_status_desc)
                    setSound(null, null)
                }
            )
        }
    }

    private companion object {
        const val NEEDS_OPENING_ID = 6903
        const val UPDATE_ID = 6904
    }
}
