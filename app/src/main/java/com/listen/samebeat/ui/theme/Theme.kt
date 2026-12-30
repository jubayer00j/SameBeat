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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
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
 *  - [SameBeatUiStyle.LIQUID_GLASS]: Diffused multi-orb ambient glowing backdrop with thick frosted glass
 *    surfaces (zero text bleed-through), top-half gloss sheen, and diagonal specular rim highlights
 *    (lightweight & statically cached on API < 31 for smooth Android 8.1 / 3 GB RAM performance).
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
    val glassActivePillBrush: Brush?,
    val glassActivePillBorderBrush: Brush?,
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
            glassActivePillBrush = null,
            glassActivePillBorderBrush = null,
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
            background = Color(0xFF07101C),
            // Thick frosted glass fills (0.80f–0.95f) so sharp text NEVER bleeds through behind overlays
            surfaceCard = Color(0xCC162336),
            elevatedSurface = Color(0xD61E2E46),
            sheetSurface = Color(0xF20D1829),
            dialogSurface = Color(0xF2122036),
            menuSurface = Color(0xEB16253A),
            dockSurface = Color(0xE0111F33),
            miniPlayerSurface = Color(0xDE14243A),
            borderSubtle = Color(0x47FFFFFF),
            borderHighlight = Color(0x9E7DD3FC),
            primaryText = Color(0xFFF8FAFC),
            secondaryText = Color(0xFFBBD0E8),
            accentPrimary = Color(0xFF38BDF8),
            accentSecondary = Color(0xFF2DD4BF),
            accentTertiary = Color(0xFFC4B5FD),
            danger = Color(0xFFFB7185),
            accentBorder = Color(0x9438BDF8),
            ownChatBubbleBrush = Brush.linearGradient(
                listOf(Color(0xD9123B58), Color(0xD9184F6D))
            ),
            ownChatBubbleBorder = Color(0x8C7DD3FC),
            otherChatBubbleBg = Color(0xD115243A),
            otherChatBubbleBorder = Color(0x52FFFFFF),
            backdropBrush = Brush.verticalGradient(
                listOf(
                    Color(0xFF0A1B2E),
                    Color(0xFF0B1426),
                    Color(0xFF0E1326),
                    Color(0xFF081B29)
                )
            ),
            // Subtle top-half inner gloss sheen matching frosted glass reflections
            glassSheenBrush = Brush.verticalGradient(
                colorStops = arrayOf(
                    0.0f to Color(0x2BFFFFFF),
                    0.35f to Color(0x0EFFFFFF),
                    0.62f to Color(0x00FFFFFF),
                    1.0f to Color(0x1038BDF8)
                )
            ),
            // Crisp thin diagonal specular white-to-transparent-to-cyan rim highlight
            glassSpecularBorderBrush = Brush.linearGradient(
                colorStops = arrayOf(
                    0.0f to Color(0x85FFFFFF),
                    0.32f to Color(0x2BFFFFFF),
                    0.68f to Color(0x17FFFFFF),
                    1.0f to Color(0x667DD3FC)
                )
            ),
            // Glowing translucent cyan frosted fill for active pills (Start a Room, active dock tab, active mood chip)
            glassActivePillBrush = Brush.horizontalGradient(
                listOf(
                    Color(0x5938BDF8),
                    Color(0x4722D3EE),
                    Color(0x522DD4BF)
                )
            ),
            glassActivePillBorderBrush = Brush.linearGradient(
                listOf(
                    Color(0xD9A5F3FC),
                    Color(0xA638BDF8),
                    Color(0x80FFFFFF)
                )
            ),
            auroraGradient = Brush.horizontalGradient(
                listOf(Color(0xFF38BDF8), Color(0xFF2DD4BF), Color(0xFFC4B5FD))
            ),
            auroraBorderGradient = Brush.linearGradient(
                listOf(Color(0xD9A5F3FC), Color(0xA638BDF8), Color(0x80C4B5FD))
            ),
            auroraGlassFill = Brush.horizontalGradient(
                listOf(Color(0x5238BDF8), Color(0x4222D3EE), Color(0x4A2DD4BF))
            ),
            auroraMeshCard = Brush.linearGradient(
                listOf(Color(0xD41B3152), Color(0xD4142843), Color(0xD4113B4B))
            ),
            enableAuroraGlow = true,
            enableAnimatedBorder = true,
            isGlassStyle = true,
            cardShadowDp = 14.dp
        )

        val MinimalPro: SameBeatThemeTokens = SameBeatThemeTokens(
            style = SameBeatUiStyle.MINIMAL_PRO,
            background = Color(0xFF080808),
            surfaceCard = Color(0xFF181818),
            elevatedSurface = Color(0xFF212121),
            sheetSurface = Color(0xFF181818),
            dialogSurface = Color(0xFF1E1E1E),
            menuSurface = Color(0xFF212121),
            dockSurface = Color(0xFF080808),
            miniPlayerSurface = Color(0xFF212121),
            borderSubtle = Color(0xFF1E1E1E),
            borderHighlight = Color(0xFF333333),
            primaryText = Color(0xFFFFFFFF),
            secondaryText = Color(0xFFA0A0A0),
            accentPrimary = Color(0xFFFFFFFF),
            accentSecondary = Color(0xFF1DB954),
            accentTertiary = Color(0xFFD4D4D4),
            danger = Color(0xFFEF4444),
            accentBorder = Color(0x33FFFFFF),
            ownChatBubbleBrush = Brush.linearGradient(
                listOf(Color(0xFF2A2A2A), Color(0xFF2A2A2A))
            ),
            ownChatBubbleBorder = Color.Transparent,
            otherChatBubbleBg = Color(0xFF181818),
            otherChatBubbleBorder = Color.Transparent,
            backdropBrush = Brush.verticalGradient(
                listOf(Color(0xFF080808), Color(0xFF080808))
            ),
            glassSheenBrush = null,
            glassSpecularBorderBrush = null,
            glassActivePillBrush = null,
            glassActivePillBorderBrush = null,
            auroraGradient = Brush.horizontalGradient(
                listOf(Color(0xFFFFFFFF), Color(0xFFFFFFFF))
            ),
            auroraBorderGradient = Brush.horizontalGradient(
                listOf(Color(0xFF2A2A2A), Color(0xFF2A2A2A))
            ),
            auroraGlassFill = Brush.horizontalGradient(
                listOf(Color(0xFFFFFFFF), Color(0xFFFFFFFF))
            ),
            auroraMeshCard = Brush.linearGradient(
                listOf(Color(0xFF181818), Color(0xFF181818))
            ),
            enableAuroraGlow = false,
            enableAnimatedBorder = false,
            isGlassStyle = false,
            cardShadowDp = 0.dp
        )

        fun forStyle(style: SameBeatUiStyle): SameBeatThemeTokens = when (style) {
            SameBeatUiStyle.MIDNIGHT_AURORA -> MidnightAurora
            SameBeatUiStyle.LIQUID_GLASS -> LiquidGlass
            SameBeatUiStyle.MINIMAL_PRO -> MinimalPro
        }
    }

    val isMinimalStyle: Boolean
        get() = style == SameBeatUiStyle.MINIMAL_PRO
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
    val IsMinimalStyle: Boolean get() = activeTokens.isMinimalStyle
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
 *  - Midnight Aurora: pure OLED #000000
 *  - Liquid Glass: statically cached multi-orb diffused ambient mesh backdrop (deep slate-navy base
 *    with cyan, electric teal, deep indigo, soft violet, and a hint of magenta/amber — zero per-frame
 *    allocations so scrolling stays silky smooth on Android 8.1 / 3 GB RAM)
 *  - Minimal Pro: flat #0D0D0D
 */
fun Modifier.sameBeatAppBackdrop(tokens: SameBeatThemeTokens): Modifier {
    if (!tokens.isGlassStyle) {
        return this.background(tokens.backdropBrush)
    }
    return this.drawWithCache {
        val w = size.width.coerceAtLeast(1f)
        val h = size.height.coerceAtLeast(1f)
        val minDim = size.minDimension.coerceAtLeast(1f)

        val baseFill = tokens.backdropBrush
        val topLeftCyanOrb = Brush.radialGradient(
            colors = listOf(
                Color(0x6606B6D4),
                Color(0x360EA5E9),
                Color.Transparent
            ),
            center = Offset(w * 0.14f, h * 0.08f),
            radius = minDim * 0.88f
        )
        val upperRightIndigoOrb = Brush.radialGradient(
            colors = listOf(
                Color(0x4A4338CA),
                Color(0x22312E81),
                Color.Transparent
            ),
            center = Offset(w * 0.90f, h * 0.22f),
            radius = minDim * 0.76f
        )
        val midRightVioletMagentaOrb = Brush.radialGradient(
            colors = listOf(
                Color(0x529333EA),
                Color(0x30C026D3),
                Color.Transparent
            ),
            center = Offset(w * 0.86f, h * 0.56f),
            radius = minDim * 0.86f
        )
        val lowerLeftWarmHintOrb = Brush.radialGradient(
            colors = listOf(
                Color(0x2ED946EF),
                Color(0x1AF59E0B),
                Color.Transparent
            ),
            center = Offset(w * 0.10f, h * 0.66f),
            radius = minDim * 0.68f
        )
        val bottomTealOrb = Brush.radialGradient(
            colors = listOf(
                Color(0x5C14B8A6),
                Color(0x3322D3EE),
                Color.Transparent
            ),
            center = Offset(w * 0.52f, h * 0.94f),
            radius = minDim * 0.92f
        )

        onDrawBehind {
            drawRect(brush = baseFill)
            drawRect(brush = topLeftCyanOrb)
            drawRect(brush = upperRightIndigoOrb)
            drawRect(brush = midRightVioletMagentaOrb)
            drawRect(brush = lowerLeftWarmHintOrb)
            drawRect(brush = bottomTealOrb)
        }
    }
}

/**
 * Applies the active theme's card/container styling:
 *  - Liquid Glass: thick frosted translucent fill (zero sharp bleed-through), top-half gloss sheen,
 *    and crisp thin diagonal specular white-to-transparent-to-cyan rim highlight.
 *  - Midnight Aurora & Minimal Pro: existing flat/OLED surface + crisp 1dp border.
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
    if (tokens.isMinimalStyle) {
        return base
    }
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

/**
 * Shared frosted glass / minimal pill modifier for mood chips, active bottom dock tabs, and hero pills
 * ("Start a Room", "Join", filter pills).
 */
fun Modifier.sameBeatGlassPill(
    shape: Shape,
    tokens: SameBeatThemeTokens,
    active: Boolean = false
): Modifier {
    if (tokens.isMinimalStyle) {
        return this
            .clip(shape)
            .background(if (active) Color.White else tokens.elevatedSurface)
    }
    if (!tokens.isGlassStyle) {
        return if (active) {
            this
                .clip(shape)
                .background(tokens.accentPrimary.copy(alpha = 0.16f))
                .border(1.dp, tokens.accentPrimary, shape)
        } else {
            this
                .clip(shape)
                .background(tokens.surfaceCard)
                .border(1.dp, tokens.borderSubtle, shape)
        }
    }
    return if (active) {
        this
            .clip(shape)
            .background(tokens.surfaceCard.copy(alpha = 0.72f))
            .then(
                if (tokens.glassActivePillBrush != null) Modifier.background(tokens.glassActivePillBrush)
                else Modifier
            )
            .then(
                if (tokens.glassSheenBrush != null) Modifier.background(tokens.glassSheenBrush)
                else Modifier
            )
            .border(
                width = 1.15.dp,
                brush = tokens.glassActivePillBorderBrush ?: tokens.auroraBorderGradient,
                shape = shape
            )
    } else {
        this
            .clip(shape)
            .background(tokens.elevatedSurface.copy(alpha = 0.78f))
            .then(
                if (tokens.glassSheenBrush != null) Modifier.background(tokens.glassSheenBrush)
                else Modifier
            )
            .border(
                width = 1.dp,
                brush = tokens.glassSpecularBorderBrush ?: Brush.horizontalGradient(
                    listOf(tokens.borderSubtle, tokens.borderSubtle)
                ),
                shape = shape
            )
    }
}

/**
 * Shared popup modifier for 3-dot DropdownMenus, long-press context popups,
 * and Snackbars — thick frosted fill in Liquid Glass, solid borderless charcoal in Minimal Pro.
 */
fun Modifier.sameBeatGlassPopupSurface(
    shape: Shape,
    tokens: SameBeatThemeTokens
): Modifier {
    val base = this
        .clip(shape)
        .background(tokens.menuSurface)
    if (tokens.isMinimalStyle) {
        return base
    }
    return if (tokens.isGlassStyle) {
        base
            .then(
                if (tokens.glassSheenBrush != null) Modifier.background(tokens.glassSheenBrush)
                else Modifier
            )
            .border(
                width = 1.dp,
                brush = tokens.glassSpecularBorderBrush ?: Brush.horizontalGradient(
                    listOf(tokens.borderHighlight, tokens.borderSubtle)
                ),
                shape = shape
            )
    } else {
        base.border(1.dp, tokens.borderSubtle, shape)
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
