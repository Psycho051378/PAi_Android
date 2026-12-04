package com.pai.android.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.hilt.navigation.compose.hiltViewModel
import com.pai.android.data.model.ThemeMode
import com.pai.android.presentation.settings.ThemeViewModel

/**
 * Обёртка, которая применяет тему с учётом пользовательских настроек.
 * Используется в корне приложения для правильного применения темы.
 * Поддерживает плавную анимацию переключения тем (Crossfade).
 */
@Composable
fun ThemeWrapper(
    enableAnimations: Boolean = true,
    content: @Composable () -> Unit
) {
    // Получаем ViewModel для управления темой
    val themeViewModel: ThemeViewModel = hiltViewModel()
    val themeState by themeViewModel.state.collectAsState()
    val useDarkTheme = shouldUseDarkTheme(themeState.themeMode)
    val view = LocalView.current

    // Системные иконки должны быть тёмными на светлой теме и светлыми на тёмной.
    // enableEdgeToEdge() в Activity не знает о выбранной внутри приложения теме.
    SideEffect {
        val window = view.context.findActivity()?.window ?: return@SideEffect
        val controller = WindowCompat.getInsetsController(window, view)
        controller.isAppearanceLightStatusBars = !useDarkTheme
        controller.isAppearanceLightNavigationBars = !useDarkTheme
    }

    // Применяем тему с учётом пользовательских настроек
    if (enableAnimations) {
        Crossfade(
            targetState = themeState.themeMode,
            animationSpec = tween(durationMillis = 300),
            label = "theme_transition"
        ) { currentThemeMode ->
            PaiAndroidTheme(
                themeMode = currentThemeMode,
                useModernColors = themeState.useModernColors,
                content = content
            )
        }
    } else {
        PaiAndroidTheme(
            themeMode = themeState.themeMode,
            useModernColors = themeState.useModernColors,
            content = content
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Упрощённая версия для предпросмотра без ViewModel.
 */
@Composable
fun ThemeWrapperPreview(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    useModernColors: Boolean = true,
    enableAnimations: Boolean = true,
    content: @Composable () -> Unit
) {
    if (enableAnimations) {
        Crossfade(
            targetState = themeMode,
            animationSpec = tween(durationMillis = 300),
            label = "theme_transition_preview"
        ) { currentThemeMode ->
            PaiAndroidTheme(
                themeMode = currentThemeMode,
                useModernColors = useModernColors,
                content = content
            )
        }
    } else {
        PaiAndroidTheme(
            themeMode = themeMode,
            useModernColors = useModernColors,
            content = content
        )
    }
}