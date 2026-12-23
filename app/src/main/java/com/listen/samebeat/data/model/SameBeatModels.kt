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
    val likedByMe: Boolean = false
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
    val defaultSkipUnavailable: Boolean = true
)
