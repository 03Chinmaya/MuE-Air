package com.mue.core.design

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Outfit font for display, wordmark, section headers.
 */
val OutfitSemiBold = FontFamily(
    Font(R.font.outfit_semibold, FontWeight.SemiBold)
)

/**
 * MuE-Air typography scale.
 */
val MuETypography = Typography(
    displayLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Black, fontSize = 34.sp, letterSpacing = (-0.5).sp),
    displayMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Black, fontSize = 28.sp, letterSpacing = (-0.4).sp),
    displaySmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Black, fontSize = 24.sp, letterSpacing = (-0.3).sp),
    headlineLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Black, fontSize = 30.sp, letterSpacing = (-0.4).sp),
    headlineMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Black, fontSize = 24.sp, letterSpacing = (-0.3).sp),
    headlineSmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp, letterSpacing = (-0.2).sp),
    titleLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontSize = 20.sp, letterSpacing = (-0.2).sp),
    titleMedium = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, letterSpacing = 0.05.sp),
    titleSmall = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Medium, fontSize = 14.sp, letterSpacing = 0.1.sp),
    bodyLarge = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Normal, fontSize = 16.sp, letterSpacing = 0.2.sp),
    bodyMedium = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Normal, fontSize = 14.sp, letterSpacing = 0.3.sp),
    bodySmall = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Normal, fontSize = 12.sp, letterSpacing = 0.4.sp),
    labelLarge = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Medium, fontSize = 14.sp, letterSpacing = 0.1.sp),
    labelMedium = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, letterSpacing = 0.25.sp),
    labelSmall = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.SemiBold, fontSize = 11.sp, letterSpacing = 0.3.sp),
)

private val DarkColorScheme = darkColorScheme(
    primary = SystemAccentBlue,
    onPrimary = PureWhite,
    secondary = SystemAccentBlue,
    onSecondary = PureWhite,
    background = PureBlack,
    onBackground = PureWhite,
    surface = DarkSurface,
    onSurface = PureWhite,
    surfaceVariant = DarkGrey,
    onSurfaceVariant = MutedGrey,
    outline = SurfaceElevated
)

private val SlateColorScheme = darkColorScheme(
    primary = SystemAccentBlue,
    onPrimary = PureWhite,
    secondary = SystemAccentBlue,
    onSecondary = PureWhite,
    background = Color(0xFF16181D),
    onBackground = PureWhite,
    surface = Color(0xFF1F222A),
    onSurface = PureWhite,
    surfaceVariant = Color(0xFF282C37),
    onSurfaceVariant = MutedGrey,
    outline = Color(0xFF383E4D)
)

private val LightColorScheme = androidx.compose.material3.lightColorScheme(
    primary = SystemAccentBlue,
    onPrimary = PureWhite,
    secondary = SystemAccentBlue,
    onSecondary = PureWhite,
    background = Color(0xFFF2F2F7),
    onBackground = Color(0xFF1C1C1E),
    surface = PureWhite,
    onSurface = Color(0xFF1C1C1E),
    surfaceVariant = Color(0xFFE5E5EA),
    onSurfaceVariant = Color(0xFF6C6C70),
    outline = Color(0xFFD1D1D6)
)

private val AuroraDarkColorScheme = darkColorScheme(
    primary = Color(0xFF14B8A6),
    onPrimary = Color(0xFF000000),
    secondary = Color(0xFFA855F7),
    onSecondary = Color(0xFFFFFFFF),
    tertiary = Color(0xFFFB7185),
    onTertiary = Color(0xFF000000),
    background = Color(0xFF0F0F12),
    onBackground = Color(0xFFF5F5F7),
    surface = Color(0xFF16161B),
    onSurface = Color(0xFFEDEDED),
    surfaceVariant = Color(0xFF1E1E24),
    onSurfaceVariant = Color(0xFFA1A1AA),
    outline = Color(0xFF2A2A30),
    error = Color(0xFFFF6B6B)
)

private val AuroraLightColorScheme = androidx.compose.material3.lightColorScheme(
    primary = Color(0xFF0EA5A3),
    onPrimary = Color(0xFFFFFFFF),
    secondary = Color(0xFF7C3AED),
    onSecondary = Color(0xFFFFFFFF),
    tertiary = Color(0xFFF43F5E),
    onTertiary = Color(0xFFFFFFFF),
    background = Color(0xFFF8F6F2),
    onBackground = Color(0xFF0B0B0F),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1A1A1E),
    surfaceVariant = Color(0xFFF1EEF0),
    onSurfaceVariant = Color(0xFF52525B),
    outline = Color(0xFFD6D2CF),
    error = Color(0xFFDC2626)
)

@Composable
fun MuETheme(
    darkTheme: Boolean = true,
    theme: String = "Pure Black OLED",
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        theme == "Aurora Dark" -> AuroraDarkColorScheme
        theme == "Aurora Light" -> AuroraLightColorScheme
        !darkTheme || theme == "Light Mode" || theme == "Light" -> LightColorScheme
        theme == "Slate" -> SlateColorScheme
        else -> DarkColorScheme
    }
    val highPerformance = LocalHighPerformanceMode.current
    val appContext = LocalContext.current
    val isDebuggable = (appContext.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
    if (isDebuggable) {
        LaunchedEffect(highPerformance) {
            android.util.Log.d(
                "MuETheme",
                "HIGH_PERFORMANCE=$highPerformance sdk=${android.os.Build.VERSION.SDK_INT}"
            )
        }
    }
    MaterialTheme(
        colorScheme = colorScheme,
        typography = MuETypography,
        content = content
    )
}

// Phase 10.11.2: Oppo-tinted opaque-ish chrome surface tokens (API 26+ safe, no bleed-through)
val chromeSurface: Color = lerp(LightColorScheme.surfaceVariant, LightColorScheme.primary, 0.08f)
val chromeSurfaceDark: Color = lerp(DarkColorScheme.surface, DarkColorScheme.primary, 0.06f)
val chromeBorder: Color = LightColorScheme.onSurface.copy(alpha = 0.08f)
val chromeBorderDark: Color = DarkColorScheme.onSurface.copy(alpha = 0.12f)
val chromeShadow: Color = Color.Black.copy(alpha = 0.10f)
val chromeShadowDark: Color = Color.Black.copy(alpha = 0.30f)

@Composable
fun chromeSurfaceColor(
    isLight: Boolean = MaterialTheme.colorScheme.background.luminance() > 0.5f
): Color = if (isLight) {
    chromeSurface
} else {
    lerp(MaterialTheme.colorScheme.surface, MaterialTheme.colorScheme.primary, 0.06f)
}

@Composable
fun chromeBorderColor(
    isLight: Boolean = MaterialTheme.colorScheme.background.luminance() > 0.5f
): Color = if (isLight) chromeBorder else chromeBorderDark

@Composable
fun chromeShadowColor(
    isLight: Boolean = MaterialTheme.colorScheme.background.luminance() > 0.5f
): Color = if (isLight) chromeShadow else chromeShadowDark
