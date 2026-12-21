package com.listen.samebeat.data.remote

import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.ServerValue
import com.google.firebase.database.ValueEventListener
import com.listen.samebeat.data.local.RecentRoomDao
import com.listen.samebeat.data.local.RecentRoomEntity
import com.listen.samebeat.data.model.ChatMessage
import com.listen.samebeat.data.model.HostSettings
import com.listen.samebeat.data.model.RepeatMode
import com.listen.samebeat.data.model.RoomMember
import com.listen.samebeat.data.model.RoomState
import com.listen.samebeat.data.model.Track
import com.listen.samebeat.data.model.UserProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.util.UUID
import kotlin.math.abs
import kotlin.random.Random

/**
 * Synchronizes room playback state, queue, members, host settings, and live chat
 * via Firebase Realtime Database (/rooms/{code}) with .info/serverTimeOffset drift correction.
 * Automatically falls back to a local in-memory room engine when Firebase is not configured.
 */
class RoomSyncRepository(
    private val firebaseManager: FirebaseManager,
    private val recentRoomDao: RecentRoomDao
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _activeRoom = MutableStateFlow<RoomState?>(null)
    val activeRoom: StateFlow<RoomState?> = _activeRoom.asStateFlow()

    private val _serverTimeOffsetMs = MutableStateFlow(0L)
    val serverTimeOffsetMs: StateFlow<Long> = _serverTimeOffsetMs.asStateFlow()

    private var activeRoomRef: DatabaseReference? = null
    private var activeRoomListener: ValueEventListener? = null
    private var currentMemberUid: String? = null

    init {
        attachServerTimeOffsetListener()
    }

    private fun attachServerTimeOffsetListener() {
        val db = firebaseManager.database ?: return
        val offsetRef = db.getReference(".info/serverTimeOffset")
        offsetRef.addValueEventListener(object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val offset = snapshot.getValue(Long::class.java) ?: 0L
                _serverTimeOffsetMs.value = offset
            }

            override fun onCancelled(error: DatabaseError) = Unit
        })
    }

    fun generateRoomCode(): String {
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val suffix = buildString {
            repeat(3) { append(chars[Random.nextInt(chars.length)]) }
        }
        return "SB-$suffix"
    }

    fun normalizeRoomCode(raw: String): String {
        val cleaned = raw.trim().uppercase().replace(" ", "")
        if (cleaned.startsWith("SB-") && cleaned.length == 6) return cleaned
        val alnum = cleaned.filter { it.isLetterOrDigit() }
        return when {
            alnum.length == 5 && alnum.startsWith("SB") -> "SB-${alnum.drop(2)}"
            alnum.length == 3 -> "SB-$alnum"
            else -> cleaned
        }
    }

    /**
     * Calculates the authoritative target playback position accounting for Firebase
     * .info/serverTimeOffset so all room members stay tightly synchronized.
     */
    fun calculateTargetPositionMs(room: RoomState, localNowMs: Long = System.currentTimeMillis()): Long {
        if (!room.isPlaying) return room.positionMs.coerceAtLeast(0L)
        val estimatedServerNow = localNowMs + _serverTimeOffsetMs.value
        val elapsedSinceUpdate = (estimatedServerNow - room.serverUpdatedAt).coerceAtLeast(0L)
        val rawPos = room.positionMs + elapsedSinceUpdate
        val maxDur = room.currentTrack?.durationMs ?: 0L
        return if (maxDur > 0L) rawPos.coerceIn(0L, maxDur) else rawPos.coerceAtLeast(0L)
    }

    fun exceedsDriftTolerance(actualPositionMs: Long, targetPositionMs: Long, toleratedGapSec: Float): Boolean {
        val toleranceMs = (toleratedGapSec * 1000f).toLong().coerceIn(500L, 5000L)
        return abs(actualPositionMs - targetPositionMs) > toleranceMs
    }

    suspend fun createRoom(
        title: String,
        user: UserProfile,
        hostSettings: HostSettings,
        initialTrack: Track? = null,
        initialQueue: List<Track> = emptyList()
    ): RoomState {
        detachRoomListener()
        val code = generateRoomCode()
        val now = System.currentTimeMillis()
        val hostMember = RoomMember(
            uid = user.uid,
            displayName = user.displayName,
            avatarUrl = user.avatarUrl,
            isHost = true,
            isRemote = false,
            joinedAt = now
        )
        val welcomeMsg = ChatMessage(
            id = "sys_${UUID.randomUUID().toString().take(8)}",
            senderUid = user.uid,
            senderName = user.displayName,
            senderAvatar = user.avatarUrl,
            text = "Started the listening room 🎧✨",
            timestampMs = now
        )
        val room = RoomState(
            code = code,
            title = title.ifBlank { "Late Night Grooves" },
            hostUid = user.uid,
            createdAtMs = now,
            currentTrack = initialTrack,
            isPlaying = initialTrack != null,
            positionMs = 0L,
            serverUpdatedAt = now,
            repeatMode = RepeatMode.OFF,
            autoplay = true,
            queue = initialQueue,
            members = listOf(hostMember),
            hostSettings = hostSettings,
            chatMessages = listOf(welcomeMsg)
        )

        currentMemberUid = user.uid
        val db = firebaseManager.database
        if (db != null) {
            val roomRef = db.getReference("rooms").child(code)
            roomRef.setValue(room.toFirebaseMap(useServerTimestamp = true)).await()
            roomRef.child("members").child(user.uid).onDisconnect().removeValue()
            attachRoomListener(code, roomRef)
        } else {
            _activeRoom.value = room
        }
        persistRecentRoom(room)
        return room
    }

    suspend fun joinRoom(
        rawCode: String,
        user: UserProfile,
        preferRemoteMode: Boolean
    ): Result<RoomState> {
        val code = normalizeRoomCode(rawCode)
        if (code.length < 4) {
            return Result.failure(IllegalArgumentException("Enter a valid 6-character room code (e.g., SB-7K2)."))
        }
        detachRoomListener()
        currentMemberUid = user.uid

        val db = firebaseManager.database
        if (db != null) {
            val roomRef = db.getReference("rooms").child(code)
            return try {
                val snapshot = roomRef.get().await()
                if (!snapshot.exists()) {
                    return Result.failure(IllegalStateException("Room $code not found. Check the code or start a new room."))
                }
                val parsed = parseRoomSnapshot(code, snapshot)
                if (parsed.hostSettings.signInRequired && user.isAnonymous) {
                    return Result.failure(IllegalAccessException("This room requires signing in with Google or Email."))
                }
                val member = RoomMember(
                    uid = user.uid,
                    displayName = user.displayName,
                    avatarUrl = user.avatarUrl,
                    isHost = parsed.hostUid == user.uid,
                    isRemote = preferRemoteMode || parsed.hostSettings.guestsJoinRemote,
                    joinedAt = System.currentTimeMillis()
                )
                roomRef.child("members").child(user.uid).setValue(member.toFirebaseMap()).await()
                roomRef.child("members").child(user.uid).onDisconnect().removeValue()
                attachRoomListener(code, roomRef)
                val updated = parsed.copy(members = (parsed.members.filterNot { it.uid == user.uid } + member))
                _activeRoom.value = updated
                persistRecentRoom(updated)
                Result.success(updated)
            } catch (e: Exception) {
                Result.failure(e)
            }
        } else {
            // Local offline preview fallback when google-services.json isn't present
            val demo = createLocalFallbackRoom(code, user, preferRemoteMode)
            _activeRoom.value = demo
            persistRecentRoom(demo)
            return Result.success(demo)
        }
    }

    fun leaveRoom() {
        val room = _activeRoom.value
        val uid = currentMemberUid
        if (room != null && uid != null) {
            activeRoomRef?.child("members")?.child(uid)?.removeValue()
        }
        detachRoomListener()
        _activeRoom.value = null
        currentMemberUid = null
    }

    fun updatePlaybackState(
        isPlaying: Boolean,
        positionMs: Long,
        currentTrack: Track? = _activeRoom.value?.currentTrack
    ) {
        val room = _activeRoom.value ?: return
        val now = System.currentTimeMillis()
        val updated = room.copy(
            currentTrack = currentTrack,
            isPlaying = isPlaying,
            positionMs = positionMs.coerceAtLeast(0L),
            serverUpdatedAt = now
        )
        _activeRoom.value = updated
        val ref = activeRoomRef
        if (ref != null) {
            val patch = mutableMapOf<String, Any?>(
                "isPlaying" to isPlaying,
                "positionMs" to positionMs.coerceAtLeast(0L),
                "serverUpdatedAt" to ServerValue.TIMESTAMP,
                "currentTrack" to currentTrack?.toFirebaseMap()
            )
            ref.updateChildren(patch)
        }
    }

    fun playTrackNow(track: Track) {
        val room = _activeRoom.value ?: return
        val filteredQueue = room.queue.filterNot { it.id == track.id }
        val updated = room.copy(
            currentTrack = track,
            isPlaying = true,
            positionMs = 0L,
            serverUpdatedAt = System.currentTimeMillis(),
            queue = filteredQueue
        )
        _activeRoom.value = updated
        val ref = activeRoomRef
        if (ref != null) {
            ref.updateChildren(
                mapOf(
                    "currentTrack" to track.toFirebaseMap(),
                    "isPlaying" to true,
                    "positionMs" to 0L,
                    "serverUpdatedAt" to ServerValue.TIMESTAMP,
                    "queue" to filteredQueue.map { it.toFirebaseMap() }
                )
            )
        }
        persistRecentRoom(updated)
    }

    fun addTrackToQueue(track: Track, playNext: Boolean = false) {
        val room = _activeRoom.value ?: return
        if (room.currentTrack == null) {
            playTrackNow(track)
            return
        }
        val cleaned = room.queue.filterNot { it.id == track.id }
        val newQueue = if (playNext) listOf(track) + cleaned else cleaned + track
        updateQueue(newQueue)
    }

    fun removeTrackFromQueue(trackId: String) {
        val room = _activeRoom.value ?: return
        updateQueue(room.queue.filterNot { it.id == trackId })
    }

    fun clearQueue() {
        updateQueue(emptyList())
    }

    fun shuffleQueue() {
        val room = _activeRoom.value ?: return
        if (room.queue.size <= 1) return
        updateQueue(room.queue.shuffled())
    }

    fun toggleTrackLike(trackId: String) {
        val room = _activeRoom.value ?: return
        val newQueue = room.queue.map { track ->
            if (track.id == trackId) {
                val nowLiked = !track.likedByMe
                track.copy(
                    likedByMe = nowLiked,
                    likesCount = (track.likesCount + if (nowLiked) 1 else -1).coerceAtLeast(0)
                )
            } else {
                track
            }
        }
        updateQueue(newQueue)
    }

    fun skipToNext(): Track? {
        val room = _activeRoom.value ?: return null
        val current = room.currentTrack
        val queue = room.queue
        return when {
            room.repeatMode == RepeatMode.TRACK && current != null -> {
                updatePlaybackState(isPlaying = true, positionMs = 0L, currentTrack = current)
                current
            }
            queue.isNotEmpty() -> {
                val next = queue.first()
                val remaining = queue.drop(1).let { rest ->
                    if (room.repeatMode == RepeatMode.QUEUE && current != null) rest + current else rest
                }
                val updated = room.copy(
                    currentTrack = next,
                    isPlaying = true,
                    positionMs = 0L,
                    serverUpdatedAt = System.currentTimeMillis(),
                    queue = remaining
                )
                _activeRoom.value = updated
                activeRoomRef?.updateChildren(
                    mapOf(
                        "currentTrack" to next.toFirebaseMap(),
                        "isPlaying" to true,
                        "positionMs" to 0L,
                        "serverUpdatedAt" to ServerValue.TIMESTAMP,
                        "queue" to remaining.map { it.toFirebaseMap() }
                    )
                )
                next
            }
            else -> {
                updatePlaybackState(isPlaying = false, positionMs = 0L, currentTrack = current)
                null
            }
        }
    }

    fun skipToPrevious(): Track? {
        val room = _activeRoom.value ?: return null
        val current = room.currentTrack ?: return null
        updatePlaybackState(isPlaying = true, positionMs = 0L, currentTrack = current)
        return current
    }

    fun toggleAutoplay() {
        val room = _activeRoom.value ?: return
        val next = !room.autoplay
        _activeRoom.value = room.copy(autoplay = next)
        activeRoomRef?.child("autoplay")?.setValue(next)
    }

    fun cycleRepeatMode() {
        val room = _activeRoom.value ?: return
        val next = room.repeatMode.next()
        _activeRoom.value = room.copy(repeatMode = next)
        activeRoomRef?.child("repeatMode")?.setValue(next.name)
    }

    fun updateHostSettings(settings: HostSettings) {
        val room = _activeRoom.value ?: return
        _activeRoom.value = room.copy(hostSettings = settings)
        activeRoomRef?.child("hostSettings")?.setValue(settings.toFirebaseMap())
    }

    fun sendChatMessage(text: String, user: UserProfile) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val room = _activeRoom.value ?: return
        val msgId = "msg_${System.currentTimeMillis()}_${Random.nextInt(1000, 9999)}"
        val message = ChatMessage(
            id = msgId,
            senderUid = user.uid,
            senderName = user.displayName,
            senderAvatar = user.avatarUrl,
            text = clean,
            timestampMs = System.currentTimeMillis()
        )
        val updatedMessages = (room.chatMessages + message).takeLast(120)
        _activeRoom.value = room.copy(chatMessages = updatedMessages)
        activeRoomRef?.child("chatMessages")?.child(msgId)?.setValue(message.toFirebaseMap())
    }

    fun toggleMessageReaction(messageId: String, emoji: String, userUid: String) {
        val room = _activeRoom.value ?: return
        val updatedMessages = room.chatMessages.map { msg ->
            if (msg.id != messageId) msg
            else {
                val mutable = msg.reactions.toMutableMap()
                val currentUids = mutable[emoji].orEmpty().toMutableList()
                if (currentUids.contains(userUid)) currentUids.remove(userUid) else currentUids.add(userUid)
                if (currentUids.isEmpty()) mutable.remove(emoji) else mutable[emoji] = currentUids
                msg.copy(reactions = mutable)
            }
        }
        _activeRoom.value = room.copy(chatMessages = updatedMessages)
        val targetMsg = updatedMessages.firstOrNull { it.id == messageId } ?: return
        activeRoomRef?.child("chatMessages")?.child(messageId)?.child("reactions")
            ?.setValue(targetMsg.reactions)
    }

    private fun updateQueue(newQueue: List<Track>) {
        val room = _activeRoom.value ?: return
        _activeRoom.value = room.copy(queue = newQueue)
        activeRoomRef?.child("queue")?.setValue(newQueue.map { it.toFirebaseMap() })
    }

    private fun attachRoomListener(code: String, roomRef: DatabaseReference) {
        activeRoomRef = roomRef
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (!snapshot.exists()) return
                val parsed = parseRoomSnapshot(code, snapshot)
                _activeRoom.value = parsed
                persistRecentRoom(parsed)
            }

            override fun onCancelled(error: DatabaseError) = Unit
        }
        activeRoomListener = listener
        roomRef.addValueEventListener(listener)
    }

    private fun detachRoomListener() {
        val ref = activeRoomRef
        val listener = activeRoomListener
        if (ref != null && listener != null) {
            ref.removeEventListener(listener)
        }
        activeRoomRef = null
        activeRoomListener = null
    }

    private fun persistRecentRoom(room: RoomState) {
        scope.launch {
            runCatching {
                recentRoomDao.upsert(
                    RecentRoomEntity(
                        code = room.code,
                        title = room.title,
                        coverUrl = room.currentTrack?.thumbUrl.orEmpty(),
                        memberCount = room.members.size.coerceAtLeast(1),
                        memberAvatarsCsv = room.members.take(4).joinToString("|") { it.displayName },
                        lastActiveMs = System.currentTimeMillis()
                    )
                )
            }
        }
    }

    private fun parseRoomSnapshot(code: String, snapshot: DataSnapshot): RoomState {
        val title = snapshot.child("title").getValue(String::class.java) ?: "Late Night Grooves"
        val hostUid = snapshot.child("hostUid").getValue(String::class.java).orEmpty()
        val createdAtMs = snapshot.child("createdAtMs").getValue(Long::class.java) ?: System.currentTimeMillis()
        val isPlaying = snapshot.child("isPlaying").getValue(Boolean::class.java) ?: false
        val positionMs = snapshot.child("positionMs").getValue(Long::class.java) ?: 0L
        val serverUpdatedAt = snapshot.child("serverUpdatedAt").getValue(Long::class.java) ?: System.currentTimeMillis()
        val autoplay = snapshot.child("autoplay").getValue(Boolean::class.java) ?: true
        val repeatStr = snapshot.child("repeatMode").getValue(String::class.java) ?: RepeatMode.OFF.name
        val repeatMode = runCatching { RepeatMode.valueOf(repeatStr) }.getOrDefault(RepeatMode.OFF)

        val currentTrackSnap = snapshot.child("currentTrack")
        val currentTrack = if (currentTrackSnap.exists()) parseTrack(currentTrackSnap) else null

        val queue = snapshot.child("queue").children.mapNotNull { parseTrack(it) }
        val members = snapshot.child("members").children.map { m ->
            RoomMember(
                uid = m.key ?: m.child("uid").getValue(String::class.java).orEmpty(),
                displayName = m.child("displayName").getValue(String::class.java) ?: "Listener",
                avatarUrl = m.child("avatarUrl").getValue(String::class.java).orEmpty(),
                isHost = m.child("isHost").getValue(Boolean::class.java) ?: false,
                isRemote = m.child("isRemote").getValue(Boolean::class.java) ?: false,
                joinedAt = m.child("joinedAt").getValue(Long::class.java) ?: 0L
            )
        }
        val hs = snapshot.child("hostSettings")
        val hostSettings = HostSettings(
            guestsJoinRemote = hs.child("guestsJoinRemote").getValue(Boolean::class.java) ?: false,
            signInRequired = hs.child("signInRequired").getValue(Boolean::class.java) ?: false,
            skipUnavailableTracks = hs.child("skipUnavailableTracks").getValue(Boolean::class.java) ?: true
        )
        val chatMessages = snapshot.child("chatMessages").children.mapNotNull { c ->
            val text = c.child("text").getValue(String::class.java) ?: return@mapNotNull null
            val reactions = mutableMapOf<String, List<String>>()
            c.child("reactions").children.forEach { r ->
                val emoji = r.key ?: return@forEach
                val uids = r.children.mapNotNull { it.getValue(String::class.java) }
                if (uids.isNotEmpty()) reactions[emoji] = uids
            }
            ChatMessage(
                id = c.key ?: c.child("id").getValue(String::class.java).orEmpty(),
                senderUid = c.child("senderUid").getValue(String::class.java).orEmpty(),
                senderName = c.child("senderName").getValue(String::class.java) ?: "Listener",
                senderAvatar = c.child("senderAvatar").getValue(String::class.java).orEmpty(),
                text = text,
                timestampMs = c.child("timestampMs").getValue(Long::class.java) ?: 0L,
                reactions = reactions
            )
        }.sortedBy { it.timestampMs }

        return RoomState(
            code = code,
            title = title,
            hostUid = hostUid,
            createdAtMs = createdAtMs,
            currentTrack = currentTrack,
            isPlaying = isPlaying,
            positionMs = positionMs,
            serverUpdatedAt = serverUpdatedAt,
            repeatMode = repeatMode,
            autoplay = autoplay,
            queue = queue,
            members = members,
            hostSettings = hostSettings,
            chatMessages = chatMessages
        )
    }

    private fun parseTrack(snap: DataSnapshot): Track? {
        val id = snap.child("id").getValue(String::class.java) ?: return null
        val title = snap.child("title").getValue(String::class.java) ?: return null
        return Track(
            id = id,
            title = title,
            artist = snap.child("artist").getValue(String::class.java).orEmpty(),
            thumbUrl = snap.child("thumbUrl").getValue(String::class.java).orEmpty(),
            durationMs = snap.child("durationMs").getValue(Long::class.java) ?: 0L,
            addedBy = snap.child("addedBy").getValue(String::class.java).orEmpty(),
            likesCount = snap.child("likesCount").getValue(Int::class.java) ?: 0
        )
    }

    private fun RoomState.toFirebaseMap(useServerTimestamp: Boolean): Map<String, Any?> = mapOf(
        "code" to code,
        "title" to title,
        "hostUid" to hostUid,
        "createdAtMs" to createdAtMs,
        "currentTrack" to currentTrack?.toFirebaseMap(),
        "isPlaying" to isPlaying,
        "positionMs" to positionMs,
        "serverUpdatedAt" to if (useServerTimestamp) ServerValue.TIMESTAMP else serverUpdatedAt,
        "repeatMode" to repeatMode.name,
        "autoplay" to autoplay,
        "queue" to queue.map { it.toFirebaseMap() },
        "members" to members.associate { it.uid to it.toFirebaseMap() },
        "hostSettings" to hostSettings.toFirebaseMap(),
        "chatMessages" to chatMessages.associate { it.id to it.toFirebaseMap() }
    )

    private fun Track.toFirebaseMap(): Map<String, Any> = mapOf(
        "id" to id,
        "title" to title,
        "artist" to artist,
        "thumbUrl" to thumbUrl,
        "durationMs" to durationMs,
        "addedBy" to addedBy,
        "likesCount" to likesCount
    )

    private fun RoomMember.toFirebaseMap(): Map<String, Any> = mapOf(
        "uid" to uid,
        "displayName" to displayName,
        "avatarUrl" to avatarUrl,
        "isHost" to isHost,
        "isRemote" to isRemote,
        "joinedAt" to joinedAt
    )

    private fun HostSettings.toFirebaseMap(): Map<String, Any> = mapOf(
        "guestsJoinRemote" to guestsJoinRemote,
        "signInRequired" to signInRequired,
        "skipUnavailableTracks" to skipUnavailableTracks
    )

    private fun ChatMessage.toFirebaseMap(): Map<String, Any> = mapOf(
        "id" to id,
        "senderUid" to senderUid,
        "senderName" to senderName,
        "senderAvatar" to senderAvatar,
        "text" to text,
        "timestampMs" to timestampMs,
        "reactions" to reactions
    )

    private fun createLocalFallbackRoom(
        code: String,
        user: UserProfile,
        preferRemoteMode: Boolean
    ): RoomState {
        val now = System.currentTimeMillis()
        val mainTrack = Track(
            id = "demo_midnight_reflection",
            title = "Midnight Reflection",
            artist = "Luna Echo",
            thumbUrl = "https://images.unsplash.com/photo-1514525253161-7a46d19cd819?w=600&q=80",
            durationMs = 225_000L,
            addedBy = "Host",
            likesCount = 4
        )
        val queue = listOf(
            Track(
                id = "demo_neon_pulse",
                title = "Neon Pulse",
                artist = "Synth Horizon",
                thumbUrl = "https://images.unsplash.com/photo-1511671782779-c97d3d27a1d4?w=400&q=80",
                durationMs = 136_000L,
                addedBy = "Maya",
                likesCount = 3
            ),
            Track(
                id = "demo_velvet_dusk",
                title = "Velvet Dusk",
                artist = "Amber Lo-Fi",
                thumbUrl = "https://images.unsplash.com/photo-1507838153414-b4b713384a76?w=400&q=80",
                durationMs = 166_000L,
                addedBy = "Arif",
                likesCount = 2
            ),
            Track(
                id = "demo_acoustic_drift",
                title = "Acoustic Drift",
                artist = "Warm Vinyl Club",
                thumbUrl = "https://images.unsplash.com/photo-1459749411175-04bf5292ceea?w=400&q=80",
                durationMs = 165_000L,
                addedBy = "Nadia",
                likesCount = 5
            )
        )
        return RoomState(
            code = code,
            title = "Late Night Grooves",
            hostUid = user.uid,
            createdAtMs = now - 14 * 60_000L,
            currentTrack = mainTrack,
            isPlaying = true,
            positionMs = 42_000L,
            serverUpdatedAt = now,
            repeatMode = RepeatMode.QUEUE,
            autoplay = true,
            queue = queue,
            members = listOf(
                RoomMember(user.uid, user.displayName, user.avatarUrl, isHost = true, isRemote = preferRemoteMode),
                RoomMember("m2", "Maya Sues", "", isHost = false),
                RoomMember("m3", "Indie Wave", "", isHost = false)
            ),
            chatMessages = listOf(
                ChatMessage("c1", "m2", "Maya Sues", "", "🎶💃🔥❤️", now - 180_000L),
                ChatMessage("c2", "m3", "Naim Rouge", "", "This transition is seamless!", now - 120_000L),
                ChatMessage("c3", "m2", "Midnight Beats", "", "Who added this track? 🔥", now - 60_000L, mapOf("🔥" to listOf("m3"))),
                ChatMessage("c4", "m3", "Indie Wave", "", "Vibe check passed! ✨", now - 20_000L)
            )
        )
    }
}
