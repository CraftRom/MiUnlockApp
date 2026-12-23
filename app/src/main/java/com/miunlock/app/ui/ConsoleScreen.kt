package com.miunlock.app.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.miunlock.app.data.DebugLog
import com.miunlock.app.data.LogLevel
import com.miunlock.app.data.LogTag
import kotlinx.coroutines.delay

/** Журнал подій: найновіші зверху, рядки можна виділяти. */
@Composable
fun ConsoleScreen(onBack: () -> Unit) {
    val events by DebugLog.events.collectAsState()
    val newestFirst = remember(events) { events.asReversed() }
    val clipboard = LocalClipboardManager.current
    val language = LocalLanguage.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1_800)
            copied = false
        }
    }
    AppScaffold(
        title = tr("Журнал", "Log", "日志"),
        onBack = onBack,
        actions = {
            IconButton(onClick = { DebugLog.clear() }) {
                Icon(Icons.Filled.Delete, tr("Очистити журнал", "Clear log", "清空日志"))
            }
        },
        bottomActions = {
            PrimaryButton(
                text = if (copied) tr("Скопійовано", "Copied", "已复制") else tr("Копіювати весь журнал", "Copy full log", "复制完整日志"),
                modifier = Modifier.weight(1f),
                onClick = {
                    val text = DebugLog.exportText()
                    clipboard.setText(AnnotatedString(text))
                    copied = true
                    DebugLog.add(LogLevel.INFO, LogTag.UI, "журнал скопійовано в буфер: ${text.length} символів")
                },
            )
        },
        itemSpacing = 6.dp,
    ) {
        item {
            BodyText(
                tr(
                    "Подій: ${events.size}. До копії також потрапляють модель телефона, версія Android і збірка. Дані входу приховано.",
                    "Events: ${events.size}. The copy also includes the phone model, Android version and build. Sign-in data is hidden.",
                    "记录数：${events.size}。复制内容还包含机型、Android 版本及应用构建信息，登录数据已隐藏。",
                ),
            )
        }
        items(newestFirst) { event ->
            val levelColor = when (event.level) {
                LogLevel.ERROR -> MaterialTheme.colorScheme.error
                LogLevel.WARN -> MaterialTheme.colorScheme.tertiary
                LogLevel.TRACE -> MaterialTheme.colorScheme.outline
                LogLevel.INFO -> MaterialTheme.colorScheme.primary
            }
            SelectionContainer {
                Row {
                    Text(
                        buildAnnotatedString {
                            withStyle(SpanStyle(color = levelColor, fontWeight = FontWeight.Bold)) {
                                append("${DebugLog.formatTime(event)} ${event.level.letter} ${event.tag.label}  ")
                            }
                            append(localizedDebugMessage(event.message, language))
                        },
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .5f))
        }
    }
}
