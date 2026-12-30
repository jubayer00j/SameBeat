package com.listen.samebeat.ui.components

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
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import com.listen.samebeat.data.model.MusicNotificationItem
import com.listen.samebeat.data.model.YtMusicStatus
import com.listen.samebeat.ui.theme.SameBeatColors

data class MusicNotificationsUiState(
    val items: List<MusicNotificationItem> = emptyList(),
    val isLoading: Boolean = false,
    val error: String? = null,
    val hasUnread: Boolean = false
)

/**
 * Midnight Aurora activity notifications inbox sheet fetched strictly on-device
 * using the user's private encrypted music account cookies.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MusicNotificationsSheet(
    uiState: MusicNotificationsUiState,
    ytMusicStatus: YtMusicStatus,
    imageLoader: ImageLoader,
    onRefresh: () -> Unit,
    onConnectAccount: () -> Unit,
    onItemClick: (MusicNotificationItem) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SameBeatColors.SheetSurface,
        contentColor = SameBeatColors.PrimaryText
    ) {
        ForceDarkDialogSystemBars()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 280.dp, max = 560.dp)
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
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
                            imageVector = Icons.Rounded.Notifications,
                            contentDescription = null,
                            tint = SameBeatColors.AuroraCyan,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "Notifications",
                            color = SameBeatColors.PrimaryText,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                        Text(
                            text = "New releases & artist updates",
                            color = SameBeatColors.SecondaryText,
                            fontSize = 11.5.sp,
                            maxLines = 1
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (ytMusicStatus == YtMusicStatus.CONNECTED) {
                        IconButton(onClick = onRefresh, modifier = Modifier.size(34.dp)) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Refresh notifications",
                                tint = SameBeatColors.AuroraCyan,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close",
                            tint = SameBeatColors.SecondaryText,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            when {
                ytMusicStatus != YtMusicStatus.CONNECTED -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(SameBeatColors.ElevatedSurface)
                            .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(18.dp))
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = if (ytMusicStatus == YtMusicStatus.EXPIRED) {
                                "Music account session expired"
                            } else {
                                "Connect your music account"
                            },
                            color = SameBeatColors.PrimaryText,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Sign in privately on-device to see new releases and updates from artists you follow.",
                            color = SameBeatColors.SecondaryText,
                            fontSize = 12.5.sp
                        )
                        Button(
                            onClick = {
                                onDismiss()
                                onConnectAccount()
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = SameBeatColors.AuroraCyan,
                                contentColor = SameBeatColors.Background
                            ),
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Text(
                                text = if (ytMusicStatus == YtMusicStatus.EXPIRED) "Reconnect" else "Connect Account",
                                color = SameBeatColors.Background,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(18.dp))
                }

                uiState.isLoading && uiState.items.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            color = SameBeatColors.AuroraCyan,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                }

                uiState.items.isEmpty() -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(SameBeatColors.ElevatedSurface)
                            .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(18.dp))
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = uiState.error ?: "You're all caught up",
                            color = SameBeatColors.PrimaryText,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "New releases and channel updates will appear here.",
                            color = SameBeatColors.SecondaryText,
                            fontSize = 12.5.sp
                        )
                    }
                    Spacer(modifier = Modifier.height(18.dp))
                }

                else -> {
                    PullToRefreshBox(
                        isRefreshing = uiState.isLoading,
                        onRefresh = onRefresh,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        LazyColumn(
                            contentPadding = PaddingValues(bottom = 18.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(uiState.items, key = { it.id }) { item ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(SameBeatColors.ElevatedSurface)
                                        .border(
                                            1.dp,
                                            if (item.isUnread) SameBeatColors.CyanBorder else SameBeatColors.BorderSubtle,
                                            RoundedCornerShape(16.dp)
                                        )
                                        .clickable {
                                            onDismiss()
                                            onItemClick(item)
                                        }
                                        .padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    SameBeatArtwork(
                                        url = item.thumbUrl,
                                        contentDescription = item.title,
                                        imageLoader = imageLoader,
                                        cornerRadius = 10.dp,
                                        modifier = Modifier.size(48.dp)
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.title,
                                            color = SameBeatColors.PrimaryText,
                                            fontSize = 13.5.sp,
                                            fontWeight = if (item.isUnread) FontWeight.Bold else FontWeight.Medium,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (item.timeText.isNotBlank()) {
                                            Spacer(modifier = Modifier.height(3.dp))
                                            Text(
                                                text = item.timeText,
                                                color = SameBeatColors.SecondaryText,
                                                fontSize = 11.5.sp,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                    if (item.isUnread) {
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Box(
                                            modifier = Modifier
                                                .size(8.dp)
                                                .clip(CircleShape)
                                                .background(SameBeatColors.AuroraCyan)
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
