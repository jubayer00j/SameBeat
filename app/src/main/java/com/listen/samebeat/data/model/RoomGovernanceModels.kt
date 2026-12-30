package com.listen.samebeat.data.model

enum class PlaybackControlMode(
    val label: String,
    val subtitle: String
) {
    EVERYONE(
        label = "Everyone",
        subtitle = "All joined members can play, pause, seek, and edit the queue"
    ),
    HOST_ONLY(
        label = "Host only",
        subtitle = "Only the room host can control playback and the queue"
    ),
    SELECTED(
        label = "Specific members",
        subtitle = "Host and selected members can control playback and the queue"
    );

    companion object {
        fun fromRaw(raw: String?): PlaybackControlMode {
            val clean = raw?.trim()?.uppercase().orEmpty()
            return entries.firstOrNull { it.name == clean } ?: EVERYONE
        }
    }
}

data class RoomPlaybackPermissions(
    val mode: PlaybackControlMode = PlaybackControlMode.EVERYONE,
    val allowedUids: Set<String> = emptySet()
)

data class BlockedRoomMember(
    val uid: String = "",
    val displayName: String = "Listener",
    val username: String = "",
    val avatarUrl: String = "",
    val blockedAtMs: Long = 0L
)

enum class RoomRemovalReason {
    KICKED,
    BLOCKED
}

data class RoomRemovalEvent(
    val roomCode: String,
    val reason: RoomRemovalReason
)

data class RoomPollOption(
    val id: String = "",
    val text: String = "",
    val voterUids: Set<String> = emptySet()
)

data class RoomPoll(
    val id: String = "",
    val question: String = "",
    val options: List<RoomPollOption> = emptyList(),
    val createdByUid: String = "",
    val createdByName: String = "",
    val createdAtMs: Long = 0L,
    val isClosed: Boolean = false,
    val closedAtMs: Long = 0L
) {
    fun userVoteOptionId(uid: String): String? {
        if (uid.isBlank()) return null
        return options.firstOrNull { uid in it.voterUids }?.id
    }
}

data class RoomPollOptionTally(
    val optionId: String,
    val text: String,
    val voteCount: Int,
    val fraction: Float,
    val percentage: Int,
    val isWinner: Boolean
)

data class RoomPollTally(
    val totalVotes: Int,
    val options: List<RoomPollOptionTally>,
    val winningOptionIds: Set<String>
)

object RoomPermissionPolicy {
    const val RESTRICTED_PLAYBACK_MESSAGE = "Only the host and allowed members can control playback"

    fun canControlPlayback(
        hostUid: String,
        userUid: String,
        permissions: RoomPlaybackPermissions,
        isMember: Boolean = true
    ): Boolean {
        val cleanUser = userUid.trim()
        if (cleanUser.isBlank()) return false
        if (hostUid.isNotBlank() && cleanUser == hostUid.trim()) return true
        if (!isMember) return false
        return when (permissions.mode) {
            PlaybackControlMode.EVERYONE -> true
            PlaybackControlMode.HOST_ONLY -> false
            PlaybackControlMode.SELECTED -> cleanUser in permissions.allowedUids
        }
    }

    fun canControlPlayback(room: RoomState, userUid: String): Boolean {
        val cleanUser = userUid.trim()
        val isMember = (room.hostUid.isNotBlank() && room.hostUid == cleanUser) ||
            room.members.any { it.uid == cleanUser }
        return canControlPlayback(
            hostUid = room.hostUid,
            userUid = cleanUser,
            permissions = room.playbackPermissions,
            isMember = isMember
        )
    }

    fun toggleMemberPermission(
        permissions: RoomPlaybackPermissions,
        targetUid: String,
        hostUid: String,
        allow: Boolean
    ): RoomPlaybackPermissions {
        val cleanTarget = targetUid.trim()
        if (cleanTarget.isBlank() || cleanTarget == hostUid.trim()) return permissions
        return if (allow) {
            val nextMode = if (permissions.mode == PlaybackControlMode.HOST_ONLY) {
                PlaybackControlMode.SELECTED
            } else {
                permissions.mode
            }
            permissions.copy(
                mode = nextMode,
                allowedUids = permissions.allowedUids + cleanTarget
            )
        } else {
            permissions.copy(
                allowedUids = permissions.allowedUids - cleanTarget
            )
        }
    }

    fun onHostTransferred(
        permissions: RoomPlaybackPermissions,
        previousHostUid: String,
        newHostUid: String
    ): RoomPlaybackPermissions {
        val cleanNewHost = newHostUid.trim()
        if (cleanNewHost.isBlank()) return permissions
        // New host is unconditionally allowed via hostUid; drop redundant allowedUids entry
        // while keeping the existing mode and other selected controllers intact.
        return permissions.copy(
            allowedUids = permissions.allowedUids - cleanNewHost
        )
    }
}

object RoomModerationPolicy {
    data class ModerationState(
        val memberUids: Set<String>,
        val blockedUids: Set<String>
    )

    fun canKick(
        hostUid: String,
        requesterUid: String,
        targetUid: String,
        memberUids: Set<String>
    ): Boolean {
        val cleanHost = hostUid.trim()
        val cleanRequester = requesterUid.trim()
        val cleanTarget = targetUid.trim()
        if (cleanHost.isBlank() || cleanRequester != cleanHost) return false
        if (cleanTarget.isBlank() || cleanTarget == cleanHost) return false
        return cleanTarget in memberUids
    }

    fun canBlock(
        hostUid: String,
        requesterUid: String,
        targetUid: String
    ): Boolean {
        val cleanHost = hostUid.trim()
        val cleanRequester = requesterUid.trim()
        val cleanTarget = targetUid.trim()
        if (cleanHost.isBlank() || cleanRequester != cleanHost) return false
        return cleanTarget.isNotBlank() && cleanTarget != cleanHost
    }

    fun canUnblock(
        hostUid: String,
        requesterUid: String,
        targetUid: String,
        blockedUids: Set<String>
    ): Boolean {
        val cleanHost = hostUid.trim()
        val cleanRequester = requesterUid.trim()
        val cleanTarget = targetUid.trim()
        if (cleanHost.isBlank() || cleanRequester != cleanHost) return false
        return cleanTarget.isNotBlank() && cleanTarget in blockedUids
    }

    fun canTransferHost(
        hostUid: String,
        requesterUid: String,
        targetUid: String,
        memberUids: Set<String>
    ): Boolean {
        val cleanHost = hostUid.trim()
        val cleanRequester = requesterUid.trim()
        val cleanTarget = targetUid.trim()
        if (cleanHost.isBlank() || cleanRequester != cleanHost) return false
        if (cleanTarget.isBlank() || cleanTarget == cleanHost) return false
        return cleanTarget in memberUids
    }

    fun canJoinRoom(userUid: String, blockedUids: Set<String>): Boolean {
        val cleanUser = userUid.trim()
        return cleanUser.isNotBlank() && cleanUser !in blockedUids
    }

    fun applyKick(
        memberUids: Set<String>,
        blockedUids: Set<String>,
        hostUid: String,
        requesterUid: String,
        targetUid: String
    ): ModerationState? {
        if (!canKick(hostUid, requesterUid, targetUid, memberUids)) return null
        return ModerationState(
            memberUids = memberUids - targetUid.trim(),
            blockedUids = blockedUids
        )
    }

    fun applyBlock(
        memberUids: Set<String>,
        blockedUids: Set<String>,
        hostUid: String,
        requesterUid: String,
        targetUid: String
    ): ModerationState? {
        if (!canBlock(hostUid, requesterUid, targetUid)) return null
        val cleanTarget = targetUid.trim()
        return ModerationState(
            memberUids = memberUids - cleanTarget,
            blockedUids = blockedUids + cleanTarget
        )
    }

    fun applyUnblock(
        memberUids: Set<String>,
        blockedUids: Set<String>,
        hostUid: String,
        requesterUid: String,
        targetUid: String
    ): ModerationState? {
        if (!canUnblock(hostUid, requesterUid, targetUid, blockedUids)) return null
        return ModerationState(
            memberUids = memberUids,
            blockedUids = blockedUids - targetUid.trim()
        )
    }
}

object RoomPollPolicy {
    const val MAX_QUESTION_CHARS = 140
    const val MAX_OPTION_CHARS = 60
    const val MIN_OPTIONS = 2
    const val MAX_OPTIONS = 4
    const val MAX_STORED_POLLS = 5

    sealed interface ValidationResult {
        data class Valid(
            val question: String,
            val options: List<String>
        ) : ValidationResult

        data class Invalid(
            val reason: String
        ) : ValidationResult
    }

    fun validateCreate(rawQuestion: String, rawOptions: List<String>): ValidationResult {
        val question = rawQuestion.trim()
        if (question.isEmpty()) {
            return ValidationResult.Invalid("Enter a poll question.")
        }
        if (question.length > MAX_QUESTION_CHARS) {
            return ValidationResult.Invalid("Question must be $MAX_QUESTION_CHARS characters or fewer.")
        }

        val options = rawOptions.map { it.trim() }.filter { it.isNotEmpty() }
        if (options.size < MIN_OPTIONS) {
            return ValidationResult.Invalid("Add at least $MIN_OPTIONS options.")
        }
        if (options.size > MAX_OPTIONS) {
            return ValidationResult.Invalid("You can add up to $MAX_OPTIONS options.")
        }
        val oversized = options.firstOrNull { it.length > MAX_OPTION_CHARS }
        if (oversized != null) {
            return ValidationResult.Invalid("Each option must be $MAX_OPTION_CHARS characters or fewer.")
        }
        val uniqueCount = options.map { it.lowercase() }.toSet().size
        if (uniqueCount != options.size) {
            return ValidationResult.Invalid("Poll options must be unique.")
        }
        return ValidationResult.Valid(question = question, options = options)
    }

    fun castVote(poll: RoomPoll, voterUid: String, optionId: String): RoomPoll? {
        val cleanUid = voterUid.trim()
        if (poll.isClosed || cleanUid.isBlank()) return null
        if (poll.options.none { it.id == optionId }) return null
        val updatedOptions = poll.options.map { option ->
            val withoutVoter = option.voterUids - cleanUid
            if (option.id == optionId) {
                option.copy(voterUids = withoutVoter + cleanUid)
            } else {
                option.copy(voterUids = withoutVoter)
            }
        }
        return poll.copy(options = updatedOptions)
    }

    fun closePoll(
        poll: RoomPoll,
        requesterUid: String,
        hostUid: String,
        nowMs: Long
    ): RoomPoll? {
        val cleanHost = hostUid.trim()
        if (cleanHost.isBlank() || requesterUid.trim() != cleanHost) return null
        if (poll.isClosed) return null
        return poll.copy(isClosed = true, closedAtMs = nowMs)
    }

    fun tally(poll: RoomPoll): RoomPollTally {
        // Ensure a voter UID is counted at most once even if malformed remote data contains duplicates.
        val seen = mutableSetOf<String>()
        val perOptionCounts = poll.options.map { option ->
            val uniqueForOption = option.voterUids.filter { it.isNotBlank() && seen.add(it) }
            option to uniqueForOption.size
        }
        val totalVotes = perOptionCounts.sumOf { it.second }
        val maxVotes = perOptionCounts.maxOfOrNull { it.second } ?: 0
        val winners = if (maxVotes > 0) {
            perOptionCounts.filter { it.second == maxVotes }.map { it.first.id }.toSet()
        } else {
            emptySet()
        }
        val talliedOptions = perOptionCounts.map { (option, count) ->
            val fraction = if (totalVotes > 0) count.toFloat() / totalVotes.toFloat() else 0f
            val percentage = if (totalVotes > 0) Math.round(fraction * 100f) else 0
            RoomPollOptionTally(
                optionId = option.id,
                text = option.text,
                voteCount = count,
                fraction = fraction,
                percentage = percentage,
                isWinner = option.id in winners
            )
        }
        return RoomPollTally(
            totalVotes = totalVotes,
            options = talliedOptions,
            winningOptionIds = winners
        )
    }
}
