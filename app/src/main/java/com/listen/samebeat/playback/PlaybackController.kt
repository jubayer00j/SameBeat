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
import com.listen.samebeat.data.local.ListenAgainDao
import com.listen.samebeat.data.local.ListenAgainEntity
import com.listen.samebeat.data.local.PreferencesRepository
import com.listen.samebeat.data.model.RepeatMode
import com.listen.samebeat.data.model.RoomState
import com.listen.samebeat.data.model.Track
import com.listen.samebeat.data.remote.RoomSyncRepository
import com.listen.samebeat.data.stream.StreamClientId
import com.listen.samebeat.data.stream.StreamExtractor
import com.listen.samebeat.data.stream.StreamSource
import kotlinx.coroutines.CancellationException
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
import java.util.concurrent.atomic.AtomicLong

/**
 * Pure Audio-Only playback controller connecting the UI to the single [ExoPlayer]
 * owned by [SameBeatPlaybackService].
 *
 * Guarantees:
 *  - Scrubber position (`positionMs`) is driven STRICTLY by `player.currentPosition` whenever
 *    local playback is active (`!remoteMode`).
 *  - Host (or sole member) is the source of truth: NEVER auto-seeks against Firebase, anchors
 *    `serverUpdatedAt` + real ExoPlayer `durationMs` on `STATE_READY`, and pushes a lightweight
 *    heartbeat every 5 seconds while actively playing so `Room Sync` always tracks accurately.
 *  - Guests pause auto-resync during `STATE_BUFFERING` and the first 5s of playback, with an
 *    8s cooldown and the user's `Tolerated gap` (default 2.5s) from Settings.
 *  - Pre-resolves the next queued track in the background at >=30% or immediately on queue add.
 */
class PlaybackController(
    private val context: Context,
    private val roomSyncRepository: RoomSyncRepository,
    private val preferencesRepository: PreferencesRepository,
    private val streamExtractor: StreamExtractor,
    private val listenAgainDao: ListenAgainDao,
    private val currentUserUidProvider: () -> String = { "" },
    private val sleepTimerManager: SleepTimerManager? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var service: SameBeatPlaybackService? = null
    private var exoPlayer: ExoPlayer? = null
    private var loadedTrackId: String? = null
    private var cachedSource: StreamSource? = null
    private var retryCountForCurrentTrack: Int = 0
    private var consecutiveFailedTracks: Int = 0
    private val failedClientsForCurrentTrack = mutableSetOf<StreamClientId>()

    private val loadGenerationCounter = AtomicLong(0L)
    @Volatile
    private var activeLoadGeneration: Long = 0L

    private var isResolvingStream: Boolean = false
    @Volatile
    private var isLocallyPausedBySleepTimer: Boolean = false
    private var trackLoadedWallMs: Long = 0L
    private var trackReadyWallMs: Long = 0L
    private var lastAutoResyncWallMs: Long = 0L
    private var lastHostHeartbeatWallMs: Long = 0L
    private var pendingRoomClockAnchorTrackId: String? = null
    private var preResolvedNextTrackId: String? = null
    private var lastAudioTrackSelected: Boolean = false
    private var lastSelectedAudioMime: String? = null
    private var lastPlaybackErrorMsg: String? = null
    private var lastKnownGoodPositionMs: Long = 0L
    private var lastKnownGoodPositionTrackId: String? = null

    private fun nextLoadGeneration(): Long =
        loadGenerationCounter.incrementAndGet().also { activeLoadGeneration = it }

    private var driftJob: Job? = null
    private var resolveJob: Job? = null
    private var preResolveJob: Job? = null

    private val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()

    private val _durationMs = MutableStateFlow(0L)
    val durationMs: StateFlow<Long> = _durationMs.asStateFlow()

    private val _isActuallyPlaying = MutableStateFlow(false)
    val isActuallyPlaying: StateFlow<Boolean> = _isActuallyPlaying.asStateFlow()

    private val _isBuffering = MutableStateFlow(false)
    val isBuffering: StateFlow<Boolean> = _isBuffering.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private val _diagnostics = MutableStateFlow(PlaybackDiagnostics())
    val diagnostics: StateFlow<PlaybackDiagnostics> = _diagnostics.asStateFlow()

    init {
        sleepTimerManager?.setOnTimerFiredListener { pauseLocallyForSleepTimer() }
        observeRoomState()
        observePreferences()
        startPositionAndDriftLoop()
    }

    private fun isRoomAuthority(room: RoomState): Boolean {
        if (room.members.size <= 1) return true
        val uid = currentUserUidProvider().trim()
        return uid.isNotBlank() && room.hostUid == uid
    }

    private fun resolveKnownDurationMs(room: RoomState? = roomSyncRepository.activeRoom.value): Long {
        val exoDur = runCatching { exoPlayer?.duration?.takeIf { it > 0L } }.getOrNull()
        return exoDur
            ?: cachedSource?.durationMs?.takeIf { it > 0L }
            ?: room?.currentTrack?.durationMs?.takeIf { it > 0L }
            ?: _durationMs.value.takeIf { it > 0L }
            ?: 0L
    }

    private fun recordKnownGoodPosition(trackId: String?, posMs: Long) {
        if (!trackId.isNullOrBlank() && posMs > 0L) {
            lastKnownGoodPositionTrackId = trackId
            lastKnownGoodPositionMs = posMs
        }
    }

    private fun computeResumePositionMs(
        room: RoomState?,
        trackId: String,
        explicitPosMs: Long = 0L
    ): Long {
        val knownDur = resolveKnownDurationMs(room)
        val liveExoPos = runCatching { exoPlayer?.currentPosition?.takeIf { it > 0L } }.getOrNull()
        val rememberedPos = lastKnownGoodPositionMs.takeIf { lastKnownGoodPositionTrackId == trackId && it > 0L }
        val localPos = explicitPosMs.takeIf { it > 0L }
            ?: liveExoPos
            ?: rememberedPos
            ?: _positionMs.value.coerceAtLeast(0L)

        val chosen = if (room != null && !isRoomAuthority(room) && room.isPlaying) {
            val roomTarget = roomSyncRepository.calculateTargetPositionMs(room, overrideDurationMs = knownDur)
            if (roomTarget > 0L) roomTarget else localPos
        } else {
            localPos
        }
        return if (knownDur > 0L) chosen.coerceIn(0L, knownDur) else chosen.coerceAtLeast(0L)
    }

    fun attachService(service: SameBeatPlaybackService, player: ExoPlayer) {
        this.service = service
        this.exoPlayer = player
        service.applyRemoteModeVolume(preferencesRepository.preferences.value.remoteMode)
        val currentMediaId = runCatching { player.currentMediaItem?.mediaId }.getOrNull()
        val currentState = runCatching { player.playbackState }.getOrDefault(Player.STATE_IDLE)
        if (!currentMediaId.isNullOrBlank() &&
            (currentState == Player.STATE_READY || currentState == Player.STATE_BUFFERING)
        ) {
            // Preserve healthy active MediaItem across service/UI lifecycle transitions
            loadedTrackId = currentMediaId
            val currentPos = runCatching { player.currentPosition.coerceAtLeast(0L) }.getOrDefault(0L)
            recordKnownGoodPosition(currentMediaId, currentPos)
        }
        publishLiveStateAndDiagnostics()
        roomSyncRepository.activeRoom.value?.let { syncPlayerToRoom(it) }
    }

    fun detachService(service: SameBeatPlaybackService) {
        if (this.service === service) {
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
            if (player.isPlaying) {
                cachedSource?.clientId?.let { streamExtractor.recordPlaybackSuccess(it) }
                retryCountForCurrentTrack = 0
                consecutiveFailedTracks = 0
                lastPlaybackErrorMsg = null
            }
            val knownDur = resolveKnownDurationMs(room)
            if (knownDur > 0L) _durationMs.value = knownDur

            // Anchor Firebase serverUpdatedAt + real durationMs ONLY AFTER ExoPlayer reaches STATE_READY
            val currentTrackId = room?.currentTrack?.id
            if (room != null && !prefs.remoteMode && isRoomAuthority(room) &&
                currentTrackId != null && pendingRoomClockAnchorTrackId == currentTrackId
            ) {
                pendingRoomClockAnchorTrackId = null
                val realPos = runCatching { player.currentPosition.coerceAtLeast(0L) }.getOrDefault(0L)
                lastHostHeartbeatWallMs = System.currentTimeMillis()
                roomSyncRepository.updatePlaybackState(
                    isPlaying = room.isPlaying,
                    positionMs = realPos,
                    durationMs = knownDur
                )
            }
        }
        publishLiveStateAndDiagnostics()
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

    /**
     * Pauses ONLY this device's local ExoPlayer when the sleep timer fires.
     * Does NOT pause the room in Firebase for other listeners and does NOT leave the room.
     */
    fun pauseLocallyForSleepTimer() {
        isLocallyPausedBySleepTimer = true
        runCatching {
            exoPlayer?.playWhenReady = false
            exoPlayer?.pause()
        }
        publishLiveStateAndDiagnostics()
        service?.updatePlaybackNotification()
    }

    fun clearLocalSleepPause() {
        isLocallyPausedBySleepTimer = false
    }

    fun togglePlayPause() {
        val room = roomSyncRepository.activeRoom.value ?: return
        val track = room.currentTrack
        if (track == null) {
            _statusBanner.value = "Add a song from Discover to start listening."
            return
        }
        val prefs = preferencesRepository.preferences.value
        val wasLocallySleepPaused = isLocallyPausedBySleepTimer
        if (wasLocallySleepPaused) {
            isLocallyPausedBySleepTimer = false
            // If the room is still playing for others, just resume this user locally
            if (room.isPlaying && !prefs.remoteMode) {
                ensurePlaybackServiceStarted()
                val knownDur = resolveKnownDurationMs(room)
                val targetPos = roomSyncRepository.calculateTargetPositionMs(room, overrideDurationMs = knownDur)
                runCatching {
                    service?.applyRemoteModeVolume(false)
                    if (!isRoomAuthority(room) && targetPos > 0L) {
                        exoPlayer?.seekTo(targetPos)
                    }
                    exoPlayer?.playWhenReady = true
                    exoPlayer?.play()
                }
                publishLiveStateAndDiagnostics()
                service?.updatePlaybackNotification()
                return
            }
        }
        val currentlyPlaying = if (prefs.remoteMode) room.isPlaying else _isActuallyPlaying.value
        val nextPlaying = !currentlyPlaying
        val currentPos = runCatching { exoPlayer?.currentPosition?.coerceAtLeast(0L) }.getOrNull() ?: _positionMs.value
        val knownDur = resolveKnownDurationMs(room)

        lastHostHeartbeatWallMs = System.currentTimeMillis()
        roomSyncRepository.updatePlaybackState(
            isPlaying = nextPlaying,
            positionMs = currentPos,
            durationMs = knownDur
        )
        if (nextPlaying) {
            ensurePlaybackServiceStarted()
            if (!prefs.remoteMode) {
                val player = exoPlayer
                service?.applyRemoteModeVolume(false)
                if (player != null && (player.playbackState == Player.STATE_IDLE || player.playbackState == Player.STATE_ENDED)) {
                    retryCountForCurrentTrack = 0
                    failedClientsForCurrentTrack.clear()
                    streamExtractor.clearTrackCooldowns(track.id)
                    val gen = nextLoadGeneration()
                    resolveJob?.cancel()
                    resolveJob = scope.launch {
                        loadTrackStream(
                            track = track,
                            seekPositionMs = if (player.playbackState == Player.STATE_ENDED) 0L else currentPos,
                            shouldPlayLocally = true,
                            bypassCache = true,
                            attemptNumber = 0,
                            requestGeneration = gen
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
        service?.updatePlaybackNotification()
    }

    fun seekTo(positionMs: Long) {
        val room = roomSyncRepository.activeRoom.value ?: return
        val track = room.currentTrack ?: return
        val clamped = positionMs.coerceAtLeast(0L)
        val knownDur = resolveKnownDurationMs(room)
        lastAutoResyncWallMs = System.currentTimeMillis()
        lastHostHeartbeatWallMs = System.currentTimeMillis()
        recordKnownGoodPosition(track.id, clamped)
        _positionMs.value = clamped
        runCatching { exoPlayer?.seekTo(clamped) }
        roomSyncRepository.updatePlaybackState(
            isPlaying = room.isPlaying,
            positionMs = clamped,
            durationMs = knownDur
        )
        publishLiveStateAndDiagnostics()
    }

    fun skipNext() {
        isLocallyPausedBySleepTimer = false
        val next = roomSyncRepository.skipToNext()
        if (next != null) {
            ensurePlaybackServiceStarted()
        } else {
            runCatching { exoPlayer?.pause() }
        }
        publishLiveStateAndDiagnostics()
    }

    fun skipPrevious() {
        isLocallyPausedBySleepTimer = false
        val currentPos = runCatching { exoPlayer?.currentPosition }.getOrNull() ?: _positionMs.value
        if (currentPos > 3_500L) {
            seekTo(0L)
        } else {
            roomSyncRepository.skipToPrevious()
        }
    }

    fun onTrackEnded() {
        val room = roomSyncRepository.activeRoom.value ?: return
        if (sleepTimerManager?.consumeEndOfTrackIfActive() == true) {
            // Sleep timer ("End of current track") fired: pause strictly locally,
            // do NOT pause the room for others and do NOT leave the room.
            pauseLocallyForSleepTimer()
            return
        }
        if (room.autoplay || room.queue.isNotEmpty() || room.repeatMode != RepeatMode.OFF) {
            roomSyncRepository.skipToNext()
        } else {
            roomSyncRepository.updatePlaybackState(
                isPlaying = false,
                positionMs = 0L,
                durationMs = resolveKnownDurationMs(room)
            )
        }
        publishLiveStateAndDiagnostics()
    }

    /**
     * Automatic silent recovery on HTTP 403 / 410 / 416 / IO timeout / unsupported audio track:
     * Saves resumePositionMs (respecting synced room position), invalidates cached URL,
     * excludes failed client, and retries seamlessly through the next fallback client
     * (including HiddenWebViewStreamResolver) up to [MAX_SILENT_RETRIES] times without
     * flashing an error banner or resetting to 0:00.
     */
    fun onPlayerError(errorInfo: PlaybackErrorInfo) {
        lastPlaybackErrorMsg = errorInfo.message
        val room = roomSyncRepository.activeRoom.value
        val track = room?.currentTrack
        val failedClient = cachedSource?.clientId
        val isHttpAccessDenied = errorInfo.httpStatusCode == 403 || errorInfo.httpStatusCode == 410

        if (track != null && failedClient != null && failedClient != StreamClientId.DIRECT_URL) {
            failedClientsForCurrentTrack.add(failedClient)
            if (isHttpAccessDenied) {
                streamExtractor.blacklistClientForTrack(track.id, failedClient)
            } else {
                streamExtractor.invalidateCache(track.id)
            }
        } else if (track != null) {
            streamExtractor.invalidateCache(track.id)
        }

        val hasRemainingClients = com.listen.samebeat.data.stream.YouTubeStreamExtractor
            .buildOrderedClientPlan(preferredClient = null, excludedClients = failedClientsForCurrentTrack)
            .isNotEmpty()

        if (room != null && track != null && errorInfo.isRecoverableIo &&
            retryCountForCurrentTrack < MAX_SILENT_RETRIES &&
            (hasRemainingClients || !isHttpAccessDenied)
        ) {
            val resumePositionMs = computeResumePositionMs(
                room = room,
                trackId = track.id,
                explicitPosMs = errorInfo.savedPositionMs
            )
            recordKnownGoodPosition(track.id, resumePositionMs)
            _positionMs.value = resumePositionMs
            retryCountForCurrentTrack += 1
            val currentRetry = retryCountForCurrentTrack

            // Only reset local exclusion set for transient network errors (never un-blacklist 403/410 clients)
            if (!hasRemainingClients && !isHttpAccessDenied) {
                failedClientsForCurrentTrack.clear()
            }

            Log.i(
                TAG,
                "[SameBeatPlayback] Silent mid-song recovery #$currentRetry/$MAX_SILENT_RETRIES " +
                    "track=${track.id} http=${errorInfo.httpStatusCode} resumePosMs=$resumePositionMs " +
                    "excluded=${failedClientsForCurrentTrack.map { it.label }}"
            )
            publishLiveStateAndDiagnostics()

            val gen = nextLoadGeneration()
            resolveJob?.cancel()
            resolveJob = scope.launch {
                try {
                    if (gen != activeLoadGeneration) return@launch
                    isResolvingStream = true
                    publishLiveStateAndDiagnostics()
                    // Fast switch on HTTP 403/410 (150ms), brief backoff on transient IO
                    delay(if (isHttpAccessDenied) 150L else 300L * currentRetry)
                    if (gen != activeLoadGeneration) return@launch
                    val latestRoom = roomSyncRepository.activeRoom.value ?: return@launch
                    val latestTrack = latestRoom.currentTrack ?: return@launch
                    if (latestTrack.id != track.id) return@launch

                    val latestResumePos = computeResumePositionMs(
                        room = latestRoom,
                        trackId = latestTrack.id,
                        explicitPosMs = resumePositionMs
                    )
                    val shouldPlayLocally = latestRoom.isPlaying && !preferencesRepository.preferences.value.remoteMode
                    loadTrackStream(
                        track = latestTrack,
                        seekPositionMs = latestResumePos,
                        shouldPlayLocally = shouldPlayLocally,
                        bypassCache = true,
                        attemptNumber = currentRetry,
                        requestGeneration = gen
                    )
                } finally {
                    if (gen == activeLoadGeneration) {
                        isResolvingStream = false
                        publishLiveStateAndDiagnostics()
                    }
                }
            }
            return
        }

        isResolvingStream = false
        _isBuffering.value = false
        service?.resetPlayerCleanly()
        publishLiveStateAndDiagnostics()
        handleTerminalPlaybackFailure(room, track, errorInfo.message)
    }

    private fun handleTerminalPlaybackFailure(room: RoomState?, track: Track?, reason: String) {
        isResolvingStream = false
        _isBuffering.value = false
        lastPlaybackErrorMsg = reason
        consecutiveFailedTracks += 1
        val trackTitle = track?.title ?: "Track"
        val conciseReason = reason.take(120)
        Log.w(
            TAG,
            "[SameBeatPlayback] Terminal failure (#$consecutiveFailedTracks) track=${track?.id} reason=$reason"
        )
        val canAutoSkip = room != null &&
            room.queue.isNotEmpty() &&
            consecutiveFailedTracks < MAX_CONSECUTIVE_FAILED_TRACKS
        if (canAutoSkip) {
            _statusBanner.value = "Skipped \"$trackTitle\" — $conciseReason"
            roomSyncRepository.skipToNext()
        } else {
            consecutiveFailedTracks = 0
            service?.resetPlayerCleanly()
            _statusBanner.value = "Couldn't play \"$trackTitle\": $conciseReason"
            room?.let {
                roomSyncRepository.updatePlaybackState(
                    isPlaying = false,
                    positionMs = _positionMs.value,
                    durationMs = resolveKnownDurationMs(it)
                )
            }
        }
        publishLiveStateAndDiagnostics()
    }

    fun stopAndLeaveRoom(explicitUid: String? = null) {
        isLocallyPausedBySleepTimer = false
        nextLoadGeneration()
        resolveJob?.cancel()
        preResolveJob?.cancel()
        isResolvingStream = false
        _isBuffering.value = false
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
        nextLoadGeneration()
        loadedTrackId = null
        cachedSource = null
        retryCountForCurrentTrack = 0
        failedClientsForCurrentTrack.clear()
        isResolvingStream = false
        _isBuffering.value = false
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
                    clearLoadedTrackState()
                    _positionMs.value = 0L
                    _durationMs.value = 0L
                    publishLiveStateAndDiagnostics()
                    return@collectLatest
                }
                val track = room.currentTrack
                if (track != null && track.durationMs > 0L && _durationMs.value == 0L) {
                    _durationMs.value = track.durationMs
                }
                ensurePlaybackServiceStarted()
                if (track != null) {
                    syncPlayerToRoom(room)
                    maybePreResolveNextTrack(room, forceOnQueueAdd = true)
                } else {
                    service?.resetPlayerCleanly()
                    clearLoadedTrackState()
                    _positionMs.value = 0L
                    _durationMs.value = 0L
                }
                publishLiveStateAndDiagnostics()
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
        val knownDur = resolveKnownDurationMs(room)
        val targetPos = roomSyncRepository.calculateTargetPositionMs(room, overrideDurationMs = knownDur)
        val authority = isRoomAuthority(room)

        if (prefs.remoteMode) {
            _positionMs.value = targetPos
        }

        val player = exoPlayer ?: return

        // Guard: NEVER clear or re-resolve an active MediaItem when ExoPlayer already has the same videoId loaded & healthy
        val activeMediaId = runCatching { player.currentMediaItem?.mediaId }.getOrNull()
        val activeState = runCatching { player.playbackState }.getOrDefault(Player.STATE_IDLE)
        if (activeMediaId == track.id && (activeState == Player.STATE_READY || activeState == Player.STATE_BUFFERING)) {
            if (loadedTrackId != track.id) {
                loadedTrackId = track.id
            }
        }

        if (loadedTrackId != track.id) {
            if (!loadedTrackId.isNullOrBlank() && sleepTimerManager?.consumeEndOfTrackIfActive() == true) {
                isLocallyPausedBySleepTimer = true
            }
            val isSameRememberedTrack = lastKnownGoodPositionTrackId == track.id && lastKnownGoodPositionMs > 0L
            val initialSeekPos = when {
                isSameRememberedTrack -> computeResumePositionMs(room, track.id, lastKnownGoodPositionMs)
                authority && room.positionMs == 0L -> 0L
                authority -> room.positionMs.coerceAtLeast(0L)
                else -> targetPos
            }

            if (lastKnownGoodPositionTrackId != track.id) {
                lastKnownGoodPositionTrackId = track.id
                lastKnownGoodPositionMs = initialSeekPos
            }

            retryCountForCurrentTrack = 0
            failedClientsForCurrentTrack.clear()
            streamExtractor.clearTrackCooldowns(track.id)
            cachedSource = null
            lastPlaybackErrorMsg = null
            lastAudioTrackSelected = false
            lastSelectedAudioMime = null
            streamExtractor.resetDiagnostics()
            trackReadyWallMs = 0L
            trackLoadedWallMs = System.currentTimeMillis()
            pendingRoomClockAnchorTrackId = if (authority) track.id else null
            _durationMs.value = track.durationMs.coerceAtLeast(0L)
            _positionMs.value = if (prefs.remoteMode) targetPos else initialSeekPos
            service?.resetPlayerCleanly()
            publishLiveStateAndDiagnostics()

            loadedTrackId = track.id

            val gen = nextLoadGeneration()
            resolveJob?.cancel()
            resolveJob = scope.launch {
                loadTrackStream(
                    track = track,
                    seekPositionMs = initialSeekPos,
                    shouldPlayLocally = room.isPlaying && !prefs.remoteMode && !isLocallyPausedBySleepTimer,
                    bypassCache = false,
                    attemptNumber = 0,
                    requestGeneration = gen
                )
            }
        } else {
            runCatching {
                val shouldPlayLocally = room.isPlaying && !prefs.remoteMode && !isLocallyPausedBySleepTimer
                service?.applyRemoteModeVolume(prefs.remoteMode)
                if (player.playWhenReady != shouldPlayLocally) {
                    player.playWhenReady = shouldPlayLocally
                }
                if (!authority && canGuestAutoResync(room, player, prefs.autoResync, prefs.remoteMode)) {
                    if (roomSyncRepository.exceedsDriftTolerance(
                            actualPositionMs = player.currentPosition,
                            targetPositionMs = targetPos,
                            toleratedGapSec = prefs.toleratedGapSec
                        )
                    ) {
                        val seekTarget = if (knownDur > 0L) targetPos.coerceIn(0L, knownDur) else targetPos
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
        if (!autoResyncEnabled || remoteMode || !room.isPlaying || isLocallyPausedBySleepTimer) return false
        if (isRoomAuthority(room)) return false
        val state = runCatching { player.playbackState }.getOrDefault(Player.STATE_IDLE)
        if (state != Player.STATE_READY || !player.isPlaying) return false

        val now = System.currentTimeMillis()
        val readyAnchor = if (trackReadyWallMs > 0L) trackReadyWallMs else trackLoadedWallMs
        if (readyAnchor > 0L && (now - readyAnchor) < INITIAL_PLAYBACK_GRACE_MS) return false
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
        val dataSaver = preferencesRepository.preferences.value.dataSaver

        preResolveJob?.cancel()
        preResolveJob = scope.launch(Dispatchers.IO) {
            try {
                Log.d(TAG, "[SameBeatPlayback] Pre-resolving next track=${nextTrack.id} (${nextTrack.title})")
                resolveStreamRethrowingCancellation {
                    streamExtractor.resolve(
                        track = nextTrack,
                        dataSaver = dataSaver,
                        bypassCache = false
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                // Pre-resolve is best-effort
            }
        }
    }

    private suspend fun loadTrackStream(
        track: Track,
        seekPositionMs: Long,
        shouldPlayLocally: Boolean,
        bypassCache: Boolean,
        attemptNumber: Int,
        requestGeneration: Long
    ) {
        if (requestGeneration != activeLoadGeneration) return
        val liveService = service ?: return
        val prefs = preferencesRepository.preferences.value

        val resolved = try {
            isResolvingStream = true
            if (attemptNumber == 0) {
                cachedSource = null
                lastSelectedAudioMime = null
                lastPlaybackErrorMsg = null
                streamExtractor.resetDiagnostics()
            }
            publishLiveStateAndDiagnostics()
            resolveStreamRethrowingCancellation {
                streamExtractor.resolve(
                    track = track,
                    dataSaver = prefs.dataSaver,
                    excludedClients = failedClientsForCurrentTrack.toSet(),
                    bypassCache = bypassCache
                )
            }
        } finally {
            if (requestGeneration == activeLoadGeneration) {
                isResolvingStream = false
            }
        }

        // Guard: superseded or cancelled generation must NEVER overwrite active track state/diagnostics
        if (requestGeneration != activeLoadGeneration ||
            roomSyncRepository.activeRoom.value?.currentTrack?.id != track.id
        ) {
            return
        }

        resolved.onSuccess { source ->
            cachedSource = source
            lastPlaybackErrorMsg = null
            val mediaUri = source.audioUri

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
                .setCustomCacheKey("${track.id}_a")
                .setUri(mediaUri)
                .setMediaMetadata(metadata)
                .build()

            Log.i(
                TAG,
                "[SameBeatPlayback] Loading audio track=${track.id} client=${source.clientId.label} " +
                    "mime=${source.mimeType} probeHttp=${source.probeHttpCode} retry=$attemptNumber seekMs=$seekPositionMs"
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
                    remoteMode = prefs.remoteMode
                )
            }.onFailure { err ->
                if (err is CancellationException) throw err
                if (requestGeneration != activeLoadGeneration) return@onFailure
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
            if (err is CancellationException) throw err
            if (requestGeneration != activeLoadGeneration) return@onFailure

            val errMsg = err.localizedMessage ?: "Could not resolve audio stream"
            if (attemptNumber == 0 && isTransientResolutionError(errMsg)) {
                val latestRoom = roomSyncRepository.activeRoom.value
                val resumePos = computeResumePositionMs(latestRoom, track.id, seekPositionMs)
                recordKnownGoodPosition(track.id, resumePos)
                _positionMs.value = resumePos
                streamExtractor.invalidateCache(track.id)
                Log.i(
                    TAG,
                    "[SameBeatPlayback] Silent auto-retry after transient resolution error " +
                        "track=${track.id} resumePosMs=$resumePos err=$errMsg"
                )
                isResolvingStream = true
                publishLiveStateAndDiagnostics()
                delay(250L)
                if (requestGeneration == activeLoadGeneration &&
                    roomSyncRepository.activeRoom.value?.currentTrack?.id == track.id
                ) {
                    loadTrackStream(
                        track = track,
                        seekPositionMs = resumePos,
                        shouldPlayLocally = shouldPlayLocally,
                        bypassCache = true,
                        attemptNumber = 1,
                        requestGeneration = requestGeneration
                    )
                } else if (requestGeneration == activeLoadGeneration) {
                    isResolvingStream = false
                    publishLiveStateAndDiagnostics()
                }
                return@onFailure
            }

            loadedTrackId = null
            isResolvingStream = false
            _isBuffering.value = false
            service?.resetPlayerCleanly()
            handleTerminalPlaybackFailure(
                roomSyncRepository.activeRoom.value,
                track,
                errMsg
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
                    val trackDur = resolveKnownDurationMs(room)
                    if (trackDur > 0L) _durationMs.value = trackDur
                    val targetPos = roomSyncRepository.calculateTargetPositionMs(room, overrideDurationMs = trackDur)

                    if (prefs.remoteMode) {
                        _positionMs.value = if (trackDur > 0L) targetPos.coerceIn(0L, trackDur) else targetPos
                    } else if (player != null) {
                        val state = runCatching { player.playbackState }.getOrDefault(Player.STATE_IDLE)
                        if (state == Player.STATE_READY || state == Player.STATE_ENDED) {
                            val currentPos = runCatching { player.currentPosition.coerceAtLeast(0L) }.getOrDefault(0L)
                            _positionMs.value = currentPos
                            recordKnownGoodPosition(room.currentTrack.id, currentPos)

                            maybePreResolveNextTrack(room, forceOnQueueAdd = false)

                            val now = System.currentTimeMillis()
                            if (isRoomAuthority(room)) {
                                // Host lightweight heartbeat every 5s while actively playing so Room Sync
                                // always tracks real position + real ExoPlayer durationMs accurately
                                if (player.isPlaying && (now - lastHostHeartbeatWallMs) >= HOST_HEARTBEAT_INTERVAL_MS) {
                                    lastHostHeartbeatWallMs = now
                                    roomSyncRepository.updatePlaybackState(
                                        isPlaying = true,
                                        positionMs = currentPos,
                                        durationMs = trackDur
                                    )
                                }
                            } else if (trackDur > 0L && canGuestAutoResync(room, player, prefs.autoResync, prefs.remoteMode)) {
                                if (roomSyncRepository.exceedsDriftTolerance(
                                        actualPositionMs = currentPos,
                                        targetPositionMs = targetPos,
                                        toleratedGapSec = prefs.toleratedGapSec
                                    )
                                ) {
                                    lastAutoResyncWallMs = now
                                    runCatching { player.seekTo(targetPos.coerceIn(0L, trackDur)) }
                                }
                            }
                        } else if (state == Player.STATE_BUFFERING) {
                            val currentPos = runCatching { player.currentPosition.coerceAtLeast(0L) }.getOrDefault(0L)
                            if (currentPos > 0L) {
                                _positionMs.value = currentPos
                                recordKnownGoodPosition(room.currentTrack.id, currentPos)
                            }
                        } else if (state == Player.STATE_IDLE && !isResolvingStream && loadedTrackId == null) {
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
        val knownDur = resolveKnownDurationMs(room)
        val roomSyncPos = if (room != null && room.currentTrack != null) {
            roomSyncRepository.calculateTargetPositionMs(room, overrideDurationMs = knownDur)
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
            durationMs = knownDur,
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
        private const val MAX_CONSECUTIVE_FAILED_TRACKS = 3
        private const val INITIAL_PLAYBACK_GRACE_MS = 5_000L
        private const val DRIFT_RESYNC_COOLDOWN_MS = 8_000L
        private const val HOST_HEARTBEAT_INTERVAL_MS = 5_000L

        internal suspend fun resolveStreamRethrowingCancellation(
            block: suspend () -> Result<StreamSource>
        ): Result<StreamSource> {
            return try {
                val res = block()
                val failure = res.exceptionOrNull()
                if (failure is CancellationException) {
                    throw failure
                }
                res
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

        internal fun isTransientResolutionError(message: String?): Boolean {
            val lower = message?.lowercase().orEmpty()
            return lower.contains("403") ||
                lower.contains("410") ||
                lower.contains("429") ||
                lower.contains("not a bot") ||
                lower.contains("needs to be reloaded") ||
                lower.contains("timeout") ||
                lower.contains("timed out") ||
                lower.contains("network") ||
                lower.contains("connection") ||
                lower.contains("io") ||
                lower.contains("eof")
        }
    }
}
