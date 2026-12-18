package com.tvfilehub.tv.lite.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val TvBackground = Color(0xFF0A0A12)
val TvSurface = Color(0xFF151726)
val TvSurfaceCard = Color(0xFF1B1E30)
val TvPrimary = Color(0xFF00F2FE)
val TvSecondary = Color(0xFF7B2CBF)
val TvAccentGreen = Color(0xFF10B981)
val TvAccentAmber = Color(0xFFF59E0B)
val TvAccentRed = Color(0xFFEF4444)
val TvTextPrimary = Color(0xFFFFFFFF)
val TvTextMuted = Color(0xFF94A3B8)

private val TvLiteColorScheme = darkColorScheme(
    primary = TvPrimary,
    secondary = TvSecondary,
    background = TvBackground,
    surface = TvSurface,
    onPrimary = Color.Black,
    onSecondary = Color.White,
    onBackground = TvTextPrimary,
    onSurface = TvTextPrimary
)

private val TvLiteTypography = Typography(
    headlineLarge = TextStyle(fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, color = TvTextPrimary),
    headlineSmall = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, color = TvTextPrimary),
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TvTextPrimary),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TvTextPrimary),
    bodyMedium = TextStyle(fontSize = 14.sp, color = TvTextMuted),
    bodySmall = TextStyle(fontSize = 12.sp, color = TvTextMuted)
)

@Composable
fun TVFileHubTvLiteTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = TvLiteColorScheme,
        typography = TvLiteTypography,
        content = content
    )
}
