package com.listen.samebeat.data.model

enum class RepeatMode {
    OFF,
    TRACK,
    QUEUE;

    fun next(): RepeatMode = when (this) {
        OFF -> QUEUE
        QUEUE -> TRACK
        TRACK -> OFF
    }
}

enum class YtMusicStatus {
    DISCONNECTED,
    CONNECTED,
    EXPIRED
}

enum class AuthProviderType {
    ANONYMOUS,
    EMAIL_PASSWORD,
    GOOGLE,
    LOCAL_GUEST
}

data class Track(
    val id: String = "",
    val title: String = "",
    val artist: String = "",
    val thumbUrl: String = "",
    val durationMs: Long = 0L,
    val addedBy: String = "",
    val likesCount: Int = 0,
    val likedByMe: Boolean = false,
    val queueRowId: String = "",
    val artistChannelId: String = ""
) {
    fun withQueueRowId(): Track =
        if (queueRowId.isNotBlank()) this
        else copy(queueRowId = "q_${java.util.UUID.randomUUID().toString().replace("-", "").take(12)}")

    fun displayArtist(): String = sanitizeArtistDisplay(artist)

    companion object {
        fun sanitizeArtistDisplay(raw: String): String {
            val trimmed = raw.trim()
            return if (trimmed.isBlank() ||
                trimmed.equals("YouTube Music", ignoreCase = true) ||
                trimmed.equals("YT Music", ignoreCase = true)
            ) {
                "Unknown Artist"
            } else {
                trimmed
            }
        }
    }
}

data class ArtistAlbumItem(
    val browseId: String,
    val title: String,
    val subtitle: String = "",
    val thumbUrl: String = ""
)

data class SimilarArtistItem(
    val channelId: String,
    val name: String,
    val subscriberText: String = "",
    val thumbUrl: String = "",
    val isTopResultCard: Boolean = false,
    val isOfficialArtist: Boolean = false
)

data class SearchResults(
    val artists: List<SimilarArtistItem> = emptyList(),
    val tracks: List<Track> = emptyList(),
    val pinnedTopArtist: SimilarArtistItem? = null
)

enum class PlaylistPrivacy(val apiValue: String, val label: String) {
    PRIVATE("PRIVATE", "Private"),
    UNLISTED("UNLISTED", "Unlisted"),
    PUBLIC("PUBLIC", "Public")
}

data class ArtistChannelDetails(
    val channelId: String,
    val name: String,
    val subscriberText: String = "",
    val description: String = "",
    val avatarUrl: String = "",
    val bannerUrl: String = "",
    val isSubscribed: Boolean = false,
    val topSongs: List<Track> = emptyList(),
    val albums: List<ArtistAlbumItem> = emptyList(),
    val singles: List<ArtistAlbumItem> = emptyList(),
    val similarArtists: List<SimilarArtistItem> = emptyList()
)

data class HomeMoodChip(
    val title: String,
    val params: String
)

enum class HomeCardKind {
    TRACK,
    PLAYLIST_OR_ALBUM,
    ARTIST
}

data class HomeCardItem(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val thumbUrl: String = "",
    val kind: HomeCardKind,
    val artistChannelId: String = "",
    val durationMs: Long = 0L
)

sealed class HomeFeedSection {
    abstract val id: String
    abstract val title: String
    abstract val strapline: String

    data class SongRowsShelf(
        override val id: String,
        override val title: String,
        override val strapline: String = "",
        val tracks: List<Track>
    ) : HomeFeedSection()

    data class SpeedDialGrid(
        override val id: String,
        override val title: String,
        override val strapline: String = "",
        val items: List<HomeCardItem>
    ) : HomeFeedSection()

    data class CardCarousel(
        override val id: String,
        override val title: String,
        override val strapline: String = "",
        val cards: List<HomeCardItem>
    ) : HomeFeedSection()

    data class ArtistSpotlightShelf(
        override val id: String,
        override val title: String,
        override val strapline: String = "",
        val artistChannelId: String,
        val artistAvatarUrl: String = "",
        val tracks: List<Track> = emptyList(),
        val cards: List<HomeCardItem> = emptyList()
    ) : HomeFeedSection()
}

data class HomeFeedData(
    val moodChips: List<HomeMoodChip> = emptyList(),
    val sections: List<HomeFeedSection> = emptyList()
)

data class RoomMember(
    val uid: String = "",
    val displayName: String = "Listener",
    val avatarUrl: String = "",
    val isHost: Boolean = false,
    val isRemote: Boolean = false,
    val joinedAt: Long = System.currentTimeMillis()
)

data class HostSettings(
    val guestsJoinRemote: Boolean = false,
    val signInRequired: Boolean = false,
    val skipUnavailableTracks: Boolean = true
)

data class ChatMessage(
    val id: String = "",
    val senderUid: String = "",
    val senderName: String = "Listener",
    val senderAvatar: String = "",
    val text: String = "",
    val timestampMs: Long = System.currentTimeMillis(),
    val reactions: Map<String, List<String>> = emptyMap(),
    val isSystemEvent: Boolean = false
)

enum class RoomActivityType {
    JOINED,
    LEFT
}

data class RoomActivityEvent(
    val id: String = "${System.currentTimeMillis()}_${(1000..9999).random()}",
    val roomCode: String,
    val uid: String,
    val displayName: String,
    val avatarUrl: String = "",
    val type: RoomActivityType,
    val timestampMs: Long = System.currentTimeMillis()
) {
    val formattedHandle: String
        get() {
            val clean = displayName.trim().ifBlank { "Someone" }
            return if (clean.startsWith("@") || clean.contains(" ")) clean else "@$clean"
        }
}

data class RoomState(
    val code: String = "",
    val title: String = "Listening Room",
    val hostUid: String = "",
    val createdAtMs: Long = System.currentTimeMillis(),
    val isPasswordProtected: Boolean = false,
    val currentTrack: Track? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val serverUpdatedAt: Long = System.currentTimeMillis(),
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val autoplay: Boolean = true,
    val queue: List<Track> = emptyList(),
    val members: List<RoomMember> = emptyList(),
    val hostSettings: HostSettings = HostSettings(),
    val chatMessages: List<ChatMessage> = emptyList()
)

data class RecentRoomItem(
    val code: String,
    val title: String,
    val coverUrl: String,
    val memberCount: Int,
    val memberAvatars: List<String>,
    val lastActiveMs: Long
)

data class PlaylistSummary(
    val id: String,
    val title: String,
    val trackCount: Int,
    val thumbUrl: String,
    val tracks: List<Track> = emptyList()
)

data class UserProfile(
    val uid: String = "local_guest",
    val email: String = "",
    val displayName: String = "Midnight Listener",
    val username: String = "",
    val avatarUrl: String = "",
    val isAnonymous: Boolean = true,
    val provider: AuthProviderType = AuthProviderType.LOCAL_GUEST
)

enum class DownloadStorageType {
    INTERNAL,
    SD_CARD
}

data class UserPreferences(
    val displayName: String = "Midnight Listener",
    val remoteMode: Boolean = false,
    val autoResync: Boolean = true,
    val toleratedGapSec: Float = 2.5f,
    val dataSaver: Boolean = false,
    val language: String = "English",
    val playbackNotification: Boolean = true,
    val defaultGuestsRemote: Boolean = false,
    val defaultSignInRequired: Boolean = false,
    val defaultSkipUnavailable: Boolean = true,
    val lyricsFontScale: Float = LyricsFontScaleUtils.DEFAULT_SCALE,
    val downloadStorageType: DownloadStorageType = DownloadStorageType.INTERNAL,
    val eqEnabled: Boolean = false,
    val eqPreset: String = "Flat",
    val eqBandLevelsMb: List<Int> = listOf(0, 0, 0, 0, 0),
    val eqBassBoost: Int = 0,
    val downloadWifiOnly: Boolean = true,
    val autoDownloadRecentlyPlayed: Boolean = false,
    val autoDownloadRecentCap: Int = 50,
    val smartDownloadsEnabled: Boolean = false,
    val smartDownloadBudgetMb: Int = 500,
    val defaultLyricsProvider: String = "AUTO",
    val karaokeSweepEnabled: Boolean = true
)

object LyricsFontScaleUtils {
    const val MIN_SCALE = 0.85f
    const val MAX_SCALE = 1.30f
    const val DEFAULT_SCALE = 1.0f
    const val BASE_ACTIVE_FONT_SP = 19f
    const val BASE_INACTIVE_FONT_SP = 16f
    const val BASE_ACTIVE_LINE_HEIGHT_SP = 26f
    const val BASE_INACTIVE_LINE_HEIGHT_SP = 23f
    const val BASE_PLAIN_LINE_HEIGHT_SP = 25f

    fun clamp(scale: Float): Float = scale.coerceIn(MIN_SCALE, MAX_SCALE)

    fun snap(raw: Float): Float {
        val stepped = Math.round(raw * 20f) / 20f
        return clamp(stepped)
    }

    fun activeFontSp(scale: Float): Float = BASE_ACTIVE_FONT_SP * clamp(scale)
    fun inactiveFontSp(scale: Float): Float = BASE_INACTIVE_FONT_SP * clamp(scale)
    fun activeLineHeightSp(scale: Float): Float = BASE_ACTIVE_LINE_HEIGHT_SP * clamp(scale)
    fun inactiveLineHeightSp(scale: Float): Float = BASE_INACTIVE_LINE_HEIGHT_SP * clamp(scale)
    fun plainLineHeightSp(scale: Float): Float = BASE_PLAIN_LINE_HEIGHT_SP * clamp(scale)

    fun labelFor(scale: Float): String {
        val clamped = clamp(scale)
        val tier = when {
            clamped <= 0.92f -> "Small"
            clamped <= 1.07f -> "Default"
            clamped <= 1.22f -> "Large"
            else -> "Extra Large"
        }
        return "$tier (${String.format(java.util.Locale.US, "%.2fx", clamped)})"
    }
}

sealed class QueueUndoOperation {
    data class RemoveRow(val removedTrack: Track, val originalIndex: Int) : QueueUndoOperation()
    data class ClearQueue(val clearedTracks: List<Track>) : QueueUndoOperation()
}

data class QueueUndoSnapshot(
    val operation: QueueUndoOperation,
    val label: String,
    val capturedAtMs: Long = System.currentTimeMillis()
)

class QueueUndoBuffer(private val windowMs: Long = 5_000L) {
    private var snapshot: QueueUndoSnapshot? = null

    fun recordRemoval(
        removedTrack: Track,
        originalIndex: Int,
        label: String = "Track removed",
        nowMs: Long = System.currentTimeMillis()
    ): QueueUndoSnapshot {
        val snap = QueueUndoSnapshot(
            operation = QueueUndoOperation.RemoveRow(
                removedTrack = removedTrack,
                originalIndex = originalIndex.coerceAtLeast(0)
            ),
            label = label,
            capturedAtMs = nowMs
        )
        snapshot = snap
        return snap
    }

    fun recordClear(
        clearedTracks: List<Track>,
        label: String = "Queue cleared",
        nowMs: Long = System.currentTimeMillis()
    ): QueueUndoSnapshot {
        val snap = QueueUndoSnapshot(
            operation = QueueUndoOperation.ClearQueue(clearedTracks = clearedTracks.toList()),
            label = label,
            capturedAtMs = nowMs
        )
        snapshot = snap
        return snap
    }

    fun record(previousQueue: List<Track>, label: String, nowMs: Long = System.currentTimeMillis()): QueueUndoSnapshot =
        recordClear(previousQueue, label, nowMs)

    /**
     * Consumes the pending undo snapshot (if within [windowMs]) and merges it cleanly into
     * [currentQueue] without clobbering tracks added during the undo window.
     * Uses `queueRowId` rather than `videoId` so duplicate tracks survive accurately.
     */
    fun consumeAndMerge(
        currentQueue: List<Track>,
        nowMs: Long = System.currentTimeMillis()
    ): List<Track>? {
        val snap = snapshot ?: return null
        snapshot = null
        if (nowMs - snap.capturedAtMs > windowMs) return null
        return mergeUndoOperation(snap.operation, currentQueue)
    }

    fun consumeIfValid(nowMs: Long = System.currentTimeMillis()): List<Track>? =
        consumeAndMerge(currentQueue = emptyList(), nowMs = nowMs)

    fun clear() {
        snapshot = null
    }

    companion object {
        fun mergeUndoOperation(
            operation: QueueUndoOperation,
            currentQueue: List<Track>
        ): List<Track> = when (operation) {
            is QueueUndoOperation.RemoveRow -> {
                val track = operation.removedTrack
                if (track.queueRowId.isNotBlank() && currentQueue.any { it.queueRowId == track.queueRowId }) {
                    currentQueue
                } else {
                    val mutable = currentQueue.toMutableList()
                    val targetIdx = operation.originalIndex.coerceIn(0, mutable.size)
                    mutable.add(targetIdx, track)
                    mutable
                }
            }
            is QueueUndoOperation.ClearQueue -> {
                val restored = operation.clearedTracks
                val restoredRowIds = restored.mapNotNull { it.queueRowId.takeIf(String::isNotBlank) }.toSet()
                val addedSince = currentQueue.filter { item ->
                    item.queueRowId.isBlank() || item.queueRowId !in restoredRowIds
                }
                restored + addedSince
            }
        }
    }
}
