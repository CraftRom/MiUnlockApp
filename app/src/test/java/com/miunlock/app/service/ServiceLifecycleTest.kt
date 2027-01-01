package com.miunlock.app.service

import android.app.AlarmManager
import android.app.Service
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.miunlock.app.MiUnlockApp
import com.miunlock.app.domain.Credentials
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Хто зупинив службу — людина чи система — вирішує, чи лишається подача запланованою. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 37])
class ServiceLifecycleTest {
    private val app = ApplicationProvider.getApplicationContext<MiUnlockApp>()
    private val store = app.container.settingsStore

    @Before
    fun signIn() = runBlocking {
        store.markRunning(false)
        store.update { copy(credentials = Credentials(serviceToken = "token", deviceId = "device")) }
    }

    private fun intent(action: String) = Intent(app, UnlockService::class.java).setAction(action)

    private fun eventually(expected: Boolean): Boolean {
        repeat(150) {
            shadowOf(Looper.getMainLooper()).idle()
            if (runBlocking { store.isArmed() } == expected) return true
            Thread.sleep(20)
        }
        return false
    }

    @Test
    fun `система зняла службу — подача лишається запланованою`() {
        val service = Robolectric.buildService(UnlockService::class.java, intent(UnlockService.ACTION_START)).create()
        service.startCommand(0, 1)
        assertTrue("не заплановано", eventually(true))
        service.destroy()
        Thread.sleep(500)
        assertTrue("план загубився", eventually(true))
    }

    @Test
    fun `людина натиснула «Зупинити» — подачу скасовано`() {
        val service = Robolectric.buildService(UnlockService::class.java, intent(UnlockService.ACTION_START)).create()
        service.startCommand(0, 1)
        assertTrue("не заплановано", eventually(true))
        service.get().onStartCommand(intent(UnlockService.ACTION_STOP), 0, 2)
        assertTrue("план лишився", eventually(false))
    }

    @Test
    fun `відмова Android у передньому плані не обриває застосунку, а план лишається`() {
        runBlocking { store.markRunning(true) }
        val service = Robolectric.buildService(UnlockService::class.java).create()
        // Так система відповідає, коли сама перезапустила службу з фону.
        shadowOf(service.get()).setThrowInStartForeground(IllegalStateException("startForeground() not allowed"))
        try {
            assertEquals(Service.START_NOT_STICKY, service.get().onStartCommand(null, 0, 7))
            assertTrue(shadowOf(service.get()).isStoppedBySelf)
            assertFalse(UnlockService.isScheduling)
            assertTrue("план загубився", runBlocking { store.isArmed() })
            assertTrue("повернути службу нікому", shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms.isNotEmpty())
        } finally {
            service.destroy()
            WakeGuard.cancel(app)
        }
    }

    @Test
    fun `службу зняли ще під час першої перевірки — вона повернеться`() {
        val service = Robolectric.buildService(UnlockService::class.java, intent(UnlockService.ACTION_START)).create()
        service.startCommand(0, 1)
        assertTrue(UnlockService.isScheduling)
        WakeGuard.cancel(app)
        service.destroy()
        assertFalse(UnlockService.isScheduling)
        assertTrue(shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms.isNotEmpty())
        WakeGuard.cancel(app)
    }

    /** Таким службам Android не обмежує часу й дозволяє старт після перезавантаження. */
    @Test
    fun `служба подачі не має добового ліміту роботи`() {
        val info = app.packageManager.getServiceInfo(ComponentName(app, UnlockService::class.java), 0)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE, info.foregroundServiceType)
    }

    @Test
    fun cancelledPlanIgnoresQueuedWake() {
        val service = Robolectric.buildService(UnlockService::class.java, intent(UnlockService.ACTION_WAKE)).create()
        try {
            service.startCommand(0, 1)
            for (attempt in 1..150) {
                shadowOf(Looper.getMainLooper()).idle()
                if (shadowOf(service.get()).isStoppedBySelf) break
                Thread.sleep(20)
            }
            assertTrue(shadowOf(service.get()).isStoppedBySelf)
            assertTrue(runBlocking { !store.isArmed() })
        } finally {
            service.destroy()
        }
    }

    @Test
    fun startDuringManualCheckArmsSchedule() {
        val controller = Robolectric.buildService(UnlockService::class.java).create()
        val service = controller.get()
        try {
            assertEquals(Service.START_NOT_STICKY, service.onStartCommand(intent(UnlockService.ACTION_CHECK), 0, 1))
            assertEquals(Service.START_STICKY, service.onStartCommand(intent(UnlockService.ACTION_START), 0, 2))
            assertTrue(eventually(true))
            assertEquals(Service.START_STICKY, service.onStartCommand(intent(UnlockService.ACTION_CHECK), 0, 3))
        } finally {
            service.onStartCommand(intent(UnlockService.ACTION_STOP), 0, 4)
            controller.destroy()
        }
    }

    @Test
    fun wakeImmediatelyAfterStopDoesNotRestartSchedule() {
        val controller = Robolectric.buildService(UnlockService::class.java).create()
        val service = controller.get()
        try {
            service.onStartCommand(intent(UnlockService.ACTION_START), 0, 1)
            assertTrue(eventually(true))
            service.onStartCommand(intent(UnlockService.ACTION_STOP), 0, 2)
            assertEquals(Service.START_NOT_STICKY, service.onStartCommand(intent(UnlockService.ACTION_WAKE), 0, 3))
            assertTrue(eventually(false))
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun manualCheckNeverSchedulesRevivalOnTaskRemoval() {
        val controller = Robolectric.buildService(UnlockService::class.java).create()
        val service = controller.get()
        try {
            val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))
            val before = alarms.scheduledAlarms.size
            service.onStartCommand(intent(UnlockService.ACTION_CHECK), 0, 1)
            service.onTaskRemoved(null)
            assertEquals(before, alarms.scheduledAlarms.size)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun explicitRestartWaitsForOldScheduleToClear() {
        val controller = Robolectric.buildService(UnlockService::class.java).create()
        val service = controller.get()
        try {
            runBlocking {
                store.markRunning(true)
                store.setArmedFor(123L)
            }
            service.onStartCommand(intent(UnlockService.ACTION_STOP), 0, 1)
            service.onStartCommand(intent(UnlockService.ACTION_START), 0, 2)
            for (attempt in 1..150) {
                shadowOf(Looper.getMainLooper()).idle()
                if (runBlocking { store.armedFor() != 123L && store.isArmed() }) break
                Thread.sleep(20)
            }
            assertTrue(runBlocking { store.armedFor() != 123L && store.isArmed() })
            assertTrue(!shadowOf(service).isStoppedBySelf)
        } finally {
            service.onStartCommand(intent(UnlockService.ACTION_STOP), 0, 3)
            controller.destroy()
        }
    }
}
