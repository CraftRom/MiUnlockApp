package com.miunlock.app.service

import android.os.Process
import com.miunlock.app.data.DebugLog
import com.miunlock.app.data.LogTag
import com.miunlock.app.data.XiaomiApi
import com.miunlock.app.domain.ApplyResult
import com.miunlock.app.domain.Credentials
import com.miunlock.app.domain.ProxySettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call

/** Відправляє заявку рівно в розрахований момент. */
internal class Submitter(private val api: XiaomiApi, private val retryForMs: Long = RETRY_FOR_MS) {
    /**
     * Точна відправка по прогрітому з’єднанню.
     *
     * Xiaomi розглядає лише першу заявку акаунта, тому залп шансів не додає, а
     * зайві запити ризикують блокуванням. Друга йде іншим з’єднанням і тільки
     * тоді, коли перша впала або відповідь не надійшла вчасно.
     */
    suspend fun send(
        credentials: Credentials,
        proxy: ProxySettings,
        backupAfterMs: Int,
        leftNanos: () -> Long,
    ): ApplyResult = coroutineScope {
        val primary = api.prepareApply(credentials, proxy)
        val spare = api.prepareApply(credentials, proxy, XiaomiApi.BACKUP_LANE)
        delay((leftNanos() / 1_000_000 - FINAL_SPIN_MS).coerceAtLeast(0))
        val first = async(Dispatchers.IO) { fire(primary, leftNanos) }
        val patience = (leftNanos() / 1_000_000).coerceAtLeast(0) + backupAfterMs
        withTimeoutOrNull(patience) { first.await() }?.getOrNull()?.let { return@coroutineScope it }

        DebugLog.warn(LogTag.API, "основна заявка без відповіді — надсилаю запасним з’єднанням")
        val second = async(Dispatchers.IO) { runCatching { api.executeApply(spare) } }
        val answers = listOf(first.await(), second.await())
        answers.filter { it.isFailure }.forEach { DebugLog.warn(LogTag.API, "заявка не дійшла: ${it.exceptionOrNull()?.message}") }
        ApplyResult.best(answers.mapNotNull { it.getOrNull() }) ?: retrySend(primary)
    }

    private fun fire(call: Call, leftNanos: () -> Long): Result<ApplyResult> {
        val priority = Process.getThreadPriority(Process.myTid())
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY)
        return try {
            // Планувальник будить із похибкою в мілісекунди — кінець чекаємо активно.
            while (true) {
                val left = leftNanos()
                if (left <= 0) break
                if (left > 5_000_000) Thread.sleep(1)
            }
            val lateMicros = -leftNanos() / 1_000
            runCatching { api.executeApply(call) }
                .onSuccess { DebugLog.add("Заявку надіслано з відхиленням $lateMicros мкс від розрахунку") }
        } finally {
            Process.setThreadPriority(priority)
        }
    }

    /** Ще одна заявка тієї ж ночі: попередню Xiaomi не розглянула. */
    suspend fun resend(credentials: Credentials, proxy: ProxySettings): ApplyResult =
        retrySend(api.prepareApply(credentials, proxy))

    /**
     * Обидва з’єднання впали: відповіді немає, тож повторюємо, поки квота не
     * розійшлася. Паузи ростуть: короткий збій мережі не коштує заявки, а
     * перевантажений сервер не отримує шквалу запитів.
     */
    private suspend fun retrySend(call: Call): ApplyResult {
        val started = System.nanoTime()
        var pause = FIRST_PAUSE_MS
        while (true) {
            delay(pause)
            val attempt = withContext(Dispatchers.IO) { runCatching { api.executeApply(call.clone()) } }
            attempt.onSuccess { return it }
            val error = attempt.exceptionOrNull() ?: IllegalStateException("Мережева помилка")
            DebugLog.warn(LogTag.API, "повтор не вдався: ${error.message}")
            if ((System.nanoTime() - started) / 1_000_000 > retryForMs) throw error
            pause = (pause * 2).coerceAtMost(MAX_PAUSE_MS)
        }
    }

    private companion object {
        const val FINAL_SPIN_MS = 40L
        const val FIRST_PAUSE_MS = 150L
        const val MAX_PAUSE_MS = 5_000L
        const val RETRY_FOR_MS = 60_000L
    }
}
