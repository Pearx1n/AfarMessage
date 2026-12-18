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

data class EnteColors(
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

val DarkEnteColors = EnteColors(
    bg = Color(0xFF000000),
    card = Color(0xFF121212),
    cardDisabled = Color(0xFF09090B),
    border = Color(0x1CFFFFFF),
    borderDisabled = Color(0x12FFFFFF),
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

val LightEnteColors = EnteColors(
    bg = Color(0xFFFFFFFF),
    card = Color(0xFFFAFAFA),
    cardDisabled = Color(0xFFF4F4F5),
    border = Color(0x14000000),
    borderDisabled = Color(0x0D000000),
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

val LocalEnteColors = staticCompositionLocalOf { DarkEnteColors }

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
    val ente = if (useDark) DarkEnteColors else LightEnteColors
    val m3Scheme = if (useDark) {
        darkColorScheme(
            primary = ente.green,
            onPrimary = Color.Black,
            secondary = ente.purple,
            background = ente.bg,
            surface = ente.card,
            onBackground = ente.textPrimary,
            onSurface = ente.textPrimary,
            error = ente.danger
        )
    } else {
        lightColorScheme(
            primary = ente.green,
            onPrimary = Color.White,
            secondary = ente.purple,
            background = ente.bg,
            surface = ente.card,
            onBackground = ente.textPrimary,
            onSurface = ente.textPrimary,
            error = ente.danger
        )
    }

    CompositionLocalProvider(LocalEnteColors provides ente) {
        MaterialTheme(colorScheme = m3Scheme, content = content)
    }
}
