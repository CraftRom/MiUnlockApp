package com.miunlock.app.service

import android.content.Intent
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.miunlock.app.MiUnlockApp
import com.miunlock.app.domain.Credentials
import kotlinx.coroutines.runBlocking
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
@Config(sdk = [34])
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
}
