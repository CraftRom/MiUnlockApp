package com.miunlock.app.data

import java.io.File
import java.time.Instant

/**
 * Копія журналу на диску: прошивка може вбити процес саме вночі, а без записів
 * тієї ночі не дізнатися, що відповіла Xiaomi. Усі виклики — з одного потоку.
 */
internal class LogFile(private val file: File, private val maxBytes: Long = MAX_BYTES) {

    fun read(): List<DebugEvent> =
        if (file.exists()) file.useLines { lines -> lines.mapNotNull(::decode).toList() } else emptyList()

    fun append(event: DebugEvent) {
        file.appendText(encode(event) + "\n")
        // Рідко переписуємо файл, залишаючи новішу половину.
        if (file.length() > maxBytes) read().let { write(it.takeLast(it.size / 2)) }
    }

    fun write(events: List<DebugEvent>) {
        // Через тимчасовий файл: обірваний запис не знищить попередній журнал.
        val fresh = File(file.path + ".tmp")
        fresh.writeText(events.joinToString("") { encode(it) + "\n" })
        if (!fresh.renameTo(file)) fresh.delete()
    }

    fun delete() {
        file.delete()
    }

    private fun encode(event: DebugEvent): String = listOf(
        event.time.toEpochMilli().toString(),
        event.level.name,
        event.tag.name,
        event.message.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r"),
    ).joinToString("\t")

    /** null — рядок обірвано посеред запису. */
    private fun decode(line: String): DebugEvent? = runCatching {
        val (time, level, tag, message) = line.split("\t", limit = 4)
        DebugEvent(
            Instant.ofEpochMilli(time.toLong()),
            LogLevel.valueOf(level),
            LogTag.valueOf(tag),
            ESCAPED.replace(message) {
                when (it.value) {
                    "\\n" -> "\n"
                    "\\r" -> "\r"
                    else -> "\\"
                }
            },
        )
    }.getOrNull()

    private companion object {
        const val MAX_BYTES = 1_000_000L
        val ESCAPED = Regex("""\\[nr\\]""")
    }
}
