package com.listen.samebeat.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.listen.samebeat.SameBeatContainer
import com.listen.samebeat.data.local.RecentEmojiEntity
import com.listen.samebeat.data.local.toRecentRoomItem
import com.listen.samebeat.data.local.toTrack
import com.listen.samebeat.data.lyrics.LyricsUiState
import com.listen.samebeat.data.model.HostSettings
import com.listen.samebeat.data.model.PlaylistSummary
import com.listen.samebeat.data.model.SimilarArtistItem
import com.listen.samebeat.data.model.RecentRoomItem
import com.listen.samebeat.data.model.RoomState
import com.listen.samebeat.data.model.Track
import com.listen.samebeat.data.model.UserPreferences
import com.listen.samebeat.data.model.UserProfile
import com.listen.samebeat.data.model.YtMusicStatus
import com.listen.samebeat.data.remote.AlreadyInRoomException
import com.listen.samebeat.data.remote.AuthResult
import com.listen.samebeat.data.remote.InvalidRoomPasswordException
import com.listen.samebeat.data.model.PlaybackControlMode
import com.listen.samebeat.data.model.RoomPermissionPolicy
import com.listen.samebeat.data.model.RoomRemovalReason
import com.listen.samebeat.data.remote.PasswordRequiredException
import com.listen.samebeat.data.remote.RoomBlockedException
import com.listen.samebeat.data.update.ReleaseConfig
import com.listen.samebeat.data.update.UpdateDownloadState
import com.listen.samebeat.playback.PlaybackDiagnostics
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class PendingPasswordJoin(
    val roomCode: String,
    val roomTitle: String,
    val errorMessage: String? = null
)

data class PlaylistDetailState(
    val playlist: PlaylistSummary,
    val tracks: List<Track> = emptyList(),
    val isLoading: Boolean = true,
    val errorMessage: String? = null
)

class SameBeatViewModel(private val container: SameBeatContainer) : ViewModel() {

    val mandatoryRelease: StateFlow<ReleaseConfig?> = container.appUpdateManager.mandatoryRelease
    val updateDownloadState: StateFlow<UpdateDownloadState> = container.appUpdateManager.downloadState
    val userProfile: StateFlow<UserProfile> = container.authRepository.currentUser
    val preferences: StateFlow<UserPreferences> = container.preferencesRepository.preferences
    val ytMusicStatus: StateFlow<YtMusicStatus> = container.secureCookieStore.status
    val activeRoom: StateFlow<RoomState?> = container.roomSyncRepository.activeRoom
    val userActiveRoomCode: StateFlow<String?> = container.roomSyncRepository.userActiveRoomCode
    val recentRoomsLivePresence: StateFlow<Map<String, com.listen.samebeat.data.remote.LiveRoomPresence>> =
        container.roomSyncRepository.recentRoomsLivePresence
    val serverTimeOffsetMs: StateFlow<Long> = container.roomSyncRepository.serverTimeOffsetMs
    val positionMs: StateFlow<Long> = container.playbackController.positionMs
    val durationMs: StateFlow<Long> = container.playbackController.durationMs
    val isActuallyPlaying: StateFlow<Boolean> = container.playbackController.isActuallyPlaying
    val isBuffering: StateFlow<Boolean> = container.playbackController.isBuffering
    val playbackDiagnostics: StateFlow<PlaybackDiagnostics> = container.playbackController.diagnostics

    val recentRooms: StateFlow<List<RecentRoomItem>> = container.database.recentRoomDao()
        .observeRecent()
        .map { list -> list.map { it.toRecentRoomItem() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val recentEmojis: StateFlow<List<String>> = container.database.recentEmojiDao()
        .observeRecent()
        .map { list -> list.map { it.emoji } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), listOf("🔥", "❤️", "🎶", "😂", "✨", "🎧"))

    val likedSongs: StateFlow<List<Track>> = container.likedSongsRepository.likedSongs
    val likedTrackIds: StateFlow<Set<String>> = container.likedSongsRepository.likedTrackIds

    data class ArtistChannelUiState(
        val channelId: String = "",
        val artistNameHint: String = "",
        val isLoading: Boolean = false,
        val isUpdatingSubscription: Boolean = false,
        val details: com.listen.samebeat.data.model.ArtistChannelDetails? = null,
        val errorMessage: String? = null
    )

    private var artistChannelJob: Job? = null
    private val _artistChannelState = MutableStateFlow<ArtistChannelUiState?>(null)
    val artistChannelState: StateFlow<ArtistChannelUiState?> = _artistChannelState.asStateFlow()

    data class HomeFeedUiState(
        val moodChips: List<com.listen.samebeat.data.model.HomeMoodChip> = emptyList(),
        val selectedMoodParams: String? = null,
        val sections: List<com.listen.samebeat.data.model.HomeFeedSection> = emptyList(),
        val isLoading: Boolean = false,
        val isRefreshing: Boolean = false,
        val errorMessage: String? = null
    )

    private var homeFeedJob: Job? = null
    private val _homeFeedState = MutableStateFlow(HomeFeedUiState())
    val homeFeedState: StateFlow<HomeFeedUiState> = _homeFeedState.asStateFlow()

    private var notificationsJob: Job? = null
    private var lastSeenNotificationTopId: String? =
        container.preferencesRepository.getLastSeenNotificationTopId()
    private val _notificationsState = MutableStateFlow(
        com.listen.samebeat.ui.components.MusicNotificationsUiState()
    )
    val notificationsState: StateFlow<com.listen.samebeat.ui.components.MusicNotificationsUiState> =
        _notificationsState.asStateFlow()

    private var typingAutoClearJob: Job? = null
    private var lastTypingWriteMs: Long = 0L
    private var isCurrentlyTyping: Boolean = false

    private val _playlists = MutableStateFlow<List<PlaylistSummary>>(emptyList())
    val playlists: StateFlow<List<PlaylistSummary>> = _playlists.asStateFlow()

    private val _subscribedArtists = MutableStateFlow(
        container.preferencesRepository.loadCachedSubscribedArtists()
    )
    val subscribedArtists: StateFlow<List<SimilarArtistItem>> = _subscribedArtists.asStateFlow()

    private val _listenAgain = MutableStateFlow<List<Track>>(emptyList())
    val listenAgain: StateFlow<List<Track>> = _listenAgain.asStateFlow()

    private val _ytMusicError = MutableStateFlow<String?>(null)
    val ytMusicError: StateFlow<String?> = _ytMusicError.asStateFlow()

    private val _ytSectionNotes = MutableStateFlow<Map<String, String>>(emptyMap())
    val ytSectionNotes: StateFlow<Map<String, String>> = _ytSectionNotes.asStateFlow()

    private val _isSyncingYtm = MutableStateFlow(false)
    val isSyncingYtm: StateFlow<Boolean> = _isSyncingYtm.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    val searchHistory: StateFlow<List<String>> = container.database.searchHistoryDao()
        .observeRecent()
        .map { list -> list.map { it.query } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _searchResults = MutableStateFlow<List<Track>>(emptyList())
    val searchResults: StateFlow<List<Track>> = _searchResults.asStateFlow()

    private val _searchArtists = MutableStateFlow<List<SimilarArtistItem>>(emptyList())
    val searchArtists: StateFlow<List<SimilarArtistItem>> = _searchArtists.asStateFlow()

    private val _searchPinnedArtist = MutableStateFlow<SimilarArtistItem?>(null)
    val searchPinnedArtist: StateFlow<SimilarArtistItem?> = _searchPinnedArtist.asStateFlow()

    private val _searchError = MutableStateFlow<String?>(null)
    val searchError: StateFlow<String?> = _searchError.asStateFlow()

    private val _isSearching = MutableStateFlow(false)
    val isSearching: StateFlow<Boolean> = _isSearching.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    data class UndoSnackbarEvent(
        val id: Long = System.nanoTime(),
        val message: String,
        val actionLabel: String = "Undo",
        val timeoutMs: Long = 5_000L
    )

    private val queueUndoBuffer = com.listen.samebeat.data.model.QueueUndoBuffer(windowMs = 5_000L)
    private val _undoSnackbarEvent = MutableStateFlow<UndoSnackbarEvent?>(null)
    val undoSnackbarEvent: StateFlow<UndoSnackbarEvent?> = _undoSnackbarEvent.asStateFlow()

    private val _authError = MutableStateFlow<String?>(null)
    val authError: StateFlow<String?> = _authError.asStateFlow()

    private val _authInfo = MutableStateFlow<String?>(null)
    val authInfo: StateFlow<String?> = _authInfo.asStateFlow()

    private val _authLoading = MutableStateFlow(false)
    val authLoading: StateFlow<Boolean> = _authLoading.asStateFlow()

    // Password-protected room creation & join state
    private val _pendingRoomPassword = MutableStateFlow<String?>(null)
    val pendingRoomPassword: StateFlow<String?> = _pendingRoomPassword.asStateFlow()

    private val _pendingPasswordJoin = MutableStateFlow<PendingPasswordJoin?>(null)
    val pendingPasswordJoin: StateFlow<PendingPasswordJoin?> = _pendingPasswordJoin.asStateFlow()

    // Globally unique username state
    private val _claimedUsername = MutableStateFlow("")
    val claimedUsername: StateFlow<String> = _claimedUsername.asStateFlow()

    private val _usernameError = MutableStateFlow<String?>(null)
    val usernameError: StateFlow<String?> = _usernameError.asStateFlow()

    private val _isClaimingUsername = MutableStateFlow(false)
    val isClaimingUsername: StateFlow<Boolean> = _isClaimingUsername.asStateFlow()

    private val _showInitialUsernamePrompt = MutableStateFlow(false)
    val showInitialUsernamePrompt: StateFlow<Boolean> = _showInitialUsernamePrompt.asStateFlow()

    private val _lyricsState = MutableStateFlow<LyricsUiState>(LyricsUiState.Idle)
    val lyricsState: StateFlow<LyricsUiState> = _lyricsState.asStateFlow()

    val romanizedTrackIds: StateFlow<Set<String>> = container.preferencesRepository.romanizedTrackIds
    val ytmBannerDismissedAtMs: StateFlow<Long> = container.preferencesRepository.ytmBannerDismissedAtMs

    private val _hiddenChatMessageIds = MutableStateFlow<Set<String>>(emptySet())
    val hiddenChatMessageIds: StateFlow<Set<String>> = _hiddenChatMessageIds.asStateFlow()

    fun toggleLyricsRomanization(videoId: String) {
        container.preferencesRepository.toggleTrackRomanized(videoId)
    }

    fun dismissYtmConnectBanner() {
        container.preferencesRepository.dismissYtmConnectBanner()
    }

    private val _playlistDetailState = MutableStateFlow<PlaylistDetailState?>(null)
    val playlistDetailState: StateFlow<PlaylistDetailState?> = _playlistDetailState.asStateFlow()

    private val roomActivityQueue = com.listen.samebeat.data.remote.RoomActivityEventQueue()
    val currentRoomActivityBanner: StateFlow<com.listen.samebeat.data.model.RoomActivityEvent?> =
        roomActivityQueue.currentEvent

    val sleepTimerState: StateFlow<com.listen.samebeat.playback.SleepTimerState> =
        container.sleepTimerManager.state

    val equalizerState: StateFlow<com.listen.samebeat.playback.EqualizerUiState> =
        container.audioEqualizerManager.state

    fun setEqualizerEnabled(enabled: Boolean) = container.audioEqualizerManager.setEnabled(enabled)
    fun selectEqualizerPreset(preset: String) = container.audioEqualizerManager.selectPreset(preset)
    fun setEqualizerBandLevel(bandIndex: Int, levelMb: Int) = container.audioEqualizerManager.setBandLevel(bandIndex, levelMb)
    fun setEqualizerBassBoost(strength: Int) = container.audioEqualizerManager.setBassBoost(strength)
    fun resetEqualizerFlat() = container.audioEqualizerManager.resetFlat()

    val soloState: StateFlow<com.listen.samebeat.playback.SoloPlaybackState> =
        container.playbackController.soloState

    val recentlyPlayed: StateFlow<List<Track>> = container.database.recentlyPlayedDao()
        .observeRecent()
        .map { list -> list.map { it.toTrack() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val downloadedTracks: StateFlow<List<com.listen.samebeat.data.local.DownloadedTrackEntity>> =
        container.offlineDownloadManager.downloadsFlow
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * Reactive set of videoIds with a COMPLETED and readable offline audio file.
     * Computed on Dispatchers.IO inside OfflineDownloadManager (zero main-thread disk I/O).
     */
    val completedDownloadIds: StateFlow<Set<String>> = container.offlineDownloadManager.badgeStateFlow
        .map { it.completedIds }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    /**
     * Reactive set of videoIds currently downloading.
     */
    val downloadingIds: StateFlow<Set<String>> = container.offlineDownloadManager.badgeStateFlow
        .map { it.downloadingIds }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    private val _storageRefreshTick = MutableStateFlow(0)
    val storageSummary: StateFlow<com.listen.samebeat.data.download.StorageSummary> =
        kotlinx.coroutines.flow.combine(downloadedTracks, _storageRefreshTick) { downloads, _ ->
            container.offlineDownloadManager.queryStorageSummary(downloads)
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            container.offlineDownloadManager.queryStorageSummary()
        )

    data class LocalPlaylistWithTracks(
        val playlist: com.listen.samebeat.data.local.LocalPlaylistEntity,
        val tracks: List<com.listen.samebeat.data.local.LocalPlaylistTrackEntity>
    )

    val localPlaylists: StateFlow<List<LocalPlaylistWithTracks>> =
        kotlinx.coroutines.flow.combine(
            container.database.localPlaylistDao().observePlaylists(),
            container.database.localPlaylistDao().observeAllTracks()
        ) { playlists, allTracks ->
            val grouped = allTracks.groupBy { it.playlistId }
            playlists.map { pl ->
                LocalPlaylistWithTracks(
                    playlist = pl,
                    tracks = grouped[pl.id].orEmpty()
                )
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _openLocalPlaylistId = MutableStateFlow<String?>(null)
    val openLocalPlaylist: StateFlow<LocalPlaylistWithTracks?> =
        kotlinx.coroutines.flow.combine(localPlaylists, _openLocalPlaylistId) { list, id ->
            if (id == null) null else list.firstOrNull { it.playlist.id == id }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private var searchJob: Job? = null
    private var lyricsJob: Job? = null
    private var playlistDetailJob: Job? = null
    private var bannerAdvanceJob: Job? = null
    private var initialUsernamePromptChecked = false
    private var orphanChatCleanupTriggered = false
    private var unregisterWifiObserver: (() -> Unit)? = null

    private fun activeCurrentTrack(): Track? =
        activeRoom.value?.currentTrack ?: soloState.value.currentTrack

    init {
        observeCachedLibrary()
        observeUserActiveRoomAndUsername()
        observeRoomActivityEvents()
        observeTrackChangesForLyrics()
        observeAutoDownloadTriggers()
        viewModelScope.launch {
            kotlinx.coroutines.flow.combine(
                activeRoom.map { it?.code.orEmpty() },
                userProfile.map { it.uid }
            ) { code, uid -> code to uid }
                .distinctUntilChanged()
                .collect { (code, uid) ->
                    _hiddenChatMessageIds.value = if (code.isBlank()) {
                        emptySet()
                    } else {
                        container.preferencesRepository.getHiddenChatMessageIds(uid, code)
                    }
                }
        }
        if (ytMusicStatus.value == YtMusicStatus.CONNECTED) {
            refreshYouTubeMusicLibrary()
        }
        viewModelScope.launch {
            container.playbackController.statusBanner.collect { msg ->
                if (msg != null) {
                    _snackbarMessage.value = msg
                    container.playbackController.clearStatusBanner()
                }
            }
        }
        container.playbackController.isTrackLikedProvider = { videoId ->
            videoId in likedTrackIds.value
        }
        container.playbackController.onToggleTrackLike = { track ->
            toggleSongLike(track)
        }
        viewModelScope.launch {
            likedTrackIds.collect {
                container.playbackController.notifyLikedStateChanged()
            }
        }
        viewModelScope.launch {
            container.sleepTimerManager.endedEvents.collect { msg ->
                _snackbarMessage.value = msg
            }
        }
    }

    override fun onCleared() {
        unregisterWifiObserver?.invoke()
        unregisterWifiObserver = null
        super.onCleared()
    }

    private fun observeAutoDownloadTriggers() {
        // 1. App start sweep once initial library/recent data is loaded
        viewModelScope.launch {
            kotlinx.coroutines.delay(3_000L)
            if (recentlyPlayed.value.isNotEmpty() || likedSongs.value.isNotEmpty()) {
                triggerAutoDownloadsIfEligible(force = false)
            }
        }
        // 2. Battery-friendly ConnectivityManager.NetworkCallback when Wi-Fi/unmetered reconnects
        unregisterWifiObserver = container.offlineDownloadManager.registerWifiReconnectObserver {
            triggerAutoDownloadsIfEligible(force = false)
        }
        // 3. After tracks are played / Recently Played updates (debounced inside OfflineDownloadManager)
        viewModelScope.launch {
            var seenFirstEmission = false
            recentlyPlayed.collect { recent ->
                if (!seenFirstEmission) {
                    seenFirstEmission = true
                    if (recent.isNotEmpty()) {
                        kotlinx.coroutines.delay(2_000L)
                        triggerAutoDownloadsIfEligible(force = false)
                    }
                    return@collect
                }
                if (recent.isNotEmpty()) {
                    // Brief yield so background caching doesn't compete with initial track buffering
                    kotlinx.coroutines.delay(4_000L)
                    triggerAutoDownloadsIfEligible(force = false)
                }
            }
        }
    }

    private fun observeTrackChangesForLyrics() {
        viewModelScope.launch {
            kotlinx.coroutines.flow.combine(activeRoom, soloState) { room, solo ->
                room?.currentTrack?.id ?: solo.currentTrack?.id
            }
                .distinctUntilChanged()
                .collect { trackId ->
                    val currentState = _lyricsState.value
                    val loadedId = when (currentState) {
                        is LyricsUiState.Loading -> currentState.videoId
                        is LyricsUiState.Found -> currentState.lyrics.videoId
                        is LyricsUiState.NotFound -> currentState.videoId
                        LyricsUiState.Idle -> null
                    }
                    if (trackId == null || trackId != loadedId) {
                        lyricsJob?.cancel()
                        _lyricsState.value = LyricsUiState.Idle
                    }
                }
        }
    }

    fun loadLyricsForCurrentTrack(
        forceRefresh: Boolean = false,
        provider: com.listen.samebeat.data.lyrics.LyricsProvider? = null
    ) {
        val track = activeCurrentTrack() ?: return
        val videoId = track.id.trim()
        if (videoId.isBlank()) return

        val defaultProvider = com.listen.samebeat.data.lyrics.LyricsProvider.fromName(
            preferences.value.defaultLyricsProvider
        )
        val activeProvider = provider ?: when (val current = _lyricsState.value) {
            is LyricsUiState.Found -> current.lyrics.preferredProvider
            is LyricsUiState.Loading -> current.provider
            is LyricsUiState.NotFound -> current.provider
            LyricsUiState.Idle -> defaultProvider
        }

        if (!forceRefresh && provider == null) {
            val current = _lyricsState.value
            if ((current is LyricsUiState.Found && current.lyrics.videoId == videoId) ||
                (current is LyricsUiState.Loading && current.videoId == videoId)
            ) {
                return
            }
        }

        lyricsJob?.cancel()
        lyricsJob = viewModelScope.launch {
            _lyricsState.value = LyricsUiState.Loading(videoId, activeProvider)
            val karaokeEnabled = preferences.value.karaokeSweepEnabled
            val result = try {
                container.lyricsRepository.getLyricsResult(
                    track = track,
                    knownDurationMs = durationMs.value,
                    requestedProvider = provider,
                    forceRefresh = forceRefresh,
                    defaultProvider = defaultProvider,
                    karaokeSweepEnabled = karaokeEnabled
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }

            // Guard against track having changed while fetching
            if (activeCurrentTrack()?.id?.trim() != videoId) return@launch
            val resolved = result?.lyrics
            _lyricsState.value = if (resolved != null && resolved.hasContent) {
                LyricsUiState.Found(
                    lyrics = resolved,
                    isPreviewingOverManual = result.isPreviewingOverManual,
                    hasSavedManualLyrics = result.hasSavedManualLyrics,
                    notice = result.fallbackNotice
                )
            } else {
                LyricsUiState.NotFound(videoId, activeProvider)
            }

            // If Phase 1 word-timing hunt timed out while still in-flight, await its bounded
            // late upgrade and swap in place without resetting scroll, sync offset, or romanization.
            val lateUpgrade = result?.pendingLateWordUpgrade ?: return@launch
            val upgraded = try {
                lateUpgrade()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            } ?: return@launch

            if (activeCurrentTrack()?.id?.trim() != videoId) return@launch
            val currentState = _lyricsState.value
            if (currentState is LyricsUiState.Found) {
                if (currentState.lyrics.videoId != videoId ||
                    currentState.isPreviewingOverManual ||
                    currentState.hasSavedManualLyrics ||
                    currentState.lyrics.source == com.listen.samebeat.data.lyrics.LyricsSource.MANUAL
                ) {
                    return@launch
                }
                val liveOffset = currentState.lyrics.syncOffsetMs
                _lyricsState.value = currentState.copy(
                    lyrics = upgraded.copy(syncOffsetMs = liveOffset)
                )
            } else if (currentState is LyricsUiState.NotFound && currentState.videoId == videoId) {
                _lyricsState.value = LyricsUiState.Found(lyrics = upgraded)
            }
        }
    }

    fun selectLyricsProvider(provider: com.listen.samebeat.data.lyrics.LyricsProvider) {
        loadLyricsForCurrentTrack(forceRefresh = true, provider = provider)
    }

    fun restoreManualLyrics() {
        val track = activeCurrentTrack() ?: return
        val videoId = track.id.trim()
        if (videoId.isBlank()) return
        lyricsJob?.cancel()
        lyricsJob = viewModelScope.launch {
            val saved = container.lyricsRepository.restoreSavedLyrics(videoId)
            if (activeCurrentTrack()?.id?.trim() != videoId) return@launch
            if (saved != null && saved.hasContent) {
                _lyricsState.value = LyricsUiState.Found(
                    lyrics = saved,
                    isPreviewingOverManual = false,
                    hasSavedManualLyrics = saved.source == com.listen.samebeat.data.lyrics.LyricsSource.MANUAL,
                    notice = null
                )
            }
        }
    }

    fun replaceManualWithPreviewedLyrics() {
        val current = _lyricsState.value as? LyricsUiState.Found ?: return
        if (!current.isPreviewingOverManual) return
        val previewed = current.lyrics
        lyricsJob?.cancel()
        lyricsJob = viewModelScope.launch {
            val saved = container.lyricsRepository.replaceSavedLyrics(previewed)
            if (activeCurrentTrack()?.id?.trim() != saved.videoId) return@launch
            _lyricsState.value = LyricsUiState.Found(
                lyrics = saved,
                isPreviewingOverManual = false,
                hasSavedManualLyrics = false,
                notice = "Saved ${saved.source.label} lyrics for this track"
            )
        }
    }

    fun adjustLyricsSyncOffset(deltaMs: Long) {
        val current = _lyricsState.value as? LyricsUiState.Found ?: return
        val nextOffset = (current.lyrics.syncOffsetMs + deltaMs).coerceIn(
            com.listen.samebeat.data.lyrics.LyricsRepository.MIN_SYNC_OFFSET_MS,
            com.listen.samebeat.data.lyrics.LyricsRepository.MAX_SYNC_OFFSET_MS
        )
        _lyricsState.value = current.copy(lyrics = current.lyrics.copy(syncOffsetMs = nextOffset))
        viewModelScope.launch {
            container.lyricsRepository.updateSyncOffset(current.lyrics.videoId, nextOffset)
        }
    }

    fun resetLyricsSyncOffset() {
        val current = _lyricsState.value as? LyricsUiState.Found ?: return
        if (current.lyrics.syncOffsetMs == 0L) return
        _lyricsState.value = current.copy(lyrics = current.lyrics.copy(syncOffsetMs = 0L))
        viewModelScope.launch {
            container.lyricsRepository.updateSyncOffset(current.lyrics.videoId, 0L)
        }
    }

    fun saveManualLyrics(rawInput: String) {
        val track = activeCurrentTrack() ?: return
        val videoId = track.id.trim()
        if (videoId.isBlank() || rawInput.isBlank()) return

        lyricsJob?.cancel()
        lyricsJob = viewModelScope.launch {
            val saved = runCatching {
                container.lyricsRepository.saveManualLyrics(videoId, rawInput)
            }.getOrNull()

            if (saved != null && saved.hasContent) {
                if (activeRoom.value?.currentTrack?.id?.trim() == videoId) {
                    _lyricsState.value = LyricsUiState.Found(
                        lyrics = saved,
                        isPreviewingOverManual = false,
                        hasSavedManualLyrics = true,
                        notice = null
                    )
                }
                _snackbarMessage.value = "Lyrics saved for ${track.title}"
            } else {
                _snackbarMessage.value = "Could not save lyrics"
            }
        }
    }

    private fun observeUserActiveRoomAndUsername() {
        viewModelScope.launch {
            kotlinx.coroutines.flow.combine(
                container.authRepository.isAuthInitialized,
                userProfile
            ) { initialized, profile -> initialized to profile }.collect { (initialized, profile) ->
                if (!initialized) return@collect
                if (profile.uid.isBlank() || profile.provider == com.listen.samebeat.data.model.AuthProviderType.LOCAL_GUEST) {
                    return@collect
                }
                container.roomSyncRepository.observeUserActiveRoom(profile.uid)
                if (!orphanChatCleanupTriggered) {
                    orphanChatCleanupTriggered = true
                    container.roomSyncRepository.cleanupOrphanedLocalRoomChats()
                }
                val remoteUsername = container.usernameRepository.fetchUsernameForUser(profile.uid)
                if (!remoteUsername.isNullOrBlank()) {
                    _claimedUsername.value = remoteUsername
                    _usernameError.value = null
                    if (preferences.value.displayName != remoteUsername) {
                        container.preferencesRepository.update { it.copy(displayName = remoteUsername) }
                    }
                    _showInitialUsernamePrompt.value = false
                } else if (!initialUsernamePromptChecked && container.firebaseManager.isAvailable && !profile.isAnonymous) {
                    initialUsernamePromptChecked = true
                    _showInitialUsernamePrompt.value = true
                }
            }
        }
    }

    private fun observeRoomActivityEvents() {
        viewModelScope.launch {
            container.roomSyncRepository.roomActivityEvents.collect { event ->
                roomActivityQueue.enqueue(event)
            }
        }
        viewModelScope.launch {
            container.roomSyncRepository.roomRemovalEvents.collect { event ->
                container.playbackController.handleRemovedFromRoom()
                _snackbarMessage.value = when (event.reason) {
                    RoomRemovalReason.KICKED -> "You were removed from the room by the host"
                    RoomRemovalReason.BLOCKED -> "You were blocked from this room by the host"
                }
            }
        }
        viewModelScope.launch {
            activeRoom.map { it?.code }.distinctUntilChanged().collect { code ->
                if (code == null) {
                    bannerAdvanceJob?.cancel()
                    roomActivityQueue.clear()
                }
            }
        }
    }

    fun dismissRoomActivityBanner(eventId: String) {
        if (!roomActivityQueue.dismissCurrent(expectedEventId = eventId)) return
        bannerAdvanceJob?.cancel()
        bannerAdvanceJob = viewModelScope.launch {
            delay(180L)
            roomActivityQueue.advanceNext()
        }
    }

    private fun observeCachedLibrary() {
        viewModelScope.launch {
            container.database.listenAgainDao().observeAll().collect { cached ->
                if (cached.isNotEmpty()) {
                    val existingIds = _listenAgain.value.map { it.id }.toSet()
                    val merged = (_listenAgain.value + cached.map { it.toTrack() }.filterNot { it.id in existingIds })
                        .take(24)
                    _listenAgain.value = merged
                }
            }
        }
    }

    fun setPendingRoomPassword(password: String?) {
        _pendingRoomPassword.value = password?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun dismissPasswordJoinDialog() {
        _pendingPasswordJoin.value = null
    }

    fun dismissInitialUsernamePrompt() {
        _showInitialUsernamePrompt.value = false
    }

    fun clearUsernameError() {
        _usernameError.value = null
    }

    fun claimUsername(rawUsername: String, onSuccess: () -> Unit = {}) {
        viewModelScope.launch {
            _isClaimingUsername.value = true
            _usernameError.value = null
            try {
                val user = container.authRepository.ensureSignedInForRoom()
                val res = container.usernameRepository.claimUsername(
                    rawUsername = rawUsername,
                    uid = user.uid,
                    previousUsername = _claimedUsername.value
                )
                res.onSuccess { claimed ->
                    _claimedUsername.value = claimed
                    container.authRepository.updateDisplayName(claimed)
                    container.roomSyncRepository.updateCurrentMemberDisplayName(user.uid, claimed)
                    _showInitialUsernamePrompt.value = false
                    _snackbarMessage.value = "Username updated to @$claimed"
                    onSuccess()
                }.onFailure { err ->
                    _usernameError.value = err.message ?: "Unable to claim username"
                }
            } finally {
                _isClaimingUsername.value = false
            }
        }
    }

    fun startNewRoom(
        roomTitle: String = "",
        roomPassword: String? = _pendingRoomPassword.value,
        seedFromSolo: Boolean = false,
        onOpened: () -> Unit
    ) {
        val currentCode = activeRoom.value?.code ?: userActiveRoomCode.value
        if (!currentCode.isNullOrBlank()) {
            _snackbarMessage.value = "You're already in room $currentCode. Leave it first to start a new room."
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val user = container.authRepository.ensureSignedInForRoom()
                val effectiveUser = user.copy(
                    username = _claimedUsername.value,
                    displayName = _claimedUsername.value.ifBlank { user.displayName }
                )
                val defaults = container.preferencesRepository.getDefaultHostSettings()
                val title = roomTitle.ifBlank { "${effectiveUser.displayName}'s Room" }
                val seed = if (seedFromSolo && soloState.value.currentTrack != null) {
                    container.playbackController.buildRoomSeedFromSolo()
                } else {
                    null
                }
                val result = container.roomSyncRepository.createRoom(
                    title = title,
                    user = effectiveUser,
                    hostSettings = defaults,
                    roomPassword = roomPassword,
                    seed = seed
                )
                result.onSuccess { createdRoom ->
                    if (seed != null && seed.currentTrack != null) {
                        _snackbarMessage.value = "Room ${createdRoom.code} live — continuing playback"
                    }
                    onOpened()
                }.onFailure { err ->
                    _snackbarMessage.value = when (err) {
                        is AlreadyInRoomException -> err.message
                        else -> err.localizedMessage ?: "Unable to start room."
                    }
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun startRoomFromSolo(onOpened: () -> Unit) {
        startNewRoom(seedFromSolo = true, onOpened = onOpened)
    }

    fun joinRoomByCode(code: String, providedPassword: String? = null, onJoined: () -> Unit) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val user = container.authRepository.ensureSignedInForRoom()
                val effectiveUser = user.copy(
                    username = _claimedUsername.value,
                    displayName = _claimedUsername.value.ifBlank { user.displayName }
                )
                val preferRemote = preferences.value.remoteMode
                val result = container.roomSyncRepository.joinRoom(
                    rawCode = code,
                    user = effectiveUser,
                    preferRemoteMode = preferRemote,
                    providedPassword = providedPassword
                )
                result.onSuccess {
                    _pendingPasswordJoin.value = null
                    onJoined()
                }.onFailure { err ->
                    when (err) {
                        is RoomBlockedException -> {
                            _pendingPasswordJoin.value = null
                            _snackbarMessage.value = "You are blocked from joining this room"
                        }
                        is PasswordRequiredException -> {
                            _pendingPasswordJoin.value = PendingPasswordJoin(
                                roomCode = err.roomCode,
                                roomTitle = err.roomTitle,
                                errorMessage = null
                            )
                        }
                        is InvalidRoomPasswordException -> {
                            val existing = _pendingPasswordJoin.value
                            _pendingPasswordJoin.value = PendingPasswordJoin(
                                roomCode = existing?.roomCode ?: container.roomSyncRepository.normalizeRoomCode(code),
                                roomTitle = existing?.roomTitle ?: "Protected Room",
                                errorMessage = err.message ?: "Incorrect room password"
                            )
                        }
                        else -> {
                            _pendingPasswordJoin.value = null
                            _snackbarMessage.value = err.localizedMessage ?: "Couldn't join room."
                        }
                    }
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun leaveRoom(continueInSolo: Boolean = true) {
        val hadTrack = activeRoom.value?.currentTrack != null
        val wasPlaying = isActuallyPlaying.value || activeRoom.value?.isPlaying == true
        container.playbackController.stopAndLeaveRoom(
            explicitUid = userProfile.value.uid,
            continueInSolo = continueInSolo
        )
        _snackbarMessage.value = when {
            hadTrack && continueInSolo && wasPlaying -> "Left room — continuing solo"
            hadTrack -> "Left room — playback paused"
            else -> "Left room"
        }
    }

    fun onHomeScreenEntered() {
        val uid = userProfile.value.uid
        if (uid.isNotBlank()) {
            container.roomSyncRepository.cleanupStaleActiveRoomOnHome(uid)
        }
    }

    fun startObservingRecentRooms(codes: List<String>) {
        container.roomSyncRepository.startObservingRecentRooms(
            codes = codes,
            currentUid = userProfile.value.uid
        )
    }

    fun stopObservingRecentRooms() {
        container.roomSyncRepository.stopObservingRecentRooms()
    }

    fun deleteRecentRoom(code: String) {
        viewModelScope.launch {
            if (activeRoom.value?.code == code) {
                container.playbackController.stopAndLeaveRoom(userProfile.value.uid, continueInSolo = false)
            }
            container.roomSyncRepository.permanentlyDeleteRoom(code, userProfile.value.uid)
            _snackbarMessage.value = "Room $code permanently deleted"
        }
    }

    fun saveRoomDefaults(settings: HostSettings, roomPassword: String? = _pendingRoomPassword.value) {
        container.preferencesRepository.saveRoomDefaults(settings)
        _pendingRoomPassword.value = roomPassword?.trim()?.takeIf { it.isNotEmpty() }
        if (activeRoom.value != null) {
            container.roomSyncRepository.updateHostSettings(settings)
        }
        _snackbarMessage.value = if (_pendingRoomPassword.value != null) {
            "Room defaults & password protection saved"
        } else {
            "Room defaults saved"
        }
    }

    fun updatePreferences(transform: (UserPreferences) -> UserPreferences) {
        container.preferencesRepository.update(transform)
    }

    private fun requireRoomPlaybackPermission(): Boolean {
        val room = activeRoom.value ?: return true
        return if (RoomPermissionPolicy.canControlPlayback(room, userProfile.value.uid)) {
            true
        } else {
            _snackbarMessage.value = RoomPermissionPolicy.RESTRICTED_PLAYBACK_MESSAGE
            false
        }
    }

    fun showRestrictedPlaybackMessage() {
        _snackbarMessage.value = RoomPermissionPolicy.RESTRICTED_PLAYBACK_MESSAGE
    }

    // Room Members, Moderation, Transfer Host, Permissions & Polls
    fun kickRoomMember(targetUid: String) {
        viewModelScope.launch {
            container.roomSyncRepository.kickMember(targetUid, userProfile.value.uid)
                .onSuccess { label -> _snackbarMessage.value = "Removed $label from the room" }
                .onFailure { err -> _snackbarMessage.value = err.localizedMessage ?: "Couldn't remove member" }
        }
    }

    fun blockRoomMember(targetUid: String) {
        viewModelScope.launch {
            container.roomSyncRepository.blockMember(targetUid, userProfile.value.uid)
                .onSuccess { label -> _snackbarMessage.value = "Blocked $label from this room" }
                .onFailure { err -> _snackbarMessage.value = err.localizedMessage ?: "Couldn't block member" }
        }
    }

    fun unblockRoomMember(targetUid: String) {
        viewModelScope.launch {
            container.roomSyncRepository.unblockMember(targetUid, userProfile.value.uid)
                .onSuccess { label -> _snackbarMessage.value = "Unblocked $label" }
                .onFailure { err -> _snackbarMessage.value = err.localizedMessage ?: "Couldn't unblock user" }
        }
    }

    fun transferRoomHost(targetUid: String) {
        viewModelScope.launch {
            container.roomSyncRepository.transferHost(targetUid, userProfile.value.uid)
                .onSuccess { label -> _snackbarMessage.value = "Host transferred to $label" }
                .onFailure { err -> _snackbarMessage.value = err.localizedMessage ?: "Couldn't transfer host" }
        }
    }

    fun setRoomPlaybackControlMode(mode: PlaybackControlMode) {
        viewModelScope.launch {
            container.roomSyncRepository.updatePlaybackControlMode(mode, userProfile.value.uid)
                .onSuccess { _snackbarMessage.value = "Playback controls: ${mode.label}" }
                .onFailure { err -> _snackbarMessage.value = err.localizedMessage ?: "Couldn't update permissions" }
        }
    }

    fun setRoomMemberPlaybackAllowed(targetUid: String, allow: Boolean) {
        viewModelScope.launch {
            container.roomSyncRepository.setMemberPlaybackAllowed(targetUid, allow, userProfile.value.uid)
                .onSuccess {
                    _snackbarMessage.value = if (allow) "Playback control allowed" else "Playback control revoked"
                }
                .onFailure { err -> _snackbarMessage.value = err.localizedMessage ?: "Couldn't update member permissions" }
        }
    }

    fun createRoomPoll(question: String, options: List<String>, onCreated: () -> Unit = {}) {
        viewModelScope.launch {
            container.roomSyncRepository.createPoll(question, options, userProfile.value.copy(
                username = _claimedUsername.value,
                displayName = _claimedUsername.value.ifBlank { userProfile.value.displayName }
            ))
                .onSuccess {
                    _snackbarMessage.value = "Poll posted"
                    onCreated()
                }
                .onFailure { err ->
                    _snackbarMessage.value = err.localizedMessage ?: "Couldn't create poll"
                }
        }
    }

    fun voteInRoomPoll(pollId: String, optionId: String) {
        viewModelScope.launch {
            container.roomSyncRepository.voteInPoll(pollId, optionId, userProfile.value.uid)
                .onFailure { err -> _snackbarMessage.value = err.localizedMessage ?: "Couldn't submit vote" }
        }
    }

    fun closeRoomPoll(pollId: String) {
        viewModelScope.launch {
            container.roomSyncRepository.closePoll(pollId, userProfile.value.uid)
                .onSuccess { _snackbarMessage.value = "Poll closed" }
                .onFailure { err -> _snackbarMessage.value = err.localizedMessage ?: "Couldn't close poll" }
        }
    }

    fun deleteRoomPoll(pollId: String) {
        viewModelScope.launch {
            container.roomSyncRepository.deletePoll(pollId, userProfile.value.uid)
                .onSuccess { _snackbarMessage.value = "Poll deleted" }
                .onFailure { err -> _snackbarMessage.value = err.localizedMessage ?: "Couldn't delete poll" }
        }
    }

    // Playback & Queue actions (work in BOTH Solo Mode and Room Mode)
    fun togglePlayPause() = container.playbackController.togglePlayPause()
    fun seekTo(ms: Long) = container.playbackController.seekTo(ms)
    fun skipNext() = container.playbackController.skipNext()
    fun skipPrevious() = container.playbackController.skipPrevious()

    fun toggleAutoplay() {
        if (activeRoom.value != null) {
            if (!requireRoomPlaybackPermission()) return
            container.roomSyncRepository.toggleAutoplay()
        } else {
            container.playbackController.toggleSoloAutoplay()
        }
    }

    fun cycleRepeatMode() {
        if (activeRoom.value != null) {
            if (!requireRoomPlaybackPermission()) return
            container.roomSyncRepository.cycleRepeatMode()
        } else {
            container.playbackController.cycleSoloRepeatMode()
        }
    }

    fun shuffleQueue() {
        if (activeRoom.value != null) {
            if (!requireRoomPlaybackPermission()) return
            container.roomSyncRepository.shuffleQueue()
        } else {
            container.playbackController.shuffleSoloQueue()
        }
    }

    fun clearQueue() {
        val inRoom = activeRoom.value != null
        if (inRoom && !requireRoomPlaybackPermission()) return
        val currentQueue = if (inRoom) {
            activeRoom.value?.queue?.toList().orEmpty()
        } else {
            soloState.value.queue.toList()
        }
        if (currentQueue.isEmpty()) return
        queueUndoBuffer.recordClear(currentQueue, "Queue cleared")
        if (inRoom) {
            container.roomSyncRepository.clearQueue()
        } else {
            container.playbackController.clearSoloQueue()
        }
        _undoSnackbarEvent.value = UndoSnackbarEvent(
            message = "Queue cleared",
            actionLabel = "Undo",
            timeoutMs = 5_000L
        )
    }

    fun toggleTrackLike(trackId: String) {
        if (activeRoom.value != null) {
            container.roomSyncRepository.toggleTrackLike(trackId)
        }
    }

    fun moveTrackInQueue(fromIndex: Int, toIndex: Int) {
        if (activeRoom.value != null) {
            if (!requireRoomPlaybackPermission()) return
            container.roomSyncRepository.moveTrackInQueue(fromIndex, toIndex)
        } else {
            container.playbackController.moveSoloTrackInQueue(fromIndex, toIndex)
        }
    }

    fun setSleepTimerMinutes(minutes: Int) {
        container.sleepTimerManager.setDurationMinutes(minutes)
        if (isActuallyPlaying.value) {
            container.playbackController.ensurePlaybackServiceStarted()
        }
        _snackbarMessage.value = "Sleep timer set for $minutes min"
    }

    fun setSleepTimerEndOfTrack() {
        val currentTrack = activeRoom.value?.currentTrack ?: soloState.value.currentTrack
        val trackKey = currentTrack?.id.orEmpty()
        container.sleepTimerManager.setEndOfCurrentTrack(trackKey)
        _snackbarMessage.value = "Sleep timer set for end of current track"
    }

    fun cancelSleepTimer() {
        container.sleepTimerManager.cancel()
        _snackbarMessage.value = "Sleep timer turned off"
    }

    fun playTrackNow(track: Track) {
        if (activeRoom.value != null && !requireRoomPlaybackPermission()) return
        container.playbackController.clearLocalSleepPause()
        val addedBy = _claimedUsername.value.ifBlank { userProfile.value.displayName }
        val taggedTrack = track.copy(addedBy = addedBy)
        if (activeRoom.value != null) {
            container.roomSyncRepository.playTrackNow(taggedTrack)
        } else {
            container.playbackController.playSoloTrackNow(taggedTrack)
        }
        _snackbarMessage.value = "Loading ${track.title}..."
    }

    fun addTrackToQueue(track: Track, playNext: Boolean = false) {
        if (activeRoom.value != null && !requireRoomPlaybackPermission()) return
        val addedBy = _claimedUsername.value.ifBlank { userProfile.value.displayName }
        val taggedTrack = track.copy(addedBy = addedBy).withQueueRowId()
        if (activeRoom.value != null) {
            container.roomSyncRepository.addTrackToQueue(
                track = taggedTrack,
                playNext = playNext
            )
        } else {
            container.playbackController.addSoloTrackToQueue(
                track = taggedTrack,
                playNext = playNext
            )
        }
        _snackbarMessage.value = if (playNext) "Playing ${track.title} next" else "Added ${track.title} to queue"
    }

    fun removeTrackFromQueue(index: Int) {
        val inRoom = activeRoom.value != null
        if (inRoom && !requireRoomPlaybackPermission()) return
        val currentQueue = if (inRoom) {
            activeRoom.value?.queue?.toList().orEmpty()
        } else {
            soloState.value.queue.toList()
        }
        if (index !in currentQueue.indices) return
        queueUndoBuffer.recordRemoval(
            removedTrack = currentQueue[index],
            originalIndex = index,
            label = "Track removed"
        )
        if (inRoom) {
            container.roomSyncRepository.removeTrackFromQueueAt(index)
        } else {
            container.playbackController.removeSoloTrackFromQueueAt(index)
        }
        _undoSnackbarEvent.value = UndoSnackbarEvent(
            message = "Track removed",
            actionLabel = "Undo",
            timeoutMs = 5_000L
        )
    }

    fun undoLastQueueChange() {
        val inRoom = activeRoom.value != null
        if (inRoom && !requireRoomPlaybackPermission()) return
        val liveQueue = if (inRoom) {
            activeRoom.value?.queue?.toList().orEmpty()
        } else {
            soloState.value.queue.toList()
        }
        val mergedQueue = queueUndoBuffer.consumeAndMerge(liveQueue) ?: return
        if (inRoom) {
            container.roomSyncRepository.restoreQueue(mergedQueue)
        } else {
            container.playbackController.restoreSoloQueue(mergedQueue)
        }
    }

    fun clearUndoSnackbar(eventId: Long) {
        if (_undoSnackbarEvent.value?.id == eventId) {
            _undoSnackbarEvent.value = null
        }
    }

    fun openPlaylistDetail(playlist: PlaylistSummary) {
        playlistDetailJob?.cancel()
        _playlistDetailState.value = PlaylistDetailState(
            playlist = playlist,
            tracks = emptyList(),
            isLoading = true,
            errorMessage = null
        )
        playlistDetailJob = viewModelScope.launch {
            val result = container.innerTubeClient.fetchPlaylistTracks(playlist.id)
            result.onSuccess { tracks ->
                _playlistDetailState.value = PlaylistDetailState(
                    playlist = playlist.copy(
                        trackCount = tracks.size.takeIf { it > 0 } ?: playlist.trackCount
                    ),
                    tracks = tracks,
                    isLoading = false,
                    errorMessage = null
                )
            }.onFailure { err ->
                _playlistDetailState.value = PlaylistDetailState(
                    playlist = playlist,
                    tracks = emptyList(),
                    isLoading = false,
                    errorMessage = err.localizedMessage ?: "Couldn't load playlist"
                )
            }
        }
    }

    fun retryPlaylistDetail() {
        val current = _playlistDetailState.value ?: return
        openPlaylistDetail(current.playlist)
    }

    fun closePlaylistDetail() {
        playlistDetailJob?.cancel()
        _playlistDetailState.value = null
    }

    // --- Two-Way YouTube Music Song Likes & Artist Channel ---

    fun toggleSongLike(track: Track) {
        container.likedSongsRepository.toggleLike(track) { feedback ->
            _snackbarMessage.value = feedback
        }
    }

    fun openArtistForTrack(track: Track) {
        val artistHint = track.artist.ifBlank { "Artist" }
        if (track.artistChannelId.startsWith("UC")) {
            openArtistByChannelId(track.artistChannelId, artistHint)
            return
        }
        artistChannelJob?.cancel()
        _artistChannelState.value = ArtistChannelUiState(
            channelId = "",
            artistNameHint = artistHint,
            isLoading = true,
            details = null,
            errorMessage = null
        )
        artistChannelJob = viewModelScope.launch {
            val resolvedId = container.innerTubeClient.resolveArtistChannelId(track)
            resolvedId.onSuccess { channelId ->
                loadArtistChannelInternal(channelId, artistHint)
            }.onFailure { err ->
                _artistChannelState.value = null
                _snackbarMessage.value = err.message ?: "Couldn't find artist channel for $artistHint"
            }
        }
    }

    fun openArtistByChannelId(channelId: String, artistNameHint: String = "") {
        val cleanId = channelId.trim()
        if (!cleanId.startsWith("UC")) {
            _snackbarMessage.value = "Artist channel unavailable"
            return
        }
        artistChannelJob?.cancel()
        _artistChannelState.value = ArtistChannelUiState(
            channelId = cleanId,
            artistNameHint = artistNameHint.ifBlank { "Artist" },
            isLoading = true,
            details = null,
            errorMessage = null
        )
        artistChannelJob = viewModelScope.launch {
            loadArtistChannelInternal(cleanId, artistNameHint)
        }
    }

    private suspend fun loadArtistChannelInternal(channelId: String, artistNameHint: String) {
        _artistChannelState.value = ArtistChannelUiState(
            channelId = channelId,
            artistNameHint = artistNameHint.ifBlank { "Artist" },
            isLoading = true,
            details = null,
            errorMessage = null
        )
        val result = container.innerTubeClient.getArtistChannel(channelId)
        result.onSuccess { rawDetails ->
            val hydratedSubscribed = rawDetails.isSubscribed ||
                (ytMusicStatus.value == YtMusicStatus.CONNECTED &&
                    _subscribedArtists.value.any { it.channelId == channelId } &&
                    rawDetails.subscriberText.isBlank())
            val details = rawDetails.copy(isSubscribed = hydratedSubscribed)
            if (details.isSubscribed && _subscribedArtists.value.none { it.channelId == details.channelId }) {
                val updated = listOf(
                    SimilarArtistItem(
                        channelId = details.channelId,
                        name = details.name,
                        subscriberText = details.subscriberText,
                        thumbUrl = details.avatarUrl.ifBlank { details.bannerUrl }
                    )
                ) + _subscribedArtists.value
                _subscribedArtists.value = updated
                container.preferencesRepository.saveCachedSubscribedArtists(updated)
            }
            _artistChannelState.value = ArtistChannelUiState(
                channelId = channelId,
                artistNameHint = details.name,
                isLoading = false,
                details = details,
                errorMessage = null
            )
        }.onFailure { err ->
            _artistChannelState.value = ArtistChannelUiState(
                channelId = channelId,
                artistNameHint = artistNameHint.ifBlank { "Artist" },
                isLoading = false,
                details = null,
                errorMessage = err.message ?: "Couldn't load artist channel"
            )
        }
    }

    fun retryArtistChannel() {
        val current = _artistChannelState.value ?: return
        if (current.channelId.startsWith("UC")) {
            openArtistByChannelId(current.channelId, current.artistNameHint)
        }
    }

    fun closeArtistChannel() {
        artistChannelJob?.cancel()
        _artistChannelState.value = null
    }

    fun toggleArtistSubscribe() {
        val current = _artistChannelState.value ?: return
        val details = current.details ?: return
        if (current.isUpdatingSubscription) return
        if (ytMusicStatus.value != YtMusicStatus.CONNECTED || container.secureCookieStore.getCredentials() == null) {
            _snackbarMessage.value = "Connect your music account in Settings to subscribe to artists"
            return
        }
        val wasSubscribed = details.isSubscribed
        val targetSubscribed = !wasSubscribed
        _artistChannelState.value = current.copy(
            isUpdatingSubscription = true,
            details = details.copy(isSubscribed = targetSubscribed)
        )
        viewModelScope.launch {
            val result = if (targetSubscribed) {
                container.innerTubeClient.subscribeArtist(details.channelId)
            } else {
                container.innerTubeClient.unsubscribeArtist(details.channelId)
            }
            result.onSuccess {
                val latest = _artistChannelState.value
                if (latest != null && latest.channelId == details.channelId) {
                    _artistChannelState.value = latest.copy(isUpdatingSubscription = false)
                }
                val currentSubs = _subscribedArtists.value
                val updatedSubs = if (targetSubscribed) {
                    val item = SimilarArtistItem(
                        channelId = details.channelId,
                        name = details.name,
                        subscriberText = details.subscriberText,
                        thumbUrl = details.avatarUrl.ifBlank { details.bannerUrl }
                    )
                    (listOf(item) + currentSubs.filterNot { it.channelId == details.channelId })
                } else {
                    currentSubs.filterNot { it.channelId == details.channelId }
                }
                _subscribedArtists.value = updatedSubs
                container.preferencesRepository.saveCachedSubscribedArtists(updatedSubs)
                _snackbarMessage.value = if (targetSubscribed) {
                    "Subscribed to ${details.name}"
                } else {
                    "Unsubscribed from ${details.name}"
                }
            }.onFailure { err ->
                val latest = _artistChannelState.value
                if (latest != null && latest.channelId == details.channelId && latest.details != null) {
                    _artistChannelState.value = latest.copy(
                        isUpdatingSubscription = false,
                        details = latest.details.copy(isSubscribed = wasSubscribed)
                    )
                }
                _snackbarMessage.value = err.message ?: "Couldn't update subscription"
            }
        }
    }

    fun playAllTracks(tracks: List<Track>, playlistTitle: String, shuffle: Boolean = false) {
        if (activeRoom.value != null && !requireRoomPlaybackPermission()) return
        if (tracks.isEmpty()) {
            _snackbarMessage.value = "No playable songs found in $playlistTitle"
            return
        }
        container.playbackController.clearLocalSleepPause()
        val addedBy = _claimedUsername.value.ifBlank { userProfile.value.displayName }
        val ordered = if (shuffle) tracks.shuffled() else tracks
        val batch = ordered.take(50).map { it.copy(addedBy = addedBy) }
        if (activeRoom.value != null) {
            container.roomSyncRepository.playTrackNow(batch.first())
            batch.drop(1).forEach { track ->
                container.roomSyncRepository.addTrackToQueue(
                    track = track,
                    playNext = false
                )
            }
        } else {
            container.playbackController.playAllSolo(batch, shuffle = false)
        }
        _snackbarMessage.value = if (shuffle) {
            "Shuffling ${batch.size} songs from $playlistTitle"
        } else {
            "Playing ${batch.size} songs from $playlistTitle"
        }
    }

    fun queueAllTracks(tracks: List<Track>, playlistTitle: String) {
        if (activeRoom.value != null && !requireRoomPlaybackPermission()) return
        if (tracks.isEmpty()) {
            _snackbarMessage.value = "No playable songs found in $playlistTitle"
            return
        }
        val addedBy = _claimedUsername.value.ifBlank { userProfile.value.displayName }
        val batch = tracks.take(50).map { it.copy(addedBy = addedBy) }
        if (activeRoom.value != null) {
            batch.forEach { track ->
                container.roomSyncRepository.addTrackToQueue(
                    track = track,
                    playNext = false
                )
            }
        } else {
            container.playbackController.queueAllSolo(batch)
        }
        _snackbarMessage.value = "Queued ${batch.size} songs from $playlistTitle"
    }

    // --- Local Custom Playlists (Phase 2) ---

    fun createLocalPlaylist(rawName: String, initialTrack: Track? = null) {
        val clean = rawName.trim()
        if (clean.isBlank()) return
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val id = java.util.UUID.randomUUID().toString()
            val dao = container.database.localPlaylistDao()
            dao.upsertPlaylist(
                com.listen.samebeat.data.local.LocalPlaylistEntity(
                    id = id,
                    name = clean,
                    createdAt = now,
                    updatedAt = now
                )
            )
            if (initialTrack != null) {
                dao.insertTrack(
                    com.listen.samebeat.data.local.LocalPlaylistTrackEntity(
                        playlistId = id,
                        videoId = initialTrack.id,
                        title = initialTrack.title,
                        artist = initialTrack.artist,
                        durationMs = initialTrack.durationMs,
                        artworkUrl = initialTrack.thumbUrl,
                        position = 0,
                        addedAt = now
                    )
                )
            }
            _snackbarMessage.value = if (initialTrack != null) {
                "Created \"$clean\" & added ${initialTrack.title}"
            } else {
                "Created playlist \"$clean\""
            }
        }
    }

    private val recentlyCreatedSyncedMirrors = java.util.concurrent.CopyOnWriteArrayList<PlaylistSummary>()

    /**
     * Creates a playlist either synced to YouTube Music (when [syncToYouTubeMusic] is ON)
     * or locally in Room. Invokes [onResult] so dialogs can display loading/error/reconnect states cleanly.
     */
    fun createPlaylist(
        rawName: String,
        description: String = "",
        syncToYouTubeMusic: Boolean = false,
        privacy: com.listen.samebeat.data.model.PlaylistPrivacy = com.listen.samebeat.data.model.PlaylistPrivacy.PRIVATE,
        initialTrack: Track? = null,
        onResult: (Result<Unit>) -> Unit = {}
    ) {
        val clean = rawName.trim()
        if (clean.isBlank()) {
            onResult(Result.failure(IllegalArgumentException("Playlist name is required")))
            return
        }
        if (!syncToYouTubeMusic) {
            createLocalPlaylist(clean, initialTrack)
            onResult(Result.success(Unit))
            return
        }
        if (ytMusicStatus.value != YtMusicStatus.CONNECTED || container.secureCookieStore.getCredentials() == null) {
            val authErr = com.listen.samebeat.data.remote.InnerTubeClient.AuthExpiredException(
                "Your music account session expired. Reconnect to finish creating \"$clean\"."
            )
            _snackbarMessage.value = authErr.message
            onResult(Result.failure(authErr))
            return
        }
        viewModelScope.launch {
            val validVideoId = initialTrack?.id?.trim()?.takeIf { SyncedPlaylistHelper.isValidYouTubeVideoId(it) }
            val skippedLocalTrack = initialTrack != null && validVideoId == null
            val videoIds = listOfNotNull(validVideoId)
            val result = container.innerTubeClient.createPlaylist(
                title = clean,
                description = description.trim(),
                privacyStatus = privacy,
                videoIds = videoIds
            )
            result.onSuccess { createdId ->
                val normalizedId = SyncedPlaylistHelper.normalizePlaylistId(createdId)
                val mirrorTracks = if (validVideoId != null && initialTrack != null) listOf(initialTrack) else emptyList()
                val mirror = PlaylistSummary(
                    id = normalizedId,
                    title = clean,
                    trackCount = mirrorTracks.size,
                    thumbUrl = initialTrack?.thumbUrl.orEmpty(),
                    tracks = mirrorTracks
                )
                recentlyCreatedSyncedMirrors.removeAll {
                    SyncedPlaylistHelper.normalizePlaylistId(it.id) == normalizedId
                }
                recentlyCreatedSyncedMirrors.add(0, mirror)
                _playlists.value = SyncedPlaylistHelper.mergeCreatedAndRefreshedPlaylists(
                    current = _playlists.value,
                    newlyCreated = mirror,
                    refreshed = null
                )
                _snackbarMessage.value = when {
                    skippedLocalTrack ->
                        "Created \"$clean\" in your music library — \"${initialTrack?.title}\" is local-only and couldn't be added"
                    validVideoId != null ->
                        "Created \"$clean\" in your music library & added ${initialTrack?.title}"
                    else ->
                        "Created \"$clean\" in your music library"
                }
                refreshYouTubeMusicLibrary()
                onResult(Result.success(Unit))
            }.onFailure { err ->
                val msg = if (SyncedPlaylistHelper.isAuthExpiredError(err)) {
                    "Your music account session expired. Reconnect to finish creating \"$clean\"."
                } else {
                    err.localizedMessage?.takeIf { it.isNotBlank() }
                        ?: "Couldn't create synced playlist."
                }
                _snackbarMessage.value = msg
                onResult(Result.failure(err))
            }
        }
    }

    fun renameLocalPlaylist(playlistId: String, rawName: String) {
        val clean = rawName.trim()
        if (playlistId.isBlank() || clean.isBlank()) return
        viewModelScope.launch {
            container.database.localPlaylistDao().renamePlaylist(playlistId, clean)
            _snackbarMessage.value = "Renamed playlist to \"$clean\""
        }
    }

    fun deleteLocalPlaylist(playlistId: String) {
        if (playlistId.isBlank()) return
        if (_openLocalPlaylistId.value == playlistId) {
            _openLocalPlaylistId.value = null
        }
        viewModelScope.launch {
            val dao = container.database.localPlaylistDao()
            dao.deleteTracksForPlaylist(playlistId)
            dao.deletePlaylist(playlistId)
            _snackbarMessage.value = "Playlist deleted"
        }
    }

    fun addTrackToLocalPlaylist(playlistId: String, playlistName: String, track: Track) {
        if (playlistId.isBlank() || track.id.isBlank()) return
        viewModelScope.launch {
            val dao = container.database.localPlaylistDao()
            val nextPos = dao.getMaxPosition(playlistId) + 1
            val now = System.currentTimeMillis()
            dao.insertTrack(
                com.listen.samebeat.data.local.LocalPlaylistTrackEntity(
                    playlistId = playlistId,
                    videoId = track.id,
                    title = track.title,
                    artist = track.artist,
                    durationMs = track.durationMs,
                    artworkUrl = track.thumbUrl,
                    position = nextPos,
                    addedAt = now
                )
            )
            dao.touchPlaylist(playlistId, now)
            _snackbarMessage.value = "Added to \"$playlistName\""
        }
    }

    fun removeTrackFromLocalPlaylist(playlistId: String, rowId: Long) {
        viewModelScope.launch {
            val dao = container.database.localPlaylistDao()
            val current = dao.getTracksForPlaylist(playlistId)
            dao.deleteTrackByRowId(rowId)
            val reindexed = com.listen.samebeat.data.local.LocalPlaylistPolicy.removeTrackByRowId(current, rowId)
            if (reindexed.isNotEmpty()) {
                dao.upsertTracks(reindexed)
            }
            dao.touchPlaylist(playlistId)
            _snackbarMessage.value = "Removed from playlist"
        }
    }

    fun reorderLocalPlaylistTracks(playlistId: String, fromIndex: Int, toIndex: Int) {
        viewModelScope.launch {
            val dao = container.database.localPlaylistDao()
            val current = dao.getTracksForPlaylist(playlistId)
            val reordered = com.listen.samebeat.data.local.LocalPlaylistPolicy.reorderTracks(current, fromIndex, toIndex)
            if (reordered !== current) {
                dao.upsertTracks(reordered)
                dao.touchPlaylist(playlistId)
            }
        }
    }

    fun openLocalPlaylistDetail(playlistId: String) {
        _playlistDetailState.value = null
        _openLocalPlaylistId.value = playlistId
    }

    fun closeLocalPlaylistDetail() {
        _openLocalPlaylistId.value = null
    }

    // --- Offline Audio Downloads (Phase 2) ---

    data class PendingSdFallbackDownload(
        val tracks: List<Track>,
        val label: String? = null
    )

    private val _pendingSdFallbackDownload = MutableStateFlow<PendingSdFallbackDownload?>(null)
    val pendingSdFallbackDownload: StateFlow<PendingSdFallbackDownload?> = _pendingSdFallbackDownload.asStateFlow()

    fun downloadTrack(track: Track) {
        startDownloadTrack(track, allowInternalFallback = false)
    }

    private fun startDownloadTrack(track: Track, allowInternalFallback: Boolean) {
        if (track.id.isBlank()) return
        if (!container.offlineDownloadManager.isNetworkAllowedForDownload()) {
            _snackbarMessage.value = WIFI_ONLY_BLOCKED_MSG
            return
        }
        when (container.offlineDownloadManager.resolveTargetStorage(allowInternalFallback)) {
            is com.listen.samebeat.data.download.StorageResolutionResult.SdCardUnavailablePromptNeeded -> {
                _pendingSdFallbackDownload.value = PendingSdFallbackDownload(tracks = listOf(track), label = null)
                return
            }
            is com.listen.samebeat.data.download.StorageResolutionResult.Ready -> Unit
        }
        viewModelScope.launch {
            val queued = container.offlineDownloadManager.downloadTracksSkippingCompleted(
                tracks = listOf(track),
                allowInternalFallback = allowInternalFallback
            )
            _snackbarMessage.value = when {
                queued > 0 -> "Downloading ${track.title}..."
                !container.offlineDownloadManager.isNetworkAllowedForDownload() -> WIFI_ONLY_BLOCKED_MSG
                else -> "\"${track.title}\" is already downloaded"
            }
        }
    }

    fun downloadAllTracks(tracks: List<Track>, label: String) {
        startDownloadAllTracks(tracks, label, allowInternalFallback = false)
    }

    private fun startDownloadAllTracks(tracks: List<Track>, label: String, allowInternalFallback: Boolean) {
        val unique = tracks.filter { it.id.isNotBlank() }.distinctBy { it.id }
        if (unique.isEmpty()) return
        if (!container.offlineDownloadManager.isNetworkAllowedForDownload()) {
            _snackbarMessage.value = WIFI_ONLY_BLOCKED_MSG
            return
        }
        when (container.offlineDownloadManager.resolveTargetStorage(allowInternalFallback)) {
            is com.listen.samebeat.data.download.StorageResolutionResult.SdCardUnavailablePromptNeeded -> {
                _pendingSdFallbackDownload.value = PendingSdFallbackDownload(tracks = unique, label = label)
                return
            }
            is com.listen.samebeat.data.download.StorageResolutionResult.Ready -> Unit
        }
        viewModelScope.launch {
            val queued = container.offlineDownloadManager.downloadTracksSkippingCompleted(
                tracks = unique,
                allowInternalFallback = allowInternalFallback
            )
            val skipped = unique.size - queued
            _snackbarMessage.value = when {
                queued == 0 && !container.offlineDownloadManager.isNetworkAllowedForDownload() -> WIFI_ONLY_BLOCKED_MSG
                queued == 0 -> "All ${unique.size} tracks in $label are already downloaded"
                skipped > 0 -> "Downloading $queued tracks from $label ($skipped already offline)"
                else -> "Downloading $queued tracks from $label..."
            }
        }
    }

    fun triggerAutoDownloadsIfEligible() {
        triggerAutoDownloadsIfEligible(force = true)
    }

    fun triggerAutoDownloadsIfEligible(force: Boolean) {
        viewModelScope.launch {
            container.offlineDownloadManager.syncAutoDownloadsIfEligible(
                recentlyPlayed = recentlyPlayed.value,
                likedSongs = likedSongs.value,
                force = force
            )
        }
    }

    fun confirmDownloadToInternalFallback() {
        val pending = _pendingSdFallbackDownload.value ?: return
        _pendingSdFallbackDownload.value = null
        if (pending.label != null) {
            startDownloadAllTracks(pending.tracks, pending.label, allowInternalFallback = true)
        } else {
            pending.tracks.firstOrNull()?.let { startDownloadTrack(it, allowInternalFallback = true) }
        }
    }

    fun dismissSdFallbackDownload() {
        _pendingSdFallbackDownload.value = null
    }

    fun cancelDownload(videoId: String) {
        container.offlineDownloadManager.cancelDownload(videoId)
        _snackbarMessage.value = "Download cancelled"
    }

    fun retryDownload(record: com.listen.samebeat.data.local.DownloadedTrackEntity) {
        if (!container.offlineDownloadManager.isNetworkAllowedForDownload()) {
            _snackbarMessage.value = WIFI_ONLY_BLOCKED_MSG
            return
        }
        val track = com.listen.samebeat.data.model.Track(
            id = record.videoId,
            title = record.title,
            artist = record.artist,
            thumbUrl = record.artworkUrl,
            durationMs = record.durationMs
        )
        when (container.offlineDownloadManager.resolveTargetStorage(allowInternalFallback = false)) {
            is com.listen.samebeat.data.download.StorageResolutionResult.SdCardUnavailablePromptNeeded -> {
                _pendingSdFallbackDownload.value = PendingSdFallbackDownload(tracks = listOf(track), label = null)
                return
            }
            is com.listen.samebeat.data.download.StorageResolutionResult.Ready -> Unit
        }
        val started = container.offlineDownloadManager.retryDownload(record, allowInternalFallback = false)
        _snackbarMessage.value = when {
            started -> "Retrying ${record.title}..."
            !container.offlineDownloadManager.isNetworkAllowedForDownload() -> WIFI_ONLY_BLOCKED_MSG
            else -> "Could not retry ${record.title}"
        }
    }

    fun deleteDownload(videoId: String) {
        container.offlineDownloadManager.deleteDownload(videoId)
        _storageRefreshTick.value += 1
        _snackbarMessage.value = "Removed offline download"
    }

    fun clearAllDownloads() {
        container.offlineDownloadManager.clearAllDownloads()
        _storageRefreshTick.value += 1
        _snackbarMessage.value = "All offline downloads cleared"
    }

    fun setDownloadStorageType(type: com.listen.samebeat.data.model.DownloadStorageType) {
        container.preferencesRepository.update { it.copy(downloadStorageType = type) }
        _storageRefreshTick.value += 1
    }

    fun refreshStorageSummary() {
        _storageRefreshTick.value += 1
    }

    fun isLocalFileReadable(localPath: String): Boolean =
        container.offlineDownloadManager.isLocalFileReadable(localPath)

    private val _hapticFeedbackTick = MutableStateFlow(0L)
    val hapticFeedbackTick: StateFlow<Long> = _hapticFeedbackTick.asStateFlow()

    fun requestSaveTrackToDevice(
        track: Track,
        onReadyToLaunchPicker: (Track, com.listen.samebeat.data.download.DeviceExportHelper.ExportSpec) -> Unit
    ) {
        viewModelScope.launch {
            val spec = container.offlineDownloadManager.prepareExportSpec(track)
            onReadyToLaunchPicker(track, spec)
        }
    }

    fun exportTrackToDeviceUri(track: Track, destinationUri: android.net.Uri) {
        viewModelScope.launch {
            _snackbarMessage.value = "Saving \"${track.title}\" to device…"
            val result = container.offlineDownloadManager.exportTrackToUri(track, destinationUri)
            result.onSuccess {
                _hapticFeedbackTick.value += 1L
                _snackbarMessage.value = com.listen.samebeat.data.download.DeviceExportHelper
                    .formatSavedSnackbarMessage(track)
            }.onFailure { err ->
                if (err is kotlinx.coroutines.CancellationException) throw err
                val reason = err.localizedMessage?.takeIf { it.isNotBlank() } ?: "Couldn't export audio"
                _snackbarMessage.value = "Couldn't save \"${track.title}\": $reason"
            }
        }
    }

    // Chat & Emoji actions
    private fun effectiveChatUser(): UserProfile = userProfile.value.copy(
        username = _claimedUsername.value,
        displayName = _claimedUsername.value.ifBlank { userProfile.value.displayName }
    )

    val chatGifRepository: com.listen.samebeat.data.remote.ChatGifRepository
        get() = container.chatGifRepository

    fun sendChatMessage(
        text: String,
        replyTo: com.listen.samebeat.data.model.ChatMessage? = null,
        sharedTrack: Track? = null
    ) {
        onChatTypingChanged(false)
        container.roomSyncRepository.sendChatMessage(
            text = text,
            user = effectiveChatUser(),
            replyTo = replyTo,
            sharedTrack = sharedTrack,
            onError = { msg -> _snackbarMessage.value = msg }
        )
    }

    fun sendChatGif(
        gif: com.listen.samebeat.data.remote.GifItem,
        replyTo: com.listen.samebeat.data.model.ChatMessage? = null
    ) {
        onChatTypingChanged(false)
        container.roomSyncRepository.sendChatMessage(
            text = com.listen.samebeat.data.model.ChatMediaHelper.fallbackTextFor(
                com.listen.samebeat.data.model.ChatMediaType.GIF,
                gif.title
            ),
            user = effectiveChatUser(),
            replyTo = replyTo,
            mediaType = com.listen.samebeat.data.model.ChatMediaType.GIF,
            mediaUrl = gif.mediaUrl,
            previewUrl = gif.previewUrl,
            mediaWidth = gif.width,
            mediaHeight = gif.height,
            onError = { msg -> _snackbarMessage.value = msg }
        )
    }

    fun sendChatSticker(
        sticker: com.listen.samebeat.data.remote.BuiltInSticker,
        replyTo: com.listen.samebeat.data.model.ChatMessage? = null
    ) {
        onChatTypingChanged(false)
        container.roomSyncRepository.sendChatMessage(
            text = sticker.title,
            user = effectiveChatUser(),
            replyTo = replyTo,
            mediaType = com.listen.samebeat.data.model.ChatMediaType.STICKER,
            mediaUrl = sticker.uri,
            mediaWidth = 256,
            mediaHeight = 256,
            onError = { msg -> _snackbarMessage.value = msg }
        )
    }

    fun sendChatRemoteSticker(
        sticker: com.listen.samebeat.data.remote.ChatMediaItem,
        replyTo: com.listen.samebeat.data.model.ChatMessage? = null
    ) {
        onChatTypingChanged(false)
        container.roomSyncRepository.sendChatMessage(
            text = com.listen.samebeat.data.model.ChatMediaHelper.fallbackTextFor(
                com.listen.samebeat.data.model.ChatMediaType.STICKER,
                sticker.title
            ),
            user = effectiveChatUser(),
            replyTo = replyTo,
            mediaType = com.listen.samebeat.data.model.ChatMediaType.STICKER,
            mediaUrl = sticker.mediaUrl,
            previewUrl = sticker.previewUrl,
            mediaWidth = sticker.width,
            mediaHeight = sticker.height,
            onError = { msg -> _snackbarMessage.value = msg }
        )
    }

    fun sendChatImageUri(
        uri: android.net.Uri,
        replyTo: com.listen.samebeat.data.model.ChatMessage? = null
    ) {
        if (activeRoom.value == null) return
        onChatTypingChanged(false)
        viewModelScope.launch {
            when (val outcome = com.listen.samebeat.data.local.ChatImageCompressor.compressFromUri(container.appContext, uri)) {
                is com.listen.samebeat.data.local.ChatImageCompressor.ImageCompressOutcome.VideoRejected -> {
                    _snackbarMessage.value = com.listen.samebeat.data.local.ChatImageCompressor.VIDEO_REJECTED_MESSAGE
                }
                is com.listen.samebeat.data.local.ChatImageCompressor.ImageCompressOutcome.Error -> {
                    _snackbarMessage.value = outcome.message
                }
                is com.listen.samebeat.data.local.ChatImageCompressor.ImageCompressOutcome.Success -> {
                    val res = outcome.result
                    container.roomSyncRepository.sendChatImage(
                        webpBytes = res.webpBytes,
                        width = res.width,
                        height = res.height,
                        user = effectiveChatUser(),
                        replyTo = replyTo,
                        onError = { msg -> _snackbarMessage.value = msg }
                    )
                }
            }
        }
    }

    fun retryChatMessage(messageId: String) {
        container.roomSyncRepository.retryChatMessage(
            messageId = messageId,
            onError = { msg -> _snackbarMessage.value = msg }
        )
    }

    fun dismissFailedChatMessage(messageId: String) {
        container.roomSyncRepository.dismissFailedChatMessage(messageId)
    }

    fun editChatMessage(messageId: String, newText: String): Boolean {
        return container.roomSyncRepository.editChatMessage(
            messageId = messageId,
            newText = newText,
            requesterUid = userProfile.value.uid,
            onError = { msg -> _snackbarMessage.value = msg }
        )
    }

    fun hideChatMessageForMe(messageId: String) {
        val code = activeRoom.value?.code ?: return
        val uid = userProfile.value.uid
        _hiddenChatMessageIds.value = container.preferencesRepository.hideChatMessageForMe(
            uid = uid,
            roomCode = code,
            messageId = messageId
        )
    }

    fun shareTrackToChat(track: Track) {
        if (activeRoom.value == null) return
        onChatTypingChanged(false)
        val ok = container.roomSyncRepository.sendChatMessage(
            text = "Shared ${track.title}".take(com.listen.samebeat.data.model.ChatValidation.MAX_CHAT_CHARS),
            user = effectiveChatUser(),
            sharedTrack = track,
            onError = { msg -> _snackbarMessage.value = msg }
        )
        if (ok) {
            _snackbarMessage.value = "Shared to room chat"
        }
    }

    fun deleteChatMessage(messageId: String) {
        val deleted = container.roomSyncRepository.deleteChatMessage(
            messageId = messageId,
            requesterUid = userProfile.value.uid,
            onError = { msg -> _snackbarMessage.value = msg }
        )
        if (!deleted) {
            _snackbarMessage.value = "Only the sender can delete this message for everyone"
        }
    }

    fun onChatTypingChanged(isTyping: Boolean) {
        if (activeRoom.value == null) return
        val user = effectiveChatUser()
        typingAutoClearJob?.cancel()
        if (!isTyping) {
            if (isCurrentlyTyping) {
                isCurrentlyTyping = false
                lastTypingWriteMs = 0L
                container.roomSyncRepository.setTypingStatus(user, false)
            }
            return
        }
        val now = System.currentTimeMillis()
        if (!isCurrentlyTyping || now - lastTypingWriteMs >= 1_500L) {
            isCurrentlyTyping = true
            lastTypingWriteMs = now
            container.roomSyncRepository.setTypingStatus(user, true)
        }
        typingAutoClearJob = viewModelScope.launch {
            delay(3_200L)
            if (isCurrentlyTyping) {
                isCurrentlyTyping = false
                lastTypingWriteMs = 0L
                container.roomSyncRepository.setTypingStatus(user, false)
            }
        }
    }

    fun toggleReaction(messageId: String, emoji: String) {
        container.roomSyncRepository.toggleMessageReaction(messageId, emoji, userProfile.value.uid)
        recordRecentEmoji(emoji)
    }

    fun recordRecentEmoji(emoji: String) {
        val clean = emoji.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            container.database.recentEmojiDao().upsert(
                RecentEmojiEntity(emoji = clean, lastUsedMs = System.currentTimeMillis())
            )
        }
    }

    // Discover & Search
    fun onSearchQueryChange(query: String) {
        _searchQuery.value = query
        _searchError.value = null
        searchJob?.cancel()
        if (query.isBlank()) {
            _searchResults.value = emptyList()
            _searchArtists.value = emptyList()
            _searchPinnedArtist.value = null
            _isSearching.value = false
            return
        }
        searchJob = viewModelScope.launch {
            _isSearching.value = true
            delay(320L)
            executeSearch(query)
        }
    }

    fun submitSearchQuery(rawQuery: String) {
        val cleaned = com.listen.samebeat.data.local.SearchHistoryPolicy.cleanQuery(rawQuery)
        if (cleaned.isBlank()) return
        _searchQuery.value = cleaned
        _searchError.value = null
        searchJob?.cancel()
        viewModelScope.launch {
            val dao = container.database.searchHistoryDao()
            dao.upsert(
                com.listen.samebeat.data.local.SearchHistoryEntity(
                    normalizedKey = com.listen.samebeat.data.local.SearchHistoryPolicy.normalizeKey(cleaned),
                    query = cleaned,
                    searchedAtMs = System.currentTimeMillis()
                )
            )
            dao.trimToLimit(com.listen.samebeat.data.local.SearchHistoryPolicy.MAX_ENTRIES)
        }
        searchJob = viewModelScope.launch {
            _isSearching.value = true
            executeSearch(cleaned)
        }
    }

    fun removeSearchHistoryItem(query: String) {
        val key = com.listen.samebeat.data.local.SearchHistoryPolicy.normalizeKey(query)
        if (key.isBlank()) return
        viewModelScope.launch {
            container.database.searchHistoryDao().deleteByKey(key)
        }
    }

    fun clearSearchHistory() {
        viewModelScope.launch {
            container.database.searchHistoryDao().clearAll()
        }
    }

    private suspend fun executeSearch(query: String) {
        val result = container.innerTubeClient.search(query)
        result.onSuccess { searchRes ->
            _searchPinnedArtist.value = searchRes.pinnedTopArtist
            _searchArtists.value = searchRes.artists
            _searchResults.value = searchRes.tracks
            _searchError.value = if (searchRes.pinnedTopArtist == null && searchRes.artists.isEmpty() && searchRes.tracks.isEmpty()) {
                "No songs or artists matched \"$query\"."
            } else {
                null
            }
        }.onFailure { err ->
            _searchPinnedArtist.value = null
            _searchArtists.value = emptyList()
            _searchResults.value = emptyList()
            _searchError.value = err.localizedMessage ?: "Search failed. Check your connection."
        }
        _isSearching.value = false
    }

    /**
     * Independent per-section YouTube Music refresh:
     * Updates each section only when new items arrive so one bad section NEVER wipes
     * already-loaded Liked songs or Listen again items or shows a blocking error banner.
     */
    fun refreshYouTubeMusicLibrary() {
        refreshYouTubeMusicLibraryInternal(alsoLoadHomeFeed = true)
    }

    private fun refreshYouTubeMusicLibraryInternal(alsoLoadHomeFeed: Boolean) {
        if (alsoLoadHomeFeed) {
            loadHomeFeed(params = _homeFeedState.value.selectedMoodParams, isRefresh = false)
            loadMusicNotifications(isRefresh = false, silent = true)
        }
        viewModelScope.launch {
            container.innerTubeClient.fetchSubscribedArtistsPaginated().onSuccess { pageResult ->
                val reconciled = com.listen.samebeat.data.remote.InnerTubePaginationHelper.reconcileFetchedSet(
                    existing = _subscribedArtists.value,
                    fetched = pageResult,
                    keyOf = { it.channelId }
                )
                if (reconciled != _subscribedArtists.value) {
                    _subscribedArtists.value = reconciled
                }
                if (reconciled.isNotEmpty() || (pageResult.isComplete && _subscribedArtists.value.isEmpty())) {
                    container.preferencesRepository.saveCachedSubscribedArtists(reconciled)
                }
            }
        }
        viewModelScope.launch {
            _isSyncingYtm.value = true
            _ytMusicError.value = null
            _ytSectionNotes.value = emptyMap()
            val result = container.innerTubeClient.syncYouTubeMusicLibrary()
            _isSyncingYtm.value = false
            result.onSuccess { catalog ->
                if (catalog.isFromYouTubeMusic) {
                    if (catalog.likedSongs.isNotEmpty()) {
                        container.likedSongsRepository.applyRefreshedLikedSongs(
                            fetched = catalog.likedSongs,
                            isComplete = catalog.likedSyncComplete
                        )
                    }
                    if (catalog.playlists.isNotEmpty()) {
                        val refreshedIds = catalog.playlists.mapTo(HashSet()) {
                            SyncedPlaylistHelper.normalizePlaylistId(it.id)
                        }
                        recentlyCreatedSyncedMirrors.removeAll {
                            SyncedPlaylistHelper.normalizePlaylistId(it.id) in refreshedIds
                        }
                        _playlists.value = SyncedPlaylistHelper.mergeCreatedAndRefreshedPlaylists(
                            current = recentlyCreatedSyncedMirrors.toList(),
                            newlyCreated = null,
                            refreshed = catalog.playlists
                        )
                    }
                    if (catalog.listenAgain.isNotEmpty()) {
                        _listenAgain.value = catalog.listenAgain
                    }
                    _ytSectionNotes.value = catalog.sectionErrors
                    // Only surface a top-level error banner if NOTHING loaded at all
                    val nothingLoaded = likedSongs.value.isEmpty() &&
                        _playlists.value.isEmpty() &&
                        _listenAgain.value.isEmpty()
                    if (nothingLoaded && catalog.sectionErrors.isNotEmpty()) {
                        _ytMusicError.value = catalog.sectionErrors.values.first()
                    }
                }
            }.onFailure { err ->
                // True auth expiration or total network failure
                _ytMusicError.value = err.localizedMessage ?: "Couldn't load synced music library."
                _snackbarMessage.value = _ytMusicError.value
            }
        }
    }

    fun loadHomeFeed(
        params: String? = _homeFeedState.value.selectedMoodParams,
        isRefresh: Boolean = false,
        rollbackParamsOnFailure: String? = _homeFeedState.value.selectedMoodParams
    ) {
        if (ytMusicStatus.value != YtMusicStatus.CONNECTED && container.secureCookieStore.getCredentials() == null) {
            _homeFeedState.value = _homeFeedState.value.copy(isLoading = false, isRefreshing = false)
            return
        }
        homeFeedJob?.cancel()
        val prev = _homeFeedState.value
        _homeFeedState.value = prev.copy(
            selectedMoodParams = params,
            isLoading = !isRefresh && prev.sections.isEmpty(),
            isRefreshing = isRefresh,
            errorMessage = null
        )
        homeFeedJob = viewModelScope.launch {
            val result = container.innerTubeClient.getHomeFeed(params = params)
            result.onSuccess { data ->
                val latest = _homeFeedState.value
                // Preserve existing mood chips if a mood-filtered response returns fewer/empty chips
                val mergedChips = if (params == null && data.moodChips.isNotEmpty()) {
                    data.moodChips
                } else if (latest.moodChips.isNotEmpty()) {
                    latest.moodChips
                } else {
                    data.moodChips
                }
                _homeFeedState.value = latest.copy(
                    moodChips = mergedChips,
                    selectedMoodParams = params,
                    sections = data.sections,
                    isLoading = false,
                    isRefreshing = false,
                    errorMessage = null
                )
            }.onFailure { err ->
                val latest = _homeFeedState.value
                val errMsg = err.localizedMessage?.takeIf { it.isNotBlank() } ?: "Couldn't load music feed"
                val isMoodSwitch = params != rollbackParamsOnFailure
                _homeFeedState.value = latest.copy(
                    selectedMoodParams = rollbackParamsOnFailure,
                    isLoading = false,
                    isRefreshing = false,
                    errorMessage = errMsg
                )
                _snackbarMessage.value = when {
                    isMoodSwitch -> "Couldn't apply filter — $errMsg"
                    isRefresh -> "Couldn't refresh Home feed — $errMsg"
                    else -> errMsg
                }
            }
        }
    }

    fun selectHomeMoodChip(chip: com.listen.samebeat.data.model.HomeMoodChip) {
        val prevAppliedParams = _homeFeedState.value.selectedMoodParams
        val nextParams = if (prevAppliedParams == chip.params) null else chip.params
        loadHomeFeed(
            params = nextParams,
            isRefresh = false,
            rollbackParamsOnFailure = prevAppliedParams
        )
    }

    fun refreshHomeFeed() {
        val currentParams = _homeFeedState.value.selectedMoodParams
        loadHomeFeed(
            params = currentParams,
            isRefresh = true,
            rollbackParamsOnFailure = currentParams
        )
        if (ytMusicStatus.value == YtMusicStatus.CONNECTED) {
            refreshYouTubeMusicLibraryInternal(alsoLoadHomeFeed = false)
        }
    }

    fun onYouTubeMusicCookiesCaptured(cookieHeader: String): Boolean {
        val saved = container.secureCookieStore.saveFromCookieHeader(cookieHeader)
        if (saved) {
            container.preferencesRepository.clearYtmConnectBannerDismissal()
            _ytMusicError.value = null
            _ytSectionNotes.value = emptyMap()
            _snackbarMessage.value = "Music account connected"
            refreshYouTubeMusicLibrary()
        }
        return saved
    }

    fun loadMusicNotifications(isRefresh: Boolean = false, silent: Boolean = false) {
        if (ytMusicStatus.value != YtMusicStatus.CONNECTED && container.secureCookieStore.getCredentials() == null) {
            _notificationsState.value = com.listen.samebeat.ui.components.MusicNotificationsUiState()
            return
        }
        notificationsJob?.cancel()
        val prev = _notificationsState.value
        if (!silent) {
            _notificationsState.value = prev.copy(
                isLoading = true,
                error = null
            )
        }
        notificationsJob = viewModelScope.launch {
            val result = container.innerTubeClient.getNotifications()
            result.onSuccess { items ->
                val ids = items.map { it.id }
                val unread = com.listen.samebeat.data.local.NotificationUnreadPolicy.computeHasUnread(
                    itemIds = ids,
                    lastSeenTopId = lastSeenNotificationTopId
                )
                val newIds = com.listen.samebeat.data.local.NotificationUnreadPolicy.newItemIds(
                    itemIds = ids,
                    lastSeenTopId = lastSeenNotificationTopId
                )
                _notificationsState.value = _notificationsState.value.copy(
                    items = items.map { it.copy(isUnread = it.id in newIds) },
                    isLoading = false,
                    error = null,
                    hasUnread = unread
                )
            }.onFailure { err ->
                if (silent) return@onFailure
                _notificationsState.value = _notificationsState.value.copy(
                    isLoading = false,
                    error = err.localizedMessage?.takeIf { it.isNotBlank() }
                        ?: "Couldn't load notifications"
                )
            }
        }
    }

    fun markNotificationsRead() {
        val current = _notificationsState.value
        val topId = current.items.firstOrNull()?.id?.takeIf { it.isNotBlank() }
        if (topId != null && topId != lastSeenNotificationTopId) {
            lastSeenNotificationTopId = topId
            container.preferencesRepository.setLastSeenNotificationTopId(topId)
        }
        if (current.hasUnread || current.items.any { it.isUnread }) {
            _notificationsState.value = current.copy(
                hasUnread = false,
                items = current.items.map { it.copy(isUnread = false) }
            )
        }
    }

    fun openNotificationItem(item: com.listen.samebeat.data.model.MusicNotificationItem) {
        markNotificationsRead()
        val videoId = item.videoId.trim()
        val browseId = item.browseId.trim()
        when {
            videoId.isNotBlank() -> {
                playTrackNow(
                    Track(
                        id = videoId,
                        title = item.title.ifBlank { "Track" },
                        artist = item.subtitle.ifBlank { "Artist" },
                        thumbUrl = item.thumbUrl.ifBlank {
                            com.listen.samebeat.data.remote.InnerTubeClient.fallbackThumbUrl(videoId)
                        },
                        durationMs = 0L
                    )
                )
            }
            browseId.startsWith("UC") -> {
                openArtistByChannelId(
                    channelId = browseId,
                    artistNameHint = item.title
                )
            }
            browseId.isNotBlank() -> {
                openPlaylistDetail(
                    PlaylistSummary(
                        id = browseId,
                        title = item.title.ifBlank { "Release" },
                        trackCount = 0,
                        thumbUrl = item.thumbUrl
                    )
                )
            }
            else -> {
                _snackbarMessage.value = item.title.ifBlank { "Notification opened" }
            }
        }
    }

    fun disconnectYouTubeMusic() {
        homeFeedJob?.cancel()
        notificationsJob?.cancel()
        lastSeenNotificationTopId = null
        container.preferencesRepository.setLastSeenNotificationTopId(null)
        container.secureCookieStore.clear()
        container.likedSongsRepository.clearAll()
        _playlists.value = emptyList()
        _subscribedArtists.value = emptyList()
        container.preferencesRepository.saveCachedSubscribedArtists(emptyList())
        _homeFeedState.value = HomeFeedUiState()
        _notificationsState.value = com.listen.samebeat.ui.components.MusicNotificationsUiState()
        _ytMusicError.value = null
        _ytSectionNotes.value = emptyMap()
        _snackbarMessage.value = "Music account disconnected"
    }

    // Authentication actions
    fun clearAuthFeedback() {
        _authError.value = null
        _authInfo.value = null
    }

    fun signInWithEmail(email: String, password: String, onSuccess: () -> Unit) {
        viewModelScope.launch {
            _authLoading.value = true
            _authError.value = null
            _authInfo.value = null
            when (val res = container.authRepository.signInWithEmail(email, password)) {
                is AuthResult.Success -> {
                    _snackbarMessage.value = res.message ?: "Signed in"
                    onSuccess()
                }
                is AuthResult.Error -> _authError.value = res.message
            }
            _authLoading.value = false
        }
    }

    fun createAccountWithEmail(email: String, password: String, displayName: String, onSuccess: () -> Unit) {
        viewModelScope.launch {
            _authLoading.value = true
            _authError.value = null
            _authInfo.value = null
            when (val res = container.authRepository.createAccountWithEmail(email, password, displayName)) {
                is AuthResult.Success -> {
                    _snackbarMessage.value = res.message ?: "Account created"
                    onSuccess()
                }
                is AuthResult.Error -> _authError.value = res.message
            }
            _authLoading.value = false
        }
    }

    fun sendPasswordReset(email: String) {
        viewModelScope.launch {
            _authLoading.value = true
            _authError.value = null
            _authInfo.value = null
            when (val res = container.authRepository.sendPasswordReset(email)) {
                is AuthResult.Success -> _authInfo.value = res.message
                is AuthResult.Error -> _authError.value = res.message
            }
            _authLoading.value = false
        }
    }

    fun signInWithGoogleIdToken(idToken: String, onSuccess: () -> Unit) {
        viewModelScope.launch {
            _authLoading.value = true
            _authError.value = null
            when (val res = container.authRepository.signInWithGoogleIdToken(idToken)) {
                is AuthResult.Success -> {
                    _snackbarMessage.value = res.message ?: "Signed in with Google"
                    onSuccess()
                }
                is AuthResult.Error -> _authError.value = res.message
            }
            _authLoading.value = false
        }
    }

    fun signOut() {
        container.authRepository.signOut()
        _claimedUsername.value = ""
        _snackbarMessage.value = "Signed out — switched to Guest mode"
    }

    fun clearSnackbar() {
        _snackbarMessage.value = null
    }

    fun showMessage(msg: String) {
        _snackbarMessage.value = msg
    }

    fun startForceUpdateDownload() {
        val config = mandatoryRelease.value ?: return
        container.appUpdateManager.startUpdateDownload(config)
    }

    fun relaunchUpdateInstaller() {
        container.appUpdateManager.relaunchInstallerIfReady()
    }

    class Factory(private val container: SameBeatContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SameBeatViewModel(container) as T
        }
    }

    companion object {
        private const val WIFI_ONLY_BLOCKED_MSG =
            "Wi-Fi only is on — connect to Wi-Fi or turn it off in Settings → Downloads & Storage."
    }
}

/**
 * Pure per-track optimistic like state & refresh reconciler (unit-tested independently).
 */
object LikedSongsReconciler {
    fun applyTrackLikeState(
        currentList: List<Track>,
        track: Track,
        liked: Boolean
    ): List<Track> = if (liked) {
        listOf(track) + currentList.filterNot { it.id == track.id }
    } else {
        currentList.filterNot { it.id == track.id }
    }

    fun mergeRefreshWithInFlight(
        refreshedList: List<Track>,
        inFlightDesired: Map<String, Pair<Track, Boolean>>
    ): List<Track> {
        if (inFlightDesired.isEmpty()) return refreshedList
        var result = refreshedList
        inFlightDesired.forEach { (_, pair) ->
            result = applyTrackLikeState(result, pair.first, pair.second)
        }
        return result
    }
}

/**
 * Pure helper for synced YouTube Music playlist creation, videoId validation,
 * auth-expired detection, and local-mirror reconciliation without duplicates.
 */
object SyncedPlaylistHelper {
    private val YOUTUBE_VIDEO_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")

    fun isValidYouTubeVideoId(rawId: String?): Boolean {
        val clean = rawId?.trim().orEmpty()
        if (clean.isEmpty()) return false
        if (clean.contains("://") || clean.contains("/") || clean.startsWith("local_", ignoreCase = true)) {
            return false
        }
        return YOUTUBE_VIDEO_ID_REGEX.matches(clean)
    }

    fun normalizePlaylistId(rawId: String): String {
        val trimmed = rawId.trim()
        return if (trimmed.startsWith("VL") && trimmed.length > 2) {
            trimmed.removePrefix("VL")
        } else {
            trimmed
        }
    }

    fun isAuthExpiredError(err: Throwable?): Boolean {
        if (err == null) return false
        if (err is com.listen.samebeat.data.remote.InnerTubeClient.AuthExpiredException) return true
        val msg = err.message.orEmpty().lowercase()
        return msg.contains("expired") ||
            msg.contains("connect youtube music") ||
            msg.contains("401") ||
            msg.contains("sign in")
    }

    fun mergeCreatedAndRefreshedPlaylists(
        current: List<PlaylistSummary>,
        newlyCreated: PlaylistSummary?,
        refreshed: List<PlaylistSummary>?
    ): List<PlaylistSummary> {
        val result = mutableListOf<PlaylistSummary>()
        val seenIds = HashSet<String>()

        fun addUnique(item: PlaylistSummary) {
            val key = normalizePlaylistId(item.id)
            if (key.isNotBlank() && seenIds.add(key)) {
                result.add(item)
            }
        }

        if (newlyCreated != null) {
            addUnique(newlyCreated)
        }
        if (refreshed != null) {
            val refreshedKeys = refreshed.mapTo(HashSet()) { normalizePlaylistId(it.id) }
            current.forEach { mirror ->
                if (normalizePlaylistId(mirror.id) !in refreshedKeys) {
                    addUnique(mirror)
                }
            }
            refreshed.forEach(::addUnique)
        } else {
            current.forEach(::addUnique)
        }
        return result
    }
}
