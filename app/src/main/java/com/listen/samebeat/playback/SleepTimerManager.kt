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
    data object EndOfTrack : SleepTimerMode()
}

data class SleepTimerState(
    val mode: SleepTimerMode = SleepTimerMode.Off,
    val remainingMs: Long = 0L
) {
    val isActive: Boolean get() = mode !is SleepTimerMode.Off

    fun compactLabel(): String = when (mode) {
        SleepTimerMode.Off -> "Off"
        SleepTimerMode.EndOfTrack -> "End of track"
        is SleepTimerMode.Timed -> SleepTimerMath.formatRemaining(remainingMs)
    }

    fun settingsSubtitle(): String = when (mode) {
        SleepTimerMode.Off -> "Off"
        SleepTimerMode.EndOfTrack -> "Stops at end of current track"
        is SleepTimerMode.Timed -> "${SleepTimerMath.formatRemaining(remainingMs)} remaining"
    }
}

object SleepTimerMath {
    val PRESET_MINUTES: List<Int> = listOf(5, 10, 15, 30, 45, 60)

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
}

/**
 * Service-backed sleep timer manager that survives screen-off and app restarts.
 * Persists target epoch timestamp in SharedPreferences and executes its countdown
 * inside the foreground [SameBeatPlaybackService] scope whenever attached.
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
        val now = System.currentTimeMillis()
        val target = now + minutes * 60_000L
        persist(MODE_TIMED, target, minutes)
        _state.value = SleepTimerState(
            mode = SleepTimerMode.Timed(targetEpochMs = target, durationMinutes = minutes),
            remainingMs = SleepTimerMath.computeRemainingMs(target, now)
        )
        startCountdownLoop()
    }

    fun setEndOfCurrentTrack() {
        countdownJob?.cancel()
        countdownJob = null
        persist(MODE_END_OF_TRACK, 0L, 0)
        _state.value = SleepTimerState(
            mode = SleepTimerMode.EndOfTrack,
            remainingMs = 0L
        )
    }

    fun cancel() {
        countdownJob?.cancel()
        countdownJob = null
        persist(MODE_OFF, 0L, 0)
        _state.value = SleepTimerState(mode = SleepTimerMode.Off, remainingMs = 0L)
    }

    /**
     * Called when the current track finishes. Returns true if End-of-Track sleep timer
     * was active and fired (caller should pause locally and NOT advance/pause the room).
     */
    fun consumeEndOfTrackIfActive(): Boolean {
        if (_state.value.mode !is SleepTimerMode.EndOfTrack) return false
        cancel()
        fireTimerEnded()
        return true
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
                    persist(MODE_OFF, 0L, 0)
                    _state.value = SleepTimerState()
                }
            }
            MODE_END_OF_TRACK -> {
                _state.value = SleepTimerState(mode = SleepTimerMode.EndOfTrack, remainingMs = 0L)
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

    private fun persist(mode: String, targetEpochMs: Long, durationMinutes: Int) {
        prefs.edit()
            .putString(KEY_MODE, mode)
            .putLong(KEY_TARGET_EPOCH_MS, targetEpochMs)
            .putInt(KEY_DURATION_MINUTES, durationMinutes)
            .apply()
    }

    companion object {
        const val TIMER_ENDED_MESSAGE = "Sleep timer ended — playback paused"
        private const val PREFS_NAME = "samebeat_sleep_timer_prefs"
        private const val KEY_MODE = "mode"
        private const val KEY_TARGET_EPOCH_MS = "target_epoch_ms"
        private const val KEY_DURATION_MINUTES = "duration_minutes"
        private const val MODE_OFF = "OFF"
        private const val MODE_TIMED = "TIMED"
        private const val MODE_END_OF_TRACK = "END_OF_TRACK"
    }
}
