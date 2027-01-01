package com.miunlock.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.miunlock.app.auth.MiLoginActivity
import com.miunlock.app.data.readNetwork
import com.miunlock.app.data.readPower
import com.miunlock.app.domain.AppIntent
import com.miunlock.app.domain.AppState
import com.miunlock.app.domain.applyPlan
import com.miunlock.app.domain.ProxySettings
import com.miunlock.app.domain.LastAnswer
import com.miunlock.app.domain.NetworkConditions
import com.miunlock.app.domain.PowerState
import com.miunlock.app.domain.ReadinessFacts
import com.miunlock.app.domain.RunPhase
import com.miunlock.app.domain.SubmitTiming
import com.miunlock.app.ui.theme.AppIcons
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** Годинник екрана; підміняється в тестах, щоб знімки були сталими. */
val LocalNow = staticCompositionLocalOf<() -> Instant> { Instant::now }

@Composable
fun ApplyScreen(
    state: AppState,
    dispatch: (AppIntent) -> Unit,
    onBack: () -> Unit,
    onConsole: () -> Unit,
    onSettings: () -> Unit,
    backgroundReady: Boolean = rememberBackgroundAccess().isReady,
    conditions: NetworkConditions = rememberNetworkConditions(state.settings.proxy, state.settings.wantsMobile),
    power: PowerState = rememberPower(),
    phone: PhoneFacts = rememberPhoneFacts(),
) {
    val context = LocalContext.current
    val language = LocalLanguage.current
    val snackbar = remember { SnackbarHostState() }
    val running = state.snapshot.phase.isRunning
    val signedIn = state.settings.credentials.isValid
    val facts = readiness(state, conditions, power, backgroundReady, phone)

    // Дозвіл просимо тоді, коли він потрібен — під час запуску. Відмова подачі
    // не скасовує: служба працює й без видимого сповіщення.
    val startAfterPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { dispatch(AppIntent.Start) }
    val start = {
        val needsNotifications = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        val missing = listOfNotNull(
            Manifest.permission.POST_NOTIFICATIONS.takeIf { needsNotifications },
            Manifest.permission.ACCESS_LOCAL_NETWORK.takeIf { conditions.proxyBlocked },
        )
        if (missing.isEmpty()) dispatch(AppIntent.Start) else startAfterPermission.launch(missing.toTypedArray())
    }
    val signIn = {
        context.startActivity(Intent(context, MiLoginActivity::class.java).putExtra("language", language))
    }

    LaunchedEffect(state.snackbar) {
        state.snackbar?.let {
            snackbar.showSnackbar(localizedMessage(it, language))
            dispatch(AppIntent.DismissMessage)
        }
    }

    AppScaffold(
        title = tr("Подання заявки", "Unlock application", "申请解锁资格"),
        onBack = onBack,
        actions = {
            IconButton(onClick = onConsole) { Icon(AppIcons.Log, tr("Журнал", "Log", "日志")) }
            IconButton(onClick = onSettings) { Icon(AppIcons.Settings, tr("Налаштування", "Settings", "设置")) }
        },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomActions = {
            when {
                running -> Button(
                    onClick = { dispatch(AppIntent.Stop) },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ),
                ) { Text(tr("Зупинити", "Stop", "停止")) }

                !signedIn -> PrimaryButton(
                    tr("Увійти в Mi Account", "Sign in to Mi Account", "登录小米账号"),
                    onClick = signIn,
                    modifier = Modifier.weight(1f),
                )

                else -> {
                    SecondaryButton(
                        onClick = { dispatch(AppIntent.CheckNow) },
                        enabled = !state.isBusy,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) {
                        Text(if (state.isBusy) tr("Перевіряю…", "Checking…", "检查中…") else tr("Перевірити", "Check", "检查"))
                    }
                    PrimaryButton(
                        tr("Запустити", "Start", "启动"),
                        onClick = start,
                        enabled = !state.isBusy,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        },
    ) {
        item { ApplyStatus(state) }
        if (state.snapshot.phase == RunPhase.SUCCESS) item { NextStepsCard() }
        if (signedIn && state.snapshot.phase != RunPhase.SUCCESS) {
            item { PlanCard(applyPlan(state.account, state.settings.accountRegion, LocalNow.current()), running, facts.obstacles(LocalNow.current())) }
            item { ReadinessCard(facts, LocalNow.current(), running, onSettings) }
        }
        state.settings.lastAnswer?.takeIf { state.snapshot.phase !in ANSWER_IN_STATUS }?.let { item { LastAnswerCard(it) } }
        if (state.snapshot.phase != RunPhase.SUCCESS && (ACCOUNT_ERROR in state.snapshot.message || ACCOUNT_ERROR in state.settings.lastAnswer?.message.orEmpty())) {
            item { AccountErrorCard() }
        }
        item { QuotaCard() }
        if (signedIn) item { AccountCard(state.hasDeviceToken, canChange = !running || state.snapshot.phase == RunPhase.WAITING, onLogin = signIn) }
        if (signedIn && state.snapshot.phase != RunPhase.SUCCESS) item { TimingCard(state, facts, dispatch) }
        item {
            ExpandableCard(tr("Якщо відповідь — «спробуйте завтра»", "If the answer is “try tomorrow”", "如果提示“请明天再试”")) {
                RetryLaterText()
            }
        }
    }

    // Нова така відповідь — привід нагадати знову, навіть якщо вікно вже закривали.
    // Зі щоденним повтором служба вже чекає далі, тож дивимося й на збережену відповідь.
    val answer = state.settings.lastAnswer
    var dismissed by rememberSaveable(state.snapshot.retryLater, answer?.atMs) { mutableStateOf(false) }
    val unexplained = (state.snapshot.retryLater && !running) || answer?.unexplained == true
    if (unexplained && state.snapshot.phase != RunPhase.SUCCESS && !state.settings.hideRetryLaterHint && !dismissed) {
        HintDialog(
            title = tr("Це ще не відмова", "This is not a rejection yet", "这并不代表申请失败"),
            onClose = { dontShowAgain ->
                if (dontShowAgain) dispatch(AppIntent.SetHideRetryLaterHint(true))
                dispatch(AppIntent.AnswerExplained)
                dismissed = true
            },
        ) { RetryLaterText() }
    }
}

/** Мережа на цю мить; перечитується, доки екран відкрито. */
@Composable
private fun rememberNetworkConditions(proxy: ProxySettings, mobile: Boolean): NetworkConditions {
    val context = LocalContext.current
    return rememberReading(proxy to mobile) { readNetwork(context, proxy, mobile) }
}

@Composable
private fun rememberPower(): PowerState {
    val context = LocalContext.current
    return rememberReading(Unit) { readPower(context) }
}

/** Системного сповіщення про кожну з цих змін немає, тож питаємо самі, але лише на видимому екрані. */
@Composable
private fun <T> rememberReading(key: Any, read: () -> T): T {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val reading by produceState(remember(key) { read() }, key, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = read()
                delay(3_000)
            }
        }
    }
    return reading
}

/** Дозвіл ще треба застосувати до телефона, і тут легко згаяти відлік. */
@Composable
private fun NextStepsCard() {
    SectionCard(tr("Що далі", "What’s next", "下一步"), icon = AppIcons.Next) {
        Steps(
            listOf(
                tr(
                    "На телефоні вставте SIM-картку, увімкніть мобільний інтернет, вимкніть Wi-Fi і VPN.",
                    "On the phone, insert a SIM, turn on mobile data, and turn off Wi-Fi and VPN.",
                    "在手机上插入 SIM 卡，开启移动数据，关闭 Wi-Fi 和 VPN。",
                ),
                tr(
                    "Відкрийте Налаштування → Додаткові налаштування → Для розробників → Статус розблокування Mi і додайте цей самий акаунт. Один раз.",
                    "Open Settings → Additional settings → Developer options → Mi Unlock status and add this same account. Once.",
                    "打开“设置 → 更多设置 → 开发者选项 → 设备解锁状态”，绑定同一账号，仅一次。",
                ),
                tr(
                    "Якщо акаунт не додається, зачекайте до двох днів: дозвіл інколи з’являється із запізненням.",
                    "If the account is not added, wait up to two days: the permission sometimes arrives late.",
                    "如无法绑定，请等待最多两天，资格有时会延迟生效。",
                ),
                tr(
                    "Дочекайтеся кінця відліку, не виходячи з акаунта, і розблокуйте телефон до дати, вказаної вище. Розблокування стирає всі дані.",
                    "Wait out the countdown without signing out, then unlock before the date above. Unlocking erases all data.",
                    "等待倒计时结束，期间不要退出账号，并在上方日期前解锁。解锁会清除所有数据。",
                ),
            ),
        )
        DeveloperOptionsButton()
    }
}

/** Поточний стан подання; показується також на головному екрані. */
@Composable
fun ApplyStatus(state: AppState) {
    val snapshot = state.snapshot
    val needsSignIn = !state.settings.credentials.isValid && snapshot.phase == RunPhase.IDLE
    val tone = when {
        needsSignIn -> Tone.NEUTRAL
        // Чекати можна добу: годинник замість безкінечного індикатора завантаження.
        snapshot.phase == RunPhase.WAITING -> Tone.WAITING
        snapshot.phase.isRunning -> Tone.ACTIVE
        snapshot.phase == RunPhase.SUCCESS -> Tone.SUCCESS
        snapshot.phase == RunPhase.ERROR -> if (snapshot.retryLater) Tone.WARNING else Tone.ERROR
        else -> Tone.NEUTRAL
    }
    StatusBanner(
        tone,
        if (needsSignIn) tr("Потрібен вхід", "Sign-in required", "需要登录") else phaseTitle(snapshot.phase),
    ) {
        Text(
            if (needsSignIn) {
                tr(
                    "Увійдіть, щоб перевірити акаунт і подати заявку.",
                    "Sign in to check the account and apply.",
                    "请登录以检查账号并提交申请。",
                )
            } else if (snapshot.phase == RunPhase.IDLE) {
                tr(
                    "Запустіть заздалегідь: застосунок сам дочекається квоти й надішле заявку.",
                    "Start in advance: the app waits for the quota and sends the application itself.",
                    "请提前启动：应用会自动等待名额开放并提交申请。",
                )
            } else if (snapshot.phase == RunPhase.WAITING && snapshot.message == WAITING_MESSAGE) {
                tr(
                    "Екран можна заблокувати: заявка піде сама. Не змахуйте застосунок зі списку останніх.",
                    "You can lock the screen: the application is sent automatically. Do not swipe the app away from recents.",
                    "可以锁屏，申请会自动提交。请勿从最近任务中划掉本应用。",
                )
            } else {
                localizedMessage(snapshot.message, LocalLanguage.current)
            },
            style = MaterialTheme.typography.bodyMedium,
        )
        snapshot.target?.takeIf { snapshot.phase != RunPhase.STOPPED }?.let {
            Text(
                tr("Надсилання: ", "Sending at: ", "发送时间：") + it.atZone(ZoneId.systemDefault()).format(if (snapshot.phase == RunPhase.WAITING) WAITING_FORMAT else TARGET_FORMAT),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/** Чим скінчилася попередня заявка: під час очікування наступної квоти цього більше ніде не видно. */
@Composable
private fun LastAnswerCard(answer: LastAnswer) {
    SectionCard(tr("Остання відповідь Xiaomi", "Last answer from Xiaomi", "小米最近一次答复"), icon = AppIcons.Answer) {
        Text(localizedMessage(answer.message, LocalLanguage.current), style = MaterialTheme.typography.bodyMedium)
        Text(
            Instant.ofEpochMilli(answer.atMs).atZone(ZoneId.systemDefault()).format(WAITING_FORMAT),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Причину Xiaomi не називає, тож пишемо лише відоме й хто це каже. */
@Composable
private fun AccountErrorCard() {
    ExpandableCard(tr("Що означає «помилка акаунта»", "What “account error” means", "“账号错误”的含义")) {
        BodyText(
            tr(
                "Xiaomi на кілька днів призупинила заявки з цього акаунта. Причину вона не називає.",
                "Xiaomi has paused applications from this account for several days. It does not name the reason.",
                "小米已暂停该账号的申请数天，且不说明原因。",
            ),
        )
        BodyText(
            tr(
                "У Xiaomi Community пишуть, що так буває, коли акаунт активний на справжньому телефоні менше 30 днів, або через збій сервера. " +
                    "Користувачі також згадують багато заявок поспіль і регіон акаунта Китай чи Індія.",
                "Xiaomi Community says it happens when the account has been active on a real phone for less than 30 days, or after a server failure. " +
                    "Users also mention many applications in a row and an account region of China or India.",
                "小米社区称，账号在真实手机上活跃不足 30 天或服务器故障时会出现此提示。也有用户提到连续多次申请，或账号地区为中国、印度。",
            ),
        )
        BodyText(
            tr(
                "До вказаної дати не подавайте заявок, зокрема з Mi Community. Не виходьте з цього акаунта на телефоні.",
                "Do not apply before the date shown, including from Mi Community. Stay signed in to this account on the phone.",
                "在所示日期之前请勿再申请（包括通过小米社区）。请在手机上保持登录该账号。",
            ),
        )
    }
}

/** Місцевий і пекінський час поруч: квоту відкриває другий, а живемо за першим. */
@Composable
private fun DualClock(now: Instant) {
    Row(Modifier.fillMaxWidth()) {
        ClockColumn(tr("Місцевий час", "Local time", "本地时间"), now.atZone(ZoneId.systemDefault()), Modifier.weight(1f))
        ClockColumn(tr("Пекін (GMT+8)", "Beijing (GMT+8)", "北京（GMT+8）"), now.atZone(SubmitTiming.BEIJING), Modifier.weight(1f))
    }
}

@Composable
private fun ClockColumn(title: String, time: ZonedDateTime, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        Text(time.format(CLOCK_FORMAT), style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"))
        Text(time.format(DAY_FORMAT), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Скільки лишилося до нової квоти й котра це година за місцевим часом. */
@Composable
private fun QuotaCard() {
    val clock = LocalNow.current
    val now by produceState(clock()) {
        while (true) {
            value = clock()
            delay(1_000L - value.toEpochMilli() % 1_000)
        }
    }
    val midnight = SubmitTiming.nextMidnight(now)
    val left = Duration.between(now, midnight).seconds
    SectionCard(tr("Наступна квота", "Next quota", "下一轮名额"), icon = AppIcons.Quota) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                "%02d:%02d:%02d".format(Locale.ROOT, left / 3600, left / 60 % 60, left % 60),
                // Цифри однакової ширини: рядок не «дихає» щосекунди.
                style = MaterialTheme.typography.displaySmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.primary,
            )
            val local = midnight.atZone(ZoneId.systemDefault()).format(TIME_FORMAT)
            Text(
                tr(
                    "Відкриється о $local за вашим часом\n(00:00 за Пекіном)",
                    "Opens at $local your time\n(00:00 in Beijing)",
                    "本地时间 $local 开放\n（北京时间 00:00）",
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        DualClock(now)
    }
}

@Composable
private fun AccountCard(hasDeviceToken: Boolean, canChange: Boolean, onLogin: () -> Unit) {
    SectionCard(tr("Акаунт підключено", "Account connected", "账号已连接"), icon = AppIcons.Account, trailing = {
        if (canChange) TextButton(onClick = onLogin) { Text(tr("Змінити", "Change", "更换")) }
    }) {
        BodyText(
            if (hasDeviceToken) {
                tr(
                    "Залишок очікування зчитується за збереженим токеном телефона — підключати його знову не потрібно.",
                    "The remaining waiting time is read from the saved device token — no need to reconnect the phone.",
                    "剩余等待时间可通过已保存的设备令牌读取，无需重新连接手机。",
                )
            } else {
                tr(
                    "Щоб бачити, скільки годин лишилося чекати, один раз підключіть телефон у режимі розблокування.",
                    "To see how many hours are left to wait, connect the phone once in the unlock mode.",
                    "如需查看剩余等待时间，请在解锁模式下连接一次手机。",
                )
            },
        )
    }
}

@Composable
private fun TimingCard(state: AppState, facts: ReadinessFacts, dispatch: (AppIntent) -> Unit) {
    val settings = state.settings
    val running = state.snapshot.phase.isRunning
    SectionCard(tr("Момент надсилання", "Send timing", "发送时机"), icon = AppIcons.Timing, trailing = {
        // Перед самою північчю службі не заважаємо: вона вже міряє сама.
        val left = state.snapshot.target?.let { Duration.between(LocalNow.current(), it) }
        if (state.snapshot.phase == RunPhase.WAITING && left != null && left > QUIET_BEFORE) {
            TextButton(onClick = { dispatch(AppIntent.CheckNow) }, enabled = !state.isBusy) {
                Text(tr("Оновити", "Refresh", "刷新"))
            }
        }
    }) {
        LiveDelay(facts, settings.delayMs.takeIf { !settings.autoDelay })
        // Під час очікування спосіб уже вибрано.
        if (running) {
            BodyText(
                tr(
                    "За 4, 3 і 2 хвилини до півночі затримка вимірюється знову, а за пів хвилини фіксується. Перед самим надсиланням замірів немає.",
                    "The delay is measured again 4, 3 and 2 minutes before midnight and fixed half a minute before. Nothing is measured right before sending.",
                    "零点前 4、3、2 分钟会重新测量延迟，零点前约半分钟确定最终值，发送前不再测量。",
                ),
            )
            return@SectionCard
        }
        SwitchRow(
            title = tr("Розраховувати автоматично", "Calculate automatically", "自动计算"),
            supporting = tr(
                "Затримка до Xiaomi вимірюється в останні хвилини перед північчю.",
                "The delay to Xiaomi is measured in the last minutes before midnight.",
                "在零点前的最后几分钟测量到小米服务器的延迟。",
            ),
            checked = settings.autoDelay,
            onChange = { dispatch(if (it) AppIntent.EnableAutoDelay else AppIntent.SetDelay(settings.delayMs)) },
        )
        if (!settings.autoDelay) {
            // Під час перетягування значення живе тут, у сховище йде підсумок.
            var dragged by remember(settings.delayMs) { mutableStateOf(settings.delayMs.toFloat()) }
            Text(
                tr("Випередження: ", "Advance: ", "提前量：") + "${dragged.roundToInt()} " + tr("мс", "ms", "毫秒"),
                style = MaterialTheme.typography.bodyLarge,
            )
            Slider(
                value = dragged,
                onValueChange = { dragged = (it / DELAY_STEP).roundToInt() * DELAY_STEP },
                onValueChangeFinished = { dispatch(AppIntent.SetDelay(dragged.roundToInt())) },
                valueRange = 0f..SubmitTiming.MAX_ADVANCE_MS.toFloat(),
            )
        }
    }
}

@Composable
private fun RetryLaterText() {
    BodyText(
        tr(
            "Сервери Xiaomi інколи відповідають помилкою, хоча дозвіл насправді вже видано.",
            "Xiaomi servers sometimes answer with an error even though the permission has been granted.",
            "小米服务器有时会在实际已授予资格的情况下返回错误。",
        ),
    )
    BodyText(
        tr(
            "Щоб перевірити, на телефоні відкрийте Налаштування → Додаткові налаштування → Для розробників → " +
                "Статус розблокування Mi → «Додати акаунт і пристрій». Якщо акаунт прив’язався, дозвіл є.",
            "To check, on the phone open Settings → Additional settings → Developer options → " +
                "Mi Unlock status → “Add account and device”. If the account binds, you have the permission.",
            "确认方法：在手机上打开“设置 → 更多设置 → 开发者选项 → 设备解锁状态”，点击“绑定账号和设备”。绑定成功即表示已获得资格。",
        ),
    )
    BodyText(
        tr(
            "Прив’язуйте лише один раз: повторна прив’язка починає відлік заново.",
            "Bind only once: binding again restarts the countdown.",
            "请仅绑定一次：重复绑定会重新开始倒计时。",
        ),
    )
    DeveloperOptionsButton()
}

/** Підказка з прапорцем «більше не показувати». */
@Composable
fun HintDialog(title: String, onClose: (dontShowAgain: Boolean) -> Unit, content: @Composable () -> Unit) {
    var dontShowAgain by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { onClose(false) },
        title = { Text(title) },
        text = {
            // Прапорець поза прокруткою: довгий текст не повинен його ховати.
            Column {
                DialogBody(Modifier.weight(1f, fill = false), content)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .toggleable(dontShowAgain, role = Role.Checkbox) { dontShowAgain = it }
                        .heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = dontShowAgain, onCheckedChange = null)
                    BodyText(tr("  Більше не показувати", "  Do not show again", "  不再显示"))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onClose(dontShowAgain) }) { Text(tr("Зрозуміло", "Got it", "知道了")) }
        },
    )
}

@Composable
private fun phaseTitle(phase: RunPhase) = when (phase) {
    RunPhase.IDLE -> tr("Готово до запуску", "Ready", "就绪")
    RunPhase.CHECKING -> tr("Перевірка", "Checking", "正在检查")
    RunPhase.WAITING -> tr("Очікування квоти", "Waiting for the quota", "等待名额开放")
    RunPhase.WARMING -> tr("Фінальна підготовка", "Final preparation", "连接预热")
    RunPhase.SENDING -> tr("Надсилання", "Sending", "正在提交")
    RunPhase.SUCCESS -> tr("Успішно", "Success", "成功")
    RunPhase.ERROR -> tr("Потрібна увага", "Needs attention", "需要留意")
    RunPhase.STOPPED -> tr("Зупинено", "Stopped", "已停止")
}

private const val DELAY_STEP = 10f

/** Останні хвилини перед північчю належать службі. */
private val QUIET_BEFORE: Duration = Duration.ofMinutes(10)
private const val ACCOUNT_ERROR = "Помилка акаунта"

/** Звичайне очікування; інший текст (наприклад, «Повторю завтра») показуємо як є. */
private const val WAITING_MESSAGE = "Чекаю на вікно подання"
private val WAITING_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM, HH:mm")

/** Ці стани вже показують відповідь у верхній картці. */
private val ANSWER_IN_STATUS = setOf(RunPhase.SUCCESS, RunPhase.ERROR)
private val CLOCK_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
private val DAY_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM")
private val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private val TARGET_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM HH:mm:ss.SSS")
