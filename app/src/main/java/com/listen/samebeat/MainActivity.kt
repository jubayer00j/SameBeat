package com.listen.samebeat

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.lifecycle.lifecycleScope
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.listen.samebeat.data.model.AppIconStyle
import com.listen.samebeat.ui.SameBeatViewModel
import com.listen.samebeat.ui.components.SameBeatSplashOverlay
import com.listen.samebeat.ui.screens.ActiveRoomScreen
import com.listen.samebeat.ui.screens.AuthModalSheet
import com.listen.samebeat.ui.screens.ForceUpdateScreen
import com.listen.samebeat.ui.screens.HomeScreen
import com.listen.samebeat.ui.screens.SettingsScreen
import com.listen.samebeat.ui.screens.YouTubeMusicConnectorScreen
import com.listen.samebeat.ui.theme.SameBeatColors
import com.listen.samebeat.ui.theme.SameBeatTheme
import com.listen.samebeat.ui.theme.sameBeatAppBackdrop
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val container: SameBeatContainer by lazy { (application as SameBeatApp).container }
    private val viewModel: SameBeatViewModel by viewModels { SameBeatViewModel.Factory(container) }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Notification preference handled gracefully even if denied */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Match handoff window background to the active launcher trampoline's splash color
        // without triggering a redundant PackageManager lookup when launched via trampoline.
        val launchIconStyle = intent?.getStringExtra(EXTRA_LAUNCH_ICON_STYLE)
            ?.takeIf { it.isNotBlank() }
            ?.let(AppIconStyle::fromId)
            ?: AppIconManager.getEnabledStyle(this)
        window.setBackgroundDrawable(ColorDrawable(splashBackgroundColorInt(launchIconStyle)))
        super.onCreate(savedInstanceState)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )
        enforceDarkSystemBars()
        requestNotificationPermissionIfNeeded()

        val deepLinkRoomCode = extractDeepLinkRoomCode(intent)

        setContent {
            val view = LocalView.current
            SideEffect {
                enforceDarkSystemBars(view)
            }

            val preferences by viewModel.preferences.collectAsState()
            SameBeatTheme(uiStyle = preferences.uiStyle) {
                val navController = rememberNavController()
                val snackbarHostState = remember { SnackbarHostState() }

                val mandatoryRelease by viewModel.mandatoryRelease.collectAsState()
                val updateDownloadState by viewModel.updateDownloadState.collectAsState()
                val userProfile by viewModel.userProfile.collectAsState()
                val claimedUsername by viewModel.claimedUsername.collectAsState()
                val usernameError by viewModel.usernameError.collectAsState()
                val isClaimingUsername by viewModel.isClaimingUsername.collectAsState()
                val showInitialUsernamePrompt by viewModel.showInitialUsernamePrompt.collectAsState()
                val ytMusicStatus by viewModel.ytMusicStatus.collectAsState()
                val ytMusicError by viewModel.ytMusicError.collectAsState()
                val isSyncingYtm by viewModel.isSyncingYtm.collectAsState()
                val activeRoom by viewModel.activeRoom.collectAsState()
                val userActiveRoomCode by viewModel.userActiveRoomCode.collectAsState()
                val pendingRoomPassword by viewModel.pendingRoomPassword.collectAsState()
                val pendingPasswordJoin by viewModel.pendingPasswordJoin.collectAsState()
                val serverTimeOffsetMs by viewModel.serverTimeOffsetMs.collectAsState()
                val recentRooms by viewModel.recentRooms.collectAsState()
                val recentRoomsLivePresence by viewModel.recentRoomsLivePresence.collectAsState()
                val likedSongs by viewModel.likedSongs.collectAsState()
                val likedTrackIds by viewModel.likedTrackIds.collectAsState()
                val artistChannelState by viewModel.artistChannelState.collectAsState()
                val homeFeedState by viewModel.homeFeedState.collectAsState()
                val notificationsState by viewModel.notificationsState.collectAsState()
                val playlists by viewModel.playlists.collectAsState()
                val subscribedArtists by viewModel.subscribedArtists.collectAsState()
                val listenAgain by viewModel.listenAgain.collectAsState()
                val searchQuery by viewModel.searchQuery.collectAsState()
                val searchHistory by viewModel.searchHistory.collectAsState()
                val searchResults by viewModel.searchResults.collectAsState()
                val searchArtists by viewModel.searchArtists.collectAsState()
                val searchPinnedArtist by viewModel.searchPinnedArtist.collectAsState()
                val equalizerState by viewModel.equalizerState.collectAsState()
                var showEqualizerSheet by remember { mutableStateOf(false) }
                var showNotificationsSheet by remember { mutableStateOf(false) }
                var showGlobalNowPlaying by rememberSaveable { mutableStateOf(false) }
                var showGlobalLyricsSheet by remember { mutableStateOf(false) }
                var showGlobalSleepTimerSheet by remember { mutableStateOf(false) }
                var globalAddToPlaylistTrack by remember { mutableStateOf<com.listen.samebeat.data.model.Track?>(null) }
                val searchError by viewModel.searchError.collectAsState()
                val isSearching by viewModel.isSearching.collectAsState()
                val recentEmojis by viewModel.recentEmojis.collectAsState()
                val positionMs by viewModel.positionMs.collectAsState()
                val durationMs by viewModel.durationMs.collectAsState()
                val isActuallyPlaying by viewModel.isActuallyPlaying.collectAsState()
                val isBuffering by viewModel.isBuffering.collectAsState()
                val lyricsState by viewModel.lyricsState.collectAsState()
                val playlistDetailState by viewModel.playlistDetailState.collectAsState()
                val playbackDiagnostics by viewModel.playbackDiagnostics.collectAsState()
                val isBusy by viewModel.isBusy.collectAsState()
                val snackbarMessage by viewModel.snackbarMessage.collectAsState()
                val currentRoomActivityBanner by viewModel.currentRoomActivityBanner.collectAsState()
                val authLoading by viewModel.authLoading.collectAsState()
                val authError by viewModel.authError.collectAsState()
                val authInfo by viewModel.authInfo.collectAsState()

                var showAuthModal by remember { mutableStateOf(false) }
                var showOpeningSplash by rememberSaveable { mutableStateOf(true) }

                LaunchedEffect(deepLinkRoomCode, mandatoryRelease) {
                    if (mandatoryRelease == null && !deepLinkRoomCode.isNullOrBlank()) {
                        viewModel.joinRoomByCode(deepLinkRoomCode) {
                            navController.navigate(ROUTE_ROOM) { launchSingleTop = true }
                        }
                    }
                }

                val undoSnackbarEvent by viewModel.undoSnackbarEvent.collectAsState()
                val sleepTimerState by viewModel.sleepTimerState.collectAsState()
                val soloState by viewModel.soloState.collectAsState()
                val recentlyPlayed by viewModel.recentlyPlayed.collectAsState()
                val localPlaylists by viewModel.localPlaylists.collectAsState()
                val openLocalPlaylist by viewModel.openLocalPlaylist.collectAsState()
                val downloadedTracks by viewModel.downloadedTracks.collectAsState()
                val completedDownloadIds by viewModel.completedDownloadIds.collectAsState()
                val downloadingIds by viewModel.downloadingIds.collectAsState()
                val romanizedTrackIds by viewModel.romanizedTrackIds.collectAsState()
                val hiddenChatMessageIds by viewModel.hiddenChatMessageIds.collectAsState()
                val ytmBannerDismissedAtMs by viewModel.ytmBannerDismissedAtMs.collectAsState()
                val storageSummary by viewModel.storageSummary.collectAsState()
                var showLeaveRoomChoiceDialog by remember { mutableStateOf(false) }
                var pendingSaveToDeviceTrack by remember { mutableStateOf<com.listen.samebeat.data.model.Track?>(null) }
                val hapticFeedbackTick by viewModel.hapticFeedbackTick.collectAsState()
                LaunchedEffect(hapticFeedbackTick) {
                    if (hapticFeedbackTick > 0L) {
                        runCatching {
                            view.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                        }
                    }
                }
                val saveToDeviceLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                    contract = androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
                ) { result ->
                    val targetTrack = pendingSaveToDeviceTrack
                    pendingSaveToDeviceTrack = null
                    val uri = result.data?.data
                    if (result.resultCode == android.app.Activity.RESULT_OK && targetTrack != null) {
                        if (uri != null) {
                            viewModel.exportTrackToDeviceUri(targetTrack, uri)
                        } else {
                            viewModel.showMessage("Couldn't save \"${targetTrack.title}\": Invalid destination")
                        }
                    }
                }
                val launchSaveToDevice: (com.listen.samebeat.data.model.Track) -> Unit = { track ->
                    viewModel.requestSaveTrackToDevice(track) { readyTrack, spec ->
                        pendingSaveToDeviceTrack = readyTrack
                        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = spec.mimeType
                            putExtra(Intent.EXTRA_TITLE, spec.suggestedFilename)
                        }
                        runCatching {
                            saveToDeviceLauncher.launch(intent)
                        }.onFailure {
                            pendingSaveToDeviceTrack = null
                            viewModel.showMessage("No file picker available on this device")
                        }
                    }
                }

                LaunchedEffect(snackbarMessage) {
                    val msg = snackbarMessage ?: return@LaunchedEffect
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(msg)
                    viewModel.clearSnackbar()
                }

                LaunchedEffect(undoSnackbarEvent) {
                    val event = undoSnackbarEvent ?: return@LaunchedEffect
                    snackbarHostState.currentSnackbarData?.dismiss()
                    val result = kotlinx.coroutines.withTimeoutOrNull(event.timeoutMs) {
                        snackbarHostState.showSnackbar(
                            message = event.message,
                            actionLabel = event.actionLabel,
                            duration = androidx.compose.material3.SnackbarDuration.Indefinite
                        )
                    }
                    if (result == androidx.compose.material3.SnackbarResult.ActionPerformed) {
                        viewModel.undoLastQueueChange()
                    } else if (result == null) {
                        snackbarHostState.currentSnackbarData?.dismiss()
                    }
                    viewModel.clearUndoSnackbar(event.id)
                }

                val navBackStackEntry by navController.currentBackStackEntryAsState()
                val currentRoute = navBackStackEntry?.destination?.route
                var selectedMainTab by rememberSaveable { mutableStateOf(com.listen.samebeat.ui.components.MainTab.HOME) }
                val globalCurrentTrack = activeRoom?.currentTrack ?: soloState.currentTrack
                val isOnArtistPage = artistChannelState != null
                val isOnHomeShell = currentRoute == ROUTE_HOME && !isOnArtistPage
                val isOnSettingsPage = currentRoute == ROUTE_SETTINGS && !isOnArtistPage
                val isOnRoomPage = currentRoute == ROUTE_ROOM && !isOnArtistPage
                val isMiniPlayerVisible = globalCurrentTrack != null && !showGlobalNowPlaying &&
                    (isOnHomeShell || isOnArtistPage || isOnSettingsPage)

                Box(modifier = Modifier.fillMaxSize()) {
                    val forceUpdateConfig = mandatoryRelease
                    if (forceUpdateConfig != null) {
                        ForceUpdateScreen(
                            config = forceUpdateConfig,
                            downloadState = updateDownloadState,
                            onUpdateNow = viewModel::startForceUpdateDownload,
                            onOpenInstallPermissionSettings = {
                                container.appUpdateManager.openInstallUnknownAppsSettings(this@MainActivity)
                            },
                            onRelaunchInstaller = viewModel::relaunchUpdateInstaller
                        )
                    } else {
                    val activeThemeTokens = com.listen.samebeat.ui.theme.LocalSameBeatTheme.current
                    Scaffold(
                        containerColor = activeThemeTokens.background,
                        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0)
                    ) { _ ->
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .sameBeatAppBackdrop(activeThemeTokens)
                        ) {
                            NavHost(
                                navController = navController,
                                startDestination = ROUTE_HOME
                            ) {
                            composable(ROUTE_HOME) {
                                com.listen.samebeat.ui.screens.SoloMainShellScreen(
                                    userProfile = userProfile,
                                    claimedUsername = claimedUsername,
                                    preferences = preferences,
                                    activeRoom = activeRoom,
                                    userActiveRoomCode = userActiveRoomCode,
                                    soloState = soloState,
                                    positionMs = positionMs,
                                    durationMs = durationMs,
                                    isActuallyPlaying = isActuallyPlaying,
                                    isBuffering = isBuffering,
                                    lyricsState = lyricsState,
                                    sleepTimerState = sleepTimerState,
                                    playlistDetailState = playlistDetailState,
                                    ytMusicStatus = ytMusicStatus,
                                    ytMusicError = ytMusicError,
                                    isSyncingYtm = isSyncingYtm,
                                    likedSongs = likedSongs,
                                    playlists = playlists,
                                    subscribedArtists = subscribedArtists,
                                    listenAgain = listenAgain,
                                    recentlyPlayed = recentlyPlayed,
                                    localPlaylists = localPlaylists,
                                    openLocalPlaylist = openLocalPlaylist,
                                    downloadedTracks = downloadedTracks,
                                    isLocalFileReadable = viewModel::isLocalFileReadable,
                                    searchQuery = searchQuery,
                                    searchHistory = searchHistory,
                                    searchResults = searchResults,
                                    searchArtists = searchArtists,
                                    searchPinnedArtist = searchPinnedArtist,
                                    onOpenEqualizer = { showEqualizerSheet = true },
                                    searchError = searchError,
                                    isSearching = isSearching,
                                    pendingRoomPassword = pendingRoomPassword,
                                    pendingPasswordJoin = pendingPasswordJoin,
                                    showInitialUsernamePrompt = showInitialUsernamePrompt,
                                    usernameError = usernameError,
                                    isClaimingUsername = isClaimingUsername,
                                    recentRooms = recentRooms,
                                    recentRoomsLivePresence = recentRoomsLivePresence,
                                    isBusy = isBusy,
                                    imageLoader = container.imageLoader,
                                    onHomeEntered = viewModel::onHomeScreenEntered,
                                    onStartObservingRecentRooms = viewModel::startObservingRecentRooms,
                                    onStopObservingRecentRooms = viewModel::stopObservingRecentRooms,
                                    onStartRoom = {
                                        viewModel.startNewRoom {
                                            navController.navigate(ROUTE_ROOM) { launchSingleTop = true }
                                        }
                                    },
                                    onStartRoomFromSolo = {
                                        viewModel.startRoomFromSolo {
                                            navController.navigate(ROUTE_ROOM) { launchSingleTop = true }
                                        }
                                    },
                                    onJoinRoom = { code ->
                                        viewModel.joinRoomByCode(code) {
                                            navController.navigate(ROUTE_ROOM) { launchSingleTop = true }
                                        }
                                    },
                                    onSubmitRoomPassword = { code, password ->
                                        viewModel.joinRoomByCode(code, providedPassword = password) {
                                            navController.navigate(ROUTE_ROOM) { launchSingleTop = true }
                                        }
                                    },
                                    onDismissPasswordDialog = viewModel::dismissPasswordJoinDialog,
                                    onClaimUsername = { raw -> viewModel.claimUsername(raw) },
                                    onDismissUsernamePrompt = viewModel::dismissInitialUsernamePrompt,
                                    onReturnToActiveRoom = { code ->
                                        if (activeRoom != null && activeRoom?.code == code) {
                                            navController.navigate(ROUTE_ROOM) { launchSingleTop = true }
                                        } else {
                                            viewModel.joinRoomByCode(code) {
                                                navController.navigate(ROUTE_ROOM) { launchSingleTop = true }
                                            }
                                        }
                                    },
                                    onLeaveActiveRoom = {
                                        if (com.listen.samebeat.data.model.LeaveRoomConfirmHelper.shouldConfirmBeforeLeaving(activeRoom?.code)) {
                                            showLeaveRoomChoiceDialog = true
                                        }
                                    },
                                    onSaveRoomDefaults = viewModel::saveRoomDefaults,
                                    onDeleteRecentRoom = viewModel::deleteRecentRoom,
                                    onOpenSettings = {
                                        viewModel.refreshStorageSummary()
                                        navController.navigate(ROUTE_SETTINGS) { launchSingleTop = true }
                                    },
                                    onConnectYouTubeMusic = {
                                        navController.navigate(ROUTE_YTM_CONNECT) { launchSingleTop = true }
                                    },
                                    onRefreshYouTubeMusic = viewModel::refreshYouTubeMusicLibrary,
                                    onTogglePlayPause = viewModel::togglePlayPause,
                                    onSeek = viewModel::seekTo,
                                    onSkipNext = viewModel::skipNext,
                                    onSkipPrevious = viewModel::skipPrevious,
                                    onToggleAutoplay = viewModel::toggleAutoplay,
                                    onCycleRepeat = viewModel::cycleRepeatMode,
                                    onShuffleQueue = viewModel::shuffleQueue,
                                    onClearQueue = viewModel::clearQueue,
                                    onMoveTrackInQueue = viewModel::moveTrackInQueue,
                                    onPlayTrackNow = viewModel::playTrackNow,
                                    onAddTrackToQueue = viewModel::addTrackToQueue,
                                    onRemoveTrackFromQueue = viewModel::removeTrackFromQueue,
                                    onOpenPlaylist = viewModel::openPlaylistDetail,
                                    onClosePlaylist = viewModel::closePlaylistDetail,
                                    onRetryPlaylist = viewModel::retryPlaylistDetail,
                                    onPlayAllFromPlaylist = viewModel::playAllTracks,
                                    onQueueAllFromPlaylist = viewModel::queueAllTracks,
                                    onCreateLocalPlaylist = viewModel::createLocalPlaylist,
                                    onCreatePlaylist = viewModel::createPlaylist,
                                    onRenameLocalPlaylist = viewModel::renameLocalPlaylist,
                                    onDeleteLocalPlaylist = viewModel::deleteLocalPlaylist,
                                    onAddTrackToLocalPlaylist = viewModel::addTrackToLocalPlaylist,
                                    onRemoveTrackFromLocalPlaylist = viewModel::removeTrackFromLocalPlaylist,
                                    onReorderLocalPlaylistTracks = viewModel::reorderLocalPlaylistTracks,
                                    onOpenLocalPlaylist = viewModel::openLocalPlaylistDetail,
                                    onCloseLocalPlaylist = viewModel::closeLocalPlaylistDetail,
                                    onDownloadTrack = viewModel::downloadTrack,
                                    onDownloadAllTracks = viewModel::downloadAllTracks,
                                    onCancelDownload = viewModel::cancelDownload,
                                    onRetryDownload = viewModel::retryDownload,
                                    onDeleteDownload = viewModel::deleteDownload,
                                    onSearchQueryChange = viewModel::onSearchQueryChange,
                                    onSubmitSearchQuery = viewModel::submitSearchQuery,
                                    onRemoveSearchHistoryItem = viewModel::removeSearchHistoryItem,
                                    onClearSearchHistory = viewModel::clearSearchHistory,
                                    onLoadLyrics = { force -> viewModel.loadLyricsForCurrentTrack(forceRefresh = force) },
                                    onSelectLyricsProvider = viewModel::selectLyricsProvider,
                                    onAdjustLyricsOffset = viewModel::adjustLyricsSyncOffset,
                                    onResetLyricsOffset = viewModel::resetLyricsSyncOffset,
                                    onRestoreManualLyrics = viewModel::restoreManualLyrics,
                                    onReplaceManualWithPreview = viewModel::replaceManualWithPreviewedLyrics,
                                    onSaveManualLyrics = viewModel::saveManualLyrics,
                                    onSetSleepTimerMinutes = viewModel::setSleepTimerMinutes,
                                    onSetSleepTimerEndOfTrack = viewModel::setSleepTimerEndOfTrack,
                                    onCancelSleepTimer = viewModel::cancelSleepTimer,
                                    likedTrackIds = likedTrackIds,
                                    onToggleSongLike = viewModel::toggleSongLike,
                                    onOpenArtist = viewModel::openArtistForTrack,
                                    onOpenArtistChannel = viewModel::openArtistByChannelId,
                                    homeFeedState = homeFeedState,
                                    onSelectHomeMoodChip = viewModel::selectHomeMoodChip,
                                    onRefreshHomeFeed = viewModel::refreshHomeFeed,
                                    completedDownloadIds = completedDownloadIds,
                                    downloadingIds = downloadingIds,
                                    romanizedTrackIds = romanizedTrackIds,
                                    onToggleLyricsRomanization = viewModel::toggleLyricsRomanization,
                                    ytmBannerDismissedAtMs = ytmBannerDismissedAtMs,
                                    onDismissYtmBanner = viewModel::dismissYtmConnectBanner,
                                    selectedTab = selectedMainTab,
                                    onSelectTab = { selectedMainTab = it },
                                    onExpandNowPlaying = { showGlobalNowPlaying = true },
                                    hasUnreadNotifications = notificationsState.hasUnread,
                                    onOpenNotifications = {
                                        showNotificationsSheet = true
                                        viewModel.markNotificationsRead()
                                        if (ytMusicStatus == com.listen.samebeat.data.model.YtMusicStatus.CONNECTED && notificationsState.items.isEmpty()) {
                                            viewModel.loadMusicNotifications(isRefresh = false, silent = false)
                                        }
                                    },
                                    onShareToChat = if (activeRoom != null) viewModel::shareTrackToChat else null,
                                    onSaveToDevice = launchSaveToDevice
                                )
                            }

                            composable(ROUTE_ROOM) {
                                val room = activeRoom
                                if (room == null) {
                                    LaunchedEffect(Unit) {
                                        navController.popBackStack(ROUTE_HOME, inclusive = false)
                                    }
                                } else {
                                    ActiveRoomScreen(
                                        room = room,
                                        currentUserUid = userProfile.uid,
                                        serverTimeOffsetMs = serverTimeOffsetMs,
                                        positionMs = positionMs,
                                        durationMs = durationMs,
                                        isActuallyPlaying = isActuallyPlaying,
                                        isBuffering = isBuffering,
                                        lyricsState = lyricsState,
                                        lyricsFontScale = preferences.lyricsFontScale,
                                        playlistDetailState = playlistDetailState,
                                        ytMusicStatus = ytMusicStatus,
                                        ytMusicError = ytMusicError,
                                        isSyncingYtm = isSyncingYtm,
                                        likedSongs = likedSongs,
                                        playlists = playlists,
                                        listenAgain = listenAgain,
                                        searchQuery = searchQuery,
                                        searchHistory = searchHistory,
                                        searchResults = searchResults,
                                        searchError = searchError,
                                        isSearching = isSearching,
                                        recentEmojis = recentEmojis,
                                        imageLoader = container.imageLoader,
                                        onBack = {
                                            if (com.listen.samebeat.data.model.LeaveRoomConfirmHelper.shouldConfirmBeforeLeaving(activeRoom?.code)) {
                                                showLeaveRoomChoiceDialog = true
                                            } else {
                                                navController.popBackStack()
                                            }
                                        },
                                        onOpenSettings = {
                                            viewModel.refreshStorageSummary()
                                            navController.navigate(ROUTE_SETTINGS) { launchSingleTop = true }
                                        },
                                        onShareInvite = ::shareRoomInvite,
                                        onCopyRoomCode = { code -> viewModel.showMessage("Copied $code") },
                                        onTogglePlayPause = viewModel::togglePlayPause,
                                        onSeek = viewModel::seekTo,
                                        onSkipNext = viewModel::skipNext,
                                        onSkipPrevious = viewModel::skipPrevious,
                                        onLoadLyrics = { force -> viewModel.loadLyricsForCurrentTrack(forceRefresh = force) },
                                        onSelectLyricsProvider = viewModel::selectLyricsProvider,
                                        onAdjustLyricsOffset = viewModel::adjustLyricsSyncOffset,
                                        onResetLyricsOffset = viewModel::resetLyricsSyncOffset,
                                        onRestoreManualLyrics = viewModel::restoreManualLyrics,
                                        onReplaceManualWithPreview = viewModel::replaceManualWithPreviewedLyrics,
                                        onSaveManualLyrics = viewModel::saveManualLyrics,
                                        onToggleAutoplay = viewModel::toggleAutoplay,
                                        onCycleRepeat = viewModel::cycleRepeatMode,
                                        onShuffleQueue = viewModel::shuffleQueue,
                                        onClearQueue = viewModel::clearQueue,
                                        onToggleTrackLike = viewModel::toggleTrackLike,
                                        onMoveTrackInQueue = viewModel::moveTrackInQueue,
                                        onPlayTrackNow = viewModel::playTrackNow,
                                        onAddTrackToQueue = viewModel::addTrackToQueue,
                                        onRemoveTrackFromQueue = viewModel::removeTrackFromQueue,
                                        onOpenPlaylist = viewModel::openPlaylistDetail,
                                        onClosePlaylist = viewModel::closePlaylistDetail,
                                        onRetryPlaylist = viewModel::retryPlaylistDetail,
                                        onPlayAllFromPlaylist = viewModel::playAllTracks,
                                        onQueueAllFromPlaylist = viewModel::queueAllTracks,
                                        onSearchQueryChange = viewModel::onSearchQueryChange,
                                        onSubmitSearchQuery = viewModel::submitSearchQuery,
                                        onRemoveSearchHistoryItem = viewModel::removeSearchHistoryItem,
                                        onClearSearchHistory = viewModel::clearSearchHistory,
                                        onConnectYouTubeMusic = {
                                            navController.navigate(ROUTE_YTM_CONNECT) { launchSingleTop = true }
                                        },
                                        onRefreshYouTubeMusic = viewModel::refreshYouTubeMusicLibrary,
                                        onSendChat = { text, replyTo, sharedTrack ->
                                            viewModel.sendChatMessage(text, replyTo, sharedTrack)
                                        },
                                        gifRepository = viewModel.chatGifRepository,
                                        onSendGif = { gif, replyTo -> viewModel.sendChatGif(gif, replyTo) },
                                        onSendSticker = { sticker, replyTo -> viewModel.sendChatSticker(sticker, replyTo) },
                                        onSendRemoteSticker = { sticker, replyTo -> viewModel.sendChatRemoteSticker(sticker, replyTo) },
                                        onSendImageUri = { uri, replyTo -> viewModel.sendChatImageUri(uri, replyTo) },
                                        onShowChatMessage = viewModel::showMessage,
                                        onToggleReaction = viewModel::toggleReaction,
                                        onDeleteChatMessage = viewModel::deleteChatMessage,
                                        hiddenChatMessageIds = hiddenChatMessageIds,
                                        onEditChatMessage = viewModel::editChatMessage,
                                        onHideChatMessageForMe = viewModel::hideChatMessageForMe,
                                        onRetryChatMessage = viewModel::retryChatMessage,
                                        onDismissFailedChatMessage = viewModel::dismissFailedChatMessage,
                                        onRecordEmoji = viewModel::recordRecentEmoji,
                                        onChatTypingChanged = viewModel::onChatTypingChanged,
                                        onShareTrackToChat = viewModel::shareTrackToChat,
                                        sleepTimerState = sleepTimerState,
                                        onSetSleepTimerMinutes = viewModel::setSleepTimerMinutes,
                                        onSetSleepTimerEndOfTrack = viewModel::setSleepTimerEndOfTrack,
                                        onCancelSleepTimer = viewModel::cancelSleepTimer,
                                        likedTrackIds = likedTrackIds,
                                        onToggleSongLike = viewModel::toggleSongLike,
                                        onOpenArtist = viewModel::openArtistForTrack,
                                        onOpenArtistChannel = viewModel::openArtistByChannelId,
                                        homeFeedState = homeFeedState,
                                        onSelectHomeMoodChip = viewModel::selectHomeMoodChip,
                                        recentlyPlayed = recentlyPlayed,
                                        subscribedArtists = subscribedArtists,
                                        searchArtists = searchArtists,
                                        searchPinnedArtist = searchPinnedArtist,
                                        completedDownloadIds = completedDownloadIds,
                                        downloadingIds = downloadingIds,
                                        romanizedTrackIds = romanizedTrackIds,
                                        onToggleLyricsRomanization = viewModel::toggleLyricsRomanization,
                                        karaokeSweepEnabled = preferences.karaokeSweepEnabled,
                                        onOpenEqualizer = { showEqualizerSheet = true },
                                        onAddToPlaylist = { track -> globalAddToPlaylistTrack = track },
                                        onDownloadTrack = viewModel::downloadTrack,
                                        onRemoveDownload = { track -> viewModel.deleteDownload(track.id) },
                                        onSaveToDevice = launchSaveToDevice,
                                        onKickMember = viewModel::kickRoomMember,
                                        onBlockMember = viewModel::blockRoomMember,
                                        onUnblockMember = viewModel::unblockRoomMember,
                                        onTransferHost = viewModel::transferRoomHost,
                                        onSelectPlaybackMode = viewModel::setRoomPlaybackControlMode,
                                        onSetMemberPlaybackAllowed = viewModel::setRoomMemberPlaybackAllowed,
                                        onCreatePoll = { question, options, onDone ->
                                            viewModel.createRoomPoll(question, options, onCreated = onDone)
                                        },
                                        onVotePoll = viewModel::voteInRoomPoll,
                                        onClosePoll = viewModel::closeRoomPoll,
                                        onDeletePoll = viewModel::deleteRoomPoll,
                                        onRestrictedPlaybackTap = viewModel::showRestrictedPlaybackMessage
                                    )
                                }
                            }

                            composable(ROUTE_SETTINGS) {
                                val settingsCurrentTrack = activeRoom?.currentTrack ?: soloState.currentTrack
                                val showSettingsMiniPlayer = settingsCurrentTrack != null && !showGlobalNowPlaying && artistChannelState == null
                                Box(modifier = Modifier.fillMaxSize()) {
                                    SettingsScreen(
                                        userProfile = userProfile,
                                        claimedUsername = claimedUsername,
                                        usernameError = usernameError,
                                        isClaimingUsername = isClaimingUsername,
                                        preferences = preferences,
                                        ytMusicStatus = ytMusicStatus,
                                        activeRoom = activeRoom,
                                        playbackDiagnostics = playbackDiagnostics,
                                        imageLoader = container.imageLoader,
                                        onBack = { navController.popBackStack() },
                                        onInviteFriends = ::shareRoomInvite,
                                        onLeaveRoom = {
                                            if (com.listen.samebeat.data.model.LeaveRoomConfirmHelper.shouldConfirmBeforeLeaving(activeRoom?.code)) {
                                                showLeaveRoomChoiceDialog = true
                                            }
                                        },
                                        onClaimUsername = { raw -> viewModel.claimUsername(raw) },
                                        onClearUsernameError = viewModel::clearUsernameError,
                                        onOpenAuthModal = {
                                            viewModel.clearAuthFeedback()
                                            showAuthModal = true
                                        },
                                        onSignOut = viewModel::signOut,
                                        onConnectYouTubeMusic = {
                                            navController.navigate(ROUTE_YTM_CONNECT) { launchSingleTop = true }
                                        },
                                        onDisconnectYouTubeMusic = viewModel::disconnectYouTubeMusic,
                                        onUpdatePreferences = viewModel::updatePreferences,
                                        onSaveHostSettings = { settings -> viewModel.saveRoomDefaults(settings) },
                                        sleepTimerState = sleepTimerState,
                                        onSetSleepTimerMinutes = viewModel::setSleepTimerMinutes,
                                        onSetSleepTimerEndOfTrack = viewModel::setSleepTimerEndOfTrack,
                                        onCancelSleepTimer = viewModel::cancelSleepTimer,
                                        storageSummary = storageSummary,
                                        onSetDownloadStorageType = viewModel::setDownloadStorageType,
                                        onClearAllDownloads = viewModel::clearAllDownloads,
                                        equalizerSummary = if (equalizerState.enabled) equalizerState.preset else "Off",
                                        onOpenEqualizer = { showEqualizerSheet = true },
                                        onTriggerAutoDownloads = viewModel::triggerAutoDownloadsIfEligible,
                                        hasMiniPlayer = showSettingsMiniPlayer,
                                        onSelectAppIcon = { iconStyle ->
                                            val actual = AppIconManager.getEnabledStyle(this@MainActivity)
                                            if (iconStyle != actual || preferences.appIconStyle != iconStyle) {
                                                val switched = AppIconManager.applyIcon(this@MainActivity, iconStyle)
                                                if (switched) {
                                                    viewModel.updatePreferences { it.copy(appIconStyle = iconStyle) }
                                                    viewModel.showMessage(
                                                        "App icon set to ${iconStyle.displayName}. Your launcher may take a moment to refresh."
                                                    )
                                                } else {
                                                    viewModel.showMessage("Could not update app icon on this device.")
                                                }
                                            }
                                        }
                                    )
                                    if (showSettingsMiniPlayer) {
                                        Box(
                                            modifier = Modifier
                                                .align(androidx.compose.ui.Alignment.BottomCenter)
                                                .fillMaxWidth()
                                                .navigationBarsPadding()
                                                .padding(bottom = 6.dp)
                                        ) {
                                            com.listen.samebeat.ui.components.PersistentMiniPlayerBar(
                                                track = settingsCurrentTrack,
                                                isPlaying = isActuallyPlaying,
                                                isBuffering = isBuffering,
                                                positionMs = positionMs,
                                                durationMs = durationMs,
                                                activeRoomCode = activeRoom?.code ?: userActiveRoomCode,
                                                imageLoader = container.imageLoader,
                                                onExpand = { showGlobalNowPlaying = true },
                                                onSkipPrevious = viewModel::skipPrevious,
                                                onTogglePlayPause = viewModel::togglePlayPause,
                                                onSkipNext = viewModel::skipNext,
                                                isDownloaded = settingsCurrentTrack.id in completedDownloadIds,
                                                isDownloading = settingsCurrentTrack.id in downloadingIds
                                            )
                                        }
                                    }
                                }
                            }

                            composable(ROUTE_YTM_CONNECT) {
                                YouTubeMusicConnectorScreen(
                                    onCookiesCaptured = viewModel::onYouTubeMusicCookiesCaptured,
                                    onClose = { navController.popBackStack() }
                                )
                            }
                        }
                    }

                    if (showEqualizerSheet) {
                        com.listen.samebeat.ui.components.EqualizerBottomSheet(
                            state = equalizerState,
                            onToggleEnabled = viewModel::setEqualizerEnabled,
                            onSelectPreset = viewModel::selectEqualizerPreset,
                            onSetBandLevel = viewModel::setEqualizerBandLevel,
                            onSetBassBoost = viewModel::setEqualizerBassBoost,
                            onResetFlat = viewModel::resetEqualizerFlat,
                            onDismiss = { showEqualizerSheet = false }
                        )
                    }

                    if (showNotificationsSheet) {
                        com.listen.samebeat.ui.components.MusicNotificationsSheet(
                            uiState = notificationsState,
                            ytMusicStatus = ytMusicStatus,
                            imageLoader = container.imageLoader,
                            onRefresh = { viewModel.loadMusicNotifications(isRefresh = true, silent = false) },
                            onConnectAccount = {
                                showNotificationsSheet = false
                                navController.navigate(ROUTE_YTM_CONNECT) { launchSingleTop = true }
                            },
                            onItemClick = { item ->
                                showNotificationsSheet = false
                                viewModel.openNotificationItem(item)
                            },
                            onDismiss = { showNotificationsSheet = false }
                        )
                    }

                    if (showLeaveRoomChoiceDialog) {
                        val roomCode = activeRoom?.code.orEmpty()
                        val dialogConfig = com.listen.samebeat.data.model.LeaveRoomConfirmHelper.buildDialogConfig(
                            roomCode = roomCode,
                            currentTrackTitle = activeRoom?.currentTrack?.title
                        )
                        androidx.compose.material3.AlertDialog(
                            onDismissRequest = { showLeaveRoomChoiceDialog = false },
                            containerColor = SameBeatColors.DialogSurface,
                            titleContentColor = SameBeatColors.PrimaryText,
                            textContentColor = SameBeatColors.SecondaryText,
                            title = {
                                com.listen.samebeat.ui.components.ForceDarkDialogSystemBars()
                                androidx.compose.material3.Text(
                                    text = dialogConfig.title,
                                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                                )
                            },
                            text = {
                                androidx.compose.foundation.layout.Column(
                                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)
                                ) {
                                    androidx.compose.material3.Text(text = dialogConfig.message)
                                    androidx.compose.foundation.layout.Column(
                                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        if (dialogConfig.showContinueSolo) {
                                            androidx.compose.material3.Button(
                                                onClick = {
                                                    showLeaveRoomChoiceDialog = false
                                                    viewModel.leaveRoom(continueInSolo = true)
                                                    navController.popBackStack(ROUTE_HOME, inclusive = false)
                                                },
                                                colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                                                    containerColor = SameBeatColors.AuroraCyan,
                                                    contentColor = if (SameBeatColors.IsMinimalStyle) androidx.compose.ui.graphics.Color(0xFF080808) else SameBeatColors.Background
                                                ),
                                                shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                androidx.compose.material3.Text(
                                                    text = dialogConfig.continueSoloLabel,
                                                    color = if (SameBeatColors.IsMinimalStyle) androidx.compose.ui.graphics.Color(0xFF080808) else SameBeatColors.Background,
                                                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                                                )
                                            }
                                        }
                                        androidx.compose.material3.OutlinedButton(
                                            onClick = {
                                                showLeaveRoomChoiceDialog = false
                                                viewModel.leaveRoom(continueInSolo = false)
                                                navController.popBackStack(ROUTE_HOME, inclusive = false)
                                            },
                                            border = androidx.compose.foundation.BorderStroke(
                                                1.dp,
                                                SameBeatColors.DangerCoral.copy(alpha = 0.65f)
                                            ),
                                            shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            androidx.compose.material3.Text(
                                                text = dialogConfig.leaveLabel,
                                                color = SameBeatColors.DangerCoral,
                                                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold
                                            )
                                        }
                                    }
                                }
                            },
                            confirmButton = {
                                androidx.compose.material3.TextButton(
                                    onClick = { showLeaveRoomChoiceDialog = false }
                                ) {
                                    androidx.compose.material3.Text(
                                        text = dialogConfig.cancelLabel,
                                        color = SameBeatColors.SecondaryText,
                                        fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold
                                    )
                                }
                            }
                        )
                    }

                    val pendingSdDownload by viewModel.pendingSdFallbackDownload.collectAsState()
                    if (pendingSdDownload != null) {
                        androidx.compose.material3.AlertDialog(
                            onDismissRequest = viewModel::dismissSdFallbackDownload,
                            containerColor = SameBeatColors.DialogSurface,
                            titleContentColor = SameBeatColors.PrimaryText,
                            textContentColor = SameBeatColors.SecondaryText,
                            title = {
                                com.listen.samebeat.ui.components.ForceDarkDialogSystemBars()
                                androidx.compose.material3.Text(
                                    text = "SD card not available",
                                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                                )
                            },
                            text = {
                                androidx.compose.material3.Text(
                                    text = "SD card not available — download to internal storage instead?"
                                )
                            },
                            confirmButton = {
                                androidx.compose.material3.TextButton(
                                    onClick = viewModel::confirmDownloadToInternalFallback
                                ) {
                                    androidx.compose.material3.Text(
                                        text = "Download to Internal",
                                        color = SameBeatColors.AuroraCyan,
                                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                                    )
                                }
                            },
                            dismissButton = {
                                androidx.compose.material3.TextButton(
                                    onClick = viewModel::dismissSdFallbackDownload
                                ) {
                                    androidx.compose.material3.Text(
                                        text = "Cancel",
                                        color = SameBeatColors.SecondaryText
                                    )
                                }
                            }
                        )
                    }

                    val globalQueue = activeRoom?.queue ?: soloState.queue
                    val globalRepeat = activeRoom?.repeatMode ?: soloState.repeatMode
                    val globalAutoplay = activeRoom?.autoplay ?: soloState.autoplay
                    val globalLiveRoomCode = activeRoom?.code ?: userActiveRoomCode

                    LaunchedEffect(showGlobalLyricsSheet, globalCurrentTrack?.id) {
                        if (showGlobalLyricsSheet && globalCurrentTrack != null) {
                            viewModel.loadLyricsForCurrentTrack(forceRefresh = false)
                        }
                    }

                    artistChannelState?.let { artistUi ->
                        val showArtistMiniPlayer = globalCurrentTrack != null && !showGlobalNowPlaying
                        Box(modifier = Modifier.fillMaxSize()) {
                            com.listen.samebeat.ui.screens.ArtistChannelScreen(
                                uiState = artistUi,
                                likedTrackIds = likedTrackIds,
                                imageLoader = container.imageLoader,
                                onBack = viewModel::closeArtistChannel,
                                onRetry = viewModel::retryArtistChannel,
                                onToggleSubscribe = viewModel::toggleArtistSubscribe,
                                onPlayTrackNow = { track ->
                                    viewModel.playTrackNow(track)
                                },
                                onPlayAll = { tracks, label, shuffle ->
                                    viewModel.playAllTracks(tracks, label, shuffle)
                                },
                                onToggleSongLike = viewModel::toggleSongLike,
                                onAddTrackToQueue = viewModel::addTrackToQueue,
                                onOpenAlbum = { albumSummary ->
                                    viewModel.closeArtistChannel()
                                    viewModel.openPlaylistDetail(albumSummary)
                                },
                                onOpenSimilarArtist = { channelId, name ->
                                    viewModel.openArtistByChannelId(channelId, name)
                                },
                                onShareToChat = if (activeRoom != null) viewModel::shareTrackToChat else null,
                                onSaveToDevice = launchSaveToDevice,
                                completedDownloadIds = completedDownloadIds,
                                downloadingIds = downloadingIds,
                                hasMiniPlayer = showArtistMiniPlayer,
                                backEnabled = !showGlobalNowPlaying
                            )
                            if (showArtistMiniPlayer) {
                                Box(
                                    modifier = Modifier
                                        .align(androidx.compose.ui.Alignment.BottomCenter)
                                        .fillMaxWidth()
                                        .navigationBarsPadding()
                                        .padding(bottom = 6.dp)
                                ) {
                                    com.listen.samebeat.ui.components.PersistentMiniPlayerBar(
                                        track = globalCurrentTrack,
                                        isPlaying = isActuallyPlaying,
                                        isBuffering = isBuffering,
                                        positionMs = positionMs,
                                        durationMs = durationMs,
                                        activeRoomCode = globalLiveRoomCode,
                                        imageLoader = container.imageLoader,
                                        onExpand = { showGlobalNowPlaying = true },
                                        onSkipPrevious = viewModel::skipPrevious,
                                        onTogglePlayPause = viewModel::togglePlayPause,
                                        onSkipNext = viewModel::skipNext,
                                        isDownloaded = globalCurrentTrack.id in completedDownloadIds,
                                        isDownloading = globalCurrentTrack.id in downloadingIds
                                    )
                                }
                            }
                        }
                    }

                    // Registered AFTER ArtistChannelScreen & NavHost so Back collapses Full Now Playing first
                    androidx.activity.compose.BackHandler(enabled = showGlobalNowPlaying) {
                        showGlobalNowPlaying = false
                    }

                    // Single global Full-Screen Now Playing Sheet Overlay (renders above Solo tabs, Settings, AND Artist page)
                    androidx.compose.animation.AnimatedVisibility(
                        visible = showGlobalNowPlaying,
                        enter = androidx.compose.animation.slideInVertically(initialOffsetY = { it / 2 }) + androidx.compose.animation.fadeIn(),
                        exit = androidx.compose.animation.slideOutVertically(targetOffsetY = { it / 2 }) + androidx.compose.animation.fadeOut()
                    ) {
                        com.listen.samebeat.ui.components.FullNowPlayingScreen(
                            currentTrack = globalCurrentTrack,
                            queue = globalQueue,
                            repeatMode = globalRepeat,
                            autoplay = globalAutoplay,
                            activeRoomCode = globalLiveRoomCode,
                            positionMs = positionMs,
                            durationMs = durationMs,
                            isActuallyPlaying = isActuallyPlaying,
                            isBuffering = isBuffering,
                            sleepTimerState = sleepTimerState,
                            imageLoader = container.imageLoader,
                            onCollapse = { showGlobalNowPlaying = false },
                            onListenTogetherOrOpenRoom = {
                                val code = globalLiveRoomCode
                                showGlobalNowPlaying = false
                                viewModel.closeArtistChannel()
                                if (!code.isNullOrBlank()) {
                                    viewModel.joinRoomByCode(code) {
                                        navController.navigate(ROUTE_ROOM) { launchSingleTop = true }
                                    }
                                } else {
                                    viewModel.startRoomFromSolo {
                                        navController.navigate(ROUTE_ROOM) { launchSingleTop = true }
                                    }
                                }
                            },
                            onTogglePlayPause = viewModel::togglePlayPause,
                            onSeek = viewModel::seekTo,
                            onSkipPrevious = viewModel::skipPrevious,
                            onSkipNext = viewModel::skipNext,
                            onOpenDiscover = {
                                showGlobalNowPlaying = false
                                viewModel.closeArtistChannel()
                                selectedMainTab = com.listen.samebeat.ui.components.MainTab.SEARCH
                                navController.popBackStack(ROUTE_HOME, inclusive = false)
                            },
                            onOpenLyrics = {
                                showGlobalLyricsSheet = true
                                viewModel.loadLyricsForCurrentTrack(forceRefresh = false)
                            },
                            lyricsState = lyricsState,
                            isLyricsRomanized = globalCurrentTrack?.id?.let { it in romanizedTrackIds } == true,
                            karaokeSweepEnabled = preferences.karaokeSweepEnabled,
                            onRequestLyricsPreload = { viewModel.loadLyricsForCurrentTrack(forceRefresh = false) },
                            onOpenSleepTimer = { showGlobalSleepTimerSheet = true },
                            onOpenEqualizer = { showEqualizerSheet = true },
                            onToggleAutoplay = viewModel::toggleAutoplay,
                            onCycleRepeat = viewModel::cycleRepeatMode,
                            onShuffleQueue = viewModel::shuffleQueue,
                            onClearQueue = viewModel::clearQueue,
                            onMoveTrackInQueue = viewModel::moveTrackInQueue,
                            onPlayTrackNow = viewModel::playTrackNow,
                            onAddTrackToQueue = viewModel::addTrackToQueue,
                            onRemoveTrackFromQueue = viewModel::removeTrackFromQueue,
                            onAddToPlaylist = { track -> globalAddToPlaylistTrack = track },
                            onDownloadTrack = viewModel::downloadTrack,
                            onRemoveDownload = { track -> viewModel.deleteDownload(track.id) },
                            likedTrackIds = likedTrackIds,
                            onToggleSongLike = viewModel::toggleSongLike,
                            onOpenArtist = { track ->
                                showGlobalNowPlaying = false
                                viewModel.openArtistForTrack(track)
                            },
                            completedDownloadIds = completedDownloadIds,
                            downloadingIds = downloadingIds,
                            onShareToChat = if (activeRoom != null) viewModel::shareTrackToChat else null,
                            onSaveToDevice = launchSaveToDevice
                        )
                    }

                    if (showGlobalLyricsSheet) {
                        com.listen.samebeat.ui.components.LyricsBottomSheet(
                            track = globalCurrentTrack,
                            lyricsState = lyricsState,
                            positionMs = positionMs,
                            isPlaying = isActuallyPlaying,
                            isBuffering = isBuffering,
                            lyricsFontScale = preferences.lyricsFontScale,
                            imageLoader = container.imageLoader,
                            onSeek = viewModel::seekTo,
                            onRetryFetch = { viewModel.loadLyricsForCurrentTrack(forceRefresh = true) },
                            onSelectProvider = viewModel::selectLyricsProvider,
                            onAdjustSyncOffset = viewModel::adjustLyricsSyncOffset,
                            onResetSyncOffset = viewModel::resetLyricsSyncOffset,
                            onRestoreManualLyrics = viewModel::restoreManualLyrics,
                            onReplaceManualWithPreview = viewModel::replaceManualWithPreviewedLyrics,
                            onSaveManualLyrics = viewModel::saveManualLyrics,
                            isRomanized = globalCurrentTrack?.id?.let { it in romanizedTrackIds } == true,
                            onToggleRomanized = { globalCurrentTrack?.id?.let(viewModel::toggleLyricsRomanization) },
                            karaokeSweepEnabled = preferences.karaokeSweepEnabled,
                            onDismiss = { showGlobalLyricsSheet = false }
                        )
                    }

                    if (showGlobalSleepTimerSheet) {
                        com.listen.samebeat.ui.components.SleepTimerBottomSheet(
                            state = sleepTimerState,
                            onSelectMinutes = viewModel::setSleepTimerMinutes,
                            onSelectEndOfTrack = viewModel::setSleepTimerEndOfTrack,
                            onTurnOff = viewModel::cancelSleepTimer,
                            onDismiss = { showGlobalSleepTimerSheet = false }
                        )
                    }

                    globalAddToPlaylistTrack?.let { targetTrack ->
                        com.listen.samebeat.ui.components.AddToLocalPlaylistSheet(
                            track = targetTrack,
                            localPlaylists = localPlaylists,
                            isYtMusicConnected = ytMusicStatus == com.listen.samebeat.data.model.YtMusicStatus.CONNECTED,
                            onAddToPlaylist = { playlistId, playlistName ->
                                viewModel.addTrackToLocalPlaylist(playlistId, playlistName, targetTrack)
                                globalAddToPlaylistTrack = null
                            },
                            onCreateAndAdd = { newName, description, syncToYtm, privacy, onResult ->
                                viewModel.createPlaylist(newName, description, syncToYtm, privacy, targetTrack, onResult)
                            },
                            onConnectYouTubeMusic = {
                                globalAddToPlaylistTrack = null
                                showGlobalNowPlaying = false
                                navController.navigate(ROUTE_YTM_CONNECT) { launchSingleTop = true }
                            },
                            onDismiss = { globalAddToPlaylistTrack = null }
                        )
                    }

                    if (showAuthModal) {
                        AuthModalSheet(
                            isAnonymousGuest = userProfile.isAnonymous,
                            defaultDisplayName = claimedUsername.ifBlank { userProfile.displayName },
                            isLoading = authLoading,
                            errorMessage = authError,
                            infoMessage = authInfo,
                            onDismiss = { showAuthModal = false },
                            onSignInEmail = { email, pwd ->
                                viewModel.signInWithEmail(email, pwd) { showAuthModal = false }
                            },
                            onCreateAccountEmail = { email, pwd, name ->
                                viewModel.createAccountWithEmail(email, pwd, name) { showAuthModal = false }
                            },
                            onForgotPassword = viewModel::sendPasswordReset,
                            onContinueWithGoogle = {
                                launchGoogleSignIn { showAuthModal = false }
                            }
                        )
                    }
                    }

                    val snackbarBottomPadding = when {
                        showGlobalNowPlaying -> 16.dp
                        isOnHomeShell && isMiniPlayerVisible -> 142.dp
                        isOnHomeShell -> 74.dp
                        isMiniPlayerVisible -> 78.dp
                        isOnRoomPage -> 78.dp
                        else -> 12.dp
                    }
                    SnackbarHost(
                        hostState = snackbarHostState,
                        modifier = Modifier
                            .align(androidx.compose.ui.Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(bottom = snackbarBottomPadding)
                    ) { data ->
                        val snackbarTokens = com.listen.samebeat.ui.theme.LocalSameBeatTheme.current
                        val snackbarShape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp)
                        Snackbar(
                            snackbarData = data,
                            shape = snackbarShape,
                            containerColor = if (snackbarTokens.isGlassStyle) {
                                snackbarTokens.menuSurface
                            } else {
                                SameBeatColors.DialogSurface
                            },
                            contentColor = SameBeatColors.PrimaryText,
                            actionColor = SameBeatColors.AuroraCyan,
                            modifier = if (snackbarTokens.isGlassStyle) {
                                Modifier
                                    .padding(horizontal = 14.dp)
                                    .border(
                                        width = 1.dp,
                                        brush = snackbarTokens.glassSpecularBorderBrush
                                            ?: androidx.compose.ui.graphics.SolidColor(snackbarTokens.borderHighlight),
                                        shape = snackbarShape
                                    )
                            } else {
                                Modifier
                            }
                        )
                    }

                    if (showOpeningSplash) {
                        SameBeatSplashOverlay(
                            onFinished = { showOpeningSplash = false }
                        )
                    } else {
                        com.listen.samebeat.ui.components.RoomActivityBannerOverlay(
                            event = currentRoomActivityBanner,
                            imageLoader = container.imageLoader,
                            onDismiss = viewModel::dismissRoomActivityBanner,
                            modifier = Modifier.align(androidx.compose.ui.Alignment.TopCenter)
                        )
                    }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        SameBeatApp.isAppInForeground = true
        container.hiddenWebViewResolver.attachActivity(this)
    }

    override fun onStop() {
        SameBeatApp.isAppInForeground = false
        container.hiddenWebViewResolver.detachActivity(this)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        enforceDarkSystemBars()
        container.appUpdateManager.resumeInstallIfPermitted()
    }

    private fun enforceDarkSystemBars(targetView: View = window.decorView) {
        val controller = WindowInsetsControllerCompat(window, targetView)
        controller.isAppearanceLightStatusBars = false
        controller.isAppearanceLightNavigationBars = false
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (container.appUpdateManager.mandatoryRelease.value != null) return
        extractDeepLinkRoomCode(intent)?.let { code ->
            viewModel.joinRoomByCode(code) { }
        }
    }

    private fun launchGoogleSignIn(onSuccess: () -> Unit) {
        val webClientId = container.authRepository.getWebClientId()
        if (webClientId.isNullOrBlank()) {
            viewModel.showMessage(
                "Add app/google-services.json with a Web Client ID to enable Google Sign-In."
            )
            return
        }
        lifecycleScope.launch {
            try {
                val credentialManager = CredentialManager.create(this@MainActivity)
                val googleIdOption = GetGoogleIdOption.Builder()
                    .setFilterByAuthorizedAccounts(false)
                    .setServerClientId(webClientId)
                    .setAutoSelectEnabled(false)
                    .build()
                val request = GetCredentialRequest.Builder()
                    .addCredentialOption(googleIdOption)
                    .build()
                val result = credentialManager.getCredential(this@MainActivity, request)
                val tokenCred = GoogleIdTokenCredential.createFrom(result.credential.data)
                viewModel.signInWithGoogleIdToken(tokenCred.idToken, onSuccess)
            } catch (e: Exception) {
                viewModel.showMessage(e.localizedMessage ?: "Google Sign-In canceled.")
            }
        }
    }

    private fun shareRoomInvite(code: String) {
        val shareText = "Join my SameBeat listening room ($code)! 🎧\nsamebeat://room/$code"
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "SameBeat Room $code")
            putExtra(Intent.EXTRA_TEXT, shareText)
        }
        startActivity(Intent.createChooser(intent, "Invite friends to SameBeat"))
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun extractDeepLinkRoomCode(intent: Intent?): String? {
        val data = intent?.data ?: return null
        return if (data.scheme == "samebeat" && data.host == "room") {
            data.lastPathSegment?.takeIf { it.isNotBlank() }
        } else null
    }

    companion object {
        const val EXTRA_LAUNCH_ICON_STYLE = "extra_launch_icon_style"
        private const val ROUTE_HOME = "home"
        private const val ROUTE_ROOM = "room"
        private const val ROUTE_SETTINGS = "settings"
        private const val ROUTE_YTM_CONNECT = "ytm_connect"

        private fun splashBackgroundColorInt(style: AppIconStyle): Int = when (style) {
            AppIconStyle.MINIMAL_PRO -> AndroidColor.rgb(0x08, 0x08, 0x08)
            AppIconStyle.LIQUID_GLASS -> AndroidColor.rgb(0x0A, 0x11, 0x20)
            AppIconStyle.MIDNIGHT_AURORA -> AndroidColor.rgb(0x0A, 0x0F, 0x1D)
        }
    }
}
