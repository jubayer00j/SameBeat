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
import com.listen.samebeat.data.remote.AuthResult
import com.listen.samebeat.data.remote.SampleCatalog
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

    private val _likedSongs = MutableStateFlow(SampleCatalog.likedSongs)
    val likedSongs: StateFlow<List<Track>> = _likedSongs.asStateFlow()

    private val _playlists = MutableStateFlow(SampleCatalog.playlists)
    val playlists: StateFlow<List<PlaylistSummary>> = _playlists.asStateFlow()

    private val _listenAgain = MutableStateFlow(SampleCatalog.listenAgain)
    val listenAgain: StateFlow<List<Track>> = _listenAgain.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _searchResults = MutableStateFlow<List<Track>>(emptyList())
    val searchResults: StateFlow<List<Track>> = _searchResults.asStateFlow()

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

    private fun observeCachedLibrary() {
        viewModelScope.launch {
            container.database.likedSongDao().observeAll().collect { cached ->
                if (cached.isNotEmpty()) {
                    _likedSongs.value = cached.map { it.toTrack() }
                }
            }
        }
        viewModelScope.launch {
            container.database.listenAgainDao().observeAll().collect { cached ->
                if (cached.isNotEmpty()) {
                    _listenAgain.value = cached.map { it.toTrack() }
                }
            }
        }
    }

    fun startNewRoom(roomTitle: String = "Late Night Grooves", onOpened: () -> Unit) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val user = container.authRepository.ensureSignedInForRoom()
                val defaults = container.preferencesRepository.getDefaultHostSettings()
                val seedTrack = _likedSongs.value.firstOrNull() ?: SampleCatalog.likedSongs.first()
                val seedQueue = _likedSongs.value.drop(1).take(3)
                container.roomSyncRepository.createRoom(
                    title = roomTitle,
                    user = user,
                    hostSettings = defaults,
                    initialTrack = seedTrack,
                    initialQueue = seedQueue
                )
                container.playbackController.ensurePlaybackServiceStarted()
                onOpened()
            } catch (e: Exception) {
                _snackbarMessage.value = e.localizedMessage ?: "Unable to start room."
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
                    container.playbackController.ensurePlaybackServiceStarted()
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
        container.playbackController.stopAndLeaveRoom()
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
        searchJob?.cancel()
        if (query.isBlank()) {
            _searchResults.value = emptyList()
            _isSearching.value = false
            return
        }
        searchJob = viewModelScope.launch {
            _isSearching.value = true
            delay(320L)
            _searchResults.value = container.innerTubeClient.searchSongs(query)
            _isSearching.value = false
        }
    }

    fun refreshYouTubeMusicLibrary() {
        viewModelScope.launch {
            val result = container.innerTubeClient.syncYouTubeMusicLibrary()
            result.onSuccess { catalog ->
                _likedSongs.value = catalog.likedSongs
                _playlists.value = catalog.playlists
                _listenAgain.value = catalog.listenAgain
                if (catalog.isFromYouTubeMusic) {
                    _snackbarMessage.value = "Synced your YouTube Music library"
                }
            }.onFailure { err ->
                if (ytMusicStatus.value == YtMusicStatus.EXPIRED) {
                    _snackbarMessage.value = "YouTube Music session expired — tap Reconnect in Settings"
                } else {
                    _snackbarMessage.value = err.localizedMessage ?: "Couldn't refresh YouTube Music"
                }
            }
        }
    }

    fun onYouTubeMusicCookiesCaptured(cookieHeader: String): Boolean {
        val saved = container.secureCookieStore.saveFromCookieHeader(cookieHeader)
        if (saved) {
            _snackbarMessage.value = "YouTube Music: Connected"
            refreshYouTubeMusicLibrary()
        }
        return saved
    }

    fun disconnectYouTubeMusic() {
        container.secureCookieStore.clear()
        _likedSongs.value = SampleCatalog.likedSongs
        _playlists.value = SampleCatalog.playlists
        _listenAgain.value = SampleCatalog.listenAgain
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
