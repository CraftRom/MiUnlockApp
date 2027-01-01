package com.miunlock.app.ui

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.miunlock.app.domain.AppIntent
import com.miunlock.app.domain.AppState
import com.miunlock.app.service.WakeGuard
import com.miunlock.app.ui.theme.AppIcons
import com.miunlock.app.ui.theme.statusColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun ApplySettingsScreen(state: AppState, dispatch: (AppIntent) -> Unit, onBack: () -> Unit) {
    AppScaffold(title = tr("Налаштування заявки", "Application settings", "申请设置"), onBack = onBack) {
        item { BackgroundCard(state.settings.interruptedAt) }
        item { VendorCard() }
        item { BehaviourCard(state, dispatch) }
        item { ProxyCard(state, dispatch) }
    }
}

/** Що система дозволяє застосунку у фоні. */
internal data class BackgroundAccess(
    val notifications: Boolean,
    val battery: Boolean,
    val exactAlarm: Boolean,
) {
    val isReady: Boolean get() = battery && exactAlarm
}

/** Стан дозволів; оновлюється після повернення з налаштувань. */
@Composable
internal fun rememberBackgroundAccess(): BackgroundAccess {
    val context = LocalContext.current
    fun read() = BackgroundAccess(
        notifications = notificationsAllowed(context),
        battery = batteryUnrestricted(context) && !backgroundRestricted(context),
        exactAlarm = WakeGuard.canBeExact(context),
    )
    var access by remember { mutableStateOf(read()) }
    LifecycleResumeEffect(Unit) {
        access = read()
        onPauseOrDispose { }
    }
    return access
}

/** Дозволи, без яких телефон зупинить очікування. */
@Composable
private fun BackgroundCard(interruptedAt: Long?) {
    val context = LocalContext.current
    val access = rememberBackgroundAccess()
    val allowed = tr("Дозволено", "Allowed", "已允许")
    val tap = tr("Натисніть, щоб дозволити", "Tap to allow", "点击允许")
    SectionCard(tr("Робота у фоні", "Background work", "后台运行"), icon = AppIcons.Background) {
        BodyText(
            tr(
                "Щоб телефон не зупинив очікування до півночі, дозвольте все нижче.",
                "Allow everything below so the phone does not stop the wait before midnight.",
                "请允许以下各项，以免手机在零点前中止等待。",
            ),
        )
        ActionRow(tr("Сповіщення", "Notifications", "通知"), if (access.notifications) allowed else tap, access.notifications) {
            openNotificationSettings(context)
        }
        ActionRow(
            tr("Без обмежень батареї", "Unrestricted battery", "电池无限制"),
            if (access.battery) allowed else tap,
            access.battery,
        ) { openBatterySettings(context, batteryUnrestricted(context)) }
        ActionRow(tr("Точний будильник", "Exact alarm", "精确闹钟"), if (access.exactAlarm) allowed else tap, access.exactAlarm) {
            openExactAlarmSettings(context)
        }
        interruptedAt?.let {
            val time = Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(INTERRUPTED_FORMAT)
            BodyText(
                tr(
                    "Востаннє телефон зупиняв очікування $time. Причина — у журналі.",
                    "The phone last stopped the wait on $time. See the log for the reason.",
                    "手机上次中止等待的时间：$time，原因见日志。",
                ),
            )
        }
    }
}

/** Власні обмеження прошивки: у кожного виробника вони свої. */
@Composable
internal fun VendorCard(guide: VendorGuide = remember { VendorGuide.current() }) {
    val context = LocalContext.current
    val language = LocalLanguage.current
    SectionCard(guide.system, icon = AppIcons.Firmware) {
        BodyText(
            tr(
                "Стан цих налаштувань застосунок прочитати не може — перевірте їх самостійно.",
                "The app cannot read these settings, so please check them yourself.",
                "应用无法读取这些设置，请自行确认。",
            ),
        )
        Steps(guide.steps.map { it.pick(language) })
        SecondaryButton(onClick = { guide.open(context) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(tr("Відкрити налаштування телефона", "Open phone settings", "打开手机设置"))
        }
    }
}

@Composable
private fun BehaviourCard(state: AppState, dispatch: (AppIntent) -> Unit) {
    val settings = state.settings
    SectionCard(tr("Поведінка", "Behaviour", "行为"), icon = AppIcons.Behaviour) {
        SwitchRow(
            tr("Повторювати щодня", "Retry daily", "每天自动重试"),
            settings.repeatDaily,
            { dispatch(AppIntent.SetRepeatDaily(it)) },
            tr("Подавати щопівночі, доки Xiaomi не дасть дозвіл.", "Apply every midnight until Xiaomi grants the permission.", "每天零点自动申请，直到获得资格。"),
        )
        SwitchRow(
            tr("Подавати через мобільний інтернет", "Apply over mobile data", "通过移动数据申请"),
            settings.preferMobile,
            { dispatch(AppIntent.SetPreferMobile(it)) },
            if (settings.preferMobile && !settings.wantsMobile) {
                tr(
                    "Не діє, доки ввімкнено проксі в домашній мережі: через мобільний інтернет він недоступний.",
                    "Has no effect while a proxy on the home network is on: it is unreachable over mobile data.",
                    "启用本地网络代理时无效：无法通过移动数据访问该代理。",
                )
            } else {
                tr(
                    "Навіть коли телефон у Wi-Fi. Якщо мобільна мережа не відповість, заявка піде через Wi-Fi.",
                    "Even when the phone is on Wi-Fi. If mobile data does not respond, Wi-Fi is used.",
                    "即使手机已连接 Wi-Fi。如移动网络无响应，将改用 Wi-Fi。",
                )
            },
        )
        SwitchRow(
            tr("Продовжувати після перезавантаження", "Resume after reboot", "重启后自动恢复"),
            settings.autoResume,
            { dispatch(AppIntent.SetAutoResume(it)) },
        )
        SwitchRow(
            tr("Статус і зупинка у сповіщенні", "Status and stop in the notification", "通知栏显示状态与停止按钮"),
            settings.statusNotifications,
            { dispatch(AppIntent.SetStatusNotifications(it)) },
        )
        SwitchRow(
            tr("Вібрація після результату", "Vibrate on result", "出结果时震动"),
            settings.vibration,
            { dispatch(AppIntent.SetVibration(it)) },
        )
    }
}

@Composable
private fun ProxyCard(state: AppState, dispatch: (AppIntent) -> Unit) {
    val saved = state.settings.httpProxy.copy(type = state.settings.proxyType)
    SectionCard(tr("Проксі для заявки", "Application proxy", "申请代理"), icon = AppIcons.Proxy) {
        BodyText(
            tr(
                "Вхід, перевірки й заявка підуть лише через цей проксі.",
                "Sign-in, checks and the application will use only this proxy.",
                "登录、检查与申请将仅通过此代理发送。",
            ),
        )
        ProxyFields(saved, onChange = { dispatch(AppIntent.SetProxy(it)) }) { proxy ->
            when (state.proxyStatus) {
                "Проксі підключено" -> Text(
                    tr("Проксі підключено", "Proxy connected", "代理已连接"),
                    color = MaterialTheme.statusColors.success,
                )
                "Проксі недоступний" -> Text(
                    tr("Проксі недоступний", "Proxy unavailable", "代理不可用"),
                    color = MaterialTheme.colorScheme.error,
                )
            }
            PrimaryButton(
                tr("Перевірити проксі", "Check proxy", "测试代理"),
                onClick = { dispatch(AppIntent.CheckProxy) },
                modifier = Modifier.fillMaxWidth(),
                enabled = proxy.isValid,
                loading = state.isBusy,
            )
        }
    }
}

private fun notificationsAllowed(context: Context) = NotificationManagerCompat.from(context).areNotificationsEnabled()

private fun batteryUnrestricted(context: Context): Boolean =
    context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true

internal fun Context.tryOpen(intent: Intent): Boolean = runCatching { startActivity(intent) }.isSuccess

internal fun openAppDetails(context: Context) {
    context.tryOpen(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
}

private fun openNotificationSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    if (!context.tryOpen(intent)) openAppDetails(context)
}

// Точна подача опівночі — саме той випадок, для якого виняток і передбачено;
// застосунок поширюється поза Google Play.
@SuppressLint("BatteryLife")
private fun openBatterySettings(context: Context, alreadyAllowed: Boolean) {
    val intent = if (alreadyAllowed) {
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
    } else {
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
    }
    if (!context.tryOpen(intent)) openAppDetails(context)
}

private fun openExactAlarmSettings(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}"))
    if (!context.tryOpen(intent)) openAppDetails(context)
}

/** Людина або прошивка поставила застосунку «Обмежено». */
private fun backgroundRestricted(context: Context): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
        context.getSystemService(ActivityManager::class.java).isBackgroundRestricted

private val INTERRUPTED_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM HH:mm")
