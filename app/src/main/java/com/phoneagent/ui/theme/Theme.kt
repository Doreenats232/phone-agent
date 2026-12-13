package com.phoneagent.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val Gold = Color(0xFFD4AF37)
val GoldSoft = Color(0xFFF1D98A)
val GoldDeep = Color(0xFF8A6D1F)
val Ink = Color(0xFF08080A)

private val PhoneAgentScheme = darkColorScheme(
    primary = Gold,
    onPrimary = Color(0xFF1A1405),
    primaryContainer = Color(0xFF2A2314),
    onPrimaryContainer = Color(0xFFF3E3B0),
    secondary = Color(0xFFC9B27C),
    onSecondary = Color(0xFF1A1405),
    background = Ink,
    onBackground = Color(0xFFF2EFE6),
    surface = Color(0xFF121214),
    onSurface = Color(0xFFF2EFE6),
    surfaceVariant = Color(0xFF1B1B1F),
    onSurfaceVariant = Color(0xFFB8B4A8),
    outline = Color(0xFF3A3528),
    outlineVariant = Color(0xFF2A2820),
    error = Color(0xFFFF6B6B),
    errorContainer = Color(0xFF4A1C1C),
    onErrorContainer = Color(0xFFFFDAD6)
)

private val Base = Typography()
private val PhoneAgentTypography = Typography(
    headlineMedium = Base.headlineMedium.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Medium),
    titleLarge = Base.titleLarge.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Medium, letterSpacing = 0.5.sp),
    titleMedium = Base.titleMedium.copy(fontFamily = FontFamily.Serif, letterSpacing = 0.4.sp),
    labelLarge = Base.labelLarge.copy(letterSpacing = 1.sp)
)

@Composable
fun PhoneAgentTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = PhoneAgentScheme, typography = PhoneAgentTypography, content = content)
}
