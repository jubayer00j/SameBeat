package com.listen.samebeat.playback

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.media3.exoplayer.ExoPlayer
import coil.ImageLoader
import coil.load
import com.listen.samebeat.MainActivity
import com.listen.samebeat.R
import com.listen.samebeat.data.model.Track
import kotlin.math.abs

/**
 * Draggable floating pop-up video overlay (SYSTEM_ALERT_WINDOW) styled in the Warm Amber Vinyl theme
 * matching the 3-screen UI mockup.
 *
 * Includes:
 *  - Video TextureView + album art backdrop
 *  - Highlighted circular amber Music Note icon labeled "Audio-Only"
 *  - Play/Pause, Next, Expand (back to app), and Close (X) controls
 *
 * When "Audio-Only" is tapped, immediately removes the overlay window completely (zero widget left),
 * detaches video decoding, and hands off seamlessly to the screen-off MediaSessionService audio stream.
 */
class FloatingVideoOverlayManager(
    private val context: Context,
    private val imageLoader: ImageLoader,
    private val onPlayPause: () -> Unit,
    private val onNext: () -> Unit,
    private val onSwitchToAudioOnly: () -> Unit,
    private val onCloseOverlay: () -> Unit
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var rootView: View? = null
    private var textureView: TextureView? = null
    private var backdropImage: ImageView? = null
    private var playPauseButton: ImageView? = null
    private var titleLabel: TextView? = null
    private var attachedPlayer: ExoPlayer? = null

    val isShowing: Boolean get() = rootView != null

    fun canDrawOverlays(): Boolean = Settings.canDrawOverlays(context)

    fun show(player: ExoPlayer?, track: Track?, isPlaying: Boolean): Boolean {
        if (!canDrawOverlays()) return false

        if (rootView != null) {
            update(player, track, isPlaying)
            return true
        }

        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val widthPx = dp(184)
        val params = WindowManager.LayoutParams(
            widthPx,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(14)
            y = dp(74)
        }

        val card = buildOverlayView(params)
        rootView = card
        try {
            windowManager.addView(card, params)
            update(player, track, isPlaying)
            return true
        } catch (_: Exception) {
            rootView = null
            return false
        }
    }

    fun update(player: ExoPlayer?, track: Track?, isPlaying: Boolean) {
        if (rootView == null) return
        if (attachedPlayer !== player) {
            attachedPlayer?.clearVideoTextureView(textureView)
            attachedPlayer = player
            if (player != null && textureView != null) {
                player.setVideoTextureView(textureView)
            }
        }
        titleLabel?.text = track?.title?.ifBlank { "SameBeat" } ?: "SameBeat"
        playPauseButton?.setImageResource(
            if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        )
        val thumb = track?.thumbUrl
        if (!thumb.isNullOrBlank()) {
            backdropImage?.load(thumb, imageLoader) {
                crossfade(true)
            }
        }
    }

    /**
     * Completely removes the floating video overlay from WindowManager and detaches ExoPlayer's
     * video surface so NO floating widget remains on screen.
     */
    fun dismiss() {
        attachedPlayer?.clearVideoTextureView(textureView)
        attachedPlayer = null
        val view = rootView
        if (view != null) {
            runCatching { windowManager.removeViewImmediate(view) }
        }
        rootView = null
        textureView = null
        backdropImage = null
        playPauseButton = null
        titleLabel = null
    }

    private fun buildOverlayView(params: WindowManager.LayoutParams): View {
        val cardBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(18).toFloat()
            setColor(Color.parseColor("#EE1C1715"))
            setStroke(dp(1), Color.parseColor("#66FFAD42"))
        }

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg
            elevation = dp(10).toFloat()
            clipToOutline = true
        }

        // Video + Backdrop Viewport (16:10 compact aspect matching mockup Screen 3)
        val mediaFrame = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(118)
            )
            setBackgroundColor(Color.parseColor("#120F0E"))
        }

        val backdrop = ImageView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            scaleType = ImageView.ScaleType.CENTER_CROP
            alpha = 0.72f
        }
        backdropImage = backdrop
        mediaFrame.addView(backdrop)

        val videoTexture = TextureView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        textureView = videoTexture
        mediaFrame.addView(videoTexture)

        // Subtle warm dark scrim so the highlighted amber Music Note button pops
        val scrim = View(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#55120F0E"), Color.parseColor("#BB120F0E"))
            )
        }
        mediaFrame.addView(scrim)

        // Top row: Expand (left) and Close X (right)
        val expandBtn = ImageView(context).apply {
            layoutParams = FrameLayout.LayoutParams(dp(28), dp(28), Gravity.TOP or Gravity.START).apply {
                setMargins(dp(6), dp(6), 0, 0)
            }
            setPadding(dp(5), dp(5), dp(5), dp(5))
            setImageResource(android.R.drawable.ic_menu_crop)
            setColorFilter(Color.parseColor("#F7F2EC"))
            contentDescription = "Expand"
            setOnClickListener {
                val intent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
                context.startActivity(intent)
            }
        }
        mediaFrame.addView(expandBtn)

        val closeBtn = ImageView(context).apply {
            layoutParams = FrameLayout.LayoutParams(dp(28), dp(28), Gravity.TOP or Gravity.END).apply {
                setMargins(0, dp(6), dp(6), 0)
            }
            setPadding(dp(5), dp(5), dp(5), dp(5))
            setImageResource(R.drawable.ic_notif_close)
            setColorFilter(Color.parseColor("#F7F2EC"))
            contentDescription = "Close"
            setOnClickListener { onCloseOverlay() }
        }
        mediaFrame.addView(closeBtn)

        // Center highlighted circular amber Music Note icon + "Audio-Only" label
        val audioOnlyContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            ).apply {
                topMargin = dp(8)
            }
            setOnClickListener { onSwitchToAudioOnly() }
        }

        val amberCircle = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.parseColor("#FFAD42"), Color.parseColor("#FF7A56"))
        ).apply {
            shape = GradientDrawable.OVAL
        }

        val musicNoteBtn = ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(46), dp(46))
            setPadding(dp(11), dp(11), dp(11), dp(11))
            background = amberCircle
            setImageResource(R.drawable.ic_music_note)
            setColorFilter(Color.parseColor("#120F0E"))
            contentDescription = context.getString(R.string.action_audio_only)
            elevation = dp(6).toFloat()
        }
        audioOnlyContainer.addView(musicNoteBtn)

        val audioOnlyText = TextView(context).apply {
            text = context.getString(R.string.action_audio_only)
            setTextColor(Color.parseColor("#F7F2EC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            setPadding(0, dp(4), 0, 0)
        }
        audioOnlyContainer.addView(audioOnlyText)
        mediaFrame.addView(audioOnlyContainer)
        root.addView(mediaFrame)

        // Compact bottom playback bar: track title + Play/Pause + Next
        val controlsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(6), dp(8), dp(8))
            setBackgroundColor(Color.parseColor("#1C1715"))
        }

        val title = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setTextColor(Color.parseColor("#F7F2EC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            text = "SameBeat"
        }
        titleLabel = title
        controlsRow.addView(title)

        val playBtn = ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
            setPadding(dp(4), dp(4), dp(4), dp(4))
            setImageResource(android.R.drawable.ic_media_pause)
            setColorFilter(Color.parseColor("#FFAD42"))
            contentDescription = "Play or Pause"
            setOnClickListener { onPlayPause() }
        }
        playPauseButton = playBtn
        controlsRow.addView(playBtn)

        val nextBtn = ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
            setPadding(dp(4), dp(4), dp(4), dp(4))
            setImageResource(android.R.drawable.ic_media_next)
            setColorFilter(Color.parseColor("#F7F2EC"))
            contentDescription = "Next"
            setOnClickListener { onNext() }
        }
        controlsRow.addView(nextBtn)

        root.addView(controlsRow)

        // Smooth drag-anywhere touch listener on the floating window
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        root.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (abs(dx) > 6 || abs(dy) > 6) {
                        // Gravity is TOP|END so moving right reduces x
                        params.x = (initialX - dx).coerceAtLeast(0)
                        params.y = (initialY + dy).coerceAtLeast(0)
                        runCatching { windowManager.updateViewLayout(root, params) }
                        true
                    } else false
                }
                else -> false
            }
        }

        return root
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics
        ).toInt()
}
