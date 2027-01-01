package com.listen.samebeat.ui.screens

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.LibraryAdd
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueuePlayNext
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import com.listen.samebeat.data.lyrics.LyricsProvider
import com.listen.samebeat.data.lyrics.LyricsUiState
import com.listen.samebeat.data.model.HostSettings
import com.listen.samebeat.data.model.PlaylistSummary
import com.listen.samebeat.data.model.RecentRoomItem
import com.listen.samebeat.data.model.RoomState
import com.listen.samebeat.data.model.Track
import com.listen.samebeat.data.model.UserPreferences
import com.listen.samebeat.data.model.UserProfile
import com.listen.samebeat.data.model.YtMusicStatus
import com.listen.samebeat.data.remote.LiveRoomPresence
import com.listen.samebeat.playback.SleepTimerState
import com.listen.samebeat.playback.SoloPlaybackState
import com.listen.samebeat.ui.PendingPasswordJoin
import com.listen.samebeat.ui.PlaylistDetailState
import com.listen.samebeat.ui.components.ForceDarkDialogSystemBars
import com.listen.samebeat.ui.components.FullNowPlayingScreen
import com.listen.samebeat.ui.components.LiveSameBeatLogo
import com.listen.samebeat.ui.components.LyricsBottomSheet
import com.listen.samebeat.ui.components.MainFloatingBottomDock
import com.listen.samebeat.ui.components.MainTab
import com.listen.samebeat.ui.components.PersistentMiniPlayerBar
import com.listen.samebeat.ui.components.PlaylistDetailView
import com.listen.samebeat.ui.components.SameBeatArtwork
import com.listen.samebeat.ui.components.SleepTimerBottomSheet
import com.listen.samebeat.ui.components.formatTimeMs
import com.listen.samebeat.ui.theme.LocalSameBeatTheme
import com.listen.samebeat.ui.theme.SameBeatColors
import com.listen.samebeat.ui.theme.sameBeatAppBackdrop
import com.listen.samebeat.ui.theme.sameBeatCardSurface
import com.listen.samebeat.ui.theme.sameBeatGlassPill
import com.listen.samebeat.ui.theme.sameBeatGlassPopupSurface

/**
 * Solo-First 4-tab Root Shell (Home, Search, Library, Rooms) with Persistent Mini-Player,
 * Full-Screen Now Playing sheet, and 1-tap Listen Together room handoff.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SoloMainShellScreen(
    userProfile: UserProfile,
    claimedUsername: String,
    preferences: UserPreferences,
    activeRoom: RoomState?,
    userActiveRoomCode: String?,
    soloState: SoloPlaybackState,
    positionMs: Long,
    durationMs: Long,
    isActuallyPlaying: Boolean,
    isBuffering: Boolean,
    lyricsState: LyricsUiState,
    sleepTimerState: SleepTimerState,
    playlistDetailState: PlaylistDetailState?,
    ytMusicStatus: YtMusicStatus,
    ytMusicError: String?,
    isSyncingYtm: Boolean,
    likedSongs: List<Track>,
    playlists: List<PlaylistSummary>,
    subscribedArtists: List<com.listen.samebeat.data.model.SimilarArtistItem> = emptyList(),
    listenAgain: List<Track>,
    recentlyPlayed: List<Track> = emptyList(),
    localPlaylists: List<com.listen.samebeat.ui.SameBeatViewModel.LocalPlaylistWithTracks> = emptyList(),
    openLocalPlaylist: com.listen.samebeat.ui.SameBeatViewModel.LocalPlaylistWithTracks? = null,
    downloadedTracks: List<com.listen.samebeat.data.local.DownloadedTrackEntity> = emptyList(),
    isLocalFileReadable: (String) -> Boolean = { true },
    searchQuery: String,
    searchHistory: List<String>,
    searchResults: List<Track>,
    searchError: String?,
    isSearching: Boolean,
    pendingRoomPassword: String?,
    pendingPasswordJoin: PendingPasswordJoin?,
    showInitialUsernamePrompt: Boolean,
    usernameError: String?,
    isClaimingUsername: Boolean,
    recentRooms: List<RecentRoomItem>,
    recentRoomsLivePresence: Map<String, LiveRoomPresence>,
    isBusy: Boolean,
    imageLoader: ImageLoader,
    onHomeEntered: () -> Unit,
    onStartObservingRecentRooms: (List<String>) -> Unit,
    onStopObservingRecentRooms: () -> Unit,
    onStartRoom: () -> Unit,
    onStartRoomFromSolo: () -> Unit,
    onJoinRoom: (String) -> Unit,
    onSubmitRoomPassword: (String, String) -> Unit,
    onDismissPasswordDialog: () -> Unit,
    onClaimUsername: (String) -> Unit,
    onDismissUsernamePrompt: () -> Unit,
    onReturnToActiveRoom: (String) -> Unit,
    onLeaveActiveRoom: () -> Unit,
    onSaveRoomDefaults: (HostSettings, String?) -> Unit,
    onDeleteRecentRoom: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onConnectYouTubeMusic: () -> Unit,
    onRefreshYouTubeMusic: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onToggleAutoplay: () -> Unit,
    onCycleRepeat: () -> Unit,
    onShuffleQueue: () -> Unit,
    onClearQueue: () -> Unit,
    onMoveTrackInQueue: (Int, Int) -> Unit,
    onPlayTrackNow: (Track) -> Unit,
    onAddTrackToQueue: (Track, Boolean) -> Unit,
    onRemoveTrackFromQueue: (Int) -> Unit,
    onOpenPlaylist: (PlaylistSummary) -> Unit,
    onClosePlaylist: () -> Unit,
    onRetryPlaylist: () -> Unit,
    onPlayAllFromPlaylist: (List<Track>, String, Boolean) -> Unit,
    onQueueAllFromPlaylist: (List<Track>, String) -> Unit,
    onCreateLocalPlaylist: (String, Track?) -> Unit = { _, _ -> },
    onCreatePlaylist: (
        name: String,
        description: String,
        syncToYouTubeMusic: Boolean,
        privacy: com.listen.samebeat.data.model.PlaylistPrivacy,
        initialTrack: Track?,
        onResult: (Result<Unit>) -> Unit
    ) -> Unit = { name, _, _, _, track, onRes ->
        onCreateLocalPlaylist(name, track)
        onRes(Result.success(Unit))
    },
    onRenameLocalPlaylist: (String, String) -> Unit = { _, _ -> },
    onDeleteLocalPlaylist: (String) -> Unit = {},
    onAddTrackToLocalPlaylist: (String, String, Track) -> Unit = { _, _, _ -> },
    onRemoveTrackFromLocalPlaylist: (String, Long) -> Unit = { _, _ -> },
    onReorderLocalPlaylistTracks: (String, Int, Int) -> Unit = { _, _, _ -> },
    onOpenLocalPlaylist: (String) -> Unit = {},
    onCloseLocalPlaylist: () -> Unit = {},
    onDownloadTrack: (Track) -> Unit = {},
    onDownloadAllTracks: (List<Track>, String) -> Unit = { _, _ -> },
    onCancelDownload: (String) -> Unit = {},
    onRetryDownload: (com.listen.samebeat.data.local.DownloadedTrackEntity) -> Unit = {},
    onDeleteDownload: (String) -> Unit = {},
    onSearchQueryChange: (String) -> Unit,
    onSubmitSearchQuery: (String) -> Unit,
    onRemoveSearchHistoryItem: (String) -> Unit,
    onClearSearchHistory: () -> Unit,
    onLoadLyrics: (Boolean) -> Unit,
    onSelectLyricsProvider: (LyricsProvider) -> Unit,
    onAdjustLyricsOffset: (Long) -> Unit,
    onResetLyricsOffset: () -> Unit,
    onRestoreManualLyrics: () -> Unit,
    onReplaceManualWithPreview: () -> Unit,
    onSaveManualLyrics: (String) -> Unit,
    onSetSleepTimerMinutes: (Int) -> Unit,
    onSetSleepTimerEndOfTrack: () -> Unit,
    onCancelSleepTimer: () -> Unit,
    likedTrackIds: Set<String> = emptySet(),
    onToggleSongLike: (Track) -> Unit = {},
    onOpenArtist: (Track) -> Unit = {},
    onOpenArtistChannel: (String, String) -> Unit = { _, _ -> },
    homeFeedState: com.listen.samebeat.ui.SameBeatViewModel.HomeFeedUiState = com.listen.samebeat.ui.SameBeatViewModel.HomeFeedUiState(),
    onSelectHomeMoodChip: (com.listen.samebeat.data.model.HomeMoodChip) -> Unit = {},
    onRefreshHomeFeed: () -> Unit = {},
    searchArtists: List<com.listen.samebeat.data.model.SimilarArtistItem> = emptyList(),
    searchPinnedArtist: com.listen.samebeat.data.model.SimilarArtistItem? = null,
    onOpenEqualizer: () -> Unit = {},
    completedDownloadIds: Set<String> = emptySet(),
    downloadingIds: Set<String> = emptySet(),
    romanizedTrackIds: Set<String> = emptySet(),
    onToggleLyricsRomanization: (String) -> Unit = {},
    ytmBannerDismissedAtMs: Long = 0L,
    onDismissYtmBanner: () -> Unit = {},
    selectedTab: MainTab = MainTab.HOME,
    onSelectTab: (MainTab) -> Unit = {},
    onExpandNowPlaying: () -> Unit = {},
    hasUnreadNotifications: Boolean = false,
    onOpenNotifications: () -> Unit = {},
    onShareToChat: ((Track) -> Unit)? = null,
    onSaveToDevice: ((Track) -> Unit)? = null
) {
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    var optionsTrack by remember { mutableStateOf<Track?>(null) }
    var addToPlaylistTrack by remember { mutableStateOf<Track?>(null) }

    val downloadedMap = remember(downloadedTracks) {
        downloadedTracks.associateBy { it.videoId }
    }

    val context = LocalContext.current
    val currentTrack = activeRoom?.currentTrack ?: soloState.currentTrack
    val liveRoomCode = activeRoom?.code ?: userActiveRoomCode
    val hasMiniPlayer = currentTrack != null
    val navBarBottom = androidx.compose.foundation.layout.WindowInsets.navigationBars
        .asPaddingValues()
        .calculateBottomPadding()
    val tabBottomPadding: Dp = com.listen.samebeat.ui.components.SameBeatInsetsLayoutHelper
        .tabContentBottomPaddingDp(navBarBottom.value, hasMiniPlayer).dp

    LaunchedEffect(Unit) {
        onHomeEntered()
    }

    // Close playlist detail on system back before exiting app
    BackHandler(enabled = playlistDetailState != null || openLocalPlaylist != null) {
        when {
            openLocalPlaylist != null -> onCloseLocalPlaylist()
            playlistDetailState != null -> onClosePlaylist()
        }
    }

    val shellThemeTokens = LocalSameBeatTheme.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .sameBeatAppBackdrop(shellThemeTokens)
    ) {
        // Main Tab Content
        when {
            openLocalPlaylist != null && (selectedTab == MainTab.HOME || selectedTab == MainTab.LIBRARY) -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                ) {
                    com.listen.samebeat.ui.components.LocalPlaylistDetailView(
                        data = openLocalPlaylist,
                        downloadedMap = downloadedMap,
                        bottomPadding = tabBottomPadding,
                        imageLoader = imageLoader,
                        onBack = onCloseLocalPlaylist,
                        onRenamePlaylist = { newName -> onRenameLocalPlaylist(openLocalPlaylist.playlist.id, newName) },
                        onDeletePlaylist = { onDeleteLocalPlaylist(openLocalPlaylist.playlist.id) },
                        onPlayAll = { tracks -> onPlayAllFromPlaylist(tracks, openLocalPlaylist.playlist.name, false) },
                        onQueueAll = { tracks -> onQueueAllFromPlaylist(tracks, openLocalPlaylist.playlist.name) },
                        onDownloadAll = { tracks -> onDownloadAllTracks(tracks, openLocalPlaylist.playlist.name) },
                        onPlayTrackNow = onPlayTrackNow,
                        onRemoveTrack = { rowId -> onRemoveTrackFromLocalPlaylist(openLocalPlaylist.playlist.id, rowId) },
                        onReorderTracks = { from, to -> onReorderLocalPlaylistTracks(openLocalPlaylist.playlist.id, from, to) }
                    )
                }
            }

            playlistDetailState != null && (selectedTab == MainTab.HOME || selectedTab == MainTab.LIBRARY) -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                ) {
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
                        downloadingIds = downloadingIds,
                        bottomPadding = tabBottomPadding
                    )
                }
            }

            selectedTab == MainTab.HOME -> {
                SoloHomeTab(
                    isPlaying = isActuallyPlaying,
                    isBuffering = isBuffering,
                    activeRoom = activeRoom,
                    userActiveRoomCode = userActiveRoomCode,
                    recentRooms = recentRooms,
                    recentRoomsLivePresence = recentRoomsLivePresence,
                    ytMusicStatus = ytMusicStatus,
                    ytMusicError = ytMusicError,
                    isSyncingYtm = isSyncingYtm,
                    likedSongs = likedSongs,
                    playlists = playlists,
                    listenAgain = listenAgain,
                    recentlyPlayed = recentlyPlayed,
                    bottomPadding = tabBottomPadding,
                    imageLoader = imageLoader,
                    onOpenSettings = onOpenSettings,
                    onReturnToActiveRoom = onReturnToActiveRoom,
                    onJoinRoom = onJoinRoom,
                    onOpenRoomsTab = { onSelectTab(MainTab.ROOMS) },
                    onStartRoomFromSolo = {
                        if (currentTrack != null) onStartRoomFromSolo() else onStartRoom()
                    },
                    onConnectYouTubeMusic = onConnectYouTubeMusic,
                    onRefreshYouTubeMusic = onRefreshHomeFeed,
                    onPlayTrackNow = onPlayTrackNow,
                    onPlayAllTracks = { tracks, title -> onPlayAllFromPlaylist(tracks, title, false) },
                    onOpenTrackOptions = { optionsTrack = it },
                    onOpenPlaylist = onOpenPlaylist,
                    onOpenArtistChannel = onOpenArtistChannel,
                    homeFeedState = homeFeedState,
                    onSelectHomeMoodChip = onSelectHomeMoodChip,
                    completedDownloadIds = completedDownloadIds,
                    downloadingIds = downloadingIds,
                    showYtmConnectBanner = com.listen.samebeat.data.local.YtmConnectBannerPolicy.shouldShowBanner(
                        status = ytMusicStatus,
                        error = ytMusicError,
                        dismissedAtMs = ytmBannerDismissedAtMs,
                        nowMs = System.currentTimeMillis()
                    ),
                    onDismissYtmBanner = onDismissYtmBanner,
                    onOpenSearchTab = { onSelectTab(MainTab.SEARCH) },
                    hasUnreadNotifications = hasUnreadNotifications,
                    onOpenNotifications = onOpenNotifications
                )
            }

            selectedTab == MainTab.SEARCH -> {
                SoloSearchTab(
                    searchQuery = searchQuery,
                    searchHistory = searchHistory,
                    searchArtists = searchArtists,
                    searchPinnedArtist = searchPinnedArtist,
                    searchResults = searchResults,
                    searchError = searchError,
                    isSearching = isSearching,
                    bottomPadding = tabBottomPadding,
                    imageLoader = imageLoader,
                    onSearchQueryChange = onSearchQueryChange,
                    onSubmitSearchQuery = onSubmitSearchQuery,
                    onRemoveSearchHistoryItem = onRemoveSearchHistoryItem,
                    onClearSearchHistory = onClearSearchHistory,
                    onPlayTrackNow = onPlayTrackNow,
                    onAddTrackToQueue = onAddTrackToQueue,
                    onOpenTrackOptions = { optionsTrack = it },
                    onOpenArtist = onOpenArtist,
                    onOpenArtistChannel = onOpenArtistChannel,
                    completedDownloadIds = completedDownloadIds,
                    downloadingIds = downloadingIds
                )
            }

            selectedTab == MainTab.LIBRARY -> {
                SoloLibraryTab(
                    ytMusicStatus = ytMusicStatus,
                    ytMusicError = ytMusicError,
                    isSyncingYtm = isSyncingYtm,
                    likedSongs = likedSongs,
                    playlists = playlists,
                    subscribedArtists = subscribedArtists,
                    localPlaylists = localPlaylists,
                    downloadedTracks = downloadedTracks,
                    isLocalFileReadable = isLocalFileReadable,
                    bottomPadding = tabBottomPadding,
                    imageLoader = imageLoader,
                    onConnectYouTubeMusic = onConnectYouTubeMusic,
                    onRefreshYouTubeMusic = onRefreshYouTubeMusic,
                    onPlayTrackNow = onPlayTrackNow,
                    onOpenTrackOptions = { optionsTrack = it },
                    onOpenArtist = onOpenArtist,
                    onOpenArtistChannel = onOpenArtistChannel,
                    onOpenPlaylist = onOpenPlaylist,
                    onCreateLocalPlaylist = { name -> onCreateLocalPlaylist(name, null) },
                    onCreatePlaylist = { name, desc, sync, privacy, onRes ->
                        onCreatePlaylist(name, desc, sync, privacy, null, onRes)
                    },
                    onOpenLocalPlaylist = onOpenLocalPlaylist,
                    onRenameLocalPlaylist = onRenameLocalPlaylist,
                    onDeleteLocalPlaylist = onDeleteLocalPlaylist,
                    onCancelDownload = onCancelDownload,
                    onRetryDownload = onRetryDownload,
                    onDeleteDownload = onDeleteDownload,
                    completedDownloadIds = completedDownloadIds,
                    downloadingIds = downloadingIds,
                    showYtmConnectBanner = com.listen.samebeat.data.local.YtmConnectBannerPolicy.shouldShowBanner(
                        status = ytMusicStatus,
                        error = ytMusicError,
                        dismissedAtMs = ytmBannerDismissedAtMs,
                        nowMs = System.currentTimeMillis()
                    ),
                    onDismissYtmBanner = onDismissYtmBanner
                )
            }

            selectedTab == MainTab.ROOMS -> {
                HomeScreen(
                    userProfile = userProfile,
                    claimedUsername = claimedUsername,
                    preferences = preferences,
                    activeRoom = activeRoom,
                    userActiveRoomCode = userActiveRoomCode,
                    pendingRoomPassword = pendingRoomPassword,
                    pendingPasswordJoin = pendingPasswordJoin,
                    showInitialUsernamePrompt = showInitialUsernamePrompt,
                    usernameError = usernameError,
                    isClaimingUsername = isClaimingUsername,
                    recentRooms = recentRooms,
                    recentRoomsLivePresence = recentRoomsLivePresence,
                    isBusy = isBusy,
                    imageLoader = imageLoader,
                    onHomeEntered = onHomeEntered,
                    onStartObservingRecentRooms = onStartObservingRecentRooms,
                    onStopObservingRecentRooms = onStopObservingRecentRooms,
                    onStartRoom = {
                        if (currentTrack != null) onStartRoomFromSolo() else onStartRoom()
                    },
                    onJoinRoom = onJoinRoom,
                    onSubmitRoomPassword = onSubmitRoomPassword,
                    onDismissPasswordDialog = onDismissPasswordDialog,
                    onClaimUsername = onClaimUsername,
                    onDismissUsernamePrompt = onDismissUsernamePrompt,
                    onReturnToActiveRoom = onReturnToActiveRoom,
                    onLeaveActiveRoom = onLeaveActiveRoom,
                    onSaveRoomDefaults = onSaveRoomDefaults,
                    onDeleteRecentRoom = onDeleteRecentRoom,
                    onOpenSettings = onOpenSettings,
                    bottomPadding = tabBottomPadding
                )
            }
        }

        // Persistent Mini-Player + 4-Tab Bottom Dock (edge-to-edge solid/scrim backing across all 3 themes)
        com.listen.samebeat.ui.components.SameBeatBottomChromeContainer(
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            if (currentTrack != null) {
                PersistentMiniPlayerBar(
                    track = currentTrack,
                    isPlaying = isActuallyPlaying,
                    isBuffering = isBuffering,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    activeRoomCode = liveRoomCode,
                    imageLoader = imageLoader,
                    onExpand = onExpandNowPlaying,
                    onSkipPrevious = onSkipPrevious,
                    onTogglePlayPause = onTogglePlayPause,
                    onSkipNext = onSkipNext,
                    isDownloaded = currentTrack.id in completedDownloadIds,
                    isDownloading = currentTrack.id in downloadingIds
                )
            }

            MainFloatingBottomDock(
                selectedTab = selectedTab,
                hasActiveRoom = !liveRoomCode.isNullOrBlank(),
                onSelectTab = { nextTab ->
                    if (selectedTab == MainTab.SEARCH && nextTab != MainTab.SEARCH) {
                        onSearchQueryChange("")
                    }
                    if (playlistDetailState != null) onClosePlaylist()
                    if (openLocalPlaylist != null) onCloseLocalPlaylist()
                    onSelectTab(nextTab)
                }
            )
        }

        // Song Options Bottom Sheet (Play now, Play next, Add to queue, Add to playlist, Download, Share)
        optionsTrack?.let { selectedTrack ->
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            val existingDownload = downloadedMap[selectedTrack.id]
            val isDownloaded = existingDownload?.status == com.listen.samebeat.data.download.DownloadStatus.COMPLETED
            ModalBottomSheet(
                onDismissRequest = { optionsTrack = null },
                sheetState = sheetState,
                sheetMaxWidth = com.listen.samebeat.ui.components.SameBeatTabletLayout.MODAL_SHEET_MAX_WIDTH_DP.dp,
                containerColor = SameBeatColors.SheetSurface,
                contentColor = SameBeatColors.PrimaryText
            ) {
                ForceDarkDialogSystemBars()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SameBeatArtwork(
                            url = selectedTrack.thumbUrl,
                            contentDescription = selectedTrack.title,
                            imageLoader = imageLoader,
                            cornerRadius = 10.dp,
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = selectedTrack.title,
                                color = SameBeatColors.PrimaryText,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = selectedTrack.artist.ifBlank { "Unknown Artist" },
                                color = SameBeatColors.SecondaryText,
                                fontSize = 12.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    SoloTrackOptionRow(
                        icon = Icons.Rounded.PlayArrow,
                        label = "Play now",
                        tint = SameBeatColors.AuroraCyan
                    ) {
                        optionsTrack = null
                        onPlayTrackNow(selectedTrack)
                    }
                    SoloTrackOptionRow(
                        icon = Icons.Rounded.QueuePlayNext,
                        label = "Play next",
                        tint = SameBeatColors.AuroraEmerald
                    ) {
                        optionsTrack = null
                        onAddTrackToQueue(selectedTrack, true)
                    }
                    SoloTrackOptionRow(
                        icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                        label = "Add to queue",
                        tint = SameBeatColors.PrimaryText
                    ) {
                        optionsTrack = null
                        onAddTrackToQueue(selectedTrack, false)
                    }
                    val isLikedTrack = likedTrackIds.contains(selectedTrack.id)
                    SoloTrackOptionRow(
                        icon = if (isLikedTrack) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        label = if (isLikedTrack) "Remove from Liked Music" else "Like song",
                        tint = if (isLikedTrack) SameBeatColors.DangerCoral else SameBeatColors.PrimaryText
                    ) {
                        optionsTrack = null
                        onToggleSongLike(selectedTrack)
                    }
                    SoloTrackOptionRow(
                        icon = Icons.Rounded.Person,
                        label = "Go to artist",
                        tint = SameBeatColors.AuroraCyan
                    ) {
                        optionsTrack = null
                        onOpenArtist(selectedTrack)
                    }
                    SoloTrackOptionRow(
                        icon = Icons.Rounded.LibraryAdd,
                        label = "Add to playlist",
                        tint = SameBeatColors.AuroraLavender
                    ) {
                        optionsTrack = null
                        addToPlaylistTrack = selectedTrack
                    }
                    SoloTrackOptionRow(
                        icon = if (isDownloaded) Icons.Rounded.DeleteOutline else Icons.Rounded.Add,
                        label = if (isDownloaded) "Remove offline download" else "Download offline",
                        tint = if (isDownloaded) SameBeatColors.DangerCoral else SameBeatColors.AuroraCyan
                    ) {
                        optionsTrack = null
                        if (isDownloaded) {
                            onDeleteDownload(selectedTrack.id)
                        } else {
                            onDownloadTrack(selectedTrack)
                        }
                    }
                    if (onSaveToDevice != null) {
                        SoloTrackOptionRow(
                            icon = Icons.Rounded.SaveAlt,
                            label = "Save to device",
                            tint = SameBeatColors.AuroraEmerald
                        ) {
                            optionsTrack = null
                            onSaveToDevice(selectedTrack)
                        }
                    }
                    if (onShareToChat != null) {
                        SoloTrackOptionRow(
                            icon = Icons.Rounded.ChatBubbleOutline,
                            label = "Share to chat",
                            tint = SameBeatColors.AuroraCyan
                        ) {
                            haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                            optionsTrack = null
                            onShareToChat(selectedTrack)
                        }
                    }
                    SoloTrackOptionRow(
                        icon = Icons.Rounded.Share,
                        label = "Share song link",
                        tint = SameBeatColors.SecondaryText
                    ) {
                        optionsTrack = null
                        val url = "https://music.youtube.com/watch?v=${selectedTrack.id}"
                        val shareText = "${selectedTrack.title} — ${selectedTrack.artist}\n$url"
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, shareText)
                        }
                        runCatching { context.startActivity(Intent.createChooser(intent, "Share song")) }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                }
            }
        }

        addToPlaylistTrack?.let { targetTrack ->
            com.listen.samebeat.ui.components.AddToLocalPlaylistSheet(
                track = targetTrack,
                localPlaylists = localPlaylists,
                isYtMusicConnected = ytMusicStatus == YtMusicStatus.CONNECTED,
                onAddToPlaylist = { playlistId, playlistName ->
                    onAddTrackToLocalPlaylist(playlistId, playlistName, targetTrack)
                },
                onCreateAndAdd = { newName, description, syncToYtm, privacy, onResult ->
                    onCreatePlaylist(newName, description, syncToYtm, privacy, targetTrack, onResult)
                },
                onConnectYouTubeMusic = onConnectYouTubeMusic,
                onDismiss = { addToPlaylistTrack = null }
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun SoloHomeTab(
    isPlaying: Boolean,
    isBuffering: Boolean,
    activeRoom: RoomState?,
    userActiveRoomCode: String?,
    recentRooms: List<RecentRoomItem>,
    recentRoomsLivePresence: Map<String, LiveRoomPresence>,
    ytMusicStatus: YtMusicStatus,
    ytMusicError: String?,
    isSyncingYtm: Boolean,
    likedSongs: List<Track>,
    playlists: List<PlaylistSummary>,
    listenAgain: List<Track>,
    recentlyPlayed: List<Track>,
    bottomPadding: Dp,
    imageLoader: ImageLoader,
    onOpenSettings: () -> Unit,
    onReturnToActiveRoom: (String) -> Unit,
    onJoinRoom: (String) -> Unit,
    onOpenRoomsTab: () -> Unit,
    onStartRoomFromSolo: () -> Unit,
    onConnectYouTubeMusic: () -> Unit,
    onRefreshYouTubeMusic: () -> Unit,
    onPlayTrackNow: (Track) -> Unit,
    onPlayAllTracks: (List<Track>, String) -> Unit = { _, _ -> },
    onOpenTrackOptions: (Track) -> Unit,
    onOpenPlaylist: (PlaylistSummary) -> Unit,
    onOpenArtistChannel: (String, String) -> Unit = { _, _ -> },
    homeFeedState: com.listen.samebeat.ui.SameBeatViewModel.HomeFeedUiState = com.listen.samebeat.ui.SameBeatViewModel.HomeFeedUiState(),
    onSelectHomeMoodChip: (com.listen.samebeat.data.model.HomeMoodChip) -> Unit = {},
    completedDownloadIds: Set<String> = emptySet(),
    downloadingIds: Set<String> = emptySet(),
    showYtmConnectBanner: Boolean = false,
    onDismissYtmBanner: () -> Unit = {},
    onOpenSearchTab: () -> Unit = {},
    hasUnreadNotifications: Boolean = false,
    onOpenNotifications: () -> Unit = {}
) {
    var showAllLiked by remember { mutableStateOf(false) }
    val liveCode = activeRoom?.code ?: userActiveRoomCode

    androidx.compose.material3.pulltorefresh.PullToRefreshBox(
        isRefreshing = homeFeedState.isRefreshing || isSyncingYtm,
        onRefresh = onRefreshYouTubeMusic,
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 10.dp, bottom = bottomPadding),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // Minimal Midnight Aurora Header
            item(key = "solo_home_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        LiveSameBeatLogo(
                            size = 34.dp,
                            isPlaying = isPlaying,
                            isBuffering = isBuffering,
                            showHaloRings = true
                        )
                        Text(
                            text = "SameBeat",
                            color = SameBeatColors.PrimaryText,
                            fontSize = 21.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        IconButton(onClick = onOpenSearchTab, modifier = Modifier.size(36.dp)) {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = "Search",
                                tint = SameBeatColors.PrimaryText,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        IconButton(onClick = onOpenNotifications, modifier = Modifier.size(36.dp)) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Notifications,
                                    contentDescription = "Notifications",
                                    tint = SameBeatColors.PrimaryText,
                                    modifier = Modifier.size(22.dp)
                                )
                                if (hasUnreadNotifications) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(SameBeatColors.AuroraCyan)
                                            .border(1.dp, SameBeatColors.Background, CircleShape)
                                    )
                                }
                            }
                        }
                        IconButton(onClick = onOpenSettings, modifier = Modifier.size(36.dp)) {
                            Icon(
                                imageVector = Icons.Rounded.Settings,
                                contentDescription = "Settings",
                                tint = SameBeatColors.PrimaryText,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }

            // Compact "Active / Recent Rooms" Strip
            item(key = "rooms_strip") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (!liveCode.isNullOrBlank()) "Live Room" else "Listen Together",
                            color = SameBeatColors.PrimaryText,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                        Text(
                            text = "All rooms",
                            color = SameBeatColors.AuroraCyan,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(onClick = onOpenRoomsTab)
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }

                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (!liveCode.isNullOrBlank()) {
                            item(key = "active_room_chip") {
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(SameBeatColors.AuroraEmerald.copy(alpha = 0.14f))
                                        .border(1.dp, SameBeatColors.AuroraEmerald, RoundedCornerShape(16.dp))
                                        .clickable { onReturnToActiveRoom(liveCode) }
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(SameBeatColors.AuroraEmerald)
                                    )
                                    Column {
                                        Text(
                                            text = "Return to $liveCode",
                                            color = SameBeatColors.PrimaryText,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1
                                        )
                                        Text(
                                            text = "${activeRoom?.members?.size ?: 1} listening • Live",
                                            color = SameBeatColors.AuroraEmerald,
                                            fontSize = 11.sp,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        } else {
                            item(key = "start_room_chip") {
                                val startRoomTokens = LocalSameBeatTheme.current
                                val startShape = RoundedCornerShape(16.dp)
                                Row(
                                    modifier = Modifier
                                        .let { mod ->
                                            if (startRoomTokens.isGlassStyle || startRoomTokens.isMinimalStyle) {
                                                mod.sameBeatGlassPill(
                                                    shape = startShape,
                                                    tokens = startRoomTokens,
                                                    active = true
                                                )
                                            } else {
                                                mod
                                                    .clip(startShape)
                                                    .background(SameBeatColors.SurfaceCard)
                                                    .border(1.dp, SameBeatColors.AuroraBorderGradient, startShape)
                                            }
                                        }
                                        .clickable(onClick = onStartRoomFromSolo)
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Groups,
                                        contentDescription = null,
                                        tint = when {
                                            startRoomTokens.isMinimalStyle -> Color(0xFF080808)
                                            startRoomTokens.isGlassStyle -> Color.White
                                            else -> SameBeatColors.AuroraCyan
                                        },
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = "Start a Room",
                                        color = when {
                                            startRoomTokens.isMinimalStyle -> Color(0xFF080808)
                                            startRoomTokens.isGlassStyle -> Color.White
                                            else -> SameBeatColors.PrimaryText
                                        },
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }

                        items(recentRooms.take(5), key = { it.code }) { room ->
                            val liveCount = recentRoomsLivePresence[room.code]?.memberCount ?: room.memberCount
                            val recentChipTokens = LocalSameBeatTheme.current
                            Row(
                                modifier = Modifier
                                    .sameBeatCardSurface(shape = RoundedCornerShape(16.dp), tokens = recentChipTokens)
                                    .clickable { onJoinRoom(room.code) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column {
                                    Text(
                                        text = room.code,
                                        color = SameBeatColors.PrimaryText,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                    Text(
                                        text = "$liveCount listening",
                                        color = SameBeatColors.SecondaryText,
                                        fontSize = 11.sp,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Horizontally scrollable Mood Filter Chips (when connected & loaded)
            if (homeFeedState.moodChips.isNotEmpty()) {
                item(key = "home_mood_chips") {
                    com.listen.samebeat.ui.components.HomeMoodChipsRow(
                        chips = homeFeedState.moodChips,
                        selectedParams = homeFeedState.selectedMoodParams,
                        onSelectChip = onSelectHomeMoodChip
                    )
                }
            }

            // Eye-catching animated YouTube Music Connect / Expired Banner (auto-hides on connect)
            item(key = "ytm_connect_card") {
                androidx.compose.animation.AnimatedVisibility(
                    visible = showYtmConnectBanner,
                    enter = androidx.compose.animation.expandVertically() + androidx.compose.animation.fadeIn(),
                    exit = androidx.compose.animation.shrinkVertically() + androidx.compose.animation.fadeOut()
                ) {
                    YouTubeMusicConnectCard(
                        ytMusicStatus = ytMusicStatus,
                        ytMusicError = ytMusicError,
                        onConnect = onConnectYouTubeMusic,
                        onDismiss = onDismissYtmBanner
                    )
                }
            }

            // Recently Played (Local Room history — always reachable even offline / without YT Music)
            if (recentlyPlayed.isNotEmpty()) {
                item(key = "recently_played_section") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Recently Played",
                            color = SameBeatColors.PrimaryText,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(recentlyPlayed.take(20), key = { "rp_${it.id}" }) { track ->
                                Column(
                                    modifier = Modifier
                                        .width(124.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .combinedClickable(
                                            onClick = { onPlayTrackNow(track) },
                                            onLongClick = { onOpenTrackOptions(track) }
                                        )
                                ) {
                                    Box(modifier = Modifier.size(124.dp)) {
                                        SameBeatArtwork(
                                            url = track.thumbUrl,
                                            contentDescription = track.title,
                                            imageLoader = imageLoader,
                                            cornerRadius = 14.dp,
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(14.dp))
                                        )
                                        com.listen.samebeat.ui.components.DownloadedTrackBadge(
                                            isCompleted = track.id in completedDownloadIds,
                                            isDownloading = track.id in downloadingIds,
                                            onArtwork = true,
                                            sizeDp = 13,
                                            modifier = Modifier
                                                .align(Alignment.TopStart)
                                                .padding(6.dp)
                                        )
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .padding(6.dp)
                                                .size(26.dp)
                                                .clip(CircleShape)
                                                .background(Color.Black.copy(alpha = 0.62f))
                                                .clickable { onOpenTrackOptions(track) },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.MoreVert,
                                                contentDescription = "Song options",
                                                tint = SameBeatColors.PrimaryText,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = track.title,
                                        color = SameBeatColors.PrimaryText,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = track.artist.ifBlank { "SameBeat" },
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

            // Inline Home Feed error state with Retry (Midnight Aurora style)
            val feedErr = homeFeedState.errorMessage
            if (!feedErr.isNullOrBlank()) {
                item(key = "home_feed_error_card") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(SameBeatColors.DangerCoral.copy(alpha = 0.12f))
                            .border(1.dp, SameBeatColors.DangerCoral.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Couldn't load Home feed",
                                color = SameBeatColors.PrimaryText,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                            Text(
                                text = feedErr,
                                color = SameBeatColors.SecondaryText,
                                fontSize = 11.5.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(SameBeatColors.SurfaceCard)
                                .border(1.dp, SameBeatColors.CyanBorder, RoundedCornerShape(999.dp))
                                .clickable(onClick = onRefreshYouTubeMusic)
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = "Retry",
                                color = SameBeatColors.AuroraCyan,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            // Rich Personalized YouTube Music Home Feed Sections (or smooth shimmer skeleton while loading)
            if (homeFeedState.isLoading && homeFeedState.sections.isEmpty()) {
                item(key = "home_feed_skeleton") {
                    com.listen.samebeat.ui.components.HomeFeedSkeletonLoader()
                }
            } else if (homeFeedState.sections.isNotEmpty()) {
                items(homeFeedState.sections, key = { it.id }) { section ->
                    com.listen.samebeat.ui.components.HomeFeedSectionBlock(
                        section = section,
                        imageLoader = imageLoader,
                        onPlayTrackNow = onPlayTrackNow,
                        onPlayAllTracks = onPlayAllTracks,
                        onOpenTrackOptions = onOpenTrackOptions,
                        onOpenPlaylist = onOpenPlaylist,
                        onOpenArtistChannel = onOpenArtistChannel,
                        completedDownloadIds = completedDownloadIds,
                        downloadingIds = downloadingIds
                    )
                }
            }

            // Listen Again (3-column grid fallback / local history)
            item(key = "listen_again_section") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Listen again",
                    color = SameBeatColors.PrimaryText,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
                if (listenAgain.isEmpty()) {
                    EmptySectionCard(
                        title = "No listening history yet",
                        subtitle = "Songs you play solo or in rooms appear here automatically."
                    )
                } else {
                    listenAgain.take(9).chunked(3).forEach { rowTracks ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            rowTracks.forEach { track ->
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(14.dp))
                                        .combinedClickable(
                                            onClick = { onPlayTrackNow(track) },
                                            onLongClick = { onOpenTrackOptions(track) }
                                        )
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
                                            cornerRadius = 14.dp,
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(14.dp))
                                        )
                                        com.listen.samebeat.ui.components.DownloadedTrackBadge(
                                            isCompleted = track.id in completedDownloadIds,
                                            isDownloading = track.id in downloadingIds,
                                            onArtwork = true,
                                            sizeDp = 13,
                                            modifier = Modifier
                                                .align(Alignment.TopStart)
                                                .padding(6.dp)
                                        )
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .padding(6.dp)
                                                .size(26.dp)
                                                .clip(CircleShape)
                                                .background(Color.Black.copy(alpha = 0.62f))
                                                .clickable { onOpenTrackOptions(track) },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.MoreVert,
                                                contentDescription = "Song options",
                                                tint = SameBeatColors.PrimaryText,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(5.dp))
                                    Text(
                                        text = track.title,
                                        color = SameBeatColors.PrimaryText,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            repeat(3 - rowTracks.size) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }

        // Liked Songs
        if (likedSongs.isNotEmpty()) {
            item(key = "liked_songs_section") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Liked songs",
                            color = SameBeatColors.PrimaryText,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                        Text(
                            text = if (showAllLiked) "Show less" else "See all",
                            color = SameBeatColors.AuroraCyan,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { showAllLiked = !showAllLiked }
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }

                    if (showAllLiked) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            likedSongs.forEach { track ->
                                CompactTrackRow(
                                    track = track,
                                    imageLoader = imageLoader,
                                    onPlay = { onPlayTrackNow(track) },
                                    onOptions = { onOpenTrackOptions(track) },
                                    isDownloaded = track.id in completedDownloadIds,
                                    isDownloading = track.id in downloadingIds
                                )
                            }
                        }
                    } else {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(likedSongs.take(15), key = { it.id }) { track ->
                                Column(
                                    modifier = Modifier
                                        .width(128.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .combinedClickable(
                                            onClick = { onPlayTrackNow(track) },
                                            onLongClick = { onOpenTrackOptions(track) }
                                        )
                                ) {
                                    Box(modifier = Modifier.size(128.dp)) {
                                        SameBeatArtwork(
                                            url = track.thumbUrl,
                                            contentDescription = track.title,
                                            imageLoader = imageLoader,
                                            cornerRadius = 14.dp,
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(14.dp))
                                        )
                                        com.listen.samebeat.ui.components.DownloadedTrackBadge(
                                            isCompleted = track.id in completedDownloadIds,
                                            isDownloading = track.id in downloadingIds,
                                            onArtwork = true,
                                            sizeDp = 13,
                                            modifier = Modifier
                                                .align(Alignment.TopStart)
                                                .padding(6.dp)
                                        )
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .padding(6.dp)
                                                .size(26.dp)
                                                .clip(CircleShape)
                                                .background(Color.Black.copy(alpha = 0.62f))
                                                .clickable { onOpenTrackOptions(track) },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.MoreVert,
                                                contentDescription = "Song options",
                                                tint = SameBeatColors.PrimaryText,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = track.title,
                                        color = SameBeatColors.PrimaryText,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = track.artist.ifBlank { "Unknown Artist" },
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
        }

        // Your Playlists
        if (playlists.isNotEmpty()) {
            item(key = "home_playlists_section") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Your Playlists",
                        color = SameBeatColors.PrimaryText,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(playlists, key = { it.id }) { playlist ->
                            PlaylistCardItem(
                                playlist = playlist,
                                imageLoader = imageLoader,
                                onClick = { onOpenPlaylist(playlist) }
                            )
                        }
                    }
                }
            }
        }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SoloSearchTab(
    searchQuery: String,
    searchHistory: List<String>,
    searchArtists: List<com.listen.samebeat.data.model.SimilarArtistItem> = emptyList(),
    searchPinnedArtist: com.listen.samebeat.data.model.SimilarArtistItem? = null,
    searchResults: List<Track>,
    searchError: String?,
    isSearching: Boolean,
    bottomPadding: Dp,
    imageLoader: ImageLoader,
    onSearchQueryChange: (String) -> Unit,
    onSubmitSearchQuery: (String) -> Unit,
    onRemoveSearchHistoryItem: (String) -> Unit,
    onClearSearchHistory: () -> Unit,
    onPlayTrackNow: (Track) -> Unit,
    onAddTrackToQueue: (Track, Boolean) -> Unit,
    onOpenTrackOptions: (Track) -> Unit,
    onOpenArtist: (Track) -> Unit = {},
    onOpenArtistChannel: (String, String) -> Unit = { _, _ -> },
    completedDownloadIds: Set<String> = emptySet(),
    downloadingIds: Set<String> = emptySet()
) {
    val focusManager = LocalFocusManager.current
    var isSearchFocused by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 12.dp, bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item(key = "search_title") {
            Text(
                text = "Search",
                color = SameBeatColors.PrimaryText,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        }

        item(key = "search_bar") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(SameBeatColors.SurfaceCard)
                    .border(
                        1.dp,
                        if (isSearchFocused) SameBeatColors.AuroraCyan.copy(alpha = 0.65f)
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
                            fontSize = 14.5.sp,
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
                            fontSize = 15.sp
                        ),
                        cursorBrush = SolidColor(SameBeatColors.AuroraCyan),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { isSearchFocused = it.isFocused }
                    )
                }
                if (isSearching) {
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
                }
            }
        }

        // Recent Search History (focused & empty)
        if (isSearchFocused && searchQuery.isEmpty() && searchHistory.isNotEmpty()) {
            item(key = "solo_recent_searches") {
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
                                    } else false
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

        if (searchQuery.isNotBlank()) {
            if (!searchError.isNullOrBlank() && searchPinnedArtist == null && searchArtists.isEmpty() && searchResults.isEmpty() && !isSearching) {
                item(key = "search_error") {
                    EmptySectionCard(title = "No results", subtitle = searchError)
                }
            } else {
                // Single established artist hero card ONLY when the query is clearly an established artist name
                if (searchPinnedArtist != null) {
                    item(key = "search_pinned_artist_header") {
                        Text(
                            text = "Artist",
                            color = SameBeatColors.SecondaryText,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                    item(key = "pinned_artist_${searchPinnedArtist.channelId}") {
                        SearchArtistCardRow(
                            artist = searchPinnedArtist,
                            isHighlighted = true,
                            imageLoader = imageLoader,
                            onClick = { onOpenArtistChannel(searchPinnedArtist.channelId, searchPinnedArtist.name) }
                        )
                    }
                }

                // Songs FIRST — relevance-ranked while preserving InnerTube lyric matches
                if (searchResults.isNotEmpty()) {
                    if (searchPinnedArtist != null || searchArtists.isNotEmpty()) {
                        item(key = "search_songs_header") {
                            Text(
                                text = "Songs",
                                color = SameBeatColors.SecondaryText,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    }
                    items(searchResults, key = { it.id }) { track ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(SameBeatColors.SurfaceCard)
                                .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(16.dp))
                                .clickable { onPlayTrackNow(track) }
                                .padding(10.dp),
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
                                        isCompleted = track.id in completedDownloadIds,
                                        isDownloading = track.id in downloadingIds,
                                        sizeDp = 13
                                    )
                                    Text(
                                        text = track.artist.ifBlank { "Unknown Artist" },
                                        color = SameBeatColors.AuroraCyan,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .weight(1f, fill = false)
                                            .clip(RoundedCornerShape(4.dp))
                                            .clickable { onOpenArtist(track) }
                                    )
                                    if (track.durationMs > 0L) {
                                        Text(
                                            text = " • ${formatTimeMs(track.durationMs)}",
                                            color = SameBeatColors.SecondaryText,
                                            fontSize = 12.sp,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                            IconButton(
                                onClick = { onAddTrackToQueue(track, false) },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = "Add to queue",
                                    tint = SameBeatColors.AuroraCyan,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            IconButton(
                                onClick = { onOpenTrackOptions(track) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.MoreVert,
                                    contentDescription = "Song options",
                                    tint = SameBeatColors.SecondaryText,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }

                // Established Artists BELOW Songs (capped at max 3 established channels)
                if (searchArtists.isNotEmpty()) {
                    item(key = "search_artists_header") {
                        Text(
                            text = if (searchArtists.size == 1) "Artist" else "Artists",
                            color = SameBeatColors.SecondaryText,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                    }
                    items(searchArtists, key = { "artist_${it.channelId}" }) { artist ->
                        SearchArtistCardRow(
                            artist = artist,
                            isHighlighted = false,
                            imageLoader = imageLoader,
                            onClick = { onOpenArtistChannel(artist.channelId, artist.name) }
                        )
                    }
                }
            }
        } else if (!isSearchFocused) {
            item(key = "search_empty_hint") {
                EmptySectionCard(
                    title = "Find any song, artist, or lyric",
                    subtitle = "Tap the search bar to search songs, artists, or revisit recent queries."
                )
            }
        }
    }
}

@Composable
fun SearchArtistCardRow(
    artist: com.listen.samebeat.data.model.SimilarArtistItem,
    isHighlighted: Boolean,
    imageLoader: ImageLoader,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(SameBeatColors.SurfaceCard)
            .border(
                1.dp,
                if (isHighlighted) SameBeatColors.AuroraCyan.copy(alpha = 0.45f)
                else SameBeatColors.BorderSubtle,
                RoundedCornerShape(18.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SameBeatArtwork(
            url = artist.thumbUrl,
            contentDescription = artist.name,
            imageLoader = imageLoader,
            cornerRadius = 999.dp,
            modifier = Modifier
                .size(50.dp)
                .clip(CircleShape)
                .border(
                    1.dp,
                    if (isHighlighted) SameBeatColors.AuroraCyan.copy(alpha = 0.6f)
                    else SameBeatColors.BorderSubtle,
                    CircleShape
                )
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = artist.name,
                color = SameBeatColors.PrimaryText,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = artist.subscriberText.ifBlank { "Artist" },
                color = SameBeatColors.SecondaryText,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = "Open artist channel",
            tint = SameBeatColors.AuroraCyan,
            modifier = Modifier.size(20.dp)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SoloLibraryTab(
    ytMusicStatus: YtMusicStatus,
    ytMusicError: String?,
    isSyncingYtm: Boolean,
    likedSongs: List<Track>,
    playlists: List<PlaylistSummary>,
    subscribedArtists: List<com.listen.samebeat.data.model.SimilarArtistItem> = emptyList(),
    localPlaylists: List<com.listen.samebeat.ui.SameBeatViewModel.LocalPlaylistWithTracks>,
    downloadedTracks: List<com.listen.samebeat.data.local.DownloadedTrackEntity>,
    isLocalFileReadable: (String) -> Boolean,
    bottomPadding: Dp,
    imageLoader: ImageLoader,
    onConnectYouTubeMusic: () -> Unit,
    onRefreshYouTubeMusic: () -> Unit,
    onPlayTrackNow: (Track) -> Unit,
    onOpenTrackOptions: (Track) -> Unit,
    onOpenArtist: (Track) -> Unit = {},
    onOpenArtistChannel: (String, String) -> Unit = { _, _ -> },
    onOpenPlaylist: (PlaylistSummary) -> Unit,
    onCreateLocalPlaylist: (String) -> Unit,
    onCreatePlaylist: (
        name: String,
        description: String,
        syncToYouTubeMusic: Boolean,
        privacy: com.listen.samebeat.data.model.PlaylistPrivacy,
        onResult: (Result<Unit>) -> Unit
    ) -> Unit = { name, _, _, _, onRes ->
        onCreateLocalPlaylist(name)
        onRes(Result.success(Unit))
    },
    onOpenLocalPlaylist: (String) -> Unit,
    onRenameLocalPlaylist: (String, String) -> Unit,
    onDeleteLocalPlaylist: (String) -> Unit,
    onCancelDownload: (String) -> Unit,
    onRetryDownload: (com.listen.samebeat.data.local.DownloadedTrackEntity) -> Unit,
    onDeleteDownload: (String) -> Unit,
    completedDownloadIds: Set<String> = emptySet(),
    downloadingIds: Set<String> = emptySet(),
    showYtmConnectBanner: Boolean = false,
    onDismissYtmBanner: () -> Unit = {}
) {
    var showAllLiked by remember { mutableStateOf(false) }
    var showCreatePlaylistDialog by remember { mutableStateOf(false) }
    var newPlaylistName by remember { mutableStateOf("") }
    var renamingPlaylist by remember { mutableStateOf<com.listen.samebeat.data.local.LocalPlaylistEntity?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var pendingDeleteDownload by remember { mutableStateOf<com.listen.samebeat.data.local.DownloadedTrackEntity?>(null) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 12.dp, bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item(key = "library_header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Library",
                    color = SameBeatColors.PrimaryText,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
                if (ytMusicStatus == YtMusicStatus.CONNECTED) {
                    IconButton(onClick = onRefreshYouTubeMusic, modifier = Modifier.size(36.dp)) {
                        if (isSyncingYtm) {
                            CircularProgressIndicator(
                                color = SameBeatColors.AuroraCyan,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp)
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Sync library",
                                tint = SameBeatColors.AuroraCyan,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }

        item(key = "library_ytm_connect") {
            androidx.compose.animation.AnimatedVisibility(
                visible = showYtmConnectBanner,
                enter = androidx.compose.animation.expandVertically() + androidx.compose.animation.fadeIn(),
                exit = androidx.compose.animation.shrinkVertically() + androidx.compose.animation.fadeOut()
            ) {
                YouTubeMusicConnectCard(
                    ytMusicStatus = ytMusicStatus,
                    ytMusicError = ytMusicError,
                    onConnect = onConnectYouTubeMusic,
                    onDismiss = onDismissYtmBanner
                )
            }
        }

        if (subscribedArtists.isNotEmpty()) {
            item(key = "library_subscribed_artists") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Artists",
                            color = SameBeatColors.PrimaryText,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                        Text(
                            text = "${subscribedArtists.size} subscribed",
                            color = SameBeatColors.AuroraCyan,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1
                        )
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(subscribedArtists, key = { "lib_artist_${it.channelId}" }) { artist ->
                            Column(
                                modifier = Modifier
                                    .width(84.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable { onOpenArtistChannel(artist.channelId, artist.name) }
                                    .padding(vertical = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                val isMinimalLib = LocalSameBeatTheme.current.isMinimalStyle
                                SameBeatArtwork(
                                    url = artist.thumbUrl,
                                    contentDescription = artist.name,
                                    imageLoader = imageLoader,
                                    cornerRadius = 999.dp,
                                    modifier = Modifier
                                        .size(72.dp)
                                        .clip(CircleShape)
                                        .then(
                                            if (isMinimalLib) Modifier
                                            else Modifier.border(1.dp, SameBeatColors.AuroraCyan.copy(alpha = 0.45f), CircleShape)
                                        )
                                )
                                Text(
                                    text = artist.name,
                                    color = SameBeatColors.PrimaryText,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (artist.subscriberText.isNotBlank()) {
                                    Text(
                                        text = artist.subscriberText,
                                        color = SameBeatColors.SecondaryText,
                                        fontSize = 10.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Local Custom Playlists (Phase 2)
        item(key = "library_local_playlists") {
            val isMinimalLocalPl = LocalSameBeatTheme.current.isMinimalStyle
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Local Playlists",
                        color = SameBeatColors.PrimaryText,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(
                                if (isMinimalLocalPl) Color(0xFF212121)
                                else SameBeatColors.AuroraCyan.copy(alpha = 0.16f)
                            )
                            .then(
                                if (isMinimalLocalPl) Modifier
                                else Modifier.border(1.dp, SameBeatColors.AuroraCyan, RoundedCornerShape(999.dp))
                            )
                            .clickable {
                                newPlaylistName = ""
                                showCreatePlaylistDialog = true
                            }
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "New local playlist",
                            tint = if (isMinimalLocalPl) Color.White else SameBeatColors.AuroraCyan,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "New",
                            color = if (isMinimalLocalPl) Color.White else SameBeatColors.AuroraCyan,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                }

                if (localPlaylists.isEmpty()) {
                    EmptySectionCard(
                        title = "No local playlists yet",
                        subtitle = "Tap + New to create a custom on-device playlist, or add any song from its 3-dot menu."
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        localPlaylists.forEach { item ->
                            val coverUrl = item.tracks.firstOrNull()?.artworkUrl
                            var menuExpanded by remember { mutableStateOf(false) }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .let { mod ->
                                        if (isMinimalLocalPl) {
                                            mod.clip(RoundedCornerShape(8.dp))
                                        } else {
                                            mod
                                                .clip(RoundedCornerShape(16.dp))
                                                .background(SameBeatColors.SurfaceCard)
                                                .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(16.dp))
                                        }
                                    }
                                    .clickable { onOpenLocalPlaylist(item.playlist.id) }
                                    .padding(horizontal = if (isMinimalLocalPl) 2.dp else 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (!coverUrl.isNullOrBlank()) {
                                    SameBeatArtwork(
                                        url = coverUrl,
                                        contentDescription = item.playlist.name,
                                        imageLoader = imageLoader,
                                        cornerRadius = if (isMinimalLocalPl) 6.dp else 11.dp,
                                        modifier = Modifier.size(50.dp)
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(50.dp)
                                            .clip(RoundedCornerShape(if (isMinimalLocalPl) 6.dp else 11.dp))
                                            .background(SameBeatColors.ElevatedSurface)
                                            .then(
                                                if (isMinimalLocalPl) Modifier
                                                else Modifier.border(1.dp, SameBeatColors.CyanBorder, RoundedCornerShape(11.dp))
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.LibraryAdd,
                                            contentDescription = null,
                                            tint = if (isMinimalLocalPl) Color.White else SameBeatColors.AuroraLavender,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.playlist.name,
                                        color = SameBeatColors.PrimaryText,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${item.tracks.size} ${if (item.tracks.size == 1) "track" else "tracks"} • On-device",
                                        color = SameBeatColors.SecondaryText,
                                        fontSize = 12.sp,
                                        maxLines = 1
                                    )
                                }
                                Box {
                                    IconButton(
                                        onClick = { menuExpanded = true },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.MoreVert,
                                            contentDescription = "Playlist options",
                                            tint = SameBeatColors.SecondaryText,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    val libMenuTokens = LocalSameBeatTheme.current
                                    androidx.compose.material3.DropdownMenu(
                                        expanded = menuExpanded,
                                        onDismissRequest = { menuExpanded = false },
                                        containerColor = if (libMenuTokens.isGlassStyle) Color.Transparent else libMenuTokens.menuSurface,
                                        modifier = Modifier.sameBeatGlassPopupSurface(RoundedCornerShape(16.dp), libMenuTokens)
                                    ) {
                                        androidx.compose.material3.DropdownMenuItem(
                                            text = { Text("Rename", color = SameBeatColors.PrimaryText) },
                                            onClick = {
                                                menuExpanded = false
                                                renamingPlaylist = item.playlist
                                                renameDraft = item.playlist.name
                                            }
                                        )
                                        androidx.compose.material3.DropdownMenuItem(
                                            text = { Text("Delete", color = SameBeatColors.DangerCoral) },
                                            onClick = {
                                                menuExpanded = false
                                                onDeleteLocalPlaylist(item.playlist.id)
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Offline Downloads Section (Phase 2)
        item(key = "library_downloads") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Downloads",
                        color = SameBeatColors.PrimaryText,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                    if (downloadedTracks.isNotEmpty()) {
                        val completedCount = downloadedTracks.count {
                            it.status == com.listen.samebeat.data.download.DownloadStatus.COMPLETED
                        }
                        Text(
                            text = "$completedCount offline",
                            color = SameBeatColors.AuroraEmerald,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }

                if (downloadedTracks.isEmpty()) {
                    EmptySectionCard(
                        title = "No offline downloads yet",
                        subtitle = "Download songs from any 3-dot menu or local playlist to play with zero internet."
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        downloadedTracks.forEach { dl ->
                            androidx.compose.runtime.key(dl.videoId) {
                                val readable = dl.videoId in completedDownloadIds
                                val sdUnavailable = com.listen.samebeat.data.download.DownloadStorageHelper
                                    .isSdCardTrackUnavailable(dl, readable)
                                val dismissState = rememberSwipeToDismissBoxState(
                                    confirmValueChange = { value ->
                                        if (value == SwipeToDismissBoxValue.EndToStart) {
                                            pendingDeleteDownload = dl
                                        }
                                        false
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
                                                    .clip(RoundedCornerShape(14.dp))
                                                    .background(SameBeatColors.DangerCoral.copy(alpha = 0.22f))
                                                    .padding(end = 16.dp),
                                                contentAlignment = Alignment.CenterEnd
                                            ) {
                                                Text(
                                                    text = "Delete",
                                                    color = SameBeatColors.DangerCoral,
                                                    fontSize = 12.5.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                    }
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .let { mod ->
                                                val dlTokens = LocalSameBeatTheme.current
                                                when {
                                                    dlTokens.isMinimalStyle -> mod
                                                        .clip(RoundedCornerShape(8.dp))
                                                        .background(dlTokens.background)
                                                    dlTokens.isGlassStyle -> mod
                                                        .sameBeatCardSurface(RoundedCornerShape(14.dp), dlTokens)
                                                    else -> mod
                                                        .clip(RoundedCornerShape(14.dp))
                                                        .background(SameBeatColors.SurfaceCard)
                                                        .border(
                                                            1.dp,
                                                            if (sdUnavailable) SameBeatColors.DangerCoral.copy(alpha = 0.5f)
                                                            else SameBeatColors.BorderSubtle,
                                                            RoundedCornerShape(14.dp)
                                                        )
                                                }
                                            }
                                            .clickable {
                                                onPlayTrackNow(
                                                    Track(
                                                        id = dl.videoId,
                                                        title = dl.title,
                                                        artist = dl.artist,
                                                        thumbUrl = dl.artworkUrl,
                                                        durationMs = dl.durationMs
                                                    )
                                                )
                                            }
                                            .padding(
                                                horizontal = if (LocalSameBeatTheme.current.isMinimalStyle) 2.dp else 10.dp,
                                                vertical = 8.dp
                                            ),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        SameBeatArtwork(
                                            url = dl.artworkUrl,
                                            contentDescription = dl.title,
                                            imageLoader = imageLoader,
                                            cornerRadius = if (LocalSameBeatTheme.current.isMinimalStyle) 6.dp else 10.dp,
                                            modifier = Modifier.size(46.dp)
                                        )
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = dl.title,
                                                color = SameBeatColors.PrimaryText,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            val storageBadge = if (dl.storageType == com.listen.samebeat.data.model.DownloadStorageType.SD_CARD.name) {
                                                "SD Card"
                                            } else {
                                                "Internal"
                                            }
                                            val statusText = when {
                                                sdUnavailable -> "SD card unavailable"
                                                dl.status == com.listen.samebeat.data.download.DownloadStatus.DOWNLOADING ->
                                                    "Downloading ${dl.progress}% • $storageBadge"
                                                dl.status == com.listen.samebeat.data.download.DownloadStatus.FAILED ->
                                                    "Download failed • Tap retry"
                                                else ->
                                                    "$storageBadge • ${com.listen.samebeat.data.download.DownloadStorageHelper.formatBytes(dl.sizeBytes)}"
                                            }
                                            val statusColor = when {
                                                sdUnavailable || dl.status == com.listen.samebeat.data.download.DownloadStatus.FAILED ->
                                                    SameBeatColors.DangerCoral
                                                dl.status == com.listen.samebeat.data.download.DownloadStatus.DOWNLOADING ->
                                                    SameBeatColors.AuroraCyan
                                                else -> SameBeatColors.AuroraEmerald
                                            }
                                            Text(
                                                text = statusText,
                                                color = statusColor,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }

                                        when (dl.status) {
                                            com.listen.samebeat.data.download.DownloadStatus.DOWNLOADING -> {
                                                IconButton(
                                                    onClick = { onCancelDownload(dl.videoId) },
                                                    modifier = Modifier.size(32.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.Close,
                                                        contentDescription = "Cancel download",
                                                        tint = SameBeatColors.DangerCoral,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            }
                                            com.listen.samebeat.data.download.DownloadStatus.FAILED -> {
                                                IconButton(
                                                    onClick = { onRetryDownload(dl) },
                                                    modifier = Modifier.size(32.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.Refresh,
                                                        contentDescription = "Retry download",
                                                        tint = SameBeatColors.AuroraCyan,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                                IconButton(
                                                    onClick = { pendingDeleteDownload = dl },
                                                    modifier = Modifier.size(32.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.DeleteOutline,
                                                        contentDescription = "Remove failed download",
                                                        tint = SameBeatColors.DangerCoral.copy(alpha = 0.85f),
                                                        modifier = Modifier.size(19.dp)
                                                    )
                                                }
                                            }
                                            else -> {
                                                IconButton(
                                                    onClick = { pendingDeleteDownload = dl },
                                                    modifier = Modifier.size(32.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.DeleteOutline,
                                                        contentDescription = "Delete download",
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
                }
            }
        }

        // Synced YouTube Music Playlists
        item(key = "library_playlists") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Synced Playlists",
                    color = SameBeatColors.PrimaryText,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
                if (playlists.isEmpty()) {
                    EmptySectionCard(
                        title = "No playlists synced yet",
                        subtitle = "Connect your music account above to browse and play your synced playlists."
                    )
                } else {
                    val isMinimalSyncedPl = LocalSameBeatTheme.current.isMinimalStyle
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        playlists.forEach { playlist ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .let { mod ->
                                        if (isMinimalSyncedPl) {
                                            mod.clip(RoundedCornerShape(8.dp))
                                        } else {
                                            mod
                                                .clip(RoundedCornerShape(16.dp))
                                                .background(SameBeatColors.SurfaceCard)
                                                .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(16.dp))
                                        }
                                    }
                                    .clickable { onOpenPlaylist(playlist) }
                                    .padding(horizontal = if (isMinimalSyncedPl) 2.dp else 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                SameBeatArtwork(
                                    url = playlist.thumbUrl,
                                    contentDescription = playlist.title,
                                    imageLoader = imageLoader,
                                    cornerRadius = if (isMinimalSyncedPl) 6.dp else 11.dp,
                                    modifier = Modifier.size(52.dp)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = playlist.title,
                                        color = SameBeatColors.PrimaryText,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (playlist.trackCount > 0) "${playlist.trackCount} songs • Tap to view"
                                        else "Tap to view",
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
        }

        // Liked Songs
        item(key = "library_liked_songs") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Liked Songs",
                        color = SameBeatColors.PrimaryText,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                    if (likedSongs.size > 5) {
                        Text(
                            text = if (showAllLiked) "Show less" else "See all (${likedSongs.size})",
                            color = SameBeatColors.AuroraCyan,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { showAllLiked = !showAllLiked }
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                if (likedSongs.isEmpty()) {
                    EmptySectionCard(
                        title = "No liked songs cached",
                        subtitle = "Connect your music account to sync your Liked Songs privately on-device."
                    )
                } else {
                    val visible = if (showAllLiked) likedSongs else likedSongs.take(5)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        visible.forEach { track ->
                            CompactTrackRow(
                                track = track,
                                imageLoader = imageLoader,
                                onPlay = { onPlayTrackNow(track) },
                                onOptions = { onOpenTrackOptions(track) },
                                onArtistClick = { onOpenArtist(track) },
                                isDownloaded = track.id in completedDownloadIds,
                                isDownloading = track.id in downloadingIds
                            )
                        }
                    }
                }
            }
        }
    }

    if (showCreatePlaylistDialog) {
        val isYtmConnected = ytMusicStatus == YtMusicStatus.CONNECTED
        var newPlaylistDesc by remember { mutableStateOf("") }
        var syncToYtm by remember(isYtmConnected) { mutableStateOf(isYtmConnected) }
        var privacy by remember { mutableStateOf(com.listen.samebeat.data.model.PlaylistPrivacy.PRIVATE) }
        var isCreating by remember { mutableStateOf(false) }
        var createError by remember { mutableStateOf<String?>(null) }
        var authExpiredError by remember { mutableStateOf(false) }

        LaunchedEffect(isYtmConnected) {
            if (isYtmConnected && authExpiredError) {
                authExpiredError = false
                createError = null
            }
        }

        fun submitCreate() {
            val clean = newPlaylistName.trim()
            if (clean.isBlank() || isCreating) return
            isCreating = true
            createError = null
            authExpiredError = false
            onCreatePlaylist(clean, newPlaylistDesc.trim(), syncToYtm, privacy) { res ->
                isCreating = false
                res.onSuccess {
                    newPlaylistName = ""
                    showCreatePlaylistDialog = false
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

        androidx.compose.material3.AlertDialog(
            onDismissRequest = { if (!isCreating) showCreatePlaylistDialog = false },
            containerColor = SameBeatColors.DialogSurface,
            titleContentColor = SameBeatColors.PrimaryText,
            title = {
                Text(
                    text = if (isYtmConnected || authExpiredError) "New playlist" else "New local playlist",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    androidx.compose.material3.OutlinedTextField(
                        value = newPlaylistName,
                        onValueChange = {
                            newPlaylistName = it
                            createError = null
                        },
                        singleLine = true,
                        enabled = !isCreating,
                        placeholder = { Text("Late Night Vibes") },
                        modifier = Modifier.fillMaxWidth(),
                        colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = SameBeatColors.AuroraCyan,
                            unfocusedBorderColor = SameBeatColors.BorderSubtle,
                            focusedTextColor = SameBeatColors.PrimaryText,
                            unfocusedTextColor = SameBeatColors.PrimaryText
                        )
                    )

                    if (isYtmConnected || authExpiredError) {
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
                                    text = if (syncToYtm) "Appears in your connected music library" else "Saves locally on this device",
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
                                    checkedThumbColor = Color.Black,
                                    checkedTrackColor = SameBeatColors.AuroraCyan
                                )
                            )
                        }

                        if (syncToYtm) {
                            androidx.compose.material3.OutlinedTextField(
                                value = newPlaylistDesc,
                                onValueChange = { newPlaylistDesc = it },
                                singleLine = true,
                                enabled = !isCreating,
                                placeholder = { Text("Description (optional)") },
                                modifier = Modifier.fillMaxWidth(),
                                colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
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
                                                else SameBeatColors.ElevatedSurface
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
                            color = Color(0xFFFB7185),
                            fontSize = 12.sp
                        )
                    }
                }
            },
            confirmButton = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (isCreating) {
                        CircularProgressIndicator(
                            color = SameBeatColors.AuroraCyan,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    if (authExpiredError) {
                        androidx.compose.material3.TextButton(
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
                        androidx.compose.material3.TextButton(
                            onClick = { submitCreate() },
                            enabled = newPlaylistName.isNotBlank() && !isCreating
                        ) {
                            Text(
                                text = if (createError != null) "Retry" else "Create",
                                color = SameBeatColors.AuroraCyan,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(
                    onClick = { showCreatePlaylistDialog = false },
                    enabled = !isCreating
                ) {
                    Text("Cancel", color = SameBeatColors.SecondaryText)
                }
            }
        )
    }

    renamingPlaylist?.let { target ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { renamingPlaylist = null },
            containerColor = SameBeatColors.DialogSurface,
            titleContentColor = SameBeatColors.PrimaryText,
            title = { Text("Rename playlist", fontWeight = FontWeight.Bold) },
            text = {
                androidx.compose.material3.OutlinedTextField(
                    value = renameDraft,
                    onValueChange = { renameDraft = it },
                    singleLine = true,
                    colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = SameBeatColors.AuroraCyan,
                        unfocusedBorderColor = SameBeatColors.BorderSubtle,
                        focusedTextColor = SameBeatColors.PrimaryText,
                        unfocusedTextColor = SameBeatColors.PrimaryText
                    )
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        val clean = renameDraft.trim()
                        if (clean.isNotBlank()) {
                            onRenameLocalPlaylist(target.id, clean)
                            renamingPlaylist = null
                        }
                    }
                ) {
                    Text("Save", color = SameBeatColors.AuroraCyan, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { renamingPlaylist = null }) {
                    Text("Cancel", color = SameBeatColors.SecondaryText)
                }
            }
        )
    }

    pendingDeleteDownload?.let { target ->
        val config = com.listen.samebeat.data.model.DownloadDeleteConfirmHelper.buildDialogConfig(
            trackTitle = target.title,
            sizeBytes = target.sizeBytes
        )
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pendingDeleteDownload = null },
            containerColor = SameBeatColors.DialogSurface,
            titleContentColor = SameBeatColors.PrimaryText,
            textContentColor = SameBeatColors.SecondaryText,
            title = {
                com.listen.samebeat.ui.components.ForceDarkDialogSystemBars()
                Text(config.title, fontWeight = FontWeight.Bold)
            },
            text = { Text(config.message) },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        onDeleteDownload(target.videoId)
                        pendingDeleteDownload = null
                    }
                ) {
                    Text(
                        text = config.confirmLabel,
                        color = SameBeatColors.DangerCoral,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { pendingDeleteDownload = null }) {
                    Text(config.cancelLabel, color = SameBeatColors.SecondaryText)
                }
            }
        )
    }
}

@Composable
private fun YouTubeMusicConnectCard(
    ytMusicStatus: YtMusicStatus,
    ytMusicError: String?,
    onConnect: () -> Unit,
    onDismiss: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val reducedMotion = remember(context) {
        runCatching {
            android.provider.Settings.Global.getFloat(
                context.contentResolver,
                android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        }.getOrDefault(false)
    }
    val isErrorOrExpired = ytMusicStatus == YtMusicStatus.EXPIRED || !ytMusicError.isNullOrBlank()
    val shimmerOffset = if (reducedMotion) {
        0f
    } else {
        val infiniteTransition = androidx.compose.animation.core.rememberInfiniteTransition(label = "ytmBannerShimmer")
        infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 900f,
            animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                animation = androidx.compose.animation.core.tween(
                    durationMillis = 3600,
                    easing = androidx.compose.animation.core.LinearEasing
                ),
                repeatMode = androidx.compose.animation.core.RepeatMode.Restart
            ),
            label = "ytmBannerBorderSweep"
        ).value
    }

    val cardShape = RoundedCornerShape(20.dp)
    val borderBrush = if (isErrorOrExpired) {
        Brush.linearGradient(
            colors = listOf(
                SameBeatColors.DangerCoral.copy(alpha = 0.85f),
                SameBeatColors.AuroraLavender.copy(alpha = 0.45f),
                SameBeatColors.DangerCoral.copy(alpha = 0.85f)
            )
        )
    } else {
        Brush.linearGradient(
            colors = listOf(
                SameBeatColors.AuroraCyan,
                SameBeatColors.AuroraEmerald,
                SameBeatColors.AuroraLavender,
                SameBeatColors.AuroraCyan
            ),
            start = androidx.compose.ui.geometry.Offset(shimmerOffset - 450f, 0f),
            end = androidx.compose.ui.geometry.Offset(shimmerOffset + 450f, 220f)
        )
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(SameBeatColors.SurfaceCard)
            .background(
                Brush.radialGradient(
                    colors = listOf(
                        if (isErrorOrExpired) SameBeatColors.DangerCoral.copy(alpha = 0.14f)
                        else SameBeatColors.AuroraCyan.copy(alpha = 0.14f),
                        if (isErrorOrExpired) Color.Transparent
                        else SameBeatColors.AuroraLavender.copy(alpha = 0.08f),
                        Color.Transparent
                    ),
                    radius = 600f
                )
            )
            .border(width = 1.4.dp, brush = borderBrush, shape = cardShape)
            .padding(14.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    SameBeatColors.AuroraCyan.copy(alpha = 0.22f),
                                    SameBeatColors.AuroraEmerald.copy(alpha = 0.22f),
                                    SameBeatColors.AuroraLavender.copy(alpha = 0.22f)
                                )
                            )
                        )
                        .border(1.dp, SameBeatColors.AuroraCyan.copy(alpha = 0.55f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MusicNote,
                        contentDescription = null,
                        tint = if (isErrorOrExpired) SameBeatColors.DangerCoral else SameBeatColors.AuroraCyan,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = when {
                            ytMusicStatus == YtMusicStatus.EXPIRED -> "Music account session expired"
                            !ytMusicError.isNullOrBlank() -> "Couldn't sync music library"
                            else -> "Connect your music account"
                        },
                        color = SameBeatColors.PrimaryText,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = ytMusicError
                            ?: "Connect privately on-device for your personalized Home feed, two-way likes, playlists, and subscribed artists.",
                        color = SameBeatColors.SecondaryText,
                        fontSize = 12.sp,
                        lineHeight = 16.5.sp
                    )
                }

                if (onDismiss != null && !isErrorOrExpired) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(26.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Dismiss banner",
                            tint = SameBeatColors.SecondaryText,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            if (!isErrorOrExpired) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("Home Feed", "2-Way Likes", "Playlists", "Artists").forEach { tag ->
                        Text(
                            text = tag,
                            color = SameBeatColors.PrimaryText.copy(alpha = 0.88f),
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(SameBeatColors.ElevatedSurface.copy(alpha = 0.9f))
                                .border(0.75.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(999.dp))
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Private • Cookies stay on-device",
                    color = SameBeatColors.SecondaryText.copy(alpha = 0.85f),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    SameBeatColors.AuroraCyan,
                                    SameBeatColors.AuroraEmerald
                                )
                            )
                        )
                        .clickable(onClick = onConnect)
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = if (ytMusicStatus == YtMusicStatus.EXPIRED) "Reconnect" else "Connect",
                        color = SameBeatColors.Background,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptySectionCard(title: String, subtitle: String) {
    val tokens = LocalSameBeatTheme.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .sameBeatCardSurface(RoundedCornerShape(16.dp), tokens)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = title,
            color = SameBeatColors.PrimaryText,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = subtitle,
            color = SameBeatColors.SecondaryText,
            fontSize = 12.sp
        )
    }
}

@Composable
private fun CompactTrackRow(
    track: Track,
    imageLoader: ImageLoader,
    onPlay: () -> Unit,
    onOptions: () -> Unit,
    onArtistClick: (() -> Unit)? = null,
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
            .clickable(onClick = onPlay)
            .padding(horizontal = if (isMinimal) 2.dp else 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SameBeatArtwork(
            url = track.thumbUrl,
            contentDescription = track.title,
            imageLoader = imageLoader,
            cornerRadius = if (isMinimal) 6.dp else 10.dp,
            modifier = Modifier.size(if (isMinimal) 48.dp else 46.dp)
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                com.listen.samebeat.ui.components.DownloadedTrackBadge(
                    isCompleted = isDownloaded,
                    isDownloading = isDownloading,
                    sizeDp = 13
                )
                Text(
                    text = track.artist.ifBlank { "Unknown Artist" },
                    color = if (onArtistClick != null && !isMinimal) SameBeatColors.AuroraCyan else SameBeatColors.SecondaryText,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (onArtistClick != null) {
                        Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable(onClick = onArtistClick)
                    } else {
                        Modifier
                    }
                )
            }
        }
        IconButton(onClick = onOptions, modifier = Modifier.size(32.dp)) {
            Icon(
                imageVector = Icons.Rounded.MoreVert,
                contentDescription = "Song options",
                tint = SameBeatColors.SecondaryText,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun PlaylistCardItem(
    playlist: PlaylistSummary,
    imageLoader: ImageLoader,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .width(142.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(SameBeatColors.SurfaceCard)
            .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        SameBeatArtwork(
            url = playlist.thumbUrl,
            contentDescription = playlist.title,
            imageLoader = imageLoader,
            cornerRadius = 12.dp,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
        )
        Text(
            text = playlist.title,
            color = SameBeatColors.PrimaryText,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = if (playlist.trackCount > 0) "${playlist.trackCount} songs" else "Tap to view",
            color = SameBeatColors.SecondaryText,
            fontSize = 11.5.sp,
            maxLines = 1
        )
    }
}

@Composable
private fun SoloTrackOptionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = label,
            color = SameBeatColors.PrimaryText,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}
