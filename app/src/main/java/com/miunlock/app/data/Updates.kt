package com.miunlock.app.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import com.miunlock.app.BuildConfig
import com.miunlock.app.domain.AppRelease
import com.miunlock.app.domain.AppVersion
import com.miunlock.app.domain.UpdatePhase
import com.miunlock.app.domain.UpdateProblem
import com.miunlock.app.domain.UpdateState
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/**
 * Оновлення з випусків на GitHub.
 *
 * Файл береться лише зі сторінки випусків проєкту, звіряється з контрольною
 * сумою GitHub і з підписом встановленого застосунку. Ставить його система,
 * і вона ж питає людину.
 */
class Updates(
    private val context: Context,
    private val store: SettingsStore,
    private val installed: String = BuildConfig.VERSION_NAME,
    private val latestUrl: String = "https://api.github.com/repos/CraftRom/MiUnlockApp/releases/latest",
    private val downloadPrefix: String = "https://github.com/CraftRom/MiUnlockApp/releases/download/",
    private val inspect: (File) -> UpdateProblem? = { inspectApk(context, it) },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val folder = File(context.cacheDir, FOLDER)
    private val client by lazy {
        OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    }
    private var job: Job? = null

    private val _state = MutableStateFlow(UpdateState())
    val state = _state.asStateFlow()

    /**
     * Тиха перевірка: не частіше ніж раз на годину, невдача нікого не турбує.
     * @param onNew викликається один раз на кожну нову версію.
     */
    fun autoCheck(onNew: ((AppRelease) -> Unit)? = null) {
        // Власна збірка має інший підпис: оновити її випуском не можна.
        if (installed.endsWith(DEV_SUFFIX)) return
        start {
            if (!store.current().autoUpdateCheck) return@start
            val last = store.updateCheckedAt()
            if (last != null && System.currentTimeMillis() - last in 0 until CHECK_EVERY_MS) {
                if (_state.value.phase != UpdatePhase.IDLE) return@start
                // Процес новий, а перевірка недавня: питаємо знову лише про вже знайдене.
                if (store.updateSeen()?.let(AppVersion::parse).let { it == null || !isNewer(it) }) return@start
            }
            val release = lookUp(quiet = true) ?: return@start
            if (store.updateSeen() != release.version.toString()) {
                store.setUpdateSeen(release.version.toString())
                onNew?.invoke(release)
            }
        }
    }

    fun check() = start { lookUp(quiet = false)?.let { store.setUpdateSeen(it.version.toString()) } }

    /** Натискання не губиться, навіть якщо попередня перевірка ще дописує своє. */
    @Synchronized
    fun download() {
        val release = _state.value.release ?: return
        if (_state.value.phase != UpdatePhase.AVAILABLE) return
        _state.update { it.copy(phase = UpdatePhase.DOWNLOADING, percent = 0, problem = null) }
        val previous = job
        job = scope.launch {
            previous?.join()
            fetch(release)
        }
    }

    @Synchronized
    fun cancel() {
        if (_state.value.phase != UpdatePhase.DOWNLOADING) return
        job?.cancel()
        _state.update { it.copy(phase = UpdatePhase.AVAILABLE, percent = 0) }
    }

    /** Одна дія за раз: друге натискання не починає другого завантаження. */
    @Synchronized
    private fun start(block: suspend () -> Unit) {
        if (job?.isActive == true) return
        job = scope.launch { block() }
    }

    private fun isNewer(version: AppVersion) = AppVersion.parse(installed)?.let { version > it } == true

    private suspend fun lookUp(quiet: Boolean): AppRelease? {
        val before = _state.value
        // Завантажений файл не втрачаємо через повторну перевірку.
        if (before.phase == UpdatePhase.READY) return before.release
        if (!quiet) _state.value = before.copy(phase = UpdatePhase.CHECKING, problem = null)
        return try {
            val request = Request.Builder().url(latestUrl)
                .header("Accept", "application/vnd.github+json").header("User-Agent", "MiUnlockApp").build()
            val release = client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                parse(JSONObject(response.body?.string().orEmpty()))
            }?.takeIf { isNewer(it.version) }
            val now = System.currentTimeMillis()
            store.setUpdateCheckedAt(now)
            if (release == null) cleanUp()
            _state.value = UpdateState(if (release == null) UpdatePhase.UP_TO_DATE else UpdatePhase.AVAILABLE, release, checkedAtMs = now)
            DebugLog.add("Оновлення: встановлено $installed, на GitHub ${release?.version ?: "нічого новішого"}")
            release
        } catch (e: CancellationException) {
            _state.value = before
            throw e
        } catch (e: Exception) {
            DebugLog.warn(LogTag.APP, "оновлення не перевірено: ${e.message}")
            _state.value = if (quiet) before else before.copy(
                phase = if (before.release == null) UpdatePhase.IDLE else UpdatePhase.AVAILABLE,
                problem = UpdateProblem.CHECK_FAILED,
            )
            null
        }
    }

    /** @return null, якщо APK ще не додано: випуск з’являється раніше за свій файл. */
    internal fun parse(json: JSONObject): AppRelease? {
        val version = AppVersion.parse(json.optString("tag_name")) ?: return null
        val assets = json.optJSONArray("assets") ?: return null
        val apk = (0 until assets.length()).mapNotNull { assets.optJSONObject(it) }.firstOrNull {
            it.optString("name").endsWith(".apk") && it.optString("browser_download_url").startsWith(downloadPrefix) &&
                it.optString("state", "uploaded") == "uploaded"
        } ?: return null
        return AppRelease(
            version = version,
            publishedAt = runCatching { Instant.parse(json.optString("published_at")) }.getOrNull(),
            notes = plainNotes(json.optString("body")),
            sizeBytes = apk.optLong("size"),
            url = apk.optString("browser_download_url"),
            sha256 = apk.optString("digest").removePrefix("sha256:").takeIf { it.length == SHA256_LENGTH },
        )
    }

    private suspend fun fetch(release: AppRelease) {
        val target = apkFile(release)
        _state.update { it.copy(phase = UpdatePhase.DOWNLOADING, percent = 0, problem = null) }
        try {
            folder.mkdirs()
            val part = File(folder, "${target.name}.part")
            val sum = receive(release, part)
            val problem = when {
                release.sizeBytes > 0 && part.length() != release.sizeBytes -> UpdateProblem.CORRUPTED
                release.sha256 != null && !release.sha256.equals(sum, ignoreCase = true) -> UpdateProblem.CORRUPTED
                else -> inspect(part)
            }
            if (problem != null) {
                part.delete()
                DebugLog.error(LogTag.APP, "оновлення ${release.version} відхилено: $problem")
                _state.update { it.copy(phase = UpdatePhase.AVAILABLE, problem = problem) }
                return
            }
            if (!part.renameTo(target)) throw IOException("файл не збережено")
            DebugLog.add("Оновлення ${release.version} завантажено й перевірено")
            _state.update { it.copy(phase = UpdatePhase.READY, percent = 100, installRequested = true) }
        } catch (e: CancellationException) {
            _state.update { it.copy(phase = UpdatePhase.AVAILABLE, percent = 0) }
            throw e
        } catch (e: Exception) {
            DebugLog.warn(LogTag.APP, "оновлення не завантажено: ${e.message}")
            _state.update { it.copy(phase = UpdatePhase.AVAILABLE, problem = UpdateProblem.DOWNLOAD_FAILED) }
        }
    }

    /** @return контрольна сума отриманого файлу. */
    private suspend fun receive(release: AppRelease, part: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val request = Request.Builder().url(release.url).header("User-Agent", "MiUnlockApp").build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body ?: throw IOException("порожня відповідь")
            val total = release.sizeBytes.takeIf { it > 0 } ?: body.contentLength()
            part.outputStream().use { output ->
                val buffer = ByteArray(BUFFER)
                val input = body.byteStream()
                var received = 0L
                while (true) {
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    received += count
                    // Більше, ніж обіцяно, — уже не той файл.
                    if (total in 1 until received) throw IOException("файл більший за очікуваний")
                    output.write(buffer, 0, count)
                    digest.update(buffer, 0, count)
                    if (total > 0) {
                        val percent = (received * 100 / total).toInt()
                        if (percent != _state.value.percent) _state.update { it.copy(percent = percent) }
                    }
                }
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Відкриває системне встановлення: згоду дає людина. */
    fun install() {
        val state = _state.value
        val release = state.release ?: return
        val file = apkFile(release)
        _state.update { it.copy(installRequested = false) }
        if (state.phase != UpdatePhase.READY) return
        if (!file.exists()) {
            // Система могла очистити кеш.
            _state.update { it.copy(phase = UpdatePhase.AVAILABLE) }
            return
        }
        runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
            context.startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, APK_TYPE)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            DebugLog.add("Відкрито встановлення ${release.version}")
        }.onFailure {
            DebugLog.error(LogTag.APP, "встановлення не відкрито: ${it.message}")
            _state.update { s -> s.copy(problem = UpdateProblem.NO_INSTALLER) }
        }
    }

    /** Встановлення відкладено: воно лишається за кнопкою. */
    fun postponeInstall() = _state.update { it.copy(installRequested = false) }

    private fun apkFile(release: AppRelease) = File(folder, "MiUnlockApp-${release.version}.apk")

    private fun cleanUp() {
        folder.listFiles()?.forEach { it.delete() }
    }

    companion object {
        const val FOLDER = "updates"
        private const val APK_TYPE = "application/vnd.android.package-archive"
        private const val DEV_SUFFIX = "-dev"
        private const val SHA256_LENGTH = 64
        private const val BUFFER = 64 * 1024
        private const val CHECK_EVERY_MS = 60 * 60_000L
        private val LINK = Regex("""\[([^\]]+)]\([^)]*\)""")

        /** Опис випуску без розмітки: заголовок версії екран показує сам. */
        fun plainNotes(markdown: String): String = markdown.lineSequence().map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("## ") && !it.startsWith("# ") && !it.startsWith("<!--") }
            .map { line ->
                val text = line.replace(LINK, "$1").replace("**", "").replace("`", "")
                when {
                    text.startsWith("#") -> text.trimStart('#').trim().dropWhile { !it.isLetterOrDigit() }
                    text.startsWith("- ") || text.startsWith("* ") -> "• ${text.drop(2)}"
                    else -> text.removePrefix(">").trim()
                }
            }.filter { it.isNotEmpty() }.joinToString("\n")

        /** Чи це наш застосунок, не старіший за встановлений і з тим самим підписом. */
        private fun inspectApk(context: Context, file: File): UpdateProblem? {
            val packages = context.packageManager
            @Suppress("DEPRECATION")
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
            val fresh = packages.getPackageArchiveInfo(file.path, flags) ?: return UpdateProblem.CORRUPTED
            val own = packages.getPackageInfo(context.packageName, flags)
            if (fresh.packageName != context.packageName) return UpdateProblem.CORRUPTED
            if (PackageInfoCompat.getLongVersionCode(fresh) < PackageInfoCompat.getLongVersionCode(own)) return UpdateProblem.CORRUPTED
            val signers = signers(fresh)
            // Старий Android не завжди читає підпис із файлу; остаточно його перевіряє система.
            return UpdateProblem.OTHER_SIGNATURE.takeIf { signers.isNotEmpty() && signers != signers(own) }
        }

        @Suppress("DEPRECATION")
        private fun signers(info: PackageInfo): Set<String> =
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.signingInfo?.apkContentsSigners else info.signatures)
                .orEmpty().map { it.toCharsString() }.toSet()
    }
}
