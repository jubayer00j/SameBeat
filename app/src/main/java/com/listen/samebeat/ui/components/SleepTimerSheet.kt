package com.listen.samebeat.ui.components

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.TimerOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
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
    val activeTimedMinutes = (state.mode as? SleepTimerMode.Timed)?.durationMinutes
    val isCustomActive = activeTimedMinutes != null && activeTimedMinutes !in SleepTimerMath.PRESET_MINUTES
    val initialCustomMinutes = (activeTimedMinutes?.takeIf { isCustomActive } ?: 25)
        .coerceIn(SleepTimerMath.MIN_CUSTOM_MINUTES, SleepTimerMath.MAX_CUSTOM_MINUTES)

    var showCustomPicker by remember { mutableStateOf(isCustomActive) }
    var customHours by remember { mutableIntStateOf(initialCustomMinutes / 60) }
    var customMinutes by remember { mutableIntStateOf(initialCustomMinutes % 60) }
    var customMinutesInput by remember { mutableStateOf(initialCustomMinutes.toString()) }

    val validatedFromInput = SleepTimerMath.parseCustomMinutes(customMinutesInput)
    val validatedFromSteppers = SleepTimerMath.validateCustomDuration(customHours, customMinutes)
    val effectiveCustomMinutes = validatedFromInput ?: validatedFromSteppers
    val isInputInvalid = customMinutesInput.isNotBlank() && validatedFromInput == null

    fun applyTotalMinutes(total: Int) {
        val clamped = total.coerceIn(SleepTimerMath.MIN_CUSTOM_MINUTES, SleepTimerMath.MAX_CUSTOM_MINUTES)
        customHours = clamped / 60
        customMinutes = clamped % 60
        customMinutesInput = clamped.toString()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SameBeatColors.SheetSurface,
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
                .imePadding()
                .verticalScroll(rememberScrollState())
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

            // Preset grid (3 columns x 2 rows: 5, 10, 15, 30, 45, 60 min)
            val rows = SleepTimerMath.PRESET_MINUTES.chunked(3)
            rows.forEach { rowPresets ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    rowPresets.forEach { minutes ->
                        val selected = activeTimedMinutes == minutes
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

            // Custom duration picker (1 min – 480 min)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        if (isCustomActive || showCustomPicker) SameBeatColors.AuroraCyan.copy(alpha = 0.10f)
                        else SameBeatColors.ElevatedSurface
                    )
                    .border(
                        width = 1.dp,
                        color = if (isCustomActive || showCustomPicker) SameBeatColors.AuroraCyan.copy(alpha = 0.7f) else SameBeatColors.BorderSubtle,
                        shape = RoundedCornerShape(14.dp)
                    )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showCustomPicker = !showCustomPicker }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Timer,
                        contentDescription = null,
                        tint = if (isCustomActive || showCustomPicker) SameBeatColors.AuroraCyan else SameBeatColors.SecondaryText,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "Custom",
                        color = if (isCustomActive || showCustomPicker) SameBeatColors.AuroraCyan else SameBeatColors.PrimaryText,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                        maxLines = 1
                    )
                    if (isCustomActive && activeTimedMinutes != null) {
                        Text(
                            text = SleepTimerMath.formatDurationShort(activeTimedMinutes),
                            color = SameBeatColors.AuroraCyan,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    Icon(
                        imageVector = if (showCustomPicker) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = if (showCustomPicker) "Collapse custom timer" else "Expand custom timer",
                        tint = SameBeatColors.SecondaryText,
                        modifier = Modifier.size(20.dp)
                    )
                }

                AnimatedVisibility(visible = showCustomPicker) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CustomDurationStepper(
                                label = "Hours",
                                value = customHours,
                                onDecrement = {
                                    val total = (customHours - 1).coerceAtLeast(0) * 60 + customMinutes
                                    applyTotalMinutes(total.coerceAtLeast(SleepTimerMath.MIN_CUSTOM_MINUTES))
                                },
                                onIncrement = {
                                    val nextH = (customHours + 1).coerceAtMost(SleepTimerMath.MAX_CUSTOM_HOURS)
                                    val nextM = if (nextH == SleepTimerMath.MAX_CUSTOM_HOURS) 0 else customMinutes
                                    applyTotalMinutes(nextH * 60 + nextM)
                                },
                                modifier = Modifier.weight(1f)
                            )
                            CustomDurationStepper(
                                label = "Minutes",
                                value = customMinutes,
                                onDecrement = {
                                    val currentTotal = customHours * 60 + customMinutes
                                    applyTotalMinutes((currentTotal - 1).coerceAtLeast(SleepTimerMath.MIN_CUSTOM_MINUTES))
                                },
                                onIncrement = {
                                    val currentTotal = customHours * 60 + customMinutes
                                    applyTotalMinutes((currentTotal + 1).coerceAtMost(SleepTimerMath.MAX_CUSTOM_MINUTES))
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = customMinutesInput,
                                onValueChange = { raw ->
                                    val digits = raw.filter { it.isDigit() }.take(3)
                                    customMinutesInput = digits
                                    SleepTimerMath.parseCustomMinutes(digits)?.let { valid ->
                                        customHours = valid / 60
                                        customMinutes = valid % 60
                                    }
                                },
                                label = { Text("Total minutes", fontSize = 11.5.sp) },
                                placeholder = { Text("1 – 480", fontSize = 13.sp) },
                                singleLine = true,
                                isError = isInputInvalid,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = SameBeatColors.AuroraCyan,
                                    unfocusedBorderColor = SameBeatColors.BorderSubtle,
                                    errorBorderColor = SameBeatColors.DangerCoral,
                                    focusedTextColor = SameBeatColors.PrimaryText,
                                    unfocusedTextColor = SameBeatColors.PrimaryText,
                                    focusedLabelColor = SameBeatColors.AuroraCyan,
                                    unfocusedLabelColor = SameBeatColors.SecondaryText,
                                    cursorColor = SameBeatColors.AuroraCyan
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f)
                            )
                            val startEnabled = !isInputInvalid && effectiveCustomMinutes != null
                            Button(
                                onClick = {
                                    effectiveCustomMinutes?.let { mins ->
                                        onSelectMinutes(mins)
                                        onDismiss()
                                    }
                                },
                                enabled = startEnabled,
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = SameBeatColors.AuroraCyan,
                                    contentColor = SameBeatColors.Background,
                                    disabledContainerColor = SameBeatColors.BorderSubtle,
                                    disabledContentColor = SameBeatColors.SecondaryText
                                ),
                                modifier = Modifier.height(50.dp)
                            ) {
                                Text(
                                    text = "Start",
                                    color = if (startEnabled) SameBeatColors.Background else SameBeatColors.SecondaryText,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.5.sp,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }

                        Text(
                            text = if (isInputInvalid) {
                                "Enter between ${SleepTimerMath.MIN_CUSTOM_MINUTES} and ${SleepTimerMath.MAX_CUSTOM_MINUTES} minutes (up to 8h)"
                            } else {
                                val preview = effectiveCustomMinutes?.let { SleepTimerMath.formatDurationShort(it) } ?: "—"
                                "Duration: $preview • Range ${SleepTimerMath.MIN_CUSTOM_MINUTES} min – 8h"
                            },
                            color = if (isInputInvalid) SameBeatColors.DangerCoral else SameBeatColors.SecondaryText,
                            fontSize = 11.5.sp,
                            maxLines = 2
                        )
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

@Composable
private fun CustomDurationStepper(
    label: String,
    value: Int,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(SameBeatColors.SurfaceCard)
            .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(12.dp))
            .padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = label,
            color = SameBeatColors.SecondaryText,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(
                onClick = onDecrement,
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(SameBeatColors.ElevatedSurface)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Remove,
                    contentDescription = "Decrease $label",
                    tint = SameBeatColors.PrimaryText,
                    modifier = Modifier.size(16.dp)
                )
            }
            Text(
                text = String.format(java.util.Locale.US, "%02d", value),
                color = SameBeatColors.PrimaryText,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                maxLines = 1
            )
            IconButton(
                onClick = onIncrement,
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(SameBeatColors.ElevatedSurface)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = "Increase $label",
                    tint = SameBeatColors.PrimaryText,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}
