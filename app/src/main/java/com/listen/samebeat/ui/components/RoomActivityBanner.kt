package com.listen.samebeat.ui.components

import android.provider.Settings
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ExitToApp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.listen.samebeat.data.model.RoomActivityEvent
import com.listen.samebeat.data.model.RoomActivityType
import com.listen.samebeat.ui.theme.SameBeatColors
import kotlinx.coroutines.delay

private val BannerSurfaceColor = Color(0xF20E1015) // #0E1015 at ~95% alpha
private val LeaveSlateColor = Color(0xFF64748B)

/**
 * Floating Midnight Aurora OLED activity pill displayed near the top below the room header
 * when listeners join or leave the active room. Supports spring entrance, pulsing join halo,
 * reduced-motion fallback, light haptic tick, and tap/swipe-up early dismissal.
 */
@Composable
fun RoomActivityBannerOverlay(
    event: RoomActivityEvent?,
    imageLoader: ImageLoader,
    onDismiss: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current
    val reducedMotion = remember(context) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        }.getOrDefault(false)
    }

    // Retain the last non-null event briefly so exit animation renders smoothly
    var renderedEvent by remember { mutableStateOf(event) }
    var visible by remember { mutableStateOf(false) }

    LaunchedEffect(event?.id) {
        if (event != null) {
            renderedEvent = event
            visible = true
            runCatching {
                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
            delay(3_200L)
            visible = false
            delay(if (reducedMotion) 40L else 240L)
            onDismiss(event.id)
        } else {
            visible = false
        }
    }

    val swipeDismissThresholdPx = with(density) { 26.dp.toPx() }

    Box(
        modifier = modifier
            .statusBarsPadding()
            .padding(top = 64.dp, start = 16.dp, end = 16.dp),
        contentAlignment = Alignment.TopCenter
    ) {
        val enterAnim = if (reducedMotion) {
            fadeIn(animationSpec = tween(100))
        } else {
            slideInVertically(
                initialOffsetY = { -it - 40 },
                animationSpec = spring(
                    dampingRatio = 0.72f,
                    stiffness = Spring.StiffnessMediumLow
                )
            ) + scaleIn(
                initialScale = 0.88f,
                animationSpec = spring(
                    dampingRatio = 0.74f,
                    stiffness = Spring.StiffnessMediumLow
                )
            ) + fadeIn(animationSpec = tween(180))
        }

        val exitAnim = if (reducedMotion) {
            fadeOut(animationSpec = tween(80))
        } else {
            slideOutVertically(
                targetOffsetY = { -it - 32 },
                animationSpec = tween(220)
            ) + fadeOut(animationSpec = tween(190))
        }

        AnimatedVisibility(
            visible = visible && renderedEvent != null,
            enter = enterAnim,
            exit = exitAnim
        ) {
            val active = renderedEvent ?: return@AnimatedVisibility
            var dragOffsetY by remember(active.id) { mutableFloatStateOf(0f) }

            RoomActivityPillCard(
                event = active,
                imageLoader = imageLoader,
                reducedMotion = reducedMotion,
                modifier = Modifier
                    .graphicsLayer {
                        translationY = dragOffsetY.coerceAtMost(0f)
                    }
                    .pointerInput(active.id) {
                        detectVerticalDragGestures(
                            onDragEnd = {
                                if (dragOffsetY < -swipeDismissThresholdPx) {
                                    visible = false
                                    onDismiss(active.id)
                                }
                                dragOffsetY = 0f
                            },
                            onDragCancel = { dragOffsetY = 0f },
                            onVerticalDrag = { change, dragAmount ->
                                change.consume()
                                dragOffsetY = (dragOffsetY + dragAmount).coerceAtMost(0f)
                            }
                        )
                    }
                    .clickable {
                        visible = false
                        onDismiss(active.id)
                    }
            )
        }
    }
}

@Composable
private fun RoomActivityPillCard(
    event: RoomActivityEvent,
    imageLoader: ImageLoader,
    reducedMotion: Boolean,
    modifier: Modifier = Modifier
) {
    val isJoin = event.type == RoomActivityType.JOINED
    val glowAlpha = if (reducedMotion) {
        0.75f
    } else {
        val infinite = rememberInfiniteTransition(label = "roomActivityGlow")
        infinite.animateFloat(
            initialValue = 0.45f,
            targetValue = 0.95f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1_400, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "borderGlowAlpha"
        ).value
    }

    val pulseScale = if (reducedMotion || !isJoin) {
        1f
    } else {
        val infinite = rememberInfiniteTransition(label = "roomActivityPulse")
        infinite.animateFloat(
            initialValue = 1.0f,
            targetValue = 1.18f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1_100, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "avatarPulseScale"
        ).value
    }

    val borderBrush = if (isJoin) {
        Brush.horizontalGradient(
            listOf(
                SameBeatColors.AuroraCyan.copy(alpha = glowAlpha),
                SameBeatColors.AuroraEmerald.copy(alpha = glowAlpha)
            )
        )
    } else {
        Brush.horizontalGradient(
            listOf(
                SameBeatColors.AuroraLavender.copy(alpha = glowAlpha * 0.72f),
                LeaveSlateColor.copy(alpha = glowAlpha * 0.65f)
            )
        )
    }

    val shadowColor = if (isJoin) SameBeatColors.AuroraCyan else SameBeatColors.AuroraLavender

    Row(
        modifier = modifier
            .widthIn(min = 180.dp, max = 340.dp)
            .shadow(
                elevation = 14.dp,
                shape = RoundedCornerShape(999.dp),
                ambientColor = shadowColor,
                spotColor = shadowColor
            )
            .clip(RoundedCornerShape(999.dp))
            .background(BannerSurfaceColor)
            .border(1.dp, borderBrush, RoundedCornerShape(999.dp))
            .padding(start = 8.dp, end = 14.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (isJoin) {
            JoinAvatarBadge(
                displayName = event.displayName,
                avatarUrl = event.avatarUrl,
                imageLoader = imageLoader,
                pulseScale = pulseScale
            )
        } else {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(SameBeatColors.AuroraLavender.copy(alpha = 0.14f))
                    .border(1.dp, SameBeatColors.AuroraLavender.copy(alpha = 0.45f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ExitToApp,
                    contentDescription = null,
                    tint = SameBeatColors.AuroraLavender,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f, fill = false)
        ) {
            Text(
                text = event.formattedHandle,
                color = SameBeatColors.PrimaryText,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = if (isJoin) "joined the vibe" else "left the room",
                color = SameBeatColors.SecondaryText,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false
            )
        }

        if (isJoin) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(SameBeatColors.AuroraEmerald)
            )
        }
    }
}

@Composable
private fun JoinAvatarBadge(
    displayName: String,
    avatarUrl: String,
    imageLoader: ImageLoader,
    pulseScale: Float
) {
    val context = LocalContext.current
    val initial = displayName.trim().removePrefix("@").firstOrNull()?.uppercaseChar()?.toString() ?: "S"
    val hasValidPhoto = avatarUrl.startsWith("http://") || avatarUrl.startsWith("https://")

    Box(
        modifier = Modifier.size(36.dp),
        contentAlignment = Alignment.Center
    ) {
        // Soft pulsing Aurora ring behind the avatar
        Box(
            modifier = Modifier
                .size(32.dp)
                .graphicsLayer {
                    scaleX = pulseScale
                    scaleY = pulseScale
                    alpha = (1.28f - pulseScale).coerceIn(0.12f, 0.45f)
                }
                .clip(CircleShape)
                .border(
                    width = 1.5.dp,
                    brush = Brush.linearGradient(
                        listOf(SameBeatColors.AuroraCyan, SameBeatColors.AuroraEmerald)
                    ),
                    shape = CircleShape
                )
        )

        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        listOf(
                            SameBeatColors.AuroraCyan.copy(alpha = 0.24f),
                            SameBeatColors.AuroraEmerald.copy(alpha = 0.24f)
                        )
                    )
                )
                .border(1.dp, SameBeatColors.AuroraCyan.copy(alpha = 0.7f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (hasValidPhoto) {
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(avatarUrl)
                        .crossfade(true)
                        .build(),
                    imageLoader = imageLoader,
                    contentDescription = displayName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                )
            } else {
                Text(
                    text = initial,
                    color = SameBeatColors.PrimaryText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}
