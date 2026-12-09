package com.phoneagent.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val PhoneAgentScheme = darkColorScheme(
    primary = Color(0xFF9D8CFF),
    onPrimary = Color(0xFF1B0F4D),
    primaryContainer = Color(0xFF3B2F7A),
    onPrimaryContainer = Color(0xFFE6E0FF),
    secondary = Color(0xFF5FD4C0),
    onSecondary = Color(0xFF00382F),
    background = Color(0xFF0E0E14),
    onBackground = Color(0xFFEDEDF4),
    surface = Color(0xFF17171F),
    onSurface = Color(0xFFEDEDF4),
    surfaceVariant = Color(0xFF232332),
    onSurfaceVariant = Color(0xFFC9C9D6),
    error = Color(0xFFFF6B6B),
    errorContainer = Color(0xFF5C1E1E),
    onErrorContainer = Color(0xFFFFDAD6)
)

@Composable
fun PhoneAgentTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = PhoneAgentScheme, content = content)
}
