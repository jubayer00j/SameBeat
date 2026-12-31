package com.listen.samebeat.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.AllInclusive
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mood
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueuePlayNext
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.zIndex
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import com.listen.samebeat.data.lyrics.LyricsUiState
import com.listen.samebeat.data.model.ChatMessage
import com.listen.samebeat.data.model.PlaybackControlMode
import com.listen.samebeat.data.model.PlaylistSummary
import com.listen.samebeat.data.model.RepeatMode
import com.listen.samebeat.data.model.RoomMember
import com.listen.samebeat.data.model.RoomPermissionPolicy
import com.listen.samebeat.data.model.RoomState
import com.listen.samebeat.data.model.Track
import com.listen.samebeat.data.model.YtMusicStatus
import com.listen.samebeat.emoji.EmojiCategory
import com.listen.samebeat.emoji.EmojiTextUtils
import com.listen.samebeat.ui.PlaylistDetailState
import com.listen.samebeat.ui.components.AuroraNowPlayingCard
import com.listen.samebeat.ui.components.CreateRoomPollSheet
import com.listen.samebeat.ui.components.FloatingRoomBottomDock
import com.listen.samebeat.ui.components.LyricsBottomSheet
import com.listen.samebeat.ui.components.MemberAvatar
import com.listen.samebeat.ui.components.PlaylistDetailView
import com.listen.samebeat.ui.components.RoomMembersSheet
import com.listen.samebeat.ui.components.RoomTab
import com.listen.samebeat.ui.components.SameBeatArtwork
import com.listen.samebeat.ui.components.formatElapsedTimer
import com.listen.samebeat.ui.components.formatTimeMs
import com.listen.samebeat.ui.components.LiquidGlassAlbumBackdrop
import com.listen.samebeat.ui.theme.LocalSameBeatTheme
import com.listen.samebeat.ui.theme.SameBeatColors
import com.listen.samebeat.ui.theme.sameBeatAppBackdrop
import com.listen.samebeat.ui.theme.sameBeatGlassPopupSurface
import kotlinx.coroutines.delay

@Composable
fun ActiveRoomScreen(
    room: RoomState,
    currentUserUid: String,
    serverTimeOffsetMs: Long,
    positionMs: Long,
    durationMs: Long,
    isActuallyPlaying: Boolean,
    isBuffering: Boolean,
    lyricsState: LyricsUiState,
    lyricsFontScale: Float = 1.0f,
    playlistDetailState: PlaylistDetailState?,
    ytMusicStatus: YtMusicStatus,
    ytMusicError: String?,
    isSyncingYtm: Boolean,
    likedSongs: List<Track>,
    playlists: List<PlaylistSummary>,
    listenAgain: List<Track>,
    searchQuery: String,
    searchHistory: List<String> = emptyList(),
    searchResults: List<Track>,
    searchError: String?,
    isSearching: Boolean,
    recentEmojis: List<String>,
    imageLoader: ImageLoader,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onShareInvite: (String) -> Unit,
    onCopyRoomCode: (String) -> Unit = {},
    onTogglePlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onLoadLyrics: (Boolean) -> Unit,
    onSelectLyricsProvider: (com.listen.samebeat.data.lyrics.LyricsProvider) -> Unit,
    onAdjustLyricsOffset: (Long) -> Unit,
    onResetLyricsOffset: () -> Unit,
    onRestoreManualLyrics: () -> Unit,
    onReplaceManualWithPreview: () -> Unit,
    onSaveManualLyrics: (String) -> Unit,
    onToggleAutoplay: () -> Unit,
    onCycleRepeat: () -> Unit,
    onShuffleQueue: () -> Unit,
    onClearQueue: () -> Unit,
    onToggleTrackLike: (String) -> Unit,
    onMoveTrackInQueue: (Int, Int) -> Unit,
    onPlayTrackNow: (Track) -> Unit,
    onAddTrackToQueue: (Track, Boolean) -> Unit,
    onRemoveTrackFromQueue: (Int) -> Unit,
    onOpenPlaylist: (PlaylistSummary) -> Unit,
    onClosePlaylist: () -> Unit,
    onRetryPlaylist: () -> Unit,
    onPlayAllFromPlaylist: (List<Track>, String, Boolean) -> Unit,
    onQueueAllFromPlaylist: (List<Track>, String) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSubmitSearchQuery: (String) -> Unit = {},
    onRemoveSearchHistoryItem: (String) -> Unit = {},
    onClearSearchHistory: () -> Unit = {},
    onConnectYouTubeMusic: () -> Unit,
    onRefreshYouTubeMusic: () -> Unit,
    onSendChat: (String, ChatMessage?, Track?) -> Unit,
    gifRepository: com.listen.samebeat.data.remote.ChatGifRepository? = null,
    onSendGif: (com.listen.samebeat.data.remote.GifItem, ChatMessage?) -> Unit = { _, _ -> },
    onSendSticker: (com.listen.samebeat.data.remote.BuiltInSticker, ChatMessage?) -> Unit = { _, _ -> },
    onSendRemoteSticker: (com.listen.samebeat.data.remote.ChatMediaItem, ChatMessage?) -> Unit = { _, _ -> },
    onSendImageUri: (android.net.Uri, ChatMessage?) -> Unit = { _, _ -> },
    onShowChatMessage: (String) -> Unit = {},
    onToggleReaction: (String, String) -> Unit,
    onDeleteChatMessage: (String) -> Unit = {},
    hiddenChatMessageIds: Set<String> = emptySet(),
    onEditChatMessage: (String, String) -> Boolean = { _, _ -> false },
    onHideChatMessageForMe: (String) -> Unit = {},
    onRetryChatMessage: (String) -> Unit = {},
    onDismissFailedChatMessage: (String) -> Unit = {},
    onRecordEmoji: (String) -> Unit,
    onChatTypingChanged: (Boolean) -> Unit = {},
    onShareTrackToChat: (Track) -> Unit = {},
    sleepTimerState: com.listen.samebeat.playback.SleepTimerState = com.listen.samebeat.playback.SleepTimerState(),
    onSetSleepTimerMinutes: (Int) -> Unit = {},
    onSetSleepTimerEndOfTrack: () -> Unit = {},
    onCancelSleepTimer: () -> Unit = {},
    likedTrackIds: Set<String> = emptySet(),
    onToggleSongLike: (Track) -> Unit = {},
    onOpenArtist: (Track) -> Unit = {},
    onOpenArtistChannel: (String, String) -> Unit = { _, _ -> },
    homeFeedState: com.listen.samebeat.ui.SameBeatViewModel.HomeFeedUiState = com.listen.samebeat.ui.SameBeatViewModel.HomeFeedUiState(),
    onSelectHomeMoodChip: (com.listen.samebeat.data.model.HomeMoodChip) -> Unit = {},
    recentlyPlayed: List<Track> = emptyList(),
    subscribedArtists: List<com.listen.samebeat.data.model.SimilarArtistItem> = emptyList(),
    searchArtists: List<com.listen.samebeat.data.model.SimilarArtistItem> = emptyList(),
    searchPinnedArtist: com.listen.samebeat.data.model.SimilarArtistItem? = null,
    completedDownloadIds: Set<String> = emptySet(),
    downloadingIds: Set<String> = emptySet(),
    romanizedTrackIds: Set<String> = emptySet(),
    onToggleLyricsRomanization: (String) -> Unit = {},
    karaokeSweepEnabled: Boolean = true,
    onOpenEqualizer: () -> Unit = {},
    onAddToPlaylist: (Track) -> Unit = {},
    onDownloadTrack: (Track) -> Unit = {},
    onRemoveDownload: (Track) -> Unit = {},
    onSaveToDevice: ((Track) -> Unit)? = null,
    onKickMember: (String) -> Unit = {},
    onBlockMember: (String) -> Unit = {},
    onUnblockMember: (String) -> Unit = {},
    onTransferHost: (String) -> Unit = {},
    onSelectPlaybackMode: (PlaybackControlMode) -> Unit = {},
    onSetMemberPlaybackAllowed: (String, Boolean) -> Unit = { _, _ -> },
    onCreatePoll: (String, List<String>, () -> Unit) -> Unit = { _, _, _ -> },
    onVotePoll: (String, String) -> Unit = { _, _ -> },
    onClosePoll: (String) -> Unit = {},
    onDeletePoll: (String) -> Unit = {},
    onRestrictedPlaybackTap: () -> Unit = {}
) {
    val isMusicAccountConnected = ytMusicStatus == YtMusicStatus.CONNECTED
    var selectedTab by remember { mutableStateOf(RoomTab.QUEUE) }
    var showLyricsSheet by remember { mutableStateOf(false) }
    var showSleepTimerSheet by remember { mutableStateOf(false) }
    var showMembersSheet by remember { mutableStateOf(false) }
    var showCreatePollSheet by remember { mutableStateOf(false) }
    val isHost = room.hostUid.isNotBlank() && room.hostUid == currentUserUid
    val canControlPlayback = remember(room.hostUid, room.playbackPermissions, room.members, currentUserUid) {
        RoomPermissionPolicy.canControlPlayback(room, currentUserUid)
    }
    val activeMemberCount = remember(room.members) {
        room.members.count { it.isOnline }.coerceAtLeast(if (room.members.isNotEmpty()) 1 else 0)
    }
    var elapsedSec by remember(room.createdAtMs, serverTimeOffsetMs) {
        mutableLongStateOf(
            (((System.currentTimeMillis() + serverTimeOffsetMs) - room.createdAtMs) / 1000L).coerceAtLeast(0L)
        )
    }

    // Never allow staying on the private Library tab if the music account disconnects
    LaunchedEffect(isMusicAccountConnected, selectedTab) {
        if (!isMusicAccountConnected && selectedTab == RoomTab.LIBRARY) {
            selectedTab = RoomTab.QUEUE
        }
    }

    LaunchedEffect(room.createdAtMs, serverTimeOffsetMs) {
        while (true) {
            elapsedSec = (((System.currentTimeMillis() + serverTimeOffsetMs) - room.createdAtMs) / 1000L)
                .coerceAtLeast(0L)
            delay(1_000L)
        }
    }

    // Auto-preload lyrics on track change so the 3-line lyrics strip populates automatically (matching Solo)
    com.listen.samebeat.ui.components.LyricsAutoPreloadEffect(
        trackId = room.currentTrack?.id,
        lyricsState = lyricsState,
        onRequestLyricsPreload = { onLoadLyrics(false) }
    )

    LaunchedEffect(showLyricsSheet, room.currentTrack?.id) {
        if (showLyricsSheet && room.currentTrack != null) {
            onLoadLyrics(false)
        }
    }

    val sleepTimerLabel = remember(sleepTimerState) {
        sleepTimerState.takeIf { it.isActive }?.compactLabel()
    }

    // Always route system Back inside an active room through the confirmation dialog
    androidx.activity.compose.BackHandler(
        enabled = !showLyricsSheet && !showSleepTimerSheet && !showMembersSheet &&
            !showCreatePollSheet && playlistDetailState == null
    ) {
        onBack()
    }

    val roomThemeTokens = LocalSameBeatTheme.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .sameBeatAppBackdrop(roomThemeTokens)
    ) {
        if (roomThemeTokens.isGlassStyle && selectedTab == RoomTab.QUEUE) {
            LiquidGlassAlbumBackdrop(
                artworkUrl = room.currentTrack?.thumbUrl,
                imageLoader = imageLoader,
                scrimAlpha = 0.62f
            )
        }
        if (roomThemeTokens.isMinimalStyle && selectedTab == RoomTab.QUEUE) {
            com.listen.samebeat.ui.components.MinimalProAlbumTintBackdrop(
                artworkUrl = room.currentTrack?.thumbUrl,
                imageLoader = imageLoader
            )
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Centered Live Pill Top Bar: Back | [◎ 🔒 SB-7K2M9 • LIVE • 04:12] | Overflow | Settings
            RoomTopBar(
                roomCode = room.code,
                elapsedSec = elapsedSec,
                isPasswordProtected = room.isPasswordProtected,
                isPlaying = isActuallyPlaying,
                isBuffering = isBuffering,
                activeMemberCount = activeMemberCount,
                totalMemberCount = room.members.size,
                isHost = isHost,
                currentTrack = room.currentTrack,
                isDownloaded = room.currentTrack != null && room.currentTrack.id in completedDownloadIds,
                isDownloading = room.currentTrack != null && room.currentTrack.id in downloadingIds,
                sleepTimerLabel = sleepTimerLabel,
                onBack = onBack,
                onShareInvite = { onShareInvite(room.code) },
                onCopyRoomCode = { onCopyRoomCode(room.code) },
                onOpenRoomMembers = { showMembersSheet = true },
                onOpenCreatePoll = { showCreatePollSheet = true },
                onOpenEqualizer = onOpenEqualizer,
                onOpenSleepTimer = { showSleepTimerSheet = true },
                onShareToChat = { track ->
                    onShareTrackToChat(track)
                },
                onAddToPlaylist = onAddToPlaylist,
                onDownloadTrack = onDownloadTrack,
                onRemoveDownload = onRemoveDownload,
                onSaveToDevice = onSaveToDevice,
                onOpenSettings = onOpenSettings
            )

            Box(modifier = Modifier.weight(1f)) {
                when (selectedTab) {
                    RoomTab.QUEUE -> QueueTabContent(
                        room = room,
                        positionMs = positionMs,
                        durationMs = durationMs,
                        isActuallyPlaying = isActuallyPlaying,
                        isBuffering = isBuffering,
                        canControlPlayback = canControlPlayback,
                        imageLoader = imageLoader,
                        onTogglePlayPause = onTogglePlayPause,
                        onSeek = onSeek,
                        onSkipNext = onSkipNext,
                        onSkipPrevious = onSkipPrevious,
                        onOpenDiscover = { selectedTab = RoomTab.DISCOVER },
                        onOpenLyrics = {
                            showLyricsSheet = true
                            onLoadLyrics(false)
                        },
                        lyricsState = lyricsState,
                        isLyricsRomanized = room.currentTrack?.id?.let { it in romanizedTrackIds } == true,
                        karaokeSweepEnabled = karaokeSweepEnabled,
                        sleepTimerState = sleepTimerState,
                        onOpenSleepTimer = { showSleepTimerSheet = true },
                        onToggleAutoplay = onToggleAutoplay,
                        onCycleRepeat = onCycleRepeat,
                        onShuffleQueue = onShuffleQueue,
                        onClearQueue = onClearQueue,
                        onToggleTrackLike = onToggleTrackLike,
                        onMoveTrackInQueue = onMoveTrackInQueue,
                        onPlayTrackNow = onPlayTrackNow,
                        onAddTrackToQueue = onAddTrackToQueue,
                        onRemoveTrackFromQueue = onRemoveTrackFromQueue,
                        likedTrackIds = likedTrackIds,
                        onToggleSongLike = onToggleSongLike,
                        onOpenArtist = onOpenArtist,
                        onShareToChat = onShareTrackToChat,
                        onSaveToDevice = onSaveToDevice,
                        onDownloadTrack = onDownloadTrack,
                        onRemoveDownload = onRemoveDownload,
                        completedDownloadIds = completedDownloadIds,
                        downloadingIds = downloadingIds
                    )

                    RoomTab.DISCOVER -> DiscoverTabContent(
                        ytMusicStatus = ytMusicStatus,
                        ytMusicError = ytMusicError,
                        isSyncingYtm = isSyncingYtm,
                        likedSongs = likedSongs,
                        playlists = playlists,
                        playlistDetailState = playlistDetailState,
                        listenAgain = listenAgain,
                        recentlyPlayed = recentlyPlayed,
                        homeFeedState = homeFeedState,
                        onSelectHomeMoodChip = onSelectHomeMoodChip,
                        searchQuery = searchQuery,
                        searchHistory = searchHistory,
                        searchResults = searchResults,
                        searchArtists = searchArtists,
                        searchPinnedArtist = searchPinnedArtist,
                        searchError = searchError,
                        isSearching = isSearching,
                        imageLoader = imageLoader,
                        onSearchQueryChange = onSearchQueryChange,
                        onSubmitSearchQuery = onSubmitSearchQuery,
                        onRemoveSearchHistoryItem = onRemoveSearchHistoryItem,
                        onClearSearchHistory = onClearSearchHistory,
                        onConnectYouTubeMusic = onConnectYouTubeMusic,
                        onRefreshYouTubeMusic = onRefreshYouTubeMusic,
                        onPlayTrackNow = onPlayTrackNow,
                        onAddTrackToQueue = onAddTrackToQueue,
                        onOpenPlaylist = onOpenPlaylist,
                        onClosePlaylist = onClosePlaylist,
                        onRetryPlaylist = onRetryPlaylist,
                        onPlayAllFromPlaylist = onPlayAllFromPlaylist,
                        onQueueAllFromPlaylist = onQueueAllFromPlaylist,
                        likedTrackIds = likedTrackIds,
                        onToggleSongLike = onToggleSongLike,
                        onOpenArtist = onOpenArtist,
                        onOpenArtistChannel = onOpenArtistChannel,
                        onShareToChat = onShareTrackToChat,
                        onSaveToDevice = onSaveToDevice,
                        completedDownloadIds = completedDownloadIds,
                        downloadingIds = downloadingIds,
                        extraBottomPadding = if (room.currentTrack != null && !roomThemeTokens.isMinimalStyle) 78.dp else 0.dp
                    )

                    RoomTab.LIBRARY -> RoomLibraryTabContent(
                        likedSongs = likedSongs,
                        playlists = playlists,
                        subscribedArtists = subscribedArtists,
                        playlistDetailState = playlistDetailState,
                        isSyncing = isSyncingYtm,
                        imageLoader = imageLoader,
                        onRefresh = onRefreshYouTubeMusic,
                        onPlayTrackNow = onPlayTrackNow,
                        onAddTrackToQueue = onAddTrackToQueue,
                        onOpenPlaylist = onOpenPlaylist,
                        onClosePlaylist = onClosePlaylist,
                        onRetryPlaylist = onRetryPlaylist,
                        onPlayAllFromPlaylist = onPlayAllFromPlaylist,
                        onQueueAllFromPlaylist = onQueueAllFromPlaylist,
                        onOpenArtistChannel = onOpenArtistChannel,
                        onShareToChat = onShareTrackToChat,
                        onSaveToDevice = onSaveToDevice,
                        completedDownloadIds = completedDownloadIds,
                        downloadingIds = downloadingIds,
                        extraBottomPadding = if (room.currentTrack != null && !roomThemeTokens.isMinimalStyle) 78.dp else 0.dp
                    )

                    RoomTab.CHAT -> com.listen.samebeat.ui.components.RoomChatView(
                        room = room,
                        currentUid = currentUserUid,
                        isPlaying = isActuallyPlaying,
                        recentEmojis = recentEmojis,
                        bottomDockPadding = 0.dp,
                        imageLoader = imageLoader,
                        onSendChat = onSendChat,
                        onToggleReaction = onToggleReaction,
                        onDeleteMessage = onDeleteChatMessage,
                        onRecordRecentEmoji = onRecordEmoji,
                        onTypingChanged = onChatTypingChanged,
                        onTogglePlayPause = onTogglePlayPause,
                        onOpenPlayerTab = { selectedTab = RoomTab.QUEUE },
                        onPlayTrackNow = onPlayTrackNow,
                        onQueueTrack = { track -> onAddTrackToQueue(track, false) },
                        hiddenMessageIds = hiddenChatMessageIds,
                        onEditMessage = onEditChatMessage,
                        onHideMessageForMe = onHideChatMessageForMe,
                        onRetryMessage = onRetryChatMessage,
                        onDismissFailedMessage = onDismissFailedChatMessage,
                        onSkipPrevious = onSkipPrevious,
                        onSkipNext = onSkipNext,
                        canControlPlayback = canControlPlayback,
                        gifRepository = gifRepository,
                        onSendGif = onSendGif,
                        onSendSticker = onSendSticker,
                        onSendRemoteSticker = onSendRemoteSticker,
                        onSendImageUri = onSendImageUri,
                        onShowChatMessage = onShowChatMessage,
                        isHost = isHost,
                        onOpenCreatePoll = { showCreatePollSheet = true },
                        onVotePoll = onVotePoll,
                        onClosePoll = onClosePoll,
                        onDeletePoll = onDeletePoll,
                        onRestrictedPlaybackTap = onRestrictedPlaybackTap
                    )
                }

                // Floating mini-player (Discover & Library ONLY) + bottom dock for Midnight Aurora & Liquid Glass
                if (selectedTab != RoomTab.CHAT && !roomThemeTokens.isMinimalStyle) {
                    val miniPlayerTrack = room.currentTrack
                    val showRoomMiniPlayer = miniPlayerTrack != null &&
                        (selectedTab == RoomTab.DISCOVER || selectedTab == RoomTab.LIBRARY)
                    com.listen.samebeat.ui.components.SameBeatBottomChromeContainer(
                        modifier = Modifier.align(Alignment.BottomCenter),
                        includeNavigationBarInset = false
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (showRoomMiniPlayer && miniPlayerTrack != null) {
                                com.listen.samebeat.ui.components.PersistentMiniPlayerBar(
                                    track = miniPlayerTrack,
                                    isPlaying = isActuallyPlaying,
                                    isBuffering = isBuffering,
                                    positionMs = positionMs,
                                    durationMs = durationMs,
                                    activeRoomCode = room.code,
                                    imageLoader = imageLoader,
                                    onExpand = { selectedTab = RoomTab.QUEUE },
                                    onSkipPrevious = onSkipPrevious,
                                    onTogglePlayPause = onTogglePlayPause,
                                    onSkipNext = onSkipNext,
                                    isDownloaded = miniPlayerTrack.id in completedDownloadIds,
                                    isDownloading = miniPlayerTrack.id in downloadingIds
                                )
                            }
                            FloatingRoomBottomDock(
                                selectedTab = selectedTab,
                                onSelectTab = { selectedTab = it },
                                showLibraryTab = isMusicAccountConnected
                            )
                        }
                    }
                }
            }

            // Solid docked edge-to-edge chrome in Minimal Pro (never clips Play button or last row)
            if (roomThemeTokens.isMinimalStyle && selectedTab != RoomTab.CHAT) {
                val miniPlayerTrack = room.currentTrack
                val showRoomMiniPlayer = miniPlayerTrack != null &&
                    (selectedTab == RoomTab.DISCOVER || selectedTab == RoomTab.LIBRARY)
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (showRoomMiniPlayer && miniPlayerTrack != null) {
                        com.listen.samebeat.ui.components.PersistentMiniPlayerBar(
                            track = miniPlayerTrack,
                            isPlaying = isActuallyPlaying,
                            isBuffering = isBuffering,
                            positionMs = positionMs,
                            durationMs = durationMs,
                            activeRoomCode = room.code,
                            imageLoader = imageLoader,
                            onExpand = { selectedTab = RoomTab.QUEUE },
                            onSkipPrevious = onSkipPrevious,
                            onTogglePlayPause = onTogglePlayPause,
                            onSkipNext = onSkipNext,
                            isDownloaded = miniPlayerTrack.id in completedDownloadIds,
                            isDownloading = miniPlayerTrack.id in downloadingIds
                        )
                    }
                    FloatingRoomBottomDock(
                        selectedTab = selectedTab,
                        onSelectTab = { selectedTab = it },
                        showLibraryTab = isMusicAccountConnected
                    )
                }
            }

            if (selectedTab == RoomTab.CHAT) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = if (roomThemeTokens.isMinimalStyle) 0.dp else 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    FloatingRoomBottomDock(
                        selectedTab = selectedTab,
                        onSelectTab = { selectedTab = it },
                        showLibraryTab = isMusicAccountConnected
                    )
                }
            }
        }

        if (showLyricsSheet) {
            LyricsBottomSheet(
                track = room.currentTrack,
                lyricsState = lyricsState,
                positionMs = positionMs,
                isPlaying = isActuallyPlaying,
                isBuffering = isBuffering,
                lyricsFontScale = lyricsFontScale,
                imageLoader = imageLoader,
                onSeek = onSeek,
                onRetryFetch = { onLoadLyrics(true) },
                onSelectProvider = onSelectLyricsProvider,
                onAdjustSyncOffset = onAdjustLyricsOffset,
                onResetSyncOffset = onResetLyricsOffset,
                onRestoreManualLyrics = onRestoreManualLyrics,
                onReplaceManualWithPreview = onReplaceManualWithPreview,
                onSaveManualLyrics = onSaveManualLyrics,
                isRomanized = room.currentTrack?.id?.let { it in romanizedTrackIds } == true,
                onToggleRomanized = { room.currentTrack?.id?.let(onToggleLyricsRomanization) },
                karaokeSweepEnabled = karaokeSweepEnabled,
                onDismiss = { showLyricsSheet = false }
            )
        }

        if (showSleepTimerSheet) {
            com.listen.samebeat.ui.components.SleepTimerBottomSheet(
                state = sleepTimerState,
                onSelectMinutes = onSetSleepTimerMinutes,
                onSelectEndOfTrack = onSetSleepTimerEndOfTrack,
                onTurnOff = onCancelSleepTimer,
                onDismiss = { showSleepTimerSheet = false }
            )
        }

        if (showMembersSheet) {
            RoomMembersSheet(
                room = room,
                currentUserUid = currentUserUid,
                imageLoader = imageLoader,
                onInviteFriends = { onShareInvite(room.code) },
                onSelectPlaybackMode = onSelectPlaybackMode,
                onSetMemberPlaybackAllowed = onSetMemberPlaybackAllowed,
                onKickMember = onKickMember,
                onBlockMember = onBlockMember,
                onUnblockMember = onUnblockMember,
                onTransferHost = onTransferHost,
                onDismiss = { showMembersSheet = false }
            )
        }

        if (showCreatePollSheet && isHost) {
            CreateRoomPollSheet(
                onCreatePoll = { question, options ->
                    onCreatePoll(question, options) { showCreatePollSheet = false }
                },
                onDismiss = { showCreatePollSheet = false }
            )
        }
    }
}

@Composable
private fun RoomTopBar(
    roomCode: String,
    elapsedSec: Long,
    isPasswordProtected: Boolean,
    isPlaying: Boolean,
    isBuffering: Boolean,
    activeMemberCount: Int,
    totalMemberCount: Int,
    isHost: Boolean,
    currentTrack: Track?,
    isDownloaded: Boolean,
    isDownloading: Boolean,
    sleepTimerLabel: String?,
    onBack: () -> Unit,
    onShareInvite: () -> Unit,
    onCopyRoomCode: () -> Unit,
    onOpenRoomMembers: () -> Unit,
    onOpenCreatePoll: () -> Unit,
    onOpenEqualizer: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    onShareToChat: (Track) -> Unit,
    onAddToPlaylist: (Track) -> Unit,
    onDownloadTrack: (Track) -> Unit,
    onRemoveDownload: (Track) -> Unit,
    onSaveToDevice: ((Track) -> Unit)? = null,
    onOpenSettings: () -> Unit
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        IconButton(onClick = onBack, modifier = Modifier.size(34.dp)) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "Back",
                tint = SameBeatColors.PrimaryText
            )
        }

        // Centered Live Room Pill: ◎ [🔒] SB-7K2M9 • LIVE • 04:12 (tap to copy exact room code only)
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.Center
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(SameBeatColors.SurfaceCard)
                    .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(999.dp))
                    .clickable {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("Room code", roomCode))
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onCopyRoomCode()
                    }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                com.listen.samebeat.ui.components.LiveSameBeatLogo(
                    size = 18.dp,
                    isPlaying = isPlaying,
                    isBuffering = isBuffering,
                    showHaloRings = true
                )
                if (isPasswordProtected) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = "Password protected room",
                        tint = SameBeatColors.AuroraCyan,
                        modifier = Modifier.size(12.dp)
                    )
                }
                Text(
                    text = "$roomCode • ${formatElapsedTimer(elapsedSec)}",
                    color = SameBeatColors.PrimaryText,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Live tappable member count badge (opens RoomMembersSheet)
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(SameBeatColors.SurfaceCard)
                .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(999.dp))
                .clickable(onClick = onOpenRoomMembers)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF10B981))
            )
            Text(
                text = activeMemberCount.toString(),
                color = SameBeatColors.PrimaryText,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            com.listen.samebeat.ui.components.NowPlayingOverflowMenuButton(
                currentTrack = currentTrack,
                isDownloaded = isDownloaded,
                isDownloading = isDownloading,
                onOpenEqualizer = onOpenEqualizer,
                onAddToPlaylist = onAddToPlaylist,
                onDownloadTrack = onDownloadTrack,
                onRemoveDownload = onRemoveDownload,
                sleepTimerLabel = sleepTimerLabel,
                onOpenSleepTimer = onOpenSleepTimer,
                onShareToChat = onShareToChat,
                onSaveToDevice = onSaveToDevice,
                roomMemberCount = totalMemberCount,
                onOpenRoomMembers = onOpenRoomMembers,
                onOpenCreatePoll = if (isHost) onOpenCreatePoll else null
            )
            IconButton(onClick = onOpenSettings, modifier = Modifier.size(34.dp)) {
                Icon(
                    imageVector = Icons.Rounded.Settings,
                    contentDescription = "Room Settings",
                    tint = SameBeatColors.PrimaryText,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun QueueTabContent(
    room: RoomState,
    positionMs: Long,
    durationMs: Long,
    isActuallyPlaying: Boolean,
    isBuffering: Boolean,
    canControlPlayback: Boolean = true,
    imageLoader: ImageLoader,
    onTogglePlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onOpenDiscover: () -> Unit,
    onOpenLyrics: () -> Unit,
    lyricsState: com.listen.samebeat.data.lyrics.LyricsUiState = com.listen.samebeat.data.lyrics.LyricsUiState.Idle,
    isLyricsRomanized: Boolean = false,
    karaokeSweepEnabled: Boolean = true,
    sleepTimerState: com.listen.samebeat.playback.SleepTimerState,
    onOpenSleepTimer: () -> Unit,
    onToggleAutoplay: () -> Unit,
    onCycleRepeat: () -> Unit,
    onShuffleQueue: () -> Unit,
    onClearQueue: () -> Unit,
    onToggleTrackLike: (String) -> Unit,
    onMoveTrackInQueue: (Int, Int) -> Unit,
    onPlayTrackNow: (Track) -> Unit,
    onAddTrackToQueue: (Track, Boolean) -> Unit,
    onRemoveTrackFromQueue: (Int) -> Unit,
    likedTrackIds: Set<String> = emptySet(),
    onToggleSongLike: (Track) -> Unit = {},
    onOpenArtist: (Track) -> Unit = {},
    onShareToChat: ((Track) -> Unit)? = null,
    onSaveToDevice: ((Track) -> Unit)? = null,
    onDownloadTrack: (Track) -> Unit = {},
    onRemoveDownload: (Track) -> Unit = {},
    completedDownloadIds: Set<String> = emptySet(),
    downloadingIds: Set<String> = emptySet()
) {
    val listState = rememberLazyListState()
    val haptics = LocalHapticFeedback.current
    var localEntries by remember {
        mutableStateOf(com.listen.samebeat.ui.components.QueueDragMath.assignStableKeys(room.queue))
    }
    var draggingKey by remember { mutableStateOf<String?>(null) }
    var initialDragIndex by remember { mutableStateOf<Int?>(null) }
    var currentDragIndex by remember { mutableStateOf<Int?>(null) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    var itemHeightPx by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(room.queue, draggingKey) {
        if (draggingKey == null) {
            localEntries = com.listen.samebeat.ui.components.QueueDragMath.assignStableKeys(room.queue)
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 18.dp,
            end = 18.dp,
            top = 4.dp,
            bottom = if (LocalSameBeatTheme.current.isMinimalStyle) 28.dp else 92.dp
        ),
        verticalArrangement = Arrangement.spacedBy(0.dp)
    ) {
        // Large Rounded Midnight Aurora Now Playing Card (Audio-Only, NOT draggable)
        item(key = "now_playing_card") {
            AuroraNowPlayingCard(
                track = room.currentTrack,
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
                isLiked = room.currentTrack != null && likedTrackIds.contains(room.currentTrack.id),
                onToggleLike = onToggleSongLike,
                onArtistClick = onOpenArtist,
                isDownloaded = room.currentTrack != null && room.currentTrack.id in completedDownloadIds,
                isDownloading = room.currentTrack != null && room.currentTrack.id in downloadingIds,
                onDownloadTrack = onDownloadTrack,
                onRemoveDownload = onRemoveDownload,
                canControlPlayback = canControlPlayback
            )
            Spacer(modifier = Modifier.height(12.dp))
        }

        // Shared 3-Line Fog-Blend Lyrics Strip (identical to Solo Full Now Playing)
        if (room.currentTrack != null) {
            item(key = "room_lyrics_strip_card") {
                com.listen.samebeat.ui.components.ThreeLineLyricsStripCard(
                    track = room.currentTrack,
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

        // Frosted "Up Next" Header & Queue Controls Card Top
        item(key = "up_next_header") {
            val headerShape = if (localEntries.isEmpty()) {
                RoundedCornerShape(22.dp)
            } else {
                RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .let { mod ->
                        val qTokens = LocalSameBeatTheme.current
                        if (qTokens.isMinimalStyle) {
                            mod
                                .clip(headerShape)
                                .background(qTokens.surfaceCard)
                        } else {
                            mod
                                .clip(headerShape)
                                .background(SameBeatColors.SurfaceCard)
                                .border(1.dp, SameBeatColors.BorderSubtle, headerShape)
                        }
                    }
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

                // Compact Queue Controls Row (Autoplay, Repeat, Shuffle, Clear)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer { alpha = if (canControlPlayback) 1f else 0.52f }
                        .clip(RoundedCornerShape(14.dp))
                        .background(SameBeatColors.ElevatedSurface)
                        .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(14.dp))
                        .padding(horizontal = 4.dp, vertical = 4.dp),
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
                            text = "Add songs from Discover to build the room playlist",
                            color = SameBeatColors.SecondaryText,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }

        // Reorderable Up Next Queue Rows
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
                        if (size.height > 0) {
                            itemHeightPx = size.height.toFloat()
                        }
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
                QueueTrackRow(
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
                                    val swapTarget = com.listen.samebeat.ui.components.QueueDragMath.computeSwapTarget(
                                        currentIndex = liveIdx,
                                        dragOffsetPx = dragOffsetY,
                                        itemHeightPx = itemHeightPx,
                                        totalItems = localEntries.size
                                    )
                                    if (swapTarget != liveIdx) {
                                        val delta = swapTarget - liveIdx
                                        localEntries = com.listen.samebeat.ui.components.QueueDragMath.moveItem(
                                            localEntries,
                                            liveIdx,
                                            swapTarget
                                        )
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
                                localEntries = com.listen.samebeat.ui.components.QueueDragMath.assignStableKeys(room.queue)
                            }
                        )
                    },
                    onClick = { onPlayTrackNow(entry.track) },
                    onPlayNext = { onAddTrackToQueue(entry.track, true) },
                    onMoveUp = { onMoveTrackInQueue(index, index - 1) },
                    onMoveDown = { onMoveTrackInQueue(index, index + 1) },
                    onRemove = { onRemoveTrackFromQueue(index) },
                    onShareToChat = onShareToChat?.let { cb -> { cb(entry.track) } },
                    onSaveToDevice = onSaveToDevice?.let { cb -> { cb(entry.track) } },
                    isDownloaded = entry.track.id in completedDownloadIds,
                    isDownloading = entry.track.id in downloadingIds
                )
            }
        }
    }
}

@Composable
private fun ControlChip(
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
private fun QueueTrackRow(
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
    onShareToChat: (() -> Unit)? = null,
    onSaveToDevice: (() -> Unit)? = null,
    isDownloaded: Boolean = false,
    isDownloading: Boolean = false
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = dragHandleModifier
                .size(width = 28.dp, height = 40.dp),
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
                com.listen.samebeat.ui.components.DownloadedTrackBadge(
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
            val roomMenuTokens = LocalSameBeatTheme.current
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
                containerColor = if (roomMenuTokens.isGlassStyle) Color.Transparent else roomMenuTokens.menuSurface,
                modifier = Modifier.sameBeatGlassPopupSurface(RoundedCornerShape(16.dp), roomMenuTokens)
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
                            menuExpanded = false
                            onShareToChat()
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
                            menuExpanded = false
                            onSaveToDevice()
                        }
                    )
                }
                if (index > 0) {
                    DropdownMenuItem(
                        text = { Text("Move up", color = SameBeatColors.PrimaryText) },
                        onClick = {
                            menuExpanded = false
                            onMoveUp()
                        }
                    )
                }
                if (index < totalCount - 1) {
                    DropdownMenuItem(
                        text = { Text("Move down", color = SameBeatColors.PrimaryText) },
                        onClick = {
                            menuExpanded = false
                            onMoveDown()
                        }
                    )
                }
                DropdownMenuItem(
                    text = { Text("Remove", color = SameBeatColors.DangerCoral) },
                    onClick = {
                        menuExpanded = false
                        onRemove()
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun DiscoverTabContent(
    ytMusicStatus: YtMusicStatus,
    ytMusicError: String?,
    isSyncingYtm: Boolean,
    likedSongs: List<Track>,
    playlists: List<PlaylistSummary>,
    playlistDetailState: PlaylistDetailState?,
    listenAgain: List<Track>,
    recentlyPlayed: List<Track> = emptyList(),
    homeFeedState: com.listen.samebeat.ui.SameBeatViewModel.HomeFeedUiState = com.listen.samebeat.ui.SameBeatViewModel.HomeFeedUiState(),
    onSelectHomeMoodChip: (com.listen.samebeat.data.model.HomeMoodChip) -> Unit = {},
    searchQuery: String,
    searchHistory: List<String>,
    searchResults: List<Track>,
    searchArtists: List<com.listen.samebeat.data.model.SimilarArtistItem> = emptyList(),
    searchPinnedArtist: com.listen.samebeat.data.model.SimilarArtistItem? = null,
    searchError: String?,
    isSearching: Boolean,
    imageLoader: ImageLoader,
    onSearchQueryChange: (String) -> Unit,
    onSubmitSearchQuery: (String) -> Unit,
    onRemoveSearchHistoryItem: (String) -> Unit,
    onClearSearchHistory: () -> Unit,
    onConnectYouTubeMusic: () -> Unit,
    onRefreshYouTubeMusic: () -> Unit,
    onPlayTrackNow: (Track) -> Unit,
    onAddTrackToQueue: (Track, Boolean) -> Unit,
    onOpenPlaylist: (PlaylistSummary) -> Unit,
    onClosePlaylist: () -> Unit,
    onRetryPlaylist: () -> Unit,
    onPlayAllFromPlaylist: (List<Track>, String, Boolean) -> Unit,
    onQueueAllFromPlaylist: (List<Track>, String) -> Unit,
    likedTrackIds: Set<String> = emptySet(),
    onToggleSongLike: (Track) -> Unit = {},
    onOpenArtist: (Track) -> Unit = {},
    onOpenArtistChannel: (String, String) -> Unit = { _, _ -> },
    onShareToChat: ((Track) -> Unit)? = null,
    onSaveToDevice: ((Track) -> Unit)? = null,
    completedDownloadIds: Set<String> = emptySet(),
    downloadingIds: Set<String> = emptySet(),
    extraBottomPadding: androidx.compose.ui.unit.Dp = 0.dp
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val focusManager = LocalFocusManager.current
    var showAllLiked by remember { mutableStateOf(false) }
    var optionsTrack by remember { mutableStateOf<Track?>(null) }
    var isSearchFocused by remember { mutableStateOf(false) }

    if (playlistDetailState != null) {
        PlaylistDetailView(
            state = playlistDetailState,
            imageLoader = imageLoader,
            onBack = onClosePlaylist,
            onRetry = onRetryPlaylist,
            onPlayAll = { tracks -> onPlayAllFromPlaylist(tracks, playlistDetailState.playlist.title, false) },
            onShuffleAll = { tracks -> onPlayAllFromPlaylist(tracks, playlistDetailState.playlist.title, true) },
            onQueueAll = { tracks -> onQueueAllFromPlaylist(tracks, playlistDetailState.playlist.title) },
            onPlayTrackNow = onPlayTrackNow,
            onOpenTrackOptions = { optionsTrack = it },
            completedDownloadIds = completedDownloadIds,
            downloadingIds = downloadingIds
        )
    } else {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 116.dp + extraBottomPadding),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Search Bar
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(SameBeatColors.SurfaceCard)
                    .border(
                        1.dp,
                        if (isSearchFocused) SameBeatColors.AuroraCyan.copy(alpha = 0.6f)
                        else SameBeatColors.BorderSubtle,
                        RoundedCornerShape(999.dp)
                    )
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = "Search",
                    tint = if (isSearchFocused) SameBeatColors.AuroraCyan else SameBeatColors.SecondaryText,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Box(modifier = Modifier.weight(1f)) {
                    if (searchQuery.isEmpty()) {
                        Text(
                            text = "Search songs, artists, lyrics",
                            color = SameBeatColors.SecondaryText,
                            fontSize = 14.sp,
                            maxLines = 1
                        )
                    }
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = onSearchQueryChange,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(
                            onSearch = {
                                if (searchQuery.isNotBlank()) {
                                    onSubmitSearchQuery(searchQuery)
                                    focusManager.clearFocus()
                                }
                            }
                        ),
                        textStyle = TextStyle(
                            color = SameBeatColors.PrimaryText,
                            fontSize = 14.5.sp
                        ),
                        cursorBrush = SolidColor(SameBeatColors.AuroraCyan),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { isSearchFocused = it.isFocused }
                    )
                }
                if (isSearching || isSyncingYtm) {
                    CircularProgressIndicator(
                        color = SameBeatColors.AuroraCyan,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                } else if (searchQuery.isNotEmpty()) {
                    IconButton(
                        onClick = { onSearchQueryChange("") },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Clear search",
                            tint = SameBeatColors.SecondaryText,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                } else if (ytMusicStatus == YtMusicStatus.CONNECTED && searchQuery.isBlank()) {
                    IconButton(onClick = onRefreshYouTubeMusic, modifier = Modifier.size(28.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Refresh library",
                            tint = SameBeatColors.AuroraCyan,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        // Recent Search History (shown when search field is focused & empty)
        if (isSearchFocused && searchQuery.isEmpty() && searchHistory.isNotEmpty()) {
            item(key = "recent_searches_card") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(SameBeatColors.SurfaceCard)
                        .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(18.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Recent searches",
                            color = SameBeatColors.SecondaryText,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                        Text(
                            text = "Clear all",
                            color = SameBeatColors.AuroraCyan,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onClearSearchHistory() }
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }

                    searchHistory.forEach { pastQuery ->
                        androidx.compose.runtime.key(pastQuery) {
                            val dismissState = rememberSwipeToDismissBoxState(
                                confirmValueChange = { value ->
                                    if (value == SwipeToDismissBoxValue.EndToStart) {
                                        onRemoveSearchHistoryItem(pastQuery)
                                        true
                                    } else {
                                        false
                                    }
                                }
                            )
                            SwipeToDismissBox(
                                state = dismissState,
                                enableDismissFromStartToEnd = false,
                                enableDismissFromEndToStart = true,
                                backgroundContent = {
                                    val showSwipeBg =
                                        dismissState.dismissDirection == SwipeToDismissBoxValue.EndToStart ||
                                            dismissState.targetValue == SwipeToDismissBoxValue.EndToStart
                                    if (showSwipeBg) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(SameBeatColors.DangerCoral.copy(alpha = 0.18f))
                                                .padding(end = 14.dp),
                                            contentAlignment = Alignment.CenterEnd
                                        ) {
                                            Text(
                                                text = "Remove",
                                                color = SameBeatColors.DangerCoral,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }
                                }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(SameBeatColors.SurfaceCard)
                                        .clickable {
                                            onSubmitSearchQuery(pastQuery)
                                            focusManager.clearFocus()
                                        }
                                        .padding(horizontal = 6.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.History,
                                        contentDescription = null,
                                        tint = SameBeatColors.SecondaryText,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        text = pastQuery,
                                        color = SameBeatColors.PrimaryText,
                                        fontSize = 14.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = { onRemoveSearchHistoryItem(pastQuery) },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = "Remove recent search",
                                            tint = SameBeatColors.SecondaryText,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Private YouTube Music Connector / Error / Reconnect Banner
        if (ytMusicStatus != YtMusicStatus.CONNECTED || !ytMusicError.isNullOrBlank()) {
            item {
                val isErrorOrExpired = ytMusicStatus == YtMusicStatus.EXPIRED || !ytMusicError.isNullOrBlank()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(SameBeatColors.SurfaceCard)
                        .border(
                            1.dp,
                            if (isErrorOrExpired) SameBeatColors.DangerCoral.copy(alpha = 0.55f)
                            else SameBeatColors.CyanBorder,
                            RoundedCornerShape(18.dp)
                        )
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = when {
                            ytMusicStatus == YtMusicStatus.EXPIRED -> "Music account session expired"
                            !ytMusicError.isNullOrBlank() -> "Couldn't sync music library"
                            else -> "Connect your music account"
                        },
                        color = SameBeatColors.PrimaryText,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.5.sp,
                        maxLines = 1
                    )
                    Text(
                        text = ytMusicError
                            ?: "Load your private Liked songs, playlists & listening history. Cookies stay encrypted on your device.",
                        color = SameBeatColors.SecondaryText,
                        fontSize = 12.sp
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(SameBeatColors.AuroraCyan)
                                .clickable(onClick = onConnectYouTubeMusic)
                                .padding(horizontal = 16.dp, vertical = 7.dp)
                        ) {
                            Text(
                                text = if (isErrorOrExpired) "Reconnect" else "Connect",
                                color = SameBeatColors.Background,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.5.sp,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        if (ytMusicStatus == YtMusicStatus.CONNECTED && !ytMusicError.isNullOrBlank()) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(SameBeatColors.ElevatedSurface)
                                    .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(999.dp))
                                    .clickable(onClick = onRefreshYouTubeMusic)
                                    .padding(horizontal = 14.dp, vertical = 7.dp)
                            ) {
                                Text(
                                    text = "Retry",
                                    color = SameBeatColors.PrimaryText,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 12.5.sp,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }
        }

        // Search Results Mode (Song-first + Artist Channels parity with Solo Search)
        if (searchQuery.isNotBlank()) {
            if (!searchError.isNullOrBlank()) {
                item(key = "room_search_err") {
                    Text(
                        text = searchError,
                        color = SameBeatColors.SecondaryText,
                        fontSize = 13.sp
                    )
                }
            } else {
                if (searchPinnedArtist != null) {
                    item(key = "room_search_pinned_artist_hdr") {
                        Text(
                            text = "Top Artist",
                            color = SameBeatColors.SecondaryText,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    item(key = "room_search_pinned_${searchPinnedArtist.channelId}") {
                        SearchArtistCardRow(
                            artist = searchPinnedArtist,
                            isHighlighted = true,
                            imageLoader = imageLoader,
                            onClick = { onOpenArtistChannel(searchPinnedArtist.channelId, searchPinnedArtist.name) }
                        )
                    }
                }
                if (searchResults.isNotEmpty()) {
                    item(key = "room_search_songs_hdr") {
                        Text(
                            text = "Songs",
                            color = SameBeatColors.PrimaryText,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    items(searchResults, key = { "sr_${it.id}" }) { track ->
                        DiscoverTrackListRow(
                            track = track,
                            imageLoader = imageLoader,
                            onPlay = { onPlayTrackNow(track) },
                            onAdd = { onAddTrackToQueue(track, false) },
                            onMoreOptions = { optionsTrack = track }
                        )
                    }
                }
                val otherArtists = searchArtists.filter { it.channelId != searchPinnedArtist?.channelId }
                if (otherArtists.isNotEmpty()) {
                    item(key = "room_search_artists_hdr") {
                        Text(
                            text = "Artists",
                            color = SameBeatColors.PrimaryText,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    items(otherArtists, key = { "room_sa_${it.channelId}" }) { artist ->
                        SearchArtistCardRow(
                            artist = artist,
                            isHighlighted = false,
                            imageLoader = imageLoader,
                            onClick = { onOpenArtistChannel(artist.channelId, artist.name) }
                        )
                    }
                }
            }
        } else {
            // Horizontally scrollable Mood Filter Chips (same shared component as Solo Home)
            if (homeFeedState.moodChips.isNotEmpty()) {
                item(key = "room_discover_mood_chips") {
                    com.listen.samebeat.ui.components.HomeMoodChipsRow(
                        chips = homeFeedState.moodChips,
                        selectedParams = homeFeedState.selectedMoodParams,
                        onSelectChip = onSelectHomeMoodChip
                    )
                }
            }

            // Recently Played strip (local Room history)
            if (recentlyPlayed.isNotEmpty()) {
                item(key = "room_recently_played") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Recently Played",
                            color = SameBeatColors.PrimaryText,
                            fontSize = 16.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(recentlyPlayed.take(15), key = { "room_rp_${it.id}" }) { track ->
                                Column(
                                    modifier = Modifier
                                        .width(120.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .combinedClickable(
                                            onClick = { onPlayTrackNow(track) },
                                            onLongClick = { optionsTrack = track }
                                        )
                                ) {
                                    SameBeatArtwork(
                                        url = track.thumbUrl,
                                        contentDescription = track.title,
                                        imageLoader = imageLoader,
                                        cornerRadius = 14.dp,
                                        modifier = Modifier
                                            .size(120.dp)
                                            .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(14.dp))
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = track.title,
                                        color = SameBeatColors.PrimaryText,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = track.artist,
                                        color = SameBeatColors.SecondaryText,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Rich Personalized Home Feed Sections (shared with Solo Home)
            if (homeFeedState.isLoading && homeFeedState.sections.isEmpty()) {
                item(key = "room_home_feed_skeleton") {
                    com.listen.samebeat.ui.components.HomeFeedSkeletonLoader()
                }
            } else if (homeFeedState.sections.isNotEmpty()) {
                items(homeFeedState.sections, key = { "room_hf_${it.id}" }) { section ->
                    com.listen.samebeat.ui.components.HomeFeedSectionBlock(
                        section = section,
                        imageLoader = imageLoader,
                        onPlayTrackNow = onPlayTrackNow,
                        onPlayAllTracks = { tracks, title -> onPlayAllFromPlaylist(tracks, title, false) },
                        onOpenTrackOptions = { optionsTrack = it },
                        onOpenPlaylist = onOpenPlaylist,
                        onOpenArtistChannel = onOpenArtistChannel,
                        completedDownloadIds = completedDownloadIds,
                        downloadingIds = downloadingIds
                    )
                }
            }

            // Liked Songs (real FEmusic_liked_videos)
            if (likedSongs.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Liked songs",
                            color = SameBeatColors.PrimaryText,
                            fontSize = 16.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                        Text(
                            text = if (showAllLiked) "Show less" else "See all",
                            color = SameBeatColors.AuroraCyan,
                            fontSize = 12.5.sp,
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
                            onAdd = { onAddTrackToQueue(track, false) },
                            onMoreOptions = { optionsTrack = track }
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
                                        .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(16.dp))
                                        .combinedClickable(
                                            onClick = { onAddTrackToQueue(track, false) },
                                            onLongClick = { optionsTrack = track }
                                        )
                                        .padding(8.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .aspectRatio(1f)
                                    ) {
                                        SameBeatArtwork(
                                            url = track.thumbUrl,
                                            contentDescription = track.title,
                                            imageLoader = imageLoader,
                                            cornerRadius = 11.dp,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .padding(4.dp)
                                                .size(26.dp)
                                                .clip(CircleShape)
                                                .background(Color(0xB8000000))
                                                .border(0.8.dp, Color.White.copy(alpha = 0.24f), CircleShape)
                                                .clickable { optionsTrack = track },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.MoreVert,
                                                contentDescription = "Song options",
                                                tint = Color.White,
                                                modifier = Modifier.size(15.dp)
                                            )
                                        }
                                    }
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
            }

            // Your Playlists (real YouTube Music FEmusic_library_playlists)
            if (playlists.isNotEmpty()) {
                item {
                    Text(
                        text = "Your Playlists",
                        color = SameBeatColors.PrimaryText,
                        fontSize = 16.5.sp,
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
                                    .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(16.dp))
                                    .clickable { onOpenPlaylist(pl) }
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                SameBeatArtwork(
                                    url = pl.thumbUrl,
                                    contentDescription = pl.title,
                                    imageLoader = imageLoader,
                                    cornerRadius = 10.dp,
                                    modifier = Modifier.size(50.dp)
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
                                        text = if (pl.trackCount > 0) "${pl.trackCount} songs" else "Tap to view",
                                        color = SameBeatColors.SecondaryText,
                                        fontSize = 12.sp,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 3-Column "Listen again" Grid (YouTube Music FEmusic_history + Local Room playback history)
            item {
                Text(
                    text = "Listen again",
                    color = SameBeatColors.PrimaryText,
                    fontSize = 16.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
            if (listenAgain.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(SameBeatColors.SurfaceCard)
                            .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(18.dp))
                            .padding(20.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Songs you play in SameBeat will appear here.",
                            color = SameBeatColors.SecondaryText,
                            fontSize = 12.5.sp
                        )
                    }
                }
            } else {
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
                                            .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(14.dp))
                                            .combinedClickable(
                                                onClick = { onPlayTrackNow(track) },
                                                onLongClick = { optionsTrack = track }
                                            )
                                            .padding(6.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .aspectRatio(1f)
                                        ) {
                                            SameBeatArtwork(
                                                url = track.thumbUrl,
                                                contentDescription = track.title,
                                                imageLoader = imageLoader,
                                                cornerRadius = 10.dp,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.TopEnd)
                                                    .padding(4.dp)
                                                    .size(24.dp)
                                                    .clip(CircleShape)
                                                    .background(Color(0xB8000000))
                                                    .border(0.8.dp, Color.White.copy(alpha = 0.24f), CircleShape)
                                                    .clickable { optionsTrack = track },
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.MoreVert,
                                                    contentDescription = "Song options",
                                                    tint = Color.White,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                            }
                                        }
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
    }

    // Midnight Aurora Song Options Bottom Sheet (Play now, Play next, Add to queue, Share song link)
    optionsTrack?.let { selected ->
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { optionsTrack = null },
            sheetState = sheetState,
            containerColor = SameBeatColors.SheetSurface,
            contentColor = SameBeatColors.PrimaryText
        ) {
            com.listen.samebeat.ui.components.ForceDarkDialogSystemBars()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SameBeatArtwork(
                        url = selected.thumbUrl,
                        contentDescription = selected.title,
                        imageLoader = imageLoader,
                        cornerRadius = 12.dp,
                        modifier = Modifier.size(50.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = selected.title,
                            color = SameBeatColors.PrimaryText,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = selected.artist.ifBlank { "Unknown Artist" },
                            color = SameBeatColors.SecondaryText,
                            fontSize = 12.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                HorizontalDivider(color = SameBeatColors.BorderSubtle, thickness = 1.dp)
                Spacer(modifier = Modifier.height(6.dp))

                SongOptionActionRow(
                    icon = Icons.Rounded.PlayArrow,
                    label = "Play now",
                    accent = SameBeatColors.AuroraCyan,
                    onClick = {
                        onPlayTrackNow(selected)
                        optionsTrack = null
                    }
                )
                SongOptionActionRow(
                    icon = Icons.Rounded.QueuePlayNext,
                    label = "Play next",
                    accent = SameBeatColors.AuroraEmerald,
                    onClick = {
                        onAddTrackToQueue(selected, true)
                        optionsTrack = null
                    }
                )
                SongOptionActionRow(
                    icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                    label = "Add to queue",
                    accent = SameBeatColors.AuroraLavender,
                    onClick = {
                        onAddTrackToQueue(selected, false)
                        optionsTrack = null
                    }
                )
                val isLikedSelected = likedTrackIds.contains(selected.id)
                SongOptionActionRow(
                    icon = if (isLikedSelected) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    label = if (isLikedSelected) "Remove from Liked Music" else "Like song",
                    accent = if (isLikedSelected) SameBeatColors.DangerCoral else SameBeatColors.PrimaryText,
                    onClick = {
                        onToggleSongLike(selected)
                        optionsTrack = null
                    }
                )
                SongOptionActionRow(
                    icon = Icons.Rounded.Person,
                    label = "Go to artist",
                    accent = SameBeatColors.AuroraCyan,
                    onClick = {
                        onOpenArtist(selected)
                        optionsTrack = null
                    }
                )
                if (onShareToChat != null) {
                    SongOptionActionRow(
                        icon = Icons.Rounded.ChatBubbleOutline,
                        label = "Share to chat",
                        accent = SameBeatColors.AuroraCyan,
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onShareToChat(selected)
                            optionsTrack = null
                        }
                    )
                }
                if (onSaveToDevice != null) {
                    SongOptionActionRow(
                        icon = Icons.Rounded.SaveAlt,
                        label = "Save to device",
                        accent = SameBeatColors.AuroraEmerald,
                        onClick = {
                            onSaveToDevice(selected)
                            optionsTrack = null
                        }
                    )
                }
                SongOptionActionRow(
                    icon = Icons.Rounded.Share,
                    label = "Share song link",
                    accent = SameBeatColors.PrimaryText,
                    onClick = {
                        val shareUrl = if (selected.id.startsWith("http")) {
                            selected.id
                        } else {
                            "https://music.youtube.com/watch?v=${selected.id}"
                        }
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, selected.title)
                            putExtra(Intent.EXTRA_TEXT, "${selected.title} — ${selected.artist}\n$shareUrl")
                        }
                        runCatching {
                            context.startActivity(Intent.createChooser(shareIntent, "Share song"))
                        }
                        optionsTrack = null
                    }
                )

                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun SongOptionActionRow(
    icon: ImageVector,
    label: String,
    accent: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = accent,
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.width(14.dp))
        Text(
            text = label,
            color = SameBeatColors.PrimaryText,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DiscoverTrackListRow(
    track: Track,
    imageLoader: ImageLoader,
    onPlay: () -> Unit,
    onAdd: () -> Unit,
    onMoreOptions: () -> Unit = {}
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(SameBeatColors.SurfaceCard)
            .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(14.dp))
            .combinedClickable(
                onClick = onPlay,
                onLongClick = onMoreOptions
            )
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
                tint = SameBeatColors.AuroraCyan
            )
        }
        IconButton(onClick = onMoreOptions, modifier = Modifier.size(34.dp)) {
            Icon(
                imageVector = Icons.Rounded.MoreVert,
                contentDescription = "Song options",
                tint = SameBeatColors.SecondaryText,
                modifier = Modifier.size(19.dp)
            )
        }
    }
}

/**
 * Strictly private Library tab inside ActiveRoomScreen.
 * Visible ONLY when the current user's own music account is connected on-device.
 * Reads exclusively from the local user's synced playlists, liked songs, and subscribed artists;
 * nothing here is ever uploaded to Firebase or shared with other room members.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RoomLibraryTabContent(
    likedSongs: List<Track>,
    playlists: List<PlaylistSummary>,
    subscribedArtists: List<com.listen.samebeat.data.model.SimilarArtistItem>,
    playlistDetailState: PlaylistDetailState?,
    isSyncing: Boolean,
    imageLoader: ImageLoader,
    onRefresh: () -> Unit,
    onPlayTrackNow: (Track) -> Unit,
    onAddTrackToQueue: (Track, Boolean) -> Unit,
    onOpenPlaylist: (PlaylistSummary) -> Unit,
    onClosePlaylist: () -> Unit,
    onRetryPlaylist: () -> Unit,
    onPlayAllFromPlaylist: (List<Track>, String, Boolean) -> Unit,
    onQueueAllFromPlaylist: (List<Track>, String) -> Unit,
    onOpenArtistChannel: (String, String) -> Unit,
    onShareToChat: ((Track) -> Unit)? = null,
    onSaveToDevice: ((Track) -> Unit)? = null,
    completedDownloadIds: Set<String>,
    downloadingIds: Set<String>,
    extraBottomPadding: androidx.compose.ui.unit.Dp = 0.dp
) {
    val haptics = LocalHapticFeedback.current
    var filter by remember { mutableStateOf("All") }
    var optionsTrack by remember { mutableStateOf<Track?>(null) }

    if (playlistDetailState != null) {
        PlaylistDetailView(
            state = playlistDetailState,
            imageLoader = imageLoader,
            onBack = onClosePlaylist,
            onRetry = onRetryPlaylist,
            onPlayAll = { tracks -> onPlayAllFromPlaylist(tracks, playlistDetailState.playlist.title, false) },
            onShuffleAll = { tracks -> onPlayAllFromPlaylist(tracks, playlistDetailState.playlist.title, true) },
            onQueueAll = { tracks -> onQueueAllFromPlaylist(tracks, playlistDetailState.playlist.title) },
            onPlayTrackNow = onPlayTrackNow,
            onOpenTrackOptions = { optionsTrack = it },
            completedDownloadIds = completedDownloadIds,
            downloadingIds = downloadingIds
        )
    } else {
        androidx.compose.material3.pulltorefresh.PullToRefreshBox(
            isRefreshing = isSyncing,
            onRefresh = onRefresh,
            modifier = Modifier.fillMaxSize()
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 116.dp + extraBottomPadding),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item(key = "room_lib_header") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Your Private Library",
                                color = SameBeatColors.PrimaryText,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                            Text(
                                text = "Only visible to you • tap any song to play or queue in room",
                                color = SameBeatColors.SecondaryText,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                // Filter chips: All | Playlists | Liked | Artists
                item(key = "room_lib_filters") {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(listOf("All", "Playlists", "Liked", "Artists")) { chip ->
                            val selected = filter == chip
                            Box(
                                modifier = Modifier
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
                                    .clickable { filter = chip }
                                    .padding(horizontal = 14.dp, vertical = 7.dp)
                            ) {
                                Text(
                                    text = chip,
                                    color = if (selected) SameBeatColors.AuroraCyan else SameBeatColors.SecondaryText,
                                    fontSize = 12.5.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                // Playlists
                if ((filter == "All" || filter == "Playlists") && playlists.isNotEmpty()) {
                    item(key = "room_lib_playlists_hdr") {
                        Text(
                            text = "Playlists",
                            color = SameBeatColors.PrimaryText,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    item(key = "room_lib_playlists_row") {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(playlists, key = { "rlib_pl_${it.id}" }) { pl ->
                                Column(
                                    modifier = Modifier
                                        .width(132.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(SameBeatColors.SurfaceCard)
                                        .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(16.dp))
                                        .clickable { onOpenPlaylist(pl) }
                                        .padding(8.dp)
                                ) {
                                    SameBeatArtwork(
                                        url = pl.thumbUrl,
                                        contentDescription = pl.title,
                                        imageLoader = imageLoader,
                                        cornerRadius = 11.dp,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .aspectRatio(1f)
                                    )
                                    Spacer(modifier = Modifier.height(7.dp))
                                    Text(
                                        text = pl.title,
                                        color = SameBeatColors.PrimaryText,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (pl.trackCount > 0) "${pl.trackCount} songs" else "Tap to view",
                                        color = SameBeatColors.SecondaryText,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                // Subscribed Artists
                if ((filter == "All" || filter == "Artists") && subscribedArtists.isNotEmpty()) {
                    item(key = "room_lib_artists_hdr") {
                        Text(
                            text = "Subscribed Artists",
                            color = SameBeatColors.PrimaryText,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    item(key = "room_lib_artists_row") {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(subscribedArtists, key = { "rlib_art_${it.channelId}" }) { artist ->
                                Column(
                                    modifier = Modifier
                                        .width(86.dp)
                                        .clickable { onOpenArtistChannel(artist.channelId, artist.name) },
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    SameBeatArtwork(
                                        url = artist.thumbUrl,
                                        contentDescription = artist.name,
                                        imageLoader = imageLoader,
                                        cornerRadius = 999.dp,
                                        modifier = Modifier
                                            .size(72.dp)
                                            .clip(CircleShape)
                                            .border(1.dp, SameBeatColors.BorderSubtle, CircleShape)
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = artist.name,
                                        color = SameBeatColors.PrimaryText,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                // Liked Songs
                if ((filter == "All" || filter == "Liked") && likedSongs.isNotEmpty()) {
                    item(key = "room_lib_liked_hdr") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Liked Songs (${likedSongs.size})",
                                color = SameBeatColors.PrimaryText,
                                fontSize = 15.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Play all",
                                color = SameBeatColors.AuroraCyan,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.clickable {
                                    onPlayAllFromPlaylist(likedSongs, "Liked Songs", false)
                                }
                            )
                        }
                    }
                    items(
                        items = if (filter == "Liked") likedSongs else likedSongs.take(25),
                        key = { "rlib_lk_${it.id}" }
                    ) { track ->
                        DiscoverTrackListRow(
                            track = track,
                            imageLoader = imageLoader,
                            onPlay = { onPlayTrackNow(track) },
                            onAdd = { onAddTrackToQueue(track, false) },
                            onMoreOptions = { optionsTrack = track }
                        )
                    }
                }
            }
        }
    }

    optionsTrack?.let { track ->
        ModalBottomSheet(
            onDismissRequest = { optionsTrack = null },
            containerColor = SameBeatColors.SheetSurface,
            dragHandle = null
        ) {
            com.listen.samebeat.ui.components.ForceDarkDialogSystemBars()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = track.title,
                    color = SameBeatColors.PrimaryText,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = track.artist,
                    color = SameBeatColors.SecondaryText,
                    fontSize = 12.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(SameBeatColors.ElevatedSurface)
                        .clickable {
                            onPlayTrackNow(track)
                            optionsTrack = null
                        }
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Play now in room", color = SameBeatColors.AuroraCyan, fontWeight = FontWeight.SemiBold)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(SameBeatColors.ElevatedSurface)
                        .clickable {
                            onAddTrackToQueue(track, true)
                            optionsTrack = null
                        }
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Play next", color = SameBeatColors.PrimaryText, fontWeight = FontWeight.Medium)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(SameBeatColors.ElevatedSurface)
                        .clickable {
                            onAddTrackToQueue(track, false)
                            optionsTrack = null
                        }
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Add to queue", color = SameBeatColors.PrimaryText, fontWeight = FontWeight.Medium)
                }
                if (onShareToChat != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(SameBeatColors.ElevatedSurface)
                            .clickable {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onShareToChat(track)
                                optionsTrack = null
                            }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ChatBubbleOutline,
                            contentDescription = null,
                            tint = SameBeatColors.AuroraCyan,
                            modifier = Modifier.size(18.dp)
                        )
                        Text("Share to chat", color = SameBeatColors.AuroraCyan, fontWeight = FontWeight.SemiBold)
                    }
                }
                if (onSaveToDevice != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(SameBeatColors.ElevatedSurface)
                            .clickable {
                                onSaveToDevice(track)
                                optionsTrack = null
                            }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SaveAlt,
                            contentDescription = null,
                            tint = SameBeatColors.AuroraEmerald,
                            modifier = Modifier.size(18.dp)
                        )
                        Text("Save to device", color = SameBeatColors.AuroraEmerald, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatTabContent(
    roomCode: String,
    members: List<RoomMember>,
    messages: List<ChatMessage>,
    currentUserUid: String,
    recentEmojis: List<String>,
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
    ) {
        // Live Chat header bar with real member avatars + count
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(SameBeatColors.SurfaceCard)
                .border(0.8.dp, SameBeatColors.BorderSubtle)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "$roomCode • Live Chat",
                    color = SameBeatColors.PrimaryText,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val shownMembers = members.take(3)
                    Box(modifier = Modifier.width((shownMembers.size * 18 + 12).dp).height(24.dp)) {
                        shownMembers.forEachIndexed { idx, m ->
                            Box(modifier = Modifier.offset(x = (idx * 16).dp)) {
                                MemberAvatar(
                                    name = m.displayName,
                                    avatarUrl = m.avatarUrl,
                                    imageLoader = imageLoader,
                                    size = 24.dp,
                                    borderColor = SameBeatColors.SurfaceCard
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "${members.size.coerceAtLeast(1)} online",
                        color = SameBeatColors.SecondaryText,
                        fontSize = 12.sp,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        // Messages list
        if (messages.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Say hello to the room — messages and reactions sync live.",
                    color = SameBeatColors.SecondaryText,
                    fontSize = 13.sp
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(messages, key = { it.id }) { msg ->
                    ChatMessageRow(
                        message = msg,
                        currentUserUid = currentUserUid,
                        showQuickReactBar = activeReactionTargetId == msg.id,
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
        }

        // Composer Pill Bar (native Android system emojis)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(SameBeatColors.SurfaceCard)
                .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(999.dp))
                .padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.weight(1f)) {
                if (messageInput.isEmpty()) {
                    Text(
                        text = "Message room...",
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
                        fontFamily = FontFamily.Default
                    ),
                    cursorBrush = SolidColor(SameBeatColors.AuroraCyan),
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
                onClick = { showEmojiDrawer = !showEmojiDrawer },
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Mood,
                    contentDescription = "Emoji Picker",
                    tint = if (showEmojiDrawer) SameBeatColors.AuroraCyan else SameBeatColors.SecondaryText,
                    modifier = Modifier.size(22.dp)
                )
            }

            IconButton(
                onClick = {
                    if (messageInput.isNotBlank()) {
                        onSend(messageInput)
                        messageInput = ""
                    }
                },
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Send,
                    contentDescription = "Send",
                    tint = if (messageInput.isNotBlank()) SameBeatColors.AuroraCyan else SameBeatColors.SecondaryText,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        // Collapsible In-App System Emoji Picker Drawer
        AnimatedVisibility(visible = showEmojiDrawer) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(228.dp)
                    .background(SameBeatColors.SurfaceCard)
                    .border(1.dp, SameBeatColors.BorderSubtle)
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
                                        if (selected) SameBeatColors.AuroraCyan.copy(alpha = 0.20f)
                                        else Color.Transparent
                                    )
                                    .clickable { selectedEmojiCategory = cat }
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            ) {
                                Text(
                                    text = "${cat.icon} ${cat.label}",
                                    color = if (selected) SameBeatColors.AuroraCyan else SameBeatColors.SecondaryText,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }

                    IconButton(
                        onClick = { messageInput = EmojiTextUtils.deleteLastGrapheme(messageInput) },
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
                                fontSize = 23.sp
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
    imageLoader: ImageLoader,
    onToggleQuickReactBar: () -> Unit,
    onReact: (String) -> Unit
) {
    if (message.isSystemEvent) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = message.text,
                color = SameBeatColors.SecondaryText,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(SameBeatColors.SurfaceCard)
                    .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(999.dp))
                    .padding(horizontal = 12.dp, vertical = 4.dp)
            )
        }
        return
    }

    val isJumboEmoji = remember(message.text) { EmojiTextUtils.isJumboEmojiMessage(message.text) }
    val isMine = message.senderUid == currentUserUid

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
            size = 30.dp,
            borderColor = SameBeatColors.Background
        )
        Spacer(modifier = Modifier.width(10.dp))

        Column(modifier = Modifier.weight(1f)) {
            if (isJumboEmoji) {
                Text(
                    text = message.senderName,
                    color = SameBeatColors.SecondaryText,
                    fontSize = 11.5.sp,
                    maxLines = 1
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = message.text,
                    fontSize = 30.sp,
                    color = SameBeatColors.PrimaryText
                )
            } else {
                Column(
                    modifier = Modifier
                        .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 16.dp, bottomEnd = 16.dp, bottomStart = 16.dp))
                        .background(SameBeatColors.SurfaceCard)
                        .border(
                            1.dp,
                            if (isMine) SameBeatColors.CyanBorder else SameBeatColors.BorderSubtle,
                            RoundedCornerShape(topStart = 6.dp, topEnd = 16.dp, bottomEnd = 16.dp, bottomStart = 16.dp)
                        )
                        .padding(horizontal = 13.dp, vertical = 9.dp)
                ) {
                    Text(
                        text = message.senderName,
                        color = if (isMine) SameBeatColors.AuroraCyan else SameBeatColors.SecondaryText,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = message.text,
                        color = SameBeatColors.PrimaryText,
                        fontSize = 14.5.sp
                    )
                }
            }

            if (message.reactions.isNotEmpty()) {
                Spacer(modifier = Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    message.reactions.forEach { (emoji, uids) ->
                        val reactedByMe = uids.contains(currentUserUid)
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(
                                    if (reactedByMe) SameBeatColors.AuroraCyan.copy(alpha = 0.20f)
                                    else SameBeatColors.ElevatedSurface
                                )
                                .border(
                                    1.dp,
                                    if (reactedByMe) SameBeatColors.AuroraCyan else SameBeatColors.BorderSubtle,
                                    RoundedCornerShape(999.dp)
                                )
                                .clickable { onReact(emoji) }
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(text = emoji, fontSize = 13.sp)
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

            AnimatedVisibility(visible = showQuickReactBar) {
                Row(
                    modifier = Modifier
                        .padding(top = 6.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(SameBeatColors.ElevatedSurface)
                        .border(1.dp, SameBeatColors.CyanBorder, RoundedCornerShape(999.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    EmojiTextUtils.quickReactions.forEach { emoji ->
                        Text(
                            text = emoji,
                            fontSize = 20.sp,
                            modifier = Modifier.clickable { onReact(emoji) }
                        )
                    }
                }
            }
        }
    }
}
