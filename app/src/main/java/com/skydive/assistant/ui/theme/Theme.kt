package com.skydive.assistant.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val SkyBackground = Color(0xFF07131F)
val SkySurface = Color(0xFF0D1F2D)
val SkySurfaceHigh = Color(0xFF132B3D)
val SkyOutline = Color(0xFF244255)
val SkyTeal = Color(0xFF2DD4BF)
val SkyCyan = Color(0xFF38BDF8)
val SkyOrange = Color(0xFFFF8A3D)
val SkyText = Color(0xFFF1F5F9)
val SkyMuted = Color(0xFF94A3B8)
val SkyGreen = Color(0xFF34D399)
val SkyRed = Color(0xFFF87171)
val SkyIndigo = Color(0xFFA78BFA)

private val SkyDiveColors = darkColorScheme(
    primary = SkyTeal,
    onPrimary = Color(0xFF042F2E),
    primaryContainer = Color(0xFF0F3D3A),
    onPrimaryContainer = Color(0xFFCCFBF1),
    secondary = SkyOrange,
    onSecondary = Color(0xFF3B1800),
    secondaryContainer = Color(0xFF42210D),
    onSecondaryContainer = Color(0xFFFFDBC8),
    tertiary = SkyCyan,
    onTertiary = Color(0xFF083344),
    background = SkyBackground,
    onBackground = SkyText,
    surface = SkySurface,
    onSurface = SkyText,
    surfaceVariant = SkySurfaceHigh,
    onSurfaceVariant = SkyMuted,
    outline = SkyOutline,
    error = SkyRed,
    onError = Color(0xFF450A0A),
    errorContainer = Color(0xFF4C1D1D),
    onErrorContainer = Color(0xFFFECACA)
)

@Composable
fun SkyDiveTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = SkyDiveColors,
        typography = Typography(),
        content = content
    )
}
