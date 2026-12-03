package com.pai.android.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/**
 * Мягкий фон приложения: глубокий градиент + два цветовых пятна.
 * Не использует blur, поэтому одинаково работает на всех версиях Android.
 */
@Composable
fun PaiAmbientBackground(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val background = MaterialTheme.colorScheme.background
    val surface = MaterialTheme.colorScheme.surface
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        background,
                        background,
                        surface.copy(alpha = 0.35f)
                    )
                )
            )
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(primary.copy(alpha = 0.10f), Color.Transparent),
                    center = Offset(size.width * 0.86f, size.height * 0.02f),
                    radius = size.width * 0.85f
                ),
                radius = size.width * 0.85f,
                center = Offset(size.width * 0.86f, size.height * 0.02f)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(secondary.copy(alpha = 0.07f), Color.Transparent),
                    center = Offset(size.width * 0.02f, size.height * 0.66f),
                    radius = size.width * 0.7f
                ),
                radius = size.width * 0.7f,
                center = Offset(size.width * 0.02f, size.height * 0.66f)
            )
        }
        content()
    }
}

/**
 * Стеклянная поверхность: полупрозрачный слой, тонкая внутренняя линия
 * и мягкая тень. Это не «blur ради blur», а способ отделить инструмент
 * от фона без тяжёлых карточек.
 */
@Composable
fun Modifier.paiGlass(
    shape: Shape = MaterialTheme.shapes.large,
    fill: Color = MaterialTheme.colorScheme.surface.copy(alpha = 0.76f),
    borderColor: Color = MaterialTheme.colorScheme.outline.copy(alpha = 0.22f)
): Modifier = this
    .clip(shape)
    .background(
        Brush.linearGradient(
            listOf(
                fill,
                fill.copy(alpha = (fill.alpha * 0.62f).coerceAtLeast(0.28f))
            )
        )
    )
    .border(1.dp, borderColor, shape)

/** Компактная стеклянная капсула для статусов и трейсов. */
@Composable
fun Modifier.paiPill(
    fill: Color = MaterialTheme.colorScheme.surface.copy(alpha = 0.62f),
    borderColor: Color = MaterialTheme.colorScheme.outline.copy(alpha = 0.20f)
): Modifier = paiGlass(
    shape = RoundedCornerShape(999.dp),
    fill = fill,
    borderColor = borderColor
)
