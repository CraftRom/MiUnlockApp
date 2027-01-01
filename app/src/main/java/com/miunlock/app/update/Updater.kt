package com.miunlock.app.update

import android.app.PendingIntent
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import com.miunlock.app.BuildConfig
import com.miunlock.app.data.DebugLog
import com.miunlock.app.data.LogTag
import com.miunlock.app.data.SettingsStore
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request

private class UpdateException(val problem: UpdateProblem, message: String? = null) : IOException(message)

/**
 * Оновлення з випусків на GitHub. Перед встановленням перевіряємо контрольну суму, назву пакета, номер
 * версії та ключ підпису; остаточно підпис перевіряє сам Android.
 */
class Updater(
    context: Context,
    private val store: SettingsStore,
    private val api: String = "https://api.github.com/repos/$REPOSITORY/releases?per_page=20",
    private val downloads: String = "https://github.com/$REPOSITORY/releases/download/",
    private val isSupported: Boolean = Updater.isSupported,
    private val installed: Int = BuildConfig.VERSION_CODE,
    /** MIUI та HyperOS обмежують встановлення через сеанс, тож там одразу відкриваємо системне вікно. */
    private val needsInstaller: Boolean = Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true),
    /** Чи не зірве перезапуск подачу заявки. */
    private val mayInstall: () -> Boolean = { true },
) {
    private val app = context.applicationContext
    private val folder = File(app.cacheDir, "updates")
    private val saved = File(folder, "releases.json")
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, error ->
            // Тиха перевірка йде й під час очікування: збій диска не має його обірвати.
            DebugLog.warn(LogTag.APP, "оновлення: ${error::class.simpleName} ${error.message.orEmpty()}")
        },
    )
    private val client by lazy {
        OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    }
    private var work: Job? = null

    @Volatile
    private var transfer: Call? = null

    /** Сеанс, чиєї відповіді чекаємо; null — невідомо (процес щойно почався), [NO_SESSION] — жодного. */
    @Volatile
    private var session: Int? = null

    /** Перевірений файл, який зараз встановлюємо. */
    @Volatile
    private var apk: File? = null

    @Volatile
    private var isConfirmShown = false
    private var isVisible = false
    private var waiting: Intent? = null

    private val _state = MutableStateFlow(UpdateState())
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    init {
        scope.launch {
            // Файл уже встановленої версії більше не потрібен.
            folder.listFiles { file -> file.apkCode()?.let { it <= installed } == true }?.forEach(File::delete)
            val checkedAt = store.updateCheckedAt() ?: 0L
            val releases = runCatching { Release.parse(saved.readText(), downloads) }.getOrNull().orEmpty()
            _state.update { if (it.checkedAt == 0L) it.copy(checkedAt = checkedAt, releases = releases) else it }
        }
    }

    /**
     * Тиха перевірка не частіше, ніж раз на добу.
     * @param onNew викликається один раз на кожну нову версію.
     */
    fun checkIfDue(now: Long = System.currentTimeMillis(), onNew: ((Release) -> Unit)? = null) {
        // Власна збірка має інший підпис: оновити її випуском не можна.
        if (!isSupported) return
        scope.launch {
            if (!store.current().autoUpdateCheck) return@launch
            if (now - (store.updateCheckedAt() ?: 0L) !in 0 until CHECK_INTERVAL_MS) check(isQuiet = true)?.join()
            val newest = _state.value.newer(installed).firstOrNull() ?: return@launch
            if (store.updateSeen() == newest.tag) return@launch
            store.setUpdateSeen(newest.tag)
            onNew?.invoke(newest)
        }
    }

    /** @param isQuiet без повідомлення про помилку: людина про перевірку не просила. */
    fun check(isQuiet: Boolean = false): Job? {
        val before = _state.getAndUpdate {
            if (it.isChecking || it.step != UpdateStep.NONE) it else it.copy(isChecking = true, problem = null, details = null)
        }
        if (before.isChecking || before.step != UpdateStep.NONE) return null
        return scope.launch {
            try {
                val json = fetch()
                val releases = Release.parse(json, downloads)
                val now = System.currentTimeMillis()
                runCatching {
                    folder.mkdirs()
                    saved.writeText(json)
                }
                store.setUpdateCheckedAt(now)
                _state.update { it.copy(releases = releases, checkedAt = now) }
                DebugLog.add("Оновлення: ${_state.value.newer(installed).firstOrNull()?.tag ?: "нічого новішого"}")
            } catch (e: Exception) {
                DebugLog.warn(LogTag.APP, "оновлення не перевірено: ${e.message}")
                // Перевірка могла йти одночасно із завантаженням, тож його стану не чіпаємо.
                if (!isQuiet) _state.update { it.withProblem(e, UpdateProblem.SERVER) }
            } finally {
                _state.update { it.copy(isChecking = false) }
            }
        }
    }

    private fun request(url: String) = Request.Builder().url(url).header("User-Agent", "MiUnlockApp")

    private fun fetch(): String =
        client.newCall(request(api).header("Accept", "application/vnd.github+json").build()).execute().use { response ->
            when (response.code) {
                200 -> response.body?.string().orEmpty()
                403, 429 -> throw UpdateException(UpdateProblem.LIMIT)
                else -> throw UpdateException(UpdateProblem.SERVER, "HTTP ${response.code}")
            }
        }

    private fun File.apkCode(): Int? =
        name.takeIf { extension == "apk" }?.removeSurrounding("MiUnlockApp-", ".apk")?.toIntOrNull()

    fun downloadAndInstall(release: Release) {
        val before = _state.getAndUpdate {
            if (it.step != UpdateStep.NONE) it else it.copy(step = UpdateStep.DOWNLOADING, percent = 0, problem = null, details = null)
        }
        if (before.step != UpdateStep.NONE) return
        session = NO_SESSION
        val previous = work
        work = scope.launch {
            // Скасована спроба ще може писати в той самий файл. Дочекатися треба навіть скасованим: на нас чекає наступна.
            withContext(NonCancellable) { previous?.join() }
            try {
                val file = download(release)
                verify(file, release)
                DebugLog.add("Оновлення ${release.tag} завантажено й перевірено")
                startInstall(file)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Після скасування запис у закритий сеанс теж завершується помилкою, але людині вона не потрібна.
                report { it.withProblem(e, UpdateProblem.INSTALL).copy(step = UpdateStep.NONE) }
                DebugLog.warn(LogTag.APP, "оновлення ${release.tag} не встановлено: ${_state.value.problem} ${e.message.orEmpty()}")
            }
        }
    }

    internal suspend fun startInstall(file: File) {
        if (!mayInstall()) throw UpdateException(UpdateProblem.BUSY)
        report { it.copy(step = UpdateStep.INSTALLING) }
        apk = file
        isConfirmShown = false
        if (needsInstaller) return openInstaller()
        try {
            install(file)
        } catch (e: IOException) {
            DebugLog.warn(LogTag.APP, "сеанс встановлення недоступний: ${e.message}")
            currentCoroutineContext().ensureActive()
            openInstaller(e.message)
        }
    }

    /** Скасована спроба стану вже не змінює: його задав [cancel], а може, і нова спроба. */
    private suspend fun report(change: (UpdateState) -> UpdateState) {
        val job = currentCoroutineContext().job
        synchronized(this) {
            job.ensureActive()
            _state.update(change)
        }
    }

    fun cancel() {
        val cancelled = work
        // Стан змінюємо одразу: читання з мережі, яка зависла, триває до тайм-ауту, а деякі прошивки
        // закривають вікно встановлення без жодної відповіді.
        val step = synchronized(this) {
            cancelled?.cancel()
            session = NO_SESSION
            waiting = null
            _state.getAndUpdate { it.copy(step = UpdateStep.NONE, problem = null, details = null) }.step
        }
        if (step == UpdateStep.NONE) return
        work = scope.launch {
            transfer?.cancel()
            cancelled?.join()
            if (step == UpdateStep.INSTALLING) abandonSessions()
        }
    }

    private fun abandonSessions() = app.packageManager.packageInstaller.run {
        mySessions.forEach { runCatching { abandonSession(it.sessionId) } }
    }

    private fun UpdateState.withProblem(error: Exception, unknown: UpdateProblem) = copy(
        problem = (error as? UpdateException)?.problem ?: if (error is IOException) UpdateProblem.NETWORK else unknown,
        details = error.message,
    )

    internal suspend fun download(release: Release): File {
        folder.mkdirs()
        val target = File(folder, "MiUnlockApp-${release.versionCode}.apk")
        folder.listFiles { file -> file.extension in setOf("apk", "part") && file != target }?.forEach(File::delete)
        if (target.isFile && target.length() == release.size && release.sha256 != null && sha256(target) == release.sha256) return target

        val part = File(folder, "${target.name}.part")
        val call = client.newCall(request(release.apkUrl).build())
        transfer = call
        try {
            call.execute().use { response ->
                if (response.code != 200) throw UpdateException(UpdateProblem.SERVER, "HTTP ${response.code}")
                val input = response.body?.byteStream() ?: throw UpdateException(UpdateProblem.SERVER)
                part.outputStream().use { output -> copy(input, output, release.size) }
            }
            if (part.length() != release.size || (release.sha256 != null && sha256(part) != release.sha256)) {
                throw UpdateException(UpdateProblem.DAMAGED)
            }
            target.delete()
            if (!part.renameTo(target)) throw UpdateException(UpdateProblem.INSTALL, "rename failed")
            return target
        } finally {
            transfer = null
            part.delete()
        }
    }

    private suspend fun copy(input: java.io.InputStream, output: java.io.OutputStream, size: Long) {
        val buffer = ByteArray(BUFFER)
        var done = 0L
        var shown = -1
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = input.read(buffer)
            if (count < 0) return
            done += count
            // Більше, ніж обіцяно, — уже не той файл.
            if (done > size) throw UpdateException(UpdateProblem.DAMAGED)
            output.write(buffer, 0, count)
            val percent = (done * 100 / size).toInt()
            if (percent != shown) {
                shown = percent
                report { it.copy(percent = percent) }
            }
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun verify(file: File, release: Release) {
        val packages = app.packageManager
        val new = packages.getPackageArchiveInfo(file.path, SIGNERS) ?: throw UpdateException(UpdateProblem.DAMAGED)
        checkArchive(new, packages.getPackageInfo(app.packageName, SIGNERS), release)?.let {
            file.delete()
            throw UpdateException(it)
        }
    }

    private suspend fun install(file: File) {
        val installer = app.packageManager.packageInstaller
        // Попередня спроба могла обірватися й тримати місце.
        abandonSessions()
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(app.packageName)
            setSize(file.length())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
            }
        }
        val id = installer.createSession(params)
        val job = currentCoroutineContext().job
        try {
            installer.openSession(id).use { session ->
                session.openWrite("base.apk", 0, file.length()).use { output ->
                    file.inputStream().use { it.copyTo(output) }
                    session.fsync(output)
                }
                // Систему просимо дописати до наміру результат, тож він змінний.
                val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                val result = PendingIntent.getBroadcast(
                    app, id, Intent(app, InstallReceiver::class.java), mutable or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                synchronized(this) {
                    job.ensureActive()
                    this.session = id
                    session.commit(result.intentSender)
                }
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }

    /** Система може відповісти про скасований сеанс, коли вже триває нова спроба. */
    internal fun isExpected(id: Int): Boolean = session.let { it == null || it == id }

    /** @param confirm вікно, у якому людина має підтвердити оновлення. */
    internal fun onSessionResult(id: Int, status: Int, message: String?, confirm: Intent?) {
        if (!isExpected(id)) return
        when {
            status == PackageInstaller.STATUS_PENDING_USER_ACTION && confirm != null -> {
                isConfirmShown = true
                show(confirm)
            }
            status == PackageInstaller.STATUS_SUCCESS -> finish(null)
            // Відмовила сама людина, а не система без жодного вікна.
            status == PackageInstaller.STATUS_FAILURE_ABORTED && isConfirmShown -> finish(null)
            else -> {
                DebugLog.warn(LogTag.APP, "сеанс встановлення не вдався: $status ${message.orEmpty()}")
                openInstaller(message)
            }
        }
    }

    /**
     * Звичайне системне вікно встановлення. Працює й там, де прошивка обмежує сеанси, але про результат
     * не повідомляє: після успіху процес просто завершиться.
     */
    fun openInstaller(reason: String? = null) {
        val file = apk?.takeIf { it.exists() } ?: return finish(UpdateProblem.INSTALL, reason)
        session = NO_SESSION
        // Незавершений сеанс тримав би копію файлу й міг би згодом показати друге вікно.
        runCatching { abandonSessions() }
        val uri = runCatching { FileProvider.getUriForFile(app, "${app.packageName}.updates", file) }
            .getOrElse { return finish(UpdateProblem.INSTALL, it.message) }
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, APK_TYPE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        intent.clipData = ClipData.newRawUri("", uri)
        show(intent)
    }

    /** Згорнутому застосунку Android мовчки не дає відкрити вікно, тож показуємо його після повернення. */
    private fun show(window: Intent) {
        synchronized(this) {
            waiting = window
            if (!isVisible) return
            waiting = null
        }
        // Поки вікно чекало, могла наблизитися подача.
        if (!mayInstall()) {
            session = NO_SESSION
            runCatching { abandonSessions() }
            return finish(UpdateProblem.BUSY)
        }
        runCatching { app.startActivity(window.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure {
            DebugLog.warn(LogTag.APP, "встановлення не відкрито: ${it.message}")
            if (window.action == Intent.ACTION_VIEW) finish(UpdateProblem.INSTALL, it.message) else openInstaller(it.message)
        }
    }

    /** Повідомляє екран застосунку: коли його видно, а коли ні. */
    fun setVisible(visible: Boolean) {
        val window = synchronized(this) {
            isVisible = visible
            waiting.takeIf { visible }
        }
        window?.let(::show)
    }

    private fun finish(problem: UpdateProblem?, reason: String? = null) = _state.update {
        it.copy(step = UpdateStep.NONE, problem = problem, details = reason)
    }

    companion object {
        const val REPOSITORY = "CraftRom/MiUnlockApp"
        const val PROJECT_PAGE = "https://github.com/$REPOSITORY"

        private const val CHECK_INTERVAL_MS = 24 * 3_600_000L
        private const val BUFFER = 64 * 1024
        private const val NO_SESSION = -1
        private const val APK_TYPE = "application/vnd.android.package-archive"

        @Suppress("DEPRECATION")
        private val SIGNERS =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES

        /** Збірку для розробки підписано іншим ключем, тож оновитися з випусків вона не може. */
        val isSupported: Boolean = !BuildConfig.VERSION_NAME.endsWith("-dev")

        internal fun checkArchive(new: PackageInfo, current: PackageInfo, release: Release): UpdateProblem? {
            val code = PackageInfoCompat.getLongVersionCode(new)
            return when {
                new.packageName != current.packageName -> UpdateProblem.WRONG_APP
                code != release.versionCode.toLong() || code <= PackageInfoCompat.getLongVersionCode(current) -> UpdateProblem.WRONG_APP
                // Android 9 не завжди читає підпис із файлу; остаточно його перевіряє система.
                signers(new).isNotEmpty() && signers(new) != signers(current) -> UpdateProblem.OTHER_KEY
                else -> null
            }
        }

        @Suppress("DEPRECATION")
        private fun signers(info: PackageInfo): Set<String> =
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.signingInfo?.apkContentsSigners else info.signatures)
                .orEmpty().mapTo(mutableSetOf()) { it.toCharsString() }
    }
}
