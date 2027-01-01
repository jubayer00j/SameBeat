package com.listen.samebeat.ui.components

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.content.MediaType
import androidx.compose.foundation.content.ReceiveContentListener
import androidx.compose.foundation.content.TransferableContent
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.content.hasMediaType
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Poll
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SentimentSatisfiedAlt
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import com.listen.samebeat.data.local.ChatImageCompressor
import com.listen.samebeat.data.model.ChatHelpers
import com.listen.samebeat.data.model.ChatMediaHelper
import com.listen.samebeat.data.model.ChatMessage
import com.listen.samebeat.data.model.ChatPermissions
import com.listen.samebeat.data.model.ChatSendStatus
import com.listen.samebeat.data.model.ChatValidation
import com.listen.samebeat.data.model.EmojiMessageSize
import com.listen.samebeat.data.model.EmojiSizingHelper
import com.listen.samebeat.data.model.GroupedChatMessage
import com.listen.samebeat.data.model.RoomState
import com.listen.samebeat.data.model.Track
import com.listen.samebeat.data.model.TypingMember
import com.listen.samebeat.data.remote.BuiltInSticker
import com.listen.samebeat.data.remote.BuiltInStickerCatalog
import com.listen.samebeat.data.remote.ChatGifRepository
import com.listen.samebeat.data.remote.ChatMediaItem
import com.listen.samebeat.data.remote.GifItem
import com.listen.samebeat.ui.theme.SameBeatColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private val QuickReactEmojis = listOf("❤️", "🔥", "😂", "👍", "😮", "🎶")

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun RoomChatView(
    room: RoomState,
    currentUid: String,
    isPlaying: Boolean,
    recentEmojis: List<String>,
    bottomDockPadding: Dp,
    imageLoader: ImageLoader,
    onSendChat: (text: String, replyTo: ChatMessage?, sharedTrack: Track?) -> Unit,
    onToggleReaction: (messageId: String, emoji: String) -> Unit,
    onDeleteMessage: (messageId: String) -> Unit,
    onRecordRecentEmoji: (String) -> Unit,
    onTypingChanged: (Boolean) -> Unit,
    onTogglePlayPause: () -> Unit,
    onOpenPlayerTab: () -> Unit,
    onPlayTrackNow: (Track) -> Unit,
    onQueueTrack: (Track) -> Unit,
    hiddenMessageIds: Set<String> = emptySet(),
    onEditMessage: (messageId: String, newText: String) -> Boolean = { _, _ -> false },
    onHideMessageForMe: (messageId: String) -> Unit = {},
    onRetryMessage: (messageId: String) -> Unit = {},
    onDismissFailedMessage: (messageId: String) -> Unit = {},
    onSkipPrevious: () -> Unit = {},
    onSkipNext: () -> Unit = {},
    canControlPlayback: Boolean = true,
    gifRepository: ChatGifRepository? = null,
    onSendGif: (GifItem, ChatMessage?) -> Unit = { _, _ -> },
    onSendSticker: (BuiltInSticker, ChatMessage?) -> Unit = { _, _ -> },
    onSendRemoteSticker: (ChatMediaItem, ChatMessage?) -> Unit = { _, _ -> },
    onSendImageUri: (Uri, ChatMessage?) -> Unit = { _, _ -> },
    onShowChatMessage: (String) -> Unit = {},
    isHost: Boolean = false,
    onOpenCreatePoll: () -> Unit = {},
    onVotePoll: (String, String) -> Unit = { _, _ -> },
    onClosePoll: (String) -> Unit = {},
    onDeletePoll: (String) -> Unit = {},
    onRestrictedPlaybackTap: () -> Unit = {}
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val clipboard = LocalClipboardManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val composerFocusRequester = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    val reducedMotion = remember(context) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        }.getOrDefault(false)
    }

    val draftState = rememberTextFieldState("")
    var hadTypedDraft by remember { mutableStateOf(false) }
    var replyingTo by remember { mutableStateOf<ChatMessage?>(null) }
    var editingMessage by remember { mutableStateOf<ChatMessage?>(null) }
    var actionTargetMessage by remember { mutableStateOf<ChatMessage?>(null) }
    var reactionPickerTargetMsgId by remember { mutableStateOf<String?>(null) }
    var previewImageMessage by remember { mutableStateOf<ChatMessage?>(null) }
    var showPasteImageChip by remember { mutableStateOf(false) }
    var activeMediaTab by remember { mutableStateOf(ComposerMediaTab.NONE) }
    var showShareTrackSheet by remember { mutableStateOf(false) }
    var highlightedMessageId by remember { mutableStateOf<String?>(null) }

    val handlePickedOrPastedUri: (Uri) -> Unit = { uri ->
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
        if (ChatImageCompressor.isVideoMimeType(mime, uri.toString())) {
            onShowChatMessage(ChatImageCompressor.VIDEO_REJECTED_MESSAGE)
        } else {
            onSendImageUri(uri, replyingTo)
            replyingTo = null
            showPasteImageChip = false
            activeMediaTab = ComposerMediaTab.NONE
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            handlePickedOrPastedUri(uri)
        }
    }

    val receiveContentListener = remember(context, replyingTo, editingMessage) {
        object : ReceiveContentListener {
            override fun onReceive(transferableContent: TransferableContent): TransferableContent? {
                val clipMeta = transferableContent.clipMetadata
                val desc = clipMeta.clipDescription
                val hasVideoMime = desc.hasMimeType("video/*")
                var rejectedVideo = hasVideoMime
                val remaining = transferableContent.consume { item ->
                    val uri = item.uri ?: return@consume false
                    val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
                    when {
                        ChatImageCompressor.isVideoMimeType(mime, uri.toString()) -> {
                            rejectedVideo = true
                            true
                        }
                        mime?.lowercase()?.startsWith("image/") == true ||
                            transferableContent.hasMediaType(MediaType.Image) -> {
                            if (editingMessage == null) {
                                handlePickedOrPastedUri(uri)
                            }
                            true
                        }
                        else -> false
                    }
                }
                if (rejectedVideo) {
                    onShowChatMessage(ChatImageCompressor.VIDEO_REJECTED_MESSAGE)
                }
                return remaining
            }
        }
    }

    LaunchedEffect(draftState.text.toString(), editingMessage) {
        if (editingMessage == null) {
            val hasText = draftState.text.isNotBlank()
            if (hasText) {
                hadTypedDraft = true
                onTypingChanged(true)
            } else if (hadTypedDraft) {
                hadTypedDraft = false
                onTypingChanged(false)
            }
        }
    }

    BackHandler(enabled = activeMediaTab != ComposerMediaTab.NONE) {
        activeMediaTab = ComposerMediaTab.NONE
    }

    val visibleMessages = remember(room.chatMessages, hiddenMessageIds) {
        ChatHelpers.filterHidden(room.chatMessages, hiddenMessageIds)
    }
    val groupedMessages = remember(visibleMessages) {
        ChatHelpers.groupMessages(visibleMessages)
    }
    val typingOthers = remember(room.typingMembers, currentUid) {
        ChatHelpers.pruneStaleTypingMembers(
            members = room.typingMembers,
            nowMs = System.currentTimeMillis(),
            currentUid = currentUid
        )
    }

    // Track whether the user is near the bottom of the chat list
    val isAtBottom by remember {
        derivedStateOf {
            val total = listState.layoutInfo.totalItemsCount
            if (total == 0) true
            else {
                val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                lastVisible >= total - 2
            }
        }
    }
    var lastSeenMessageCount by remember { mutableIntStateOf(groupedMessages.size) }
    var unreadWhileScrolledUp by remember { mutableIntStateOf(0) }

    LaunchedEffect(groupedMessages.size) {
        val count = groupedMessages.size
        if (count == 0) {
            lastSeenMessageCount = 0
            unreadWhileScrolledUp = 0
            return@LaunchedEffect
        }
        val delta = count - lastSeenMessageCount
        if (isAtBottom || lastSeenMessageCount == 0) {
            listState.animateScrollToItem(count - 1)
            unreadWhileScrolledUp = 0
        } else if (delta > 0) {
            unreadWhileScrolledUp += delta
        }
        lastSeenMessageCount = count
    }

    LaunchedEffect(isAtBottom) {
        if (isAtBottom) {
            unreadWhileScrolledUp = 0
        }
    }

    LaunchedEffect(highlightedMessageId) {
        if (highlightedMessageId != null) {
            delay(1_400L)
            highlightedMessageId = null
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            onTypingChanged(false)
        }
    }

    val containerModifier = if (activeMediaTab == ComposerMediaTab.NONE) {
        Modifier
            .fillMaxSize()
            .imePadding()
            .padding(bottom = bottomDockPadding)
    } else {
        Modifier
            .fillMaxSize()
            .padding(bottom = bottomDockPadding)
    }

    Column(
        modifier = containerModifier
    ) {
        // Compact Now Playing mini-bar at top of Chat (with Prev / Play-Pause / Next)
        room.currentTrack?.let { currentTrack ->
            ChatNowPlayingMiniBar(
                track = currentTrack,
                isPlaying = isPlaying,
                reducedMotion = reducedMotion,
                canControlPlayback = canControlPlayback,
                imageLoader = imageLoader,
                onClick = onOpenPlayerTab,
                onSkipPrevious = onSkipPrevious,
                onTogglePlayPause = onTogglePlayPause,
                onSkipNext = onSkipNext,
                onRestrictedPlaybackTap = onRestrictedPlaybackTap
            )
            Spacer(modifier = Modifier.height(6.dp))
        }

        if (room.polls.isNotEmpty()) {
            RoomPollsBanner(
                polls = room.polls,
                currentUid = currentUid,
                isHost = isHost,
                onVote = onVotePoll,
                onClosePoll = onClosePoll,
                onDeletePoll = onDeletePoll,
                modifier = Modifier.padding(bottom = 6.dp)
            )
        }

        // Message list + floating "Jump to latest" button
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            if (groupedMessages.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(24.dp)
                    ) {
                        Text(
                            text = "Say hi to the room",
                            color = SameBeatColors.PrimaryText,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Drop reactions, share songs, or swipe any message to reply.",
                            color = SameBeatColors.SecondaryText,
                            fontSize = 13.sp
                        )
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(0.dp)
                ) {
                    items(
                        items = groupedMessages,
                        key = { it.message.id }
                    ) { grouped ->
                        val topSpace = when {
                            grouped.message.isSystemEvent -> 10.dp
                            grouped.isFirstInGroup -> 12.dp
                            else -> 3.dp
                        }
                        Spacer(modifier = Modifier.height(topSpace))
                        if (grouped.message.isSystemEvent) {
                            SystemEventChatPill(message = grouped.message)
                        } else {
                            val isOwn = grouped.message.senderUid == currentUid
                            val isHighlighted = highlightedMessageId == grouped.message.id
                            GroupedChatBubbleItem(
                                grouped = grouped,
                                isOwn = isOwn,
                                currentUid = currentUid,
                                isHighlighted = isHighlighted,
                                imageLoader = imageLoader,
                                onSwipeToReply = {
                                    if (grouped.message.sendStatus == ChatSendStatus.SENT) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        editingMessage = null
                                        replyingTo = grouped.message
                                    }
                                },
                                onLongPress = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    actionTargetMessage = grouped.message
                                },
                                onDoubleTap = {
                                    if (grouped.message.sendStatus == ChatSendStatus.SENT) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onToggleReaction(grouped.message.id, "❤️")
                                    }
                                },
                                onToggleReaction = { emoji ->
                                    onToggleReaction(grouped.message.id, emoji)
                                },
                                onQuoteClick = { targetId ->
                                    val idx = groupedMessages.indexOfFirst { it.message.id == targetId }
                                    if (idx >= 0) {
                                        scope.launch {
                                            listState.animateScrollToItem(idx)
                                            highlightedMessageId = targetId
                                        }
                                    }
                                },
                                onPlaySharedTrack = onPlayTrackNow,
                                onQueueSharedTrack = onQueueTrack,
                                onRetry = { onRetryMessage(grouped.message.id) },
                                onDismissFailed = { onDismissFailedMessage(grouped.message.id) },
                                onPreviewImage = { previewImageMessage = grouped.message }
                            )
                        }
                    }
                }
            }

            // Floating "Jump to latest" circular frosted button with cyan unread badge
            androidx.compose.animation.AnimatedVisibility(
                visible = !isAtBottom && groupedMessages.isNotEmpty(),
                enter = fadeIn() + scaleIn(initialScale = 0.85f),
                exit = fadeOut() + scaleOut(targetScale = 0.85f),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 14.dp, bottom = 10.dp)
            ) {
                Box(contentAlignment = Alignment.TopEnd) {
                    Box(
                        modifier = Modifier
                            .padding(top = 6.dp, end = 4.dp)
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(SameBeatColors.SurfaceCard.copy(alpha = 0.94f))
                            .border(1.dp, SameBeatColors.BorderSubtle, CircleShape)
                            .clickable {
                                scope.launch {
                                    if (groupedMessages.isNotEmpty()) {
                                        listState.animateScrollToItem(groupedMessages.lastIndex)
                                    }
                                    unreadWhileScrolledUp = 0
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "Jump to latest",
                            tint = SameBeatColors.PrimaryText,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    if (unreadWhileScrolledUp > 0) {
                        Box(
                            modifier = Modifier
                                .height(20.dp)
                                .widthIn(min = 20.dp)
                                .clip(CircleShape)
                                .background(SameBeatColors.AuroraCyan)
                                .padding(horizontal = 5.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (unreadWhileScrolledUp > 99) "99+" else unreadWhileScrolledUp.toString(),
                                color = Color(0xFF001317),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        // Animated 3-dot Typing Indicator above composer
        AnimatedVisibility(
            visible = typingOthers.isNotEmpty(),
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            TypingIndicatorPill(
                typingMembers = typingOthers,
                reducedMotion = reducedMotion,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
        }

        // Dismissible Edit Mode Bar above composer
        AnimatedVisibility(
            visible = editingMessage != null,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            editingMessage?.let { target ->
                ComposerEditPreviewBar(
                    target = target,
                    onDismiss = {
                        editingMessage = null
                        draftState.clearText()
                    },
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
                )
            }
        }

        // Dismissible Reply Quote Preview Bar above composer
        AnimatedVisibility(
            visible = replyingTo != null && editingMessage == null,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            replyingTo?.let { target ->
                ComposerReplyPreviewBar(
                    target = target,
                    onDismiss = { replyingTo = null },
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
                )
            }
        }

        // Sleek clipboard paste image suggestion chip (reads primaryClip ONLY on explicit tap)
        AnimatedVisibility(
            visible = showPasteImageChip && editingMessage == null,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            Row(
                modifier = Modifier
                    .padding(horizontal = 14.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(SameBeatColors.SurfaceCard)
                    .border(1.dp, SameBeatColors.AuroraCyan.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
                    .clickable {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        val clip = runCatching { cm?.primaryClip }.getOrNull()
                        val desc = clip?.description
                        if (desc != null && desc.hasMimeType("video/*")) {
                            showPasteImageChip = false
                            onShowChatMessage(ChatImageCompressor.VIDEO_REJECTED_MESSAGE)
                        } else if (clip != null && clip.itemCount > 0) {
                            var foundUri: Uri? = null
                            var foundVideo = false
                            for (i in 0 until clip.itemCount) {
                                val u = clip.getItemAt(i)?.uri ?: continue
                                val mime = runCatching { context.contentResolver.getType(u) }.getOrNull()
                                if (ChatImageCompressor.isVideoMimeType(mime, u.toString())) {
                                    foundVideo = true
                                } else {
                                    foundUri = u
                                    break
                                }
                            }
                            if (foundVideo && foundUri == null) {
                                showPasteImageChip = false
                                onShowChatMessage(ChatImageCompressor.VIDEO_REJECTED_MESSAGE)
                            } else if (foundUri != null) {
                                handlePickedOrPastedUri(foundUri)
                            } else {
                                showPasteImageChip = false
                            }
                        } else {
                            showPasteImageChip = false
                        }
                    }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Image,
                    contentDescription = null,
                    tint = SameBeatColors.AuroraCyan,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "Paste image from clipboard",
                    color = SameBeatColors.PrimaryText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Dismiss",
                    tint = SameBeatColors.SecondaryText,
                    modifier = Modifier
                        .size(15.dp)
                        .clickable { showPasteImageChip = false }
                )
            }
        }

        // Pill-shaped multi-line composer with 1000-character limit & counter near limit
        val draftTextStr = draftState.text.toString()
        if (draftTextStr.length >= ChatValidation.COUNTER_SHOW_THRESHOLD) {
            val atLimit = draftTextStr.length >= ChatValidation.MAX_CHAT_CHARS
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.End
            ) {
                Text(
                    text = if (atLimit) {
                        "${draftTextStr.length}/${ChatValidation.MAX_CHAT_CHARS} limit reached"
                    } else {
                        "${draftTextStr.length}/${ChatValidation.MAX_CHAT_CHARS}"
                    },
                    color = if (atLimit) SameBeatColors.DangerCoral else SameBeatColors.SecondaryText,
                    fontSize = 11.sp,
                    fontWeight = if (atLimit) FontWeight.SemiBold else FontWeight.Medium
                )
            }
        }

        ChatComposerPill(
            draftState = draftState,
            receiveContentListener = receiveContentListener,
            isEditing = editingMessage != null,
            isMediaPanelOpen = activeMediaTab != ComposerMediaTab.NONE,
            isHost = isHost,
            focusRequester = composerFocusRequester,
            onFieldFocused = {
                if (activeMediaTab != ComposerMediaTab.NONE) {
                    activeMediaTab = ComposerMediaTab.NONE
                }
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val desc = runCatching { cm?.primaryClipDescription }.getOrNull()
                showPasteImageChip = desc != null &&
                    desc.hasMimeType("image/*") &&
                    !desc.hasMimeType("video/*")
            },
            onSend = {
                val validation = ChatValidation.validate(draftState.text.toString())
                if (validation is ChatValidation.Result.Valid) {
                    val activeEdit = editingMessage
                    if (activeEdit != null) {
                        val ok = onEditMessage(activeEdit.id, validation.text)
                        if (ok) {
                            editingMessage = null
                            draftState.clearText()
                        }
                    } else {
                        onSendChat(validation.text, replyingTo, null)
                        draftState.clearText()
                        replyingTo = null
                    }
                }
            },
            onOpenShareTrack = {
                activeMediaTab = ComposerMediaTab.NONE
                keyboardController?.hide()
                showShareTrackSheet = true
            },
            onOpenImagePicker = {
                if (editingMessage == null) {
                    activeMediaTab = ComposerMediaTab.NONE
                    keyboardController?.hide()
                    photoPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                }
            },
            onOpenCreatePoll = {
                if (editingMessage == null && isHost) {
                    activeMediaTab = ComposerMediaTab.NONE
                    keyboardController?.hide()
                    onOpenCreatePoll()
                }
            },
            onToggleMediaPanel = {
                if (activeMediaTab == ComposerMediaTab.NONE) {
                    keyboardController?.hide()
                    activeMediaTab = ComposerMediaTab.EMOJI
                } else {
                    activeMediaTab = ComposerMediaTab.NONE
                    composerFocusRequester.requestFocus()
                    keyboardController?.show()
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp)
        )

        // Docked inline Emoji / GIF / Stickers panel directly beneath composer
        // Keeps the composer TextField 100% visible, scrollable, and never covered on Android 8.1+
        DockedComposerMediaPanel(
            activeTab = activeMediaTab,
            recentEmojis = recentEmojis,
            imageLoader = imageLoader,
            gifRepository = gifRepository,
            onSelectTab = { tab ->
                keyboardController?.hide()
                activeMediaTab = tab
            },
            onSelectEmoji = { emoji ->
                draftState.edit {
                    val selStart = selection.min.coerceIn(0, length)
                    val selEnd = selection.max.coerceIn(selStart, length)
                    val nextLen = length - (selEnd - selStart) + emoji.length
                    if (nextLen <= ChatValidation.MAX_CHAT_CHARS) {
                        replace(selStart, selEnd, emoji)
                        selection = TextRange((selStart + emoji.length).coerceAtMost(length))
                        onRecordRecentEmoji(emoji)
                    }
                }
            },
            onSelectGif = { gif ->
                onSendGif(gif, replyingTo)
                replyingTo = null
                activeMediaTab = ComposerMediaTab.NONE
            },
            onSelectSticker = { sticker ->
                onSendSticker(sticker, replyingTo)
                replyingTo = null
                activeMediaTab = ComposerMediaTab.NONE
            },
            onSelectRemoteSticker = { sticker ->
                onSendRemoteSticker(sticker, replyingTo)
                replyingTo = null
                activeMediaTab = ComposerMediaTab.NONE
            },
            onClose = { activeMediaTab = ComposerMediaTab.NONE }
        )
    }

    // Long-press Message Action Sheet (Quick-React bar + ownership-gated Edit / Delete / Hide / Reply / Copy)
    actionTargetMessage?.let { target ->
        val isFailed = target.sendStatus == ChatSendStatus.FAILED
        val isSent = target.sendStatus == ChatSendStatus.SENT
        val canEdit = ChatPermissions.canEdit(target, currentUid)
        val canDeleteForEveryone = ChatPermissions.canDeleteForEveryone(target, currentUid)
        val canDeleteForMe = ChatPermissions.canDeleteForMe(target)
        ModalBottomSheet(
            onDismissRequest = { actionTargetMessage = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = SameBeatColors.SheetSurface,
            dragHandle = null
        ) {
            ForceDarkDialogSystemBars()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (isSent) {
                    // Quick-React Emoji Row + "+" button
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(999.dp))
                            .background(SameBeatColors.ElevatedSurface)
                            .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(999.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        QuickReactEmojis.forEach { emoji ->
                            val reacted = target.reactions[emoji]?.contains(currentUid) == true
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (reacted) SameBeatColors.AuroraCyan.copy(alpha = 0.18f)
                                        else Color.Transparent
                                    )
                                    .border(
                                        width = if (reacted) 1.dp else 0.dp,
                                        color = if (reacted) SameBeatColors.AuroraCyan else Color.Transparent,
                                        shape = CircleShape
                                    )
                                    .clickable {
                                        onToggleReaction(target.id, emoji)
                                        actionTargetMessage = null
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(text = emoji, fontSize = 22.sp)
                            }
                        }
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(SameBeatColors.SurfaceCard)
                                .border(1.dp, SameBeatColors.BorderSubtle, CircleShape)
                                .clickable {
                                    reactionPickerTargetMsgId = target.id
                                    actionTargetMessage = null
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = "More reactions",
                                tint = SameBeatColors.PrimaryText,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                if (isFailed) {
                    MessageActionRow(
                        icon = Icons.Rounded.Refresh,
                        label = "Retry sending",
                        tint = SameBeatColors.AuroraCyan,
                        onClick = {
                            onRetryMessage(target.id)
                            actionTargetMessage = null
                        }
                    )
                    MessageActionRow(
                        icon = Icons.Rounded.DeleteOutline,
                        label = "Remove unsent message",
                        tint = SameBeatColors.DangerCoral,
                        onClick = {
                            onDismissFailedMessage(target.id)
                            actionTargetMessage = null
                        }
                    )
                } else {
                    if (isSent) {
                        MessageActionRow(
                            icon = Icons.AutoMirrored.Rounded.Reply,
                            label = "Reply",
                            tint = SameBeatColors.AuroraCyan,
                            onClick = {
                                editingMessage = null
                                replyingTo = target
                                actionTargetMessage = null
                            }
                        )
                    }
                    if (!target.isMediaOnly) {
                        MessageActionRow(
                            icon = Icons.Rounded.ContentCopy,
                            label = "Copy text",
                            tint = SameBeatColors.PrimaryText,
                            onClick = {
                                clipboard.setText(AnnotatedString(target.text))
                                actionTargetMessage = null
                            }
                        )
                    }
                    if (canEdit) {
                        MessageActionRow(
                            icon = Icons.Rounded.Edit,
                            label = "Edit message",
                            tint = SameBeatColors.AuroraCyan,
                            onClick = {
                                replyingTo = null
                                editingMessage = target
                                val initialText = target.text.take(ChatValidation.MAX_CHAT_CHARS)
                                draftState.setTextAndPlaceCursorAtEnd(initialText)
                                actionTargetMessage = null
                            }
                        )
                    }
                    if (canDeleteForMe) {
                        MessageActionRow(
                            icon = Icons.Rounded.VisibilityOff,
                            label = "Delete for me",
                            tint = SameBeatColors.SecondaryText,
                            onClick = {
                                onHideMessageForMe(target.id)
                                actionTargetMessage = null
                            }
                        )
                    }
                    if (canDeleteForEveryone) {
                        MessageActionRow(
                            icon = Icons.Rounded.DeleteOutline,
                            label = "Delete for everyone",
                            tint = SameBeatColors.DangerCoral,
                            onClick = {
                                onDeleteMessage(target.id)
                                actionTargetMessage = null
                            }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
            }
        }
    }

    // Full Categorized Emoji Picker for Reactions ("+" button)
    reactionPickerTargetMsgId?.let { targetId ->
        EmojiPickerBottomSheet(
            title = "React with emoji",
            recentEmojis = recentEmojis,
            onSelectEmoji = { emoji ->
                onToggleReaction(targetId, emoji)
                reactionPickerTargetMsgId = null
            },
            onDismiss = { reactionPickerTargetMsgId = null }
        )
    }

    // Quick Share Track to Chat Sheet (music-note icon in composer)
    if (showShareTrackSheet) {
        ShareTrackToChatSheet(
            currentTrack = room.currentTrack,
            queue = room.queue,
            imageLoader = imageLoader,
            onShareTrack = { track ->
                onSendChat("Shared ${track.title}".take(ChatValidation.MAX_CHAT_CHARS), replyingTo, track)
                replyingTo = null
                showShareTrackSheet = false
            },
            onDismiss = { showShareTrackSheet = false }
        )
    }

    previewImageMessage?.let { imgMsg ->
        ChatImageFullscreenDialog(
            localPath = imgMsg.localMediaPath,
            senderName = imgMsg.senderName,
            timestampText = formatChatTime(imgMsg.timestampMs),
            imageLoader = imageLoader,
            onDismiss = { previewImageMessage = null }
        )
    }
}

@Composable
private fun ChatNowPlayingMiniBar(
    track: Track,
    isPlaying: Boolean,
    reducedMotion: Boolean,
    canControlPlayback: Boolean,
    imageLoader: ImageLoader,
    onClick: () -> Unit,
    onSkipPrevious: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onRestrictedPlaybackTap: () -> Unit = {}
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(SameBeatColors.SurfaceCard)
            .then(
                if (com.listen.samebeat.ui.theme.LocalSameBeatTheme.current.isMinimalStyle) Modifier
                else Modifier.border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(16.dp))
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        val isMinimalChatBar = com.listen.samebeat.ui.theme.LocalSameBeatTheme.current.isMinimalStyle
        SameBeatArtwork(
            url = track.thumbUrl,
            contentDescription = track.title,
            imageLoader = imageLoader,
            cornerRadius = if (isMinimalChatBar) 6.dp else 10.dp,
            modifier = Modifier.size(38.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                color = SameBeatColors.PrimaryText,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = track.displayArtist(),
                color = SameBeatColors.SecondaryText,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        MiniWaveformBars(isPlaying = isPlaying, reducedMotion = reducedMotion)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            IconButton(
                onClick = { if (canControlPlayback) onSkipPrevious() else onRestrictedPlaybackTap() },
                modifier = Modifier.size(30.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.SkipPrevious,
                    contentDescription = "Previous track",
                    tint = if (canControlPlayback) SameBeatColors.PrimaryText
                    else SameBeatColors.SecondaryText.copy(alpha = 0.35f),
                    modifier = Modifier.size(20.dp)
                )
            }
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .let { mod ->
                        if (isMinimalChatBar) {
                            mod.background(
                                if (canControlPlayback) Color.White else SameBeatColors.ElevatedSurface
                            )
                        } else {
                            mod.background(
                                Brush.linearGradient(
                                    listOf(
                                        if (canControlPlayback) SameBeatColors.AuroraCyan else SameBeatColors.ElevatedSurface,
                                        if (canControlPlayback) SameBeatColors.AuroraEmerald else SameBeatColors.ElevatedSurface
                                    )
                                )
                            )
                        }
                    }
                    .clickable(onClick = { if (canControlPlayback) onTogglePlayPause() else onRestrictedPlaybackTap() }),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (isPlaying) "Pause" else "Play",
                    tint = if (canControlPlayback) Color(0xFF080808)
                    else SameBeatColors.SecondaryText.copy(alpha = 0.5f),
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(
                onClick = { if (canControlPlayback) onSkipNext() else onRestrictedPlaybackTap() },
                modifier = Modifier.size(30.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.SkipNext,
                    contentDescription = "Next track",
                    tint = if (canControlPlayback) SameBeatColors.PrimaryText
                    else SameBeatColors.SecondaryText.copy(alpha = 0.35f),
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun MiniWaveformBars(
    isPlaying: Boolean,
    reducedMotion: Boolean
) {
    val heights = if (isPlaying && !reducedMotion) {
        val transition = rememberInfiniteTransition(label = "chatMiniWave")
        val h1 by transition.animateFloat(
            initialValue = 5f,
            targetValue = 16f,
            animationSpec = infiniteRepeatable(tween(420, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "b1"
        )
        val h2 by transition.animateFloat(
            initialValue = 14f,
            targetValue = 6f,
            animationSpec = infiniteRepeatable(tween(520, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "b2"
        )
        val h3 by transition.animateFloat(
            initialValue = 8f,
            targetValue = 17f,
            animationSpec = infiniteRepeatable(tween(460, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "b3"
        )
        listOf(h1, h2, h3)
    } else {
        listOf(6f, 11f, 7f)
    }

    Row(
        horizontalArrangement = Arrangement.spacedBy(2.5.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.height(18.dp)
    ) {
        heights.forEachIndexed { i, h ->
            Box(
                modifier = Modifier
                    .width(2.5.dp)
                    .height(h.dp)
                    .clip(RoundedCornerShape(99.dp))
                    .background(
                        if (i == 1) SameBeatColors.AuroraEmerald else SameBeatColors.AuroraCyan
                    )
            )
        }
    }
}

@Composable
private fun SystemEventChatPill(message: ChatMessage) {
    val initial = message.text.trimStart('@').firstOrNull()?.uppercaseChar()?.toString() ?: "•"
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(SameBeatColors.SurfaceCard)
                .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(999.dp))
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(SameBeatColors.AuroraLavender.copy(alpha = 0.2f))
                    .border(1.dp, SameBeatColors.AuroraLavender.copy(alpha = 0.45f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = initial,
                    color = SameBeatColors.AuroraLavender,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                text = message.text,
                color = SameBeatColors.SecondaryText,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun GroupedChatBubbleItem(
    grouped: GroupedChatMessage,
    isOwn: Boolean,
    currentUid: String,
    isHighlighted: Boolean,
    imageLoader: ImageLoader,
    onSwipeToReply: () -> Unit,
    onLongPress: () -> Unit,
    onDoubleTap: () -> Unit,
    onToggleReaction: (String) -> Unit,
    onQuoteClick: (String) -> Unit,
    onPlaySharedTrack: (Track) -> Unit,
    onQueueSharedTrack: (Track) -> Unit,
    onRetry: () -> Unit = {},
    onDismissFailed: () -> Unit = {},
    onPreviewImage: () -> Unit = {}
) {
    val msg = grouped.message
    var dragOffsetPx by remember(msg.id) { mutableFloatStateOf(0f) }
    var triggeredSwipe by remember(msg.id) { mutableStateOf(false) }
    val animatedOffset by animateFloatAsState(
        targetValue = dragOffsetPx,
        animationSpec = tween(120),
        label = "swipeReplyOffset"
    )
    val highlightBg by animateColorAsState(
        targetValue = if (isHighlighted) SameBeatColors.AuroraCyan.copy(alpha = 0.16f) else Color.Transparent,
        animationSpec = tween(250),
        label = "quoteScrollHighlight"
    )

    val bubbleShape = remember(isOwn, grouped.isFirstInGroup, grouped.isLastInGroup) {
        val outer = 18.dp
        val inner = 6.dp
        if (isOwn) {
            RoundedCornerShape(
                topStart = outer,
                bottomStart = outer,
                topEnd = if (grouped.isFirstInGroup) outer else inner,
                bottomEnd = if (grouped.isLastInGroup) inner else inner
            )
        } else {
            RoundedCornerShape(
                topStart = if (grouped.isFirstInGroup) outer else inner,
                bottomStart = if (grouped.isLastInGroup) inner else inner,
                topEnd = outer,
                bottomEnd = outer
            )
        }
    }

    val aggregatedReactions = remember(msg.reactions, currentUid) {
        ChatHelpers.aggregateReactions(msg.reactions, currentUid)
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(highlightBg)
            .pointerInput(msg.id) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        dragOffsetPx = 0f
                        triggeredSwipe = false
                    },
                    onDragCancel = {
                        dragOffsetPx = 0f
                        triggeredSwipe = false
                    },
                    onHorizontalDrag = { _, dragAmount ->
                        val next = (dragOffsetPx + dragAmount).coerceIn(0f, 110f)
                        dragOffsetPx = next
                        if (next >= 68f && !triggeredSwipe) {
                            triggeredSwipe = true
                            onSwipeToReply()
                        }
                    }
                )
            }
    ) {
        // Subtle reply icon revealed behind swipe
        if (animatedOffset > 10f) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.Reply,
                contentDescription = null,
                tint = SameBeatColors.AuroraCyan.copy(alpha = (animatedOffset / 80f).coerceIn(0f, 1f)),
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 6.dp)
                    .size(18.dp)
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(animatedOffset.roundToInt(), 0) },
            horizontalArrangement = if (isOwn) Arrangement.End else Arrangement.Start,
            verticalAlignment = Alignment.Top
        ) {
            // Left avatar column for received messages (kept aligned across grouped bubbles)
            if (!isOwn) {
                if (grouped.isFirstInGroup) {
                    SenderAvatarCircle(
                        name = msg.senderName,
                        avatarUrl = msg.senderAvatar,
                        imageLoader = imageLoader
                    )
                } else {
                    Spacer(modifier = Modifier.width(32.dp))
                }
                Spacer(modifier = Modifier.width(8.dp))
            }

            val bubbleMaxWidth = SameBeatTabletLayout.chatBubbleMaxWidthDp(
                androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.toFloat()
            ).dp
            Column(
                horizontalAlignment = if (isOwn) Alignment.End else Alignment.Start,
                modifier = Modifier.widthIn(max = bubbleMaxWidth)
            ) {
                if (!isOwn && grouped.isFirstInGroup) {
                    Text(
                        text = msg.senderName.trimStart('@'),
                        color = SameBeatColors.AuroraLavender,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 4.dp, bottom = 3.dp)
                    )
                }

                // Rich shared track card OR GIF / Sticker OR text bubble
                val sharedTrack = msg.sharedTrack
                val hasQuotedReply = msg.replyToText.isNotBlank()
                val showMetaFooter = grouped.isLastInGroup || isOwn || msg.isEdited || msg.sendStatus != ChatSendStatus.SENT

                @Composable
                fun MessageMetaRow() {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (msg.isEdited) {
                            Text(
                                text = "edited",
                                color = if (isOwn) SameBeatColors.AuroraCyan.copy(alpha = 0.65f)
                                else SameBeatColors.SecondaryText.copy(alpha = 0.7f),
                                fontSize = 10.sp
                            )
                        }
                        Text(
                            text = formatChatTime(msg.timestampMs),
                            color = if (isOwn) SameBeatColors.AuroraCyan.copy(alpha = 0.72f)
                            else SameBeatColors.SecondaryText.copy(alpha = 0.75f),
                            fontSize = 10.sp
                        )
                        if (isOwn) {
                            when (msg.sendStatus) {
                                ChatSendStatus.SENT -> Icon(
                                    imageVector = Icons.Rounded.DoneAll,
                                    contentDescription = null,
                                    tint = SameBeatColors.AuroraCyan,
                                    modifier = Modifier.size(13.dp)
                                )
                                ChatSendStatus.SENDING -> Text(
                                    text = "sending…",
                                    color = SameBeatColors.SecondaryText,
                                    fontSize = 9.5.sp
                                )
                                ChatSendStatus.FAILED -> Icon(
                                    imageVector = Icons.Rounded.ErrorOutline,
                                    contentDescription = "Failed to send",
                                    tint = SameBeatColors.DangerCoral,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }
                    }
                }

                if (sharedTrack != null) {
                    SharedTrackChatCard(
                        track = sharedTrack,
                        isOwn = isOwn,
                        replyToAuthor = msg.replyToAuthor,
                        replyToText = msg.replyToText,
                        replyToId = msg.replyToId,
                        timestampMs = msg.timestampMs,
                        imageLoader = imageLoader,
                        onLongPress = onLongPress,
                        onDoubleTap = onDoubleTap,
                        onQuoteClick = onQuoteClick,
                        onPlay = { onPlaySharedTrack(sharedTrack) },
                        onQueue = { onQueueSharedTrack(sharedTrack) }
                    )
                } else if (msg.isImage) {
                    Column(
                        horizontalAlignment = if (isOwn) Alignment.End else Alignment.Start,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (hasQuotedReply) {
                            Box(modifier = Modifier.widthIn(max = 236.dp)) {
                                InlineQuotedReplyBlock(
                                    author = msg.replyToAuthor,
                                    text = msg.replyToText,
                                    onClick = { onQuoteClick(msg.replyToId) }
                                )
                            }
                        }
                        ChatImageMediaView(
                            localPath = msg.localMediaPath,
                            width = msg.mediaWidth,
                            height = msg.mediaHeight,
                            contentDescription = msg.text.ifBlank { "Photo" },
                            imageLoader = imageLoader,
                            onClick = onPreviewImage,
                            onLongClick = onLongPress,
                            onDoubleClick = onDoubleTap
                        )
                        if (showMetaFooter) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(SameBeatColors.SurfaceCard.copy(alpha = 0.86f))
                                    .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(999.dp))
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                MessageMetaRow()
                            }
                        }
                    }
                } else if (msg.isGif || msg.isSticker) {
                    Column(
                        horizontalAlignment = if (isOwn) Alignment.End else Alignment.Start,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .combinedClickable(
                                onClick = {},
                                onLongClick = onLongPress,
                                onDoubleClick = onDoubleTap
                            )
                    ) {
                        if (hasQuotedReply) {
                            Box(modifier = Modifier.widthIn(max = 232.dp)) {
                                InlineQuotedReplyBlock(
                                    author = msg.replyToAuthor,
                                    text = msg.replyToText,
                                    onClick = { onQuoteClick(msg.replyToId) }
                                )
                            }
                        }
                        if (msg.isSticker) {
                            val builtIn = remember(msg.mediaUrl) {
                                BuiltInStickerCatalog.findByUri(msg.mediaUrl)
                            }
                            if (builtIn != null) {
                                BuiltInStickerCard(sticker = builtIn)
                            } else {
                                ChatRemoteStickerView(
                                    mediaUrl = msg.mediaUrl,
                                    width = msg.mediaWidth.coerceAtLeast(160),
                                    height = msg.mediaHeight.coerceAtLeast(160),
                                    contentDescription = msg.text.ifBlank { "Sticker" },
                                    imageLoader = imageLoader
                                )
                            }
                        } else {
                            ChatGifMediaView(
                                mediaUrl = msg.mediaUrl,
                                width = msg.mediaWidth,
                                height = msg.mediaHeight,
                                contentDescription = msg.text.ifBlank { "GIF" },
                                imageLoader = imageLoader
                            )
                        }
                        if (showMetaFooter) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(SameBeatColors.SurfaceCard.copy(alpha = 0.86f))
                                    .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(999.dp))
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                MessageMetaRow()
                            }
                        }
                    }
                } else {
                    val emojiSize = remember(msg.text, hasQuotedReply) {
                        if (hasQuotedReply) EmojiMessageSize.NORMAL
                        else EmojiSizingHelper.classify(msg.text)
                    }

                    if (emojiSize == EmojiMessageSize.JUMBO) {
                        // 1 emoji only: floating transparent (NO bubble background) + frosted meta pill underneath
                        Column(
                            horizontalAlignment = if (isOwn) Alignment.End else Alignment.Start,
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .combinedClickable(
                                    onClick = {},
                                    onLongClick = onLongPress,
                                    onDoubleClick = onDoubleTap
                                )
                                .padding(horizontal = 2.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = msg.text.trim(),
                                fontSize = EmojiSizingHelper.JUMBO_FONT_SP.sp,
                                lineHeight = 56.sp,
                                modifier = Modifier.padding(vertical = 2.dp)
                            )
                            if (showMetaFooter) {
                                Spacer(modifier = Modifier.height(2.dp))
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(SameBeatColors.SurfaceCard.copy(alpha = 0.86f))
                                        .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(999.dp))
                                        .padding(horizontal = 8.dp, vertical = 2.dp)
                                ) {
                                    MessageMetaRow()
                                }
                            }
                        }
                    } else {
                        val themeTokens = com.listen.samebeat.ui.theme.LocalSameBeatTheme.current
                        val bubbleBgModifier = if (isOwn) {
                            Modifier
                                .clip(bubbleShape)
                                .background(themeTokens.ownChatBubbleBrush)
                                .then(
                                    if (themeTokens.isGlassStyle && themeTokens.glassSheenBrush != null) {
                                        Modifier.background(themeTokens.glassSheenBrush)
                                    } else {
                                        Modifier
                                    }
                                )
                                .border(1.dp, themeTokens.ownChatBubbleBorder, bubbleShape)
                        } else {
                            Modifier
                                .clip(bubbleShape)
                                .background(themeTokens.otherChatBubbleBg)
                                .then(
                                    if (themeTokens.isGlassStyle && themeTokens.glassSheenBrush != null) {
                                        Modifier.background(themeTokens.glassSheenBrush)
                                    } else {
                                        Modifier
                                    }
                                )
                                .then(
                                    if (themeTokens.isGlassStyle && themeTokens.glassSpecularBorderBrush != null) {
                                        Modifier.border(1.dp, themeTokens.glassSpecularBorderBrush, bubbleShape)
                                    } else {
                                        Modifier.border(1.dp, themeTokens.otherChatBubbleBorder, bubbleShape)
                                    }
                                )
                        }

                        val (fontSizeSp, lineHeightSp, padH, padV) = when (emojiSize) {
                            EmojiMessageSize.LARGE -> arrayOf(EmojiSizingHelper.LARGE_FONT_SP, 44f, 14f, 10f)
                            EmojiMessageSize.MEDIUM -> arrayOf(EmojiSizingHelper.MEDIUM_FONT_SP, 36f, 12f, 9f)
                            else -> arrayOf(14.5f, 20f, 12f, 8f)
                        }

                        Column(
                            modifier = bubbleBgModifier
                                .combinedClickable(
                                    onClick = {},
                                    onLongClick = onLongPress,
                                    onDoubleClick = onDoubleTap
                                )
                                .padding(horizontal = padH.dp, vertical = padV.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            if (hasQuotedReply) {
                                InlineQuotedReplyBlock(
                                    author = msg.replyToAuthor,
                                    text = msg.replyToText,
                                    onClick = { onQuoteClick(msg.replyToId) }
                                )
                            }

                            Text(
                                text = if (emojiSize != EmojiMessageSize.NORMAL) msg.text.trim() else msg.text,
                                color = SameBeatColors.PrimaryText,
                                fontSize = fontSizeSp.sp,
                                lineHeight = lineHeightSp.sp
                            )

                            if (showMetaFooter) {
                                Box(modifier = Modifier.align(Alignment.End)) {
                                    MessageMetaRow()
                                }
                            }
                        }
                    }
                }

                // Failed send retry / remove pill (never let messages silently vanish)
                if (isOwn && msg.sendStatus == ChatSendStatus.FAILED) {
                    Row(
                        modifier = Modifier.padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(SameBeatColors.DangerCoral.copy(alpha = 0.14f))
                                .border(1.dp, SameBeatColors.DangerCoral.copy(alpha = 0.55f), RoundedCornerShape(999.dp))
                                .clickable(onClick = onRetry)
                                .padding(horizontal = 9.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Retry",
                                tint = SameBeatColors.DangerCoral,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = "Not sent • Tap to retry",
                                color = SameBeatColors.DangerCoral,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Text(
                            text = "Remove",
                            color = SameBeatColors.SecondaryText,
                            fontSize = 10.5.sp,
                            modifier = Modifier
                                .clickable(onClick = onDismissFailed)
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                        )
                    }
                }

                // Compact aggregated reaction pills underneath bubble
                if (aggregatedReactions.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(top = 4.dp)
                    ) {
                        aggregatedReactions.forEach { pill ->
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(
                                        if (pill.reactedByMe) SameBeatColors.AuroraCyan.copy(alpha = 0.16f)
                                        else SameBeatColors.SurfaceCard
                                    )
                                    .border(
                                        1.dp,
                                        if (pill.reactedByMe) SameBeatColors.AuroraCyan
                                        else SameBeatColors.BorderSubtle,
                                        RoundedCornerShape(999.dp)
                                    )
                                    .clickable { onToggleReaction(pill.emoji) }
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(text = pill.emoji, fontSize = 12.5.sp)
                                Text(
                                    text = pill.count.toString(),
                                    color = if (pill.reactedByMe) SameBeatColors.AuroraCyan
                                    else SameBeatColors.SecondaryText,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InlineQuotedReplyBlock(
    author: String,
    text: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color.Black.copy(alpha = 0.34f))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(2.5.dp)
                .height(26.dp)
                .clip(RoundedCornerShape(99.dp))
                .background(SameBeatColors.AuroraCyan)
        )
        Column(modifier = Modifier.weight(1f)) {
            if (author.isNotBlank()) {
                Text(
                    text = author.trimStart('@'),
                    color = SameBeatColors.AuroraCyan,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = text,
                color = SameBeatColors.SecondaryText,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SharedTrackChatCard(
    track: Track,
    isOwn: Boolean,
    replyToAuthor: String?,
    replyToText: String?,
    replyToId: String?,
    timestampMs: Long,
    imageLoader: ImageLoader,
    onLongPress: () -> Unit,
    onDoubleTap: () -> Unit,
    onQuoteClick: (String) -> Unit,
    onPlay: () -> Unit,
    onQueue: () -> Unit
) {
    val cardTokens = com.listen.samebeat.ui.theme.LocalSameBeatTheme.current
    val cardShape = RoundedCornerShape(18.dp)
    val cardMaxWidth = SameBeatTabletLayout.chatBubbleMaxWidthDp(
        androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.toFloat()
    ).coerceAtMost(380f).dp
    Column(
        modifier = Modifier
            .widthIn(min = 235.dp, max = cardMaxWidth)
            .let { mod ->
                when {
                    cardTokens.isGlassStyle -> mod
                        .clip(cardShape)
                        .background(cardTokens.surfaceCard)
                        .then(
                            if (cardTokens.glassSheenBrush != null) Modifier.background(cardTokens.glassSheenBrush)
                            else Modifier
                        )
                        .border(
                            width = 1.dp,
                            brush = cardTokens.glassSpecularBorderBrush
                                ?: SolidColor(cardTokens.borderHighlight),
                            shape = cardShape
                        )
                    cardTokens.isMinimalStyle -> mod
                        .clip(cardShape)
                        .background(cardTokens.surfaceCard)
                    else -> mod
                        .clip(cardShape)
                        .background(SameBeatColors.SurfaceCard)
                        .border(
                            1.dp,
                            if (isOwn) SameBeatColors.AuroraCyan.copy(alpha = 0.38f) else SameBeatColors.BorderSubtle,
                            cardShape
                        )
                }
            }
            .combinedClickable(
                onClick = {},
                onLongClick = onLongPress,
                onDoubleClick = onDoubleTap
            )
            .padding(11.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        if (!replyToText.isNullOrBlank()) {
            InlineQuotedReplyBlock(
                author = replyToAuthor.orEmpty(),
                text = replyToText,
                onClick = { replyToId?.let(onQuoteClick) }
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SameBeatArtwork(
                url = track.thumbUrl,
                contentDescription = track.title,
                imageLoader = imageLoader,
                cornerRadius = 11.dp,
                modifier = Modifier.size(50.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    color = SameBeatColors.PrimaryText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = track.artist.ifBlank { "Track" },
                    color = SameBeatColors.SecondaryText,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Outlined Queue pill
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(32.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(SameBeatColors.ElevatedSurface)
                    .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(999.dp))
                    .clickable(onClick = onQueue),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Queue",
                    color = SameBeatColors.PrimaryText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
            // Glowing Cyan Play pill
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(32.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(
                        Brush.horizontalGradient(
                            listOf(SameBeatColors.AuroraCyan, SameBeatColors.AuroraEmerald)
                        )
                    )
                    .clickable(onClick = onPlay),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Play",
                    color = Color(0xFF001317),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }
        }
        Text(
            text = formatChatTime(timestampMs),
            color = SameBeatColors.SecondaryText.copy(alpha = 0.72f),
            fontSize = 10.sp,
            modifier = Modifier.align(Alignment.End)
        )
    }
}

@Composable
private fun SenderAvatarCircle(
    name: String,
    avatarUrl: String,
    imageLoader: ImageLoader
) {
    if (avatarUrl.isNotBlank()) {
        SameBeatArtwork(
            url = avatarUrl,
            contentDescription = name,
            imageLoader = imageLoader,
            cornerRadius = 999.dp,
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .border(1.dp, SameBeatColors.BorderSubtle, CircleShape)
        )
    } else {
        val initial = name.trimStart('@').firstOrNull()?.uppercaseChar()?.toString() ?: "?"
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        listOf(
                            SameBeatColors.AuroraCyan.copy(alpha = 0.25f),
                            SameBeatColors.AuroraLavender.copy(alpha = 0.25f)
                        )
                    )
                )
                .border(1.dp, SameBeatColors.BorderSubtle, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = initial,
                color = SameBeatColors.PrimaryText,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun TypingIndicatorPill(
    typingMembers: List<TypingMember>,
    reducedMotion: Boolean,
    modifier: Modifier = Modifier
) {
    val label = remember(typingMembers) {
        when (typingMembers.size) {
            0 -> ""
            1 -> "@${typingMembers.first().displayName.trimStart('@')} is typing"
            2 -> "@${typingMembers[0].displayName.trimStart('@')} and @${typingMembers[1].displayName.trimStart('@')} are typing"
            else -> "${typingMembers.size} people are typing"
        }
    }
    if (label.isBlank()) return

    val dotAlphas = if (!reducedMotion) {
        val transition = rememberInfiniteTransition(label = "typingDots")
        val a1 by transition.animateFloat(
            initialValue = 0.3f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(450, delayMillis = 0), RepeatMode.Reverse),
            label = "d1"
        )
        val a2 by transition.animateFloat(
            initialValue = 0.3f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(450, delayMillis = 150), RepeatMode.Reverse),
            label = "d2"
        )
        val a3 by transition.animateFloat(
            initialValue = 0.3f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(450, delayMillis = 300), RepeatMode.Reverse),
            label = "d3"
        )
        listOf(a1, a2, a3)
    } else {
        listOf(0.9f, 0.7f, 0.5f)
    }

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(SameBeatColors.SurfaceCard)
                .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(999.dp))
                .padding(horizontal = 8.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(3.5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            dotAlphas.forEachIndexed { idx, alpha ->
                Box(
                    modifier = Modifier
                        .size(5.5.dp)
                        .alpha(alpha)
                        .clip(CircleShape)
                        .background(
                            if (idx == 1) SameBeatColors.AuroraEmerald else SameBeatColors.AuroraCyan
                        )
                )
            }
        }
        Text(
            text = label,
            color = SameBeatColors.SecondaryText,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ComposerReplyPreviewBar(
    target: ChatMessage,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(SameBeatColors.SurfaceCard)
            .border(1.dp, SameBeatColors.AuroraCyan.copy(alpha = 0.3f), RoundedCornerShape(14.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(28.dp)
                .clip(RoundedCornerShape(99.dp))
                .background(SameBeatColors.AuroraCyan)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Replying to @${target.senderName.trimStart('@')}",
                color = SameBeatColors.AuroraCyan,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = ChatMediaHelper.replyPreviewFor(target),
                color = SameBeatColors.SecondaryText,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "Cancel reply",
                tint = SameBeatColors.SecondaryText,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun ComposerEditPreviewBar(
    target: ChatMessage,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(SameBeatColors.SurfaceCard)
            .border(1.dp, SameBeatColors.AuroraEmerald.copy(alpha = 0.4f), RoundedCornerShape(14.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(28.dp)
                .clip(RoundedCornerShape(99.dp))
                .background(SameBeatColors.AuroraEmerald)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Editing message",
                color = SameBeatColors.AuroraEmerald,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = target.text,
                color = SameBeatColors.SecondaryText,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "Cancel edit",
                tint = SameBeatColors.SecondaryText,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatComposerPill(
    draftState: TextFieldState,
    receiveContentListener: ReceiveContentListener,
    isEditing: Boolean = false,
    isMediaPanelOpen: Boolean = false,
    isHost: Boolean = false,
    focusRequester: FocusRequester,
    onFieldFocused: () -> Unit,
    onSend: () -> Unit,
    onOpenShareTrack: () -> Unit,
    onOpenImagePicker: () -> Unit,
    onOpenCreatePoll: () -> Unit = {},
    onToggleMediaPanel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val canSend = ChatValidation.validate(draftState.text.toString()) is ChatValidation.Result.Valid
    val actionIconSize = if (isHost && !isEditing) 30.dp else 34.dp
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(26.dp))
            .background(SameBeatColors.SurfaceCard)
            .border(
                1.dp,
                if (isMediaPanelOpen) SameBeatColors.AuroraCyan.copy(alpha = 0.45f) else SameBeatColors.BorderSubtle,
                RoundedCornerShape(26.dp)
            )
            .padding(start = 6.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(1.dp)
    ) {
        IconButton(onClick = onOpenShareTrack, modifier = Modifier.size(actionIconSize)) {
            Icon(
                imageVector = Icons.Rounded.MusicNote,
                contentDescription = "Share track to chat",
                tint = SameBeatColors.AuroraCyan,
                modifier = Modifier.size(19.dp)
            )
        }
        IconButton(
            onClick = onOpenImagePicker,
            enabled = !isEditing,
            modifier = Modifier.size(actionIconSize)
        ) {
            Icon(
                imageVector = Icons.Rounded.Image,
                contentDescription = "Send image",
                tint = if (!isEditing) SameBeatColors.SecondaryText else SameBeatColors.SecondaryText.copy(alpha = 0.35f),
                modifier = Modifier.size(20.dp)
            )
        }
        if (isHost && !isEditing) {
            IconButton(
                onClick = onOpenCreatePoll,
                modifier = Modifier.size(actionIconSize)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Poll,
                    contentDescription = "Create poll",
                    tint = SameBeatColors.AuroraCyan,
                    modifier = Modifier.size(19.dp)
                )
            }
        }
        IconButton(onClick = onToggleMediaPanel, modifier = Modifier.size(actionIconSize)) {
            Icon(
                imageVector = Icons.Rounded.SentimentSatisfiedAlt,
                contentDescription = if (isMediaPanelOpen) "Switch to keyboard" else "Open emoji, GIF & sticker picker",
                tint = if (isMediaPanelOpen) SameBeatColors.AuroraCyan else SameBeatColors.SecondaryText,
                modifier = Modifier.size(20.dp)
            )
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 36.dp, max = 104.dp)
                .padding(horizontal = 6.dp, vertical = 6.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            BasicTextField(
                state = draftState,
                textStyle = TextStyle(
                    color = SameBeatColors.PrimaryText,
                    fontSize = 14.sp,
                    lineHeight = 19.sp
                ),
                cursorBrush = SolidColor(SameBeatColors.AuroraCyan),
                inputTransformation = InputTransformation.maxLength(ChatValidation.MAX_CHAT_CHARS),
                lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 4),
                decorator = { innerTextField ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (draftState.text.isEmpty()) {
                            Text(
                                text = "Message the room...",
                                color = SameBeatColors.SecondaryText.copy(alpha = 0.72f),
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        innerTextField()
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
                    .contentReceiver(receiveContentListener)
                    .onFocusChanged { state ->
                        if (state.isFocused) {
                            onFieldFocused()
                        }
                    }
            )
        }
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(
                    if (canSend) {
                        Brush.linearGradient(
                            listOf(SameBeatColors.AuroraCyan, SameBeatColors.AuroraEmerald)
                        )
                    } else {
                        Brush.linearGradient(
                            listOf(SameBeatColors.ElevatedSurface, SameBeatColors.ElevatedSurface)
                        )
                    }
                )
                .clickable(enabled = canSend, onClick = onSend),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.Send,
                contentDescription = if (isEditing) "Save edit" else "Send message",
                tint = if (canSend) Color(0xFF001317) else SameBeatColors.SecondaryText.copy(alpha = 0.5f),
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun MessageActionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(SameBeatColors.ElevatedSurface)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = label,
            color = tint,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShareTrackToChatSheet(
    currentTrack: Track?,
    queue: List<Track>,
    imageLoader: ImageLoader,
    onShareTrack: (Track) -> Unit,
    onDismiss: () -> Unit
) {
    val candidates = remember(currentTrack, queue) {
        buildList {
            if (currentTrack != null) add(currentTrack to "Now Playing")
            queue.take(15).forEach { t ->
                if (t.id != currentTrack?.id) add(t to "Up Next")
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SameBeatColors.SheetSurface,
        dragHandle = null
    ) {
        ForceDarkDialogSystemBars()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .heightIn(max = 420.dp)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Share a track to chat",
                    color = SameBeatColors.PrimaryText,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close",
                        tint = SameBeatColors.SecondaryText
                    )
                }
            }
            if (candidates.isEmpty()) {
                Text(
                    text = "Play or queue a song first to share it in chat.",
                    color = SameBeatColors.SecondaryText,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(vertical = 18.dp)
                )
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 14.dp)
                ) {
                    items(candidates, key = { (t, tag) -> "${tag}_${t.id}_${t.queueRowId}" }) { (track, tag) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(SameBeatColors.ElevatedSurface)
                                .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(14.dp))
                                .clickable { onShareTrack(track) }
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            SameBeatArtwork(
                                url = track.thumbUrl,
                                contentDescription = track.title,
                                imageLoader = imageLoader,
                                cornerRadius = 10.dp,
                                modifier = Modifier.size(44.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = track.title,
                                    color = SameBeatColors.PrimaryText,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${track.artist.ifBlank { "Track" }} • $tag",
                                    color = SameBeatColors.SecondaryText,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = "Share",
                                color = SameBeatColors.AuroraCyan,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun formatChatTime(timestampMs: Long): String {
    if (timestampMs <= 0L) return ""
    return runCatching {
        SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(timestampMs))
    }.getOrDefault("")
}
