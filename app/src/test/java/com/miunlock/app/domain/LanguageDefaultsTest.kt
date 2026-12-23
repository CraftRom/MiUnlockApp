package com.miunlock.app.domain

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

/** Мова за замовчуванням береться із системи, доки користувач не вибрав свою. */
class LanguageDefaultsTest {
    private fun byTag(tag: String) = defaultLanguage(Locale.forLanguageTag(tag))

    @Test
    fun `підтримувані мови системи дають свій інтерфейс`() {
        assertEquals("uk", byTag("uk-UA"))
        assertEquals("zh", byTag("zh-CN"))
        assertEquals("en", byTag("en-US"))
    }

    @Test
    fun `інші мови дають англійську`() {
        assertEquals("en", byTag("de-DE"))
        assertEquals("en", byTag("ru-RU"))
    }

    @Test
    fun `збережена з попередньої версії російська замінюється мовою системи`() {
        assertEquals("uk", supportedLanguage("ru", Locale.forLanguageTag("uk-UA")))
        assertEquals("en", supportedLanguage("ru", Locale.forLanguageTag("ru-RU")))
    }

    @Test
    fun `вибрана вручну мова зберігається`() {
        assertEquals("en", supportedLanguage("en", Locale.forLanguageTag("uk-UA")))
        assertEquals("uk", supportedLanguage(null, Locale.forLanguageTag("uk-UA")))
    }
}
