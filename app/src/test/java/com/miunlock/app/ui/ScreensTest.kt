package com.miunlock.app.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.github.takahirom.roborazzi.captureRoboImage
import com.miunlock.app.data.DebugLog
import com.miunlock.app.data.NetworkConditions
import com.miunlock.app.domain.AccountCheck
import com.miunlock.app.domain.AppIntent
import com.miunlock.app.domain.AppRelease
import com.miunlock.app.domain.AppState
import com.miunlock.app.domain.AppVersion
import com.miunlock.app.domain.Credentials
import com.miunlock.app.domain.LastAnswer
import com.miunlock.app.domain.LinkTiming
import com.miunlock.app.domain.ProxySettings
import com.miunlock.app.domain.ProxyType
import com.miunlock.app.domain.RunPhase
import com.miunlock.app.domain.ServiceSnapshot
import com.miunlock.app.domain.SessionInfo
import com.miunlock.app.domain.UpdatePhase
import com.miunlock.app.domain.UpdateState
import com.miunlock.app.domain.UserSettings
import com.miunlock.app.ui.theme.MiUnlockTheme
import com.miunlock.app.unlock.UnlockSession
import java.time.Instant
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Екрани без телефона: поведінка, відступи під системні панелі та знімки в `build/screens`. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "uk-w411dp-h891dp-xhdpi")
class ScreensTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val signedIn = UserSettings(
        credentials = Credentials(serviceToken = "token", deviceId = "device"),
        accountRegion = "UA",
        session = SessionInfo(obtainedAtMs = Instant.parse("2026-12-22T06:00:00Z").toEpochMilli(), renewable = true),
    )
    private val checkedAt = Instant.parse("2026-12-22T11:20:05Z").toEpochMilli()
    private val timing = LinkTiming(checkedAt, listOf(214, 208, 231), advanceMs = 64, clockShiftMs = 12, phoneClockMs = -340)
    private val canApply = AccountCheck(AccountCheck.Verdict.CAN_APPLY, checkedAt)
    private val session = UnlockSession(
        serviceToken = "token", ssecurity = "secret", userId = "1234567890", deviceId = "wb_0",
        cookies = mapOf("cUserId" to "1"), sid = "unlockApi",
    )
    private val device = UnlockUiState(
        session = session, deviceLabel = "Redmi Note 8 Pro", product = "begonia", hideFastbootHint = true,
    )

    @Before
    fun kyivTime() = TimeZone.setDefault(TimeZone.getTimeZone("Europe/Kyiv"))

    /** Панелі заввишки 32 та 48 dp, як із трьома кнопками навігації. */
    private fun show(dark: Boolean = false, language: String = "uk", content: @Composable () -> Unit) {
        rule.setContent {
            MiUnlockTheme(dark) {
                CompositionLocalProvider(
                    LocalLanguage provides language,
                    LocalNow provides { Instant.parse("2026-12-22T11:24:12Z") },
                    content = content,
                )
            }
        }
        rule.runOnUiThread {
            val view = rule.activity.findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0)
            val density = view.resources.displayMetrics.density
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, (TOP * density).toInt(), 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, (BOTTOM * density).toInt()))
                .build()
            ViewCompat.dispatchApplyWindowInsets(view, insets)
        }
        rule.waitForIdle()
    }

    private fun shot(name: String) = rule.onRoot().captureRoboImage("build/screens/$name.png")

    private fun apply(
        state: AppState,
        conditions: NetworkConditions = NetworkConditions(),
        dispatch: (AppIntent) -> Unit = {},
    ): @Composable () -> Unit =
        { ApplyScreen(state, dispatch, {}, {}, {}, backgroundReady = true, conditions = conditions, phone = PhoneFacts("MI", simReady = true)) }

    private fun unlock(state: UnlockUiState, onUnlock: () -> Unit = {}): @Composable () -> Unit =
        { UnlockScreenContent(state, {}, {}, {}, onUnlock, {}, {}, {}, {}) }

    @Test
    fun `головний екран веде в обидва режими`() {
        var opened = ""
        show { HomeScreen(AppState(settings = signedIn), { opened += "a" }, { opened += "u" }, {}, {}) }
        shot("home")
        rule.onNodeWithText("Подання заявки").performClick()
        rule.onNodeWithText("Розблокування завантажувача").performClick()
        assertEquals("au", opened)
    }

    @Test
    fun `вміст не заходить під системні панелі`() {
        show(content = apply(AppState(settings = signedIn)))
        val height = rule.onRoot().getUnclippedBoundsInRoot().bottom
        val back = rule.onNodeWithContentDescription("Назад").getUnclippedBoundsInRoot()
        val start = rule.onNodeWithText("Запустити").getUnclippedBoundsInRoot()
        assertTrue("шапка під статус-баром: ${back.top}", back.top >= TOP.dp)
        assertTrue("кнопка під навігацією: ${start.bottom} з $height", start.bottom <= height - BOTTOM.dp)
    }

    @Test
    fun `останній пункт списку прокручується вище навігації`() {
        show { UnlockSettingsScreen(UnlockUiState(session = session), {}, {}, {}, {}) }
        rule.onNode(hasScrollAction()).performScrollToNode(hasText("Вийти з акаунта"))
        val height = rule.onRoot().getUnclippedBoundsInRoot().bottom
        val last = rule.onNodeWithText("Вийти з акаунта").getUnclippedBoundsInRoot()
        assertTrue("${last.bottom} з $height", last.bottom <= height - BOTTOM.dp)
        shot("unlock_settings")
    }

    @Test
    fun `перешкоди мережі видно до надсилання`() {
        val waiting = ServiceSnapshot(
            RunPhase.WAITING,
            "Сесія Xiaomi закінчилася. Увійдіть знову до надсилання, інакше заявку не розглянуть.",
            Instant.parse("2026-12-22T16:00:00Z"),
        )
        show(content = apply(AppState(settings = signedIn, snapshot = waiting), NetworkConditions(vpn = true, privateDns = true)))
        rule.onNodeWithText("Вимкніть VPN", substring = true).assertIsDisplayed()
        shot("apply_obstacles")
    }

    @Test
    fun `готовність показує всі умови й поточну затримку`() {
        show(content = apply(AppState(settings = signedIn, account = canApply, timing = timing)))
        rule.onNodeWithText("Відомих перешкод немає").assertIsDisplayed()
        shot("apply_checked")
        rule.onNodeWithText("Усі умови").performClick()
        rule.onNodeWithText("Xiaomi дозволяє подати заявку").assertIsDisplayed()
        shot("apply_readiness")
        rule.onNode(hasScrollAction()).performScrollToNode(hasText("за 64 мс до півночі"))
        rule.onNodeWithText("208 мс").assertIsDisplayed()
        shot("apply_delay")
    }

    @Test
    fun `непридатний акаунт видно без розкривання`() {
        val blocked = AccountCheck(AccountCheck.Verdict.BLOCKED, checkedAt, Instant.parse("2027-01-02T16:00:00Z"))
        show(content = apply(AppState(settings = signedIn.copy(accountRegion = "CN"), account = blocked, timing = timing)))
        rule.onNodeWithText("Потребує уваги: 2").assertIsDisplayed()
        rule.onNodeWithText("Заявки призупинено до 02.01.2027 18:00").assertIsDisplayed()
        shot("apply_not_eligible")
    }

    @Test
    fun `план каже, що робити зараз і в ніч подачі`() {
        show(content = apply(AppState(settings = signedIn, account = canApply, timing = timing)))
        rule.onNodeWithText("Заявка піде 22.12 18:00", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Весь план").performClick()
        rule.onNodeWithText("Запустіть подачу до 16:50.", substring = true).assertExists()
        shot("apply_plan")
        rule.onNode(hasScrollAction()).performScrollToNode(hasText("Готовність до подачі"))
        shot("apply_plan_end")
    }

    @Test
    fun `під час блокування план називає першу слушну ніч`() {
        val blocked = AccountCheck(AccountCheck.Verdict.BLOCKED, checkedAt, Instant.parse("2027-01-02T16:00:00Z"))
        show(content = apply(AppState(settings = signedIn, account = blocked, timing = timing)))
        rule.onNodeWithText("матиме сенс, — 02.01 18:00", substring = true).assertIsDisplayed()
    }

    @Test
    fun `після дозволу показано наступні кроки`() {
        val done = ServiceSnapshot(RunPhase.SUCCESS, "🎉 ДОЗВІЛ Є! Доступ видано до 2027/01/05")
        show(content = apply(AppState(settings = signedIn, snapshot = done)))
        rule.onNodeWithText("Що далі").assertIsDisplayed()
        shot("apply_next_steps")
    }

    @Test
    fun `без входу подання пропонує ввійти`() {
        show(content = apply(AppState()))
        rule.onNodeWithText("Увійти в Mi Account").assertIsDisplayed().assertIsEnabled()
        shot("apply_signed_out")
    }

    @Test
    fun `готовий акаунт показує відлік до квоти`() {
        show(content = apply(AppState(settings = signedIn)))
        rule.onNodeWithText("04:35:48").assertIsDisplayed()
        shot("apply_ready")
    }

    @Test
    fun `під час очікування доступна зупинка`() {
        val sent = mutableListOf<AppIntent>()
        val snapshot = ServiceSnapshot(RunPhase.WAITING, "Чекаю на вікно подання", Instant.parse("2026-12-22T15:59:59.930Z"))
        show(dark = true, content = apply(AppState(settings = signedIn, snapshot = snapshot)) { sent += it })
        rule.onNodeWithText("Подачу заплановано на 22.12 18:00", substring = true).assertIsDisplayed()
        shot("apply_waiting_dark")
        rule.onNodeWithText("Зупинити").performClick()
        assertEquals(listOf<AppIntent>(AppIntent.Stop), sent)
    }

    @Test
    fun `відповідь про ліміт пояснюється`() {
        val snapshot = ServiceSnapshot(RunPhase.ERROR, "Ліміт заявок вичерпано. Повторіть після 12/24", retryLater = true)
        show(content = apply(AppState(settings = signedIn, snapshot = snapshot)))
        rule.onNodeWithText("Це ще не відмова").assertIsDisplayed()
        rule.onNodeWithText("Зрозуміло").performClick()
        shot("apply_limit")
    }

    @Test
    fun `під час очікування видно попередню відповідь і пояснення до неї`() {
        val sent = mutableListOf<AppIntent>()
        val waiting = ServiceSnapshot(RunPhase.WAITING, "Чекаю на вікно подання", Instant.parse("2026-12-22T16:00:00Z"))
        val answer = LastAnswer(
            Instant.parse("2026-12-21T16:00:02Z").toEpochMilli(), "Ліміт заявок вичерпано. Повторіть після 12/23 (GMT+8)", unexplained = true,
        )
        show(content = apply(AppState(settings = signedIn.copy(lastAnswer = answer), snapshot = waiting)) { sent += it })
        rule.onNodeWithText("Це ще не відмова").assertIsDisplayed()
        rule.onNodeWithText("Зрозуміло").performClick()
        assertEquals(listOf<AppIntent>(AppIntent.AnswerExplained), sent)
        rule.onNodeWithText("Остання відповідь Xiaomi").assertIsDisplayed()
        shot("apply_last_answer")
    }

    @Test
    fun `помилка акаунта має пояснення, а не «це ще не відмова»`() {
        val message = "Помилка акаунта. Повторіть після 03.01.2027 (GMT+8)"
        val waiting = ServiceSnapshot(RunPhase.WAITING, "Наступну квоту пропускаю. ⛔ $message", Instant.parse("2027-01-02T16:00:00Z"))
        val answer = LastAnswer(Instant.parse("2026-12-23T16:00:02Z").toEpochMilli(), message)
        show(content = apply(AppState(settings = signedIn.copy(lastAnswer = answer), snapshot = waiting)))
        rule.onNodeWithText("Це ще не відмова").assertDoesNotExist()
        rule.onNodeWithText("Що означає «помилка акаунта»").performClick()
        shot("apply_account_error")
    }

    @Test
    fun `місцевий і пекінський час стоять поруч`() {
        show(content = apply(AppState(settings = signedIn)))
        rule.onNode(hasScrollAction()).performScrollToNode(hasText("19:24:12"))
        rule.onNodeWithText("13:24:12").assertIsDisplayed()
        rule.onNodeWithText("19:24:12").assertIsDisplayed()
    }

    @Test
    fun `налаштування заявки`() {
        val settings = signedIn.copy(
            proxyType = ProxyType.HTTP,
            httpProxy = ProxySettings(ProxyType.HTTP, "10.0.0.2", 8080),
        )
        show { ApplySettingsScreen(AppState(settings = settings, proxyStatus = "Проксі підключено"), {}, {}) }
        shot("apply_settings")
    }

    @Test
    fun `попередження веде до налаштувань фону`() {
        var opened = false
        show { ApplyScreen(AppState(settings = signedIn), {}, {}, {}, { opened = true }, backgroundReady = false) }
        shot("apply_background_warning")
        rule.onNodeWithText("Налаштувати").performClick()
        assertTrue(opened)
    }

    @Test
    fun `кожна прошивка має свої кроки`() {
        var brand by mutableStateOf("Xiaomi")
        show {
            AppScaffold("Прошивка") { item { VendorCard(VendorGuide.current(brand, brand)) } }
        }
        val expected = mapOf(
            "Xiaomi" to "HyperOS / MIUI", "samsung" to "One UI", "HUAWEI" to "EMUI / HarmonyOS", "HONOR" to "MagicOS",
            "realme" to "ColorOS / realme UI / OxygenOS", "vivo" to "Funtouch OS / OriginOS", "TECNO" to "HiOS / XOS",
            "Google" to "Android",
        )
        for ((name, system) in expected) {
            brand = name
            rule.waitForIdle()
            rule.onNodeWithText(system).assertIsDisplayed()
            shot("vendor_$name")
        }
    }

    @Test
    fun `загальні налаштування`() {
        var language = ""
        val latest = UpdateState(UpdatePhase.UP_TO_DATE, checkedAtMs = checkedAt)
        show(dark = true) {
            GeneralSettingsScreen(AppState(update = latest), "1.6.2", { language = (it as? AppIntent.SetLanguage)?.value ?: language }, {}, {})
        }
        shot("settings_dark")
        rule.onNodeWithText("English").performClick()
        assertEquals("en", language)
    }

    private val release = AppRelease(
        AppVersion(1, 6, 3), Instant.parse("2026-12-24T09:00:00Z"), "New Features\n• Check for updates in the app\nBug Fixes\n• Fix the delay earlier",
        52_161_282, "https://github.com/", null,
    )

    @Test
    fun `нову версію видно на головному екрані`() {
        val sent = mutableListOf<AppIntent>()
        show { HomeScreen(AppState(update = UpdateState(UpdatePhase.AVAILABLE, release)), {}, {}, {}, {}, "1.6.2") { sent += it } }
        rule.onNodeWithText("Встановлено 1.6.2 · 24.12.2026 · 52 МБ").assertIsDisplayed()
        rule.onNodeWithText("Що нового").performClick()
        rule.onNodeWithText("Check for updates in the app", substring = true).assertIsDisplayed()
        shot("update_available")
        rule.onNodeWithText("Завантажити й встановити").performClick()
        assertEquals(listOf<AppIntent>(AppIntent.DownloadUpdate), sent)
    }

    @Test
    fun `завантаження показує поступ, а перед подачею встановлення чекає`() {
        var state by mutableStateOf(AppState(update = UpdateState(UpdatePhase.DOWNLOADING, release, percent = 43)))
        show { HomeScreen(state, {}, {}, {}, {}, "1.6.2") }
        rule.onNodeWithText("Завантаження: 43%").assertIsDisplayed()
        shot("update_downloading")
        val soon = ServiceSnapshot(RunPhase.WAITING, "Чекаю на вікно подання", Instant.parse("2026-12-22T11:34:00Z"))
        state = AppState(update = UpdateState(UpdatePhase.READY, release), snapshot = soon)
        rule.waitForIdle()
        rule.onNodeWithText("Встановити").assertIsNotEnabled()
        state = state.copy(snapshot = soon.copy(target = Instant.parse("2026-12-22T16:00:00Z")))
        rule.waitForIdle()
        rule.onNodeWithText("Встановити").assertIsEnabled()
        shot("update_ready")
    }

    @Test
    fun `розблокування з підключеним телефоном`() {
        var started = false
        show(content = unlock(device) { started = true })
        shot("unlock_ready")
        rule.onNodeWithText("Розблокувати").performClick()
        assertTrue(started)
    }

    @Test
    fun `строк очікування показано окремо`() {
        show(dark = true, content = unlock(device.copy(error = "You must wait 71 hours", waitHours = 71)))
        rule.onNodeWithText("Залишилося чекати близько 71 год").assertIsDisplayed()
        shot("unlock_wait_dark")
    }

    @Test
    fun `стирання даних треба підтвердити`() {
        show(content = unlock(device.copy(running = true, confirm = UnlockUiState.ClearConfirm(true, ""))))
        rule.onNodeWithText("Стерти й розблокувати").assertIsDisplayed()
    }

    @Test
    fun `вхід`() {
        show {
            LoginScreen("name@example.com", "secret", "", "Введіть Xiaomi ID, email або телефон і пароль.",
                false, false, false, true, {}, {}, {}, {}, {}, {}, {})
        }
        shot("login")
    }

    @Test
    fun `журнал`() {
        DebugLog.clear()
        DebugLog.add("NTP: відповіли 4/4, найкращий RTT 28 мс")
        show { ConsoleScreen {} }
        rule.onNodeWithText("Копіювати весь журнал").assertIsDisplayed()
        shot("console")
    }

    @Test
    @Config(qualifiers = "uk-w320dp-h568dp-xhdpi", fontScale = 1.5f)
    fun `малий екран і великий шрифт`() {
        show(content = apply(AppState(settings = signedIn)))
        rule.onNodeWithText("Запустити").assertIsDisplayed()
        shot("small_large_font")
    }

    @Test
    @Config(qualifiers = "uk-w891dp-h411dp-land-xhdpi")
    fun `альбомна орієнтація`() {
        show(content = apply(AppState(settings = signedIn)))
        rule.onNodeWithText("Запустити").assertIsDisplayed()
        shot("landscape")
    }

    @Test
    fun `знімки для README трьома мовами`() {
        var language by mutableStateOf("uk")
        var page by mutableStateOf(0)
        val proxyOff = AppState(settings = signedIn, account = canApply, timing = timing)
        show {
            CompositionLocalProvider(LocalLanguage provides language) {
                when (page) {
                    0 -> HomeScreen(proxyOff, {}, {}, {}, {})
                    1 -> apply(proxyOff)()
                    2 -> unlock(device)()
                    else -> ApplySettingsScreen(proxyOff, {}, {})
                }
            }
        }
        for (code in listOf("uk", "en", "zh")) {
            listOf("home", "apply", "unlock", "settings").forEachIndexed { index, name ->
                language = code
                page = index
                rule.waitForIdle()
                shot("readme/$code-$name")
            }
        }
    }

    private companion object {
        const val TOP = 32
        const val BOTTOM = 48
    }
}
