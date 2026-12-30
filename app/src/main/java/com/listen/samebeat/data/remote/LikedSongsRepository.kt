package com.listen.samebeat.data.remote

import com.listen.samebeat.data.local.LikedSongDao
import com.listen.samebeat.data.local.LikedSongEntity
import com.listen.samebeat.data.local.SecureCookieStore
import com.listen.samebeat.data.local.toTrack
import com.listen.samebeat.data.model.Track
import com.listen.samebeat.data.model.YtMusicStatus
import com.listen.samebeat.ui.LikedSongsReconciler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Process-wide, service-safe repository for two-way YouTube Music Liked Songs state.
 * Owned by [com.listen.samebeat.SameBeatContainer] so notification / MediaSession Like
 * actions work reliably even after Activity/ViewModel process death.
 */
class LikedSongsRepository(
    private val likedSongDao: LikedSongDao,
    private val secureCookieStore: SecureCookieStore,
    private val innerTubeClient: InnerTubeClient,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    private val _likedSongs = MutableStateFlow<List<Track>>(emptyList())
    val likedSongs: StateFlow<List<Track>> = _likedSongs.asStateFlow()

    val likedTrackIds: StateFlow<Set<String>> = _likedSongs
        .map { list -> list.mapTo(HashSet(list.size)) { it.id } }
        .stateIn(scope, SharingStarted.Eagerly, emptySet())

    private val inFlightLikeToggles = ConcurrentHashMap<String, Pair<Track, Boolean>>()

    init {
        scope.launch {
            likedSongDao.observeAll().collect { cached ->
                val mapped = cached.map { it.toTrack() }
                if (inFlightLikeToggles.isEmpty()) {
                    _likedSongs.value = mapped
                } else {
                    _likedSongs.value = LikedSongsReconciler.mergeRefreshWithInFlight(
                        refreshedList = mapped,
                        inFlightDesired = inFlightLikeToggles
                    )
                }
            }
        }
    }

    fun isLiked(videoId: String): Boolean {
        if (videoId.isBlank()) return false
        return videoId in likedTrackIds.value
    }

    fun applyRefreshedLikedSongs(fetched: List<Track>, isComplete: Boolean = true) {
        val base = InnerTubePaginationHelper.reconcileFetchedSet(
            existing = _likedSongs.value,
            fetched = InnerTubePaginationHelper.PaginatedFetchResult(
                items = fetched,
                pagesFetched = 1,
                isComplete = isComplete
            ),
            keyOf = { it.id }
        )
        _likedSongs.value = LikedSongsReconciler.mergeRefreshWithInFlight(
            refreshedList = base,
            inFlightDesired = inFlightLikeToggles
        )
    }

    fun clearAll() {
        inFlightLikeToggles.clear()
        _likedSongs.value = emptyList()
        scope.launch {
            runCatching { likedSongDao.clearAll() }
        }
    }

    /**
     * Optimistically toggles like/unlike for [track], persists to Room, syncs to YouTube Music
     * via [InnerTubeClient], and rolls back cleanly on failure.
     * Safe to invoke from either the UI or headless [com.listen.samebeat.playback.SameBeatPlaybackService].
     */
    fun toggleLike(track: Track, onFeedback: ((String) -> Unit)? = null) {
        if (track.id.isBlank()) return
        if (secureCookieStore.status.value != YtMusicStatus.CONNECTED || secureCookieStore.getCredentials() == null) {
            onFeedback?.invoke("Connect your music account in Settings to like songs")
            return
        }
        // Per-track in-flight guard: ignore double-taps while a request for this track is running
        if (inFlightLikeToggles.containsKey(track.id)) return

        val existingEntry = _likedSongs.value.firstOrNull { it.id == track.id }
        val wasLiked = existingEntry != null
        val targetLiked = !wasLiked
        inFlightLikeToggles[track.id] = track to targetLiked

        // Optimistic update targeting ONLY this track
        _likedSongs.value = LikedSongsReconciler.applyTrackLikeState(
            currentList = _likedSongs.value,
            track = track,
            liked = targetLiked
        )

        scope.launch {
            try {
                runCatching {
                    if (targetLiked) {
                        likedSongDao.upsert(
                            LikedSongEntity(
                                id = track.id,
                                title = track.title.ifBlank { "Untitled" },
                                artist = track.artist,
                                thumbUrl = track.thumbUrl,
                                durationMs = track.durationMs,
                                cachedAtMs = System.currentTimeMillis()
                            )
                        )
                    } else {
                        likedSongDao.deleteById(track.id)
                    }
                }

                val result = if (targetLiked) {
                    innerTubeClient.likeTrack(track.id)
                } else {
                    innerTubeClient.unlikeTrack(track.id)
                }

                result.onSuccess {
                    onFeedback?.invoke(
                        if (targetLiked) "Added \"${track.title}\" to Liked Music"
                        else "Removed \"${track.title}\" from Liked Music"
                    )
                }.onFailure { err ->
                    val restoreTrack = existingEntry ?: track
                    _likedSongs.value = LikedSongsReconciler.applyTrackLikeState(
                        currentList = _likedSongs.value,
                        track = restoreTrack,
                        liked = wasLiked
                    )
                    runCatching {
                        if (wasLiked) {
                            likedSongDao.upsert(
                                LikedSongEntity(
                                    id = restoreTrack.id,
                                    title = restoreTrack.title,
                                    artist = restoreTrack.artist,
                                    thumbUrl = restoreTrack.thumbUrl,
                                    durationMs = restoreTrack.durationMs,
                                    cachedAtMs = System.currentTimeMillis()
                                )
                            )
                        } else {
                            likedSongDao.deleteById(track.id)
                        }
                    }
                    onFeedback?.invoke(err.message ?: "Couldn't sync like with your music account")
                }
            } finally {
                inFlightLikeToggles.remove(track.id)
            }
        }
    }
}
