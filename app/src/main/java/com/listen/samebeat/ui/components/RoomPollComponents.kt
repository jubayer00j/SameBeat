package com.listen.samebeat.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Poll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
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
import com.listen.samebeat.data.model.RoomPoll
import com.listen.samebeat.data.model.RoomPollPolicy
import com.listen.samebeat.ui.theme.LocalSameBeatTheme
import com.listen.samebeat.ui.theme.SameBeatColors
import com.listen.samebeat.ui.theme.sameBeatCardSurface
import com.listen.samebeat.ui.theme.sameBeatGlassPopupSurface

@Composable
fun RoomPollsBanner(
    polls: List<RoomPoll>,
    currentUid: String,
    isHost: Boolean,
    onVote: (pollId: String, optionId: String) -> Unit,
    onClosePoll: (pollId: String) -> Unit,
    onDeletePoll: (pollId: String) -> Unit,
    modifier: Modifier = Modifier
) {
    if (polls.isEmpty()) return
    val themeTokens = LocalSameBeatTheme.current
    var expanded by remember { mutableStateOf(true) }
    var selectedIdx by remember(polls.size) { mutableIntStateOf(0) }
    val safeIdx = selectedIdx.coerceIn(0, polls.lastIndex)
    val poll = polls[safeIdx]
    val tally = remember(poll) { RoomPollPolicy.tally(poll) }
    val myVoteOptionId = remember(poll, currentUid) { poll.userVoteOptionId(currentUid) }
    var menuExpanded by remember(poll.id) { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .sameBeatCardSurface(RoundedCornerShape(16.dp), themeTokens)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Header row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.Poll,
                contentDescription = null,
                tint = if (poll.isClosed) SameBeatColors.SecondaryText else SameBeatColors.AuroraCyan,
                modifier = Modifier.size(17.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = if (poll.isClosed) "POLL CLOSED" else "LIVE POLL",
                color = if (poll.isClosed) SameBeatColors.SecondaryText else SameBeatColors.AuroraCyan,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.6.sp
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "${tally.totalVotes} ${if (tally.totalVotes == 1) "vote" else "votes"}",
                color = SameBeatColors.SecondaryText,
                fontSize = 11.sp,
                modifier = Modifier.weight(1f),
                maxLines = 1
            )
            if (isHost) {
                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = "Poll actions",
                            tint = SameBeatColors.SecondaryText,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                        containerColor = if (themeTokens.isGlassStyle) Color.Transparent else themeTokens.menuSurface,
                        modifier = Modifier.sameBeatGlassPopupSurface(RoundedCornerShape(14.dp), themeTokens)
                    ) {
                        if (!poll.isClosed) {
                            DropdownMenuItem(
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Lock,
                                        contentDescription = null,
                                        tint = SameBeatColors.PrimaryText,
                                        modifier = Modifier.size(17.dp)
                                    )
                                },
                                text = { Text("Close poll", color = SameBeatColors.PrimaryText) },
                                onClick = {
                                    menuExpanded = false
                                    onClosePoll(poll.id)
                                }
                            )
                        }
                        DropdownMenuItem(
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = null,
                                    tint = SameBeatColors.DangerCoral,
                                    modifier = Modifier.size(17.dp)
                                )
                            },
                            text = { Text("Delete poll", color = SameBeatColors.DangerCoral) },
                            onClick = {
                                menuExpanded = false
                                onDeletePoll(poll.id)
                            }
                        )
                    }
                }
            }
            IconButton(
                onClick = { expanded = !expanded },
                modifier = Modifier.size(28.dp)
            ) {
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "Collapse poll" else "Expand poll",
                    tint = SameBeatColors.SecondaryText,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        // Question
        Text(
            text = poll.question,
            color = SameBeatColors.PrimaryText,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = if (expanded) 3 else 1,
            overflow = TextOverflow.Ellipsis
        )

        AnimatedVisibility(visible = expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                tally.options.forEach { optionTally ->
                    val isSelected = myVoteOptionId == optionTally.optionId
                    val isWinner = poll.isClosed && optionTally.isWinner
                    val animatedFraction by animateFloatAsState(
                        targetValue = optionTally.fraction.coerceIn(0f, 1f),
                        animationSpec = tween(durationMillis = 320),
                        label = "pollBar_${poll.id}_${optionTally.optionId}"
                    )
                    val borderColor = when {
                        isWinner -> SameBeatColors.AuroraEmerald.copy(alpha = 0.75f)
                        isSelected -> SameBeatColors.AuroraCyan.copy(alpha = 0.75f)
                        else -> SameBeatColors.BorderSubtle
                    }
                    val fillBrushColor = when {
                        isWinner -> SameBeatColors.AuroraEmerald.copy(alpha = if (themeTokens.isMinimalStyle) 0.22f else 0.28f)
                        isSelected -> SameBeatColors.AuroraCyan.copy(alpha = if (themeTokens.isMinimalStyle) 0.18f else 0.24f)
                        else -> SameBeatColors.BorderHighlight.copy(alpha = 0.35f)
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(38.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(SameBeatColors.ElevatedSurface)
                            .border(1.dp, borderColor, RoundedCornerShape(10.dp))
                            .clickable(enabled = !poll.isClosed) {
                                onVote(poll.id, optionTally.optionId)
                            }
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(fraction = animatedFraction)
                                .background(fillBrushColor)
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .fillMaxHeight()
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (isWinner) {
                                Icon(
                                    imageVector = Icons.Rounded.EmojiEvents,
                                    contentDescription = "Winner",
                                    tint = SameBeatColors.AuroraEmerald,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                            } else if (isSelected) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = "Your vote",
                                    tint = SameBeatColors.AuroraCyan,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                            }
                            Text(
                                text = optionTally.text,
                                color = SameBeatColors.PrimaryText,
                                fontSize = 12.5.sp,
                                fontWeight = if (isSelected || isWinner) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "${optionTally.percentage}% (${optionTally.voteCount})",
                                color = if (isWinner) SameBeatColors.AuroraEmerald else SameBeatColors.SecondaryText,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }

                if (polls.size > 1) {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(top = 2.dp)
                    ) {
                        itemsIndexed(polls) { idx, item ->
                            val active = idx == safeIdx
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(
                                        if (active) SameBeatColors.AuroraCyan else SameBeatColors.ElevatedSurface
                                    )
                                    .clickable { selectedIdx = idx }
                                    .padding(horizontal = 9.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = if (item.isClosed) "Closed ${idx + 1}" else "Poll ${idx + 1}",
                                    color = if (active) SameBeatColors.Background else SameBeatColors.SecondaryText,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateRoomPollSheet(
    onCreatePoll: (question: String, options: List<String>) -> Unit,
    onDismiss: () -> Unit
) {
    val themeTokens = LocalSameBeatTheme.current
    var question by remember { mutableStateOf("") }
    val options = remember { mutableStateListOf("", "") }
    val validation = remember(question, options.toList()) {
        RoomPollPolicy.validateCreate(question, options)
    }
    val canCreate = validation is RoomPollPolicy.ValidationResult.Valid

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = SameBeatColors.AuroraCyan,
        unfocusedBorderColor = SameBeatColors.BorderSubtle,
        focusedTextColor = SameBeatColors.PrimaryText,
        unfocusedTextColor = SameBeatColors.PrimaryText,
        focusedLabelColor = SameBeatColors.AuroraCyan,
        unfocusedLabelColor = SameBeatColors.SecondaryText,
        cursorColor = SameBeatColors.AuroraCyan
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        sheetMaxWidth = SameBeatTabletLayout.MODAL_SHEET_MAX_WIDTH_DP.dp,
        containerColor = if (themeTokens.isGlassStyle) Color(0xF00D1829) else SameBeatColors.SheetSurface,
        dragHandle = null
    ) {
        ForceDarkDialogSystemBars()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .width(38.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(SameBeatColors.BorderHighlight)
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.Poll,
                    contentDescription = null,
                    tint = SameBeatColors.AuroraCyan,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Create Poll",
                    color = SameBeatColors.PrimaryText,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onDismiss, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close",
                        tint = SameBeatColors.SecondaryText
                    )
                }
            }

            OutlinedTextField(
                value = question,
                onValueChange = { next ->
                    if (next.length <= RoomPollPolicy.MAX_QUESTION_CHARS) question = next
                },
                label = { Text("Question") },
                supportingText = {
                    Text(
                        text = "${question.length}/${RoomPollPolicy.MAX_QUESTION_CHARS}",
                        color = SameBeatColors.SecondaryText,
                        fontSize = 11.sp
                    )
                },
                colors = fieldColors,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )

            options.forEachIndexed { idx, optValue ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedTextField(
                        value = optValue,
                        onValueChange = { next ->
                            if (next.length <= RoomPollPolicy.MAX_OPTION_CHARS) options[idx] = next
                        },
                        label = { Text("Option ${idx + 1}") },
                        singleLine = true,
                        colors = fieldColors,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f)
                    )
                    if (options.size > RoomPollPolicy.MIN_OPTIONS) {
                        IconButton(
                            onClick = { options.removeAt(idx) },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Remove option",
                                tint = SameBeatColors.SecondaryText,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            if (options.size < RoomPollPolicy.MAX_OPTIONS) {
                TextButton(
                    onClick = { options.add("") },
                    modifier = Modifier.align(Alignment.Start)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        tint = SameBeatColors.AuroraCyan,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Add option",
                        color = SameBeatColors.AuroraCyan,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            if (validation is RoomPollPolicy.ValidationResult.Invalid && question.isNotBlank()) {
                Text(
                    text = validation.reason,
                    color = SameBeatColors.DangerCoral,
                    fontSize = 12.sp
                )
            }

            Button(
                onClick = {
                    val valid = validation as? RoomPollPolicy.ValidationResult.Valid ?: return@Button
                    onCreatePoll(valid.question, valid.options)
                },
                enabled = canCreate,
                colors = ButtonDefaults.buttonColors(
                    containerColor = SameBeatColors.AuroraCyan,
                    contentColor = SameBeatColors.Background,
                    disabledContainerColor = SameBeatColors.BorderSubtle,
                    disabledContentColor = SameBeatColors.SecondaryText
                ),
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text(
                    text = "Create poll",
                    color = if (canCreate) SameBeatColors.Background else SameBeatColors.SecondaryText,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.5.sp
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
        }
    }
}
