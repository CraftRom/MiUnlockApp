package com.miunlock.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.miunlock.app.BuildConfig
import com.miunlock.app.domain.AppIntent
import com.miunlock.app.domain.AppState

/** Стартовий екран: вибір режиму та порядок дій. */
@Composable
fun HomeScreen(
    state: AppState,
    onApply: () -> Unit,
    onUnlock: () -> Unit,
    onConsole: () -> Unit,
    onSettings: () -> Unit,
    installed: String = BuildConfig.VERSION_NAME,
    dispatch: (AppIntent) -> Unit = {},
) {
    AppScaffold(
        title = "MiUnlockApp",
        actions = {
            IconButton(onClick = onConsole) {
                Icon(Icons.AutoMirrored.Filled.List, tr("Журнал", "Log", "日志"))
            }
            IconButton(onClick = onSettings) {
                Icon(Icons.Filled.Settings, tr("Налаштування", "Settings", "设置"))
            }
        },
    ) {
        if (state.snapshot.phase.isRunning) {
            item { ApplyStatus(state) }
        }
        if (state.update.release != null) item { UpdateCard(state, installed, dispatch) }
        item {
            ModeCard(
                icon = Icons.AutoMirrored.Filled.Send,
                title = tr("Подання заявки", "Unlock application", "申请解锁资格"),
                text = tr(
                    "Надіслати запит на дозвіл одразу, щойно Xiaomi відкриє денну квоту.",
                    "Request permission the moment Xiaomi opens the daily quota.",
                    "在小米开放每日名额的瞬间提交申请。",
                ),
                onClick = onApply,
            )
        }
        item {
            ModeCard(
                icon = Icons.Filled.Lock,
                title = tr("Розблокування завантажувача", "Bootloader unlock", "解锁 Bootloader"),
                text = tr(
                    "Розблокувати інший телефон OTG-кабелем, без комп’ютера.",
                    "Unlock another phone over an OTG cable, no computer needed.",
                    "通过 OTG 数据线解锁另一台手机，无需电脑。",
                ),
                onClick = onUnlock,
            )
        }
        item {
            SectionCard(tr("Порядок дій", "How it works", "操作流程")) {
                Steps(
                    listOf(
                        tr("Подайте заявку й дочекайтеся схвалення.", "Apply and wait for approval.", "提交申请并等待通过。"),
                        tr(
                            "На телефоні, який розблоковуєте, один раз прив’яжіть акаунт: Для розробників → Статус розблокування Mi.",
                            "On the phone you are unlocking, bind the account once: Developer options → Mi Unlock status.",
                            "在要解锁的手机上绑定一次账号：开发者选项 → 设备解锁状态。",
                        ),
                        tr("Зачекайте строк, який призначить Xiaomi.", "Wait for the period Xiaomi sets.", "等待小米规定的时间。"),
                        tr("Розблокуйте завантажувач. Усі дані на тому телефоні буде стерто.", "Unlock the bootloader. All data on that phone will be erased.", "解锁 Bootloader，该手机上的所有数据将被清除。"),
                    ),
                )
            }
        }
    }
}

@Composable
private fun ModeCard(icon: ImageVector, title: String, text: String, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) {
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { Icon(icon, null) }
            }
            Column(
                Modifier.weight(1f).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                BodyText(text)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
