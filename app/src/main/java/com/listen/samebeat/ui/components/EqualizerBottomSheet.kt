package com.listen.samebeat.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowInsetsControllerCompat
import com.listen.samebeat.playback.EqualizerBandUi
import com.listen.samebeat.playback.EqualizerPresetEngine
import com.listen.samebeat.playback.EqualizerUiState
import com.listen.samebeat.ui.theme.SameBeatColors
import kotlin.math.roundToInt

/**
 * Midnight Aurora OLED Equalizer bottom sheet with On/Off switch, preset chips,
 * glowing vertical frequency band sliders, and Bass Boost control.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EqualizerBottomSheet(
    state: EqualizerUiState,
    onToggleEnabled: (Boolean) -> Unit,
    onSelectPreset: (String) -> Unit,
    onSetBandLevel: (Int, Int) -> Unit,
    onSetBassBoost: (Int) -> Unit,
    onResetFlat: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SameBeatColors.SheetSurface,
        contentColor = SameBeatColors.PrimaryText,
        scrimColor = Color.Black.copy(alpha = 0.72f)
    ) {
        // Keep status & navigation bar icons crisp white on OLED dark sheet
        val view = LocalView.current
        SideEffect {
            val window = (view.parent as? DialogWindowProvider)?.window
            if (window != null) {
                WindowInsetsControllerCompat(window, view).apply {
                    isAppearanceLightStatusBars = false
                    isAppearanceLightNavigationBars = false
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 6.dp)
                .padding(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Header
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
                            .size(38.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                Brush.linearGradient(
                                    listOf(
                                        SameBeatColors.AuroraCyan.copy(alpha = 0.22f),
                                        SameBeatColors.AuroraLavender.copy(alpha = 0.22f)
                                    )
                                )
                            )
                            .border(1.dp, SameBeatColors.AuroraCyan.copy(alpha = 0.45f), RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.GraphicEq,
                            contentDescription = "Equalizer",
                            tint = SameBeatColors.AuroraCyan,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "Equalizer",
                            color = SameBeatColors.PrimaryText,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                        Text(
                            text = if (!state.supported) {
                                "Audio effects unavailable on this device"
                            } else if (state.enabled) {
                                "${state.preset} • Active"
                            } else {
                                "Off"
                            },
                            color = if (state.enabled && state.supported) {
                                SameBeatColors.AuroraEmerald
                            } else {
                                SameBeatColors.SecondaryText
                            },
                            fontSize = 12.sp,
                            maxLines = 1
                        )
                    }
                }

                Switch(
                    checked = state.enabled,
                    onCheckedChange = onToggleEnabled,
                    enabled = state.supported,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.Black,
                        checkedTrackColor = SameBeatColors.AuroraCyan,
                        uncheckedThumbColor = SameBeatColors.SecondaryText,
                        uncheckedTrackColor = SameBeatColors.ElevatedSurface
                    )
                )
            }

            // Preset chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                EqualizerPresetEngine.ALL_PRESETS.forEach { preset ->
                    val selected = state.enabled && state.preset == preset
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(
                                if (selected) SameBeatColors.AuroraCyan.copy(alpha = 0.18f)
                                else SameBeatColors.ElevatedSurface
                            )
                            .border(
                                1.dp,
                                if (selected) SameBeatColors.AuroraCyan
                                else SameBeatColors.BorderSubtle,
                                RoundedCornerShape(999.dp)
                            )
                            .clickable(enabled = state.supported) { onSelectPreset(preset) }
                            .padding(horizontal = 13.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = preset,
                            color = if (selected) SameBeatColors.AuroraCyan else SameBeatColors.PrimaryText,
                            fontSize = 12.5.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1
                        )
                    }
                }
            }

            // Vertical Glowing Aurora Band Sliders
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color.Black.copy(alpha = 0.65f))
                    .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(20.dp))
                    .padding(horizontal = 12.dp, vertical = 14.dp)
                    .alpha(if (state.enabled && state.supported) 1f else 0.45f)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    state.bands.forEach { band ->
                        EqualizerBandColumn(
                            band = band,
                            minLevelMb = state.minLevelMb,
                            maxLevelMb = state.maxLevelMb,
                            enabled = state.supported,
                            onLevelChange = { newMb -> onSetBandLevel(band.index, newMb) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // Bass Boost + Reset Row
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(SameBeatColors.ElevatedSurface)
                    .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(18.dp))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Bass Boost",
                        color = SameBeatColors.PrimaryText,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val pct = (state.bassBoostStrength / 10).coerceIn(0, 100)
                        Text(
                            text = if (state.bassBoostSupported) "$pct%" else "N/A",
                            color = SameBeatColors.AuroraLavender,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(SameBeatColors.SurfaceCard)
                                .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(999.dp))
                                .clickable(enabled = state.supported) { onResetFlat() }
                                .padding(horizontal = 9.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Reset Flat",
                                tint = SameBeatColors.SecondaryText,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "Reset",
                                color = SameBeatColors.SecondaryText,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }
                }

                Slider(
                    value = state.bassBoostStrength.toFloat(),
                    onValueChange = { onSetBassBoost(it.roundToInt()) },
                    valueRange = 0f..EqualizerPresetEngine.MAX_BASS_BOOST_STRENGTH.toFloat(),
                    enabled = state.supported && state.bassBoostSupported,
                    colors = SliderDefaults.colors(
                        thumbColor = SameBeatColors.AuroraLavender,
                        activeTrackColor = SameBeatColors.AuroraLavender,
                        inactiveTrackColor = SameBeatColors.BorderSubtle
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun EqualizerBandColumn(
    band: EqualizerBandUi,
    minLevelMb: Int,
    maxLevelMb: Int,
    enabled: Boolean,
    onLevelChange: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val span = (maxLevelMb - minLevelMb).coerceAtLeast(1)
    val fraction = ((band.levelMb - minLevelMb).toFloat() / span.toFloat()).coerceIn(0f, 1f)

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = EqualizerPresetEngine.formatDbLabel(band.levelMb).replace(" dB", ""),
            color = if (band.levelMb != 0) SameBeatColors.AuroraCyan else SameBeatColors.SecondaryText,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            maxLines = 1
        )

        Box(
            modifier = Modifier
                .width(40.dp)
                .height(152.dp)
                .pointerInput(enabled, minLevelMb, maxLevelMb) {
                    if (!enabled) return@pointerInput
                    detectTapGestures { offset ->
                        val norm = (1f - (offset.y / size.height.coerceAtLeast(1))).coerceIn(0f, 1f)
                        val level = (minLevelMb + norm * span).roundToInt()
                        onLevelChange(level)
                    }
                }
                .pointerInput(enabled, minLevelMb, maxLevelMb) {
                    if (!enabled) return@pointerInput
                    detectVerticalDragGestures { change, _ ->
                        change.consume()
                        val norm = (1f - (change.position.y / size.height.coerceAtLeast(1))).coerceIn(0f, 1f)
                        val level = (minLevelMb + norm * span).roundToInt()
                        onLevelChange(level)
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val trackW = 6.dp.toPx()
                val centerX = size.width / 2f
                val padY = 10.dp.toPx()
                val usableH = (size.height - padY * 2f).coerceAtLeast(1f)
                val thumbY = padY + (1f - fraction) * usableH
                val midY = padY + usableH * 0.5f

                // Inactive rail
                drawRoundRect(
                    color = SameBeatColors.BorderSubtle,
                    topLeft = Offset(centerX - trackW / 2f, padY),
                    size = Size(trackW, usableH),
                    cornerRadius = CornerRadius(trackW / 2f, trackW / 2f)
                )

                // Zero dB center tick
                drawLine(
                    color = SameBeatColors.SecondaryText.copy(alpha = 0.45f),
                    start = Offset(centerX - 8.dp.toPx(), midY),
                    end = Offset(centerX + 8.dp.toPx(), midY),
                    strokeWidth = 1.dp.toPx()
                )

                // Glowing Aurora active fill from bottom to thumb
                val activeTop = thumbY
                val activeHeight = (padY + usableH - thumbY).coerceAtLeast(0f)
                if (activeHeight > 0f) {
                    drawRoundRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                SameBeatColors.AuroraCyan,
                                SameBeatColors.AuroraEmerald,
                                SameBeatColors.AuroraLavender
                            ),
                            startY = padY,
                            endY = padY + usableH
                        ),
                        topLeft = Offset(centerX - trackW / 2f, activeTop),
                        size = Size(trackW, activeHeight),
                        cornerRadius = CornerRadius(trackW / 2f, trackW / 2f)
                    )
                }

                // Soft outer halo + crisp thumb
                drawCircle(
                    color = SameBeatColors.AuroraCyan.copy(alpha = 0.32f),
                    radius = 12.dp.toPx(),
                    center = Offset(centerX, thumbY)
                )
                drawCircle(
                    color = SameBeatColors.PrimaryText,
                    radius = 7.dp.toPx(),
                    center = Offset(centerX, thumbY)
                )
            }
        }

        Text(
            text = band.label,
            color = SameBeatColors.SecondaryText,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            maxLines = 1
        )
    }
}
