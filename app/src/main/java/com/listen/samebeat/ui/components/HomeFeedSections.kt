package com.listen.samebeat.ui.components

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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.listen.samebeat.data.model.HomeCardItem
import com.listen.samebeat.data.model.HomeCardKind
import com.listen.samebeat.data.model.HomeFeedSection
import com.listen.samebeat.data.model.HomeMoodChip
import com.listen.samebeat.data.model.PlaylistSummary
import com.listen.samebeat.data.model.Track
import com.listen.samebeat.ui.theme.LocalSameBeatTheme
import com.listen.samebeat.ui.theme.SameBeatColors
import com.listen.samebeat.ui.theme.sameBeatGlassPill

@Composable
fun HomeMoodChipsRow(
    chips: List<HomeMoodChip>,
    selectedParams: String?,
    onSelectChip: (HomeMoodChip) -> Unit
) {
    if (chips.isEmpty()) return
    val themeTokens = LocalSameBeatTheme.current
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(chips, key = { it.params }) { chip ->
            val isSelected = selectedParams == chip.params
            val shape = RoundedCornerShape(999.dp)
            Box(
                modifier = Modifier
                    .let { mod ->
                        if (themeTokens.isGlassStyle || themeTokens.isMinimalStyle) {
                            mod.sameBeatGlassPill(
                                shape = shape,
                                tokens = themeTokens,
                                active = isSelected
                            )
                        } else {
                            mod
                                .clip(shape)
                                .background(
                                    if (isSelected) SameBeatColors.AuroraCyan.copy(alpha = 0.18f)
                                    else SameBeatColors.SurfaceCard
                                )
                                .border(
                                    width = 1.dp,
                                    brush = if (isSelected) SameBeatColors.AuroraGradient
                                    else Brush.horizontalGradient(listOf(SameBeatColors.BorderSubtle, SameBeatColors.BorderSubtle)),
                                    shape = shape
                                )
                        }
                    }
                    .clickable { onSelectChip(chip) }
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = chip.title,
                    color = when {
                        isSelected && themeTokens.isMinimalStyle -> Color(0xFF080808)
                        isSelected && themeTokens.isGlassStyle -> Color.White
                        isSelected -> SameBeatColors.PrimaryText
                        themeTokens.isMinimalStyle -> Color(0xFFD0D0D0)
                        else -> SameBeatColors.SecondaryText
                    },
                    fontSize = 13.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
fun HomeFeedSkeletonLoader() {
    val transition = rememberInfiniteTransition(label = "home_skeleton")
    val alpha by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 0.65f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900),
            repeatMode = RepeatMode.Reverse
        ),
        label = "home_skeleton_alpha"
    )
    val shimmerColor = SameBeatColors.ElevatedSurface.copy(alpha = alpha)

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // Fake section title + horizontal card placeholders
        Box(
            modifier = Modifier
                .width(150.dp)
                .height(18.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(shimmerColor)
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            repeat(3) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(shimmerColor)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.8f)
                            .height(12.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(shimmerColor)
                    )
                }
            }
        }
        // Fake 4-row song shelf placeholder
        Box(
            modifier = Modifier
                .width(120.dp)
                .height(18.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(shimmerColor)
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            repeat(4) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(SameBeatColors.SurfaceCard)
                        .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(14.dp))
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(shimmerColor)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(
                            modifier = Modifier
                                .width(160.dp)
                                .height(12.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(shimmerColor)
                        )
                        Box(
                            modifier = Modifier
                                .width(100.dp)
                                .height(10.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(shimmerColor)
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeFeedSectionBlock(
    section: HomeFeedSection,
    imageLoader: ImageLoader,
    onPlayTrackNow: (Track) -> Unit,
    onPlayAllTracks: (List<Track>, String) -> Unit,
    onOpenTrackOptions: (Track) -> Unit,
    onOpenPlaylist: (PlaylistSummary) -> Unit,
    onOpenArtistChannel: (String, String) -> Unit,
    completedDownloadIds: Set<String> = emptySet(),
    downloadingIds: Set<String> = emptySet()
) {
    when (section) {
        is HomeFeedSection.SongRowsShelf -> {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        if (section.strapline.isNotBlank()) {
                            Text(
                                text = section.strapline.uppercase(),
                                color = SameBeatColors.SecondaryText,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = section.title,
                            color = SameBeatColors.PrimaryText,
                            fontSize = 17.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (section.tracks.size > 1) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(SameBeatColors.SurfaceCard)
                                .border(1.dp, SameBeatColors.CyanBorder, RoundedCornerShape(999.dp))
                                .clickable { onPlayAllTracks(section.tracks, section.title) }
                                .padding(horizontal = 12.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = "Play all",
                                tint = SameBeatColors.AuroraCyan,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                            Text(
                                text = "Play all",
                                color = SameBeatColors.PrimaryText,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }

                val pages = section.tracks.chunked(4)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(pages, key = { page -> page.firstOrNull()?.id ?: page.hashCode() }) { columnTracks ->
                        Column(
                            modifier = Modifier.width(292.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            columnTracks.forEach { track ->
                                HomeCompactTrackRow(
                                    track = track,
                                    imageLoader = imageLoader,
                                    onPlay = { onPlayTrackNow(track) },
                                    onOptions = { onOpenTrackOptions(track) },
                                    isDownloaded = track.id in completedDownloadIds,
                                    isDownloading = track.id in downloadingIds
                                )
                            }
                        }
                    }
                }
            }
        }

        is HomeFeedSection.SpeedDialGrid -> {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                HomeSectionTitle(title = section.title, strapline = section.strapline)
                val rows = section.items.take(9).chunked(3)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    rows.forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            rowItems.forEach { card ->
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .aspectRatio(1f)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(SameBeatColors.SurfaceCard)
                                        .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(14.dp))
                                        .combinedClickable(
                                            onClick = {
                                                handleHomeCardClick(
                                                    card = card,
                                                    onPlayTrackNow = onPlayTrackNow,
                                                    onOpenPlaylist = onOpenPlaylist,
                                                    onOpenArtistChannel = onOpenArtistChannel
                                                )
                                            },
                                            onLongClick = {
                                                if (card.kind == HomeCardKind.TRACK) {
                                                    onOpenTrackOptions(card.toTrack())
                                                }
                                            }
                                        )
                                ) {
                                    SameBeatArtwork(
                                        url = card.thumbUrl,
                                        contentDescription = card.title,
                                        imageLoader = imageLoader,
                                        cornerRadius = 14.dp,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                    if (card.kind == HomeCardKind.TRACK) {
                                        DownloadedTrackBadge(
                                            isCompleted = card.id in completedDownloadIds,
                                            isDownloading = card.id in downloadingIds,
                                            onArtwork = true,
                                            sizeDp = 13,
                                            modifier = Modifier
                                                .align(Alignment.TopStart)
                                                .padding(6.dp)
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .align(Alignment.BottomCenter)
                                            .background(
                                                Brush.verticalGradient(
                                                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.82f))
                                                )
                                            )
                                            .padding(horizontal = 7.dp, vertical = 6.dp)
                                    ) {
                                        Text(
                                            text = card.title,
                                            color = SameBeatColors.PrimaryText,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                            repeat((3 - rowItems.size).coerceAtLeast(0)) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }

        is HomeFeedSection.CardCarousel -> {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                HomeSectionTitle(title = section.title, strapline = section.strapline)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(section.cards, key = { "${it.kind}_${it.id}" }) { card ->
                        HomeCardTile(
                            card = card,
                            imageLoader = imageLoader,
                            onClick = {
                                handleHomeCardClick(
                                    card = card,
                                    onPlayTrackNow = onPlayTrackNow,
                                    onOpenPlaylist = onOpenPlaylist,
                                    onOpenArtistChannel = onOpenArtistChannel
                                )
                            },
                            onOptions = if (card.kind == HomeCardKind.TRACK) {
                                { onOpenTrackOptions(card.toTrack()) }
                            } else null,
                            isDownloaded = card.kind == HomeCardKind.TRACK && card.id in completedDownloadIds,
                            isDownloading = card.kind == HomeCardKind.TRACK && card.id in downloadingIds
                        )
                    }
                }
            }
        }

        is HomeFeedSection.ArtistSpotlightShelf -> {
            val context = LocalContext.current
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // Circular avatar + bold artist name + chevron header -> opens ArtistChannelScreen directly
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onOpenArtistChannel(section.artistChannelId, section.title) }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(SameBeatColors.SurfaceCard)
                            .border(1.dp, SameBeatColors.AuroraGradient, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        if (section.artistAvatarUrl.isNotBlank()) {
                            AsyncImage(
                                model = ImageRequest.Builder(context)
                                    .data(section.artistAvatarUrl)
                                    .crossfade(true)
                                    .build(),
                                imageLoader = imageLoader,
                                contentDescription = section.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Person,
                                contentDescription = null,
                                tint = SameBeatColors.AuroraCyan,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        if (section.strapline.isNotBlank()) {
                            Text(
                                text = section.strapline.uppercase(),
                                color = SameBeatColors.SecondaryText,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = section.title,
                            color = SameBeatColors.PrimaryText,
                            fontSize = 17.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = "Open artist channel",
                        tint = SameBeatColors.AuroraCyan,
                        modifier = Modifier.size(22.dp)
                    )
                }

                if (section.tracks.isNotEmpty()) {
                    val pages = section.tracks.chunked(4)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(pages, key = { page -> page.firstOrNull()?.id ?: page.hashCode() }) { columnTracks ->
                            Column(
                                modifier = Modifier.width(292.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                columnTracks.forEach { track ->
                                    HomeCompactTrackRow(
                                        track = track,
                                        imageLoader = imageLoader,
                                        onPlay = { onPlayTrackNow(track) },
                                        onOptions = { onOpenTrackOptions(track) },
                                        isDownloaded = track.id in completedDownloadIds,
                                        isDownloading = track.id in downloadingIds
                                    )
                                }
                            }
                        }
                    }
                } else if (section.cards.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(section.cards, key = { "${it.kind}_${it.id}" }) { card ->
                            HomeCardTile(
                                card = card,
                                imageLoader = imageLoader,
                                onClick = {
                                    handleHomeCardClick(
                                        card = card,
                                        onPlayTrackNow = onPlayTrackNow,
                                        onOpenPlaylist = onOpenPlaylist,
                                        onOpenArtistChannel = onOpenArtistChannel
                                    )
                                },
                                onOptions = if (card.kind == HomeCardKind.TRACK) {
                                    { onOpenTrackOptions(card.toTrack()) }
                                } else null,
                                isDownloaded = card.kind == HomeCardKind.TRACK && card.id in completedDownloadIds,
                                isDownloading = card.kind == HomeCardKind.TRACK && card.id in downloadingIds
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeSectionTitle(title: String, strapline: String) {
    Column {
        if (strapline.isNotBlank()) {
            Text(
                text = strapline.uppercase(),
                color = SameBeatColors.SecondaryText,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = title,
            color = SameBeatColors.PrimaryText,
            fontSize = 17.5.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HomeCompactTrackRow(
    track: Track,
    imageLoader: ImageLoader,
    onPlay: () -> Unit,
    onOptions: () -> Unit,
    isDownloaded: Boolean = false,
    isDownloading: Boolean = false
) {
    val isMinimal = LocalSameBeatTheme.current.isMinimalStyle
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .let { mod ->
                if (isMinimal) {
                    mod.clip(RoundedCornerShape(8.dp))
                } else {
                    mod
                        .clip(RoundedCornerShape(14.dp))
                        .background(SameBeatColors.SurfaceCard)
                        .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(14.dp))
                }
            }
            .combinedClickable(
                onClick = onPlay,
                onLongClick = onOptions
            )
            .padding(horizontal = if (isMinimal) 2.dp else 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SameBeatArtwork(
            url = track.thumbUrl,
            contentDescription = track.title,
            imageLoader = imageLoader,
            cornerRadius = if (isMinimal) 6.dp else 9.dp,
            modifier = Modifier.size(if (isMinimal) 48.dp else 44.dp)
        )
        Spacer(modifier = Modifier.width(if (isMinimal) 12.dp else 10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                color = SameBeatColors.PrimaryText,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                DownloadedTrackBadge(
                    isCompleted = isDownloaded,
                    isDownloading = isDownloading,
                    sizeDp = 12
                )
                Text(
                    text = track.artist.ifBlank { "Unknown Artist" },
                    color = SameBeatColors.SecondaryText,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        IconButton(onClick = onOptions, modifier = Modifier.size(30.dp)) {
            Icon(
                imageVector = Icons.Rounded.MoreVert,
                contentDescription = "Track options",
                tint = SameBeatColors.SecondaryText,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HomeCardTile(
    card: HomeCardItem,
    imageLoader: ImageLoader,
    onClick: () -> Unit,
    onOptions: (() -> Unit)?,
    isDownloaded: Boolean = false,
    isDownloading: Boolean = false
) {
    val isArtist = card.kind == HomeCardKind.ARTIST
    val isMinimal = LocalSameBeatTheme.current.isMinimalStyle
    Column(
        modifier = Modifier
            .width(if (isMinimal) 136.dp else 142.dp)
            .let { mod ->
                if (isMinimal) {
                    mod.clip(RoundedCornerShape(6.dp))
                } else {
                    mod
                        .clip(RoundedCornerShape(16.dp))
                        .background(SameBeatColors.SurfaceCard)
                        .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(16.dp))
                }
            }
            .combinedClickable(
                onClick = onClick,
                onLongClick = { onOptions?.invoke() }
            )
            .padding(if (isMinimal) 0.dp else 8.dp),
        horizontalAlignment = if (isArtist) Alignment.CenterHorizontally else Alignment.Start
    ) {
        Box(modifier = Modifier.size(if (isMinimal) 136.dp else 126.dp)) {
            SameBeatArtwork(
                url = card.thumbUrl,
                contentDescription = card.title,
                imageLoader = imageLoader,
                cornerRadius = if (isArtist) 68.dp else if (isMinimal) 6.dp else 12.dp,
                modifier = Modifier.fillMaxSize()
            )
            if (card.kind == HomeCardKind.TRACK) {
                DownloadedTrackBadge(
                    isCompleted = isDownloaded,
                    isDownloading = isDownloading,
                    onArtwork = true,
                    sizeDp = 13,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(5.dp)
                )
            }
            if (onOptions != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(5.dp)
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.62f))
                        .clickable(onClick = onOptions),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = "Options",
                        tint = SameBeatColors.PrimaryText,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = card.title,
            color = SameBeatColors.PrimaryText,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (card.subtitle.isNotBlank()) {
            Text(
                text = card.subtitle,
                color = SameBeatColors.SecondaryText,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun HomeCardItem.toTrack(): Track = Track(
    id = id,
    title = title,
    artist = subtitle.split("•").firstOrNull()?.trim().orEmpty().ifBlank { "Unknown Artist" },
    thumbUrl = thumbUrl,
    durationMs = durationMs,
    artistChannelId = artistChannelId
)

private fun handleHomeCardClick(
    card: HomeCardItem,
    onPlayTrackNow: (Track) -> Unit,
    onOpenPlaylist: (PlaylistSummary) -> Unit,
    onOpenArtistChannel: (String, String) -> Unit
) {
    when (card.kind) {
        HomeCardKind.TRACK -> onPlayTrackNow(card.toTrack())
        HomeCardKind.ARTIST -> onOpenArtistChannel(card.id, card.title)
        HomeCardKind.PLAYLIST_OR_ALBUM -> onOpenPlaylist(
            PlaylistSummary(
                id = card.id,
                title = card.title,
                trackCount = 0,
                thumbUrl = card.thumbUrl
            )
        )
    }
}
