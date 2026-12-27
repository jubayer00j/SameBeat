package com.listen.samebeat.playback

import com.listen.samebeat.data.model.RepeatMode
import com.listen.samebeat.data.model.RoomState
import com.listen.samebeat.data.model.Track

/**
 * Local/solo playback state used when the user is listening without an active Firebase room.
 */
data class SoloPlaybackState(
    val currentTrack: Track? = null,
    val queue: List<Track> = emptyList(),
    val history: List<Track> = emptyList(),
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val autoplay: Boolean = true
)

/**
 * Payload used to seed a newly created Firebase room from active solo playback
 * so the track continues at its exact timestamp with the Up Next queue intact.
 */
data class RoomSeedPayload(
    val currentTrack: Track? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val autoplay: Boolean = true,
    val queue: List<Track> = emptyList()
)

/**
 * Pure solo queue & handoff state transitions (unit-tested independently of Android/Firebase).
 */
object SoloQueueManager {
    private const val MAX_HISTORY = 30

    fun playNow(state: SoloPlaybackState, track: Track): SoloPlaybackState {
        val nextHistory = state.currentTrack
            ?.takeIf { it.id.isNotBlank() && it.id != track.id }
            ?.let { (state.history + it).takeLast(MAX_HISTORY) }
            ?: state.history
        return state.copy(
            currentTrack = track,
            history = nextHistory,
            isPlaying = true,
            positionMs = 0L
        )
    }

    fun addToQueue(state: SoloPlaybackState, track: Track, playNext: Boolean): SoloPlaybackState {
        val rowTrack = track.withQueueRowId()
        if (state.currentTrack == null) {
            return playNow(state, rowTrack)
        }
        val updatedQueue = if (playNext) {
            listOf(rowTrack) + state.queue
        } else {
            state.queue + rowTrack
        }
        return state.copy(queue = updatedQueue)
    }

    fun removeFromQueueAt(state: SoloPlaybackState, index: Int): SoloPlaybackState {
        if (index !in state.queue.indices) return state
        val mutable = state.queue.toMutableList()
        mutable.removeAt(index)
        return state.copy(queue = mutable)
    }

    fun removeFromQueue(state: SoloPlaybackState, trackId: String): SoloPlaybackState {
        val idx = state.queue.indexOfFirst { it.id == trackId }
        return if (idx >= 0) removeFromQueueAt(state, idx) else state
    }

    /**
     * Filters [candidates] to exclude the current track, existing queue, and recent history,
     * then transitions playback to the first fresh track and appends the rest to the solo queue.
     * Returns a stopped state when no fresh tracks remain.
     */
    fun applyAutoplayTracks(
        state: SoloPlaybackState,
        candidates: List<Track>,
        maxToAppend: Int = 10
    ): SoloPlaybackState {
        val excludedIds = buildSet {
            state.currentTrack?.id?.takeIf { it.isNotBlank() }?.let(::add)
            state.queue.forEach { if (it.id.isNotBlank()) add(it.id) }
            state.history.forEach { if (it.id.isNotBlank()) add(it.id) }
        }
        val fresh = candidates
            .filter { it.id.isNotBlank() && it.id !in excludedIds }
            .distinctBy { it.id }
            .take(maxToAppend.coerceAtLeast(1))
        if (fresh.isEmpty()) {
            return state.copy(isPlaying = false, positionMs = 0L)
        }
        val nextHistory = state.currentTrack
            ?.takeIf { it.id.isNotBlank() }
            ?.let { (state.history + it).takeLast(MAX_HISTORY) }
            ?: state.history
        return state.copy(
            currentTrack = fresh.first(),
            queue = state.queue + fresh.drop(1),
            history = nextHistory,
            isPlaying = true,
            positionMs = 0L
        )
    }

    fun moveInQueue(state: SoloPlaybackState, fromIndex: Int, toIndex: Int): SoloPlaybackState {
        if (fromIndex !in state.queue.indices || toIndex !in state.queue.indices || fromIndex == toIndex) {
            return state
        }
        val mutable = state.queue.toMutableList()
        val moved = mutable.removeAt(fromIndex)
        mutable.add(toIndex, moved)
        return state.copy(queue = mutable)
    }

    fun shuffleQueue(state: SoloPlaybackState): SoloPlaybackState {
        if (state.queue.size <= 1) return state
        return state.copy(queue = state.queue.shuffled())
    }

    fun clearQueue(state: SoloPlaybackState): SoloPlaybackState =
        state.copy(queue = emptyList())

    fun restoreQueue(state: SoloPlaybackState, previousQueue: List<Track>): SoloPlaybackState =
        state.copy(queue = previousQueue.toList())

    fun playAll(state: SoloPlaybackState, tracks: List<Track>, shuffle: Boolean): SoloPlaybackState {
        if (tracks.isEmpty()) return state
        val ordered = if (shuffle) tracks.shuffled() else tracks
        val first = ordered.first()
        val rest = ordered.drop(1)
        val nextHistory = state.currentTrack
            ?.takeIf { it.id.isNotBlank() && it.id != first.id }
            ?.let { (state.history + it).takeLast(MAX_HISTORY) }
            ?: state.history
        return state.copy(
            currentTrack = first,
            queue = rest,
            history = nextHistory,
            isPlaying = true,
            positionMs = 0L
        )
    }

    fun queueAll(state: SoloPlaybackState, tracks: List<Track>): SoloPlaybackState {
        if (tracks.isEmpty()) return state
        return if (state.currentTrack == null) {
            playAll(state, tracks, shuffle = false)
        } else {
            state.copy(queue = state.queue + tracks)
        }
    }

    fun skipToNext(state: SoloPlaybackState, fromTrackEnd: Boolean = false): SoloPlaybackState {
        val current = state.currentTrack
        if (fromTrackEnd && state.repeatMode == RepeatMode.TRACK && current != null) {
            return state.copy(positionMs = 0L, isPlaying = true)
        }
        if (state.queue.isNotEmpty()) {
            val nextTrack = state.queue.first()
            val remaining = state.queue.drop(1)
            val updatedQueue = if (state.repeatMode == RepeatMode.QUEUE && current != null) {
                remaining + current
            } else {
                remaining
            }
            val nextHistory = current
                ?.takeIf { it.id.isNotBlank() }
                ?.let { (state.history + it).takeLast(MAX_HISTORY) }
                ?: state.history
            return state.copy(
                currentTrack = nextTrack,
                queue = updatedQueue,
                history = nextHistory,
                isPlaying = true,
                positionMs = 0L
            )
        }
        if (state.repeatMode == RepeatMode.QUEUE && current != null) {
            return state.copy(positionMs = 0L, isPlaying = true)
        }
        return state.copy(isPlaying = false, positionMs = 0L)
    }

    fun skipToPrevious(state: SoloPlaybackState): SoloPlaybackState {
        val previous = state.history.lastOrNull() ?: return state.copy(positionMs = 0L)
        val remainingHistory = state.history.dropLast(1)
        val updatedQueue = state.currentTrack
            ?.takeIf { it.id.isNotBlank() }
            ?.let { listOf(it) + state.queue }
            ?: state.queue
        return state.copy(
            currentTrack = previous,
            queue = updatedQueue,
            history = remainingHistory,
            isPlaying = true,
            positionMs = 0L
        )
    }

    fun toRoomSeed(
        state: SoloPlaybackState,
        livePositionMs: Long,
        liveIsPlaying: Boolean
    ): RoomSeedPayload {
        val track = state.currentTrack
        val safePos = livePositionMs.coerceAtLeast(0L).let { pos ->
            val dur = track?.durationMs ?: 0L
            if (dur > 0L) pos.coerceIn(0L, dur) else pos
        }
        return RoomSeedPayload(
            currentTrack = track,
            isPlaying = track != null && liveIsPlaying,
            positionMs = if (track != null) safePos else 0L,
            repeatMode = state.repeatMode,
            autoplay = state.autoplay,
            queue = state.queue.toList()
        )
    }

    fun fromRoomState(
        room: RoomState,
        livePositionMs: Long,
        keepPlaying: Boolean
    ): SoloPlaybackState {
        val track = room.currentTrack
        val safePos = livePositionMs.coerceAtLeast(0L).let { pos ->
            val dur = track?.durationMs ?: 0L
            if (dur > 0L) pos.coerceIn(0L, dur) else pos
        }
        return SoloPlaybackState(
            currentTrack = track,
            queue = room.queue.toList(),
            history = emptyList(),
            isPlaying = track != null && keepPlaying,
            positionMs = if (track != null) safePos else 0L,
            repeatMode = room.repeatMode,
            autoplay = room.autoplay
        )
    }
}
