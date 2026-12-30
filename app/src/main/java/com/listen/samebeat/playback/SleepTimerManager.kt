package com.listen.samebeat.playback

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale

sealed class SleepTimerMode {
    data object Off : SleepTimerMode()
    data class Timed(val targetEpochMs: Long, val durationMinutes: Int) : SleepTimerMode()
    data class EndOfTrack(val boundTrackKey: String = "") : SleepTimerMode()
}

data class SleepTimerState(
    val mode: SleepTimerMode = SleepTimerMode.Off,
    val remainingMs: Long = 0L
) {
    val isActive: Boolean get() = mode !is SleepTimerMode.Off

    fun compactLabel(): String = when (mode) {
        SleepTimerMode.Off -> "Off"
        is SleepTimerMode.EndOfTrack -> "End of track"
        is SleepTimerMode.Timed -> SleepTimerMath.formatRemaining(remainingMs)
    }

    fun settingsSubtitle(): String = when (mode) {
        SleepTimerMode.Off -> "Off"
        is SleepTimerMode.EndOfTrack -> "Stops at end of current track"
        is SleepTimerMode.Timed -> "${SleepTimerMath.formatRemaining(remainingMs)} remaining"
    }
}

enum class EndOfTrackTransitionAction {
    NONE,
    FIRE_PAUSE,
    CANCEL_TRACK_CHANGED
}

object SleepTimerMath {
    val PRESET_MINUTES: List<Int> = listOf(5, 10, 15, 30, 45, 60)
    const val MIN_CUSTOM_MINUTES: Int = 1
    const val MAX_CUSTOM_MINUTES: Int = 480
    const val MAX_CUSTOM_HOURS: Int = 8
    const val NATURAL_END_WINDOW_MS: Long = 3_000L

    fun validateCustomDuration(hours: Int, minutes: Int): Int? {
        if (hours < 0 || hours > MAX_CUSTOM_HOURS) return null
        if (minutes < 0 || minutes > 59) return null
        val total = hours * 60 + minutes
        return total.takeIf { it in MIN_CUSTOM_MINUTES..MAX_CUSTOM_MINUTES }
    }

    fun parseCustomMinutes(rawInput: String): Int? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty() || trimmed.any { !it.isDigit() }) return null
        val value = trimmed.toIntOrNull() ?: return null
        return value.takeIf { it in MIN_CUSTOM_MINUTES..MAX_CUSTOM_MINUTES }
    }

    fun formatDurationShort(totalMinutes: Int): String {
        val safe = totalMinutes.coerceAtLeast(0)
        val h = safe / 60
        val m = safe % 60
        return when {
            h > 0 && m > 0 -> "${h}h ${m}m"
            h > 0 -> "${h}h"
            else -> "$m min"
        }
    }

    fun computeRemainingMs(targetEpochMs: Long, nowEpochMs: Long): Long =
        (targetEpochMs - nowEpochMs).coerceAtLeast(0L)

    fun isExpired(targetEpochMs: Long, nowEpochMs: Long): Boolean =
        nowEpochMs >= targetEpochMs

    fun formatRemaining(remainingMs: Long): String {
        val totalSec = ((remainingMs + 999L) / 1000L).coerceAtLeast(0L)
        val hours = totalSec / 3600L
        val minutes = (totalSec % 3600L) / 60L
        val seconds = totalSec % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    /**
     * Decides whether an End-of-Track sleep timer should fire or cancel on a track end/change.
     * - Fires ONLY when the bound track ends naturally (`isNaturalPlaybackEnd == true`) or when a
     *   room auto-advances within [nearEndWindowMs] of the bound track's duration.
     * - Cancels (without pausing) if the track changes mid-song (remote skip, local skip, queue edit,
     *   or track removed).
     */
    fun decideEndOfTrackAction(
        mode: SleepTimerMode,
        previousTrackKey: String?,
        newTrackKey: String?,
        isNaturalPlaybackEnd: Boolean,
        previousPositionMs: Long = 0L,
        previousDurationMs: Long = 0L,
        nearEndWindowMs: Long = NATURAL_END_WINDOW_MS
    ): EndOfTrackTransitionAction {
        val eot = mode as? SleepTimerMode.EndOfTrack ?: return EndOfTrackTransitionAction.NONE
        val bound = eot.boundTrackKey

        if (isNaturalPlaybackEnd) {
            return if (bound.isBlank() || bound == previousTrackKey) {
                EndOfTrackTransitionAction.FIRE_PAUSE
            } else {
                EndOfTrackTransitionAction.NONE
            }
        }

        // Unexpected track transition (skip / queue edit / track removed)
        if (previousTrackKey.isNullOrBlank() || previousTrackKey == newTrackKey) {
            return EndOfTrackTransitionAction.NONE
        }

        val matchesBound = bound.isNotBlank() && previousTrackKey == bound
        val reachedNaturalEnd = matchesBound &&
            previousDurationMs > 0L &&
            previousPositionMs >= (previousDurationMs - nearEndWindowMs).coerceAtLeast(0L)

        return if (reachedNaturalEnd) {
            EndOfTrackTransitionAction.FIRE_PAUSE
        } else {
            EndOfTrackTransitionAction.CANCEL_TRACK_CHANGED
        }
    }
}

/**
 * Service-backed sleep timer manager that survives screen-off and app restarts.
 * Persists target epoch timestamp (or bound track key) in SharedPreferences and executes
 * its countdown inside the foreground [SameBeatPlaybackService] scope whenever attached.
 */
class SleepTimerManager(context: Context) {

    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    private val fallbackScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var attachedServiceScope: CoroutineScope? = null
    private var countdownJob: Job? = null
    private var onTimerFiredCallback: (() -> Unit)? = null

    private val _state = MutableStateFlow(SleepTimerState())
    val state: StateFlow<SleepTimerState> = _state.asStateFlow()

    private val _endedEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val endedEvents: SharedFlow<String> = _endedEvents.asSharedFlow()

    init {
        restorePersistedTimer()
    }

    fun setOnTimerFiredListener(listener: () -> Unit) {
        onTimerFiredCallback = listener
    }

    fun attachServiceScope(scope: CoroutineScope) {
        attachedServiceScope = scope
        if (_state.value.mode is SleepTimerMode.Timed) {
            startCountdownLoop()
        }
    }

    fun detachServiceScope() {
        attachedServiceScope = null
        if (_state.value.mode is SleepTimerMode.Timed) {
            startCountdownLoop()
        }
    }

    fun setDurationMinutes(minutes: Int) {
        if (minutes <= 0) {
            cancel()
            return
        }
        val safeMinutes = minutes.coerceIn(SleepTimerMath.MIN_CUSTOM_MINUTES, SleepTimerMath.MAX_CUSTOM_MINUTES)
        val now = System.currentTimeMillis()
        val target = now + safeMinutes * 60_000L
        persist(MODE_TIMED, target, safeMinutes, "")
        _state.value = SleepTimerState(
            mode = SleepTimerMode.Timed(targetEpochMs = target, durationMinutes = safeMinutes),
            remainingMs = SleepTimerMath.computeRemainingMs(target, now)
        )
        startCountdownLoop()
    }

    fun setEndOfCurrentTrack(boundTrackKey: String = "") {
        countdownJob?.cancel()
        countdownJob = null
        val cleanKey = boundTrackKey.trim()
        persist(MODE_END_OF_TRACK, 0L, 0, cleanKey)
        _state.value = SleepTimerState(
            mode = SleepTimerMode.EndOfTrack(boundTrackKey = cleanKey),
            remainingMs = 0L
        )
    }

    fun cancel() {
        countdownJob?.cancel()
        countdownJob = null
        persist(MODE_OFF, 0L, 0, "")
        _state.value = SleepTimerState(mode = SleepTimerMode.Off, remainingMs = 0L)
    }

    /**
     * Called when playback naturally reaches the end of [endedTrackKey] (`Player.STATE_ENDED`).
     * Returns true if the End-of-Track sleep timer matched and fired (caller pauses locally).
     */
    fun consumeEndOfTrackIfMatching(endedTrackKey: String): Boolean {
        val action = SleepTimerMath.decideEndOfTrackAction(
            mode = _state.value.mode,
            previousTrackKey = endedTrackKey,
            newTrackKey = null,
            isNaturalPlaybackEnd = true
        )
        if (action != EndOfTrackTransitionAction.FIRE_PAUSE) return false
        cancel()
        fireTimerEnded()
        return true
    }

    /**
     * Called when the active track changes outside of local `STATE_ENDED` (e.g., remote skip,
     * local skip, queue edit, or track removed).
     * - Returns true ONLY if the bound track had reached its natural end (room auto-advanced);
     *   in that case the timer fires and caller pauses locally.
     * - Otherwise cancels the End-of-Track timer and emits a cancellation snackbar without pausing.
     */
    fun handleTrackTransition(
        previousTrackKey: String?,
        newTrackKey: String?,
        previousPositionMs: Long,
        previousDurationMs: Long
    ): Boolean {
        return when (
            SleepTimerMath.decideEndOfTrackAction(
                mode = _state.value.mode,
                previousTrackKey = previousTrackKey,
                newTrackKey = newTrackKey,
                isNaturalPlaybackEnd = false,
                previousPositionMs = previousPositionMs,
                previousDurationMs = previousDurationMs
            )
        ) {
            EndOfTrackTransitionAction.FIRE_PAUSE -> {
                cancel()
                fireTimerEnded()
                true
            }
            EndOfTrackTransitionAction.CANCEL_TRACK_CHANGED -> {
                cancel()
                _endedEvents.tryEmit(TIMER_CANCELLED_TRACK_CHANGED_MESSAGE)
                false
            }
            EndOfTrackTransitionAction.NONE -> false
        }
    }

    private fun restorePersistedTimer() {
        when (prefs.getString(KEY_MODE, MODE_OFF)) {
            MODE_TIMED -> {
                val target = prefs.getLong(KEY_TARGET_EPOCH_MS, 0L)
                val minutes = prefs.getInt(KEY_DURATION_MINUTES, 0)
                val now = System.currentTimeMillis()
                if (target > now && minutes > 0) {
                    _state.value = SleepTimerState(
                        mode = SleepTimerMode.Timed(targetEpochMs = target, durationMinutes = minutes),
                        remainingMs = SleepTimerMath.computeRemainingMs(target, now)
                    )
                    startCountdownLoop()
                } else {
                    persist(MODE_OFF, 0L, 0, "")
                    _state.value = SleepTimerState()
                }
            }
            MODE_END_OF_TRACK -> {
                val boundKey = prefs.getString(KEY_BOUND_TRACK_KEY, "").orEmpty()
                _state.value = SleepTimerState(
                    mode = SleepTimerMode.EndOfTrack(boundTrackKey = boundKey),
                    remainingMs = 0L
                )
            }
            else -> {
                _state.value = SleepTimerState()
            }
        }
    }

    private fun startCountdownLoop() {
        countdownJob?.cancel()
        val activeScope = attachedServiceScope ?: fallbackScope
        countdownJob = activeScope.launch {
            while (isActive) {
                val mode = _state.value.mode as? SleepTimerMode.Timed ?: break
                val now = System.currentTimeMillis()
                if (SleepTimerMath.isExpired(mode.targetEpochMs, now)) {
                    cancel()
                    fireTimerEnded()
                    break
                }
                _state.value = SleepTimerState(
                    mode = mode,
                    remainingMs = SleepTimerMath.computeRemainingMs(mode.targetEpochMs, now)
                )
                delay(1_000L)
            }
        }
    }

    private fun fireTimerEnded() {
        onTimerFiredCallback?.invoke()
        _endedEvents.tryEmit(TIMER_ENDED_MESSAGE)
    }

    private fun persist(mode: String, targetEpochMs: Long, durationMinutes: Int, boundTrackKey: String) {
        prefs.edit()
            .putString(KEY_MODE, mode)
            .putLong(KEY_TARGET_EPOCH_MS, targetEpochMs)
            .putInt(KEY_DURATION_MINUTES, durationMinutes)
            .putString(KEY_BOUND_TRACK_KEY, boundTrackKey)
            .apply()
    }

    companion object {
        const val TIMER_ENDED_MESSAGE = "Sleep timer ended — playback paused"
        const val TIMER_CANCELLED_TRACK_CHANGED_MESSAGE = "Sleep timer cancelled — track changed"
        private const val PREFS_NAME = "samebeat_sleep_timer_prefs"
        private const val KEY_MODE = "mode"
        private const val KEY_TARGET_EPOCH_MS = "target_epoch_ms"
        private const val KEY_DURATION_MINUTES = "duration_minutes"
        private const val KEY_BOUND_TRACK_KEY = "bound_track_key"
        private const val MODE_OFF = "OFF"
        private const val MODE_TIMED = "TIMED"
        private const val MODE_END_OF_TRACK = "END_OF_TRACK"
    }
}
