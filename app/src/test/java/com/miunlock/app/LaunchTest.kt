package com.miunlock.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import com.miunlock.app.auth.MiLoginActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Справжні activity зі справжнім станом: запуск і перехід між усіма екранами. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "uk-w411dp-h891dp-xhdpi")
class LaunchTest {
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private fun open(description: String) = rule.onNodeWithContentDescription(description).performClick()
    private fun title(text: String) = rule.onNodeWithText(text).assertIsDisplayed()

    @Test
    fun `усі екрани відкриваються і ведуть назад`() {
        rule.waitUntil(5_000) { runCatching { title("Подання заявки") }.isSuccess }
        open("Налаштування")
        title("Мова")
        open("Назад")
        open("Журнал")
        title("Копіювати весь журнал")
        open("Назад")
        rule.onNodeWithText("Подання заявки").performClick()
        title("Наступна квота")
        open("Налаштування")
        title("Робота у фоні")
        open("Назад")
        title("Наступна квота")
        open("Назад")
        rule.onNodeWithText("Розблокування завантажувача").performClick()
        rule.onNodeWithText("Зрозуміло").performClick()
        title("Як підключити")
        open("Налаштування")
        title("Зона сервера")
        open("Назад")
        open("Назад")
        title("Подання заявки")
    }

    @Test
    fun `вікно входу відкривається`() {
        ActivityScenario.launch(MiLoginActivity::class.java).use { scenario ->
            scenario.recreate()
            scenario.onActivity { check(!it.isFinishing) }
        }
    }
}
