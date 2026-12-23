package com.miunlock.app.data

import androidx.test.core.app.ApplicationProvider
import com.miunlock.app.MiUnlockApp
import com.miunlock.app.domain.AppVersion
import com.miunlock.app.domain.RunPhase
import com.miunlock.app.domain.ServiceSnapshot
import com.miunlock.app.domain.UpdatePhase
import com.miunlock.app.domain.UpdateProblem
import com.miunlock.app.domain.allowsInstall
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Оновлення: що пропонуємо, що приймаємо і від чого відмовляємося. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdatesTest {
    private val app = ApplicationProvider.getApplicationContext<MiUnlockApp>()
    private val store = app.container.settingsStore
    private val server = MockWebServer()
    private val apk = ByteArray(200_000) { (it % 251).toByte() }
    private var digest = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }
    private var tag = "v1.6.3"
    private var withApk = true
    private var signature: UpdateProblem? = null
    @Volatile private var checks = 0

    @Before
    fun prepare() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path.orEmpty().startsWith("/dl/")) return MockResponse().setBody(Buffer().write(apk))
                checks++
                val asset = """{"name":"a.apk","state":"uploaded","size":${apk.size},"digest":"sha256:$digest","browser_download_url":"${server.url("/dl/a.apk")}"}"""
                return MockResponse().setBody("""{"tag_name":"$tag","published_at":"2026-12-24T09:00:00Z","body":"## [1.6.3]\n### 🚀 New Features\n\n- **Fast** [link](http://x)","assets":[${if (withApk) asset else ""}]}""")
            }
        }
        server.start()
        runBlocking {
            store.setUpdateCheckedAt(0)
            store.setUpdateSeen("")
            store.update { copy(autoUpdateCheck = true) }
        }
    }

    @After
    fun finish() = server.shutdown()

    private fun updates(installed: String = "v1.6.2-build4") = Updates(
        app, store, installed, server.url("/latest").toString(), server.url("/dl/").toString(), inspect = { signature },
    )

    private fun until(done: () -> Boolean) {
        val end = System.nanoTime() + 5_000_000_000
        while (!done() && System.nanoTime() < end) Thread.sleep(5)
        assertTrue(done())
    }

    private fun Updates.phase() = state.value.phase

    @Test
    fun `версії порівнюються як числа`() {
        assertTrue(AppVersion.parse("v1.10.0")!! > AppVersion.parse("v1.9.9-build7")!!)
        assertEquals(AppVersion(1, 6, 2), AppVersion.parse("v1.6.2-build4"))
        assertNull(AppVersion.parse("latest"))
    }

    @Test
    fun `нову версію завантажено, звірено й запропоновано встановити`() {
        val updates = updates()
        updates.check()
        until { updates.phase() == UpdatePhase.AVAILABLE }
        assertEquals("New Features\n• Fast link", updates.state.value.release?.notes)
        updates.download()
        until { updates.phase() == UpdatePhase.READY }
        assertTrue(updates.state.value.installRequested)
        updates.install()
        val intent = shadowOf(app).nextStartedActivity
        assertEquals("application/vnd.android.package-archive", intent.type)
        assertEquals("${app.packageName}.updates", intent.data?.authority)
        assertFalse(updates.state.value.installRequested)
    }

    @Test
    fun `чужий або зіпсований файл не пропонується`() {
        digest = "0".repeat(64)
        val updates = updates()
        updates.check()
        until { updates.phase() == UpdatePhase.AVAILABLE }
        updates.download()
        until { updates.state.value.problem == UpdateProblem.CORRUPTED }
        assertEquals(UpdatePhase.AVAILABLE, updates.phase())
        assertTrue(File(app.cacheDir, Updates.FOLDER).listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `інший підпис названо до встановлення`() {
        signature = UpdateProblem.OTHER_SIGNATURE
        val updates = updates()
        updates.check()
        until { updates.phase() == UpdatePhase.AVAILABLE }
        updates.download()
        until { updates.state.value.problem == UpdateProblem.OTHER_SIGNATURE }
        updates.install()
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test
    fun `та сама версія та випуск без файлу — не оновлення`() {
        tag = "v1.6.2"
        updates().let { it.check(); until { it.phase() == UpdatePhase.UP_TO_DATE } }
        tag = "v1.6.3"
        withApk = false
        updates().let { it.check(); until { it.phase() == UpdatePhase.UP_TO_DATE } }
    }

    @Test
    fun `автоматична перевірка не частішає, а про версію сповіщає раз`() {
        val told = mutableListOf<String>()
        val first = updates()
        first.autoCheck { told += it.version.toString() }
        until { told.size == 1 }
        first.autoCheck { told += "again" }
        // Після перезапуску знайдене оновлення знову на екрані, але без сповіщення.
        val second = updates()
        second.autoCheck { told += "again" }
        until { second.phase() == UpdatePhase.AVAILABLE }
        assertEquals(listOf("1.6.3"), told)
        assertEquals(2, checks)
    }

    @Test
    fun `вимкнена перевірка й власна збірка в мережу не ходять`() {
        updates("1.6.0-dev").autoCheck()
        runBlocking { store.update { copy(autoUpdateCheck = false) } }
        updates().autoCheck()
        Thread.sleep(300)
        assertEquals(0, checks)
    }

    @Test
    fun `перед подачею встановлення не дозволено`() {
        val now = Instant.parse("2026-12-24T15:00:00Z")
        fun allowed(phase: RunPhase, leftSeconds: Long) = ServiceSnapshot(phase, target = now.plusSeconds(leftSeconds)).allowsInstall(now)
        assertTrue(allowed(RunPhase.IDLE, 60))
        assertTrue(allowed(RunPhase.WAITING, 3_600))
        assertFalse(allowed(RunPhase.WAITING, 600))
        assertFalse(allowed(RunPhase.SENDING, 0))
    }
}
