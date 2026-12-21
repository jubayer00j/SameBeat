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
    val Background = Color(0xFF000000)       // True OLED pitch black
    val SurfaceCard = Color(0xFF0E1015)      // Frosted dark glass card
    val ElevatedSurface = Color(0xFF141821)  // Input / chip surface
    val BorderSubtle = Color(0xFF1F242E)     // Crisp 1px card border
    val PrimaryText = Color(0xFFF8FAFC)      // Crisp cool white
    val SecondaryText = Color(0xFF94A3B8)    // Muted slate
    val AuroraCyan = Color(0xFF22D3EE)       // Primary cyan accent
    val AuroraEmerald = Color(0xFF10B981)    // Live / emerald accent
    val AuroraLavender = Color(0xFFA78BFA)   // Lavender accent
    val DangerCoral = Color(0xFFF43F5E)      // Destructive / error

    val CyanBorder = Color(0x6622D3EE)

    val AuroraGradient = Brush.horizontalGradient(
        colors = listOf(AuroraCyan, AuroraEmerald, AuroraLavender)
    )

    val AuroraBorderGradient = Brush.horizontalGradient(
        colors = listOf(AuroraLavender, AuroraCyan, AuroraEmerald)
    )

    val AuroraGlassFill = Brush.horizontalGradient(
        colors = listOf(
            Color(0x38A78BFA),
            Color(0x3022D3EE),
            Color(0x3410B981)
        )
    )

    val AuroraMeshCard = Brush.linearGradient(
        colors = listOf(
            Color(0xFF2A2454),
            Color(0xFF152538),
            Color(0xFF0E3D3B)
        )
    )
}

private val MidnightAuroraDarkScheme = darkColorScheme(
    primary = SameBeatColors.AuroraCyan,
    onPrimary = SameBeatColors.Background,
    secondary = SameBeatColors.AuroraEmerald,
    onSecondary = SameBeatColors.Background,
    tertiary = SameBeatColors.AuroraLavender,
    background = SameBeatColors.Background,
    onBackground = SameBeatColors.PrimaryText,
    surface = SameBeatColors.SurfaceCard,
    onSurface = SameBeatColors.PrimaryText,
    surfaceVariant = SameBeatColors.ElevatedSurface,
    onSurfaceVariant = SameBeatColors.SecondaryText,
    outline = SameBeatColors.BorderSubtle,
    error = SameBeatColors.DangerCoral
)

private val MidnightAuroraTypography = Typography(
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
        colorScheme = MidnightAuroraDarkScheme,
        typography = MidnightAuroraTypography,
        content = content
    )
}
