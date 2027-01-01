package com.miunlock.app.service

import android.os.Process
import com.miunlock.app.data.DebugLog
import com.miunlock.app.data.LogTag
import com.miunlock.app.data.NightQuota
import com.miunlock.app.data.XiaomiApi
import com.miunlock.app.domain.ApplyResult
import com.miunlock.app.domain.Credentials
import com.miunlock.app.domain.ProxySettings
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call

/** Відправляє заявку рівно в розрахований момент. */
internal class Submitter(
    private val api: XiaomiApi,
    private val retryForMs: Long = RETRY_FOR_MS,
    private val quota: NightQuota = NightQuota(),
) {
    /**
     * Точна відправка по прогрітому з’єднанню.
     *
     * Xiaomi розглядає лише першу заявку акаунта, тому залп шансів не додає, а
     * зайві запити ризикують блокуванням. Друга йде іншим з’єднанням і тільки
     * тоді, коли перша впала або з’єднання вочевидь завмерло. Сама лише повільна
     * відповідь — не привід: опівночі сервер думає по кілька секунд.
     */
    suspend fun send(
        credentials: Credentials,
        proxy: ProxySettings,
        backupAfterMs: Int,
        leftNanos: () -> Long,
    ): ApplyResult = coroutineScope {
        checkQuota()
        val primary = api.prepareApply(credentials, proxy, quota = quota)
        val spare = api.prepareApply(credentials, proxy, XiaomiApi.BACKUP_LANE, quota)
        delay((leftNanos() / 1_000_000 - FINAL_SPIN_MS).coerceAtLeast(0))
        val first = async(Dispatchers.IO) { fire(primary, leftNanos) }
        val patience = (leftNanos() / 1_000_000).coerceAtLeast(0) + backupAfterMs
        withTimeoutOrNull(patience) { first.await() }?.getOrNull()?.let { return@coroutineScope it }

        DebugLog.warn(LogTag.API, "основна заявка без відповіді — надсилаю запасним з’єднанням")
        val second = async(Dispatchers.IO) { runCatching { api.executeApply(spare) } }
        val backup = second.await().onFailure(::logLost).getOrNull()
        if (backup != null) {
            // Дозвіл уже є — на завмерле з’єднання не чекаємо.
            if (backup.successful) primary.cancel()
            return@coroutineScope ApplyResult.best(listOfNotNull(first.await().getOrNull(), backup)) ?: backup
        }
        retryBeside(first, primary, spare)
    }

    /**
     * Запасна не дійшла, а основна могла й завмерти: її тайм-аут триває довше,
     * ніж живе квота, тож повторюємо, не чекаючи на нього.
     */
    private suspend fun retryBeside(first: Deferred<Result<ApplyResult>>, primary: Call, spare: Call): ApplyResult = coroutineScope {
        val running = AtomicReference<Call>()
        val retry = async { runCatching { retrySend(spare, primary, running = running) } }
        val answered = select {
            first.onAwait { it.onFailure(::logLost).getOrNull() }
            retry.onAwait { null }
        }
        if (answered != null) {
            retry.cancel()
            running.get()?.cancel()
            return@coroutineScope answered
        }
        val result = retry.await()
        // «Зачекайте» на повтор означає, що розглядають саме основну: вирок прийде за нею.
        if (result.getOrNull()?.needsStateCheck == false) primary.cancel()
        ApplyResult.best(listOfNotNull(first.await().getOrNull(), result.getOrNull())) ?: result.getOrThrow()
    }

    private fun logLost(error: Throwable) = DebugLog.warn(LogTag.API, "заявка не дійшла: ${error.message}")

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
        retrySend(api.prepareApply(credentials, proxy, quota = quota))

    /**
     * Обидва з’єднання впали: відповіді немає, тож повторюємо, поки квота не
     * розійшлася. Паузи ростуть: короткий збій мережі не коштує заявки, а
     * перевантажений сервер не отримує шквалу запитів.
     */
    private suspend fun retrySend(vararg calls: Call, running: AtomicReference<Call> = AtomicReference()): ApplyResult {
        val started = System.nanoTime()
        var pause = FIRST_PAUSE_MS
        var index = 0
        while (true) {
            checkQuota()
            delay(pause)
            // З’єднання чергуються: одне з них може бути мертвим.
            val call = calls[index++ % calls.size].clone().also(running::set)
            val attempt = withContext(Dispatchers.IO) { runCatching { api.executeApply(call) } }
            attempt.onSuccess { return it }
            val error = attempt.exceptionOrNull() ?: IllegalStateException("Мережева помилка")
            DebugLog.warn(LogTag.API, "повтор не вдався: ${error.message}")
            if ((System.nanoTime() - started) / 1_000_000 > retryForMs) throw error
            pause = (pause * 2).coerceAtMost(MAX_PAUSE_MS)
        }
    }

    private fun checkQuota() = check(!quota.isSpent) { "сервер уже отримав граничну кількість заявок за ніч" }

    private companion object {
        const val FINAL_SPIN_MS = 40L
        const val FIRST_PAUSE_MS = 150L
        const val MAX_PAUSE_MS = 5_000L
        const val RETRY_FOR_MS = 60_000L
    }
}
