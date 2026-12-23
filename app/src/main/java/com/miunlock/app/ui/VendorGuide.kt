package com.miunlock.app.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * Власні обмеження прошивок. Прочитати їхній стан застосунок не може, тому
 * пояснюємо, що ввімкнути, і відкриваємо найближче вікно.
 *
 * Внутрішні вікна виробників змінюються від версії до версії: перебираємо
 * відомі, а якщо жодне не відкрилося — показуємо сторінку застосунку.
 */
internal class VendorGuide(
    val system: String,
    val steps: List<Bilingual>,
    val screens: List<Intent> = emptyList(),
) {
    fun open(context: Context) {
        if (screens.none { context.tryOpen(it) }) openAppDetails(context)
    }

    companion object {
        fun current(manufacturer: String = Build.MANUFACTURER, brand: String = Build.BRAND): VendorGuide {
            val names = setOf(brand.lowercase(), manufacturer.lowercase())
            fun any(vararg known: String) = known.any { it in names }
            return when {
                any("xiaomi", "redmi", "poco", "blackshark") -> XIAOMI
                any("samsung") -> SAMSUNG
                any("honor", "hihonor") -> HONOR
                any("huawei") -> HUAWEI
                any("oneplus", "oppo", "realme") -> OPLUS
                any("vivo", "iqoo") -> VIVO
                any("meizu") -> MEIZU
                any("asus") -> ASUS
                any("tecno", "infinix", "itel") -> TRANSSION
                any("motorola", "lenovo") -> MOTOROLA
                any("sony") -> SONY
                else -> ANDROID
            }
        }

        private fun screen(pkg: String, cls: String) = Intent().setComponent(ComponentName(pkg, cls))

        private val LOCK = Bilingual(
            "Відкрийте список останніх застосунків і закріпіть MiUnlockApp (значок замка).",
            "Open recent apps and lock MiUnlockApp (padlock icon).",
            "打开最近任务，锁定 MiUnlockApp（锁形图标）。",
        )

        private val UNRESTRICTED = Bilingual(
            "На сторінці застосунку: Батарея → «Без обмежень».",
            "On the app page: Battery → Unrestricted.",
            "在应用详情页：电池 → 无限制。",
        )

        private val XIAOMI = VendorGuide(
            "HyperOS / MIUI",
            listOf(
                Bilingual("Увімкніть «Автозапуск» для MiUnlockApp.", "Turn on Autostart for MiUnlockApp.", "为 MiUnlockApp 开启“自启动”。"),
                Bilingual("На сторінці застосунку: Батарея (або «Контроль активності») → «Без обмежень».", "On the app page: Battery saver → No restrictions.", "在应用详情页：省电策略 → 无限制。"),
                LOCK,
            ),
            listOf(
                Intent("miui.intent.action.OP_AUTO_START").addCategory(Intent.CATEGORY_DEFAULT),
                screen("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            ),
        )

        private val SAMSUNG = VendorGuide(
            "One UI",
            listOf(
                Bilingual(
                    "Батарея → Обмеження фонового використання → додайте MiUnlockApp до «Ніколи не присипляти».",
                    "Battery → Background usage limits → add MiUnlockApp to Never sleeping apps.",
                    "电池 → 后台使用限制 → 将 MiUnlockApp 加入“从不休眠的应用”。",
                ),
                UNRESTRICTED,
            ),
            listOf("com.samsung.android.lool", "com.samsung.android.sm_cn", "com.samsung.android.sm").map {
                screen(it, "com.samsung.android.sm.battery.ui.BatteryActivity")
            } + screen("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity"),
        )

        private val LAUNCH = listOf(
            Bilingual(
                "Батарея → Запуск застосунків → вимкніть автоматичне керування для MiUnlockApp і ввімкніть усі три пункти.",
                "Battery → App launch → turn off automatic management for MiUnlockApp and enable all three options.",
                "电池 → 应用启动管理 → 关闭 MiUnlockApp 的自动管理并开启全部三项。",
            ),
            LOCK,
        )

        private val HUAWEI_SCREENS = listOf(
            "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
            "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity",
            "com.huawei.systemmanager.optimize.process.ProtectActivity",
        ).map { screen("com.huawei.systemmanager", it) }

        private val HUAWEI = VendorGuide("EMUI / HarmonyOS", LAUNCH, HUAWEI_SCREENS)

        private val HONOR = VendorGuide(
            "MagicOS",
            LAUNCH,
            listOf(
                screen("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            ) + HUAWEI_SCREENS,
        )

        private val OPLUS = VendorGuide(
            "ColorOS / realme UI / OxygenOS",
            listOf(
                Bilingual(
                    "На сторінці застосунку: Використання батареї → дозвольте автозапуск і роботу у фоні.",
                    "On the app page: Battery usage → allow auto launch and background activity.",
                    "在应用详情页：耗电管理 → 允许自启动和后台运行。",
                ),
                LOCK,
            ),
            listOf(
                screen("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
                screen("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
                screen("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"),
                screen("com.oneplus.security", "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity"),
            ),
        )

        private val VIVO = VendorGuide(
            "Funtouch OS / OriginOS",
            listOf(
                Bilingual("Дозвольте MiUnlockApp автозапуск.", "Allow autostart for MiUnlockApp.", "允许 MiUnlockApp 自启动。"),
                Bilingual(
                    "Батарея → Керування фоновим споживанням → дозвольте MiUnlockApp роботу у фоні.",
                    "Battery → Background power consumption management → allow MiUnlockApp in the background.",
                    "电池 → 后台耗电管理 → 允许 MiUnlockApp 后台高耗电。",
                ),
                LOCK,
            ),
            listOf(
                screen("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
                screen("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
                screen("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
            ),
        )

        private val MEIZU = VendorGuide(
            "Flyme",
            listOf(
                Bilingual(
                    "Безпека → Дозволи → Фонові процеси → дозвольте MiUnlockApp.",
                    "Security → Permissions → Background processes → allow MiUnlockApp.",
                    "手机管家 → 权限管理 → 后台管理 → 允许 MiUnlockApp 后台运行。",
                ),
                LOCK,
            ),
        )

        private val ASUS = VendorGuide(
            "ZenUI / ROG UI",
            listOf(
                Bilingual(
                    "Mobile Manager → PowerMaster → дозвольте автозапуск і вимкніть очищення під час сну.",
                    "Mobile Manager → PowerMaster → allow auto-start and turn off clean up in suspend.",
                    "手机管家 → 电源管理 → 允许自启动，并关闭休眠时清理。",
                ),
                UNRESTRICTED,
            ),
            listOf(
                screen("com.asus.mobilemanager", "com.asus.mobilemanager.autostart.AutoStartActivity"),
                screen("com.asus.mobilemanager", "com.asus.mobilemanager.powersaver.PowerSaverSettings"),
            ),
        )

        private val TRANSSION = VendorGuide(
            "HiOS / XOS",
            listOf(
                Bilingual(
                    "Phone Master → Керування автозапуском → дозвольте MiUnlockApp.",
                    "Phone Master → Auto-start management → allow MiUnlockApp.",
                    "Phone Master → 自启动管理 → 允许 MiUnlockApp。",
                ),
                UNRESTRICTED,
                LOCK,
            ),
        )

        private val MOTOROLA = VendorGuide(
            "Motorola / Lenovo",
            listOf(
                Bilingual(
                    "На сторінці застосунку: Використання батареї → дозвольте роботу у фоні й виберіть «Без обмежень».",
                    "On the app page: App battery usage → allow background usage and choose Unrestricted.",
                    "在应用详情页：应用电池用量 → 允许后台使用并选择“无限制”。",
                ),
            ),
        )

        private val SONY = VendorGuide(
            "Sony Xperia",
            listOf(
                Bilingual("Вимкніть режим STAMINA до завершення подання.", "Turn off STAMINA mode until the application is sent.", "提交完成前请关闭 STAMINA 模式。"),
                UNRESTRICTED,
            ),
        )

        private val ANDROID = VendorGuide("Android", listOf(UNRESTRICTED))
    }
}
