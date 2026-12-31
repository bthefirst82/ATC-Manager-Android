package com.atcmanager.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// Every role that Material would otherwise fill with its default purple is set explicitly.
private val DarkColors = darkColorScheme(
    primary = AtcGreen, onPrimary = AtcGrayText,
    primaryContainer = AtcGreen, onPrimaryContainer = AtcGrayText,
    secondary = AtcGreen, onSecondary = AtcGrayText,
    secondaryContainer = AtcGreen, onSecondaryContainer = AtcGrayText,
    tertiary = AtcGreen, onTertiary = AtcGrayText,
    background = Color(0xFF0F110F), onBackground = Color(0xFFE6E8E6),
    surface = Color(0xFF0F110F), onSurface = Color(0xFFE6E8E6),
    surfaceVariant = Color(0xFF232623), onSurfaceVariant = AtcGreen,
    surfaceTint = AtcGreen,
    surfaceContainerLowest = Color(0xFF0B0D0B), surfaceContainerLow = Color(0xFF161816),
    surfaceContainer = Color(0xFF161816), surfaceContainerHigh = Color(0xFF1C1F1C),
    surfaceContainerHighest = Color(0xFF1C1F1C),
    outline = Color(0xFF6B706B), outlineVariant = Color(0xFF323632)
)

private val LightColors = lightColorScheme(
    primary = AtcGreen, onPrimary = AtcGrayText,
    primaryContainer = AtcGreen, onPrimaryContainer = AtcGrayText,
    secondary = AtcGreen, onSecondary = AtcGrayText,
    secondaryContainer = AtcGreen, onSecondaryContainer = AtcGrayText,
    tertiary = AtcGreen, onTertiary = AtcGrayText,
    background = Color(0xFFF6F8F6), onBackground = Color(0xFF191C19),
    surface = Color(0xFFF6F8F6), onSurface = Color(0xFF191C19),
    surfaceVariant = Color(0xFFE4E7E4), onSurfaceVariant = AtcGreen,
    surfaceTint = AtcGreen,
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White,
    surfaceContainer = Color.White, surfaceContainerHigh = Color.White,
    surfaceContainerHighest = Color.White,
    outline = Color(0xFF8A908A), outlineVariant = Color(0xFFD5D9D5)
)

private val AtcShapes = Shapes(
    small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(20.dp), large = RoundedCornerShape(24.dp)
)

@Composable
fun AtcManagerTheme(dark: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (dark) DarkColors else LightColors,
        typography = AtcManagerTypography,
        shapes = AtcShapes,
        content = content
    )
}
