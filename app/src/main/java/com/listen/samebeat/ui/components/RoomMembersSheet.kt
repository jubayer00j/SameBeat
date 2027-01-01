package com.listen.samebeat.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PersonRemove
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RadioButtonChecked
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import com.listen.samebeat.data.model.BlockedRoomMember
import com.listen.samebeat.data.model.PlaybackControlMode
import com.listen.samebeat.data.model.RoomMember
import com.listen.samebeat.data.model.RoomState
import com.listen.samebeat.ui.theme.LocalSameBeatTheme
import com.listen.samebeat.ui.theme.SameBeatColors
import com.listen.samebeat.ui.theme.sameBeatCardSurface
import com.listen.samebeat.ui.theme.sameBeatGlassPopupSurface

private enum class ModerationConfirmKind {
    KICK,
    BLOCK,
    TRANSFER_HOST
}

private data class PendingModerationAction(
    val member: RoomMember,
    val kind: ModerationConfirmKind
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoomMembersSheet(
    room: RoomState,
    currentUserUid: String,
    imageLoader: ImageLoader,
    onInviteFriends: () -> Unit,
    onSelectPlaybackMode: (PlaybackControlMode) -> Unit,
    onSetMemberPlaybackAllowed: (String, Boolean) -> Unit,
    onKickMember: (String) -> Unit,
    onBlockMember: (String) -> Unit,
    onUnblockMember: (String) -> Unit,
    onTransferHost: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val themeTokens = LocalSameBeatTheme.current
    val isCurrentUserHost = room.hostUid.isNotBlank() && room.hostUid == currentUserUid
    val permissions = room.playbackPermissions
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val sortedMembers = remember(room.members, room.hostUid, currentUserUid) {
        room.members.sortedWith(
            compareByDescending<RoomMember> { it.isHost || it.uid == room.hostUid }
                .thenByDescending { it.uid == currentUserUid }
                .thenBy { it.displayName.lowercase() }
        )
    }
    val activeMembers = remember(sortedMembers) { sortedMembers.filter { it.isOnline } }
    val awayMembers = remember(sortedMembers) { sortedMembers.filter { !it.isOnline } }

    var blockedExpanded by remember { mutableStateOf(false) }
    var pendingAction by remember { mutableStateOf<PendingModerationAction?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetMaxWidth = SameBeatTabletLayout.MODAL_SHEET_MAX_WIDTH_DP.dp,
        containerColor = if (themeTokens.isGlassStyle) Color(0xF00D1829) else SameBeatColors.SheetSurface,
        dragHandle = null
    ) {
        ForceDarkDialogSystemBars()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .width(38.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(SameBeatColors.BorderHighlight)
            )
            Spacer(modifier = Modifier.height(14.dp))

            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Room Members",
                        color = SameBeatColors.PrimaryText,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                    Text(
                        text = if (awayMembers.isEmpty()) {
                            "${activeMembers.size} active • ${room.code}"
                        } else {
                            "${activeMembers.size} active • ${awayMembers.size} away • ${room.code}"
                        },
                        color = SameBeatColors.SecondaryText,
                        fontSize = 12.5.sp,
                        maxLines = 1
                    )
                }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(SameBeatColors.AuroraCyan)
                        .clickable(onClick = onInviteFriends)
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Share,
                        contentDescription = null,
                        tint = SameBeatColors.Background,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = "Invite",
                        color = SameBeatColors.Background,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
                Spacer(modifier = Modifier.width(4.dp))
                IconButton(onClick = onDismiss, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close",
                        tint = SameBeatColors.SecondaryText,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp),
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Host-only Playback Controls Selector
                if (isCurrentUserHost) {
                    item(key = "playback_permissions_card") {
                        PlaybackPermissionsSelectorCard(
                            currentMode = permissions.mode,
                            allowedCount = permissions.allowedUids.size,
                            onSelectMode = onSelectPlaybackMode
                        )
                    }
                } else if (permissions.mode != PlaybackControlMode.EVERYONE) {
                    item(key = "playback_mode_notice") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .sameBeatCardSurface(RoundedCornerShape(14.dp), themeTokens)
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Shield,
                                contentDescription = null,
                                tint = SameBeatColors.AuroraCyan,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = when (permissions.mode) {
                                    PlaybackControlMode.HOST_ONLY -> "Playback controls are set to Host only."
                                    PlaybackControlMode.SELECTED -> "Playback controls are limited to the host and allowed members."
                                    PlaybackControlMode.EVERYONE -> ""
                                },
                                color = SameBeatColors.SecondaryText,
                                fontSize = 12.sp,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                // Active now section
                item(key = "header_active") {
                    MembersSectionHeader(
                        title = "Active now (${activeMembers.size})",
                        dotColor = Color(0xFF10B981)
                    )
                }

                items(items = activeMembers, key = { "active_${it.uid}" }) { member ->
                    val memberIsHost = member.isHost || (room.hostUid.isNotBlank() && member.uid == room.hostUid)
                    val isAllowedController = !memberIsHost && member.uid in permissions.allowedUids
                    RoomMemberRow(
                        member = member,
                        isMemberHost = memberIsHost,
                        isSelf = member.uid == currentUserUid,
                        isCurrentUserHost = isCurrentUserHost,
                        playbackMode = permissions.mode,
                        isAllowedController = isAllowedController,
                        imageLoader = imageLoader,
                        onTogglePlaybackAllowed = { allow ->
                            onSetMemberPlaybackAllowed(member.uid, allow)
                        },
                        onRequestTransferHost = {
                            pendingAction = PendingModerationAction(member, ModerationConfirmKind.TRANSFER_HOST)
                        },
                        onRequestKick = {
                            pendingAction = PendingModerationAction(member, ModerationConfirmKind.KICK)
                        },
                        onRequestBlock = {
                            pendingAction = PendingModerationAction(member, ModerationConfirmKind.BLOCK)
                        }
                    )
                }

                // Joined / Away section
                if (awayMembers.isNotEmpty()) {
                    item(key = "header_away") {
                        Spacer(modifier = Modifier.height(4.dp))
                        MembersSectionHeader(
                            title = "Joined / Away (${awayMembers.size})",
                            dotColor = SameBeatColors.SecondaryText.copy(alpha = 0.65f)
                        )
                    }
                    items(items = awayMembers, key = { "away_${it.uid}" }) { member ->
                        val memberIsHost = member.isHost || (room.hostUid.isNotBlank() && member.uid == room.hostUid)
                        val isAllowedController = !memberIsHost && member.uid in permissions.allowedUids
                        RoomMemberRow(
                            member = member,
                            isMemberHost = memberIsHost,
                            isSelf = member.uid == currentUserUid,
                            isCurrentUserHost = isCurrentUserHost,
                            playbackMode = permissions.mode,
                            isAllowedController = isAllowedController,
                            imageLoader = imageLoader,
                            onTogglePlaybackAllowed = { allow ->
                                onSetMemberPlaybackAllowed(member.uid, allow)
                            },
                            onRequestTransferHost = {
                                pendingAction = PendingModerationAction(member, ModerationConfirmKind.TRANSFER_HOST)
                            },
                            onRequestKick = {
                                pendingAction = PendingModerationAction(member, ModerationConfirmKind.KICK)
                            },
                            onRequestBlock = {
                                pendingAction = PendingModerationAction(member, ModerationConfirmKind.BLOCK)
                            }
                        )
                    }
                }

                // Host-only collapsible Blocked section
                if (isCurrentUserHost) {
                    item(key = "blocked_section") {
                        Spacer(modifier = Modifier.height(4.dp))
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .sameBeatCardSurface(RoundedCornerShape(16.dp), themeTokens)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { blockedExpanded = !blockedExpanded }
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Block,
                                    contentDescription = null,
                                    tint = if (room.blockedMembers.isNotEmpty()) SameBeatColors.DangerCoral else SameBeatColors.SecondaryText,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Blocked (${room.blockedMembers.size})",
                                    color = SameBeatColors.PrimaryText,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(
                                    imageVector = if (blockedExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    contentDescription = if (blockedExpanded) "Collapse blocked users" else "Expand blocked users",
                                    tint = SameBeatColors.SecondaryText,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            AnimatedVisibility(visible = blockedExpanded) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (room.blockedMembers.isEmpty()) {
                                        Text(
                                            text = "No blocked users in this room.",
                                            color = SameBeatColors.SecondaryText,
                                            fontSize = 12.5.sp,
                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                                        )
                                    } else {
                                        room.blockedMembers.forEach { blocked ->
                                            BlockedMemberRow(
                                                member = blocked,
                                                imageLoader = imageLoader,
                                                onUnblock = { onUnblockMember(blocked.uid) }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    pendingAction?.let { pending ->
        val displayHandle = pending.member.username.ifBlank { pending.member.displayName }.ifBlank { "this member" }
        val (title, body, confirmLabel, isDestructive) = when (pending.kind) {
            ModerationConfirmKind.KICK -> ModerationDialogCopy(
                title = "Remove $displayHandle?",
                body = "They will exit this room immediately. They can still rejoin later using the room code.",
                confirmLabel = "Remove",
                isDestructive = false
            )
            ModerationConfirmKind.BLOCK -> ModerationDialogCopy(
                title = "Block $displayHandle?",
                body = "They will be removed and blocked from rejoining this room until you unblock them.",
                confirmLabel = "Block",
                isDestructive = true
            )
            ModerationConfirmKind.TRANSFER_HOST -> ModerationDialogCopy(
                title = "Transfer host to $displayHandle?",
                body = "They will receive full host controls (moderation, polls, playback permissions, and room deletion). You will become a regular member.",
                confirmLabel = "Transfer host",
                isDestructive = false
            )
        }

        AlertDialog(
            onDismissRequest = { pendingAction = null },
            containerColor = SameBeatColors.DialogSurface,
            titleContentColor = SameBeatColors.PrimaryText,
            textContentColor = SameBeatColors.SecondaryText,
            title = {
                ForceDarkDialogSystemBars()
                Text(
                    text = title,
                    color = SameBeatColors.PrimaryText,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = body,
                    color = SameBeatColors.SecondaryText,
                    fontSize = 13.5.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingAction = null
                        when (pending.kind) {
                            ModerationConfirmKind.KICK -> onKickMember(pending.member.uid)
                            ModerationConfirmKind.BLOCK -> onBlockMember(pending.member.uid)
                            ModerationConfirmKind.TRANSFER_HOST -> onTransferHost(pending.member.uid)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isDestructive) SameBeatColors.DangerCoral else SameBeatColors.AuroraCyan,
                        contentColor = if (isDestructive) Color.White else SameBeatColors.Background
                    ),
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Text(
                        text = confirmLabel,
                        color = if (isDestructive) Color.White else SameBeatColors.Background,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingAction = null }) {
                    Text(
                        text = "Cancel",
                        color = SameBeatColors.SecondaryText
                    )
                }
            }
        )
    }
}

private data class ModerationDialogCopy(
    val title: String,
    val body: String,
    val confirmLabel: String,
    val isDestructive: Boolean
)

@Composable
private fun PlaybackPermissionsSelectorCard(
    currentMode: PlaybackControlMode,
    allowedCount: Int,
    onSelectMode: (PlaybackControlMode) -> Unit
) {
    val themeTokens = LocalSameBeatTheme.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .sameBeatCardSurface(RoundedCornerShape(16.dp), themeTokens)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Playback Controls",
                color = SameBeatColors.PrimaryText,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold
            )
            if (currentMode == PlaybackControlMode.SELECTED) {
                Text(
                    text = if (allowedCount == 0) "Host only" else "+$allowedCount allowed",
                    color = SameBeatColors.AuroraCyan,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
        PlaybackControlMode.entries.forEachIndexed { idx, mode ->
            val selected = mode == currentMode
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (selected) SameBeatColors.AuroraCyan.copy(alpha = if (themeTokens.isMinimalStyle) 0.14f else 0.16f)
                        else Color.Transparent
                    )
                    .clickable { if (!selected) onSelectMode(mode) }
                    .padding(horizontal = 8.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (selected) Icons.Rounded.RadioButtonChecked else Icons.Rounded.RadioButtonUnchecked,
                    contentDescription = null,
                    tint = if (selected) SameBeatColors.AuroraCyan else SameBeatColors.SecondaryText,
                    modifier = Modifier.size(19.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = mode.label,
                        color = SameBeatColors.PrimaryText,
                        fontSize = 13.5.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                    )
                    Text(
                        text = mode.subtitle,
                        color = SameBeatColors.SecondaryText,
                        fontSize = 11.5.sp,
                        lineHeight = 15.sp
                    )
                }
            }
            if (idx < PlaybackControlMode.entries.lastIndex) {
                HorizontalDivider(color = SameBeatColors.BorderSubtle.copy(alpha = 0.5f), thickness = 0.5.dp)
            }
        }
    }
}

@Composable
private fun MembersSectionHeader(
    title: String,
    dotColor: Color
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Text(
            text = title,
            color = SameBeatColors.SecondaryText,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun RoomMemberRow(
    member: RoomMember,
    isMemberHost: Boolean,
    isSelf: Boolean,
    isCurrentUserHost: Boolean,
    playbackMode: PlaybackControlMode,
    isAllowedController: Boolean,
    imageLoader: ImageLoader,
    onTogglePlaybackAllowed: (Boolean) -> Unit,
    onRequestTransferHost: () -> Unit,
    onRequestKick: () -> Unit,
    onRequestBlock: () -> Unit
) {
    val themeTokens = LocalSameBeatTheme.current
    var menuExpanded by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .sameBeatCardSurface(RoundedCornerShape(14.dp), themeTokens)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box {
            MemberAvatar(
                name = member.displayName,
                avatarUrl = member.avatarUrl,
                imageLoader = imageLoader,
                size = 40.dp,
                borderColor = if (isMemberHost) SameBeatColors.AuroraCyan else SameBeatColors.BorderSubtle
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(11.dp)
                    .clip(CircleShape)
                    .background(if (member.isOnline) Color(0xFF10B981) else Color(0xFF6B7280))
                    .border(1.5.dp, SameBeatColors.SurfaceCard, CircleShape)
            )
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = if (isSelf) "${member.displayName} (You)" else member.displayName,
                    color = SameBeatColors.PrimaryText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (isMemberHost) {
                    MemberRoleBadge(
                        text = "Host",
                        bgColor = SameBeatColors.AuroraCyan,
                        contentColor = SameBeatColors.Background
                    )
                } else if (playbackMode != PlaybackControlMode.EVERYONE && isAllowedController && playbackMode == PlaybackControlMode.SELECTED) {
                    MemberRoleBadge(
                        text = "Can play",
                        bgColor = SameBeatColors.AuroraEmerald.copy(alpha = 0.2f),
                        contentColor = SameBeatColors.AuroraEmerald
                    )
                }
            }
            val handleText = when {
                member.username.isNotBlank() -> "@${member.username.trimStart('@')}"
                !member.isOnline -> "Away"
                else -> "Listening"
            }
            Text(
                text = handleText,
                color = SameBeatColors.SecondaryText,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (isCurrentUserHost && !isSelf && !isMemberHost) {
            if (playbackMode == PlaybackControlMode.SELECTED) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(
                            if (isAllowedController) SameBeatColors.AuroraCyan else SameBeatColors.ElevatedSurface
                        )
                        .border(
                            1.dp,
                            if (isAllowedController) SameBeatColors.AuroraCyan else SameBeatColors.BorderHighlight,
                            CircleShape
                        )
                        .clickable { onTogglePlaybackAllowed(!isAllowedController) },
                    contentAlignment = Alignment.Center
                ) {
                    if (isAllowedController) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = "Allowed to control playback",
                            tint = SameBeatColors.Background,
                            modifier = Modifier.size(16.dp)
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = "Allow playback control",
                            tint = SameBeatColors.SecondaryText,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(4.dp))
            }

            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = "Member actions",
                        tint = SameBeatColors.SecondaryText,
                        modifier = Modifier.size(19.dp)
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    containerColor = if (themeTokens.isGlassStyle) Color.Transparent else themeTokens.menuSurface,
                    modifier = Modifier.sameBeatGlassPopupSurface(RoundedCornerShape(16.dp), themeTokens)
                ) {
                    if (playbackMode != PlaybackControlMode.EVERYONE) {
                        val showRevoke = playbackMode == PlaybackControlMode.SELECTED && isAllowedController
                        DropdownMenuItem(
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    tint = SameBeatColors.AuroraCyan,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            text = {
                                Text(
                                    text = if (showRevoke) "Revoke playback control" else "Allow playback control",
                                    color = SameBeatColors.PrimaryText
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onTogglePlaybackAllowed(!showRevoke)
                            }
                        )
                    }
                    DropdownMenuItem(
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.SwapHoriz,
                                contentDescription = null,
                                tint = SameBeatColors.PrimaryText,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        text = { Text("Transfer host", color = SameBeatColors.PrimaryText) },
                        onClick = {
                            menuExpanded = false
                            onRequestTransferHost()
                        }
                    )
                    DropdownMenuItem(
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.PersonRemove,
                                contentDescription = null,
                                tint = SameBeatColors.PrimaryText,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        text = { Text("Remove from room", color = SameBeatColors.PrimaryText) },
                        onClick = {
                            menuExpanded = false
                            onRequestKick()
                        }
                    )
                    DropdownMenuItem(
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Block,
                                contentDescription = null,
                                tint = SameBeatColors.DangerCoral,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        text = { Text("Block from room", color = SameBeatColors.DangerCoral) },
                        onClick = {
                            menuExpanded = false
                            onRequestBlock()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun BlockedMemberRow(
    member: BlockedRoomMember,
    imageLoader: ImageLoader,
    onUnblock: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(SameBeatColors.ElevatedSurface)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MemberAvatar(
            name = member.displayName,
            avatarUrl = member.avatarUrl,
            imageLoader = imageLoader,
            size = 34.dp,
            borderColor = SameBeatColors.DangerCoral.copy(alpha = 0.5f)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = member.displayName,
                color = SameBeatColors.PrimaryText,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (member.username.isNotBlank()) {
                Text(
                    text = "@${member.username.trimStart('@')}",
                    color = SameBeatColors.SecondaryText,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .border(1.dp, SameBeatColors.BorderHighlight, RoundedCornerShape(999.dp))
                .clickable(onClick = onUnblock)
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.LockOpen,
                contentDescription = null,
                tint = SameBeatColors.PrimaryText,
                modifier = Modifier.size(13.dp)
            )
            Text(
                text = "Unblock",
                color = SameBeatColors.PrimaryText,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun MemberRoleBadge(
    text: String,
    bgColor: Color,
    contentColor: Color
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bgColor)
            .padding(horizontal = 7.dp, vertical = 2.dp)
    ) {
        Text(
            text = text,
            color = contentColor,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false
        )
    }
}
