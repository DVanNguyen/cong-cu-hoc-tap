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
 * Token kích thước và nhịp khoảng cách 4/8dp theo chuẩn UI/UX Pro Max (Minimalism & Swiss Editorial).
 */
object StudyAiTokens {
    val ScreenHorizontalPadding = 16.dp
    val SectionGap = 14.dp
    val CardPadding = 16.dp
    val CardRadius = 20.dp
    val InnerRadius = 14.dp
    val PillRadius = 999.dp
    val MinTouchTarget = 48.dp
    val HeaderIconSize = 40.dp
    val PrimaryButtonHeight = 50.dp
}

/**
 * Hệ màu WCAG AA (>= 4.5:1 trên cả Light & Dark Mode).
 */
object StudyAiPalette {
    // Light Mode (Soft Editorial Paper)
    val CanvasLight = Color(0xFFF6F8FB)
    val SurfaceLight = Color(0xFFFFFFFF)
    val SurfaceSubtleLight = Color(0xFFEEF2F7)
    val InkLight = Color(0xFF0F172A)
    val InkSecondaryLight = Color(0xFF334155)
    val InkMutedLight = Color(0xFF475569)       // Contrast >= 7.1:1 on white
    val BorderLight = Color(0xFFDCE3EE)

    // Dark Mode (High-legibility Slate with visible borders)
    val CanvasDark = Color(0xFF0B1120)
    val SurfaceDark = Color(0xFF121A2B)
    val SurfaceSubtleDark = Color(0xFF1A253B)
    val InkDark = Color(0xFFF8FAFC)
    val InkSecondaryDark = Color(0xFFCBD5E1)
    val InkMutedDark = Color(0xFF94A3B8)        // Contrast >= 5.3:1 on #121A2B
    val BorderDark = Color(0xFF27344F)

    // Semantic Accents
    val PrimaryCobalt = Color(0xFF2563EB)
    val PrimaryDark = Color(0xFF3B82F6)
    val PrimarySoftLight = Color(0xFFEFF6FF)
    val PrimarySoftDark = Color(0x731E3A8A)     // #1E3A8A @ 45%
    val PrimaryTextLight = Color(0xFF1D4ED8)
    val PrimaryTextDark = Color(0xFF93C5FD)

    val Teal = Color(0xFF0D9488)
    val TealSoftLight = Color(0xFFECFDF5)
    val TealSoftDark = Color(0x80134E4A)        // #134E4A @ 50%
    val TealTextLight = Color(0xFF0F766E)
    val TealTextDark = Color(0xFF5EEAD4)

    val Amber = Color(0xFFD97706)
    val AmberSoftLight = Color(0xFFFFFBEB)
    val AmberSoftDark = Color(0x7378350F)       // #78350F @ 45%
    val AmberTextLight = Color(0xFFB45309)
    val AmberTextDark = Color(0xFFFCD34D)

    val Violet = Color(0xFF7C3AED)
    val VioletSoftLight = Color(0xFFF5F3FF)
    val VioletSoftDark = Color(0x664C1D95)
    val VioletTextLight = Color(0xFF6D28D9)
    val VioletTextDark = Color(0xFFC4B5FD)

    val Rose = Color(0xFFE11D48)
    val RoseSoftLight = Color(0xFFFFF1F2)
    val RoseSoftDark = Color(0x73881337)        // #881337 @ 45%
    val RoseTextLight = Color(0xFFBE123C)
    val RoseTextDark = Color(0xFFFDA4AF)

    val CodeBg = Color(0xFF0F172A)
    val CodeBorder = Color(0xFF27344F)
    val CodeInk = Color(0xFFE2E8F0)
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
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(24.dp),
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
