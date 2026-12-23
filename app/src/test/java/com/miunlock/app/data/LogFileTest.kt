package com.miunlock.app.data

import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LogFileTest {
    @get:Rule val folder = TemporaryFolder()

    private fun event(message: String, at: String = "2026-12-23T16:00:00.040Z") =
        DebugEvent(Instant.parse(at), LogLevel.WARN, LogTag.API, message)

    @Test
    fun `записи переживають перезапуск без змін`() {
        val target = File(folder.root, "log.txt")
        val events = listOf(event("звичайний"), event("два\nрядки\tі \\n та \\ слеш"))
        events.forEach(LogFile(target)::append)
        assertEquals(events, LogFile(target).read())
    }

    @Test
    fun `обірваний рядок не псує решту`() {
        val target = File(folder.root, "log.txt")
        LogFile(target).append(event("цілий"))
        target.appendText("17665")
        assertEquals(listOf(event("цілий")), LogFile(target).read())
    }

    @Test
    fun `файл не росте безмежно, а новіші записи лишаються`() {
        val target = File(folder.root, "log.txt")
        val log = LogFile(target, maxBytes = 2_000)
        repeat(300) { log.append(event("запис $it")) }
        assertTrue(target.length() <= 2_000)
        assertEquals("запис 299", log.read().last().message)
    }

    @Test
    fun `журнал повертається після перезапуску, а очищення стирає і файл`() {
        val target = File(folder.root, "log.txt")
        LogFile(target).append(event("відповідь тієї ночі"))
        DebugLog.attach(target)
        assertTrue(eventually { DebugLog.events.value.any { it.message == "відповідь тієї ночі" } })
        DebugLog.add("нове")
        assertTrue(eventually { LogFile(target).read().any { it.message == "нове" } })
        DebugLog.clear()
        assertTrue(eventually { !target.exists() })
    }

    @Test
    fun `кілька діб розділено датами`() {
        val text = DebugLog.buildLogText(
            emptyList(), listOf(event("a", "2026-12-22T16:00:00Z"), event("b"), event("c")), zone = ZoneOffset.UTC,
        )
        assertTrue(text.contains("--- 2026-12-22 ---\n16:00:00.000 W api  a\n--- 2026-12-23 ---\n16:00:00.040 W api  b\n16:00:00.040 W api  c"))
        assertEquals("22.12 16:00:00.000", DebugLog.formatTime(event("a", "2026-12-22T16:00:00Z"), Instant.parse("2026-12-23T01:00:00Z"), ZoneOffset.UTC))
    }

    @Test
    fun `ідентифікатори й секрети приховано, а корисне лишається`() {
        val clean = LogPrivacy.clean("""токен від uid 1234567890, сесія 1234567899; {"userId":1234567890,"passToken":"V1:abcdefgh"}""")
        assertFalse(clean, clean.contains("1234567890") || clean.contains("abcdefgh"))
        assertTrue(clean, clean.contains("uid …890, сесія …899"))
        val useful = """{"code":0,"ts":1766505600,"data":{"apply_result":3}} passToken:17"""
        assertEquals(useful, LogPrivacy.clean(useful))
    }

    private fun eventually(done: () -> Boolean): Boolean {
        repeat(200) {
            if (done()) return true
            Thread.sleep(10)
        }
        return false
    }
}
