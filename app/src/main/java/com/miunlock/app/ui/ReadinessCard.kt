package com.miunlock.app.ui

import android.content.Context
import android.os.Build
import android.telephony.TelephonyManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.miunlock.app.domain.AccountCheck
import com.miunlock.app.domain.AppState
import com.miunlock.app.domain.LinkGrade
import com.miunlock.app.domain.LinkTiming
import com.miunlock.app.domain.LinkTip
import com.miunlock.app.domain.NetworkConditions
import com.miunlock.app.domain.PowerState
import com.miunlock.app.domain.ReadinessFacts
import com.miunlock.app.domain.ReadyCheck
import com.miunlock.app.domain.ReadyItem
import com.miunlock.app.domain.ReadyLevel
import com.miunlock.app.domain.Transport
import com.miunlock.app.domain.linkTips
import com.miunlock.app.ui.theme.AppIcons
import com.miunlock.app.ui.theme.statusColors
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

/** Що відомо про сам телефон; дозволів для цього не треба. */
data class PhoneFacts(val firmwareRegion: String = "", val simReady: Boolean? = null) {
    companion object {
        fun read(context: Context) = PhoneFacts(
            firmwareRegion = if (Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)) {
                ReadinessFacts.firmwareRegion(Build.VERSION.INCREMENTAL.orEmpty())
            } else {
                ""
            },
            simReady = context.getSystemService(TelephonyManager::class.java)?.let { it.simState == TelephonyManager.SIM_STATE_READY },
        )
    }
}

@Composable
internal fun rememberPhoneFacts(): PhoneFacts {
    val context = LocalContext.current
    return remember { PhoneFacts.read(context) }
}

internal fun readiness(state: AppState, network: NetworkConditions, power: PowerState, backgroundReady: Boolean, phone: PhoneFacts) = ReadinessFacts(
    account = state.account,
    region = state.settings.accountRegion,
    session = state.settings.session,
    network = network,
    timing = state.timing,
    links = state.links,
    power = power,
    backgroundReady = backgroundReady,
    firmwareRegion = phone.firmwareRegion,
    simReady = phone.simReady,
)

/** Усі відомі умови подачі: перешкоди видно одразу, решта розкривається. */
@Composable
internal fun ReadinessCard(facts: ReadinessFacts, now: Instant, running: Boolean, onSettings: () -> Unit) {
    val checks = facts.checks(now)
    val obstacles = checks.filter { it.level == ReadyLevel.PROBLEM || it.level == ReadyLevel.WARNING }
    val unknown = checks.any { it.level == ReadyLevel.UNKNOWN }
    var open by rememberSaveable { mutableStateOf(false) }
    val summary = when {
        obstacles.isNotEmpty() -> tr("Потребує уваги: ", "Needs attention: ", "需要留意：") + obstacles.size
        // Під час очікування кнопки «Перевірити» немає: служба перевіряє сама.
        unknown && running -> tr("Перевірено ще не все", "Not everything is checked yet", "尚未全部检查")
        unknown -> tr("Перевірено не все: натисніть «Перевірити»", "Not everything is checked: tap “Check”", "尚未全部检查：请点击“检查”")
        else -> tr("Відомих перешкод немає", "No known obstacles", "未发现已知障碍")
    }
    SectionCard(
        tr("Готовність до подачі", "Readiness to apply", "申请准备情况"),
        icon = if (obstacles.isEmpty()) AppIcons.Ready else AppIcons.NotReady,
        trailing = {
            TextButton(onClick = { open = !open }) {
                Text(if (open) tr("Згорнути", "Collapse", "收起") else tr("Усі умови", "All conditions", "全部条件"))
            }
        },
    ) {
        BodyText(summary)
        obstacles.forEach { ReadyRow(it, facts, now, onSettings) }
        AnimatedVisibility(open) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                (checks - obstacles.toSet()).forEach { ReadyRow(it, facts, now, onSettings) }
                ManualConditions()
            }
        }
    }
}

@Composable
private fun ReadyRow(check: ReadyCheck, facts: ReadinessFacts, now: Instant, onSettings: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val (icon, tint) = when (check.level) {
        ReadyLevel.OK -> AppIcons.Done to MaterialTheme.statusColors.success
        ReadyLevel.PROBLEM -> AppIcons.Error to colors.error
        ReadyLevel.WARNING -> AppIcons.Warning to colors.tertiary
        ReadyLevel.UNKNOWN -> AppIcons.Unknown to colors.onSurfaceVariant
        ReadyLevel.INFO -> AppIcons.About to colors.onSurfaceVariant
    }
    Row(Modifier.fillMaxWidth()) {
        Icon(icon, levelName(check.level), Modifier.padding(end = 12.dp), tint = tint)
        Column(Modifier.weight(1f)) {
            Text(itemName(check.item), style = MaterialTheme.typography.bodyLarge)
            BodyText(detail(check, facts, now))
            if (check.item == ReadyItem.BACKGROUND && check.level != ReadyLevel.OK) {
                TextButton(onClick = onSettings) { Text(tr("Налаштувати", "Set up", "去设置")) }
            }
        }
    }
}

@Composable
private fun levelName(level: ReadyLevel) = when (level) {
    ReadyLevel.OK -> tr("Гаразд", "OK", "正常")
    ReadyLevel.PROBLEM -> tr("Перешкода", "Obstacle", "障碍")
    ReadyLevel.WARNING -> tr("Може завадити", "May interfere", "可能有影响")
    ReadyLevel.UNKNOWN -> tr("Не перевірено", "Not checked", "未检查")
    ReadyLevel.INFO -> tr("До відома", "For information", "供参考")
}

@Composable
internal fun itemName(item: ReadyItem) = when (item) {
    ReadyItem.ACCOUNT -> tr("Стан акаунта", "Account status", "账号状态")
    ReadyItem.REGION -> tr("Регіон акаунта", "Account region", "账号地区")
    ReadyItem.SESSION -> tr("Сесія Xiaomi", "Xiaomi session", "小米会话")
    ReadyItem.NETWORK -> tr("Мережа", "Network", "网络")
    ReadyItem.DELAY -> tr("Затримка до Xiaomi", "Delay to Xiaomi", "到小米的延迟")
    ReadyItem.CLOCK -> tr("Точний час", "Exact time", "精确时间")
    ReadyItem.BACKGROUND -> tr("Робота у фоні", "Background work", "后台运行")
    ReadyItem.POWER -> tr("Живлення", "Power", "电源")
    ReadyItem.FIRMWARE -> tr("Прошивка телефона", "Phone firmware", "手机固件")
    ReadyItem.SIM -> tr("SIM-картка", "SIM card", "SIM 卡")
}

@Composable
private fun detail(check: ReadyCheck, facts: ReadinessFacts, now: Instant): String = when (check.item) {
    ReadyItem.ACCOUNT -> accountDetail(facts.account)
    ReadyItem.REGION -> regionDetail(facts.region)
    ReadyItem.SESSION -> sessionDetail(facts, now)
    ReadyItem.NETWORK -> networkDetail(facts)
    ReadyItem.DELAY -> facts.timing?.let { timing ->
        val tips = linkTips(timing, facts.network, facts.links).map { tipText(it) }
        (listOf("${gradeName(timing.grade)}: ${linkNumbers(timing)}") + tips).joinToString("\n")
    } ?: notChecked()
    ReadyItem.CLOCK -> clockDetail(facts.timing)
    ReadyItem.BACKGROUND -> if (check.level == ReadyLevel.OK) tr("Дозволено", "Allowed", "已允许") else tr(
        "Телефон може зупинити очікування. Дозвольте роботу у фоні.",
        "The phone may stop the wait. Allow background work.",
        "手机可能会中止等待，请允许后台运行。",
    )
    ReadyItem.POWER -> powerDetail(facts.power)
    ReadyItem.FIRMWARE -> firmwareDetail(facts.firmwareRegion)
    ReadyItem.SIM -> if (facts.simReady == true) tr("Працює", "Ready", "可用") else tr(
        "Для заявки не потрібна. Без SIM і мобільного інтернету акаунт потім не прив’язати до телефона.",
        "Not needed to apply. Without a SIM and mobile data, the account cannot be bound to the phone later.",
        "申请时不需要。但之后绑定账号和手机时需要 SIM 卡和移动数据。",
    )
}

@Composable
private fun notChecked() = tr("Ще не перевірено", "Not checked yet", "尚未检查")

@Composable
private fun ms() = tr("мс", "ms", "毫秒")

@Composable
private fun accountDetail(account: AccountCheck?): String {
    val until = account?.blockedUntil?.atZone(ZoneId.systemDefault())?.format(MOMENT)
    return when (account?.verdict) {
        AccountCheck.Verdict.GRANTED -> tr("Дозвіл уже є", "Permission already granted", "已获得资格")
        AccountCheck.Verdict.CAN_APPLY -> tr("Xiaomi дозволяє подати заявку", "Xiaomi allows applying", "小米允许提交申请")
        AccountCheck.Verdict.TOO_NEW -> tr("Акаунту менше 30 днів", "The account is less than 30 days old", "账号注册不足 30 天")
        AccountCheck.Verdict.BLOCKED -> if (until == null) {
            tr("Заявки призупинено", "Applications are paused", "申请已暂停")
        } else {
            tr("Заявки призупинено до ", "Applications are paused until ", "申请已暂停至 ") + until
        }
        null, AccountCheck.Verdict.UNKNOWN, AccountCheck.Verdict.NEEDS_LOGIN -> notChecked()
    }
}

@Composable
private fun regionDetail(region: String) = when (region.uppercase()) {
    "" -> tr(
        "Xiaomi ще не назвала. Дізнаюся під час перевірки або нового входу.",
        "Not reported by Xiaomi yet. It is read during a check or a new sign-in.",
        "小米尚未返回，将在检查或重新登录时获取。",
    )
    ReadinessFacts.MAINLAND -> tr(
        "Китай. Заявка в глобальній спільноті діє лише для акаунтів, зареєстрованих поза Китаєм.",
        "China. The global community accepts only accounts registered outside China.",
        "中国。国际版社区仅接受在中国境外注册的账号。",
    )
    ReadinessFacts.INDIA -> tr(
        "Індія. Користувачі повідомляють про часті помилки акаунта в цьому регіоні.",
        "India. Users report frequent account errors in this region.",
        "印度。有用户反映该地区账号经常报错。",
    )
    else -> region.uppercase()
}

@Composable
private fun sessionDetail(facts: ReadinessFacts, now: Instant): String {
    val session = facts.session
    val expires = session.expiresAtMs
    return when {
        facts.account?.verdict == AccountCheck.Verdict.NEEDS_LOGIN || (session.isExpired(now.toEpochMilli()) && !session.canRenew) ->
            tr("Скінчилася. Увійдіть знову.", "Expired. Sign in again.", "已过期，请重新登录。")
        session.isExpired(now.toEpochMilli()) -> tr(
            "Строк минув. Застосунок відновить її сам, без пароля: зараз або за годину до подачі.",
            "Expired. The app renews it by itself, without a password: now or an hour before sending.",
            "已过期。应用会自动免密续期：现在或提交前一小时。",
        )
        session.refused -> tr(
            "Xiaomi не продовжує її без пароля. Увійдіть знову до подачі.",
            "Xiaomi does not renew it without a password. Sign in again before sending.",
            "小米拒绝免密续期，请在提交前重新登录。",
        )
        !session.renewable -> tr(
            "Дані введено вручну: продовжити сесію без входу не вийде.",
            "Entered manually: the session cannot be renewed without signing in.",
            "手动填写的数据：无法免登录续期。",
        )
        expires != null -> tr("Діє до ", "Valid until ", "有效期至 ") +
            Instant.ofEpochMilli(expires).atZone(ZoneId.systemDefault()).format(MOMENT) + ". " + renewal()
        else -> session.obtainedAtMs?.let {
            val hours = Duration.between(Instant.ofEpochMilli(it), now).toHours().coerceAtLeast(0)
            tr("Отримано $hours год тому, строку Xiaomi не називає. ", "Obtained $hours h ago, Xiaomi does not name the term. ", "$hours 小时前获取，小米未说明有效期。")
        }.orEmpty() + renewal()
    }
}

@Composable
private fun renewal() = tr(
    "За годину до подачі продовжиться автоматично, якщо треба.",
    "It is renewed automatically an hour before sending if needed.",
    "如有需要，将在提交前一小时自动续期。",
)

@Composable
private fun networkDetail(facts: ReadinessFacts): String = listOfNotNull(
    tr("Немає інтернету: увімкніть його до надсилання.", "No internet: turn it on before sending.", "没有网络：请在提交前联网。")
        .takeIf { facts.network.offline },
    tr(
        "Мережа просить увійти на своїй сторінці. Зробіть це або ввімкніть іншу мережу.",
        "The network asks you to sign in on its page. Do it or switch to another network.",
        "该网络需要在网页上登录，请完成登录或切换网络。",
    ).takeIf { facts.network.captive },
    tr(
        "Android не підтвердив, що в цій мережі є інтернет. Перевірте її або ввімкніть іншу.",
        "Android has not confirmed internet access on this network. Check it or switch to another one.",
        "系统未能确认该网络可访问互联网，请检查或切换网络。",
    ).takeIf { facts.network.unverified && !facts.network.captive },
    tr(
        "Мобільний інтернет вимкнено або немає SIM: заявка піде через Wi-Fi.",
        "Mobile data is off or there is no SIM: the application will go over Wi-Fi.",
        "移动数据已关闭或没有 SIM 卡：申请将通过 Wi-Fi 发送。",
    ).takeIf { facts.network.mobileMissing },
    tr("Вимкніть VPN: через нього Xiaomi відповідає помилкою акаунта.", "Turn off the VPN: it makes Xiaomi answer with an account error.", "请关闭 VPN：否则小米可能返回账号错误。")
        .takeIf { facts.network.vpn },
    tr("Поверніть приватний DNS у режим «Автоматично».", "Set Private DNS back to “Automatic”.", "请将私人 DNS 改回“自动”。")
        .takeIf { facts.network.privateDns },
    tr(
        "Проксі стоїть у локальній мережі: дозвольте доступ до неї в налаштуваннях заявки.",
        "The proxy is on the local network: allow access to it in the application settings.",
        "代理位于本地网络：请在申请设置中允许访问本地网络。",
    ).takeIf { facts.network.proxyBlocked },
    tr("Вимкніть проксі, якщо без нього Xiaomi доступна.", "Turn off the proxy if Xiaomi is reachable without it.", "如可直连小米，请关闭代理。")
        .takeIf { facts.network.proxy },
).joinToString("\n").ifEmpty { tr("Інтернет є, VPN, проксі й власного DNS немає", "Online, no VPN, proxy or custom DNS", "已联网，未使用 VPN、代理或自定义 DNS") }

@Composable
private fun powerDetail(power: PowerState): String = listOfNotNull(
    power.percent?.takeIf { power.isLow }?.let {
        tr("Заряду лишилося $it%. Поставте телефон на зарядку.", "Battery at $it%. Plug the phone in.", "电量剩余 $it%，请接上充电器。")
    },
    tr(
        "Вимкніть режим енергозбереження: він обмежує мережу й роботу у фоні.",
        "Turn off power saving: it restricts the network and background work.",
        "请关闭省电模式：它会限制网络和后台运行。",
    ).takeIf { power.saver },
).joinToString("\n").ifEmpty {
    if (power.charging) tr("Телефон заряджається", "The phone is charging", "正在充电") else tr("Заряду достатньо", "The charge is sufficient", "电量充足")
}

@Composable
private fun clockDetail(timing: LinkTiming?): String {
    if (timing == null) return notChecked()
    val drift = timing.phoneClockMs ?: return tr(
        "Сервери часу не відповідають: момент надсилання буде приблизним.",
        "Time servers do not answer: the sending moment will be approximate.",
        "时间服务器无响应：发送时刻将不够精确。",
    )
    val size = "${abs(drift)} ${ms()}"
    return when {
        abs(drift) < NOTICEABLE_MS -> tr("Годинник телефона точний", "The phone clock is accurate", "手机时间准确")
        drift > 0 -> tr("Годинник телефона поспішає на $size, поправку враховано", "The phone clock is $size fast, this is corrected", "手机时间快 $size，已校正")
        else -> tr("Годинник телефона відстає на $size, поправку враховано", "The phone clock is $size slow, this is corrected", "手机时间慢 $size，已校正")
    }
}

@Composable
private fun firmwareDetail(region: String) = when (region) {
    "" -> tr(
        "Визначити не вдалося. Потрібна офіційна глобальна прошивка на телефоні не для ринку Китаю.",
        "Could not be determined. The phone must be a non-China model with official global firmware.",
        "无法识别。需要非中国大陆版手机及官方国际版固件。",
    )
    ReadinessFacts.MAINLAND -> tr(
        "Китайська. Якщо розблоковуєте цей телефон, глобальна заявка для нього не діє.",
        "Chinese. If this is the phone you unlock, the global application does not cover it.",
        "中国版。如需解锁本机，国际版申请不适用。",
    )
    else -> tr("Регіон прошивки: ", "Firmware region: ", "固件地区：") + region
}

/** Те, чого застосунок побачити не може: чесно лишаємо людині. */
@Composable
private fun ManualConditions() {
    Text(tr("Перевірте самі", "Check yourself", "请自行确认"), style = MaterialTheme.typography.titleSmall)
    Steps(
        listOf(
            tr(
                "У цей самий акаунт увійдено на телефоні понад 30 днів, і ви з нього не виходили.",
                "The same account has been signed in on the phone for over 30 days without signing out.",
                "同一账号已在手机上连续登录超过 30 天，期间未退出。",
            ),
            tr(
                "Цього року з акаунта ще не розблоковували інший телефон. З 2025 року повідомляють про ліміт — один на рік.",
                "No other phone was unlocked with this account this year. Since 2025 a limit of one per year has been reported.",
                "该账号今年未解锁过其他手机。据报道，自 2025 年起每年限一台。",
            ),
            tr(
                "Після дозволу розблокуйте телефон до вказаної дати.",
                "After the permission is granted, unlock the phone before the date shown.",
                "获得资格后，请在所示日期前完成解锁。",
            ),
        ),
    )
}

@Composable
private fun gradeName(grade: LinkGrade) = when (grade) {
    LinkGrade.EXCELLENT -> tr("Відмінне з’єднання", "Excellent connection", "连接极佳")
    LinkGrade.GOOD -> tr("Добре з’єднання", "Good connection", "连接良好")
    LinkGrade.FAIR -> tr("Нестійке з’єднання", "Unsteady connection", "连接不稳定")
    LinkGrade.POOR -> tr("Погане з’єднання", "Poor connection", "连接较差")
}

@Composable
private fun linkNumbers(timing: LinkTiming): String = listOfNotNull(
    "${timing.rttMs} ${ms()}",
    tr("розкид", "spread", "波动") + " ${timing.jitterMs} ${ms()}",
    (tr("втрачено", "lost", "丢失") + " ${timing.lossPercent}%").takeIf { timing.lost > 0 },
).joinToString(", ")

@Composable
private fun networkName(transport: Transport) = when (transport) {
    Transport.WIFI -> "Wi-Fi"
    Transport.CELLULAR -> tr("мобільний інтернет", "mobile data", "移动数据")
    Transport.ETHERNET -> tr("кабель", "Ethernet", "有线网络")
    Transport.OTHER -> tr("інша мережа", "another network", "其他网络")
}

@Composable
private fun tipText(tip: LinkTip): String = when (tip) {
    LinkTip.Remeasure -> tr(
        "Мережу змінено після заміру. Виміряйте знову.",
        "The network has changed since the measurement. Measure again.",
        "测量后网络已更换，请重新测量。",
    )
    is LinkTip.Switch -> {
        val name = tip.better.transport?.let { networkName(it) }.orEmpty()
        val numbers = linkNumbers(tip.better)
        val how = if (tip.better.transport == Transport.CELLULAR) {
            tr(
                " Wi-Fi можна не вимикати: увімкніть «Подавати через мобільний інтернет» у налаштуваннях заявки.",
                " You can keep Wi-Fi on: turn on “Apply over mobile data” in the application settings.",
                "无需关闭 Wi-Fi：在申请设置中开启“通过移动数据申请”。",
            )
        } else {
            ""
        }
        tr("Краще перейти на $name: там $numbers.", "Better switch to $name: $numbers there.", "建议切换到$name：$numbers。") + how
    }
    LinkTip.WeakSignal -> tr("Слабкий сигнал Wi-Fi: піднесіть телефон до роутера.", "Weak Wi-Fi signal: move the phone closer to the router.", "Wi-Fi 信号弱：请靠近路由器。")
    LinkTip.SlowBand -> tr("Wi-Fi працює на 2,4 ГГц. Якщо роутер має мережу 5 ГГц, виберіть її.", "Wi-Fi is on 2.4 GHz. If the router has a 5 GHz network, choose it.", "当前为 2.4 GHz Wi-Fi，如路由器支持 5 GHz，请选择 5 GHz。")
    is LinkTip.Compare -> networkName(tip.with).let {
        tr("Для порівняння ввімкніть $it і виміряйте ще раз.", "To compare, turn on $it and measure again.", "请切换到${it}后再次测量以作比较。")
    }
}

/** Якість з’єднання, поради до неї та випередження, з яким піде заявка. */
@Composable
internal fun LiveDelay(facts: ReadinessFacts, manualAdvanceMs: Int?) {
    val timing = facts.timing
    if (timing == null) {
        BodyText(tr("Затримку ще не виміряно.", "The delay has not been measured yet.", "尚未测量延迟。"))
        return
    }
    val unit = ms()
    val color = when (timing.grade) {
        LinkGrade.EXCELLENT, LinkGrade.GOOD -> MaterialTheme.statusColors.success
        LinkGrade.FAIR -> MaterialTheme.colorScheme.tertiary
        LinkGrade.POOR -> MaterialTheme.colorScheme.error
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(AppIcons.Signal, null, tint = color)
        Text(gradeName(timing.grade), style = MaterialTheme.typography.titleSmall, color = color)
    }
    timing.transport?.let { Fact(tr("Мережа", "Network", "网络"), networkName(it)) }
    Fact(tr("Затримка туди й назад", "Round trip", "往返延迟"), "${timing.rttMs} $unit")
    Fact(tr("Розкид", "Spread", "波动"), "${timing.jitterMs} $unit")
    if (timing.lost > 0) Fact(tr("Втрачено запитів", "Requests lost", "丢失请求"), "${timing.lossPercent}%")
    Fact(
        tr("Заявка піде", "Sending", "发送时刻"),
        (manualAdvanceMs ?: timing.advanceMs).let {
            if (it >= 0) tr("за $it мс до півночі", "$it ms before midnight", "零点前 $it 毫秒") else tr("через ${-it} мс після півночі", "${-it} ms after midnight", "零点后 ${-it} 毫秒")
        },
    )
    timing.clockShiftMs?.let { Fact(tr("Поправка на годинник Xiaomi", "Xiaomi clock correction", "小米时钟校正"), "$it $unit") }
    Fact(tr("Виміряно", "Measured", "测量时间"), Instant.ofEpochMilli(timing.atMs).atZone(ZoneId.systemDefault()).format(SECONDS))
    facts.links.values.filter { it.transport != timing.transport }.forEach { other ->
        other.transport?.let { Fact(tr("Для порівняння: ", "For comparison: ", "对比：") + networkName(it), linkNumbers(other)) }
    }
    linkTips(timing, facts.network, facts.links).forEach { BodyText("• ${tipText(it)}") }
}

@Composable
private fun Fact(name: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        BodyText(name, Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"))
    }
}

private const val NOTICEABLE_MS = 50L
private val MOMENT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
private val SECONDS: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
