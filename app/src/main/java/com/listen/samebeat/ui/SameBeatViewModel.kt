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
import com.listen.samebeat.data.model.RecentRoomItem
import com.listen.samebeat.data.model.RoomState
import com.listen.samebeat.data.model.Track
import com.listen.samebeat.data.model.UserPreferences
import com.listen.samebeat.data.model.UserProfile
import com.listen.samebeat.data.model.YtMusicStatus
import com.listen.samebeat.data.remote.AlreadyInRoomException
import com.listen.samebeat.data.remote.AuthResult
import com.listen.samebeat.data.remote.InvalidRoomPasswordException
import com.listen.samebeat.data.remote.PasswordRequiredException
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

    private val _likedSongs = MutableStateFlow<List<Track>>(emptyList())
    val likedSongs: StateFlow<List<Track>> = _likedSongs.asStateFlow()

    private val _playlists = MutableStateFlow<List<PlaylistSummary>>(emptyList())
    val playlists: StateFlow<List<PlaylistSummary>> = _playlists.asStateFlow()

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

    private val _playlistDetailState = MutableStateFlow<PlaylistDetailState?>(null)
    val playlistDetailState: StateFlow<PlaylistDetailState?> = _playlistDetailState.asStateFlow()

    private val roomActivityQueue = com.listen.samebeat.data.remote.RoomActivityEventQueue()
    val currentRoomActivityBanner: StateFlow<com.listen.samebeat.data.model.RoomActivityEvent?> =
        roomActivityQueue.currentEvent

    val sleepTimerState: StateFlow<com.listen.samebeat.playback.SleepTimerState> =
        container.sleepTimerManager.state

    private var searchJob: Job? = null
    private var lyricsJob: Job? = null
    private var playlistDetailJob: Job? = null
    private var bannerAdvanceJob: Job? = null
    private var initialUsernamePromptChecked = false

    init {
        observeCachedLibrary()
        observeUserActiveRoomAndUsername()
        observeRoomActivityEvents()
        observeTrackChangesForLyrics()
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
        viewModelScope.launch {
            container.sleepTimerManager.endedEvents.collect { msg ->
                _snackbarMessage.value = msg
            }
        }
    }

    private fun observeTrackChangesForLyrics() {
        viewModelScope.launch {
            activeRoom
                .map { it?.currentTrack?.id }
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
        val track = activeRoom.value?.currentTrack ?: return
        val videoId = track.id.trim()
        if (videoId.isBlank()) return

        val activeProvider = provider ?: when (val current = _lyricsState.value) {
            is LyricsUiState.Found -> current.lyrics.preferredProvider
            is LyricsUiState.Loading -> current.provider
            is LyricsUiState.NotFound -> current.provider
            LyricsUiState.Idle -> com.listen.samebeat.data.lyrics.LyricsProvider.AUTO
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
            val result = runCatching {
                container.lyricsRepository.getLyricsResult(
                    track = track,
                    knownDurationMs = durationMs.value,
                    requestedProvider = provider,
                    forceRefresh = forceRefresh
                )
            }.getOrNull()

            // Guard against track having changed while fetching
            if (activeRoom.value?.currentTrack?.id?.trim() != videoId) return@launch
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
        }
    }

    fun selectLyricsProvider(provider: com.listen.samebeat.data.lyrics.LyricsProvider) {
        loadLyricsForCurrentTrack(forceRefresh = true, provider = provider)
    }

    fun restoreManualLyrics() {
        val track = activeRoom.value?.currentTrack ?: return
        val videoId = track.id.trim()
        if (videoId.isBlank()) return
        lyricsJob?.cancel()
        lyricsJob = viewModelScope.launch {
            val saved = container.lyricsRepository.restoreSavedLyrics(videoId)
            if (activeRoom.value?.currentTrack?.id?.trim() != videoId) return@launch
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
            if (activeRoom.value?.currentTrack?.id?.trim() != saved.videoId) return@launch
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
        val track = activeRoom.value?.currentTrack ?: return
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
            container.database.likedSongDao().observeAll().collect { cached ->
                if (cached.isNotEmpty() && _likedSongs.value.isEmpty()) {
                    _likedSongs.value = cached.map { it.toTrack() }
                }
            }
        }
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
                val result = container.roomSyncRepository.createRoom(
                    title = title,
                    user = effectiveUser,
                    hostSettings = defaults,
                    roomPassword = roomPassword
                )
                result.onSuccess {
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

    fun leaveRoom() {
        container.playbackController.stopAndLeaveRoom(userProfile.value.uid)
        _snackbarMessage.value = "Left room"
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
                container.playbackController.stopAndLeaveRoom(userProfile.value.uid)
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

    // Playback & Queue actions
    fun togglePlayPause() = container.playbackController.togglePlayPause()
    fun seekTo(ms: Long) = container.playbackController.seekTo(ms)
    fun skipNext() = container.playbackController.skipNext()
    fun skipPrevious() = container.playbackController.skipPrevious()
    fun toggleAutoplay() = container.roomSyncRepository.toggleAutoplay()
    fun cycleRepeatMode() = container.roomSyncRepository.cycleRepeatMode()
    fun shuffleQueue() = container.roomSyncRepository.shuffleQueue()
    fun clearQueue() {
        val currentQueue = activeRoom.value?.queue?.toList().orEmpty()
        if (currentQueue.isEmpty()) return
        queueUndoBuffer.record(currentQueue, "Queue cleared")
        container.roomSyncRepository.clearQueue()
        _undoSnackbarEvent.value = UndoSnackbarEvent(
            message = "Queue cleared",
            actionLabel = "Undo",
            timeoutMs = 5_000L
        )
    }

    fun toggleTrackLike(trackId: String) = container.roomSyncRepository.toggleTrackLike(trackId)
    fun moveTrackInQueue(fromIndex: Int, toIndex: Int) = container.roomSyncRepository.moveTrackInQueue(fromIndex, toIndex)

    fun setSleepTimerMinutes(minutes: Int) {
        container.sleepTimerManager.setDurationMinutes(minutes)
        if (isActuallyPlaying.value) {
            container.playbackController.ensurePlaybackServiceStarted()
        }
        _snackbarMessage.value = "Sleep timer set for $minutes min"
    }

    fun setSleepTimerEndOfTrack() {
        container.sleepTimerManager.setEndOfCurrentTrack()
        _snackbarMessage.value = "Sleep timer set for end of current track"
    }

    fun cancelSleepTimer() {
        container.sleepTimerManager.cancel()
        _snackbarMessage.value = "Sleep timer turned off"
    }

    fun playTrackNow(track: Track) {
        container.playbackController.clearLocalSleepPause()
        val addedBy = _claimedUsername.value.ifBlank { userProfile.value.displayName }
        container.roomSyncRepository.playTrackNow(track.copy(addedBy = addedBy))
        _snackbarMessage.value = "Loading ${track.title}..."
    }

    fun addTrackToQueue(track: Track, playNext: Boolean = false) {
        val addedBy = _claimedUsername.value.ifBlank { userProfile.value.displayName }
        container.roomSyncRepository.addTrackToQueue(
            track = track.copy(addedBy = addedBy),
            playNext = playNext
        )
        _snackbarMessage.value = if (playNext) "Playing ${track.title} next" else "Added ${track.title} to queue"
    }

    fun removeTrackFromQueue(trackId: String) {
        val currentQueue = activeRoom.value?.queue?.toList().orEmpty()
        if (currentQueue.none { it.id == trackId }) return
        queueUndoBuffer.record(currentQueue, "Track removed")
        container.roomSyncRepository.removeTrackFromQueue(trackId)
        _undoSnackbarEvent.value = UndoSnackbarEvent(
            message = "Track removed",
            actionLabel = "Undo",
            timeoutMs = 5_000L
        )
    }

    fun undoLastQueueChange() {
        val previousQueue = queueUndoBuffer.consumeIfValid() ?: return
        container.roomSyncRepository.restoreQueue(previousQueue)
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

    fun playAllTracks(tracks: List<Track>, playlistTitle: String, shuffle: Boolean = false) {
        if (tracks.isEmpty()) {
            _snackbarMessage.value = "No playable songs found in $playlistTitle"
            return
        }
        val addedBy = _claimedUsername.value.ifBlank { userProfile.value.displayName }
        val ordered = if (shuffle) tracks.shuffled() else tracks
        val batch = ordered.take(50)
        container.roomSyncRepository.playTrackNow(batch.first().copy(addedBy = addedBy))
        batch.drop(1).forEach { track ->
            container.roomSyncRepository.addTrackToQueue(
                track = track.copy(addedBy = addedBy),
                playNext = false
            )
        }
        _snackbarMessage.value = if (shuffle) {
            "Shuffling ${batch.size} songs from $playlistTitle"
        } else {
            "Playing ${batch.size} songs from $playlistTitle"
        }
    }

    fun queueAllTracks(tracks: List<Track>, playlistTitle: String) {
        if (tracks.isEmpty()) {
            _snackbarMessage.value = "No playable songs found in $playlistTitle"
            return
        }
        val addedBy = _claimedUsername.value.ifBlank { userProfile.value.displayName }
        val batch = tracks.take(50)
        batch.forEach { track ->
            container.roomSyncRepository.addTrackToQueue(
                track = track.copy(addedBy = addedBy),
                playNext = false
            )
        }
        _snackbarMessage.value = "Queued ${batch.size} songs from $playlistTitle"
    }

    // Chat & Emoji actions
    fun sendChatMessage(text: String) {
        val effectiveUser = userProfile.value.copy(
            username = _claimedUsername.value,
            displayName = _claimedUsername.value.ifBlank { userProfile.value.displayName }
        )
        container.roomSyncRepository.sendChatMessage(text, effectiveUser)
    }

    fun toggleReaction(messageId: String, emoji: String) {
        container.roomSyncRepository.toggleMessageReaction(messageId, emoji, userProfile.value.uid)
        recordRecentEmoji(emoji)
    }

    fun recordRecentEmoji(emoji: String) {
        viewModelScope.launch {
            container.database.recentEmojiDao().upsert(
                RecentEmojiEntity(emoji = emoji, lastUsedMs = System.currentTimeMillis())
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
        val result = container.innerTubeClient.searchSongs(query)
        result.onSuccess { list ->
            _searchResults.value = list
            _searchError.value = if (list.isEmpty()) "No songs matched \"$query\"." else null
        }.onFailure { err ->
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
        viewModelScope.launch {
            _isSyncingYtm.value = true
            _ytMusicError.value = null
            _ytSectionNotes.value = emptyMap()
            val result = container.innerTubeClient.syncYouTubeMusicLibrary()
            _isSyncingYtm.value = false
            result.onSuccess { catalog ->
                if (catalog.isFromYouTubeMusic) {
                    if (catalog.likedSongs.isNotEmpty()) {
                        _likedSongs.value = catalog.likedSongs
                    }
                    if (catalog.playlists.isNotEmpty()) {
                        _playlists.value = catalog.playlists
                    }
                    if (catalog.listenAgain.isNotEmpty()) {
                        _listenAgain.value = catalog.listenAgain
                    }
                    _ytSectionNotes.value = catalog.sectionErrors
                    // Only surface a top-level error banner if NOTHING loaded at all
                    val nothingLoaded = _likedSongs.value.isEmpty() &&
                        _playlists.value.isEmpty() &&
                        _listenAgain.value.isEmpty()
                    if (nothingLoaded && catalog.sectionErrors.isNotEmpty()) {
                        _ytMusicError.value = catalog.sectionErrors.values.first()
                    }
                }
            }.onFailure { err ->
                // True auth expiration or total network failure
                _ytMusicError.value = err.localizedMessage ?: "Couldn't load YouTube Music library."
                _snackbarMessage.value = _ytMusicError.value
            }
        }
    }

    fun onYouTubeMusicCookiesCaptured(cookieHeader: String): Boolean {
        val saved = container.secureCookieStore.saveFromCookieHeader(cookieHeader)
        if (saved) {
            _ytMusicError.value = null
            _ytSectionNotes.value = emptyMap()
            _snackbarMessage.value = "YouTube Music: Connected"
            refreshYouTubeMusicLibrary()
        }
        return saved
    }

    fun disconnectYouTubeMusic() {
        container.secureCookieStore.clear()
        _likedSongs.value = emptyList()
        _playlists.value = emptyList()
        _ytMusicError.value = null
        _ytSectionNotes.value = emptyMap()
        viewModelScope.launch {
            runCatching { container.database.likedSongDao().clearAll() }
        }
        _snackbarMessage.value = "YouTube Music disconnected"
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
}
