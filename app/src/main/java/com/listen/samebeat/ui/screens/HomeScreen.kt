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
import androidx.compose.foundation.layout.offset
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
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.ImageLoader
import com.listen.samebeat.R
import com.listen.samebeat.data.model.HostSettings
import com.listen.samebeat.data.model.RecentRoomItem
import com.listen.samebeat.data.model.RoomState
import com.listen.samebeat.data.model.UserPreferences
import com.listen.samebeat.data.model.UserProfile
import com.listen.samebeat.ui.components.MemberAvatar
import com.listen.samebeat.ui.components.SameBeatArtwork
import com.listen.samebeat.ui.components.formatRelativeTime
import com.listen.samebeat.ui.theme.SameBeatColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    userProfile: UserProfile,
    preferences: UserPreferences,
    activeRoom: RoomState?,
    recentRooms: List<RecentRoomItem>,
    isBusy: Boolean,
    imageLoader: ImageLoader,
    onStartRoom: () -> Unit,
    onJoinRoom: (String) -> Unit,
    onReturnToActiveRoom: () -> Unit,
    onSaveRoomDefaults: (HostSettings) -> Unit,
    onDeleteRecentRoom: (String) -> Unit,
    onOpenSettings: () -> Unit
) {
    var codeInput by remember { mutableStateOf("") }
    var showDefaultsSheet by remember { mutableStateOf(false) }

    val displayRecentRooms = remember(recentRooms) {
        if (recentRooms.isNotEmpty()) recentRooms
        else listOf(
            RecentRoomItem(
                code = "SB-7K2",
                title = "Midnight Beats",
                coverUrl = "https://images.unsplash.com/photo-1514525253161-7a46d19cd819?w=400&q=80",
                memberCount = 11,
                memberAvatars = listOf("Maya", "Arif", "Luna"),
                lastActiveMs = System.currentTimeMillis() - 4 * 60_000L
            ),
            RecentRoomItem(
                code = "SB-4M9",
                title = "Chill Vibe Sync",
                coverUrl = "https://images.unsplash.com/photo-1507838153414-b4b713384a76?w=400&q=80",
                memberCount = 53,
                memberAvatars = listOf("Sora", "Devon", "Kira"),
                lastActiveMs = System.currentTimeMillis() - 12 * 60_000L
            ),
            RecentRoomItem(
                code = "SB-9R5",
                title = "Indie Wave",
                coverUrl = "https://images.unsplash.com/photo-1459749411175-04bf5292ceea?w=400&q=80",
                memberCount = 13,
                memberAvatars = listOf("Nadia", "Tariq", "Zoe"),
                lastActiveMs = System.currentTimeMillis() - 28 * 60_000L
            )
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(SameBeatColors.Background)
    ) {
        // Subtle warm ambient top aura
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp)
                .background(SameBeatColors.SubtleGlowGradient)
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Top Bar: SameBeat vinyl icon + name on left, live wave badge + profile/settings gear on right
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Image(
                            painter = painterResource(id = R.drawable.samebeat_logo),
                            contentDescription = "SameBeat logo",
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(10.dp))
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "SameBeat",
                            color = SameBeatColors.PrimaryText,
                            fontSize = 23.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (activeRoom != null) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(SameBeatColors.SurfaceCard)
                                    .border(1.dp, SameBeatColors.AmberBorder, CircleShape)
                                    .clickable(onClick = onReturnToActiveRoom),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.GraphicEq,
                                    contentDescription = "Return to live room",
                                    tint = SameBeatColors.AmberGold,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable(onClick = onOpenSettings)
                                .padding(2.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                MemberAvatar(
                                    name = userProfile.displayName,
                                    avatarUrl = userProfile.avatarUrl,
                                    imageLoader = imageLoader,
                                    size = 34.dp,
                                    borderColor = SameBeatColors.AmberGold.copy(alpha = 0.55f)
                                )
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(SameBeatColors.SurfaceCard)
                                        .border(1.dp, SameBeatColors.SubtleBorder, CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Settings,
                                        contentDescription = "Settings",
                                        tint = SameBeatColors.PrimaryText,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Optional Resume Active Room Banner
            if (activeRoom != null) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(SameBeatColors.SurfaceCard)
                            .border(1.dp, SameBeatColors.AmberBorder, RoundedCornerShape(16.dp))
                            .clickable(onClick = onReturnToActiveRoom)
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(SameBeatColors.OnlineGreen)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Live in ${activeRoom.code} • ${activeRoom.title}",
                                color = SameBeatColors.PrimaryText,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = activeRoom.currentTrack?.title ?: "Tap to return to listening room",
                                color = SameBeatColors.SecondaryText,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = "Open",
                            color = SameBeatColors.AmberGold,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            maxLines = 1
                        )
                    }
                }
            }

            // Hero Split CTA Button (Amber-to-Coral Gradient): "Start a Room" + Inline Room Defaults icon
            item {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(60.dp)
                        .shadow(14.dp, RoundedCornerShape(999.dp), ambientColor = SameBeatColors.AmberGold, spotColor = SameBeatColors.SunsetCoral)
                        .clip(RoundedCornerShape(999.dp))
                        .background(SameBeatColors.AccentGradient),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxSize()
                            .clickable(enabled = !isBusy, onClick = onStartRoom),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (isBusy) "Opening Room..." else "Start a Room",
                            color = SameBeatColors.Background,
                            fontSize = 17.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(start = 26.dp)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(28.dp)
                            .background(SameBeatColors.Background.copy(alpha = 0.22f))
                    )
                    Box(
                        modifier = Modifier
                            .width(62.dp)
                            .fillMaxSize()
                            .clickable { showDefaultsSheet = true },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = "Room Defaults",
                            tint = SameBeatColors.Background,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }

            // "Join with Code" Rounded Glass Input Pill + Arrow Button
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(SameBeatColors.InputGlass)
                        .border(1.dp, SameBeatColors.SubtleBorder, RoundedCornerShape(999.dp))
                        .padding(start = 20.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        if (codeInput.isEmpty()) {
                            Text(
                                text = "Join with Code  (e.g. SB-7K2)",
                                color = SameBeatColors.SecondaryText.copy(alpha = 0.8f),
                                fontSize = 15.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = codeInput,
                            onValueChange = { next ->
                                if (next.length <= 8) codeInput = next.uppercase()
                            },
                            singleLine = true,
                            textStyle = TextStyle(
                                color = SameBeatColors.PrimaryText,
                                fontSize = 15.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.8.sp
                            ),
                            cursorBrush = SolidColor(SameBeatColors.AmberGold),
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.Characters,
                                imeAction = ImeAction.Go
                            ),
                            keyboardActions = KeyboardActions(
                                onGo = {
                                    if (codeInput.isNotBlank()) onJoinRoom(codeInput)
                                }
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(
                                if (codeInput.isNotBlank()) SameBeatColors.AmberGold
                                else Color(0xFF332B27)
                            )
                            .clickable(enabled = codeInput.isNotBlank() && !isBusy) {
                                onJoinRoom(codeInput)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                            contentDescription = "Join Room",
                            tint = if (codeInput.isNotBlank()) SameBeatColors.Background else SameBeatColors.SecondaryText,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            // "Recent Rooms" Section Header
            item {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Recent Rooms",
                    color = SameBeatColors.PrimaryText,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }

            // Recent Room Cards matching Screen 1
            items(displayRecentRooms, key = { it.code }) { room ->
                RecentRoomCard(
                    room = room,
                    imageLoader = imageLoader,
                    onClick = { onJoinRoom(room.code) },
                    onRemove = { onDeleteRecentRoom(room.code) }
                )
            }

            item { Spacer(modifier = Modifier.height(24.dp)) }
        }
    }

    // Quick Room Defaults Bottom Sheet
    if (showDefaultsSheet) {
        RoomDefaultsSheet(
            initial = HostSettings(
                guestsJoinRemote = preferences.defaultGuestsRemote,
                signInRequired = preferences.defaultSignInRequired,
                skipUnavailableTracks = preferences.defaultSkipUnavailable
            ),
            onDismiss = { showDefaultsSheet = false },
            onSave = { settings ->
                onSaveRoomDefaults(settings)
                showDefaultsSheet = false
            }
        )
    }
}

@Composable
private fun RecentRoomCard(
    room: RecentRoomItem,
    imageLoader: ImageLoader,
    onClick: () -> Unit,
    onRemove: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(SameBeatColors.SurfaceCard)
            .border(1.dp, SameBeatColors.SubtleBorder, RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SameBeatArtwork(
            url = room.coverUrl,
            contentDescription = room.title,
            imageLoader = imageLoader,
            cornerRadius = 14.dp,
            modifier = Modifier.size(66.dp)
        )

        Spacer(modifier = Modifier.width(14.dp))

        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = room.title,
                    color = SameBeatColors.PrimaryText,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreHoriz,
                            contentDescription = "Room options",
                            tint = SameBeatColors.SecondaryText,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                        modifier = Modifier.background(SameBeatColors.ElevatedSurface)
                    ) {
                        DropdownMenuItem(
                            text = { Text("Rejoin ${room.code}", color = SameBeatColors.PrimaryText) },
                            onClick = {
                                menuExpanded = false
                                onClick()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Remove from recent", color = SameBeatColors.SunsetCoral) },
                            onClick = {
                                menuExpanded = false
                                onRemove()
                            }
                        )
                    }
                }
            }

            Text(
                text = "${room.memberCount} Members • ${room.code}",
                color = SameBeatColors.SecondaryText,
                fontSize = 12.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Overlapping circular member avatars
                Box(modifier = Modifier.height(24.dp)) {
                    room.memberAvatars.take(3).forEachIndexed { idx, name ->
                        Box(modifier = Modifier.offset(x = (idx * 16).dp)) {
                            MemberAvatar(
                                name = name,
                                avatarUrl = null,
                                imageLoader = imageLoader,
                                size = 24.dp,
                                borderColor = SameBeatColors.SurfaceCard
                            )
                        }
                    }
                }
                Text(
                    text = formatRelativeTime(room.lastActiveMs),
                    color = SameBeatColors.SecondaryText,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RoomDefaultsSheet(
    initial: HostSettings,
    onDismiss: () -> Unit,
    onSave: (HostSettings) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var guestsRemote by remember { mutableStateOf(initial.guestsJoinRemote) }
    var signInRequired by remember { mutableStateOf(initial.signInRequired) }
    var skipUnavailable by remember { mutableStateOf(initial.skipUnavailableTracks) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SameBeatColors.SurfaceCard,
        contentColor = SameBeatColors.PrimaryText
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Room Defaults",
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = SameBeatColors.PrimaryText
            )
            Text(
                text = "Applied automatically whenever you start a new listening room.",
                fontSize = 13.sp,
                color = SameBeatColors.SecondaryText
            )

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
                    onSave(
                        HostSettings(
                            guestsJoinRemote = guestsRemote,
                            signInRequired = signInRequired,
                            skipUnavailableTracks = skipUnavailable
                        )
                    )
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = SameBeatColors.AmberGold,
                    contentColor = SameBeatColors.Background
                ),
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
            ) {
                Text(
                    text = "Save as defaults",
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.5.sp,
                    maxLines = 1
                )
            }

            Spacer(modifier = Modifier.height(22.dp))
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
                checkedTrackColor = SameBeatColors.AmberGold,
                uncheckedThumbColor = SameBeatColors.SecondaryText,
                uncheckedTrackColor = SameBeatColors.InputGlass
            )
        )
    }
}
