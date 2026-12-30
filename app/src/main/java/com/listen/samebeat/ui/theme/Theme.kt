package com.listen.samebeat.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.listen.samebeat.data.model.SameBeatUiStyle

/**
 * Centralized UI theme token set driving all 3 switchable SameBeat styles:
 *  - [SameBeatUiStyle.MIDNIGHT_AURORA]: OLED #000000, #0E1015 cards, cyan/emerald/lavender aurora glows.
 *  - [SameBeatUiStyle.LIQUID_GLASS]: Translucent frosted glass layers, crisp specular inner highlights,
 *    and deep ambient backdrop wash (lightweight, smooth on Android 8.1 / 3 GB RAM without heavy blurs).
 *  - [SameBeatUiStyle.MINIMAL_PRO]: Calm flat charcoal (#0D0D0D / #181818), hairline borders,
 *    high-contrast white/gray typography, restrained single accent, zero neon glows or animated gradients.
 */
@Immutable
data class SameBeatThemeTokens(
    val style: SameBeatUiStyle,
    val background: Color,
    val surfaceCard: Color,
    val elevatedSurface: Color,
    val sheetSurface: Color,
    val dialogSurface: Color,
    val menuSurface: Color,
    val dockSurface: Color,
    val miniPlayerSurface: Color,
    val borderSubtle: Color,
    val borderHighlight: Color,
    val primaryText: Color,
    val secondaryText: Color,
    val accentPrimary: Color,
    val accentSecondary: Color,
    val accentTertiary: Color,
    val danger: Color,
    val accentBorder: Color,
    val ownChatBubbleBrush: Brush,
    val ownChatBubbleBorder: Color,
    val otherChatBubbleBg: Color,
    val otherChatBubbleBorder: Color,
    val backdropBrush: Brush,
    val glassSheenBrush: Brush?,
    val glassSpecularBorderBrush: Brush?,
    val auroraGradient: Brush,
    val auroraBorderGradient: Brush,
    val auroraGlassFill: Brush,
    val auroraMeshCard: Brush,
    val enableAuroraGlow: Boolean,
    val enableAnimatedBorder: Boolean,
    val isGlassStyle: Boolean,
    val cardShadowDp: Dp
) {
    companion object {
        val MidnightAurora: SameBeatThemeTokens = SameBeatThemeTokens(
            style = SameBeatUiStyle.MIDNIGHT_AURORA,
            background = Color(0xFF000000),
            surfaceCard = Color(0xFF0E1015),
            elevatedSurface = Color(0xFF141821),
            sheetSurface = Color(0xFF0E1015),
            dialogSurface = Color(0xFF0E1015),
            menuSurface = Color(0xFF141821),
            dockSurface = Color(0xF50E1015),
            miniPlayerSurface = Color(0xF70E1015),
            borderSubtle = Color(0xFF1F242E),
            borderHighlight = Color(0x6622D3EE),
            primaryText = Color(0xFFF8FAFC),
            secondaryText = Color(0xFF94A3B8),
            accentPrimary = Color(0xFF22D3EE),
            accentSecondary = Color(0xFF10B981),
            accentTertiary = Color(0xFFA78BFA),
            danger = Color(0xFFF43F5E),
            accentBorder = Color(0x6622D3EE),
            ownChatBubbleBrush = Brush.linearGradient(
                listOf(Color(0xFF0A242B), Color(0xFF0E2F36))
            ),
            ownChatBubbleBorder = Color(0x5922D3EE),
            otherChatBubbleBg = Color(0xFF0E1015),
            otherChatBubbleBorder = Color(0xFF1F242E),
            backdropBrush = Brush.verticalGradient(
                listOf(Color(0xFF000000), Color(0xFF000000))
            ),
            glassSheenBrush = null,
            glassSpecularBorderBrush = null,
            auroraGradient = Brush.horizontalGradient(
                listOf(Color(0xFF22D3EE), Color(0xFF10B981), Color(0xFFA78BFA))
            ),
            auroraBorderGradient = Brush.horizontalGradient(
                listOf(Color(0xFFA78BFA), Color(0xFF22D3EE), Color(0xFF10B981))
            ),
            auroraGlassFill = Brush.horizontalGradient(
                listOf(Color(0x38A78BFA), Color(0x3022D3EE), Color(0x3410B981))
            ),
            auroraMeshCard = Brush.linearGradient(
                listOf(Color(0xFF2A2454), Color(0xFF152538), Color(0xFF0E3D3B))
            ),
            enableAuroraGlow = true,
            enableAnimatedBorder = true,
            isGlassStyle = false,
            cardShadowDp = 16.dp
        )

        val LiquidGlass: SameBeatThemeTokens = SameBeatThemeTokens(
            style = SameBeatUiStyle.LIQUID_GLASS,
            background = Color(0xFF060C18),
            surfaceCard = Color(0xBF131E32),
            elevatedSurface = Color(0xC21B2942),
            sheetSurface = Color(0xEB0F192B),
            dialogSurface = Color(0xF0121E33),
            menuSurface = Color(0xF215233B),
            dockSurface = Color(0xD9101B2E),
            miniPlayerSurface = Color(0xDC132138),
            borderSubtle = Color(0x42FFFFFF),
            borderHighlight = Color(0x7A7DD3FC),
            primaryText = Color(0xFFF8FAFC),
            secondaryText = Color(0xFFB4C6DF),
            accentPrimary = Color(0xFF38BDF8),
            accentSecondary = Color(0xFF34D399),
            accentTertiary = Color(0xFFC4B5FD),
            danger = Color(0xFFFB7185),
            accentBorder = Color(0x7538BDF8),
            ownChatBubbleBrush = Brush.linearGradient(
                listOf(Color(0xCC11354F), Color(0xCC184863))
            ),
            ownChatBubbleBorder = Color(0x7A7DD3FC),
            otherChatBubbleBg = Color(0xC4142136),
            otherChatBubbleBorder = Color(0x47FFFFFF),
            backdropBrush = Brush.verticalGradient(
                listOf(
                    Color(0xFF09162B),
                    Color(0xFF071020),
                    Color(0xFF060A14),
                    Color(0xFF081423)
                )
            ),
            glassSheenBrush = Brush.verticalGradient(
                listOf(
                    Color(0x2BFFFFFF),
                    Color(0x0DFFFFFF),
                    Color(0x1438BDF8)
                )
            ),
            glassSpecularBorderBrush = Brush.linearGradient(
                listOf(
                    Color(0x6BFFFFFF),
                    Color(0x26FFFFFF),
                    Color(0x4A7DD3FC)
                )
            ),
            auroraGradient = Brush.horizontalGradient(
                listOf(Color(0xFF38BDF8), Color(0xFF34D399), Color(0xFFC4B5FD))
            ),
            auroraBorderGradient = Brush.horizontalGradient(
                listOf(Color(0x7AFFFFFF), Color(0x8838BDF8), Color(0x66C4B5FD))
            ),
            auroraGlassFill = Brush.horizontalGradient(
                listOf(Color(0x36FFFFFF), Color(0x3338BDF8), Color(0x2E34D399))
            ),
            auroraMeshCard = Brush.linearGradient(
                listOf(Color(0xCC1D2F52), Color(0xCC142942), Color(0xCC123847))
            ),
            enableAuroraGlow = true,
            enableAnimatedBorder = true,
            isGlassStyle = true,
            cardShadowDp = 12.dp
        )

        val MinimalPro: SameBeatThemeTokens = SameBeatThemeTokens(
            style = SameBeatUiStyle.MINIMAL_PRO,
            background = Color(0xFF0D0D0D),
            surfaceCard = Color(0xFF181818),
            elevatedSurface = Color(0xFF222222),
            sheetSurface = Color(0xFF181818),
            dialogSurface = Color(0xFF1B1B1B),
            menuSurface = Color(0xFF222222),
            dockSurface = Color(0xFA141414),
            miniPlayerSurface = Color(0xFA1B1B1B),
            borderSubtle = Color(0xFF2A2A2A),
            borderHighlight = Color(0xFF3D3D3D),
            primaryText = Color(0xFFFFFFFF),
            secondaryText = Color(0xFFA7A7A7),
            accentPrimary = Color(0xFF1DB954),
            accentSecondary = Color(0xFF1DB954),
            accentTertiary = Color(0xFFD4D4D4),
            danger = Color(0xFFEF4444),
            accentBorder = Color(0x661DB954),
            ownChatBubbleBrush = Brush.linearGradient(
                listOf(Color(0xFF1D3526), Color(0xFF1D3526))
            ),
            ownChatBubbleBorder = Color(0x551DB954),
            otherChatBubbleBg = Color(0xFF1E1E1E),
            otherChatBubbleBorder = Color(0xFF2D2D2D),
            backdropBrush = Brush.verticalGradient(
                listOf(Color(0xFF0D0D0D), Color(0xFF0D0D0D))
            ),
            glassSheenBrush = null,
            glassSpecularBorderBrush = null,
            auroraGradient = Brush.horizontalGradient(
                listOf(Color(0xFF1DB954), Color(0xFF1DB954))
            ),
            auroraBorderGradient = Brush.horizontalGradient(
                listOf(Color(0xFF323232), Color(0xFF323232))
            ),
            auroraGlassFill = Brush.horizontalGradient(
                listOf(Color(0x241DB954), Color(0x241DB954))
            ),
            auroraMeshCard = Brush.linearGradient(
                listOf(Color(0xFF1C1C1C), Color(0xFF181818))
            ),
            enableAuroraGlow = false,
            enableAnimatedBorder = false,
            isGlassStyle = false,
            cardShadowDp = 4.dp
        )

        fun forStyle(style: SameBeatUiStyle): SameBeatThemeTokens = when (style) {
            SameBeatUiStyle.MIDNIGHT_AURORA -> MidnightAurora
            SameBeatUiStyle.LIQUID_GLASS -> LiquidGlass
            SameBeatUiStyle.MINIMAL_PRO -> MinimalPro
        }
    }
}

val LocalSameBeatTheme = compositionLocalOf { SameBeatThemeTokens.MidnightAurora }

/**
 * Snapshot-state-backed active palette so every existing `SameBeatColors.*` reference
 * across screens, cards, dialogs, bottom sheets, menus, popups, and chat bubbles
 * updates live when switching [SameBeatUiStyle].
 */
object SameBeatColors {
    private var activeTokens by mutableStateOf(SameBeatThemeTokens.MidnightAurora)

    fun applyTokens(tokens: SameBeatThemeTokens) {
        if (activeTokens.style != tokens.style) {
            activeTokens = tokens
        }
    }

    val ActiveStyle: SameBeatUiStyle get() = activeTokens.style
    val IsGlassStyle: Boolean get() = activeTokens.isGlassStyle
    val EnableAuroraGlow: Boolean get() = activeTokens.enableAuroraGlow
    val EnableAnimatedBorder: Boolean get() = activeTokens.enableAnimatedBorder

    val Background: Color get() = activeTokens.background
    val SurfaceCard: Color get() = activeTokens.surfaceCard
    val ElevatedSurface: Color get() = activeTokens.elevatedSurface
    val SheetSurface: Color get() = activeTokens.sheetSurface
    val DialogSurface: Color get() = activeTokens.dialogSurface
    val MenuSurface: Color get() = activeTokens.menuSurface
    val DockSurface: Color get() = activeTokens.dockSurface
    val MiniPlayerSurface: Color get() = activeTokens.miniPlayerSurface
    val BorderSubtle: Color get() = activeTokens.borderSubtle
    val BorderHighlight: Color get() = activeTokens.borderHighlight
    val PrimaryText: Color get() = activeTokens.primaryText
    val SecondaryText: Color get() = activeTokens.secondaryText
    val AuroraCyan: Color get() = activeTokens.accentPrimary
    val AuroraEmerald: Color get() = activeTokens.accentSecondary
    val AuroraLavender: Color get() = activeTokens.accentTertiary
    val DangerCoral: Color get() = activeTokens.danger
    val CyanBorder: Color get() = activeTokens.accentBorder

    val AuroraGradient: Brush get() = activeTokens.auroraGradient
    val AuroraBorderGradient: Brush get() = activeTokens.auroraBorderGradient
    val AuroraGlassFill: Brush get() = activeTokens.auroraGlassFill
    val AuroraMeshCard: Brush get() = activeTokens.auroraMeshCard
    val BackdropBrush: Brush get() = activeTokens.backdropBrush
}

/**
 * Applies the active theme's full-screen background canvas:
 * OLED black for Midnight Aurora, ambient layered depth wash for Liquid Glass,
 * and flat #0D0D0D for Minimal Pro.
 */
fun Modifier.sameBeatAppBackdrop(tokens: SameBeatThemeTokens): Modifier =
    this.background(tokens.backdropBrush)

/**
 * Applies the active theme's card/container styling (frosted translucent fill + specular
 * inner highlight for Liquid Glass; OLED card for Midnight Aurora; crisp flat surface for Minimal Pro).
 */
fun Modifier.sameBeatCardSurface(
    shape: Shape,
    tokens: SameBeatThemeTokens,
    elevated: Boolean = false,
    highlightedBorder: Boolean = false
): Modifier {
    val fill = if (elevated) tokens.elevatedSurface else tokens.surfaceCard
    val base = this
        .clip(shape)
        .background(fill)
    val withSheen = if (tokens.isGlassStyle && tokens.glassSheenBrush != null) {
        base.background(tokens.glassSheenBrush)
    } else {
        base
    }
    return when {
        highlightedBorder -> withSheen.border(1.dp, tokens.borderHighlight, shape)
        tokens.isGlassStyle && tokens.glassSpecularBorderBrush != null ->
            withSheen.border(1.dp, tokens.glassSpecularBorderBrush, shape)
        else -> withSheen.border(1.dp, tokens.borderSubtle, shape)
    }
}

private fun buildDarkColorScheme(tokens: SameBeatThemeTokens): ColorScheme = darkColorScheme(
    primary = tokens.accentPrimary,
    onPrimary = tokens.background,
    secondary = tokens.accentSecondary,
    onSecondary = tokens.background,
    tertiary = tokens.accentTertiary,
    background = tokens.background,
    onBackground = tokens.primaryText,
    surface = tokens.surfaceCard,
    onSurface = tokens.primaryText,
    surfaceVariant = tokens.elevatedSurface,
    onSurfaceVariant = tokens.secondaryText,
    outline = tokens.borderSubtle,
    error = tokens.danger
)

private fun buildTypography(tokens: SameBeatThemeTokens): Typography = Typography(
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.3).sp,
        color = tokens.primaryText
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        color = tokens.primaryText
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        color = tokens.primaryText
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 18.sp,
        color = tokens.primaryText
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 21.sp,
        color = tokens.primaryText
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 19.sp,
        color = tokens.secondaryText
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 18.sp,
        color = tokens.primaryText
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 15.sp,
        color = tokens.secondaryText
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        color = tokens.secondaryText
    )
)

@Composable
fun SameBeatTheme(
    uiStyle: SameBeatUiStyle = SameBeatUiStyle.MIDNIGHT_AURORA,
    content: @Composable () -> Unit
) {
    val tokens = SameBeatThemeTokens.forStyle(uiStyle)
    SameBeatColors.applyTokens(tokens)
    CompositionLocalProvider(LocalSameBeatTheme provides tokens) {
        MaterialTheme(
            colorScheme = buildDarkColorScheme(tokens),
            typography = buildTypography(tokens),
            content = content
        )
    }
}
