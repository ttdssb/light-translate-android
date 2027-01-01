package com.lighttranslate.android.ui

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.lighttranslate.android.data.ThemeMode

/**
 * Extended design tokens beyond Material3 ColorScheme for subtle depth, gradients, and glass pills.
 */
data class BrandPalette(
    val isDark: Boolean,
    val brandGradientStart: Color,
    val brandGradientEnd: Color,
    val cardElevated: Color,
    val cardTinted: Color,
    val hairline: Color,
    val pillTrack: Color,
    val pillSelected: Color,
    val accentSoftBg: Color,
    val accentSoftText: Color,
    val emeraldBg: Color,
    val emeraldText: Color,
    val emeraldDot: Color,
    val warmAmberBg: Color,
    val warmAmberText: Color,
    val photoStageBg: Color,
) {
    val brandBrush: Brush
        get() = Brush.linearGradient(listOf(brandGradientStart, brandGradientEnd))
}

private val LightBrandPalette = BrandPalette(
    isDark = false,
    brandGradientStart = Color(0xFF4263EB),
    brandGradientEnd = Color(0xFF6741D9),
    cardElevated = Color(0xFFFFFFFF),
    cardTinted = Color(0xFFF7F9FF),
    hairline = Color(0xFFE9EDF5),
    pillTrack = Color(0xFFECEFF6),
    pillSelected = Color(0xFFFFFFFF),
    accentSoftBg = Color(0xFFEEF2FF),
    accentSoftText = Color(0xFF3451D1),
    emeraldBg = Color(0xFFE7F8F0),
    emeraldText = Color(0xFF0E8A5D),
    emeraldDot = Color(0xFF10B981),
    warmAmberBg = Color(0xFFFFF4E6),
    warmAmberText = Color(0xFFB45309),
    photoStageBg = Color(0xFF0E121B),
)

private val DarkBrandPalette = BrandPalette(
    isDark = true,
    brandGradientStart = Color(0xFF5C7CFA),
    brandGradientEnd = Color(0xFF845EF7),
    cardElevated = Color(0xFF161B26),
    cardTinted = Color(0xFF1A2233),
    hairline = Color(0xFF232B3D),
    pillTrack = Color(0xFF1C2230),
    pillSelected = Color(0xFF283247),
    accentSoftBg = Color(0xFF1C2541),
    accentSoftText = Color(0xFFA5B8FF),
    emeraldBg = Color(0xFF102A22),
    emeraldText = Color(0xFF4ADE80),
    emeraldDot = Color(0xFF34D399),
    warmAmberBg = Color(0xFF2D2111),
    warmAmberText = Color(0xFFFBBF24),
    photoStageBg = Color(0xFF080A10),
)

val LocalBrandPalette = staticCompositionLocalOf { LightBrandPalette }

private val LightColors = lightColorScheme(
    primary = Color(0xFF3B5BFF),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFEEF2FF),
    onPrimaryContainer = Color(0xFF2B46D9),
    secondary = Color(0xFF10B981),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE7F8F0),
    onSecondaryContainer = Color(0xFF0E8A5D),
    tertiary = Color(0xFF6741D9),
    onTertiary = Color.White,
    background = Color(0xFFF4F6FB),
    onBackground = Color(0xFF111827),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF111827),
    surfaceVariant = Color(0xFFEDF0F7),
    onSurfaceVariant = Color(0xFF5B657A),
    outline = Color(0xFFE3E8F2),
    outlineVariant = Color(0xFFEEF1F7),
    error = Color(0xFFDC2626),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF6B8AFF),
    onPrimary = Color(0xFF0B1226),
    primaryContainer = Color(0xFF1C2541),
    onPrimaryContainer = Color(0xFFB4C6FF),
    secondary = Color(0xFF34D399),
    onSecondary = Color(0xFF062117),
    secondaryContainer = Color(0xFF102A22),
    onSecondaryContainer = Color(0xFF4ADE80),
    tertiary = Color(0xFFA78BFA),
    onTertiary = Color(0xFF1A1033),
    background = Color(0xFF0D1017),
    onBackground = Color(0xFFF1F5F9),
    surface = Color(0xFF161B26),
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = Color(0xFF1F2636),
    onSurfaceVariant = Color(0xFF9AA6BE),
    outline = Color(0xFF263044),
    outlineVariant = Color(0xFF1E2636),
    error = Color(0xFFF87171),
)

private val AppTypography = Typography(
    titleLarge = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.3).sp,
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 17.sp,
        lineHeight = 23.sp,
        letterSpacing = (-0.2).sp,
    ),
    titleSmall = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.5.sp,
        lineHeight = 20.sp,
    ),
    bodyLarge = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodySmall = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 12.5.sp,
        lineHeight = 18.sp,
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    labelSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
    ),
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
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !darkTheme
                controller.isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    val palette = if (darkTheme) DarkBrandPalette else LightBrandPalette
    CompositionLocalProvider(LocalBrandPalette provides palette) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColors else LightColors,
            typography = AppTypography,
            content = content,
        )
    }
}
