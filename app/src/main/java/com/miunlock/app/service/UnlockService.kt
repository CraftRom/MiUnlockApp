package com.miunlock.app.service

import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.miunlock.app.MainActivity
import com.miunlock.app.MiUnlockApp
import com.miunlock.app.R
import com.miunlock.app.data.AuthDump
import com.miunlock.app.data.ClockAnchor
import com.miunlock.app.data.DebugLog
import com.miunlock.app.data.LogTag
import com.miunlock.app.data.NetworkConditions
import com.miunlock.app.data.NightQuota
import com.miunlock.app.data.XiaomiApi
import com.miunlock.app.data.linkTiming
import com.miunlock.app.domain.ApplyResult
import com.miunlock.app.domain.FollowUp
import com.miunlock.app.domain.LastAnswer
import com.miunlock.app.domain.LinkTiming
import com.miunlock.app.domain.RunPhase
import com.miunlock.app.domain.ServiceSnapshot
import com.miunlock.app.domain.SubmitTiming
import com.miunlock.app.domain.UserSettings
import com.miunlock.app.domain.defaultLanguage
import com.miunlock.app.ui.localizedMessage
import com.miunlock.app.ui.pickLang
import com.miunlock.app.unlock.AccountStatus
import com.miunlock.app.unlock.AccountStatusChecker
import com.miunlock.app.unlock.UnlockApi
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class UnlockService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val container get() = (application as MiUnlockApp).container
    private var runJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    /** Зупинку попросила людина; інакше подача лишається запланованою. */
    @Volatile private var stopRequested = false

    /** Точний годинник і північ, на яку чекаємо. */
    @Volatile private var waitingClock: ClockAnchor? = null
    @Volatile private var waitingFor: Instant? = null
    @Volatile private var preflightDone = false
    private var lastObstacle: String? = null

    /** Остання пряма відмова сервера: її не скасовує перевірка, що не вдалася. */
    @Volatile private var refusal: AccountStatus? = null

    /** Північ, коли заявка справді піде: під час блокування вона пізніша за найближчу. */
    @Volatile private var plannedFor: Instant? = null
    private var vibrationEnabled: Boolean = true
    private var statusNotificationsEnabled: Boolean = true
    private var language: String = defaultLanguage()
    private var resultShown = false
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return when (intent?.action) {
            ACTION_STOP -> {
                stopWork("Зупинено користувачем")
                START_NOT_STICKY
            }
            ACTION_CHECK -> {
                if (runJob?.isActive != true) startWork(checkOnly = true)
                // A manual check must never restart later as a scheduled submission.
                START_NOT_STICKY
            }
            else -> {
                // Без дії — система сама перезапустила службу після смерті процесу.
                val revived = intent?.action != ACTION_START
                if (runJob?.isActive != true) startWork(revived = revived, interrupted = intent?.getBooleanExtra(EXTRA_INTERRUPTED, true) ?: true) else if (revived) keepArmed()
                START_STICKY
            }
        }
    }

    /** Будильник спрацював або змінився годинник, а служба жива: час міг зсунутися. */
    private fun keepArmed() {
        val clock = waitingClock ?: return
        val midnight = waitingFor ?: return
        val leftMs = clock.nanosUntil(midnight) / 1_000_000
        // Будильник дає лічені секунди, а перевірці за годину потрібна мережа.
        val preflightDue = !preflightDone && leftMs <= WakeGuard.PREFLIGHT_MS + AWAKE_SLACK_MS
        if (preflightDue || leftMs <= WakeGuard.AWAKE_MS + AWAKE_SLACK_MS) stayAwake()
        // Перша спроба вже відбулася: ставимо лише ті будильники, що ще попереду.
        WakeGuard.arm(this, leftMs)
    }

    /** Змахнули зі списку останніх: частина прошивок одразу вбиває процес разом зі службою. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (runJob?.isActive == true) WakeGuard.reviveSoon(this)
        super.onTaskRemoved(rootIntent)
    }

    private fun startWork(checkOnly: Boolean = false, revived: Boolean = false, interrupted: Boolean = false) {
        resultShown = false
        stopRequested = false
        startForeground(STATUS_NOTIFICATION_ID, statusNotification("Підготовка…"))
        val previous = runJob
        lateinit var job: Job
        job = scope.launch(start = CoroutineStart.LAZY) {
            // «Стоп» и сразу «Старт»: прежняя задача ещё завершается. Без ожидания
            // её finally снял бы wakelock и остановил уже новый запуск.
            previous?.join()
            // Службу зняла система, а не людина: подача лишається запланованою.
            var keepPlanned = false
            try {
                stayAwake()
                if (!checkOnly) {
                    if (revived && interrupted) reportInterruption()
                    // Нове очікування починає історію зупинок спочатку.
                    if (!revived) container.settingsStore.setInterruptedAt(null)
                    container.settingsStore.markRunning(true)
                }
                runCycle(checkOnly, missed = if (revived && !checkOnly) missedWindow() else null)
            } catch (_: CancellationException) {
                keepPlanned = !stopRequested
                DebugLog.add(if (keepPlanned) "Службу зупинила система" else "Фонове завдання скасовано")
            } catch (t: Throwable) {
                val msg = "Помилка: ${t.message ?: "невідома"}"
                DebugLog.add("Помилка фонового завдання: ${t::class.simpleName ?: "невідома"}")
                publish(RunPhase.ERROR, msg)
                showResult(false, msg)
            } finally {
                withContext(NonCancellable) {
                    letSleep()
                    waitingClock = null
                    waitingFor = null
                    plannedFor = null
                    if (!checkOnly && !keepPlanned) disarm()
                    withContext(Dispatchers.Main) { finishWork(job) }
                }
            }
        }
        runJob = job
        job.start()
    }

    private suspend fun disarm() {
        container.settingsStore.markRunning(false)
        WakeGuard.cancel(this)
    }

    /** Записує, що і коли обірвало очікування: без цього причину на чужій прошивці не знайти. */
    private suspend fun reportInterruption() {
        val exit = ExitReason.last(this)
        if (exit?.expected == true) {
            // Оновлення чи перезавантаження: прошивка тут ні до чого.
            container.settingsStore.setInterruptedAt(null)
            DebugLog.add("очікування відновлено після оновлення або перезавантаження: ${exit.text}")
            return
        }
        container.settingsStore.setInterruptedAt(exit?.atMs ?: System.currentTimeMillis())
        DebugLog.warn(LogTag.APP, "очікування відновлено після зупинки: ${exit?.text ?: "причина невідома"}")
    }

    /** Північ за годинником телефона, яку застосунок проспав; null — нічого не пропущено. */
    private suspend fun missedWindow(): Long? {
        val armed = container.settingsStore.armedFor()?.takeIf { it < System.currentTimeMillis() } ?: return null
        // Відповідь тієї ночі вже є: процес зупинили після подачі.
        val answeredAt = container.settingsStore.current().lastAnswer?.atMs ?: 0
        return armed.takeIf { answeredAt < it }
    }

    private fun reportMissedWindow(missed: Long) {
        DebugLog.error(LogTag.APP, "вікно подання пропущено: ${Instant.ofEpochMilli(missed)}")
        val message = "Телефон зупинив застосунок, і вікно подання пропущено. Чекаю на наступне."
        showResult(false, message, final = false)
    }

    /** Главный поток: здесь же приходят команды, поэтому гонки с новым запуском нет. */
    private fun finishWork(job: Job) {
        if (runJob !== job) return
        runJob = null
        notifications.cancel(STATUS_INDICATOR_NOTIFICATION_ID)
        // Итог занимает место статуса только при включённых уведомлениях; иначе
        // «Фоновая задача активна» оставалась бы висеть после завершения.
        stopForeground(
            if (resultShown && statusNotificationsEnabled) STOP_FOREGROUND_DETACH else STOP_FOREGROUND_REMOVE,
        )
        stopSelf()
    }

    private suspend fun runCycle(checkOnly: Boolean, missed: Long?) {
        val settings = container.settingsStore.current()
        vibrationEnabled = settings.vibration
        statusNotificationsEnabled = settings.statusNotifications
        language = settings.language
        val hasToken = container.unlockStore.deviceToken() != null &&
            container.unlockStore.session().isValid
        require(settings.credentials.isValid || hasToken) { "Вкажіть serviceToken і deviceId" }

        publish(RunPhase.CHECKING, "Перевіряю стан акаунта…")
        // После перезагрузки сеть поднимается не сразу — подаче даём запас терпения.
        val status = if (checkOnly) accountStatus(settings) else statusBeforeWait(settings)
        val statusMessage = status.message
        if (checkOnly) {
            publish(if (status.granted) RunPhase.SUCCESS else RunPhase.IDLE, statusMessage)
            showResult(status.granted, statusMessage)
            return
        }
        if (status.granted) {
            publish(RunPhase.SUCCESS, statusMessage)
            showResult(true, statusMessage)
            return
        }
        // Немає зв’язку зараз — не причина скасовувати подачу, до якої ще години.
        if (status.isRefusedAt(SubmitTiming.nextMidnight(Instant.now())) && !settings.repeatDaily) {
            publish(RunPhase.ERROR, statusMessage)
            showResult(false, statusMessage)
            return
        }

        // Після нового входу попередження «увійдіть знову» вже неправдиве.
        val signIns = scope.launch {
            container.settingsStore.settings.map { it.credentials.serviceToken }.distinctUntilChanged().drop(1).collect {
                // Відмова могла стосуватися іншого акаунта; новий перевіримо перед подачею.
                refusal = null
                plannedFor = waitingFor
                if (_snapshot.value.phase == RunPhase.WAITING) publish(RunPhase.WAITING, WAITING_MESSAGE, waitingFor)
            }
        }
        try {
            refusal = status.takeIf { it.isRefused }
            var known: AccountStatus? = status
            var midnight: Instant? = null
            if (missed != null) {
                if (status.canApply && System.currentTimeMillis() - missed < LATE_WINDOW_MS) {
                    midnight = submitLate() ?: return
                    known = refusal
                } else {
                    reportMissedWindow(missed)
                }
            }
            while (true) {
                resultShown = false
                midnight = submitAtMidnight(known, previous = midnight) ?: return
                known = refusal
            }
        } finally {
            signIns.cancel()
        }
    }

    /** Сервер прямо відмовив: блокування акаунта або йому ще немає 30 днів. */
    private val AccountStatus.isRefused get() = !granted && !canApply && !failed

    /** Чи діятиме відмова опівночі: блокування часто закінчується рівно тоді, коли відкривається квота. */
    private fun AccountStatus.isRefusedAt(midnight: Instant) =
        isRefused && blockedUntil?.isAfter(midnight) != false

    private fun firstMidnightAfterBlock(status: AccountStatus?, midnight: Instant): Instant {
        val end = status?.blockedUntil?.takeIf { status.isRefusedAt(midnight) } ?: return midnight
        var night = midnight
        while (night.isBefore(end)) night = SubmitTiming.nextMidnight(night, night)
        return night
    }

    /**
     * Продовжує сесію завчасно, доки є запас часу. Окрема задача з межею:
     * мережевий виклик не переривається, а північ не чекатиме.
     */
    private suspend fun keepSessionAlive(midnight: Instant) {
        if (refusal?.isRefusedAt(midnight) == true) return
        val renewal = scope.async {
            container.communitySession.renewIfAging(midnight.toEpochMilli())
            container.communitySession.learnRegion()
        }
        withTimeoutOrNull(RENEW_TIMEOUT_MS) { runCatching { renewal.await() } }
        renewal.cancel()
    }

    /** Замір для екрана й запасу: поточна затримка до Xiaomi і випередження, що з неї виходить. */
    private suspend fun measureLink(clock: ClockAnchor): LinkTiming? {
        val settings = container.settingsStore.current()
        val rtts = container.api.roundTrips(settings.proxy, samples = LIVE_SAMPLES)
        if (rtts.isEmpty()) return null
        return linkTiming(rtts, SubmitTiming.advanceFor(rtts.min(), container.settingsStore.landingMs()), clock)
            .also {
                container.timing.value = it
                DebugLog.add("Затримка зараз: RTT ${it.rttMs} мс (розкид ${it.jitterMs}), випередження ${it.advanceMs} мс")
            }
    }

    private suspend fun checkBefore(midnight: Instant): AccountStatus {
        publish(RunPhase.CHECKING, "Перевіряю стан акаунта…", midnight)
        keepSessionAlive(midnight)
        val status = statusBeforeWait(container.settingsStore.current())
        // Перевірка не вдалася, а блокування ще триває: заявка наосліп могла б його подовжити.
        if (status.failed) return refusal?.takeIf { it.isRefusedAt(midnight) } ?: status
        refusal = status.takeIf { it.isRefused }
        return status
    }

    /** Що завадить подачі й що людина може виправити; null — усе гаразд. */
    private suspend fun obstacle(status: AccountStatus, midnight: Instant): String? {
        val conditions = NetworkConditions.read(this, container.settingsStore.current().proxy)
        DebugLog.add("Умови подачі: $conditions, сесія ${if (status.needsLogin) "скінчилася" else "без зауважень"}")
        return when {
            status.isRefusedAt(midnight) -> "Наступну квоту пропускаю. ${status.message}"
            status.needsLogin -> "Сесія Xiaomi закінчилася. Увійдіть знову до надсилання, інакше заявку не розглянуть."
            conditions.offline -> "Немає інтернету. Увімкніть мережу до надсилання."
            conditions.vpn || conditions.privateDns ->
                "Вимкніть VPN і приватний DNS до надсилання: через них Xiaomi може відхилити заявку."
            else -> null
        }
    }

    private suspend fun publishWaiting(status: AccountStatus, midnight: Instant) {
        val obstacle = obstacle(status, midnight)
        // Сповіщення зі звуком: до півночі ще є час усе виправити.
        // Блокування триває тижнями й виправити його не можна — досить сказати один раз.
        if (obstacle != null && !(status.isRefused && obstacle == lastObstacle)) showResult(false, obstacle, final = false)
        lastObstacle = obstacle
        val planned = firstMidnightAfterBlock(status, midnight)
        plannedFor = planned
        publish(RunPhase.WAITING, obstacle ?: WAITING_MESSAGE, planned)
    }

    /** Перевірка перед очікуванням: збій мережі її не зриває, а перед самою північчю вона коротка. */
    private suspend fun statusBeforeWait(settings: UserSettings): AccountStatus {
        val leftMs = Duration.between(Instant.now(), SubmitTiming.nextMidnight(Instant.now())).toMillis()
        val hurry = leftMs < WakeGuard.AWAKE_MS
        // Окрема задача: мережевий виклик не переривається, а чекати на нього
        // довше за відведене не можна.
        val check = scope.async { accountStatus(settings, attempts = if (hurry) 2 else 30) }
        return try {
            withTimeoutOrNull(if (hurry) HURRY_CHECK_MS else FULL_CHECK_MS) { check.await() }
                ?: unchecked("сервер не відповів вчасно")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            unchecked(e.message)
        } finally {
            check.cancel()
        }
    }

    private fun unchecked(reason: String?): AccountStatus {
        DebugLog.warn(LogTag.API, "статус не перевірено, чекаю далі: $reason")
        return AccountStatus(granted = false, message = "Мережева помилка", canApply = false, failed = true)
    }

    /** Служба ожила невдовзі після півночі: квота ще може бути, тож не чекаємо добу. */
    private suspend fun submitLate(): Instant? {
        val midnight = SubmitTiming.nextMidnight(container.timeSync.sync().now()).minus(Duration.ofDays(1))
        val settings = container.settingsStore.current()
        DebugLog.warn(LogTag.API, "північ пропущено щойно — надсилаю заявку одразу")
        publish(RunPhase.SENDING, "Надсилаю заявку…", midnight)
        val quota = NightQuota()
        val first = delivered { Submitter(container.api, quota = quota).resend(settings.credentials, settings.proxy) }
        return conclude(first, midnight, midnight, settings.repeatDaily, quota)
    }

    /**
     * Одна подача в ближайшую полночь.
     * @return использованная полночь, если надо повторить завтра; null — работа закончена.
     */
    private suspend fun submitAtMidnight(known: AccountStatus?, previous: Instant?): Instant? {
        var clock = container.timeSync.sync()
        val midnight = SubmitTiming.nextMidnight(clock.now(), previous)
        waitingClock = clock
        waitingFor = midnight
        plannedFor = midnight
        val leftMs = clock.nanosUntil(midnight) / 1_000_000
        container.settingsStore.setArmedFor(System.currentTimeMillis() + leftMs)
        // Точний будильник сам розбудить телефон, тож до того він може спати:
        // за багатогодинне утримання частина прошивок убиває застосунок.
        preflightDone = leftMs <= WakeGuard.PREFLIGHT_MS + AWAKE_SLACK_MS
        val exact = WakeGuard.arm(this, leftMs)
        if (known != null) publishWaiting(known, midnight) else publish(RunPhase.WAITING, WAITING_MESSAGE, midnight)
        if (leftMs > RECHECK_SECONDS * 1_000) measureLink(clock)
        if (leftMs > WakeGuard.PREFLIGHT_MS) {
            container.updates.autoCheck { (application as MiUnlockApp).notifyUpdate(it.version.toString(), language) }
        }
        // Заявку щойно розглянуто: дозвіл інколи з’являється згодом, хоч відповідь була «ліміт».
        if (previous != null && known?.isRefused != true && leftMs > WakeGuard.PREFLIGHT_MS + LATE_CHECKS.last().toMillis()) {
            for (after in LATE_CHECKS) {
                waitUntil(clock, previous.plus(after), midnight)
                stayAwake()
                val late = statusAfterSend()
                if (late?.granted == true) return finishGranted(late)
                DebugLog.add("Перевірка за ${after.toMinutes()} хв після подачі: дозволу ще немає")
                // Далі телефон спить; наступна перевірка — коли він прокинеться.
                if (exact) letSleep()
            }
        }
        if (exact && leftMs > WakeGuard.AWAKE_MS + AWAKE_SLACK_MS) letSleep()

        var status = known
        if (!preflightDone) {
            waitUntil(clock, midnight.minusMillis(WakeGuard.PREFLIGHT_MS), midnight)
            stayAwake()
            status = checkBefore(midnight)
            if (status.granted) return finishGranted(status)
            publishWaiting(status, midnight)
            measureLink(clock)
            preflightDone = true
            if (exact) letSleep()
        }

        // Остання перевірка: за годину людина могла ввійти знову або вимкнути VPN.
        if (clock.nanosUntil(midnight) > RECHECK_SECONDS * NANOS_IN_SECOND) {
            waitUntil(clock, midnight.minusSeconds(RECHECK_SECONDS), midnight)
            status = checkBefore(midnight)
            if (status.granted) return finishGranted(status)
            publishWaiting(status, midnight)
        }
        val settings = container.settingsStore.current()
        if (status?.isRefusedAt(midnight) == true) {
            // Зайва заявка під час блокування лише подовжує його.
            DebugLog.warn(LogTag.API, "подачу пропущено: ${status.message}")
            if (settings.repeatDaily) return midnight
            publish(RunPhase.ERROR, status.message)
            showResult(false, status.message)
            return null
        }

        // Останні хвилини: затримка змінюється, тож стежимо за нею до самого надсилання.
        var recent: LinkTiming? = null
        for (seconds in LIVE_SECONDS) {
            if (clock.nanosUntil(midnight) <= seconds * NANOS_IN_SECOND) continue
            waitUntil(clock, midnight.minusSeconds(seconds), midnight)
            recent = measureLink(clock) ?: recent
        }

        // Кварц телефона за часы ожидания уходит на сотни миллисекунд, поэтому
        // время уточняется ещё раз незадолго до отправки.
        if (clock.nanosUntil(midnight) > (RESYNC_SECONDS + 15) * NANOS_IN_SECOND) {
            waitUntil(clock, midnight.minusSeconds(RESYNC_SECONDS), midnight)
            val resync = scope.async { container.timeSync.sync() }
            val fresh = withTimeoutOrNull(RESYNC_TIMEOUT_MS) { resync.await() }
            if (fresh != null && (fresh.synchronized || !clock.synchronized)) {
                clock = fresh
                waitingClock = fresh
            }
        }

        // Квоту відкриває годинник Xiaomi: звіряємося з ним, а заодно відкриваємо обидва з’єднання.
        var serverShift = 0
        if (clock.synchronized && settings.autoDelay && clock.nanosUntil(midnight) > SERVER_CLOCK_SECONDS * NANOS_IN_SECOND) {
            serverShift = withTimeoutOrNull(SERVER_CLOCK_TIMEOUT_MS) {
                container.serverClock.measure(clock, settings.proxy).shiftMs()
            } ?: 0
        }

        // Останній замір і рішення — тут: перед самим надсиланням на це часу вже немає.
        if (clock.nanosUntil(midnight) > FIX_SECONDS * NANOS_IN_SECOND) recent = measureLink(clock) ?: recent

        val manualAdvance = if (settings.autoDelay) 0L else settings.delayMs.toLong()
        waitUntil(clock, midnight.minusSeconds(WARM_SECONDS).minusMillis(manualAdvance), midnight)
        publish(RunPhase.WARMING, "Прогріваю з’єднання…", midnight)
        val backup = scope.async {
            container.api.warmUp(settings.proxy, samples = 0, timeoutMs = 3_000, lane = XiaomiApi.BACKUP_LANE)
        }
        // Один запит лише тримає з’єднання відкритим: без нього заявка чекала б на TCP і TLS.
        // Міряємо тут тільки тоді, коли запустили щойно й раніших замірів немає.
        val samples = recent?.samplesMs.also { if (it != null) container.api.warmUp(settings.proxy, samples = 0, timeoutMs = 1_200) }
            ?: container.api.roundTrips(settings.proxy, timeoutMs = 1_200)
        val rtt = samples.minOrNull()
        withTimeoutOrNull(1_000) { backup.await() }
        val landing = container.settingsStore.landingMs()
        val advance = when {
            !settings.autoDelay -> settings.delayMs
            rtt != null -> SubmitTiming.advanceFor(rtt, landing)
            else -> SubmitTiming.DEFAULT_ADVANCE_MS
        } + serverShift - if (settings.autoDelay && status?.isRefused == true) BLOCK_END_MARGIN_MS else 0
        val target = midnight.minusMillis(advance.toLong())
        samples.takeIf { it.isNotEmpty() }?.let { container.timing.value = linkTiming(it, advance, clock).copy(clockShiftMs = serverShift) }
        DebugLog.add("Випередження: $advance мс (${if (settings.autoDelay) "авто, прихід через $landing мс після півночі, поправка годинника $serverShift мс" else "вручну"})")
        // Людина могла ввійти знову вже після останньої перевірки.
        val credentials = container.settingsStore.current().credentials
        // Всё видимое — заранее: между расчётным моментом и запросом не должно
        // быть ни уведомлений, ни журнала.
        publish(RunPhase.SENDING, "Надсилаю заявку…", target)

        val quota = NightQuota()
        val first = delivered {
            Submitter(container.api, quota = quota).send(credentials, settings.proxy, BACKUP_AFTER_MS) {
                clock.nanosUntil(target)
            }
        }
        if (settings.autoDelay) learnLanding(landing, first, midnight)
        return conclude(first, midnight, target, settings.repeatDaily, quota)
    }

    /**
     * Доводить відповідь до підсумку: повтори, збереження, сповіщення.
     * @return [midnight], якщо чекати далі; null — роботу закінчено.
     */
    private suspend fun conclude(first: ApplyResult, midnight: Instant, target: Instant, repeatDaily: Boolean, quota: NightQuota): Instant? {
        val result = followUp(resendQuickly(first, midnight, target, quota), target, quota)

        // Екран далі показує вже наступне очікування, тому відповідь зберігаємо окремо.
        val retryLater = !result.successful && result.code in RETRY_LATER_CODES
        container.settingsStore.setLastAnswer(LastAnswer(System.currentTimeMillis(), result.message, unexplained = retryLater))
        // Будь-який збій, крім блокування назавжди, завтра може минути.
        if (!result.successful && repeatDaily && !result.banned) {
            val blockedUntil = result.blockedUntil
            if (blockedUntil != null) {
                refusal = AccountStatus(message = "⛔ ${result.message}", blockedUntil = blockedUntil)
                lastObstacle = "Наступну квоту пропускаю. ⛔ ${result.message}"
            }
            val message = (if (blockedUntil != null) "Подам знову, коли мине блокування. " else "Повторю завтра. ") + result.message
            showResult(false, message, result, final = false)
            publish(RunPhase.WAITING, message, target, result.serverTime, retryLater = retryLater)
            return midnight
        }
        val phase = if (result.successful) RunPhase.SUCCESS else RunPhase.ERROR
        publish(phase, result.message, target, result.serverTime, retryLater = retryLater)
        showResult(result.successful, result.message, result)
        return null
    }

    /** Заявка, яка не дійшла, — теж результат: далі вирішують перевірка статусу й повтор. */
    private suspend fun delivered(send: suspend () -> ApplyResult): ApplyResult = try {
        send()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        DebugLog.error(LogTag.API, "заявку не надіслано: ${e.message}")
        ApplyResult(CODE_NOT_SENT, "Мережева помилка", needsStateCheck = true, followUp = FollowUp.AT_ONCE)
    }

    /**
     * Повтор без перевірки статусу, коли причина відома з самої відповіді:
     * квота розходиться за секунди, а перевірка забирає кілька з них.
     */
    private suspend fun resendQuickly(first: ApplyResult, midnight: Instant, target: Instant, quota: NightQuota): ApplyResult {
        var result = first
        var renewed = false
        repeat(QUICK_RESENDS) { index ->
            if (quota.isSpent) return result
            val serverTime = result.serverTime
            // «Ліміт» до півночі за часом Xiaomi — це вчорашня квота: сьогоднішня ось-ось відкриється.
            if (result.code == CODE_LIMIT && serverTime != null && serverTime.isBefore(midnight)) {
                // Час сервера округлено до секунди вниз; далеке відхилення — не привід чекати.
                val left = Duration.between(serverTime, midnight).toMillis() - 1_000
                if (left > MAX_EARLY_MS) return result
                delay(left + index * EARLY_STEP_MS)
            } else if (result.message == XiaomiApi.NEEDS_LOGIN && !renewed) {
                renewed = true
                publish(RunPhase.CHECKING, "Перевіряю стан акаунта…", target)
                if (!container.communitySession.renew()) return result
            } else {
                return result
            }
            DebugLog.add("Заявку не розглянуто: ${result.message}. Одразу надсилаю ще раз")
            publish(RunPhase.SENDING, "Надсилаю заявку…", target)
            val current = container.settingsStore.current()
            result = delivered { Submitter(container.api, quota = quota).resend(current.credentials, current.proxy) }
        }
        return result
    }

    /**
     * Уточнює відповідь за фактичним статусом акаунта. Якщо заявку не розглянуто
     * (скінчилася сесія, стався збій, сервер просить зачекати), а статус каже
     * «можна подавати», надсилає її ще раз — не більше [MAX_RESENDS] разів.
     */
    private suspend fun followUp(first: ApplyResult, target: Instant, quota: NightQuota): ApplyResult {
        var result = first
        var resends = 0
        while (!result.successful) {
            val again = result.followUp != FollowUp.NONE && resends < MAX_RESENDS && !quota.isSpent
            DebugLog.add("Відповідь Xiaomi: ${result.message}. Перевіряю фактичний статус акаунта...")
            publish(RunPhase.CHECKING, "Перевіряю фактичний статус акаунта…", target)
            delay(CONFIRM_DELAY_MS)
            var after = statusAfterSend()
            if (after?.granted != true && again && result.followUp == FollowUp.AFTER_PAUSE) {
                publish(RunPhase.CHECKING, "Відповіді ще немає. За хвилину перевірю знову…", target)
                delay(RESEND_PAUSE_MS)
                after = statusAfterSend()
            }
            if (after == null) return result
            if (after.granted) {
                DebugLog.add("Контрольна перевірка: дозвіл є (джерело ${after.source})")
                return ApplyResult(
                    code = 1,
                    message = "Доступ успішно отримано! (Xiaomi повернула відповідь про ліміт, але доступ активовано)",
                    serverTime = result.serverTime,
                    successful = true,
                )
            }
            DebugLog.add("Контрольна перевірка: дозволу немає (${after.message})")
            if (!again || !after.canApply) {
                // Xiaomi не подтвердил заявку — показываем фактический
                // статус аккаунта, а не своё предположение о причине.
                return if (result.needsStateCheck) result.copy(message = "Xiaomi не підтвердила заявку. ${after.message}") else result
            }
            resends++
            DebugLog.add("Заявку не розглянуто — надсилаю ще раз ($resends/$MAX_RESENDS)")
            publish(RunPhase.SENDING, "Надсилаю заявку…", target)
            // Перевірка могла продовжити сесію, тому дані входу беремо свіжі.
            val current = container.settingsStore.current()
            result = delivered { Submitter(container.api, quota = quota).resend(current.credentials, current.proxy) }
        }
        return result
    }

    /** Xiaomi часто відповідає «ліміт», коли дозвіл уже видано; null — перевірити не вдалося. */
    private suspend fun statusAfterSend(): AccountStatus? = try {
        accountStatus(container.settingsStore.current())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        DebugLog.warn(LogTag.API, "контрольна перевірка не вдалася: ${e.message}")
        null
    }

    private fun finishGranted(status: AccountStatus): Instant? {
        publish(RunPhase.SUCCESS, status.message)
        showResult(true, status.message)
        return null
    }

    /** Завтрашній запас — за сьогоднішнім часом сервера: щодня точніше. */
    private suspend fun learnLanding(landing: Int, result: ApplyResult, midnight: Instant) {
        val serverTime = result.serverTime ?: return
        val early = serverTime.isBefore(midnight)
        val next = SubmitTiming.nextLanding(landing, arrivedEarly = early, quotaFull = result.code == CODE_LIMIT)
        DebugLog.add("Заявка прийшла ${if (early) "ДО півночі" else "після півночі"} за часом Xiaomi; наступний запас $next мс")
        if (next != landing) container.settingsStore.setLandingMs(next)
    }

    /**
     * Чекає на момент за точним годинником. Відлік у сповіщенні веде система,
     * тому будити телефон заради тексту не треба.
     */
    private suspend fun waitUntil(clock: ClockAnchor, moment: Instant, midnight: Instant) {
        while (true) {
            val leftMs = clock.nanosUntil(moment) / 1_000_000
            if (leftMs <= 0) return
            val toMidnightMs = clock.nanosUntil(midnight) / 1_000_000
            if (toMidnightMs <= WakeGuard.AWAKE_MS) stayAwake()
            delay(minOf(leftMs, if (toMidnightMs > WakeGuard.AWAKE_MS) 15_000L else 1_000L))
        }
    }

    /**
     * Статус аккаунта по приоритету источников: сначала unlock-сервер по
     * сохранённому токену (он же называет часы), затем Mi Community.
     */
    private suspend fun accountStatus(settings: UserSettings, attempts: Int = 6): AccountStatus {
        val stored = container.unlockStore.session()
        // Перед запросом обновляем cookies: токен живёт около часа, и с
        // истёкшим сервер отвечает 401.
        val session = if (stored.isValid) {
            container.sessionRefresher.refresh(stored)
        } else {
            stored
        }
        val saved = container.unlockStore.deviceToken()
        // Токен от другого аккаунта даст ответ про чужое устройство.
        val usable = if (saved != null && saved.uid.isNotBlank() && session.isValid &&
            saved.uid != session.userId
        ) {
            DebugLog.add("токен від uid ${saved.uid}, сесія ${session.userId} — беру Mi Community")
            null
        } else {
            saved
        }
        if (session.isValid && usable != null) {
            DebugLog.setAuthDump(AuthDump.forUnlock(session, usable, container.unlockStore.proxy()))
        }
        val checker = AccountStatusChecker.create(container.api, UnlockApi(container.unlockStore.proxy()))
        val status = retryNetwork(attempts) {
            checker.check(settings.credentials, settings.proxy, session, usable)
        }
        container.account.value = status.toCheck()
        if (!status.needsLogin || !container.communitySession.renew()) return status
        val renewed = container.settingsStore.current()
        return retryNetwork(attempts) {
            checker.check(renewed.credentials, renewed.proxy, session, usable)
        }.also { container.account.value = it.toCheck() }
    }

    private suspend fun <T> retryNetwork(attempts: Int, block: suspend () -> T): T {
        var attempt = 0
        var last: Throwable? = null
        while (attempt < attempts) {
            attempt++
            try {
                return block()
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                last = t
                publish(RunPhase.CHECKING, "Мережева спроба $attempt/$attempts…", attempt = attempt)
                delay((attempt * 1_000L).coerceAtMost(5_000L))
            }
        }
        throw last ?: IllegalStateException("Мережева помилка")
    }

    private fun publish(
        phase: RunPhase,
        message: String,
        target: Instant? = snapshot.value.target,
        serverTime: Instant? = snapshot.value.lastServerTime,
        attempt: Int = snapshot.value.attempt,
        retryLater: Boolean = false,
    ) {
        _snapshot.value = ServiceSnapshot(phase, message, target, serverTime, Instant.now(), attempt, retryLater)
        DebugLog.add("Сервіс: ${phase.name} - $message")
        updateForeground(message)
    }

    private fun stopWork(message: String) {
        publish(RunPhase.STOPPED, message)
        stopRequested = true
        runJob?.cancel() ?: scope.launch {
            withContext(NonCancellable) { disarm() }
            notifications.cancel(STATUS_INDICATOR_NOTIFICATION_ID)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun notificationTitle(): String {
        val midnight = plannedFor
        if (_snapshot.value.phase != RunPhase.WAITING || midnight == null) {
            return t("Подання заявки", "Unlock application", "申请解锁资格")
        }
        val time = midnight.atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd.MM HH:mm"))
        return t("Заявка піде $time", "Sending at $time", "将于 $time 提交")
    }

    private fun statusNotification(text: String) = NotificationCompat.Builder(this, STATUS_CHANNEL)
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle(if (statusNotificationsEnabled) notificationTitle() else "MiUnlockApp")
        .setContentText(if (statusNotificationsEnabled) notificationMessage(text) else t("Фонове завдання активне", "Background task is active", "后台任务运行中"))
        .setOnlyAlertOnce(true)
        .setOngoing(true)
        .setCategory(NotificationCompat.CATEGORY_SERVICE)
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setContentIntent(openAppIntent())
        .countdown()
        .apply {
            if (statusNotificationsEnabled) addAction(0, t("Зупинити", "Stop", "停止"), stopIntent())
        }
        .build()

    /** Відлік до півночі малює сама система — навіть коли застосунок спить. */
    private fun NotificationCompat.Builder.countdown() = apply {
        val clock = waitingClock
        val midnight = plannedFor
        if (_snapshot.value.phase == RunPhase.WAITING && clock != null && midnight != null) {
            setWhen(System.currentTimeMillis() + clock.nanosUntil(midnight) / 1_000_000)
            setShowWhen(true)
            setUsesChronometer(true)
            setChronometerCountDown(true)
        }
    }

    private fun updateForeground(text: String) {
        notifications.notify(STATUS_NOTIFICATION_ID, statusNotification(text))
        if (statusNotificationsEnabled && needsVisibleCopy) {
            notifications.notify(STATUS_INDICATOR_NOTIFICATION_ID, statusIndicatorNotification(text))
        } else {
            notifications.cancel(STATUS_INDICATOR_NOTIFICATION_ID)
        }
    }

    /** Стара MIUI ховає постійні сповіщення зі шторки, тому там потрібна звичайна копія. */
    private val needsVisibleCopy: Boolean
        get() = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU &&
            Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)

    private fun statusIndicatorNotification(text: String) = NotificationCompat.Builder(this, STATUS_INDICATOR_CHANNEL)
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle(t("MiUnlockApp — очікування запиту", "MiUnlockApp — waiting to send", "MiUnlockApp — 等待发送申请"))
        .setContentText(notificationMessage(text))
        .setOnlyAlertOnce(true)
        .setSilent(true)
        .setAutoCancel(false)
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        .setContentIntent(openAppIntent())
        .countdown()
        .addAction(0, t("Зупинити", "Stop", "停止"), stopIntent())
        .build()

    /** @param final false — работа продолжается завтра, статусное уведомление не трогаем. */
    private fun showResult(success: Boolean, message: String, result: ApplyResult? = null, final: Boolean = true) {
        resultShown = final
        val server = result?.serverTime?.atZone(ZoneId.of("Asia/Shanghai"))
            ?.format(DateTimeFormatter.ofPattern("HH:mm:ss"))
        val detail = if (server == null) notificationMessage(message) else "${notificationMessage(message)} · ${t("сервер", "server", "服务器时间")}: $server GMT+8"
        val notification = NotificationCompat.Builder(this, RESULT_CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (success) t("Готово — заявку прийнято", "Done — application accepted", "完成 — 申请已通过") else t("Результат заявки", "Application result", "申请结果"))
            .setContentText(detail)
            .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
            .setAutoCancel(true)
            .setContentIntent(openAppIntent())
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        notifications.notify(
            if (final && statusNotificationsEnabled) STATUS_NOTIFICATION_ID else RESULT_NOTIFICATION_ID,
            notification,
        )
        if (vibrationEnabled) {
            getSystemService(Vibrator::class.java)?.vibrate(
                VibrationEffect.createWaveform(longArrayOf(0, 90, 70, 180), -1)
            )
        }
    }

    private fun t(uk: String, en: String, zh: String = en) = pickLang(language, uk, en, zh)

    private fun notificationMessage(message: String): String {
        if (language == "zh") return notificationMessageZh(message)
        if (language != "en") return message
        if (message.contains(". Випередження: ")) {
            val (status, measurement) = message.split(". Випередження: ", limit = 2)
            return buildString {
                append(notificationMessage(status))
                append(". Advance: ")
                append(measurement.replace("середній RTT", "average RTT").replace("мс", "ms"))
            }
        }
        return when {
            message.startsWith("🎉 ДОЗВІЛ Є! Доступ видано до ") ->
                "🎉 PERMISSION GRANTED! Access granted until ${message.removePrefix("🎉 ДОЗВІЛ Є! Доступ видано до ")}"
            message.startsWith("🎉 ДОЗВІЛ Є! Доступ до розблокування видано до ") ->
                "🎉 PERMISSION GRANTED! Unlock access granted until ${message.removePrefix("🎉 ДОЗВІЛ Є! Доступ до розблокування видано до ")}"
            message.startsWith("🎉 ДОЗВІЛ Є! ") ->
                "🎉 PERMISSION GRANTED! ${notificationMessage(message.removePrefix("🎉 ДОЗВІЛ Є! "))}"

            message == "📋 Заявку не подано — можна подавати" ->
                "📋 No application yet — you can apply"

            message == "⛔ Акаунт створено менше 30 днів тому" ->
                "⛔ The account was created less than 30 days ago"
            message.startsWith("⛔ Помилка акаунта. Повторіть після ") ->
                "⛔ Account error. Retry after ${message.removePrefix("⛔ Помилка акаунта. Повторіть після ")}"

            message.startsWith("Доступ до розблокування вже отримано до ") ->
                "Unlock access is already available until ${message.removePrefix("Доступ до розблокування вже отримано до ")}"
            message.startsWith("Помилка акаунта. Повторіть після ") ->
                "Account error. Retry after ${message.removePrefix("Помилка акаунта. Повторіть після ")}"
            message.startsWith("Ліміт заявок вичерпано. Повторіть після ") ->
                "Application limit reached. Retry after ${message.removePrefix("Ліміт заявок вичерпано. Повторіть після ")}"
            message.startsWith("Помилка перевірки: ") ->
                "Check failed: ${message.removePrefix("Помилка перевірки: ")}"
            message.startsWith("Помилка проксі: ") ->
                "Proxy error: ${message.removePrefix("Помилка проксі: ")}"
            message.startsWith("Повторю завтра. ") ->
                "Will retry tomorrow. ${notificationMessage(message.removePrefix("Повторю завтра. "))}"
            message.startsWith("Мережева спроба ") ->
                "Network attempt ${message.removePrefix("Мережева спроба ")}"
            message.startsWith("Помилка: ") ->
                "Error: ${message.removePrefix("Помилка: ")}"

            message == "Телефон зупинив застосунок, і вікно подання пропущено. Чекаю на наступне." ->
                "The phone stopped the app and the window was missed. Waiting for the next one."
            message == "Підготовка…" -> "Preparing…"
            message == "Готово до запуску" -> "Ready to start"
            message == "Перевіряю стан акаунта…" -> "Checking account status…"
            message == "Перевіряю фактичний статус акаунта…" -> "Checking actual account status…"
            message == "Чекаю на вікно подання" -> "Waiting for submission window"
            message == "Прогріваю з’єднання…" -> "Warming up connection…"
            message == "Надсилаю заявку…" -> "Submitting application…"
            message == "Зупинено" -> "Stopped"
            message == "Зупинено користувачем" -> "Stopped by user"
            message == "Мережева помилка" -> "Network error"
            message == "Дані збережено локально" -> "Data saved locally"
            message == "Спочатку вкажіть serviceToken і deviceId" -> "Enter serviceToken and deviceId first"
            message == "Спочатку вкажіть дані акаунта" -> "Enter account details first"
            message == "Можна подати заявку" -> "You can submit an application"
            message == "Акаунт створено менше 30 днів тому" -> "The account was created less than 30 days ago"
            message == "Заявку успішно подано" -> "Application submitted successfully"
            message == "Доступ успішно отримано! (Xiaomi повернула відповідь про ліміт, але доступ активовано)" -> "Access granted! (Xiaomi returned quota error, but access is active)"
            message == "Xiaomi не підтвердила заявку явно. Перевіряю статус акаунта…" -> "Xiaomi did not confirm the application explicitly. Checking account status…"
            message.startsWith("Xiaomi не підтвердила заявку. Статус акаунта: ") ->
                "Xiaomi did not confirm the application. Account status: " +
                    message.removePrefix("Xiaomi не підтвердила заявку. Статус акаунта: ")
            message.startsWith("Xiaomi не назвала результат (") ->
                "Xiaomi did not report a result (${message.removePrefix("Xiaomi не назвала результат (").substringBefore(")")}). Checking account status…"
            message.startsWith("Xiaomi повернула незнайомий статус (") ->
                "Xiaomi returned an unknown status (${message.removePrefix("Xiaomi повернула незнайомий статус (").substringBefore(")")}). Check the application in Mi Community"
            message == "Порожня відповідь сервера" -> "Empty server response"
            message == "Невідома відповідь Xiaomi" -> "Unknown Xiaomi response"
            else -> localizedMessage(message, "en")
        }
    }

    private fun notificationMessageZh(message: String): String {
        if (message.contains(". Випередження: ")) {
            val (status, measurement) = message.split(". Випередження: ", limit = 2)
            return buildString {
                append(notificationMessageZh(status))
                append("。提前量：")
                append(measurement.replace("середній RTT", "平均 RTT").replace("мс", "ms"))
            }
        }
        return when {
            message.startsWith("⏳ Дозвіл є, залишилося ") ->
                "⏳ 已获解锁资格，还需等待 ${message.removePrefix("⏳ Дозвіл є, залишилося ").replace(" год", " 小时")}"
            message == "🎉 ДОЗВІЛ Є — можна розблокувати" ->
                "🎉 已获解锁资格 — 可以开始解锁"
            message.startsWith("🎉 ДОЗВІЛ Є! Доступ видано до ") ->
                "🎉 已获解锁资格！有效期至 ${message.removePrefix("🎉 ДОЗВІЛ Є! Доступ видано до ")}"
            message.startsWith("🎉 ДОЗВІЛ Є! Доступ до розблокування видано до ") ->
                "🎉 已获解锁资格！解锁权限有效期至 ${message.removePrefix("🎉 ДОЗВІЛ Є! Доступ до розблокування видано до ")}"
            message.startsWith("🎉 ДОЗВІЛ Є! ") ->
                "🎉 已获解锁资格！${notificationMessageZh(message.removePrefix("🎉 ДОЗВІЛ Є! "))}"

            message == "📋 Заявку не подано — можна подавати" ->
                "📋 尚未提交申请 — 可以申请"

            message == "⛔ Акаунт створено менше 30 днів тому" ->
                "⛔ 账号注册时间不足 30 天"
            message.startsWith("⛔ Помилка акаунта. Повторіть після ") ->
                "⛔ 账号受限，请在 ${message.removePrefix("⛔ Помилка акаунта. Повторіть після ")} 后重试"

            message.startsWith("Доступ до розблокування вже отримано до ") ->
                "已获得解锁资格，有效期至 ${message.removePrefix("Доступ до розблокування вже отримано до ")}"
            message.startsWith("Помилка акаунта. Повторіть після ") ->
                "账号受限，请在 ${message.removePrefix("Помилка акаунта. Повторіть після ")} 后重试"
            message.startsWith("Ліміт заявок вичерпано. Повторіть після ") ->
                "今日申请名额已满，请在 ${message.removePrefix("Ліміт заявок вичерпано. Повторіть після ")} 后重试"
            message.startsWith("Помилка перевірки: ") ->
                "检查失败：${message.removePrefix("Помилка перевірки: ")}"
            message.startsWith("Помилка проксі: ") ->
                "代理错误：${message.removePrefix("Помилка проксі: ")}"
            message.startsWith("Повторю завтра. ") ->
                "明天将再次尝试。${notificationMessageZh(message.removePrefix("Повторю завтра. "))}"
            message.startsWith("Мережева спроба ") ->
                "网络重试 ${message.removePrefix("Мережева спроба ")}"
            message.startsWith("Помилка: ") ->
                "错误：${message.removePrefix("Помилка: ")}"

            message == "Телефон зупинив застосунок, і вікно подання пропущено. Чекаю на наступне." ->
                "手机中止了应用，已错过提交窗口，正在等待下一次。"
            message == "Підготовка…" -> "准备中…"
            message == "Готово до запуску" -> "准备就绪"
            message == "Перевіряю стан акаунта…" -> "正在检查账号状态…"
            message == "Перевіряю фактичний статус акаунта…" -> "正在复查实际账号状态…"
            message == "Чекаю на вікно подання" -> "正在等待申请窗口"
            message == "Прогріваю з’єднання…" -> "正在预热连接…"
            message == "Надсилаю заявку…" -> "正在提交申请…"
            message == "Зупинено" -> "已停止"
            message == "Зупинено користувачем" -> "用户已停止"
            message == "Мережева помилка" -> "网络错误"
            message == "Дані збережено локально" -> "数据已保存在本地"
            message == "Спочатку вкажіть serviceToken і deviceId" -> "请先填写 serviceToken 和 deviceId"
            message == "Спочатку вкажіть дані акаунта" -> "请先登录小米账号"
            message == "Можна подати заявку" -> "可以提交申请"
            message == "Акаунт створено менше 30 днів тому" -> "账号注册时间不足 30 天"
            message == "Заявку успішно подано" -> "解锁申请提交成功"
            message == "Доступ успішно отримано! (Xiaomi повернула відповідь про ліміт, але доступ активовано)" -> "已成功获得解锁资格！（小米返回名额提示，但权限已激活）"
            message == "Xiaomi не підтвердила заявку явно. Перевіряю статус акаунта…" -> "小米未明确确认申请，正在检查账号状态…"
            message.startsWith("Xiaomi не підтвердила заявку. Статус акаунта: ") ->
                "小米未确认申请。账号状态：" +
                    notificationMessageZh(message.removePrefix("Xiaomi не підтвердила заявку. Статус акаунта: "))
            message.startsWith("Xiaomi не підтвердила заявку. ") ->
                "小米未确认申请。" +
                    notificationMessageZh(message.removePrefix("Xiaomi не підтвердила заявку. "))
            message.startsWith("Xiaomi не назвала результат (") ->
                "小米未返回明确结果（${message.removePrefix("Xiaomi не назвала результат (").substringBefore(")")}），正在复查账号状态…"
            message.startsWith("Xiaomi повернула незнайомий статус (") ->
                "小米返回未知状态（${message.removePrefix("Xiaomi повернула незнайомий статус (").substringBefore(")")}），请在小米社区查看申请结果"
            message == "Порожня відповідь сервера" -> "服务器返回空响应"
            message == "Невідома відповідь Xiaomi" -> "未知的小米服务器响应"
            else -> localizedMessage(message, "zh")
        }
    }

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun stopIntent(): PendingIntent = PendingIntent.getService(
        this,
        1,
        Intent(this, UnlockService::class.java).setAction(ACTION_STOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** Не дає заснути процесору та Wi-Fi до кінця подачі. */
    @Synchronized
    private fun stayAwake() {
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MiUnlock::Scheduler")
                .apply { setReferenceCounted(false) }
        }
        if (wifiLock == null) {
            @Suppress("DEPRECATION") // LOW_LATENCY діє лише з увімкненим екраном
            wifiLock = applicationContext.getSystemService(WifiManager::class.java)
                ?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "MiUnlock::Wifi")
                ?.apply { setReferenceCounted(false) }
        }
        // Без межі: коли точного будильника немає, це єдине, що тримає очікування.
        @Suppress("WakelockTimeout")
        wakeLock?.takeIf { !it.isHeld }?.acquire()
        wifiLock?.takeIf { !it.isHeld }?.acquire()
    }

    @Synchronized
    private fun letSleep() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wifiLock?.takeIf { it.isHeld }?.release()
    }

    override fun onDestroy() {
        runJob?.cancel()
        letSleep()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val STATUS_CHANNEL = "unlock_status_v3"
        const val STATUS_INDICATOR_CHANNEL = "unlock_status_indicator_v1"
        const val RESULT_CHANNEL = "unlock_result"
        const val ACTION_START = "com.miunlock.app.START"
        const val ACTION_CHECK = "com.miunlock.app.CHECK"
        const val ACTION_STOP = "com.miunlock.app.STOP"
        const val ACTION_WAKE = "com.miunlock.app.RESUME"
        const val EXTRA_INTERRUPTED = "interrupted"
        private const val STATUS_NOTIFICATION_ID = 6900
        private const val STATUS_INDICATOR_NOTIFICATION_ID = 6902
        private const val RESULT_NOTIFICATION_ID = 6901

        /** Ответы Xiaomi «повторите позже»: не отказ, разрешение могло быть выдано. */
        private val RETRY_LATER_CODES = setOf(CODE_LIMIT)

        /** Заявка не ушла из-за сети; ответов с таким кодом у Xiaomi нет. */
        private const val CODE_NOT_SENT = -2

        /** Денну квоту вичерпано. */
        private const val CODE_LIMIT = 3
        private const val MAX_RESENDS = 3
        private const val QUICK_RESENDS = 3
        private const val EARLY_STEP_MS = 300L
        private const val MAX_EARLY_MS = 5_000L

        /** Скільки після півночі ще варто подавати заявку, якщо телефон її проспав. */
        private const val LATE_WINDOW_MS = 10 * 60_000L
        private const val CONFIRM_DELAY_MS = 1_500L
        private const val RESEND_PAUSE_MS = 61_000L

        /** Коли після подачі ще раз спитати про дозвіл. Лише читання: заявок не додається. */
        private val LATE_CHECKS = listOf(Duration.ofMinutes(10), Duration.ofHours(2))

        private const val NANOS_IN_SECOND = 1_000_000_000L
        private const val RECHECK_SECONDS = 300L
        private const val RESYNC_SECONDS = 60L

        /** За скільки до півночі міряємо затримку: щохвилини, доки не почнеться підготовка. */
        private val LIVE_SECONDS = listOf(240L, 180L, 120L)
        private const val LIVE_SAMPLES = 3
        private const val RENEW_TIMEOUT_MS = 60_000L
        private const val RESYNC_TIMEOUT_MS = 20_000L
        private const val SERVER_CLOCK_SECONDS = 38L
        private const val SERVER_CLOCK_TIMEOUT_MS = 25_000L

        /** Опівночі сервер відповідав і за 2,4 с: раніше друга заявка лише дублювала б живу першу. */
        private const val BACKUP_AFTER_MS = 6_000

        /** Блокування скінчилося саме цієї півночі: прийти зарано гірше, ніж трохи запізнитися. */
        private const val BLOCK_END_MARGIN_MS = 200
        private const val WAITING_MESSAGE = "Чекаю на вікно подання"
        private const val WARM_SECONDS = 9L

        /** Пізніше заміру не починаємо: на повільній мережі він тривав би до самої підготовки. */
        private const val FIX_SECONDS = 20L
        private const val AWAKE_SLACK_MS = 30_000L
        private const val HURRY_CHECK_MS = 20_000L
        private const val FULL_CHECK_MS = 180_000L

        private val _snapshot = MutableStateFlow(ServiceSnapshot())
        val snapshot = _snapshot.asStateFlow()

        fun start(context: Context) {
            val intent = Intent(context, UnlockService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        /**
         * Продовжити заплановану подачу після сну, перезапуску чи смерті процесу.
         * @param interrupted false — причина звичайна: перезавантаження або оновлення.
         */
        fun wake(context: Context, interrupted: Boolean = true) {
            val intent = Intent(context, UnlockService::class.java).setAction(ACTION_WAKE)
                .putExtra(EXTRA_INTERRUPTED, interrupted)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, UnlockService::class.java).setAction(ACTION_STOP))
        }

        fun check(context: Context) {
            val intent = Intent(context, UnlockService::class.java).setAction(ACTION_CHECK)
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
