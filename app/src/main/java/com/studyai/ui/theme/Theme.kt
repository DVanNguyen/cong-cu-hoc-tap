package com.studyai.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Token kích thước và nhịp khoảng cách 4/8dp theo hướng sổ tay học thuật tinh gọn.
 */
object StudyAiTokens {
    val ScreenHorizontalPadding = 16.dp
    val SectionGap = 16.dp
    val CardPadding = 14.dp
    val CardRadius = 12.dp
    val InnerRadius = 8.dp
    val PillRadius = 999.dp
    val MinTouchTarget = 48.dp
    val HeaderIconSize = 36.dp
    val PrimaryButtonHeight = 48.dp
}

/**
 * Hệ màu giấy ấm & mực than (WCAG AA >= 4.5:1 trên cả Light & Dark Mode).
 * Điểm nhấn chính: Xanh rừng thông trầm (#1E5C4E) — tránh tông xanh dương AI mặc định.
 */
object StudyAiPalette {
    // Light Mode (Warm Paper & Charcoal Ink)
    val CanvasLight = Color(0xFFF7F6F3)
    val SurfaceLight = Color(0xFFFFFFFF)
    val SurfaceSubtleLight = Color(0xFFEFECE6)
    val InkLight = Color(0xFF1A1918)
    val InkSecondaryLight = Color(0xFF3F3D39)
    val InkMutedLight = Color(0xFF6B6760)       // Contrast >= 5.5:1 on white
    val BorderLight = Color(0xFFE5E1D9)

    // Dark Mode (Warm Charcoal & Off-white Ink)
    val CanvasDark = Color(0xFF141413)
    val SurfaceDark = Color(0xFF1E1E1C)
    val SurfaceSubtleDark = Color(0xFF272623)
    val InkDark = Color(0xFFF0EFEA)
    val InkSecondaryDark = Color(0xFFD1CFC9)
    val InkMutedDark = Color(0xFFA09C94)        // Contrast >= 6.0:1 on #1E1E1C
    val BorderDark = Color(0xFF33312C)

    // Primary Accent (Deep Pine / Forest Ink)
    val PrimaryCobalt = Color(0xFF1E5C4E)
    val PrimaryDark = Color(0xFF52B29A)
    val PrimarySoftLight = Color(0xFFEBF3F0)
    val PrimarySoftDark = Color(0x6622473E)
    val PrimaryTextLight = Color(0xFF174A3E)
    val PrimaryTextDark = Color(0xFF7FCBB7)

    // Secondary Accent (Muted Slate-Teal, harmonized with Forest)
    val Teal = Color(0xFF246A5B)
    val TealSoftLight = Color(0xFFEDF4F2)
    val TealSoftDark = Color(0x661E473E)
    val TealTextLight = Color(0xFF1B5246)
    val TealTextDark = Color(0xFF79C6B4)

    // Warm Ochre / Amber (Need Review / Warnings)
    val Amber = Color(0xFFB45309)
    val AmberSoftLight = Color(0xFFFAF2E6)
    val AmberSoftDark = Color(0x66613A11)
    val AmberTextLight = Color(0xFF92400E)
    val AmberTextDark = Color(0xFFF0B865)

    // Muted Plum (Secondary semantic tag)
    val Violet = Color(0xFF5B4F7A)
    val VioletSoftLight = Color(0xFFF2F0F7)
    val VioletSoftDark = Color(0x663A324F)
    val VioletTextLight = Color(0xFF473D61)
    val VioletTextDark = Color(0xFFC4BBE0)

    // Muted Brick Crimson (Error / Recording)
    val Rose = Color(0xFFB42318)
    val RoseSoftLight = Color(0xFFFAEFEE)
    val RoseSoftDark = Color(0x6668201B)
    val RoseTextLight = Color(0xFF912018)
    val RoseTextDark = Color(0xFFF2A199)

    val CodeBg = Color(0xFF1B1A18)
    val CodeBorder = Color(0xFF33312C)
    val CodeInk = Color(0xFFECEAE4)
}

val StudyAiLightColorScheme = lightColorScheme(
    primary = StudyAiPalette.PrimaryCobalt,
    onPrimary = Color.White,
    primaryContainer = StudyAiPalette.PrimarySoftLight,
    onPrimaryContainer = StudyAiPalette.PrimaryTextLight,
    secondary = StudyAiPalette.Teal,
    onSecondary = Color.White,
    secondaryContainer = StudyAiPalette.TealSoftLight,
    onSecondaryContainer = StudyAiPalette.TealTextLight,
    tertiary = StudyAiPalette.Amber,
    onTertiary = Color.White,
    tertiaryContainer = StudyAiPalette.AmberSoftLight,
    onTertiaryContainer = StudyAiPalette.AmberTextLight,
    background = StudyAiPalette.CanvasLight,
    onBackground = StudyAiPalette.InkLight,
    surface = StudyAiPalette.SurfaceLight,
    onSurface = StudyAiPalette.InkLight,
    surfaceVariant = StudyAiPalette.SurfaceSubtleLight,
    onSurfaceVariant = StudyAiPalette.InkMutedLight,
    outline = StudyAiPalette.BorderLight,
    error = StudyAiPalette.Rose,
    onError = Color.White,
    errorContainer = StudyAiPalette.RoseSoftLight,
    onErrorContainer = StudyAiPalette.RoseTextLight,
)

val StudyAiDarkColorScheme = darkColorScheme(
    primary = StudyAiPalette.PrimaryDark,
    onPrimary = Color.White,
    primaryContainer = StudyAiPalette.PrimarySoftDark,
    onPrimaryContainer = StudyAiPalette.PrimaryTextDark,
    secondary = StudyAiPalette.Teal,
    onSecondary = Color.White,
    secondaryContainer = StudyAiPalette.TealSoftDark,
    onSecondaryContainer = StudyAiPalette.TealTextDark,
    tertiary = StudyAiPalette.Amber,
    onTertiary = StudyAiPalette.CanvasDark,
    tertiaryContainer = StudyAiPalette.AmberSoftDark,
    onTertiaryContainer = StudyAiPalette.AmberTextDark,
    background = StudyAiPalette.CanvasDark,
    onBackground = StudyAiPalette.InkDark,
    surface = StudyAiPalette.SurfaceDark,
    onSurface = StudyAiPalette.InkDark,
    surfaceVariant = StudyAiPalette.SurfaceSubtleDark,
    onSurfaceVariant = StudyAiPalette.InkMutedDark,
    outline = StudyAiPalette.BorderDark,
    error = StudyAiPalette.Rose,
    onError = Color.White,
    errorContainer = StudyAiPalette.RoseSoftDark,
    onErrorContainer = StudyAiPalette.RoseTextDark,
)

@Immutable
data class StudyAiSemanticColors(
    val primarySoft: Color,
    val primaryText: Color,
    val tealSoft: Color,
    val tealText: Color,
    val amberSoft: Color,
    val amberText: Color,
    val roseSoft: Color,
    val roseText: Color,
    val violetSoft: Color,
    val violetText: Color,
    val inkSecondary: Color,
)

private val LightSemanticColors = StudyAiSemanticColors(
    primarySoft = StudyAiPalette.PrimarySoftLight,
    primaryText = StudyAiPalette.PrimaryTextLight,
    tealSoft = StudyAiPalette.TealSoftLight,
    tealText = StudyAiPalette.TealTextLight,
    amberSoft = StudyAiPalette.AmberSoftLight,
    amberText = StudyAiPalette.AmberTextLight,
    roseSoft = StudyAiPalette.RoseSoftLight,
    roseText = StudyAiPalette.RoseTextLight,
    violetSoft = StudyAiPalette.VioletSoftLight,
    violetText = StudyAiPalette.VioletTextLight,
    inkSecondary = StudyAiPalette.InkSecondaryLight,
)

private val DarkSemanticColors = StudyAiSemanticColors(
    primarySoft = StudyAiPalette.PrimarySoftDark,
    primaryText = StudyAiPalette.PrimaryTextDark,
    tealSoft = StudyAiPalette.TealSoftDark,
    tealText = StudyAiPalette.TealTextDark,
    amberSoft = StudyAiPalette.AmberSoftDark,
    amberText = StudyAiPalette.AmberTextDark,
    roseSoft = StudyAiPalette.RoseSoftDark,
    roseText = StudyAiPalette.RoseTextDark,
    violetSoft = StudyAiPalette.VioletSoftDark,
    violetText = StudyAiPalette.VioletTextDark,
    inkSecondary = StudyAiPalette.InkSecondaryDark,
)

val LocalStudyAiSemanticColors = staticCompositionLocalOf { LightSemanticColors }
val LocalStudyAiIsDark = staticCompositionLocalOf { false }

object StudyAiExtras {
    val colors: StudyAiSemanticColors
        @Composable
        @ReadOnlyComposable
        get() = LocalStudyAiSemanticColors.current

    val isDark: Boolean
        @Composable
        @ReadOnlyComposable
        get() = LocalStudyAiIsDark.current
}

val StudyAiCodeTextStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontWeight = FontWeight.Normal,
    fontSize = 12.sp,
    lineHeight = 18.sp,
)

val StudyAiTimestampTextStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontWeight = FontWeight.SemiBold,
    fontSize = 10.5.sp,
    lineHeight = 14.sp,
)

val StudyAiTypography = Typography(
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 29.sp,
        letterSpacing = (-0.25).sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        letterSpacing = (-0.15).sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.5.sp,
        lineHeight = 22.sp,
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 23.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 21.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.5.sp,
        lineHeight = 19.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 18.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.2.sp,
    ),
)

val StudyAiShapes = Shapes(
    small = RoundedCornerShape(6.dp),
    medium = RoundedCornerShape(8.dp),
    large = RoundedCornerShape(12.dp),
    extraLarge = RoundedCornerShape(16.dp),
)

@Composable
fun StudyAiTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) StudyAiDarkColorScheme else StudyAiLightColorScheme
    val semantics = if (darkTheme) DarkSemanticColors else LightSemanticColors

    CompositionLocalProvider(
        LocalStudyAiSemanticColors provides semantics,
        LocalStudyAiIsDark provides darkTheme,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = StudyAiTypography,
            shapes = StudyAiShapes,
            content = content,
        )
    }
}
