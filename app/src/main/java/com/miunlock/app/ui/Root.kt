package com.miunlock.app.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.miunlock.app.BuildConfig
import com.miunlock.app.data.DebugLog
import com.miunlock.app.domain.AppIntent
import com.miunlock.app.domain.AppState
import com.miunlock.app.update.Updater

private object Route {
    const val HOME = "home"
    const val SETTINGS = "settings"
    const val UPDATE = "update"
    const val CONSOLE = "console"
    const val APPLY = "apply"
    const val APPLY_SETTINGS = "apply/settings"
    const val UNLOCK = "unlock"
    const val UNLOCK_SETTINGS = "unlock/settings"
}

/** Відкриває посилання в браузері. Немає браузера — нічого не робимо. */
private fun openLink(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}

private fun installedApp(context: Context) = InstalledApp(
    name = BuildConfig.VERSION_NAME,
    code = BuildConfig.VERSION_CODE,
    updatedAt = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime }.getOrNull(),
    isSupported = Updater.isSupported,
)

/** Спершу людина має дозволити встановлення з цього застосунку. */
private fun canInstall(context: Context, language: String): Boolean {
    if (context.packageManager.canRequestPackageInstalls()) return true
    val hint = pickLang(
        language,
        "Дозвольте MiUnlockApp встановлювати застосунки й натисніть кнопку ще раз.",
        "Allow MiUnlockApp to install apps, then tap the button again.",
        "请允许 MiUnlockApp 安装应用，然后再次点击按钮。",
    )
    Toast.makeText(context.applicationContext, hint, Toast.LENGTH_LONG).show()
    context.tryOpen(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
    return false
}

/** Навігація застосунку: один стек для обох режимів, їхніх налаштувань і журналу. */
@Composable
fun RootScreen(state: AppState, dispatch: (AppIntent) -> Unit) {
    val nav = rememberNavController()
    val context = LocalContext.current
    val language = LocalLanguage.current
    val route = nav.currentBackStackEntryAsState().value?.destination?.route

    // Шапка журналу каже, який режим відкрито і якою мовою: без цього
    // надісланий журнал важко розібрати.
    LaunchedEffect(route, language) {
        DebugLog.setMode(route?.substringBefore('/') ?: Route.HOME)
        DebugLog.setLanguage(language)
    }

    // Розблокування живе разом з activity, а не з екраном: вихід «назад»
    // не повинен обривати команду, вже надіслану завантажувачу.
    val unlock: UnlockViewModel = viewModel(viewModelStoreOwner = context as ComponentActivity)
    LaunchedEffect(language) { unlock.setLanguage(language) }

    val installed = remember { installedApp(context) }
    val back: () -> Unit = { nav.back() }
    NavHost(
        navController = nav,
        startDestination = Route.HOME,
        enterTransition = { fadeIn() },
        exitTransition = { fadeOut() },
    ) {
        composable(Route.HOME) {
            HomeScreen(
                state = state,
                onApply = { nav.open(Route.APPLY) },
                onUnlock = { nav.open(Route.UNLOCK) },
                onConsole = { nav.open(Route.CONSOLE) },
                onSettings = { nav.open(Route.SETTINGS) },
                onUpdate = { nav.open(Route.UPDATE) },
                installed = installed,
            )
        }
        composable(Route.SETTINGS) {
            GeneralSettingsScreen(
                state = state,
                installed = installed,
                dispatch = dispatch,
                onUpdate = { nav.open(Route.UPDATE) },
                onBack = back,
            )
        }
        composable(Route.UPDATE) {
            UpdateScreen(
                state = state,
                installed = installed,
                dispatch = dispatch,
                onInstall = { if (canInstall(context, language)) dispatch(AppIntent.InstallUpdate(it)) },
                onPage = { openLink(context, it) },
                onBack = back,
            )
        }
        composable(Route.CONSOLE) { ConsoleScreen(onBack = back) }
        composable(Route.APPLY) {
            ApplyScreen(
                state = state,
                dispatch = dispatch,
                onBack = back,
                onConsole = { nav.open(Route.CONSOLE) },
                onSettings = { nav.open(Route.APPLY_SETTINGS) },
            )
        }
        composable(Route.APPLY_SETTINGS) { ApplySettingsScreen(state, dispatch, onBack = back) }
        composable(Route.UNLOCK) {
            UnlockScreen(
                vm = unlock,
                onBack = back,
                onConsole = { nav.open(Route.CONSOLE) },
                onSettings = { nav.open(Route.UNLOCK_SETTINGS) },
            )
        }
        composable(Route.UNLOCK_SETTINGS) {
            UnlockSettingsScreen(
                state = unlock.state,
                onBack = back,
                onZone = unlock::setZone,
                onProxy = unlock::saveProxy,
                onLogout = {
                    unlock.logout()
                    nav.back()
                },
            )
        }
    }
}

/** Подвійне натискання не повинно відкрити екран двічі чи закрити зайвий. */
private fun NavHostController.open(route: String) {
    if (isSettled) navigate(route) { launchSingleTop = true }
}

private fun NavHostController.back() {
    if (isSettled) popBackStack()
}

private val NavHostController.isSettled: Boolean
    get() = currentBackStackEntry?.lifecycle?.currentState == Lifecycle.State.RESUMED
