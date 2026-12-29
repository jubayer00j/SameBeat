package com.listen.samebeat.data.remote

import com.google.firebase.database.ChildEventListener
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.ServerValue
import com.google.firebase.database.ValueEventListener
import com.listen.samebeat.data.local.RecentRoomDao
import com.listen.samebeat.data.local.RecentRoomEntity
import com.listen.samebeat.data.model.ChatHelpers
import com.listen.samebeat.data.model.ChatMessage
import com.listen.samebeat.data.model.ChatPermissions
import com.listen.samebeat.data.model.ChatSendStatus
import com.listen.samebeat.data.model.ChatValidation
import com.listen.samebeat.data.model.HostSettings
import com.listen.samebeat.data.model.RoomActivityEvent
import com.listen.samebeat.data.model.RoomActivityType
import com.listen.samebeat.data.model.RepeatMode
import com.listen.samebeat.data.model.RoomMember
import com.listen.samebeat.data.model.RoomState
import com.listen.samebeat.data.model.Track
import com.listen.samebeat.data.model.TypingMember
import com.listen.samebeat.data.model.UserProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.util.Collections
import kotlin.math.abs
import kotlin.random.Random

class AlreadyInRoomException(val existingRoomCode: String) :
    IllegalStateException("You are already in room $existingRoomCode. Leave it first before starting another.")

class PasswordRequiredException(val roomCode: String, val roomTitle: String) :
    IllegalStateException("Room $roomCode requires a password.")

class InvalidRoomPasswordException(message: String = "Incorrect room password") :
    IllegalArgumentException(message)

data class LiveRoomPresence(
    val memberCount: Int,
    val isHost: Boolean
)

/**
 * Synchronizes room playback state, queue, members, password metadata, host settings,
 * real-time member join alerts (ChildEventListener), live Recent Rooms presence, and chat via Firebase RTDB.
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

    private val _roomActivityEvents = MutableSharedFlow<RoomActivityEvent>(extraBufferCapacity = 32)
    val roomActivityEvents: SharedFlow<RoomActivityEvent> = _roomActivityEvents.asSharedFlow()

    private val _recentRoomsLivePresence = MutableStateFlow<Map<String, LiveRoomPresence>>(emptyMap())
    val recentRoomsLivePresence: StateFlow<Map<String, LiveRoomPresence>> = _recentRoomsLivePresence.asStateFlow()

    private var activeRoomRef: DatabaseReference? = null
    private var activeRoomListener: ValueEventListener? = null
    private var membersChildRef: DatabaseReference? = null
    private var membersChildListener: ChildEventListener? = null
    private var userActiveRoomRef: DatabaseReference? = null
    private var userActiveRoomListener: ValueEventListener? = null
    private var currentMemberUid: String? = null

    private val recentRoomListeners = Collections.synchronizedMap(
        mutableMapOf<String, Pair<DatabaseReference, ValueEventListener>>()
    )
    private val localSystemMessages = Collections.synchronizedList(mutableListOf<ChatMessage>())
    private val pendingLocalMessages = Collections.synchronizedMap(LinkedHashMap<String, ChatMessage>())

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

    fun observeUserActiveRoom(uid: String) {
        val safeUid = sanitizeKey(uid)
        val db = firebaseManager.database ?: return
        detachUserActiveRoomListener()
        val ref = db.getReference("users").child(safeUid).child("activeRoomCode")
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val code = snapshot.safeString().takeIf { it.isNotBlank() }
                if (code == null) {
                    if (_activeRoom.value == null) _userActiveRoomCode.value = null
                    return
                }
                scope.launch {
                    val roomRef = db.getReference("rooms").child(code)
                    val roomSnap = runCatching { roomRef.get().await() }.getOrNull()
                    val membersSnap = roomSnap?.child("members")
                    val memberCount = membersSnap?.childrenCount ?: 0L
                    val isSoleStaleMember = _activeRoom.value == null &&
                        memberCount == 1L &&
                        membersSnap?.hasChild(safeUid) == true

                    if (roomSnap != null && roomSnap.exists() && memberCount > 0L && !isSoleStaleMember) {
                        _userActiveRoomCode.value = code
                    } else {
                        // Room is missing, empty, or contains only our stale leftover after an app kill
                        if (roomSnap != null && roomSnap.exists() && (memberCount == 0L || isSoleStaleMember)) {
                            if (isSoleStaleMember) {
                                runCatching { roomRef.child("members").child(safeUid).removeValue().await() }
                            }
                            runCatching { roomRef.removeValue().await() }
                        }
                        runCatching { ref.removeValue().await() }
                        runCatching { recentRoomDao.deleteByCode(code) }
                        if (_activeRoom.value?.code == code) _activeRoom.value = null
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

    /**
     * Lightweight Home/startup check: if the user's `activeRoomCode` points to a room that no
     * longer exists, has 0 members, or only contains the user's own stale leftover after a sudden kill,
     * clean it up from both Firebase and local Room DB automatically.
     */
    fun cleanupStaleActiveRoomOnHome(uid: String) {
        val safeUid = sanitizeKey(uid)
        if (safeUid.isBlank()) return
        val db = firebaseManager.database ?: return
        if (_activeRoom.value != null) return

        scope.launch {
            val userRoomRef = db.getReference("users").child(safeUid).child("activeRoomCode")
            val code = runCatching { userRoomRef.get().await().safeString() }.getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: _userActiveRoomCode.value
                ?: return@launch

            val roomRef = db.getReference("rooms").child(code)
            val roomSnap = runCatching { roomRef.get().await() }.getOrNull() ?: return@launch
            val membersSnap = roomSnap.child("members")
            val memberCount = membersSnap.childrenCount
            val isSoleStaleMember = memberCount == 1L && membersSnap.hasChild(safeUid)

            if (!roomSnap.exists() || memberCount == 0L || isSoleStaleMember) {
                if (roomSnap.exists()) {
                    if (isSoleStaleMember) {
                        runCatching { roomRef.child("members").child(safeUid).removeValue().await() }
                    }
                    runCatching { roomRef.removeValue().await() }
                }
                runCatching { userRoomRef.removeValue().await() }
                runCatching { recentRoomDao.deleteByCode(code) }
                if (_userActiveRoomCode.value == code) {
                    _userActiveRoomCode.value = null
                }
            }
        }
    }

    /**
     * Attaches lightweight Firebase `ValueEventListener`s to `/rooms/{code}/members` for each
     * room shown in Home's Recent Rooms. Live member counts update in real time, and dead/empty
     * rooms are automatically pruned from local Room DB (and empty ghost nodes removed in Firebase).
     */
    fun startObservingRecentRooms(codes: List<String>, currentUid: String) {
        val db = firebaseManager.database ?: return
        val safeUid = sanitizeKey(currentUid)
        val desired = codes.map { it.trim() }.filter { it.isNotBlank() }.toSet()

        synchronized(recentRoomListeners) {
            // Detach any rooms no longer in Recent Rooms
            val toRemove = recentRoomListeners.keys.filterNot { it in desired }
            toRemove.forEach { code ->
                recentRoomListeners.remove(code)?.let { (ref, listener) ->
                    runCatching { ref.removeEventListener(listener) }
                }
            }
            if (toRemove.isNotEmpty()) {
                _recentRoomsLivePresence.value = _recentRoomsLivePresence.value - toRemove.toSet()
            }

            // Attach listeners for newly visible recent rooms
            desired.forEach { code ->
                if (code in recentRoomListeners) return@forEach
                val membersRef = db.getReference("rooms").child(code).child("members")
                val listener = object : ValueEventListener {
                    override fun onDataChange(snapshot: DataSnapshot) {
                        val count = snapshot.childrenCount.toInt()
                        if (!snapshot.exists() || count == 0) {
                            // Room no longer exists or has 0 active listeners -> auto-prune ghost room
                            detachSingleRecentRoomListener(code)
                            scope.launch {
                                runCatching {
                                    val roomRef = db.getReference("rooms").child(code)
                                    val roomSnap = roomRef.get().await()
                                    if (roomSnap.exists() && roomSnap.child("members").childrenCount == 0L) {
                                        roomRef.removeValue().await()
                                    }
                                }
                                runCatching { recentRoomDao.deleteByCode(code) }
                                if (_userActiveRoomCode.value == code && _activeRoom.value == null) {
                                    if (safeUid.isNotBlank()) {
                                        runCatching {
                                            db.getReference("users").child(safeUid).child("activeRoomCode")
                                                .removeValue().await()
                                        }
                                    }
                                    _userActiveRoomCode.value = null
                                }
                            }
                            return
                        }

                        val isHost = safeUid.isNotBlank() &&
                            snapshot.child(safeUid).child("isHost").safeBoolean(false)
                        _recentRoomsLivePresence.value = _recentRoomsLivePresence.value + (
                            code to LiveRoomPresence(memberCount = count, isHost = isHost)
                        )
                    }

                    override fun onCancelled(error: DatabaseError) = Unit
                }
                recentRoomListeners[code] = membersRef to listener
                membersRef.addValueEventListener(listener)
            }
        }
    }

    fun stopObservingRecentRooms() {
        synchronized(recentRoomListeners) {
            recentRoomListeners.values.forEach { (ref, listener) ->
                runCatching { ref.removeEventListener(listener) }
            }
            recentRoomListeners.clear()
        }
    }

    private fun detachSingleRecentRoomListener(code: String) {
        synchronized(recentRoomListeners) {
            recentRoomListeners.remove(code)?.let { (ref, listener) ->
                runCatching { ref.removeEventListener(listener) }
            }
        }
        _recentRoomsLivePresence.value = _recentRoomsLivePresence.value - code
    }

    fun generateRoomCode(): String = Companion.generateRoomCode()

    fun normalizeRoomCode(raw: String): String = Companion.normalizeRoomCode(raw)

    fun calculateTargetPositionMs(
        room: RoomState,
        localNowMs: Long = System.currentTimeMillis(),
        overrideDurationMs: Long = 0L
    ): Long {
        if (!room.isPlaying) return room.positionMs.coerceAtLeast(0L)
        val estimatedServerNow = localNowMs + _serverTimeOffsetMs.value
        val elapsedSinceUpdate = (estimatedServerNow - room.serverUpdatedAt).coerceAtLeast(0L)
        val rawPos = room.positionMs + elapsedSinceUpdate
        val maxDur = overrideDurationMs.takeIf { it > 0L }
            ?: room.currentTrack?.durationMs?.takeIf { it > 0L }
            ?: 0L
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
        roomPassword: String? = null,
        seed: com.listen.samebeat.playback.RoomSeedPayload? = null
    ): Result<RoomState> {
        val safeUid = sanitizeKey(user.uid)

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
        localSystemMessages.clear()
        pendingLocalMessages.clear()

        val code = generateRoomCode()
        val now = System.currentTimeMillis()
        val effectiveName = user.username.ifBlank { user.displayName }.ifBlank { "Listener" }
        val hostMember = RoomMember(
            uid = safeUid,
            displayName = effectiveName,
            avatarUrl = user.avatarUrl,
            isHost = true,
            isRemote = false,
            joinedAt = now
        )

        val cleanPassword = roomPassword?.trim().orEmpty()
        val isProtected = cleanPassword.isNotEmpty()
        val passwordSalt = if (isProtected) RoomSecurityUtils.generateSaltHex() else ""
        val passwordHash = if (isProtected) RoomSecurityUtils.hashRoomPassword(passwordSalt, cleanPassword) else ""

        val room = RoomState(
            code = code,
            title = title.trim().ifBlank { "$effectiveName's Room" },
            hostUid = safeUid,
            createdAtMs = now,
            isPasswordProtected = isProtected,
            currentTrack = seed?.currentTrack,
            isPlaying = seed?.isPlaying ?: false,
            positionMs = seed?.positionMs ?: 0L,
            serverUpdatedAt = now,
            repeatMode = seed?.repeatMode ?: RepeatMode.OFF,
            autoplay = seed?.autoplay ?: true,
            queue = seed?.queue ?: emptyList(),
            members = listOf(hostMember),
            hostSettings = hostSettings,
            chatMessages = emptyList()
        )

        currentMemberUid = safeUid
        return try {
            if (db != null) {
                val roomRef = db.getReference("rooms").child(code)
                val userRoomRef = db.getReference("users").child(safeUid).child("activeRoomCode")
                val metaMap: Map<String, Any> = if (isProtected) {
                    mapOf(
                        "isPasswordProtected" to true,
                        "passwordSalt" to passwordSalt,
                        "passwordHash" to passwordHash
                    )
                } else {
                    mapOf("isPasswordProtected" to false)
                }
                roomRef.setValue(room.toFirebaseMap(useServerTimestamp = true, metaMap = metaMap)).await()
                userRoomRef.setValue(code).await()
                roomRef.child("members").child(safeUid).onDisconnect().removeValue()
                userRoomRef.onDisconnect().removeValue()
                attachRoomListener(code, roomRef, initialMemberIds = setOf(safeUid))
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
        preferRemoteMode: Boolean,
        providedPassword: String? = null
    ): Result<RoomState> {
        val code = normalizeRoomCode(rawCode)
        if (!code.matches(Regex("^SB-[A-Z0-9]{5}$"))) {
            return Result.failure(IllegalArgumentException("Enter a valid room code (e.g. SB-7K2M9)."))
        }

        val safeUid = sanitizeKey(user.uid)
        val existingCode = _activeRoom.value?.code ?: _userActiveRoomCode.value
        if (!existingCode.isNullOrBlank() && existingCode != code) {
            return Result.failure(AlreadyInRoomException(existingCode))
        }

        detachRoomListener()
        localSystemMessages.clear()
        pendingLocalMessages.clear()
        currentMemberUid = safeUid

        val db = firebaseManager.database
        if (db == null) {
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
            if (parsed.members.isEmpty() && parsed.hostUid != safeUid) {
                runCatching { roomRef.removeValue().await() }
                currentMemberUid = null
                return Result.failure(IllegalStateException("Room $code is no longer active."))
            }

            if (parsed.hostSettings.signInRequired && user.isAnonymous) {
                currentMemberUid = null
                return Result.failure(IllegalAccessException("This room requires signing in with Google or Email."))
            }

            // Password check BEFORE adding member to /rooms/{code}/members
            val metaSnap = snapshot.child("meta")
            val isProtected = metaSnap.child("isPasswordProtected").safeBoolean(false)
            val alreadyMember = parsed.hostUid == safeUid || parsed.members.any { it.uid == safeUid }
            if (isProtected && !alreadyMember) {
                if (providedPassword == null) {
                    currentMemberUid = null
                    return Result.failure(PasswordRequiredException(code, parsed.title))
                }
                val salt = metaSnap.child("passwordSalt").safeString()
                val hash = metaSnap.child("passwordHash").safeString()
                if (!RoomSecurityUtils.verifyRoomPassword(salt, hash, providedPassword)) {
                    currentMemberUid = null
                    return Result.failure(InvalidRoomPasswordException("Incorrect room password"))
                }
            }

            val effectiveName = user.username.ifBlank { user.displayName }.ifBlank { "Listener" }
            val member = RoomMember(
                uid = safeUid,
                displayName = effectiveName,
                avatarUrl = user.avatarUrl,
                isHost = parsed.hostUid == safeUid,
                isRemote = preferRemoteMode || (parsed.hostSettings.guestsJoinRemote && parsed.hostUid != safeUid),
                joinedAt = System.currentTimeMillis()
            )
            val existingMemberIds = parsed.members.map { it.uid }.toSet() + safeUid

            roomRef.child("members").child(safeUid).setValue(member.toFirebaseMap()).await()
            userRoomRef.setValue(code).await()
            roomRef.child("members").child(safeUid).onDisconnect().removeValue()
            userRoomRef.onDisconnect().removeValue()

            attachRoomListener(code, roomRef, initialMemberIds = existingMemberIds)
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

    suspend fun leaveRoom(explicitUid: String? = null) {
        val code = _activeRoom.value?.code ?: _userActiveRoomCode.value
        val uid = sanitizeKey(explicitUid ?: currentMemberUid.orEmpty())
        val refToClean = activeRoomRef
        detachRoomListener()
        localSystemMessages.clear()
        pendingLocalMessages.clear()

        _activeRoom.value = null
        _userActiveRoomCode.value = null
        currentMemberUid = null

        val db = firebaseManager.database
        if (db == null) {
            if (!code.isNullOrBlank()) {
                runCatching { recentRoomDao.deleteByCode(code) }
            }
            return
        }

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
                    val typingRef = roomRef.child("typing").child(uid)
                    runCatching {
                        typingRef.onDisconnect().cancel().await()
                        typingRef.removeValue().await()
                    }
                    val memberRef = roomRef.child("members").child(uid)
                    memberRef.onDisconnect().cancel().await()
                    memberRef.removeValue().await()
                }
                val remainingSnap = roomRef.child("members").get().await()
                if (!remainingSnap.exists() || remainingSnap.childrenCount == 0L) {
                    roomRef.removeValue().await()
                    recentRoomDao.deleteByCode(code)
                    detachSingleRecentRoomListener(code)
                }
            }
        }
    }

    /**
     * Permanently deletes a room from local Room DB AND Firebase Realtime Database (`/rooms/{code}`),
     * clearing `/users/{uid}/activeRoomCode` if it matches.
     */
    suspend fun permanentlyDeleteRoom(code: String, explicitUid: String? = null) {
        val cleanCode = code.trim()
        if (cleanCode.isBlank()) return
        val uid = sanitizeKey(explicitUid ?: currentMemberUid.orEmpty())

        detachSingleRecentRoomListener(cleanCode)
        runCatching { recentRoomDao.deleteByCode(cleanCode) }

        if (_activeRoom.value?.code == cleanCode) {
            detachRoomListener()
            localSystemMessages.clear()
        pendingLocalMessages.clear()
            _activeRoom.value = null
            currentMemberUid = null
        }
        if (_userActiveRoomCode.value == cleanCode) {
            _userActiveRoomCode.value = null
        }

        val db = firebaseManager.database ?: return
        runCatching {
            val roomRef = db.getReference("rooms").child(cleanCode)
            if (uid.isNotBlank()) {
                runCatching { roomRef.child("members").child(uid).onDisconnect().cancel().await() }
                val userRoomRef = db.getReference("users").child(uid).child("activeRoomCode")
                val currentActive = runCatching { userRoomRef.get().await().safeString() }.getOrNull()
                if (currentActive == cleanCode) {
                    runCatching { userRoomRef.onDisconnect().cancel().await() }
                    runCatching { userRoomRef.removeValue().await() }
                }
            }
            roomRef.removeValue().await()
        }
    }

    fun updateCurrentMemberDisplayName(uid: String, newDisplayName: String) {
        val safeUid = sanitizeKey(uid)
        val room = _activeRoom.value ?: return
        val updatedMembers = room.members.map { m ->
            if (m.uid == safeUid) m.copy(displayName = newDisplayName) else m
        }
        _activeRoom.value = room.copy(members = updatedMembers)
        activeRoomRef?.child("members")?.child(safeUid)?.child("displayName")?.setValue(newDisplayName)
    }

    fun updatePlaybackState(
        isPlaying: Boolean,
        positionMs: Long,
        currentTrack: Track? = _activeRoom.value?.currentTrack,
        durationMs: Long = 0L
    ) {
        val room = _activeRoom.value ?: return
        val effectiveTrack = if (currentTrack != null && durationMs > 0L && currentTrack.durationMs != durationMs) {
            currentTrack.copy(durationMs = durationMs)
        } else {
            currentTrack
        }
        val estimatedServerNow = System.currentTimeMillis() + _serverTimeOffsetMs.value
        val safePos = positionMs.coerceAtLeast(0L)
        val updated = room.copy(
            currentTrack = effectiveTrack,
            isPlaying = isPlaying,
            positionMs = safePos,
            serverUpdatedAt = estimatedServerNow
        )
        _activeRoom.value = updated
        activeRoomRef?.updateChildren(
            mapOf(
                "isPlaying" to isPlaying,
                "positionMs" to safePos,
                "serverUpdatedAt" to ServerValue.TIMESTAMP,
                "currentTrack" to effectiveTrack?.toFirebaseMap()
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
        val rowTrack = track.withQueueRowId()
        if (room.currentTrack == null) {
            playTrackNow(rowTrack)
            return
        }
        val newQueue = if (playNext) listOf(rowTrack) + room.queue else room.queue + rowTrack
        updateQueue(newQueue)
    }

    fun removeTrackFromQueueAt(index: Int) {
        val room = _activeRoom.value ?: return
        if (index !in room.queue.indices) return
        val mutable = room.queue.toMutableList()
        mutable.removeAt(index)
        updateQueue(mutable)
    }

    fun removeTrackFromQueue(trackId: String) {
        val room = _activeRoom.value ?: return
        val idx = room.queue.indexOfFirst { it.id == trackId }
        if (idx >= 0) removeTrackFromQueueAt(idx)
    }

    fun moveTrackInQueue(fromIndex: Int, toIndex: Int) {
        val room = _activeRoom.value ?: return
        if (fromIndex !in room.queue.indices || toIndex !in room.queue.indices || fromIndex == toIndex) return
        val mutable = room.queue.toMutableList()
        val moved = mutable.removeAt(fromIndex)
        mutable.add(toIndex, moved)
        updateQueue(mutable)
    }

    fun clearQueue() = updateQueue(emptyList())

    fun restoreQueue(previousQueue: List<Track>) = updateQueue(previousQueue)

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
            } else track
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

    /**
     * Atomically advances a room to the host's autoplay track and upcoming radio queue.
     * Should only be called by the room host.
     */
    fun applyAutoplayTracks(nextTrack: Track, upcomingQueue: List<Track>) {
        val room = _activeRoom.value ?: return
        val normalizedNext = nextTrack.withQueueRowId()
        val normalizedQueue = upcomingQueue.map { it.withQueueRowId() }
        val updated = room.copy(
            currentTrack = normalizedNext,
            isPlaying = true,
            positionMs = 0L,
            serverUpdatedAt = System.currentTimeMillis(),
            queue = normalizedQueue
        )
        _activeRoom.value = updated
        activeRoomRef?.updateChildren(
            mapOf(
                "currentTrack" to normalizedNext.toFirebaseMap(),
                "isPlaying" to true,
                "positionMs" to 0L,
                "serverUpdatedAt" to ServerValue.TIMESTAMP,
                "queue" to normalizedQueue.map { it.toFirebaseMap() }
            )
        )
        persistRecentRoom(updated)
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

    fun sendChatMessage(
        text: String,
        user: UserProfile,
        replyTo: ChatMessage? = null,
        sharedTrack: Track? = null,
        mediaType: String = com.listen.samebeat.data.model.ChatMediaType.TEXT,
        mediaUrl: String = "",
        previewUrl: String = "",
        mediaWidth: Int = 0,
        mediaHeight: Int = 0,
        onError: ((String) -> Unit)? = null
    ): Boolean {
        val normalizedMediaType = com.listen.samebeat.data.model.ChatMediaHelper.normalizeMediaType(
            raw = mediaType,
            hasSharedTrack = sharedTrack != null
        )
        val hasMedia = (normalizedMediaType == com.listen.samebeat.data.model.ChatMediaType.GIF ||
            normalizedMediaType == com.listen.samebeat.data.model.ChatMediaType.STICKER) &&
            com.listen.samebeat.data.model.ChatMediaHelper.isValidMediaUrl(normalizedMediaType, mediaUrl)
        val validation = ChatValidation.validate(
            rawText = text,
            hasSharedTrack = sharedTrack != null,
            hasMedia = hasMedia
        )
        val effectiveText = when (validation) {
            is ChatValidation.Result.Empty -> return false
            is ChatValidation.Result.TooLong -> {
                onError?.invoke("Message exceeds ${validation.max} characters (${validation.length}/${validation.max}).")
                return false
            }
            is ChatValidation.Result.Valid -> {
                when {
                    validation.text.isNotEmpty() -> validation.text
                    sharedTrack != null -> "Shared ${sharedTrack.title}".take(ChatValidation.MAX_CHAT_CHARS)
                    hasMedia -> com.listen.samebeat.data.model.ChatMediaHelper.fallbackTextFor(normalizedMediaType)
                    else -> return false
                }
            }
        }
        val room = _activeRoom.value ?: return false
        val safeUid = sanitizeKey(user.uid)
        val effectiveName = user.username.ifBlank { user.displayName }.ifBlank { "Listener" }
        val msgId = "msg_${System.currentTimeMillis()}_${Random.nextInt(1000, 9999)}"
        val hasRemote = firebaseManager.database != null
        val ref = activeRoomRef
        val initialStatus = when {
            !hasRemote -> ChatSendStatus.SENT
            ref == null -> ChatSendStatus.FAILED
            else -> ChatSendStatus.SENDING
        }
        val message = ChatMessage(
            id = msgId,
            senderUid = safeUid,
            senderName = effectiveName,
            senderAvatar = user.avatarUrl,
            text = effectiveText,
            timestampMs = System.currentTimeMillis(),
            replyToId = replyTo?.id.orEmpty(),
            replyToAuthor = replyTo?.senderName.orEmpty(),
            replyToText = replyTo?.let { target ->
                com.listen.samebeat.data.model.ChatMediaHelper.replyPreviewFor(target)
            }.orEmpty(),
            sharedTrack = sharedTrack,
            mediaType = if (hasMedia) normalizedMediaType else if (sharedTrack != null) com.listen.samebeat.data.model.ChatMediaType.TRACK else com.listen.samebeat.data.model.ChatMediaType.TEXT,
            mediaUrl = if (hasMedia) mediaUrl.trim() else "",
            previewUrl = if (hasMedia && com.listen.samebeat.data.model.ChatMediaHelper.isValidPreviewUrl(previewUrl)) previewUrl.trim() else "",
            mediaWidth = if (hasMedia) mediaWidth.coerceAtLeast(0) else 0,
            mediaHeight = if (hasMedia) mediaHeight.coerceAtLeast(0) else 0,
            sendStatus = initialStatus,
            sendError = if (initialStatus == ChatSendStatus.FAILED) "Not connected to room" else ""
        )
        if (initialStatus != ChatSendStatus.SENT) {
            pendingLocalMessages[msgId] = message
        }
        val updatedMessages = (room.chatMessages + message).takeLast(140)
        _activeRoom.value = room.copy(chatMessages = updatedMessages)
        if (initialStatus == ChatSendStatus.FAILED) {
            onError?.invoke("Message failed to send. Tap retry.")
            return false
        }
        if (ref != null) {
            ref.child("chatMessages").child(msgId).setValue(message.toFirebaseMap())
                .addOnSuccessListener {
                    pendingLocalMessages.remove(msgId)
                    updateLocalMessage(msgId) { it.copy(sendStatus = ChatSendStatus.SENT, sendError = "") }
                }
                .addOnFailureListener { err ->
                    val reason = err.localizedMessage?.takeIf { it.isNotBlank() } ?: "Couldn't send message"
                    val failed = message.copy(sendStatus = ChatSendStatus.FAILED, sendError = reason)
                    pendingLocalMessages[msgId] = failed
                    updateLocalMessage(msgId) { failed }
                    onError?.invoke("Message failed to send. Tap retry.")
                }
        }
        return true
    }

    fun retryChatMessage(messageId: String, onError: ((String) -> Unit)? = null) {
        val pending = pendingLocalMessages[messageId]
            ?: _activeRoom.value?.chatMessages?.firstOrNull { it.id == messageId && it.sendStatus == ChatSendStatus.FAILED }
            ?: return
        val ref = activeRoomRef
        if (ref == null) {
            val failed = pending.copy(sendStatus = ChatSendStatus.FAILED, sendError = "Not connected to room")
            pendingLocalMessages[messageId] = failed
            updateLocalMessage(messageId) { failed }
            onError?.invoke("Not connected to room. Try again.")
            return
        }
        val sending = pending.copy(sendStatus = ChatSendStatus.SENDING, sendError = "")
        pendingLocalMessages[messageId] = sending
        updateLocalMessage(messageId) { sending }
        ref.child("chatMessages").child(messageId).setValue(sending.toFirebaseMap())
            .addOnSuccessListener {
                pendingLocalMessages.remove(messageId)
                updateLocalMessage(messageId) { it.copy(sendStatus = ChatSendStatus.SENT, sendError = "") }
            }
            .addOnFailureListener { err ->
                val reason = err.localizedMessage?.takeIf { it.isNotBlank() } ?: "Couldn't send message"
                val failed = sending.copy(sendStatus = ChatSendStatus.FAILED, sendError = reason)
                pendingLocalMessages[messageId] = failed
                updateLocalMessage(messageId) { failed }
                onError?.invoke("Message still failed to send.")
            }
    }

    fun dismissFailedChatMessage(messageId: String) {
        pendingLocalMessages.remove(messageId)
        val room = _activeRoom.value ?: return
        _activeRoom.value = room.copy(chatMessages = room.chatMessages.filterNot { it.id == messageId })
    }

    fun editChatMessage(
        messageId: String,
        newText: String,
        requesterUid: String,
        onError: ((String) -> Unit)? = null
    ): Boolean {
        val room = _activeRoom.value ?: return false
        val safeUid = sanitizeKey(requesterUid)
        val target = room.chatMessages.firstOrNull { it.id == messageId } ?: return false
        if (!ChatPermissions.canEdit(target, safeUid)) return false
        val validation = ChatValidation.validate(newText, hasSharedTrack = target.sharedTrack != null)
        val cleanText = when (validation) {
            is ChatValidation.Result.Empty -> {
                onError?.invoke("Message cannot be empty.")
                return false
            }
            is ChatValidation.Result.TooLong -> {
                onError?.invoke("Message exceeds ${validation.max} characters (${validation.length}/${validation.max}).")
                return false
            }
            is ChatValidation.Result.Valid -> {
                if (validation.text.isNotEmpty()) validation.text
                else "Shared ${target.sharedTrack?.title.orEmpty()}".take(ChatValidation.MAX_CHAT_CHARS)
            }
        }
        val editedAt = System.currentTimeMillis()
        updateLocalMessage(messageId) { it.copy(text = cleanText, editedAtMs = editedAt) }
        val ref = activeRoomRef
        if (ref != null) {
            ref.child("chatMessages").child(messageId).updateChildren(
                mapOf("text" to cleanText, "editedAtMs" to editedAt)
            ).addOnFailureListener {
                updateLocalMessage(messageId) {
                    it.copy(text = target.text, editedAtMs = target.editedAtMs)
                }
                onError?.invoke("Couldn't save edit.")
            }
        }
        return true
    }

    fun deleteChatMessage(
        messageId: String,
        requesterUid: String,
        onError: ((String) -> Unit)? = null
    ): Boolean {
        val room = _activeRoom.value ?: return false
        val safeUid = sanitizeKey(requesterUid)
        val target = room.chatMessages.firstOrNull { it.id == messageId } ?: return false
        if (!ChatPermissions.canDeleteForEveryone(target, safeUid)) return false
        _activeRoom.value = room.copy(chatMessages = room.chatMessages.filterNot { it.id == messageId })
        val ref = activeRoomRef
        if (ref != null) {
            ref.child("chatMessages").child(messageId).removeValue()
                .addOnFailureListener {
                    val cur = _activeRoom.value
                    if (cur != null && cur.chatMessages.none { it.id == target.id }) {
                        _activeRoom.value = cur.copy(
                            chatMessages = (cur.chatMessages + target).sortedBy { it.timestampMs }
                        )
                    }
                    onError?.invoke("Couldn't delete message.")
                }
        }
        return true
    }

    private fun updateLocalMessage(messageId: String, transform: (ChatMessage) -> ChatMessage) {
        val room = _activeRoom.value ?: return
        val updated = room.chatMessages.map { if (it.id == messageId) transform(it) else it }
        _activeRoom.value = room.copy(chatMessages = updated)
    }

    fun setTypingStatus(user: UserProfile, isTyping: Boolean) {
        val roomRef = activeRoomRef ?: return
        val safeUid = sanitizeKey(user.uid)
        if (safeUid.isBlank()) return
        val typingRef = roomRef.child("typing").child(safeUid)
        if (isTyping) {
            val effectiveName = user.username.ifBlank { user.displayName }.ifBlank { "Listener" }
            val payload = mapOf(
                "uid" to safeUid,
                "displayName" to effectiveName,
                "updatedAtMs" to System.currentTimeMillis()
            )
            typingRef.onDisconnect().removeValue()
            typingRef.setValue(payload)
        } else {
            typingRef.onDisconnect().cancel()
            typingRef.removeValue()
        }
    }

    fun toggleMessageReaction(messageId: String, emoji: String, userUid: String) {
        val room = _activeRoom.value ?: return
        val safeUid = sanitizeKey(userUid)
        val target = room.chatMessages.firstOrNull { it.id == messageId } ?: return
        if (target.isSystemEvent || target.sendStatus != ChatSendStatus.SENT || emoji.isBlank()) return
        val wasReacted = target.reactions[emoji]?.contains(safeUid) == true
        val updatedMessages = room.chatMessages.map { msg ->
            if (msg.id != messageId) msg
            else msg.copy(reactions = ChatHelpers.toggleReaction(msg.reactions, emoji, safeUid))
        }
        _activeRoom.value = room.copy(chatMessages = updatedMessages)
        val reactionLeafRef = activeRoomRef
            ?.child("chatMessages")
            ?.child(messageId)
            ?.child("reactions")
            ?.child(emoji)
            ?.child(safeUid)
        if (wasReacted) {
            reactionLeafRef?.removeValue()
        } else {
            reactionLeafRef?.setValue(true)
        }
    }

    private fun updateQueue(newQueue: List<Track>) {
        val room = _activeRoom.value ?: return
        val normalized = newQueue.map { it.withQueueRowId() }
        _activeRoom.value = room.copy(queue = normalized)
        activeRoomRef?.child("queue")?.setValue(normalized.map { it.toFirebaseMap() })
    }

    private fun attachRoomListener(
        code: String,
        roomRef: DatabaseReference,
        initialMemberIds: Set<String>
    ) {
        activeRoomRef = roomRef
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (!snapshot.exists()) {
                    val uid = currentMemberUid
                    detachRoomListener()
                    _activeRoom.value = null
                    _userActiveRoomCode.value = null
                    currentMemberUid = null
                    scope.launch {
                        runCatching { recentRoomDao.deleteByCode(code) }
                        if (!uid.isNullOrBlank()) {
                            runCatching {
                                firebaseManager.database?.getReference("users")
                                    ?.child(uid)?.child("activeRoomCode")?.removeValue()?.await()
                            }
                        }
                    }
                    return
                }
                runCatching { parseRoomSnapshot(code, snapshot) }
                    .onSuccess { parsed ->
                        val mergedChat = mergeWithLocalSystemEvents(parsed.chatMessages)
                        _activeRoom.value = parsed.copy(chatMessages = mergedChat)
                        persistRecentRoom(parsed)
                    }
            }

            override fun onCancelled(error: DatabaseError) = Unit
        }
        activeRoomListener = listener
        roomRef.addValueEventListener(listener)

        // Real-time Join & Leave ChildEventListener (skips initial snapshot & own uid)
        val initialProfiles = buildMap {
            initialMemberIds.forEach { id -> put(id, "" to "") }
            _activeRoom.value?.members?.forEach { m ->
                if (m.uid.isNotBlank()) {
                    put(m.uid, m.displayName to m.avatarUrl)
                }
            }
        }
        val activityTracker = RoomMemberActivityTracker(
            roomCode = code,
            currentUserUid = currentMemberUid,
            initialMembers = initialProfiles
        )
        val membersRef = roomRef.child("members")
        val childListener = object : ChildEventListener {
            override fun onChildAdded(snapshot: DataSnapshot, previousChildName: String?) {
                val event = activityTracker.onMemberAdded(
                    uid = snapshot.key,
                    displayName = snapshot.child("displayName").safeString(""),
                    avatarUrl = snapshot.child("avatarUrl").safeString("")
                ) ?: return
                dispatchRoomActivityEvent(event)
            }

            override fun onChildChanged(snapshot: DataSnapshot, previousChildName: String?) = Unit

            override fun onChildRemoved(snapshot: DataSnapshot) {
                val event = activityTracker.onMemberRemoved(
                    uid = snapshot.key,
                    displayName = snapshot.child("displayName").safeString(""),
                    avatarUrl = snapshot.child("avatarUrl").safeString("")
                ) ?: return
                dispatchRoomActivityEvent(event)
            }

            override fun onChildMoved(snapshot: DataSnapshot, previousChildName: String?) = Unit
            override fun onCancelled(error: DatabaseError) = Unit
        }
        membersChildRef = membersRef
        membersChildListener = childListener
        membersRef.addChildEventListener(childListener)
    }

    private fun dispatchRoomActivityEvent(event: RoomActivityEvent) {
        _roomActivityEvents.tryEmit(event)

        val actionWord = if (event.type == RoomActivityType.JOINED) "joined" else "left"
        val sysMsg = ChatMessage(
            id = "sys_${actionWord}_${event.uid}_${event.timestampMs}",
            senderUid = "system",
            senderName = "System",
            text = "${event.formattedHandle} $actionWord",
            timestampMs = event.timestampMs,
            isSystemEvent = true
        )
        localSystemMessages.add(sysMsg)
        _activeRoom.value?.let { current ->
            _activeRoom.value = current.copy(
                chatMessages = mergeWithLocalSystemEvents(current.chatMessages)
            )
        }
    }

    private fun mergeWithLocalSystemEvents(remoteMessages: List<ChatMessage>): List<ChatMessage> {
        val sysSnapshot = synchronized(localSystemMessages) { localSystemMessages.toList() }
        val remoteIds = remoteMessages.map { it.id }.toSet()
        val pendingSnapshot = synchronized(pendingLocalMessages) {
            pendingLocalMessages.entries.removeAll { it.key in remoteIds }
            pendingLocalMessages.values.toList()
        }
        if (sysSnapshot.isEmpty() && pendingSnapshot.isEmpty()) return remoteMessages
        return (remoteMessages.filterNot { it.isSystemEvent } + sysSnapshot + pendingSnapshot)
            .distinctBy { it.id }
            .sortedBy { it.timestampMs }
            .takeLast(140)
    }

    private fun detachRoomListener() {
        val ref = activeRoomRef
        val listener = activeRoomListener
        if (ref != null && listener != null) {
            runCatching { ref.removeEventListener(listener) }
        }
        val mRef = membersChildRef
        val mListener = membersChildListener
        if (mRef != null && mListener != null) {
            runCatching { mRef.removeEventListener(mListener) }
        }
        activeRoomRef = null
        activeRoomListener = null
        membersChildRef = null
        membersChildListener = null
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
        val isProtected = snapshot.child("meta").child("isPasswordProtected").safeBoolean(false)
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
            val sharedTrackSnap = c.child("sharedTrack")
            val sharedTrack = if (sharedTrackSnap.exists()) parseTrack(sharedTrackSnap) else null
            val text = c.child("text").safeString()
            val rawMediaType = c.child("mediaType").safeString()
            val normalizedMediaType = com.listen.samebeat.data.model.ChatMediaHelper.normalizeMediaType(
                raw = rawMediaType,
                hasSharedTrack = sharedTrack != null
            )
            val rawMediaUrl = c.child("mediaUrl").safeString().trim()
            val validMediaUrl = if (
                normalizedMediaType == com.listen.samebeat.data.model.ChatMediaType.GIF ||
                normalizedMediaType == com.listen.samebeat.data.model.ChatMediaType.STICKER
            ) {
                rawMediaUrl.takeIf {
                    com.listen.samebeat.data.model.ChatMediaHelper.isValidMediaUrl(normalizedMediaType, it)
                }.orEmpty()
            } else {
                ""
            }
            val validPreviewUrl = c.child("previewUrl").safeString().trim().takeIf {
                com.listen.samebeat.data.model.ChatMediaHelper.isValidPreviewUrl(it)
            }.orEmpty()
            if (text.isBlank() && sharedTrack == null && validMediaUrl.isBlank()) return@mapNotNull null
            val effectiveMediaType = if (
                (normalizedMediaType == com.listen.samebeat.data.model.ChatMediaType.GIF ||
                    normalizedMediaType == com.listen.samebeat.data.model.ChatMediaType.STICKER) &&
                validMediaUrl.isBlank()
            ) {
                com.listen.samebeat.data.model.ChatMediaType.TEXT
            } else {
                normalizedMediaType
            }
            val reactions = mutableMapOf<String, List<String>>()
            c.child("reactions").children.forEach { r ->
                val emoji = r.key ?: return@forEach
                val uids = r.children.mapNotNull { child ->
                    val rawVal = child.value
                    when {
                        rawVal is Boolean && rawVal -> child.key?.takeIf { it.isNotBlank() }
                        rawVal is String && rawVal.isNotBlank() -> rawVal
                        else -> null
                    }
                }.distinct()
                if (uids.isNotEmpty()) reactions[emoji] = uids
            }
            ChatMessage(
                id = c.key ?: c.child("id").safeString(),
                senderUid = c.child("senderUid").safeString(),
                senderName = c.child("senderName").safeString("Listener"),
                senderAvatar = c.child("senderAvatar").safeString(),
                text = text,
                timestampMs = c.child("timestampMs").safeLong(0L),
                reactions = reactions,
                replyToId = c.child("replyToId").safeString(),
                replyToAuthor = c.child("replyToAuthor").safeString(),
                replyToText = c.child("replyToText").safeString(),
                sharedTrack = sharedTrack,
                mediaType = effectiveMediaType,
                mediaUrl = validMediaUrl,
                previewUrl = validPreviewUrl,
                mediaWidth = c.child("mediaWidth").safeInt(0).coerceAtLeast(0),
                mediaHeight = c.child("mediaHeight").safeInt(0).coerceAtLeast(0),
                editedAtMs = c.child("editedAtMs").safeLong(0L)
            )
        }.sortedBy { it.timestampMs }

        val rawTyping = snapshot.child("typing").children.mapNotNull { t ->
            val uid = t.key ?: t.child("uid").safeString()
            if (uid.isBlank()) return@mapNotNull null
            TypingMember(
                uid = uid,
                displayName = t.child("displayName").safeString("Listener"),
                updatedAtMs = t.child("updatedAtMs").safeLong(0L)
            )
        }
        val activeTyping = ChatHelpers.pruneStaleTypingMembers(
            members = rawTyping,
            nowMs = now,
            currentUid = ""
        )

        return RoomState(
            code = code,
            title = title,
            hostUid = hostUid,
            createdAtMs = createdAt,
            isPasswordProtected = isProtected,
            currentTrack = currentTrack,
            isPlaying = isPlaying,
            positionMs = positionMs,
            serverUpdatedAt = serverUpdatedAt,
            repeatMode = repeatMode,
            autoplay = autoplay,
            queue = queue,
            members = members,
            hostSettings = hostSettings,
            chatMessages = chatMessages,
            typingMembers = activeTyping
        )
    }

    private fun parseTrack(snap: DataSnapshot): Track? {
        val id = snap.child("id").safeString()
        val title = snap.child("title").safeString()
        if (id.isBlank() || title.isBlank()) return null
        val rawThumb = snap.child("thumbUrl").safeString()
        return Track(
            id = id,
            title = title,
            artist = snap.child("artist").safeString(),
            thumbUrl = rawThumb.ifBlank { InnerTubeClient.fallbackThumbUrl(id) },
            durationMs = snap.child("durationMs").safeLong(0L).coerceAtLeast(0L),
            addedBy = snap.child("addedBy").safeString(),
            likesCount = snap.child("likesCount").safeInt(0).coerceAtLeast(0),
            queueRowId = snap.child("queueRowId").safeString(),
            artistChannelId = snap.child("artistChannelId").safeString()
        )
    }

    private fun RoomState.toFirebaseMap(
        useServerTimestamp: Boolean,
        metaMap: Map<String, Any>
    ): Map<String, Any?> = mapOf(
        "code" to code,
        "title" to title,
        "hostUid" to hostUid,
        "meta" to metaMap,
        "createdAt" to if (useServerTimestamp) ServerValue.TIMESTAMP else createdAtMs,
        "createdAtMs" to if (useServerTimestamp) ServerValue.TIMESTAMP else createdAtMs,
        "currentTrack" to currentTrack?.toFirebaseMap(),
        "isPlaying" to isPlaying,
        "positionMs" to positionMs,
        "serverUpdatedAt" to if (useServerTimestamp) ServerValue.TIMESTAMP else serverUpdatedAt,
        "repeatMode" to repeatMode.name,
        "autoplay" to autoplay,
        "queue" to queue.map { it.withQueueRowId().toFirebaseMap() },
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
        "likesCount" to likesCount,
        "queueRowId" to queueRowId,
        "artistChannelId" to artistChannelId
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

    private fun ChatMessage.toFirebaseMap(): Map<String, Any> = buildMap {
        put("id", id)
        put("senderUid", senderUid)
        put("senderName", senderName)
        put("senderAvatar", senderAvatar)
        put("text", text)
        put("timestampMs", timestampMs)
        if (reactions.isNotEmpty()) {
            put(
                "reactions",
                reactions.mapValues { (_, uids) -> uids.distinct().associateWith { true } }
            )
        }
        if (editedAtMs > 0L) put("editedAtMs", editedAtMs)
        replyToId.takeIf { it.isNotBlank() }?.let { put("replyToId", it) }
        replyToAuthor.takeIf { it.isNotBlank() }?.let { put("replyToAuthor", it) }
        replyToText.takeIf { it.isNotBlank() }?.let { put("replyToText", it) }
        sharedTrack?.let { put("sharedTrack", it.toFirebaseMap()) }
        putAll(com.listen.samebeat.data.model.ChatMediaHelper.toFirebaseMediaFields(this@toFirebaseMap))
    }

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

    companion object {
        private const val ROOM_CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        private val EMBEDDED_ROOM_CODE_REGEX = Regex("SB-?[A-Z0-9]{5}")

        fun generateRoomCode(): String {
            val suffix = buildString(5) {
                repeat(5) { append(ROOM_CODE_ALPHABET[Random.nextInt(ROOM_CODE_ALPHABET.length)]) }
            }
            return "SB-$suffix"
        }

        fun normalizeRoomCode(raw: String): String {
            val trimmed = raw.trim().uppercase()
            val embeddedMatch = EMBEDDED_ROOM_CODE_REGEX.find(trimmed)?.value
            val candidate = (embeddedMatch ?: trimmed).replace(" ", "")
            if (candidate.startsWith("SB-") && candidate.length == 8 &&
                candidate.substring(3).all { it.isLetterOrDigit() }
            ) {
                return candidate
            }
            val alnum = candidate.filter { it.isLetterOrDigit() }
            return when {
                alnum.length == 7 && alnum.startsWith("SB") -> "SB-${alnum.drop(2)}"
                alnum.length == 5 -> "SB-$alnum"
                else -> candidate
            }
        }
    }
}
