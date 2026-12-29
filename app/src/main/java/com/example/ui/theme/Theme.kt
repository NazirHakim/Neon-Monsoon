package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val ColorSurfaceVariant = androidx.compose.ui.graphics.Color(0xFF131D36)

private val NeonMonsoonScheme = darkColorScheme(
    primary = NeonCyan,
    onPrimary = VoidNight,
    secondary = NeonMagenta,
    onSecondary = TextPrimary,
    tertiary = NeonEmerald,
    background = VoidNight,
    onBackground = TextPrimary,
    surface = DeepIndigo,
    onSurface = TextPrimary,
    surfaceVariant = ColorSurfaceVariant,
    onSurfaceVariant = TextSecondary,
    error = NeonCrimson,
)

@Composable
fun MyApplicationTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = NeonMonsoonScheme,
        typography = Typography,
        content = content,
    )
}
