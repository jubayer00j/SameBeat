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
import com.listen.samebeat.data.model.RoomState
import com.listen.samebeat.data.model.Track
import com.listen.samebeat.data.remote.RoomSyncRepository
import com.listen.samebeat.data.stream.StreamExtractor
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
 * Coordinates synchronized room playback across:
 *  - Firebase RTDB RoomSyncRepository (with .info/serverTimeOffset drift correction)
 *  - Media3 SameBeatPlaybackService (screen-off foreground audio + colorized MediaStyle notification)
 *  - FloatingVideoOverlayManager (draggable pop-up video overlay + seamless Audio-Only handoff)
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
    private var driftJob: Job? = null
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
        }
    }

    fun ensurePlaybackServiceStarted() {
        if (service != null) return
        val intent = Intent(context, SameBeatPlaybackService::class.java)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        } catch (_: Exception) {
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

    /**
     * Called when MainActivity moves to background.
     * If user is in Video Pop-up mode with an active room track, opens the floating overlay
     * (returns true if overlay launched, false if caller should fall back to Picture-in-Picture).
     */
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
        _playbackMode.value = mode
        val audioOnly = (mode == PlaybackMode.AUDIO_ONLY)
        service?.setAudioOnlyTrackSelection(audioOnly)

        if (audioOnly) {
            // Completely dismiss pop-up window and leave zero floating widget on screen
            overlayManager.dismiss()
            _isOverlayVisible.value = false
            service?.updatePlaybackNotification()
        } else if (showOverlayIfBackgrounded || !isAppInForeground) {
            val room = roomSyncRepository.activeRoom.value
            val shown = overlayManager.show(exoPlayer, room?.currentTrack, room?.isPlaying == true)
            _isOverlayVisible.value = shown
        }
    }

    /**
     * Core Custom Feature #2 handoff:
     * 1. Disables video decoding/surface and dismisses the pop-up window completely.
     * 2. Keeps exact playback timestamp seamlessly in MediaSessionService audio-only stream.
     * 3. Updates colorized MediaStyle notification for screen-off control.
     */
    fun switchToAudioOnlyFromOverlay() {
        val exactPos = exoPlayer?.currentPosition ?: _positionMs.value
        _playbackMode.value = PlaybackMode.AUDIO_ONLY
        overlayManager.dismiss()
        _isOverlayVisible.value = false
        service?.setAudioOnlyTrackSelection(true)
        exoPlayer?.let { player ->
            if (exactPos > 0L) {
                player.seekTo(exactPos)
            }
            if (roomSyncRepository.activeRoom.value?.isPlaying == true && !player.isPlaying) {
                player.play()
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
        val nextPlaying = !room.isPlaying
        val currentPos = exoPlayer?.currentPosition ?: _positionMs.value
        roomSyncRepository.updatePlaybackState(isPlaying = nextPlaying, positionMs = currentPos)
        if (nextPlaying) {
            ensurePlaybackServiceStarted()
            if (!preferencesRepository.preferences.value.remoteMode) {
                exoPlayer?.play()
            }
        } else {
            exoPlayer?.pause()
        }
        overlayManager.update(exoPlayer, room.currentTrack, nextPlaying)
        service?.updatePlaybackNotification()
    }

    fun seekTo(positionMs: Long) {
        val room = roomSyncRepository.activeRoom.value ?: return
        val clamped = positionMs.coerceAtLeast(0L)
        _positionMs.value = clamped
        exoPlayer?.seekTo(clamped)
        roomSyncRepository.updatePlaybackState(isPlaying = room.isPlaying, positionMs = clamped)
    }

    fun skipNext() {
        ensurePlaybackServiceStarted()
        val next = roomSyncRepository.skipToNext()
        if (next == null) {
            exoPlayer?.pause()
        }
    }

    fun skipPrevious() {
        val currentPos = exoPlayer?.currentPosition ?: _positionMs.value
        if (currentPos > 3_500L) {
            seekTo(0L)
        } else {
            roomSyncRepository.skipToPrevious()
        }
    }

    fun onTrackEnded() {
        val room = roomSyncRepository.activeRoom.value ?: return
        if (room.autoplay || room.queue.isNotEmpty() || room.repeatMode != com.listen.samebeat.data.model.RepeatMode.OFF) {
            roomSyncRepository.skipToNext()
        } else {
            roomSyncRepository.updatePlaybackState(isPlaying = false, positionMs = 0L)
        }
    }

    fun stopAndLeaveRoom() {
        overlayManager.dismiss()
        _isOverlayVisible.value = false
        exoPlayer?.stop()
        exoPlayer?.clearMediaItems()
        loadedTrackId = null
        roomSyncRepository.leaveRoom()
    }

    fun clearStatusBanner() {
        _statusBanner.value = null
    }

    private fun observeRoomState() {
        scope.launch {
            roomSyncRepository.activeRoom.collectLatest { room ->
                if (room == null) {
                    exoPlayer?.pause()
                    overlayManager.dismiss()
                    _isOverlayVisible.value = false
                    loadedTrackId = null
                    return@collectLatest
                }
                val track = room.currentTrack
                _durationMs.value = track?.durationMs ?: 0L
                if (track != null) {
                    ensurePlaybackServiceStarted()
                    syncPlayerToRoom(room)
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
                    // Remote mode: stay synced in UI/room controls without playing local audio
                    exoPlayer?.pause()
                } else {
                    roomSyncRepository.activeRoom.value?.let { room ->
                        if (room.isPlaying && room.currentTrack != null) {
                            exoPlayer?.play()
                        }
                    }
                }
                service?.updatePlaybackNotification()
            }
        }
    }

    private fun syncPlayerToRoom(room: RoomState) {
        val track = room.currentTrack ?: return
        val prefs = preferencesRepository.preferences.value
        val targetPos = roomSyncRepository.calculateTargetPositionMs(room)
        _positionMs.value = targetPos

        val player = exoPlayer ?: return
        if (loadedTrackId != track.id) {
            loadedTrackId = track.id
            scope.launch {
                val resolved = streamExtractor.resolve(
                    track = track,
                    audioOnly = _playbackMode.value == PlaybackMode.AUDIO_ONLY,
                    dataSaver = prefs.dataSaver
                )
                resolved.onSuccess { source ->
                    val mediaUri = if (_playbackMode.value == PlaybackMode.VIDEO_POPUP && source.videoUri != null) {
                        source.videoUri
                    } else {
                        source.audioUri
                    }
                    val metadata = MediaMetadata.Builder()
                        .setTitle(track.title)
                        .setArtist(track.artist)
                        .setArtworkUri(track.thumbUrl.takeIf { it.isNotBlank() }?.let { Uri.parse(it) })
                        .build()
                    val item = MediaItem.Builder()
                        .setMediaId(track.id)
                        .setUri(mediaUri)
                        .setMediaMetadata(metadata)
                        .build()

                    player.setMediaItem(item)
                    player.prepare()
                    val safeSeek = if (source.isFallbackPreview) {
                        targetPos % 16_000L
                    } else {
                        targetPos
                    }
                    if (safeSeek > 0L) player.seekTo(safeSeek)
                    player.playWhenReady = room.isPlaying && !prefs.remoteMode

                    // Persist in local Listen Again cache
                    scope.launch(Dispatchers.IO) {
                        runCatching {
                            listenAgainDao.upsert(
                                ListenAgainEntity(
                                    id = track.id,
                                    title = track.title,
                                    artist = track.artist,
                                    thumbUrl = track.thumbUrl,
                                    durationMs = track.durationMs
                                )
                            )
                        }
                    }
                }.onFailure {
                    if (room.hostSettings.skipUnavailableTracks) {
                        _statusBanner.value = "Skipped unavailable track: ${track.title}"
                        roomSyncRepository.skipToNext()
                    } else {
                        _statusBanner.value = "Unable to stream ${track.title}"
                    }
                }
            }
        } else {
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

    private fun startPositionAndDriftLoop() {
        driftJob?.cancel()
        driftJob = scope.launch {
            while (isActive) {
                val room = roomSyncRepository.activeRoom.value
                val prefs = preferencesRepository.preferences.value
                if (room != null && room.currentTrack != null) {
                    val targetPos = roomSyncRepository.calculateTargetPositionMs(room)
                    val player = exoPlayer
                    val actualDur = player?.duration?.takeIf { it > 0L }
                    val trackDur = room.currentTrack.durationMs.takeIf { it > 0L } ?: (actualDur ?: 210_000L)
                    _durationMs.value = trackDur

                    if (player != null && !prefs.remoteMode && actualDur != null && actualDur > 20_000L) {
                        // Real full-length track stream
                        val currentPos = player.currentPosition.coerceAtLeast(0L)
                        _positionMs.value = currentPos
                        if (prefs.autoResync && room.isPlaying && roomSyncRepository.exceedsDriftTolerance(
                                actualPositionMs = currentPos,
                                targetPositionMs = targetPos,
                                toleratedGapSec = prefs.toleratedGapSec
                            )
                        ) {
                            player.seekTo(targetPos.coerceIn(0L, actualDur))
                        }
                    } else {
                        // Remote mode or short ambient fallback preview: follow authoritative room clock
                        _positionMs.value = targetPos.coerceIn(0L, trackDur)
                        if (room.isPlaying && targetPos >= trackDur && trackDur > 0L) {
                            onTrackEnded()
                        }
                    }
                }
                delay(500L)
            }
        }
    }
}
