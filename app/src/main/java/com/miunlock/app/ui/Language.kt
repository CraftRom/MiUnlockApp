package com.miunlock.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import com.miunlock.app.domain.defaultLanguage

val LocalLanguage = staticCompositionLocalOf { defaultLanguage() }

fun pickLang(language: String, uk: String, en: String, zh: String = en): String = when (language) {
    "en" -> en
    "zh" -> zh
    else -> uk
}

@Composable
fun tr(uk: String, en: String, zh: String = en): String = pickLang(LocalLanguage.current, uk, en, zh)
