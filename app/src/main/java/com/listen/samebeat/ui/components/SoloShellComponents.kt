package com.listen.samebeat.ui.components

import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.ColorUtils
import androidx.palette.graphics.Palette
import coil3.ImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.listen.samebeat.data.model.Track
import com.listen.samebeat.ui.theme.LocalSameBeatTheme
import com.listen.samebeat.ui.theme.SameBeatColors
import com.listen.samebeat.ui.theme.sameBeatGlassPill
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Pure JVM-testable layout mode classification for responsive phone vs tablet rendering.
 */
enum class DeviceLayoutMode {
    PHONE,
    TABLET_PORTRAIT,
    TABLET_LANDSCAPE
}

/**
 * Pure JVM-testable tablet breakpoint & width-constraint helper.
 * Leaves phones (`widthDp < 600f`) completely untouched while keeping portrait/landscape tablets balanced.
 */
object SameBeatTabletLayout {
    const val TABLET_MIN_WIDTH_DP = 600f
    const val BOTTOM_CHROME_MAX_WIDTH_DP = 600f
    const val MODAL_SHEET_MAX_WIDTH_DP = 640f
    const val LANDSCAPE_LYRICS_SHEET_MAX_WIDTH_DP = 880f
    const val DETAIL_CONTENT_MAX_WIDTH_DP = 760f
    const val PORTRAIT_NOW_PLAYING_MAX_WIDTH_DP = 640f
    const val PHONE_CHAT_BUBBLE_MAX_WIDTH_DP = 285f
    const val TABLET_CHAT_BUBBLE_WIDTH_FRACTION = 0.68f
    const val TABLET_CHAT_BUBBLE_HARD_CAP_DP = 560f

    fun resolveLayoutMode(widthDp: Float, heightDp: Float): DeviceLayoutMode = when {
        widthDp < TABLET_MIN_WIDTH_DP -> DeviceLayoutMode.PHONE
        widthDp > heightDp -> DeviceLayoutMode.TABLET_LANDSCAPE
        else -> DeviceLayoutMode.TABLET_PORTRAIT
    }

    fun isTablet(widthDp: Float): Boolean = widthDp >= TABLET_MIN_WIDTH_DP

    fun isTabletLandscape(widthDp: Float, heightDp: Float): Boolean =
        resolveLayoutMode(widthDp, heightDp) == DeviceLayoutMode.TABLET_LANDSCAPE

    fun bottomChromeMaxWidthDp(widthDp: Float): Float? =
        if (isTablet(widthDp)) BOTTOM_CHROME_MAX_WIDTH_DP else null

    fun detailContentMaxWidthDp(widthDp: Float): Float? =
        if (isTablet(widthDp)) DETAIL_CONTENT_MAX_WIDTH_DP else null

    fun modalSheetMaxWidthDp(
        widthDp: Float,
        heightDp: Float = widthDp,
        allowWideLandscape: Boolean = false
    ): Float = if (allowWideLandscape && isTabletLandscape(widthDp, heightDp)) {
        LANDSCAPE_LYRICS_SHEET_MAX_WIDTH_DP
    } else {
        MODAL_SHEET_MAX_WIDTH_DP
    }

    fun chatBubbleMaxWidthDp(widthDp: Float): Float {
        if (widthDp < TABLET_MIN_WIDTH_DP) return PHONE_CHAT_BUBBLE_MAX_WIDTH_DP
        return (widthDp * TABLET_CHAT_BUBBLE_WIDTH_FRACTION)
            .coerceIn(PHONE_CHAT_BUBBLE_MAX_WIDTH_DP, TABLET_CHAT_BUBBLE_HARD_CAP_DP)
    }

    fun useTwoColumnNowPlaying(widthDp: Float, heightDp: Float): Boolean =
        isTabletLandscape(widthDp, heightDp)
}

/**
 * Pure JVM-testable helper for consistent edge-to-edge bottom scroll clearance across
 * Android 8.1 hardware-button devices (0dp nav inset) and Android 15/16 3-button or gesture bars.
 */
object SameBeatInsetsLayoutHelper {
    const val TAB_BAR_CLEARANCE_DP = 92f
    const val TAB_BAR_WITH_MINI_PLAYER_CLEARANCE_DP = 164f
    const val MINI_PLAYER_ONLY_CLEARANCE_DP = 96f
    const val BASE_SCROLL_CLEARANCE_DP = 24f

    fun tabContentBottomPaddingDp(navBarBottomDp: Float, hasMiniPlayer: Boolean): Float {
        val safeNav = navBarBottomDp.coerceAtLeast(0f)
        return safeNav + if (hasMiniPlayer) TAB_BAR_WITH_MINI_PLAYER_CLEARANCE_DP else TAB_BAR_CLEARANCE_DP
    }

    fun detailContentBottomPaddingDp(hasMiniPlayer: Boolean): Float =
        if (hasMiniPlayer) MINI_PLAYER_ONLY_CLEARANCE_DP else BASE_SCROLL_CLEARANCE_DP
}

/**
 * Theme-matched bottom chrome backing for docked/floating navigation bars and mini-players.
 * Keeps `0.dp` extra height on Android 8.1 hardware-button devices while preventing scrolling
 * content from bleeding beneath the floating dock or Android 15/16 3-button/gesture nav bar.
 * On tablets (`>= 600.dp`), centers the inner bar/mini-player cleanly at max `600.dp` while
 * keeping the opaque/scrim backing full-width edge-to-edge.
 */
@Composable
fun SameBeatBottomChromeContainer(
    modifier: Modifier = Modifier,
    includeNavigationBarInset: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    val themeTokens = LocalSameBeatTheme.current
    val chromeMaxWidth = SameBeatTabletLayout.bottomChromeMaxWidthDp(
        LocalConfiguration.current.screenWidthDp.toFloat()
    )
    val innerWidthModifier = if (chromeMaxWidth != null) {
        Modifier.widthIn(max = chromeMaxWidth.dp)
    } else {
        Modifier
    }

    if (themeTokens.isMinimalStyle) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .background(themeTokens.dockSurface),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(innerWidthModifier),
                verticalArrangement = Arrangement.spacedBy(0.dp),
                content = content
            )
            if (includeNavigationBarInset) {
                Spacer(
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsBottomHeight(WindowInsets.navigationBars)
                )
            }
        }
    } else {
        val scrimBrush = remember(themeTokens.background) {
            Brush.verticalGradient(
                colorStops = arrayOf(
                    0.0f to Color.Transparent,
                    0.30f to themeTokens.background.copy(alpha = 0.78f),
                    0.72f to themeTokens.background.copy(alpha = 0.96f),
                    1.0f to themeTokens.background
                )
            )
        }
        Column(
            modifier = modifier
                .fillMaxWidth()
                .background(scrimBrush),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(innerWidthModifier)
                    .padding(top = 6.dp, bottom = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                content = content
            )
            if (includeNavigationBarInset) {
                Spacer(
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsBottomHeight(WindowInsets.navigationBars)
                        .background(themeTokens.background)
                )
            }
        }
    }
}

enum class MainTab(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Rounded.Home),
    SEARCH("Search", Icons.Rounded.Search),
    LIBRARY("Library", Icons.Rounded.LibraryMusic),
    ROOMS("Rooms", Icons.Rounded.Groups)
}

/**
 * 4-tab floating bottom dock for the Solo-First shell, adapting to the active UI style
 * (Midnight Aurora / Liquid Glass / Minimal Pro).
 */
@Composable
fun MainFloatingBottomDock(
    selectedTab: MainTab,
    hasActiveRoom: Boolean,
    onSelectTab: (MainTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val themeTokens = LocalSameBeatTheme.current

    if (themeTokens.isMinimalStyle) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .background(themeTokens.dockSurface)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(0.5.dp)
                    .background(Color(0xFF1F1F1F))
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                MainTab.entries.forEach { tab ->
                    val selected = tab == selectedTab
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onSelectTab(tab) }
                            .padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box {
                            Icon(
                                imageVector = tab.icon,
                                contentDescription = tab.label,
                                tint = if (selected) Color.White else themeTokens.secondaryText,
                                modifier = Modifier.size(22.dp)
                            )
                            if (tab == MainTab.ROOMS && hasActiveRoom) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(themeTokens.accentSecondary)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = tab.label,
                            color = if (selected) Color.White else themeTokens.secondaryText,
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
        return
    }

    val dockShape = RoundedCornerShape(999.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .shadow(themeTokens.cardShadowDp, dockShape)
            .clip(dockShape)
            .background(themeTokens.dockSurface)
            .then(
                if (themeTokens.isGlassStyle && themeTokens.glassSheenBrush != null) {
                    Modifier.background(themeTokens.glassSheenBrush)
                } else {
                    Modifier
                }
            )
            .then(
                if (themeTokens.isGlassStyle && themeTokens.glassSpecularBorderBrush != null) {
                    Modifier.border(1.dp, themeTokens.glassSpecularBorderBrush, dockShape)
                } else {
                    Modifier.border(1.dp, themeTokens.borderSubtle, dockShape)
                }
            )
            .padding(horizontal = 6.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        MainTab.entries.forEach { tab ->
            val selected = tab == selectedTab
            val tabModifier = if (themeTokens.isGlassStyle && selected) {
                Modifier.sameBeatGlassPill(RoundedCornerShape(999.dp), themeTokens, active = true)
            } else {
                Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(
                        if (selected) themeTokens.accentPrimary.copy(alpha = 0.14f)
                        else Color.Transparent
                    )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .then(tabModifier)
                    .clickable { onSelectTab(tab) }
                    .padding(vertical = 7.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box {
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = tab.label,
                        tint = if (selected) {
                            if (themeTokens.isGlassStyle) themeTokens.primaryText else themeTokens.accentPrimary
                        } else {
                            themeTokens.secondaryText
                        },
                        modifier = Modifier.size(21.dp)
                    )
                    if (tab == MainTab.ROOMS && hasActiveRoom) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(themeTokens.accentSecondary)
                                .border(1.dp, themeTokens.surfaceCard, CircleShape)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = tab.label,
                    color = if (selected) {
                        if (themeTokens.isGlassStyle) themeTokens.primaryText else themeTokens.accentPrimary
                    } else {
                        themeTokens.secondaryText
                    },
                    fontSize = 11.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Persistent mini-player floating directly above the bottom dock whenever a track is loaded.
 * Adapts border animation and surface materials to Midnight Aurora, Liquid Glass, and Minimal Pro.
 */
@Composable
fun PersistentMiniPlayerBar(
    track: Track,
    isPlaying: Boolean,
    isBuffering: Boolean,
    positionMs: Long,
    durationMs: Long,
    activeRoomCode: String?,
    imageLoader: ImageLoader,
    onExpand: () -> Unit,
    onSkipPrevious: () -> Unit = {},
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    isDownloaded: Boolean = false,
    isDownloading: Boolean = false,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val themeTokens = LocalSameBeatTheme.current
    val effectiveDuration = durationMs.takeIf { it > 0L } ?: track.durationMs
    val progress = if (effectiveDuration > 0L) {
        (positionMs.toFloat() / effectiveDuration.toFloat()).coerceIn(0f, 1f)
    } else 0f

    if (themeTokens.isMinimalStyle) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .background(themeTokens.miniPlayerSurface)
                .clickable(onClick = onExpand)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SameBeatArtwork(
                    url = track.thumbUrl,
                    contentDescription = track.title,
                    imageLoader = imageLoader,
                    cornerRadius = 5.dp,
                    modifier = Modifier.size(42.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title.ifBlank { "Now Playing" },
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        DownloadedTrackBadge(
                            isCompleted = isDownloaded,
                            isDownloading = isDownloading,
                            sizeDp = 12
                        )
                        if (!activeRoomCode.isNullOrBlank()) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(themeTokens.accentSecondary)
                            )
                            Text(
                                text = activeRoomCode,
                                color = themeTokens.accentSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        Text(
                            text = track.displayArtist(),
                            color = themeTokens.secondaryText,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(4.dp))
                IconButton(
                    onClick = onSkipPrevious,
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipPrevious,
                        contentDescription = "Previous",
                        tint = Color.White,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Box(
                    modifier = Modifier.size(36.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (isBuffering) {
                        CircularProgressIndicator(
                            color = Color.White,
                            trackColor = Color(0xFF3A3A3A),
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                    IconButton(
                        onClick = onTogglePlayPause,
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (isPlaying) "Pause" else "Play",
                            tint = Color.White,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
                IconButton(
                    onClick = onSkipNext,
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipNext,
                        contentDescription = "Next",
                        tint = Color.White,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            // Razor-thin pure white progress line along the bottom edge
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(Color(0xFF333333))
            ) {
                if (progress > 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(progress)
                            .height(2.dp)
                            .background(Color.White)
                    )
                }
            }
        }
        return
    }

    val reducedMotion = remember(context) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        }.getOrDefault(false)
    }

    var rawAccent by remember(track.thumbUrl, themeTokens.style) { mutableStateOf(themeTokens.accentPrimary) }
    LaunchedEffect(track.thumbUrl, themeTokens.style) {
        if (!themeTokens.enableAuroraGlow) {
            rawAccent = themeTokens.accentPrimary
            return@LaunchedEffect
        }
        val url = track.thumbUrl.takeIf { it.isNotBlank() } ?: run {
            rawAccent = themeTokens.accentPrimary
            return@LaunchedEffect
        }
        val extracted = withContext(Dispatchers.IO) {
            runCatching {
                val req = ImageRequest.Builder(context)
                    .data(url)
                    .size(64, 64)
                    .allowHardware(false)
                    .build()
                val res = imageLoader.execute(req) as? SuccessResult
                val bmp = res?.image?.toBitmap() ?: return@runCatching null
                val palette = Palette.from(bmp).maximumColorCount(10).generate()
                val rgb = palette.vibrantSwatch?.rgb
                    ?: palette.lightVibrantSwatch?.rgb
                    ?: palette.dominantSwatch?.rgb
                    ?: return@runCatching null
                val hsl = FloatArray(3)
                ColorUtils.colorToHSL(rgb, hsl)
                hsl[1] = hsl[1].coerceIn(0.50f, 0.92f)
                hsl[2] = hsl[2].coerceIn(0.58f, 0.76f)
                Color(ColorUtils.HSLToColor(hsl))
            }.getOrNull()
        }
        rawAccent = extracted ?: themeTokens.accentPrimary
    }
    val paletteAccent by animateColorAsState(
        targetValue = rawAccent,
        animationSpec = tween(durationMillis = 500),
        label = "miniPlayerBorderAccent"
    )

    val shouldAnimateBorder = themeTokens.enableAnimatedBorder && isPlaying && !isBuffering && !reducedMotion
    val beamAngleState = if (shouldAnimateBorder) {
        val transition = rememberInfiniteTransition(label = "miniPlayerBorderBeam")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 3600, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "beamAngle"
        )
    } else null

    val cornerShape = RoundedCornerShape(20.dp)
    val baseBorderArgb = themeTokens.borderSubtle.toArgb()
    val staticHighlightArgb = when {
        !themeTokens.enableAuroraGlow -> themeTokens.borderSubtle.toArgb()
        !activeRoomCode.isNullOrBlank() -> themeTokens.accentSecondary.copy(alpha = 0.42f).toArgb()
        else -> paletteAccent.copy(alpha = 0.28f).toArgb()
    }
    val primaryBeamArgb = themeTokens.accentPrimary.toArgb()
    val secondaryBeamArgb = themeTokens.accentSecondary.toArgb()
    val tertiaryBeamArgb = themeTokens.accentTertiary.toArgb()
    val transparentBaseArgb = ColorUtils.setAlphaComponent(baseBorderArgb, 0)
    val shaderMatrix = remember { Matrix() }
    val strokeRect = remember { RectF() }
    val basePaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE } }
    val beamPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE } }
    val cachedShaderRef = remember { arrayOfNulls<Shader>(1) }
    val cachedSizeRef = remember { FloatArray(2) { -1f } }
    val cachedAccentRef = remember { intArrayOf(0) }
    val cachedStyleRef = remember { intArrayOf(-1) }
    val accentArgb = paletteAccent.toArgb()
    val styleOrdinal = themeTokens.style.ordinal

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .shadow(themeTokens.cardShadowDp, cornerShape)
            .clip(cornerShape)
            .background(themeTokens.miniPlayerSurface)
            .then(
                if (themeTokens.isGlassStyle && themeTokens.glassSheenBrush != null) {
                    Modifier.background(themeTokens.glassSheenBrush)
                } else {
                    Modifier
                }
            )
            .drawWithContent {
                drawContent()
                val strokePx = if (shouldAnimateBorder) 1.75.dp.toPx() else 1.15.dp.toPx()
                val halfStroke = strokePx / 2f
                val cornerPx = 20.dp.toPx()
                strokeRect.set(halfStroke, halfStroke, size.width - halfStroke, size.height - halfStroke)

                drawIntoCanvas { canvas ->
                    val nc = canvas.nativeCanvas
                    basePaint.strokeWidth = strokePx
                    basePaint.shader = null
                    basePaint.color = baseBorderArgb
                    nc.drawRoundRect(strokeRect, cornerPx, cornerPx, basePaint)

                    if (shouldAnimateBorder && beamAngleState != null) {
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        if (cachedShaderRef[0] == null ||
                            cachedSizeRef[0] != size.width ||
                            cachedSizeRef[1] != size.height ||
                            cachedAccentRef[0] != accentArgb ||
                            cachedStyleRef[0] != styleOrdinal
                        ) {
                            cachedSizeRef[0] = size.width
                            cachedSizeRef[1] = size.height
                            cachedAccentRef[0] = accentArgb
                            cachedStyleRef[0] = styleOrdinal
                            val blendedAccent = ColorUtils.setAlphaComponent(accentArgb, 235)
                            cachedShaderRef[0] = SweepGradient(
                                cx,
                                cy,
                                intArrayOf(
                                    transparentBaseArgb,
                                    transparentBaseArgb,
                                    ColorUtils.setAlphaComponent(accentArgb, 85),
                                    blendedAccent,
                                    primaryBeamArgb,
                                    secondaryBeamArgb,
                                    tertiaryBeamArgb,
                                    transparentBaseArgb
                                ),
                                floatArrayOf(0f, 0.42f, 0.54f, 0.65f, 0.76f, 0.85f, 0.93f, 1f)
                            )
                        }
                        val shader = cachedShaderRef[0]
                        if (shader != null) {
                            shaderMatrix.setRotate(beamAngleState.value, cx, cy)
                            shader.setLocalMatrix(shaderMatrix)
                            beamPaint.strokeWidth = strokePx
                            beamPaint.shader = shader
                            nc.drawRoundRect(strokeRect, cornerPx, cornerPx, beamPaint)
                        }
                    } else if (themeTokens.enableAuroraGlow) {
                        basePaint.strokeWidth = 1.dp.toPx()
                        basePaint.color = staticHighlightArgb
                        nc.drawRoundRect(strokeRect, cornerPx, cornerPx, basePaint)
                    }
                }
            }
            .clickable(onClick = onExpand)
    ) {
        // Thin Aurora gradient progress bar across the top edge
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.5.dp)
                .background(SameBeatColors.ElevatedSurface)
        ) {
            if (progress > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress)
                        .height(2.5.dp)
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    SameBeatColors.AuroraCyan,
                                    SameBeatColors.AuroraEmerald,
                                    SameBeatColors.AuroraLavender
                                )
                            )
                        )
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SameBeatArtwork(
                url = track.thumbUrl,
                contentDescription = track.title,
                imageLoader = imageLoader,
                cornerRadius = 11.dp,
                modifier = Modifier
                    .size(44.dp)
                    .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(11.dp))
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title.ifBlank { "Now Playing" },
                    color = SameBeatColors.PrimaryText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    DownloadedTrackBadge(
                        isCompleted = isDownloaded,
                        isDownloading = isDownloading,
                        sizeDp = 12
                    )
                    if (!activeRoomCode.isNullOrBlank()) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(SameBeatColors.AuroraEmerald)
                        )
                        Text(
                            text = activeRoomCode,
                            color = SameBeatColors.AuroraEmerald,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    Text(
                        text = track.displayArtist(),
                        color = SameBeatColors.SecondaryText,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                }
            }
            Spacer(modifier = Modifier.width(4.dp))

            IconButton(
                onClick = onSkipPrevious,
                modifier = Modifier.size(34.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.SkipPrevious,
                    contentDescription = "Previous",
                    tint = SameBeatColors.PrimaryText,
                    modifier = Modifier.size(22.dp)
                )
            }

            Box(
                modifier = Modifier.size(36.dp),
                contentAlignment = Alignment.Center
            ) {
                if (isBuffering) {
                    CircularProgressIndicator(
                        color = SameBeatColors.AuroraCyan,
                        trackColor = SameBeatColors.BorderSubtle,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(32.dp)
                    )
                }
                IconButton(
                    onClick = onTogglePlayPause,
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (isPlaying) "Pause" else "Play",
                        tint = SameBeatColors.PrimaryText,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }

            IconButton(
                onClick = onSkipNext,
                modifier = Modifier.size(34.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.SkipNext,
                    contentDescription = "Next",
                    tint = SameBeatColors.PrimaryText,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}
