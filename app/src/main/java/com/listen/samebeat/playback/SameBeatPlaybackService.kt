package com.listen.samebeat.playback

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.core.graphics.ColorUtils
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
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
import com.listen.samebeat.data.model.PlaybackMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Foreground Media3 MediaSessionService keeping audio playback alive reliably
 * when minimized, screen locked/off, and on Android 8.1+ (3 GB RAM) devices.
 */
@OptIn(UnstableApi::class)
class SameBeatPlaybackService : MediaSessionService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var player: ExoPlayer? = null
    private var mediaSession: MediaSession? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private var cachedArtworkUrl: String? = null
    private var cachedArtworkBitmap: Bitmap? = null
    private var cachedPaletteColor: Int = DEFAULT_NOTIFICATION_BG

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val exoPlayer = ExoPlayer.Builder(this)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        exoPlayer.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) acquirePartialWakeLock() else releasePartialWakeLock()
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
                if (playbackState == Player.STATE_ENDED) {
                    val container = (application as? SameBeatApp)?.container
                    val controller = container?.playbackController
                    if (controller != null) {
                        serviceScope.launch { controller.onTrackEnded() }
                    }
                }
                updatePlaybackNotification()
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

        // Custom colorized MediaStyle notification provider inspired by YouTube Music's layout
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
        })

        // Register live player instance with the shared PlaybackController
        (application as? SameBeatApp)?.container?.playbackController?.attachService(this, exoPlayer)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.action?.let { action ->
            handleServiceAction(action)
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val currentPlayer = player
        if (currentPlayer == null || !currentPlayer.playWhenReady) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        releasePartialWakeLock()
        (application as? SameBeatApp)?.container?.playbackController?.detachService(this)
        mediaSession?.release()
        mediaSession = null
        player?.release()
        player = null
        serviceScope.cancel()
        super.onDestroy()
    }

    fun setAudioOnlyTrackSelection(audioOnly: Boolean) {
        val exo = player ?: return
        val params = exo.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, audioOnly)
            .build()
        exo.trackSelectionParameters = params
        if (audioOnly) {
            exo.clearVideoSurface()
        }
        updatePlaybackNotification()
    }

    fun updatePlaybackNotification() {
        val session = mediaSession ?: return
        val container = (application as? SameBeatApp)?.container
        val showNotif = container?.preferencesRepository?.preferences?.value?.playbackNotification ?: true
        val notification = buildSameBeatNotification(session)
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (showNotif || (player?.isPlaying == true)) {
            nm.notify(NOTIFICATION_ID, notification)
        }
    }

    private fun handleServiceAction(action: String) {
        val container = (application as? SameBeatApp)?.container ?: return
        val controller = container.playbackController
        when (action) {
            ACTION_PREVIOUS -> controller.skipPrevious()
            ACTION_PLAY_PAUSE -> controller.togglePlayPause()
            ACTION_NEXT -> controller.skipNext()
            ACTION_SHOW_VIDEO_POPUP -> {
                controller.switchPlaybackMode(PlaybackMode.VIDEO_POPUP, showOverlayIfBackgrounded = true)
            }
            ACTION_SWITCH_AUDIO_ONLY -> {
                controller.switchToAudioOnlyFromOverlay()
            }
            ACTION_CLOSE_ROOM -> {
                controller.stopAndLeaveRoom()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun buildSameBeatNotification(session: MediaSession): Notification {
        val exo = session.player
        val container = (application as? SameBeatApp)?.container
        val room = container?.roomSyncRepository?.activeRoom?.value
        val track = room?.currentTrack
        val isPlaying = exo.isPlaying || (room?.isPlaying == true)

        val title = track?.title?.ifBlank { "SameBeat" }
            ?: exo.mediaMetadata.title?.toString()
            ?: "SameBeat"
        val artist = track?.artist?.ifBlank { "Warm Vinyl Hangout" }
            ?: exo.mediaMetadata.artist?.toString()
            ?: "Listening together"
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
        val showVideoPopupAction = NotificationCompat.Action(
            R.drawable.ic_notif_video_popup,
            getString(R.string.action_show_video_popup),
            servicePendingIntent(ACTION_SHOW_VIDEO_POPUP, 204)
        )
        val closeAction = NotificationCompat.Action(
            R.drawable.ic_notif_close,
            getString(R.string.action_close_room),
            servicePendingIntent(ACTION_CLOSE_ROOM, 205)
        )

        val mediaStyle = MediaStyleNotificationHelper.MediaStyle(session)
            .setShowActionsInCompactView(0, 1, 2)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_samebeat)
            .setSubText(roomLabel)
            .setContentTitle(title)
            .setContentText(artist)
            .setLargeIcon(cachedArtworkBitmap)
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
            .addAction(showVideoPopupAction)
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
            if (bitmap != null) {
                val safeCopy = bitmap.copy(Bitmap.Config.ARGB_8888, false)
                val palette = runCatching { Palette.from(safeCopy).generate() }.getOrNull()
                val rawColor = palette?.getDarkVibrantColor(
                    palette.getDarkMutedColor(
                        palette.getDominantColor(DEFAULT_NOTIFICATION_BG)
                    )
                ) ?: DEFAULT_NOTIFICATION_BG
                // Blend toward deep espresso so cream-white notification text always pops clearly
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
        try {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "SameBeat::ScreenOffAudioWakeLock"
                ).apply { setReferenceCounted(false) }
            }
            if (wakeLock?.isHeld == false) {
                // Bounded 4-hour safety timeout, re-acquired on playback state transitions
                wakeLock?.acquire(4 * 60 * 60 * 1000L)
            }
        } catch (_: Exception) {
            // Gracefully ignore if OEM restricts wake lock
        }
    }

    private fun releasePartialWakeLock() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (_: Exception) {
            // Ignore
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_desc)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            nm.createNotificationChannel(channel)
        }
    }

    private inner class SessionCallback : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): MediaSession.ConnectionResult {
            val sessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                .add(SessionCommand(ACTION_SHOW_VIDEO_POPUP, Bundle.EMPTY))
                .add(SessionCommand(ACTION_SWITCH_AUDIO_ONLY, Bundle.EMPTY))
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
        const val CHANNEL_ID = "samebeat_playback_channel"
        const val NOTIFICATION_ID = 7001

        const val ACTION_PREVIOUS = "com.listen.samebeat.action.PREVIOUS"
        const val ACTION_PLAY_PAUSE = "com.listen.samebeat.action.PLAY_PAUSE"
        const val ACTION_NEXT = "com.listen.samebeat.action.NEXT"
        const val ACTION_SHOW_VIDEO_POPUP = "com.listen.samebeat.action.SHOW_VIDEO_POPUP"
        const val ACTION_SWITCH_AUDIO_ONLY = "com.listen.samebeat.action.SWITCH_AUDIO_ONLY"
        const val ACTION_CLOSE_ROOM = "com.listen.samebeat.action.CLOSE_ROOM"

        private val DEFAULT_NOTIFICATION_BG = Color.parseColor("#1C1715")
    }
}
