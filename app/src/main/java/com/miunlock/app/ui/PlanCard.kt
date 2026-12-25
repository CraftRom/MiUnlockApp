package com.miunlock.app.ui

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.miunlock.app.domain.ApplyPlan
import com.miunlock.app.domain.PlanStage
import com.miunlock.app.domain.ReadyItem
import com.miunlock.app.ui.theme.AppIcons
import java.time.Duration
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Що робити, щоб отримати дозвіл: головне зараз — одразу, решта розкривається. */
@Composable
internal fun PlanCard(plan: ApplyPlan, running: Boolean, obstacles: List<ReadyItem> = emptyList()) {
    var open by rememberSaveable { mutableStateOf(false) }
    SectionCard(
        tr("Як отримати дозвіл", "How to get the permission", "如何获得资格"),
        icon = AppIcons.Plan,
        trailing = {
            TextButton(onClick = { open = !open }) {
                Text(if (open) tr("Згорнути", "Collapse", "收起") else tr("Весь план", "Full plan", "完整步骤"))
            }
        },
    ) {
        BodyText(if (running) runningText(plan) ?: nowText(plan) else nowText(plan))
        if (obstacles.isNotEmpty() && (plan.stage == PlanStage.READY || plan.stage == PlanStage.CHECK)) {
            val names = obstacles.map { item -> itemName(item).replaceFirstChar { it.lowercase() } }.joinToString(", ")
            Text(
                tr(
                    "До подачі виправте: $names. Як саме — у «Готовність до подачі».",
                    "Fix before sending: $names. See “Readiness to apply”.",
                    "提交前请处理：$names。详见“申请准备情况”。",
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        AnimatedVisibility(open) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Part(tr("Заздалегідь", "In advance", "提前准备"))
                Steps(prepareSteps())
                Part(tr("У ніч подачі", "On the night", "提交当晚"))
                Steps(nightSteps(plan))
                Part(tr("Після відповіді", "After the answer", "收到答复后"))
                Steps(afterSteps())
                Part(tr("Що шкодить", "What hurts", "不利因素"))
                harmful().forEach { BodyText("• $it") }
                BodyText(
                    tr(
                        "Квоту й рішення визначає Xiaomi. Часто потрібно кілька ночей. Частина порад — це досвід користувачів, а не правила Xiaomi.",
                        "Xiaomi sets the quota and decides. It often takes several nights. Some of this advice is user experience, not Xiaomi rules.",
                        "名额和结果由小米决定，往往需要多个晚上。部分建议来自用户经验，并非小米规定。",
                    ),
                )
            }
        }
    }
}

@Composable
private fun Part(title: String) = Text(title, style = MaterialTheme.typography.titleSmall)

/** Подачу вже запущено, кнопок «Перевірити» й «Запустити» немає; null — людині ще є що зробити. */
@Composable
private fun runningText(plan: ApplyPlan): String? {
    val night = plan.night?.atZone(ZoneId.systemDefault())?.format(NIGHT)
    return when (plan.stage) {
        PlanStage.CHECK, PlanStage.READY -> tr(
            "Зараз: нічого не натискайте. Подачу заплановано на $night, застосунок усе зробить сам.",
            "Now: there is nothing to tap. The application is planned for $night, the app does the rest.",
            "现在：无需任何操作。申请计划于 $night 提交，应用会自动完成。",
        )
        PlanStage.HOLD -> if (night == null) null else tr(
            "Зараз: зачекайте. Перша ніч, коли заявка матиме сенс, — $night. Раніше застосунок нічого не надішле.",
            "Now: wait. The first night when applying makes sense is $night. The app sends nothing earlier.",
            "现在：请等待。首个可申请的时间为 $night，应用不会提前提交。",
        )
        PlanStage.SIGN_IN, PlanStage.WRONG_REGION, PlanStage.GRANTED -> null
    }
}

@Composable
private fun nowText(plan: ApplyPlan): String {
    val night = plan.night?.atZone(ZoneId.systemDefault())?.format(NIGHT)
    return when (plan.stage) {
        PlanStage.CHECK -> tr(
            "Зараз: дізнайтеся стан акаунта кнопкою «Перевірити». Це не заявка.",
            "Now: tap “Check” to learn the account status. This is not an application.",
            "现在：点击“检查”了解账号状态，这不会提交申请。",
        )
        PlanStage.SIGN_IN -> tr("Зараз: увійдіть знову, сесія скінчилася.", "Now: sign in again, the session has expired.", "现在：会话已过期，请重新登录。")
        PlanStage.WRONG_REGION -> tr(
            "Акаунт зареєстровано в Китаї, глобальна заявка для нього не діє. Потрібен ваш акаунт, зареєстрований поза Китаєм.",
            "The account is registered in China, and the global application does not cover it. You need your own account registered outside China.",
            "该账号注册于中国大陆，国际版申请不适用。需要您本人在中国大陆以外注册的账号。",
        )
        PlanStage.HOLD -> if (night == null) {
            tr(
                "Зараз: зачекайте. Xiaomi не приймає заявок від цього акаунта й не називає строку.",
                "Now: wait. Xiaomi does not accept applications from this account and names no date.",
                "现在：请等待。小米暂不接受该账号的申请，也未说明期限。",
            )
        } else {
            tr(
                "Зараз: зачекайте. Перша ніч, коли заявка матиме сенс, — $night. Запустити можна вже: раніше застосунок нічого не надішле.",
                "Now: wait. The first night when applying makes sense is $night. You can start already: the app sends nothing earlier.",
                "现在：请等待。首个可申请的时间为 $night。可以现在启动，应用不会提前提交。",
            )
        }
        PlanStage.READY -> tr(
            "Зараз: натисніть «Запустити» завчасно. Заявка піде $night.",
            "Now: tap “Start” well in advance. The application goes out on $night.",
            "现在：请提前点击“启动”。申请将于 $night 提交。",
        )
        PlanStage.GRANTED -> tr("Дозвіл уже є: прив’яжіть акаунт до телефона.", "You already have the permission: bind the account to the phone.", "已获得资格：请将账号绑定到手机。")
    }
}

@Composable
private fun prepareSteps() = listOf(
    tr(
        "Увійдіть у цей акаунт на телефоні, який розблоковуєте, і не виходьте. Xiaomi вимагає понад 30 днів активності.",
        "Sign in to this account on the phone you are unlocking and stay signed in. Xiaomi requires over 30 days of activity.",
        "在要解锁的手机上登录该账号并保持登录。小米要求账号活跃超过 30 天。",
    ),
    tr(
        "У застосунку Xiaomi Community увійдіть у той самий акаунт і виберіть регіон Global.",
        "In the Xiaomi Community app, sign in to the same account and choose the Global region.",
        "在小米社区国际版中登录同一账号，并将地区选为 Global。",
    ),
    tr(
        "Дозвольте цьому застосунку роботу у фоні, сповіщення та точний будильник.",
        "Allow this app background work, notifications and exact alarms.",
        "允许本应用后台运行、发送通知和使用精确闹钟。",
    ),
    tr(
        "Щоденне повторення лишіть увімкненим: кожна ніч — окрема спроба.",
        "Keep the daily repeat on: every night is a separate attempt.",
        "请保持“每日重试”开启：每晚都是一次新的机会。",
    ),
)

@Composable
private fun nightSteps(plan: ApplyPlan): List<String> {
    val deadline = plan.night?.minus(START_BEFORE)?.atZone(ZoneId.systemDefault())?.format(HOUR)
    return listOf(
        if (deadline == null) {
            tr("Запустіть подачу щонайменше за годину до квоти.", "Start at least an hour before the quota opens.", "请至少提前一小时启动。")
        } else {
            tr("Запустіть подачу до $deadline.", "Start before $deadline.", "请在 $deadline 之前启动。")
        } + tr(
            " За годину застосунок сам перевірить акаунт і сесію.",
            " An hour ahead the app checks the account and the session itself.",
            "应用会提前一小时自动检查账号和会话。",
        ),
        tr(
            "Вимкніть VPN, проксі та власний DNS. Натисніть «Перевірити» через Wi-Fi, потім через мобільний інтернет: у «Момент надсилання» видно, яке з’єднання краще. Розкид важливіший за саму затримку.",
            "Turn off VPN, proxy and custom DNS. Tap “Check” over Wi-Fi, then over mobile data: “Send timing” shows which connection is better. The spread matters more than the delay itself.",
            "关闭 VPN、代理和自定义 DNS。分别在 Wi-Fi 和移动数据下点击“检查”，可在“发送时机”中比较哪个更好。波动比延迟本身更重要。",
        ),
        tr(
            "Поставте телефон на зарядку, не перемикайте мережу й не закривайте застосунок.",
            "Keep the phone charging, do not switch networks and do not close the app.",
            "保持手机充电，不要切换网络，也不要关闭应用。",
        ),
        tr(
            "Не натискайте «Подати заявку» в Xiaomi Community: ця заявка теж рахується.",
            "Do not tap “Apply for unlocking” in Xiaomi Community: that application counts too.",
            "不要在小米社区中点击“申请解锁”：该申请同样会被计数。",
        ),
    )
}

@Composable
private fun afterSteps() = listOf(
    tr(
        "«Ліміт вичерпано» — ще не остаточно. Застосунок перевірить статус одразу, приблизно за 10 хвилин і за 2 години.",
        "“Quota reached” is not final. The app checks the status at once, after about 10 minutes and after 2 hours.",
        "“名额已满”并非最终结果。应用会立即、约 10 分钟后和 2 小时后再次检查状态。",
    ),
    tr(
        "Перевірте й самі: на телефоні відкрийте Для розробників → Статус розблокування Mi і додайте акаунт. Якщо додався, дозвіл є.",
        "Check it yourself too: on the phone open Developer options → Mi Unlock status and add the account. If it is added, you have the permission.",
        "也请自行确认：在手机上打开“开发者选项 → 设备解锁状态”并绑定账号。绑定成功即表示已有资格。",
    ),
    tr(
        "Якщо акаунт додався, більше не додавайте його й не виходьте з нього: відлік почнеться заново.",
        "Once the account is added, do not add it again or sign out: the countdown would restart.",
        "绑定成功后请勿重复绑定或退出账号，否则会重新计时。",
    ),
)

@Composable
private fun harmful() = listOf(
    tr(
        "Десятки запитів поспіль, скрипти поруч із цим застосунком, подача з кількох телефонів. Користувачі пишуть, що після цього акаунт блокують приблизно на 10 днів.",
        "Dozens of requests in a row, scripts next to this app, applying from several phones. Users report that the account is then blocked for about 10 days.",
        "连续大量请求、同时运行脚本、用多台手机申请。有用户反映账号因此被限制约 10 天。",
    ),
    tr(
        "Заявки під час блокування: воно може подовжитися.",
        "Applying while blocked: the block may be extended.",
        "在限制期内申请：限制可能会延长。",
    ),
    tr(
        "Платні «розблокування» та чужі сайти, які просять пароль або токен: так втрачають акаунт.",
        "Paid “unlocks” and sites asking for your password or token: that is how accounts are lost.",
        "付费“解锁”以及索要密码或令牌的网站：可能导致账号被盗。",
    ),
)

/** Пункт про прив’язку — в меню розробника; на інших телефонах його немає. */
@Composable
internal fun DeveloperOptionsButton() {
    if (!Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)) return
    val context = LocalContext.current
    OutlinedButton(onClick = { openDeveloperOptions(context) }, modifier = Modifier.fillMaxWidth()) {
        Text(tr("Відкрити «Для розробників»", "Open Developer options", "打开开发者选项"))
    }
    BodyText(
        tr(
            "Якщо меню не відкрилося, у розділі «Про телефон» сім разів натисніть на версію прошивки.",
            "If the menu does not open, tap the firmware version seven times in “About phone”.",
            "如无法打开，请在“关于手机”中连续点击系统版本七次。",
        ),
    )
}

private fun openDeveloperOptions(context: Context) {
    runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
}

private val START_BEFORE: Duration = Duration.ofMinutes(70)
private val NIGHT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM HH:mm")
private val HOUR: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
