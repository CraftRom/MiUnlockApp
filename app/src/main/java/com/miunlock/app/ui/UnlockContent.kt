package com.miunlock.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import com.miunlock.app.R
import androidx.compose.ui.unit.dp
import com.miunlock.app.domain.ProxySettings
import com.miunlock.app.domain.ProxyType
import com.miunlock.app.unlock.UnlockApi
import com.miunlock.app.unlock.UnlockStep

private val UnlockUiState.hasDevice: Boolean
    // Мітка з’являється лише разом із дозволом на USB, тож вона й є ознакою зв’язку.
    get() = device != null || deviceLabel.isNotBlank()

@Composable
internal fun UnlockScreenContent(
    state: UnlockUiState,
    onBack: () -> Unit,
    onLogin: () -> Unit,
    onScan: () -> Unit,
    onUnlock: () -> Unit,
    onAnswerConfirm: (Boolean) -> Unit,
    onFastbootHint: (Boolean) -> Unit,
    onConsole: () -> Unit,
    onSettings: () -> Unit,
) {
    AppScaffold(
        title = tr("Розблокування", "Bootloader unlock", "解锁 Bootloader"),
        onBack = onBack,
        actions = {
            IconButton(onClick = onConsole) { Icon(Icons.AutoMirrored.Filled.List, tr("Журнал", "Log", "日志")) }
            IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, tr("Налаштування", "Settings", "设置")) }
        },
        // Унизу завжди наступний крок: увійти, знайти телефон, розблокувати.
        bottomActions = {
            when {
                !state.session.isValid -> PrimaryButton(
                    tr("Увійти в Mi Account", "Sign in to Mi Account", "登录小米账号"),
                    onClick = onLogin,
                    modifier = Modifier.weight(1f),
                )
                !state.hasDevice -> PrimaryButton(
                    tr("Знайти пристрій", "Find device", "查找设备"),
                    onClick = onScan,
                    modifier = Modifier.weight(1f),
                    enabled = !state.running,
                )
                else -> {
                    OutlinedButton(
                        onClick = onScan,
                        enabled = !state.running,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) { Text(tr("Шукати знову", "Search again", "重新查找")) }
                    PrimaryButton(
                        tr("Розблокувати", "Unlock", "解锁"),
                        onClick = onUnlock,
                        modifier = Modifier.weight(1f),
                        loading = state.running,
                    )
                }
            }
        },
    ) {
        if (state.hasStatus) item { UnlockStatus(state) }
        item { AccountCard(state, onLogin) }
        item { DeviceCard(state) }
        item { InstructionCard() }
    }

    var hintDismissed by rememberSaveable { mutableStateOf(false) }
    if (!state.hideFastbootHint && !hintDismissed) {
        HintDialog(
            title = tr("Перед розблокуванням", "Before you unlock", "解锁前须知"),
            onClose = { dontShowAgain ->
                hintDismissed = true
                onFastbootHint(dontShowAgain)
            },
        ) { BeforeUnlockText() }
    }
    state.confirm?.let { ConfirmDialog(it, onAnswerConfirm) }
}

private val UnlockUiState.hasStatus: Boolean
    get() = error != null || waitHours != null || status.uk.isNotBlank()

@Composable
private fun UnlockStatus(state: UnlockUiState) {
    val language = LocalLanguage.current
    val text = state.error ?: state.status.pick(language)
    val waitHours = state.waitHours
    val body = MaterialTheme.typography.bodyMedium
    when {
        state.running -> StatusBanner(Tone.ACTIVE, tr("Розблокування", "Unlocking", "正在解锁")) {
            Text(text, style = body)
            Text(
                tr("Не від’єднуйте кабель.", "Do not unplug the cable.", "请勿拔下数据线。"),
                style = body,
            )
        }
        state.step == UnlockStep.DONE -> StatusBanner(Tone.SUCCESS, text)
        waitHours != null -> StatusBanner(
            Tone.WARNING,
            tr("Залишилося чекати близько $waitHours год", "About $waitHours h left to wait", "还需等待约 $waitHours 小时"),
        ) {
            Text(text, style = body)
            state.errorHint?.let { Text(it.pick(language), style = body) }
        }
        state.error != null -> StatusBanner(Tone.ERROR, text) {
            state.errorHint?.let { Text(it.pick(language), style = body) }
            state.errorCode?.let {
                Text(
                    tr("Код відповіді: $it", "Response code: $it", "响应代码：$it"),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        else -> StatusBanner(Tone.NEUTRAL, text)
    }
}

@Composable
private fun ConfirmDialog(confirm: UnlockUiState.ClearConfirm, onAnswer: (Boolean) -> Unit) {
    AlertDialog(
        onDismissRequest = { onAnswer(false) },
        icon = { Icon(Icons.Filled.Warning, null, tint = MaterialTheme.colorScheme.error) },
        title = {
            Text(
                if (confirm.cleanOrNot) {
                    tr("Стерти всі дані й розблокувати?", "Erase all data and unlock?", "清除所有数据并解锁？")
                } else {
                    tr("Розблокувати пристрій?", "Unlock the device?", "解锁设备？")
                },
            )
        },
        text = {
            DialogBody {
                BodyText(
                    if (confirm.cleanOrNot) {
                        tr(
                            "Усі дані на підключеному телефоні буде видалено. Це незворотно.",
                            "All data on the connected phone will be erased. This cannot be undone.",
                            "所连接手机上的所有数据都将被清除，此操作不可撤销。",
                        )
                    } else {
                        tr(
                            "За відповіддю Xiaomi, дані на пристрої збережуться.",
                            "According to Xiaomi, the data on the device will be kept.",
                            "根据小米的响应，设备上的数据将保留。",
                        )
                    },
                )
                if (confirm.notice.isNotBlank()) BodyText(confirm.notice)
            }
        },
        confirmButton = {
            TextButton(onClick = { onAnswer(true) }) {
                Text(
                    if (confirm.cleanOrNot) {
                        tr("Стерти й розблокувати", "Erase and unlock", "清除并解锁")
                    } else {
                        tr("Розблокувати", "Unlock", "解锁")
                    },
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = { onAnswer(false) }) { Text(tr("Скасувати", "Cancel", "取消")) }
        },
    )
}

@Composable
private fun AccountCard(state: UnlockUiState, onLogin: () -> Unit) {
    val session = state.session
    if (!session.isValid) {
        SectionCard(tr("Потрібен вхід", "Sign-in required", "需要登录"), icon = Icons.Filled.AccountCircle) {
            BodyText(
                tr(
                    "Увійдіть у той самий Mi Account, який прив’язано до телефона. Це окремий вхід: сесія з подання заявки тут не підходить.",
                    "Sign in to the same Mi Account that is bound to the phone. This is a separate sign-in: the application session does not work here.",
                    "请登录与手机绑定的同一小米账号。此处需单独登录，申请模式的会话无法使用。",
                ),
            )
        }
        return
    }
    SectionCard(tr("Акаунт підключено", "Account connected", "账号已连接"), icon = Icons.Filled.AccountCircle, trailing = {
        TextButton(onClick = onLogin, enabled = !state.running) { Text(tr("Змінити", "Change", "更换")) }
    }) {
        BodyText("ID ${session.userId} · ${zoneLabel(session.zone)}")
    }
}

@Composable
private fun DeviceCard(state: UnlockUiState) {
    SectionCard(
        state.deviceLabel.ifBlank {
            if (state.hasDevice) tr("Пристрій підключено", "Device connected", "设备已连接")
            else tr("Пристрій не підключено", "No device connected", "未连接设备")
        },
        icon = ImageVector.vectorResource(R.drawable.ic_smartphone),
    ) {
        BodyText(
            if (state.hasDevice) {
                listOfNotNull(
                    tr("Готовий до розблокування", "Ready to unlock", "已就绪，可解锁"),
                    state.product.takeIf { it.isNotBlank() },
                ).joinToString(" · ")
            } else {
                tr(
                    "Переведіть телефон у fastboot і підключіть OTG-кабелем.",
                    "Put the phone into fastboot and connect it with an OTG cable.",
                    "请将手机进入 fastboot 模式并通过 OTG 数据线连接。",
                )
            },
        )
    }
}

@Composable
private fun InstructionCard() {
    SectionCard(tr("Як підключити", "How to connect", "连接步骤")) {
        Steps(
            listOf(
                tr(
                    "Вимкніть телефон, який розблоковуєте, і затисніть Гучність− та Живлення, доки не з’явиться напис fastboot.",
                    "Power off the phone you are unlocking and hold Volume Down and Power until fastboot appears.",
                    "将要解锁的手机关机，长按“音量减 + 电源键”，直到出现 fastboot 字样。",
                ),
                tr(
                    "Підключіть його до цього телефона OTG-кабелем.",
                    "Connect it to this phone with an OTG cable.",
                    "使用 OTG 数据线将其连接到本机。",
                ),
                tr(
                    "Натисніть «Знайти пристрій» і дозвольте доступ до USB.",
                    "Tap “Find device” and allow USB access.",
                    "点击“查找设备”并授予 USB 访问权限。",
                ),
                tr(
                    "Натисніть «Розблокувати» й підтвердьте стирання даних.",
                    "Tap “Unlock” and confirm the data wipe.",
                    "点击“解锁”并确认清除数据。",
                ),
            ),
        )
    }
}

@Composable
private fun BeforeUnlockText() {
    BodyText(
        tr(
            "Розблокування стирає всі дані на підключеному телефоні. Зробіть резервну копію.",
            "Unlocking erases all data on the connected phone. Make a backup first.",
            "解锁会清除所连接手机上的所有数据，请先备份。",
        ),
    )
    BodyText(
        tr(
            "Телефон має бути у fastboot, інакше застосунок його не побачить.",
            "The phone must be in fastboot, otherwise the app will not see it.",
            "手机必须处于 fastboot 模式，否则应用无法识别。",
        ),
    )
    BodyText(
        tr(
            "Кабель Type-C — Type-C може не спрацювати. Надійніше Type-A — Type-C через OTG-перехідник. " +
                "Якщо телефона не видно, поміняйте кінці кабелю місцями.",
            "A Type-C to Type-C cable may not work. Type-A to Type-C through an OTG adapter is more reliable. " +
                "If the phone is not detected, swap the cable ends.",
            "双头 Type-C 线可能无法识别，使用 OTG 转接头配合 USB-A 转 Type-C 数据线更可靠。如未识别到手机，请调换数据线两端。",
        ),
    )
}

@Composable
internal fun UnlockSettingsScreen(
    state: UnlockUiState,
    onBack: () -> Unit,
    onZone: (String) -> Unit,
    onProxy: (ProxySettings) -> Unit,
    onLogout: () -> Unit,
) {
    AppScaffold(title = tr("Налаштування розблокування", "Unlock settings", "解锁设置"), onBack = onBack) {
        item {
            SectionCard(tr("Зона сервера", "Server zone", "服务器区域"), icon = Icons.Filled.Place) {
                BodyText(
                    tr(
                        "Вибирається за регіоном акаунта. Змінюйте, лише якщо сервер відповідає помилкою.",
                        "Follows the account region. Change it only if the server answers with an error.",
                        "默认按账号区域选择，仅在服务器返回错误时更改。",
                    ),
                )
                Column(Modifier.selectableGroup()) {
                    ZONES.forEach { zone ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .selectable(
                                    selected = state.session.zone == zone,
                                    enabled = !state.running,
                                    role = Role.RadioButton,
                                    onClick = { onZone(zone) },
                                )
                                .heightIn(min = 48.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            RadioButton(selected = state.session.zone == zone, onClick = null)
                            Text(zoneLabel(zone), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
        }
        item {
            SectionCard(tr("Проксі для розблокування", "Unlock proxy", "解锁代理"), icon = ImageVector.vectorResource(R.drawable.ic_language)) {
                ProxyFields(
                    saved = state.proxy,
                    // Вимкнення діє одразу, а адресу зберігає кнопка.
                    onChange = { if (it.type == ProxyType.NONE) onProxy(it) },
                ) { proxy ->
                    PrimaryButton(
                        if (proxy == state.proxy) tr("Збережено", "Saved", "已保存") else tr("Зберегти", "Save", "保存"),
                        onClick = { onProxy(proxy) },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = proxy.isValid && proxy != state.proxy,
                    )
                }
            }
        }
        if (state.session.isValid) {
            item {
                OutlinedButton(
                    onClick = onLogout,
                    enabled = !state.running,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp).heightIn(min = 48.dp),
                ) {
                    Text(tr("Вийти з акаунта", "Sign out", "退出账号"), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

private val ZONES = listOf(
    UnlockApi.ZONE_SINGAPORE,
    UnlockApi.ZONE_EUROPE,
    UnlockApi.ZONE_INDIA,
    UnlockApi.ZONE_CHINA,
    UnlockApi.ZONE_RUSSIA,
)

@Composable
fun zoneLabel(zone: String): String = when (zone) {
    UnlockApi.ZONE_CHINA -> tr("Китай", "China", "中国")
    UnlockApi.ZONE_RUSSIA -> tr("Росія", "Russia", "俄罗斯")
    UnlockApi.ZONE_INDIA -> tr("Індія", "India", "印度")
    UnlockApi.ZONE_EUROPE -> tr("Європа", "Europe", "欧洲")
    else -> tr("Сінгапур", "Singapore", "新加坡")
}
