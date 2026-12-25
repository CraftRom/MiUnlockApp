package com.miunlock.app.update

import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.Signature
import android.content.pm.SigningInfo
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import com.miunlock.app.MiUnlockApp
import com.miunlock.app.domain.RunPhase
import com.miunlock.app.domain.ServiceSnapshot
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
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

/** Оновлення: що пропонуємо, що приймаємо, як встановлюємо і від чого відмовляємося. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdaterTest {
    private val app = ApplicationProvider.getApplicationContext<MiUnlockApp>()
    private val store = app.container.settingsStore
    private val folder = File(app.cacheDir, "updates")
    private val apk = ByteArray(300_000) { it.toByte() }
    private val digest = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }
    private val server = MockWebServer()
    private val filesGate = CountDownLatch(1)

    @Volatile private var status = 200
    @Volatile private var requests = 0
    @Volatile private var holdFiles = false

    @Before
    fun prepare() {
        // FileProvider пам’ятає теки застосунку, а в кожного тесту вони свої.
        val cache = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
        (cache.get(null) as MutableMap<*, *>).clear()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path.orEmpty().startsWith("/files/")) {
                    if (holdFiles) filesGate.await(10, TimeUnit.SECONDS)
                    return MockResponse().setBody(Buffer().write(apk))
                }
                requests++
                return MockResponse().setResponseCode(status).setBody(json()).setHeadersDelay(if (status == 200) 0 else 300, TimeUnit.MILLISECONDS)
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
    fun finish() {
        filesGate.countDown()
        server.shutdown()
    }

    private val files get() = server.url("/files/").toString()

    private fun entry(tag: String, build: Int, prerelease: Boolean = false, url: String = "${files}a.apk") = """
        {"tag_name":"$tag","prerelease":$prerelease,"draft":false,"published_at":"2026-12-24T10:00:00Z","body":"## [1]\n\n### New\n\n- First",
         "html_url":"https://github.com/x","assets":[{"name":"notes.txt"},{"name":"MiUnlockApp-$tag-build$build.apk","state":"uploaded","size":${apk.size},"digest":"sha256:$digest","browser_download_url":"$url"}]}
    """

    private fun json() = "[" + listOf(
        entry("v1.6.2", 4), entry("v1.7.0", 7), entry("v1.8.0-rc.1", 8, prerelease = true),
        entry("v1.9.0", 9, url = "https://evil.example/a.apk"), """{"tag_name":"v9.9.9","assets":[]}""",
    ).joinToString(",") + "]"

    private fun release() = Release.parse("[${entry("v1.7.0", 7)}]", files).single()

    private fun updater(isXiaomi: Boolean = false, isSupported: Boolean = true, mayInstall: () -> Boolean = { true }) =
        Updater(app, store, server.url("/api").toString(), files, isSupported, INSTALLED, isXiaomi, mayInstall)

    private fun Updater.await(done: (UpdateState) -> Boolean): UpdateState {
        val end = System.nanoTime() + 10_000_000_000
        while (!done(state.value) && System.nanoTime() < end) Thread.sleep(5)
        assertTrue("${state.value}", done(state.value))
        return state.value
    }

    private fun until(done: () -> Boolean) {
        val end = System.nanoTime() + 5_000_000_000
        while (!done() && System.nanoTime() < end) Thread.sleep(5)
        assertTrue(done())
    }

    @Test
    fun `номер збірки збігається з формулою випуску`() {
        assertEquals(1_060_204, Release.versionCode("MiUnlockApp-v1.6.2-build4.apk"))
        assertEquals(1_020_317, Release.versionCode("MiUnlockApp-v1.2.3-build117.apk"))
        assertEquals(1_080_008, Release.versionCode("MiUnlockApp-v1.8.0-rc.1-build8.apk"))
        assertNull(Release.versionCode("MiUnlockApp-v1.6.2.apk"))
        val workflow = File("../.github/workflows/release.yml").readText()
        assertTrue("10#\$MAJOR * 1000000 + 10#\$MINOR * 10000 + 10#\$PATCH * 100 + BUILD % 100" in workflow)
        assertTrue("apk_name=MiUnlockApp-\$VERSION_NAME.apk" in workflow)
        assertTrue("VERSION_NAME=\"\${TAG}-build\${BUILD}\"" in workflow)
    }

    @Test
    fun `пропонуємо лише новіші сталі випуски цього проєкту`() {
        val updater = updater()
        updater.check()
        val state = updater.await { it.checkedAt > 0 }
        assertEquals(listOf("v1.8.0-rc.1", "v1.7.0", "v1.6.2"), state.releases.map { it.tag })
        assertEquals(listOf("v1.7.0"), state.newer(INSTALLED).map { it.tag })
        assertTrue(state.newer(1_070_007).isEmpty())
        // Після перезапуску знайдене видно без нового запиту.
        assertEquals(1, updater().await { it.checkedAt > 0 }.newer(INSTALLED).size)
        assertEquals(1, requests)
    }

    @Test
    fun `тиха перевірка — раз на добу, а про версію сповіщає раз`() {
        val told = CopyOnWriteArrayList<String>()
        val updater = updater()
        updater.checkIfDue { told += it.tag }
        until { told.size == 1 }
        val checked = updater.await { !it.isChecking }.checkedAt
        updater.checkIfDue(checked + 3_600_000) { told += "again" }
        updater.checkIfDue(checked + 25 * 3_600_000) { told += "again" }
        until { requests == 2 }
        updater.await { !it.isChecking }
        Thread.sleep(200)
        assertEquals(listOf("v1.7.0"), told)
        assertEquals(2, requests)
    }

    @Test
    fun `вимкнена перевірка й збірка для розробки в мережу не ходять`() {
        updater(isSupported = false).checkIfDue()
        runBlocking { store.update { copy(autoUpdateCheck = false) } }
        updater().checkIfDue()
        Thread.sleep(300)
        assertEquals(0, requests)
    }

    @Test
    fun `про збій тихої перевірки мовчимо, на прохання — пояснюємо`() {
        status = 500
        val updater = updater()
        updater.checkIfDue()
        until { requests == 1 }
        assertNull(updater.await { !it.isChecking }.problem)
        updater.check()
        assertEquals(UpdateProblem.SERVER, updater.await { requests == 2 && !it.isChecking }.problem)
        status = 403
        updater.check()
        assertEquals(UpdateProblem.LIMIT, updater.await { requests == 3 && !it.isChecking }.problem)
    }

    @Test
    fun `завантажене звіряється, а зіпсоване не лишається`() {
        val updater = updater()
        val good = release()
        assertArrayEquals(apk, runBlocking { updater.download(good) }.readBytes())
        for (bad in listOf(good.copy(versionCode = 1, sha256 = "00"), good.copy(versionCode = 2, size = 10L), good.copy(versionCode = 3, size = 900_000L))) {
            assertTrue(runCatching { runBlocking { updater.download(bad) } }.isFailure)
        }
        assertTrue(folder.listFiles().orEmpty().none { it.extension == "part" || it.name == "MiUnlockApp-1.apk" })
    }

    @Test
    fun `файл має бути новішою версією цього застосунку з тим самим ключем`() {
        fun info(name: String, code: Long, key: String) = PackageInfo().apply {
            packageName = name
            longVersionCode = code
            signingInfo = SigningInfo().also { shadowOf(it).setSignatures(arrayOf(Signature(key))) }
        }
        val release = release()
        val current = info("app", INSTALLED.toLong(), "aa")
        assertNull(Updater.checkArchive(info("app", 1_070_007, "aa"), current, release))
        assertEquals(UpdateProblem.OTHER_KEY, Updater.checkArchive(info("app", 1_070_007, "bb"), current, release))
        assertEquals(UpdateProblem.WRONG_APP, Updater.checkArchive(info("other", 1_070_007, "aa"), current, release))
        assertEquals(UpdateProblem.WRONG_APP, Updater.checkArchive(info("app", 1_070_008, "aa"), current, release))
        assertEquals(UpdateProblem.WRONG_APP, Updater.checkArchive(info("app", 1_070_007, "aa"), info("app", 1_070_007, "aa"), release))
    }

    @Test
    fun `скасування звільняє екран одразу, і спробу можна повторити`() {
        val updater = updater()
        holdFiles = true
        updater.downloadAndInstall(release())
        Thread.sleep(300)
        updater.cancel()
        assertEquals(UpdateStep.NONE, updater.state.value.step)
        holdFiles = false
        updater.downloadAndInstall(release())
        assertEquals(UpdateStep.DOWNLOADING, updater.state.value.step)
        assertFalse(updater.isExpected(5))
        filesGate.countDown()
        // Це не APK, тож друга спроба доходить до перевірки файлу й чесно про це каже.
        assertEquals(UpdateProblem.DAMAGED, updater.await { it.step == UpdateStep.NONE }.problem)
    }

    @Test
    fun `обрив зв’язку названо, недописаного файлу немає`() {
        val release = release()
        server.shutdown()
        val updater = updater()
        updater.downloadAndInstall(release)
        assertEquals(UpdateProblem.NETWORK, updater.await { it.step == UpdateStep.NONE }.problem)
        assertTrue(folder.listFiles().orEmpty().none { it.extension == "part" })
    }

    private fun file() = File(folder, "test.apk").apply {
        parentFile!!.mkdirs()
        writeBytes(apk)
    }

    private fun opened(): Intent? = shadowOf(app).nextStartedActivity
    private fun started(isXiaomi: Boolean, isVisible: Boolean = true, mayInstall: () -> Boolean = { true }) =
        updater(isXiaomi, mayInstall = mayInstall).also {
            it.setVisible(isVisible)
            runBlocking { it.startInstall(file()) }
        }

    private fun sessionId() = app.packageManager.packageInstaller.mySessions.single().sessionId

    @Test
    fun `на HyperOS одразу відкривається системне вікно`() {
        val updater = started(isXiaomi = true)
        val window = opened()!!
        assertEquals(Intent.ACTION_VIEW, window.action)
        assertEquals("application/vnd.android.package-archive", window.type)
        assertTrue(window.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertArrayEquals(apk, app.contentResolver.openInputStream(window.data!!)!!.use { it.readBytes() })
        assertEquals(UpdateStep.INSTALLING, updater.state.value.step)
        // Вікно закрили без відповіді: його можна відкрити ще раз.
        updater.openInstaller()
        assertEquals(Intent.ACTION_VIEW, opened()?.action)
    }

    @Test
    fun `вікно чекає, доки застосунок на екрані`() {
        val updater = started(isXiaomi = true, isVisible = false)
        assertNull(opened())
        updater.setVisible(true)
        assertEquals(Intent.ACTION_VIEW, opened()?.action)
        updater.setVisible(false)
        updater.setVisible(true)
        assertNull(opened())

        val cancelled = started(isXiaomi = true, isVisible = false)
        cancelled.cancel()
        cancelled.setVisible(true)
        assertNull(opened())
    }

    @Test
    fun `невдалий сеанс замінює системне вікно, а відмову людини — ніщо`() {
        val refused = started(isXiaomi = false)
        val first = sessionId()
        refused.onSessionResult(first, PackageInstaller.STATUS_PENDING_USER_ACTION, null, Intent("confirm"))
        assertEquals("confirm", opened()?.action)
        refused.onSessionResult(first, PackageInstaller.STATUS_FAILURE_ABORTED, "User rejected", null)
        assertNull(opened())
        assertEquals(UpdateStep.NONE, refused.state.value.step)

        // Система відмовила, нічого не спитавши.
        val blocked = started(isXiaomi = false)
        val second = sessionId()
        blocked.onSessionResult(second, PackageInstaller.STATUS_FAILURE_ABORTED, "User rejected permissions", null)
        assertEquals(Intent.ACTION_VIEW, opened()?.action)
        assertEquals(UpdateStep.INSTALLING, blocked.state.value.step)
        blocked.onSessionResult(second, PackageInstaller.STATUS_FAILURE, null, null)
        assertNull(opened())
    }

    @Test
    fun `перед подачею встановлення не починається, навіть коли вікно вже чекало`() {
        assertTrue(runCatching { started(isXiaomi = true) { false } }.isFailure)
        assertNull(opened())

        var allowed = true
        val updater = started(isXiaomi = true, isVisible = false) { allowed }
        allowed = false
        updater.setVisible(true)
        assertNull(opened())
        assertEquals(UpdateProblem.BUSY, updater.state.value.problem)
        assertEquals(UpdateStep.NONE, updater.state.value.step)
    }

    @Test
    fun `встановлена версія файлу по собі не лишає`() {
        folder.mkdirs()
        val old = File(folder, "MiUnlockApp-$INSTALLED.apk").apply { writeBytes(apk) }
        val next = File(folder, "MiUnlockApp-${INSTALLED + 1}.apk").apply { writeBytes(apk) }
        updater()
        until { !old.exists() }
        assertTrue(next.exists())
    }

    @Test
    fun `журнал змін без розмітки`() = assertEquals(
        listOf(NoteLine.Heading("🚀 New"), NoteLine.Item("[Breaking] Add x"), NoteLine.Plain("Note: temporary link")),
        parseNotes("## [0.3.0] - 2026\n\n### 🚀 New\n\n- **[Breaking]** Add `x`\n\n> **Note:** temporary [link](http://x)\n"),
    )

    @Test
    fun `встановлення дозволено, лише коли до подачі далеко`() {
        val now = Instant.parse("2026-12-24T15:00:00Z")
        fun allowed(phase: RunPhase, leftSeconds: Long) = ServiceSnapshot(phase, target = now.plusSeconds(leftSeconds)).allowsInstall(now)
        assertTrue(allowed(RunPhase.IDLE, 60))
        assertTrue(allowed(RunPhase.WAITING, 3_600))
        assertFalse(allowed(RunPhase.WAITING, 600))
        assertFalse(allowed(RunPhase.SENDING, 0))
    }

    private companion object {
        const val INSTALLED = 1_060_305
    }
}
