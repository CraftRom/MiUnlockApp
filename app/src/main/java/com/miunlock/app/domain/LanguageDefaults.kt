package com.miunlock.app.domain

import java.util.Locale

/** Мови інтерфейсу застосунку. */
val SUPPORTED_LANGUAGES = setOf("uk", "en", "zh")

/**
 * Мова інтерфейсу за замовчуванням, якщо користувач ще не вибирав її вручну:
 * мова системи, якщо вона підтримується, інакше англійська.
 */
fun defaultLanguage(locale: Locale = Locale.getDefault()): String =
    locale.language.lowercase(Locale.ROOT).takeIf { it in SUPPORTED_LANGUAGES } ?: "en"

/** Збережена мова. Прибрана з застосунку (як-от `ru` з версії 1.5) замінюється типовою. */
fun supportedLanguage(saved: String?, locale: Locale = Locale.getDefault()): String =
    saved?.takeIf { it in SUPPORTED_LANGUAGES } ?: defaultLanguage(locale)
