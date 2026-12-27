package com.listen.samebeat.ui.components

import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MusicNote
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
import androidx.compose.ui.graphics.StrokeCap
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
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.listen.samebeat.data.model.Track
import com.listen.samebeat.ui.theme.SameBeatColors
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun SameBeatArtwork(
    url: String?,
    contentDescription: String?,
    imageLoader: ImageLoader,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 12.dp
) {
    val context = LocalContext.current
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
        if (!url.isNullOrBlank()) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(url)
                    .crossfade(true)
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
 * Large rounded album-art-blurred Now Playing card matching Option B Screen 2:
 * - Aurora/album art blurred backdrop with dark frosted gradient scrim
 * - Track title & artist, smooth glowing cyan line scrubber + timestamps
 * - Crisp Prev / glowing cyan-ring Play-Pause / Next buttons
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
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .background(SameBeatColors.SurfaceCard)
            .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(26.dp))
    ) {
        // Blurred album art / Midnight Aurora ambient backdrop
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
                            color = SameBeatColors.PrimaryText,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Smooth Cyan Line Scrubber matching Option B Screen 2
            CyanLineScrubber(
                positionMs = if (track != null) positionMs else 0L,
                durationMs = if (track != null) durationMs.takeIf { it > 0L } ?: track.durationMs else 0L,
                enabled = track != null,
                onSeek = onSeek
            )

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

                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(
                            if (track != null) SameBeatColors.ElevatedSurface.copy(alpha = 0.85f)
                            else Color.Transparent
                        )
                        .border(
                            width = 1.dp,
                            color = if (track != null) SameBeatColors.CyanBorder else SameBeatColors.BorderSubtle.copy(alpha = 0.4f),
                            shape = CircleShape
                        )
                        .clickable(enabled = track != null, onClick = onOpenLyrics),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lyrics,
                        contentDescription = "Lyrics",
                        tint = if (track != null) SameBeatColors.AuroraCyan else SameBeatColors.SecondaryText.copy(alpha = 0.35f),
                        modifier = Modifier.size(20.dp)
                    )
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
}

@Composable
fun CyanLineScrubber(
    positionMs: Long,
    durationMs: Long,
    enabled: Boolean,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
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
    val density = LocalDensity.current
    val tooltipOffsetYPx = with(density) { 34.dp.roundToPx() }

    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .onSizeChanged { trackWidthPx = it.width }
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(22.dp)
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

                // Unplayed track
                drawLine(
                    color = Color(0xFF283040),
                    start = Offset(0f, cy),
                    end = Offset(size.width, cy),
                    strokeWidth = trackH,
                    cap = StrokeCap.Round
                )
                // Played glowing cyan-to-emerald line
                if (activeW > 0f) {
                    drawLine(
                        brush = Brush.horizontalGradient(
                            listOf(SameBeatColors.AuroraLavender, SameBeatColors.AuroraCyan, SameBeatColors.AuroraEmerald)
                        ),
                        start = Offset(0f, cy),
                        end = Offset(activeW, cy),
                        strokeWidth = trackH,
                        cap = StrokeCap.Round
                    )
                }
                if (enabled) {
                    // Soft glow halo
                    drawCircle(
                        color = SameBeatColors.AuroraCyan.copy(alpha = if (isDragging) 0.38f else 0.28f),
                        radius = (if (isDragging) 13.dp else 10.dp).toPx(),
                        center = Offset(activeW, cy)
                    )
                    // Crisp cyan thumb dot
                    drawCircle(
                        color = SameBeatColors.AuroraCyan,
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
                            ambientColor = SameBeatColors.AuroraCyan,
                            spotColor = SameBeatColors.AuroraCyan
                        )
                        .clip(RoundedCornerShape(999.dp))
                        .background(SameBeatColors.SurfaceCard)
                        .border(1.dp, SameBeatColors.AuroraCyan, RoundedCornerShape(999.dp))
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
    QUEUE("Queue", Icons.AutoMirrored.Rounded.QueueMusic),
    DISCOVER("Discover", Icons.Rounded.Search),
    CHAT("Chat", Icons.Rounded.ChatBubbleOutline)
}

/**
 * Floating 3-tab frosted bottom dock (Queue, Discover, Chat) matching Option B Screen 2.
 */
@Composable
fun FloatingRoomBottomDock(
    selectedTab: RoomTab,
    onSelectTab: (RoomTab) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .shadow(18.dp, RoundedCornerShape(999.dp), ambientColor = Color.Black, spotColor = Color.Black)
            .clip(RoundedCornerShape(999.dp))
            .background(SameBeatColors.SurfaceCard.copy(alpha = 0.96f))
            .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(999.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RoomTab.entries.forEach { tab ->
            val active = tab == selectedTab
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(
                        if (active) Brush.horizontalGradient(
                            listOf(
                                SameBeatColors.AuroraCyan.copy(alpha = 0.18f),
                                SameBeatColors.AuroraEmerald.copy(alpha = 0.14f)
                            )
                        ) else Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
                    )
                    .clickable { onSelectTab(tab) }
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = tab.icon,
                    contentDescription = tab.label,
                    tint = if (active) SameBeatColors.AuroraCyan else SameBeatColors.SecondaryText,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = tab.label,
                    color = if (active) SameBeatColors.AuroraCyan else SameBeatColors.SecondaryText,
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
