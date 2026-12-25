package com.miunlock.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * Власні іконки: сітка 24, лише контур товщиною 2 із заокругленими кінцями, поля щонайменше 2.
 * Колір задає місце використання. Кожен розділ має свою іконку, і вона всюди та сама.
 */
object AppIcons {

    // Режими та розділи
    val Apply = icon("Apply", "M20.5 3.5l-6 17-3.5-7.5-7.5-3.5z M20.5 3.5l-9.5 9.5")
    val Unlock = icon("Unlock", "M7 11h10a2 2 0 0 1 2 2v6a2 2 0 0 1-2 2h-10a2 2 0 0 1-2-2v-6a2 2 0 0 1 2-2z M8 11v-4a4 4 0 0 1 7.7-1.5 M12 15v2")
    val Log = icon("Log", "M4 6h0.01 M8.5 6h11.5 M4 12h0.01 M8.5 12h11.5 M4 18h0.01 M8.5 18h7")
    val Settings = icon("Settings", "M4 7h8 M16 7h4 M12 7a2 2 0 1 0 4 0a2 2 0 1 0-4 0z M4 17h4 M12 17h8 M8 17a2 2 0 1 0 4 0a2 2 0 1 0-4 0z")
    val Update = icon("Update", "M3 12a9 9 0 1 0 18 0a9 9 0 1 0-18 0z M12 16v-8 M8.5 11.5l3.5-3.5 3.5 3.5")

    // Подання заявки
    val Quota = icon("Quota", "M6 5h12a2 2 0 0 1 2 2v11a2 2 0 0 1-2 2h-12a2 2 0 0 1-2-2v-11a2 2 0 0 1 2-2z M8 3v4 M16 3v4 M4 10.5h16 M12 15.2h0.01")
    val Plan = icon("Plan", "M4 5a2 2 0 1 0 4 0a2 2 0 1 0-4 0z M16 19a2 2 0 1 0 4 0a2 2 0 1 0-4 0z M8 5h7.5a3.5 3.5 0 0 1 0 7h-7a3.5 3.5 0 0 0 0 7h7.5")
    val Ready = icon("Ready", "M12 3l7 3v5c0 5-3 8-7 10-4-2-7-5-7-10v-5z M9 11.8l2.2 2.2 3.8-4.2")
    val NotReady = icon("NotReady", "M12 3l7 3v5c0 5-3 8-7 10-4-2-7-5-7-10v-5z M12 8.5v3.5 M12 15.5h0.01")
    val Timing = icon("Timing", "M4.5 13.5a7.5 7.5 0 1 0 15 0a7.5 7.5 0 1 0-15 0z M12 13.5v-3.5 M10 3h4")
    val Signal = icon("Signal", "M3.5 9.5a12 12 0 0 1 17 0 M6.5 13a8 8 0 0 1 11 0 M9.5 16.2a4 4 0 0 1 5 0 M12 19.5h0.01")
    val Answer = icon("Answer", "M6 4h12a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2h-7l-4 4v-4h-1a2 2 0 0 1-2-2v-8a2 2 0 0 1 2-2z M8.5 10h7")
    val Next = icon("Next", "M6 21v-17 M6 4.5h12l-3 4 3 4h-12", isMirrored = true)
    val Account = icon("Account", "M8 8a4 4 0 1 0 8 0a4 4 0 1 0-8 0z M4.5 20c0.8-3.5 3.8-5 7.5-5s6.7 1.5 7.5 5")

    // Налаштування
    val Background = icon("Background", "M4 7h13a2 2 0 0 1 2 2v6a2 2 0 0 1-2 2h-13a2 2 0 0 1-2-2v-6a2 2 0 0 1 2-2z M22 11v2 M11.5 9.5l-2.5 3h3l-2.5 3")
    val Firmware = icon("Firmware", "M8 6h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2h-8a2 2 0 0 1-2-2v-8a2 2 0 0 1 2-2z M10 12h4 M9 3v3 M15 3v3 M9 18v3 M15 18v3 M3 9h3 M3 15h3 M18 9h3 M18 15h3")
    val Behaviour = icon("Behaviour", "M8 6h8a6 6 0 0 1 0 12h-8a6 6 0 0 1 0-12z M13.5 12a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0-5 0z")
    val Proxy = icon("Proxy", "M9 12a3 3 0 1 0 6 0a3 3 0 1 0-6 0z M2.5 12a1.5 1.5 0 1 0 3 0a1.5 1.5 0 1 0-3 0z M18.5 12a1.5 1.5 0 1 0 3 0a1.5 1.5 0 1 0-3 0z M5.5 12h3.5 M15 12h3.5")
    val Language = icon("Language", "M3 12a9 9 0 1 0 18 0a9 9 0 1 0-18 0z M3 12h18 M12 3c5 5.5 5 12.5 0 18c-5-5.5-5-12.5 0-18z")
    val About = icon("About", "M3 12a9 9 0 1 0 18 0a9 9 0 1 0-18 0z M12 11v5 M12 8h0.01")

    // Розблокування
    val Phone = icon("Phone", "M9 3h6a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2h-6a2 2 0 0 1-2-2v-14a2 2 0 0 1 2-2z M11 18h2")
    val Zone = icon("Zone", "M12 21c-4-4.5-6.5-7.5-6.5-11a6.5 6.5 0 0 1 13 0c0 3.5-2.5 6.5-6.5 11z M10 10a2 2 0 1 0 4 0a2 2 0 1 0-4 0z")

    // Стани
    val Waiting = icon("Waiting", "M6 3h12 M6 21h12 M7.5 3v3.5c0 2.5 4.5 3.5 4.5 5.5s-4.5 3-4.5 5.5v3.5 M16.5 3v3.5c0 2.5-4.5 3.5-4.5 5.5s4.5 3 4.5 5.5v3.5")
    val Done = icon("Done", "M3 12a9 9 0 1 0 18 0a9 9 0 1 0-18 0z M8 12.5l3 3 5-6")
    val Warning = icon("Warning", "M12 4l9 16h-18z M12 10v4 M12 17h0.01")
    val Error = icon("Error", "M3 12a9 9 0 1 0 18 0a9 9 0 1 0-18 0z M9 9l6 6 M15 9l-6 6")
    val Unknown = icon("Unknown", "M3 12a9 9 0 1 0 18 0a9 9 0 1 0-18 0z M8 12h8")
    val Help = icon("Help", "M12 7c-2-1.5-5-2-8-2v13c3 0 6 0.5 8 2 2-1.5 5-2 8-2v-13c-3 0-6 0.5-8 2z M12 7v13")

    // Дії
    val Back = icon("Back", "M19 12h-14 M11 6l-6 6 6 6", isMirrored = true)
    val Open = icon("Open", "M9 6l6 6-6 6", isMirrored = true)
    val Expand = icon("Expand", "M6 9l6 6 6-6")
    val Collapse = icon("Collapse", "M6 15l6-6 6 6")
    val Delete = icon("Delete", "M4 7h16 M9 7v-3h6v3 M6 7l1 13h10l1-13 M10 11v5 M14 11v5")
    val Show = icon("Show", "M3 12c2.5-4 5.5-6 9-6s6.5 2 9 6c-2.5 4-5.5 6-9 6s-6.5-2-9-6z M9.5 12a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0-5 0z")
    val Hide = icon("Hide", "M3 9.5c2.5 3.7 5.5 5.5 9 5.5s6.5-1.8 9-5.5 M12 15v3.5 M6.8 13.8l-1.8 2.7 M17.2 13.8l1.8 2.7")
    val Refresh = icon("Refresh", "M20 5v5h-5 M19.7 10a8 8 0 1 0 0.3 4")
    val History = icon("History", "M3 12a9 9 0 1 0 18 0a9 9 0 1 0-18 0z M12 7v5l3.5 2")
    val Code = icon("Code", "M8 7l-5 5 5 5 M16 7l5 5-5 5")

    /** @param isMirrored віддзеркалити в мовах із письмом справа наліво. */
    private fun icon(name: String, path: String, isMirrored: Boolean = false): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f, autoMirror = isMirrored)
            .addPath(
                pathData = addPathNodes(path),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
            .build()
}
