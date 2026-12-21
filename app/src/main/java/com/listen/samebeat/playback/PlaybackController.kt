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
    imageLoader: ImageLoader,
    private val currentUserUidProvider: () -> String = { "" }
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
    private var trackLoadedWallMs: Long = 0L
    private var trackReadyWallMs: Long = 0L
    private var lastAutoResyncWallMs: Long = 0L
    private var lastHostHeartbeatWallMs: Long = 0L
    private var pendingRoomClockAnchorTrackId: String? = null
    private var preResolvedNextTrackId: String? = null
    private var lastAudioTrackSelected: Boolean = false
    private var lastSelectedAudioMime: String? = null
    private var lastPlaybackErrorMsg: String? = null

    private var driftJob: Job? = null
    private var resolveJob: Job? = null
    private var preResolveJob: Job? = null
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

    private fun isRoomAuthority(room: RoomState): Boolean {
        if (room.members.size <= 1) return true
        val uid = currentUserUidProvider().trim()
        return uid.isNotBlank() && room.hostUid == uid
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
        val player = exoPlayer
        val room = roomSyncRepository.activeRoom.value
        val prefs = preferencesRepository.preferences.value
        if (player != null && player.playbackState == Player.STATE_READY) {
            if (trackReadyWallMs == 0L) {
                trackReadyWallMs = System.currentTimeMillis()
            }
            // Anchor Firebase serverUpdatedAt ONLY AFTER ExoPlayer reaches STATE_READY so
            // the room clock does not run 10–15 seconds ahead while buffering
            val currentTrackId = room?.currentTrack?.id
            if (room != null && !prefs.remoteMode && isRoomAuthority(room) &&
                currentTrackId != null && pendingRoomClockAnchorTrackId == currentTrackId
            ) {
                pendingRoomClockAnchorTrackId = null
                val realPos = runCatching { player.currentPosition.coerceAtLeast(0L) }.getOrDefault(0L)
                lastHostHeartbeatWallMs = System.currentTimeMillis()
                roomSyncRepository.updatePlaybackState(isPlaying = room.isPlaying, positionMs = realPos)
            }
        }
        publishLiveStateAndDiagnostics()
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
                    lastAutoResyncWallMs = System.currentTimeMillis()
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

        lastHostHeartbeatWallMs = System.currentTimeMillis()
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
        lastAutoResyncWallMs = System.currentTimeMillis()
        lastHostHeartbeatWallMs = System.currentTimeMillis()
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
        preResolveJob?.cancel()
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
        trackLoadedWallMs = 0L
        trackReadyWallMs = 0L
        pendingRoomClockAnchorTrackId = null
        preResolvedNextTrackId = null
        preResolveJob?.cancel()
        lastAudioTrackSelected = false
        lastSelectedAudioMime = null
    }

    private fun observeRoomState() {
        scope.launch {
            roomSyncRepository.activeRoom.collectLatest { room ->
                if (room == null) {
                    resolveJob?.cancel()
                    preResolveJob?.cancel()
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
                    // Immediately pre-resolve next queued track in background when queue updates
                    maybePreResolveNextTrack(room, forceOnQueueAdd = true)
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
        val authority = isRoomAuthority(room)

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
                // Host or fresh track from 0:00 starts cleanly at 0:00 and anchors serverUpdatedAt once READY
                authority && room.positionMs == 0L -> 0L
                authority -> room.positionMs.coerceAtLeast(0L)
                else -> targetPos
            }

            if (!isSameTrackModeSwitch) {
                retryCountForCurrentTrack = 0
                failedClientsForCurrentTrack.clear()
                lastPlaybackErrorMsg = null
                lastAudioTrackSelected = false
                lastSelectedAudioMime = null
                trackReadyWallMs = 0L
                trackLoadedWallMs = System.currentTimeMillis()
                pendingRoomClockAnchorTrackId = if (authority && room.positionMs == 0L) track.id else null
                _positionMs.value = if (prefs.remoteMode) targetPos else initialSeekPos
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
                // Host / sole member NEVER auto-seeks against Firebase clock — host IS the source of truth
                if (!authority && canGuestAutoResync(room, player, prefs.autoResync, prefs.remoteMode)) {
                    if (roomSyncRepository.exceedsDriftTolerance(
                            actualPositionMs = player.currentPosition,
                            targetPositionMs = targetPos,
                            toleratedGapSec = prefs.toleratedGapSec
                        )
                    ) {
                        val duration = player.duration.takeIf { it > 0L } ?: track.durationMs
                        val seekTarget = if (duration > 0L) targetPos.coerceIn(0L, duration) else targetPos
                        lastAutoResyncWallMs = System.currentTimeMillis()
                        player.seekTo(seekTarget)
                    }
                }
            }
        }
    }

    private fun canGuestAutoResync(
        room: RoomState,
        player: ExoPlayer,
        autoResyncEnabled: Boolean,
        remoteMode: Boolean
    ): Boolean {
        if (!autoResyncEnabled || remoteMode || !room.isPlaying) return false
        if (isRoomAuthority(room)) return false
        val state = runCatching { player.playbackState }.getOrDefault(Player.STATE_IDLE)
        if (state != Player.STATE_READY || !player.isPlaying) return false

        val now = System.currentTimeMillis()
        // Pause auto-resync during the first 5 seconds of a track starting
        val readyAnchor = if (trackReadyWallMs > 0L) trackReadyWallMs else trackLoadedWallMs
        if (readyAnchor > 0L && (now - readyAnchor) < INITIAL_PLAYBACK_GRACE_MS) return false
        // Enforce 8-second cooldown between auto-seeks so ExoPlayer's buffer never thrashes
        if ((now - lastAutoResyncWallMs) < DRIFT_RESYNC_COOLDOWN_MS) return false
        return true
    }

    private fun maybePreResolveNextTrack(room: RoomState, forceOnQueueAdd: Boolean = false) {
        val nextTrack = room.queue.firstOrNull() ?: return
        if (nextTrack.id.isBlank() || nextTrack.id == room.currentTrack?.id) return
        if (preResolvedNextTrackId == nextTrack.id) return

        val shouldTrigger = forceOnQueueAdd || run {
            val dur = _durationMs.value
            val pos = _positionMs.value
            dur > 0L && pos >= (dur * 30L) / 100L
        }
        if (!shouldTrigger) return

        preResolvedNextTrackId = nextTrack.id
        val audioOnly = _playbackMode.value == PlaybackMode.AUDIO_ONLY
        val dataSaver = preferencesRepository.preferences.value.dataSaver

        preResolveJob?.cancel()
        preResolveJob = scope.launch(Dispatchers.IO) {
            runCatching {
                Log.d(TAG, "[SameBeatPlayback] Pre-resolving next track=${nextTrack.id} (${nextTrack.title})")
                streamExtractor.resolve(
                    track = nextTrack,
                    audioOnly = audioOnly,
                    dataSaver = dataSaver,
                    bypassCache = false
                )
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

            val cacheKey = "${track.id}_${if (desiredMode == PlaybackMode.AUDIO_ONLY) "a" else "v"}"
            val item = MediaItem.Builder()
                .setMediaId(track.id)
                .setCustomCacheKey(cacheKey)
                .setUri(mediaUri)
                .setMediaMetadata(metadata)
                .build()

            Log.i(
                TAG,
                "[SameBeatPlayback] Loading track=${track.id} client=${source.clientId.label} " +
                    "mime=${source.mimeType} probeHttp=${source.probeHttpCode} retry=$attemptNumber seekMs=$seekPositionMs mode=$desiredMode"
            )

            trackLoadedWallMs = System.currentTimeMillis()
            trackReadyWallMs = 0L
            lastAutoResyncWallMs = System.currentTimeMillis()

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
                        val state = runCatching { player.playbackState }.getOrDefault(Player.STATE_IDLE)
                        if (state == Player.STATE_READY || state == Player.STATE_ENDED) {
                            val currentPos = runCatching { player.currentPosition.coerceAtLeast(0L) }.getOrDefault(0L)
                            _positionMs.value = currentPos

                            // Pre-resolve next queued track once playback passes 30%
                            maybePreResolveNextTrack(room, forceOnQueueAdd = false)

                            val now = System.currentTimeMillis()
                            if (isRoomAuthority(room)) {
                                // Host is the source of truth: gently push position heartbeat in multi-user rooms
                                if (room.members.size > 1 && player.isPlaying &&
                                    (now - lastHostHeartbeatWallMs) >= HOST_HEARTBEAT_INTERVAL_MS
                                ) {
                                    lastHostHeartbeatWallMs = now
                                    roomSyncRepository.updatePlaybackState(isPlaying = true, positionMs = currentPos)
                                }
                            } else if (actualDur != null && canGuestAutoResync(room, player, prefs.autoResync, prefs.remoteMode)) {
                                if (roomSyncRepository.exceedsDriftTolerance(
                                        actualPositionMs = currentPos,
                                        targetPositionMs = targetPos,
                                        toleratedGapSec = prefs.toleratedGapSec
                                    )
                                ) {
                                    lastAutoResyncWallMs = now
                                    runCatching { player.seekTo(targetPos.coerceIn(0L, actualDur)) }
                                }
                            }
                        } else if (state == Player.STATE_IDLE) {
                            _positionMs.value = 0L
                        }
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
        private const val INITIAL_PLAYBACK_GRACE_MS = 5_000L
        private const val DRIFT_RESYNC_COOLDOWN_MS = 8_000L
        private const val HOST_HEARTBEAT_INTERVAL_MS = 12_000L
    }
}
