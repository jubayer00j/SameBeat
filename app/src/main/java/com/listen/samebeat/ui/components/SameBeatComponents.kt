package com.listen.samebeat.ui.components

import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.ColorUtils
import androidx.palette.graphics.Palette
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.request.crossfade
import coil3.toBitmap
import com.listen.samebeat.data.model.Track
import com.listen.samebeat.ui.theme.SameBeatColors
import com.listen.samebeat.ui.theme.sameBeatCardSurface
import com.listen.samebeat.ui.theme.sameBeatGlassPill
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun SameBeatArtwork(
    url: String?,
    contentDescription: String?,
    imageLoader: ImageLoader,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 12.dp,
    highRes: Boolean = false
) {
    val context = LocalContext.current
    val (primaryUrl, fallbackUrl) = remember(url, highRes) {
        if (highRes) {
            com.listen.samebeat.data.model.ArtworkUrlUpscaler.upscaleCandidates(url)
        } else {
            url to null
        }
    }
    var useFallback by remember(primaryUrl, fallbackUrl) { mutableStateOf(false) }
    val resolvedUrl = if (useFallback && fallbackUrl != null) fallbackUrl else primaryUrl

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
            .background(SameBeatColors.ElevatedSurface),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Rounded.MusicNote,
            contentDescription = null,
            tint = SameBeatColors.AuroraCyan.copy(alpha = 0.35f),
            modifier = Modifier.size(20.dp)
        )
        if (!resolvedUrl.isNullOrBlank()) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(resolvedUrl)
                    .crossfade(true)
                    .listener(
                        onError = { _, _ ->
                            if (!useFallback && fallbackUrl != null) {
                                useFallback = true
                            }
                        }
                    )
                    .build(),
                imageLoader = imageLoader,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
fun MemberAvatar(
    name: String,
    avatarUrl: String?,
    imageLoader: ImageLoader,
    size: Dp = 30.dp,
    borderColor: Color = SameBeatColors.Background
) {
    val initial = name.trim().firstOrNull()?.uppercase() ?: "S"
    val paletteIndex = abs(name.hashCode()) % 4
    val bgBrush = when (paletteIndex) {
        0 -> Brush.linearGradient(listOf(SameBeatColors.AuroraCyan, SameBeatColors.AuroraEmerald))
        1 -> Brush.linearGradient(listOf(SameBeatColors.AuroraLavender, SameBeatColors.AuroraCyan))
        2 -> Brush.linearGradient(listOf(SameBeatColors.AuroraEmerald, Color(0xFF0EA5E9)))
        else -> Brush.linearGradient(listOf(Color(0xFF818CF8), SameBeatColors.AuroraLavender))
    }
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(bgBrush)
            .border(1.5.dp, borderColor, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = initial,
            color = SameBeatColors.Background,
            fontWeight = FontWeight.Bold,
            fontSize = (size.value * 0.42f).sp,
            maxLines = 1
        )
        if (!avatarUrl.isNullOrBlank()) {
            AsyncImage(
                model = avatarUrl,
                imageLoader = imageLoader,
                contentDescription = name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

/**
 * Shared Midnight Aurora offline-downloaded badge used across every track surface
 * (Home, Search, Library, Playlists, Queue, Mini-Player, Now Playing).
 * Renders a crisp Emerald check icon when completed, a compact spinner when downloading,
 * and nothing otherwise — with zero layout shift when overlaid on artwork or inline next to text.
 */
@Composable
fun DownloadedTrackBadge(
    isCompleted: Boolean,
    isDownloading: Boolean = false,
    onArtwork: Boolean = false,
    sizeDp: Int = 14,
    modifier: Modifier = Modifier
) {
    if (!isCompleted && !isDownloading) return
    if (onArtwork) {
        Box(
            modifier = modifier
                .size((sizeDp + 6).dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.72f))
                .border(
                    width = 0.75.dp,
                    color = if (isCompleted) SameBeatColors.AuroraEmerald.copy(alpha = 0.55f)
                    else SameBeatColors.AuroraCyan.copy(alpha = 0.55f),
                    shape = CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            if (isCompleted) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "Downloaded offline",
                    tint = SameBeatColors.AuroraEmerald,
                    modifier = Modifier.size(sizeDp.dp)
                )
            } else {
                CircularProgressIndicator(
                    color = SameBeatColors.AuroraCyan,
                    strokeWidth = 1.6.dp,
                    modifier = Modifier.size((sizeDp - 2).dp)
                )
            }
        }
    } else {
        if (isCompleted) {
            Icon(
                imageVector = Icons.Rounded.CheckCircle,
                contentDescription = "Downloaded offline",
                tint = SameBeatColors.AuroraEmerald,
                modifier = modifier.size(sizeDp.dp)
            )
        } else {
            CircularProgressIndicator(
                color = SameBeatColors.AuroraCyan,
                strokeWidth = 1.6.dp,
                modifier = modifier.size((sizeDp - 1).dp)
            )
        }
    }
}

/**
 * Soft blurred album art ambient glow for Liquid Glass Now Playing & LyricsSheet.
 * Uses upscaled artwork + RenderEffect blur on API 31+, and a fast one-time off-main-thread
 * StackBlur on a ~180x180 bitmap (cached in memory per URL/size/radius) before bilinear upscaling on
 * API 26–30 (Android 8.1) so album art stays softly recognizable with smooth 60fps scrolling.
 */
@Composable
fun LiquidGlassAlbumBackdrop(
    artworkUrl: String?,
    imageLoader: ImageLoader,
    modifier: Modifier = Modifier,
    scrimAlpha: Float = 0.62f
) {
    val context = LocalContext.current
    val tokens = com.listen.samebeat.ui.theme.LocalSameBeatTheme.current
    if (!tokens.isGlassStyle) return

    val (primaryUrl, fallbackUrl) = remember(artworkUrl) {
        com.listen.samebeat.data.model.ArtworkUrlUpscaler.upscaleCandidates(artworkUrl)
    }
    val isApi31Plus = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S

    Box(modifier = modifier.fillMaxSize()) {
        if (!primaryUrl.isNullOrBlank()) {
            if (isApi31Plus) {
                var useFallback by remember(primaryUrl, fallbackUrl) { mutableStateOf(false) }
                val resolvedUrl = if (useFallback && fallbackUrl != null) fallbackUrl else primaryUrl
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(resolvedUrl)
                        .crossfade(true)
                        .listener(
                            onError = { _, _ ->
                                if (!useFallback && fallbackUrl != null) {
                                    useFallback = true
                                }
                            }
                        )
                        .build(),
                    imageLoader = imageLoader,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .blur(22.dp)
                )
            } else {
                val blurRadius = 7
                val workDim = 180
                val cacheKey = "${primaryUrl}_${workDim}_$blurRadius"
                var blurredBitmap by remember(cacheKey) {
                    mutableStateOf<android.graphics.Bitmap?>(FastStackBlur.getCached(cacheKey))
                }
                LaunchedEffect(cacheKey, fallbackUrl) {
                    val cached = FastStackBlur.getCached(cacheKey)
                    if (cached != null) {
                        blurredBitmap = cached
                        return@LaunchedEffect
                    }
                    val computed = withContext(Dispatchers.IO) {
                        suspend fun loadSmall(target: String): android.graphics.Bitmap? {
                            val req = ImageRequest.Builder(context)
                                .data(target)
                                .size(workDim, workDim)
                                .allowHardware(false)
                                .build()
                            val res = imageLoader.execute(req) as? SuccessResult
                            return res?.image?.toBitmap()
                        }
                        runCatching {
                            val src = loadSmall(primaryUrl)
                                ?: fallbackUrl?.let { loadSmall(it) }
                                ?: return@runCatching null
                            FastStackBlur.blur(src, radius = blurRadius, maxDim = workDim)
                        }.getOrNull()
                    }
                    if (computed != null) {
                        FastStackBlur.putCached(cacheKey, computed)
                        blurredBitmap = computed
                    }
                }
                val bmp = blurredBitmap
                if (bmp != null && !bmp.isRecycled) {
                    androidx.compose.foundation.Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        filterQuality = androidx.compose.ui.graphics.FilterQuality.High,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
        // Soft atmospheric tint + dark frosted scrim so album colors pop gently while glass cards and white text stay crisp
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color(0xFF081424).copy(alpha = (scrimAlpha * 0.74f).coerceIn(0.32f, 0.82f)),
                            Color(0xFF07101C).copy(alpha = (scrimAlpha * 0.94f).coerceIn(0.42f, 0.88f)),
                            Color(0xFF060E1A).copy(alpha = (scrimAlpha + 0.08f).coerceIn(0.50f, 0.92f))
                        )
                    )
                )
        )
    }
}

/**
 * Minimal Pro moody album-art-tinted vertical gradient fading smoothly into pure matte black (#080808).
 * Lightweight 64x64 Palette extraction so scrolling and transitions stay 60fps on Android 8.1.
 */
@Composable
fun MinimalProAlbumTintBackdrop(
    artworkUrl: String?,
    imageLoader: ImageLoader,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val tokens = com.listen.samebeat.ui.theme.LocalSameBeatTheme.current
    if (!tokens.isMinimalStyle) return

    var tintColor by remember(artworkUrl) { mutableStateOf(Color(0xFF1F1C18)) }
    LaunchedEffect(artworkUrl) {
        val url = artworkUrl?.takeIf { it.isNotBlank() } ?: run {
            tintColor = Color(0xFF1F1C18)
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
                val rgb = palette.darkMutedSwatch?.rgb
                    ?: palette.mutedSwatch?.rgb
                    ?: palette.darkVibrantSwatch?.rgb
                    ?: palette.dominantSwatch?.rgb
                    ?: return@runCatching null
                val hsl = FloatArray(3)
                ColorUtils.colorToHSL(rgb, hsl)
                hsl[1] = hsl[1].coerceIn(0.18f, 0.48f)
                hsl[2] = hsl[2].coerceIn(0.12f, 0.22f)
                Color(ColorUtils.HSLToColor(hsl))
            }.getOrNull()
        }
        tintColor = extracted ?: Color(0xFF1F1C18)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to tintColor.copy(alpha = 0.85f),
                        0.45f to tintColor.copy(alpha = 0.36f),
                        0.76f to Color(0xFF080808),
                        1.0f to Color(0xFF080808)
                    )
                )
            )
    )
}

/**
 * Large rounded album-art-blurred Now Playing card (Midnight Aurora / Liquid Glass)
 * OR completely unboxed hero layout (Minimal Pro).
 */
@Composable
fun AuroraNowPlayingCard(
    track: Track?,
    isPlaying: Boolean,
    isBuffering: Boolean,
    positionMs: Long,
    durationMs: Long,
    imageLoader: ImageLoader,
    onTogglePlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onSkipPrevious: () -> Unit,
    onSkipNext: () -> Unit,
    onOpenDiscover: () -> Unit,
    onOpenLyrics: () -> Unit,
    sleepTimerState: com.listen.samebeat.playback.SleepTimerState = com.listen.samebeat.playback.SleepTimerState(),
    onOpenSleepTimer: () -> Unit = {},
    isLiked: Boolean = false,
    onToggleLike: ((Track) -> Unit)? = null,
    onArtistClick: ((Track) -> Unit)? = null,
    isDownloaded: Boolean = false,
    isDownloading: Boolean = false,
    onDownloadTrack: ((Track) -> Unit)? = null,
    onRemoveDownload: ((Track) -> Unit)? = null,
    canControlPlayback: Boolean = true,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val themeTokens = com.listen.samebeat.ui.theme.LocalSameBeatTheme.current
    var showDeleteDownloadConfirm by remember(track?.id) { mutableStateOf(false) }

    if (themeTokens.isMinimalStyle) {
        MinimalProHeroNowPlaying(
            track = track,
            isPlaying = isPlaying,
            isBuffering = isBuffering,
            positionMs = positionMs,
            durationMs = durationMs,
            imageLoader = imageLoader,
            onTogglePlayPause = onTogglePlayPause,
            onSeek = onSeek,
            onSkipPrevious = onSkipPrevious,
            onSkipNext = onSkipNext,
            onOpenDiscover = onOpenDiscover,
            sleepTimerState = sleepTimerState,
            onOpenSleepTimer = onOpenSleepTimer,
            isLiked = isLiked,
            onToggleLike = onToggleLike,
            onArtistClick = onArtistClick,
            isDownloaded = isDownloaded,
            isDownloading = isDownloading,
            onDownloadTrack = onDownloadTrack,
            onRequestDeleteDownload = { showDeleteDownloadConfirm = true },
            canControlPlayback = canControlPlayback,
            modifier = modifier
        )
        if (showDeleteDownloadConfirm && track != null) {
            val config = com.listen.samebeat.data.model.DownloadDeleteConfirmHelper.buildDialogConfig(
                trackTitle = track.title,
                sizeBytes = 0L
            )
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { showDeleteDownloadConfirm = false },
                containerColor = SameBeatColors.DialogSurface,
                titleContentColor = SameBeatColors.PrimaryText,
                textContentColor = SameBeatColors.SecondaryText,
                title = {
                    ForceDarkDialogSystemBars()
                    Text(config.title, fontWeight = FontWeight.Bold)
                },
                text = { Text(config.message) },
                confirmButton = {
                    androidx.compose.material3.TextButton(
                        onClick = {
                            showDeleteDownloadConfirm = false
                            onRemoveDownload?.invoke(track)
                        }
                    ) {
                        Text("Delete", color = SameBeatColors.DangerCoral, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(onClick = { showDeleteDownloadConfirm = false }) {
                        Text("Cancel", color = SameBeatColors.SecondaryText)
                    }
                }
            )
        }
        return
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .sameBeatCardSurface(RoundedCornerShape(26.dp), themeTokens)
    ) {
        // Blurred album art / Midnight Aurora ambient backdrop (skipped inside card for Liquid Glass
        // because the full-screen blurred album art already glows behind the translucent glass card)
        if (!themeTokens.isGlassStyle) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(230.dp)
                    .background(SameBeatColors.AuroraMeshCard)
            ) {
                if (!track?.thumbUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(track?.thumbUrl)
                            .crossfade(true)
                            .build(),
                        imageLoader = imageLoader,
                        contentDescription = track?.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .blur(18.dp)
                    )
                }
                // High-contrast dark scrim so white title & artist stay crisp even on bright/sky album covers
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.55f))
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color(0x33000000),
                                    Color(0x990E1015),
                                    SameBeatColors.SurfaceCard
                                )
                            )
                        )
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(
                                    Color.Black.copy(alpha = 0.42f),
                                    Color.Transparent
                                )
                            )
                        )
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 18.dp)
        ) {
            if (track != null) {
                // Crisp artwork tile + ambient spacer matching Option B proportions
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SameBeatArtwork(
                        url = track.thumbUrl,
                        contentDescription = track.title,
                        imageLoader = imageLoader,
                        cornerRadius = 16.dp,
                        modifier = Modifier
                            .size(92.dp)
                            .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(16.dp))
                    )
                    Spacer(modifier = Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = track.title,
                            color = SameBeatColors.PrimaryText,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            DownloadedTrackBadge(
                                isCompleted = isDownloaded,
                                isDownloading = isDownloading,
                                sizeDp = 14
                            )
                            Text(
                                text = track.artist.ifBlank { "Unknown Artist" },
                                color = if (onArtistClick != null) SameBeatColors.AuroraCyan else SameBeatColors.SecondaryText,
                                fontSize = 14.sp,
                                fontWeight = if (onArtistClick != null) FontWeight.Medium else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = if (onArtistClick != null) {
                                    Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable { onArtistClick(track) }
                                        .padding(vertical = 2.dp)
                                } else {
                                    Modifier
                                }
                            )
                        }
                    }
                    if (onToggleLike != null) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isLiked) SameBeatColors.DangerCoral.copy(alpha = 0.16f)
                                    else Color.Black.copy(alpha = 0.35f)
                                )
                                .border(
                                    1.dp,
                                    if (isLiked) SameBeatColors.DangerCoral.copy(alpha = 0.55f)
                                    else SameBeatColors.BorderSubtle,
                                    CircleShape
                                )
                                .clickable { onToggleLike(track) },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                contentDescription = if (isLiked) "Remove from Liked Music" else "Like song",
                                tint = if (isLiked) SameBeatColors.DangerCoral else SameBeatColors.PrimaryText,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                }
            } else {
                // Clean empty Now Playing state (zero demo tracks)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(SameBeatColors.ElevatedSurface)
                            .border(1.dp, SameBeatColors.CyanBorder, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MusicNote,
                            contentDescription = null,
                            tint = SameBeatColors.AuroraCyan,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "Nothing playing yet",
                        color = SameBeatColors.PrimaryText,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Pick a song in Discover to start synced playback",
                        color = SameBeatColors.SecondaryText,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    val discoverTextColor = if (themeTokens.isMinimalStyle) {
                        SameBeatColors.Background
                    } else {
                        SameBeatColors.PrimaryText
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(SameBeatColors.AuroraGlassFill)
                            .border(1.dp, SameBeatColors.AuroraBorderGradient, RoundedCornerShape(999.dp))
                            .clickable(onClick = onOpenDiscover)
                            .padding(horizontal = 18.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = "Open Discover",
                            color = discoverTextColor,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Extract dynamic vibrant accent color from current track artwork (smooth fallback to Aurora Cyan)
            val context = LocalContext.current
            var rawAccentColor by remember(track?.thumbUrl) { mutableStateOf(SameBeatColors.AuroraCyan) }
            LaunchedEffect(track?.thumbUrl) {
                val url = track?.thumbUrl?.takeIf { it.isNotBlank() }
                if (url == null) {
                    rawAccentColor = SameBeatColors.AuroraCyan
                    return@LaunchedEffect
                }
                val extracted = withContext(Dispatchers.IO) {
                    runCatching {
                        val req = ImageRequest.Builder(context)
                            .data(url)
                            .size(96, 96)
                            .allowHardware(false)
                            .build()
                        val res = imageLoader.execute(req) as? SuccessResult
                        val bmp = res?.image?.toBitmap() ?: return@runCatching null
                        val palette = Palette.from(bmp).maximumColorCount(12).generate()
                        val swatchRgb = palette.vibrantSwatch?.rgb
                            ?: palette.lightVibrantSwatch?.rgb
                            ?: palette.dominantSwatch?.rgb
                            ?: return@runCatching null
                        // Lift luminance if too dark so the accent always glows cleanly on #000000 OLED
                        val hsl = FloatArray(3)
                        ColorUtils.colorToHSL(swatchRgb, hsl)
                        hsl[1] = hsl[1].coerceIn(0.45f, 0.92f)
                        hsl[2] = hsl[2].coerceIn(0.55f, 0.74f)
                        Color(ColorUtils.HSLToColor(hsl))
                    }.getOrNull()
                }
                rawAccentColor = extracted ?: SameBeatColors.AuroraCyan
            }
            val dynamicAccent by animateColorAsState(
                targetValue = rawAccentColor,
                animationSpec = tween(durationMillis = 550),
                label = "artworkAccentCrossfade"
            )
            val moodWaveEnergy = remember(track?.title, track?.artist) {
                val hint = "${track?.title.orEmpty()} ${track?.artist.orEmpty()}".lowercase()
                when {
                    hint.contains("remix") || hint.contains("party") || hint.contains("workout") ||
                        hint.contains("energize") || hint.contains("edm") || hint.contains("dance") ||
                        hint.contains("club") || hint.contains("phonk") -> 1.0f
                    hint.contains("lofi") || hint.contains("lo-fi") || hint.contains("relax") ||
                        hint.contains("acoustic") || hint.contains("sleep") || hint.contains("unplugged") ||
                        hint.contains("piano") -> 0.42f
                    else -> 0.68f
                }
            }

            // Dynamic Artwork-Accent + Mood-Reactive Wave Scrubber
            CyanLineScrubber(
                positionMs = if (track != null) positionMs else 0L,
                durationMs = if (track != null) durationMs.takeIf { it > 0L } ?: track.durationMs else 0L,
                enabled = track != null,
                onSeek = onSeek,
                isPlaying = isPlaying && !isBuffering,
                accentColor = dynamicAccent,
                waveEnergy = moodWaveEnergy,
                modifier = Modifier.graphicsLayer { alpha = if (canControlPlayback) 1f else 0.48f }
            )

            if (!canControlPlayback) {
                Spacer(modifier = Modifier.height(8.dp))
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(SameBeatColors.ElevatedSurface.copy(alpha = 0.85f))
                            .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(999.dp))
                            .clickable(onClick = onTogglePlayPause)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = null,
                            tint = SameBeatColors.SecondaryText,
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            text = "Playback locked by host",
                            color = SameBeatColors.SecondaryText,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Frosted Transport Row: [Sleep Timer] Prev / Glowing Cyan-Ring Play-Pause / Next [Lyrics]
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(
                            if (sleepTimerState.isActive) SameBeatColors.AuroraLavender.copy(alpha = 0.18f)
                            else SameBeatColors.ElevatedSurface.copy(alpha = 0.85f)
                        )
                        .border(
                            width = 1.dp,
                            color = if (sleepTimerState.isActive) SameBeatColors.AuroraLavender else SameBeatColors.BorderSubtle,
                            shape = CircleShape
                        )
                        .clickable(onClick = onOpenSleepTimer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = androidx.compose.material.icons.Icons.Rounded.Bedtime,
                        contentDescription = "Sleep timer",
                        tint = if (sleepTimerState.isActive) SameBeatColors.AuroraLavender else SameBeatColors.SecondaryText,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Row(
                    modifier = Modifier.graphicsLayer { alpha = if (canControlPlayback) 1f else 0.48f },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onSkipPrevious,
                        enabled = track != null,
                        modifier = Modifier.size(44.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SkipPrevious,
                            contentDescription = "Previous",
                            tint = if (track != null) SameBeatColors.PrimaryText else SameBeatColors.SecondaryText.copy(alpha = 0.4f),
                            modifier = Modifier.size(30.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(20.dp))

                    Box(
                        modifier = Modifier.size(66.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isBuffering) {
                            CircularProgressIndicator(
                                color = SameBeatColors.AuroraCyan,
                                trackColor = SameBeatColors.BorderSubtle,
                                strokeWidth = 2.6.dp,
                                modifier = Modifier.size(66.dp)
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(58.dp)
                                .shadow(
                                    elevation = if (isPlaying || isBuffering) 14.dp else 6.dp,
                                    shape = CircleShape,
                                    ambientColor = SameBeatColors.AuroraCyan,
                                    spotColor = SameBeatColors.AuroraCyan
                                )
                                .clip(CircleShape)
                                .background(
                                    Brush.radialGradient(
                                        listOf(
                                            SameBeatColors.AuroraCyan.copy(alpha = 0.28f),
                                            SameBeatColors.ElevatedSurface
                                        )
                                    )
                                )
                                .border(
                                    width = if (isBuffering) 1.dp else 2.dp,
                                    color = if (isBuffering) SameBeatColors.CyanBorder else SameBeatColors.AuroraCyan,
                                    shape = CircleShape
                                )
                                .clickable(onClick = onTogglePlayPause),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = when {
                                    isBuffering -> "Buffering"
                                    isPlaying -> "Pause"
                                    else -> "Play"
                                },
                                tint = SameBeatColors.PrimaryText,
                                modifier = Modifier.size(31.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(20.dp))

                    IconButton(
                        onClick = onSkipNext,
                        enabled = track != null,
                        modifier = Modifier.size(44.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SkipNext,
                            contentDescription = "Next",
                            tint = if (track != null) SameBeatColors.PrimaryText else SameBeatColors.SecondaryText.copy(alpha = 0.4f),
                            modifier = Modifier.size(30.dp)
                        )
                    }
                }

                // App Offline Download button (replaces Lyrics button since 3-line lyrics strip is directly below)
                val downloadEnabled = track != null && !isDownloading &&
                    ((isDownloaded && onRemoveDownload != null) || (!isDownloaded && onDownloadTrack != null))
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                track == null -> Color.Transparent
                                isDownloaded -> SameBeatColors.AuroraEmerald.copy(alpha = 0.16f)
                                else -> SameBeatColors.ElevatedSurface.copy(alpha = 0.85f)
                            }
                        )
                        .border(
                            width = 1.dp,
                            color = when {
                                track == null -> SameBeatColors.BorderSubtle.copy(alpha = 0.4f)
                                isDownloaded -> SameBeatColors.AuroraEmerald.copy(alpha = 0.65f)
                                else -> SameBeatColors.CyanBorder
                            },
                            shape = CircleShape
                        )
                        .clickable(enabled = downloadEnabled) {
                            val current = track ?: return@clickable
                            if (isDownloaded) {
                                showDeleteDownloadConfirm = true
                            } else {
                                onDownloadTrack?.invoke(current)
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        isDownloading -> androidx.compose.material3.CircularProgressIndicator(
                            color = SameBeatColors.AuroraCyan,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp)
                        )
                        isDownloaded -> Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = "Downloaded offline",
                            tint = SameBeatColors.AuroraEmerald,
                            modifier = Modifier.size(20.dp)
                        )
                        else -> Icon(
                            imageVector = Icons.Rounded.Download,
                            contentDescription = "Download offline",
                            tint = if (track != null) SameBeatColors.AuroraCyan else SameBeatColors.SecondaryText.copy(alpha = 0.35f),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            if (sleepTimerState.isActive) {
                Spacer(modifier = Modifier.height(10.dp))
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(SameBeatColors.AuroraLavender.copy(alpha = 0.14f))
                            .border(1.dp, SameBeatColors.AuroraLavender.copy(alpha = 0.5f), RoundedCornerShape(999.dp))
                            .clickable(onClick = onOpenSleepTimer)
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = androidx.compose.material.icons.Icons.Rounded.Bedtime,
                            contentDescription = null,
                            tint = SameBeatColors.AuroraLavender,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "Sleep timer • ${sleepTimerState.compactLabel()}",
                            color = SameBeatColors.PrimaryText,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
    }

    if (showDeleteDownloadConfirm && track != null) {
        val config = com.listen.samebeat.data.model.DownloadDeleteConfirmHelper.buildDialogConfig(
            trackTitle = track.title,
            sizeBytes = 0L
        )
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showDeleteDownloadConfirm = false },
            containerColor = SameBeatColors.DialogSurface,
            titleContentColor = SameBeatColors.PrimaryText,
            textContentColor = SameBeatColors.SecondaryText,
            title = {
                ForceDarkDialogSystemBars()
                Text(config.title, fontWeight = FontWeight.Bold)
            },
            text = { Text(config.message) },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        showDeleteDownloadConfirm = false
                        onRemoveDownload?.invoke(track)
                    }
                ) {
                    Text(
                        text = config.confirmLabel,
                        color = SameBeatColors.DangerCoral,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { showDeleteDownloadConfirm = false }) {
                    Text(config.cancelLabel, color = SameBeatColors.SecondaryText)
                }
            }
        )
    }
}

/**
 * Unboxed Hero Now Playing layout for Minimal Pro (matching the center phone mockup):
 * - Large dominant centered square album artwork (10dp corners, soft natural shadow, zero card box)
 * - Bold white title, muted gray artist, crisp white heart button on right
 * - Thin crisp white seekbar with small white thumb and timestamps
 * - Transport row: Sleep timer, Prev, LARGE solid white circular Play/Pause (black icon), Next, subtle green downloaded check
 */
@Composable
private fun MinimalProHeroNowPlaying(
    track: Track?,
    isPlaying: Boolean,
    isBuffering: Boolean,
    positionMs: Long,
    durationMs: Long,
    imageLoader: ImageLoader,
    onTogglePlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onSkipPrevious: () -> Unit,
    onSkipNext: () -> Unit,
    onOpenDiscover: () -> Unit,
    sleepTimerState: com.listen.samebeat.playback.SleepTimerState,
    onOpenSleepTimer: () -> Unit,
    isLiked: Boolean,
    onToggleLike: ((Track) -> Unit)?,
    onArtistClick: ((Track) -> Unit)?,
    isDownloaded: Boolean,
    isDownloading: Boolean,
    onDownloadTrack: ((Track) -> Unit)?,
    onRequestDeleteDownload: () -> Unit,
    canControlPlayback: Boolean = true,
    modifier: Modifier = Modifier
) {
    val themeTokens = com.listen.samebeat.ui.theme.LocalSameBeatTheme.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (track != null) {
            // Large dominant unboxed square album artwork with soft natural shadow
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 8.dp)
                    .shadow(
                        elevation = 22.dp,
                        shape = RoundedCornerShape(10.dp),
                        ambientColor = Color.Black,
                        spotColor = Color.Black
                    )
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF181818))
            ) {
                SameBeatArtwork(
                    url = track.thumbUrl,
                    contentDescription = track.title,
                    imageLoader = imageLoader,
                    cornerRadius = 10.dp,
                    highRes = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(288.dp)
                )
            }

            Spacer(modifier = Modifier.height(22.dp))

            // Track row: bold white title, muted gray artist, clean white heart button on right
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        color = Color.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = track.artist.ifBlank { "Unknown Artist" },
                        color = themeTokens.secondaryText,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = if (onArtistClick != null) {
                            Modifier.clickable { onArtistClick(track) }
                        } else {
                            Modifier
                        }
                    )
                }
                if (onToggleLike != null) {
                    IconButton(
                        onClick = { onToggleLike(track) },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            imageVector = if (isLiked) androidx.compose.material.icons.Icons.Rounded.Favorite
                            else androidx.compose.material.icons.Icons.Rounded.FavoriteBorder,
                            contentDescription = if (isLiked) "Remove from Liked Music" else "Like song",
                            tint = if (isLiked) themeTokens.accentSecondary else Color.White,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Thin crisp white seekbar with small white thumb and timestamps
            val effectiveDuration = durationMs.takeIf { it > 0L } ?: track.durationMs
            MinimalProSeekBar(
                positionMs = positionMs,
                durationMs = effectiveDuration,
                enabled = effectiveDuration > 0L,
                onSeek = onSeek,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp)
                    .graphicsLayer { alpha = if (canControlPlayback) 1f else 0.48f }
            )

            if (!canControlPlayback) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(themeTokens.surfaceCard)
                        .border(1.dp, themeTokens.borderSubtle, RoundedCornerShape(999.dp))
                        .clickable(onClick = onTogglePlayPause)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = themeTokens.secondaryText,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = "Playback locked by host",
                        color = themeTokens.secondaryText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Clean transport row: Sleep timer, Prev, LARGE solid white circular Play/Pause, Next, Download/Check
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onOpenSleepTimer,
                    modifier = Modifier.size(42.dp)
                ) {
                    Icon(
                        imageVector = androidx.compose.material.icons.Icons.Rounded.Timer,
                        contentDescription = "Sleep timer",
                        tint = if (sleepTimerState.isActive) themeTokens.accentSecondary else themeTokens.secondaryText,
                        modifier = Modifier.size(22.dp)
                    )
                }

                IconButton(
                    onClick = onSkipPrevious,
                    modifier = Modifier
                        .size(48.dp)
                        .graphicsLayer { alpha = if (canControlPlayback) 1f else 0.48f }
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipPrevious,
                        contentDescription = "Previous",
                        tint = Color.White,
                        modifier = Modifier.size(34.dp)
                    )
                }

                // LARGE solid white circular Play/Pause button with black icon
                Box(
                    modifier = Modifier
                        .size(66.dp)
                        .graphicsLayer { alpha = if (canControlPlayback) 1f else 0.48f }
                        .clip(CircleShape)
                        .background(Color.White)
                        .clickable(onClick = onTogglePlayPause),
                    contentAlignment = Alignment.Center
                ) {
                    if (isBuffering) {
                        CircularProgressIndicator(
                            color = Color(0xFF080808),
                            trackColor = Color(0x33080808),
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(28.dp)
                        )
                    } else {
                        Icon(
                            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (isPlaying) "Pause" else "Play",
                            tint = Color(0xFF080808),
                            modifier = Modifier.size(36.dp)
                        )
                    }
                }

                IconButton(
                    onClick = onSkipNext,
                    modifier = Modifier
                        .size(48.dp)
                        .graphicsLayer { alpha = if (canControlPlayback) 1f else 0.48f }
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipNext,
                        contentDescription = "Next",
                        tint = Color.White,
                        modifier = Modifier.size(34.dp)
                    )
                }

                // App Offline Download / subtle muted green downloaded check
                Box(
                    modifier = Modifier.size(42.dp),
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        isDownloading -> CircularProgressIndicator(
                            color = Color.White,
                            trackColor = Color(0xFF333333),
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(22.dp)
                        )
                        isDownloaded -> IconButton(
                            onClick = onRequestDeleteDownload,
                            modifier = Modifier.size(42.dp)
                        ) {
                            Icon(
                                imageVector = androidx.compose.material.icons.Icons.Rounded.CheckCircle,
                                contentDescription = "Downloaded offline",
                                tint = themeTokens.accentSecondary,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        else -> IconButton(
                            onClick = { onDownloadTrack?.invoke(track) },
                            modifier = Modifier.size(42.dp)
                        ) {
                            Icon(
                                imageVector = androidx.compose.material.icons.Icons.Rounded.Download,
                                contentDescription = "Download offline",
                                tint = themeTokens.secondaryText,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }

            if (sleepTimerState.isActive) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Sleep timer • ${sleepTimerState.compactLabel()}",
                    color = themeTokens.accentSecondary,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.clickable(onClick = onOpenSleepTimer)
                )
            }
        } else {
            Spacer(modifier = Modifier.height(48.dp))
            Text(
                text = "Nothing playing",
                color = Color.White,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Tap Discover to pick a track",
                color = themeTokens.secondaryText,
                fontSize = 13.5.sp
            )
            Spacer(modifier = Modifier.height(16.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color.White)
                    .clickable(onClick = onOpenDiscover)
                    .padding(horizontal = 22.dp, vertical = 10.dp)
            ) {
                Text(
                    text = "Discover Music",
                    color = Color(0xFF080808),
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(modifier = Modifier.height(48.dp))
        }
    }
}

@Composable
private fun MinimalProSeekBar(
    positionMs: Long,
    durationMs: Long,
    enabled: Boolean,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val safeDuration = durationMs.coerceAtLeast(1L)
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableStateOf(0f) }
    val liveFraction = (positionMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
    val displayFraction = if (isDragging) dragFraction else liveFraction
    val displayPositionMs = if (isDragging) (dragFraction * safeDuration).toLong() else positionMs
    var trackWidthPx by remember { mutableIntStateOf(1) }

    Column(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(26.dp)
                .onSizeChanged { trackWidthPx = it.width.coerceAtLeast(1) }
                .pointerInput(enabled, safeDuration) {
                    if (!enabled) return@pointerInput
                    detectTapGestures { offset ->
                        val frac = (offset.x / trackWidthPx.toFloat()).coerceIn(0f, 1f)
                        onSeek((frac * safeDuration).toLong())
                    }
                }
                .pointerInput(enabled, safeDuration) {
                    if (!enabled) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            isDragging = true
                            dragFraction = (offset.x / trackWidthPx.toFloat()).coerceIn(0f, 1f)
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            dragFraction = (change.position.x / trackWidthPx.toFloat()).coerceIn(0f, 1f)
                        },
                        onDragEnd = {
                            val target = (dragFraction * safeDuration).toLong()
                            isDragging = false
                            onSeek(target)
                        },
                        onDragCancel = { isDragging = false }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(14.dp)
            ) {
                val cy = size.height / 2f
                val trackHeight = 2.5.dp.toPx()
                val thumbRadius = if (isDragging) 6.5.dp.toPx() else 5.dp.toPx()
                val activeX = (size.width * displayFraction).coerceIn(0f, size.width)

                // Inactive neutral track
                drawLine(
                    color = Color(0xFF3A3A3A),
                    start = Offset(0f, cy),
                    end = Offset(size.width, cy),
                    strokeWidth = trackHeight,
                    cap = StrokeCap.Round
                )
                // Active crisp white track
                if (activeX > 0f) {
                    drawLine(
                        color = Color.White,
                        start = Offset(0f, cy),
                        end = Offset(activeX, cy),
                        strokeWidth = trackHeight,
                        cap = StrokeCap.Round
                    )
                }
                // Small crisp white circular thumb
                drawCircle(
                    color = Color.White,
                    radius = thumbRadius,
                    center = Offset(activeX, cy)
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = formatTimeMs(displayPositionMs),
                color = Color(0xFFA0A0A0),
                fontSize = 11.5.sp
            )
            Text(
                text = formatTimeMs(durationMs),
                color = Color(0xFFA0A0A0),
                fontSize = 11.5.sp
            )
        }
    }
}

@Composable
fun CyanLineScrubber(
    positionMs: Long,
    durationMs: Long,
    enabled: Boolean,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    isPlaying: Boolean = false,
    accentColor: Color = SameBeatColors.AuroraCyan,
    waveEnergy: Float = 0.65f
) {
    val context = LocalContext.current
    val reducedMotion = remember(context) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        }.getOrDefault(false)
    }

    val safeDuration = durationMs.coerceAtLeast(1L)
    var isDragging by remember { mutableStateOf(false) }
    var dragPositionMs by remember { mutableLongStateOf(0L) }
    var lastDragPreviewMs by remember { mutableLongStateOf(0L) }
    var trackWidthPx by remember { mutableIntStateOf(0) }
    var tooltipWidthPx by remember { mutableIntStateOf(0) }

    val displayPositionMs = if (isDragging) dragPositionMs else positionMs
    val displayProgress = if (durationMs > 0L) {
        (displayPositionMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
    } else 0f

    val tooltipAlpha by animateFloatAsState(
        targetValue = if (isDragging && enabled && durationMs > 0L) 1f else 0f,
        animationSpec = tween(durationMillis = 150),
        label = "scrubberTooltipAlpha"
    )
    val shouldAnimateWave = isPlaying && enabled && !isDragging && !reducedMotion && durationMs > 0L
    val waveAmpFactor by animateFloatAsState(
        targetValue = if (shouldAnimateWave) waveEnergy.coerceIn(0.3f, 1.0f) else 0f,
        animationSpec = tween(durationMillis = 320),
        label = "scrubberWaveAmp"
    )
    val wavePhase = if (shouldAnimateWave) {
        val infiniteTransition = rememberInfiniteTransition(label = "scrubberWaveTransition")
        val cycleMs = (1650f - (waveEnergy.coerceIn(0.3f, 1.0f) * 550f)).roundToInt().coerceIn(950, 1800)
        val phase by infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = cycleMs, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "scrubberWavePhase"
        )
        phase
    } else {
        0f
    }

    val density = LocalDensity.current
    val tooltipOffsetYPx = with(density) { 34.dp.roundToPx() }
    val wavePath = remember { Path() }

    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .onSizeChanged { trackWidthPx = it.width }
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(24.dp)
                    .then(
                        if (enabled && durationMs > 0L) {
                            Modifier
                                .pointerInput(safeDuration) {
                                    detectTapGestures { offset ->
                                        val ratio = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                        onSeek((ratio * safeDuration).toLong())
                                    }
                                }
                                .pointerInput(safeDuration) {
                                    detectHorizontalDragGestures(
                                        onDragStart = { startOffset ->
                                            val ratio = (startOffset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                            val targetMs = (ratio * safeDuration).toLong()
                                            dragPositionMs = targetMs
                                            lastDragPreviewMs = targetMs
                                            isDragging = true
                                        },
                                        onDragEnd = {
                                            if (isDragging) {
                                                val commitMs = dragPositionMs
                                                isDragging = false
                                                onSeek(commitMs)
                                            }
                                        },
                                        onDragCancel = {
                                            isDragging = false
                                        },
                                        onHorizontalDrag = { change, _ ->
                                            change.consume()
                                            val ratio = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                            val targetMs = (ratio * safeDuration).toLong()
                                            dragPositionMs = targetMs
                                            lastDragPreviewMs = targetMs
                                        }
                                    )
                                }
                        } else Modifier
                    )
            ) {
                val cy = size.height / 2f
                val trackH = 3.5.dp.toPx()
                val activeW = size.width * displayProgress
                val activeBrush = Brush.horizontalGradient(
                    listOf(SameBeatColors.AuroraLavender, accentColor, SameBeatColors.AuroraEmerald)
                )

                // Unplayed track
                drawLine(
                    color = Color(0xFF283040),
                    start = Offset(0f, cy),
                    end = Offset(size.width, cy),
                    strokeWidth = trackH,
                    cap = StrokeCap.Round
                )

                // Played segment: smooth mood-reactive wave when playing, flat crisp line when paused/dragging
                if (activeW > 0f) {
                    if (waveAmpFactor > 0.02f && activeW > 12f) {
                        val maxAmp = 3.2.dp.toPx() * waveAmpFactor
                        val wavelength = 24.dp.toPx()
                        val stepPx = 4.dp.toPx()
                        wavePath.reset()
                        wavePath.moveTo(0f, cy)
                        var x = stepPx
                        while (x < activeW) {
                            // Taper cleanly near both ends so wave meets start & thumb seamlessly
                            val edgeTaper = minOf(x / 18f, (activeW - x) / 18f, 1f).coerceIn(0f, 1f)
                            val y = cy + sin((x / wavelength) * 2f * PI.toFloat() - wavePhase) * maxAmp * edgeTaper
                            wavePath.lineTo(x, y)
                            x += stepPx
                        }
                        wavePath.lineTo(activeW, cy)
                        drawPath(
                            path = wavePath,
                            brush = activeBrush,
                            style = Stroke(
                                width = trackH,
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round
                            )
                        )
                    } else {
                        drawLine(
                            brush = activeBrush,
                            start = Offset(0f, cy),
                            end = Offset(activeW, cy),
                            strokeWidth = trackH,
                            cap = StrokeCap.Round
                        )
                    }
                }
                if (enabled) {
                    // Soft glow halo synced to artwork accent
                    drawCircle(
                        color = accentColor.copy(alpha = if (isDragging) 0.40f else 0.28f),
                        radius = (if (isDragging) 13.dp else 10.dp).toPx(),
                        center = Offset(activeW, cy)
                    )
                    // Crisp thumb dot synced to artwork accent
                    drawCircle(
                        color = accentColor,
                        radius = (if (isDragging) 7.dp else 5.5.dp).toPx(),
                        center = Offset(activeW, cy)
                    )
                }
            }

            // Floating Midnight Aurora timestamp preview pill directly above the thumb
            if (tooltipAlpha > 0.01f && trackWidthPx > 0) {
                val thumbX = (trackWidthPx * displayProgress).roundToInt()
                val maxX = (trackWidthPx - tooltipWidthPx).coerceAtLeast(0)
                val clampedX = (thumbX - tooltipWidthPx / 2).coerceIn(0, maxX)
                Box(
                    modifier = Modifier
                        .offset { IntOffset(x = clampedX, y = -tooltipOffsetYPx) }
                        .onSizeChanged { tooltipWidthPx = it.width }
                        .graphicsLayer { alpha = tooltipAlpha }
                        .shadow(
                            elevation = 10.dp,
                            shape = RoundedCornerShape(999.dp),
                            ambientColor = accentColor,
                            spotColor = accentColor
                        )
                        .clip(RoundedCornerShape(999.dp))
                        .background(SameBeatColors.SurfaceCard)
                        .border(1.dp, accentColor, RoundedCornerShape(999.dp))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = formatTimeMs(if (isDragging) dragPositionMs else lastDragPreviewMs),
                        color = SameBeatColors.PrimaryText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = formatTimeMs(displayPositionMs),
                color = if (isDragging) SameBeatColors.AuroraCyan else SameBeatColors.SecondaryText,
                fontSize = 11.5.sp,
                fontWeight = if (isDragging) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                softWrap = false
            )
            Text(
                text = formatTimeMs(durationMs),
                color = SameBeatColors.SecondaryText,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

enum class RoomTab(val label: String, val icon: ImageVector) {
    QUEUE("Player", Icons.AutoMirrored.Rounded.QueueMusic),
    DISCOVER("Discover", Icons.Rounded.Search),
    LIBRARY("Library", Icons.Rounded.LibraryMusic),
    CHAT("Chat", Icons.Rounded.ChatBubbleOutline)
}

/**
 * Floating frosted bottom dock (Player, Discover, [Library if connected], Chat).
 */
@Composable
fun FloatingRoomBottomDock(
    selectedTab: RoomTab,
    onSelectTab: (RoomTab) -> Unit,
    modifier: Modifier = Modifier,
    showLibraryTab: Boolean = false
) {
    val visibleTabs = remember(showLibraryTab) {
        if (showLibraryTab) RoomTab.entries
        else RoomTab.entries.filter { it != RoomTab.LIBRARY }
    }
    val tabHPad = if (visibleTabs.size >= 4) 13.dp else 20.dp

    val themeTokens = com.listen.samebeat.ui.theme.LocalSameBeatTheme.current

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
                visibleTabs.forEach { tab ->
                    val active = tab == selectedTab
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onSelectTab(tab) }
                            .padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = tab.icon,
                            contentDescription = tab.label,
                            tint = if (active) Color.White else themeTokens.secondaryText,
                            modifier = Modifier.size(21.dp)
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = tab.label,
                            color = if (active) Color.White else themeTokens.secondaryText,
                            fontSize = 11.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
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
            .shadow(themeTokens.cardShadowDp, dockShape, ambientColor = Color.Black, spotColor = Color.Black)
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
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        visibleTabs.forEach { tab ->
            val active = tab == selectedTab
            val tabPillModifier = if (themeTokens.isGlassStyle && active) {
                Modifier.sameBeatGlassPill(RoundedCornerShape(999.dp), themeTokens, active = true)
            } else {
                Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(
                        when {
                            !active -> Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
                            !themeTokens.enableAuroraGlow -> Brush.horizontalGradient(
                                listOf(
                                    themeTokens.accentPrimary.copy(alpha = 0.16f),
                                    themeTokens.accentPrimary.copy(alpha = 0.16f)
                                )
                            )
                            else -> Brush.horizontalGradient(
                                listOf(
                                    themeTokens.accentPrimary.copy(alpha = 0.18f),
                                    themeTokens.accentSecondary.copy(alpha = 0.14f)
                                )
                            )
                        }
                    )
            }
            Column(
                modifier = tabPillModifier
                    .clickable { onSelectTab(tab) }
                    .padding(horizontal = tabHPad, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = tab.icon,
                    contentDescription = tab.label,
                    tint = if (active) {
                        if (themeTokens.isGlassStyle) themeTokens.primaryText else themeTokens.accentPrimary
                    } else {
                        themeTokens.secondaryText
                    },
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = tab.label,
                    color = if (active) {
                        if (themeTokens.isGlassStyle) themeTokens.primaryText else themeTokens.accentPrimary
                    } else {
                        themeTokens.secondaryText
                    },
                    fontSize = 11.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

fun formatTimeMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return "%d:%02d".format(mins, secs)
}

fun formatElapsedTimer(sec: Long): String {
    val safe = sec.coerceAtLeast(0L)
    val h = safe / 3600L
    val m = (safe % 3600L) / 60L
    val s = safe % 60L
    return if (h > 0L) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

fun formatRelativeTime(timestampMs: Long): String {
    val diffMs = (System.currentTimeMillis() - timestampMs).coerceAtLeast(0L)
    val mins = diffMs / 60_000L
    val hours = mins / 60L
    val days = hours / 24L
    return when {
        mins < 1L -> "Just now"
        mins < 60L -> "${mins}m ago"
        hours < 24L -> "${hours}h ago"
        else -> "${days}d ago"
    }
}
