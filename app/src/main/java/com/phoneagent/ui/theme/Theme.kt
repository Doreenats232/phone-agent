package com.phoneagent.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Violet = Color(0xFF8B5CF6)
val VioletSoft = Color(0xFFA78BFA)
val VioletDeep = Color(0xFF6D3FE0)
val Ink = Color(0xFF0F0A1F)

private val PhoneAgentScheme = darkColorScheme(
    primary = Violet,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF7C5CFF),
    onPrimaryContainer = Color.White,
    secondary = Color(0xFFC4B5FD),
    onSecondary = Color(0xFF1A1333),
    background = Ink,
    onBackground = Color(0xFFF3EEFF),
    surface = Color(0xFF1A1333),
    onSurface = Color(0xFFF3EEFF),
    surfaceVariant = Color(0xFF1F1840),
    onSurfaceVariant = Color(0xFFB4A8E0),
    outline = Color(0xFF2E2559),
    outlineVariant = Color(0xFF2E2559),
    error = Color(0xFFFF6B6B),
    errorContainer = Color(0xFF4A1C1C),
    onErrorContainer = Color(0xFFFFDAD6)
)

@Composable
fun PhoneAgentTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = PhoneAgentScheme, content = content)
}
