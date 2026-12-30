package com.listen.samebeat.data.remote

import com.google.firebase.database.ChildEventListener
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.ServerValue
import com.google.firebase.database.ValueEventListener
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import com.listen.samebeat.data.local.LocalFieldCipher
import com.listen.samebeat.data.local.RecentRoomDao
import com.listen.samebeat.data.local.RecentRoomEntity
import com.listen.samebeat.data.local.RoomChatMessageDao
import com.listen.samebeat.data.local.RoomChatMessageEntity
import com.listen.samebeat.data.local.RoomMediaCacheManager
import com.listen.samebeat.data.model.ChatHelpers
import com.listen.samebeat.data.model.ChatMediaHelper
import com.listen.samebeat.data.model.ChatMediaType
import com.listen.samebeat.data.model.ChatMessage
import com.listen.samebeat.data.model.ChatPermissions
import com.listen.samebeat.data.model.ChatSendStatus
import com.listen.samebeat.data.model.BlockedRoomMember
import com.listen.samebeat.data.model.ChatValidation
import com.listen.samebeat.data.model.HostSettings
import com.listen.samebeat.data.model.PlaybackControlMode
import com.listen.samebeat.data.model.RoomActivityEvent
import com.listen.samebeat.data.model.RoomActivityType
import com.listen.samebeat.data.model.RepeatMode
import com.listen.samebeat.data.model.RoomMember
import com.listen.samebeat.data.model.RoomModerationPolicy
import com.listen.samebeat.data.model.RoomPermissionPolicy
import com.listen.samebeat.data.model.RoomPlaybackPermissions
import com.listen.samebeat.data.model.RoomPoll
import com.listen.samebeat.data.model.RoomPollOption
import com.listen.samebeat.data.model.RoomPollPolicy
import com.listen.samebeat.data.model.RoomRemovalEvent
import com.listen.samebeat.data.model.RoomRemovalReason
import com.listen.samebeat.data.model.RoomState
import com.listen.samebeat.data.model.Track
import com.listen.samebeat.data.model.TypingMember
import com.listen.samebeat.data.model.UserProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.io.File
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.random.Random

class AlreadyInRoomException(val existingRoomCode: String) :
    IllegalStateException("You are already in room $existingRoomCode. Leave it first before starting another.")

class PasswordRequiredException(val roomCode: String, val roomTitle: String) :
    IllegalStateException("Room $roomCode requires a password.")

class InvalidRoomPasswordException(message: String = "Incorrect room password") :
    IllegalArgumentException(message)

class RoomBlockedException(val roomCode: String) :
    IllegalAccessException("You are blocked from joining this room")

data class LiveRoomPresence(
    val memberCount: Int,
    val isHost: Boolean
)

/**
 * Synchronizes room playback state, queue, members, password metadata, host settings,
 * real-time member join alerts (ChildEventListener), live Recent Rooms presence, and
 * encrypted ephemeral room chat (`chatRelay` delete-on-delivery + local Room DB history).
 */
class RoomSyncRepository(
    private val firebaseManager: FirebaseManager,
    private val recentRoomDao: RecentRoomDao,
    private val roomChatMessageDao: RoomChatMessageDao,
    private val roomMediaCacheManager: RoomMediaCacheManager,
    private val localChatCipher: LocalFieldCipher
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gson = Gson()
    private val reactionsMapType = object : TypeToken<Map<String, List<String>>>() {}.type
    private val orphanCleanupRunning = AtomicBoolean(false)

    private val _activeRoom = MutableStateFlow<RoomState?>(null)
    val activeRoom: StateFlow<RoomState?> = _activeRoom.asStateFlow()

    private val _userActiveRoomCode = MutableStateFlow<String?>(null)
    val userActiveRoomCode: StateFlow<String?> = _userActiveRoomCode.asStateFlow()

    private val _serverTimeOffsetMs = MutableStateFlow(0L)
    val serverTimeOffsetMs: StateFlow<Long> = _serverTimeOffsetMs.asStateFlow()

    private val _roomActivityEvents = MutableSharedFlow<RoomActivityEvent>(extraBufferCapacity = 32)
    val roomActivityEvents: SharedFlow<RoomActivityEvent> = _roomActivityEvents.asSharedFlow()

    private val _roomRemovalEvents = MutableSharedFlow<RoomRemovalEvent>(extraBufferCapacity = 8)
    val roomRemovalEvents: SharedFlow<RoomRemovalEvent> = _roomRemovalEvents.asSharedFlow()

    private val _recentRoomsLivePresence = MutableStateFlow<Map<String, LiveRoomPresence>>(emptyMap())
    val recentRoomsLivePresence: StateFlow<Map<String, LiveRoomPresence>> = _recentRoomsLivePresence.asStateFlow()

    private var activeRoomRef: DatabaseReference? = null
    private var activeRoomListener: ValueEventListener? = null
    private var membersChildRef: DatabaseReference? = null
    private var membersChildListener: ChildEventListener? = null
    private var relayChildRef: DatabaseReference? = null
    private var relayChildListener: ChildEventListener? = null
    private var connectedInfoRef: DatabaseReference? = null
    private var connectedInfoListener: ValueEventListener? = null
    private var chatDbJob: Job? = null
    private var userActiveRoomRef: DatabaseReference? = null
    private var userActiveRoomListener: ValueEventListener? = null
    private var currentMemberUid: String? = null

    @Volatile
    private var lastObservedHostUid: String? = null

    @Volatile
    private var activeRoomSessionKey: ByteArray? = null

    private val recentRoomListeners = Collections.synchronizedMap(
        mutableMapOf<String, Pair<DatabaseReference, ValueEventListener>>()
    )
    private val localSystemMessages = Collections.synchronizedList(mutableListOf<ChatMessage>())
    private val pendingLocalMessages = Collections.synchronizedMap(LinkedHashMap<String, ChatMessage>())
    private val pendingRelayFrames = Collections.synchronizedMap(LinkedHashMap<String, Pair<String, ByteArray>>())
    private val relayItemsMeta = Collections.synchronizedMap(LinkedHashMap<String, ChatRelayPolicy.RelayItemMeta>())
    private val processedRelayIds: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

    @Volatile
    private var latestLocalChatMessages: List<ChatMessage> = emptyList()

    @Volatile
    private var latestLegacyRemoteMessages: List<ChatMessage> = emptyList()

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
                        wipeLocalRoomChatAndMedia(code)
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
                wipeLocalRoomChatAndMedia(code)
                if (_userActiveRoomCode.value == code) {
                    _userActiveRoomCode.value = null
                }
            }
        }
    }

    /**
     * Startup orphan sweep: removes local encrypted chat rows, private `cacheDir/room_media/{code}/`
     * directories, and cached session keys for rooms that no longer exist on Firebase RTDB.
     */
    fun cleanupOrphanedLocalRoomChats() {
        val db = firebaseManager.database ?: return
        if (!orphanCleanupRunning.compareAndSet(false, true)) return
        scope.launch {
            try {
                roomMediaCacheManager.pruneInvalidDirectories()
                val activeCode = _activeRoom.value?.code
                val localCodes = (
                    runCatching { roomChatMessageDao.getDistinctRoomCodes() }.getOrDefault(emptyList()) +
                        roomMediaCacheManager.listCachedRoomCodes()
                    )
                    .map { it.trim().uppercase() }
                    .filter { it.matches(Regex("^SB-[A-Z0-9]{5}$")) && it != activeCode }
                    .toSet()

                for (code in localCodes) {
                    val membersSnap = runCatching {
                        db.getReference("rooms").child(code).child("members").get().await()
                    }.getOrNull() ?: continue
                    if (!membersSnap.exists() || membersSnap.childrenCount == 0L) {
                        wipeLocalRoomChatAndMedia(code)
                        runCatching { recentRoomDao.deleteByCode(code) }
                    }
                }
            } finally {
                orphanCleanupRunning.set(false)
            }
        }
    }

    private suspend fun wipeLocalRoomChatAndMedia(code: String) {
        val cleanCode = code.trim().uppercase()
        if (cleanCode.isBlank()) return
        runCatching { roomChatMessageDao.deleteByRoom(cleanCode) }
        roomMediaCacheManager.wipeRoomMedia(cleanCode)
        localChatCipher.deleteRoomSessionKey(cleanCode)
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
                                wipeLocalRoomChatAndMedia(code)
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
        resetChatMemoryState()

        val code = generateRoomCode()
        val now = System.currentTimeMillis()
        val effectiveName = user.username.ifBlank { user.displayName }.ifBlank { "Listener" }
        val hostMember = RoomMember(
            uid = safeUid,
            displayName = effectiveName,
            avatarUrl = user.avatarUrl,
            isHost = true,
            isRemote = false,
            joinedAt = now,
            username = user.username.trim(),
            isOnline = true,
            lastSeenMs = now
        )

        val cleanPassword = roomPassword?.trim().orEmpty()
        val isProtected = cleanPassword.isNotEmpty()
        val passwordSalt = if (isProtected) RoomSecurityUtils.generateSaltHex() else ""
        val passwordHash = if (isProtected) RoomSecurityUtils.hashRoomPassword(passwordSalt, cleanPassword) else ""
        val sessionKey = RoomCryptoHelper.generateRoomKey()
        val chatKeySalt = RoomCryptoHelper.generateSaltHex()
        val wrappedChatKey = RoomCryptoHelper.wrapRoomKey(sessionKey, code, chatKeySalt, cleanPassword)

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
        activeRoomSessionKey = sessionKey
        localChatCipher.saveRoomSessionKey(code, sessionKey)
        return try {
            if (db != null) {
                val roomRef = db.getReference("rooms").child(code)
                val userRoomRef = db.getReference("users").child(safeUid).child("activeRoomCode")
                val metaMap: Map<String, Any> = if (isProtected) {
                    mapOf(
                        "hostUid" to safeUid,
                        "isPasswordProtected" to true,
                        "passwordSalt" to passwordSalt,
                        "passwordHash" to passwordHash,
                        "chatKeySalt" to chatKeySalt,
                        "wrappedChatKey" to wrappedChatKey
                    )
                } else {
                    mapOf(
                        "hostUid" to safeUid,
                        "isPasswordProtected" to false,
                        "chatKeySalt" to chatKeySalt,
                        "wrappedChatKey" to wrappedChatKey
                    )
                }
                roomRef.setValue(room.toFirebaseMap(useServerTimestamp = true, metaMap = metaMap)).await()
                userRoomRef.setValue(code).await()
                userRoomRef.onDisconnect().removeValue()
                lastObservedHostUid = safeUid
                attachMemberPresence(roomRef, safeUid)
                attachRoomListener(code, roomRef, initialMemberIds = setOf(safeUid))
            }
            _activeRoom.value = room
            _userActiveRoomCode.value = code
            persistRecentRoom(room)
            Result.success(room)
        } catch (e: Exception) {
            currentMemberUid = null
            activeRoomSessionKey = null
            Result.failure(e)
        }
    }

    suspend fun joinRoom(
        rawCode: String,
        user: UserProfile,
        preferRemoteMode: Boolean,
        providedPassword: String? = null,
        outOfBandKeyBase64Url: String? = null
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
        resetChatMemoryState()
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
                wipeLocalRoomChatAndMedia(code)
                if (_userActiveRoomCode.value == code) {
                    runCatching { userRoomRef.removeValue() }
                    _userActiveRoomCode.value = null
                }
                return Result.failure(IllegalStateException("Room $code not found or has already ended."))
            }

            val parsed = parseRoomSnapshot(code, snapshot)
            if (parsed.members.isEmpty() && parsed.hostUid != safeUid) {
                runCatching { roomRef.removeValue().await() }
                wipeLocalRoomChatAndMedia(code)
                currentMemberUid = null
                return Result.failure(IllegalStateException("Room $code is no longer active."))
            }

            if (snapshot.child("blocked").hasChild(safeUid) ||
                !RoomModerationPolicy.canJoinRoom(safeUid, parsed.blockedMembers.map { it.uid }.toSet())
            ) {
                currentMemberUid = null
                return Result.failure(RoomBlockedException(code))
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

            val chatKeySalt = metaSnap.child("chatKeySalt").safeString()
            val wrappedChatKey = metaSnap.child("wrappedChatKey").safeString()
            val resolvedSessionKey = RoomCryptoHelper.decodeOutOfBandKey(outOfBandKeyBase64Url)
                ?: localChatCipher.loadRoomSessionKey(code)
                ?: (if (wrappedChatKey.isNotBlank() && chatKeySalt.isNotBlank()) {
                    RoomCryptoHelper.unwrapRoomKey(
                        wrapped = wrappedChatKey,
                        roomCode = code,
                        saltHex = chatKeySalt,
                        roomPassword = providedPassword.orEmpty()
                    )
                } else null)
                ?: RoomCryptoHelper.deriveLegacyFallbackKey(code, parsed.hostUid)
            activeRoomSessionKey = resolvedSessionKey
            localChatCipher.saveRoomSessionKey(code, resolvedSessionKey)

            val effectiveName = user.username.ifBlank { user.displayName }.ifBlank { "Listener" }
            val nowJoinMs = System.currentTimeMillis()
            val member = RoomMember(
                uid = safeUid,
                displayName = effectiveName,
                avatarUrl = user.avatarUrl,
                isHost = parsed.hostUid == safeUid,
                isRemote = preferRemoteMode || (parsed.hostSettings.guestsJoinRemote && parsed.hostUid != safeUid),
                joinedAt = nowJoinMs,
                username = user.username.trim(),
                isOnline = true,
                lastSeenMs = nowJoinMs
            )
            val existingMemberIds = parsed.members.map { it.uid }.toSet() + safeUid

            roomRef.child("members").child(safeUid).setValue(member.toFirebaseMap()).await()
            runCatching { roomRef.child("removed").child(safeUid).removeValue() }
            userRoomRef.setValue(code).await()
            userRoomRef.onDisconnect().removeValue()
            lastObservedHostUid = parsed.hostUid
            attachMemberPresence(roomRef, safeUid)

            val updated = parsed.copy(members = parsed.members.filterNot { it.uid == safeUid } + member)
            latestLegacyRemoteMessages = parsed.chatMessages
            _activeRoom.value = updated
            _userActiveRoomCode.value = code
            attachRoomListener(code, roomRef, initialMemberIds = existingMemberIds)
            persistRecentRoom(updated)
            Result.success(updated)
        } catch (e: Exception) {
            val isPermissionDenied = e.message?.contains("permission_denied", ignoreCase = true) == true ||
                e.message?.contains("permission denied", ignoreCase = true) == true
            val isBlocked = isPermissionDenied && runCatching {
                roomRef.child("blocked").child(safeUid).get().await().exists()
            }.getOrDefault(false)
            currentMemberUid = null
            activeRoomSessionKey = null
            if (isBlocked) {
                Result.failure(RoomBlockedException(code))
            } else {
                Result.failure(e)
            }
        }
    }

    suspend fun leaveRoom(explicitUid: String? = null) {
        val code = _activeRoom.value?.code ?: _userActiveRoomCode.value
        val uid = sanitizeKey(explicitUid ?: currentMemberUid.orEmpty())
        val refToClean = activeRoomRef
        detachRoomListener()
        resetChatMemoryState()

        _activeRoom.value = null
        _userActiveRoomCode.value = null
        currentMemberUid = null
        activeRoomSessionKey = null

        val db = firebaseManager.database
        if (db == null) {
            if (!code.isNullOrBlank()) {
                runCatching { recentRoomDao.deleteByCode(code) }
                wipeLocalRoomChatAndMedia(code)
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
                    runCatching { memberRef.child("isOnline").onDisconnect().cancel().await() }
                    runCatching { memberRef.child("lastSeenMs").onDisconnect().cancel().await() }
                    runCatching { memberRef.onDisconnect().cancel().await() }
                    memberRef.removeValue().await()
                }
                val remainingSnap = roomRef.child("members").get().await()
                val anyOnlineRemaining = remainingSnap.children.any { m ->
                    m.child("isOnline").safeBoolean(true)
                }
                if (!remainingSnap.exists() || remainingSnap.childrenCount == 0L || !anyOnlineRemaining) {
                    runCatching { roomRef.child("chatRelay").removeValue().await() }
                    runCatching { roomRef.child("polls").removeValue().await() }
                    roomRef.removeValue().await()
                    recentRoomDao.deleteByCode(code)
                    wipeLocalRoomChatAndMedia(code)
                    detachSingleRecentRoomListener(code)
                }
            }
        }
    }

    /**
     * Permanently deletes a room from local Room DB, private media cache, AND Firebase Realtime Database
     * (including any remaining `/rooms/{code}/chatRelay` nodes), clearing `/users/{uid}/activeRoomCode`.
     */
    suspend fun permanentlyDeleteRoom(code: String, explicitUid: String? = null) {
        val cleanCode = code.trim().uppercase()
        if (cleanCode.isBlank()) return
        val uid = sanitizeKey(explicitUid ?: currentMemberUid.orEmpty())

        detachSingleRecentRoomListener(cleanCode)
        runCatching { recentRoomDao.deleteByCode(cleanCode) }
        wipeLocalRoomChatAndMedia(cleanCode)

        if (_activeRoom.value?.code == cleanCode) {
            detachRoomListener()
            resetChatMemoryState()
            _activeRoom.value = null
            currentMemberUid = null
            activeRoomSessionKey = null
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
            runCatching { roomRef.child("chatRelay").removeValue().await() }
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

    suspend fun kickMember(targetUid: String, requesterUid: String): Result<String> {
        val room = _activeRoom.value ?: return Result.failure(IllegalStateException("Not in an active room."))
        val safeRequester = sanitizeKey(requesterUid)
        val safeTarget = sanitizeKey(targetUid)
        val memberUids = room.members.map { it.uid }.toSet()
        if (!RoomModerationPolicy.canKick(room.hostUid, safeRequester, safeTarget, memberUids)) {
            return Result.failure(IllegalAccessException("Only the host can remove members."))
        }
        val targetMember = room.members.firstOrNull { it.uid == safeTarget }
        val targetLabel = targetMember?.username?.ifBlank { targetMember.displayName }
            ?.takeIf { it.isNotBlank() } ?: "member"
        val updatedMembers = room.members.filterNot { it.uid == safeTarget }
        val updatedAllowed = room.playbackPermissions.allowedUids - safeTarget
        _activeRoom.value = room.copy(
            members = updatedMembers,
            playbackPermissions = room.playbackPermissions.copy(allowedUids = updatedAllowed)
        )
        val ref = activeRoomRef
        if (ref != null) {
            val updates = mutableMapOf<String, Any?>(
                "removed/$safeTarget" to mapOf(
                    "reason" to RoomRemovalReason.KICKED.name,
                    "timestampMs" to ServerValue.TIMESTAMP
                ),
                "members/$safeTarget" to null
            )
            if (safeTarget in room.playbackPermissions.allowedUids) {
                updates["playbackPermissions/allowedUids/$safeTarget"] = null
            }
            val writeResult = runCatching { ref.updateChildren(updates).await() }
            if (writeResult.isFailure) {
                _activeRoom.value = room
                return Result.failure(writeResult.exceptionOrNull() ?: IllegalStateException("Couldn't remove member."))
            }
        }
        return Result.success(targetLabel)
    }

    suspend fun blockMember(targetUid: String, requesterUid: String): Result<String> {
        val room = _activeRoom.value ?: return Result.failure(IllegalStateException("Not in an active room."))
        val safeRequester = sanitizeKey(requesterUid)
        val safeTarget = sanitizeKey(targetUid)
        if (!RoomModerationPolicy.canBlock(room.hostUid, safeRequester, safeTarget)) {
            return Result.failure(IllegalAccessException("Only the host can block members."))
        }
        val nowMs = System.currentTimeMillis()
        val targetMember = room.members.firstOrNull { it.uid == safeTarget }
        val targetName = targetMember?.displayName?.ifBlank { "Listener" } ?: "Listener"
        val targetUsername = targetMember?.username.orEmpty()
        val targetAvatar = targetMember?.avatarUrl.orEmpty()
        val blockedEntry = BlockedRoomMember(
            uid = safeTarget,
            displayName = targetName,
            username = targetUsername,
            avatarUrl = targetAvatar,
            blockedAtMs = nowMs
        )
        val updatedMembers = room.members.filterNot { it.uid == safeTarget }
        val updatedBlocked = (room.blockedMembers.filterNot { it.uid == safeTarget } + blockedEntry)
            .sortedByDescending { it.blockedAtMs }
        val updatedAllowed = room.playbackPermissions.allowedUids - safeTarget
        _activeRoom.value = room.copy(
            members = updatedMembers,
            blockedMembers = updatedBlocked,
            playbackPermissions = room.playbackPermissions.copy(allowedUids = updatedAllowed)
        )
        val ref = activeRoomRef
        if (ref != null) {
            val blockedMap = mapOf(
                "uid" to safeTarget,
                "displayName" to targetName,
                "username" to targetUsername,
                "avatarUrl" to targetAvatar,
                "blockedAtMs" to ServerValue.TIMESTAMP
            )
            val updates = mutableMapOf<String, Any?>(
                "blocked/$safeTarget" to blockedMap,
                "removed/$safeTarget" to mapOf(
                    "reason" to RoomRemovalReason.BLOCKED.name,
                    "timestampMs" to ServerValue.TIMESTAMP
                ),
                "members/$safeTarget" to null
            )
            if (safeTarget in room.playbackPermissions.allowedUids) {
                updates["playbackPermissions/allowedUids/$safeTarget"] = null
            }
            val writeResult = runCatching { ref.updateChildren(updates).await() }
            if (writeResult.isFailure) {
                _activeRoom.value = room
                return Result.failure(writeResult.exceptionOrNull() ?: IllegalStateException("Couldn't block member."))
            }
        }
        return Result.success(targetUsername.ifBlank { targetName })
    }

    suspend fun unblockMember(targetUid: String, requesterUid: String): Result<String> {
        val room = _activeRoom.value ?: return Result.failure(IllegalStateException("Not in an active room."))
        val safeRequester = sanitizeKey(requesterUid)
        val safeTarget = sanitizeKey(targetUid)
        val blockedUids = room.blockedMembers.map { it.uid }.toSet()
        if (!RoomModerationPolicy.canUnblock(room.hostUid, safeRequester, safeTarget, blockedUids)) {
            return Result.failure(IllegalAccessException("Only the host can unblock members."))
        }
        val target = room.blockedMembers.firstOrNull { it.uid == safeTarget }
        val targetLabel = target?.username?.ifBlank { target.displayName }?.takeIf { it.isNotBlank() } ?: "user"
        _activeRoom.value = room.copy(blockedMembers = room.blockedMembers.filterNot { it.uid == safeTarget })
        val ref = activeRoomRef
        if (ref != null) {
            val updates = mapOf<String, Any?>(
                "blocked/$safeTarget" to null,
                "removed/$safeTarget" to null
            )
            val writeResult = runCatching { ref.updateChildren(updates).await() }
            if (writeResult.isFailure) {
                _activeRoom.value = room
                return Result.failure(writeResult.exceptionOrNull() ?: IllegalStateException("Couldn't unblock user."))
            }
        }
        return Result.success(targetLabel)
    }

    suspend fun transferHost(targetUid: String, requesterUid: String): Result<String> {
        val room = _activeRoom.value ?: return Result.failure(IllegalStateException("Not in an active room."))
        val safeRequester = sanitizeKey(requesterUid)
        val safeTarget = sanitizeKey(targetUid)
        val memberUids = room.members.map { it.uid }.toSet()
        if (!RoomModerationPolicy.canTransferHost(room.hostUid, safeRequester, safeTarget, memberUids)) {
            return Result.failure(IllegalAccessException("Only the current host can transfer host."))
        }
        val targetMember = room.members.firstOrNull { it.uid == safeTarget }
        val targetLabel = targetMember?.username?.ifBlank { targetMember.displayName }
            ?.takeIf { it.isNotBlank() } ?: "member"
        val updatedPermissions = RoomPermissionPolicy.onHostTransferred(
            permissions = room.playbackPermissions,
            previousHostUid = safeRequester,
            newHostUid = safeTarget
        )
        val updatedMembers = room.members.map { m ->
            when (m.uid) {
                safeTarget -> m.copy(isHost = true)
                safeRequester -> m.copy(isHost = false)
                else -> m
            }
        }
        val prevHost = lastObservedHostUid
        lastObservedHostUid = safeTarget
        _activeRoom.value = room.copy(
            hostUid = safeTarget,
            members = updatedMembers,
            playbackPermissions = updatedPermissions
        )
        val ref = activeRoomRef
        if (ref != null) {
            val updates = mutableMapOf<String, Any?>(
                "meta/hostUid" to safeTarget,
                "hostUid" to safeTarget,
                "members/$safeRequester/isHost" to false,
                "members/$safeTarget/isHost" to true
            )
            if (safeTarget in room.playbackPermissions.allowedUids) {
                updates["playbackPermissions/allowedUids/$safeTarget"] = null
            }
            val writeResult = runCatching { ref.updateChildren(updates).await() }
            if (writeResult.isFailure) {
                lastObservedHostUid = prevHost
                _activeRoom.value = room
                return Result.failure(writeResult.exceptionOrNull() ?: IllegalStateException("Couldn't transfer host."))
            }
        }
        appendHostTransferredNotice(targetLabel)
        return Result.success(targetLabel)
    }

    suspend fun updatePlaybackControlMode(mode: PlaybackControlMode, requesterUid: String): Result<Unit> {
        val room = _activeRoom.value ?: return Result.failure(IllegalStateException("Not in an active room."))
        if (sanitizeKey(requesterUid) != room.hostUid) {
            return Result.failure(IllegalAccessException("Only the host can change playback permissions."))
        }
        _activeRoom.value = room.copy(playbackPermissions = room.playbackPermissions.copy(mode = mode))
        val ref = activeRoomRef
        if (ref != null) {
            val writeResult = runCatching { ref.child("playbackPermissions").child("mode").setValue(mode.name).await() }
            if (writeResult.isFailure) {
                _activeRoom.value = room
                return Result.failure(writeResult.exceptionOrNull() ?: IllegalStateException("Couldn't update permissions."))
            }
        }
        return Result.success(Unit)
    }

    suspend fun setMemberPlaybackAllowed(
        targetUid: String,
        allow: Boolean,
        requesterUid: String
    ): Result<Unit> {
        val room = _activeRoom.value ?: return Result.failure(IllegalStateException("Not in an active room."))
        val safeRequester = sanitizeKey(requesterUid)
        val safeTarget = sanitizeKey(targetUid)
        if (safeRequester != room.hostUid) {
            return Result.failure(IllegalAccessException("Only the host can change playback permissions."))
        }
        val nextPerms = RoomPermissionPolicy.toggleMemberPermission(
            permissions = room.playbackPermissions,
            targetUid = safeTarget,
            hostUid = room.hostUid,
            allow = allow
        )
        _activeRoom.value = room.copy(playbackPermissions = nextPerms)
        val ref = activeRoomRef
        if (ref != null) {
            val updates = mapOf<String, Any?>(
                "playbackPermissions/mode" to nextPerms.mode.name,
                "playbackPermissions/allowedUids/$safeTarget" to if (allow) true else null
            )
            val writeResult = runCatching { ref.updateChildren(updates).await() }
            if (writeResult.isFailure) {
                _activeRoom.value = room
                return Result.failure(writeResult.exceptionOrNull() ?: IllegalStateException("Couldn't update member permissions."))
            }
        }
        return Result.success(Unit)
    }

    suspend fun createPoll(
        question: String,
        rawOptions: List<String>,
        creator: UserProfile
    ): Result<RoomPoll> {
        val room = _activeRoom.value ?: return Result.failure(IllegalStateException("Not in an active room."))
        val safeUid = sanitizeKey(creator.uid)
        if (safeUid != room.hostUid) {
            return Result.failure(IllegalAccessException("Only the host can create polls."))
        }
        val validated = when (val res = RoomPollPolicy.validateCreate(question, rawOptions)) {
            is RoomPollPolicy.ValidationResult.Invalid -> return Result.failure(IllegalArgumentException(res.reason))
            is RoomPollPolicy.ValidationResult.Valid -> res
        }
        val nowMs = System.currentTimeMillis()
        val pollId = "poll_${nowMs}_${Random.nextInt(100, 999)}"
        val options = validated.options.mapIndexed { idx, text ->
            RoomPollOption(id = "opt_$idx", text = text)
        }
        val creatorName = creator.username.ifBlank { creator.displayName }.ifBlank { "Host" }
        val poll = RoomPoll(
            id = pollId,
            question = validated.question,
            options = options,
            createdByUid = safeUid,
            createdByName = creatorName,
            createdAtMs = nowMs,
            isClosed = false,
            closedAtMs = 0L
        )
        val updatedPolls = (listOf(poll) + room.polls)
            .sortedWith(compareBy<RoomPoll> { it.isClosed }.thenByDescending { it.createdAtMs })
            .take(RoomPollPolicy.MAX_STORED_POLLS)
        _activeRoom.value = room.copy(polls = updatedPolls)
        val ref = activeRoomRef
        if (ref != null) {
            val pollMap = mapOf<String, Any>(
                "id" to poll.id,
                "question" to poll.question,
                "options" to poll.options.associate { it.id to it.text },
                "createdByUid" to poll.createdByUid,
                "createdByName" to poll.createdByName,
                "createdAtMs" to ServerValue.TIMESTAMP,
                "isClosed" to false
            )
            val updates = mutableMapOf<String, Any?>(
                "polls/$pollId" to pollMap
            )
            val keepIds = updatedPolls.map { it.id }.toSet()
            room.polls.filter { it.id !in keepIds }.forEach { old ->
                updates["polls/${old.id}"] = null
            }
            val writeResult = runCatching { ref.updateChildren(updates).await() }
            if (writeResult.isFailure) {
                _activeRoom.value = room
                return Result.failure(writeResult.exceptionOrNull() ?: IllegalStateException("Couldn't create poll."))
            }
        }
        return Result.success(poll)
    }

    suspend fun voteInPoll(pollId: String, optionId: String, voterUid: String): Result<Unit> {
        val room = _activeRoom.value ?: return Result.failure(IllegalStateException("Not in an active room."))
        val safeUid = sanitizeKey(voterUid)
        val target = room.polls.firstOrNull { it.id == pollId }
            ?: return Result.failure(IllegalStateException("Poll no longer exists."))
        val updatedPoll = RoomPollPolicy.castVote(target, safeUid, optionId)
            ?: return Result.failure(IllegalStateException(if (target.isClosed) "This poll is closed." else "Couldn't submit vote."))
        _activeRoom.value = room.copy(
            polls = room.polls.map { if (it.id == pollId) updatedPoll else it }
        )
        val ref = activeRoomRef
        if (ref != null) {
            val writeResult = runCatching {
                ref.child("polls").child(pollId).child("votes").child(safeUid).setValue(optionId).await()
            }
            if (writeResult.isFailure) {
                _activeRoom.value = room
                return Result.failure(writeResult.exceptionOrNull() ?: IllegalStateException("Couldn't save vote."))
            }
        }
        return Result.success(Unit)
    }

    suspend fun closePoll(pollId: String, requesterUid: String): Result<Unit> {
        val room = _activeRoom.value ?: return Result.failure(IllegalStateException("Not in an active room."))
        val safeUid = sanitizeKey(requesterUid)
        val target = room.polls.firstOrNull { it.id == pollId }
            ?: return Result.failure(IllegalStateException("Poll no longer exists."))
        val closed = RoomPollPolicy.closePoll(target, safeUid, room.hostUid, System.currentTimeMillis())
            ?: return Result.failure(IllegalAccessException("Only the host can close an open poll."))
        _activeRoom.value = room.copy(
            polls = room.polls.map { if (it.id == pollId) closed else it }
                .sortedWith(compareBy<RoomPoll> { it.isClosed }.thenByDescending { it.createdAtMs })
        )
        val ref = activeRoomRef
        if (ref != null) {
            val writeResult = runCatching {
                ref.child("polls").child(pollId).updateChildren(
                    mapOf(
                        "isClosed" to true,
                        "closedAtMs" to ServerValue.TIMESTAMP
                    )
                ).await()
            }
            if (writeResult.isFailure) {
                _activeRoom.value = room
                return Result.failure(writeResult.exceptionOrNull() ?: IllegalStateException("Couldn't close poll."))
            }
        }
        return Result.success(Unit)
    }

    suspend fun deletePoll(pollId: String, requesterUid: String): Result<Unit> {
        val room = _activeRoom.value ?: return Result.failure(IllegalStateException("Not in an active room."))
        if (sanitizeKey(requesterUid) != room.hostUid) {
            return Result.failure(IllegalAccessException("Only the host can delete polls."))
        }
        _activeRoom.value = room.copy(polls = room.polls.filterNot { it.id == pollId })
        val ref = activeRoomRef
        if (ref != null) {
            val writeResult = runCatching { ref.child("polls").child(pollId).removeValue().await() }
            if (writeResult.isFailure) {
                _activeRoom.value = room
                return Result.failure(writeResult.exceptionOrNull() ?: IllegalStateException("Couldn't delete poll."))
            }
        }
        return Result.success(Unit)
    }

    fun sendChatMessage(
        text: String,
        user: UserProfile,
        replyTo: ChatMessage? = null,
        sharedTrack: Track? = null,
        mediaType: String = ChatMediaType.TEXT,
        mediaUrl: String = "",
        previewUrl: String = "",
        mediaWidth: Int = 0,
        mediaHeight: Int = 0,
        onError: ((String) -> Unit)? = null
    ): Boolean {
        val normalizedMediaType = ChatMediaHelper.normalizeMediaType(
            raw = mediaType,
            hasSharedTrack = sharedTrack != null
        )
        val hasMedia = (normalizedMediaType == ChatMediaType.GIF ||
            normalizedMediaType == ChatMediaType.STICKER) &&
            ChatMediaHelper.isValidMediaUrl(normalizedMediaType, mediaUrl)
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
                    hasMedia -> ChatMediaHelper.fallbackTextFor(normalizedMediaType)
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
                ChatMediaHelper.replyPreviewFor(target)
            }.orEmpty(),
            sharedTrack = sharedTrack,
            mediaType = if (hasMedia) normalizedMediaType else if (sharedTrack != null) ChatMediaType.TRACK else ChatMediaType.TEXT,
            mediaUrl = if (hasMedia) mediaUrl.trim() else "",
            previewUrl = if (hasMedia && ChatMediaHelper.isValidPreviewUrl(previewUrl)) previewUrl.trim() else "",
            mediaWidth = if (hasMedia) mediaWidth.coerceAtLeast(0) else 0,
            mediaHeight = if (hasMedia) mediaHeight.coerceAtLeast(0) else 0,
            sendStatus = initialStatus,
            sendError = if (initialStatus == ChatSendStatus.FAILED) "Not connected to room" else ""
        )
        val frameJson = gson.toJson(buildMsgMetaMap(message))
        val emptyBytes = ByteArray(0)
        return dispatchNewChatMessage(
            room = room,
            message = message,
            frameJson = frameJson,
            binaryPayload = emptyBytes,
            ref = ref,
            hasRemote = hasRemote,
            onError = onError
        )
    }

    fun sendChatImage(
        webpBytes: ByteArray,
        width: Int,
        height: Int,
        user: UserProfile,
        replyTo: ChatMessage? = null,
        onError: ((String) -> Unit)? = null
    ): Boolean {
        val room = _activeRoom.value ?: return false
        if (webpBytes.isEmpty()) {
            onError?.invoke("Image is empty.")
            return false
        }
        val safeUid = sanitizeKey(user.uid)
        val effectiveName = user.username.ifBlank { user.displayName }.ifBlank { "Listener" }
        val msgId = "img_${System.currentTimeMillis()}_${Random.nextInt(1000, 9999)}"
        val savedFile = runCatching {
            roomMediaCacheManager.saveWebp(room.code, msgId, webpBytes)
        }.getOrElse {
            onError?.invoke("Couldn't save image to app cache.")
            return false
        }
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
            text = ChatMediaHelper.fallbackTextFor(ChatMediaType.IMAGE),
            timestampMs = System.currentTimeMillis(),
            replyToId = replyTo?.id.orEmpty(),
            replyToAuthor = replyTo?.senderName.orEmpty(),
            replyToText = replyTo?.let { ChatMediaHelper.replyPreviewFor(it) }.orEmpty(),
            mediaType = ChatMediaType.IMAGE,
            localMediaPath = savedFile.absolutePath,
            mediaWidth = width.coerceAtLeast(1),
            mediaHeight = height.coerceAtLeast(1),
            sendStatus = initialStatus,
            sendError = if (initialStatus == ChatSendStatus.FAILED) "Not connected to room" else ""
        )
        val frameJson = gson.toJson(buildMsgMetaMap(message))
        return dispatchNewChatMessage(
            room = room,
            message = message,
            frameJson = frameJson,
            binaryPayload = webpBytes,
            ref = ref,
            hasRemote = hasRemote,
            onError = onError
        )
    }

    private fun dispatchNewChatMessage(
        room: RoomState,
        message: ChatMessage,
        frameJson: String,
        binaryPayload: ByteArray,
        ref: DatabaseReference?,
        hasRemote: Boolean,
        onError: ((String) -> Unit)?
    ): Boolean {
        val msgId = message.id
        if (message.sendStatus != ChatSendStatus.SENT) {
            pendingLocalMessages[msgId] = message
            pendingRelayFrames[msgId] = frameJson to binaryPayload
        }
        val updatedMessages = (room.chatMessages + message).takeLast(200)
        _activeRoom.value = room.copy(chatMessages = updatedMessages)
        scope.launch {
            runCatching {
                roomChatMessageDao.upsert(message.toEncryptedEntity(room.code))
                roomChatMessageDao.trimRoomToLimit(room.code, 200)
            }
        }
        if (message.sendStatus == ChatSendStatus.FAILED) {
            onError?.invoke("Message failed to send. Tap retry.")
            return false
        }
        if (hasRemote && ref != null) {
            pushEncryptedRelayNode(
                roomCode = room.code,
                roomRef = ref,
                relayId = msgId,
                op = RELAY_OP_MSG,
                senderUid = message.senderUid,
                targetMsgId = msgId,
                frameJson = frameJson,
                binaryPayload = binaryPayload,
                createdAtMs = message.timestampMs,
                onSuccess = {
                    pendingLocalMessages.remove(msgId)
                    pendingRelayFrames.remove(msgId)
                    val sentMsg = message.copy(sendStatus = ChatSendStatus.SENT, sendError = "")
                    updateLocalMessage(msgId) { sentMsg }
                    scope.launch {
                        runCatching { roomChatMessageDao.upsert(sentMsg.toEncryptedEntity(room.code)) }
                    }
                },
                onFailure = { reason ->
                    val failed = message.copy(sendStatus = ChatSendStatus.FAILED, sendError = reason)
                    pendingLocalMessages[msgId] = failed
                    updateLocalMessage(msgId) { failed }
                    scope.launch {
                        runCatching { roomChatMessageDao.upsert(failed.toEncryptedEntity(room.code)) }
                    }
                    onError?.invoke(reason.ifBlank { "Message failed to send. Tap retry." })
                }
            )
        }
        return true
    }

    fun retryChatMessage(messageId: String, onError: ((String) -> Unit)? = null) {
        val room = _activeRoom.value ?: return
        val pending = pendingLocalMessages[messageId]
            ?: room.chatMessages.firstOrNull { it.id == messageId && it.sendStatus == ChatSendStatus.FAILED }
            ?: return
        val ref = activeRoomRef
        if (ref == null) {
            val failed = pending.copy(sendStatus = ChatSendStatus.FAILED, sendError = "Not connected to room")
            pendingLocalMessages[messageId] = failed
            updateLocalMessage(messageId) { failed }
            onError?.invoke("Not connected to room. Try again.")
            return
        }
        val framePair = pendingRelayFrames[messageId] ?: run {
            val binary = if (pending.isImage && pending.localMediaPath.isNotBlank()) {
                runCatching { File(pending.localMediaPath).takeIf { it.exists() }?.readBytes() }
                    .getOrNull() ?: ByteArray(0)
            } else {
                ByteArray(0)
            }
            if (pending.isImage && binary.isEmpty()) {
                onError?.invoke("Cached image file is no longer available.")
                return
            }
            gson.toJson(buildMsgMetaMap(pending)) to binary
        }

        val sending = pending.copy(sendStatus = ChatSendStatus.SENDING, sendError = "")
        pendingLocalMessages[messageId] = sending
        pendingRelayFrames[messageId] = framePair
        updateLocalMessage(messageId) { sending }
        scope.launch {
            runCatching { roomChatMessageDao.upsert(sending.toEncryptedEntity(room.code)) }
        }
        pushEncryptedRelayNode(
            roomCode = room.code,
            roomRef = ref,
            relayId = messageId,
            op = RELAY_OP_MSG,
            senderUid = sending.senderUid,
            targetMsgId = messageId,
            frameJson = framePair.first,
            binaryPayload = framePair.second,
            createdAtMs = sending.timestampMs,
            onSuccess = {
                pendingLocalMessages.remove(messageId)
                pendingRelayFrames.remove(messageId)
                val sentMsg = sending.copy(sendStatus = ChatSendStatus.SENT, sendError = "")
                updateLocalMessage(messageId) { sentMsg }
                scope.launch {
                    runCatching { roomChatMessageDao.upsert(sentMsg.toEncryptedEntity(room.code)) }
                }
            },
            onFailure = { reason ->
                val failed = sending.copy(sendStatus = ChatSendStatus.FAILED, sendError = reason)
                pendingLocalMessages[messageId] = failed
                updateLocalMessage(messageId) { failed }
                scope.launch {
                    runCatching { roomChatMessageDao.upsert(failed.toEncryptedEntity(room.code)) }
                }
                onError?.invoke("Message still failed to send.")
            }
        )
    }

    fun dismissFailedChatMessage(messageId: String) {
        val target = pendingLocalMessages.remove(messageId)
            ?: _activeRoom.value?.chatMessages?.firstOrNull { it.id == messageId }
        pendingRelayFrames.remove(messageId)
        val room = _activeRoom.value
        if (room != null) {
            _activeRoom.value = room.copy(chatMessages = room.chatMessages.filterNot { it.id == messageId })
        }
        scope.launch {
            target?.localMediaPath?.takeIf { it.isNotBlank() }?.let {
                roomMediaCacheManager.deleteMessageMedia(it)
            }
            runCatching { roomChatMessageDao.deleteById(messageId) }
        }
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
        val updatedMsg = target.copy(text = cleanText, editedAtMs = editedAt)
        updateLocalMessage(messageId) { updatedMsg }
        scope.launch {
            runCatching { roomChatMessageDao.upsert(updatedMsg.toEncryptedEntity(room.code)) }
        }
        val ref = activeRoomRef
        if (ref != null) {
            val relayId = "edit_${messageId}_${editedAt}_${Random.nextInt(100, 999)}"
            val payloadJson = gson.toJson(mapOf("text" to cleanText, "editedAtMs" to editedAt))
            pushEncryptedRelayNode(
                roomCode = room.code,
                roomRef = ref,
                relayId = relayId,
                op = RELAY_OP_EDIT,
                senderUid = safeUid,
                targetMsgId = messageId,
                frameJson = payloadJson,
                binaryPayload = ByteArray(0),
                createdAtMs = editedAt,
                onSuccess = {},
                onFailure = {
                    updateLocalMessage(messageId) { target }
                    scope.launch {
                        runCatching { roomChatMessageDao.upsert(target.toEncryptedEntity(room.code)) }
                    }
                    onError?.invoke("Couldn't save edit.")
                }
            )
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
        scope.launch {
            target.localMediaPath.takeIf { it.isNotBlank() }?.let {
                roomMediaCacheManager.deleteMessageMedia(it)
            }
            runCatching { roomChatMessageDao.deleteById(messageId) }
        }
        val ref = activeRoomRef
        if (ref != null) {
            val now = System.currentTimeMillis()
            val relayId = "del_${messageId}_${now}_${Random.nextInt(100, 999)}"
            val payloadJson = gson.toJson(mapOf("targetMsgId" to messageId))
            pushEncryptedRelayNode(
                roomCode = room.code,
                roomRef = ref,
                relayId = relayId,
                op = RELAY_OP_DELETE,
                senderUid = safeUid,
                targetMsgId = messageId,
                frameJson = payloadJson,
                binaryPayload = ByteArray(0),
                createdAtMs = now,
                onSuccess = {},
                onFailure = {
                    scope.launch {
                        runCatching { roomChatMessageDao.upsert(target.toEncryptedEntity(room.code)) }
                    }
                    onError?.invoke("Couldn't delete message.")
                }
            )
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
        val updatedMsg = target.copy(reactions = ChatHelpers.toggleReaction(target.reactions, emoji, safeUid))
        val updatedMessages = room.chatMessages.map { msg ->
            if (msg.id != messageId) msg else updatedMsg
        }
        _activeRoom.value = room.copy(chatMessages = updatedMessages)
        scope.launch {
            runCatching { roomChatMessageDao.upsert(updatedMsg.toEncryptedEntity(room.code)) }
        }
        val ref = activeRoomRef ?: return
        val now = System.currentTimeMillis()
        val relayId = "react_${messageId}_${now}_${Random.nextInt(100, 999)}"
        val payloadJson = gson.toJson(mapOf("emoji" to emoji, "added" to !wasReacted))
        pushEncryptedRelayNode(
            roomCode = room.code,
            roomRef = ref,
            relayId = relayId,
            op = RELAY_OP_REACT,
            senderUid = safeUid,
            targetMsgId = messageId,
            frameJson = payloadJson,
            binaryPayload = ByteArray(0),
            createdAtMs = now,
            onSuccess = {},
            onFailure = {}
        )
    }

    private fun pushEncryptedRelayNode(
        roomCode: String,
        roomRef: DatabaseReference,
        relayId: String,
        op: String,
        senderUid: String,
        targetMsgId: String,
        frameJson: String,
        binaryPayload: ByteArray,
        createdAtMs: Long,
        onSuccess: () -> Unit,
        onFailure: (String) -> Unit
    ) {
        val key = activeRoomSessionKey ?: run {
            onFailure("Room encryption key unavailable.")
            return
        }
        scope.launch {
            val env = runCatching {
                val frame = RoomCryptoHelper.packFrame(frameJson, binaryPayload)
                RoomCryptoHelper.encrypt(frame, key, aad = roomCode.trim().uppercase())
            }.getOrElse {
                onFailure("Failed to encrypt message.")
                return@launch
            }
            if (env.ciphertextBase64.length > ChatRelayPolicy.MAX_CIPHERTEXT_B64_CHARS) {
                onFailure("Encrypted payload exceeds relay size limit.")
                return@launch
            }
            val payload = buildMap<String, Any> {
                put("id", relayId)
                put("op", op)
                put("senderUid", senderUid)
                if (targetMsgId.isNotBlank()) put("targetMsgId", targetMsgId)
                put("iv", env.ivBase64)
                put("ct", env.ciphertextBase64)
                put("createdAtMs", createdAtMs)
                put("acks", mapOf(senderUid to true))
            }
            processedRelayIds.add(relayId)
            relayItemsMeta[relayId] = ChatRelayPolicy.RelayItemMeta(
                id = relayId,
                createdAtMs = createdAtMs,
                ackedUids = setOf(senderUid)
            )
            roomRef.child("chatRelay").child(relayId).setValue(payload)
                .addOnSuccessListener {
                    onSuccess()
                    val activeUids = _activeRoom.value?.members?.map { it.uid }?.toSet().orEmpty() + senderUid
                    pruneChatRelayNodes(roomRef, activeUids)
                }
                .addOnFailureListener { err ->
                    processedRelayIds.remove(relayId)
                    relayItemsMeta.remove(relayId)
                    val reason = err.localizedMessage?.takeIf { it.isNotBlank() } ?: "Couldn't send message"
                    onFailure(reason)
                }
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
        // Observe decrypted local Room DB chat history for this room
        chatDbJob?.cancel()
        chatDbJob = scope.launch {
            roomChatMessageDao.observeByRoom(code.trim().uppercase()).collect { entities ->
                val decrypted = entities.map { it.toDecryptedMessage() }
                latestLocalChatMessages = decrypted
                _activeRoom.value?.let { current ->
                    if (current.code.equals(code, ignoreCase = true)) {
                        _activeRoom.value = current.copy(
                            chatMessages = mergeAllChatMessages()
                        )
                    }
                }
            }
        }

        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (!snapshot.exists()) {
                    val uid = currentMemberUid
                    detachRoomListener()
                    resetChatMemoryState()
                    _activeRoom.value = null
                    _userActiveRoomCode.value = null
                    currentMemberUid = null
                    activeRoomSessionKey = null
                    scope.launch {
                        runCatching { recentRoomDao.deleteByCode(code) }
                        wipeLocalRoomChatAndMedia(code)
                        if (!uid.isNullOrBlank()) {
                            runCatching {
                                firebaseManager.database?.getReference("users")
                                    ?.child(uid)?.child("activeRoomCode")?.removeValue()?.await()
                            }
                        }
                    }
                    return
                }
                val myUid = currentMemberUid
                if (!myUid.isNullOrBlank()) {
                    if (snapshot.child("blocked").hasChild(myUid)) {
                        handleForcedRemovalLocalCleanup(code, roomRef, myUid, RoomRemovalReason.BLOCKED)
                        return
                    }
                    if (!snapshot.child("members").hasChild(myUid)) {
                        val reasonRaw = snapshot.child("removed").child(myUid).child("reason").safeString()
                        val reason = if (reasonRaw == RoomRemovalReason.BLOCKED.name) {
                            RoomRemovalReason.BLOCKED
                        } else {
                            RoomRemovalReason.KICKED
                        }
                        handleForcedRemovalLocalCleanup(code, roomRef, myUid, reason)
                        return
                    }
                }
                runCatching { parseRoomSnapshot(code, snapshot) }
                    .onSuccess { parsed ->
                        val prevHost = lastObservedHostUid
                        if (prevHost != null && parsed.hostUid.isNotBlank() && parsed.hostUid != prevHost) {
                            lastObservedHostUid = parsed.hostUid
                            val newHostMember = parsed.members.firstOrNull { it.uid == parsed.hostUid }
                            val newHostName = newHostMember?.username?.ifBlank { newHostMember.displayName }
                                ?.takeIf { it.isNotBlank() } ?: "Member"
                            appendHostTransferredNotice(newHostName)
                        } else if (prevHost == null && parsed.hostUid.isNotBlank()) {
                            lastObservedHostUid = parsed.hostUid
                        }
                        latestLegacyRemoteMessages = parsed.chatMessages
                        val mergedChat = mergeAllChatMessages()
                        _activeRoom.value = parsed.copy(chatMessages = mergedChat)
                        persistRecentRoom(parsed)
                        val onlineUids = parsed.members.filter { it.isOnline }.map { it.uid }.toSet()
                            .ifEmpty { parsed.members.map { it.uid }.toSet() }
                        pruneChatRelayNodes(roomRef, onlineUids)
                    }
            }

            override fun onCancelled(error: DatabaseError) = Unit
        }
        activeRoomListener = listener
        roomRef.addValueEventListener(listener)

        // Ephemeral delete-on-delivery encrypted chatRelay listener
        val rRef = roomRef.child("chatRelay")
        val rListener = object : ChildEventListener {
            override fun onChildAdded(snapshot: DataSnapshot, previousChildName: String?) {
                handleIncomingRelaySnapshot(code, roomRef, snapshot)
            }

            override fun onChildChanged(snapshot: DataSnapshot, previousChildName: String?) {
                handleIncomingRelaySnapshot(code, roomRef, snapshot)
            }

            override fun onChildRemoved(snapshot: DataSnapshot) {
                snapshot.key?.let { relayItemsMeta.remove(it) }
            }

            override fun onChildMoved(snapshot: DataSnapshot, previousChildName: String?) = Unit
            override fun onCancelled(error: DatabaseError) = Unit
        }
        relayChildRef = rRef
        relayChildListener = rListener
        rRef.addChildEventListener(rListener)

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

    private fun handleIncomingRelaySnapshot(
        roomCode: String,
        roomRef: DatabaseReference,
        snapshot: DataSnapshot
    ) {
        val relayId = snapshot.key?.takeIf { it.isNotBlank() } ?: return
        val op = snapshot.child("op").safeString()
        val senderUid = snapshot.child("senderUid").safeString()
        val targetMsgId = snapshot.child("targetMsgId").safeString()
        val iv = snapshot.child("iv").safeString()
        val ct = snapshot.child("ct").safeString()
        val createdAtMs = snapshot.child("createdAtMs").safeLong(0L)
        val ackedUids = snapshot.child("acks").children.mapNotNull { child ->
            if (child.safeBoolean(false)) child.key?.takeIf { it.isNotBlank() } else null
        }.toSet()

        relayItemsMeta[relayId] = ChatRelayPolicy.RelayItemMeta(
            id = relayId,
            createdAtMs = createdAtMs,
            ackedUids = ackedUids
        )

        val myUid = currentMemberUid.orEmpty()
        val allMembers = _activeRoom.value?.members.orEmpty()
        val activeUids = allMembers.filter { it.isOnline }.map { it.uid }.toSet()
            .ifEmpty { allMembers.map { it.uid }.toSet() } +
            setOfNotNull(myUid.takeIf { it.isNotBlank() })

        // Already processed locally: just check if new acks allow immediate deletion
        if (relayId in processedRelayIds) {
            pruneChatRelayNodes(roomRef, activeUids)
            return
        }
        if (op.isBlank() || senderUid.isBlank() || iv.isBlank() || ct.isBlank()) {
            return
        }

        processedRelayIds.add(relayId)
        val key = activeRoomSessionKey ?: return
        val normalizedRoom = roomCode.trim().uppercase()

        scope.launch {
            val decryptedFrame = runCatching {
                val plain = RoomCryptoHelper.decrypt(
                    RoomCryptoHelper.EncryptedEnvelope(iv, ct),
                    key,
                    aad = normalizedRoom
                )
                RoomCryptoHelper.unpackFrame(plain)
            }.getOrNull()

            if (decryptedFrame != null) {
                val (jsonMeta, binaryBytes) = decryptedFrame
                runCatching {
                    when (op) {
                        RELAY_OP_MSG -> applyIncomingMsg(normalizedRoom, senderUid, jsonMeta, binaryBytes)
                        RELAY_OP_EDIT -> applyIncomingEdit(normalizedRoom, senderUid, targetMsgId, jsonMeta)
                        RELAY_OP_DELETE -> applyIncomingDelete(senderUid, targetMsgId)
                        RELAY_OP_REACT -> applyIncomingReaction(normalizedRoom, senderUid, targetMsgId, jsonMeta)
                    }
                }
            }

            // Write our receipt ack and immediately delete if all active members have acked
            val updatedAcks = if (myUid.isNotBlank() && myUid !in ackedUids) {
                runCatching {
                    roomRef.child("chatRelay").child(relayId).child("acks").child(myUid)
                        .setValue(true).await()
                }
                ackedUids + myUid
            } else {
                ackedUids
            }
            relayItemsMeta[relayId] = ChatRelayPolicy.RelayItemMeta(
                id = relayId,
                createdAtMs = createdAtMs,
                ackedUids = updatedAcks
            )
            pruneChatRelayNodes(roomRef, activeUids)
        }
    }

    private suspend fun applyIncomingMsg(
        roomCode: String,
        senderUid: String,
        jsonMeta: String,
        binaryBytes: ByteArray
    ) {
        val obj = JsonParser.parseString(jsonMeta).asJsonObject
        val msgId = obj.str("id").ifBlank { return }
        val mediaType = ChatMediaHelper.normalizeMediaType(
            raw = obj.str("mediaType"),
            hasSharedTrack = obj.has("sharedTrack") && !obj.get("sharedTrack").isJsonNull
        )
        val localPath = if (mediaType == ChatMediaType.IMAGE && binaryBytes.isNotEmpty()) {
            roomMediaCacheManager.saveWebp(roomCode, msgId, binaryBytes).absolutePath
        } else {
            ""
        }
        val sharedTrack = if (obj.has("sharedTrack") && obj.get("sharedTrack").isJsonObject) {
            runCatching { gson.fromJson(obj.getAsJsonObject("sharedTrack"), Track::class.java) }.getOrNull()
        } else null
        val msg = ChatMessage(
            id = msgId,
            senderUid = senderUid,
            senderName = obj.str("senderName").ifBlank { "Listener" },
            senderAvatar = obj.str("senderAvatar"),
            text = obj.str("text"),
            timestampMs = obj.long("timestampMs", System.currentTimeMillis()),
            replyToId = obj.str("replyToId"),
            replyToAuthor = obj.str("replyToAuthor"),
            replyToText = obj.str("replyToText"),
            sharedTrack = sharedTrack,
            mediaType = mediaType,
            mediaUrl = obj.str("mediaUrl"),
            previewUrl = obj.str("previewUrl"),
            localMediaPath = localPath,
            mediaWidth = obj.int("mediaWidth", 0).coerceAtLeast(0),
            mediaHeight = obj.int("mediaHeight", 0).coerceAtLeast(0),
            editedAtMs = obj.long("editedAtMs", 0L),
            sendStatus = ChatSendStatus.SENT
        )
        pendingLocalMessages.remove(msgId)
        pendingRelayFrames.remove(msgId)
        roomChatMessageDao.upsert(msg.toEncryptedEntity(roomCode))
        roomChatMessageDao.trimRoomToLimit(roomCode, 200)
    }

    private suspend fun applyIncomingEdit(
        roomCode: String,
        senderUid: String,
        targetMsgId: String,
        jsonMeta: String
    ) {
        if (targetMsgId.isBlank()) return
        val existing = roomChatMessageDao.getById(targetMsgId) ?: return
        if (existing.senderUid != senderUid) return
        val obj = JsonParser.parseString(jsonMeta).asJsonObject
        val newText = obj.str("text")
        val editedAtMs = obj.long("editedAtMs", System.currentTimeMillis())
        roomChatMessageDao.upsert(
            existing.copy(
                textEnc = localChatCipher.encrypt(newText),
                editedAtMs = editedAtMs
            )
        )
    }

    private suspend fun applyIncomingDelete(
        senderUid: String,
        targetMsgId: String
    ) {
        if (targetMsgId.isBlank()) return
        val existing = roomChatMessageDao.getById(targetMsgId) ?: return
        if (existing.senderUid != senderUid) return
        if (existing.localMediaPath.isNotBlank()) {
            roomMediaCacheManager.deleteMessageMedia(existing.localMediaPath)
        }
        roomChatMessageDao.deleteById(targetMsgId)
    }

    private suspend fun applyIncomingReaction(
        roomCode: String,
        senderUid: String,
        targetMsgId: String,
        jsonMeta: String
    ) {
        if (targetMsgId.isBlank()) return
        val existing = roomChatMessageDao.getById(targetMsgId) ?: return
        val obj = JsonParser.parseString(jsonMeta).asJsonObject
        val emoji = obj.str("emoji").ifBlank { return }
        val added = obj.bool("added", true)
        val currentMap = decodeReactionsMap(localChatCipher.decrypt(existing.reactionsEnc)).toMutableMap()
        val currentUids = currentMap[emoji].orEmpty().filterNot { it == senderUid }
        val nextUids = if (added) currentUids + senderUid else currentUids
        if (nextUids.isEmpty()) currentMap.remove(emoji) else currentMap[emoji] = nextUids
        roomChatMessageDao.upsert(
            existing.copy(
                roomCode = roomCode,
                reactionsEnc = if (currentMap.isEmpty()) "" else localChatCipher.encrypt(gson.toJson(currentMap))
            )
        )
    }

    private fun pruneChatRelayNodes(roomRef: DatabaseReference, activeMemberUids: Set<String>) {
        if (activeMemberUids.isEmpty()) return
        val snapshot = synchronized(relayItemsMeta) { relayItemsMeta.values.toList() }
        if (snapshot.isEmpty()) return
        val nowMs = System.currentTimeMillis() + _serverTimeOffsetMs.value
        val prunableIds = ChatRelayPolicy.findPrunableRelayIds(
            items = snapshot,
            activeMemberUids = activeMemberUids,
            nowMs = nowMs
        )
        if (prunableIds.isEmpty()) return
        prunableIds.forEach { id ->
            relayItemsMeta.remove(id)
            runCatching { roomRef.child("chatRelay").child(id).removeValue() }
        }
    }

    private fun buildMsgMetaMap(message: ChatMessage): Map<String, Any?> = buildMap {
        put("id", message.id)
        put("senderUid", message.senderUid)
        put("senderName", message.senderName)
        put("senderAvatar", message.senderAvatar)
        put("text", message.text)
        put("timestampMs", message.timestampMs)
        if (message.replyToId.isNotBlank()) put("replyToId", message.replyToId)
        if (message.replyToAuthor.isNotBlank()) put("replyToAuthor", message.replyToAuthor)
        if (message.replyToText.isNotBlank()) put("replyToText", message.replyToText)
        message.sharedTrack?.let { put("sharedTrack", it.toFirebaseMap()) }
        put("mediaType", message.mediaType)
        if (message.mediaUrl.isNotBlank()) put("mediaUrl", message.mediaUrl)
        if (message.previewUrl.isNotBlank()) put("previewUrl", message.previewUrl)
        if (message.mediaWidth > 0) put("mediaWidth", message.mediaWidth)
        if (message.mediaHeight > 0) put("mediaHeight", message.mediaHeight)
        if (message.editedAtMs > 0L) put("editedAtMs", message.editedAtMs)
    }

    private fun ChatMessage.toEncryptedEntity(roomCode: String): RoomChatMessageEntity = RoomChatMessageEntity(
        id = id,
        roomCode = roomCode.trim().uppercase(),
        senderUid = senderUid,
        senderNameEnc = localChatCipher.encrypt(senderName),
        senderAvatar = senderAvatar,
        textEnc = localChatCipher.encrypt(text),
        timestampMs = timestampMs,
        reactionsEnc = if (reactions.isEmpty()) "" else localChatCipher.encrypt(gson.toJson(reactions)),
        replyToId = replyToId,
        replyToAuthorEnc = localChatCipher.encrypt(replyToAuthor),
        replyToTextEnc = localChatCipher.encrypt(replyToText),
        sharedTrackEnc = sharedTrack?.let { localChatCipher.encrypt(gson.toJson(it)) }.orEmpty(),
        mediaType = mediaType,
        mediaUrlEnc = localChatCipher.encrypt(mediaUrl),
        previewUrlEnc = localChatCipher.encrypt(previewUrl),
        localMediaPath = localMediaPath,
        mediaWidth = mediaWidth,
        mediaHeight = mediaHeight,
        editedAtMs = editedAtMs,
        sendStatus = sendStatus.name,
        sendError = sendError
    )

    private fun RoomChatMessageEntity.toDecryptedMessage(): ChatMessage {
        val reactions = decodeReactionsMap(localChatCipher.decrypt(reactionsEnc))
        val trackJson = localChatCipher.decrypt(sharedTrackEnc)
        val sharedTrack = if (trackJson.isNotBlank()) {
            runCatching { gson.fromJson(trackJson, Track::class.java) }.getOrNull()
        } else null
        return ChatMessage(
            id = id,
            senderUid = senderUid,
            senderName = localChatCipher.decrypt(senderNameEnc).ifBlank { "Listener" },
            senderAvatar = senderAvatar,
            text = localChatCipher.decrypt(textEnc),
            timestampMs = timestampMs,
            reactions = reactions,
            replyToId = replyToId,
            replyToAuthor = localChatCipher.decrypt(replyToAuthorEnc),
            replyToText = localChatCipher.decrypt(replyToTextEnc),
            sharedTrack = sharedTrack,
            mediaType = mediaType,
            mediaUrl = localChatCipher.decrypt(mediaUrlEnc),
            previewUrl = localChatCipher.decrypt(previewUrlEnc),
            localMediaPath = localMediaPath,
            mediaWidth = mediaWidth,
            mediaHeight = mediaHeight,
            editedAtMs = editedAtMs,
            sendStatus = runCatching { ChatSendStatus.valueOf(sendStatus) }.getOrDefault(ChatSendStatus.SENT),
            sendError = sendError
        )
    }

    private fun decodeReactionsMap(rawJson: String): Map<String, List<String>> {
        if (rawJson.isBlank()) return emptyMap()
        return runCatching<Map<String, List<String>>> {
            gson.fromJson(rawJson, reactionsMapType)
        }.getOrDefault(emptyMap())
    }

    private fun JsonObject.str(key: String, default: String = ""): String =
        if (has(key) && !get(key).isJsonNull) runCatching { get(key).asString }.getOrDefault(default) else default

    private fun JsonObject.long(key: String, default: Long = 0L): Long =
        if (has(key) && !get(key).isJsonNull) runCatching { get(key).asLong }.getOrDefault(default) else default

    private fun JsonObject.int(key: String, default: Int = 0): Int =
        if (has(key) && !get(key).isJsonNull) runCatching { get(key).asInt }.getOrDefault(default) else default

    private fun JsonObject.bool(key: String, default: Boolean = false): Boolean =
        if (has(key) && !get(key).isJsonNull) runCatching { get(key).asBoolean }.getOrDefault(default) else default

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
                chatMessages = mergeAllChatMessages()
            )
        }
    }

    private fun mergeAllChatMessages(): List<ChatMessage> {
        val dbSnapshot = latestLocalChatMessages
        val legacySnapshot = latestLegacyRemoteMessages
        val sysSnapshot = synchronized(localSystemMessages) { localSystemMessages.toList() }
        val dbIds = dbSnapshot.map { it.id }.toSet()
        val legacyIds = legacySnapshot.map { it.id }.toSet()
        val pendingSnapshot = synchronized(pendingLocalMessages) {
            pendingLocalMessages.entries.removeAll { it.key in dbIds || it.key in legacyIds }
            pendingLocalMessages.values.toList()
        }
        val combined = LinkedHashMap<String, ChatMessage>()
        legacySnapshot.forEach { if (!it.isSystemEvent) combined[it.id] = it }
        dbSnapshot.forEach { if (!it.isSystemEvent) combined[it.id] = it }
        pendingSnapshot.forEach { if (it.id !in combined) combined[it.id] = it }
        sysSnapshot.forEach { combined[it.id] = it }
        return combined.values.sortedBy { it.timestampMs }.takeLast(200)
    }

    private fun resetChatMemoryState() {
        localSystemMessages.clear()
        pendingLocalMessages.clear()
        pendingRelayFrames.clear()
        relayItemsMeta.clear()
        processedRelayIds.clear()
        latestLocalChatMessages = emptyList()
        latestLegacyRemoteMessages = emptyList()
    }

    private fun attachMemberPresence(roomRef: DatabaseReference, uid: String) {
        val db = firebaseManager.database ?: return
        connectedInfoRef?.let { ref ->
            connectedInfoListener?.let { listener ->
                runCatching { ref.removeEventListener(listener) }
            }
        }
        val infoRef = db.getReference(".info/connected")
        val memberRef = roomRef.child("members").child(uid)
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (!snapshot.safeBoolean(false)) return
                if (currentMemberUid != uid) return
                runCatching {
                    memberRef.child("isOnline").onDisconnect().setValue(false)
                    memberRef.child("lastSeenMs").onDisconnect().setValue(ServerValue.TIMESTAMP)
                    memberRef.child("isOnline").setValue(true)
                    memberRef.child("lastSeenMs").setValue(ServerValue.TIMESTAMP)
                }
            }

            override fun onCancelled(error: DatabaseError) = Unit
        }
        connectedInfoRef = infoRef
        connectedInfoListener = listener
        infoRef.addValueEventListener(listener)
    }

    private fun handleForcedRemovalLocalCleanup(
        code: String,
        roomRef: DatabaseReference,
        uid: String,
        reason: RoomRemovalReason
    ) {
        detachRoomListener()
        resetChatMemoryState()
        _activeRoom.value = null
        _userActiveRoomCode.value = null
        currentMemberUid = null
        activeRoomSessionKey = null
        _roomRemovalEvents.tryEmit(RoomRemovalEvent(roomCode = code, reason = reason))
        scope.launch {
            if (reason == RoomRemovalReason.KICKED) {
                runCatching { roomRef.child("removed").child(uid).removeValue().await() }
            }
            runCatching {
                val userRoomRef = firebaseManager.database?.getReference("users")
                    ?.child(uid)?.child("activeRoomCode")
                userRoomRef?.onDisconnect()?.cancel()?.await()
                userRoomRef?.removeValue()?.await()
            }
            runCatching {
                roomRef.child("members").child(uid).child("isOnline").onDisconnect().cancel().await()
                roomRef.child("members").child(uid).child("lastSeenMs").onDisconnect().cancel().await()
            }
            wipeLocalRoomChatAndMedia(code)
        }
    }

    private fun appendHostTransferredNotice(newHostName: String) {
        val clean = newHostName.trim().ifBlank { "Member" }
        val handle = if (clean.startsWith("@") || clean.contains(" ")) clean else "@$clean"
        val nowMs = System.currentTimeMillis()
        val sysMsg = ChatMessage(
            id = "sys_host_${nowMs}_${Random.nextInt(100, 999)}",
            senderUid = "system",
            senderName = "System",
            text = "$handle is now the host",
            timestampMs = nowMs,
            isSystemEvent = true
        )
        localSystemMessages.add(sysMsg)
        _activeRoom.value?.let { current ->
            _activeRoom.value = current.copy(chatMessages = mergeAllChatMessages())
        }
    }

    private fun detachRoomListener() {
        chatDbJob?.cancel()
        chatDbJob = null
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
        val rRef = relayChildRef
        val rListener = relayChildListener
        if (rRef != null && rListener != null) {
            runCatching { rRef.removeEventListener(rListener) }
        }
        val cRef = connectedInfoRef
        val cListener = connectedInfoListener
        if (cRef != null && cListener != null) {
            runCatching { cRef.removeEventListener(cListener) }
        }
        activeRoomRef = null
        activeRoomListener = null
        membersChildRef = null
        membersChildListener = null
        relayChildRef = null
        relayChildListener = null
        connectedInfoRef = null
        connectedInfoListener = null
        lastObservedHostUid = null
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
        val hostUid = snapshot.child("meta").child("hostUid").safeString()
            .ifBlank { snapshot.child("hostUid").safeString() }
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
                isHost = (hostUid.isNotBlank() && uid == hostUid) ||
                    (hostUid.isBlank() && m.child("isHost").safeBoolean(false)),
                isRemote = m.child("isRemote").safeBoolean(false),
                joinedAt = m.child("joinedAt").safeLong(0L),
                username = m.child("username").safeString(),
                isOnline = m.child("isOnline").safeBoolean(true),
                lastSeenMs = m.child("lastSeenMs").safeLong(0L)
            )
        }
        val blockedMembers = snapshot.child("blocked").children.mapNotNull { b ->
            val uid = b.key ?: b.child("uid").safeString()
            if (uid.isBlank()) return@mapNotNull null
            BlockedRoomMember(
                uid = uid,
                displayName = b.child("displayName").safeString("Listener"),
                username = b.child("username").safeString(),
                avatarUrl = b.child("avatarUrl").safeString(),
                blockedAtMs = b.child("blockedAtMs").safeLong(0L)
            )
        }.sortedByDescending { it.blockedAtMs }
        val permSnap = snapshot.child("playbackPermissions")
        val playbackMode = PlaybackControlMode.fromRaw(permSnap.child("mode").safeString())
        val allowedUids = permSnap.child("allowedUids").children.mapNotNull { child ->
            if (child.safeBoolean(false)) child.key?.takeIf { it.isNotBlank() } else null
        }.toSet()
        val playbackPermissions = RoomPlaybackPermissions(
            mode = playbackMode,
            allowedUids = allowedUids
        )
        val polls = snapshot.child("polls").children.mapNotNull { pSnap ->
            val pollId = pSnap.key ?: pSnap.child("id").safeString()
            val question = pSnap.child("question").safeString()
            if (pollId.isBlank() || question.isBlank()) return@mapNotNull null
            val votesByOption = mutableMapOf<String, MutableSet<String>>()
            pSnap.child("votes").children.forEach { v ->
                val voterUid = v.key?.takeIf { it.isNotBlank() } ?: return@forEach
                val chosenOptionId = v.safeString()
                if (chosenOptionId.isNotBlank()) {
                    votesByOption.getOrPut(chosenOptionId) { mutableSetOf() }.add(voterUid)
                }
            }
            val options = pSnap.child("options").children.mapNotNull { opt ->
                val optId = opt.key?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val optText = opt.safeString()
                if (optText.isBlank()) return@mapNotNull null
                RoomPollOption(
                    id = optId,
                    text = optText,
                    voterUids = votesByOption[optId].orEmpty().toSet()
                )
            }.sortedBy { it.id }
            if (options.size < RoomPollPolicy.MIN_OPTIONS) return@mapNotNull null
            RoomPoll(
                id = pollId,
                question = question,
                options = options,
                createdByUid = pSnap.child("createdByUid").safeString(),
                createdByName = pSnap.child("createdByName").safeString("Host"),
                createdAtMs = pSnap.child("createdAtMs").safeLong(0L),
                isClosed = pSnap.child("isClosed").safeBoolean(false),
                closedAtMs = pSnap.child("closedAtMs").safeLong(0L)
            )
        }.sortedWith(compareBy<RoomPoll> { it.isClosed }.thenByDescending { it.createdAtMs })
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
            typingMembers = activeTyping,
            playbackPermissions = playbackPermissions,
            blockedMembers = blockedMembers,
            polls = polls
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
        "playbackPermissions" to mapOf(
            "mode" to playbackPermissions.mode.name
        )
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
        "joinedAt" to joinedAt,
        "username" to username,
        "isOnline" to isOnline,
        "lastSeenMs" to lastSeenMs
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
        private const val RELAY_OP_MSG = "MSG"
        private const val RELAY_OP_EDIT = "EDIT"
        private const val RELAY_OP_DELETE = "DELETE"
        private const val RELAY_OP_REACT = "REACT"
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
