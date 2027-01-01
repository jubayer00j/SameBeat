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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil3.ImageLoader
import com.listen.samebeat.data.download.DownloadStatus
import com.listen.samebeat.data.local.DownloadedTrackEntity
import com.listen.samebeat.data.local.LocalPlaylistTrackEntity
import com.listen.samebeat.data.local.toTrack
import com.listen.samebeat.data.model.Track
import com.listen.samebeat.ui.SameBeatViewModel
import com.listen.samebeat.ui.theme.LocalSameBeatTheme
import com.listen.samebeat.ui.theme.SameBeatColors
import com.listen.samebeat.ui.theme.sameBeatAppBackdrop

/**
 * Midnight Aurora Local Playlist Detail screen supporting Play All, Queue All,
 * Download All, long-press drag-to-reorder tracks, remove track, rename, and delete.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LocalPlaylistDetailView(
    data: SameBeatViewModel.LocalPlaylistWithTracks,
    downloadedMap: Map<String, DownloadedTrackEntity>,
    bottomPadding: Dp,
    imageLoader: ImageLoader,
    onBack: () -> Unit,
    onRenamePlaylist: (String) -> Unit,
    onDeletePlaylist: () -> Unit,
    onPlayAll: (List<Track>) -> Unit,
    onQueueAll: (List<Track>) -> Unit,
    onDownloadAll: (List<Track>) -> Unit,
    onPlayTrackNow: (Track) -> Unit,
    onRemoveTrack: (Long) -> Unit,
    onReorderTracks: (Int, Int) -> Unit
) {
    val haptics = LocalHapticFeedback.current
    var localTracks by remember { mutableStateOf(data.tracks) }
    var draggingRowId by remember { mutableStateOf<Long?>(null) }
    var initialDragIndex by remember { mutableStateOf<Int?>(null) }
    var currentDragIndex by remember { mutableStateOf<Int?>(null) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    var itemHeightPx by remember { mutableFloatStateOf(0f) }

    var showRenameDialog by remember { mutableStateOf(false) }
    var renameDraft by remember(data.playlist.name) { mutableStateOf(data.playlist.name) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(data.tracks, draggingRowId) {
        if (draggingRowId == null) {
            localTracks = data.tracks
        }
    }

    val tracksAsDomain = remember(localTracks) { localTracks.map { it.toTrack() } }
    val coverUrl = localTracks.firstOrNull()?.artworkUrl

    val localPlaylistTokens = LocalSameBeatTheme.current
    val localDetailMaxWidth = SameBeatTabletLayout.detailContentMaxWidthDp(
        androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.toFloat()
    )
    Box(
        modifier = Modifier
            .fillMaxSize()
            .sameBeatAppBackdrop(localPlaylistTokens),
        contentAlignment = Alignment.TopCenter
    ) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .let { mod ->
                if (localDetailMaxWidth != null) mod.widthIn(max = localDetailMaxWidth.dp)
                else mod
            },
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 8.dp, bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "local_pl_topbar") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack, modifier = Modifier.size(38.dp)) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = SameBeatColors.PrimaryText
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(onClick = { showRenameDialog = true }, modifier = Modifier.size(38.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = "Rename playlist",
                            tint = SameBeatColors.AuroraCyan,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(onClick = { showDeleteConfirm = true }, modifier = Modifier.size(38.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Delete,
                            contentDescription = "Delete playlist",
                            tint = SameBeatColors.DangerCoral,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }

        item(key = "local_pl_header") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(SameBeatColors.SurfaceCard)
                    .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(22.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!coverUrl.isNullOrBlank()) {
                        SameBeatArtwork(
                            url = coverUrl,
                            contentDescription = data.playlist.name,
                            imageLoader = imageLoader,
                            cornerRadius = 14.dp,
                            modifier = Modifier.size(72.dp)
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(72.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(SameBeatColors.ElevatedSurface)
                                .border(1.dp, SameBeatColors.CyanBorder, RoundedCornerShape(14.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.LibraryMusic,
                                contentDescription = null,
                                tint = SameBeatColors.AuroraCyan,
                                modifier = Modifier.size(30.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = data.playlist.name,
                            color = SameBeatColors.PrimaryText,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = "${localTracks.size} ${if (localTracks.size == 1) "track" else "tracks"} • Local playlist",
                            color = SameBeatColors.SecondaryText,
                            fontSize = 12.5.sp,
                            maxLines = 1
                        )
                    }
                }

                // Action Row: Play All | Queue All | Download All
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LocalPlaylistActionButton(
                        icon = Icons.Rounded.PlayArrow,
                        label = "Play All",
                        highlighted = true,
                        enabled = localTracks.isNotEmpty(),
                        modifier = Modifier.weight(1f)
                    ) { onPlayAll(tracksAsDomain) }

                    LocalPlaylistActionButton(
                        icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                        label = "Queue All",
                        highlighted = false,
                        enabled = localTracks.isNotEmpty(),
                        modifier = Modifier.weight(1f)
                    ) { onQueueAll(tracksAsDomain) }

                    LocalPlaylistActionButton(
                        icon = Icons.Rounded.Download,
                        label = "Download",
                        highlighted = false,
                        enabled = localTracks.isNotEmpty(),
                        modifier = Modifier.weight(1f)
                    ) { onDownloadAll(tracksAsDomain) }
                }
            }
        }

        if (localTracks.isEmpty()) {
            item(key = "local_pl_empty") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(SameBeatColors.SurfaceCard)
                        .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(18.dp))
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "No songs in this playlist yet",
                        color = SameBeatColors.PrimaryText,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Use the 3-dot menu on any song to add it here.",
                        color = SameBeatColors.SecondaryText,
                        fontSize = 12.sp
                    )
                }
            }
        } else {
            itemsIndexed(
                items = localTracks,
                key = { _, item -> item.rowId }
            ) { index, item ->
                val isDragging = draggingRowId == item.rowId
                val dl = downloadedMap[item.videoId]
                val isDownloaded = dl?.status == DownloadStatus.COMPLETED

                Row(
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
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (isDragging) SameBeatColors.ElevatedSurface else SameBeatColors.SurfaceCard)
                        .border(
                            1.dp,
                            if (isDragging) SameBeatColors.AuroraCyan else SameBeatColors.BorderSubtle,
                            RoundedCornerShape(16.dp)
                        )
                        .clickable { onPlayTrackNow(item.toTrack()) }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 28.dp, height = 40.dp)
                            .pointerInput(item.rowId) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = {
                                        val startIdx = localTracks.indexOfFirst { it.rowId == item.rowId }
                                        if (startIdx >= 0) {
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            draggingRowId = item.rowId
                                            initialDragIndex = startIdx
                                            currentDragIndex = startIdx
                                            dragOffsetY = 0f
                                        }
                                    },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        if (draggingRowId != item.rowId) return@detectDragGesturesAfterLongPress
                                        dragOffsetY += dragAmount.y
                                        val liveIdx = localTracks.indexOfFirst { it.rowId == item.rowId }
                                        if (liveIdx >= 0) {
                                            val swapTarget = QueueDragMath.computeSwapTarget(
                                                currentIndex = liveIdx,
                                                dragOffsetPx = dragOffsetY,
                                                itemHeightPx = itemHeightPx,
                                                totalItems = localTracks.size
                                            )
                                            if (swapTarget != liveIdx) {
                                                val delta = swapTarget - liveIdx
                                                localTracks = QueueDragMath.moveItem(localTracks, liveIdx, swapTarget)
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
                                        draggingRowId = null
                                        initialDragIndex = null
                                        currentDragIndex = null
                                        dragOffsetY = 0f
                                        if (from != null && to != null && from != to) {
                                            onReorderTracks(from, to)
                                        }
                                    },
                                    onDragCancel = {
                                        draggingRowId = null
                                        initialDragIndex = null
                                        currentDragIndex = null
                                        dragOffsetY = 0f
                                        localTracks = data.tracks
                                    }
                                )
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DragHandle,
                            contentDescription = "Drag to reorder",
                            tint = if (isDragging) SameBeatColors.AuroraCyan else SameBeatColors.SecondaryText.copy(alpha = 0.7f),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    SameBeatArtwork(
                        url = item.artworkUrl,
                        contentDescription = item.title,
                        imageLoader = imageLoader,
                        cornerRadius = 10.dp,
                        modifier = Modifier.size(44.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Text(
                                text = item.title,
                                color = SameBeatColors.PrimaryText,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (isDownloaded) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = "Downloaded",
                                    tint = SameBeatColors.AuroraEmerald,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                        Text(
                            text = "${item.artist.ifBlank { "Unknown" }} • ${formatTimeMs(item.durationMs)}",
                            color = SameBeatColors.SecondaryText,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = { onRemoveTrack(item.rowId) },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Delete,
                            contentDescription = "Remove from playlist",
                            tint = SameBeatColors.SecondaryText,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
    }

    if (showRenameDialog) {
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            containerColor = SameBeatColors.DialogSurface,
            titleContentColor = SameBeatColors.PrimaryText,
            title = { Text("Rename playlist", fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = renameDraft,
                    onValueChange = { renameDraft = it },
                    singleLine = true,
                    label = { Text("Playlist name") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = SameBeatColors.AuroraCyan,
                        unfocusedBorderColor = SameBeatColors.BorderSubtle,
                        focusedTextColor = SameBeatColors.PrimaryText,
                        unfocusedTextColor = SameBeatColors.PrimaryText
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val trimmed = renameDraft.trim()
                        if (trimmed.isNotBlank()) {
                            onRenamePlaylist(trimmed)
                            showRenameDialog = false
                        }
                    }
                ) {
                    Text("Save", color = SameBeatColors.AuroraCyan, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) {
                    Text("Cancel", color = SameBeatColors.SecondaryText)
                }
            }
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            containerColor = SameBeatColors.DialogSurface,
            titleContentColor = SameBeatColors.PrimaryText,
            textContentColor = SameBeatColors.SecondaryText,
            title = { Text("Delete playlist?", fontWeight = FontWeight.Bold) },
            text = { Text("Remove \"${data.playlist.name}\" from your device? Downloaded audio files won't be deleted.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        onDeletePlaylist()
                    }
                ) {
                    Text("Delete", color = SameBeatColors.DangerCoral, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("Cancel", color = SameBeatColors.SecondaryText)
                }
            }
        )
    }
}

@Composable
private fun LocalPlaylistActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    highlighted: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(
                if (highlighted && enabled) {
                    Brush.horizontalGradient(
                        listOf(
                            SameBeatColors.AuroraCyan.copy(alpha = 0.25f),
                            SameBeatColors.AuroraEmerald.copy(alpha = 0.25f)
                        )
                    )
                } else {
                    Brush.horizontalGradient(
                        listOf(SameBeatColors.ElevatedSurface, SameBeatColors.ElevatedSurface)
                    )
                }
            )
            .border(
                width = 1.dp,
                color = if (highlighted && enabled) SameBeatColors.AuroraCyan else SameBeatColors.BorderSubtle,
                shape = RoundedCornerShape(999.dp)
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (!enabled) SameBeatColors.SecondaryText.copy(alpha = 0.4f)
            else if (highlighted) SameBeatColors.AuroraCyan else SameBeatColors.PrimaryText,
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = label,
            color = if (!enabled) SameBeatColors.SecondaryText.copy(alpha = 0.4f) else SameBeatColors.PrimaryText,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false
        )
    }
}

/**
 * Bottom sheet to add a track to any existing local playlist or create a new one inline.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddToLocalPlaylistSheet(
    track: Track,
    localPlaylists: List<SameBeatViewModel.LocalPlaylistWithTracks>,
    isYtMusicConnected: Boolean = false,
    onAddToPlaylist: (String, String) -> Unit,
    onCreateAndAdd: (
        name: String,
        description: String,
        syncToYouTubeMusic: Boolean,
        privacy: com.listen.samebeat.data.model.PlaylistPrivacy,
        onResult: (Result<Unit>) -> Unit
    ) -> Unit,
    onConnectYouTubeMusic: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showCreateField by remember { mutableStateOf(localPlaylists.isEmpty()) }
    var newName by remember { mutableStateOf("") }
    var newDescription by remember { mutableStateOf("") }
    var syncToYtm by remember(isYtMusicConnected) { mutableStateOf(isYtMusicConnected) }
    var privacy by remember { mutableStateOf(com.listen.samebeat.data.model.PlaylistPrivacy.PRIVATE) }
    var isCreating by remember { mutableStateOf(false) }
    var createError by remember { mutableStateOf<String?>(null) }
    var authExpiredError by remember { mutableStateOf(false) }

    LaunchedEffect(isYtMusicConnected) {
        if (isYtMusicConnected && authExpiredError) {
            authExpiredError = false
            createError = null
        }
    }

    fun submitCreate() {
        val clean = newName.trim()
        if (clean.isBlank() || isCreating) return
        isCreating = true
        createError = null
        authExpiredError = false
        onCreateAndAdd(clean, newDescription.trim(), syncToYtm, privacy) { res ->
            isCreating = false
            res.onSuccess {
                onDismiss()
            }.onFailure { err ->
                val expired = com.listen.samebeat.ui.SyncedPlaylistHelper.isAuthExpiredError(err)
                authExpiredError = expired
                createError = if (expired) {
                    "Your music account session expired. Reconnect to finish creating this playlist."
                } else {
                    err.localizedMessage?.takeIf { it.isNotBlank() }
                        ?: "Couldn't create playlist. Try again."
                }
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SameBeatColors.SheetSurface,
        contentColor = SameBeatColors.PrimaryText
    ) {
        ForceDarkDialogSystemBars()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Add to playlist",
                color = SameBeatColors.PrimaryText,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = track.title,
                color = SameBeatColors.SecondaryText,
                fontSize = 12.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            if (showCreateField) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(SameBeatColors.ElevatedSurface)
                        .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(16.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = {
                            newName = it
                            createError = null
                        },
                        singleLine = true,
                        enabled = !isCreating,
                        placeholder = { Text("New playlist name") },
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = SameBeatColors.AuroraCyan,
                            unfocusedBorderColor = SameBeatColors.BorderSubtle,
                            focusedTextColor = SameBeatColors.PrimaryText,
                            unfocusedTextColor = SameBeatColors.PrimaryText
                        )
                    )

                    if (isYtMusicConnected) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Sync to Music Account",
                                    color = SameBeatColors.PrimaryText,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                                Text(
                                    text = if (syncToYtm) "Saves to your connected music account" else "Saves locally on this device",
                                    color = SameBeatColors.SecondaryText,
                                    fontSize = 11.5.sp,
                                    maxLines = 1
                                )
                            }
                            androidx.compose.material3.Switch(
                                checked = syncToYtm,
                                onCheckedChange = { syncToYtm = it },
                                enabled = !isCreating,
                                colors = androidx.compose.material3.SwitchDefaults.colors(
                                    checkedThumbColor = androidx.compose.ui.graphics.Color.Black,
                                    checkedTrackColor = SameBeatColors.AuroraCyan
                                )
                            )
                        }

                        if (syncToYtm) {
                            OutlinedTextField(
                                value = newDescription,
                                onValueChange = { newDescription = it },
                                singleLine = true,
                                enabled = !isCreating,
                                placeholder = { Text("Description (optional)") },
                                modifier = Modifier.fillMaxWidth(),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = SameBeatColors.AuroraCyan,
                                    unfocusedBorderColor = SameBeatColors.BorderSubtle,
                                    focusedTextColor = SameBeatColors.PrimaryText,
                                    unfocusedTextColor = SameBeatColors.PrimaryText
                                )
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                com.listen.samebeat.data.model.PlaylistPrivacy.entries.forEach { option ->
                                    val selected = privacy == option
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(
                                                if (selected) SameBeatColors.AuroraCyan.copy(alpha = 0.18f)
                                                else SameBeatColors.SurfaceCard
                                            )
                                            .border(
                                                1.dp,
                                                if (selected) SameBeatColors.AuroraCyan else SameBeatColors.BorderSubtle,
                                                RoundedCornerShape(999.dp)
                                            )
                                            .clickable(enabled = !isCreating) { privacy = option }
                                            .padding(vertical = 7.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = option.label,
                                            color = if (selected) SameBeatColors.AuroraCyan else SameBeatColors.SecondaryText,
                                            fontSize = 12.sp,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (!createError.isNullOrBlank()) {
                        Text(
                            text = createError!!,
                            color = androidx.compose.ui.graphics.Color(0xFFFB7185),
                            fontSize = 12.sp
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (isCreating) {
                            androidx.compose.material3.CircularProgressIndicator(
                                color = SameBeatColors.AuroraCyan,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                        }
                        if (authExpiredError) {
                            TextButton(
                                onClick = { onConnectYouTubeMusic() },
                                enabled = !isCreating
                            ) {
                                Text(
                                    text = "Reconnect",
                                    color = SameBeatColors.AuroraCyan,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        } else {
                            TextButton(
                                onClick = { submitCreate() },
                                enabled = newName.isNotBlank() && !isCreating
                            ) {
                                Text(
                                    text = if (createError != null) "Retry" else "Create & Add",
                                    color = SameBeatColors.AuroraCyan,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(SameBeatColors.ElevatedSurface)
                        .border(1.dp, SameBeatColors.CyanBorder, RoundedCornerShape(14.dp))
                        .clickable { showCreateField = true }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        tint = SameBeatColors.AuroraCyan,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = if (isYtMusicConnected) "New playlist" else "New local playlist",
                        color = SameBeatColors.AuroraCyan,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            localPlaylists.forEach { item ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(SameBeatColors.ElevatedSurface)
                        .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(14.dp))
                        .clickable {
                            onAddToPlaylist(item.playlist.id, item.playlist.name)
                            onDismiss()
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.LibraryMusic,
                        contentDescription = null,
                        tint = SameBeatColors.AuroraLavender,
                        modifier = Modifier.size(19.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = item.playlist.name,
                        color = SameBeatColors.PrimaryText,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "${item.tracks.size} tracks",
                        color = SameBeatColors.SecondaryText,
                        fontSize = 12.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}
