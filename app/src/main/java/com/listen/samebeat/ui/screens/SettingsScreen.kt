package com.listen.samebeat.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ExitToApp
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.ImageLoader
import com.listen.samebeat.data.model.HostSettings
import com.listen.samebeat.data.model.RoomState
import com.listen.samebeat.data.model.UserPreferences
import com.listen.samebeat.data.model.UserProfile
import com.listen.samebeat.data.model.YtMusicStatus
import com.listen.samebeat.ui.components.MemberAvatar
import com.listen.samebeat.ui.theme.SameBeatColors
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    userProfile: UserProfile,
    preferences: UserPreferences,
    ytMusicStatus: YtMusicStatus,
    activeRoom: RoomState?,
    isCustomEmojiFontLoaded: Boolean,
    imageLoader: ImageLoader,
    onBack: () -> Unit,
    onInviteFriends: (String) -> Unit,
    onLeaveRoom: () -> Unit,
    onUpdateDisplayName: (String) -> Unit,
    onOpenAuthModal: () -> Unit,
    onSignOut: () -> Unit,
    onConnectYouTubeMusic: () -> Unit,
    onDisconnectYouTubeMusic: () -> Unit,
    onUpdatePreferences: ((UserPreferences) -> UserPreferences) -> Unit,
    onSaveHostSettings: (HostSettings) -> Unit
) {
    val context = LocalContext.current
    var editableName by remember(userProfile.displayName) { mutableStateOf(userProfile.displayName) }
    var showLanguagePicker by remember { mutableStateOf(false) }

    val isBatteryExempt = remember(context) {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(SameBeatColors.Background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Top bar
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
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Contextual Top Quick Actions when inside an active room
            if (activeRoom != null) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Button(
                            onClick = { onInviteFriends(activeRoom.code) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = SameBeatColors.AmberGold,
                                contentColor = SameBeatColors.Background
                            ),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Share,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Invite friends",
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
                            border = androidx.compose.foundation.BorderStroke(1.dp, SameBeatColors.SunsetCoral.copy(alpha = 0.65f)),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ExitToApp,
                                contentDescription = null,
                                tint = SameBeatColors.SunsetCoral,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Leave room",
                                color = SameBeatColors.SunsetCoral,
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

            // Account Card
            item {
                SettingsSectionCard(title = "Account") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        MemberAvatar(
                            name = userProfile.displayName,
                            avatarUrl = userProfile.avatarUrl,
                            imageLoader = imageLoader,
                            size = 46.dp,
                            borderColor = SameBeatColors.AmberGold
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
                                text = if (userProfile.isAnonymous) "Upgrade anytime without losing rooms" else "Synced across devices",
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
                                containerColor = if (userProfile.isAnonymous) SameBeatColors.AmberGold else SameBeatColors.InputGlass,
                                contentColor = if (userProfile.isAnonymous) SameBeatColors.Background else SameBeatColors.PrimaryText
                            ),
                            shape = RoundedCornerShape(999.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            modifier = Modifier.height(36.dp)
                        ) {
                            Text(
                                text = if (userProfile.isAnonymous) "Sign In" else "Sign Out",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // Editable Display Name row
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(SameBeatColors.ElevatedSurface)
                            .border(1.dp, SameBeatColors.SubtleBorder, RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Display name",
                                color = SameBeatColors.SecondaryText,
                                fontSize = 11.sp,
                                maxLines = 1
                            )
                            BasicTextField(
                                value = editableName,
                                onValueChange = { if (it.length <= 28) editableName = it },
                                singleLine = true,
                                textStyle = TextStyle(
                                    color = SameBeatColors.PrimaryText,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                cursorBrush = SolidColor(SameBeatColors.AmberGold),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (editableName.trim() != userProfile.displayName && editableName.isNotBlank()) {
                            IconButton(
                                onClick = { onUpdateDisplayName(editableName) },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = "Save display name",
                                    tint = SameBeatColors.AmberGold
                                )
                            }
                        }
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 12.dp),
                        color = SameBeatColors.SubtleBorder
                    )

                    // Separate YouTube Music Connector Row (WebView + InnerTube, local encrypted cookies)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(SameBeatColors.ElevatedSurface),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.LibraryMusic,
                                contentDescription = null,
                                tint = SameBeatColors.SunsetCoral,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "YouTube Music",
                                    color = SameBeatColors.PrimaryText,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                val (statusText, statusColor) = when (ytMusicStatus) {
                                    YtMusicStatus.CONNECTED -> "Connected" to SameBeatColors.OnlineGreen
                                    YtMusicStatus.EXPIRED -> "Expired" to SameBeatColors.SunsetCoral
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
                                text = "Local encrypted cookies • No YTM app needed",
                                color = SameBeatColors.SecondaryText,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        when (ytMusicStatus) {
                            YtMusicStatus.CONNECTED -> TextButton(onClick = onDisconnectYouTubeMusic) {
                                Text("Disconnect", color = SameBeatColors.SunsetCoral, maxLines = 1, softWrap = false)
                            }
                            YtMusicStatus.EXPIRED -> TextButton(onClick = onConnectYouTubeMusic) {
                                Text("Reconnect", color = SameBeatColors.AmberGold, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                            }
                            YtMusicStatus.DISCONNECTED -> TextButton(onClick = onConnectYouTubeMusic) {
                                Text("Connect", color = SameBeatColors.AmberGold, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }

            // Preferences Card
            item {
                SettingsSectionCard(title = "Preferences") {
                    SettingsToggleRow(
                        title = "Remote mode",
                        subtitle = "Control rooms without playing audio locally",
                        checked = preferences.remoteMode,
                        onCheckedChange = { v -> onUpdatePreferences { it.copy(remoteMode = v) } }
                    )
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
                                    color = SameBeatColors.AmberGold,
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
                                    thumbColor = SameBeatColors.AmberGold,
                                    activeTrackColor = SameBeatColors.AmberGold,
                                    inactiveTrackColor = SameBeatColors.InputGlass
                                )
                            )
                        }
                    }

                    SettingsToggleRow(
                        title = "Data saver",
                        subtitle = "Prefer lower-bitrate audio streams on mobile data",
                        checked = preferences.dataSaver,
                        onCheckedChange = { v -> onUpdatePreferences { it.copy(dataSaver = v) } }
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { showLanguagePicker = true }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Language,
                            contentDescription = null,
                            tint = SameBeatColors.AmberGold,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "Language",
                            color = SameBeatColors.PrimaryText,
                            fontSize = 14.5.sp,
                            modifier = Modifier.weight(1f),
                            maxLines = 1
                        )
                        Text(
                            text = preferences.language,
                            color = SameBeatColors.SecondaryText,
                            fontSize = 13.5.sp,
                            maxLines = 1
                        )
                    }
                }
            }

            // Notifications & Hosting Card
            item {
                SettingsSectionCard(title = "Notifications & Hosting") {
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

            // Battery Optimization Helper Row (Android 8.1+ Screen-Off Audio Protection)
            item {
                SettingsSectionCard(title = "Background Audio Reliability") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(SameBeatColors.ElevatedSurface)
                            .clickable { launchBatteryOptimizationIntent(context) }
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isBatteryExempt) SameBeatColors.OnlineGreen.copy(alpha = 0.18f)
                                    else SameBeatColors.AmberGold.copy(alpha = 0.18f)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.BatteryChargingFull,
                                contentDescription = null,
                                tint = if (isBatteryExempt) SameBeatColors.OnlineGreen else SameBeatColors.AmberGold,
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
                                color = if (isBatteryExempt) SameBeatColors.OnlineGreen else SameBeatColors.SecondaryText,
                                fontSize = 12.sp
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = if (isCustomEmojiFontLoaded) {
                            "Chat Emoji Pack: Bundled WhatsApp Emoji Font active"
                        } else {
                            "Chat Emoji Pack: System fallback (drop whatsapp_emoji.ttf in res/font/ to enable)"
                        },
                        color = SameBeatColors.SecondaryText,
                        fontSize = 11.5.sp
                    )
                }
            }

            item { Spacer(modifier = Modifier.height(24.dp)) }
        }
    }

    if (showLanguagePicker) {
        val languages = listOf("English", "Bengali (বাংলা)", "Hindi (हिन्दी)", "Spanish", "Japanese")
        AlertDialog(
            onDismissRequest = { showLanguagePicker = false },
            containerColor = SameBeatColors.SurfaceCard,
            title = { Text("App Language", color = SameBeatColors.PrimaryText) },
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
                                color = if (lang == preferences.language) SameBeatColors.AmberGold else SameBeatColors.PrimaryText,
                                fontWeight = if (lang == preferences.language) FontWeight.Bold else FontWeight.Normal,
                                modifier = Modifier.weight(1f)
                            )
                            if (lang == preferences.language) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = SameBeatColors.AmberGold,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showLanguagePicker = false }) {
                    Text("Close", color = SameBeatColors.AmberGold)
                }
            }
        )
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(SameBeatColors.SurfaceCard)
            .border(1.dp, SameBeatColors.SubtleBorder, RoundedCornerShape(20.dp))
            .padding(16.dp)
    ) {
        Text(
            text = title,
            color = SameBeatColors.AmberGold,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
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
                checkedTrackColor = SameBeatColors.AmberGold,
                uncheckedThumbColor = SameBeatColors.SecondaryText,
                uncheckedTrackColor = SameBeatColors.InputGlass
            )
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
