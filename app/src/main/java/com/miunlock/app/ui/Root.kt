package com.miunlock.app.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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

private object Route {
    const val HOME = "home"
    const val SETTINGS = "settings"
    const val CONSOLE = "console"
    const val APPLY = "apply"
    const val APPLY_SETTINGS = "apply/settings"
    const val UNLOCK = "unlock"
    const val UNLOCK_SETTINGS = "unlock/settings"
}

private const val REPO_URL = "https://github.com/CraftRom/MiUnlockApp"

/** Відкриває посилання в браузері. Немає браузера — нічого не робимо. */
private fun openLink(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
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

    // Файл щойно завантажено: одразу відкриваємо встановлення, на будь-якому екрані.
    LaunchedEffect(state.update.installRequested) {
        if (state.update.installRequested) dispatch(AppIntent.InstallUpdate)
    }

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
                dispatch = dispatch,
            )
        }
        composable(Route.SETTINGS) {
            GeneralSettingsScreen(
                state = state,
                version = BuildConfig.VERSION_NAME,
                dispatch = dispatch,
                onSource = { openLink(context, REPO_URL) },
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
