package com.miunlock.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import com.miunlock.app.R
import com.miunlock.app.domain.AppIntent
import com.miunlock.app.domain.AppState
import androidx.compose.ui.unit.dp

/** Спільне для обох режимів: мова та відомості про застосунок. */
@Composable
fun GeneralSettingsScreen(
    state: AppState,
    version: String,
    dispatch: (AppIntent) -> Unit,
    onSource: () -> Unit,
    onBack: () -> Unit,
) {
    AppScaffold(title = tr("Налаштування", "Settings", "设置"), onBack = onBack) {
        item {
            SectionCard(tr("Мова", "Language", "语言"), icon = ImageVector.vectorResource(R.drawable.ic_language)) {
                ChoiceRow(
                    listOf("uk" to "Українська", "en" to "English", "zh" to "中文"),
                    LocalLanguage.current,
                    onSelect = { dispatch(AppIntent.SetLanguage(it)) },
                )
            }
        }
        if (state.update.release != null) item { UpdateCard(state, version, dispatch) }
        item { UpdateSettings(state, version, dispatch) }
        item {
            SectionCard(tr("Про застосунок", "About", "关于"), icon = Icons.Filled.Info) {
                BodyText(
                    tr(
                        "Незалежний застосунок, не пов’язаний із Xiaomi. Рішення про дозвіл ухвалює лише Xiaomi.",
                        "An independent app, not affiliated with Xiaomi. Only Xiaomi decides on the permission.",
                        "独立应用，与小米公司无关。是否授予资格完全由小米决定。",
                    ),
                )
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onSource).heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(tr("Код на GitHub", "Source on GitHub", "GitHub 源代码"), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
                }
            }
        }
    }
}
