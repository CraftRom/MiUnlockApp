package com.miunlock.app.service

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.miunlock.app.MiUnlockApp
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

/** Подача переживає смерть процесу: будильник у системі та відновлення після нього. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31, 34])
class WakeTest {
    private val app = ApplicationProvider.getApplicationContext<MiUnlockApp>()
    private val alarms = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    private val minute = 60_000L

    @Before
    fun clean() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        runBlocking { app.container.settingsStore.markRunning(false) }
    }

    private fun receive(action: String): Intent? {
        app.sendBroadcast(Intent(app, WakeReceiver::class.java).setAction(action))
        repeat(50) {
            shadowOf(Looper.getMainLooper()).idle()
            shadowOf(app).peekNextStartedService()?.let { return it }
            Thread.sleep(20)
        }
        return null
    }

    @Test
    fun `будильники стоять за годину, десять і дві хвилини до півночі`() {
        assertEquals(listOf(30 * minute, 80 * minute, 88 * minute), WakeGuard.triggers(0, 90 * minute))
        assertEquals(listOf(50 * minute, 58 * minute), WakeGuard.triggers(0, 60 * minute))
        assertEquals(listOf(3 * minute), WakeGuard.triggers(0, 5 * minute))
        assertEquals(emptyList<Long>(), WakeGuard.triggers(0, minute))
    }

    @Test
    fun `точний будильник видно системі, повторне взведення не множить його`() {
        assertTrue(WakeGuard.arm(app, 60 * minute))
        WakeGuard.arm(app, 60 * minute)
        assertEquals(2, shadowOf(alarms).scheduledAlarms.size)
        assertNotNull(alarms.nextAlarmClock)
        WakeGuard.cancel(app)
        assertEquals(0, shadowOf(alarms).scheduledAlarms.size)
    }

    @Test
    @Config(sdk = [31])
    fun `без дозволу будильник приблизний, і телефон лишається увімкненим`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        assertEquals(false, WakeGuard.arm(app, 60 * minute))
        assertEquals(2, shadowOf(alarms).scheduledAlarms.size)
    }

    @Test
    fun `оновлення й перезавантаження не вважаються зупинкою прошивкою`() {
        val hour = 60 * minute
        assertTrue(ExitReason.isExpected(exitMs = 5 * hour, updatedMs = 5 * hour + 3_000, bootedMs = 0))
        assertTrue(ExitReason.isExpected(exitMs = 5 * hour, updatedMs = 0, bootedMs = 6 * hour))
        assertEquals(false, ExitReason.isExpected(exitMs = 5 * hour, updatedMs = hour, bootedMs = 2 * hour))
    }

    @Test
    fun `будильник повертає заплановану подачу`() {
        runBlocking { app.container.settingsStore.markRunning(true) }
        assertEquals(UnlockService.ACTION_WAKE, receive(WakeReceiver.ACTION_WAKE)?.action)
    }

    @Test
    fun `після перезавантаження подача триває`() {
        runBlocking { app.container.settingsStore.markRunning(true) }
        val started = receive(Intent.ACTION_BOOT_COMPLETED)
        assertEquals(false, started?.getBooleanExtra(UnlockService.EXTRA_INTERRUPTED, true))
    }

    @Test
    fun `зупинена людиною подача не оживає`() {
        assertNull(receive(WakeReceiver.ACTION_WAKE))
    }
}
