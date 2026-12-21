package com.listen.samebeat.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AllInclusive
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Mood
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.ImageLoader
import com.listen.samebeat.data.model.ChatMessage
import com.listen.samebeat.data.model.PlaybackMode
import com.listen.samebeat.data.model.PlaylistSummary
import com.listen.samebeat.data.model.RepeatMode
import com.listen.samebeat.data.model.RoomState
import com.listen.samebeat.data.model.Track
import com.listen.samebeat.data.model.YtMusicStatus
import com.listen.samebeat.emoji.EmojiCategory
import com.listen.samebeat.emoji.EmojiTextUtils
import com.listen.samebeat.emoji.EmojiVisualTransformation
import com.listen.samebeat.ui.components.FloatingRoomBottomDock
import com.listen.samebeat.ui.components.InAppVideoPopupCard
import com.listen.samebeat.ui.components.MemberAvatar
import com.listen.samebeat.ui.components.PlaybackModeSegmentedSwitch
import com.listen.samebeat.ui.components.RoomTab
import com.listen.samebeat.ui.components.SameBeatArtwork
import com.listen.samebeat.ui.components.SpinningVinylPlayer
import com.listen.samebeat.ui.components.WaveformProgressScrubber
import com.listen.samebeat.ui.components.formatTimeMs
import com.listen.samebeat.ui.theme.SameBeatColors
import kotlinx.coroutines.delay

@Composable
fun ActiveRoomScreen(
    room: RoomState,
    currentUserUid: String,
    playbackMode: PlaybackMode,
    positionMs: Long,
    durationMs: Long,
    ytMusicStatus: YtMusicStatus,
    likedSongs: List<Track>,
    playlists: List<PlaylistSummary>,
    listenAgain: List<Track>,
    searchQuery: String,
    searchResults: List<Track>,
    isSearching: Boolean,
    recentEmojis: List<String>,
    emojiFontFamily: FontFamily,
    imageLoader: ImageLoader,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onShareInvite: (String) -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSelectPlaybackMode: (PlaybackMode) -> Unit,
    onSwitchToAudioOnlyFromPopup: () -> Unit,
    onToggleAutoplay: () -> Unit,
    onCycleRepeat: () -> Unit,
    onShuffleQueue: () -> Unit,
    onClearQueue: () -> Unit,
    onToggleTrackLike: (String) -> Unit,
    onPlayTrackNow: (Track) -> Unit,
    onAddTrackToQueue: (Track, Boolean) -> Unit,
    onRemoveTrackFromQueue: (String) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onConnectYouTubeMusic: () -> Unit,
    onSendChat: (String) -> Unit,
    onToggleReaction: (String, String) -> Unit,
    onRecordEmoji: (String) -> Unit
) {
    var selectedTab by remember { mutableStateOf(RoomTab.QUEUE) }
    var elapsedSec by remember(room.createdAtMs) {
        mutableLongStateOf(((System.currentTimeMillis() - room.createdAtMs) / 1000L).coerceAtLeast(0L))
    }
    var showInAppPopupPreview by remember(playbackMode) {
        mutableStateOf(playbackMode == PlaybackMode.VIDEO_POPUP)
    }

    LaunchedEffect(room.createdAtMs) {
        while (true) {
            elapsedSec = ((System.currentTimeMillis() - room.createdAtMs) / 1000L).coerceAtLeast(0L)
            delay(1_000L)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(SameBeatColors.Background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Room Top Bar matching Screen 2 & Screen 3
            RoomTopBar(
                room = room,
                elapsedSec = elapsedSec,
                onBack = onBack,
                onShareInvite = { onShareInvite(room.code) },
                onOpenSettings = onOpenSettings
            )

            Box(modifier = Modifier.weight(1f)) {
                when (selectedTab) {
                    RoomTab.QUEUE -> QueueTabContent(
                        room = room,
                        playbackMode = playbackMode,
                        positionMs = positionMs,
                        durationMs = durationMs,
                        imageLoader = imageLoader,
                        onTogglePlayPause = onTogglePlayPause,
                        onSeek = onSeek,
                        onSkipNext = onSkipNext,
                        onSkipPrevious = onSkipPrevious,
                        onSelectPlaybackMode = { mode ->
                            onSelectPlaybackMode(mode)
                            showInAppPopupPreview = (mode == PlaybackMode.VIDEO_POPUP)
                        },
                        onToggleAutoplay = onToggleAutoplay,
                        onCycleRepeat = onCycleRepeat,
                        onShuffleQueue = onShuffleQueue,
                        onClearQueue = onClearQueue,
                        onToggleTrackLike = onToggleTrackLike,
                        onPlayTrackNow = onPlayTrackNow,
                        onAddTrackToQueue = onAddTrackToQueue,
                        onRemoveTrackFromQueue = onRemoveTrackFromQueue
                    )

                    RoomTab.DISCOVER -> DiscoverTabContent(
                        ytMusicStatus = ytMusicStatus,
                        likedSongs = likedSongs,
                        playlists = playlists,
                        listenAgain = listenAgain,
                        searchQuery = searchQuery,
                        searchResults = searchResults,
                        isSearching = isSearching,
                        imageLoader = imageLoader,
                        onSearchQueryChange = onSearchQueryChange,
                        onConnectYouTubeMusic = onConnectYouTubeMusic,
                        onPlayTrackNow = onPlayTrackNow,
                        onAddTrackToQueue = onAddTrackToQueue
                    )

                    RoomTab.CHAT -> ChatTabContent(
                        messages = room.chatMessages,
                        currentUserUid = currentUserUid,
                        recentEmojis = recentEmojis,
                        emojiFontFamily = emojiFontFamily,
                        imageLoader = imageLoader,
                        onSend = onSendChat,
                        onToggleReaction = onToggleReaction,
                        onRecordEmoji = onRecordEmoji
                    )
                }

                // In-app Video Pop-up preview in top-right when viewing Chat or Discover in Video Pop-up mode (Screen 3)
                val currentTrack = room.currentTrack
                if (selectedTab != RoomTab.QUEUE &&
                    playbackMode == PlaybackMode.VIDEO_POPUP &&
                    showInAppPopupPreview &&
                    currentTrack != null
                ) {
                    InAppVideoPopupCard(
                        track = currentTrack,
                        imageLoader = imageLoader,
                        onSwitchToAudioOnly = {
                            showInAppPopupPreview = false
                            onSwitchToAudioOnlyFromPopup()
                        },
                        onClose = { showInAppPopupPreview = false },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 8.dp, end = 14.dp)
                    )
                }

                // Floating 3-tab bottom dock (hidden only while typing in Chat? Kept compact above composer in Queue/Discover, docked smoothly)
                if (selectedTab != RoomTab.CHAT) {
                    FloatingRoomBottomDock(
                        selectedTab = selectedTab,
                        onSelectTab = { selectedTab = it },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 14.dp)
                    )
                }
            }

            // In Chat tab, place a slim bottom switcher cleanly below the composer so IME never overlaps it
            if (selectedTab == RoomTab.CHAT) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    FloatingRoomBottomDock(
                        selectedTab = selectedTab,
                        onSelectTab = { selectedTab = it }
                    )
                }
            }
        }
    }
}

@Composable
private fun RoomTopBar(
    room: RoomState,
    elapsedSec: Long,
    onBack: () -> Unit,
    onShareInvite: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "Back",
                tint = SameBeatColors.PrimaryText
            )
        }

        // Amber-bordered room code pill (tap to share invite link)
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(SameBeatColors.SurfaceCard)
                .border(1.dp, SameBeatColors.AmberBorder, RoundedCornerShape(10.dp))
                .clickable(onClick = onShareInvite)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                text = room.code,
                color = SameBeatColors.AmberGold,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false
            )
            Icon(
                imageVector = Icons.Rounded.Share,
                contentDescription = "Share room code",
                tint = SameBeatColors.AmberGold.copy(alpha = 0.8f),
                modifier = Modifier.size(13.dp)
            )
        }

        Spacer(modifier = Modifier.width(10.dp))

        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (room.isPlaying) SameBeatColors.SunsetCoral else SameBeatColors.OnlineGreen)
                )
                Spacer(modifier = Modifier.width(5.dp))
                val listenerCount = room.members.size.coerceAtLeast(1)
                Text(
                    text = "$listenerCount listening • ${formatElapsed(elapsedSec)}",
                    color = SameBeatColors.SecondaryText,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = room.title,
                color = SameBeatColors.PrimaryText,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        IconButton(onClick = onOpenSettings, modifier = Modifier.size(36.dp)) {
            Icon(
                imageVector = Icons.Rounded.Settings,
                contentDescription = "Room Settings",
                tint = SameBeatColors.PrimaryText
            )
        }
    }
}

@Composable
private fun QueueTabContent(
    room: RoomState,
    playbackMode: PlaybackMode,
    positionMs: Long,
    durationMs: Long,
    imageLoader: ImageLoader,
    onTogglePlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSelectPlaybackMode: (PlaybackMode) -> Unit,
    onToggleAutoplay: () -> Unit,
    onCycleRepeat: () -> Unit,
    onShuffleQueue: () -> Unit,
    onClearQueue: () -> Unit,
    onToggleTrackLike: (String) -> Unit,
    onPlayTrackNow: (Track) -> Unit,
    onAddTrackToQueue: (Track, Boolean) -> Unit,
    onRemoveTrackFromQueue: (String) -> Unit
) {
    val track = room.currentTrack

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 4.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Spinning Vinyl Player Card
        item {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                SpinningVinylPlayer(
                    track = track,
                    isPlaying = room.isPlaying,
                    imageLoader = imageLoader,
                    onTogglePlayPause = onTogglePlayPause,
                    size = 212.dp
                )

                Spacer(modifier = Modifier.height(10.dp))

                WaveformProgressScrubber(
                    trackId = track?.id ?: "idle",
                    positionMs = positionMs,
                    durationMs = durationMs.takeIf { it > 0L } ?: (track?.durationMs ?: 210_000L),
                    onSeek = onSeek
                )

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = track?.title ?: "No track playing",
                    color = SameBeatColors.PrimaryText,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = track?.artist ?: "Pick a song in Discover",
                    color = SameBeatColors.SecondaryText,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(modifier = Modifier.height(12.dp))

                // Compact transport row (Prev / Play-Pause / Next)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(22.dp)
                ) {
                    IconButton(onClick = onSkipPrevious) {
                        Icon(
                            imageVector = Icons.Rounded.SkipPrevious,
                            contentDescription = "Previous",
                            tint = SameBeatColors.PrimaryText,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(54.dp)
                            .clip(CircleShape)
                            .background(SameBeatColors.AccentGradient)
                            .clickable(onClick = onTogglePlayPause),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (room.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (room.isPlaying) "Pause" else "Play",
                            tint = SameBeatColors.Background,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                    IconButton(onClick = onSkipNext) {
                        Icon(
                            imageVector = Icons.Rounded.SkipNext,
                            contentDescription = "Next",
                            tint = SameBeatColors.PrimaryText,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Prominent Segmented Switch ("Video Pop-up" | "Audio-Only")
                PlaybackModeSegmentedSwitch(
                    mode = playbackMode,
                    onSelect = onSelectPlaybackMode
                )
            }
        }

        // Queue Controls Strip (Autoplay, Repeat, Shuffle, Clear)
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(SameBeatColors.SurfaceCard)
                    .border(1.dp, SameBeatColors.SubtleBorder, RoundedCornerShape(16.dp))
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                ControlChip(
                    icon = Icons.Rounded.AllInclusive,
                    label = "Autoplay",
                    active = room.autoplay,
                    onClick = onToggleAutoplay
                )
                ControlChip(
                    icon = if (room.repeatMode == RepeatMode.TRACK) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                    label = when (room.repeatMode) {
                        RepeatMode.OFF -> "Repeat"
                        RepeatMode.QUEUE -> "Queue"
                        RepeatMode.TRACK -> "Track"
                    },
                    active = room.repeatMode != RepeatMode.OFF,
                    onClick = onCycleRepeat
                )
                ControlChip(
                    icon = Icons.Rounded.Shuffle,
                    label = "Shuffle",
                    active = false,
                    onClick = onShuffleQueue
                )
                ControlChip(
                    icon = Icons.Rounded.DeleteSweep,
                    label = "Clear",
                    active = false,
                    onClick = onClearQueue
                )
            }
        }

        // "Up Next" Header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Up Next",
                    color = SameBeatColors.PrimaryText,
                    fontSize = 17.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
                Text(
                    text = "${room.queue.size} tracks",
                    color = SameBeatColors.SecondaryText,
                    fontSize = 12.5.sp,
                    maxLines = 1
                )
            }
        }

        if (room.queue.isEmpty()) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(SameBeatColors.SurfaceCard)
                        .padding(20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Queue is empty — switch to Discover to add tracks.",
                        color = SameBeatColors.SecondaryText,
                        fontSize = 13.5.sp
                    )
                }
            }
        } else {
            items(room.queue, key = { it.id }) { itemTrack ->
                QueueTrackRow(
                    track = itemTrack,
                    imageLoader = imageLoader,
                    onClick = { onPlayTrackNow(itemTrack) },
                    onToggleLike = { onToggleTrackLike(itemTrack.id) },
                    onPlayNext = { onAddTrackToQueue(itemTrack, true) },
                    onRemove = { onRemoveTrackFromQueue(itemTrack.id) }
                )
            }
        }
    }
}

@Composable
private fun ControlChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (active) SameBeatColors.AmberGold else SameBeatColors.SecondaryText,
            modifier = Modifier.size(19.dp)
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            color = if (active) SameBeatColors.AmberGold else SameBeatColors.SecondaryText,
            fontSize = 10.5.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun QueueTrackRow(
    track: Track,
    imageLoader: ImageLoader,
    onClick: () -> Unit,
    onToggleLike: () -> Unit,
    onPlayNext: () -> Unit,
    onRemove: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(SameBeatColors.SurfaceCard)
            .border(1.dp, SameBeatColors.SubtleBorder, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SameBeatArtwork(
            url = track.thumbUrl,
            contentDescription = track.title,
            imageLoader = imageLoader,
            cornerRadius = 11.dp,
            modifier = Modifier.size(48.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                color = SameBeatColors.PrimaryText,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${formatTimeMs(track.durationMs)} • ${track.artist}",
                color = SameBeatColors.SecondaryText,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        // Like / Vote button
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .clickable(onClick = onToggleLike)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.ThumbUp,
                contentDescription = "Vote track",
                tint = if (track.likedByMe) SameBeatColors.AmberGold else SameBeatColors.SecondaryText,
                modifier = Modifier.size(17.dp)
            )
            if (track.likesCount > 0) {
                Text(
                    text = "${track.likesCount}",
                    color = if (track.likedByMe) SameBeatColors.AmberGold else SameBeatColors.SecondaryText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1
                )
            }
        }

        Box {
            IconButton(
                onClick = { menuExpanded = true },
                modifier = Modifier.size(30.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = "More options",
                    tint = SameBeatColors.SecondaryText,
                    modifier = Modifier.size(19.dp)
                )
            }
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
                modifier = Modifier.background(SameBeatColors.ElevatedSurface)
            ) {
                DropdownMenuItem(
                    text = { Text("Play now", color = SameBeatColors.PrimaryText) },
                    onClick = {
                        menuExpanded = false
                        onClick()
                    }
                )
                DropdownMenuItem(
                    text = { Text("Play next", color = SameBeatColors.PrimaryText) },
                    onClick = {
                        menuExpanded = false
                        onPlayNext()
                    }
                )
                DropdownMenuItem(
                    text = { Text("Remove from queue", color = SameBeatColors.SunsetCoral) },
                    onClick = {
                        menuExpanded = false
                        onRemove()
                    }
                )
            }
        }
    }
}

@Composable
private fun DiscoverTabContent(
    ytMusicStatus: YtMusicStatus,
    likedSongs: List<Track>,
    playlists: List<PlaylistSummary>,
    listenAgain: List<Track>,
    searchQuery: String,
    searchResults: List<Track>,
    isSearching: Boolean,
    imageLoader: ImageLoader,
    onSearchQueryChange: (String) -> Unit,
    onConnectYouTubeMusic: () -> Unit,
    onPlayTrackNow: (Track) -> Unit,
    onAddTrackToQueue: (Track, Boolean) -> Unit
) {
    var showAllLiked by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Search Bar ("Search for a song...")
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(SameBeatColors.InputGlass)
                    .border(1.dp, SameBeatColors.SubtleBorder, RoundedCornerShape(999.dp))
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = "Search",
                    tint = SameBeatColors.SecondaryText,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Box(modifier = Modifier.weight(1f)) {
                    if (searchQuery.isEmpty()) {
                        Text(
                            text = "Search for a song...",
                            color = SameBeatColors.SecondaryText,
                            fontSize = 14.5.sp,
                            maxLines = 1
                        )
                    }
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = onSearchQueryChange,
                        singleLine = true,
                        textStyle = TextStyle(
                            color = SameBeatColors.PrimaryText,
                            fontSize = 14.5.sp
                        ),
                        cursorBrush = SolidColor(SameBeatColors.AmberGold),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (isSearching) {
                    CircularProgressIndicator(
                        color = SameBeatColors.AmberGold,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        // YouTube Music status banner when disconnected or expired
        if (ytMusicStatus != YtMusicStatus.CONNECTED) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(SameBeatColors.SurfaceCard)
                        .border(1.dp, SameBeatColors.AmberBorder, RoundedCornerShape(16.dp))
                        .clickable(onClick = onConnectYouTubeMusic)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (ytMusicStatus == YtMusicStatus.EXPIRED) {
                                "YouTube Music session expired"
                            } else {
                                "Connect YouTube Music"
                            },
                            color = SameBeatColors.PrimaryText,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            maxLines = 1
                        )
                        Text(
                            text = "Sync your real Liked songs, playlists & Listen again",
                            color = SameBeatColors.SecondaryText,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (ytMusicStatus == YtMusicStatus.EXPIRED) "Reconnect" else "Connect",
                        color = SameBeatColors.AmberGold,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        maxLines = 1
                    )
                }
            }
        }

        // Search Results
        if (searchQuery.isNotBlank()) {
            item {
                Text(
                    text = "Search Results",
                    color = SameBeatColors.PrimaryText,
                    fontSize = 16.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            items(searchResults, key = { "sr_${it.id}" }) { track ->
                DiscoverTrackListRow(
                    track = track,
                    imageLoader = imageLoader,
                    onPlay = { onPlayTrackNow(track) },
                    onAdd = { onAddTrackToQueue(track, false) }
                )
            }
        } else {
            // Liked Songs Section with "See all"
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Liked songs",
                        color = SameBeatColors.PrimaryText,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                    Text(
                        text = if (showAllLiked) "Show less" else "See all",
                        color = SameBeatColors.AmberGold,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        modifier = Modifier.clickable { showAllLiked = !showAllLiked }
                    )
                }
            }

            if (showAllLiked) {
                items(likedSongs, key = { "lk_full_${it.id}" }) { track ->
                    DiscoverTrackListRow(
                        track = track,
                        imageLoader = imageLoader,
                        onPlay = { onPlayTrackNow(track) },
                        onAdd = { onAddTrackToQueue(track, false) }
                    )
                }
            } else {
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(likedSongs, key = { "lk_${it.id}" }) { track ->
                            Column(
                                modifier = Modifier
                                    .width(126.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(SameBeatColors.SurfaceCard)
                                    .clickable { onAddTrackToQueue(track, false) }
                                    .padding(8.dp)
                            ) {
                                SameBeatArtwork(
                                    url = track.thumbUrl,
                                    contentDescription = track.title,
                                    imageLoader = imageLoader,
                                    cornerRadius = 12.dp,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(1f)
                                )
                                Spacer(modifier = Modifier.height(7.dp))
                                Text(
                                    text = track.title,
                                    color = SameBeatColors.PrimaryText,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = track.artist,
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

            // "Your Playlists" Section
            item {
                Text(
                    text = "Your Playlists",
                    color = SameBeatColors.PrimaryText,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(playlists, key = { it.id }) { pl ->
                        Row(
                            modifier = Modifier
                                .width(204.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(SameBeatColors.SurfaceCard)
                                .border(1.dp, SameBeatColors.SubtleBorder, RoundedCornerShape(16.dp))
                                .clickable {
                                    pl.tracks.firstOrNull()?.let { onPlayTrackNow(it) }
                                    pl.tracks.drop(1).forEach { onAddTrackToQueue(it, false) }
                                }
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SameBeatArtwork(
                                url = pl.thumbUrl,
                                contentDescription = pl.title,
                                imageLoader = imageLoader,
                                cornerRadius = 10.dp,
                                modifier = Modifier.size(52.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = pl.title,
                                    color = SameBeatColors.PrimaryText,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${pl.trackCount} songs",
                                    color = SameBeatColors.SecondaryText,
                                    fontSize = 12.sp,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            // 3-Column "Listen again" Grid
            item {
                Text(
                    text = "Listen again",
                    color = SameBeatColors.PrimaryText,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
            item {
                val rows = listenAgain.chunked(3)
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    rows.forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            rowItems.forEach { track ->
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(SameBeatColors.SurfaceCard)
                                        .clickable { onPlayTrackNow(track) }
                                        .padding(6.dp)
                                ) {
                                    SameBeatArtwork(
                                        url = track.thumbUrl,
                                        contentDescription = track.title,
                                        imageLoader = imageLoader,
                                        cornerRadius = 10.dp,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .aspectRatio(1f)
                                    )
                                    Spacer(modifier = Modifier.height(5.dp))
                                    Text(
                                        text = track.title,
                                        color = SameBeatColors.PrimaryText,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            repeat(3 - rowItems.size) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiscoverTrackListRow(
    track: Track,
    imageLoader: ImageLoader,
    onPlay: () -> Unit,
    onAdd: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(SameBeatColors.SurfaceCard)
            .clickable(onClick = onPlay)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SameBeatArtwork(
            url = track.thumbUrl,
            contentDescription = track.title,
            imageLoader = imageLoader,
            cornerRadius = 10.dp,
            modifier = Modifier.size(46.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                color = SameBeatColors.PrimaryText,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = track.artist,
                color = SameBeatColors.SecondaryText,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(onClick = onAdd, modifier = Modifier.size(34.dp)) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = "Add to queue",
                tint = SameBeatColors.AmberGold
            )
        }
    }
}

@Composable
private fun ChatTabContent(
    messages: List<ChatMessage>,
    currentUserUid: String,
    recentEmojis: List<String>,
    emojiFontFamily: FontFamily,
    imageLoader: ImageLoader,
    onSend: (String) -> Unit,
    onToggleReaction: (String, String) -> Unit,
    onRecordEmoji: (String) -> Unit
) {
    var messageInput by remember { mutableStateOf("") }
    var showEmojiDrawer by remember { mutableStateOf(false) }
    var selectedEmojiCategory by remember { mutableStateOf(EmojiCategory.SMILEYS) }
    var activeReactionTargetId by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    val emojiVisualTransformation = remember(emojiFontFamily) {
        EmojiVisualTransformation(emojiFontFamily)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(messages, key = { it.id }) { msg ->
                ChatMessageRow(
                    message = msg,
                    currentUserUid = currentUserUid,
                    showQuickReactBar = activeReactionTargetId == msg.id,
                    emojiFontFamily = emojiFontFamily,
                    imageLoader = imageLoader,
                    onToggleQuickReactBar = {
                        activeReactionTargetId = if (activeReactionTargetId == msg.id) null else msg.id
                    },
                    onReact = { emoji ->
                        onToggleReaction(msg.id, emoji)
                        activeReactionTargetId = null
                    }
                )
            }
        }

        // Composer Pill Bar matching Screen 3
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(SameBeatColors.InputGlass)
                .border(1.dp, SameBeatColors.SubtleBorder, RoundedCornerShape(999.dp))
                .padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.weight(1f)) {
                if (messageInput.isEmpty()) {
                    Text(
                        text = "Type a message...",
                        color = SameBeatColors.SecondaryText,
                        fontSize = 14.5.sp,
                        maxLines = 1
                    )
                }
                BasicTextField(
                    value = messageInput,
                    onValueChange = { messageInput = it },
                    textStyle = TextStyle(
                        color = SameBeatColors.PrimaryText,
                        fontSize = 15.sp,
                        fontFamily = FontFamily.SansSerif
                    ),
                    visualTransformation = emojiVisualTransformation,
                    cursorBrush = SolidColor(SameBeatColors.AmberGold),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(
                        onSend = {
                            if (messageInput.isNotBlank()) {
                                onSend(messageInput)
                                messageInput = ""
                            }
                        }
                    ),
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            IconButton(
                onClick = {
                    if (messageInput.isNotBlank()) {
                        onSend(messageInput)
                        messageInput = ""
                    }
                },
                modifier = Modifier.size(38.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Send,
                    contentDescription = "Send",
                    tint = if (messageInput.isNotBlank()) SameBeatColors.AmberGold else SameBeatColors.SecondaryText,
                    modifier = Modifier.size(20.dp)
                )
            }

            IconButton(
                onClick = { showEmojiDrawer = !showEmojiDrawer },
                modifier = Modifier.size(38.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Mood,
                    contentDescription = "WhatsApp Emoji Picker",
                    tint = if (showEmojiDrawer) SameBeatColors.AmberGold else SameBeatColors.SecondaryText,
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        // In-App WhatsApp Emoji Picker Drawer (Recent, Smileys, Hearts, Music)
        AnimatedVisibility(visible = showEmojiDrawer) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(228.dp)
                    .background(SameBeatColors.SurfaceCard)
                    .border(1.dp, SameBeatColors.SubtleBorder)
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        EmojiCategory.entries.forEach { cat ->
                            val selected = cat == selectedEmojiCategory
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(
                                        if (selected) SameBeatColors.AmberGold.copy(alpha = 0.22f)
                                        else Color.Transparent
                                    )
                                    .clickable { selectedEmojiCategory = cat }
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            ) {
                                Text(
                                    text = EmojiTextUtils.buildEmojiAnnotatedString(
                                        "${cat.icon} ${cat.label}",
                                        emojiFontFamily
                                    ),
                                    color = if (selected) SameBeatColors.AmberGold else SameBeatColors.SecondaryText,
                                    fontSize = 11.5.sp,
                                    fontFamily = FontFamily.SansSerif,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }

                    // Grapheme-cluster-safe Backspace (never slices mid-emoji)
                    IconButton(
                        onClick = {
                            messageInput = EmojiTextUtils.deleteLastGrapheme(messageInput)
                        },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Backspace,
                            contentDescription = "Delete emoji",
                            tint = SameBeatColors.SecondaryText,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                val emojisToShow = if (selectedEmojiCategory == EmojiCategory.RECENT) {
                    recentEmojis.ifEmpty { EmojiTextUtils.quickReactions }
                } else {
                    selectedEmojiCategory.emojis
                }

                LazyVerticalGrid(
                    columns = GridCells.Fixed(8),
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(emojisToShow) { emoji ->
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    messageInput += emoji
                                    onRecordEmoji(emoji)
                                }
                                .padding(vertical = 4.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = emoji,
                                fontSize = 23.sp,
                                fontFamily = emojiFontFamily
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatMessageRow(
    message: ChatMessage,
    currentUserUid: String,
    showQuickReactBar: Boolean,
    emojiFontFamily: FontFamily,
    imageLoader: ImageLoader,
    onToggleQuickReactBar: () -> Unit,
    onReact: (String) -> Unit
) {
    val isJumboEmoji = remember(message.text) { EmojiTextUtils.isJumboEmojiMessage(message.text) }
    val styledMessage = remember(message.text, emojiFontFamily) {
        EmojiTextUtils.buildEmojiAnnotatedString(message.text, emojiFontFamily)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggleQuickReactBar),
        verticalAlignment = Alignment.Top
    ) {
        MemberAvatar(
            name = message.senderName,
            avatarUrl = message.senderAvatar,
            imageLoader = imageLoader,
            size = 34.dp,
            borderColor = SameBeatColors.Background
        )
        Spacer(modifier = Modifier.width(10.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = message.senderName,
                color = SameBeatColors.SecondaryText,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(3.dp))

            if (isJumboEmoji) {
                Text(
                    text = message.text,
                    fontSize = 30.sp,
                    fontFamily = emojiFontFamily,
                    color = SameBeatColors.PrimaryText
                )
            } else {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 16.dp, bottomEnd = 16.dp, bottomStart = 16.dp))
                        .background(SameBeatColors.SurfaceCard)
                        .border(
                            1.dp,
                            if (message.senderUid == currentUserUid) SameBeatColors.AmberBorder else SameBeatColors.SubtleBorder,
                            RoundedCornerShape(topStart = 6.dp, topEnd = 16.dp, bottomEnd = 16.dp, bottomStart = 16.dp)
                        )
                        .padding(horizontal = 13.dp, vertical = 9.dp)
                ) {
                    Text(
                        text = styledMessage,
                        color = SameBeatColors.PrimaryText,
                        fontSize = 14.5.sp,
                        fontFamily = FontFamily.SansSerif
                    )
                }
            }

            // Existing reaction chips
            if (message.reactions.isNotEmpty()) {
                Spacer(modifier = Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    message.reactions.forEach { (emoji, uids) ->
                        val reactedByMe = uids.contains(currentUserUid)
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(
                                    if (reactedByMe) SameBeatColors.AmberGold.copy(alpha = 0.22f)
                                    else SameBeatColors.ElevatedSurface
                                )
                                .border(
                                    1.dp,
                                    if (reactedByMe) SameBeatColors.AmberGold else SameBeatColors.SubtleBorder,
                                    RoundedCornerShape(999.dp)
                                )
                                .clickable { onReact(emoji) }
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(text = emoji, fontSize = 13.sp, fontFamily = emojiFontFamily)
                            Text(
                                text = "${uids.size}",
                                color = SameBeatColors.PrimaryText,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            // Tap-to-react live emoji picker pill
            AnimatedVisibility(visible = showQuickReactBar) {
                Row(
                    modifier = Modifier
                        .padding(top = 6.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(SameBeatColors.ElevatedSurface)
                        .border(1.dp, SameBeatColors.AmberBorder, RoundedCornerShape(999.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    EmojiTextUtils.quickReactions.forEach { emoji ->
                        Text(
                            text = emoji,
                            fontSize = 20.sp,
                            fontFamily = emojiFontFamily,
                            modifier = Modifier.clickable { onReact(emoji) }
                        )
                    }
                }
            }
        }
    }
}

private fun formatElapsed(sec: Long): String {
    val h = sec / 3600L
    val m = (sec % 3600L) / 60L
    val s = sec % 60L
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}
