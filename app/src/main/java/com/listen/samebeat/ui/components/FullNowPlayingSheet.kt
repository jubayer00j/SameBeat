package com.listen.samebeat.ui.components

import androidx.compose.animation.togetherWith

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AllInclusive
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Poll
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil3.ImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.listen.samebeat.data.model.RepeatMode
import com.listen.samebeat.data.model.Track
import com.listen.samebeat.playback.SleepTimerState
import com.listen.samebeat.ui.theme.LocalSameBeatTheme
import com.listen.samebeat.ui.theme.SameBeatColors
import com.listen.samebeat.ui.theme.sameBeatAppBackdrop
import com.listen.samebeat.ui.theme.sameBeatCardSurface
import com.listen.samebeat.ui.theme.sameBeatGlassPopupSurface
import kotlinx.coroutines.launch

/**
 * Full-screen Midnight Aurora Now Playing view expanded from the persistent Mini-Player.
 * Features blurred artwork card, CyanLineScrubber tooltip, Lyrics, Sleep Timer,
 * drag-to-reorder Up Next queue, and a prominent 1-tap "Listen Together" / "Live: SB-XXXXX" pill.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FullNowPlayingScreen(
    currentTrack: Track?,
    queue: List<Track>,
    repeatMode: RepeatMode,
    autoplay: Boolean,
    activeRoomCode: String?,
    positionMs: Long,
    durationMs: Long,
    isActuallyPlaying: Boolean,
    isBuffering: Boolean,
    sleepTimerState: SleepTimerState,
    imageLoader: ImageLoader,
    onCollapse: () -> Unit,
    onListenTogetherOrOpenRoom: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onSkipPrevious: () -> Unit,
    onSkipNext: () -> Unit,
    onOpenDiscover: () -> Unit,
    onOpenLyrics: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    onToggleAutoplay: () -> Unit,
    onCycleRepeat: () -> Unit,
    onShuffleQueue: () -> Unit,
    onClearQueue: () -> Unit,
    onMoveTrackInQueue: (Int, Int) -> Unit,
    onPlayTrackNow: (Track) -> Unit,
    onAddTrackToQueue: (Track, Boolean) -> Unit,
    onRemoveTrackFromQueue: (Int) -> Unit,
    onAddToPlaylist: (Track) -> Unit = {},
    onDownloadTrack: (Track) -> Unit = {},
    onRemoveDownload: (Track) -> Unit = {},
    likedTrackIds: Set<String> = emptySet(),
    onToggleSongLike: (Track) -> Unit = {},
    onOpenArtist: (Track) -> Unit = {},
    onOpenEqualizer: () -> Unit = {},
    lyricsState: com.listen.samebeat.data.lyrics.LyricsUiState = com.listen.samebeat.data.lyrics.LyricsUiState.Idle,
    isLyricsRomanized: Boolean = false,
    karaokeSweepEnabled: Boolean = true,
    onRequestLyricsPreload: () -> Unit = {},
    completedDownloadIds: Set<String> = emptySet(),
    downloadingIds: Set<String> = emptySet(),
    onShareToChat: ((Track) -> Unit)? = null,
    onSaveToDevice: ((Track) -> Unit)? = null
) {
    val listState = rememberLazyListState()
    val haptics = LocalHapticFeedback.current
    var localEntries by remember { mutableStateOf(QueueDragMath.assignStableKeys(queue)) }
    var draggingKey by remember { mutableStateOf<String?>(null) }
    var initialDragIndex by remember { mutableStateOf<Int?>(null) }
    var currentDragIndex by remember { mutableStateOf<Int?>(null) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    var itemHeightPx by remember { mutableFloatStateOf(0f) }

    LyricsAutoPreloadEffect(
        trackId = currentTrack?.id,
        lyricsState = lyricsState,
        onRequestLyricsPreload = onRequestLyricsPreload
    )

    LaunchedEffect(queue, draggingKey) {
        if (draggingKey == null) {
            localEntries = QueueDragMath.assignStableKeys(queue)
        }
    }

    val themeTokens = com.listen.samebeat.ui.theme.LocalSameBeatTheme.current

    Box(
        modifier = Modifier
            .fillMaxSize()
            .sameBeatAppBackdrop(themeTokens)
    ) {
        LiquidGlassAlbumBackdrop(
            artworkUrl = currentTrack?.thumbUrl,
            imageLoader = imageLoader,
            scrimAlpha = 0.56f
        )
        MinimalProAlbumTintBackdrop(
            artworkUrl = currentTrack?.thumbUrl,
            imageLoader = imageLoader
        )
    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Top Header: Collapse | [NOW PLAYING (Minimal) or Listen Together pill] | [Track Menu]
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onCollapse, modifier = Modifier.size(38.dp)) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "Minimize player",
                    tint = SameBeatColors.PrimaryText,
                    modifier = Modifier.size(28.dp)
                )
            }

            val inRoom = !activeRoomCode.isNullOrBlank()
            if (themeTokens.isMinimalStyle) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onListenTogetherOrOpenRoom)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (inRoom) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(themeTokens.accentSecondary)
                        )
                    }
                    Text(
                        text = if (inRoom) "LIVE • $activeRoomCode" else "NOW PLAYING",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.4.sp,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            } else {
                // Prominent 1-tap "Listen Together" or "Live: SB-XXXXX" Pill
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(
                            if (inRoom) SameBeatColors.AuroraEmerald.copy(alpha = 0.16f)
                            else Color(0x1E22D3EE)
                        )
                        .border(
                            width = 1.dp,
                            brush = if (inRoom) {
                                Brush.horizontalGradient(
                                    listOf(SameBeatColors.AuroraEmerald, SameBeatColors.AuroraCyan)
                                )
                            } else {
                                SameBeatColors.AuroraBorderGradient
                            },
                            shape = RoundedCornerShape(999.dp)
                        )
                        .clickable(onClick = onListenTogetherOrOpenRoom)
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    if (inRoom) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(SameBeatColors.AuroraEmerald)
                        )
                        Text(
                            text = "Live: $activeRoomCode",
                            color = SameBeatColors.PrimaryText,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Groups,
                            contentDescription = null,
                            tint = SameBeatColors.AuroraCyan,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Listen Together",
                            color = SameBeatColors.PrimaryText,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }

            NowPlayingOverflowMenuButton(
                currentTrack = currentTrack,
                isDownloaded = currentTrack != null && currentTrack.id in completedDownloadIds,
                isDownloading = currentTrack != null && currentTrack.id in downloadingIds,
                onOpenEqualizer = onOpenEqualizer,
                onAddToPlaylist = onAddToPlaylist,
                onDownloadTrack = onDownloadTrack,
                onRemoveDownload = onRemoveDownload,
                onShareToChat = onShareToChat,
                onSaveToDevice = onSaveToDevice
            )
        }

        androidx.compose.foundation.layout.BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            val isLandscapeTablet = SameBeatTabletLayout.useTwoColumnNowPlaying(
                widthDp = maxWidth.value,
                heightDp = maxHeight.value
            )
            val isPortraitTablet = SameBeatTabletLayout.isTablet(maxWidth.value) && !isLandscapeTablet

            val upNextQueueContent: androidx.compose.foundation.lazy.LazyListScope.() -> Unit = {
                item(key = "full_up_next_header") {
                    val headerShape = if (localEntries.isEmpty()) {
                        RoundedCornerShape(22.dp)
                    } else {
                        RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .sameBeatCardSurface(headerShape, themeTokens)
                            .padding(
                                start = 14.dp,
                                end = 14.dp,
                                top = 14.dp,
                                bottom = if (localEntries.isEmpty()) 14.dp else 10.dp
                            ),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Up Next",
                                color = SameBeatColors.PrimaryText,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                            Text(
                                text = if (localEntries.size > 1) "${localEntries.size} queued • hold ≡ to drag"
                                else "${localEntries.size} queued",
                                color = SameBeatColors.SecondaryText,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                softWrap = false
                            )
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(SameBeatColors.ElevatedSurface)
                                .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(14.dp))
                                .padding(horizontal = 4.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            NowPlayingControlChip(
                                icon = Icons.Rounded.AllInclusive,
                                label = "Autoplay",
                                active = autoplay,
                                onClick = onToggleAutoplay
                            )
                            NowPlayingControlChip(
                                icon = if (repeatMode == RepeatMode.TRACK) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                                label = when (repeatMode) {
                                    RepeatMode.OFF -> "Repeat"
                                    RepeatMode.QUEUE -> "Queue"
                                    RepeatMode.TRACK -> "Track"
                                },
                                active = repeatMode != RepeatMode.OFF,
                                onClick = onCycleRepeat
                            )
                            NowPlayingControlChip(
                                icon = Icons.Rounded.Shuffle,
                                label = "Shuffle",
                                active = false,
                                onClick = onShuffleQueue
                            )
                            NowPlayingControlChip(
                                icon = Icons.Rounded.DeleteSweep,
                                label = "Clear",
                                active = false,
                                onClick = onClearQueue
                            )
                        }

                        if (localEntries.isEmpty()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 18.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = "Queue is empty",
                                    color = SameBeatColors.PrimaryText,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Spacer(modifier = Modifier.height(3.dp))
                                Text(
                                    text = "Add songs from Home, Search, or Library",
                                    color = SameBeatColors.SecondaryText,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                }

                itemsIndexed(
                    items = localEntries,
                    key = { _, entry -> entry.stableKey }
                ) { index, entry ->
                    val isDragging = draggingKey == entry.stableKey
                    val isLast = index == localEntries.lastIndex
                    val rowShape = when {
                        isDragging -> RoundedCornerShape(16.dp)
                        isLast -> RoundedCornerShape(bottomStart = 22.dp, bottomEnd = 22.dp)
                        else -> RoundedCornerShape(0.dp)
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(if (!isDragging) Modifier.animateItem() else Modifier)
                            .zIndex(if (isDragging) 1f else 0f)
                            .graphicsLayer {
                                if (isDragging) {
                                    translationY = dragOffsetY
                                    scaleX = 1.02f
                                    scaleY = 1.02f
                                    shadowElevation = 14f
                                }
                            }
                            .onSizeChanged { size ->
                                if (size.height > 0) itemHeightPx = size.height.toFloat()
                            }
                            .clip(rowShape)
                            .background(if (isDragging) SameBeatColors.ElevatedSurface else SameBeatColors.SurfaceCard)
                            .border(
                                width = 1.dp,
                                color = if (isDragging) SameBeatColors.AuroraCyan else SameBeatColors.BorderSubtle,
                                shape = rowShape
                            )
                            .padding(horizontal = 12.dp, vertical = 2.dp)
                    ) {
                        SoloQueueRow(
                            track = entry.track,
                            index = index,
                            totalCount = localEntries.size,
                            isDragging = isDragging,
                            imageLoader = imageLoader,
                            dragHandleModifier = Modifier.pointerInput(entry.stableKey) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = {
                                        val startIdx = localEntries.indexOfFirst { it.stableKey == entry.stableKey }
                                        if (startIdx >= 0) {
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            draggingKey = entry.stableKey
                                            initialDragIndex = startIdx
                                            currentDragIndex = startIdx
                                            dragOffsetY = 0f
                                        }
                                    },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        if (draggingKey != entry.stableKey) return@detectDragGesturesAfterLongPress
                                        dragOffsetY += dragAmount.y
                                        val liveIdx = localEntries.indexOfFirst { it.stableKey == entry.stableKey }
                                        if (liveIdx >= 0) {
                                            val swapTarget = QueueDragMath.computeSwapTarget(
                                                currentIndex = liveIdx,
                                                dragOffsetPx = dragOffsetY,
                                                itemHeightPx = itemHeightPx,
                                                totalItems = localEntries.size
                                            )
                                            if (swapTarget != liveIdx) {
                                                val delta = swapTarget - liveIdx
                                                localEntries = QueueDragMath.moveItem(localEntries, liveIdx, swapTarget)
                                                currentDragIndex = swapTarget
                                                dragOffsetY -= delta * itemHeightPx
                                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            }
                                        }
                                    },
                                    onDragEnd = {
                                        val from = initialDragIndex
                                        val to = currentDragIndex
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        draggingKey = null
                                        initialDragIndex = null
                                        currentDragIndex = null
                                        dragOffsetY = 0f
                                        if (from != null && to != null && from != to) {
                                            onMoveTrackInQueue(from, to)
                                        }
                                    },
                                    onDragCancel = {
                                        draggingKey = null
                                        initialDragIndex = null
                                        currentDragIndex = null
                                        dragOffsetY = 0f
                                        localEntries = QueueDragMath.assignStableKeys(queue)
                                    }
                                )
                            },
                            onClick = { onPlayTrackNow(entry.track) },
                            onPlayNext = { onAddTrackToQueue(entry.track, true) },
                            onMoveUp = { onMoveTrackInQueue(index, index - 1) },
                            onMoveDown = { onMoveTrackInQueue(index, index + 1) },
                            onRemove = { onRemoveTrackFromQueue(index) },
                            isDownloaded = entry.track.id in completedDownloadIds,
                            isDownloading = entry.track.id in downloadingIds
                        )
                    }
                }
            }

            if (isLandscapeTablet) {
                val artworkSize = minOf(maxHeight * 0.56f, 260.dp)
                val artworkCorner = if (themeTokens.isMinimalStyle) 12.dp else 22.dp
                val isLiked = currentTrack != null && likedTrackIds.contains(currentTrack.id)
                val isDownloaded = currentTrack != null && currentTrack.id in completedDownloadIds
                val isDownloading = currentTrack != null && currentTrack.id in downloadingIds
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 24.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier
                            .weight(0.42f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        SameBeatArtwork(
                            url = currentTrack?.thumbUrl.orEmpty(),
                            contentDescription = currentTrack?.title ?: "Now Playing",
                            imageLoader = imageLoader,
                            cornerRadius = artworkCorner,
                            modifier = Modifier
                                .size(artworkSize)
                                .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(artworkCorner))
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = currentTrack?.title?.ifBlank { "Now Playing" } ?: "Nothing playing",
                            color = SameBeatColors.PrimaryText,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = currentTrack?.displayArtist() ?: "Pick a track to start listening",
                            color = SameBeatColors.SecondaryText,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            modifier = if (currentTrack != null) {
                                Modifier.clickable { onOpenArtist(currentTrack) }
                            } else {
                                Modifier
                            }
                        )
                        if (currentTrack != null) {
                            Spacer(modifier = Modifier.height(14.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                NowPlayingControlChip(
                                    icon = if (isLiked) androidx.compose.material.icons.Icons.Rounded.Favorite
                                    else androidx.compose.material.icons.Icons.Rounded.FavoriteBorder,
                                    label = if (isLiked) "Liked" else "Like",
                                    active = isLiked,
                                    onClick = { onToggleSongLike(currentTrack) }
                                )
                                NowPlayingControlChip(
                                    icon = androidx.compose.material.icons.Icons.Rounded.Lyrics,
                                    label = "Lyrics",
                                    active = false,
                                    onClick = onOpenLyrics
                                )
                                NowPlayingControlChip(
                                    icon = androidx.compose.material.icons.Icons.Rounded.Bedtime,
                                    label = "Timer",
                                    active = sleepTimerState.isActive,
                                    onClick = onOpenSleepTimer
                                )
                                NowPlayingControlChip(
                                    icon = if (isDownloaded) androidx.compose.material.icons.Icons.Rounded.CheckCircle
                                    else androidx.compose.material.icons.Icons.Rounded.Download,
                                    label = when {
                                        isDownloading -> "Saving"
                                        isDownloaded -> "Saved"
                                        else -> "Save"
                                    },
                                    active = isDownloaded || isDownloading,
                                    onClick = {
                                        if (isDownloaded) onRemoveDownload(currentTrack)
                                        else onDownloadTrack(currentTrack)
                                    }
                                )
                            }
                        }
                    }

                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .weight(0.58f)
                            .fillMaxHeight(),
                        contentPadding = PaddingValues(top = 4.dp, bottom = 28.dp),
                        verticalArrangement = Arrangement.spacedBy(0.dp)
                    ) {
                        item(key = "landscape_controls_card") {
                            LandscapeNowPlayingControlsCard(
                                positionMs = positionMs,
                                durationMs = durationMs.takeIf { it > 0L } ?: (currentTrack?.durationMs ?: 0L),
                                isPlaying = isActuallyPlaying,
                                isBuffering = isBuffering,
                                onTogglePlayPause = onTogglePlayPause,
                                onSeek = onSeek,
                                onSkipPrevious = onSkipPrevious,
                                onSkipNext = onSkipNext
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                        }

                        if (currentTrack != null) {
                            item(key = "full_lyrics_strip_card") {
                                ThreeLineLyricsStripCard(
                                    track = currentTrack,
                                    lyricsState = lyricsState,
                                    positionMs = positionMs,
                                    isPlaying = isActuallyPlaying,
                                    isBuffering = isBuffering,
                                    isRomanized = isLyricsRomanized,
                                    karaokeSweepEnabled = karaokeSweepEnabled,
                                    imageLoader = imageLoader,
                                    onOpenFullLyrics = onOpenLyrics
                                )
                                Spacer(modifier = Modifier.height(12.dp))
                            }
                        }

                        upNextQueueContent()
                    }
                }
            } else {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .let { mod ->
                                if (isPortraitTablet) {
                                    mod.widthIn(max = SameBeatTabletLayout.PORTRAIT_NOW_PLAYING_MAX_WIDTH_DP.dp)
                                } else {
                                    mod
                                }
                            },
                        contentPadding = PaddingValues(
                            start = 18.dp,
                            end = 18.dp,
                            top = 4.dp,
                            bottom = if (themeTokens.isMinimalStyle) 28.dp else 40.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(0.dp)
                    ) {
                        item(key = "full_now_playing_card") {
                            AuroraNowPlayingCard(
                                track = currentTrack,
                                isPlaying = isActuallyPlaying,
                                isBuffering = isBuffering,
                                positionMs = positionMs,
                                durationMs = durationMs,
                                imageLoader = imageLoader,
                                onTogglePlayPause = onTogglePlayPause,
                                onSeek = onSeek,
                                onSkipPrevious = onSkipPrevious,
                                onSkipNext = onSkipNext,
                                onOpenDiscover = onOpenDiscover,
                                onOpenLyrics = onOpenLyrics,
                                sleepTimerState = sleepTimerState,
                                onOpenSleepTimer = onOpenSleepTimer,
                                isLiked = currentTrack != null && likedTrackIds.contains(currentTrack.id),
                                onToggleLike = onToggleSongLike,
                                onArtistClick = onOpenArtist,
                                isDownloaded = currentTrack != null && currentTrack.id in completedDownloadIds,
                                isDownloading = currentTrack != null && currentTrack.id in downloadingIds,
                                onDownloadTrack = onDownloadTrack,
                                onRemoveDownload = onRemoveDownload
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                        }

                        if (currentTrack != null) {
                            item(key = "full_lyrics_strip_card") {
                                ThreeLineLyricsStripCard(
                                    track = currentTrack,
                                    lyricsState = lyricsState,
                                    positionMs = positionMs,
                                    isPlaying = isActuallyPlaying,
                                    isBuffering = isBuffering,
                                    isRomanized = isLyricsRomanized,
                                    karaokeSweepEnabled = karaokeSweepEnabled,
                                    imageLoader = imageLoader,
                                    onOpenFullLyrics = onOpenLyrics
                                )
                                Spacer(modifier = Modifier.height(12.dp))
                            }
                        }

                        upNextQueueContent()
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun LandscapeNowPlayingControlsCard(
    positionMs: Long,
    durationMs: Long,
    isPlaying: Boolean,
    isBuffering: Boolean,
    onTogglePlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onSkipPrevious: () -> Unit,
    onSkipNext: () -> Unit
) {
    val themeTokens = LocalSameBeatTheme.current
    val safeDuration = durationMs.coerceAtLeast(1L)
    var isDragging by remember { mutableStateOf(false) }
    var dragPositionMs by remember { mutableFloatStateOf(0f) }
    val shownPositionMs = if (isDragging) dragPositionMs.toLong() else positionMs.coerceIn(0L, safeDuration)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .sameBeatCardSurface(RoundedCornerShape(22.dp), themeTokens)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        androidx.compose.material3.Slider(
            value = (shownPositionMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f),
            onValueChange = { fraction ->
                isDragging = true
                dragPositionMs = fraction * safeDuration.toFloat()
            },
            onValueChangeFinished = {
                isDragging = false
                onSeek(dragPositionMs.toLong().coerceIn(0L, durationMs.coerceAtLeast(0L)))
            },
            colors = androidx.compose.material3.SliderDefaults.colors(
                thumbColor = if (themeTokens.isMinimalStyle) Color.White else SameBeatColors.AuroraCyan,
                activeTrackColor = if (themeTokens.isMinimalStyle) Color.White else SameBeatColors.AuroraCyan,
                inactiveTrackColor = SameBeatColors.BorderSubtle
            ),
            modifier = Modifier.fillMaxWidth()
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = formatCompactPlayerTime(shownPositionMs),
                color = SameBeatColors.SecondaryText,
                fontSize = 11.5.sp
            )
            Text(
                text = formatCompactPlayerTime(durationMs.coerceAtLeast(0L)),
                color = SameBeatColors.SecondaryText,
                fontSize = 11.5.sp
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(22.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onSkipPrevious, modifier = Modifier.size(44.dp)) {
                Icon(
                    imageVector = androidx.compose.material.icons.Icons.Rounded.SkipPrevious,
                    contentDescription = "Previous",
                    tint = SameBeatColors.PrimaryText,
                    modifier = Modifier.size(30.dp)
                )
            }
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(
                        if (themeTokens.isMinimalStyle) {
                            Brush.linearGradient(listOf(Color.White, Color.White))
                        } else {
                            Brush.horizontalGradient(
                                listOf(SameBeatColors.AuroraCyan, SameBeatColors.AuroraEmerald)
                            )
                        }
                    )
                    .clickable(onClick = onTogglePlayPause),
                contentAlignment = Alignment.Center
            ) {
                if (isBuffering) {
                    androidx.compose.material3.CircularProgressIndicator(
                        color = Color(0xFF080808),
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(24.dp)
                    )
                } else {
                    Icon(
                        imageVector = if (isPlaying) androidx.compose.material.icons.Icons.Rounded.Pause
                        else androidx.compose.material.icons.Icons.Rounded.PlayArrow,
                        contentDescription = if (isPlaying) "Pause" else "Play",
                        tint = Color(0xFF080808),
                        modifier = Modifier.size(30.dp)
                    )
                }
            }
            IconButton(onClick = onSkipNext, modifier = Modifier.size(44.dp)) {
                Icon(
                    imageVector = androidx.compose.material.icons.Icons.Rounded.SkipNext,
                    contentDescription = "Next",
                    tint = SameBeatColors.PrimaryText,
                    modifier = Modifier.size(30.dp)
                )
            }
        }
    }
}

private fun formatCompactPlayerTime(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return "%d:%02d".format(min, sec)
}

@Composable
private fun NowPlayingControlChip(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (active) SameBeatColors.AuroraCyan else SameBeatColors.SecondaryText,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            color = if (active) SameBeatColors.AuroraCyan else SameBeatColors.SecondaryText,
            fontSize = 10.5.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun SoloQueueRow(
    track: Track,
    index: Int,
    totalCount: Int,
    isDragging: Boolean,
    imageLoader: ImageLoader,
    dragHandleModifier: Modifier,
    onClick: () -> Unit,
    onPlayNext: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRemove: () -> Unit,
    isDownloaded: Boolean = false,
    isDownloading: Boolean = false
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = dragHandleModifier.size(width = 28.dp, height = 40.dp),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.DragHandle,
                contentDescription = "Long press and drag to reorder",
                tint = if (isDragging) SameBeatColors.AuroraCyan else SameBeatColors.SecondaryText.copy(alpha = 0.7f),
                modifier = Modifier.size(20.dp)
            )
        }
        Spacer(modifier = Modifier.width(6.dp))
        SameBeatArtwork(
            url = track.thumbUrl,
            contentDescription = track.title,
            imageLoader = imageLoader,
            cornerRadius = 10.dp,
            modifier = Modifier.size(44.dp)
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                DownloadedTrackBadge(
                    isCompleted = isDownloaded,
                    isDownloading = isDownloading,
                    sizeDp = 12
                )
                Text(
                    text = "${track.artist.ifBlank { "Unknown" }} • ${formatTimeMs(track.durationMs)}",
                    color = SameBeatColors.SecondaryText,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Box {
            IconButton(
                onClick = { menuExpanded = true },
                modifier = Modifier.size(28.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = "Queue options",
                    tint = SameBeatColors.SecondaryText,
                    modifier = Modifier.size(18.dp)
                )
            }
            val queueMenuTokens = com.listen.samebeat.ui.theme.LocalSameBeatTheme.current
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
                containerColor = if (queueMenuTokens.isGlassStyle) Color.Transparent else queueMenuTokens.menuSurface,
                modifier = Modifier.sameBeatGlassPopupSurface(RoundedCornerShape(16.dp), queueMenuTokens)
            ) {
                DropdownMenuItem(
                    text = { Text("Play now", color = SameBeatColors.PrimaryText) },
                    onClick = { menuExpanded = false; onClick() }
                )
                DropdownMenuItem(
                    text = { Text("Play next", color = SameBeatColors.PrimaryText) },
                    onClick = { menuExpanded = false; onPlayNext() }
                )
                if (index > 0) {
                    DropdownMenuItem(
                        text = { Text("Move up", color = SameBeatColors.PrimaryText) },
                        onClick = { menuExpanded = false; onMoveUp() }
                    )
                }
                if (index < totalCount - 1) {
                    DropdownMenuItem(
                        text = { Text("Move down", color = SameBeatColors.PrimaryText) },
                        onClick = { menuExpanded = false; onMoveDown() }
                    )
                }
                DropdownMenuItem(
                    text = { Text("Remove", color = SameBeatColors.DangerCoral) },
                    onClick = { menuExpanded = false; onRemove() }
                )
            }
        }
    }
}

/**
 * Upgraded 3-line animated lyrics preview card sitting directly under AuroraNowPlayingCard:
 *  - Ambient artwork-tinted OLED-safe radial/vertical background glow matching Palette accent
 *  - Active center line: spring pop-out scale (1.0f -> 1.06f), crisp bright foreground text
 *    with soft accent pill glow, smooth vertical slide + fade-in on line change
 *  - Previous (top) & upcoming (bottom) lines: fog-blended via 0.86f scale + lightweight
 *    vertical gradient edge scrims (zero heavy RenderEffect blur — 60fps on Android 8.1)
 *  - Mirrors LyricsSheet state in real time: provider/custom lyrics, "Aa" romanization, sync offset
 *  - Respects system reduced motion; tapping opens full LyricsBottomSheet.
 */
/**
 * Shared lyrics auto-preload effect used by both Solo and Room Now Playing screens
 * so the 3-line lyrics strip populates automatically whenever the active track changes.
 */
@Composable
fun LyricsAutoPreloadEffect(
    trackId: String?,
    lyricsState: com.listen.samebeat.data.lyrics.LyricsUiState,
    onRequestLyricsPreload: () -> Unit
) {
    LaunchedEffect(trackId) {
        if (!trackId.isNullOrBlank()) {
            val loadedId = when (lyricsState) {
                is com.listen.samebeat.data.lyrics.LyricsUiState.Found -> lyricsState.lyrics.videoId
                is com.listen.samebeat.data.lyrics.LyricsUiState.Loading -> lyricsState.videoId
                is com.listen.samebeat.data.lyrics.LyricsUiState.NotFound -> lyricsState.videoId
                com.listen.samebeat.data.lyrics.LyricsUiState.Idle -> null
            }
            if (loadedId != trackId) {
                onRequestLyricsPreload()
            }
        }
    }
}

/**
 * Shared 3-dot overflow menu used by both Solo and Room Now Playing headers:
 * Equalizer (local audio only), Add to playlist (local + synced),
 * and Download offline / Remove offline download with live downloaded state.
 */
@Composable
fun NowPlayingOverflowMenuButton(
    currentTrack: Track?,
    isDownloaded: Boolean,
    isDownloading: Boolean,
    onOpenEqualizer: () -> Unit,
    onAddToPlaylist: (Track) -> Unit,
    onDownloadTrack: (Track) -> Unit,
    onRemoveDownload: (Track) -> Unit,
    modifier: Modifier = Modifier,
    sleepTimerLabel: String? = null,
    onOpenSleepTimer: (() -> Unit)? = null,
    onShareToChat: ((Track) -> Unit)? = null,
    onSaveToDevice: ((Track) -> Unit)? = null,
    roomMemberCount: Int? = null,
    onOpenRoomMembers: (() -> Unit)? = null,
    onOpenCreatePoll: (() -> Unit)? = null
) {
    var expanded by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    Box(modifier = modifier) {
        IconButton(
            onClick = { expanded = true },
            modifier = Modifier.size(36.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.MoreVert,
                contentDescription = "Track options",
                tint = SameBeatColors.PrimaryText,
                modifier = Modifier.size(21.dp)
            )
        }
        val overflowMenuTokens = com.listen.samebeat.ui.theme.LocalSameBeatTheme.current
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = if (overflowMenuTokens.isGlassStyle) Color.Transparent else overflowMenuTokens.menuSurface,
            modifier = Modifier.sameBeatGlassPopupSurface(RoundedCornerShape(16.dp), overflowMenuTokens)
        ) {
            if (onOpenRoomMembers != null) {
                DropdownMenuItem(
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Groups,
                            contentDescription = null,
                            tint = SameBeatColors.AuroraCyan,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    text = {
                        Text(
                            text = if (roomMemberCount != null) "Members ($roomMemberCount)" else "Members",
                            color = SameBeatColors.PrimaryText
                        )
                    },
                    onClick = {
                        expanded = false
                        onOpenRoomMembers()
                    }
                )
            }
            if (onOpenCreatePoll != null) {
                DropdownMenuItem(
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Poll,
                            contentDescription = null,
                            tint = SameBeatColors.AuroraCyan,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    text = { Text("Create poll", color = SameBeatColors.PrimaryText) },
                    onClick = {
                        expanded = false
                        onOpenCreatePoll()
                    }
                )
            }
            DropdownMenuItem(
                text = { Text("Equalizer", color = SameBeatColors.AuroraLavender) },
                onClick = {
                    expanded = false
                    onOpenEqualizer()
                }
            )
            if (onOpenSleepTimer != null) {
                DropdownMenuItem(
                    text = {
                        Text(
                            text = if (!sleepTimerLabel.isNullOrBlank()) {
                                "Sleep timer ($sleepTimerLabel)"
                            } else {
                                "Sleep timer"
                            },
                            color = if (!sleepTimerLabel.isNullOrBlank()) {
                                SameBeatColors.AuroraCyan
                            } else {
                                SameBeatColors.PrimaryText
                            }
                        )
                    },
                    onClick = {
                        expanded = false
                        onOpenSleepTimer()
                    }
                )
            }
            if (currentTrack != null) {
                if (onShareToChat != null) {
                    DropdownMenuItem(
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.ChatBubbleOutline,
                                contentDescription = null,
                                tint = SameBeatColors.AuroraCyan,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        text = { Text("Share to chat", color = SameBeatColors.AuroraCyan) },
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            expanded = false
                            onShareToChat(currentTrack)
                        }
                    )
                }
                DropdownMenuItem(
                    text = { Text("Add to playlist", color = SameBeatColors.PrimaryText) },
                    onClick = {
                        expanded = false
                        onAddToPlaylist(currentTrack)
                    }
                )
                when {
                    isDownloaded -> DropdownMenuItem(
                        text = { Text("Remove offline download", color = SameBeatColors.DangerCoral) },
                        onClick = {
                            expanded = false
                            onRemoveDownload(currentTrack)
                        }
                    )
                    isDownloading -> DropdownMenuItem(
                        text = { Text("Downloading offline...", color = SameBeatColors.SecondaryText) },
                        enabled = false,
                        onClick = {}
                    )
                    else -> DropdownMenuItem(
                        text = { Text("Download offline", color = SameBeatColors.AuroraCyan) },
                        onClick = {
                            expanded = false
                            onDownloadTrack(currentTrack)
                        }
                    )
                }
                if (onSaveToDevice != null) {
                    DropdownMenuItem(
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.SaveAlt,
                                contentDescription = null,
                                tint = SameBeatColors.AuroraEmerald,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        text = { Text("Save to device", color = SameBeatColors.AuroraEmerald) },
                        onClick = {
                            expanded = false
                            onSaveToDevice(currentTrack)
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun ThreeLineLyricsStripCard(
    track: Track,
    lyricsState: com.listen.samebeat.data.lyrics.LyricsUiState,
    positionMs: Long,
    isPlaying: Boolean,
    isBuffering: Boolean,
    isRomanized: Boolean,
    karaokeSweepEnabled: Boolean,
    imageLoader: ImageLoader,
    onOpenFullLyrics: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val reducedMotion = remember(context) {
        runCatching {
            android.provider.Settings.Global.getFloat(
                context.contentResolver,
                android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        }.getOrDefault(false)
    }

    var rawAccent by remember(track.thumbUrl) { mutableStateOf(SameBeatColors.AuroraCyan) }
    LaunchedEffect(track.thumbUrl) {
        val url = track.thumbUrl.takeIf { it.isNotBlank() } ?: run {
            rawAccent = SameBeatColors.AuroraCyan
            return@LaunchedEffect
        }
        val extracted = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val req = ImageRequest.Builder(context)
                    .data(url)
                    .size(96, 96)
                    .allowHardware(false)
                    .build()
                val res = imageLoader.execute(req) as? SuccessResult
                val bmp = res?.image?.toBitmap()
                    ?: return@runCatching null
                val palette = androidx.palette.graphics.Palette.from(bmp).maximumColorCount(12).generate()
                val rgb = palette.vibrantSwatch?.rgb
                    ?: palette.lightVibrantSwatch?.rgb
                    ?: palette.dominantSwatch?.rgb
                    ?: return@runCatching null
                val hsl = FloatArray(3)
                androidx.core.graphics.ColorUtils.colorToHSL(rgb, hsl)
                hsl[1] = hsl[1].coerceIn(0.45f, 0.90f)
                hsl[2] = hsl[2].coerceIn(0.60f, 0.78f)
                Color(androidx.core.graphics.ColorUtils.HSLToColor(hsl))
            }.getOrNull()
        }
        rawAccent = extracted ?: SameBeatColors.AuroraCyan
    }
    val accentColor by androidx.compose.animation.animateColorAsState(
        targetValue = rawAccent,
        animationSpec = androidx.compose.animation.core.tween(500),
        label = "lyricsStripAccent"
    )

    val foundLyrics = (lyricsState as? com.listen.samebeat.data.lyrics.LyricsUiState.Found)
        ?.lyrics?.takeIf { it.videoId == track.id && it.hasContent }

    if (foundLyrics != null && foundLyrics.isSynced) {
        val window = remember(foundLyrics, positionMs, isRomanized) {
            com.listen.samebeat.data.lyrics.LyricsStripResolver.resolveThreeLineWindow(
                lyrics = foundLyrics,
                positionMs = positionMs,
                isRomanized = isRomanized
            )
        }

        // Smooth spring pop-out animation triggered each time the active line advances
        val popAnim = remember { androidx.compose.animation.core.Animatable(1f) }
        LaunchedEffect(window.activeIndex, isRomanized, reducedMotion) {
            if (reducedMotion) {
                popAnim.snapTo(1f)
            } else {
                popAnim.snapTo(0.95f)
                popAnim.animateTo(
                    targetValue = 1.06f,
                    animationSpec = androidx.compose.animation.core.spring(
                        dampingRatio = androidx.compose.animation.core.Spring.DampingRatioMediumBouncy,
                        stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow
                    )
                )
            }
        }

        val cardShape = RoundedCornerShape(22.dp)
        val stripThemeTokens = LocalSameBeatTheme.current
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .let { mod ->
                    when {
                        stripThemeTokens.isMinimalStyle ->
                            mod.sameBeatCardSurface(shape = cardShape, tokens = stripThemeTokens)
                        stripThemeTokens.isGlassStyle ->
                            mod
                                .sameBeatCardSurface(shape = cardShape, tokens = stripThemeTokens)
                                .background(
                                    Brush.radialGradient(
                                        colors = listOf(
                                            accentColor.copy(alpha = 0.14f),
                                            Color.Transparent
                                        ),
                                        radius = 520f
                                    )
                                )
                        else ->
                            mod
                                .clip(cardShape)
                                .background(SameBeatColors.SurfaceCard)
                                .background(
                                    Brush.radialGradient(
                                        colors = listOf(
                                            accentColor.copy(alpha = 0.20f),
                                            accentColor.copy(alpha = 0.06f),
                                            Color.Transparent
                                        ),
                                        radius = 520f
                                    )
                                )
                                .border(
                                    width = 1.dp,
                                    brush = Brush.verticalGradient(
                                        listOf(
                                            accentColor.copy(alpha = 0.48f),
                                            accentColor.copy(alpha = 0.16f),
                                            SameBeatColors.BorderSubtle
                                        )
                                    ),
                                    shape = cardShape
                                )
                    }
                }
                .clickable(onClick = onOpenFullLyrics)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "LYRICS",
                            color = accentColor,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.2.sp,
                            maxLines = 1
                        )
                        if (window.isRomanized) {
                            Text(
                                text = "Aa",
                                color = SameBeatColors.AuroraCyan,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(SameBeatColors.AuroraCyan.copy(alpha = 0.16f))
                                    .padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                        if (window.syncOffsetMs != 0L) {
                            val sec = window.syncOffsetMs / 1000.0
                            val sign = if (sec > 0) "+" else ""
                            Text(
                                text = String.format("%s%.1fs", sign, sec),
                                color = SameBeatColors.SecondaryText,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(SameBeatColors.ElevatedSurface)
                                    .padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                    }
                    Text(
                        text = "Tap to expand",
                        color = SameBeatColors.SecondaryText,
                        fontSize = 11.sp,
                        maxLines = 1
                    )
                }

                // Fog-blended 3-line viewport
                Box(modifier = Modifier.fillMaxWidth()) {
                    androidx.compose.animation.AnimatedContent(
                        targetState = Triple(window.previousLine, window.currentLine, window.nextLine),
                        transitionSpec = {
                            if (reducedMotion) {
                                androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(120)) togetherWith
                                    androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(120))
                            } else {
                                (androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(260)) { it / 3 } +
                                    androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(240))) togetherWith
                                    (androidx.compose.animation.slideOutVertically(androidx.compose.animation.core.tween(200)) { -it / 3 } +
                                        androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(180)))
                            }
                        },
                        label = "threeLineLyricsSlide"
                    ) { (prev, curr, next) ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            // Top previous line — fogged & gently scaled down
                            Text(
                                text = prev.ifBlank { " " },
                                color = SameBeatColors.SecondaryText.copy(alpha = 0.50f),
                                fontSize = 12.5.sp,
                                lineHeight = 16.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .graphicsLayer {
                                        scaleX = 0.86f
                                        scaleY = 0.86f
                                    }
                            )

                            // Active center line — pop-out scale + soft accent pill glow + true word-synced karaoke fill
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(
                                        Brush.horizontalGradient(
                                            listOf(
                                                Color.Transparent,
                                                accentColor.copy(alpha = 0.18f),
                                                Color.Transparent
                                            )
                                        )
                                    )
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                val effectiveLine = window.activeLine ?: com.listen.samebeat.data.lyrics.LyricLine(
                                    timeMs = 0L,
                                    text = curr
                                )
                                KaraokeLineText(
                                    line = effectiveLine,
                                    nextLineStartMs = window.nextLineStartMs,
                                    positionMs = positionMs,
                                    syncOffsetMs = window.syncOffsetMs,
                                    isPlaying = isPlaying,
                                    isBuffering = isBuffering,
                                    accentColor = accentColor,
                                    karaokeEnabled = karaokeSweepEnabled,
                                    reducedMotion = reducedMotion,
                                    fontSize = 15.5.sp,
                                    lineHeight = 20.sp,
                                    maxLines = 2,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .graphicsLayer {
                                            val s = if (reducedMotion) 1f else popAnim.value
                                            scaleX = s
                                            scaleY = s
                                        }
                                )
                            }

                            // Bottom upcoming line — fogged & gently scaled down
                            Text(
                                text = next.ifBlank { " " },
                                color = SameBeatColors.SecondaryText.copy(alpha = 0.50f),
                                fontSize = 12.5.sp,
                                lineHeight = 16.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .graphicsLayer {
                                        scaleX = 0.86f
                                        scaleY = 0.86f
                                    }
                            )
                        }
                    }

                    // Top fog blend scrim (lightweight OLED-safe gradient mask, zero blur cost)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(22.dp)
                            .align(Alignment.TopCenter)
                            .background(
                                Brush.verticalGradient(
                                    listOf(
                                        SameBeatColors.SurfaceCard.copy(alpha = 0.72f),
                                        Color.Transparent
                                    )
                                )
                            )
                    )

                    // Bottom fog blend scrim
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(22.dp)
                            .align(Alignment.BottomCenter)
                            .background(
                                Brush.verticalGradient(
                                    listOf(
                                        Color.Transparent,
                                        SameBeatColors.SurfaceCard.copy(alpha = 0.72f)
                                    )
                                )
                            )
                    )
                }
            }
        }
    } else if (foundLyrics != null) {
        val window = remember(foundLyrics, isRomanized) {
            com.listen.samebeat.data.lyrics.LyricsStripResolver.resolveThreeLineWindow(
                lyrics = foundLyrics,
                positionMs = 0L,
                isRomanized = isRomanized
            )
        }
        val previewLines = listOf(window.previousLine, window.currentLine, window.nextLine)
            .filter { it.isNotBlank() }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(SameBeatColors.SurfaceCard)
                .background(
                    Brush.radialGradient(
                        colors = listOf(accentColor.copy(alpha = 0.12f), Color.Transparent),
                        radius = 480f
                    )
                )
                .border(1.dp, accentColor.copy(alpha = 0.25f), RoundedCornerShape(22.dp))
                .clickable(onClick = onOpenFullLyrics)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "LYRICS",
                        color = accentColor,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.2.sp,
                        maxLines = 1
                    )
                    if (window.isRomanized) {
                        Text(
                            text = "Aa",
                            color = SameBeatColors.AuroraCyan,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(SameBeatColors.AuroraCyan.copy(alpha = 0.16f))
                                .padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                }
                Text(
                    text = "Tap for full lyrics",
                    color = SameBeatColors.SecondaryText,
                    fontSize = 11.sp,
                    maxLines = 1
                )
            }
            previewLines.forEachIndexed { idx, line ->
                Text(
                    text = line,
                    color = if (idx == 0) SameBeatColors.PrimaryText else SameBeatColors.SecondaryText.copy(alpha = 0.65f),
                    fontSize = if (idx == 0) 13.5.sp else 12.sp,
                    fontWeight = if (idx == 0) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    } else {
        val isLoading = lyricsState is com.listen.samebeat.data.lyrics.LyricsUiState.Loading
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(SameBeatColors.SurfaceCard)
                .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(16.dp))
                .clickable(onClick = onOpenFullLyrics)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = if (isLoading) "Loading lyrics..." else "Tap to view lyrics",
                color = SameBeatColors.SecondaryText,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1
            )
            Text(
                text = "Lyrics",
                color = accentColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}
