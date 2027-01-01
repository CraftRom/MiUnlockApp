package com.miunlock.app.ui

/** Переклад повідомлень служби: вони зберігаються українською і перекладаються під час показу. */
internal fun localizedMessage(message: String, language: String): String {
    if (language == "zh") return localizedMessageZh(message)
    if (language != "en") return message
    if (message.contains(". Випередження: ")) {
        val (status, measurement) = message.split(". Випередження: ", limit = 2)
        return buildString {
            append(localizedMessage(status, "en"))
            append(". Advance: ")
            append(measurement.replace("середній RTT", "average RTT").replace("мс", "ms"))
        }
    }
    return when {
        message.startsWith("Випередження: ") ->
            "Advance: ${message.removePrefix("Випередження: ").replace("мс", "ms")}"
        message.startsWith("Дозвіл є · випередження ") ->
            "Permission granted · advance ${message.removePrefix("Дозвіл є · випередження ").replace("мс", "ms")}"
        message.startsWith("Залишилося ") && message.contains(" год · випередження ") -> {
            val (hours, adv) = message.removePrefix("Залишилося ").split(" год · випередження ", limit = 2)
            "$hours h left · advance ${adv.replace("мс", "ms")}"
        }
        message.startsWith("⏳ Дозвіл є, залишилося ") ->
            "⏳ Permission granted, ${message.removePrefix("⏳ Дозвіл є, залишилося ").replace(" год", " h")} left"
        message == "🎉 ДОЗВІЛ Є — можна розблокувати" ->
            "🎉 PERMISSION GRANTED — ready to unlock"
        message.startsWith("🎉 ДОЗВІЛ Є! Доступ видано до ") ->
            "🎉 PERMISSION GRANTED! Access granted until ${message.removePrefix("🎉 ДОЗВІЛ Є! Доступ видано до ")}"
        message.startsWith("🎉 ДОЗВІЛ Є! Доступ до розблокування видано до ") ->
            "🎉 PERMISSION GRANTED! Unlock access granted until ${message.removePrefix("🎉 ДОЗВІЛ Є! Доступ до розблокування видано до ")}"
        message.startsWith("🎉 ДОЗВІЛ Є! ") ->
            "🎉 PERMISSION GRANTED! ${localizedMessage(message.removePrefix("🎉 ДОЗВІЛ Є! "), "en")}"

        message == "📋 Заявку не подано — можна подавати" ->
            "📋 No application yet — you can apply"
        message == "⛔ Акаунт створено менше 30 днів тому" ->
            "⛔ The account was created less than 30 days ago"
        message.startsWith("⛔ Помилка акаунта. Повторіть після ") ->
            "⛔ Account error. Retry after ${message.removePrefix("⛔ Помилка акаунта. Повторіть після ")}"

        message.startsWith("Доступ до розблокування вже отримано до ") ->
            "Unlock access is already available until ${message.removePrefix("Доступ до розблокування вже отримано до ")}"
        // Xiaomi не подтвердил результат: показываем фактический статус.
        message.startsWith("Xiaomi не підтвердила заявку. Статус акаунта: ") ->
            "Xiaomi did not confirm the application. Account status: " +
                localizedMessage(message.removePrefix("Xiaomi не підтвердила заявку. Статус акаунта: "), "en")
        message.startsWith("Xiaomi не підтвердила заявку. ") ->
            "Xiaomi did not confirm the application. " +
                localizedMessage(message.removePrefix("Xiaomi не підтвердила заявку. "), "en")
        message.startsWith("Xiaomi не назвала результат (") ->
            "Xiaomi did not report a result (${message.removePrefix("Xiaomi не назвала результат (").substringBefore(")")}). Checking account status…"
        message.startsWith("Xiaomi повернула незнайомий статус (") ->
            "Xiaomi returned an unknown status (${message.removePrefix("Xiaomi повернула незнайомий статус (").substringBefore(")")}). Check the application in Mi Community"
        message.startsWith("Помилка акаунта. Повторіть після ") ->
            "Account error. Retry after ${message.removePrefix("Помилка акаунта. Повторіть після ")}"
        message.startsWith("Ліміт заявок вичерпано. Повторіть після ") ->
            "Application limit reached. Retry after ${message.removePrefix("Ліміт заявок вичерпано. Повторіть після ")}"
        message.startsWith("Помилка перевірки: ") ->
            "Check failed: ${message.removePrefix("Помилка перевірки: ")}"
        message.startsWith("Помилка проксі: ") ->
            "Proxy error: ${message.removePrefix("Помилка проксі: ")}"
        message.startsWith("Подам знову, коли мине блокування. ") ->
            "Will apply again once the block ends. ${localizedMessage(message.removePrefix("Подам знову, коли мине блокування. "), "en")}"
        message.startsWith("Повторю завтра. ") ->
            "Will retry tomorrow. ${localizedMessage(message.removePrefix("Повторю завтра. "), "en")}"
        message.startsWith("До надсилання: ") ->
            "Until sending: ${message.removePrefix("До надсилання: ")}"
        message.startsWith("Мережева спроба ") ->
            "Network attempt ${message.removePrefix("Мережева спроба ")}"
        message.startsWith("Помилка: ") ->
            "Error: ${message.removePrefix("Помилка: ")}"

        message == "Підготовка…" -> "Preparing…"
        message == "Готово до запуску" -> "Ready to start"
        message == "Перевіряю стан акаунта…" -> "Checking account status…"
        message == "Перевіряю фактичний статус акаунта…" -> "Checking actual account status…"
        message == "Чекаю на вікно подання" -> "Waiting for submission window"
        message == "Прогріваю з’єднання…" -> "Warming up connection…"
        message == "Надсилаю заявку…" -> "Submitting request…"
        message == "Зупинено" -> "Stopped"
        message == "Зупинено користувачем" -> "Stopped by user"
        message == "Мережева помилка" -> "Network error"
        message == "Дані збережено локально" -> "Data saved locally"
        message == "Спочатку вкажіть serviceToken і deviceId" -> "Enter serviceToken and deviceId first"
        message == "Спочатку вкажіть дані акаунта" -> "Enter account details first"
        message == "Можна подати заявку" -> "You can submit an application"
        message == "Акаунт створено менше 30 днів тому" -> "The account was created less than 30 days ago"
        message == "Заявку успішно подано" -> "Application submitted successfully"
        message == "Доступ успішно отримано! (Xiaomi повернула відповідь про ліміт, але доступ активовано)" -> "Access granted! (Xiaomi returned quota error, but access is active)"
        message == "Xiaomi не підтвердила заявку явно. Перевіряю статус акаунта…" -> "Xiaomi did not confirm the application explicitly. Checking account status…"
        message == "Порожня відповідь сервера" -> "Empty server response"
        message == "Невідома відповідь Xiaomi" -> "Unknown Xiaomi response"
        message.startsWith("Наступну квоту пропускаю. ") ->
            "Skipping the next quota. ${localizedMessage(message.removePrefix("Наступну квоту пропускаю. "), "en")}"
        message.startsWith("Сесія Xiaomi закінчилася.") ->
            "The Xiaomi session has expired. Sign in again before sending, or the application will not be considered."
        message.startsWith("Немає інтернету.") -> "No internet. Connect before sending."
        message == "Телефон зупинив застосунок, і вікно подання пропущено. Чекаю на наступне." ->
            "The phone stopped the app and the window was missed. Waiting for the next one."
        message.startsWith("Мережа Wi-Fi просить увійти") ->
            "The Wi-Fi network asks you to sign in on its page. Do it or switch to another network before sending."
        message.startsWith("Заряду лишилося ") ->
            "Battery at ${message.removePrefix("Заряду лишилося ").substringBefore("%")}%. Plug the phone in before sending."
        message.startsWith("Вимкніть режим енергозбереження") ->
            "Turn off power saving before sending: it restricts background network access."
        message.startsWith("Проксі стоїть у локальній мережі") ->
            "The proxy is on the local network, but access to it is not allowed. Allow it in the application settings."
        message.startsWith("Мобільний інтернет недоступний") ->
            "Mobile data is unavailable, so the application will go over Wi-Fi. Turn it on if you want to apply over it."
        message.startsWith("Android не дозволив роботу у фоні.") ->
            "Android did not allow background work. Open the app and start again."
        message.startsWith("Вимкніть VPN і приватний DNS") ->
            "Turn off VPN and Private DNS before sending: Xiaomi may reject the application because of them."
        message == "Відповіді ще немає. За хвилину перевірю знову…" -> "No verdict yet. Checking again in a minute…"
        message == "Помилка параметрів" -> "Invalid parameters"
        message == "Потрібен повторний вхід" -> "Sign in again required"
        message == "Акаунт заблоковано" -> "Account is blocked"
        message == "Проксі недоступний" -> "Proxy unavailable"
        message == "Проксі підключено" -> "Proxy connected"
        message == "Проксі не перевірено" -> "Proxy not verified"
        else -> message
    }
}

private fun localizedMessageZh(message: String): String {
    if (message.contains(". Випередження: ")) {
        val (status, measurement) = message.split(". Випередження: ", limit = 2)
        return buildString {
            append(localizedMessageZh(status))
            append("。提前量：")
            append(measurement.replace("середній RTT", "平均 RTT").replace("мс", "ms"))
        }
    }
    return when {
        message.startsWith("Випередження: ") ->
            "提前量：${message.removePrefix("Випередження: ").replace("мс", "ms")}"
        message.startsWith("Дозвіл є · випередження ") ->
            "已获解锁资格 · 提前量 ${message.removePrefix("Дозвіл є · випередження ").replace("мс", "ms")}"
        message.startsWith("Залишилося ") && message.contains(" год · випередження ") -> {
            val (hours, adv) = message.removePrefix("Залишилося ").split(" год · випередження ", limit = 2)
            "还需等待 $hours 小时 · 提前量 ${adv.replace("мс", "ms")}"
        }
        message.startsWith("⏳ Дозвіл є, залишилося ") ->
            "⏳ 已获解锁资格，还需等待 ${message.removePrefix("⏳ Дозвіл є, залишилося ").replace(" год", " 小时")}"
        message == "🎉 ДОЗВІЛ Є — можна розблокувати" ->
            "🎉 已获解锁资格 — 可以开始解锁"
        message.startsWith("🎉 ДОЗВІЛ Є! Доступ видано до ") ->
            "🎉 已获解锁资格！有效期至 ${message.removePrefix("🎉 ДОЗВІЛ Є! Доступ видано до ")}"
        message.startsWith("🎉 ДОЗВІЛ Є! Доступ до розблокування видано до ") ->
            "🎉 已获解锁资格！解锁权限有效期至 ${message.removePrefix("🎉 ДОЗВІЛ Є! Доступ до розблокування видано до ")}"
        message.startsWith("🎉 ДОЗВІЛ Є! ") ->
            "🎉 已获解锁资格！${localizedMessageZh(message.removePrefix("🎉 ДОЗВІЛ Є! "))}"

        message == "📋 Заявку не подано — можна подавати" ->
            "📋 尚未提交申请 — 可以申请"
        message == "⛔ Акаунт створено менше 30 днів тому" ->
            "⛔ 账号注册时间不足 30 天"
        message.startsWith("⛔ Помилка акаунта. Повторіть після ") ->
            "⛔ 账号受限，请在 ${message.removePrefix("⛔ Помилка акаунта. Повторіть після ")} 后重试"

        message.startsWith("Доступ до розблокування вже отримано до ") ->
            "已获得解锁资格，有效期至 ${message.removePrefix("Доступ до розблокування вже отримано до ")}"
        message.startsWith("Xiaomi не підтвердила заявку. Статус акаунта: ") ->
            "小米未确认申请。账号状态：" +
                localizedMessageZh(message.removePrefix("Xiaomi не підтвердила заявку. Статус акаунта: "))
        message.startsWith("Xiaomi не підтвердила заявку. ") ->
            "小米未确认申请。" +
                localizedMessageZh(message.removePrefix("Xiaomi не підтвердила заявку. "))
        message.startsWith("Xiaomi не назвала результат (") ->
            "小米未返回明确结果（${message.removePrefix("Xiaomi не назвала результат (").substringBefore(")")}），正在复查账号状态…"
        message.startsWith("Xiaomi повернула незнайомий статус (") ->
            "小米返回未知状态（${message.removePrefix("Xiaomi повернула незнайомий статус (").substringBefore(")")}），请在小米社区查看申请结果"
        message.startsWith("Помилка акаунта. Повторіть після ") ->
            "账号受限，请在 ${message.removePrefix("Помилка акаунта. Повторіть після ")} 后重试"
        message.startsWith("Ліміт заявок вичерпано. Повторіть після ") ->
            "今日申请名额已满，请在 ${message.removePrefix("Ліміт заявок вичерпано. Повторіть після ")} 后重试"
        message.startsWith("Помилка перевірки: ") ->
            "检查失败：${message.removePrefix("Помилка перевірки: ")}"
        message.startsWith("Помилка проксі: ") ->
            "代理错误：${message.removePrefix("Помилка проксі: ")}"
        message.startsWith("Подам знову, коли мине блокування. ") ->
            "限制解除后将再次申请。${localizedMessageZh(message.removePrefix("Подам знову, коли мине блокування. "))}"
        message.startsWith("Повторю завтра. ") ->
            "明天将再次尝试。${localizedMessageZh(message.removePrefix("Повторю завтра. "))}"
        message.startsWith("До надсилання: ") ->
            "距发送还有：${message.removePrefix("До надсилання: ")}"
        message.startsWith("Мережева спроба ") ->
            "网络重试 ${message.removePrefix("Мережева спроба ")}"
        message.startsWith("Помилка: ") ->
            "错误：${message.removePrefix("Помилка: ")}"

        message == "Підготовка…" -> "准备中…"
        message == "Готово до запуску" -> "准备就绪"
        message == "Перевіряю стан акаунта…" -> "正在检查账号状态…"
        message == "Перевіряю фактичний статус акаунта…" -> "正在复查实际账号状态…"
        message == "Чекаю на вікно подання" -> "正在等待申请窗口"
        message == "Прогріваю з’єднання…" -> "正在预热连接…"
        message == "Надсилаю заявку…" -> "正在提交申请…"
        message == "Зупинено" -> "已停止"
        message == "Зупинено користувачем" -> "用户已停止"
        message == "Мережева помилка" -> "网络错误"
        message == "Дані збережено локально" -> "数据已保存在本地"
        message == "Спочатку вкажіть serviceToken і deviceId" -> "请先填写 serviceToken 和 deviceId"
        message == "Спочатку вкажіть дані акаунта" -> "请先登录小米账号"
        message == "Можна подати заявку" -> "可以提交申请"
        message == "Акаунт створено менше 30 днів тому" -> "账号注册时间不足 30 天"
        message == "Заявку успішно подано" -> "解锁申请提交成功"
        message == "Доступ успішно отримано! (Xiaomi повернула відповідь про ліміт, але доступ активовано)" -> "已成功获得解锁资格！（小米返回名额提示，但权限已激活）"
        message == "Xiaomi не підтвердила заявку явно. Перевіряю статус акаунта…" -> "小米未明确确认申请，正在检查账号状态…"
        message == "Порожня відповідь сервера" -> "服务器返回空响应"
        message == "Невідома відповідь Xiaomi" -> "未知的小米服务器响应"
        message.startsWith("Наступну квоту пропускаю. ") ->
            "跳过下一轮名额。${localizedMessageZh(message.removePrefix("Наступну квоту пропускаю. "))}"
        message.startsWith("Сесія Xiaomi закінчилася.") -> "小米会话已过期，请在提交前重新登录，否则申请不会被受理。"
        message.startsWith("Немає інтернету.") -> "没有网络，请在提交前联网。"
        message == "Телефон зупинив застосунок, і вікно подання пропущено. Чекаю на наступне." ->
            "手机中止了应用，已错过提交窗口，正在等待下一次。"
        message.startsWith("Мережа Wi-Fi просить увійти") -> "该 Wi-Fi 需要在网页上登录，请在提交前完成登录或切换网络。"
        message.startsWith("Заряду лишилося ") ->
            "电量剩余 ${message.removePrefix("Заряду лишилося ").substringBefore("%")}%，请在提交前接上充电器。"
        message.startsWith("Вимкніть режим енергозбереження") -> "请在提交前关闭省电模式：它会限制后台网络。"
        message.startsWith("Проксі стоїть у локальній мережі") -> "代理位于本地网络，但未获得访问权限，请在申请设置中允许。"
        message.startsWith("Мобільний інтернет недоступний") -> "移动数据不可用，申请将通过 Wi-Fi 发送。如需使用移动数据，请将其开启。"
        message.startsWith("Android не дозволив роботу у фоні.") -> "系统不允许后台运行，请打开应用并重新启动。"
        message.startsWith("Вимкніть VPN і приватний DNS") -> "请在提交前关闭 VPN 和私人 DNS，否则小米可能拒绝申请。"
        message == "Відповіді ще немає. За хвилину перевірю знову…" -> "暂无结果，一分钟后再次检查…"
        message == "Помилка параметрів" -> "参数错误"
        message == "Потрібен повторний вхід" -> "需要重新登录"
        message == "Акаунт заблоковано" -> "账号已被封禁"
        message == "Проксі недоступний" -> "代理不可用"
        message == "Проксі підключено" -> "代理已连接"
        message == "Проксі не перевірено" -> "代理未测试"
        else -> message
    }
}

/** Переклад рядків журналу. */
fun localizedDebugMessage(message: String, language: String): String {
    if (language == "zh") {
        return when {
            message == "Журнал очищено" -> "日志已清空"
            message == "Запуск перевірки" || message == "Запуск перевірки акаунта" -> "开始检查账号"
            message == "Запуск фонового подання заявки" -> "启动后台申请任务"
            message == "Перевірка HTTP проксі" -> "正在测试 HTTP 代理"
            message == "Проксі підключено" -> "代理已连接"
            message == "Фонове завдання скасовано" -> "后台任务已取消"
            message.startsWith("Помилка проксі: ") -> "代理错误：${message.removePrefix("Помилка проксі: ")}"
            message.startsWith("Помилка перевірки: ") -> "检查错误：${message.removePrefix("Помилка перевірки: ")}"
            message == "Xiaomi state request через HTTP proxy" -> "通过 HTTP 代理请求小米账号状态"
            message == "Xiaomi state request через без проксі" -> "直连请求小米账号状态（无代理）"
            message.startsWith("Випередження: ") -> message
                .replace("Випередження", "提前量")
                .replace("RTT / 2 мінус запас на прихід після півночі", "RTT / 2 减去零点后到达余量")
                .replace("мс", "ms")
            message.startsWith("Сервіс: ") -> message
                .replace("Сервіс:", "服务：")
                .replace("Перевіряю стан акаунта…", "正在检查账号状态…")
                .replace("Чекаю на вікно подання", "正在等待申请窗口")
                .replace("Прогріваю з’єднання…", "正在预热连接…")
                .replace("Надсилаю заявку…", "正在提交申请…")
                .replace("Мережева спроба", "网络重试")
                .replace("помилка виконання", "执行错误")
                .replace("Зупинено користувачем", "用户已停止")
                .replace("Зупинено", "已停止")
            else -> message
        }
    }
    if (language != "en") return message
    return when {
        message == "Журнал очищено" -> "Log cleared"
        message == "Запуск перевірки акаунта" -> "Account check started"
        message == "Запуск фонового подання заявки" -> "Background application started"
        message == "Перевірка HTTP проксі" -> "HTTP proxy check started"
        message == "Проксі підключено" -> "Proxy connected"
        message == "Фонове завдання скасовано" -> "Background task cancelled"
        message.startsWith("Помилка проксі: ") -> "Proxy error: ${message.removePrefix("Помилка проксі: ")}"
        message.startsWith("Помилка перевірки: ") -> "Check error: ${message.removePrefix("Помилка перевірки: ")}"
        message == "Xiaomi state request через HTTP proxy" -> "Xiaomi state request through HTTP proxy"
        message == "Xiaomi state request через без проксі" -> "Xiaomi state request without proxy"
        message.startsWith("Випередження: ") -> message
            .replace("Випередження", "Advance")
            .replace("RTT / 2 мінус запас на прихід після півночі", "RTT / 2 minus the after-midnight margin")
        message.startsWith("Перевірку завершено: ") -> message
            .replace("Перевірку завершено", "Check complete")
            .replace("випередження", "advance")
            .replace("код", "code")
        message.startsWith("Сервіс: ") -> message
            .replace("Перевіряю стан акаунта…", "Checking account state…")
            .replace("Чекаю на вікно подання", "Waiting for application window")
            .replace("Прогріваю з’єднання…", "Warming up connection…")
            .replace("Надсилаю заявку…", "Submitting application…")
            .replace("Мережева спроба", "Network attempt")
            .replace("помилка виконання", "execution error")
            .replace("Зупинено користувачем", "Stopped by user")
            .replace("Зупинено", "Stopped")
        else -> message
    }
}
