package com.listen.samebeat.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.ImageLoader
import com.listen.samebeat.data.model.Track
import com.listen.samebeat.ui.theme.SameBeatColors

enum class MainTab(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Rounded.Home),
    SEARCH("Search", Icons.Rounded.Search),
    LIBRARY("Library", Icons.Rounded.LibraryMusic),
    ROOMS("Rooms", Icons.Rounded.Groups)
}

/**
 * Midnight Aurora 4-tab floating bottom dock for the Solo-First shell.
 * Displays a live emerald indicator badge on the Rooms tab whenever inside an active room.
 */
@Composable
fun MainFloatingBottomDock(
    selectedTab: MainTab,
    hasActiveRoom: Boolean,
    onSelectTab: (MainTab) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .shadow(18.dp, RoundedCornerShape(999.dp))
            .clip(RoundedCornerShape(999.dp))
            .background(SameBeatColors.SurfaceCard.copy(alpha = 0.96f))
            .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(999.dp))
            .padding(horizontal = 6.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        MainTab.entries.forEach { tab ->
            val selected = tab == selectedTab
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (selected) Color(0x1A22D3EE) else Color.Transparent)
                    .clickable { onSelectTab(tab) }
                    .padding(vertical = 7.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box {
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = tab.label,
                        tint = if (selected) SameBeatColors.AuroraCyan else SameBeatColors.SecondaryText,
                        modifier = Modifier.size(21.dp)
                    )
                    if (tab == MainTab.ROOMS && hasActiveRoom) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(SameBeatColors.AuroraEmerald)
                                .border(1.dp, SameBeatColors.SurfaceCard, CircleShape)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = tab.label,
                    color = if (selected) SameBeatColors.AuroraCyan else SameBeatColors.SecondaryText,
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
 * Sleek Midnight Aurora persistent mini-player floating directly above the bottom dock
 * whenever a track is loaded (solo or in a room).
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
    val effectiveDuration = durationMs.takeIf { it > 0L } ?: track.durationMs
    val progress = if (effectiveDuration > 0L) {
        (positionMs.toFloat() / effectiveDuration.toFloat()).coerceIn(0f, 1f)
    } else 0f

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .shadow(16.dp, RoundedCornerShape(20.dp))
            .clip(RoundedCornerShape(20.dp))
            .background(SameBeatColors.SurfaceCard.copy(alpha = 0.97f))
            .border(
                1.dp,
                if (!activeRoomCode.isNullOrBlank()) SameBeatColors.AuroraEmerald.copy(alpha = 0.55f)
                else SameBeatColors.CyanBorder,
                RoundedCornerShape(20.dp)
            )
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
                        text = track.artist.ifBlank { "Unknown Artist" },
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
