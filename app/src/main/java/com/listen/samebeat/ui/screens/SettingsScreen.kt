package com.listen.samebeat.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ExitToApp
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import com.listen.samebeat.AppIconManager
import com.listen.samebeat.R
import com.listen.samebeat.data.model.AppIconStyle
import com.listen.samebeat.data.model.HostSettings
import com.listen.samebeat.data.model.RoomState
import com.listen.samebeat.data.model.SameBeatUiStyle
import com.listen.samebeat.data.model.UserPreferences
import com.listen.samebeat.data.model.UserProfile
import com.listen.samebeat.data.model.YtMusicStatus
import com.listen.samebeat.playback.PlaybackDiagnostics
import com.listen.samebeat.ui.components.MemberAvatar
import com.listen.samebeat.ui.components.formatTimeMs
import com.listen.samebeat.ui.theme.LocalSameBeatTheme
import com.listen.samebeat.ui.theme.SameBeatColors
import com.listen.samebeat.ui.theme.SameBeatThemeTokens
import com.listen.samebeat.ui.theme.sameBeatAppBackdrop
import com.listen.samebeat.ui.theme.sameBeatCardSurface
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    userProfile: UserProfile,
    claimedUsername: String,
    usernameError: String?,
    isClaimingUsername: Boolean,
    preferences: UserPreferences,
    ytMusicStatus: YtMusicStatus,
    activeRoom: RoomState?,
    playbackDiagnostics: PlaybackDiagnostics,
    imageLoader: ImageLoader,
    onBack: () -> Unit,
    onInviteFriends: (String) -> Unit,
    onLeaveRoom: () -> Unit,
    onClaimUsername: (String) -> Unit,
    onClearUsernameError: () -> Unit,
    onOpenAuthModal: () -> Unit,
    onSignOut: () -> Unit,
    onConnectYouTubeMusic: () -> Unit,
    onDisconnectYouTubeMusic: () -> Unit,
    onUpdatePreferences: ((UserPreferences) -> UserPreferences) -> Unit,
    onSaveHostSettings: (HostSettings) -> Unit,
    sleepTimerState: com.listen.samebeat.playback.SleepTimerState = com.listen.samebeat.playback.SleepTimerState(),
    onSetSleepTimerMinutes: (Int) -> Unit = {},
    onSetSleepTimerEndOfTrack: () -> Unit = {},
    onCancelSleepTimer: () -> Unit = {},
    storageSummary: com.listen.samebeat.data.download.StorageSummary? = null,
    onSetDownloadStorageType: (com.listen.samebeat.data.model.DownloadStorageType) -> Unit = {},
    onClearAllDownloads: () -> Unit = {},
    equalizerSummary: String = "Off",
    onOpenEqualizer: () -> Unit = {},
    onTriggerAutoDownloads: () -> Unit = {},
    hasMiniPlayer: Boolean = false,
    onSelectAppIcon: (AppIconStyle) -> Unit = {}
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val themeTokens = LocalSameBeatTheme.current
    val usernameFocusRequester = remember { FocusRequester() }
    var showSleepTimerSheet by remember { mutableStateOf(false) }
    var showDownloadsSheet by remember { mutableStateOf(false) }
    var showClearDownloadsConfirm by remember { mutableStateOf(false) }
    val currentHandle = claimedUsername.ifBlank { userProfile.displayName }
    var editableUsername by remember(claimedUsername, userProfile.displayName) {
        mutableStateOf(claimedUsername.ifBlank { userProfile.displayName.lowercase().filter { it.isLetterOrDigit() || it == '_' } })
    }
    var isEditingUsername by remember { mutableStateOf(false) }
    var showLanguagePicker by remember { mutableStateOf(false) }
    var showDiagnosticsExpanded by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        focusManager.clearFocus(force = true)
        val actualEnabledIcon = AppIconManager.getEnabledStyle(context)
        if (actualEnabledIcon != preferences.appIconStyle) {
            onUpdatePreferences { it.copy(appIconStyle = actualEnabledIcon) }
        }
    }

    LaunchedEffect(isEditingUsername) {
        if (isEditingUsername) {
            runCatching { usernameFocusRequester.requestFocus() }
        } else {
            focusManager.clearFocus(force = true)
        }
    }

    LaunchedEffect(claimedUsername) {
        if (claimedUsername.isNotBlank() && isEditingUsername && usernameError.isNullOrBlank()) {
            isEditingUsername = false
        }
    }

    val isBatteryExempt = remember(context) {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    val settingsDetailMaxWidth = com.listen.samebeat.ui.components.SameBeatTabletLayout.detailContentMaxWidthDp(
        androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.toFloat()
    )
    Box(
        modifier = Modifier
            .fillMaxSize()
            .sameBeatAppBackdrop(themeTokens),
        contentAlignment = Alignment.TopCenter
    ) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .let { mod ->
                if (settingsDetailMaxWidth != null) mod.widthIn(max = settingsDetailMaxWidth.dp)
                else mod
            }
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back",
                    tint = SameBeatColors.PrimaryText
                )
            }
            Text(
                text = "Settings",
                color = SameBeatColors.PrimaryText,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 4.dp,
                bottom = com.listen.samebeat.ui.components.SameBeatInsetsLayoutHelper
                    .detailContentBottomPaddingDp(hasMiniPlayer).dp
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (activeRoom != null) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Button(
                            onClick = { onInviteFriends(activeRoom.code) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = SameBeatColors.AuroraCyan,
                                contentColor = SameBeatColors.Background
                            ),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Share,
                                contentDescription = null,
                                tint = SameBeatColors.Background,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Invite friends",
                                color = SameBeatColors.Background,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.5.sp,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        OutlinedButton(
                            onClick = onLeaveRoom,
                            shape = RoundedCornerShape(16.dp),
                            border = androidx.compose.foundation.BorderStroke(
                                1.dp,
                                SameBeatColors.DangerCoral.copy(alpha = 0.65f)
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ExitToApp,
                                contentDescription = null,
                                tint = SameBeatColors.DangerCoral,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Leave room",
                                color = SameBeatColors.DangerCoral,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.5.sp,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            item {
                SettingsSectionCard(
                    title = "Account & Music Library",
                    icon = Icons.Rounded.Person,
                    badge = if (ytMusicStatus == YtMusicStatus.CONNECTED) "Connected" else "Local"
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        MemberAvatar(
                            name = currentHandle,
                            avatarUrl = userProfile.avatarUrl,
                            imageLoader = imageLoader,
                            size = 44.dp,
                            borderColor = SameBeatColors.AuroraCyan
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (userProfile.isAnonymous) "Guest Account" else userProfile.email.ifBlank { "Signed In" },
                                color = SameBeatColors.PrimaryText,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (claimedUsername.isNotBlank()) "@$claimedUsername" else "Claim a unique username below",
                                color = SameBeatColors.SecondaryText,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = {
                                if (userProfile.isAnonymous) onOpenAuthModal() else onSignOut()
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (userProfile.isAnonymous) SameBeatColors.AuroraCyan else SameBeatColors.ElevatedSurface,
                                contentColor = if (userProfile.isAnonymous) SameBeatColors.Background else SameBeatColors.PrimaryText
                            ),
                            shape = RoundedCornerShape(999.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            modifier = Modifier.height(36.dp)
                        ) {
                            Text(
                                text = if (userProfile.isAnonymous) "Sign In" else "Sign Out",
                                color = if (userProfile.isAnonymous) SameBeatColors.Background else SameBeatColors.PrimaryText,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // Globally unique @username: read-only until Edit pencil is tapped (prevents auto-opening keyboard)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(SameBeatColors.ElevatedSurface)
                            .border(
                                1.dp,
                                when {
                                    !usernameError.isNullOrBlank() -> SameBeatColors.DangerCoral
                                    isEditingUsername -> SameBeatColors.AuroraCyan
                                    else -> SameBeatColors.BorderSubtle
                                },
                                RoundedCornerShape(12.dp)
                            )
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isEditingUsername) "Edit username (3–20 chars: a-z, 0-9, _)" else "Unique username",
                                color = SameBeatColors.SecondaryText,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "@",
                                    color = SameBeatColors.AuroraCyan,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                if (isEditingUsername) {
                                    BasicTextField(
                                        value = editableUsername,
                                        onValueChange = { next ->
                                            if (next.length <= 20) {
                                                editableUsername = next.lowercase().filter { it.isLetterOrDigit() || it == '_' }
                                                if (!usernameError.isNullOrBlank()) onClearUsernameError()
                                            }
                                        },
                                        singleLine = true,
                                        textStyle = TextStyle(
                                            color = SameBeatColors.PrimaryText,
                                            fontSize = 14.5.sp,
                                            fontWeight = FontWeight.Medium
                                        ),
                                        cursorBrush = SolidColor(SameBeatColors.AuroraCyan),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .focusRequester(usernameFocusRequester)
                                    )
                                } else {
                                    Text(
                                        text = claimedUsername.ifBlank { editableUsername.ifBlank { "not_set" } },
                                        color = SameBeatColors.PrimaryText,
                                        fontSize = 14.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        if (isClaimingUsername) {
                            CircularProgressIndicator(
                                color = SameBeatColors.AuroraCyan,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(20.dp)
                            )
                        } else if (isEditingUsername) {
                            IconButton(
                                onClick = {
                                    if (editableUsername.isNotBlank()) {
                                        onClaimUsername(editableUsername)
                                    }
                                },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = "Save username",
                                    tint = SameBeatColors.AuroraEmerald
                                )
                            }
                            IconButton(
                                onClick = {
                                    editableUsername = claimedUsername.ifBlank {
                                        userProfile.displayName.lowercase().filter { it.isLetterOrDigit() || it == '_' }
                                    }
                                    onClearUsernameError()
                                    isEditingUsername = false
                                },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Cancel editing username",
                                    tint = SameBeatColors.SecondaryText
                                )
                            }
                        } else {
                            IconButton(
                                onClick = {
                                    onClearUsernameError()
                                    isEditingUsername = true
                                },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Edit,
                                    contentDescription = "Edit username",
                                    tint = SameBeatColors.AuroraCyan,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    if (!usernameError.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = usernameError,
                            color = SameBeatColors.DangerCoral,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 12.dp),
                        color = SameBeatColors.BorderSubtle
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(SameBeatColors.ElevatedSurface)
                                .border(1.dp, SameBeatColors.BorderSubtle, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.LibraryMusic,
                                contentDescription = null,
                                tint = SameBeatColors.AuroraLavender,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "Music Account",
                                    color = SameBeatColors.PrimaryText,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                val (statusText, statusColor) = when (ytMusicStatus) {
                                    YtMusicStatus.CONNECTED -> "Connected" to SameBeatColors.AuroraEmerald
                                    YtMusicStatus.EXPIRED -> "Expired" to SameBeatColors.DangerCoral
                                    YtMusicStatus.DISCONNECTED -> "Off" to SameBeatColors.SecondaryText
                                }
                                Text(
                                    text = statusText,
                                    color = statusColor,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                            Text(
                                text = "Private on-device encrypted cookies • Never shared",
                                color = SameBeatColors.SecondaryText,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        when (ytMusicStatus) {
                            YtMusicStatus.CONNECTED -> TextButton(onClick = onDisconnectYouTubeMusic) {
                                Text("Disconnect", color = SameBeatColors.DangerCoral, maxLines = 1, softWrap = false)
                            }
                            YtMusicStatus.EXPIRED -> TextButton(onClick = onConnectYouTubeMusic) {
                                Text("Reconnect", color = SameBeatColors.AuroraCyan, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                            }
                            YtMusicStatus.DISCONNECTED -> TextButton(onClick = onConnectYouTubeMusic) {
                                Text("Connect", color = SameBeatColors.AuroraCyan, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }

            // Appearance (Switchable 3-Style UI Theme)
            item {
                SettingsSectionCard(
                    title = "Appearance",
                    icon = Icons.Rounded.Palette,
                    badge = preferences.uiStyle.displayName
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Choose how cards, sheets, chat bubbles, and controls look across the app.",
                            color = SameBeatColors.SecondaryText,
                            fontSize = 12.sp,
                            lineHeight = 16.5.sp
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SameBeatUiStyle.entries.forEach { style ->
                                val selected = preferences.uiStyle == style
                                val previewTokens = SameBeatThemeTokens.forStyle(style)
                                val chipShape = RoundedCornerShape(14.dp)
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(chipShape)
                                        .background(
                                            if (selected) SameBeatColors.AuroraCyan.copy(alpha = 0.14f)
                                            else SameBeatColors.ElevatedSurface
                                        )
                                        .border(
                                            width = if (selected) 1.5.dp else 1.dp,
                                            color = if (selected) SameBeatColors.AuroraCyan else SameBeatColors.BorderSubtle,
                                            shape = chipShape
                                        )
                                        .clickable {
                                            onUpdatePreferences { it.copy(uiStyle = style) }
                                        }
                                        .padding(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(7.dp)
                                ) {
                                    // Miniature theme preview swatch
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(42.dp)
                                            .clip(RoundedCornerShape(9.dp))
                                            .background(previewTokens.backdropBrush)
                                            .border(
                                                width = 1.dp,
                                                color = if (previewTokens.isGlassStyle) previewTokens.borderHighlight else previewTokens.borderSubtle,
                                                shape = RoundedCornerShape(9.dp)
                                            )
                                            .padding(6.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(16.dp)
                                                .align(Alignment.TopStart)
                                                .sameBeatCardSurface(RoundedCornerShape(5.dp), previewTokens)
                                        )
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth(0.62f)
                                                .height(5.dp)
                                                .align(Alignment.BottomStart)
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(previewTokens.auroraGradient)
                                        )
                                        if (selected) {
                                            Box(
                                                modifier = Modifier
                                                    .size(16.dp)
                                                    .align(Alignment.BottomEnd)
                                                    .clip(CircleShape)
                                                    .background(SameBeatColors.AuroraCyan),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Check,
                                                    contentDescription = "Selected",
                                                    tint = SameBeatColors.Background,
                                                    modifier = Modifier.size(11.dp)
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        text = style.displayName,
                                        color = if (selected) SameBeatColors.AuroraCyan else SameBeatColors.PrimaryText,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        Text(
                            text = preferences.uiStyle.subtitle,
                            color = SameBeatColors.SecondaryText,
                            fontSize = 11.5.sp,
                            maxLines = 2
                        )

                        HorizontalDivider(
                            color = SameBeatColors.BorderSubtle.copy(alpha = 0.65f),
                            modifier = Modifier.padding(vertical = 2.dp)
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "App Icon",
                                color = SameBeatColors.PrimaryText,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                            Text(
                                text = preferences.appIconStyle.displayName,
                                color = SameBeatColors.SecondaryText,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                softWrap = false
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AppIconStyle.entries.forEach { iconStyle ->
                                val selected = preferences.appIconStyle == iconStyle
                                val chipShape = RoundedCornerShape(14.dp)
                                val previewRes = when (iconStyle) {
                                    AppIconStyle.MINIMAL_PRO -> R.drawable.ic_preview_minimal
                                    AppIconStyle.LIQUID_GLASS -> R.drawable.ic_preview_liquid_glass
                                    AppIconStyle.MIDNIGHT_AURORA -> R.drawable.ic_preview_midnight_aurora
                                }
                                val tileBorderColor = if (selected) {
                                    SameBeatColors.AuroraCyan
                                } else {
                                    SameBeatColors.BorderSubtle
                                }
                                val tileBackground = if (selected) {
                                    SameBeatColors.AuroraCyan.copy(alpha = 0.14f)
                                } else {
                                    SameBeatColors.ElevatedSurface
                                }

                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(chipShape)
                                        .background(tileBackground)
                                        .border(
                                            width = if (selected) 1.5.dp else 1.dp,
                                            color = tileBorderColor,
                                            shape = chipShape
                                        )
                                        .clickable { onSelectAppIcon(iconStyle) }
                                        .padding(horizontal = 8.dp, vertical = 9.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(7.dp)
                                ) {
                                    Box(
                                        modifier = Modifier.fillMaxWidth(),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(50.dp)
                                                .clip(RoundedCornerShape(13.dp))
                                                .border(
                                                    width = 1.dp,
                                                    color = if (themeTokens.isGlassStyle) {
                                                        themeTokens.borderHighlight
                                                    } else {
                                                        SameBeatColors.BorderSubtle
                                                    },
                                                    shape = RoundedCornerShape(13.dp)
                                                )
                                        ) {
                                            Image(
                                                painter = painterResource(id = previewRes),
                                                contentDescription = "${iconStyle.displayName} app icon",
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        }
                                        if (selected) {
                                            Box(
                                                modifier = Modifier
                                                    .size(16.dp)
                                                    .align(Alignment.TopEnd)
                                                    .clip(CircleShape)
                                                    .background(SameBeatColors.AuroraCyan),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Check,
                                                    contentDescription = "Selected app icon",
                                                    tint = SameBeatColors.Background,
                                                    modifier = Modifier.size(11.dp)
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        text = iconStyle.displayName,
                                        color = if (selected) SameBeatColors.AuroraCyan else SameBeatColors.PrimaryText,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        Text(
                            text = "Optional — independent from your UI theme. Each icon also updates your cold-start splash screen. Your launcher may take a moment to refresh.",
                            color = SameBeatColors.SecondaryText,
                            fontSize = 11.5.sp,
                            lineHeight = 15.5.sp
                        )
                    }
                }
            }

            // 2) Playback & Audio
            item {
                SettingsSectionCard(
                    title = "Playback & Audio",
                    icon = Icons.Rounded.GraphicEq,
                    badge = if (equalizerSummary != "Off") equalizerSummary else null
                ) {
                    SettingsNavRow(
                        icon = Icons.Rounded.GraphicEq,
                        iconTint = if (equalizerSummary != "Off") SameBeatColors.AuroraEmerald else SameBeatColors.AuroraCyan,
                        title = "Equalizer",
                        subtitle = if (equalizerSummary != "Off") "$equalizerSummary • Active" else "Off • 5-band EQ & Bass Boost",
                        valueText = equalizerSummary,
                        valueHighlighted = equalizerSummary != "Off",
                        onClick = onOpenEqualizer
                    )
                    HorizontalDivider(color = SameBeatColors.BorderSubtle.copy(alpha = 0.65f))

                    SettingsNavRow(
                        icon = Icons.Rounded.Bedtime,
                        iconTint = if (sleepTimerState.isActive) SameBeatColors.AuroraLavender else SameBeatColors.AuroraCyan,
                        title = "Sleep timer",
                        subtitle = if (sleepTimerState.isActive) "Pauses playback automatically" else "Pause after timer or end of track",
                        valueText = sleepTimerState.compactLabel(),
                        valueHighlighted = sleepTimerState.isActive,
                        onClick = { showSleepTimerSheet = true }
                    )
                    HorizontalDivider(color = SameBeatColors.BorderSubtle.copy(alpha = 0.65f))

                    SettingsToggleRow(
                        title = "Audio quality (Data saver)",
                        subtitle = if (preferences.dataSaver) "Data saver ON • lower-bitrate audio" else "High quality audio streaming",
                        checked = preferences.dataSaver,
                        onCheckedChange = { v -> onUpdatePreferences { it.copy(dataSaver = v) } }
                    )
                    HorizontalDivider(color = SameBeatColors.BorderSubtle.copy(alpha = 0.65f))

                    SettingsToggleRow(
                        title = "Remote mode",
                        subtitle = "Control rooms without playing audio locally",
                        checked = preferences.remoteMode,
                        onCheckedChange = { v -> onUpdatePreferences { it.copy(remoteMode = v) } }
                    )
                    HorizontalDivider(color = SameBeatColors.BorderSubtle.copy(alpha = 0.65f))

                    SettingsToggleRow(
                        title = "Automatic resync",
                        subtitle = "Correct playback drift using Firebase server time",
                        checked = preferences.autoResync,
                        onCheckedChange = { v -> onUpdatePreferences { it.copy(autoResync = v) } }
                    )

                    if (preferences.autoResync) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp, bottom = 6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Tolerated gap",
                                    color = SameBeatColors.PrimaryText,
                                    fontSize = 13.5.sp,
                                    maxLines = 1
                                )
                                Text(
                                    text = String.format("%.1fs", preferences.toleratedGapSec),
                                    color = SameBeatColors.AuroraCyan,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                            }
                            Slider(
                                value = preferences.toleratedGapSec,
                                onValueChange = { raw ->
                                    val snapped = ((raw * 2f).roundToInt() / 2f).coerceIn(0.5f, 5.0f)
                                    onUpdatePreferences { it.copy(toleratedGapSec = snapped) }
                                },
                                valueRange = 0.5f..5.0f,
                                steps = 8,
                                colors = SliderDefaults.colors(
                                    thumbColor = SameBeatColors.AuroraCyan,
                                    activeTrackColor = SameBeatColors.AuroraCyan,
                                    inactiveTrackColor = SameBeatColors.ElevatedSurface
                                )
                            )
                        }
                    }

                    HorizontalDivider(color = SameBeatColors.BorderSubtle.copy(alpha = 0.65f))
                    SettingsNavRow(
                        icon = Icons.Rounded.Language,
                        iconTint = SameBeatColors.AuroraLavender,
                        title = "Language",
                        subtitle = "App & catalog preference",
                        valueText = preferences.language,
                        valueHighlighted = false,
                        onClick = { showLanguagePicker = true }
                    )
                }
            }

            // 3) Lyrics
            item {
                SettingsSectionCard(
                    title = "Lyrics",
                    icon = Icons.Rounded.Lyrics,
                    badge = if (preferences.karaokeSweepEnabled) "Word Sync" else "Line Sync"
                ) {
                    Text(
                        text = "Default provider",
                        color = SameBeatColors.PrimaryText,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        com.listen.samebeat.data.lyrics.LyricsProvider.entries.forEach { provider ->
                            val selected = preferences.defaultLyricsProvider == provider.name
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(
                                        if (selected) SameBeatColors.AuroraCyan.copy(alpha = 0.18f)
                                        else SameBeatColors.ElevatedSurface
                                    )
                                    .border(
                                        1.dp,
                                        if (selected) SameBeatColors.AuroraCyan else SameBeatColors.BorderSubtle,
                                        RoundedCornerShape(999.dp)
                                    )
                                    .clickable {
                                        onUpdatePreferences { it.copy(defaultLyricsProvider = provider.name) }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = provider.label,
                                    color = if (selected) SameBeatColors.AuroraCyan else SameBeatColors.SecondaryText,
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 10.dp),
                        color = SameBeatColors.BorderSubtle.copy(alpha = 0.65f)
                    )

                    SettingsToggleRow(
                        title = "Word-by-word karaoke sweep",
                        subtitle = "Uses real word timing when available",
                        checked = preferences.karaokeSweepEnabled,
                        onCheckedChange = { enabled ->
                            onUpdatePreferences { it.copy(karaokeSweepEnabled = enabled) }
                        }
                    )

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 10.dp),
                        color = SameBeatColors.BorderSubtle.copy(alpha = 0.65f)
                    )

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Lyrics text size",
                                color = SameBeatColors.PrimaryText,
                                fontSize = 14.sp,
                                maxLines = 1
                            )
                            Text(
                                text = com.listen.samebeat.data.model.LyricsFontScaleUtils.labelFor(preferences.lyricsFontScale),
                                color = SameBeatColors.AuroraCyan,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }
                        Slider(
                            value = preferences.lyricsFontScale,
                            onValueChange = { raw ->
                                val snapped = com.listen.samebeat.data.model.LyricsFontScaleUtils.snap(raw)
                                onUpdatePreferences { it.copy(lyricsFontScale = snapped) }
                            },
                            valueRange = com.listen.samebeat.data.model.LyricsFontScaleUtils.MIN_SCALE..
                                com.listen.samebeat.data.model.LyricsFontScaleUtils.MAX_SCALE,
                            steps = 8,
                            colors = SliderDefaults.colors(
                                thumbColor = SameBeatColors.AuroraCyan,
                                activeTrackColor = SameBeatColors.AuroraCyan,
                                inactiveTrackColor = SameBeatColors.ElevatedSurface
                            )
                        )
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 8.dp),
                        color = SameBeatColors.BorderSubtle.copy(alpha = 0.65f)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Lyrics,
                            contentDescription = null,
                            tint = SameBeatColors.AuroraLavender,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Offline Romanization (Aa) & ±0.5s sync nudge are available directly inside the Lyrics sheet.",
                            color = SameBeatColors.SecondaryText,
                            fontSize = 12.sp
                        )
                    }
                }
            }

            // 4) Downloads & Storage (summary card + drill-in sheet)
            if (storageSummary != null) {
                item {
                    val activeVol = if (preferences.downloadStorageType == com.listen.samebeat.data.model.DownloadStorageType.SD_CARD &&
                        storageSummary.sdCard.available
                    ) storageSummary.sdCard else storageSummary.internal
                    val usedText = com.listen.samebeat.data.download.DownloadStorageHelper.formatBytes(storageSummary.totalUsedBytes)
                    val freeText = com.listen.samebeat.data.download.DownloadStorageHelper.formatBytes(activeVol.freeBytes)
                    val storageRatio = remember(storageSummary.totalUsedBytes, activeVol.freeBytes) {
                        val denom = (storageSummary.totalUsedBytes + activeVol.freeBytes).coerceAtLeast(1L)
                        (storageSummary.totalUsedBytes.toFloat() / denom.toFloat()).coerceIn(0f, 1f)
                    }

                    SettingsSectionCard(
                        title = "Downloads & Storage",
                        icon = Icons.Rounded.Download,
                        badge = com.listen.samebeat.data.download.DownloadStorageHelper.formatBytes(storageSummary.totalUsedBytes)
                    ) {
                        SettingsNavRow(
                            icon = Icons.Rounded.Download,
                            iconTint = SameBeatColors.AuroraEmerald,
                            title = "Manage Downloads & Storage",
                            subtitle = buildString {
                                append(activeVol.label)
                                if (preferences.downloadWifiOnly) append(" • Wi-Fi only")
                                if (preferences.smartDownloadsEnabled) append(" • Smart")
                                else if (preferences.autoDownloadRecentlyPlayed) append(" • Recent")
                            },
                            valueText = usedText,
                            valueHighlighted = storageSummary.totalUsedBytes > 0L,
                            onClick = { showDownloadsSheet = true }
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        // Live storage usage bar
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(SameBeatColors.ElevatedSurface)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(storageRatio.coerceAtLeast(if (storageSummary.totalUsedBytes > 0L) 0.04f else 0f))
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(
                                        Brush.horizontalGradient(
                                            listOf(
                                                SameBeatColors.AuroraCyan,
                                                SameBeatColors.AuroraEmerald,
                                                SameBeatColors.AuroraLavender
                                            )
                                        )
                                    )
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "$usedText used by SameBeat",
                                color = SameBeatColors.AuroraCyan,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1
                            )
                            Text(
                                text = "$freeText free",
                                color = SameBeatColors.SecondaryText,
                                fontSize = 11.5.sp,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            // 5) Rooms & Notifications
            item {
                SettingsSectionCard(
                    title = "Rooms & Notifications",
                    icon = Icons.Rounded.Notifications
                ) {
                    SettingsToggleRow(
                        title = "Playback notification",
                        subtitle = "Colorized lock-screen & shade media controls",
                        checked = preferences.playbackNotification,
                        onCheckedChange = { v -> onUpdatePreferences { it.copy(playbackNotification = v) } }
                    )
                    SettingsToggleRow(
                        title = "Guests join in remote mode",
                        subtitle = "Default for rooms you host",
                        checked = preferences.defaultGuestsRemote,
                        onCheckedChange = { v ->
                            onSaveHostSettings(
                                HostSettings(
                                    guestsJoinRemote = v,
                                    signInRequired = preferences.defaultSignInRequired,
                                    skipUnavailableTracks = preferences.defaultSkipUnavailable
                                )
                            )
                        }
                    )
                    SettingsToggleRow(
                        title = "Sign-in required",
                        subtitle = "Block anonymous guests from joining your rooms",
                        checked = preferences.defaultSignInRequired,
                        onCheckedChange = { v ->
                            onSaveHostSettings(
                                HostSettings(
                                    guestsJoinRemote = preferences.defaultGuestsRemote,
                                    signInRequired = v,
                                    skipUnavailableTracks = preferences.defaultSkipUnavailable
                                )
                            )
                        }
                    )
                    SettingsToggleRow(
                        title = "Skip unavailable tracks",
                        subtitle = "Automatically jump to the next song on stream errors",
                        checked = preferences.defaultSkipUnavailable,
                        onCheckedChange = { v ->
                            onSaveHostSettings(
                                HostSettings(
                                    guestsJoinRemote = preferences.defaultGuestsRemote,
                                    signInRequired = preferences.defaultSignInRequired,
                                    skipUnavailableTracks = v
                                )
                            )
                        }
                    )
                }
            }

            item {
                SettingsSectionCard(
                    title = "Background Audio Reliability",
                    icon = Icons.Rounded.BatteryChargingFull,
                    badge = if (isBatteryExempt) "Unrestricted" else "Check"
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(SameBeatColors.ElevatedSurface)
                            .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(14.dp))
                            .clickable { launchBatteryOptimizationIntent(context) }
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isBatteryExempt) SameBeatColors.AuroraEmerald.copy(alpha = 0.18f)
                                    else SameBeatColors.AuroraCyan.copy(alpha = 0.18f)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.BatteryChargingFull,
                                contentDescription = null,
                                tint = if (isBatteryExempt) SameBeatColors.AuroraEmerald else SameBeatColors.AuroraCyan,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Battery optimization exemption",
                                color = SameBeatColors.PrimaryText,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (isBatteryExempt) {
                                    "Unrestricted — screen-off audio protected"
                                } else {
                                    "Tap to keep screen-off audio alive on Android 8.1+"
                                },
                                color = if (isBatteryExempt) SameBeatColors.AuroraEmerald else SameBeatColors.SecondaryText,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }

            // Compact Toggleable Playback Diagnostics Panel
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(SameBeatColors.SurfaceCard)
                        .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(20.dp))
                        .padding(16.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showDiagnosticsExpanded = !showDiagnosticsExpanded },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(SameBeatColors.ElevatedSurface)
                                .border(1.dp, SameBeatColors.CyanBorder, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.GraphicEq,
                                contentDescription = null,
                                tint = SameBeatColors.AuroraCyan,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Playback Diagnostics",
                                color = SameBeatColors.PrimaryText,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                            Text(
                                text = "${playbackDiagnostics.exoStateLabel} • ${playbackDiagnostics.activeClient}",
                                color = if (playbackDiagnostics.isPlaying) SameBeatColors.AuroraEmerald else SameBeatColors.SecondaryText,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(
                            imageVector = if (showDiagnosticsExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = "Toggle Diagnostics",
                            tint = SameBeatColors.SecondaryText
                        )
                    }

                    if (showDiagnosticsExpanded) {
                        Spacer(modifier = Modifier.height(12.dp))
                        HorizontalDivider(color = SameBeatColors.BorderSubtle, thickness = 1.dp)
                        Spacer(modifier = Modifier.height(10.dp))

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            DiagnosticRow(
                                label = "ExoPlayer State",
                                value = buildString {
                                    append(playbackDiagnostics.exoStateLabel)
                                    if (playbackDiagnostics.isBuffering) append(" (Buffering)")
                                },
                                highlight = playbackDiagnostics.exoStateLabel == "READY"
                            )
                            DiagnosticRow(
                                label = "Playing | Vol | Remote",
                                value = "${playbackDiagnostics.isPlaying} | ${String.format("%.2f", playbackDiagnostics.volume)} | ${playbackDiagnostics.remoteMode}"
                            )
                            DiagnosticRow(
                                label = "Audio Track Active",
                                value = if (playbackDiagnostics.audioTrackSelected) "Yes" else "No",
                                highlight = playbackDiagnostics.audioTrackSelected
                            )
                            DiagnosticRow(
                                label = "Exo vs Room Sync",
                                value = "${formatTimeMs(playbackDiagnostics.exoPositionMs)} vs ${formatTimeMs(playbackDiagnostics.roomSyncPositionMs)}"
                            )
                            DiagnosticRow(
                                label = "Active Client",
                                value = playbackDiagnostics.activeClient
                            )
                            DiagnosticRow(
                                label = "MIME / Codec",
                                value = playbackDiagnostics.mimeType
                            )
                            DiagnosticRow(
                                label = "Last Probe HTTP",
                                value = playbackDiagnostics.lastProbeHttpCode?.toString() ?: "N/A",
                                highlight = playbackDiagnostics.lastProbeHttpCode in setOf(200, 206)
                            )
                            if (playbackDiagnostics.lastResolveMs != null) {
                                DiagnosticRow(
                                    label = "Resolve / Probe",
                                    value = "${playbackDiagnostics.lastResolveMs}ms / ${playbackDiagnostics.lastProbeMs ?: 0}ms",
                                    highlight = playbackDiagnostics.lastResolveMs <= 3_000L
                                )
                            }
                            if (!playbackDiagnostics.clientTimingBreakdown.isNullOrBlank()) {
                                DiagnosticRow(
                                    label = "Client Timings",
                                    value = playbackDiagnostics.clientTimingBreakdown
                                )
                            }
                            if (!playbackDiagnostics.lastChunkError.isNullOrBlank()) {
                                DiagnosticRow(
                                    label = "Last Chunk Error",
                                    value = playbackDiagnostics.lastChunkError,
                                    isError = true
                                )
                            }
                            DiagnosticRow(
                                label = "Last Error",
                                value = playbackDiagnostics.lastPlaybackError ?: "None",
                                isError = !playbackDiagnostics.lastPlaybackError.isNullOrBlank()
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        OutlinedButton(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(
                                    ClipData.newPlainText(
                                        "SameBeat Diagnostics",
                                        playbackDiagnostics.toClipboardSummary()
                                    )
                                )
                                Toast.makeText(context, "Playback diagnostics copied", Toast.LENGTH_SHORT).show()
                            },
                            shape = RoundedCornerShape(12.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, SameBeatColors.CyanBorder),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = null,
                                tint = SameBeatColors.AuroraCyan,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Copy Diagnostics",
                                color = SameBeatColors.AuroraCyan,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }

            // 6) About
            item {
                SettingsSectionCard(
                    title = "About",
                    icon = Icons.Rounded.Info,
                    badge = "v${com.listen.samebeat.BuildConfig.VERSION_NAME}"
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "SameBeat is a fast, private solo-first music player built for everyday listening — with real-time Listen Together rooms, offline downloads, and word-synced lyrics.",
                            color = SameBeatColors.PrimaryText,
                            fontSize = 13.5.sp,
                            lineHeight = 19.sp
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(SameBeatColors.ElevatedSurface)
                                .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(12.dp))
                                .padding(horizontal = 11.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(9.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Shield,
                                contentDescription = null,
                                tint = SameBeatColors.AuroraEmerald,
                                modifier = Modifier
                                    .padding(top = 1.dp)
                                    .size(16.dp)
                            )
                            Text(
                                text = "Privacy first: connected account cookies stay strictly on this device and are never uploaded to Firebase or shared with room members.",
                                color = SameBeatColors.SecondaryText,
                                fontSize = 12.sp,
                                lineHeight = 17.sp
                            )
                        }
                        HorizontalDivider(color = SameBeatColors.BorderSubtle.copy(alpha = 0.7f))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/jubayer00j/SameBeat"))
                                        )
                                    }
                                }
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Built by Jubayer Hossain",
                                    color = SameBeatColors.PrimaryText,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                                Text(
                                    text = "github.com/jubayer00j/SameBeat • Audio-only • Open source",
                                    color = SameBeatColors.SecondaryText,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                imageVector = Icons.Rounded.OpenInNew,
                                contentDescription = "Open repository",
                                tint = SameBeatColors.AuroraCyan,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(24.dp)) }
        }
    }

    if (showDownloadsSheet && storageSummary != null) {
        DownloadsAndStorageBottomSheet(
            preferences = preferences,
            storageSummary = storageSummary,
            onSetDownloadStorageType = onSetDownloadStorageType,
            onUpdatePreferences = onUpdatePreferences,
            onTriggerAutoDownloads = onTriggerAutoDownloads,
            onRequestClearAll = { showClearDownloadsConfirm = true },
            onDismiss = { showDownloadsSheet = false }
        )
    }

    if (showClearDownloadsConfirm) {
        val freedLabel = com.listen.samebeat.data.download.DownloadStorageHelper.formatBytes(
            storageSummary?.totalUsedBytes ?: 0L
        )
        AlertDialog(
            onDismissRequest = { showClearDownloadsConfirm = false },
            containerColor = SameBeatColors.DialogSurface,
            titleContentColor = SameBeatColors.PrimaryText,
            textContentColor = SameBeatColors.SecondaryText,
            title = { Text("Clear all downloads?", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "This deletes all offline audio files downloaded by SameBeat from Internal storage " +
                        "and SD Card and frees $freedLabel."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearDownloadsConfirm = false
                        onClearAllDownloads()
                    }
                ) {
                    Text("Clear ($freedLabel)", color = SameBeatColors.DangerCoral, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDownloadsConfirm = false }) {
                    Text("Cancel", color = SameBeatColors.SecondaryText)
                }
            }
        )
    }

    if (showSleepTimerSheet) {
        com.listen.samebeat.ui.components.SleepTimerBottomSheet(
            state = sleepTimerState,
            onSelectMinutes = onSetSleepTimerMinutes,
            onSelectEndOfTrack = onSetSleepTimerEndOfTrack,
            onTurnOff = onCancelSleepTimer,
            onDismiss = { showSleepTimerSheet = false }
        )
    }

    if (showLanguagePicker) {
        val languages = listOf("English", "Bengali (বাংলা)", "Hindi (हिन्दी)", "Spanish", "Japanese")
        AlertDialog(
            onDismissRequest = { showLanguagePicker = false },
            containerColor = SameBeatColors.DialogSurface,
            title = {
                com.listen.samebeat.ui.components.ForceDarkDialogSystemBars()
                Text("App Language", color = SameBeatColors.PrimaryText)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    languages.forEach { lang ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    onUpdatePreferences { it.copy(language = lang) }
                                    showLanguagePicker = false
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = lang,
                                color = if (lang == preferences.language) SameBeatColors.AuroraCyan else SameBeatColors.PrimaryText,
                                fontWeight = if (lang == preferences.language) FontWeight.Bold else FontWeight.Normal,
                                modifier = Modifier.weight(1f)
                            )
                            if (lang == preferences.language) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = SameBeatColors.AuroraCyan,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showLanguagePicker = false }) {
                    Text("Close", color = SameBeatColors.AuroraCyan)
                }
            }
        )
    }
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    badge: String? = null,
    content: @Composable () -> Unit
) {
    val themeTokens = LocalSameBeatTheme.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .sameBeatCardSurface(RoundedCornerShape(18.dp), themeTokens)
            .padding(horizontal = 15.dp, vertical = 14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (icon != null) {
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(SameBeatColors.AuroraCyan.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = SameBeatColors.AuroraCyan,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
            Text(
                text = title,
                color = SameBeatColors.AuroraCyan,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (!badge.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(SameBeatColors.ElevatedSurface)
                        .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(999.dp))
                        .padding(horizontal = 8.dp, vertical = 2.5.dp)
                ) {
                    Text(
                        text = badge,
                        color = SameBeatColors.SecondaryText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        content()
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = SameBeatColors.PrimaryText,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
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
                uncheckedTrackColor = SameBeatColors.ElevatedSurface
            )
        )
    }
}

@Composable
private fun DiagnosticRow(
    label: String,
    value: String,
    highlight: Boolean = false,
    isError: Boolean = false
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            color = SameBeatColors.SecondaryText,
            fontSize = 12.sp,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(end = 10.dp)
        )
        Text(
            text = value,
            color = when {
                isError -> SameBeatColors.DangerCoral
                highlight -> SameBeatColors.AuroraEmerald
                else -> SameBeatColors.PrimaryText
            },
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = if (highlight || isError) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun launchBatteryOptimizationIntent(context: Context) {
    val directIntent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
        data = Uri.parse("package:${context.packageName}")
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    try {
        context.startActivity(directIntent)
    } catch (_: Exception) {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
        }
    }
}

@Composable
private fun SettingsNavRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    valueText: String,
    valueHighlighted: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(iconTint.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(18.dp)
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = SameBeatColors.PrimaryText,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    color = SameBeatColors.SecondaryText,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        if (valueText.isNotBlank()) {
            Text(
                text = valueText,
                color = if (valueHighlighted) iconTint else SameBeatColors.SecondaryText,
                fontSize = 12.5.sp,
                fontWeight = if (valueHighlighted) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1
            )
            Spacer(modifier = Modifier.width(4.dp))
        }
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = SameBeatColors.SecondaryText,
            modifier = Modifier.size(18.dp)
        )
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun DownloadsAndStorageBottomSheet(
    preferences: UserPreferences,
    storageSummary: com.listen.samebeat.data.download.StorageSummary,
    onSetDownloadStorageType: (com.listen.samebeat.data.model.DownloadStorageType) -> Unit,
    onUpdatePreferences: ((UserPreferences) -> UserPreferences) -> Unit,
    onTriggerAutoDownloads: () -> Unit,
    onRequestClearAll: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val internalSelected = preferences.downloadStorageType == com.listen.samebeat.data.model.DownloadStorageType.INTERNAL
    val sdSelected = preferences.downloadStorageType == com.listen.samebeat.data.model.DownloadStorageType.SD_CARD
    val sdAvailable = storageSummary.sdCard.available
    val sdWarning = sdSelected && !sdAvailable
    val activeVol = if (sdSelected && sdAvailable) storageSummary.sdCard else storageSummary.internal
    val usedText = com.listen.samebeat.data.download.DownloadStorageHelper.formatBytes(storageSummary.totalUsedBytes)
    val freeText = com.listen.samebeat.data.download.DownloadStorageHelper.formatBytes(activeVol.freeBytes)
    val denom = (storageSummary.totalUsedBytes + activeVol.freeBytes).coerceAtLeast(1L)
    val usedRatio = (storageSummary.totalUsedBytes.toFloat() / denom.toFloat()).coerceIn(0f, 1f)

    androidx.compose.material3.ModalBottomSheet(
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
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .padding(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Downloads & Storage",
                color = SameBeatColors.PrimaryText,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )

            // Live storage usage bar
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(SameBeatColors.ElevatedSurface)
                    .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(16.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "$usedText used",
                        color = SameBeatColors.AuroraCyan,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "$freeText free on ${activeVol.label}",
                        color = SameBeatColors.SecondaryText,
                        fontSize = 12.5.sp
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(SameBeatColors.SurfaceCard)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(usedRatio.coerceAtLeast(if (storageSummary.totalUsedBytes > 0L) 0.04f else 0f))
                            .height(8.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(
                                Brush.horizontalGradient(
                                    listOf(
                                        SameBeatColors.AuroraCyan,
                                        SameBeatColors.AuroraEmerald,
                                        SameBeatColors.AuroraLavender
                                    )
                                )
                            )
                    )
                }
            }

            // Storage Location Picker (Internal vs SD Card)
            Text(
                text = "Download location",
                color = SameBeatColors.PrimaryText,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (internalSelected) SameBeatColors.AuroraCyan.copy(alpha = 0.14f)
                        else SameBeatColors.ElevatedSurface
                    )
                    .border(
                        1.dp,
                        if (internalSelected) SameBeatColors.AuroraCyan else SameBeatColors.BorderSubtle,
                        RoundedCornerShape(12.dp)
                    )
                    .clickable {
                        onSetDownloadStorageType(com.listen.samebeat.data.model.DownloadStorageType.INTERNAL)
                    }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = com.listen.samebeat.data.download.DownloadStorageHelper.formatVolumeLabel(storageSummary.internal),
                        color = SameBeatColors.PrimaryText,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                    Text(
                        text = "Default app storage",
                        color = SameBeatColors.SecondaryText,
                        fontSize = 11.5.sp,
                        maxLines = 1
                    )
                }
                if (internalSelected) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = "Selected",
                        tint = SameBeatColors.AuroraCyan,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        when {
                            sdWarning -> SameBeatColors.DangerCoral.copy(alpha = 0.14f)
                            sdSelected && sdAvailable -> SameBeatColors.AuroraCyan.copy(alpha = 0.14f)
                            else -> SameBeatColors.ElevatedSurface
                        }
                    )
                    .border(
                        1.dp,
                        when {
                            sdWarning -> SameBeatColors.DangerCoral
                            sdSelected && sdAvailable -> SameBeatColors.AuroraCyan
                            else -> SameBeatColors.BorderSubtle
                        },
                        RoundedCornerShape(12.dp)
                    )
                    .clickable(enabled = sdAvailable) {
                        onSetDownloadStorageType(com.listen.samebeat.data.model.DownloadStorageType.SD_CARD)
                    }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = com.listen.samebeat.data.download.DownloadStorageHelper.formatVolumeLabel(storageSummary.sdCard),
                        color = when {
                            sdWarning -> SameBeatColors.DangerCoral
                            sdAvailable -> SameBeatColors.PrimaryText
                            else -> SameBeatColors.SecondaryText
                        },
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                    Text(
                        text = when {
                            sdWarning -> "Selected storage unavailable — insert SD card or switch to Internal"
                            sdAvailable -> "External removable storage"
                            else -> "Insert a mounted SD card to use"
                        },
                        color = if (sdWarning) SameBeatColors.DangerCoral else SameBeatColors.SecondaryText,
                        fontSize = 11.5.sp,
                        maxLines = 2
                    )
                }
                if (sdSelected && sdAvailable) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = "Selected",
                        tint = SameBeatColors.AuroraCyan,
                        modifier = Modifier.size(18.dp)
                    )
                } else if (sdWarning) {
                    Icon(
                        imageVector = Icons.Rounded.Warning,
                        contentDescription = "SD Card unavailable",
                        tint = SameBeatColors.DangerCoral,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            HorizontalDivider(color = SameBeatColors.BorderSubtle)

            // Download over Wi-Fi only
            SettingsToggleRow(
                title = "Download over Wi-Fi only",
                subtitle = "Prevent audio downloads on mobile data",
                checked = preferences.downloadWifiOnly,
                onCheckedChange = { v -> onUpdatePreferences { it.copy(downloadWifiOnly = v) } }
            )

            HorizontalDivider(color = SameBeatColors.BorderSubtle.copy(alpha = 0.65f))

            // Recently played auto-download + cap selector
            SettingsToggleRow(
                title = "Recently played songs",
                subtitle = "Auto-download up to ${preferences.autoDownloadRecentCap} recent tracks & prune oldest",
                checked = preferences.autoDownloadRecentlyPlayed,
                onCheckedChange = { v ->
                    onUpdatePreferences { it.copy(autoDownloadRecentlyPlayed = v) }
                    if (v) onTriggerAutoDownloads()
                }
            )
            if (preferences.autoDownloadRecentlyPlayed) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(25, 50, 100, 200).forEach { cap ->
                        val selected = preferences.autoDownloadRecentCap == cap
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(999.dp))
                                .background(
                                    if (selected) SameBeatColors.AuroraCyan.copy(alpha = 0.18f)
                                    else SameBeatColors.ElevatedSurface
                                )
                                .border(
                                    1.dp,
                                    if (selected) SameBeatColors.AuroraCyan else SameBeatColors.BorderSubtle,
                                    RoundedCornerShape(999.dp)
                                )
                                .clickable {
                                    onUpdatePreferences { it.copy(autoDownloadRecentCap = cap) }
                                    onTriggerAutoDownloads()
                                }
                                .padding(vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "$cap songs",
                                color = if (selected) SameBeatColors.AuroraCyan else SameBeatColors.SecondaryText,
                                fontSize = 11.5.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = SameBeatColors.BorderSubtle.copy(alpha = 0.65f))

            // Smart downloads
            SettingsToggleRow(
                title = "Smart downloads",
                subtitle = "Auto-cache top Recently Played & Liked songs on Wi-Fi (${preferences.smartDownloadBudgetMb} MB cap; never deletes manual downloads)",
                checked = preferences.smartDownloadsEnabled,
                onCheckedChange = { v ->
                    onUpdatePreferences { it.copy(smartDownloadsEnabled = v) }
                    if (v) onTriggerAutoDownloads()
                }
            )

            HorizontalDivider(color = SameBeatColors.BorderSubtle)

            // Clear downloads button
            OutlinedButton(
                onClick = onRequestClearAll,
                enabled = storageSummary.totalUsedBytes > 0L,
                shape = RoundedCornerShape(14.dp),
                border = androidx.compose.foundation.BorderStroke(
                    1.dp,
                    if (storageSummary.totalUsedBytes > 0L) SameBeatColors.DangerCoral.copy(alpha = 0.65f)
                    else SameBeatColors.BorderSubtle
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = if (storageSummary.totalUsedBytes > 0L) "Clear downloads ($usedText)" else "No downloads to clear",
                    color = if (storageSummary.totalUsedBytes > 0L) SameBeatColors.DangerCoral else SameBeatColors.SecondaryText,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}
