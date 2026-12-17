package com.phoneagent.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Holo blue. Names kept so existing screens pick up the new look.
val Violet = Color(0xFF27D3FF)
val VioletSoft = Color(0xFF8FD8F0)
val VioletDeep = Color(0xFF17789A)
val Ink = Color(0xFF05080F)

private val PhoneAgentScheme = darkColorScheme(
    primary = Violet,
    onPrimary = Color(0xFF05080F),
    primaryContainer = Color(0xFF17789A),
    onPrimaryContainer = Color(0xFFEAF6FF),
    secondary = Color(0xFF8FD8F0),
    onSecondary = Color(0xFF05080F),
    background = Ink,
    onBackground = Color(0xFFEAF6FF),
    surface = Color(0xFF0C1524),
    onSurface = Color(0xFFEAF6FF),
    surfaceVariant = Color(0xFF102033),
    onSurfaceVariant = Color(0xFF8FB4CC),
    outline = Color(0xFF17324A),
    outlineVariant = Color(0xFF17324A),
    error = Color(0xFFFF6B6B),
    errorContainer = Color(0xFF4A1C1C),
    onErrorContainer = Color(0xFFFFDAD6)
)

@Composable
fun PhoneAgentTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = PhoneAgentScheme, content = content)
}
