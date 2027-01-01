package com.miunlock.app.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.miunlock.app.R
import com.miunlock.app.data.DebugLog
import com.miunlock.app.data.LogTag

class QrLoginService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                intent?.getStringExtra(EXTRA_CHANNEL_NAME) ?: "QR sign-in",
                NotificationManager.IMPORTANCE_LOW,
            )
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("MiUnlockApp")
            .setContentText(intent?.getStringExtra(EXTRA_TEXT) ?: "Waiting for Xiaomi QR sign-in")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        // Застосунок могли згорнути ще до запуску служби: вхід працює й без неї, доки його видно.
        runCatching { startForeground(NOTIFICATION_ID, notification) }.onFailure {
            DebugLog.warn(LogTag.AUTH, "QR: служба без переднього плану: ${it.message}")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    /** Android 15+ дає таким службам шість годин на добу й завершує застосунок, якщо служба не зупинилася сама. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        DebugLog.warn(LogTag.AUTH, "QR: система зупинила службу за часом")
        stopSelf()
    }

    override fun onDestroy() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "qr_login"
        private const val NOTIFICATION_ID = 6905
        private const val EXTRA_CHANNEL_NAME = "channel_name"
        private const val EXTRA_TEXT = "text"

        /**
         * Звичайний запуск: застосунок на екрані. Після `startForegroundService` швидке
         * «Скасувати» зупинило б службу раніше, ніж вона вийде на передній план, а це аварійне завершення.
         */
        fun start(context: Context, channelName: String, text: String) {
            val intent = Intent(context, QrLoginService::class.java)
                .putExtra(EXTRA_CHANNEL_NAME, channelName)
                .putExtra(EXTRA_TEXT, text)
            runCatching { context.startService(intent) }
                .onFailure { DebugLog.warn(LogTag.AUTH, "QR: службу не запущено: ${it.message}") }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, QrLoginService::class.java))
        }
    }
}
