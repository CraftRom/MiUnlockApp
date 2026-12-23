package com.miunlock.app.data

import android.os.Build
import android.util.Log
import com.miunlock.app.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors

/** Важность события. В экспорте обозначается одной буквой: T, I, W, E. */
enum class LogLevel(val letter: Char) {
    TRACE('T'),
    INFO('I'),
    WARN('W'),
    ERROR('E'),
}

/** Раздел, к которому относится событие: по нему удобно искать в длинном логе. */
enum class LogTag(val label: String) {
    APP("app"),
    UI("ui"),
    USB("usb"),
    FASTBOOT("fb"),
    API("api"),
    AUTH("auth"),
}

data class DebugEvent(
    val time: Instant,
    val level: LogLevel,
    val tag: LogTag,
    val message: String,
)

/**
 * Журнал для диагностики. Держит подробные события и умеет отдать их одним
 * текстом вместе с шапкой устройства — чтобы человек мог прислать лог целиком,
 * а не пересказывать, что видел на экране.
 */
object DebugLog {

    /** С запасом: подробный лог fastboot быстро растёт. */
    private const val MAX_EVENTS = 3_000

    /** Ограничение по объёму, чтобы копирование не превращалось в мегабайты. */
    private const val MAX_CHARS = 300_000

    private val timeFormat = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")
    private val dayFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val dayTimeFormat = DateTimeFormatter.ofPattern("dd.MM HH:mm:ss.SSS")
    private val stampFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    private val _events = MutableStateFlow<List<DebugEvent>>(emptyList())
    val events = _events.asStateFlow()

    /** Один потік: порядок рядків на диску той самий, а подача заявки диска не чекає. */
    private val disk = Executors.newSingleThreadExecutor { task -> Thread(task, "log-file").apply { isDaemon = true } }

    @Volatile
    private var file: LogFile? = null

    /** Повертає записи попередніх запусків і далі зберігає нові. */
    fun attach(target: File) {
        val opened = LogFile(target)
        onDisk {
            val earlier = opened.read()
            if (earlier.isNotEmpty()) _events.update { trim(earlier + it) }
        }
        file = opened
    }

    private fun onDisk(action: () -> Unit) = disk.execute {
        runCatching(action).onFailure { Log.w(TAG, "журнал не збережено: ${it.message}") }
    }

    /** Что сейчас открыто: нужно в шапке лога, чтобы понять, о каком режиме речь. */
    @Volatile
    private var mode: String = "app"

    /** Выбранный язык интерфейса: от него зависит, на каком языке тексты в логе. */
    @Volatile
    private var uiLanguage: String = "uk"

    /** Склад сесії без секретів: чи повна вона й чи той це акаунт. Потрапляє в експорт. */
    @Volatile
    private var authDump: String = ""

    fun setAuthDump(value: String) {
        authDump = value
    }

    fun setMode(value: String) {
        mode = value
    }

    fun setLanguage(value: String) {
        uiLanguage = value
    }

    fun add(message: String) = add(LogLevel.INFO, LogTag.APP, message)

    fun add(level: LogLevel, tag: LogTag, message: String) {
        val event = DebugEvent(Instant.now(), level, tag, LogPrivacy.clean(message))
        // update атомарен: пишут сетевые потоки, USB-поток и UI одновременно.
        _events.update { trim(it + event) }
        file?.let { target -> onDisk { target.append(event) } }
        val line = "[${tag.label}] ${event.message}"
        when (level) {
            LogLevel.ERROR -> Log.e(TAG, line)
            LogLevel.WARN -> Log.w(TAG, line)
            LogLevel.TRACE -> Log.v(TAG, line)
            LogLevel.INFO -> Log.i(TAG, line)
        }
    }

    fun trace(tag: LogTag, message: String) = add(LogLevel.TRACE, tag, message)
    fun warn(tag: LogTag, message: String) = add(LogLevel.WARN, tag, message)
    fun error(tag: LogTag, message: String) = add(LogLevel.ERROR, tag, message)

    fun clear() {
        _events.value = emptyList()
        file?.let { target -> onDisk { target.delete() } }
        Log.i(TAG, "Журнал очищено")
    }

    /**
     * Весь лог одним текстом: шапка с устройством и сборкой, затем события
     * в прямом порядке. Именно это уходит в буфер обмена по кнопке.
     */
    fun exportText(): String {
        val header = listOf(
            "mode" to mode,
            "app" to "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
            "ui" to uiLanguage,
            "model" to "${Build.MANUFACTURER} ${Build.MODEL}",
            "device" to "${Build.DEVICE} / ${Build.PRODUCT} / ${Build.BOARD}",
            "android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            "abi" to Build.SUPPORTED_ABIS.joinToString(", "),
            "locale" to Locale.getDefault().toString(),
            "time" to Instant.now().atZone(ZoneId.systemDefault()).format(stampFormat),
            "events" to _events.value.size.toString(),
        )
        return buildLogText(header, _events.value, authDump)
    }

    /**
     * Сборка текста без обращения к системе: шапка парами «ключ — значение»,
     * затем события. Вынесено отдельно, чтобы формат можно было проверить тестом.
     */
    internal fun buildLogText(
        header: List<Pair<String, String>>,
        events: List<DebugEvent>,
        authDump: String = "",
        zone: ZoneId = ZoneId.systemDefault(),
    ): String = buildString {
        appendLine("=== MiUnlockApp log ===")
        header.forEach { (key, value) -> appendLine("$key: $value") }
        if (authDump.isNotBlank()) {
            appendLine("--- auth dump ---")
            appendLine(authDump)
            appendLine("--- end auth dump ---")
        }
        appendLine("--- events ---")
        val days = events.map { it.time.atZone(zone).toLocalDate() }
        // Записи за кілька діб: без дати ночі не відрізнити одну від одної.
        val severalDays = days.distinct().size > 1
        events.forEachIndexed { index, event ->
            if (severalDays && (index == 0 || days[index] != days[index - 1])) appendLine("--- ${days[index].format(dayFormat)} ---")
            val time = event.time.atZone(zone).format(timeFormat)
            appendLine("$time ${event.level.letter} ${event.tag.label.padEnd(4)} ${event.message}")
        }
    }

    /** Время события для отрисовки в консоли. */
    fun formatTime(event: DebugEvent, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String {
        val time = event.time.atZone(zone)
        return time.format(if (time.toLocalDate() == now.atZone(zone).toLocalDate()) timeFormat else dayTimeFormat)
    }

    private fun trim(events: List<DebugEvent>): List<DebugEvent> =
        dropBySize(if (events.size > MAX_EVENTS) events.takeLast(MAX_EVENTS) else events)

    /** Режет старые события, если лог перевалил за лимит по символам. */
    private fun dropBySize(events: List<DebugEvent>): List<DebugEvent> {
        var total = 0
        var index = events.size
        while (index > 0) {
            total += events[index - 1].message.length + 40
            if (total > MAX_CHARS) break
            index--
        }
        return if (index <= 0) events else events.subList(index, events.size)
    }

    private const val TAG = "MiUnlockDebug"
}
