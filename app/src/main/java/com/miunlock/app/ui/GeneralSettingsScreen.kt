package com.miunlock.app.ui

import androidx.compose.runtime.Composable
import com.miunlock.app.domain.AppIntent
import com.miunlock.app.domain.AppState
import com.miunlock.app.ui.theme.AppIcons

/** Спільне для обох режимів: мова та відомості про застосунок. */
@Composable
fun GeneralSettingsScreen(
    state: AppState,
    installed: InstalledApp,
    dispatch: (AppIntent) -> Unit,
    onUpdate: () -> Unit,
    onBack: () -> Unit,
) {
    AppScaffold(title = tr("Налаштування", "Settings", "设置"), onBack = onBack) {
        item {
            SectionCard(tr("Мова", "Language", "语言"), icon = AppIcons.Language) {
                ChoiceRow(
                    listOf("uk" to "Українська", "en" to "English", "zh" to "中文"),
                    LocalLanguage.current,
                    onSelect = { dispatch(AppIntent.SetLanguage(it)) },
                )
            }
        }
        item { PlainCard { NavigationRow(updateTitle(), updateSummary(state, installed), AppIcons.Update, onClick = onUpdate) } }
        item {
            SectionCard(tr("Про застосунок", "About", "关于"), icon = AppIcons.About) {
                BodyText(
                    tr(
                        "Незалежний застосунок, не пов’язаний із Xiaomi. Рішення про дозвіл ухвалює лише Xiaomi.",
                        "An independent app, not affiliated with Xiaomi. Only Xiaomi decides on the permission.",
                        "独立应用，与小米公司无关。是否授予资格完全由小米决定。",
                    ),
                )
            }
        }
    }
}
