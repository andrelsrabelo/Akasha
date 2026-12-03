package com.app.leitor.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val Background = Color(0xFF0E1013)
private val Surface = Color(0xFF16191E)
private val SurfaceHigh = Color(0xFF1E2229)
private val Indigo = Color(0xFF6262E4) // cor do arco da logo Akasha

private val DarkScheme = darkColorScheme(
    primary = Indigo,
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF2B2B6B),
    onPrimaryContainer = Color(0xFFD0D1FF),
    secondary = Color(0xFFB9C4D6),
    background = Background,
    onBackground = Color(0xFFE6E8EC),
    surface = Surface,
    onSurface = Color(0xFFE6E8EC),
    surfaceVariant = SurfaceHigh,
    onSurfaceVariant = Color(0xFFA9B0BC),
    surfaceContainer = Surface,
    surfaceContainerHigh = SurfaceHigh,
    outline = Color(0xFF3A404A),
    error = Color(0xFFFF8A80),
)

private val AppTypography = Typography(
    headlineMedium = TextStyle(fontWeight = FontWeight.Bold, fontSize = 28.sp, lineHeight = 34.sp),
    titleLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 28.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 16.sp, lineHeight = 22.sp),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
)

/** Dark nativo: o app é sempre escuro, independente do tema do sistema. */
@Composable
fun AkashaTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = DarkScheme, typography = AppTypography, content = content)
}
