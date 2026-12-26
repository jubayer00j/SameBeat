package com.listen.samebeat.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.TimerOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.listen.samebeat.playback.SleepTimerMath
import com.listen.samebeat.playback.SleepTimerMode
import com.listen.samebeat.playback.SleepTimerState
import com.listen.samebeat.ui.theme.SameBeatColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SleepTimerBottomSheet(
    state: SleepTimerState,
    onSelectMinutes: (Int) -> Unit,
    onSelectEndOfTrack: () -> Unit,
    onTurnOff: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SameBeatColors.SurfaceCard,
        contentColor = SameBeatColors.PrimaryText,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 6.dp)
                    .width(42.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(SameBeatColors.BorderSubtle)
            )
        }
    ) {
        ForceDarkDialogSystemBars()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(SameBeatColors.ElevatedSurface)
                        .border(
                            1.dp,
                            if (state.isActive) SameBeatColors.AuroraLavender else SameBeatColors.BorderSubtle,
                            CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Bedtime,
                        contentDescription = null,
                        tint = if (state.isActive) SameBeatColors.AuroraLavender else SameBeatColors.AuroraCyan,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Sleep timer",
                        color = SameBeatColors.PrimaryText,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                    Text(
                        text = if (state.isActive) {
                            "${state.settingsSubtitle()} • Pauses locally only"
                        } else {
                            "Pauses playback locally without affecting the room"
                        },
                        color = if (state.isActive) SameBeatColors.AuroraCyan else SameBeatColors.SecondaryText,
                        fontSize = 12.sp,
                        maxLines = 1
                    )
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close sleep timer",
                        tint = SameBeatColors.SecondaryText
                    )
                }
            }

            // Preset grid (2 columns x 3 rows: 5, 10, 15, 30, 45, 60 min)
            val rows = SleepTimerMath.PRESET_MINUTES.chunked(3)
            rows.forEach { rowPresets ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    rowPresets.forEach { minutes ->
                        val selected = (state.mode as? SleepTimerMode.Timed)?.durationMinutes == minutes
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(14.dp))
                                .background(
                                    if (selected) SameBeatColors.AuroraCyan.copy(alpha = 0.16f)
                                    else SameBeatColors.ElevatedSurface
                                )
                                .border(
                                    width = 1.dp,
                                    color = if (selected) SameBeatColors.AuroraCyan else SameBeatColors.BorderSubtle,
                                    shape = RoundedCornerShape(14.dp)
                                )
                                .clickable {
                                    onSelectMinutes(minutes)
                                    onDismiss()
                                }
                                .padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "$minutes min",
                                color = if (selected) SameBeatColors.AuroraCyan else SameBeatColors.PrimaryText,
                                fontSize = 13.5.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }

            // End of current track option
            val isEndOfTrack = state.mode is SleepTimerMode.EndOfTrack
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        if (isEndOfTrack) SameBeatColors.AuroraLavender.copy(alpha = 0.16f)
                        else SameBeatColors.ElevatedSurface
                    )
                    .border(
                        width = 1.dp,
                        color = if (isEndOfTrack) SameBeatColors.AuroraLavender else SameBeatColors.BorderSubtle,
                        shape = RoundedCornerShape(14.dp)
                    )
                    .clickable {
                        onSelectEndOfTrack()
                        onDismiss()
                    }
                    .padding(horizontal = 14.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.MusicNote,
                    contentDescription = null,
                    tint = if (isEndOfTrack) SameBeatColors.AuroraLavender else SameBeatColors.SecondaryText,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "End of current track",
                    color = if (isEndOfTrack) SameBeatColors.AuroraLavender else SameBeatColors.PrimaryText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                    maxLines = 1
                )
                if (isEndOfTrack) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = "Selected",
                        tint = SameBeatColors.AuroraLavender,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // Turn Off / Cancel option
            val isOff = !state.isActive
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        if (state.isActive) SameBeatColors.DangerCoral.copy(alpha = 0.14f)
                        else SameBeatColors.ElevatedSurface
                    )
                    .border(
                        width = 1.dp,
                        color = if (state.isActive) SameBeatColors.DangerCoral.copy(alpha = 0.55f) else SameBeatColors.BorderSubtle,
                        shape = RoundedCornerShape(14.dp)
                    )
                    .clickable {
                        onTurnOff()
                        onDismiss()
                    }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.TimerOff,
                    contentDescription = null,
                    tint = if (state.isActive) SameBeatColors.DangerCoral else SameBeatColors.SecondaryText,
                    modifier = Modifier.size(19.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = if (state.isActive) "Turn off sleep timer" else "Off",
                    color = if (state.isActive) SameBeatColors.DangerCoral else SameBeatColors.SecondaryText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                    maxLines = 1
                )
                if (isOff) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = "Off",
                        tint = SameBeatColors.SecondaryText,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}
