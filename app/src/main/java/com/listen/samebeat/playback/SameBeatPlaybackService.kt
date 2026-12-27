package com.listen.samebeat.playback

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.MediaStyleNotificationHelper
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.palette.graphics.Palette
import coil.ImageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.listen.samebeat.MainActivity
import com.listen.samebeat.R
import com.listen.samebeat.SameBeatApp
import com.listen.samebeat.data.model.RoomActivityEvent
import com.listen.samebeat.data.model.RoomActivityType
import com.listen.samebeat.data.stream.StreamSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

data class PlaybackErrorInfo(
    val errorCode: Int,
    val httpStatusCode: Int?,
    val isRecoverableIo: Boolean,
    val savedPositionMs: Long,
    val message: String
)

/**
 * Foreground Media3 MediaSessionService — the single owner of the app's pure Audio-Only [ExoPlayer]:
 *  - Fast-start DefaultLoadControl (1.5s start, 2.5s rebuffer, 30s–60s buffer, time-prioritized)
 *  - 150 MB SimpleCache + CacheDataSource wrapping ChunkedRangeHttpDataSource (3 MB Range chunks)
 *  - AudioAttributes(USAGE_MEDIA, AUDIO_CONTENT_TYPE_MUSIC) + handleAudioFocus = true
 *  - Explicit volume enforcement (`0f` in Remote Mode, `1f` otherwise), `TRACK_TYPE_VIDEO` disabled, `TRACK_TYPE_AUDIO` enabled
 *  - Clean stop() + clearMediaItems() resets before every new track load
 *  - Tracks inspection detecting silent unsupported-codec audio streams immediately
 */
@OptIn(UnstableApi::class)
class SameBeatPlaybackService : MediaSessionService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var player: ExoPlayer? = null
    private var mediaSession: MediaSession? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var isInForeground: Boolean = false

    private var cachedArtworkUrl: String? = null
    private var cachedArtworkBitmap: Bitmap? = null
    private var cachedPaletteColor: Int = DEFAULT_NOTIFICATION_BG

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannels()

        val chunkedFactory = ChunkedRangeHttpDataSource.Factory(
            userAgent = StreamSource.DEFAULT_STREAM_USER_AGENT
        )
        val cachedFactory = MediaCacheManager.wrapWithCache(this, chunkedFactory)

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 30_000,
                /* maxBufferMs = */ 120_000,
                /* bufferForPlaybackMs = */ 1_500,
                /* bufferForPlaybackAfterRebufferMs = */ 2_500
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val container = (application as? SameBeatApp)?.container
        container?.sleepTimerManager?.attachServiceScope(serviceScope)
        val initialRemoteMode = container?.preferencesRepository?.preferences?.value?.remoteMode ?: false

        val exoPlayer = ExoPlayer.Builder(this)
            .setLoadControl(loadControl)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(cachedFactory)
                    .setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
            )
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        exoPlayer.volume = if (initialRemoteMode) 0f else 1f
        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
            .build()

        container?.audioEqualizerManager?.attachToAudioSession(exoPlayer.audioSessionId)

        exoPlayer.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                (application as? SameBeatApp)?.container?.audioEqualizerManager?.attachToAudioSession(audioSessionId)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    acquirePartialWakeLock()
                    promoteToForegroundSafely()
                } else {
                    releasePartialWakeLock()
                }
                (application as? SameBeatApp)?.container?.playbackController?.onExoPlayerStateChanged()
                updatePlaybackNotification()
            }

            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                val artUri = mediaMetadata.artworkUri?.toString()
                if (!artUri.isNullOrBlank() && artUri != cachedArtworkUrl) {
                    loadArtworkAndPalette(artUri)
                }
                updatePlaybackNotification()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                val controller = (application as? SameBeatApp)?.container?.playbackController
                controller?.onExoPlayerStateChanged()
                if (playbackState == Player.STATE_ENDED) {
                    if (controller != null) {
                        serviceScope.launch { controller.onTrackEnded() }
                    }
                }
                updatePlaybackNotification()
            }

            override fun onTracksChanged(tracks: Tracks) {
                val audioSelected = tracks.isTypeSelected(C.TRACK_TYPE_AUDIO)
                var selectedAudioMime: String? = null
                for (group in tracks.groups) {
                    if (group.type == C.TRACK_TYPE_AUDIO && group.isSelected) {
                        for (i in 0 until group.length) {
                            if (group.isTrackSelected(i)) {
                                val fmt = group.getTrackFormat(i)
                                selectedAudioMime = buildString {
                                    append(fmt.sampleMimeType ?: fmt.containerMimeType ?: "audio")
                                    fmt.codecs?.takeIf { it.isNotBlank() }?.let { append(" ($it)") }
                                }
                                break
                            }
                        }
                    }
                }
                val controller = (application as? SameBeatApp)?.container?.playbackController
                controller?.onAudioTracksChanged(
                    audioSelected = audioSelected,
                    selectedAudioMime = selectedAudioMime,
                    hasAnyTracks = tracks.groups.isNotEmpty()
                )
            }

            override fun onPlayerError(error: PlaybackException) {
                releasePartialWakeLock()
                val savedPos = runCatching { exoPlayer.currentPosition.coerceAtLeast(0L) }.getOrDefault(0L)
                val httpStatus = extractHttpStatusCode(error)
                val isRecoverable = isRecoverableStreamError(error, httpStatus)
                val readableMsg = buildString {
                    append(error.errorCodeName)
                    if (httpStatus != null) append(" (HTTP $httpStatus)")
                    error.cause?.localizedMessage?.takeIf { it.isNotBlank() }?.let { append(": $it") }
                }
                Log.w(
                    TAG,
                    "[SameBeatPlayback] onPlayerError code=${error.errorCodeName} http=$httpStatus recoverable=$isRecoverable posMs=$savedPos"
                )
                val controller = (application as? SameBeatApp)?.container?.playbackController
                controller?.onExoPlayerStateChanged()
                controller?.onPlayerError(
                    PlaybackErrorInfo(
                        errorCode = error.errorCode,
                        httpStatusCode = httpStatus,
                        isRecoverableIo = isRecoverable,
                        savedPositionMs = savedPos,
                        message = readableMsg
                    )
                )
            }
        })

        player = exoPlayer

        val launchIntent = PendingIntent.getActivity(
            this,
            100,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        mediaSession = MediaSession.Builder(this, exoPlayer)
            .setSessionActivity(launchIntent)
            .setCallback(SessionCallback())
            .build()

        setMediaNotificationProvider(object : MediaNotification.Provider {
            override fun createNotification(
                mediaSession: MediaSession,
                customLayout: ImmutableList<androidx.media3.session.CommandButton>,
                actionFactory: MediaNotification.ActionFactory,
                onNotificationChangedCallback: MediaNotification.Provider.Callback
            ): MediaNotification {
                val notification = buildSameBeatNotification(mediaSession)
                return MediaNotification(NOTIFICATION_ID, notification)
            }

            override fun handleCustomCommand(
                session: MediaSession,
                action: String,
                extras: Bundle
            ): Boolean {
                handleServiceAction(action)
                return true
            }

            override fun getNotificationChannelInfo(): MediaNotification.Provider.NotificationChannelInfo {
                return MediaNotification.Provider.NotificationChannelInfo(
                    CHANNEL_ID,
                    getString(R.string.notification_channel_name)
                )
            }
        })

        container?.playbackController?.attachService(this, exoPlayer)

        container?.roomSyncRepository?.let { repo ->
            serviceScope.launch {
                repo.roomActivityEvents.collect { event ->
                    showRoomActivityNotification(event)
                }
            }
        }
    }

    /**
     * Explicitly enforces audio volume (`0f` in Remote Mode, `1f` otherwise) and guarantees
     * audio track selection is never disabled.
     */
    fun applyRemoteModeVolume(remoteMode: Boolean) {
        val exo = player ?: return
        runCatching {
            exo.volume = if (remoteMode) 0f else 1f
            exo.trackSelectionParameters = exo.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                .build()
        }
    }

    private val loadErrorHandlingPolicy = object : DefaultLoadErrorHandlingPolicy(TRANSIENT_CHUNK_RETRY_COUNT) {
        override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
            val httpCode = extractHttpStatusFromThrowable(loadErrorInfo.exception)
            // Fail fast on HTTP 403/410 so PlaybackController immediately switches clients at saved position
            if (httpCode == 403 || httpCode == 410) {
                return C.TIME_UNSET
            }
            if (loadErrorInfo.errorCount > TRANSIENT_CHUNK_RETRY_COUNT) {
                return C.TIME_UNSET
            }
            return (loadErrorInfo.errorCount * 1_000L).coerceAtMost(5_000L)
        }
    }

    /**
     * Safely resets ExoPlayer (stop + clearMediaItems), locks audio volume & audio-only tracks,
     * and loads a verified stream through 150 MB SimpleCache + [ChunkedRangeHttpDataSource.Factory]
     * with resilient background chunk retry policy.
     */
    fun loadMediaWithHeaders(
        mediaItem: MediaItem,
        userAgent: String,
        headers: Map<String, String>,
        seekPositionMs: Long,
        playWhenReady: Boolean,
        remoteMode: Boolean,
        streamClientLabel: String = "unknown",
        streamMimeType: String = ""
    ) {
        val exo = player ?: return
        runCatching {
            exo.stop()
            exo.clearMediaItems()
        }
        applyRemoteModeVolume(remoteMode)

        val uriString = mediaItem.localConfiguration?.uri?.toString().orEmpty()
        val isLocalFile = mediaItem.localConfiguration?.uri?.scheme?.equals("file", ignoreCase = true) == true
        val mediaSource = if (isLocalFile) {
            ProgressiveMediaSource.Factory(androidx.media3.datasource.FileDataSource.Factory())
                .createMediaSource(mediaItem)
        } else {
            val controller = (application as? SameBeatApp)?.container?.playbackController
            val chunkedFactory = ChunkedRangeHttpDataSource.Factory(
                userAgent = userAgent.ifBlank { StreamSource.DEFAULT_STREAM_USER_AGENT },
                headers = headers,
                targetUrl = uriString,
                streamClientLabel = streamClientLabel,
                streamMimeType = streamMimeType,
                onChunkError = { details ->
                    controller?.onChunkError(details)
                }
            )
            val cachedFactory = MediaCacheManager.wrapWithCache(this, chunkedFactory)
            ProgressiveMediaSource.Factory(cachedFactory)
                .setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
                .createMediaSource(mediaItem)
        }
        exo.setMediaSource(mediaSource, seekPositionMs.coerceAtLeast(0L))
        exo.playWhenReady = playWhenReady
        exo.prepare()
    }

    fun resetPlayerCleanly() {
        val exo = player ?: return
        runCatching {
            exo.stop()
            exo.clearMediaItems()
        }
    }

    private fun extractHttpStatusCode(error: PlaybackException): Int? =
        extractHttpStatusFromThrowable(error.cause)

    private fun extractHttpStatusFromThrowable(throwable: Throwable?): Int? {
        var cursor: Throwable? = throwable
        while (cursor != null) {
            if (cursor is HttpDataSource.InvalidResponseCodeException) {
                return cursor.responseCode
            }
            cursor = cursor.cause
        }
        return null
    }

    private fun isRecoverableStreamError(error: PlaybackException, httpStatus: Int?): Boolean {
        if (httpStatus in setOf(403, 410, 416, 429, 500, 502, 503, 504)) return true
        return when (error.errorCode) {
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED -> true
            else -> false
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        promoteToForegroundSafely()
        intent?.action?.let { action ->
            handleServiceAction(action)
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val currentPlayer = player
        if (currentPlayer == null || !currentPlayer.playWhenReady) {
            stopForegroundSafely()
            stopSelf()
        }
    }

    override fun onDestroy() {
        releasePartialWakeLock()
        stopForegroundSafely()
        (application as? SameBeatApp)?.container?.sleepTimerManager?.detachServiceScope()
        (application as? SameBeatApp)?.container?.audioEqualizerManager?.release()
        (application as? SameBeatApp)?.container?.playbackController?.detachService(this)
        runCatching { mediaSession?.release() }
        mediaSession = null
        runCatching { player?.release() }
        player = null
        serviceScope.cancel()
        super.onDestroy()
    }

    fun promoteToForegroundSafely() {
        val session = mediaSession ?: return
        runCatching {
            val notification = buildSameBeatNotification(session)
            val fgType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            } else {
                0
            }
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgType)
            isInForeground = true
        }
    }

    fun stopForegroundSafely() {
        if (isInForeground) {
            runCatching {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            }
            isInForeground = false
        }
    }

    fun updatePlaybackNotification() {
        val session = mediaSession ?: return
        if (!hasNotificationPermission() && !isInForeground) return
        val container = (application as? SameBeatApp)?.container
        val showNotif = container?.preferencesRepository?.preferences?.value?.playbackNotification ?: true
        if (!showNotif && player?.isPlaying != true) return
        runCatching {
            val notification = buildSameBeatNotification(session)
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFICATION_ID, notification)
        }
    }

    private fun showRoomActivityNotification(event: RoomActivityEvent) {
        // Only post Android system notification when the app is in the background;
        // foreground events are presented by the animated RoomActivityBanner pill.
        if (SameBeatApp.isAppInForeground) return
        if (!hasNotificationPermission()) return
        runCatching {
            val openIntent = PendingIntent.getActivity(
                this,
                301,
                Intent(this, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val isJoin = event.type == RoomActivityType.JOINED
            val message = if (isJoin) {
                "${event.formattedHandle} joined your room"
            } else {
                "${event.formattedHandle} left your room"
            }
            val accentColor = if (isJoin) Color.parseColor("#22D3EE") else Color.parseColor("#A78BFA")
            val notif = NotificationCompat.Builder(this, CHANNEL_ROOM_ACTIVITY)
                .setSmallIcon(R.drawable.ic_notification_samebeat)
                .setContentTitle("Room Activity • ${event.roomCode}")
                .setContentText(message)
                .setColor(accentColor)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setContentIntent(openIntent)
                .build()
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val notifId = ROOM_ACTIVITY_NOTIF_BASE + ((event.uid.hashCode() xor event.type.ordinal) and 0xFF)
            nm.notify(notifId, notif)
        }
    }

    private fun hasNotificationPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun handleServiceAction(action: String) {
        val container = (application as? SameBeatApp)?.container ?: return
        val controller = container.playbackController
        when (action) {
            ACTION_PREVIOUS -> controller.skipPrevious()
            ACTION_PLAY_PAUSE -> controller.togglePlayPause()
            ACTION_NEXT -> controller.skipNext()
            ACTION_TOGGLE_LIKE -> controller.toggleCurrentTrackLike()
            ACTION_CLOSE_ROOM -> {
                controller.stopAndLeaveRoom()
                stopForegroundSafely()
                stopSelf()
            }
        }
    }

    private fun refreshSessionCustomLayout(session: MediaSession, isLiked: Boolean) {
        val likeButton = CommandButton.Builder()
            .setSessionCommand(SessionCommand(ACTION_TOGGLE_LIKE, Bundle.EMPTY))
            .setIconResId(if (isLiked) R.drawable.ic_notif_heart_filled else R.drawable.ic_notif_heart_outline)
            .setDisplayName(if (isLiked) "Unlike" else "Like")
            .build()
        runCatching {
            session.setCustomLayout(ImmutableList.of(likeButton))
        }
    }

    private fun buildSameBeatNotification(session: MediaSession): Notification {
        val exo = session.player
        val container = (application as? SameBeatApp)?.container
        val room = container?.roomSyncRepository?.activeRoom?.value
        val track = room?.currentTrack ?: container?.playbackController?.soloState?.value?.currentTrack
        val remoteMode = container?.preferencesRepository?.preferences?.value?.remoteMode ?: false
        val isPlaying = if (remoteMode) (room?.isPlaying == true) else exo.isPlaying
        val isLiked = track?.id?.takeIf { it.isNotBlank() }?.let {
            container?.playbackController?.isTrackLiked(it)
        } == true

        refreshSessionCustomLayout(session, isLiked)

        val title = track?.title?.ifBlank { "SameBeat" }
            ?: exo.mediaMetadata.title?.toString()?.takeIf { it.isNotBlank() }
            ?: room?.title?.takeIf { it.isNotBlank() }
            ?: "SameBeat"
        val artist = track?.artist?.ifBlank { "Midnight Aurora Room" }
            ?: exo.mediaMetadata.artist?.toString()?.takeIf { it.isNotBlank() }
            ?: "Ready to listen together"
        val roomLabel = room?.code?.takeIf { it.isNotBlank() }?.let { "SameBeat • $it" } ?: "SameBeat"

        val contentIntent = PendingIntent.getActivity(
            this,
            101,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val prevAction = NotificationCompat.Action(
            android.R.drawable.ic_media_previous,
            "Previous",
            servicePendingIntent(ACTION_PREVIOUS, 201)
        )
        val playPauseAction = NotificationCompat.Action(
            if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
            if (isPlaying) "Pause" else "Play",
            servicePendingIntent(ACTION_PLAY_PAUSE, 202)
        )
        val nextAction = NotificationCompat.Action(
            android.R.drawable.ic_media_next,
            "Next",
            servicePendingIntent(ACTION_NEXT, 203)
        )
        val likeAction = NotificationCompat.Action(
            if (isLiked) R.drawable.ic_notif_heart_filled else R.drawable.ic_notif_heart_outline,
            if (isLiked) "Unlike" else "Like",
            servicePendingIntent(ACTION_TOGGLE_LIKE, 204)
        )
        val closeAction = NotificationCompat.Action(
            R.drawable.ic_notif_close,
            getString(R.string.action_close_room),
            servicePendingIntent(ACTION_CLOSE_ROOM, 205)
        )

        val mediaStyle = MediaStyleNotificationHelper.MediaStyle(session)
            .setShowActionsInCompactView(0, 1, 2)

        val safeArt = cachedArtworkBitmap?.takeUnless { it.isRecycled }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_samebeat)
            .setSubText(roomLabel)
            .setContentTitle(title)
            .setContentText(artist)
            .setLargeIcon(safeArt)
            .setContentIntent(contentIntent)
            .setColor(cachedPaletteColor)
            .setColorized(true)
            .setOngoing(isPlaying)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(prevAction)
            .addAction(playPauseAction)
            .addAction(nextAction)
            .addAction(likeAction)
            .addAction(closeAction)
            .setStyle(mediaStyle)
            .build()
    }

    private fun servicePendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, SameBeatPlaybackService::class.java).apply {
            this.action = action
        }
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun loadArtworkAndPalette(url: String) {
        cachedArtworkUrl = url
        serviceScope.launch(Dispatchers.IO) {
            val imageLoader: ImageLoader = (application as? SameBeatApp)?.container?.imageLoader
                ?: ImageLoader(this@SameBeatPlaybackService)
            val req = ImageRequest.Builder(this@SameBeatPlaybackService)
                .data(url)
                .size(256, 256)
                .allowHardware(false)
                .build()
            val result = runCatching { imageLoader.execute(req) }.getOrNull()
            val bitmap = ((result as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
            if (bitmap != null && !bitmap.isRecycled) {
                val safeCopy = runCatching { bitmap.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull() ?: return@launch
                val palette = runCatching { Palette.from(safeCopy).generate() }.getOrNull()
                val rawColor = palette?.getDarkVibrantColor(
                    palette.getDarkMutedColor(
                        palette.getDominantColor(DEFAULT_NOTIFICATION_BG)
                    )
                ) ?: DEFAULT_NOTIFICATION_BG
                val tinted = ColorUtils.blendARGB(rawColor, DEFAULT_NOTIFICATION_BG, 0.35f)
                cachedArtworkBitmap = safeCopy
                cachedPaletteColor = tinted
                serviceScope.launch(Dispatchers.Main) {
                    updatePlaybackNotification()
                }
            }
        }
    }

    private fun acquirePartialWakeLock() {
        runCatching {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "SameBeat::ScreenOffAudioWakeLock"
                ).apply { setReferenceCounted(false) }
            }
            if (wakeLock?.isHeld == false) {
                wakeLock?.acquire(4 * 60 * 60 * 1000L)
            }
        }
    }

    private fun releasePartialWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
    }

    private fun ensureNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val playbackChannel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_desc)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            val activityChannel = NotificationChannel(
                CHANNEL_ROOM_ACTIVITY,
                "Room Activity",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Alerts when friends join your active SameBeat room"
                setShowBadge(false)
            }
            nm.createNotificationChannel(playbackChannel)
            nm.createNotificationChannel(activityChannel)
        }
    }

    private inner class SessionCallback : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): MediaSession.ConnectionResult {
            val sessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                .add(SessionCommand(ACTION_TOGGLE_LIKE, Bundle.EMPTY))
                .add(SessionCommand(ACTION_CLOSE_ROOM, Bundle.EMPTY))
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(sessionCommands)
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle
        ): ListenableFuture<SessionResult> {
            handleServiceAction(customCommand.customAction)
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
    }

    companion object {
        private const val TAG = "SameBeatPlaybackService"
        const val CHANNEL_ID = "samebeat_playback_channel"
        const val CHANNEL_ROOM_ACTIVITY = "samebeat_room_activity_channel"
        const val NOTIFICATION_ID = 7001
        private const val ROOM_ACTIVITY_NOTIF_BASE = 7500

        const val ACTION_PREVIOUS = "com.listen.samebeat.action.PREVIOUS"
        const val ACTION_PLAY_PAUSE = "com.listen.samebeat.action.PLAY_PAUSE"
        const val ACTION_NEXT = "com.listen.samebeat.action.NEXT"
        const val ACTION_TOGGLE_LIKE = "com.listen.samebeat.action.TOGGLE_LIKE"
        const val ACTION_CLOSE_ROOM = "com.listen.samebeat.action.CLOSE_ROOM"

        private val DEFAULT_NOTIFICATION_BG = Color.parseColor("#0E1015")
        private const val TRANSIENT_CHUNK_RETRY_COUNT = 5
    }
}
