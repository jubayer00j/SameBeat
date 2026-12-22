package com.listen.samebeat.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.listen.samebeat.BuildConfig
import com.listen.samebeat.data.update.AppUpdateManager
import com.listen.samebeat.data.update.ReleaseConfig
import com.listen.samebeat.data.update.UpdateDownloadState
import com.listen.samebeat.ui.components.LiveLogoState
import com.listen.samebeat.ui.components.LiveSameBeatLogo
import com.listen.samebeat.ui.theme.SameBeatColors

/**
 * Full-screen, non-dismissible Midnight Aurora mandatory update gate.
 * Blocks all navigation and intercepts the system back button (`BackHandler(enabled = true) {}`).
 */
@Composable
fun ForceUpdateScreen(
    config: ReleaseConfig,
    downloadState: UpdateDownloadState,
    onUpdateNow: () -> Unit,
    onOpenInstallPermissionSettings: () -> Unit,
    onRelaunchInstaller: () -> Unit
) {
    // Non-dismissible: swallow system back button completely
    BackHandler(enabled = true) {}

    val isBusy = downloadState is UpdateDownloadState.Downloading ||
        downloadState is UpdateDownloadState.Verifying
    val highlights = config.parsedHighlights().ifEmpty {
        listOf(
            "Essential playback & real-time room sync upgrades",
            "Security, stability, and performance improvements"
        )
    }
    val targetVersionLabel = config.latestVersionName
        .trim()
        .removePrefix("v")
        .ifBlank { "b${config.latestVersionCode}" }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(SameBeatColors.Background)
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentAlignment = Alignment.Center
    ) {
        // Ambient radial Aurora glow behind the card
        Box(
            modifier = Modifier
                .size(320.dp)
                .align(Alignment.TopCenter)
                .padding(top = 24.dp)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            SameBeatColors.AuroraCyan.copy(alpha = 0.22f),
                            SameBeatColors.AuroraEmerald.copy(alpha = 0.11f),
                            SameBeatColors.AuroraLavender.copy(alpha = 0.08f),
                            Color.Transparent
                        )
                    )
                )
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(28.dp))
                    .background(SameBeatColors.SurfaceCard)
                    .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(28.dp))
                    .padding(horizontal = 22.dp, vertical = 26.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                LiveSameBeatLogo(
                    state = if (isBusy) LiveLogoState.BUFFERING else LiveLogoState.PLAYING,
                    size = 86.dp,
                    showHaloRings = true
                )

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = "Time to Upgrade SameBeat",
                    color = SameBeatColors.PrimaryText,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(8.dp))

                // Version badge: v1.0.1 -> v1.0.2
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(SameBeatColors.ElevatedSurface)
                        .border(1.dp, SameBeatColors.CyanBorder, RoundedCornerShape(999.dp))
                        .padding(horizontal = 14.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = "v${BuildConfig.VERSION_NAME}  →  v$targetVersionLabel",
                        color = SameBeatColors.AuroraCyan,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = "A required update is available to keep synced rooms, audio streaming, and lyrics running smoothly.",
                    color = SameBeatColors.SecondaryText,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(18.dp))

                // What's new frosted container
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(SameBeatColors.Background)
                        .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(18.dp))
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    Text(
                        text = "What's new",
                        color = SameBeatColors.PrimaryText,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                    highlights.forEach { bullet ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top
                        ) {
                            Box(
                                modifier = Modifier
                                    .padding(top = 6.dp)
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(SameBeatColors.AuroraGradient)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = bullet,
                                color = SameBeatColors.SecondaryText,
                                fontSize = 13.sp,
                                lineHeight = 18.5.sp,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(22.dp))

                // Morphing Action / Progress Area
                AnimatedContent(
                    targetState = downloadState,
                    transitionSpec = {
                        fadeIn(tween(220)) togetherWith fadeOut(tween(180))
                    },
                    label = "forceUpdateActionMorph",
                    modifier = Modifier.fillMaxWidth()
                ) { state ->
                    when (state) {
                        is UpdateDownloadState.Idle -> {
                            AuroraPrimaryUpdateButton(
                                label = "Update Now",
                                icon = Icons.Rounded.Download,
                                onClick = onUpdateNow
                            )
                        }

                        is UpdateDownloadState.Downloading -> {
                            AuroraDownloadProgressBlock(
                                progressPercent = state.progressPercent,
                                downloadedBytes = state.downloadedBytes,
                                totalBytes = state.totalBytes
                            )
                        }

                        is UpdateDownloadState.Verifying -> {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                AuroraProgressBar(fraction = 1f, indeterminate = true)
                                Text(
                                    text = "Verifying APK integrity...",
                                    color = SameBeatColors.AuroraCyan,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                            }
                        }

                        is UpdateDownloadState.NeedsInstallPermission -> {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(SameBeatColors.ElevatedSurface)
                                        .border(1.dp, SameBeatColors.CyanBorder, RoundedCornerShape(14.dp))
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Security,
                                        contentDescription = null,
                                        tint = SameBeatColors.AuroraCyan,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        text = "Enable \"Install unknown apps\" for SameBeat — installation will resume automatically when you return.",
                                        color = SameBeatColors.PrimaryText,
                                        fontSize = 12.5.sp,
                                        lineHeight = 17.sp,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                AuroraPrimaryUpdateButton(
                                    label = "Allow & Install",
                                    icon = Icons.Rounded.InstallMobile,
                                    onClick = onOpenInstallPermissionSettings
                                )
                            }
                        }

                        is UpdateDownloadState.ReadyToInstall -> {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = "Download complete — ready to install",
                                    color = SameBeatColors.AuroraEmerald,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                                AuroraPrimaryUpdateButton(
                                    label = "Install Update",
                                    icon = Icons.Rounded.InstallMobile,
                                    onClick = onRelaunchInstaller
                                )
                            }
                        }

                        is UpdateDownloadState.Error -> {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = state.message,
                                    color = SameBeatColors.DangerCoral,
                                    fontSize = 12.5.sp,
                                    lineHeight = 17.sp,
                                    textAlign = TextAlign.Center
                                )
                                AuroraPrimaryUpdateButton(
                                    label = "Retry Download",
                                    icon = Icons.Rounded.Refresh,
                                    onClick = onUpdateNow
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
private fun AuroraPrimaryUpdateButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .shadow(
                elevation = 14.dp,
                shape = RoundedCornerShape(999.dp),
                ambientColor = SameBeatColors.AuroraCyan,
                spotColor = SameBeatColors.AuroraCyan
            )
            .clip(RoundedCornerShape(999.dp))
            .background(SameBeatColors.AuroraGradient)
            .clickable(onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = Color.Black,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = label,
            color = Color.Black,
            fontSize = 15.5.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun AuroraDownloadProgressBlock(
    progressPercent: Int,
    downloadedBytes: Long,
    totalBytes: Long
) {
    val isIndeterminate = progressPercent < 0 || totalBytes <= 0L
    val targetFraction = if (isIndeterminate) 0.45f else (progressPercent / 100f).coerceIn(0f, 1f)
    val animatedFraction by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "apkDownloadFraction"
    )
    val statusText = if (totalBytes > 0L && progressPercent >= 0) {
        "Downloading $progressPercent% • ${AppUpdateManager.formatBytesMb(downloadedBytes)} / ${AppUpdateManager.formatBytesMb(totalBytes)}"
    } else {
        "Downloading • ${AppUpdateManager.formatBytesMb(downloadedBytes)}"
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        AuroraProgressBar(fraction = animatedFraction, indeterminate = isIndeterminate)
        Text(
            text = statusText,
            color = SameBeatColors.PrimaryText,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
private fun AuroraProgressBar(
    fraction: Float,
    indeterminate: Boolean
) {
    val pulseTransition = rememberInfiniteTransition(label = "auroraProgressPulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.65f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 750, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseAlpha"
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(12.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(SameBeatColors.ElevatedSurface)
            .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(999.dp))
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth(if (indeterminate) 0.55f else fraction.coerceIn(0.02f, 1f))
                .clip(RoundedCornerShape(999.dp))
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            SameBeatColors.AuroraCyan.copy(alpha = if (indeterminate) pulseAlpha else 1f),
                            SameBeatColors.AuroraEmerald.copy(alpha = if (indeterminate) pulseAlpha else 1f),
                            SameBeatColors.AuroraLavender.copy(alpha = if (indeterminate) pulseAlpha else 1f)
                        )
                    )
                )
        )
    }
}
