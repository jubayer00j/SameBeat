package com.listen.samebeat.playback

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import coil.ImageLoader
import com.listen.samebeat.data.local.ListenAgainDao
import com.listen.samebeat.data.local.ListenAgainEntity
import com.listen.samebeat.data.local.PreferencesRepository
import com.listen.samebeat.data.model.PlaybackMode
import com.listen.samebeat.data.model.RepeatMode
import com.listen.samebeat.data.model.RoomState
import com.listen.samebeat.data.model.Track
import com.listen.samebeat.data.remote.RoomSyncRepository
import com.listen.samebeat.data.stream.StreamClientId
import com.listen.samebeat.data.stream.StreamExtractor
import com.listen.samebeat.data.stream.StreamSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Single source of truth connecting the UI to the one [ExoPlayer] owned by [SameBeatPlaybackService].
 *
 * Guarantees:
 *  - Scrubber position (`positionMs`) is driven STRICTLY by `player.currentPosition` whenever
 *    local playback is active (`!remoteMode`) — NEVER fabricated from Firebase `serverUpdatedAt`
 *    while ExoPlayer is IDLE, BUFFERING, or paused.
 *  - `isActuallyPlaying` reflects real `player.isPlaying` and `isBuffering` reflects stream
 *    resolution or `Player.STATE_BUFFERING` so the UI shows a real buffering spinner.
 *  - Drift auto-resync ONLY runs when `player.playbackState == STATE_READY && player.isPlaying`,
 *    with >1 room members and a 4s cooldown so buffering can NEVER enter a seek-flush loop.
 *  - Explicitly enforces `player.volume = if (remoteMode) 0f else 1f` and detects silent
 *    unsupported-codec tracks (`audioTrackSelected == false`) for instant fallback recovery.
 */
class PlaybackController(
    private val context: Context,
    private val roomSyncRepository: RoomSyncRepository,
    private val preferencesRepository: PreferencesRepository,
    private val streamExtractor: StreamExtractor,
    private val listenAgainDao: ListenAgainDao,
    imageLoader: ImageLoader
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var service: SameBeatPlaybackService? = null
    private var exoPlayer: ExoPlayer? = null
    private var loadedTrackId: String? = null
    private var loadedStreamMode: PlaybackMode? = null
    private var cachedSource: StreamSource? = null
    private var retryCountForCurrentTrack: Int = 0
    private val failedClientsForCurrentTrack = mutableSetOf<StreamClientId>()

    private var isResolvingStream: Boolean = false
    private var lastSeekOrLoadWallMs: Long = 0L
    private var lastAudioTrackSelected: Boolean = false
    private var lastSelectedAudioMime: String? = null
    private var lastPlaybackErrorMsg: String? = null

    private var driftJob: Job? = null
    private var resolveJob: Job? = null
    private var isAppInForeground: Boolean = true

    private val _playbackMode = MutableStateFlow(PlaybackMode.AUDIO_ONLY)
    val playbackMode: StateFlow<PlaybackMode> = _playbackMode.asStateFlow()

    private val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()

    private val _durationMs = MutableStateFlow(0L)
    val durationMs: StateFlow<Long> = _durationMs.asStateFlow()

    private val _isActuallyPlaying = MutableStateFlow(false)
    val isActuallyPlaying: StateFlow<Boolean> = _isActuallyPlaying.asStateFlow()

    private val _isBuffering = MutableStateFlow(false)
    val isBuffering: StateFlow<Boolean> = _isBuffering.asStateFlow()

    private val _isOverlayVisible = MutableStateFlow(false)
    val isOverlayVisible: StateFlow<Boolean> = _isOverlayVisible.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private val _diagnostics = MutableStateFlow(PlaybackDiagnostics())
    val diagnostics: StateFlow<PlaybackDiagnostics> = _diagnostics.asStateFlow()

    val overlayManager = FloatingVideoOverlayManager(
        context = context,
        imageLoader = imageLoader,
        onPlayPause = { togglePlayPause() },
        onNext = { skipNext() },
        onSwitchToAudioOnly = { switchToAudioOnlyFromOverlay() },
        onCloseOverlay = { dismissOverlayOnly() }
    )

    init {
        observeRoomState()
        observePreferences()
        startPositionAndDriftLoop()
    }

    fun attachService(service: SameBeatPlaybackService, player: ExoPlayer) {
        this.service = service
        this.exoPlayer = player
        val prefs = preferencesRepository.preferences.value
        service.setAudioOnlyTrackSelection(_playbackMode.value == PlaybackMode.AUDIO_ONLY)
        service.applyRemoteModeVolume(prefs.remoteMode)
        publishLiveStateAndDiagnostics()
        roomSyncRepository.activeRoom.value?.let { syncPlayerToRoom(it) }
    }

    fun detachService(service: SameBeatPlaybackService) {
        if (this.service === service) {
            overlayManager.dismiss()
            _isOverlayVisible.value = false
            this.service = null
            this.exoPlayer = null
            clearLoadedTrackState()
            publishLiveStateAndDiagnostics()
        }
    }

    fun onExoPlayerStateChanged() {
        publishLiveStateAndDiagnostics()
        val room = roomSyncRepository.activeRoom.value
        overlayManager.update(exoPlayer, room?.currentTrack, _isActuallyPlaying.value)
    }

    fun onAudioTracksChanged(
        audioSelected: Boolean,
        selectedAudioMime: String?,
        hasAnyTracks: Boolean
    ) {
        lastAudioTrackSelected = audioSelected
        if (!selectedAudioMime.isNullOrBlank()) {
            lastSelectedAudioMime = selectedAudioMime
        }
        publishLiveStateAndDiagnostics()

        val prefs = preferencesRepository.preferences.value
        val player = exoPlayer
        // Guard against silent playback caused by an unsupported codec (e.g. Dolby ec-3/ac-3)
        if (!prefs.remoteMode && hasAnyTracks && !audioSelected &&
            player != null && player.playbackState == Player.STATE_READY
        ) {
            val savedPos = runCatching { player.currentPosition.coerceAtLeast(0L) }.getOrDefault(0L)
            Log.w(
                TAG,
                "[SameBeatPlayback] Unsupported silent audio track detected (audioSelected=false); triggering fallback"
            )
            onPlayerError(
                PlaybackErrorInfo(
                    errorCode = -1001,
                    httpStatusCode = cachedSource?.probeHttpCode,
                    isRecoverableIo = true,
                    savedPositionMs = savedPos,
                    message = "Audio codec unsupported on this device (${cachedSource?.mimeType.orEmpty()})"
                )
            )
        }
    }

    fun ensurePlaybackServiceStarted() {
        if (service != null) return
        val intent = Intent(context, SameBeatPlaybackService::class.java)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }.onFailure {
            runCatching { context.startService(intent) }
        }
    }

    fun onAppForegrounded() {
        isAppInForeground = true
        if (overlayManager.isShowing) {
            overlayManager.dismiss()
            _isOverlayVisible.value = false
        }
    }

    fun onAppBackgrounded(): Boolean {
        isAppInForeground = false
        val room = roomSyncRepository.activeRoom.value
        val track = room?.currentTrack ?: return false
        if (_playbackMode.value == PlaybackMode.VIDEO_POPUP && (_isActuallyPlaying.value || room.isPlaying)) {
            val shown = overlayManager.show(exoPlayer, track, _isActuallyPlaying.value)
            _isOverlayVisible.value = shown
            return shown
        }
        return false
    }

    fun switchPlaybackMode(mode: PlaybackMode, showOverlayIfBackgrounded: Boolean = false) {
        val previousMode = _playbackMode.value
        _playbackMode.value = mode
        val audioOnly = (mode == PlaybackMode.AUDIO_ONLY)
        service?.setAudioOnlyTrackSelection(audioOnly)
        service?.applyRemoteModeVolume(preferencesRepository.preferences.value.remoteMode)

        if (audioOnly) {
            overlayManager.dismiss()
            _isOverlayVisible.value = false
            service?.updatePlaybackNotification()
        } else {
            val room = roomSyncRepository.activeRoom.value
            if (previousMode == PlaybackMode.AUDIO_ONLY && room?.currentTrack != null && cachedSource?.videoUri == null) {
                loadedStreamMode = null
                syncPlayerToRoom(room)
            }
            if (showOverlayIfBackgrounded || !isAppInForeground) {
                val shown = overlayManager.show(exoPlayer, room?.currentTrack, _isActuallyPlaying.value)
                _isOverlayVisible.value = shown
            }
        }
        publishLiveStateAndDiagnostics()
    }

    fun switchToAudioOnlyFromOverlay() {
        val exactPos = runCatching { exoPlayer?.currentPosition }.getOrNull() ?: _positionMs.value
        _playbackMode.value = PlaybackMode.AUDIO_ONLY
        overlayManager.dismiss()
        _isOverlayVisible.value = false
        service?.setAudioOnlyTrackSelection(true)
        service?.applyRemoteModeVolume(preferencesRepository.preferences.value.remoteMode)
        exoPlayer?.let { player ->
            runCatching {
                if (exactPos > 0L) {
                    lastSeekOrLoadWallMs = System.currentTimeMillis()
                    player.seekTo(exactPos)
                }
                if (roomSyncRepository.activeRoom.value?.isPlaying == true && !player.isPlaying) {
                    player.play()
                }
            }
        }
        service?.updatePlaybackNotification()
        publishLiveStateAndDiagnostics()
    }

    fun dismissOverlayOnly() {
        overlayManager.dismiss()
        _isOverlayVisible.value = false
    }

    fun togglePlayPause() {
        val room = roomSyncRepository.activeRoom.value ?: return
        val track = room.currentTrack
        if (track == null) {
            _statusBanner.value = "Add a song from Discover to start listening."
            return
        }
        val prefs = preferencesRepository.preferences.value
        val currentlyPlaying = if (prefs.remoteMode) room.isPlaying else _isActuallyPlaying.value
        val nextPlaying = !currentlyPlaying
        val currentPos = runCatching { exoPlayer?.currentPosition?.coerceAtLeast(0L) }.getOrNull() ?: _positionMs.value

        roomSyncRepository.updatePlaybackState(isPlaying = nextPlaying, positionMs = currentPos)
        if (nextPlaying) {
            ensurePlaybackServiceStarted()
            if (!prefs.remoteMode) {
                val player = exoPlayer
                service?.applyRemoteModeVolume(false)
                if (player != null && (player.playbackState == Player.STATE_IDLE || player.playbackState == Player.STATE_ENDED)) {
                    retryCountForCurrentTrack = 0
                    failedClientsForCurrentTrack.clear()
                    resolveJob?.cancel()
                    resolveJob = scope.launch {
                        loadTrackStream(
                            track = track,
                            desiredMode = _playbackMode.value,
                            seekPositionMs = if (player.playbackState == Player.STATE_ENDED) 0L else currentPos,
                            shouldPlayLocally = true,
                            bypassCache = true,
                            attemptNumber = 0
                        )
                    }
                } else {
                    runCatching {
                        player?.playWhenReady = true
                        player?.play()
                    }
                }
            }
        } else {
            runCatching {
                exoPlayer?.playWhenReady = false
                exoPlayer?.pause()
            }
        }
        publishLiveStateAndDiagnostics()
        overlayManager.update(exoPlayer, track, _isActuallyPlaying.value)
        service?.updatePlaybackNotification()
    }

    fun seekTo(positionMs: Long) {
        val room = roomSyncRepository.activeRoom.value ?: return
        if (room.currentTrack == null) return
        val clamped = positionMs.coerceAtLeast(0L)
        lastSeekOrLoadWallMs = System.currentTimeMillis()
        _positionMs.value = clamped
        runCatching { exoPlayer?.seekTo(clamped) }
        roomSyncRepository.updatePlaybackState(isPlaying = room.isPlaying, positionMs = clamped)
        publishLiveStateAndDiagnostics()
    }

    fun skipNext() {
        val next = roomSyncRepository.skipToNext()
        if (next != null) {
            ensurePlaybackServiceStarted()
        } else {
            runCatching { exoPlayer?.pause() }
        }
        publishLiveStateAndDiagnostics()
    }

    fun skipPrevious() {
        val currentPos = runCatching { exoPlayer?.currentPosition }.getOrNull() ?: _positionMs.value
        if (currentPos > 3_500L) {
            seekTo(0L)
        } else {
            roomSyncRepository.skipToPrevious()
        }
    }

    fun onTrackEnded() {
        val room = roomSyncRepository.activeRoom.value ?: return
        if (room.autoplay || room.queue.isNotEmpty() || room.repeatMode != RepeatMode.OFF) {
            roomSyncRepository.skipToNext()
        } else {
            roomSyncRepository.updatePlaybackState(isPlaying = false, positionMs = 0L)
        }
        publishLiveStateAndDiagnostics()
    }

    /**
     * Automatic silent recovery on HTTP 403 / 410 / 416 / IO timeout / unsupported audio track:
     * Saves currentPosition, invalidates cached URL, excludes failed client, and retries
     * seamlessly up to [MAX_SILENT_RETRIES] times with brief backoff before showing any error.
     */
    fun onPlayerError(errorInfo: PlaybackErrorInfo) {
        lastPlaybackErrorMsg = errorInfo.message
        val room = roomSyncRepository.activeRoom.value
        val track = room?.currentTrack
        if (room != null && track != null && errorInfo.isRecoverableIo && retryCountForCurrentTrack < MAX_SILENT_RETRIES) {
            val savedPos = errorInfo.savedPositionMs.takeIf { it > 0L } ?: _positionMs.value
            val failedClient = cachedSource?.clientId
            retryCountForCurrentTrack += 1
            val currentRetry = retryCountForCurrentTrack

            streamExtractor.invalidateCache(track.id)
            if (failedClient != null && failedClient != StreamClientId.DIRECT_URL) {
                failedClientsForCurrentTrack.add(failedClient)
            }
            if (failedClientsForCurrentTrack.size >= 4) {
                failedClientsForCurrentTrack.clear()
            }

            Log.i(
                TAG,
                "[SameBeatPlayback] Silent recovery retry #$currentRetry/$MAX_SILENT_RETRIES " +
                    "track=${track.id} http=${errorInfo.httpStatusCode} savedPosMs=$savedPos " +
                    "excluded=${failedClientsForCurrentTrack.map { it.label }}"
            )
            publishLiveStateAndDiagnostics()

            resolveJob?.cancel()
            resolveJob = scope.launch {
                isResolvingStream = true
                publishLiveStateAndDiagnostics()
                delay(400L * currentRetry)
                val latestRoom = roomSyncRepository.activeRoom.value ?: run {
                    isResolvingStream = false
                    publishLiveStateAndDiagnostics()
                    return@launch
                }
                val latestTrack = latestRoom.currentTrack ?: run {
                    isResolvingStream = false
                    publishLiveStateAndDiagnostics()
                    return@launch
                }
                if (latestTrack.id != track.id) {
                    isResolvingStream = false
                    publishLiveStateAndDiagnostics()
                    return@launch
                }
                val shouldPlayLocally = latestRoom.isPlaying && !preferencesRepository.preferences.value.remoteMode
                loadTrackStream(
                    track = latestTrack,
                    desiredMode = _playbackMode.value,
                    seekPositionMs = savedPos,
                    shouldPlayLocally = shouldPlayLocally,
                    bypassCache = true,
                    attemptNumber = currentRetry
                )
            }
            return
        }

        // Exhausted retries or non-recoverable error -> clean player reset + clear error message
        isResolvingStream = false
        service?.resetPlayerCleanly()
        publishLiveStateAndDiagnostics()
        handleTerminalPlaybackFailure(room, track, errorInfo.message)
    }

    private fun handleTerminalPlaybackFailure(room: RoomState?, track: Track?, reason: String) {
        lastPlaybackErrorMsg = reason
        val trackTitle = track?.title ?: "Track"
        Log.w(TAG, "[SameBeatPlayback] Terminal failure track=${track?.id} reason=$reason")
        if (room != null && room.hostSettings.skipUnavailableTracks && room.queue.isNotEmpty()) {
            _statusBanner.value = "Skipped unavailable track ($trackTitle): $reason"
            roomSyncRepository.skipToNext()
        } else {
            _statusBanner.value = "Playback failed for $trackTitle: $reason"
            room?.let {
                roomSyncRepository.updatePlaybackState(isPlaying = false, positionMs = _positionMs.value)
            }
        }
        publishLiveStateAndDiagnostics()
    }

    fun stopAndLeaveRoom(explicitUid: String? = null) {
        resolveJob?.cancel()
        isResolvingStream = false
        overlayManager.dismiss()
        _isOverlayVisible.value = false
        service?.resetPlayerCleanly()
        clearLoadedTrackState()
        _positionMs.value = 0L
        _durationMs.value = 0L
        service?.stopForegroundSafely()
        publishLiveStateAndDiagnostics()
        scope.launch {
            roomSyncRepository.leaveRoom(explicitUid)
        }
    }

    fun clearStatusBanner() {
        _statusBanner.value = null
    }

    private fun clearLoadedTrackState() {
        loadedTrackId = null
        loadedStreamMode = null
        cachedSource = null
        retryCountForCurrentTrack = 0
        failedClientsForCurrentTrack.clear()
        isResolvingStream = false
        lastAudioTrackSelected = false
        lastSelectedAudioMime = null
    }

    private fun observeRoomState() {
        scope.launch {
            roomSyncRepository.activeRoom.collectLatest { room ->
                if (room == null) {
                    resolveJob?.cancel()
                    service?.resetPlayerCleanly()
                    overlayManager.dismiss()
                    _isOverlayVisible.value = false
                    clearLoadedTrackState()
                    _positionMs.value = 0L
                    _durationMs.value = 0L
                    publishLiveStateAndDiagnostics()
                    return@collectLatest
                }
                val track = room.currentTrack
                if (track != null && track.durationMs > 0L) {
                    _durationMs.value = track.durationMs
                }
                ensurePlaybackServiceStarted()
                if (track != null) {
                    syncPlayerToRoom(room)
                } else {
                    service?.resetPlayerCleanly()
                    clearLoadedTrackState()
                    _positionMs.value = 0L
                }
                publishLiveStateAndDiagnostics()
                overlayManager.update(exoPlayer, track, _isActuallyPlaying.value)
                service?.updatePlaybackNotification()
            }
        }
    }

    private fun observePreferences() {
        scope.launch {
            preferencesRepository.preferences.collectLatest { prefs ->
                service?.applyRemoteModeVolume(prefs.remoteMode)
                if (prefs.remoteMode) {
                    runCatching { exoPlayer?.pause() }
                } else {
                    roomSyncRepository.activeRoom.value?.let { room ->
                        if (room.isPlaying && room.currentTrack != null) {
                            runCatching {
                                exoPlayer?.volume = 1f
                                exoPlayer?.play()
                            }
                        }
                    }
                }
                publishLiveStateAndDiagnostics()
                service?.updatePlaybackNotification()
            }
        }
    }

    private fun isValidPlayableUri(uri: Uri?): Boolean {
        if (uri == null || uri == Uri.EMPTY) return false
        val scheme = uri.scheme?.lowercase() ?: return false
        return (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()
    }

    private fun syncPlayerToRoom(room: RoomState) {
        val track = room.currentTrack ?: return
        if (track.id.isBlank()) return
        val prefs = preferencesRepository.preferences.value
        val targetPos = roomSyncRepository.calculateTargetPositionMs(room)

        // Only use Firebase room clock for scrubber when local audio is intentionally off (Remote Mode)
        if (prefs.remoteMode) {
            _positionMs.value = targetPos
        }

        val player = exoPlayer ?: return
        val desiredMode = _playbackMode.value

        if (loadedTrackId != track.id || loadedStreamMode != desiredMode) {
            val isSameTrackModeSwitch = loadedTrackId == track.id
            val initialSeekPos = when {
                isSameTrackModeSwitch -> runCatching { player.currentPosition.coerceAtLeast(0L) }.getOrDefault(0L)
                // If user just started a track from 0:00 (or is alone in the room), start cleanly at 0:00
                room.positionMs == 0L && room.members.size <= 1 -> 0L
                else -> targetPos
            }

            if (!isSameTrackModeSwitch) {
                retryCountForCurrentTrack = 0
                failedClientsForCurrentTrack.clear()
                lastPlaybackErrorMsg = null
                lastAudioTrackSelected = false
                lastSelectedAudioMime = null
                _positionMs.value = if (prefs.remoteMode) targetPos else 0L
                service?.resetPlayerCleanly()
            }

            loadedTrackId = track.id
            loadedStreamMode = desiredMode

            resolveJob?.cancel()
            resolveJob = scope.launch {
                loadTrackStream(
                    track = track,
                    desiredMode = desiredMode,
                    seekPositionMs = initialSeekPos,
                    shouldPlayLocally = room.isPlaying && !prefs.remoteMode,
                    bypassCache = false,
                    attemptNumber = 0
                )
            }
        } else {
            runCatching {
                val shouldPlayLocally = room.isPlaying && !prefs.remoteMode
                service?.applyRemoteModeVolume(prefs.remoteMode)
                if (player.playWhenReady != shouldPlayLocally) {
                    player.playWhenReady = shouldPlayLocally
                }
                // NEVER seek while buffering or idle! Only resync when READY & actively playing in multi-user rooms
                val canAutoResync = prefs.autoResync &&
                    !prefs.remoteMode &&
                    room.isPlaying &&
                    room.members.size > 1 &&
                    player.playbackState == Player.STATE_READY &&
                    player.isPlaying &&
                    (System.currentTimeMillis() - lastSeekOrLoadWallMs > DRIFT_RESYNC_COOLDOWN_MS)

                if (canAutoResync && roomSyncRepository.exceedsDriftTolerance(
                        actualPositionMs = player.currentPosition,
                        targetPositionMs = targetPos,
                        toleratedGapSec = prefs.toleratedGapSec
                    )
                ) {
                    val duration = player.duration.takeIf { it > 0L } ?: track.durationMs
                    val seekTarget = if (duration > 0L) targetPos.coerceIn(0L, duration) else targetPos
                    lastSeekOrLoadWallMs = System.currentTimeMillis()
                    player.seekTo(seekTarget)
                }
            }
        }
    }

    private suspend fun loadTrackStream(
        track: Track,
        desiredMode: PlaybackMode,
        seekPositionMs: Long,
        shouldPlayLocally: Boolean,
        bypassCache: Boolean,
        attemptNumber: Int
    ) {
        val liveService = service ?: return
        val prefs = preferencesRepository.preferences.value

        isResolvingStream = true
        publishLiveStateAndDiagnostics()

        val resolved = runCatching {
            streamExtractor.resolve(
                track = track,
                audioOnly = desiredMode == PlaybackMode.AUDIO_ONLY,
                dataSaver = prefs.dataSaver,
                excludedClients = failedClientsForCurrentTrack.toSet(),
                bypassCache = bypassCache
            )
        }.getOrElse { Result.failure(it) }

        isResolvingStream = false

        // Guard against stale async resolve completing after user switched songs
        if (roomSyncRepository.activeRoom.value?.currentTrack?.id != track.id) {
            publishLiveStateAndDiagnostics()
            return
        }

        resolved.onSuccess { source ->
            cachedSource = source
            lastPlaybackErrorMsg = null
            val mediaUri = if (desiredMode == PlaybackMode.VIDEO_POPUP && isValidPlayableUri(source.videoUri)) {
                source.videoUri!!
            } else {
                source.audioUri
            }

            if (!isValidPlayableUri(mediaUri)) {
                loadedTrackId = null
                handleTerminalPlaybackFailure(
                    roomSyncRepository.activeRoom.value,
                    track,
                    "No valid stream URL returned"
                )
                return@onSuccess
            }

            if (source.durationMs > 0L) {
                _durationMs.value = source.durationMs
            }

            val artUri = track.thumbUrl.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                ?.let { runCatching { Uri.parse(it) }.getOrNull() }

            val metadata = MediaMetadata.Builder()
                .setTitle(track.title.ifBlank { "SameBeat" })
                .setArtist(track.artist.ifBlank { "Unknown Artist" })
                .setArtworkUri(artUri)
                .build()

            val item = MediaItem.Builder()
                .setMediaId(track.id)
                .setUri(mediaUri)
                .setMediaMetadata(metadata)
                .build()

            Log.i(
                TAG,
                "[SameBeatPlayback] Loading track=${track.id} client=${source.clientId.label} " +
                    "mime=${source.mimeType} probeHttp=${source.probeHttpCode} retry=$attemptNumber seekMs=$seekPositionMs mode=$desiredMode"
            )

            lastSeekOrLoadWallMs = System.currentTimeMillis()
            runCatching {
                liveService.loadMediaWithHeaders(
                    mediaItem = item,
                    userAgent = source.userAgent,
                    headers = source.headers,
                    seekPositionMs = seekPositionMs,
                    playWhenReady = shouldPlayLocally,
                    audioOnly = desiredMode == PlaybackMode.AUDIO_ONLY,
                    remoteMode = prefs.remoteMode
                )
            }.onFailure { err ->
                loadedTrackId = null
                handleTerminalPlaybackFailure(
                    roomSyncRepository.activeRoom.value,
                    track,
                    err.localizedMessage ?: "ExoPlayer prepare failed"
                )
            }
            publishLiveStateAndDiagnostics()

            scope.launch(Dispatchers.IO) {
                runCatching {
                    listenAgainDao.upsert(
                        ListenAgainEntity(
                            id = track.id,
                            title = track.title,
                            artist = track.artist,
                            thumbUrl = track.thumbUrl,
                            durationMs = source.durationMs.takeIf { it > 0L } ?: track.durationMs
                        )
                    )
                }
            }
        }.onFailure { err ->
            loadedTrackId = null
            loadedStreamMode = null
            service?.resetPlayerCleanly()
            handleTerminalPlaybackFailure(
                roomSyncRepository.activeRoom.value,
                track,
                err.localizedMessage ?: "Could not resolve audio stream"
            )
        }
    }

    private fun startPositionAndDriftLoop() {
        driftJob?.cancel()
        driftJob = scope.launch {
            while (isActive) {
                val room = roomSyncRepository.activeRoom.value
                val prefs = preferencesRepository.preferences.value
                val player = exoPlayer

                if (room != null && room.currentTrack != null) {
                    val targetPos = roomSyncRepository.calculateTargetPositionMs(room)
                    val actualDur = runCatching { player?.duration?.takeIf { it > 0L } }.getOrNull()
                    val trackDur = actualDur
                        ?: cachedSource?.durationMs?.takeIf { it > 0L }
                        ?: room.currentTrack.durationMs.takeIf { it > 0L }
                        ?: 0L
                    if (trackDur > 0L) _durationMs.value = trackDur

                    if (prefs.remoteMode) {
                        _positionMs.value = if (trackDur > 0L) targetPos.coerceIn(0L, trackDur) else targetPos
                    } else if (player != null) {
                        // Drive scrubber STRICTLY from ExoPlayer's real playback position
                        val state = runCatching { player.playbackState }.getOrDefault(Player.STATE_IDLE)
                        if (state == Player.STATE_READY || state == Player.STATE_ENDED) {
                            val currentPos = runCatching { player.currentPosition.coerceAtLeast(0L) }.getOrDefault(0L)
                            _positionMs.value = currentPos

                            // Drift auto-resync ONLY when actively playing in multi-listener rooms + after cooldown
                            val canAutoResync = prefs.autoResync &&
                                room.isPlaying &&
                                room.members.size > 1 &&
                                state == Player.STATE_READY &&
                                player.isPlaying &&
                                actualDur != null &&
                                (System.currentTimeMillis() - lastSeekOrLoadWallMs > DRIFT_RESYNC_COOLDOWN_MS)

                            if (canAutoResync && roomSyncRepository.exceedsDriftTolerance(
                                    actualPositionMs = currentPos,
                                    targetPositionMs = targetPos,
                                    toleratedGapSec = prefs.toleratedGapSec
                                )
                            ) {
                                lastSeekOrLoadWallMs = System.currentTimeMillis()
                                runCatching { player.seekTo(targetPos.coerceIn(0L, actualDur!!)) }
                            }
                        } else if (state == Player.STATE_IDLE) {
                            _positionMs.value = 0L
                        }
                        // During STATE_BUFFERING, leave _positionMs frozen at ExoPlayer's real position (do NOT advance from wall clock!)
                    }
                }
                publishLiveStateAndDiagnostics()
                delay(500L)
            }
        }
    }

    private fun publishLiveStateAndDiagnostics() {
        val player = exoPlayer
        val room = roomSyncRepository.activeRoom.value
        val prefs = preferencesRepository.preferences.value

        val rawState = runCatching { player?.playbackState }.getOrNull()
        val stateLabel = when (rawState) {
            Player.STATE_IDLE -> "IDLE"
            Player.STATE_BUFFERING -> "BUFFERING"
            Player.STATE_READY -> "READY"
            Player.STATE_ENDED -> "ENDED"
            else -> "DETACHED"
        }
        val exoPlaying = runCatching { player?.isPlaying == true }.getOrDefault(false)
        val exoPos = runCatching { player?.currentPosition?.coerceAtLeast(0L) ?: 0L }.getOrDefault(0L)
        val exoVol = runCatching { player?.volume ?: 1f }.getOrDefault(1f)
        val roomSyncPos = if (room != null && room.currentTrack != null) {
            roomSyncRepository.calculateTargetPositionMs(room)
        } else 0L

        val bufferingNow = !prefs.remoteMode && (
            isResolvingStream ||
                rawState == Player.STATE_BUFFERING
            )
        val playingNow = if (prefs.remoteMode) {
            room?.isPlaying == true
        } else {
            exoPlaying
        }

        _isBuffering.value = bufferingNow
        _isActuallyPlaying.value = playingNow

        _diagnostics.value = PlaybackDiagnostics(
            exoStateLabel = stateLabel,
            isPlaying = exoPlaying,
            isBuffering = bufferingNow,
            volume = exoVol,
            remoteMode = prefs.remoteMode,
            audioTrackSelected = lastAudioTrackSelected,
            exoPositionMs = exoPos,
            roomSyncPositionMs = roomSyncPos,
            durationMs = _durationMs.value,
            activeClient = cachedSource?.clientId?.label ?: "None",
            mimeType = lastSelectedAudioMime?.takeIf { it.isNotBlank() }
                ?: cachedSource?.mimeType?.takeIf { it.isNotBlank() }
                ?: "None",
            lastProbeHttpCode = cachedSource?.probeHttpCode ?: streamExtractor.lastProbeHttpCode,
            lastPlaybackError = lastPlaybackErrorMsg ?: streamExtractor.lastProbeError
        )
    }

    companion object {
        private const val TAG = "SameBeatPlayback"
        private const val MAX_SILENT_RETRIES = 3
        private const val DRIFT_RESYNC_COOLDOWN_MS = 4_000L
    }
}
