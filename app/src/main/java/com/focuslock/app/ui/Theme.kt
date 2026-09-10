package com.focuslock.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// 全局深色视觉基调
val AccentBlue = Color(0xFF6E9EFF)
val AccentPurple = Color(0xFF9B7BFF)
val AccentGreen = Color(0xFF34D399)
val WarnAmber = Color(0xFFF5B04C)
val DangerRed = Color(0xFFF06A6A)

private val DarkColors = darkColorScheme(
    primary = AccentBlue,
    onPrimary = Color(0xFF05101F),
    secondary = AccentPurple,
    background = Color(0xFF0B0B10),
    onBackground = Color(0xFFE8E8EF),
    surface = Color(0xFF16161E),
    onSurface = Color(0xFFE8E8EF),
    surfaceVariant = Color(0xFF1F1F29),
    onSurfaceVariant = Color(0xFFA6A6B5),
    outline = Color(0xFF33333F),
    error = DangerRed,
    onError = Color(0xFF2B0606),
    surfaceContainerHigh = Color(0xFF23232E),
)

@Composable
fun FocusLockTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = DarkColors, content = content)
}
