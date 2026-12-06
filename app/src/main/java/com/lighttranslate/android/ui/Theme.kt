package com.lighttranslate.android.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.lighttranslate.android.data.ThemeMode

private val LightColors = lightColorScheme(
    primary = Color(0xFF2468F2),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFEEF4FF),
    onPrimaryContainer = Color(0xFF1A4BC2),
    secondary = Color(0xFF18864B),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFEAF7EE),
    onSecondaryContainer = Color(0xFF146C3C),
    background = Color(0xFFF4F6FA),
    onBackground = Color(0xFF1F2329),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1F2329),
    surfaceVariant = Color(0xFFF3F6FA),
    onSurfaceVariant = Color(0xFF5C677D),
    outline = Color(0xFFE2E8F2),
    error = Color(0xFFD93025),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF3B82F6),
    onPrimary = Color.White,
    primaryContainer = Color(0xFF1E304D),
    onPrimaryContainer = Color(0xFF93C5FD),
    secondary = Color(0xFF4ADE80),
    onSecondary = Color(0xFF0A2416),
    secondaryContainer = Color(0xFF143024),
    onSecondaryContainer = Color(0xFF4ADE80),
    background = Color(0xFF131720),
    onBackground = Color(0xFFE6ECF5),
    surface = Color(0xFF1C222E),
    onSurface = Color(0xFFE6ECF5),
    surfaceVariant = Color(0xFF242C3B),
    onSurfaceVariant = Color(0xFFA7B4C9),
    outline = Color(0xFF2C3547),
    error = Color(0xFFF87171),
)

@Composable
fun LightTranslateTheme(
    themeMode: ThemeMode,
    content: @Composable () -> Unit,
) {
    val darkTheme = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content,
    )
}
