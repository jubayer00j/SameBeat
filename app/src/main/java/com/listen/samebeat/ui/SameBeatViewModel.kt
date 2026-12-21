package com.listen.samebeat.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.listen.samebeat.SameBeatContainer
import com.listen.samebeat.data.local.RecentEmojiEntity
import com.listen.samebeat.data.local.toRecentRoomItem
import com.listen.samebeat.data.local.toTrack
import com.listen.samebeat.data.model.HostSettings
import com.listen.samebeat.data.model.PlaybackMode
import com.listen.samebeat.data.model.PlaylistSummary
import com.listen.samebeat.data.model.RecentRoomItem
import com.listen.samebeat.data.model.RoomState
import com.listen.samebeat.data.model.Track
import com.listen.samebeat.data.model.UserPreferences
import com.listen.samebeat.data.model.UserProfile
import com.listen.samebeat.data.model.YtMusicStatus
import com.listen.samebeat.data.remote.AlreadyInRoomException
import com.listen.samebeat.data.remote.AuthResult
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SameBeatViewModel(private val container: SameBeatContainer) : ViewModel() {

    val userProfile: StateFlow<UserProfile> = container.authRepository.currentUser
    val preferences: StateFlow<UserPreferences> = container.preferencesRepository.preferences
    val ytMusicStatus: StateFlow<YtMusicStatus> = container.secureCookieStore.status
    val activeRoom: StateFlow<RoomState?> = container.roomSyncRepository.activeRoom
    val userActiveRoomCode: StateFlow<String?> = container.roomSyncRepository.userActiveRoomCode
    val serverTimeOffsetMs: StateFlow<Long> = container.roomSyncRepository.serverTimeOffsetMs
    val playbackMode: StateFlow<PlaybackMode> = container.playbackController.playbackMode
    val positionMs: StateFlow<Long> = container.playbackController.positionMs
    val durationMs: StateFlow<Long> = container.playbackController.durationMs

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

    private val _isSyncingYtm = MutableStateFlow(false)
    val isSyncingYtm: StateFlow<Boolean> = _isSyncingYtm.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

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

    private val _authError = MutableStateFlow<String?>(null)
    val authError: StateFlow<String?> = _authError.asStateFlow()

    private val _authInfo = MutableStateFlow<String?>(null)
    val authInfo: StateFlow<String?> = _authInfo.asStateFlow()

    private val _authLoading = MutableStateFlow(false)
    val authLoading: StateFlow<Boolean> = _authLoading.asStateFlow()

    private var searchJob: Job? = null

    init {
        observeCachedLibrary()
        observeUserActiveRoomPointer()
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
    }

    private fun observeUserActiveRoomPointer() {
        viewModelScope.launch {
            userProfile.collect { profile ->
                if (profile.uid.isNotBlank()) {
                    container.roomSyncRepository.observeUserActiveRoom(profile.uid)
                }
            }
        }
    }

    private fun observeCachedLibrary() {
        viewModelScope.launch {
            container.database.likedSongDao().observeAll().collect { cached ->
                if (ytMusicStatus.value == YtMusicStatus.CONNECTED || cached.isNotEmpty()) {
                    _likedSongs.value = cached.map { it.toTrack() }
                }
            }
        }
        viewModelScope.launch {
            container.database.listenAgainDao().observeAll().collect { cached ->
                _listenAgain.value = cached.map { it.toTrack() }
            }
        }
    }

    fun calculateRoomElapsedSec(room: RoomState): Long =
        container.roomSyncRepository.calculateRoomElapsedSec(room)

    fun startNewRoom(roomTitle: String = "", onOpened: () -> Unit) {
        val currentCode = activeRoom.value?.code ?: userActiveRoomCode.value
        if (!currentCode.isNullOrBlank()) {
            _snackbarMessage.value = "You're already in room $currentCode. Leave it first to start a new room."
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val user = container.authRepository.ensureSignedInForRoom()
                val defaults = container.preferencesRepository.getDefaultHostSettings()
                val title = roomTitle.ifBlank { "${user.displayName}'s Room" }
                val result = container.roomSyncRepository.createRoom(
                    title = title,
                    user = user,
                    hostSettings = defaults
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

    fun joinRoomByCode(code: String, onJoined: () -> Unit) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val user = container.authRepository.ensureSignedInForRoom()
                val preferRemote = preferences.value.remoteMode
                val result = container.roomSyncRepository.joinRoom(code, user, preferRemote)
                result.onSuccess {
                    onJoined()
                }.onFailure { err ->
                    _snackbarMessage.value = err.localizedMessage ?: "Couldn't join room."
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

    fun deleteRecentRoom(code: String) {
        viewModelScope.launch {
            container.database.recentRoomDao().deleteByCode(code)
        }
    }

    fun saveRoomDefaults(settings: HostSettings) {
        container.preferencesRepository.saveRoomDefaults(settings)
        if (activeRoom.value != null) {
            container.roomSyncRepository.updateHostSettings(settings)
        }
        _snackbarMessage.value = "Room defaults saved"
    }

    fun updatePreferences(transform: (UserPreferences) -> UserPreferences) {
        container.preferencesRepository.update(transform)
    }

    fun updateDisplayName(name: String) {
        viewModelScope.launch {
            container.authRepository.updateDisplayName(name)
            _snackbarMessage.value = "Display name updated"
        }
    }

    // Playback & Queue actions
    fun togglePlayPause() = container.playbackController.togglePlayPause()
    fun seekTo(ms: Long) = container.playbackController.seekTo(ms)
    fun skipNext() = container.playbackController.skipNext()
    fun skipPrevious() = container.playbackController.skipPrevious()
    fun selectPlaybackMode(mode: PlaybackMode) = container.playbackController.switchPlaybackMode(mode)
    fun switchToAudioOnlyFromOverlay() = container.playbackController.switchToAudioOnlyFromOverlay()
    fun toggleAutoplay() = container.roomSyncRepository.toggleAutoplay()
    fun cycleRepeatMode() = container.roomSyncRepository.cycleRepeatMode()
    fun shuffleQueue() = container.roomSyncRepository.shuffleQueue()
    fun clearQueue() = container.roomSyncRepository.clearQueue()
    fun toggleTrackLike(trackId: String) = container.roomSyncRepository.toggleTrackLike(trackId)
    fun moveTrackInQueue(fromIndex: Int, toIndex: Int) = container.roomSyncRepository.moveTrackInQueue(fromIndex, toIndex)

    fun playTrackNow(track: Track) {
        container.roomSyncRepository.playTrackNow(track.copy(addedBy = userProfile.value.displayName))
        _snackbarMessage.value = "Now playing ${track.title}"
    }

    fun addTrackToQueue(track: Track, playNext: Boolean = false) {
        container.roomSyncRepository.addTrackToQueue(
            track = track.copy(addedBy = userProfile.value.displayName),
            playNext = playNext
        )
        _snackbarMessage.value = if (playNext) "Playing ${track.title} next" else "Added ${track.title} to queue"
    }

    fun removeTrackFromQueue(trackId: String) = container.roomSyncRepository.removeTrackFromQueue(trackId)

    fun playPlaylist(playlist: PlaylistSummary) {
        viewModelScope.launch {
            _isSyncingYtm.value = true
            val result = container.innerTubeClient.fetchPlaylistTracks(playlist.id)
            _isSyncingYtm.value = false
            result.onSuccess { tracks ->
                if (tracks.isEmpty()) {
                    _snackbarMessage.value = "No playable songs found in ${playlist.title}"
                } else {
                    playTrackNow(tracks.first())
                    tracks.drop(1).take(15).forEach { addTrackToQueue(it, false) }
                    _snackbarMessage.value = "Queued ${tracks.size.coerceAtMost(16)} tracks from ${playlist.title}"
                }
            }.onFailure { err ->
                _ytMusicError.value = err.localizedMessage
                _snackbarMessage.value = err.localizedMessage ?: "Couldn't load playlist"
            }
        }
    }

    // Chat & Emoji actions
    fun sendChatMessage(text: String) {
        container.roomSyncRepository.sendChatMessage(text, userProfile.value)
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
    }

    fun refreshYouTubeMusicLibrary() {
        viewModelScope.launch {
            _isSyncingYtm.value = true
            _ytMusicError.value = null
            val result = container.innerTubeClient.syncYouTubeMusicLibrary()
            _isSyncingYtm.value = false
            result.onSuccess { catalog ->
                if (catalog.isFromYouTubeMusic) {
                    _likedSongs.value = catalog.likedSongs
                    _playlists.value = catalog.playlists
                    if (catalog.listenAgain.isNotEmpty()) {
                        _listenAgain.value = catalog.listenAgain
                    }
                    if (catalog.likedSongs.isEmpty() && catalog.playlists.isEmpty() && catalog.listenAgain.isEmpty()) {
                        _ytMusicError.value = "Connected, but no library items were returned. Try Reconnect if your session changed."
                    }
                }
            }.onFailure { err ->
                _ytMusicError.value = err.localizedMessage ?: "Couldn't load YouTube Music library."
                _snackbarMessage.value = _ytMusicError.value
            }
        }
    }

    fun onYouTubeMusicCookiesCaptured(cookieHeader: String): Boolean {
        val saved = container.secureCookieStore.saveFromCookieHeader(cookieHeader)
        if (saved) {
            _ytMusicError.value = null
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
        _snackbarMessage.value = "Signed out — switched to Guest mode"
    }

    fun clearSnackbar() {
        _snackbarMessage.value = null
    }

    fun showMessage(msg: String) {
        _snackbarMessage.value = msg
    }

    class Factory(private val container: SameBeatContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SameBeatViewModel(container) as T
        }
    }
}
