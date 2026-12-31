package com.skydive.assistant.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// SkyDive brand palette: clean white surfaces (like the ChatGPT desktop app) with the bright
// SkyDive blue and the deep navy used by the cloud-and-pointer mark.
val SkyBackground = Color(0xFFF7F8FA)
val SkySurface = Color(0xFFFFFFFF)
val SkySurfaceHigh = Color(0xFFEFF3F8)
val SkyOutline = Color(0xFFE3E8EF)
val SkyText = Color(0xFF0D0D0D)
val SkyMuted = Color(0xFF6B7280)
val SkyBlue = Color(0xFF2F8BF0)
val SkyBlueDeep = Color(0xFF0B2A6B)
val SkyBlueSky = Color(0xFF7CC4FF)
val SkyBlueSoft = Color(0xFFEAF3FE)
val SkyGreen = Color(0xFF16A34A)
val SkyRed = Color(0xFFDC2626)
val SkyOrange = Color(0xFFD97706)
val SkyIndigo = Color(0xFF6366F1)

// Older names kept as aliases of the SkyDive palette.
val SkyTeal = SkyBlue
val SkyCyan = SkyBlue

private val SkyDiveColors = lightColorScheme(
    primary = SkyBlue,
    onPrimary = Color.White,
    primaryContainer = SkyBlueSoft,
    onPrimaryContainer = SkyBlueDeep,
    secondary = SkyBlueDeep,
    onSecondary = Color.White,
    secondaryContainer = SkyBlueSoft,
    onSecondaryContainer = SkyBlueDeep,
    tertiary = SkyBlueSky,
    onTertiary = SkyBlueDeep,
    background = SkyBackground,
    onBackground = SkyText,
    surface = SkySurface,
    onSurface = SkyText,
    surfaceVariant = SkySurfaceHigh,
    onSurfaceVariant = SkyMuted,
    outline = SkyOutline,
    error = SkyRed,
    onError = Color.White,
    errorContainer = Color(0xFFFDECEC),
    onErrorContainer = Color(0xFF7F1D1D)
)

@Composable
fun SkyDiveTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = SkyDiveColors,
        typography = Typography(),
        content = content
    )
}
