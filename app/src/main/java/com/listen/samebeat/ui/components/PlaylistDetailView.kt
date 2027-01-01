package com.listen.samebeat.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import com.listen.samebeat.data.model.Track
import com.listen.samebeat.ui.PlaylistDetailState
import com.listen.samebeat.ui.theme.LocalSameBeatTheme
import com.listen.samebeat.ui.theme.SameBeatColors
import com.listen.samebeat.ui.theme.sameBeatAppBackdrop
import com.listen.samebeat.ui.theme.sameBeatCardSurface

/**
 * Midnight Aurora Playlist Detail view embedded smoothly inside the Discover tab.
 * Features:
 *  - Back arrow, rounded playlist cover art, full playlist title (no awkward truncation), and track count
 *  - Crisp action row: Play All, Shuffle, Queue All
 *  - Full song list (with InnerTube continuation support), tap to Play Now, long-press / 3-dot overflow menu
 *  - Animated dark-frosted loading skeleton + clean Retry button on failure
 *  - Bottom padding (~108dp) so the floating bottom dock never obscures the last song
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PlaylistDetailView(
    state: PlaylistDetailState,
    imageLoader: ImageLoader,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onPlayAll: (List<Track>) -> Unit,
    onShuffleAll: (List<Track>) -> Unit,
    onQueueAll: (List<Track>) -> Unit,
    onPlayTrackNow: (Track) -> Unit,
    onOpenTrackOptions: (Track) -> Unit,
    completedDownloadIds: Set<String> = emptySet(),
    downloadingIds: Set<String> = emptySet(),
    bottomPadding: androidx.compose.ui.unit.Dp = SameBeatInsetsLayoutHelper.tabContentBottomPaddingDp(0f, hasMiniPlayer = true).dp,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)

    val playlist = state.playlist
    val effectiveCount = when {
        state.tracks.isNotEmpty() -> state.tracks.size
        playlist.trackCount > 0 -> playlist.trackCount
        else -> 0
    }
    val subtitleText = when {
        state.isLoading && effectiveCount == 0 -> "Loading songs..."
        state.isLoading -> "$effectiveCount songs • Loading..."
        effectiveCount == 1 -> "1 song"
        effectiveCount > 1 -> "$effectiveCount songs"
        else -> "Synced Playlist"
    }

    val playlistThemeTokens = LocalSameBeatTheme.current
    val detailMaxWidth = SameBeatTabletLayout.detailContentMaxWidthDp(
        androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.toFloat()
    )
    Box(
        modifier = modifier
            .fillMaxSize()
            .sameBeatAppBackdrop(playlistThemeTokens),
        contentAlignment = Alignment.TopCenter
    ) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .let { mod ->
                if (detailMaxWidth != null) mod.widthIn(max = detailMaxWidth.dp)
                else mod
            },
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Header Card: Back arrow + Cover Art + Full Title + Track Count + Action Row
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .sameBeatCardSurface(RoundedCornerShape(22.dp), playlistThemeTokens)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(SameBeatColors.ElevatedSurface)
                            .border(1.dp, SameBeatColors.BorderSubtle, CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back to Discover",
                            tint = SameBeatColors.PrimaryText,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = "Playlist",
                        color = SameBeatColors.SecondaryText,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SameBeatArtwork(
                        url = playlist.thumbUrl.ifBlank { state.tracks.firstOrNull()?.thumbUrl.orEmpty() },
                        contentDescription = playlist.title,
                        imageLoader = imageLoader,
                        cornerRadius = 16.dp,
                        modifier = Modifier
                            .size(84.dp)
                            .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(16.dp))
                    )
                    Spacer(modifier = Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = playlist.title,
                            color = SameBeatColors.PrimaryText,
                            fontSize = 19.sp,
                            lineHeight = 24.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(5.dp))
                        Text(
                            text = subtitleText,
                            color = SameBeatColors.SecondaryText,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1
                        )
                    }
                }

                // Action Row: Play All | Shuffle | Queue All
                val actionsEnabled = !state.isLoading && state.tracks.isNotEmpty()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PlaylistActionPill(
                        label = "Play All",
                        icon = Icons.Rounded.PlayArrow,
                        primary = true,
                        enabled = actionsEnabled,
                        onClick = { onPlayAll(state.tracks) },
                        modifier = Modifier.weight(1f)
                    )
                    PlaylistActionPill(
                        label = "Shuffle",
                        icon = Icons.Rounded.Shuffle,
                        primary = false,
                        enabled = actionsEnabled,
                        onClick = { onShuffleAll(state.tracks) },
                        modifier = Modifier.weight(1f)
                    )
                    PlaylistActionPill(
                        label = "Queue All",
                        icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                        primary = false,
                        enabled = actionsEnabled,
                        onClick = { onQueueAll(state.tracks) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Body: Loading skeleton / Error + Retry / Empty / Track rows
        when {
            state.isLoading -> {
                items(7) {
                    PlaylistSkeletonRow()
                }
            }

            !state.errorMessage.isNullOrBlank() -> {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(SameBeatColors.SurfaceCard)
                            .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(18.dp))
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Couldn't load playlist",
                            color = SameBeatColors.PrimaryText,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = state.errorMessage,
                            color = SameBeatColors.SecondaryText,
                            fontSize = 12.5.sp
                        )
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(SameBeatColors.AuroraCyan)
                                .clickable(onClick = onRetry)
                                .padding(horizontal = 18.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Retry",
                                tint = SameBeatColors.Background,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Retry",
                                color = SameBeatColors.Background,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }

            state.tracks.isEmpty() -> {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(SameBeatColors.SurfaceCard)
                            .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(18.dp))
                            .padding(22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "No playable songs found",
                            color = SameBeatColors.PrimaryText,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "This playlist appears empty or unavailable right now.",
                            color = SameBeatColors.SecondaryText,
                            fontSize = 12.5.sp
                        )
                    }
                }
            }

            else -> {
                items(
                    items = state.tracks,
                    key = { "pl_${playlist.id}_${it.id}" }
                ) { track ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(SameBeatColors.SurfaceCard)
                            .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(14.dp))
                            .combinedClickable(
                                onClick = { onPlayTrackNow(track) },
                                onLongClick = { onOpenTrackOptions(track) }
                            )
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SameBeatArtwork(
                            url = track.thumbUrl,
                            contentDescription = track.title,
                            imageLoader = imageLoader,
                            cornerRadius = 10.dp,
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = track.title,
                                color = SameBeatColors.PrimaryText,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            val meta = if (track.durationMs > 0L) {
                                "${track.artist.ifBlank { "Unknown Artist" }} • ${formatTimeMs(track.durationMs)}"
                            } else {
                                track.artist.ifBlank { "Unknown Artist" }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                DownloadedTrackBadge(
                                    isCompleted = track.id in completedDownloadIds,
                                    isDownloading = track.id in downloadingIds,
                                    sizeDp = 13
                                )
                                Text(
                                    text = meta,
                                    color = SameBeatColors.SecondaryText,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        IconButton(
                            onClick = { onOpenTrackOptions(track) },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MoreVert,
                                contentDescription = "Song options",
                                tint = SameBeatColors.SecondaryText,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun PlaylistActionPill(
    label: String,
    icon: ImageVector,
    primary: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bgColor = when {
        !enabled -> SameBeatColors.ElevatedSurface.copy(alpha = 0.5f)
        primary -> SameBeatColors.AuroraCyan
        else -> SameBeatColors.ElevatedSurface
    }
    val borderColor = when {
        !enabled -> SameBeatColors.BorderSubtle.copy(alpha = 0.45f)
        primary -> SameBeatColors.AuroraCyan
        else -> SameBeatColors.CyanBorder
    }
    val contentColor = when {
        !enabled -> SameBeatColors.SecondaryText.copy(alpha = 0.45f)
        primary -> Color.Black
        else -> SameBeatColors.PrimaryText
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(999.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = contentColor,
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = label,
            color = contentColor,
            fontSize = 12.sp,
            fontWeight = if (primary) FontWeight.Bold else FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun PlaylistSkeletonRow() {
    val transition = rememberInfiniteTransition(label = "playlistSkeleton")
    val alpha by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 0.55f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850),
            repeatMode = RepeatMode.Reverse
        ),
        label = "skeletonAlpha"
    )
    val shimmerColor = SameBeatColors.BorderSubtle.copy(alpha = alpha)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(SameBeatColors.SurfaceCard)
            .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(14.dp))
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(shimmerColor)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.72f)
                    .height(13.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(shimmerColor)
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.45f)
                    .height(10.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(shimmerColor.copy(alpha = alpha * 0.8f))
            )
        }
    }
}
