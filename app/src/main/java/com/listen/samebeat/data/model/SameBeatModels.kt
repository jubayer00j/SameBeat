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
    val joinedAt: Long = System.currentTimeMillis(),
    val username: String = "",
    val isOnline: Boolean = true,
    val lastSeenMs: Long = 0L
)

data class HostSettings(
    val guestsJoinRemote: Boolean = false,
    val signInRequired: Boolean = false,
    val skipUnavailableTracks: Boolean = true
)

data class MusicNotificationItem(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val timeText: String = "",
    val thumbUrl: String = "",
    val videoId: String = "",
    val browseId: String = "",
    val isUnread: Boolean = false
)

data class TypingMember(
    val uid: String = "",
    val displayName: String = "Listener",
    val updatedAtMs: Long = 0L
)

enum class ChatSendStatus {
    SENT,
    SENDING,
    FAILED
}

object ChatMediaType {
    const val TEXT = "TEXT"
    const val TRACK = "TRACK"
    const val GIF = "GIF"
    const val STICKER = "STICKER"
    const val IMAGE = "IMAGE"

    val ALL = setOf(TEXT, TRACK, GIF, STICKER, IMAGE)
}

data class ChatMessage(
    val id: String = "",
    val senderUid: String = "",
    val senderName: String = "Listener",
    val senderAvatar: String = "",
    val text: String = "",
    val timestampMs: Long = System.currentTimeMillis(),
    val reactions: Map<String, List<String>> = emptyMap(),
    val isSystemEvent: Boolean = false,
    val replyToId: String = "",
    val replyToAuthor: String = "",
    val replyToText: String = "",
    val sharedTrack: Track? = null,
    val mediaType: String = ChatMediaType.TEXT,
    val mediaUrl: String = "",
    val previewUrl: String = "",
    val localMediaPath: String = "",
    val mediaWidth: Int = 0,
    val mediaHeight: Int = 0,
    val editedAtMs: Long = 0L,
    val sendStatus: ChatSendStatus = ChatSendStatus.SENT,
    val sendError: String = ""
) {
    val isEdited: Boolean get() = editedAtMs > 0L
    val isGif: Boolean get() = mediaType == ChatMediaType.GIF && mediaUrl.isNotBlank()
    val isSticker: Boolean get() = mediaType == ChatMediaType.STICKER && mediaUrl.isNotBlank()
    val isImage: Boolean get() = mediaType == ChatMediaType.IMAGE && (localMediaPath.isNotBlank() || mediaUrl.isNotBlank())
    val isMediaOnly: Boolean get() = isGif || isSticker || isImage
}

object ChatMediaHelper {
    const val MAX_MEDIA_URL_LENGTH = 1024
    private val STICKER_URI_REGEX = Regex("^sticker://[a-z0-9_]{1,48}$")

    fun normalizeMediaType(raw: String?, hasSharedTrack: Boolean = false): String {
        val upper = raw?.trim()?.uppercase().orEmpty()
        if (upper in ChatMediaType.ALL) return upper
        return if (hasSharedTrack) ChatMediaType.TRACK else ChatMediaType.TEXT
    }

    fun isValidMediaUrl(mediaType: String, url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_MEDIA_URL_LENGTH) return false
        if (trimmed.any { it.isWhitespace() }) return false
        return when (mediaType) {
            ChatMediaType.GIF -> trimmed.startsWith("https://")
            ChatMediaType.STICKER -> trimmed.startsWith("https://") || STICKER_URI_REGEX.matches(trimmed)
            else -> true
        }
    }

    fun isValidPreviewUrl(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return true
        return trimmed.length <= MAX_MEDIA_URL_LENGTH &&
            trimmed.startsWith("https://") &&
            trimmed.none { it.isWhitespace() }
    }

    fun fallbackTextFor(mediaType: String, label: String = ""): String {
        val cleanLabel = label.trim().take(60)
        return when (mediaType) {
            ChatMediaType.GIF -> if (cleanLabel.isNotBlank()) "GIF: $cleanLabel" else "Sent a GIF"
            ChatMediaType.STICKER -> if (cleanLabel.isNotBlank()) "Sticker: $cleanLabel" else "Sent a sticker"
            ChatMediaType.IMAGE -> if (cleanLabel.isNotBlank()) cleanLabel else "Sent a photo"
            else -> cleanLabel
        }
    }

    fun replyPreviewFor(message: ChatMessage): String = when {
        message.sharedTrack != null -> "🎵 ${message.sharedTrack.title}"
        message.isGif -> "🎞️ GIF"
        message.isSticker -> "✨ ${message.text.ifBlank { "Sticker" }}"
        message.isImage -> "📷 Photo"
        else -> message.text
    }.trim().take(120)

    fun toFirebaseMediaFields(message: ChatMessage): Map<String, Any> = buildMap {
        val normalized = normalizeMediaType(message.mediaType, hasSharedTrack = message.sharedTrack != null)
        if (normalized != ChatMediaType.TEXT) {
            put("mediaType", normalized)
        }
        if (message.mediaUrl.isNotBlank() && isValidMediaUrl(normalized, message.mediaUrl)) {
            put("mediaUrl", message.mediaUrl.trim())
        }
        if (message.previewUrl.isNotBlank() && isValidPreviewUrl(message.previewUrl)) {
            put("previewUrl", message.previewUrl.trim())
        }
        if (message.mediaWidth > 0) put("mediaWidth", message.mediaWidth)
        if (message.mediaHeight > 0) put("mediaHeight", message.mediaHeight)
    }

    fun fromRawMap(
        id: String,
        raw: Map<String, Any?>,
        sharedTrack: Track? = null
    ): ChatMessage? {
        val rawMediaType = raw["mediaType"] as? String
        val mediaType = normalizeMediaType(rawMediaType, hasSharedTrack = sharedTrack != null)
        val rawMediaUrl = (raw["mediaUrl"] as? String).orEmpty().trim()
        val rawPreviewUrl = (raw["previewUrl"] as? String).orEmpty().trim()
        val validMediaUrl = if (mediaType == ChatMediaType.GIF || mediaType == ChatMediaType.STICKER) {
            rawMediaUrl.takeIf { isValidMediaUrl(mediaType, it) }.orEmpty()
        } else {
            ""
        }
        val validPreviewUrl = rawPreviewUrl.takeIf { isValidPreviewUrl(it) }.orEmpty()
        val text = (raw["text"] as? String).orEmpty()
        if (text.isBlank() && sharedTrack == null && validMediaUrl.isBlank()) return null
        val effectiveType = if ((mediaType == ChatMediaType.GIF || mediaType == ChatMediaType.STICKER) && validMediaUrl.isBlank()) {
            ChatMediaType.TEXT
        } else {
            mediaType
        }
        return ChatMessage(
            id = id.ifBlank { (raw["id"] as? String).orEmpty() },
            senderUid = (raw["senderUid"] as? String).orEmpty(),
            senderName = (raw["senderName"] as? String).orEmpty().ifBlank { "Listener" },
            senderAvatar = (raw["senderAvatar"] as? String).orEmpty(),
            text = text,
            timestampMs = (raw["timestampMs"] as? Number)?.toLong() ?: 0L,
            replyToId = (raw["replyToId"] as? String).orEmpty(),
            replyToAuthor = (raw["replyToAuthor"] as? String).orEmpty(),
            replyToText = (raw["replyToText"] as? String).orEmpty(),
            sharedTrack = sharedTrack,
            mediaType = effectiveType,
            mediaUrl = validMediaUrl,
            previewUrl = validPreviewUrl,
            mediaWidth = (raw["mediaWidth"] as? Number)?.toInt()?.coerceAtLeast(0) ?: 0,
            mediaHeight = (raw["mediaHeight"] as? Number)?.toInt()?.coerceAtLeast(0) ?: 0,
            editedAtMs = (raw["editedAtMs"] as? Number)?.toLong() ?: 0L
        )
    }
}

object ChatValidation {
    const val MAX_CHAT_CHARS = 1000
    const val COUNTER_SHOW_THRESHOLD = 900

    sealed class Result {
        data class Valid(val text: String) : Result()
        data object Empty : Result()
        data class TooLong(val length: Int, val max: Int = MAX_CHAT_CHARS) : Result()
    }

    fun validate(
        rawText: String,
        hasSharedTrack: Boolean = false,
        hasMedia: Boolean = false
    ): Result {
        val trimmed = rawText.trim()
        return when {
            trimmed.isEmpty() && !hasSharedTrack && !hasMedia -> Result.Empty
            trimmed.length > MAX_CHAT_CHARS -> Result.TooLong(trimmed.length)
            else -> Result.Valid(trimmed)
        }
    }
}

object ChatPermissions {
    fun canEdit(message: ChatMessage, currentUid: String): Boolean {
        if (message.isSystemEvent || currentUid.isBlank()) return false
        if (message.sendStatus != ChatSendStatus.SENT) return false
        if (message.isMediaOnly || message.sharedTrack != null) return false
        return message.senderUid == currentUid
    }

    fun canDeleteForEveryone(message: ChatMessage, currentUid: String): Boolean {
        if (message.isSystemEvent || currentUid.isBlank()) return false
        if (message.sendStatus != ChatSendStatus.SENT) return false
        return message.senderUid == currentUid
    }

    fun canDeleteForMe(message: ChatMessage): Boolean = !message.isSystemEvent
}

/**
 * Pure helper governing the leave-room confirmation dialog so leaving a room
 * ALWAYS requires confirmation (never accidental) while preserving clear solo-handoff choices.
 */
object LeaveRoomConfirmHelper {
    data class DialogConfig(
        val title: String,
        val message: String,
        val showContinueSolo: Boolean,
        val continueSoloLabel: String = "Continue solo",
        val leaveLabel: String = "Pause & leave",
        val cancelLabel: String = "Cancel"
    )

    fun shouldConfirmBeforeLeaving(activeRoomCode: String?): Boolean =
        !activeRoomCode.isNullOrBlank()

    fun buildDialogConfig(roomCode: String, currentTrackTitle: String?): DialogConfig {
        val cleanTitle = currentTrackTitle?.trim().orEmpty()
        return if (cleanTitle.isNotEmpty()) {
            DialogConfig(
                title = "Leave room $roomCode?",
                message = "Keep playing \"$cleanTitle\" solo in your mini-player, or pause playback and leave?",
                showContinueSolo = true,
                leaveLabel = "Pause & leave"
            )
        } else {
            DialogConfig(
                title = "Leave room $roomCode?",
                message = "You'll disconnect from this Listen Together session. You can rejoin anytime with code $roomCode.",
                showContinueSolo = false,
                leaveLabel = "Pause & leave"
            )
        }
    }
}

/**
 * Pure helper for offline download delete confirmation dialogs (Library Downloads & Player card).
 */
object DownloadDeleteConfirmHelper {
    data class DialogConfig(
        val title: String,
        val message: String,
        val confirmLabel: String = "Delete",
        val cancelLabel: String = "Cancel"
    )

    fun buildDialogConfig(trackTitle: String, sizeBytes: Long): DialogConfig {
        val cleanTitle = trackTitle.trim().ifBlank { "this track" }
        val sizeText = if (sizeBytes > 0L) {
            com.listen.samebeat.data.download.DownloadStorageHelper.formatBytes(sizeBytes)
        } else {
            ""
        }
        val msg = if (sizeText.isNotEmpty()) {
            "Remove \"$cleanTitle\" from offline downloads? This will free $sizeText of storage."
        } else {
            "Remove \"$cleanTitle\" from offline downloads?"
        }
        return DialogConfig(
            title = "Delete offline download?",
            message = msg
        )
    }
}

enum class EmojiMessageSize {
    JUMBO,  // 1 emoji only -> 46.sp, floating transparent (no bubble)
    LARGE,  // 2 emojis only -> 34.sp inside normal bubble
    MEDIUM, // 3 emojis only -> 28.sp inside normal bubble
    NORMAL  // 4+ emojis or mixed/text -> standard chat text size
}

/**
 * Lightweight pure helper (API 26+ built-in `java.text.BreakIterator`, zero extra deps)
 * for WhatsApp-style dynamic sizing of emoji-only Room Chat messages.
 */
object EmojiSizingHelper {
    const val JUMBO_FONT_SP = 46f
    const val LARGE_FONT_SP = 34f
    const val MEDIUM_FONT_SP = 28f

    private const val ZWJ = 0x200D
    private const val VS15 = 0xFE0E
    private const val VS16 = 0xFE0F
    private const val KEYCAP = 0x20E3

    private val EXTRA_EMOJI_CODE_POINTS = setOf(
        0x203C, 0x2049, 0x2139,
        0x2194, 0x2195, 0x2196, 0x2197, 0x2198, 0x2199,
        0x21A9, 0x21AA,
        0x231A, 0x231B, 0x2328, 0x23CF,
        0x23E9, 0x23EA, 0x23EB, 0x23EC, 0x23ED, 0x23EE, 0x23EF,
        0x23F0, 0x23F1, 0x23F2, 0x23F3, 0x23F8, 0x23F9, 0x23FA,
        0x24C2,
        0x25AA, 0x25AB, 0x25B6, 0x25C0,
        0x25FB, 0x25FC, 0x25FD, 0x25FE,
        0x2934, 0x2935,
        0x2B05, 0x2B06, 0x2B07, 0x2B1B, 0x2B1C, 0x2B50, 0x2B55,
        0x3030, 0x303D, 0x3297, 0x3299
    )

    fun classify(text: String): EmojiMessageSize {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return EmojiMessageSize.NORMAL
        val clusters = splitGraphemeClusters(trimmed)
            .filter { cluster -> !cluster.all { it.isWhitespace() } }
        if (clusters.isEmpty() || clusters.size > 3) return EmojiMessageSize.NORMAL
        if (clusters.any { !isEmojiCluster(it) }) return EmojiMessageSize.NORMAL
        return when (clusters.size) {
            1 -> EmojiMessageSize.JUMBO
            2 -> EmojiMessageSize.LARGE
            3 -> EmojiMessageSize.MEDIUM
            else -> EmojiMessageSize.NORMAL
        }
    }

    /**
     * Counts grapheme clusters using `BreakIterator.getCharacterInstance()` and merges
     * ZWJ sequences, variation selectors, skin tones, keycaps, tag sequences, and regional
     * indicator flag pairs so Android 8.1 ICU behaves identically to newer Android releases.
     */
    fun splitGraphemeClusters(input: String): List<String> {
        if (input.isEmpty()) return emptyList()
        val iterator = java.text.BreakIterator.getCharacterInstance(java.util.Locale.ROOT)
        iterator.setText(input)
        val rawSegments = mutableListOf<String>()
        var start = iterator.first()
        var end = iterator.next()
        while (end != java.text.BreakIterator.DONE) {
            rawSegments.add(input.substring(start, end))
            start = end
            end = iterator.next()
        }
        if (rawSegments.isEmpty()) return emptyList()

        val merged = mutableListOf<String>()
        for (seg in rawSegments) {
            if (merged.isEmpty()) {
                merged.add(seg)
                continue
            }
            val prev = merged.last()
            val prevLastCp = lastCodePoint(prev)
            val segFirstCp = firstCodePoint(seg)
            val segCodePoints = codePointsOf(seg)
            val shouldMerge = prevLastCp == ZWJ ||
                segFirstCp == ZWJ ||
                segFirstCp == VS15 ||
                segFirstCp == VS16 ||
                segFirstCp == KEYCAP ||
                isSkinToneModifier(segFirstCp) ||
                isTagChar(segFirstCp) ||
                (isRegionalIndicator(segFirstCp) && isSingleRegionalIndicator(prev) && segCodePoints.size == 1)
            if (shouldMerge) {
                merged[merged.lastIndex] = prev + seg
            } else {
                merged.add(seg)
            }
        }
        return merged
    }

    fun isEmojiCluster(cluster: String): Boolean {
        if (cluster.isEmpty()) return false
        val cps = codePointsOf(cluster)
        if (cps.isEmpty()) return false

        val hasKeycap = KEYCAP in cps
        val hasVs16 = VS16 in cps
        var hasBaseEmoji = false

        // Reject standalone regional indicator (single half of a flag)
        if (cps.size == 1 && isRegionalIndicator(cps[0])) return false
        // Accept valid 2-code-point regional indicator flag pair (e.g. 🇧🇩)
        if (cps.size == 2 && isRegionalIndicator(cps[0]) && isRegionalIndicator(cps[1])) {
            return true
        }

        for (cp in cps) {
            when {
                cp == ZWJ || cp == VS15 || cp == VS16 || cp == KEYCAP -> Unit
                isSkinToneModifier(cp) || isTagChar(cp) -> Unit
                hasKeycap && isKeycapBase(cp) -> hasBaseEmoji = true
                (cp == 0x00A9 || cp == 0x00AE || cp == 0x2122) && hasVs16 -> hasBaseEmoji = true
                isCoreEmojiCodePoint(cp) -> hasBaseEmoji = true
                else -> return false
            }
        }
        return hasBaseEmoji
    }

    private fun isCoreEmojiCodePoint(cp: Int): Boolean {
        return cp in 0x1F000..0x1FAFF ||
            cp in 0x2600..0x27BF ||
            cp in EXTRA_EMOJI_CODE_POINTS
    }

    private fun isSkinToneModifier(cp: Int): Boolean = cp in 0x1F3FB..0x1F3FF
    private fun isTagChar(cp: Int): Boolean = cp in 0xE0020..0xE007F
    private fun isRegionalIndicator(cp: Int): Boolean = cp in 0x1F1E6..0x1F1FF
    private fun isKeycapBase(cp: Int): Boolean = cp in '0'.code..'9'.code || cp == '#'.code || cp == '*'.code

    private fun isSingleRegionalIndicator(segment: String): Boolean {
        val cps = codePointsOf(segment)
        return cps.size == 1 && isRegionalIndicator(cps[0])
    }

    private fun firstCodePoint(s: String): Int = s.codePointAt(0)
    private fun lastCodePoint(s: String): Int = s.codePointBefore(s.length)

    private fun codePointsOf(s: String): List<Int> {
        val result = mutableListOf<Int>()
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            result.add(cp)
            i += Character.charCount(cp)
        }
        return result
    }
}

data class GroupedChatMessage(
    val message: ChatMessage,
    val isFirstInGroup: Boolean,
    val isLastInGroup: Boolean
)

data class AggregatedReaction(
    val emoji: String,
    val count: Int,
    val reactedByMe: Boolean
)

object ChatHelpers {
    const val GROUP_WINDOW_MS = 120_000L
    const val TYPING_STALE_MS = 6_000L
    const val RECENT_EMOJI_MAX = 24

    fun filterHidden(
        messages: List<ChatMessage>,
        hiddenIds: Set<String>
    ): List<ChatMessage> {
        if (hiddenIds.isEmpty()) return messages
        return messages.filterNot { it.id in hiddenIds }
    }

    fun groupMessages(
        messages: List<ChatMessage>,
        groupWindowMs: Long = GROUP_WINDOW_MS
    ): List<GroupedChatMessage> {
        if (messages.isEmpty()) return emptyList()
        return messages.mapIndexed { idx, msg ->
            if (msg.isSystemEvent) {
                GroupedChatMessage(msg, isFirstInGroup = true, isLastInGroup = true)
            } else {
                val prev = messages.getOrNull(idx - 1)
                val next = messages.getOrNull(idx + 1)
                val samePrev = prev != null &&
                    !prev.isSystemEvent &&
                    prev.senderUid == msg.senderUid &&
                    (msg.timestampMs - prev.timestampMs) in 0L..groupWindowMs
                val sameNext = next != null &&
                    !next.isSystemEvent &&
                    next.senderUid == msg.senderUid &&
                    (next.timestampMs - msg.timestampMs) in 0L..groupWindowMs
                GroupedChatMessage(
                    message = msg,
                    isFirstInGroup = !samePrev,
                    isLastInGroup = !sameNext
                )
            }
        }
    }

    fun toggleReaction(
        reactions: Map<String, List<String>>,
        emoji: String,
        uid: String
    ): Map<String, List<String>> {
        if (emoji.isBlank() || uid.isBlank()) return reactions
        val mutable = reactions.mapValues { it.value.toMutableList() }.toMutableMap()
        val list = mutable.getOrPut(emoji) { mutableListOf() }
        if (list.contains(uid)) {
            list.remove(uid)
        } else {
            list.add(uid)
        }
        if (list.isEmpty()) mutable.remove(emoji)
        return mutable.mapValues { it.value.toList() }
    }

    fun aggregateReactions(
        reactions: Map<String, List<String>>,
        currentUid: String
    ): List<AggregatedReaction> {
        return reactions.entries
            .mapNotNull { (emoji, uids) ->
                val distinct = uids.distinct()
                if (distinct.isEmpty()) null
                else AggregatedReaction(
                    emoji = emoji,
                    count = distinct.size,
                    reactedByMe = currentUid.isNotBlank() && distinct.contains(currentUid)
                )
            }
            .sortedByDescending { it.count }
    }

    fun updateRecentEmojisLru(
        current: List<String>,
        emoji: String,
        maxSize: Int = RECENT_EMOJI_MAX
    ): List<String> {
        val clean = emoji.trim()
        if (clean.isEmpty()) return current.take(maxSize)
        return (listOf(clean) + current.filterNot { it == clean }).take(maxSize)
    }

    fun pruneStaleTypingMembers(
        members: List<TypingMember>,
        nowMs: Long,
        currentUid: String,
        staleAfterMs: Long = TYPING_STALE_MS
    ): List<TypingMember> {
        return members.filter { member ->
            member.uid.isNotBlank() &&
                member.uid != currentUid &&
                (nowMs - member.updatedAtMs) in 0L..staleAfterMs
        }.sortedBy { it.updatedAtMs }
    }
}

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
    val chatMessages: List<ChatMessage> = emptyList(),
    val typingMembers: List<TypingMember> = emptyList(),
    val playbackPermissions: RoomPlaybackPermissions = RoomPlaybackPermissions(),
    val blockedMembers: List<BlockedRoomMember> = emptyList(),
    val polls: List<RoomPoll> = emptyList()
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
    val karaokeSweepEnabled: Boolean = true,
    val uiStyle: SameBeatUiStyle = SameBeatUiStyle.MINIMAL_PRO,
    val appIconStyle: AppIconStyle = AppIconStyle.MINIMAL_PRO
)

enum class SameBeatUiStyle(
    val id: String,
    val displayName: String,
    val subtitle: String
) {
    MINIMAL_PRO(
        id = "MINIMAL_PRO",
        displayName = "Minimal Pro",
        subtitle = "Matte black, crisp contrast, zero glow"
    ),
    LIQUID_GLASS(
        id = "LIQUID_GLASS",
        displayName = "Liquid Glass",
        subtitle = "Translucent frosted glass & specular highlights"
    ),
    MIDNIGHT_AURORA(
        id = "MIDNIGHT_AURORA",
        displayName = "Midnight Aurora",
        subtitle = "OLED black with cyan & emerald aurora glow"
    );

    companion object {
        fun fromId(raw: String?): SameBeatUiStyle {
            val clean = raw?.trim().orEmpty()
            return entries.firstOrNull { it.id.equals(clean, ignoreCase = true) || it.name.equals(clean, ignoreCase = true) }
                ?: MINIMAL_PRO
        }
    }
}

enum class AppIconStyle(
    val id: String,
    val displayName: String,
    val subtitle: String,
    val launcherActivityClassName: String
) {
    MINIMAL_PRO(
        id = "MINIMAL_PRO",
        displayName = "Minimal Pro",
        subtitle = "Matte black & white mark",
        launcherActivityClassName = "com.listen.samebeat.MinimalLauncherActivity"
    ),
    LIQUID_GLASS(
        id = "LIQUID_GLASS",
        displayName = "Liquid Glass",
        subtitle = "Slate-navy & 3D frosted glass",
        launcherActivityClassName = "com.listen.samebeat.LiquidGlassLauncherActivity"
    ),
    MIDNIGHT_AURORA(
        id = "MIDNIGHT_AURORA",
        displayName = "Midnight Aurora",
        subtitle = "Midnight navy & neon glow",
        launcherActivityClassName = "com.listen.samebeat.MidnightAuroraLauncherActivity"
    );

    companion object {
        fun fromId(raw: String?): AppIconStyle {
            val clean = raw?.trim().orEmpty()
            return entries.firstOrNull {
                it.id.equals(clean, ignoreCase = true) || it.name.equals(clean, ignoreCase = true)
            } ?: MINIMAL_PRO
        }
    }
}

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
