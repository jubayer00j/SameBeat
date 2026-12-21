package com.listen.samebeat.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object SameBeatColors {
    val Background = Color(0xFF120F0E)       // Deep espresso-dark
    val SurfaceCard = Color(0xFF1C1715)      // Warm frosted card
    val ElevatedSurface = Color(0xFF151210)  // Icon / elevated surface
    val InputGlass = Color(0xFF221C19)       // Pill input glass
    val PrimaryText = Color(0xFFF7F2EC)      // Warm cream-white
    val SecondaryText = Color(0xFFB3A79E)    // Muted warm taupe
    val AmberGold = Color(0xFFFFAD42)        // Accent start
    val SunsetCoral = Color(0xFFFF5F6D)      // Accent end / live dot
    val OnlineGreen = Color(0xFF34D399)      // Connected / online dot
    val SubtleBorder = Color(0x2EFFFFFF)
    val AmberBorder = Color(0x55FFAD42)
    val DangerRed = Color(0xFFFF5F6D)

    val AccentGradient = Brush.horizontalGradient(
        colors = listOf(AmberGold, SunsetCoral)
    )

    val SubtleGlowGradient = Brush.verticalGradient(
        colors = listOf(Color(0x28FFAD42), Color(0x00120F0E))
    )
}

private val SameBeatDarkScheme = darkColorScheme(
    primary = SameBeatColors.AmberGold,
    onPrimary = SameBeatColors.Background,
    secondary = SameBeatColors.SunsetCoral,
    onSecondary = SameBeatColors.PrimaryText,
    tertiary = SameBeatColors.OnlineGreen,
    background = SameBeatColors.Background,
    onBackground = SameBeatColors.PrimaryText,
    surface = SameBeatColors.SurfaceCard,
    onSurface = SameBeatColors.PrimaryText,
    surfaceVariant = SameBeatColors.ElevatedSurface,
    onSurfaceVariant = SameBeatColors.SecondaryText,
    outline = SameBeatColors.SubtleBorder,
    error = SameBeatColors.SunsetCoral
)

private val SameBeatTypography = Typography(
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.3).sp,
        color = SameBeatColors.PrimaryText
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        color = SameBeatColors.PrimaryText
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        color = SameBeatColors.PrimaryText
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 18.sp,
        color = SameBeatColors.PrimaryText
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 21.sp,
        color = SameBeatColors.PrimaryText
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 19.sp,
        color = SameBeatColors.SecondaryText
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 18.sp,
        color = SameBeatColors.PrimaryText
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 15.sp,
        color = SameBeatColors.SecondaryText
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        color = SameBeatColors.SecondaryText
    )
)

@Composable
fun SameBeatTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = SameBeatDarkScheme,
        typography = SameBeatTypography,
        content = content
    )
}
