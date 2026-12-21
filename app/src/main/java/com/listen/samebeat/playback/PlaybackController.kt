package com.listen.samebeat.playback

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.exoplayer.ExoPlayer
import coil.ImageLoader
import com.listen.samebeat.data.local.ListenAgainDao
import com.listen.samebeat.data.local.ListenAgainEntity
import com.listen.samebeat.data.local.PreferencesRepository
import com.listen.samebeat.data.model.PlaybackMode
import com.listen.samebeat.data.model.RepeatMode
import com.listen.samebeat.data.model.RoomState
import com.listen.samebeat.data.remote.RoomSyncRepository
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
 * Coordinates synchronized room playback using real YouTube/YouTube Music streams
 * (zero synthetic/placeholder audio), drift auto-resync, and Video Pop-up -> Audio-Only handoff.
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
    private var driftJob: Job? = null
    private var resolveJob: Job? = null
    private var isAppInForeground: Boolean = true

    private val _playbackMode = MutableStateFlow(PlaybackMode.AUDIO_ONLY)
    val playbackMode: StateFlow<PlaybackMode> = _playbackMode.asStateFlow()

    private val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()

    private val _durationMs = MutableStateFlow(0L)
    val durationMs: StateFlow<Long> = _durationMs.asStateFlow()

    private val _isOverlayVisible = MutableStateFlow(false)
    val isOverlayVisible: StateFlow<Boolean> = _isOverlayVisible.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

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
        service.setAudioOnlyTrackSelection(_playbackMode.value == PlaybackMode.AUDIO_ONLY)
        roomSyncRepository.activeRoom.value?.let { syncPlayerToRoom(it) }
    }

    fun detachService(service: SameBeatPlaybackService) {
        if (this.service === service) {
            overlayManager.dismiss()
            _isOverlayVisible.value = false
            this.service = null
            this.exoPlayer = null
            loadedTrackId = null
            loadedStreamMode = null
            cachedSource = null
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
        if (_playbackMode.value == PlaybackMode.VIDEO_POPUP && room.isPlaying) {
            val shown = overlayManager.show(exoPlayer, track, room.isPlaying)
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

        if (audioOnly) {
            overlayManager.dismiss()
            _isOverlayVisible.value = false
            service?.updatePlaybackNotification()
        } else {
            // If we loaded an audio-only stream earlier, re-resolve to attach video URL at the exact timestamp
            val room = roomSyncRepository.activeRoom.value
            if (previousMode == PlaybackMode.AUDIO_ONLY && room?.currentTrack != null && cachedSource?.videoUri == null) {
                loadedStreamMode = null
                syncPlayerToRoom(room)
            }
            if (showOverlayIfBackgrounded || !isAppInForeground) {
                val shown = overlayManager.show(exoPlayer, room?.currentTrack, room?.isPlaying == true)
                _isOverlayVisible.value = shown
            }
        }
    }

    fun switchToAudioOnlyFromOverlay() {
        val exactPos = runCatching { exoPlayer?.currentPosition }.getOrNull() ?: _positionMs.value
        _playbackMode.value = PlaybackMode.AUDIO_ONLY
        overlayManager.dismiss()
        _isOverlayVisible.value = false
        service?.setAudioOnlyTrackSelection(true)
        exoPlayer?.let { player ->
            runCatching {
                if (exactPos > 0L) player.seekTo(exactPos)
                if (roomSyncRepository.activeRoom.value?.isPlaying == true && !player.isPlaying) {
                    player.play()
                }
            }
        }
        service?.updatePlaybackNotification()
    }

    fun dismissOverlayOnly() {
        overlayManager.dismiss()
        _isOverlayVisible.value = false
    }

    fun togglePlayPause() {
        val room = roomSyncRepository.activeRoom.value ?: return
        if (room.currentTrack == null) {
            _statusBanner.value = "Add a song from Discover to start listening."
            return
        }
        val nextPlaying = !room.isPlaying
        val currentPos = runCatching { exoPlayer?.currentPosition }.getOrNull() ?: _positionMs.value
        roomSyncRepository.updatePlaybackState(isPlaying = nextPlaying, positionMs = currentPos)
        if (nextPlaying) {
            ensurePlaybackServiceStarted()
            if (!preferencesRepository.preferences.value.remoteMode) {
                runCatching { exoPlayer?.play() }
            }
        } else {
            runCatching { exoPlayer?.pause() }
        }
        overlayManager.update(exoPlayer, room.currentTrack, nextPlaying)
        service?.updatePlaybackNotification()
    }

    fun seekTo(positionMs: Long) {
        val room = roomSyncRepository.activeRoom.value ?: return
        if (room.currentTrack == null) return
        val clamped = positionMs.coerceAtLeast(0L)
        _positionMs.value = clamped
        runCatching { exoPlayer?.seekTo(clamped) }
        roomSyncRepository.updatePlaybackState(isPlaying = room.isPlaying, positionMs = clamped)
    }

    fun skipNext() {
        val next = roomSyncRepository.skipToNext()
        if (next != null) {
            ensurePlaybackServiceStarted()
        } else {
            runCatching { exoPlayer?.pause() }
        }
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
    }

    fun onPlayerError(reason: String) {
        val room = roomSyncRepository.activeRoom.value
        val trackTitle = room?.currentTrack?.title ?: "Track"
        if (room != null && room.hostSettings.skipUnavailableTracks && room.queue.isNotEmpty()) {
            _statusBanner.value = "Skipped unavailable track ($trackTitle): $reason"
            roomSyncRepository.skipToNext()
        } else {
            _statusBanner.value = "Playback failed for $trackTitle: $reason"
            room?.let {
                roomSyncRepository.updatePlaybackState(isPlaying = false, positionMs = _positionMs.value)
            }
        }
    }

    fun stopAndLeaveRoom(explicitUid: String? = null) {
        resolveJob?.cancel()
        overlayManager.dismiss()
        _isOverlayVisible.value = false
        runCatching {
            exoPlayer?.stop()
            exoPlayer?.clearMediaItems()
        }
        loadedTrackId = null
        loadedStreamMode = null
        cachedSource = null
        _positionMs.value = 0L
        _durationMs.value = 0L
        service?.stopForegroundSafely()
        scope.launch {
            roomSyncRepository.leaveRoom(explicitUid)
        }
    }

    fun clearStatusBanner() {
        _statusBanner.value = null
    }

    private fun observeRoomState() {
        scope.launch {
            roomSyncRepository.activeRoom.collectLatest { room ->
                if (room == null) {
                    resolveJob?.cancel()
                    runCatching { exoPlayer?.pause() }
                    overlayManager.dismiss()
                    _isOverlayVisible.value = false
                    loadedTrackId = null
                    loadedStreamMode = null
                    cachedSource = null
                    _positionMs.value = 0L
                    _durationMs.value = 0L
                    return@collectLatest
                }
                val track = room.currentTrack
                if (track != null && track.durationMs > 0L) {
                    _durationMs.value = track.durationMs
                }
                // Start foreground service whenever inside a room so "User Joined" notifications work too
                ensurePlaybackServiceStarted()
                if (track != null) {
                    syncPlayerToRoom(room)
                } else {
                    runCatching { exoPlayer?.pause() }
                    loadedTrackId = null
                    loadedStreamMode = null
                    cachedSource = null
                    _positionMs.value = 0L
                }
                overlayManager.update(exoPlayer, track, room.isPlaying)
                service?.updatePlaybackNotification()
            }
        }
    }

    private fun observePreferences() {
        scope.launch {
            preferencesRepository.preferences.collectLatest { prefs ->
                if (prefs.remoteMode) {
                    runCatching { exoPlayer?.pause() }
                } else {
                    roomSyncRepository.activeRoom.value?.let { room ->
                        if (room.isPlaying && room.currentTrack != null) {
                            runCatching { exoPlayer?.play() }
                        }
                    }
                }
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
        _positionMs.value = targetPos

        val liveService = service ?: return
        val player = exoPlayer ?: return
        val desiredMode = _playbackMode.value

        if (loadedTrackId != track.id || loadedStreamMode != desiredMode) {
            val isSameTrackModeSwitch = loadedTrackId == track.id
            val preservePos = if (isSameTrackModeSwitch) {
                runCatching { player.currentPosition.coerceAtLeast(0L) }.getOrDefault(targetPos)
            } else targetPos

            loadedTrackId = track.id
            loadedStreamMode = desiredMode
            resolveJob?.cancel()
            resolveJob = scope.launch {
                val resolved = runCatching {
                    streamExtractor.resolve(
                        track = track,
                        audioOnly = desiredMode == PlaybackMode.AUDIO_ONLY,
                        dataSaver = prefs.dataSaver
                    )
                }.getOrElse { Result.failure(it) }

                resolved.onSuccess { source ->
                    cachedSource = source
                    val mediaUri = if (desiredMode == PlaybackMode.VIDEO_POPUP && isValidPlayableUri(source.videoUri)) {
                        source.videoUri!!
                    } else {
                        source.audioUri
                    }

                    if (!isValidPlayableUri(mediaUri)) {
                        loadedTrackId = null
                        onPlayerError("No valid stream URL returned")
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

                    runCatching {
                        liveService.loadMediaWithHeaders(
                            mediaItem = item,
                            userAgent = source.userAgent,
                            headers = source.headers,
                            seekPositionMs = preservePos,
                            playWhenReady = room.isPlaying && !prefs.remoteMode
                        )
                    }.onFailure { err ->
                        loadedTrackId = null
                        onPlayerError(err.localizedMessage ?: "ExoPlayer prepare failed")
                    }

                    // Persist in local Room "Listen again" cache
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
                    onPlayerError(err.localizedMessage ?: "Could not resolve audio stream")
                }
            }
        } else {
            runCatching {
                val shouldPlayLocally = room.isPlaying && !prefs.remoteMode
                if (player.playWhenReady != shouldPlayLocally) {
                    player.playWhenReady = shouldPlayLocally
                }
                if (prefs.autoResync && roomSyncRepository.exceedsDriftTolerance(
                        actualPositionMs = player.currentPosition,
                        targetPositionMs = targetPos,
                        toleratedGapSec = prefs.toleratedGapSec
                    )
                ) {
                    val duration = player.duration.takeIf { it > 0L } ?: track.durationMs
                    val seekTarget = if (duration > 0L) targetPos.coerceIn(0L, duration) else targetPos
                    player.seekTo(seekTarget)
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
                if (room != null && room.currentTrack != null) {
                    val targetPos = roomSyncRepository.calculateTargetPositionMs(room)
                    val player = exoPlayer
                    val actualDur = runCatching { player?.duration?.takeIf { it > 0L } }.getOrNull()
                    val trackDur = actualDur
                        ?: cachedSource?.durationMs?.takeIf { it > 0L }
                        ?: room.currentTrack.durationMs.takeIf { it > 0L }
                        ?: 0L
                    if (trackDur > 0L) _durationMs.value = trackDur

                    if (player != null && !prefs.remoteMode && actualDur != null) {
                        val currentPos = runCatching { player.currentPosition.coerceAtLeast(0L) }.getOrDefault(targetPos)
                        _positionMs.value = currentPos
                        if (prefs.autoResync && room.isPlaying && roomSyncRepository.exceedsDriftTolerance(
                                actualPositionMs = currentPos,
                                targetPositionMs = targetPos,
                                toleratedGapSec = prefs.toleratedGapSec
                            )
                        ) {
                            runCatching { player.seekTo(targetPos.coerceIn(0L, actualDur)) }
                        }
                    } else if (prefs.remoteMode) {
                        _positionMs.value = if (trackDur > 0L) targetPos.coerceIn(0L, trackDur) else targetPos
                    }
                }
                delay(500L)
            }
        }
    }
}
