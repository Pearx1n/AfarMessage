package com.afarmessage.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.afarmessage.app.model.ThemeMode

data class AfarColors(
    val bg: Color,
    val card: Color,
    val cardDisabled: Color,
    val border: Color,
    val borderDisabled: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val green: Color,
    val pineGreen: Color,
    val blue: Color,
    val amber: Color,
    val purple: Color,
    val danger: Color,
    val chipBg: Color,
    val isDark: Boolean
)

val DarkAfarColors = AfarColors(
    bg = Color(0xFF090B0A),
    card = Color(0xFF151817),
    cardDisabled = Color(0xFF0E100F),
    border = Color(0x1EFFFFFF),
    borderDisabled = Color(0x14FFFFFF),
    textPrimary = Color(0xFFFFFFFF),
    textSecondary = Color(0xFFA1A1AA),
    textMuted = Color(0xFF52525B),
    green = Color(0xFF1DB954),
    pineGreen = Color(0xFF148258),
    blue = Color(0xFF38BDF8),
    amber = Color(0xFFF59E0B),
    purple = Color(0xFFA855F7),
    danger = Color(0xFFEF4444),
    chipBg = Color(0xFF18181B),
    isDark = true
)

val LightAfarColors = AfarColors(
    bg = Color(0xFFF5F5F7),
    card = Color(0xFFFFFFFF),
    cardDisabled = Color(0xFFF0F0F3),
    border = Color(0x16000000),
    borderDisabled = Color(0x12000000),
    textPrimary = Color(0xFF111111),
    textSecondary = Color(0xFF52525B),
    textMuted = Color(0xFFA1A1AA),
    green = Color(0xFF148258),
    pineGreen = Color(0xFF0F6E4A),
    blue = Color(0xFF0284C7),
    amber = Color(0xFFD97706),
    purple = Color(0xFF9333EA),
    danger = Color(0xFFDC2626),
    chipBg = Color(0xFFF4F4F5),
    isDark = false
)

val LocalAfarColors = staticCompositionLocalOf { DarkAfarColors }

// Compatibility aliases for existing components
typealias EnteColors = AfarColors
val LocalEnteColors get() = LocalAfarColors

@Composable
fun AfarMessageTheme(
    themeMode: ThemeMode,
    content: @Composable () -> Unit
) {
    val useDark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val palette = if (useDark) DarkAfarColors else LightAfarColors
    val m3Scheme = if (useDark) {
        darkColorScheme(
            primary = palette.green,
            onPrimary = Color.Black,
            secondary = palette.green,
            secondaryContainer = palette.green.copy(alpha = 0.22f),
            onSecondaryContainer = palette.green,
            background = palette.bg,
            surface = palette.card,
            surfaceVariant = palette.chipBg,
            onBackground = palette.textPrimary,
            onSurface = palette.textPrimary,
            onSurfaceVariant = palette.textSecondary,
            outline = Color(0x38FFFFFF),
            outlineVariant = Color(0x1EFFFFFF),
            error = palette.danger
        )
    } else {
        lightColorScheme(
            primary = palette.green,
            onPrimary = Color.White,
            secondary = palette.green,
            secondaryContainer = palette.green.copy(alpha = 0.14f),
            onSecondaryContainer = palette.pineGreen,
            background = palette.bg,
            surface = palette.card,
            surfaceVariant = palette.chipBg,
            onBackground = palette.textPrimary,
            onSurface = palette.textPrimary,
            onSurfaceVariant = palette.textSecondary,
            outline = Color(0x36000000),
            outlineVariant = Color(0x1C000000),
            error = palette.danger
        )
    }

    CompositionLocalProvider(LocalAfarColors provides palette) {
        MaterialTheme(colorScheme = m3Scheme, content = content)
    }
}
