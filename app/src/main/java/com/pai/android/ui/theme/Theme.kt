package com.pai.android.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.pai.android.data.model.ThemeMode

/**
 * Modern light color scheme with an elegant blue/gray palette.
 * All roles are defined explicitly so Material components never fall back
 * to the baseline purple scheme or to a token that clashes with our surfaces.
 */
private val ModernLightColorScheme = lightColorScheme(
    primary = PrimaryLight,
    onPrimary = OnPrimaryLight,
    primaryContainer = PrimaryContainerLight,
    onPrimaryContainer = OnPrimaryContainerLight,
    inversePrimary = PrimaryDark,
    secondary = SecondaryLight,
    onSecondary = OnSecondaryLight,
    secondaryContainer = SecondaryContainerLight,
    onSecondaryContainer = OnSecondaryContainerLight,
    tertiary = TertiaryLight,
    onTertiary = OnTertiaryLight,
    tertiaryContainer = TertiaryContainerLight,
    onTertiaryContainer = OnTertiaryContainerLight,
    background = BackgroundLight,
    onBackground = OnSurfaceLight,
    surface = SurfaceLight,
    onSurface = OnSurfaceLight,
    surfaceVariant = SurfaceVariantLight,
    onSurfaceVariant = OnSurfaceVariantLight,
    surfaceTint = PrimaryLight,
    inverseSurface = Color(0xFF2A313A),
    inverseOnSurface = Color(0xFFF3F6FA),
    error = ErrorLight,
    onError = OnErrorLight,
    errorContainer = ErrorContainerLight,
    onErrorContainer = OnErrorContainerLight,
    outline = OutlineLight,
    outlineVariant = OutlineVariantLight,
    scrim = Color.Black,
    surfaceDim = Color(0xFFDCE3EC),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF7F9FC),
    surfaceContainer = Color(0xFFF0F4F9),
    surfaceContainerHigh = Color(0xFFE9EFF6),
    surfaceContainerHighest = Color(0xFFE2E9F2)
)

/**
 * Modern dark color scheme with a sophisticated blue-black palette.
 */
private val ModernDarkColorScheme = darkColorScheme(
    primary = PrimaryDark,
    onPrimary = OnPrimaryDark,
    primaryContainer = PrimaryContainerDark,
    onPrimaryContainer = OnPrimaryContainerDark,
    inversePrimary = PrimaryLight,
    secondary = SecondaryDark,
    onSecondary = OnSecondaryDark,
    secondaryContainer = SecondaryContainerDark,
    onSecondaryContainer = OnSecondaryContainerDark,
    tertiary = TertiaryDark,
    onTertiary = OnTertiaryDark,
    tertiaryContainer = TertiaryContainerDark,
    onTertiaryContainer = OnTertiaryContainerDark,
    background = BackgroundDark,
    onBackground = OnSurfaceDark,
    surface = SurfaceDark,
    onSurface = OnSurfaceDark,
    surfaceVariant = SurfaceVariantDark,
    onSurfaceVariant = OnSurfaceVariantDark,
    surfaceTint = PrimaryDark,
    inverseSurface = Color(0xFFF2F6FC),
    inverseOnSurface = Color(0xFF10161F),
    error = ErrorDark,
    onError = OnErrorDark,
    errorContainer = ErrorContainerDark,
    onErrorContainer = OnErrorContainerDark,
    outline = OutlineDark,
    outlineVariant = OutlineVariantDark,
    scrim = Color.Black,
    surfaceDim = Color(0xFF070A0F),
    surfaceBright = Color(0xFF2A3442),
    surfaceContainerLowest = Color(0xFF070A0F),
    surfaceContainerLow = Color(0xFF0D131B),
    surfaceContainer = Color(0xFF121A24),
    surfaceContainerHigh = Color(0xFF18222E),
    surfaceContainerHighest = Color(0xFF1E2A38)
)

/**
 * Legacy color schemes for compatibility.
 */
private val LegacyLightColorScheme = lightColorScheme(
    primary = Purple40,
    secondary = PurpleGrey40,
    tertiary = Pink40
)

private val LegacyDarkColorScheme = darkColorScheme(
    primary = Purple80,
    secondary = PurpleGrey80,
    tertiary = Pink80
)

/**
 * Determines if dark theme should be used based on ThemeMode.
 */
@Composable
fun shouldUseDarkTheme(themeMode: ThemeMode): Boolean {
    return when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
}

/**
 * The main theme composable for the Pai Android application.
 * Supports three theme modes: SYSTEM, LIGHT, and DARK.
 */
@Composable
fun PaiAndroidTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    useModernColors: Boolean = true,
    content: @Composable () -> Unit
) {
    val darkTheme = shouldUseDarkTheme(themeMode)

    val colorScheme = if (useModernColors) {
        if (darkTheme) ModernDarkColorScheme else ModernLightColorScheme
    } else {
        if (darkTheme) LegacyDarkColorScheme else LegacyLightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = Shapes,
        content = content
    )
}

/**
 * Extension to get current theme colors easily.
 */
val MaterialTheme.colorPalette
    @Composable get() = colorScheme

/**
 * Текущая тема действительно тёмная — с учётом ручного выбора в настройках,
 * а не только системной настройки. Нужна компонентам, которые красят текст
 * по фиксированной палитре (например, подсветка кода).
 */
val MaterialTheme.isDarkColorScheme: Boolean
    @Composable get() = colorScheme.background.luminance() < 0.5f
