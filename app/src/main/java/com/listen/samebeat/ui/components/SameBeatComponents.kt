package com.listen.samebeat.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.listen.samebeat.data.model.PlaybackMode
import com.listen.samebeat.data.model.Track
import com.listen.samebeat.ui.theme.SameBeatColors
import kotlinx.coroutines.isActive
import kotlin.math.abs
import kotlin.math.sin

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
            tint = SameBeatColors.AmberGold.copy(alpha = 0.35f),
            modifier = Modifier.size(22.dp)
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
    size: Dp = 32.dp,
    borderColor: Color = SameBeatColors.Background
) {
    val initial = name.trim().firstOrNull()?.uppercase() ?: "S"
    val paletteIndex = abs(name.hashCode()) % 4
    val bgBrush = when (paletteIndex) {
        0 -> Brush.linearGradient(listOf(Color(0xFFFFAD42), Color(0xFFFF5F6D)))
        1 -> Brush.linearGradient(listOf(Color(0xFFFB923C), Color(0xFFDB2777)))
        2 -> Brush.linearGradient(listOf(Color(0xFF34D399), Color(0xFF059669)))
        else -> Brush.linearGradient(listOf(Color(0xFF818CF8), Color(0xFFC084FC)))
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
            color = SameBeatColors.PrimaryText,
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
 * Circular spinning vinyl player matching Screen 2 of the mockup:
 * - Warm glowing amber-to-coral outer ring
 * - Vinyl record disc with subtle grooves
 * - Smoothly rotating album art label in the center
 * - Minimalist vinyl tonearm accent on the right
 */
@Composable
fun SpinningVinylPlayer(
    track: Track?,
    isPlaying: Boolean,
    imageLoader: ImageLoader,
    onTogglePlayPause: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 216.dp
) {
    val rotation = remember { Animatable(0f) }

    LaunchedEffect(isPlaying) {
        while (isPlaying && isActive) {
            val start = rotation.value % 360f
            rotation.snapTo(start)
            rotation.animateTo(
                targetValue = start + 360f,
                animationSpec = tween(durationMillis = 12_000, easing = LinearEasing)
            )
        }
    }

    Box(
        modifier = modifier
            .size(size)
            .clickable(onClick = onTogglePlayPause),
        contentAlignment = Alignment.Center
    ) {
        // Outer warm ambient glow + glowing amber-coral rim arc
        Canvas(modifier = Modifier.fillMaxSize()) {
            val radius = this.size.minDimension / 2f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        SameBeatColors.AmberGold.copy(alpha = 0.28f),
                        SameBeatColors.SunsetCoral.copy(alpha = 0.14f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = radius
                ),
                radius = radius
            )
            // Glowing outer ring
            val ringRadius = radius * 0.85f
            drawCircle(
                brush = Brush.sweepGradient(
                    colors = listOf(
                        SameBeatColors.AmberGold,
                        SameBeatColors.SunsetCoral,
                        SameBeatColors.AmberGold.copy(alpha = 0.25f),
                        SameBeatColors.AmberGold
                    )
                ),
                radius = ringRadius,
                style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
            )
        }

        // Rotating vinyl record disc + grooves + center album art label
        Box(
            modifier = Modifier
                .size(size * 0.81f)
                .rotate(rotation.value)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            Color(0xFF28221F),
                            Color(0xFF141110),
                            Color(0xFF1E1917),
                            Color(0xFF0E0C0B)
                        )
                    )
                ),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val r = this.size.minDimension / 2f
                for (ratio in listOf(0.92f, 0.83f, 0.74f, 0.65f)) {
                    drawCircle(
                        color = Color(0x22F7F2EC),
                        radius = r * ratio,
                        style = Stroke(width = 0.8.dp.toPx())
                    )
                }
            }

            // Center album art label with warm amber rim
            Box(
                modifier = Modifier
                    .size(size * 0.36f)
                    .clip(CircleShape)
                    .border(2.dp, SameBeatColors.AccentGradient, CircleShape)
                    .background(SameBeatColors.ElevatedSurface),
                contentAlignment = Alignment.Center
            ) {
                SameBeatArtwork(
                    url = track?.thumbUrl,
                    contentDescription = track?.title,
                    imageLoader = imageLoader,
                    cornerRadius = 999.dp,
                    modifier = Modifier.fillMaxSize()
                )
                // Vinyl spindle hole
                Box(
                    modifier = Modifier
                        .size(11.dp)
                        .clip(CircleShape)
                        .background(SameBeatColors.Background)
                        .border(1.5.dp, SameBeatColors.AmberGold.copy(alpha = 0.75f), CircleShape)
                )
            }
        }

        // Stylized tonearm silhouette on right edge matching Screen 2
        Canvas(modifier = Modifier.fillMaxSize()) {
            val pivot = Offset(this.size.width * 0.86f, this.size.height * 0.29f)
            val tip = Offset(this.size.width * 0.68f, this.size.height * 0.67f)
            drawLine(
                brush = Brush.linearGradient(
                    colors = listOf(Color(0xFF5A4E47), SameBeatColors.AmberGold, SameBeatColors.SunsetCoral),
                    start = pivot,
                    end = tip
                ),
                start = pivot,
                end = tip,
                strokeWidth = 3.2.dp.toPx(),
                cap = StrokeCap.Round
            )
            drawCircle(
                color = Color(0xFF2B231F),
                radius = 7.dp.toPx(),
                center = pivot
            )
            drawCircle(
                color = SameBeatColors.AmberGold,
                radius = 3.dp.toPx(),
                center = pivot
            )
            // Cartridge head
            drawLine(
                color = SameBeatColors.SunsetCoral,
                start = tip,
                end = Offset(tip.x - 7.dp.toPx(), tip.y + 8.dp.toPx()),
                strokeWidth = 5.dp.toPx(),
                cap = StrokeCap.Round
            )
        }
    }
}

/**
 * Interactive warm amber waveform progress scrubber matching Screen 2 of the mockup.
 */
@Composable
fun WaveformProgressScrubber(
    trackId: String,
    positionMs: Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val safeDuration = durationMs.coerceAtLeast(1L)
    val baseProgress = (positionMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
    var dragProgress by remember { mutableFloatStateOf(-1f) }
    val displayProgress = if (dragProgress >= 0f) dragProgress else baseProgress

    val barHeights = remember(trackId) {
        val seed = abs(trackId.hashCode())
        List(38) { idx ->
            val wave = abs(sin((idx + seed % 11) * 0.58f))
            val accent = ((idx * 17 + seed) % 10) / 10f
            (0.20f + wave * 0.55f + accent * 0.25f).coerceIn(0.18f, 1.0f)
        }
    }

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Canvas(
            modifier = Modifier
                .weight(1f)
                .height(34.dp)
                .pointerInput(safeDuration) {
                    detectTapGestures { offset ->
                        val ratio = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        onSeek((ratio * safeDuration).toLong())
                    }
                }
                .pointerInput(safeDuration) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            if (dragProgress >= 0f) {
                                onSeek((dragProgress * safeDuration).toLong())
                                dragProgress = -1f
                            }
                        },
                        onDragCancel = { dragProgress = -1f },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            dragProgress = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        }
                    )
                }
        ) {
            val totalBars = barHeights.size
            val gap = 3.dp.toPx()
            val barWidth = ((size.width - gap * (totalBars - 1)) / totalBars).coerceAtLeast(2f)
            val playheadX = size.width * displayProgress

            barHeights.forEachIndexed { index, hRatio ->
                val x = index * (barWidth + gap)
                val barH = size.height * hRatio
                val y = (size.height - barH) / 2f
                val isPlayed = x <= playheadX

                drawRoundRect(
                    brush = if (isPlayed) {
                        Brush.verticalGradient(
                            colors = listOf(SameBeatColors.AmberGold, SameBeatColors.SunsetCoral)
                        )
                    } else {
                        Brush.verticalGradient(
                            colors = listOf(Color(0xFF473D38), Color(0xFF342C28))
                        )
                    },
                    topLeft = Offset(x, y),
                    size = Size(barWidth, barH),
                    cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                )
            }

            // Crisp glowing playhead line
            drawLine(
                color = SameBeatColors.AmberGold,
                start = Offset(playheadX, 1.dp.toPx()),
                end = Offset(playheadX, size.height - 1.dp.toPx()),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round
            )
        }

        Spacer(modifier = Modifier.width(10.dp))

        Text(
            text = "${formatTimeMs(positionMs)} / ${formatTimeMs(durationMs)}",
            color = SameBeatColors.SecondaryText,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false
        )
    }
}

/**
 * Prominent segmented pill switch ("Video Pop-up" | "Audio-Only") matching Screen 2.
 */
@Composable
fun PlaybackModeSegmentedSwitch(
    mode: PlaybackMode,
    onSelect: (PlaybackMode) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(999.dp))
            .background(SameBeatColors.ElevatedSurface)
            .border(1.dp, SameBeatColors.SubtleBorder, RoundedCornerShape(999.dp))
            .padding(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ModePillOption(
            label = "Video Pop-up",
            selected = mode == PlaybackMode.VIDEO_POPUP,
            onClick = { onSelect(PlaybackMode.VIDEO_POPUP) },
            modifier = Modifier.weight(1f)
        )
        ModePillOption(
            label = "Audio-Only",
            selected = mode == PlaybackMode.AUDIO_ONLY,
            onClick = { onSelect(PlaybackMode.AUDIO_ONLY) },
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun ModePillOption(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(
                if (selected) Color(0xFF332A26) else Color.Transparent
            )
            .then(
                if (selected) Modifier.border(1.dp, SameBeatColors.AmberBorder, RoundedCornerShape(999.dp))
                else Modifier
            )
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) SameBeatColors.PrimaryText else SameBeatColors.SecondaryText,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            fontSize = 13.5.sp,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

enum class RoomTab(val label: String, val icon: ImageVector) {
    QUEUE("Queue", Icons.AutoMirrored.Rounded.QueueMusic),
    DISCOVER("Discover", Icons.Rounded.Explore),
    CHAT("Chat", Icons.Rounded.ChatBubbleOutline)
}

/**
 * Floating 3-tab bottom dock matching Screen 2 of the mockup.
 */
@Composable
fun FloatingRoomBottomDock(
    selectedTab: RoomTab,
    onSelectTab: (RoomTab) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .shadow(16.dp, RoundedCornerShape(999.dp), ambientColor = Color.Black, spotColor = Color.Black)
            .clip(RoundedCornerShape(999.dp))
            .background(SameBeatColors.SurfaceCard.copy(alpha = 0.96f))
            .border(1.dp, SameBeatColors.AmberBorder.copy(alpha = 0.35f), RoundedCornerShape(999.dp))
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
                                SameBeatColors.AmberGold.copy(alpha = 0.22f),
                                SameBeatColors.SunsetCoral.copy(alpha = 0.16f)
                            )
                        ) else Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
                    )
                    .clickable { onSelectTab(tab) }
                    .padding(horizontal = 20.dp, vertical = 7.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = tab.icon,
                    contentDescription = tab.label,
                    tint = if (active) SameBeatColors.AmberGold else SameBeatColors.SecondaryText,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = tab.label,
                    color = if (active) SameBeatColors.AmberGold else SameBeatColors.SecondaryText,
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

/**
 * In-app compact pop-up video preview card matching Screen 3 (top-right overlay while in Chat/Discover
 * in Video Pop-up mode), featuring the glowing circular amber Music Note "Audio-Only" handoff button.
 */
@Composable
fun InAppVideoPopupCard(
    track: Track,
    imageLoader: ImageLoader,
    onSwitchToAudioOnly: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .width(142.dp)
            .shadow(14.dp, RoundedCornerShape(18.dp))
            .clip(RoundedCornerShape(18.dp))
            .background(SameBeatColors.SurfaceCard)
            .border(1.dp, SameBeatColors.AmberBorder, RoundedCornerShape(18.dp))
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(104.dp)
        ) {
            SameBeatArtwork(
                url = track.thumbUrl,
                contentDescription = track.title,
                imageLoader = imageLoader,
                cornerRadius = 0.dp,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color(0x55120F0E), Color(0xCC120F0E))
                        )
                    )
            )
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "Close pop-up",
                tint = SameBeatColors.PrimaryText,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(18.dp)
                    .clickable(onClick = onClose)
            )
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .clickable(onClick = onSwitchToAudioOnly)
                    .padding(top = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(SameBeatColors.AccentGradient),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MusicNote,
                        contentDescription = "Audio-Only",
                        tint = SameBeatColors.Background,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Audio-Only",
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

fun formatTimeMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return "%02d:%02d".format(mins, secs)
}

fun formatRelativeTime(timestampMs: Long): String {
    val diffMs = (System.currentTimeMillis() - timestampMs).coerceAtLeast(0L)
    val mins = diffMs / 60_000L
    val hours = mins / 60L
    val days = hours / 24L
    return when {
        mins < 1L -> "Just now"
        mins < 60L -> "$mins mins ago"
        hours < 24L -> "${hours}h ago"
        else -> "${days}d ago"
    }
}
