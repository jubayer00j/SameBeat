package com.listen.samebeat.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import com.listen.samebeat.R
import com.listen.samebeat.data.model.HostSettings
import com.listen.samebeat.data.model.RecentRoomItem
import com.listen.samebeat.data.model.RoomState
import com.listen.samebeat.data.model.UserPreferences
import com.listen.samebeat.data.model.UserProfile
import com.listen.samebeat.data.remote.LiveRoomPresence
import com.listen.samebeat.ui.PendingPasswordJoin
import com.listen.samebeat.ui.components.MemberAvatar
import com.listen.samebeat.ui.components.SameBeatArtwork
import com.listen.samebeat.ui.components.formatRelativeTime
import com.listen.samebeat.ui.theme.LocalSameBeatTheme
import com.listen.samebeat.ui.theme.SameBeatColors
import com.listen.samebeat.ui.theme.sameBeatAppBackdrop
import com.listen.samebeat.ui.theme.sameBeatCardSurface
import com.listen.samebeat.ui.theme.sameBeatGlassPill
import androidx.compose.runtime.DisposableEffect

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    userProfile: UserProfile,
    claimedUsername: String,
    preferences: UserPreferences,
    activeRoom: RoomState?,
    userActiveRoomCode: String?,
    pendingRoomPassword: String?,
    pendingPasswordJoin: PendingPasswordJoin?,
    showInitialUsernamePrompt: Boolean,
    usernameError: String?,
    isClaimingUsername: Boolean,
    recentRooms: List<RecentRoomItem>,
    recentRoomsLivePresence: Map<String, LiveRoomPresence>,
    isBusy: Boolean,
    imageLoader: ImageLoader,
    onHomeEntered: () -> Unit,
    onStartObservingRecentRooms: (List<String>) -> Unit,
    onStopObservingRecentRooms: () -> Unit,
    onStartRoom: () -> Unit,
    onJoinRoom: (String) -> Unit,
    onSubmitRoomPassword: (String, String) -> Unit,
    onDismissPasswordDialog: () -> Unit,
    onClaimUsername: (String) -> Unit,
    onDismissUsernamePrompt: () -> Unit,
    onReturnToActiveRoom: (String) -> Unit,
    onLeaveActiveRoom: () -> Unit,
    onSaveRoomDefaults: (HostSettings, String?) -> Unit,
    onDeleteRecentRoom: (String) -> Unit,
    onOpenSettings: () -> Unit,
    bottomPadding: androidx.compose.ui.unit.Dp = com.listen.samebeat.ui.components.SameBeatInsetsLayoutHelper
        .tabContentBottomPaddingDp(0f, hasMiniPlayer = true).dp
) {
    val focusManager = LocalFocusManager.current
    LaunchedEffect(Unit) {
        focusManager.clearFocus(force = true)
    }

    LaunchedEffect(userProfile.uid) {
        onHomeEntered()
    }

    val recentCodes = remember(recentRooms) { recentRooms.map { it.code } }
    DisposableEffect(recentCodes, userProfile.uid) {
        onStartObservingRecentRooms(recentCodes)
        onDispose {
            onStopObservingRecentRooms()
        }
    }

    var codeInput by remember { mutableStateOf("") }
    var showDefaultsSheet by remember { mutableStateOf(false) }
    var roomPendingDelete by remember { mutableStateOf<RecentRoomItem?>(null) }

    val blockingRoomCode = activeRoom?.code ?: userActiveRoomCode
    val avatarLabel = claimedUsername.ifBlank { userProfile.displayName }

    val themeTokens = LocalSameBeatTheme.current

    Box(
        modifier = Modifier
            .fillMaxSize()
            .sameBeatAppBackdrop(themeTokens)
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = bottomPadding),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Minimal Midnight Aurora / Liquid Glass Header
            item {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            com.listen.samebeat.ui.components.LiveSameBeatLogo(
                                size = 38.dp,
                                isPlaying = activeRoom?.isPlaying == true,
                                showHaloRings = true
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "SameBeat",
                                color = SameBeatColors.PrimaryText,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable(onClick = onOpenSettings)
                                .padding(2.dp)
                        ) {
                            MemberAvatar(
                                name = avatarLabel,
                                avatarUrl = userProfile.avatarUrl,
                                imageLoader = imageLoader,
                                size = 32.dp,
                                borderColor = SameBeatColors.BorderSubtle
                            )
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .sameBeatCardSurface(shape = CircleShape, tokens = themeTokens),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Settings,
                                    contentDescription = "Settings",
                                    tint = SameBeatColors.PrimaryText,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    HorizontalDivider(color = SameBeatColors.BorderSubtle, thickness = 1.dp)
                }
            }

            // Single-Room Limit Banner
            if (!blockingRoomCode.isNullOrBlank()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .let { mod ->
                                val bannerShape = RoundedCornerShape(20.dp)
                                if (themeTokens.isGlassStyle) {
                                    mod.sameBeatCardSurface(shape = bannerShape, tokens = themeTokens)
                                } else {
                                    mod
                                        .clip(bannerShape)
                                        .background(SameBeatColors.SurfaceCard)
                                        .border(1.dp, SameBeatColors.CyanBorder, bannerShape)
                                }
                            }
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(SameBeatColors.AuroraEmerald)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "You're already in room $blockingRoomCode",
                                color = SameBeatColors.PrimaryText,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = { onReturnToActiveRoom(blockingRoomCode) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = SameBeatColors.AuroraCyan,
                                    contentColor = SameBeatColors.Background
                                ),
                                shape = RoundedCornerShape(999.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = "Return to $blockingRoomCode",
                                    color = SameBeatColors.Background,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            OutlinedButton(
                                onClick = onLeaveActiveRoom,
                                shape = RoundedCornerShape(999.dp),
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    SameBeatColors.DangerCoral.copy(alpha = 0.65f)
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = "Leave room first",
                                    color = SameBeatColors.DangerCoral,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 12.5.sp,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            // Glowing Frosted "Start a Room" Pill (or solid white flat pill in Minimal Pro)
            item {
                val canCreate = blockingRoomCode.isNullOrBlank() && !isBusy
                val pillShape = RoundedCornerShape(999.dp)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(58.dp)
                        .let { mod ->
                            if (themeTokens.isMinimalStyle) {
                                mod.sameBeatGlassPill(
                                    shape = pillShape,
                                    tokens = themeTokens,
                                    active = canCreate
                                )
                            } else {
                                mod
                                    .shadow(
                                        elevation = if (canCreate) 16.dp else 0.dp,
                                        shape = pillShape,
                                        ambientColor = SameBeatColors.AuroraCyan,
                                        spotColor = SameBeatColors.AuroraEmerald
                                    )
                                    .let { inner ->
                                        if (themeTokens.isGlassStyle) {
                                            inner.sameBeatGlassPill(
                                                shape = pillShape,
                                                tokens = themeTokens,
                                                active = canCreate
                                            )
                                        } else {
                                            inner
                                                .clip(pillShape)
                                                .background(
                                                    if (canCreate) SameBeatColors.AuroraGlassFill
                                                    else SolidColor(SameBeatColors.SurfaceCard)
                                                )
                                                .border(
                                                    width = 1.5.dp,
                                                    brush = if (canCreate) SameBeatColors.AuroraBorderGradient
                                                    else SolidColor(SameBeatColors.BorderSubtle),
                                                    shape = pillShape
                                                )
                                        }
                                    }
                            }
                        }
                        .clickable(enabled = canCreate, onClick = onStartRoom)
                        .padding(horizontal = 14.dp)
                ) {
                    val pillContentTint = when {
                        !canCreate -> SameBeatColors.SecondaryText
                        themeTokens.isMinimalStyle -> androidx.compose.ui.graphics.Color(0xFF080808)
                        themeTokens.isGlassStyle -> androidx.compose.ui.graphics.Color.White
                        else -> SameBeatColors.PrimaryText
                    }
                    Row(
                        modifier = Modifier.align(Alignment.Center),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Groups,
                            contentDescription = null,
                            tint = pillContentTint,
                            modifier = Modifier.size(23.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = when {
                                isBusy -> "Creating Room..."
                                !blockingRoomCode.isNullOrBlank() -> "Leave $blockingRoomCode to Start New"
                                else -> "Start a Room"
                            },
                            color = pillContentTint,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!pendingRoomPassword.isNullOrBlank() && canCreate) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = "Password protected",
                                tint = if (themeTokens.isMinimalStyle) androidx.compose.ui.graphics.Color(0xFF080808) else SameBeatColors.AuroraCyan,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .size(36.dp)
                            .clip(CircleShape)
                            .clickable { showDefaultsSheet = true },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = "Room Defaults & Password",
                            tint = if (canCreate && themeTokens.isMinimalStyle) androidx.compose.ui.graphics.Color(0xFF333333) else SameBeatColors.SecondaryText,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            // "Join with Code" Box
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .sameBeatCardSurface(shape = RoundedCornerShape(22.dp), tokens = themeTokens)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Join with Code",
                        color = SameBeatColors.PrimaryText,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(SameBeatColors.ElevatedSurface)
                                .then(
                                    if (themeTokens.isMinimalStyle) Modifier
                                    else Modifier.border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(12.dp))
                                )
                                .padding(horizontal = 14.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (codeInput.isEmpty()) {
                                Text(
                                    text = "Enter room code (e.g. SB-7K2M9)",
                                    color = SameBeatColors.SecondaryText,
                                    fontSize = 13.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                value = codeInput,
                                onValueChange = { next ->
                                    val upper = next.uppercase()
                                    val embedded = Regex("SB-?[A-Z0-9]{5}").find(upper)?.value
                                    val filtered = (embedded ?: upper).filter { it.isLetterOrDigit() || it == '-' }
                                    val alnum = filtered.filter { it.isLetterOrDigit() }
                                    codeInput = when {
                                        alnum.length == 7 && alnum.startsWith("SB") && !filtered.contains('-') ->
                                            "SB-${alnum.drop(2)}"
                                        filtered.startsWith("SB-") -> filtered.take(8)
                                        else -> filtered.take(8)
                                    }
                                },
                                singleLine = true,
                                textStyle = TextStyle(
                                    color = SameBeatColors.PrimaryText,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    letterSpacing = 0.8.sp
                                ),
                                cursorBrush = SolidColor(SameBeatColors.AuroraCyan),
                                keyboardOptions = KeyboardOptions(
                                    capitalization = KeyboardCapitalization.Characters,
                                    imeAction = ImeAction.Go
                                ),
                                keyboardActions = KeyboardActions(
                                    onGo = {
                                        if (codeInput.isNotBlank() && !isBusy) onJoinRoom(codeInput)
                                    }
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        val joinBtnShape = RoundedCornerShape(12.dp)
                        Box(
                            modifier = Modifier
                                .size(46.dp)
                                .let { mod ->
                                    if (themeTokens.isGlassStyle || themeTokens.isMinimalStyle) {
                                        mod.sameBeatGlassPill(
                                            shape = joinBtnShape,
                                            tokens = themeTokens,
                                            active = codeInput.isNotBlank()
                                        )
                                    } else {
                                        mod
                                            .clip(joinBtnShape)
                                            .background(
                                                if (codeInput.isNotBlank()) SameBeatColors.AuroraCyan
                                                else SameBeatColors.ElevatedSurface
                                            )
                                            .border(1.dp, SameBeatColors.BorderSubtle, joinBtnShape)
                                    }
                                }
                                .clickable(enabled = codeInput.isNotBlank() && !isBusy) {
                                    onJoinRoom(codeInput)
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                contentDescription = "Join Room",
                                tint = when {
                                    codeInput.isBlank() -> SameBeatColors.SecondaryText
                                    themeTokens.isMinimalStyle -> androidx.compose.ui.graphics.Color(0xFF080808)
                                    themeTokens.isGlassStyle -> androidx.compose.ui.graphics.Color.White
                                    else -> SameBeatColors.Background
                                },
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }

            // Compact Real "Recent Rooms" List
            item {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Recent Rooms",
                    color = SameBeatColors.PrimaryText,
                    fontSize = 16.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }

            if (recentRooms.isEmpty()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .sameBeatCardSurface(shape = RoundedCornerShape(20.dp), tokens = themeTokens)
                            .padding(horizontal = 20.dp, vertical = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(SameBeatColors.ElevatedSurface)
                                .border(1.dp, SameBeatColors.BorderSubtle, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MusicNote,
                                contentDescription = null,
                                tint = SameBeatColors.AuroraCyan.copy(alpha = 0.7f),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "No recent rooms yet",
                            color = SameBeatColors.PrimaryText,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Start a room or enter a friend's code above to listen in sync.",
                            color = SameBeatColors.SecondaryText,
                            fontSize = 12.5.sp
                        )
                    }
                }
            } else {
                items(recentRooms, key = { it.code }) { room ->
                    val livePresence = recentRoomsLivePresence[room.code]
                    val liveCount = livePresence?.memberCount ?: room.memberCount
                    val isHostOrActive = (livePresence?.isHost == true) ||
                        (activeRoom?.code == room.code) ||
                        (userActiveRoomCode == room.code)
                    RecentRoomRowCard(
                        room = room,
                        liveMemberCount = liveCount,
                        imageLoader = imageLoader,
                        onClick = { onJoinRoom(room.code) },
                        onRemove = {
                            if (liveCount > 0 || isHostOrActive) {
                                roomPendingDelete = room
                            } else {
                                onDeleteRecentRoom(room.code)
                            }
                        }
                    )
                }
            }

            item { Spacer(modifier = Modifier.height(20.dp)) }
        }
    }

    roomPendingDelete?.let { target ->
        val liveCount = recentRoomsLivePresence[target.code]?.memberCount ?: target.memberCount
        val detailMessage = if (liveCount > 1) {
            "$liveCount listeners are currently inside \"${target.title}\". Deleting it will permanently end the room for everyone."
        } else {
            "This will permanently delete \"${target.title}\" (${target.code}) from Firebase and remove it from Recent Rooms."
        }
        AlertDialog(
            onDismissRequest = { roomPendingDelete = null },
            containerColor = SameBeatColors.DialogSurface,
            title = {
                com.listen.samebeat.ui.components.ForceDarkDialogSystemBars()
                Text(
                    text = "Delete room ${target.code}?",
                    color = SameBeatColors.PrimaryText,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = detailMessage,
                    color = SameBeatColors.SecondaryText,
                    fontSize = 13.5.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val codeToDelete = target.code
                        roomPendingDelete = null
                        onDeleteRecentRoom(codeToDelete)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SameBeatColors.DangerCoral,
                        contentColor = SameBeatColors.PrimaryText
                    ),
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Text("Delete permanently", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { roomPendingDelete = null }) {
                    Text("Cancel", color = SameBeatColors.SecondaryText)
                }
            }
        )
    }

    if (showDefaultsSheet) {
        RoomDefaultsSheet(
            initial = HostSettings(
                guestsJoinRemote = preferences.defaultGuestsRemote,
                signInRequired = preferences.defaultSignInRequired,
                skipUnavailableTracks = preferences.defaultSkipUnavailable
            ),
            initialPassword = pendingRoomPassword.orEmpty(),
            onDismiss = { showDefaultsSheet = false },
            onSave = { settings, password ->
                onSaveRoomDefaults(settings, password)
                showDefaultsSheet = false
            }
        )
    }

    // Midnight Aurora Password Prompt Dialog when joining a password-protected room
    if (pendingPasswordJoin != null) {
        RoomPasswordDialog(
            pending = pendingPasswordJoin,
            isBusy = isBusy,
            onDismiss = onDismissPasswordDialog,
            onSubmit = { pwd -> onSubmitRoomPassword(pendingPasswordJoin.roomCode, pwd) }
        )
    }

    // First-setup Unique Username Prompt
    if (showInitialUsernamePrompt) {
        ChooseUsernameDialog(
            initialValue = claimedUsername,
            errorMessage = usernameError,
            isSaving = isClaimingUsername,
            onDismiss = onDismissUsernamePrompt,
            onClaim = onClaimUsername
        )
    }
}

@Composable
private fun RoomPasswordDialog(
    pending: PendingPasswordJoin,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit
) {
    var password by remember(pending.roomCode) { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SameBeatColors.DialogSurface,
        title = {
            com.listen.samebeat.ui.components.ForceDarkDialogSystemBars()
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = null,
                    tint = SameBeatColors.AuroraCyan,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = "Protected Room",
                    color = SameBeatColors.PrimaryText,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Enter the password for ${pending.roomTitle} (${pending.roomCode}).",
                    color = SameBeatColors.SecondaryText,
                    fontSize = 13.sp
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Room password") },
                    singleLine = true,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                imageVector = if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = if (showPassword) "Hide password" else "Show password",
                                tint = SameBeatColors.SecondaryText
                            )
                        }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = SameBeatColors.AuroraCyan,
                        unfocusedBorderColor = SameBeatColors.BorderSubtle,
                        focusedLabelColor = SameBeatColors.AuroraCyan,
                        unfocusedLabelColor = SameBeatColors.SecondaryText,
                        focusedTextColor = SameBeatColors.PrimaryText,
                        unfocusedTextColor = SameBeatColors.PrimaryText,
                        cursorColor = SameBeatColors.AuroraCyan
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                if (!pending.errorMessage.isNullOrBlank()) {
                    Text(
                        text = pending.errorMessage,
                        color = SameBeatColors.DangerCoral,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        },
        confirmButton = {
            val joinEnabled = password.isNotEmpty() && !isBusy
            Button(
                onClick = { onSubmit(password) },
                enabled = joinEnabled,
                colors = ButtonDefaults.buttonColors(
                    containerColor = SameBeatColors.AuroraCyan,
                    contentColor = SameBeatColors.Background
                ),
                shape = RoundedCornerShape(999.dp)
            ) {
                if (isBusy) {
                    CircularProgressIndicator(
                        color = SameBeatColors.Background,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp)
                    )
                } else {
                    Text(
                        text = "Join",
                        color = if (joinEnabled) SameBeatColors.Background else SameBeatColors.SecondaryText,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = SameBeatColors.SecondaryText)
            }
        }
    )
}

@Composable
private fun ChooseUsernameDialog(
    initialValue: String,
    errorMessage: String?,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onClaim: (String) -> Unit
) {
    var input by remember(initialValue) { mutableStateOf(initialValue) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SameBeatColors.DialogSurface,
        title = {
            com.listen.samebeat.ui.components.ForceDarkDialogSystemBars()
            Text(
                text = "Choose your @username",
                color = SameBeatColors.PrimaryText,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Pick a unique handle (3–20 letters, numbers, or underscores). You can change it anytime in Settings.",
                    color = SameBeatColors.SecondaryText,
                    fontSize = 13.sp
                )
                OutlinedTextField(
                    value = input,
                    onValueChange = { next ->
                        if (next.length <= 20) input = next.lowercase().filter { it.isLetterOrDigit() || it == '_' }
                    },
                    prefix = { Text("@", color = SameBeatColors.AuroraCyan) },
                    label = { Text("Username") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = SameBeatColors.AuroraCyan,
                        unfocusedBorderColor = SameBeatColors.BorderSubtle,
                        focusedLabelColor = SameBeatColors.AuroraCyan,
                        unfocusedLabelColor = SameBeatColors.SecondaryText,
                        focusedTextColor = SameBeatColors.PrimaryText,
                        unfocusedTextColor = SameBeatColors.PrimaryText,
                        cursorColor = SameBeatColors.AuroraCyan
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                if (!errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage,
                        color = SameBeatColors.DangerCoral,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        },
        confirmButton = {
            val claimEnabled = input.length >= 3 && !isSaving
            Button(
                onClick = { onClaim(input) },
                enabled = claimEnabled,
                colors = ButtonDefaults.buttonColors(
                    containerColor = SameBeatColors.AuroraCyan,
                    contentColor = SameBeatColors.Background
                ),
                shape = RoundedCornerShape(999.dp)
            ) {
                if (isSaving) {
                    CircularProgressIndicator(
                        color = SameBeatColors.Background,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp)
                    )
                } else {
                    Text(
                        text = "Claim",
                        color = if (claimEnabled) SameBeatColors.Background else SameBeatColors.SecondaryText,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Later", color = SameBeatColors.SecondaryText)
            }
        }
    )
}

@Composable
private fun RecentRoomRowCard(
    room: RecentRoomItem,
    liveMemberCount: Int,
    imageLoader: ImageLoader,
    onClick: () -> Unit,
    onRemove: () -> Unit
) {
    val cardTokens = LocalSameBeatTheme.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .sameBeatCardSurface(shape = RoundedCornerShape(18.dp), tokens = cardTokens)
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SameBeatArtwork(
            url = room.coverUrl,
            contentDescription = room.title,
            imageLoader = imageLoader,
            cornerRadius = 12.dp,
            modifier = Modifier.size(52.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = room.title,
                color = SameBeatColors.PrimaryText,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                if (liveMemberCount > 0) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(SameBeatColors.AuroraEmerald)
                    )
                }
                Text(
                    text = "${room.code} • $liveMemberCount listening • ${formatRelativeTime(room.lastActiveMs)}",
                    color = SameBeatColors.SecondaryText,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        IconButton(onClick = onRemove, modifier = Modifier.size(32.dp)) {
            Icon(
                imageVector = Icons.Rounded.DeleteOutline,
                contentDescription = "Delete room permanently",
                tint = SameBeatColors.SecondaryText,
                modifier = Modifier.size(18.dp)
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = SameBeatColors.SecondaryText,
            modifier = Modifier.size(20.dp)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RoomDefaultsSheet(
    initial: HostSettings,
    initialPassword: String,
    onDismiss: () -> Unit,
    onSave: (HostSettings, String?) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var guestsRemote by remember { mutableStateOf(initial.guestsJoinRemote) }
    var signInRequired by remember { mutableStateOf(initial.signInRequired) }
    var skipUnavailable by remember { mutableStateOf(initial.skipUnavailableTracks) }
    var passwordProtect by remember { mutableStateOf(initialPassword.isNotBlank()) }
    var roomPassword by remember { mutableStateOf(initialPassword) }
    var showPassword by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetMaxWidth = com.listen.samebeat.ui.components.SameBeatTabletLayout.MODAL_SHEET_MAX_WIDTH_DP.dp,
        containerColor = SameBeatColors.SheetSurface,
        contentColor = SameBeatColors.PrimaryText
    ) {
        com.listen.samebeat.ui.components.ForceDarkDialogSystemBars()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 22.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Room Defaults & Privacy",
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                color = SameBeatColors.PrimaryText
            )
            Text(
                text = "Applied when you start a new listening room.",
                fontSize = 13.sp,
                color = SameBeatColors.SecondaryText
            )

            DefaultToggleRow(
                title = "Password protect room",
                subtitle = "Require a password to join (salted SHA-256 hashed)",
                checked = passwordProtect,
                onCheckedChange = { enabled ->
                    passwordProtect = enabled
                    if (!enabled) roomPassword = ""
                }
            )

            if (passwordProtect) {
                OutlinedTextField(
                    value = roomPassword,
                    onValueChange = { roomPassword = it },
                    label = { Text("Room password") },
                    singleLine = true,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                imageVector = if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = if (showPassword) "Hide password" else "Show password",
                                tint = SameBeatColors.SecondaryText
                            )
                        }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = SameBeatColors.AuroraCyan,
                        unfocusedBorderColor = SameBeatColors.BorderSubtle,
                        focusedLabelColor = SameBeatColors.AuroraCyan,
                        unfocusedLabelColor = SameBeatColors.SecondaryText,
                        focusedTextColor = SameBeatColors.PrimaryText,
                        unfocusedTextColor = SameBeatColors.PrimaryText,
                        cursorColor = SameBeatColors.AuroraCyan
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            DefaultToggleRow(
                title = "Guests join in remote mode",
                subtitle = "Guests control the room without playing local audio",
                checked = guestsRemote,
                onCheckedChange = { guestsRemote = it }
            )
            DefaultToggleRow(
                title = "Sign-in required",
                subtitle = "Require Google or Email account instead of guest access",
                checked = signInRequired,
                onCheckedChange = { signInRequired = it }
            )
            DefaultToggleRow(
                title = "Skip unavailable tracks",
                subtitle = "Auto-advance if a track cannot be resolved on a device",
                checked = skipUnavailable,
                onCheckedChange = { skipUnavailable = it }
            )

            Spacer(modifier = Modifier.height(4.dp))

            Button(
                onClick = {
                    val pwd = if (passwordProtect) roomPassword.trim().takeIf { it.isNotEmpty() } else null
                    onSave(
                        HostSettings(
                            guestsJoinRemote = guestsRemote,
                            signInRequired = signInRequired,
                            skipUnavailableTracks = skipUnavailable
                        ),
                        pwd
                    )
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = SameBeatColors.AuroraCyan,
                    contentColor = SameBeatColors.Background
                ),
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text(
                    text = "Save as defaults",
                    color = SameBeatColors.Background,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    maxLines = 1
                )
            }
            Spacer(modifier = Modifier.height(20.dp))
        }
    }
}

@Composable
private fun DefaultToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(SameBeatColors.ElevatedSurface)
            .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(14.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = SameBeatColors.PrimaryText,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = subtitle,
                color = SameBeatColors.SecondaryText,
                fontSize = 12.sp
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = SameBeatColors.Background,
                checkedTrackColor = SameBeatColors.AuroraCyan,
                uncheckedThumbColor = SameBeatColors.SecondaryText,
                uncheckedTrackColor = SameBeatColors.SurfaceCard
            )
        )
    }
}
