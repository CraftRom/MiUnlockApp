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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import com.miunlock.app.auth.MiLoginActivity
import com.miunlock.app.domain.AppIntent
import com.miunlock.app.domain.AppState
import com.miunlock.app.domain.RunPhase
import com.miunlock.app.domain.SubmitTiming
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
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
) {
    val context = LocalContext.current
    val language = LocalLanguage.current
    val snackbar = remember { SnackbarHostState() }
    val running = state.snapshot.phase.isRunning
    val signedIn = state.settings.credentials.isValid

    // Дозвіл просимо тоді, коли він потрібен — під час запуску. Відмова подачі
    // не скасовує: служба працює й без видимого сповіщення.
    val startAfterPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { dispatch(AppIntent.Start) }
    val start = {
        val needsPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        if (needsPermission) {
            startAfterPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            dispatch(AppIntent.Start)
        }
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
            IconButton(onClick = onConsole) { Icon(Icons.AutoMirrored.Filled.List, tr("Журнал", "Log", "日志")) }
            IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, tr("Налаштування", "Settings", "设置")) }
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
                    OutlinedButton(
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
        if (signedIn && !backgroundReady) item { BackgroundWarning(onSettings) }
        item { QuotaCard() }
        if (signedIn) item { AccountCard(state.hasDeviceToken, enabled = !running, onLogin = signIn) }
        item { TimingCard(state, dispatch, enabled = !running) }
        item {
            ExpandableCard(tr("Якщо відповідь — «спробуйте завтра»", "If the answer is “try tomorrow”", "如果提示“请明天再试”")) {
                RetryLaterText()
            }
        }
    }

    // Нова така відповідь — привід нагадати знову, навіть якщо вікно вже закривали.
    var dismissed by rememberSaveable(state.snapshot.retryLater) { mutableStateOf(false) }
    if (state.snapshot.retryLater && !running && !state.settings.hideRetryLaterHint && !dismissed) {
        HintDialog(
            title = tr("Це ще не відмова", "This is not a rejection yet", "这并不代表申请失败"),
            onClose = { dontShowAgain ->
                if (dontShowAgain) dispatch(AppIntent.SetHideRetryLaterHint(true))
                dismissed = true
            },
        ) { RetryLaterText() }
    }
}

@Composable
private fun BackgroundWarning(onSettings: () -> Unit) {
    StatusBanner(
        Tone.WARNING,
        tr("Телефон може зупинити очікування", "The phone may stop the wait", "手机可能会中止等待"),
    ) {
        Text(
            tr(
                "Дозвольте роботу у фоні, щоб заявка пішла вчасно.",
                "Allow background work so the application is sent on time.",
                "请允许后台运行，以便准时提交申请。",
            ),
            style = MaterialTheme.typography.bodyMedium,
        )
        TextButton(onClick = onSettings, colors = ButtonDefaults.textButtonColors(contentColor = LocalContentColor.current)) {
            Text(tr("Налаштувати", "Set up", "去设置"))
        }
    }
}

/** Поточний стан подання; показується також на головному екрані. */
@Composable
fun ApplyStatus(state: AppState) {
    val snapshot = state.snapshot
    val needsSignIn = !state.settings.credentials.isValid && snapshot.phase == RunPhase.IDLE
    val tone = when {
        needsSignIn -> Tone.NEUTRAL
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
            } else {
                localizedMessage(snapshot.message, LocalLanguage.current)
            },
            style = MaterialTheme.typography.bodyMedium,
        )
        snapshot.target?.let {
            Text(
                tr("Надсилання: ", "Sending at: ", "发送时间：") + it.atZone(ZoneId.systemDefault()).format(TARGET_FORMAT),
                style = MaterialTheme.typography.bodySmall,
            )
        }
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
    SectionCard(tr("Наступна квота", "Next quota", "下一轮名额"), icon = Icons.Filled.DateRange) {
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
    }
}

@Composable
private fun AccountCard(hasDeviceToken: Boolean, enabled: Boolean, onLogin: () -> Unit) {
    SectionCard(tr("Акаунт підключено", "Account connected", "账号已连接"), icon = Icons.Filled.AccountCircle, trailing = {
        TextButton(onClick = onLogin, enabled = enabled) { Text(tr("Змінити", "Change", "更换")) }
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
private fun TimingCard(state: AppState, dispatch: (AppIntent) -> Unit, enabled: Boolean) {
    val settings = state.settings
    SectionCard(tr("Момент надсилання", "Send timing", "发送时机")) {
        SwitchRow(
            title = tr("Розраховувати автоматично", "Calculate automatically", "自动计算"),
            supporting = tr(
                "Затримка до Xiaomi вимірюється просто перед надсиланням.",
                "The delay to Xiaomi is measured just before sending.",
                "发送前实时测量到小米服务器的延迟。",
            ),
            checked = settings.autoDelay,
            enabled = enabled,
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
                enabled = enabled,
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
private val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private val TARGET_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM HH:mm:ss.SSS")
