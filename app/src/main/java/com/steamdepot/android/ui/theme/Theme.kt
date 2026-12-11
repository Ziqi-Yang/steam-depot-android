package com.steamdepot.android.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

@Immutable
data class MaritimePalette(
    val bg: Color,
    val surface: Color,
    val border: Color,
    val muted: Color,
    val primary: Color,
    val onPrimary: Color,
    val secondary: Color,
    val secondarySoft: Color,
    val success: Color,
    val successSoft: Color,
    val warning: Color,
    val warningSoft: Color,
    val danger: Color,
    val dangerSoft: Color,
    val heroCardBg: Color,
    val heroCardTrack: Color,
    val heroCardAccent: Color,
    val heroCardSubtle: Color,
)

val LightMaritimePalette =
    MaritimePalette(
        bg = Color(0xFFFFFFFF),
        surface = Color(0xFFF2F4F7),
        border = Color(0xFFDDE3EA),
        muted = Color(0xFF5A6675),
        primary = Color(0xFF0F2744),
        onPrimary = Color(0xFFFFFFFF),
        secondary = Color(0xFF1E6091),
        secondarySoft = Color(0xFFE7F1F8),
        success = Color(0xFF2A7B5F),
        successSoft = Color(0xFFE8F5EF),
        warning = Color(0xFFB85A1A),
        warningSoft = Color(0xFFFDF1E8),
        danger = Color(0xFFB42318),
        dangerSoft = Color(0xFFFEF3F2),
        heroCardBg = Color(0xFF0F2744),
        heroCardTrack = Color(0xFF244162),
        heroCardAccent = Color(0xFF66C0F4),
        heroCardSubtle = Color(0xFFA6C2DB),
    )

val DarkMaritimePalette =
    MaritimePalette(
        bg = Color(0xFF0C1622),
        surface = Color(0xFF132234),
        border = Color(0xFF233852),
        muted = Color(0xFF93A7BC),
        primary = Color(0xFF66C0F4),
        onPrimary = Color(0xFF0B1929),
        secondary = Color(0xFF7CC8F8),
        secondarySoft = Color(0xFF16324B),
        success = Color(0xFF5AD1A4),
        successSoft = Color(0xFF133329),
        warning = Color(0xFFF5A962),
        warningSoft = Color(0xFF3A2513),
        danger = Color(0xFFF97066),
        dangerSoft = Color(0xFF3B1817),
        heroCardBg = Color(0xFF162B44),
        heroCardTrack = Color(0xFF28466B),
        heroCardAccent = Color(0xFF66C0F4),
        heroCardSubtle = Color(0xFF9FB9D3),
    )

val LocalMaritimePalette = staticCompositionLocalOf { LightMaritimePalette }

private val MaritimeLightScheme =
    lightColorScheme(
        primary = LightMaritimePalette.primary,
        onPrimary = LightMaritimePalette.onPrimary,
        secondary = LightMaritimePalette.secondary,
        onSecondary = Color.White,
        background = LightMaritimePalette.bg,
        onBackground = LightMaritimePalette.primary,
        surface = LightMaritimePalette.bg,
        onSurface = LightMaritimePalette.primary,
        surfaceVariant = LightMaritimePalette.surface,
        onSurfaceVariant = LightMaritimePalette.muted,
        outline = LightMaritimePalette.border,
        error = LightMaritimePalette.danger,
    )

private val MaritimeDarkScheme =
    darkColorScheme(
        primary = DarkMaritimePalette.primary,
        onPrimary = DarkMaritimePalette.onPrimary,
        secondary = DarkMaritimePalette.secondary,
        onSecondary = Color(0xFF0B1929),
        background = DarkMaritimePalette.bg,
        onBackground = Color(0xFFF0F5FA),
        surface = DarkMaritimePalette.bg,
        onSurface = Color(0xFFF0F5FA),
        surfaceVariant = DarkMaritimePalette.surface,
        onSurfaceVariant = DarkMaritimePalette.muted,
        outline = DarkMaritimePalette.border,
        error = DarkMaritimePalette.danger,
    )

val SteamDepotTypography =
    Typography(
        headlineLarge =
            TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Bold,
                fontSize = 30.sp,
                lineHeight = 36.sp,
                letterSpacing = (-0.6).sp,
            ),
        headlineMedium =
            TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Bold,
                fontSize = 24.sp,
                lineHeight = 30.sp,
                letterSpacing = (-0.4).sp,
            ),
        titleLarge =
            TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Bold,
                fontSize = 20.sp,
                lineHeight = 26.sp,
                letterSpacing = (-0.2).sp,
            ),
        titleMedium =
            TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp,
                lineHeight = 22.sp,
            ),
        bodyLarge =
            TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Normal,
                fontSize = 15.sp,
                lineHeight = 22.sp,
            ),
        bodyMedium =
            TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Normal,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            ),
        labelLarge =
            TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                lineHeight = 18.sp,
            ),
        labelMedium =
            TextStyle(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                letterSpacing = 0.5.sp,
            ),
        labelSmall =
            TextStyle(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium,
                fontSize = 11.sp,
                lineHeight = 14.sp,
            ),
    )

@Composable
fun SteamDepotTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val palette = if (darkTheme) DarkMaritimePalette else LightMaritimePalette
    val colorScheme = if (darkTheme) MaritimeDarkScheme else MaritimeLightScheme

    CompositionLocalProvider(LocalMaritimePalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = SteamDepotTypography,
            content = content,
        )
    }
}
