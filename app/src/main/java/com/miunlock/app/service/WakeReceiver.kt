package com.miunlock.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import com.miunlock.app.MiUnlockApp
import com.miunlock.app.data.DebugLog
import com.miunlock.app.data.LogTag
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Повертає заплановану подачу після будильника, перезавантаження, оновлення або зміни часу. */
class WakeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action !in ACTIONS) return
        // Телефон може заснути між приймачем і службою: тримаємо його, доки вона стартує.
        val lock = context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MiUnlock::Wake")
        lock.setReferenceCounted(false)
        lock.acquire(HANDOVER_MS)
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val app = context.applicationContext as MiUnlockApp
                val store = app.container.settingsStore
                val wanted = if (action in BOOT_ACTIONS) store.shouldResume() else store.isArmed()
                if (!wanted) {
                    if (lock.isHeld) lock.release()
                    return@launch
                }
                DebugLog.add("Пробудження служби: ${action.substringAfterLast('.')}")
                start(app, interrupted = action !in BOOT_ACTIONS && action != Intent.ACTION_MY_PACKAGE_REPLACED)
            } catch (e: Exception) {
                // Сховище не прочитано: чи є план, не знаємо, а мовчки його втратити не можна.
                DebugLog.error(LogTag.APP, "пробудження не вдалося: ${e::class.simpleName} ${e.message.orEmpty()}")
                (context.applicationContext as MiUnlockApp).notifyNeedsOpening()
            } finally {
                pending.finish()
            }
        }
    }

    private fun start(app: MiUnlockApp, interrupted: Boolean) {
        runCatching { UnlockService.wake(app, interrupted) }.onFailure {
            // Система не дала запустити службу з фону — лишається покликати людину.
            DebugLog.error(LogTag.APP, "службу не запущено з фону: ${it.message}")
            app.notifyNeedsOpening()
        }
    }

    companion object {
        const val ACTION_WAKE = "com.miunlock.app.WAKE"
        private const val HANDOVER_MS = 15_000L
        private val BOOT_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            "android.intent.action.QUICKBOOT_POWERON",
            "com.htc.intent.action.QUICKBOOT_POWERON",
        )
        private val ACTIONS = BOOT_ACTIONS + setOf(
            ACTION_WAKE,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED",
        )
    }
}
