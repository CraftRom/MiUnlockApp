package com.miunlock.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.dp
import com.miunlock.app.R
import com.miunlock.app.domain.AppIntent
import com.miunlock.app.domain.AppState
import com.miunlock.app.domain.UpdatePhase
import com.miunlock.app.domain.UpdateProblem
import com.miunlock.app.domain.allowsInstall
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Нова версія: що змінилося, завантаження та встановлення. */
@Composable
internal fun UpdateCard(state: AppState, installed: String, dispatch: (AppIntent) -> Unit) {
    val update = state.update
    val release = update.release ?: return
    var showNotes by rememberSaveable { mutableStateOf(false) }
    SectionCard(
        tr("Доступна версія ${release.version}", "Version ${release.version} is available", "新版本 ${release.version} 可用"),
        icon = ImageVector.vectorResource(R.drawable.ic_update),
    ) {
        val published = release.publishedAt?.atZone(ZoneId.systemDefault())?.format(DATE)
        val size = release.sizeBytes.takeIf { it > 0 }?.let { "%.0f ".format(it / 1e6) + tr("МБ", "MB", "MB") }
        BodyText((listOf(tr("Встановлено $installed", "Installed: $installed", "当前版本 $installed")) + listOfNotNull(published, size)).joinToString(" · "))
        if (release.notes.isNotBlank()) {
            if (showNotes) BodyText(release.notes)
            TextButton(onClick = { showNotes = !showNotes }) {
                Text(if (showNotes) tr("Сховати зміни", "Hide changes", "收起更新内容") else tr("Що нового", "What’s new", "更新内容"))
            }
        }
        update.problem?.let {
            Text(problemText(it), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
        when (update.phase) {
            UpdatePhase.DOWNLOADING -> {
                LinearProgressIndicator(progress = { update.percent / 100f }, modifier = Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    BodyText(tr("Завантаження: ", "Downloading: ", "正在下载：") + "${update.percent}%", Modifier.weight(1f))
                    TextButton(onClick = { dispatch(AppIntent.CancelUpdate) }) { Text(tr("Скасувати", "Cancel", "取消")) }
                }
            }
            UpdatePhase.READY -> {
                val allowed = state.snapshot.allowsInstall(LocalNow.current())
                BodyText(
                    if (allowed) {
                        tr(
                            "Файл перевірено. Дані входу й заплановане очікування збережуться.",
                            "The file is verified. The sign-in and the planned wait are kept.",
                            "文件已验证。登录信息和已计划的等待将会保留。",
                        )
                    } else {
                        tr(
                            "Скоро подача заявки: встановіть оновлення після неї, щоб її не зірвати.",
                            "The application is about to be sent: install the update afterwards so it is not missed.",
                            "即将提交申请：请在提交后再安装，以免错过。",
                        )
                    },
                )
                PrimaryButton(tr("Встановити", "Install", "安装"), { dispatch(AppIntent.InstallUpdate) }, Modifier.fillMaxWidth(), enabled = allowed)
            }
            else -> PrimaryButton(
                tr("Завантажити й встановити", "Download and install", "下载并安装"),
                { dispatch(AppIntent.DownloadUpdate) },
                Modifier.fillMaxWidth(),
                enabled = update.phase == UpdatePhase.AVAILABLE,
            )
        }
    }
}

/** Розділ налаштувань: версія, коли перевіряли, автоматична перевірка. */
@Composable
internal fun UpdateSettings(state: AppState, installed: String, dispatch: (AppIntent) -> Unit) {
    val update = state.update
    SectionCard(tr("Оновлення", "Updates", "更新"), icon = ImageVector.vectorResource(R.drawable.ic_update)) {
        BodyText(tr("Встановлено $installed", "Installed: $installed", "当前版本 $installed"))
        val checked = update.checkedAtMs?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(MOMENT) }
        when {
            update.phase == UpdatePhase.UP_TO_DATE ->
                BodyText(tr("У вас найновіша версія. Перевірено $checked", "You have the latest version. Checked $checked", "已是最新版本。检查时间：$checked"))
            update.problem == UpdateProblem.CHECK_FAILED && update.release == null ->
                Text(problemText(UpdateProblem.CHECK_FAILED), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
        SwitchRow(
            title = tr("Перевіряти автоматично", "Check automatically", "自动检查"),
            supporting = tr("Під час запуску й очікування квоти", "At start and while waiting for the quota", "启动时及等待名额期间"),
            checked = state.settings.autoUpdateCheck,
            onChange = { dispatch(AppIntent.SetAutoUpdateCheck(it)) },
        )
        val checking = update.phase == UpdatePhase.CHECKING
        OutlinedButton(
            onClick = { dispatch(AppIntent.CheckUpdate) },
            enabled = !checking && update.phase != UpdatePhase.DOWNLOADING,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (checking) tr("Перевіряю…", "Checking…", "检查中…") else tr("Перевірити оновлення", "Check for updates", "检查更新"))
        }
    }
}

@Composable
private fun problemText(problem: UpdateProblem) = when (problem) {
    UpdateProblem.CHECK_FAILED -> tr("Не вдалося перевірити. Спробуйте пізніше.", "Could not check. Try again later.", "检查失败，请稍后重试。")
    UpdateProblem.DOWNLOAD_FAILED -> tr("Не вдалося завантажити. Перевірте інтернет і спробуйте ще раз.", "Could not download. Check the internet and try again.", "下载失败，请检查网络后重试。")
    UpdateProblem.CORRUPTED -> tr(
        "Завантажений файл не збігається з опублікованим. Його видалено.",
        "The downloaded file does not match the published one. It was deleted.",
        "下载的文件与发布的文件不一致，已删除。",
    )
    UpdateProblem.OTHER_SIGNATURE -> tr(
        "Встановлену версію підписано іншим ключем. Видаліть її та встановіть нову з GitHub.",
        "The installed version has a different signature. Uninstall it and install the new one from GitHub.",
        "当前版本签名不同，请卸载后从 GitHub 安装新版本。",
    )
    UpdateProblem.NO_INSTALLER -> tr("Система не відкрила встановлення. Спробуйте ще раз.", "The system did not open the installer. Try again.", "系统未能打开安装程序，请重试。")
}

private val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy")
private val MOMENT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM HH:mm")
