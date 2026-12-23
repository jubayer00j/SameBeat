package com.listen.samebeat.data.remote

import com.listen.samebeat.data.model.RoomActivityEvent
import com.listen.samebeat.data.model.RoomActivityType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

/**
 * Pure, testable tracker for real-time `/rooms/{code}/members` join/leave transitions.
 * - Ignores the initial snapshot of already-present members when entering a room.
 * - Ignores events for the current user (`uid == currentUserUid`).
 * - Remembers member displayName & avatarUrl so `onChildRemoved` always produces a clean handle.
 */
class RoomMemberActivityTracker(
    private val roomCode: String,
    private val currentUserUid: String?,
    initialMembers: Map<String, Pair<String, String>> = emptyMap()
) {
    private val seenIds: MutableSet<String> = Collections.synchronizedSet(initialMembers.keys.toMutableSet())
    private val knownProfiles = ConcurrentHashMap<String, Pair<String, String>>().apply {
        putAll(initialMembers)
    }

    fun onMemberAdded(
        uid: String?,
        displayName: String?,
        avatarUrl: String? = "",
        nowMs: Long = System.currentTimeMillis()
    ): RoomActivityEvent? {
        val cleanUid = uid?.trim().orEmpty()
        if (cleanUid.isBlank()) return null

        val cleanName = displayName?.trim()?.takeIf { it.isNotBlank() } ?: "Someone"
        val cleanAvatar = avatarUrl?.trim().orEmpty()
        knownProfiles[cleanUid] = cleanName to cleanAvatar

        val isNew = seenIds.add(cleanUid)
        if (!isNew || cleanUid == currentUserUid) return null

        return RoomActivityEvent(
            id = "join_${cleanUid}_$nowMs",
            roomCode = roomCode,
            uid = cleanUid,
            displayName = cleanName,
            avatarUrl = cleanAvatar,
            type = RoomActivityType.JOINED,
            timestampMs = nowMs
        )
    }

    fun onMemberRemoved(
        uid: String?,
        displayName: String? = null,
        avatarUrl: String? = null,
        nowMs: Long = System.currentTimeMillis()
    ): RoomActivityEvent? {
        val cleanUid = uid?.trim().orEmpty()
        if (cleanUid.isBlank()) return null

        val wasPresent = seenIds.remove(cleanUid)
        val cached = knownProfiles.remove(cleanUid)
        if (!wasPresent || cleanUid == currentUserUid) return null

        val effectiveName = displayName?.trim()?.takeIf { it.isNotBlank() }
            ?: cached?.first?.takeIf { it.isNotBlank() }
            ?: "Someone"
        val effectiveAvatar = avatarUrl?.trim()?.takeIf { it.isNotBlank() }
            ?: cached?.second.orEmpty()

        return RoomActivityEvent(
            id = "leave_${cleanUid}_$nowMs",
            roomCode = roomCode,
            uid = cleanUid,
            displayName = effectiveName,
            avatarUrl = effectiveAvatar,
            type = RoomActivityType.LEFT,
            timestampMs = nowMs
        )
    }
}

/**
 * Pure, testable FIFO event queue for in-app [RoomActivityEvent] banner notifications so
 * back-to-back joins and leaves play sequentially without overlapping.
 */
class RoomActivityEventQueue(
    private val maxQueueSize: Int = 16
) {
    private val pending = ArrayDeque<RoomActivityEvent>()
    private val _currentEvent = MutableStateFlow<RoomActivityEvent?>(null)
    val currentEvent: StateFlow<RoomActivityEvent?> = _currentEvent.asStateFlow()

    @Synchronized
    fun enqueue(event: RoomActivityEvent) {
        if (_currentEvent.value == null) {
            _currentEvent.value = event
        } else {
            if (pending.size >= maxQueueSize) {
                pending.removeFirst()
            }
            pending.addLast(event)
        }
    }

    @Synchronized
    fun dismissCurrent(expectedEventId: String? = null): Boolean {
        val current = _currentEvent.value ?: return false
        if (expectedEventId != null && current.id != expectedEventId) return false
        _currentEvent.value = null
        return true
    }

    @Synchronized
    fun advanceNext(): RoomActivityEvent? {
        if (_currentEvent.value != null) return _currentEvent.value
        val next = pending.removeFirstOrNull()
        _currentEvent.value = next
        return next
    }

    @Synchronized
    fun pendingCount(): Int = pending.size

    @Synchronized
    fun clear() {
        pending.clear()
        _currentEvent.value = null
    }
}
