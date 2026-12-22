package com.miunlock.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.vectorResource
import com.miunlock.app.R
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.miunlock.app.domain.AppIntent
import com.miunlock.app.domain.AppState
import com.miunlock.app.ui.theme.statusColors

@Composable
fun ApplySettingsScreen(state: AppState, dispatch: (AppIntent) -> Unit, onBack: () -> Unit) {
    AppScaffold(title = tr("Налаштування заявки", "Application settings", "申请设置"), onBack = onBack) {
        item { BackgroundCard() }
        item { BehaviourCard(state, dispatch) }
        item { ProxyCard(state, dispatch) }
    }
}

/** Дозволи, без яких прошивка зупинить очікування. Стан оновлюється після повернення з налаштувань. */
@Composable
private fun BackgroundCard() {
    val context = LocalContext.current
    var notifications by remember { mutableStateOf(notificationsAllowed(context)) }
    var battery by remember { mutableStateOf(batteryUnrestricted(context)) }
    LifecycleResumeEffect(Unit) {
        notifications = notificationsAllowed(context)
        battery = batteryUnrestricted(context)
        onPauseOrDispose { }
    }
    val allowed = tr("Дозволено", "Allowed", "已允许")
    SectionCard(tr("Робота у фоні", "Background work", "后台运行"), icon = Icons.Filled.Build) {
        BodyText(
            tr(
                "Щоб телефон не зупинив очікування до півночі, дозвольте все нижче.",
                "Allow everything below so the phone does not stop the wait before midnight.",
                "请允许以下各项，以免手机在零点前中止等待。",
            ),
        )
        ActionRow(
            tr("Сповіщення", "Notifications", "通知"),
            if (notifications) allowed else tr("Натисніть, щоб дозволити", "Tap to allow", "点击允许"),
            notifications,
        ) { openNotificationSettings(context) }
        ActionRow(
            tr("Без обмежень батареї", "Unrestricted battery", "电池无限制"),
            if (battery) allowed else tr("Натисніть, щоб дозволити", "Tap to allow", "点击允许"),
            battery,
        ) { openBatterySettings(context, battery) }
        if (isXiaomi) {
            // Стан автозапуску MIUI не повідомляє, тому лише ведемо в потрібне вікно.
            ActionRow(
                tr("Автозапуск", "Autostart", "自启动"),
                tr("Перевірте в налаштуваннях Xiaomi", "Check in Xiaomi settings", "请在小米设置中确认"),
                done = false,
            ) { openAutostart(context) }
        }
    }
}

@Composable
private fun BehaviourCard(state: AppState, dispatch: (AppIntent) -> Unit) {
    val settings = state.settings
    SectionCard(tr("Поведінка", "Behaviour", "行为"), icon = Icons.Filled.Notifications) {
        SwitchRow(
            tr("Повторювати щодня", "Retry daily", "每天自动重试"),
            settings.repeatDaily,
            { dispatch(AppIntent.SetRepeatDaily(it)) },
            tr("Якщо квоту вичерпано, чекати наступної півночі.", "If the quota is full, wait for the next midnight.", "名额已满时等待下一个零点。"),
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
    SectionCard(tr("Проксі для заявки", "Application proxy", "申请代理"), icon = ImageVector.vectorResource(R.drawable.ic_language)) {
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

private val isXiaomi: Boolean
    get() = Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)

private fun notificationsAllowed(context: Context) = NotificationManagerCompat.from(context).areNotificationsEnabled()

private fun batteryUnrestricted(context: Context): Boolean =
    context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true

private fun Context.tryOpen(intent: Intent): Boolean = runCatching { startActivity(intent) }.isSuccess

private fun openAppDetails(context: Context) {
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

private fun openAutostart(context: Context) {
    val intent = Intent("miui.intent.action.OP_AUTO_START").addCategory(Intent.CATEGORY_DEFAULT)
    if (!context.tryOpen(intent)) openAppDetails(context)
}
