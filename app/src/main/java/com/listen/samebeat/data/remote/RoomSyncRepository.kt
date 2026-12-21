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
import kotlin.math.abs
import kotlin.random.Random

class AlreadyInRoomException(val existingRoomCode: String) :
    IllegalStateException("You are already in room $existingRoomCode. Leave it first before starting another.")

/**
 * Synchronizes room playback state, queue, members, host settings, and live chat
 * via Firebase Realtime Database (/rooms/{code}) with:
 *  - Single active room per user tracked at /users/{uid}/activeRoomCode
 *  - Auto-cleanup deleting /rooms/{code} when the last member leaves or disconnects
 *  - Live server-synced createdAt timer + .info/serverTimeOffset drift correction
 *  - Defensive snapshot parsing (never crashes on missing/null/type-mismatched fields)
 *  - Zero hardcoded demo rooms, tracks, or fake listeners
 */
class RoomSyncRepository(
    private val firebaseManager: FirebaseManager,
    private val recentRoomDao: RecentRoomDao
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _activeRoom = MutableStateFlow<RoomState?>(null)
    val activeRoom: StateFlow<RoomState?> = _activeRoom.asStateFlow()

    private val _userActiveRoomCode = MutableStateFlow<String?>(null)
    val userActiveRoomCode: StateFlow<String?> = _userActiveRoomCode.asStateFlow()

    private val _serverTimeOffsetMs = MutableStateFlow(0L)
    val serverTimeOffsetMs: StateFlow<Long> = _serverTimeOffsetMs.asStateFlow()

    private var activeRoomRef: DatabaseReference? = null
    private var activeRoomListener: ValueEventListener? = null
    private var userActiveRoomRef: DatabaseReference? = null
    private var userActiveRoomListener: ValueEventListener? = null
    private var currentMemberUid: String? = null

    init {
        attachServerTimeOffsetListener()
    }

    private fun attachServerTimeOffsetListener() {
        val db = firebaseManager.database ?: return
        runCatching {
            db.getReference(".info/serverTimeOffset").addValueEventListener(object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    _serverTimeOffsetMs.value = snapshot.safeLong(0L)
                }

                override fun onCancelled(error: DatabaseError) = Unit
            })
        }
    }

    /**
     * Watches /users/{uid}/activeRoomCode so returning users see their live room
     * and cannot create a second concurrent room. Auto-clears stale references.
     */
    fun observeUserActiveRoom(uid: String) {
        val safeUid = sanitizeKey(uid)
        val db = firebaseManager.database ?: return
        detachUserActiveRoomListener()
        val ref = db.getReference("users").child(safeUid).child("activeRoomCode")
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val code = snapshot.safeString().takeIf { it.isNotBlank() }
                if (code == null) {
                    if (_activeRoom.value == null) {
                        _userActiveRoomCode.value = null
                    }
                    return
                }
                // Verify the referenced room still exists; clean up stale pointer if removed
                scope.launch {
                    val exists = runCatching {
                        val roomSnap = db.getReference("rooms").child(code).get().await()
                        roomSnap.exists() && roomSnap.child("members").childrenCount > 0L
                    }.getOrDefault(false)
                    if (exists) {
                        _userActiveRoomCode.value = code
                    } else {
                        runCatching { ref.removeValue() }
                        if (_activeRoom.value?.code == code) {
                            _activeRoom.value = null
                        }
                        _userActiveRoomCode.value = null
                    }
                }
            }

            override fun onCancelled(error: DatabaseError) = Unit
        }
        userActiveRoomRef = ref
        userActiveRoomListener = listener
        ref.addValueEventListener(listener)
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

    fun calculateTargetPositionMs(room: RoomState, localNowMs: Long = System.currentTimeMillis()): Long {
        if (!room.isPlaying) return room.positionMs.coerceAtLeast(0L)
        val estimatedServerNow = localNowMs + _serverTimeOffsetMs.value
        val elapsedSinceUpdate = (estimatedServerNow - room.serverUpdatedAt).coerceAtLeast(0L)
        val rawPos = room.positionMs + elapsedSinceUpdate
        val maxDur = room.currentTrack?.durationMs ?: 0L
        return if (maxDur > 0L) rawPos.coerceIn(0L, maxDur) else rawPos.coerceAtLeast(0L)
    }

    fun calculateRoomElapsedSec(room: RoomState, localNowMs: Long = System.currentTimeMillis()): Long {
        val estimatedServerNow = localNowMs + _serverTimeOffsetMs.value
        val anchor = room.createdAtMs.takeIf { it > 0L } ?: estimatedServerNow
        return ((estimatedServerNow - anchor) / 1000L).coerceAtLeast(0L)
    }

    fun exceedsDriftTolerance(actualPositionMs: Long, targetPositionMs: Long, toleratedGapSec: Float): Boolean {
        val toleranceMs = (toleratedGapSec * 1000f).toLong().coerceIn(500L, 5000L)
        return abs(actualPositionMs - targetPositionMs) > toleranceMs
    }

    suspend fun createRoom(
        title: String,
        user: UserProfile,
        hostSettings: HostSettings
    ): Result<RoomState> {
        val safeUid = sanitizeKey(user.uid)

        // Enforce single active room per user
        val existingCode = _activeRoom.value?.code ?: _userActiveRoomCode.value
        if (!existingCode.isNullOrBlank()) {
            return Result.failure(AlreadyInRoomException(existingCode))
        }

        val db = firebaseManager.database
        if (db != null) {
            val remoteExisting = runCatching {
                db.getReference("users").child(safeUid).child("activeRoomCode").get().await().safeString()
            }.getOrNull()?.takeIf { it.isNotBlank() }
            if (!remoteExisting.isNullOrBlank()) {
                val stillAlive = runCatching {
                    val snap = db.getReference("rooms").child(remoteExisting).get().await()
                    snap.exists() && snap.child("members").childrenCount > 0L
                }.getOrDefault(false)
                if (stillAlive) {
                    _userActiveRoomCode.value = remoteExisting
                    return Result.failure(AlreadyInRoomException(remoteExisting))
                } else {
                    runCatching { db.getReference("users").child(safeUid).child("activeRoomCode").removeValue().await() }
                }
            }
        }

        detachRoomListener()
        val code = generateRoomCode()
        val now = System.currentTimeMillis()
        val hostMember = RoomMember(
            uid = safeUid,
            displayName = user.displayName.ifBlank { "Listener" },
            avatarUrl = user.avatarUrl,
            isHost = true,
            isRemote = false,
            joinedAt = now
        )
        // Start with clean real state (no demo tracks or fake messages)
        val room = RoomState(
            code = code,
            title = title.trim().ifBlank { "${hostMember.displayName}'s Room" },
            hostUid = safeUid,
            createdAtMs = now,
            currentTrack = null,
            isPlaying = false,
            positionMs = 0L,
            serverUpdatedAt = now,
            repeatMode = RepeatMode.OFF,
            autoplay = true,
            queue = emptyList(),
            members = listOf(hostMember),
            hostSettings = hostSettings,
            chatMessages = emptyList()
        )

        currentMemberUid = safeUid
        return try {
            if (db != null) {
                val roomRef = db.getReference("rooms").child(code)
                val userRoomRef = db.getReference("users").child(safeUid).child("activeRoomCode")
                roomRef.setValue(room.toFirebaseMap(useServerTimestamp = true)).await()
                userRoomRef.setValue(code).await()
                // Auto-cleanup pointers on unexpected disconnect / kill
                roomRef.child("members").child(safeUid).onDisconnect().removeValue()
                userRoomRef.onDisconnect().removeValue()
                attachRoomListener(code, roomRef)
            }
            _activeRoom.value = room
            _userActiveRoomCode.value = code
            persistRecentRoom(room)
            Result.success(room)
        } catch (e: Exception) {
            currentMemberUid = null
            Result.failure(e)
        }
    }

    suspend fun joinRoom(
        rawCode: String,
        user: UserProfile,
        preferRemoteMode: Boolean
    ): Result<RoomState> {
        val code = normalizeRoomCode(rawCode)
        if (!code.matches(Regex("^SB-[A-Z0-9]{3}$"))) {
            return Result.failure(IllegalArgumentException("Enter a valid room code (e.g. SB-7K2)."))
        }

        val safeUid = sanitizeKey(user.uid)
        val existingCode = _activeRoom.value?.code ?: _userActiveRoomCode.value
        if (!existingCode.isNullOrBlank() && existingCode != code) {
            return Result.failure(AlreadyInRoomException(existingCode))
        }

        detachRoomListener()
        currentMemberUid = safeUid

        val db = firebaseManager.database
        if (db == null) {
            // Local offline mode: if already in this room return it, else show clean error
            val current = _activeRoom.value
            return if (current != null && current.code == code) {
                Result.success(current)
            } else {
                currentMemberUid = null
                Result.failure(IllegalStateException("Connect Firebase (google-services.json) to join remote room $code."))
            }
        }

        val roomRef = db.getReference("rooms").child(code)
        val userRoomRef = db.getReference("users").child(safeUid).child("activeRoomCode")
        return try {
            val snapshot = roomRef.get().await()
            if (!snapshot.exists()) {
                currentMemberUid = null
                if (_userActiveRoomCode.value == code) {
                    runCatching { userRoomRef.removeValue() }
                    _userActiveRoomCode.value = null
                }
                return Result.failure(IllegalStateException("Room $code not found or has already ended."))
            }

            val parsed = parseRoomSnapshot(code, snapshot)
            // If all prior members dropped offline and the room is orphaned, delete it cleanly
            if (parsed.members.isEmpty() && parsed.hostUid != safeUid) {
                runCatching { roomRef.removeValue().await() }
                currentMemberUid = null
                return Result.failure(IllegalStateException("Room $code is no longer active."))
            }

            if (parsed.hostSettings.signInRequired && user.isAnonymous) {
                currentMemberUid = null
                return Result.failure(IllegalAccessException("This room requires signing in with Google or Email."))
            }

            val member = RoomMember(
                uid = safeUid,
                displayName = user.displayName.ifBlank { "Listener" },
                avatarUrl = user.avatarUrl,
                isHost = parsed.hostUid == safeUid,
                isRemote = preferRemoteMode || (parsed.hostSettings.guestsJoinRemote && parsed.hostUid != safeUid),
                joinedAt = System.currentTimeMillis()
            )
            roomRef.child("members").child(safeUid).setValue(member.toFirebaseMap()).await()
            userRoomRef.setValue(code).await()
            roomRef.child("members").child(safeUid).onDisconnect().removeValue()
            userRoomRef.onDisconnect().removeValue()

            attachRoomListener(code, roomRef)
            val updated = parsed.copy(members = parsed.members.filterNot { it.uid == safeUid } + member)
            _activeRoom.value = updated
            _userActiveRoomCode.value = code
            persistRecentRoom(updated)
            Result.success(updated)
        } catch (e: Exception) {
            currentMemberUid = null
            Result.failure(e)
        }
    }

    /**
     * Leaves the active room, clears /users/{uid}/activeRoomCode, removes /rooms/{code}/members/{uid},
     * and deletes the entire /rooms/{code} node if no members remain.
     */
    suspend fun leaveRoom(explicitUid: String? = null) {
        val code = _activeRoom.value?.code ?: _userActiveRoomCode.value
        val uid = sanitizeKey(explicitUid ?: currentMemberUid.orEmpty())
        val refToClean = activeRoomRef
        detachRoomListener()

        _activeRoom.value = null
        _userActiveRoomCode.value = null
        currentMemberUid = null

        val db = firebaseManager.database ?: return
        if (uid.isNotBlank()) {
            val userRoomRef = db.getReference("users").child(uid).child("activeRoomCode")
            runCatching {
                userRoomRef.onDisconnect().cancel().await()
                userRoomRef.removeValue().await()
            }
        }

        if (!code.isNullOrBlank()) {
            val roomRef = refToClean ?: db.getReference("rooms").child(code)
            runCatching {
                if (uid.isNotBlank()) {
                    val memberRef = roomRef.child("members").child(uid)
                    memberRef.onDisconnect().cancel().await()
                    memberRef.removeValue().await()
                }
                val remainingSnap = roomRef.child("members").get().await()
                if (!remainingSnap.exists() || remainingSnap.childrenCount == 0L) {
                    // Auto-delete empty room completely so no orphans remain in Firebase
                    roomRef.removeValue().await()
                }
            }
        }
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
        activeRoomRef?.updateChildren(
            mapOf(
                "isPlaying" to isPlaying,
                "positionMs" to positionMs.coerceAtLeast(0L),
                "serverUpdatedAt" to ServerValue.TIMESTAMP,
                "currentTrack" to currentTrack?.toFirebaseMap()
            )
        )
    }

    fun playTrackNow(track: Track) {
        if (track.id.isBlank() || track.title.isBlank()) return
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
        activeRoomRef?.updateChildren(
            mapOf(
                "currentTrack" to track.toFirebaseMap(),
                "isPlaying" to true,
                "positionMs" to 0L,
                "serverUpdatedAt" to ServerValue.TIMESTAMP,
                "queue" to filteredQueue.map { it.toFirebaseMap() }
            )
        )
        persistRecentRoom(updated)
    }

    fun addTrackToQueue(track: Track, playNext: Boolean = false) {
        if (track.id.isBlank() || track.title.isBlank()) return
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

    fun moveTrackInQueue(fromIndex: Int, toIndex: Int) {
        val room = _activeRoom.value ?: return
        if (fromIndex !in room.queue.indices || toIndex !in room.queue.indices || fromIndex == toIndex) return
        val mutable = room.queue.toMutableList()
        val moved = mutable.removeAt(fromIndex)
        mutable.add(toIndex, moved)
        updateQueue(mutable)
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
                persistRecentRoom(updated)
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
        val safeUid = sanitizeKey(user.uid)
        val msgId = "msg_${System.currentTimeMillis()}_${Random.nextInt(1000, 9999)}"
        val message = ChatMessage(
            id = msgId,
            senderUid = safeUid,
            senderName = user.displayName.ifBlank { "Listener" },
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
        val safeUid = sanitizeKey(userUid)
        val updatedMessages = room.chatMessages.map { msg ->
            if (msg.id != messageId) msg
            else {
                val mutable = msg.reactions.toMutableMap()
                val currentUids = mutable[emoji].orEmpty().toMutableList()
                if (currentUids.contains(safeUid)) currentUids.remove(safeUid) else currentUids.add(safeUid)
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
                if (!snapshot.exists()) {
                    _activeRoom.value = null
                    _userActiveRoomCode.value = null
                    return
                }
                runCatching { parseRoomSnapshot(code, snapshot) }
                    .onSuccess { parsed ->
                        _activeRoom.value = parsed
                        persistRecentRoom(parsed)
                    }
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
            runCatching { ref.removeEventListener(listener) }
        }
        activeRoomRef = null
        activeRoomListener = null
    }

    private fun detachUserActiveRoomListener() {
        val ref = userActiveRoomRef
        val listener = userActiveRoomListener
        if (ref != null && listener != null) {
            runCatching { ref.removeEventListener(listener) }
        }
        userActiveRoomRef = null
        userActiveRoomListener = null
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
        val now = System.currentTimeMillis()
        val title = snapshot.child("title").safeString("Listening Room")
        val hostUid = snapshot.child("hostUid").safeString()
        val createdAt = snapshot.child("createdAt").safeLong(0L)
            .takeIf { it > 0L }
            ?: snapshot.child("createdAtMs").safeLong(now)
        val isPlaying = snapshot.child("isPlaying").safeBoolean(false)
        val positionMs = snapshot.child("positionMs").safeLong(0L).coerceAtLeast(0L)
        val serverUpdatedAt = snapshot.child("serverUpdatedAt").safeLong(now)
        val autoplay = snapshot.child("autoplay").safeBoolean(true)
        val repeatStr = snapshot.child("repeatMode").safeString(RepeatMode.OFF.name)
        val repeatMode = runCatching { RepeatMode.valueOf(repeatStr) }.getOrDefault(RepeatMode.OFF)

        val currentTrackSnap = snapshot.child("currentTrack")
        val currentTrack = if (currentTrackSnap.exists()) parseTrack(currentTrackSnap) else null

        val queue = snapshot.child("queue").children.mapNotNull { parseTrack(it) }
        val members = snapshot.child("members").children.mapNotNull { m ->
            val uid = m.key ?: m.child("uid").safeString()
            if (uid.isBlank()) return@mapNotNull null
            RoomMember(
                uid = uid,
                displayName = m.child("displayName").safeString("Listener"),
                avatarUrl = m.child("avatarUrl").safeString(),
                isHost = m.child("isHost").safeBoolean(false),
                isRemote = m.child("isRemote").safeBoolean(false),
                joinedAt = m.child("joinedAt").safeLong(0L)
            )
        }
        val hs = snapshot.child("hostSettings")
        val hostSettings = HostSettings(
            guestsJoinRemote = hs.child("guestsJoinRemote").safeBoolean(false),
            signInRequired = hs.child("signInRequired").safeBoolean(false),
            skipUnavailableTracks = hs.child("skipUnavailableTracks").safeBoolean(true)
        )
        val chatMessages = snapshot.child("chatMessages").children.mapNotNull { c ->
            val text = c.child("text").safeString()
            if (text.isBlank()) return@mapNotNull null
            val reactions = mutableMapOf<String, List<String>>()
            c.child("reactions").children.forEach { r ->
                val emoji = r.key ?: return@forEach
                val uids = r.children.mapNotNull { it.safeString().takeIf { s -> s.isNotBlank() } }
                if (uids.isNotEmpty()) reactions[emoji] = uids
            }
            ChatMessage(
                id = c.key ?: c.child("id").safeString(),
                senderUid = c.child("senderUid").safeString(),
                senderName = c.child("senderName").safeString("Listener"),
                senderAvatar = c.child("senderAvatar").safeString(),
                text = text,
                timestampMs = c.child("timestampMs").safeLong(0L),
                reactions = reactions
            )
        }.sortedBy { it.timestampMs }

        return RoomState(
            code = code,
            title = title,
            hostUid = hostUid,
            createdAtMs = createdAt,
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
        val id = snap.child("id").safeString()
        val title = snap.child("title").safeString()
        if (id.isBlank() || title.isBlank()) return null
        return Track(
            id = id,
            title = title,
            artist = snap.child("artist").safeString(),
            thumbUrl = snap.child("thumbUrl").safeString(),
            durationMs = snap.child("durationMs").safeLong(0L).coerceAtLeast(0L),
            addedBy = snap.child("addedBy").safeString(),
            likesCount = snap.child("likesCount").safeInt(0).coerceAtLeast(0)
        )
    }

    private fun RoomState.toFirebaseMap(useServerTimestamp: Boolean): Map<String, Any?> = mapOf(
        "code" to code,
        "title" to title,
        "hostUid" to hostUid,
        "createdAt" to if (useServerTimestamp) ServerValue.TIMESTAMP else createdAtMs,
        "createdAtMs" to if (useServerTimestamp) ServerValue.TIMESTAMP else createdAtMs,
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

    private fun sanitizeKey(raw: String): String =
        raw.trim().replace(Regex("[.#$\\[\\]/]"), "_").ifBlank { "guest" }

    private fun DataSnapshot.safeString(default: String = ""): String =
        runCatching { value?.toString() }.getOrNull()?.takeIf { it.isNotBlank() } ?: default

    private fun DataSnapshot.safeLong(default: Long = 0L): Long =
        runCatching {
            when (val v = value) {
                is Long -> v
                is Number -> v.toLong()
                is String -> v.toLongOrNull() ?: default
                else -> default
            }
        }.getOrDefault(default)

    private fun DataSnapshot.safeInt(default: Int = 0): Int =
        runCatching {
            when (val v = value) {
                is Int -> v
                is Number -> v.toInt()
                is String -> v.toIntOrNull() ?: default
                else -> default
            }
        }.getOrDefault(default)

    private fun DataSnapshot.safeBoolean(default: Boolean = false): Boolean =
        runCatching {
            when (val v = value) {
                is Boolean -> v
                is String -> v.toBooleanStrictOrNull() ?: default
                else -> default
            }
        }.getOrDefault(default)
}
