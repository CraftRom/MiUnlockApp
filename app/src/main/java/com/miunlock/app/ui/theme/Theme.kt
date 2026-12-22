package com.miunlock.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

private val LightColors = lightColorScheme(
    primary = Color(0xFFB34700),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDBCA),
    onPrimaryContainer = Color(0xFF351000),
    secondary = Color(0xFF765848),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFF7DFD3),
    onSecondaryContainer = Color(0xFF2B160A),
    tertiary = Color(0xFF7A5900),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFE0A1),
    onTertiaryContainer = Color(0xFF261A00),
    error = Color(0xFFBA1A1A),
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    background = Color(0xFFFFF8F5),
    onBackground = Color(0xFF221A15),
    surface = Color(0xFFFFF8F5),
    onSurface = Color(0xFF221A15),
    surfaceVariant = Color(0xFFF4DED4),
    onSurfaceVariant = Color(0xFF53443C),
    outline = Color(0xFF85736B),
    outlineVariant = Color(0xFFD8C2B8),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFFDF0EA),
    surfaceContainer = Color(0xFFF9EBE4),
    surfaceContainerHigh = Color(0xFFF3E5DE),
    surfaceContainerHighest = Color(0xFFEDDFD8),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFFF8E4A),
    onPrimary = Color(0xFF351000),
    primaryContainer = Color(0xFF6E2C05),
    onPrimaryContainer = Color(0xFFFFDBCA),
    secondary = Color(0xFFE6BEAB),
    onSecondary = Color(0xFF432B1D),
    secondaryContainer = Color(0xFF4F382B),
    onSecondaryContainer = Color(0xFFFFDBCA),
    tertiary = Color(0xFFF5BE48),
    onTertiary = Color(0xFF402D00),
    tertiaryContainer = Color(0xFF5B4300),
    onTertiaryContainer = Color(0xFFFFE0A1),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF7A1B18),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF16110E),
    onBackground = Color(0xFFF0DFD7),
    surface = Color(0xFF16110E),
    onSurface = Color(0xFFF0DFD7),
    surfaceVariant = Color(0xFF53443C),
    onSurfaceVariant = Color(0xFFD8C2B8),
    outline = Color(0xFFA08D84),
    outlineVariant = Color(0xFF53443C),
    surfaceContainerLowest = Color(0xFF110C09),
    surfaceContainerLow = Color(0xFF1F1915),
    surfaceContainer = Color(0xFF241D19),
    surfaceContainerHigh = Color(0xFF2F2823),
    surfaceContainerHighest = Color(0xFF3A322D),
)

/** Колір успіху: у Material 3 такої ролі немає, тому вона доповнює схему. */
@Immutable
data class StatusColors(val success: Color, val successContainer: Color, val onSuccessContainer: Color)

private val LightStatus = StatusColors(Color(0xFF1E6C3A), Color(0xFFD0F1D8), Color(0xFF06210F))
private val DarkStatus = StatusColors(Color(0xFF8BD69C), Color(0xFF17492A), Color(0xFFD0F1D8))

private val LocalStatusColors = staticCompositionLocalOf { LightStatus }

val MaterialTheme.statusColors: StatusColors
    @Composable get() = LocalStatusColors.current

/** Тема йде за системою. Системні панелі прозорі, їхні значки налаштовує `enableEdgeToEdge`. */
@Composable
fun MiUnlockTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalStatusColors provides if (dark) DarkStatus else LightStatus) {
        MaterialTheme(
            colorScheme = if (dark) DarkColors else LightColors,
            typography = AppTypography,
            content = content,
        )
    }
}
