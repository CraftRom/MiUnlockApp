package com.miunlock.app.service

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.miunlock.app.MainActivity
import com.miunlock.app.data.DebugLog
import com.miunlock.app.data.LogTag
import java.time.Instant
import java.time.ZoneId

/**
 * Будильник, який повертає подачу до життя.
 *
 * Прошивки зупиняють фонові процеси, хоч би яким був сервіс. Будильник живе в
 * системі, а не в процесі: він виводить телефон із Doze і запускає службу знову.
 */
internal object WakeGuard {
    /** Завчасна перевірка: лишається година, щоб людина встигла ввійти знову чи вимкнути VPN. */
    const val PREFLIGHT_MS = 60 * 60_000L

    /** Від цього моменту телефон не засинає до кінця подачі. */
    const val AWAKE_MS = 10 * 60_000L

    /** За скільки до півночі будимо: перевірка, підготовка і два страхувальні — навіть за 45 с служба ще встигає. */
    val LEADS_MS = listOf(PREFLIGHT_MS, AWAKE_MS, 2 * 60_000L, 45_000L)

    /** Рідше сторожити немає сенсу: про вбите очікування людина дізналася б запізно. */
    private const val GUARD_EVERY_MS = 3 * 60 * 60_000L
    private const val GUARD_MIN_MS = 60_000L
    private const val GUARD_CODE = 11

    private const val REVIVE_CODE = 10
    private const val REVIVE_DELAY_MS = 5_000L

    fun canBeExact(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    /** Моменти будильників за годинником телефона; ті, що вже минули, відкидаються. */
    fun triggers(nowMs: Long, leftMs: Long): List<Long> =
        LEADS_MS.map { leftMs - it }.filter { it > 0 }.map { nowMs + it }

    /**
     * @param leftMs скільки лишилося до півночі за точним часом. Будильник працює
     * за годинником телефона, тому рахуємо від нього, а не від NTP.
     * @return true — система розбудить точно, і тримати телефон увімкненим не треба.
     */
    fun arm(context: Context, leftMs: Long): Boolean {
        cancel(context)
        val exact = canBeExact(context)
        val alarms = context.getSystemService(AlarmManager::class.java)
        triggers(System.currentTimeMillis(), leftMs).forEachIndexed { index, at ->
            schedule(context, alarms, index, at, exact)
        }
        // Питаємо систему, а не себе: деякі прошивки відкидають будильник мовчки.
        val next = alarms.nextAlarmClock?.triggerTime?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDateTime() }
        DebugLog.add(
            "Будильник подання: ${if (exact) "точний" else "приблизний, система не дозволила точний"}; " +
                "найближчий у системі: ${next ?: "немає"}",
        )
        return exact
    }

    /** Застосунок змахнули зі списку: якщо прошивка вб’є процес, служба повернеться за кілька секунд. */
    fun reviveSoon(context: Context) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        schedule(context, alarms, REVIVE_CODE, System.currentTimeMillis() + REVIVE_DELAY_MS, canBeExact(context))
    }

    /**
     * Сторожовий будильник між головними: будить на проміжну перевірку й
     * помічає, що прошивка вбила процес. Приблизний — батареї майже не коштує.
     */
    fun guard(context: Context, leftMs: Long) {
        if (leftMs < GUARD_MIN_MS) return
        val at = System.currentTimeMillis() + minOf(leftMs, GUARD_EVERY_MS)
        schedule(context, context.getSystemService(AlarmManager::class.java), GUARD_CODE, at, exact = false)
    }

    fun cancel(context: Context) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        (LEADS_MS.indices + REVIVE_CODE + GUARD_CODE).forEach { alarms.cancel(pending(context, it)) }
    }

    @SuppressLint("MissingPermission") // дозвіл перевірено в canBeExact, відмову перехоплено
    private fun schedule(context: Context, alarms: AlarmManager, code: Int, at: Long, exact: Boolean) {
        val operation = pending(context, code)
        try {
            when {
                !exact -> alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
                code == REVIVE_CODE -> alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
                // Саме setAlarmClock: Doze його не відкладає, а прошивки не чіпають, як звичайний будильник.
                else -> alarms.setAlarmClock(AlarmManager.AlarmClockInfo(at, openApp(context)), operation)
            }
        } catch (e: SecurityException) {
            DebugLog.warn(LogTag.APP, "точний будильник відхилено: ${e.message}")
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
        }
    }

    private fun pending(context: Context, code: Int): PendingIntent = PendingIntent.getBroadcast(
        context,
        code,
        Intent(context, WakeReceiver::class.java).setAction(WakeReceiver.ACTION_WAKE),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}
