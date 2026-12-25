package com.miunlock.app.ui

import android.text.format.Formatter
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.miunlock.app.R
import com.miunlock.app.domain.AppIntent
import com.miunlock.app.domain.AppState
import com.miunlock.app.ui.theme.AppIcons
import com.miunlock.app.update.NoteLine
import com.miunlock.app.update.Release
import com.miunlock.app.update.UpdateProblem
import com.miunlock.app.update.UpdateStep
import com.miunlock.app.update.Updater
import com.miunlock.app.update.allowsInstall
import com.miunlock.app.update.parseNotes
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Встановлена версія: у тестах її задаємо самі. */
data class InstalledApp(val name: String, val code: Int, val updatedAt: Long?, val isSupported: Boolean)

@Composable
internal fun updateTitle() = tr("Програма та оновлення", "App and updates", "应用与更新")

/** Підпис до входу в розділ: на головному екрані й у налаштуваннях він той самий. */
@Composable
internal fun updateSummary(state: AppState, installed: InstalledApp): String {
    val newer = state.update.newer(installed.code).firstOrNull()
    return if (newer != null) {
        tr("Доступна версія ${newer.tag}", "Version ${newer.tag} is available", "新版本 ${newer.tag} 可用")
    } else {
        tr("Версія ${installed.name}", "Version ${installed.name}", "版本 ${installed.name}")
    }
}

@Composable
internal fun UpdateScreen(
    state: AppState,
    installed: InstalledApp,
    dispatch: (AppIntent) -> Unit,
    onInstall: (Release) -> Unit,
    onPage: (String) -> Unit,
    onBack: () -> Unit,
) {
    val update = state.update
    val newer = update.newer(installed.code)
    AppScaffold(title = updateTitle(), onBack = onBack) {
        item { InstalledCard(state, installed, newer.isNotEmpty()) { dispatch(AppIntent.CheckUpdate) } }
        update.problem?.let { problem ->
            item {
                PlainCard {
                    Column(Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
                        Text(problemText(problem), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                        update.details?.let { BodyText(it) }
                    }
                }
            }
        }
        newer.firstOrNull()?.let { release ->
            item { NewVersionCard(state, release, installed.isSupported, dispatch, onInstall, onPage) }
        }
        // Журнал показуємо й за пропущені версії, а коли їх немає — за встановлену.
        newer.ifEmpty { update.releases.filter { it.versionCode == installed.code } }.forEach { release ->
            item { Notes(release) }
        }
        item {
            SectionCard(tr("Додатково", "More", "更多")) {
                SwitchRow(
                    title = tr("Перевіряти автоматично", "Check automatically", "自动检查"),
                    supporting = tr(
                        "Раз на добу: коли ви відкриваєте застосунок і під час очікування квоти. Запит іде лише до GitHub.",
                        "Once a day, when you open the app and while it waits for the quota. Only GitHub is contacted.",
                        "每天一次：打开应用时及等待名额期间。仅访问 GitHub。",
                    ),
                    checked = state.settings.autoUpdateCheck,
                    onChange = { dispatch(AppIntent.SetAutoUpdateCheck(it)) },
                )
            }
        }
        item {
            PlainCard {
                NavigationRow(
                    tr("Усі версії", "All versions", "所有版本"),
                    tr("Випуски та їхні журнали змін", "Releases and their changelogs", "历次发布及更新日志"),
                    AppIcons.History,
                ) { onPage("${Updater.PROJECT_PAGE}/releases") }
                RowDivider()
                NavigationRow(tr("Вихідний код", "Source code", "源代码"), Updater.PROJECT_PAGE.removePrefix("https://"), AppIcons.Code) {
                    onPage(Updater.PROJECT_PAGE)
                }
            }
        }
    }
}

@Composable
private fun InstalledCard(state: AppState, installed: InstalledApp, hasNew: Boolean, onCheck: () -> Unit) {
    val update = state.update
    PlainCard {
        Row(
            Modifier.padding(16.dp).semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Фон той самий, що й у значка на робочому столі, — і в темній темі.
            Image(
                painterResource(R.drawable.ic_launcher_foreground),
                contentDescription = null,
                modifier = Modifier.size(56.dp).clip(MaterialTheme.shapes.large).background(Color.White)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large),
            )
            Column {
                Text("MiUnlockApp", style = MaterialTheme.typography.titleLarge)
                BodyText(tr("Версія ${installed.name}", "Version ${installed.name}", "版本 ${installed.name}"))
            }
        }
        RowDivider()
        BadgeRow(tr("Номер збірки", "Build number", "构建号"), LocalContext.current.packageName, installed.code.toString())
        installed.updatedAt?.let {
            RowDivider()
            BadgeRow(tr("Встановлено або оновлено", "Installed or updated", "安装或更新时间"), moment(it))
        }
        RowDivider()
        NavigationRow(
            title = when {
                update.isChecking -> tr("Перевіряю…", "Checking…", "检查中…")
                hasNew -> tr("Є нова версія", "A new version is available", "有新版本")
                update.releases.isNotEmpty() -> tr("У вас найновіша версія", "You have the latest version", "已是最新版本")
                else -> tr("Перевірити оновлення", "Check for updates", "检查更新")
            },
            subtitle = if (update.checkedAt > 0) {
                moment(update.checkedAt).let {
                    tr("Перевірено: $it. Натисніть, щоб перевірити ще раз.", "Checked: $it. Tap to check again.", "检查时间：$it。点击再次检查。")
                }
            } else {
                tr("Ще не перевірялося", "Not checked yet", "尚未检查")
            },
            icon = AppIcons.Refresh,
            enabled = !update.isChecking && update.step == UpdateStep.NONE,
            onClick = onCheck,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NewVersionCard(
    state: AppState,
    release: Release,
    isSupported: Boolean,
    dispatch: (AppIntent) -> Unit,
    onInstall: (Release) -> Unit,
    onPage: (String) -> Unit,
) {
    val update = state.update
    val allowed = state.snapshot.allowsInstall(LocalNow.current())
    SectionCard(tr("Нова версія", "New version", "新版本"), icon = AppIcons.Update) {
        val size = Formatter.formatShortFileSize(LocalContext.current, release.size)
        BadgeRow(release.tag, "${release.publishedAt} · $size", release.versionCode.toString(), inset = 0)
        when (update.step) {
            UpdateStep.NONE -> {
                when {
                    !isSupported -> BodyText(
                        tr(
                            "Це збірка для розробки. Оновити її з випусків не можна.",
                            "This is a development build. It cannot be updated from releases.",
                            "这是开发版本，无法通过发布版更新。",
                        ),
                    )
                    !allowed -> BodyText(
                        tr(
                            "Скоро подача заявки: встановіть оновлення після неї, щоб її не зірвати.",
                            "The application is about to be sent: install the update afterwards so it is not missed.",
                            "即将提交申请：请在提交后再安装，以免错过。",
                        ),
                    )
                    state.snapshot.phase.isRunning -> BodyText(
                        tr(
                            "Після встановлення очікування продовжиться саме.",
                            "The wait resumes by itself after the installation.",
                            "安装后会自动继续等待。",
                        ),
                    )
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (isSupported) {
                        Button(onClick = { onInstall(release) }, enabled = allowed) {
                            Text(tr("Завантажити й встановити", "Download and install", "下载并安装"))
                        }
                    }
                    OutlinedButton(onClick = { onPage(release.page) }) { Text(tr("Відкрити на GitHub", "Open on GitHub", "在 GitHub 上打开")) }
                }
            }
            UpdateStep.DOWNLOADING -> {
                Text(tr("Завантаження: ", "Downloading: ", "正在下载：") + "${update.percent}%", style = MaterialTheme.typography.bodyMedium)
                LinearProgressIndicator(progress = { update.percent / 100f }, modifier = Modifier.fillMaxWidth())
                OutlinedButton(onClick = { dispatch(AppIntent.CancelUpdate) }) { Text(tr("Скасувати", "Cancel", "取消")) }
            }
            UpdateStep.INSTALLING -> {
                Text(
                    tr(
                        "Встановлення. Якщо система запитає, підтвердьте оновлення.",
                        "Installing. If the system asks, confirm the update.",
                        "正在安装。如系统询问，请确认更新。",
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
                LinearProgressIndicator(Modifier.fillMaxWidth())
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { dispatch(AppIntent.OpenInstaller) }) {
                        Text(tr("Відкрити вікно встановлення", "Open the installer", "打开安装窗口"))
                    }
                    OutlinedButton(onClick = { dispatch(AppIntent.CancelUpdate) }) { Text(tr("Скасувати", "Cancel", "取消")) }
                }
            }
        }
    }
}

@Composable
private fun Notes(release: Release) {
    val lines = remember(release) { parseNotes(release.notes) }
    if (lines.isEmpty()) return
    SectionCard(tr("Що нового у ${release.tag}", "What is new in ${release.tag}", "${release.tag} 更新内容")) {
        lines.forEach { line ->
            when (line) {
                is NoteLine.Heading -> Text(line.text, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
                is NoteLine.Item -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("•", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                    Text(line.text, style = MaterialTheme.typography.bodyMedium)
                }
                is NoteLine.Plain -> BodyText(line.text)
            }
        }
    }
}

/** Рядок із назвою, поясненням і, за потреби, значенням у плашці. */
@Composable
private fun BadgeRow(title: String, subtitle: String, badge: String? = null, inset: Int = 16) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = inset.dp, vertical = 10.dp)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            BodyText(subtitle)
        }
        if (badge != null) {
            Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.primaryContainer) {
                Text(badge, Modifier.padding(horizontal = 10.dp, vertical = 4.dp), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
internal fun RowDivider() = HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)

@Composable
private fun problemText(problem: UpdateProblem) = when (problem) {
    UpdateProblem.NETWORK -> tr(
        "Немає зв’язку з GitHub. Перевірте інтернет і спробуйте ще раз.",
        "No connection to GitHub. Check the internet and try again.",
        "无法连接 GitHub，请检查网络后重试。",
    )
    UpdateProblem.LIMIT -> tr(
        "GitHub обмежує кількість запитів. Спробуйте за годину.",
        "GitHub limits the number of requests. Try again in an hour.",
        "GitHub 限制了请求次数，请一小时后重试。",
    )
    UpdateProblem.SERVER -> tr(
        "GitHub відповів неочікувано. Спробуйте пізніше.",
        "GitHub returned an unexpected answer. Try again later.",
        "GitHub 返回了意外的响应，请稍后重试。",
    )
    UpdateProblem.DAMAGED -> tr(
        "Файл завантажився з помилкою, тому його не встановлено. Спробуйте ще раз.",
        "The file was downloaded incorrectly and was not installed. Try again.",
        "文件下载有误，未安装。请重试。",
    )
    UpdateProblem.OTHER_KEY -> tr(
        "Нову версію підписано іншим ключем. Android не встановить її поверх цієї: спершу видаліть MiUnlockApp. Дані входу й налаштування зникнуть.",
        "The new version is signed with another key. Android will not install it over this one: uninstall MiUnlockApp first. The sign-in and settings will be lost.",
        "新版本使用了不同的签名，Android 无法覆盖安装：请先卸载 MiUnlockApp。登录信息和设置将会丢失。",
    )
    UpdateProblem.WRONG_APP -> tr(
        "Файл не відповідає цьому випуску, тому його не встановлено.",
        "The file does not match this release, so it was not installed.",
        "文件与此版本不符，未安装。",
    )
    UpdateProblem.INSTALL -> tr("Оновлення не встановлено.", "The update was not installed.", "更新未安装。")
    UpdateProblem.BUSY -> tr(
        "Скоро подача заявки, тому оновлення не встановлено. Файл завантажено: встановіть його після подачі.",
        "The application is about to be sent, so the update was not installed. The file is downloaded: install it afterwards.",
        "即将提交申请，因此未安装更新。文件已下载，请在提交后安装。",
    )
}

private fun moment(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(MOMENT)

private val MOMENT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
