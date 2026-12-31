package com.listen.samebeat.ui.screens

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueuePlayNext
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.listen.samebeat.data.model.ArtistAlbumItem
import com.listen.samebeat.data.model.PlaylistSummary
import com.listen.samebeat.data.model.SimilarArtistItem
import com.listen.samebeat.data.model.Track
import com.listen.samebeat.ui.SameBeatViewModel
import com.listen.samebeat.ui.components.ForceDarkDialogSystemBars
import com.listen.samebeat.ui.components.SameBeatArtwork
import com.listen.samebeat.ui.components.formatTimeMs
import com.listen.samebeat.ui.theme.LocalSameBeatTheme
import com.listen.samebeat.ui.theme.SameBeatColors
import com.listen.samebeat.ui.theme.sameBeatAppBackdrop

/**
 * Midnight Aurora OLED Artist Channel screen (`UC...` InnerTube browseId)
 * with hero scrim, circular avatar, glowing Subscribe/Subscribed pill, Play/Shuffle,
 * Top Songs, Albums & Singles carousels, and tappable Similar Artists.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArtistChannelScreen(
    uiState: SameBeatViewModel.ArtistChannelUiState,
    likedTrackIds: Set<String>,
    imageLoader: ImageLoader,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onToggleSubscribe: () -> Unit,
    onPlayTrackNow: (Track) -> Unit,
    onPlayAll: (List<Track>, String, Boolean) -> Unit,
    onToggleSongLike: (Track) -> Unit,
    onAddTrackToQueue: (Track, Boolean) -> Unit,
    onOpenAlbum: (PlaylistSummary) -> Unit,
    onOpenSimilarArtist: (String, String) -> Unit,
    onShareToChat: ((Track) -> Unit)? = null,
    onSaveToDevice: ((Track) -> Unit)? = null,
    completedDownloadIds: Set<String> = emptySet(),
    downloadingIds: Set<String> = emptySet(),
    hasMiniPlayer: Boolean = false,
    backEnabled: Boolean = true
) {
    BackHandler(enabled = backEnabled, onBack = onBack)
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    var optionsTrack by remember { mutableStateOf<Track?>(null) }

    val artistThemeTokens = LocalSameBeatTheme.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .sameBeatAppBackdrop(artistThemeTokens)
    ) {
        when {
            uiState.isLoading && uiState.details == null -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Back",
                                tint = SameBeatColors.PrimaryText
                            )
                        }
                        Text(
                            text = uiState.artistNameHint.ifBlank { "Artist" },
                            color = SameBeatColors.PrimaryText,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    CircularProgressIndicator(
                        color = SameBeatColors.AuroraCyan,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(34.dp)
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "Loading artist channel...",
                        color = SameBeatColors.SecondaryText,
                        fontSize = 13.sp
                    )
                    Spacer(modifier = Modifier.weight(1f))
                }
            }

            uiState.errorMessage != null && uiState.details == null -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Back",
                                tint = SameBeatColors.PrimaryText
                            )
                        }
                        Text(
                            text = uiState.artistNameHint.ifBlank { "Artist" },
                            color = SameBeatColors.PrimaryText,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    Text(
                        text = uiState.errorMessage,
                        color = SameBeatColors.SecondaryText,
                        fontSize = 14.sp,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    if (uiState.channelId.startsWith("UC")) {
                        Button(
                            onClick = onRetry,
                            shape = RoundedCornerShape(999.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = SameBeatColors.SurfaceCard,
                                contentColor = SameBeatColors.AuroraCyan
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = null,
                                tint = SameBeatColors.AuroraCyan,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Retry",
                                color = SameBeatColors.AuroraCyan,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    Spacer(modifier = Modifier.weight(1f))
                }
            }

            uiState.details != null -> {
                val details = uiState.details
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .navigationBarsPadding(),
                    contentPadding = PaddingValues(
                        bottom = com.listen.samebeat.ui.components.SameBeatInsetsLayoutHelper
                            .detailContentBottomPaddingDp(hasMiniPlayer).dp
                    )
                ) {
                    // Hero banner + circular avatar + Subscribe + Play / Shuffle
                    item(key = "artist_hero") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(SameBeatColors.Background)
                        ) {
                            // Ambient blurred hero artwork scrim
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(280.dp)
                            ) {
                                if (details.bannerUrl.isNotBlank()) {
                                    AsyncImage(
                                        model = ImageRequest.Builder(context)
                                            .data(details.bannerUrl)
                                            .crossfade(true)
                                            .build(),
                                        imageLoader = imageLoader,
                                        contentDescription = details.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .blur(16.dp)
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(
                                            Brush.verticalGradient(
                                                colors = listOf(
                                                    Color.Black.copy(alpha = 0.45f),
                                                    Color.Black.copy(alpha = 0.72f),
                                                    SameBeatColors.Background
                                                )
                                            )
                                        )
                                )
                            }

                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .statusBarsPadding()
                                    .padding(horizontal = 18.dp, vertical = 10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(38.dp)
                                            .clip(CircleShape)
                                            .background(Color.Black.copy(alpha = 0.55f))
                                            .border(1.dp, SameBeatColors.BorderSubtle, CircleShape)
                                            .clickable(onClick = onBack),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                            contentDescription = "Back",
                                            tint = SameBeatColors.PrimaryText,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.weight(1f))
                                }

                                Spacer(modifier = Modifier.height(10.dp))

                                // Circular avatar
                                Box(
                                    modifier = Modifier
                                        .size(96.dp)
                                        .clip(CircleShape)
                                        .background(SameBeatColors.SurfaceCard)
                                        .border(
                                            width = 2.dp,
                                            brush = SameBeatColors.AuroraGradient,
                                            shape = CircleShape
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (details.avatarUrl.isNotBlank()) {
                                        AsyncImage(
                                            model = ImageRequest.Builder(context)
                                                .data(details.avatarUrl)
                                                .crossfade(true)
                                                .build(),
                                            imageLoader = imageLoader,
                                            contentDescription = details.name,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Rounded.Person,
                                            contentDescription = null,
                                            tint = SameBeatColors.AuroraCyan,
                                            modifier = Modifier.size(40.dp)
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.height(12.dp))

                                Text(
                                    text = details.name,
                                    color = SameBeatColors.PrimaryText,
                                    fontSize = 24.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 2,
                                    textAlign = TextAlign.Center,
                                    overflow = TextOverflow.Ellipsis
                                )

                                if (details.subscriberText.isNotBlank()) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = details.subscriberText,
                                        color = SameBeatColors.SecondaryText,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                Spacer(modifier = Modifier.height(16.dp))

                                // Action Row: Subscribe / Subscribed + Play + Shuffle
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    // Glowing Subscribe / Subscribed Pill
                                    val subShape = RoundedCornerShape(999.dp)
                                    Box(
                                        modifier = Modifier
                                            .height(40.dp)
                                            .clip(subShape)
                                            .then(
                                                if (details.isSubscribed) {
                                                    Modifier
                                                        .background(SameBeatColors.AuroraEmerald.copy(alpha = 0.16f))
                                                        .border(1.dp, SameBeatColors.AuroraEmerald, subShape)
                                                } else {
                                                    Modifier
                                                        .background(SameBeatColors.AuroraGradient)
                                                }
                                            )
                                            .clickable(enabled = !uiState.isUpdatingSubscription, onClick = onToggleSubscribe)
                                            .padding(horizontal = 18.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            if (details.isSubscribed) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Check,
                                                    contentDescription = null,
                                                    tint = SameBeatColors.AuroraEmerald,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(modifier = Modifier.width(5.dp))
                                            }
                                            Text(
                                                text = if (details.isSubscribed) "Subscribed" else "Subscribe",
                                                color = if (details.isSubscribed) SameBeatColors.AuroraEmerald else Color.Black,
                                                fontSize = 13.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1
                                            )
                                        }
                                    }

                                    if (details.topSongs.isNotEmpty()) {
                                        Box(
                                            modifier = Modifier
                                                .height(40.dp)
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(SameBeatColors.SurfaceCard)
                                                .border(1.dp, SameBeatColors.CyanBorder, RoundedCornerShape(999.dp))
                                                .clickable { onPlayAll(details.topSongs, details.name, false) }
                                                .padding(horizontal = 16.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Icon(
                                                    imageVector = Icons.Rounded.PlayArrow,
                                                    contentDescription = "Play all",
                                                    tint = SameBeatColors.AuroraCyan,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text(
                                                    text = "Play",
                                                    color = SameBeatColors.PrimaryText,
                                                    fontSize = 13.5.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1
                                                )
                                            }
                                        }

                                        Box(
                                            modifier = Modifier
                                                .size(40.dp)
                                                .clip(CircleShape)
                                                .background(SameBeatColors.SurfaceCard)
                                                .border(1.dp, SameBeatColors.BorderSubtle, CircleShape)
                                                .clickable { onPlayAll(details.topSongs, details.name, true) },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Shuffle,
                                                contentDescription = "Shuffle",
                                                tint = SameBeatColors.AuroraLavender,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Top Songs Section
                    if (details.topSongs.isNotEmpty()) {
                        item(key = "artist_top_songs_header") {
                            SectionTitleRow(title = "Top songs", subtitle = "${details.topSongs.size} tracks")
                        }
                        items(details.topSongs, key = { "top_${it.id}" }) { song ->
                            val isLiked = likedTrackIds.contains(song.id)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 4.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(SameBeatColors.SurfaceCard)
                                    .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(14.dp))
                                    .clickable { onPlayTrackNow(song) }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                SameBeatArtwork(
                                    url = song.thumbUrl,
                                    contentDescription = song.title,
                                    imageLoader = imageLoader,
                                    cornerRadius = 10.dp,
                                    modifier = Modifier.size(46.dp)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = song.title,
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
                                        com.listen.samebeat.ui.components.DownloadedTrackBadge(
                                            isCompleted = song.id in completedDownloadIds,
                                            isDownloading = song.id in downloadingIds,
                                            sizeDp = 13
                                        )
                                        Text(
                                            text = buildString {
                                                append(song.artist.ifBlank { details.name })
                                                if (song.durationMs > 0L) {
                                                    append(" • ")
                                                    append(formatTimeMs(song.durationMs))
                                                }
                                            },
                                            color = SameBeatColors.SecondaryText,
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { onToggleSongLike(song) },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                        contentDescription = if (isLiked) "Unlike" else "Like",
                                        tint = if (isLiked) SameBeatColors.DangerCoral else SameBeatColors.SecondaryText,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { optionsTrack = song },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.MoreVert,
                                        contentDescription = "Track options",
                                        tint = SameBeatColors.SecondaryText,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Albums Carousel
                    if (details.albums.isNotEmpty()) {
                        item(key = "artist_albums_header") {
                            SectionTitleRow(title = "Albums", subtitle = "${details.albums.size}")
                        }
                        item(key = "artist_albums_row") {
                            ArtistAlbumRow(
                                items = details.albums,
                                imageLoader = imageLoader,
                                onOpenAlbum = onOpenAlbum
                            )
                        }
                    }

                    // Singles Carousel
                    if (details.singles.isNotEmpty()) {
                        item(key = "artist_singles_header") {
                            SectionTitleRow(title = "Singles", subtitle = "${details.singles.size}")
                        }
                        item(key = "artist_singles_row") {
                            ArtistAlbumRow(
                                items = details.singles,
                                imageLoader = imageLoader,
                                onOpenAlbum = onOpenAlbum
                            )
                        }
                    }

                    // Similar Artists Carousel
                    if (details.similarArtists.isNotEmpty()) {
                        item(key = "artist_similar_header") {
                            SectionTitleRow(title = "Fans might also like", subtitle = "${details.similarArtists.size}")
                        }
                        item(key = "artist_similar_row") {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                items(details.similarArtists, key = { it.channelId }) { similar ->
                                    SimilarArtistCard(
                                        artist = similar,
                                        imageLoader = imageLoader,
                                        onClick = { onOpenSimilarArtist(similar.channelId, similar.name) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        optionsTrack?.let { selected ->
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            val isLikedSelected = likedTrackIds.contains(selected.id)
            ModalBottomSheet(
                onDismissRequest = { optionsTrack = null },
                sheetState = sheetState,
                containerColor = SameBeatColors.SheetSurface,
                contentColor = SameBeatColors.PrimaryText
            ) {
                ForceDarkDialogSystemBars()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SameBeatArtwork(
                            url = selected.thumbUrl,
                            contentDescription = selected.title,
                            imageLoader = imageLoader,
                            cornerRadius = 10.dp,
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = selected.title,
                                color = SameBeatColors.PrimaryText,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = selected.displayArtist(),
                                color = SameBeatColors.SecondaryText,
                                fontSize = 12.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    HorizontalDivider(color = SameBeatColors.BorderSubtle, thickness = 1.dp)
                    Spacer(modifier = Modifier.height(4.dp))
                    ArtistOptionActionRow(
                        icon = Icons.Rounded.PlayArrow,
                        label = "Play now",
                        accent = SameBeatColors.AuroraCyan,
                        onClick = {
                            optionsTrack = null
                            onPlayTrackNow(selected)
                        }
                    )
                    ArtistOptionActionRow(
                        icon = Icons.Rounded.QueuePlayNext,
                        label = "Play next",
                        accent = SameBeatColors.AuroraEmerald,
                        onClick = {
                            optionsTrack = null
                            onAddTrackToQueue(selected, true)
                        }
                    )
                    ArtistOptionActionRow(
                        icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                        label = "Add to queue",
                        accent = SameBeatColors.AuroraLavender,
                        onClick = {
                            optionsTrack = null
                            onAddTrackToQueue(selected, false)
                        }
                    )
                    ArtistOptionActionRow(
                        icon = if (isLikedSelected) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        label = if (isLikedSelected) "Remove from Liked Music" else "Like song",
                        accent = if (isLikedSelected) SameBeatColors.DangerCoral else SameBeatColors.PrimaryText,
                        onClick = {
                            optionsTrack = null
                            onToggleSongLike(selected)
                        }
                    )
                    if (onShareToChat != null) {
                        ArtistOptionActionRow(
                            icon = Icons.Rounded.ChatBubbleOutline,
                            label = "Share to chat",
                            accent = SameBeatColors.AuroraCyan,
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                optionsTrack = null
                                onShareToChat(selected)
                            }
                        )
                    }
                    if (onSaveToDevice != null) {
                        ArtistOptionActionRow(
                            icon = Icons.Rounded.SaveAlt,
                            label = "Save to device",
                            accent = SameBeatColors.AuroraEmerald,
                            onClick = {
                                optionsTrack = null
                                onSaveToDevice(selected)
                            }
                        )
                    }
                    ArtistOptionActionRow(
                        icon = Icons.Rounded.Share,
                        label = "Share song link",
                        accent = SameBeatColors.SecondaryText,
                        onClick = {
                            optionsTrack = null
                            val url = "https://music.youtube.com/watch?v=${selected.id}"
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, "${selected.title} — ${selected.displayArtist()}\n$url")
                            }
                            runCatching { context.startActivity(Intent.createChooser(intent, "Share song")) }
                        }
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }
        }
    }
}

@Composable
private fun ArtistOptionActionRow(
    icon: ImageVector,
    label: String,
    accent: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(21.dp)
        )
        Text(
            text = label,
            color = SameBeatColors.PrimaryText,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun SectionTitleRow(title: String, subtitle: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            color = SameBeatColors.PrimaryText,
            fontSize = 16.5.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
        if (subtitle.isNotBlank()) {
            Text(
                text = subtitle,
                color = SameBeatColors.SecondaryText,
                fontSize = 12.sp,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun ArtistAlbumRow(
    items: List<ArtistAlbumItem>,
    imageLoader: ImageLoader,
    onOpenAlbum: (PlaylistSummary) -> Unit
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(items, key = { it.browseId }) { album ->
            Column(
                modifier = Modifier
                    .width(136.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(SameBeatColors.SurfaceCard)
                    .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(16.dp))
                    .clickable {
                        onOpenAlbum(
                            PlaylistSummary(
                                id = album.browseId,
                                title = album.title,
                                trackCount = 0,
                                thumbUrl = album.thumbUrl
                            )
                        )
                    }
                    .padding(8.dp)
            ) {
                SameBeatArtwork(
                    url = album.thumbUrl,
                    contentDescription = album.title,
                    imageLoader = imageLoader,
                    cornerRadius = 12.dp,
                    modifier = Modifier.size(120.dp)
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = album.title,
                    color = SameBeatColors.PrimaryText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (album.subtitle.isNotBlank()) {
                    Text(
                        text = album.subtitle,
                        color = SameBeatColors.SecondaryText,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun SimilarArtistCard(
    artist: SimilarArtistItem,
    imageLoader: ImageLoader,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .width(96.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(76.dp)
                .clip(CircleShape)
                .background(SameBeatColors.SurfaceCard)
                .border(1.dp, SameBeatColors.BorderSubtle, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (artist.thumbUrl.isNotBlank()) {
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(artist.thumbUrl)
                        .crossfade(true)
                        .build(),
                    imageLoader = imageLoader,
                    contentDescription = artist.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.Person,
                    contentDescription = null,
                    tint = SameBeatColors.AuroraCyan,
                    modifier = Modifier.size(30.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = artist.name,
            color = SameBeatColors.PrimaryText,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            textAlign = TextAlign.Center,
            overflow = TextOverflow.Ellipsis
        )
        if (artist.subscriberText.isNotBlank()) {
            Text(
                text = artist.subscriberText,
                color = SameBeatColors.SecondaryText,
                fontSize = 10.5.sp,
                maxLines = 1,
                textAlign = TextAlign.Center,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
