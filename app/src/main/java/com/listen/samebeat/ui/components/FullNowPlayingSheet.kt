package com.listen.samebeat.ui.components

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AllInclusive
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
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
import coil.ImageLoader
import com.listen.samebeat.data.model.RepeatMode
import com.listen.samebeat.data.model.Track
import com.listen.samebeat.playback.SleepTimerState
import com.listen.samebeat.ui.theme.SameBeatColors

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
    likedTrackIds: Set<String> = emptySet(),
    onToggleSongLike: (Track) -> Unit = {},
    onOpenArtist: (Track) -> Unit = {},
    onOpenEqualizer: () -> Unit = {}
) {
    val listState = rememberLazyListState()
    val haptics = LocalHapticFeedback.current
    var localEntries by remember { mutableStateOf(QueueDragMath.assignStableKeys(queue)) }
    var draggingKey by remember { mutableStateOf<String?>(null) }
    var initialDragIndex by remember { mutableStateOf<Int?>(null) }
    var currentDragIndex by remember { mutableStateOf<Int?>(null) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    var itemHeightPx by remember { mutableFloatStateOf(0f) }
    var currentTrackMenuExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(queue, draggingKey) {
        if (draggingKey == null) {
            localEntries = QueueDragMath.assignStableKeys(queue)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(SameBeatColors.Background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Top Header: Collapse | [Listen Together / Live: SB-XXXXX] | [Track Menu]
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

            // Prominent 1-tap "Listen Together" or "Live: SB-XXXXX" Pill
            val inRoom = !activeRoomCode.isNullOrBlank()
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

            if (currentTrack != null) {
                Box {
                    IconButton(
                        onClick = { currentTrackMenuExpanded = true },
                        modifier = Modifier.size(38.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = "Current track options",
                            tint = SameBeatColors.PrimaryText,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = currentTrackMenuExpanded,
                        onDismissRequest = { currentTrackMenuExpanded = false },
                        modifier = Modifier.background(SameBeatColors.ElevatedSurface)
                    ) {
                        DropdownMenuItem(
                            text = { Text("Equalizer", color = SameBeatColors.AuroraLavender) },
                            onClick = {
                                currentTrackMenuExpanded = false
                                onOpenEqualizer()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Add to playlist", color = SameBeatColors.PrimaryText) },
                            onClick = {
                                currentTrackMenuExpanded = false
                                onAddToPlaylist(currentTrack)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Download offline", color = SameBeatColors.AuroraCyan) },
                            onClick = {
                                currentTrackMenuExpanded = false
                                onDownloadTrack(currentTrack)
                            }
                        )
                    }
                }
            } else {
                Spacer(modifier = Modifier.size(38.dp))
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 4.dp, bottom = 36.dp),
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
                    onArtistClick = onOpenArtist
                )
                Spacer(modifier = Modifier.height(14.dp))
            }

            item(key = "full_up_next_header") {
                val headerShape = if (localEntries.isEmpty()) {
                    RoundedCornerShape(22.dp)
                } else {
                    RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(headerShape)
                        .background(SameBeatColors.SurfaceCard)
                        .border(1.dp, SameBeatColors.BorderSubtle, headerShape)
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
                        onRemove = { onRemoveTrackFromQueue(index) }
                    )
                }
            }
        }
    }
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
    onRemove: () -> Unit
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
            Text(
                text = "${track.artist.ifBlank { "Unknown" }} • ${formatTimeMs(track.durationMs)}",
                color = SameBeatColors.SecondaryText,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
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
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
                modifier = Modifier.background(SameBeatColors.ElevatedSurface)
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
