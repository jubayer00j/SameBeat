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
import com.listen.samebeat.data.model.RoomPermissionPolicy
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
    private val sleepTimerManager: SleepTimerManager? = null,
    private val offlineDownloadManager: com.listen.samebeat.data.download.OfflineDownloadManager? = null,
    private val recentlyPlayedDao: com.listen.samebeat.data.local.RecentlyPlayedDao? = null,
    private val innerTubeClient: com.listen.samebeat.data.remote.InnerTubeClient? = null,
    private val likedSongsRepository: com.listen.samebeat.data.remote.LikedSongsRepository? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var service: SameBeatPlaybackService? = null
    private var exoPlayer: ExoPlayer? = null
    private var loadedTrackId: String? = null
    private var cachedSource: StreamSource? = null
    private var retryCountForCurrentTrack: Int = 0
    private var consecutiveFailedTracks: Int = 0
    private val failedClientsForCurrentTrack = mutableSetOf<StreamClientId>()
    private var newPipeMidSongRetryUsed: Boolean = false
    private var newPipeByteZeroRetryUsed: Boolean = false
    private var newPipeFreshReExtractUsed: Boolean = false

    private fun resetTrackRetryState() {
        retryCountForCurrentTrack = 0
        failedClientsForCurrentTrack.clear()
        newPipeMidSongRetryUsed = false
        newPipeByteZeroRetryUsed = false
        newPipeFreshReExtractUsed = false
    }

    private val loadGenerationCounter = AtomicLong(0L)
    @Volatile
    private var activeLoadGeneration: Long = 0L

    private var isResolvingStream: Boolean = false
    @Volatile
    private var isLocallyPausedBySleepTimer: Boolean = false

    @Volatile
    var isTrackLikedProvider: ((String) -> Boolean)? = null

    @Volatile
    var onToggleTrackLike: ((Track) -> Unit)? = null

    init {
        likedSongsRepository?.let { repo ->
            scope.launch {
                repo.likedTrackIds.collect {
                    service?.updatePlaybackNotification()
                }
            }
        }
    }

    fun isTrackLiked(videoId: String): Boolean {
        if (videoId.isBlank()) return false
        return likedSongsRepository?.isLiked(videoId)
            ?: (isTrackLikedProvider?.invoke(videoId) == true)
    }

    private fun resolveTrackFromPlayer(): Track? {
        val item = runCatching { exoPlayer?.currentMediaItem }.getOrNull() ?: return null
        val id = item.mediaId.trim()
        if (id.isBlank()) return null
        val meta = item.mediaMetadata
        return Track(
            id = id,
            title = meta.title?.toString().orEmpty().ifBlank { "Now Playing" },
            artist = meta.artist?.toString().orEmpty(),
            thumbUrl = meta.artworkUri?.toString().orEmpty(),
            durationMs = runCatching { exoPlayer?.duration?.takeIf { it > 0L } }.getOrNull() ?: 0L
        )
    }

    fun toggleCurrentTrackLike() {
        val track = roomSyncRepository.activeRoom.value?.currentTrack
            ?: _soloState.value.currentTrack
            ?: resolveTrackFromPlayer()
            ?: return
        val repo = likedSongsRepository
        if (repo != null) {
            repo.toggleLike(track) { msg ->
                _statusBanner.value = msg
            }
        } else {
            onToggleTrackLike?.invoke(track)
        }
    }

    fun notifyLikedStateChanged() {
        service?.updatePlaybackNotification()
    }
    private var trackLoadedWallMs: Long = 0L
    private var trackReadyWallMs: Long = 0L
    private var lastAutoResyncWallMs: Long = 0L
    private var lastHostHeartbeatWallMs: Long = 0L
    private var pendingRoomClockAnchorTrackId: String? = null
    private var preResolvedNextTrackId: String? = null
    private var lastAudioTrackSelected: Boolean = false
    private var lastSelectedAudioMime: String? = null
    private var lastPlaybackErrorMsg: String? = null
    @Volatile
    private var lastChunkErrorMsg: String? = null
    @Volatile
    private var lastChunkErrorByteOffset: Long? = null
    @Volatile
    private var lastChunkErrorHttpCode: Int? = null
    @Volatile
    private var lastChunkErrorCParam: String? = null
    @Volatile
    private var lastChunkErrorItag: String? = null
    private var lastKnownGoodPositionMs: Long = 0L
    private var lastKnownGoodPositionTrackId: String? = null
    private var lastAutoplaySeedTrackId: String? = null

    private fun nextLoadGeneration(): Long =
        loadGenerationCounter.incrementAndGet().also { activeLoadGeneration = it }

    private var driftJob: Job? = null
    private var resolveJob: Job? = null
    private var preResolveJob: Job? = null
    private var soloAutoplayJob: Job? = null
    private val soloAutoplayGeneration = AtomicLong(0L)
    private var roomAutoplayJob: Job? = null
    private val roomAutoplayGeneration = AtomicLong(0L)
    private var lastRoomAutoplaySeedTrackId: String? = null

    private fun invalidatePendingRoomAutoplay() {
        roomAutoplayGeneration.incrementAndGet()
        roomAutoplayJob?.cancel()
        roomAutoplayJob = null
        lastRoomAutoplaySeedTrackId = null
    }

    private fun invalidatePendingSoloAutoplay() {
        soloAutoplayGeneration.incrementAndGet()
        soloAutoplayJob?.cancel()
        soloAutoplayJob = null
        lastAutoplaySeedTrackId = null
        invalidatePendingRoomAutoplay()
    }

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

    private val _soloState = MutableStateFlow(SoloPlaybackState())
    val soloState: StateFlow<SoloPlaybackState> = _soloState.asStateFlow()

    init {
        sleepTimerManager?.setOnTimerFiredListener { pauseLocallyForSleepTimer() }
        observeRoomState()
        observeSoloState()
        observePreferences()
        startPositionAndDriftLoop()
    }

    private fun activeCurrentTrack(): Track? =
        roomSyncRepository.activeRoom.value?.currentTrack ?: _soloState.value.currentTrack

    private fun isRoomAuthority(room: RoomState): Boolean {
        if (room.members.size <= 1) return true
        val uid = currentUserUidProvider().trim()
        return uid.isNotBlank() && room.hostUid == uid
    }

    private fun canControlRoomPlayback(room: RoomState): Boolean =
        RoomPermissionPolicy.canControlPlayback(room, currentUserUidProvider().trim())

    private fun resolveKnownDurationMs(room: RoomState? = roomSyncRepository.activeRoom.value): Long {
        val exoDur = runCatching { exoPlayer?.duration?.takeIf { it > 0L } }.getOrNull()
        return exoDur
            ?: cachedSource?.durationMs?.takeIf { it > 0L }
            ?: room?.currentTrack?.durationMs?.takeIf { it > 0L }
            ?: _soloState.value.currentTrack?.durationMs?.takeIf { it > 0L }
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
        explicitPosMs: Long = 0L,
        preferRoomTargetWhenPlaying: Boolean = false
    ): Long {
        val knownDur = resolveKnownDurationMs(room)
        val liveExoPos = runCatching { exoPlayer?.currentPosition?.takeIf { it > 0L } }.getOrNull()
        val rememberedPos = lastKnownGoodPositionMs.takeIf { lastKnownGoodPositionTrackId == trackId && it > 0L }
        val localPos = explicitPosMs.takeIf { it > 0L }
            ?: liveExoPos
            ?: rememberedPos
            ?: _positionMs.value.coerceAtLeast(0L)

        val chosen = if (room != null && room.isPlaying &&
            (!isRoomAuthority(room) || localPos == 0L || preferRoomTargetWhenPlaying || trackReadyWallMs == 0L)
        ) {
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
        service.updatePlaybackNotification()
        val room = roomSyncRepository.activeRoom.value
        if (room != null) {
            syncPlayerToRoom(room)
        } else if (_soloState.value.currentTrack != null) {
            syncPlayerToSolo(_soloState.value)
        }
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
                cachedSource?.let { src ->
                    streamExtractor.recordPlaybackSuccess(src.clientId, src.audioUri.toString())
                }
                retryCountForCurrentTrack = 0
                consecutiveFailedTracks = 0
                lastPlaybackErrorMsg = PlaybackErrorRetentionPolicy.nextErrorOnPlaybackStateChanged(
                    currentError = lastPlaybackErrorMsg,
                    isReady = true,
                    isPlaying = true
                )
                lastChunkErrorMsg = null
                lastChunkErrorCParam = null
                lastChunkErrorByteOffset = null
                lastChunkErrorHttpCode = null
                if (room != null) {
                    maybePreResolveNextTrack(room)
                } else {
                    maybePreResolveNextSoloTrack(_soloState.value, forceOnQueueAdd = false)
                }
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

    // --- Solo Playback & Queue Controls (used when not in a Firebase room) ---

    fun playSoloTrackNow(track: Track) {
        isLocallyPausedBySleepTimer = false
        invalidatePendingSoloAutoplay()
        ensurePlaybackServiceStarted()
        val current = _soloState.value
        if (current.currentTrack?.id == track.id && track.id.isNotBlank()) {
            // Tapping the currently playing track restarts it cleanly from 0:00 and plays
            _positionMs.value = 0L
            lastKnownGoodPositionTrackId = track.id
            lastKnownGoodPositionMs = 0L
            val restarted = current.copy(currentTrack = track, isPlaying = true, positionMs = 0L)
            _soloState.value = restarted
            val player = exoPlayer
            if (player != null && loadedTrackId == track.id) {
                runCatching {
                    player.seekTo(0L)
                    player.playWhenReady = true
                    player.play()
                }
            } else {
                syncPlayerToSolo(restarted)
            }
            publishLiveStateAndDiagnostics()
            service?.updatePlaybackNotification()
            return
        }
        _soloState.value = SoloQueueManager.playNow(current, track)
    }

    fun addSoloTrackToQueue(track: Track, playNext: Boolean = false) {
        if (_soloState.value.currentTrack == null) {
            isLocallyPausedBySleepTimer = false
            ensurePlaybackServiceStarted()
        }
        _soloState.value = SoloQueueManager.addToQueue(_soloState.value, track, playNext)
    }

    fun removeSoloTrackFromQueueAt(index: Int) {
        _soloState.value = SoloQueueManager.removeFromQueueAt(_soloState.value, index)
    }

    fun removeSoloTrackFromQueue(trackId: String) {
        _soloState.value = SoloQueueManager.removeFromQueue(_soloState.value, trackId)
    }

    fun moveSoloTrackInQueue(fromIndex: Int, toIndex: Int) {
        _soloState.value = SoloQueueManager.moveInQueue(_soloState.value, fromIndex, toIndex)
    }

    fun shuffleSoloQueue() {
        _soloState.value = SoloQueueManager.shuffleQueue(_soloState.value)
    }

    fun clearSoloQueue() {
        invalidatePendingSoloAutoplay()
        _soloState.value = SoloQueueManager.clearQueue(_soloState.value)
    }

    fun restoreSoloQueue(previousQueue: List<Track>) {
        _soloState.value = SoloQueueManager.restoreQueue(_soloState.value, previousQueue)
    }

    fun toggleSoloAutoplay() {
        _soloState.value = _soloState.value.copy(autoplay = !_soloState.value.autoplay)
    }

    fun cycleSoloRepeatMode() {
        _soloState.value = _soloState.value.copy(repeatMode = _soloState.value.repeatMode.next())
    }

    fun playAllSolo(tracks: List<Track>, shuffle: Boolean) {
        if (tracks.isEmpty()) return
        invalidatePendingSoloAutoplay()
        isLocallyPausedBySleepTimer = false
        ensurePlaybackServiceStarted()
        _soloState.value = SoloQueueManager.playAll(_soloState.value, tracks, shuffle)
    }

    fun queueAllSolo(tracks: List<Track>) {
        if (tracks.isEmpty()) return
        if (_soloState.value.currentTrack == null) {
            isLocallyPausedBySleepTimer = false
            ensurePlaybackServiceStarted()
        }
        _soloState.value = SoloQueueManager.queueAll(_soloState.value, tracks)
    }

    /**
     * Captures live solo playback state (exact ExoPlayer position + queue) to seed a newly
     * created Firebase room without restarting the song from 0:00.
     */
    fun buildRoomSeedFromSolo(): RoomSeedPayload {
        val solo = _soloState.value
        val livePos = runCatching { exoPlayer?.currentPosition?.takeIf { it > 0L } }.getOrNull()
            ?: _positionMs.value.takeIf { it > 0L }
            ?: solo.positionMs
        val livePlaying = _isActuallyPlaying.value || solo.isPlaying
        return SoloQueueManager.toRoomSeed(
            state = solo,
            livePositionMs = livePos,
            liveIsPlaying = livePlaying
        )
    }

    fun togglePlayPause() {
        val room = roomSyncRepository.activeRoom.value
        if (room == null) {
            toggleSoloPlayPause()
            return
        }
        val track = room.currentTrack
        if (track == null) {
            _statusBanner.value = "Pick a song to start listening."
            return
        }
        val prefs = preferencesRepository.preferences.value
        val wasLocallySleepPaused = isLocallyPausedBySleepTimer
        if (!canControlRoomPlayback(room) && !(wasLocallySleepPaused && room.isPlaying)) {
            _statusBanner.value = RoomPermissionPolicy.RESTRICTED_PLAYBACK_MESSAGE
            return
        }
        val knownDur = resolveKnownDurationMs(room)
        val targetPos = roomSyncRepository.calculateTargetPositionMs(room, overrideDurationMs = knownDur)
        val clampedTargetPos = if (knownDur > 0L) targetPos.coerceIn(0L, knownDur) else targetPos.coerceAtLeast(0L)

        if (wasLocallySleepPaused) {
            isLocallyPausedBySleepTimer = false
            // Room kept playing for others while this user (host OR guest) was locally sleep-paused:
            // always seek to the room's current expected position before resuming playback or heartbeats.
            if (room.isPlaying && !prefs.remoteMode) {
                ensurePlaybackServiceStarted()
                val player = exoPlayer
                service?.applyRemoteModeVolume(false)
                _positionMs.value = clampedTargetPos
                lastKnownGoodPositionTrackId = track.id
                lastKnownGoodPositionMs = clampedTargetPos
                lastHostHeartbeatWallMs = System.currentTimeMillis()
                if (player != null && (player.playbackState == Player.STATE_IDLE || player.playbackState == Player.STATE_ENDED)) {
                    resetTrackRetryState()
                    streamExtractor.clearTrackCooldowns(track.id)
                    val gen = nextLoadGeneration()
                    resolveJob?.cancel()
                    resolveJob = scope.launch {
                        loadTrackStream(
                            track = track,
                            seekPositionMs = clampedTargetPos,
                            shouldPlayLocally = true,
                            bypassCache = false,
                            attemptNumber = 0,
                            requestGeneration = gen
                        )
                    }
                } else {
                    runCatching {
                        if (clampedTargetPos > 0L) {
                            player?.seekTo(clampedTargetPos)
                        }
                        player?.playWhenReady = true
                        player?.play()
                    }
                }
                publishLiveStateAndDiagnostics()
                service?.updatePlaybackNotification()
                return
            }
        }

        val currentlyPlaying = if (prefs.remoteMode) room.isPlaying else _isActuallyPlaying.value
        val nextPlaying = !currentlyPlaying
        val localPos = runCatching { exoPlayer?.currentPosition?.coerceAtLeast(0L) }.getOrNull() ?: _positionMs.value

        // If the room is ALREADY playing while local playback was paused (e.g. audio focus loss / local pause),
        // resume at the room's expected position instead of pushing a stale local position backwards.
        val effectiveResumePos = if (nextPlaying && room.isPlaying &&
            HostSyncGuard.decideHostHeartbeatAction(
                roomIsPlaying = true,
                localPositionMs = localPos,
                expectedRoomPositionMs = clampedTargetPos
            ) == HostSyncGuard.HostHeartbeatAction.RESYNC_HOST_TO_ROOM
        ) {
            clampedTargetPos
        } else {
            localPos
        }

        lastHostHeartbeatWallMs = System.currentTimeMillis()
        if (!(nextPlaying && room.isPlaying)) {
            roomSyncRepository.updatePlaybackState(
                isPlaying = nextPlaying,
                positionMs = effectiveResumePos,
                durationMs = knownDur
            )
        }
        if (nextPlaying) {
            ensurePlaybackServiceStarted()
            if (!prefs.remoteMode) {
                val player = exoPlayer
                service?.applyRemoteModeVolume(false)
                if (player != null && (player.playbackState == Player.STATE_IDLE || player.playbackState == Player.STATE_ENDED)) {
                    resetTrackRetryState()
                    streamExtractor.clearTrackCooldowns(track.id)
                    val gen = nextLoadGeneration()
                    resolveJob?.cancel()
                    resolveJob = scope.launch {
                        loadTrackStream(
                            track = track,
                            seekPositionMs = if (player.playbackState == Player.STATE_ENDED && !room.isPlaying) 0L else effectiveResumePos,
                            shouldPlayLocally = true,
                            bypassCache = true,
                            attemptNumber = 0,
                            requestGeneration = gen
                        )
                    }
                } else {
                    runCatching {
                        if (effectiveResumePos != localPos) {
                            player?.seekTo(effectiveResumePos)
                        }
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

    private fun toggleSoloPlayPause() {
        val solo = _soloState.value
        val track = solo.currentTrack ?: return
        invalidatePendingSoloAutoplay()
        isLocallyPausedBySleepTimer = false
        val nextPlaying = !_isActuallyPlaying.value
        val currentPos = runCatching { exoPlayer?.currentPosition?.coerceAtLeast(0L) }.getOrNull() ?: _positionMs.value
        _soloState.value = solo.copy(isPlaying = nextPlaying, positionMs = currentPos)

        if (nextPlaying) {
            ensurePlaybackServiceStarted()
            val player = exoPlayer
            service?.applyRemoteModeVolume(false)
            if (player != null && (player.playbackState == Player.STATE_IDLE || player.playbackState == Player.STATE_ENDED)) {
                resetTrackRetryState()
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
        val room = roomSyncRepository.activeRoom.value
        if (room == null) {
            val track = _soloState.value.currentTrack ?: return
            invalidatePendingSoloAutoplay()
            val clamped = positionMs.coerceAtLeast(0L)
            recordKnownGoodPosition(track.id, clamped)
            _positionMs.value = clamped
            _soloState.value = _soloState.value.copy(positionMs = clamped)
            runCatching { exoPlayer?.seekTo(clamped) }
            publishLiveStateAndDiagnostics()
            return
        }
        if (!canControlRoomPlayback(room)) {
            _statusBanner.value = RoomPermissionPolicy.RESTRICTED_PLAYBACK_MESSAGE
            return
        }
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
        invalidatePendingSoloAutoplay()
        isLocallyPausedBySleepTimer = false
        val room = roomSyncRepository.activeRoom.value
        if (room == null) {
            val nextSolo = SoloQueueManager.skipToNext(_soloState.value, fromTrackEnd = false)
            _soloState.value = nextSolo
            if (nextSolo.isPlaying && nextSolo.currentTrack != null) {
                ensurePlaybackServiceStarted()
            } else {
                runCatching { exoPlayer?.pause() }
            }
            publishLiveStateAndDiagnostics()
            return
        }
        if (!canControlRoomPlayback(room)) {
            _statusBanner.value = RoomPermissionPolicy.RESTRICTED_PLAYBACK_MESSAGE
            return
        }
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
            return
        }
        val room = roomSyncRepository.activeRoom.value
        if (room == null) {
            val prevSolo = SoloQueueManager.skipToPrevious(_soloState.value)
            _soloState.value = prevSolo
            if (prevSolo.currentTrack != null) {
                ensurePlaybackServiceStarted()
            }
            publishLiveStateAndDiagnostics()
            return
        }
        if (!canControlRoomPlayback(room)) {
            _statusBanner.value = RoomPermissionPolicy.RESTRICTED_PLAYBACK_MESSAGE
            return
        }
        roomSyncRepository.skipToPrevious()
    }

    fun onTrackEnded() {
        val endedTrackId = (roomSyncRepository.activeRoom.value?.currentTrack
            ?: _soloState.value.currentTrack)?.id ?: loadedTrackId.orEmpty()
        if (sleepTimerManager?.consumeEndOfTrackIfMatching(endedTrackId) == true) {
            // Sleep timer ("End of current track") fired on the bound track's natural end:
            // pause strictly locally, do NOT pause the room for others and do NOT leave the room.
            pauseLocallyForSleepTimer()
            return
        }
        val room = roomSyncRepository.activeRoom.value
        if (room == null) {
            val solo = _soloState.value
            val current = solo.currentTrack
            if (solo.repeatMode == RepeatMode.TRACK && current != null) {
                runCatching {
                    exoPlayer?.seekTo(0L)
                    exoPlayer?.playWhenReady = true
                    exoPlayer?.play()
                }
                _positionMs.value = 0L
                _soloState.value = solo.copy(positionMs = 0L, isPlaying = true)
                publishLiveStateAndDiagnostics()
                return
            }

            if (solo.queue.isNotEmpty() || solo.repeatMode == RepeatMode.QUEUE) {
                lastAutoplaySeedTrackId = null
                val nextSolo = SoloQueueManager.skipToNext(solo, fromTrackEnd = true)
                _soloState.value = nextSolo
                if (!nextSolo.isPlaying) {
                    runCatching { exoPlayer?.pause() }
                }
                publishLiveStateAndDiagnostics()
                return
            }

            // Solo queue is empty & repeat is OFF: trigger Solo Autoplay if enabled
            if (solo.autoplay && current != null && current.id.isNotBlank() &&
                innerTubeClient != null && lastAutoplaySeedTrackId != current.id
            ) {
                lastAutoplaySeedTrackId = current.id
                val capturedToken = soloAutoplayGeneration.incrementAndGet()
                val endedPosMs = runCatching { exoPlayer?.currentPosition?.coerceAtLeast(0L) }.getOrNull()
                    ?: _positionMs.value
                runCatching { exoPlayer?.pause() }
                soloAutoplayJob?.cancel()
                soloAutoplayJob = scope.launch {
                    val result = try {
                        innerTubeClient.fetchRelatedTracks(current.id)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        Result.failure(e)
                    }

                    val inRoomNow = roomSyncRepository.activeRoom.value != null
                    val latestSolo = _soloState.value
                    val livePosNow = runCatching { exoPlayer?.currentPosition?.coerceAtLeast(0L) }.getOrNull()
                        ?: _positionMs.value
                    val soughtBack = endedPosMs > 3_000L && livePosNow < (endedPosMs - 3_000L)
                    val userPausedOrIntervened = !latestSolo.isPlaying || soughtBack

                    val decision = SoloAutoplayGuard.decideCompletionAction(
                        capturedToken = capturedToken,
                        currentToken = soloAutoplayGeneration.get(),
                        inRoom = inRoomNow,
                        autoplayEnabled = latestSolo.autoplay,
                        seedTrackId = current.id,
                        currentTrackId = latestSolo.currentTrack?.id,
                        queueIsEmpty = latestSolo.queue.isEmpty(),
                        userPausedOrSeekingBack = userPausedOrIntervened
                    )
                    if (decision == SoloAutoplayGuard.CompletionAction.DISCARD) {
                        return@launch
                    }

                    val candidates = result.getOrNull().orEmpty()
                    val updated = SoloQueueManager.applyAutoplayTracks(latestSolo, candidates)
                    if (updated.isPlaying && updated.currentTrack?.id != current.id) {
                        lastAutoplaySeedTrackId = null
                        _soloState.value = updated
                    } else {
                        _soloState.value = latestSolo.copy(isPlaying = false, positionMs = 0L)
                        runCatching { exoPlayer?.pause() }
                        _statusBanner.value = "Autoplay couldn't find related tracks"
                    }
                    publishLiveStateAndDiagnostics()
                }
                publishLiveStateAndDiagnostics()
                return
            }

            // Autoplay OFF (or already attempted for this seed track) -> stop cleanly
            _soloState.value = solo.copy(isPlaying = false, positionMs = 0L)
            runCatching { exoPlayer?.pause() }
            publishLiveStateAndDiagnostics()
            return
        }
        val roomCurrent = room.currentTrack
        val isHost = isRoomAuthority(room)
        val canControl = canControlRoomPlayback(room)
        if (room.queue.isNotEmpty() || room.repeatMode != RepeatMode.OFF) {
            if (canControl) {
                lastRoomAutoplaySeedTrackId = null
                roomSyncRepository.skipToNext()
            } else {
                // Restricted listener waits cleanly for host/allowed controller sync.
                runCatching { exoPlayer?.pause() }
            }
        } else if (
            innerTubeClient != null &&
            RoomAutoplayPolicy.shouldFetchRelated(
                isHost = isHost,
                autoplayEnabled = room.autoplay,
                queueIsEmpty = room.queue.isEmpty(),
                repeatMode = room.repeatMode,
                currentTrackId = roomCurrent?.id,
                lastSeedTrackId = lastRoomAutoplaySeedTrackId
            ) &&
            roomCurrent != null
        ) {
            val capturedCode = room.code
            val seedId = roomCurrent.id
            lastRoomAutoplaySeedTrackId = seedId
            val capturedToken = roomAutoplayGeneration.incrementAndGet()
            runCatching { exoPlayer?.pause() }
            roomAutoplayJob?.cancel()
            roomAutoplayJob = scope.launch {
                val result = try {
                    innerTubeClient.fetchRelatedTracks(seedId)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    Result.failure(e)
                }
                val latestRoom = roomSyncRepository.activeRoom.value ?: return@launch
                if (capturedToken != roomAutoplayGeneration.get()) return@launch
                if (latestRoom.code != capturedCode) return@launch
                if (!isRoomAuthority(latestRoom) || !latestRoom.autoplay || latestRoom.queue.isNotEmpty()) return@launch
                if (latestRoom.repeatMode != RepeatMode.OFF || latestRoom.currentTrack?.id != seedId) return@launch

                val candidates = result.getOrNull().orEmpty()
                    .filter { it.id.isNotBlank() && it.id != seedId }
                    .distinctBy { it.id }
                    .take(10)
                if (candidates.isNotEmpty()) {
                    lastRoomAutoplaySeedTrackId = null
                    roomSyncRepository.applyAutoplayTracks(
                        nextTrack = candidates.first(),
                        upcomingQueue = candidates.drop(1)
                    )
                } else {
                    roomSyncRepository.updatePlaybackState(
                        isPlaying = false,
                        positionMs = 0L,
                        durationMs = resolveKnownDurationMs(latestRoom)
                    )
                    _statusBanner.value = "Autoplay couldn't find related tracks"
                }
                publishLiveStateAndDiagnostics()
            }
        } else if (!isHost && room.autoplay && room.queue.isEmpty() && room.repeatMode == RepeatMode.OFF) {
            // Non-host waits cleanly for the host to fetch related tracks and push to RTDB.
            runCatching { exoPlayer?.pause() }
        } else if (canControl) {
            roomSyncRepository.updatePlaybackState(
                isPlaying = false,
                positionMs = 0L,
                durationMs = resolveKnownDurationMs(room)
            )
        } else {
            runCatching { exoPlayer?.pause() }
        }
        publishLiveStateAndDiagnostics()
    }

    fun onChunkError(details: ChunkErrorDetails) {
        lastChunkErrorMsg = details.toConciseSummary()
        lastChunkErrorByteOffset = details.byteOffset
        lastChunkErrorHttpCode = details.httpStatusCode
        lastChunkErrorCParam = details.cParam
        lastChunkErrorItag = details.itag.takeIf { it.isNotBlank() }
        scope.launch {
            publishLiveStateAndDiagnostics()
        }
    }

    /**
     * Automatic silent recovery on HTTP 403 / 410 / 416 / IO timeout / unsupported audio track:
     * Gives NewPipeExtractor one immediate ~400ms fresh retry (preferring an alternate audio format
     * and fresh connection) on byte-0 403/410 BEFORE tripping the `c=VISIONOS` breaker or falling
     * back to other clients. Otherwise trips the breaker, evicts partial SimpleCache spans
     * (`"${track.id}_a"`), excludes the failing client, suppresses dead `IDLE` error state while
     * fallback clients remain, and preserves `roomSync` target position and `isPlaying`.
     */
    fun onPlayerError(errorInfo: PlaybackErrorInfo) {
        val chunkSummary = lastChunkErrorMsg
        val failedByteOffset = lastChunkErrorByteOffset
        val failedCParam = lastChunkErrorCParam
        val effectiveHttpStatus = errorInfo.httpStatusCode ?: lastChunkErrorHttpCode
        val combinedMessage = if (!chunkSummary.isNullOrBlank() && !errorInfo.message.contains("chunkErr=")) {
            "${errorInfo.message} ($chunkSummary)"
        } else {
            errorInfo.message
        }
        val room = roomSyncRepository.activeRoom.value
        val track = room?.currentTrack ?: _soloState.value.currentTrack
        val failedClient = cachedSource?.clientId
        val failedUrl = cachedSource?.audioUri?.toString()
        val failedItag = lastChunkErrorItag ?: failedUrl?.let { GoogleVideoChunkHelper.extractQueryParam(it, "itag") }
        val isHttpAccessDenied = effectiveHttpStatus == 403 || effectiveHttpStatus == 410
        val isByteZero = failedByteOffset == 0L || errorInfo.savedPositionMs <= 0L

        if (track != null) {
            // Evict any partial/corrupt SimpleCache spans (byte-0 or mid-song ~0:32) before retrying
            MediaCacheManager.evictCacheKey(context, "${track.id}_a")
        }

        val isVisionOs = GoogleVideoChunkHelper.isVisionOsClientParam(failedCParam) ||
            (!failedUrl.isNullOrBlank() && GoogleVideoChunkHelper.isVisionOsUrl(failedUrl))
        val willTripVisionOs = isVisionOs && effectiveHttpStatus == 403 && isByteZero &&
            (failedClient != StreamClientId.NEWPIPE_WEB || newPipeByteZeroRetryUsed)
        val prospectiveExcluded = if (failedClient != null && failedClient != StreamClientId.DIRECT_URL) {
            failedClientsForCurrentTrack + failedClient
        } else {
            failedClientsForCurrentTrack.toSet()
        }

        val allowByteZeroNewPipeRetry = failedClient == StreamClientId.NEWPIPE_WEB &&
            isHttpAccessDenied &&
            isByteZero &&
            !newPipeByteZeroRetryUsed
        val allowFreshReExtractFallback = failedClient == StreamClientId.NEWPIPE_WEB &&
            isHttpAccessDenied &&
            !newPipeFreshReExtractUsed
        val hasRemainingClients = allowByteZeroNewPipeRetry || allowFreshReExtractFallback ||
            com.listen.samebeat.data.stream.YouTubeStreamExtractor
                .buildOrderedClientPlan(
                    preferredClient = null,
                    excludedClients = prospectiveExcluded,
                    hasAuthCookies = streamExtractor.hasAuthCookies(),
                    preferAuthenticatedFallback = true,
                    visionOsCircuitOpen = streamExtractor.isVisionOsBlocked() || willTripVisionOs
                )
                .isNotEmpty()

        val decision = ByteZeroPlaybackRecoveryPolicy.decide(
            failedClient = failedClient,
            failedUrl = failedUrl,
            failedCParam = failedCParam,
            effectiveHttpStatus = effectiveHttpStatus,
            isRecoverableIo = errorInfo.isRecoverableIo,
            savedPositionMs = errorInfo.savedPositionMs,
            failedByteOffset = failedByteOffset,
            alreadyRetriedNewPipeMidSong = newPipeMidSongRetryUsed,
            retryCountSoFar = retryCountForCurrentTrack,
            maxSilentRetries = MAX_SILENT_RETRIES,
            hasRemainingFallbackClients = hasRemainingClients,
            alreadyRetriedNewPipeByteZero = newPipeByteZeroRetryUsed
        )

        if (decision.shouldTripVisionOsCircuitBreaker) {
            streamExtractor.tripVisionOsCircuitBreaker("HTTP 403 @ byte 0 (c=VISIONOS)")
        }
        if (decision.shouldEvictHttpConnections) {
            PlaybackHttpClient.evictAllConnections()
        }

        if (track != null && failedClient != null && failedClient != StreamClientId.DIRECT_URL) {
            if (decision.shouldAllowFreshSameClientRetry) {
                if (isByteZero) {
                    newPipeByteZeroRetryUsed = true
                } else {
                    newPipeMidSongRetryUsed = true
                }
                streamExtractor.invalidateCache(track.id)
            } else if (decision.shouldExcludeFailedClient) {
                failedClientsForCurrentTrack.add(failedClient)
                if (isHttpAccessDenied) {
                    streamExtractor.blacklistClientForTrack(track.id, failedClient)
                } else {
                    streamExtractor.invalidateCache(track.id)
                }
            }
        } else if (track != null) {
            streamExtractor.invalidateCache(track.id)
        }

        if (track != null && decision.shouldRetrySilently) {
            val resumePositionMs = computeResumePositionMs(
                room = room,
                trackId = track.id,
                explicitPosMs = errorInfo.savedPositionMs,
                preferRoomTargetWhenPlaying = isByteZero
            )
            recordKnownGoodPosition(track.id, resumePositionMs)
            _positionMs.value = resumePositionMs
            retryCountForCurrentTrack += 1
            val currentRetry = retryCountForCurrentTrack

            // Only reset local exclusion set for transient network errors (never un-blacklist 403/410 clients)
            if (!hasRemainingClients && !isHttpAccessDenied) {
                failedClientsForCurrentTrack.clear()
            }

            // Suppress dead IDLE state during silent fallback recovery while preserving Last Error in Diagnostics
            if (decision.suppressDeadErrorState) {
                cachedSource = null
            }
            lastPlaybackErrorMsg = PlaybackErrorRetentionPolicy.nextErrorOnSilentRecovery(
                currentError = lastPlaybackErrorMsg,
                newError = combinedMessage
            )
            isResolvingStream = true
            Log.i(
                TAG,
                "[SameBeatPlayback] Silent recovery #$currentRetry/$MAX_SILENT_RETRIES " +
                    "track=${track.id} http=$effectiveHttpStatus c=${failedCParam.orEmpty()} " +
                    "byteOffset=$failedByteOffset sameClientRetry=${decision.shouldAllowFreshSameClientRetry} " +
                    "altFmt=${decision.preferAlternateAudioFormat} avoidItag=${failedItag.orEmpty()} " +
                    "visionOsTripped=${decision.shouldTripVisionOsCircuitBreaker} " +
                    "delayMs=${decision.retryDelayMs} resumePosMs=$resumePositionMs " +
                    "excluded=${failedClientsForCurrentTrack.map { it.label }} err=$combinedMessage"
            )
            publishLiveStateAndDiagnostics()

            val gen = nextLoadGeneration()
            resolveJob?.cancel()
            resolveJob = scope.launch {
                try {
                    if (gen != activeLoadGeneration) return@launch
                    isResolvingStream = true
                    publishLiveStateAndDiagnostics()
                    if (decision.retryDelayMs > 0L) {
                        delay(decision.retryDelayMs)
                    }
                    if (gen != activeLoadGeneration) return@launch
                    val latestRoom = roomSyncRepository.activeRoom.value
                    val latestTrack = latestRoom?.currentTrack ?: _soloState.value.currentTrack ?: return@launch
                    if (latestTrack.id != track.id) return@launch

                    val latestResumePos = computeResumePositionMs(
                        room = latestRoom,
                        trackId = latestTrack.id,
                        explicitPosMs = resumePositionMs,
                        preferRoomTargetWhenPlaying = isByteZero
                    )
                    val shouldPlayLocally = if (latestRoom != null) {
                        latestRoom.isPlaying && !preferencesRepository.preferences.value.remoteMode && !isLocallyPausedBySleepTimer
                    } else {
                        _soloState.value.isPlaying && !isLocallyPausedBySleepTimer
                    }
                    loadTrackStream(
                        track = latestTrack,
                        seekPositionMs = latestResumePos,
                        shouldPlayLocally = shouldPlayLocally,
                        bypassCache = true,
                        attemptNumber = currentRetry,
                        requestGeneration = gen,
                        preferAlternateAudioFormat = decision.preferAlternateAudioFormat,
                        avoidAudioItag = if (decision.preferAlternateAudioFormat) failedItag else null,
                        allowNewPipeFreshReExtract = !newPipeFreshReExtractUsed && !decision.shouldAllowFreshSameClientRetry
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

        lastPlaybackErrorMsg = combinedMessage
        isResolvingStream = false
        _isBuffering.value = false
        service?.resetPlayerCleanly()
        publishLiveStateAndDiagnostics()
        handleTerminalPlaybackFailure(room, track, combinedMessage)
    }

    private fun handleTerminalPlaybackFailure(room: RoomState?, track: Track?, reason: String) {
        isResolvingStream = false
        _isBuffering.value = false
        lastPlaybackErrorMsg = reason
        consecutiveFailedTracks += 1
        val trackTitle = track?.title ?: "Track"
        val isNetworkBotBlocked = PlaybackErrorFormatter.isVpnOrNetworkBotBlockError(reason)
        val conciseReason = PlaybackErrorFormatter.formatUserFacingFailureReason(reason)
        Log.w(
            TAG,
            "[SameBeatPlayback] Terminal failure (#$consecutiveFailedTracks) track=${track?.id} botBlocked=$isNetworkBotBlocked reason=$reason"
        )
        val allowAutoSkip = AutoSkipPolicy.shouldAutoSkip(
            inRoom = room != null,
            roomHostSkipUnavailable = room?.hostSettings?.skipUnavailableTracks ?: true,
            userDefaultSkipUnavailable = preferencesRepository.preferences.value.defaultSkipUnavailable,
            hasQueuedTracks = if (room != null) room.queue.isNotEmpty() else _soloState.value.queue.isNotEmpty(),
            consecutiveFailedTracks = consecutiveFailedTracks,
            maxConsecutiveFailedTracks = MAX_CONSECUTIVE_FAILED_TRACKS,
            isNetworkBotBlocked = isNetworkBotBlocked
        )
        if (allowAutoSkip && room != null) {
            _statusBanner.value = "Skipped \"$trackTitle\" — $conciseReason"
            roomSyncRepository.skipToNext()
        } else if (allowAutoSkip) {
            _statusBanner.value = "Skipped \"$trackTitle\" — $conciseReason"
            _soloState.value = SoloQueueManager.skipToNext(_soloState.value, fromTrackEnd = false)
        } else {
            consecutiveFailedTracks = 0
            service?.resetPlayerCleanly()
            _statusBanner.value = if (isNetworkBotBlocked) {
                conciseReason
            } else {
                "Couldn't play \"$trackTitle\": $conciseReason"
            }
            if (room != null) {
                roomSyncRepository.updatePlaybackState(
                    isPlaying = false,
                    positionMs = _positionMs.value,
                    durationMs = resolveKnownDurationMs(room)
                )
            } else {
                _soloState.value = _soloState.value.copy(isPlaying = false)
            }
        }
        publishLiveStateAndDiagnostics()
    }

    fun stopAndLeaveRoom(explicitUid: String? = null, continueInSolo: Boolean = false) {
        isLocallyPausedBySleepTimer = false
        val room = roomSyncRepository.activeRoom.value
        val hasTrack = room?.currentTrack != null

        if (room != null && hasTrack) {
            val livePos = runCatching { exoPlayer?.currentPosition?.takeIf { it > 0L } }.getOrNull()
                ?: _positionMs.value
            val wasPlaying = _isActuallyPlaying.value || room.isPlaying
            val keepPlaying = continueInSolo && wasPlaying
            _soloState.value = SoloQueueManager.fromRoomState(
                room = room,
                livePositionMs = livePos,
                keepPlaying = keepPlaying
            )
            if (!keepPlaying) {
                runCatching {
                    exoPlayer?.playWhenReady = false
                    exoPlayer?.pause()
                }
            }
        } else {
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
        }

        publishLiveStateAndDiagnostics()
        scope.launch {
            roomSyncRepository.leaveRoom(explicitUid)
        }
    }

    fun handleRemovedFromRoom() {
        roomAutoplayGeneration.incrementAndGet()
        roomAutoplayJob?.cancel()
        roomAutoplayJob = null
        lastRoomAutoplaySeedTrackId = null
        isLocallyPausedBySleepTimer = false
        nextLoadGeneration()
        resolveJob?.cancel()
        preResolveJob?.cancel()
        isResolvingStream = false
        _isBuffering.value = false
        runCatching {
            exoPlayer?.playWhenReady = false
            exoPlayer?.pause()
        }
        service?.resetPlayerCleanly()
        clearLoadedTrackState()
        _positionMs.value = 0L
        _durationMs.value = 0L
        service?.stopForegroundSafely()
        publishLiveStateAndDiagnostics()
    }

    fun clearStatusBanner() {
        _statusBanner.value = null
    }

    private fun clearLoadedTrackState() {
        nextLoadGeneration()
        loadedTrackId = null
        cachedSource = null
        resetTrackRetryState()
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
                    val solo = _soloState.value
                    if (solo.currentTrack != null) {
                        // Room ended/left with solo state preserved: transition cleanly without killing ExoPlayer
                        syncPlayerToSolo(solo)
                        publishLiveStateAndDiagnostics()
                        service?.updatePlaybackNotification()
                        return@collectLatest
                    }
                    resolveJob?.cancel()
                    preResolveJob?.cancel()
                    service?.resetPlayerCleanly()
                    clearLoadedTrackState()
                    _positionMs.value = 0L
                    _durationMs.value = 0L
                    publishLiveStateAndDiagnostics()
                    return@collectLatest
                }
                invalidatePendingSoloAutoplay()
                val track = room.currentTrack
                if (track != null && track.durationMs > 0L && _durationMs.value == 0L) {
                    _durationMs.value = track.durationMs
                }
                ensurePlaybackServiceStarted()
                if (track != null) {
                    syncPlayerToRoom(room)
                    maybePreResolveNextTrack(room, forceOnQueueAdd = true)
                } else {
                    if (!loadedTrackId.isNullOrBlank()) {
                        sleepTimerManager?.handleTrackTransition(
                            previousTrackKey = loadedTrackId,
                            newTrackKey = null,
                            previousPositionMs = _positionMs.value,
                            previousDurationMs = _durationMs.value
                        )
                    }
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

    private fun observeSoloState() {
        scope.launch {
            _soloState.collectLatest { solo ->
                if (roomSyncRepository.activeRoom.value != null) return@collectLatest
                val track = solo.currentTrack
                if (track == null) {
                    if (!loadedTrackId.isNullOrBlank()) {
                        sleepTimerManager?.handleTrackTransition(
                            previousTrackKey = loadedTrackId,
                            newTrackKey = null,
                            previousPositionMs = _positionMs.value,
                            previousDurationMs = _durationMs.value
                        )
                    }
                    resolveJob?.cancel()
                    preResolveJob?.cancel()
                    service?.resetPlayerCleanly()
                    clearLoadedTrackState()
                    _positionMs.value = 0L
                    _durationMs.value = 0L
                    publishLiveStateAndDiagnostics()
                    return@collectLatest
                }
                if (track.durationMs > 0L && _durationMs.value == 0L) {
                    _durationMs.value = track.durationMs
                }
                ensurePlaybackServiceStarted()
                syncPlayerToSolo(solo)
                maybePreResolveNextSoloTrack(solo, forceOnQueueAdd = true)
                publishLiveStateAndDiagnostics()
                service?.updatePlaybackNotification()
            }
        }
    }

    private fun syncPlayerToSolo(solo: SoloPlaybackState) {
        val track = solo.currentTrack ?: return
        if (track.id.isBlank()) return
        val player = exoPlayer ?: return

        val activeMediaId = runCatching { player.currentMediaItem?.mediaId }.getOrNull()
        val activeState = runCatching { player.playbackState }.getOrDefault(Player.STATE_IDLE)
        if (activeMediaId == track.id && (activeState == Player.STATE_READY || activeState == Player.STATE_BUFFERING)) {
            if (loadedTrackId != track.id) {
                loadedTrackId = track.id
            }
        }

        if (loadedTrackId != track.id) {
            if (!loadedTrackId.isNullOrBlank()) {
                val prevPos = runCatching { player.currentPosition.coerceAtLeast(0L) }.getOrDefault(_positionMs.value)
                val prevDur = _durationMs.value
                val shouldPause = sleepTimerManager?.handleTrackTransition(
                    previousTrackKey = loadedTrackId,
                    newTrackKey = track.id,
                    previousPositionMs = prevPos,
                    previousDurationMs = prevDur
                ) == true
                if (shouldPause) {
                    isLocallyPausedBySleepTimer = true
                }
            }
            val initialSeekPos = solo.positionMs.coerceAtLeast(0L)
            lastKnownGoodPositionTrackId = track.id
            lastKnownGoodPositionMs = initialSeekPos
            resetTrackRetryState()
            streamExtractor.clearTrackCooldowns(track.id)
            cachedSource = null
            lastPlaybackErrorMsg = PlaybackErrorRetentionPolicy.nextErrorOnResolvingEntry(lastPlaybackErrorMsg)
            lastAudioTrackSelected = false
            lastSelectedAudioMime = null
            streamExtractor.resetDiagnostics()
            trackReadyWallMs = 0L
            trackLoadedWallMs = System.currentTimeMillis()
            pendingRoomClockAnchorTrackId = null
            _durationMs.value = track.durationMs.coerceAtLeast(0L)
            _positionMs.value = initialSeekPos
            service?.resetPlayerCleanly()
            publishLiveStateAndDiagnostics()

            loadedTrackId = track.id
            val gen = nextLoadGeneration()
            resolveJob?.cancel()
            resolveJob = scope.launch {
                loadTrackStream(
                    track = track,
                    seekPositionMs = initialSeekPos,
                    shouldPlayLocally = solo.isPlaying && !isLocallyPausedBySleepTimer,
                    bypassCache = false,
                    attemptNumber = 0,
                    requestGeneration = gen
                )
            }
        } else {
            runCatching {
                val shouldPlayLocally = solo.isPlaying && !isLocallyPausedBySleepTimer
                service?.applyRemoteModeVolume(false)
                if (player.playWhenReady != shouldPlayLocally) {
                    player.playWhenReady = shouldPlayLocally
                }
            }
        }
    }

    private fun maybePreResolveNextSoloTrack(solo: SoloPlaybackState, forceOnQueueAdd: Boolean) {
        val nextTrack = solo.queue.firstOrNull() ?: return
        val isPlayingNow = runCatching {
            exoPlayer?.playbackState == Player.STATE_READY && exoPlayer?.isPlaying == true
        }.getOrDefault(false)
        if (!PreResolvePolicy.shouldPreResolveNextTrack(
                isCurrentlyPlaying = isPlayingNow,
                isResolvingCurrentTrack = isResolvingStream,
                currentTrackId = solo.currentTrack?.id,
                nextTrackId = nextTrack.id,
                alreadyPreResolvedTrackId = preResolvedNextTrackId
            )
        ) return
        preResolvedNextTrackId = nextTrack.id
        preResolveJob?.cancel()
        preResolveJob = scope.launch(Dispatchers.IO) {
            try {
                if (offlineDownloadManager?.resolveOfflinePlaybackDecision(nextTrack.id)
                    is com.listen.samebeat.data.download.OfflinePlaybackDecision.PlayLocalFile
                ) {
                    return@launch
                }
                val prefs = preferencesRepository.preferences.value
                Log.d(TAG, "[SameBeatPlayback] Pre-resolving next solo track=${nextTrack.id} (${nextTrack.title}) [no-WebView]")
                resolveStreamRethrowingCancellation {
                    streamExtractor.resolve(
                        track = nextTrack,
                        dataSaver = prefs.dataSaver,
                        excludedClients = emptySet(),
                        bypassCache = false,
                        allowWebView = false,
                        recordDiagnostics = false
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                // Best-effort pre-resolve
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
            if (!loadedTrackId.isNullOrBlank()) {
                val prevPos = runCatching { player.currentPosition.coerceAtLeast(0L) }.getOrDefault(_positionMs.value)
                val prevDur = _durationMs.value
                val shouldPause = sleepTimerManager?.handleTrackTransition(
                    previousTrackKey = loadedTrackId,
                    newTrackKey = track.id,
                    previousPositionMs = prevPos,
                    previousDurationMs = prevDur
                ) == true
                if (shouldPause) {
                    isLocallyPausedBySleepTimer = true
                }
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

            resetTrackRetryState()
            streamExtractor.clearTrackCooldowns(track.id)
            cachedSource = null
            lastPlaybackErrorMsg = PlaybackErrorRetentionPolicy.nextErrorOnResolvingEntry(lastPlaybackErrorMsg)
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
        val isPlayingNow = runCatching {
            exoPlayer?.playbackState == Player.STATE_READY && exoPlayer?.isPlaying == true
        }.getOrDefault(false)
        if (!PreResolvePolicy.shouldPreResolveNextTrack(
                isCurrentlyPlaying = isPlayingNow,
                isResolvingCurrentTrack = isResolvingStream,
                currentTrackId = room.currentTrack?.id,
                nextTrackId = nextTrack.id,
                alreadyPreResolvedTrackId = preResolvedNextTrackId
            )
        ) return

        preResolvedNextTrackId = nextTrack.id
        val dataSaver = preferencesRepository.preferences.value.dataSaver

        preResolveJob?.cancel()
        preResolveJob = scope.launch(Dispatchers.IO) {
            try {
                if (offlineDownloadManager?.resolveOfflinePlaybackDecision(nextTrack.id)
                    is com.listen.samebeat.data.download.OfflinePlaybackDecision.PlayLocalFile
                ) {
                    return@launch
                }
                Log.d(TAG, "[SameBeatPlayback] Pre-resolving next track=${nextTrack.id} (${nextTrack.title}) [no-WebView]")
                resolveStreamRethrowingCancellation {
                    streamExtractor.resolve(
                        track = nextTrack,
                        dataSaver = dataSaver,
                        excludedClients = emptySet(),
                        bypassCache = false,
                        allowWebView = false,
                        recordDiagnostics = false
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
        requestGeneration: Long,
        preferAlternateAudioFormat: Boolean = false,
        avoidAudioItag: String? = null,
        allowNewPipeFreshReExtract: Boolean = !newPipeFreshReExtractUsed
    ) {
        if (requestGeneration != activeLoadGeneration) return
        val liveService = service ?: return
        val prefs = preferencesRepository.preferences.value

        // Offline-first playback: check downloaded_tracks before making ANY network/StreamExtractor call
        if (attemptNumber == 0 && offlineDownloadManager != null) {
            val offlineDecision = offlineDownloadManager.resolveOfflinePlaybackDecision(track.id)
            if (requestGeneration != activeLoadGeneration || activeCurrentTrack()?.id != track.id) {
                return
            }
            when (offlineDecision) {
                is com.listen.samebeat.data.download.OfflinePlaybackDecision.PlayLocalFile -> {
                    val localFile = java.io.File(offlineDecision.localPath)
                    val localUri = Uri.fromFile(localFile)
                    val localSource = StreamSource(
                        trackId = track.id,
                        audioUri = localUri,
                        durationMs = track.durationMs,
                        mimeType = offlineDecision.mimeType,
                        clientId = StreamClientId.DIRECT_URL,
                        probeHttpCode = 200
                    )
                    cachedSource = localSource
                    lastSelectedAudioMime = offlineDecision.mimeType
                    val artUri = track.thumbUrl.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                        ?.let { runCatching { Uri.parse(it) }.getOrNull() }
                    val metadata = MediaMetadata.Builder()
                        .setTitle(track.title.ifBlank { "SameBeat" })
                        .setArtist(track.artist.ifBlank { "Unknown Artist" })
                        .setArtworkUri(artUri)
                        .build()
                    val item = MediaItem.Builder()
                        .setMediaId(track.id)
                        .setUri(localUri)
                        .setMediaMetadata(metadata)
                        .build()
                    trackLoadedWallMs = System.currentTimeMillis()
                    trackReadyWallMs = 0L
                    lastAutoResyncWallMs = System.currentTimeMillis()
                    val effectiveRemoteMode = roomSyncRepository.activeRoom.value != null && prefs.remoteMode
                    runCatching {
                        liveService.loadMediaWithHeaders(
                            mediaItem = item,
                            userAgent = "",
                            headers = emptyMap(),
                            seekPositionMs = seekPositionMs,
                            playWhenReady = shouldPlayLocally,
                            remoteMode = effectiveRemoteMode
                        )
                    }.onFailure { err ->
                        if (err is CancellationException) throw err
                        if (requestGeneration != activeLoadGeneration) return@onFailure
                        loadedTrackId = null
                        handleTerminalPlaybackFailure(
                            roomSyncRepository.activeRoom.value,
                            track,
                            err.localizedMessage ?: "Offline playback failed"
                        )
                    }
                    publishLiveStateAndDiagnostics()
                    recordTrackPlayedLocally(track, track.durationMs)
                    return
                }
                is com.listen.samebeat.data.download.OfflinePlaybackDecision.FallbackOnline -> {
                    if (offlineDecision.sdCardUnavailable && !offlineDecision.reason.isNullOrBlank()) {
                        _statusBanner.value = offlineDecision.reason
                    }
                }
            }
        }

        val resolved = try {
            isResolvingStream = true
            cachedSource = null
            if (attemptNumber == 0) {
                lastSelectedAudioMime = null
                lastChunkErrorCParam = null
                lastChunkErrorItag = null
                lastChunkErrorByteOffset = null
                lastChunkErrorHttpCode = null
                streamExtractor.resetDiagnostics()
            } else {
                lastChunkErrorCParam = null
                lastChunkErrorItag = null
                lastChunkErrorByteOffset = null
                lastChunkErrorHttpCode = null
            }
            lastPlaybackErrorMsg = PlaybackErrorRetentionPolicy.nextErrorOnResolvingEntry(lastPlaybackErrorMsg)
            publishLiveStateAndDiagnostics()
            resolveStreamRethrowingCancellation {
                streamExtractor.resolve(
                    track = track,
                    dataSaver = prefs.dataSaver,
                    excludedClients = failedClientsForCurrentTrack.toSet(),
                    bypassCache = bypassCache,
                    allowNewPipeFreshReExtract = allowNewPipeFreshReExtract,
                    preferAlternateAudioFormat = preferAlternateAudioFormat,
                    avoidAudioItag = avoidAudioItag
                )
            }
        } finally {
            if (requestGeneration == activeLoadGeneration) {
                isResolvingStream = false
            }
        }

        // Guard: superseded or cancelled generation must NEVER overwrite active track state/diagnostics
        if (requestGeneration != activeLoadGeneration ||
            activeCurrentTrack()?.id != track.id
        ) {
            return
        }

        resolved.onSuccess { source ->
            if (source.clientId == StreamClientId.NEWPIPE_WEB &&
                StreamClientId.NEWPIPE_WEB in failedClientsForCurrentTrack
            ) {
                newPipeFreshReExtractUsed = true
            }
            cachedSource = source
            lastPlaybackErrorMsg = PlaybackErrorRetentionPolicy.nextErrorOnSourcePrepared(lastPlaybackErrorMsg)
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

            val effectiveRemoteMode = roomSyncRepository.activeRoom.value != null && prefs.remoteMode
            runCatching {
                liveService.loadMediaWithHeaders(
                    mediaItem = item,
                    userAgent = source.userAgent,
                    headers = source.headers,
                    seekPositionMs = seekPositionMs,
                    playWhenReady = shouldPlayLocally,
                    remoteMode = effectiveRemoteMode,
                    streamClientLabel = source.clientId.label,
                    streamMimeType = source.mimeType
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
            recordTrackPlayedLocally(track, source.durationMs.takeIf { it > 0L } ?: track.durationMs)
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
                lastPlaybackErrorMsg = PlaybackErrorRetentionPolicy.nextErrorOnSilentRecovery(
                    currentError = lastPlaybackErrorMsg,
                    newError = errMsg
                )
                isResolvingStream = true
                publishLiveStateAndDiagnostics()
                delay(250L)
                if (requestGeneration == activeLoadGeneration &&
                    activeCurrentTrack()?.id == track.id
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

    private fun recordTrackPlayedLocally(track: Track, durationMs: Long) {
        if (track.id.isBlank()) return
        val now = System.currentTimeMillis()
        scope.launch(Dispatchers.IO) {
            runCatching {
                listenAgainDao.upsert(
                    ListenAgainEntity(
                        id = track.id,
                        title = track.title,
                        artist = track.artist,
                        thumbUrl = track.thumbUrl,
                        durationMs = durationMs,
                        playedAtMs = now
                    )
                )
            }
            recentlyPlayedDao?.let { dao ->
                runCatching {
                    dao.upsert(
                        com.listen.samebeat.data.local.RecentlyPlayedEntity(
                            videoId = track.id,
                            title = track.title,
                            artist = track.artist,
                            durationMs = durationMs,
                            artworkUrl = track.thumbUrl,
                            playedAt = now
                        )
                    )
                    dao.trimToLimit(com.listen.samebeat.data.local.RecentlyPlayedPolicy.MAX_ENTRIES)
                }
            }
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
                                // always tracks real position + real ExoPlayer durationMs accurately.
                                // Guard: never push a stale/behind local position that would rewind guests.
                                if (!isLocallyPausedBySleepTimer && player.isPlaying && room.isPlaying &&
                                    (now - lastHostHeartbeatWallMs) >= HOST_HEARTBEAT_INTERVAL_MS
                                ) {
                                    lastHostHeartbeatWallMs = now
                                    when (
                                        HostSyncGuard.decideHostHeartbeatAction(
                                            roomIsPlaying = room.isPlaying,
                                            localPositionMs = currentPos,
                                            expectedRoomPositionMs = targetPos
                                        )
                                    ) {
                                        HostSyncGuard.HostHeartbeatAction.RESYNC_HOST_TO_ROOM -> {
                                            val seekTarget = if (trackDur > 0L) targetPos.coerceIn(0L, trackDur) else targetPos.coerceAtLeast(0L)
                                            _positionMs.value = seekTarget
                                            recordKnownGoodPosition(room.currentTrack.id, seekTarget)
                                            runCatching { player.seekTo(seekTarget) }
                                        }
                                        HostSyncGuard.HostHeartbeatAction.PUSH_LOCAL_POSITION -> {
                                            roomSyncRepository.updatePlaybackState(
                                                isPlaying = true,
                                                positionMs = currentPos,
                                                durationMs = trackDur
                                            )
                                        }
                                    }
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
                } else {
                    val solo = _soloState.value
                    val soloTrack = solo.currentTrack
                    if (soloTrack != null && player != null) {
                        val trackDur = resolveKnownDurationMs(null)
                        if (trackDur > 0L) _durationMs.value = trackDur
                        val state = runCatching { player.playbackState }.getOrDefault(Player.STATE_IDLE)
                        if (state == Player.STATE_READY || state == Player.STATE_ENDED) {
                            val currentPos = runCatching { player.currentPosition.coerceAtLeast(0L) }.getOrDefault(0L)
                            _positionMs.value = currentPos
                            recordKnownGoodPosition(soloTrack.id, currentPos)
                            maybePreResolveNextSoloTrack(solo, forceOnQueueAdd = false)
                        } else if (state == Player.STATE_BUFFERING) {
                            val currentPos = runCatching { player.currentPosition.coerceAtLeast(0L) }.getOrDefault(0L)
                            if (currentPos > 0L) {
                                _positionMs.value = currentPos
                                recordKnownGoodPosition(soloTrack.id, currentPos)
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
        val effectiveRemote = room != null && prefs.remoteMode

        val rawState = runCatching { player?.playbackState }.getOrNull()
        val stateLabel = when (rawState) {
            Player.STATE_IDLE -> if (isResolvingStream) "RESOLVING" else "IDLE"
            Player.STATE_BUFFERING -> "BUFFERING"
            Player.STATE_READY -> "READY"
            Player.STATE_ENDED -> "ENDED"
            else -> if (isResolvingStream) "RESOLVING" else "DETACHED"
        }
        val exoPlaying = runCatching { player?.isPlaying == true }.getOrDefault(false)
        val exoPos = runCatching { player?.currentPosition?.coerceAtLeast(0L) ?: 0L }.getOrDefault(0L)
        val exoVol = runCatching { player?.volume ?: 1f }.getOrDefault(1f)
        val knownDur = resolveKnownDurationMs(room)
        val roomSyncPos = if (room != null && room.currentTrack != null) {
            roomSyncRepository.calculateTargetPositionMs(room, overrideDurationMs = knownDur)
        } else 0L

        val bufferingNow = !effectiveRemote && (
            isResolvingStream ||
                rawState == Player.STATE_BUFFERING
            )
        val playingNow = if (effectiveRemote) {
            room?.isPlaying == true
        } else {
            exoPlaying
        }

        _isBuffering.value = bufferingNow
        _isActuallyPlaying.value = playingNow

        val timing = streamExtractor.lastResolveTiming ?: cachedSource?.timingSnapshot
        _diagnostics.value = PlaybackDiagnostics(
            exoStateLabel = stateLabel,
            isPlaying = exoPlaying,
            isBuffering = bufferingNow,
            volume = exoVol,
            remoteMode = effectiveRemote,
            audioTrackSelected = lastAudioTrackSelected,
            exoPositionMs = exoPos,
            roomSyncPositionMs = roomSyncPos,
            durationMs = knownDur,
            activeClient = cachedSource?.clientId?.label ?: "None",
            mimeType = lastSelectedAudioMime?.takeIf { it.isNotBlank() }
                ?: cachedSource?.mimeType?.takeIf { it.isNotBlank() }
                ?: "None",
            lastProbeHttpCode = cachedSource?.probeHttpCode ?: streamExtractor.lastProbeHttpCode,
            lastResolveMs = timing?.totalResolveMs,
            lastProbeMs = timing?.totalProbeMs,
            clientTimingBreakdown = timing?.toClientBreakdownString()?.takeIf { it.isNotBlank() },
            lastChunkError = lastChunkErrorMsg,
            lastPlaybackError = lastPlaybackErrorMsg ?: streamExtractor.lastProbeError
        )
    }

    companion object {
        private const val TAG = "SameBeatPlayback"
        private const val MAX_SILENT_RETRIES = 5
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
            if (lower.contains("aborted(sabr_only)")) return false
            if (lower.contains("unplayable:bot_check")) return false
            if (PlaybackErrorFormatter.isVpnOrNetworkBotBlockError(message) &&
                (lower.contains("hiddenwebview:") || lower.contains("parsingexception") || lower.contains("ciphered ("))
            ) {
                return false
            }
            return lower.contains("403") ||
                lower.contains("410") ||
                lower.contains("429") ||
                lower.contains("not a bot") ||
                lower.contains("needs to be reloaded") ||
                lower.contains("timeout") ||
                lower.contains("timed out") ||
                lower.contains("network") ||
                lower.contains("connection") ||
                lower.contains("ioexception") ||
                lower.contains("socket") ||
                lower.contains("reset") ||
                lower.contains("eof")
        }
    }
}

/**
 * Formats user-facing playback error messages without stripping raw details from Playback Diagnostics.
 */
object PlaybackErrorFormatter {
    const val VPN_BOT_CHECK_HINT =
        "YouTube blocked this network/VPN (bot-check). Try switching VPN server, disabling VPN, or switching Wi-Fi/mobile data."

    fun isVpnOrNetworkBotBlockError(rawError: String?): Boolean {
        if (rawError.isNullOrBlank()) return false
        val lower = rawError.lowercase()
        return lower.contains("not a bot") ||
            lower.contains("login_required") ||
            lower.contains("unplayable:bot_check")
    }

    fun formatUserFacingFailureReason(rawError: String?): String {
        if (isVpnOrNetworkBotBlockError(rawError)) return VPN_BOT_CHECK_HINT
        return rawError?.trim()?.take(120).orEmpty().ifBlank { "Playback unavailable" }
    }
}

/**
 * Pure policy retaining `lastPlaybackError` across RESOLVING / silent retries / source prepare
 * until ExoPlayer actually reaches `STATE_READY && isPlaying`.
 */
object PlaybackErrorRetentionPolicy {
    fun nextErrorOnResolvingEntry(currentError: String?): String? = currentError

    fun nextErrorOnSilentRecovery(currentError: String?, newError: String?): String? =
        newError?.takeIf { it.isNotBlank() } ?: currentError

    fun nextErrorOnSourcePrepared(currentError: String?): String? = currentError

    fun nextErrorOnPlaybackStateChanged(
        currentError: String?,
        isReady: Boolean,
        isPlaying: Boolean
    ): String? = if (isReady && isPlaying) null else currentError
}

/**
 * Pure policy gating single-track background Up Next pre-resolution so it runs only after the
 * current song is actively playing and never competes with cold-start extraction.
 */
object PreResolvePolicy {
    fun shouldPreResolveNextTrack(
        isCurrentlyPlaying: Boolean,
        isResolvingCurrentTrack: Boolean,
        currentTrackId: String?,
        nextTrackId: String?,
        alreadyPreResolvedTrackId: String?
    ): Boolean {
        if (!isCurrentlyPlaying || isResolvingCurrentTrack) return false
        val next = nextTrackId?.trim().orEmpty()
        if (next.isEmpty()) return false
        if (next == currentTrackId?.trim()) return false
        return next != alreadyPreResolvedTrackId
    }
}

/**
 * Pure host-sync guard preventing a locally paused / lagging host from pushing a stale
 * position that would rewind guests in the room.
 */
object HostSyncGuard {
    const val STALE_BEHIND_THRESHOLD_MS = 4_000L

    enum class HostHeartbeatAction {
        PUSH_LOCAL_POSITION,
        RESYNC_HOST_TO_ROOM
    }

    fun decideHostHeartbeatAction(
        roomIsPlaying: Boolean,
        localPositionMs: Long,
        expectedRoomPositionMs: Long,
        thresholdMs: Long = STALE_BEHIND_THRESHOLD_MS
    ): HostHeartbeatAction {
        if (roomIsPlaying &&
            expectedRoomPositionMs > 0L &&
            (expectedRoomPositionMs - localPositionMs) > thresholdMs
        ) {
            return HostHeartbeatAction.RESYNC_HOST_TO_ROOM
        }
        return HostHeartbeatAction.PUSH_LOCAL_POSITION
    }
}

/**
 * Pure guard ensuring a pending Solo Autoplay fetch NEVER overrides a user pause,
 * seek-back, track switch, queue clear, or room join.
 */
object SoloAutoplayGuard {
    enum class CompletionAction {
        AUTO_ADVANCE,
        DISCARD
    }

    fun decideCompletionAction(
        capturedToken: Long,
        currentToken: Long,
        inRoom: Boolean,
        autoplayEnabled: Boolean,
        seedTrackId: String,
        currentTrackId: String?,
        queueIsEmpty: Boolean,
        userPausedOrSeekingBack: Boolean
    ): CompletionAction {
        if (capturedToken != currentToken) return CompletionAction.DISCARD
        if (inRoom || !autoplayEnabled) return CompletionAction.DISCARD
        if (currentTrackId != seedTrackId || !queueIsEmpty) return CompletionAction.DISCARD
        if (userPausedOrSeekingBack) return CompletionAction.DISCARD
        return CompletionAction.AUTO_ADVANCE
    }
}

/**
 * Pure guard for Host-Authoritative Room Autoplay:
 * ONLY the room host fetches related tracks via InnerTube when the room queue is empty,
 * Repeat is OFF, and Autoplay is ON — preventing duplicate fetches across members and
 * ensuring every phone stays synced on the exact same next track pushed to RTDB.
 */
object RoomAutoplayPolicy {
    fun shouldFetchRelated(
        isHost: Boolean,
        autoplayEnabled: Boolean,
        queueIsEmpty: Boolean,
        repeatMode: RepeatMode = RepeatMode.OFF,
        currentTrackId: String? = null,
        lastSeedTrackId: String? = null
    ): Boolean {
        if (!isHost || !autoplayEnabled || !queueIsEmpty) return false
        if (repeatMode != RepeatMode.OFF) return false
        val id = currentTrackId?.trim().orEmpty()
        if (id.isEmpty()) return false
        return id != lastSeedTrackId
    }
}

/**
 * Pure policy deciding whether a terminal track failure should auto-skip to the next queued
 * track or stop cleanly based on room host settings / user solo preferences.
 */
object AutoSkipPolicy {
    fun shouldAutoSkip(
        inRoom: Boolean,
        roomHostSkipUnavailable: Boolean,
        userDefaultSkipUnavailable: Boolean,
        hasQueuedTracks: Boolean,
        consecutiveFailedTracks: Int,
        maxConsecutiveFailedTracks: Int = 3,
        isNetworkBotBlocked: Boolean = false
    ): Boolean {
        if (isNetworkBotBlocked) return false
        if (!hasQueuedTracks) return false
        if (consecutiveFailedTracks >= maxConsecutiveFailedTracks) return false
        return if (inRoom) roomHostSkipUnavailable else userDefaultSkipUnavailable
    }
}

/**
 * Pure policy allowing ONE fresh NewPipeExtractor re-resolution when a genuine mid-song HTTP 403/410
 * occurs (e.g. expired/throttled googlevideo chunk at ~0:32) before blacklisting NewPipeExtractor
 * for the current track.
 *
 * Byte-0 / `exo == 0ms` HTTP 403 failures and `c=VISIONOS` streams return `false` so
 * PlaybackController immediately blacklists the failing client and switches to the next fallback.
 */
object NewPipeMidSongRetryPolicy {
    fun shouldAllowFreshRetry(
        failedClient: StreamClientId?,
        isHttpAccessDenied: Boolean,
        alreadyRetriedOnce: Boolean,
        savedPositionMs: Long = 1L,
        failedByteOffset: Long? = null,
        isVisionOs: Boolean = false
    ): Boolean {
        if (isVisionOs) return false
        val isByteZeroFailure = savedPositionMs <= 0L || failedByteOffset == 0L
        if (isByteZeroFailure) return false
        return failedClient == StreamClientId.NEWPIPE_WEB &&
            isHttpAccessDenied &&
            !alreadyRetriedOnce
    }
}

/**
 * Decision produced by [ByteZeroPlaybackRecoveryPolicy] when ExoPlayer reports a stream failure.
 */
data class PlaybackRecoveryDecision(
    val shouldRetrySilently: Boolean,
    val shouldTripVisionOsCircuitBreaker: Boolean,
    val shouldEvictMediaCache: Boolean,
    val shouldAllowFreshSameClientRetry: Boolean,
    val shouldExcludeFailedClient: Boolean,
    val retryDelayMs: Long,
    val suppressDeadErrorState: Boolean,
    val preferAlternateAudioFormat: Boolean = false,
    val shouldEvictHttpConnections: Boolean = false
)

/**
 * Pure, unit-testable recovery policy for byte-0 HTTP 403 and mid-stream failures:
 *  - On the FIRST `NEWPIPE_WEB` byte-0 HTTP 403/410, grants 1 immediate ~400ms retry preferring
 *    an alternate audio format and fresh HTTP/1.1 connection WITHOUT tripping the `c=VISIONOS`
 *    breaker or excluding `NEWPIPE_WEB`.
 *  - On the SECOND `NEWPIPE_WEB` byte-0 HTTP 403 (or other clients), trips the `c=VISIONOS`
 *    circuit breaker (when applicable), excludes the failing client, and switches immediately
 *    (`retryDelayMs = 0L`) while fallback clients remain.
 *  - Suppresses dead `IDLE` error state whenever a silent fallback retry will run.
 */
object ByteZeroPlaybackRecoveryPolicy {
    const val NEWPIPE_BYTE_ZERO_RETRY_DELAY_MS = 400L

    fun decide(
        failedClient: StreamClientId?,
        failedUrl: String?,
        failedCParam: String?,
        effectiveHttpStatus: Int?,
        isRecoverableIo: Boolean,
        savedPositionMs: Long,
        failedByteOffset: Long?,
        alreadyRetriedNewPipeMidSong: Boolean,
        retryCountSoFar: Int,
        maxSilentRetries: Int,
        hasRemainingFallbackClients: Boolean,
        alreadyRetriedNewPipeByteZero: Boolean = false
    ): PlaybackRecoveryDecision {
        val isHttpAccessDenied = effectiveHttpStatus == 403 || effectiveHttpStatus == 410
        val isByteZero = failedByteOffset == 0L || savedPositionMs <= 0L
        val isVisionOs = GoogleVideoChunkHelper.isVisionOsClientParam(failedCParam) ||
            (!failedUrl.isNullOrBlank() && GoogleVideoChunkHelper.isVisionOsUrl(failedUrl))
        val allowByteZeroNewPipeRetry = failedClient == StreamClientId.NEWPIPE_WEB &&
            isHttpAccessDenied &&
            isByteZero &&
            !alreadyRetriedNewPipeByteZero
        if (allowByteZeroNewPipeRetry) {
            val canRetry = retryCountSoFar < maxSilentRetries
            return PlaybackRecoveryDecision(
                shouldRetrySilently = canRetry,
                shouldTripVisionOsCircuitBreaker = false,
                shouldEvictMediaCache = true,
                shouldAllowFreshSameClientRetry = true,
                shouldExcludeFailedClient = false,
                retryDelayMs = NEWPIPE_BYTE_ZERO_RETRY_DELAY_MS,
                suppressDeadErrorState = canRetry,
                preferAlternateAudioFormat = true,
                shouldEvictHttpConnections = true
            )
        }
        val shouldTripVisionOsCircuitBreaker = isVisionOs && effectiveHttpStatus == 403 && isByteZero
        val allowFreshNewPipe = !isVisionOs && NewPipeMidSongRetryPolicy.shouldAllowFreshRetry(
            failedClient = failedClient,
            isHttpAccessDenied = isHttpAccessDenied,
            alreadyRetriedOnce = alreadyRetriedNewPipeMidSong,
            savedPositionMs = savedPositionMs,
            failedByteOffset = failedByteOffset,
            isVisionOs = false
        )
        val shouldExcludeFailedClient = failedClient != null &&
            failedClient != StreamClientId.DIRECT_URL &&
            !allowFreshNewPipe
        val isRecoverable = isRecoverableIo || isHttpAccessDenied
        val canRetry = isRecoverable &&
            retryCountSoFar < maxSilentRetries &&
            (hasRemainingFallbackClients || allowFreshNewPipe || !isHttpAccessDenied)
        val retryDelayMs = when {
            isHttpAccessDenied && isByteZero -> 0L
            isHttpAccessDenied -> 150L
            else -> 300L * (retryCountSoFar + 1)
        }
        return PlaybackRecoveryDecision(
            shouldRetrySilently = canRetry,
            shouldTripVisionOsCircuitBreaker = shouldTripVisionOsCircuitBreaker,
            shouldEvictMediaCache = true,
            shouldAllowFreshSameClientRetry = allowFreshNewPipe,
            shouldExcludeFailedClient = shouldExcludeFailedClient,
            retryDelayMs = retryDelayMs,
            suppressDeadErrorState = canRetry,
            preferAlternateAudioFormat = false,
            shouldEvictHttpConnections = false
        )
    }
}
