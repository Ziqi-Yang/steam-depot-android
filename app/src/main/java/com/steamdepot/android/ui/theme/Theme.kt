package com.steamdepot.android.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.steamdepot.android.storage.ThemeMode

@Immutable
data class DepotSemanticColors(
    val isDark: Boolean,
    val success: Color,
    val successSoft: Color,
    val warning: Color,
    val warningSoft: Color,
    val danger: Color,
    val dangerSoft: Color,
    val heroCardBg: Color,
    val heroCardBorder: Color,
    val heroCardTrack: Color,
    val heroCardAccent: Color,
    val heroCardSubtle: Color,
    val shimmerBase: Color,
    val shimmerHighlight: Color,
)

private val LightDepotSemanticColors =
    DepotSemanticColors(
        isDark = false,
        success = Color(0xFF16795A),
        successSoft = Color(0xFFDCF3EA),
        warning = Color(0xFFB3590F),
        warningSoft = Color(0xFFFCECD9),
        danger = Color(0xFFBA2525),
        dangerSoft = Color(0xFFFDE8E8),
        heroCardBg = Color(0xFF13253A),
        heroCardBorder = Color(0xFF263B54),
        heroCardTrack = Color(0xFF24374D),
        heroCardAccent = Color(0xFF7CC4FF),
        heroCardSubtle = Color(0xFF9FC5E8),
        shimmerBase = Color(0xFFE6EDF5),
        shimmerHighlight = Color(0xFFF4F8FC),
    )

private val DarkDepotSemanticColors =
    DepotSemanticColors(
        isDark = true,
        success = Color(0xFF5AD4A6),
        successSoft = Color(0xFF113328),
        warning = Color(0xFFFFB86C),
        warningSoft = Color(0xFF38240E),
        danger = Color(0xFFFF8982),
        dangerSoft = Color(0xFF3E1716),
        heroCardBg = Color(0xFF162436),
        heroCardBorder = Color(0xFF263B54),
        heroCardTrack = Color(0xFF24374D),
        heroCardAccent = Color(0xFF7CC4FF),
        heroCardSubtle = Color(0xFF8FB4D8),
        shimmerBase = Color(0xFF1A2430),
        shimmerHighlight = Color(0xFF263445),
    )

val LocalDepotColors = staticCompositionLocalOf { LightDepotSemanticColors }

object DepotTheme {
    val colors: DepotSemanticColors
        @Composable
        @ReadOnlyComposable
        get() = LocalDepotColors.current
}

private val OvercastLightColorScheme: ColorScheme =
    lightColorScheme(
        primary = Color(0xFF165291),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFD5E7FF),
        onPrimaryContainer = Color(0xFF082D57),
        secondary = Color(0xFF3D5B7A),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFDCE7F3),
        onSecondaryContainer = Color(0xFF122B45),
        tertiary = Color(0xFF16795A),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFDCF3EA),
        onTertiaryContainer = Color(0xFF073828),
        background = Color(0xFFF7F9FC),
        onBackground = Color(0xFF101B29),
        surface = Color(0xFFF7F9FC),
        onSurface = Color(0xFF101B29),
        surfaceVariant = Color(0xFFECF1F7),
        onSurfaceVariant = Color(0xFF4B5D73),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFF2F5FA),
        surfaceContainer = Color(0xFFECF1F7),
        surfaceContainerHigh = Color(0xFFE1E9F2),
        surfaceContainerHighest = Color(0xFFD6E1EE),
        outline = Color(0xFF8FA1B5),
        outlineVariant = Color(0xFFCFD9E5),
        error = Color(0xFFBA2525),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFDE8E8),
        onErrorContainer = Color(0xFF5F0E0E),
    )

private val OvercastDarkColorScheme: ColorScheme =
    darkColorScheme(
        primary = Color(0xFF7CC4FF),
        onPrimary = Color(0xFF042542),
        primaryContainer = Color(0xFF0F3A66),
        onPrimaryContainer = Color(0xFFD6EBFF),
        secondary = Color(0xFF9CBAD9),
        onSecondary = Color(0xFF0F253A),
        secondaryContainer = Color(0xFF1D3247),
        onSecondaryContainer = Color(0xFFD3E4F7),
        tertiary = Color(0xFF5AD4A6),
        onTertiary = Color(0xFF053324),
        tertiaryContainer = Color(0xFF113328),
        onTertiaryContainer = Color(0xFFC3F5E1),
        background = Color(0xFF0D131A),
        onBackground = Color(0xFFE8F0F8),
        surface = Color(0xFF0D131A),
        onSurface = Color(0xFFE8F0F8),
        surfaceVariant = Color(0xFF1A2430),
        onSurfaceVariant = Color(0xFF95A7BC),
        surfaceContainerLowest = Color(0xFF080C11),
        surfaceContainerLow = Color(0xFF141C25),
        surfaceContainer = Color(0xFF1A2430),
        surfaceContainerHigh = Color(0xFF233040),
        surfaceContainerHighest = Color(0xFF2C3C4F),
        outline = Color(0xFF5E738A),
        outlineVariant = Color(0xFF243242),
        error = Color(0xFFFF8982),
        onError = Color(0xFF56100E),
        errorContainer = Color(0xFF3E1716),
        onErrorContainer = Color(0xFFFFDAD6),
    )

private fun ColorScheme.withAmoledBlack(): ColorScheme =
    copy(
        background = Color.Black,
        surface = Color.Black,
        surfaceContainerLowest = Color.Black,
        surfaceContainerLow = Color(0xFF0C1117),
        surfaceContainer = Color(0xFF121A23),
        surfaceContainerHigh = Color(0xFF1A2431),
        surfaceContainerHighest = Color(0xFF233040),
    )

val SteamDepotTypography =
    Typography(
        displaySmall =
            TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Bold,
                fontSize = 32.sp,
                lineHeight = 38.sp,
                letterSpacing = (-0.8).sp,
                fontFeatureSettings = "tnum",
            ),
        headlineLarge =
            TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Bold,
                fontSize = 28.sp,
                lineHeight = 34.sp,
                letterSpacing = (-0.6).sp,
            ),
        headlineMedium =
            TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Bold,
                fontSize = 24.sp,
                lineHeight = 30.sp,
                letterSpacing = (-0.4).sp,
                fontFeatureSettings = "tnum",
            ),
        titleLarge =
            TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Bold,
                fontSize = 20.sp,
                lineHeight = 26.sp,
                letterSpacing = (-0.25).sp,
            ),
        titleMedium =
            TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp,
                lineHeight = 22.sp,
            ),
        titleSmall =
            TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                lineHeight = 20.sp,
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
        bodySmall =
            TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Normal,
                fontSize = 12.sp,
                lineHeight = 17.sp,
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
                letterSpacing = 0.4.sp,
                fontFeatureSettings = "tnum",
            ),
        labelSmall =
            TextStyle(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                fontFeatureSettings = "tnum",
            ),
    )

@Composable
fun resolveDarkTheme(themeMode: ThemeMode): Boolean =
    when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

@Composable
fun SteamDepotTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    useDynamicColor: Boolean = false,
    amoledDark: Boolean = false,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val baseScheme =
        when {
            useDynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            }

            darkTheme -> {
                OvercastDarkColorScheme
            }

            else -> {
                OvercastLightColorScheme
            }
        }
    val colorScheme = if (darkTheme && amoledDark) baseScheme.withAmoledBlack() else baseScheme
    val semanticColors = if (darkTheme) DarkDepotSemanticColors else LightDepotSemanticColors

    CompositionLocalProvider(LocalDepotColors provides semanticColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = SteamDepotTypography,
            content = content,
        )
    }
}
