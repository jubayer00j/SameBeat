package com.listen.samebeat.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import android.os.Build
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.listen.samebeat.data.lyrics.KaraokeTimingEngine
import com.listen.samebeat.data.lyrics.LyricLine
import com.listen.samebeat.data.lyrics.LyricsParser
import com.listen.samebeat.data.lyrics.LyricsProvider
import com.listen.samebeat.data.lyrics.LyricsRomanizer
import com.listen.samebeat.data.lyrics.LyricsUiState
import com.listen.samebeat.data.lyrics.TrackLyrics
import com.listen.samebeat.data.model.Track
import com.listen.samebeat.ui.theme.LocalSameBeatTheme
import com.listen.samebeat.ui.theme.SameBeatColors
import com.listen.samebeat.ui.theme.sameBeatAppBackdrop
import com.listen.samebeat.ui.theme.sameBeatCardSurface
import com.listen.samebeat.ui.theme.sameBeatGlassPill
import kotlinx.coroutines.launch
import java.util.Locale

private val DimmedLyricColor = Color(0xFF64748B)
private val ActiveLyricBg = Color(0x1C22D3EE)
private val ActiveLyricBorder = Color(0x5522D3EE)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LyricsBottomSheet(
    track: Track?,
    lyricsState: LyricsUiState,
    positionMs: Long,
    isPlaying: Boolean = true,
    isBuffering: Boolean = false,
    lyricsFontScale: Float = 1.0f,
    imageLoader: ImageLoader,
    onSeek: (Long) -> Unit,
    onRetryFetch: () -> Unit,
    onSelectProvider: (LyricsProvider) -> Unit,
    onAdjustSyncOffset: (Long) -> Unit,
    onResetSyncOffset: () -> Unit,
    onRestoreManualLyrics: () -> Unit,
    onReplaceManualWithPreview: () -> Unit,
    onSaveManualLyrics: (String) -> Unit,
    isRomanized: Boolean = false,
    onToggleRomanized: () -> Unit = {},
    karaokeSweepEnabled: Boolean = true,
    onDismiss: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var isEditingManual by remember(track?.id) { mutableStateOf(false) }
    var manualDraft by remember(track?.id) { mutableStateOf("") }
    val reducedMotion = remember(context) {
        runCatching {
            android.provider.Settings.Global.getFloat(
                context.contentResolver,
                android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        }.getOrDefault(false)
    }

    var rawAccent by remember(track?.thumbUrl) { mutableStateOf(SameBeatColors.AuroraCyan) }
    LaunchedEffect(track?.thumbUrl) {
        val url = track?.thumbUrl?.takeIf { it.isNotBlank() } ?: run {
            rawAccent = SameBeatColors.AuroraCyan
            return@LaunchedEffect
        }
        val extracted = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val req = ImageRequest.Builder(context)
                    .data(url)
                    .size(96, 96)
                    .allowHardware(false)
                    .build()
                val res = imageLoader.execute(req) as? SuccessResult
                val bmp = res?.image?.toBitmap()
                    ?: return@runCatching null
                val palette = androidx.palette.graphics.Palette.from(bmp).maximumColorCount(12).generate()
                val rgb = palette.vibrantSwatch?.rgb
                    ?: palette.lightVibrantSwatch?.rgb
                    ?: palette.dominantSwatch?.rgb
                    ?: return@runCatching null
                val hsl = FloatArray(3)
                androidx.core.graphics.ColorUtils.colorToHSL(rgb, hsl)
                hsl[1] = hsl[1].coerceIn(0.45f, 0.90f)
                hsl[2] = hsl[2].coerceIn(0.60f, 0.78f)
                Color(androidx.core.graphics.ColorUtils.HSLToColor(hsl))
            }.getOrNull()
        }
        rawAccent = extracted ?: SameBeatColors.AuroraCyan
    }
    val accentColor by animateColorAsState(
        targetValue = rawAccent,
        animationSpec = tween(420),
        label = "lyricsSheetAccent"
    )

    val selectedProvider = when (lyricsState) {
        is LyricsUiState.Found -> lyricsState.lyrics.preferredProvider
        is LyricsUiState.Loading -> lyricsState.provider
        is LyricsUiState.NotFound -> lyricsState.provider
        LyricsUiState.Idle -> LyricsProvider.AUTO
    }

    val hasNonLatinScript = remember(lyricsState) {
        (lyricsState as? LyricsUiState.Found)?.let { found ->
            LyricsRomanizer.containsNonLatinScript(found.lyrics)
        } == true
    }

    val themeTokens = LocalSameBeatTheme.current
    val config = androidx.compose.ui.platform.LocalConfiguration.current
    val isLandscapeTablet = SameBeatTabletLayout.useTwoColumnNowPlaying(
        widthDp = config.screenWidthDp.toFloat(),
        heightDp = config.screenHeightDp.toFloat()
    )
    val sheetMaxWidthDp = SameBeatTabletLayout.modalSheetMaxWidthDp(
        widthDp = config.screenWidthDp.toFloat(),
        heightDp = config.screenHeightDp.toFloat(),
        allowWideLandscape = true
    ).dp
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetMaxWidth = sheetMaxWidthDp,
        containerColor = SameBeatColors.SheetSurface,
        contentColor = SameBeatColors.PrimaryText,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 6.dp)
                    .width(42.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (themeTokens.isGlassStyle) themeTokens.borderHighlight else SameBeatColors.BorderSubtle)
            )
        }
    ) {
        ForceDarkDialogSystemBars()

        val providerAndOffsetControls: @Composable () -> Unit = {
            if (track != null && !isEditingManual) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LyricsProvider.entries.forEach { provider ->
                        val isSelected = selectedProvider == provider
                        val chipShape = RoundedCornerShape(999.dp)
                        Box(
                            modifier = Modifier
                                .let { mod ->
                                    if (themeTokens.isGlassStyle || themeTokens.isMinimalStyle) {
                                        mod.sameBeatGlassPill(
                                            shape = chipShape,
                                            tokens = themeTokens,
                                            active = isSelected
                                        )
                                    } else {
                                        mod
                                            .clip(chipShape)
                                            .background(
                                                if (isSelected) SameBeatColors.AuroraCyan.copy(alpha = 0.18f)
                                                else SameBeatColors.ElevatedSurface
                                            )
                                            .border(
                                                width = 1.dp,
                                                color = if (isSelected) SameBeatColors.AuroraCyan else SameBeatColors.BorderSubtle,
                                                shape = chipShape
                                            )
                                    }
                                }
                                .clickable { onSelectProvider(provider) }
                                .padding(horizontal = 11.dp, vertical = 5.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = provider.label,
                                color = when {
                                    isSelected && themeTokens.isMinimalStyle -> Color(0xFF080808)
                                    isSelected && themeTokens.isGlassStyle -> Color.White
                                    isSelected -> SameBeatColors.AuroraCyan
                                    else -> SameBeatColors.SecondaryText
                                },
                                fontSize = 11.5.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }

                if (lyricsState is LyricsUiState.Found && lyricsState.lyrics.isSynced) {
                    Spacer(modifier = Modifier.height(8.dp))
                    LyricsSyncOffsetStrip(
                        offsetMs = lyricsState.lyrics.syncOffsetMs,
                        onStepBack = { onAdjustSyncOffset(-500L) },
                        onReset = onResetSyncOffset,
                        onStepForward = { onAdjustSyncOffset(500L) }
                    )
                }

                if (lyricsState is LyricsUiState.Found && lyricsState.isPreviewingOverManual) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(SameBeatColors.AuroraCyan.copy(alpha = 0.10f))
                            .border(1.dp, SameBeatColors.AuroraCyan.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Previewing ${lyricsState.lyrics.source.label} • Custom lyrics saved",
                            color = SameBeatColors.PrimaryText,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(SameBeatColors.AuroraCyan.copy(alpha = 0.22f))
                                .border(1.dp, SameBeatColors.AuroraCyan, RoundedCornerShape(999.dp))
                                .clickable(onClick = onRestoreManualLyrics)
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = "Restore",
                                color = SameBeatColors.AuroraCyan,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(SameBeatColors.ElevatedSurface)
                                .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(999.dp))
                                .clickable(onClick = onReplaceManualWithPreview)
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = "Replace",
                                color = SameBeatColors.SecondaryText,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                } else if (lyricsState is LyricsUiState.Found && !lyricsState.notice.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(SameBeatColors.ElevatedSurface)
                            .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = lyricsState.notice,
                            color = SameBeatColors.SecondaryText,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        val lyricsBodyBox: @Composable (Modifier) -> Unit = { boxMod ->
            val lyricsContainerShape = RoundedCornerShape(22.dp)
            Box(
                modifier = boxMod.let { mod ->
                    when {
                        themeTokens.isGlassStyle ->
                            mod.sameBeatCardSurface(shape = lyricsContainerShape, tokens = themeTokens)
                        themeTokens.isMinimalStyle ->
                            mod
                                .clip(lyricsContainerShape)
                                .background(SameBeatColors.Background)
                        else ->
                            mod
                                .clip(lyricsContainerShape)
                                .background(SameBeatColors.Background)
                                .border(1.dp, SameBeatColors.BorderSubtle, lyricsContainerShape)
                    }
                }
            ) {
                when {
                    track == null -> {
                        EmptyLyricsPlaceholder(
                            title = "No track playing",
                            subtitle = "Start a song from Discover to view synced lyrics.",
                            showActions = false,
                            onPasteClick = {},
                            onRetryClick = {}
                        )
                    }

                    isEditingManual -> {
                        ManualLyricsPasteView(
                            draft = manualDraft,
                            onDraftChange = { manualDraft = it },
                            onCancel = { isEditingManual = false },
                            onSave = {
                                onSaveManualLyrics(manualDraft)
                                isEditingManual = false
                            }
                        )
                    }

                    lyricsState is LyricsUiState.Idle || lyricsState is LyricsUiState.Loading -> {
                        val loadingProvider = (lyricsState as? LyricsUiState.Loading)?.provider ?: LyricsProvider.AUTO
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            CircularProgressIndicator(
                                color = SameBeatColors.AuroraCyan,
                                trackColor = SameBeatColors.BorderSubtle,
                                strokeWidth = 2.8.dp,
                                modifier = Modifier.size(34.dp)
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                text = if (loadingProvider == LyricsProvider.AUTO) {
                                    "Finding lyrics..."
                                } else {
                                    "Fetching from ${loadingProvider.label}..."
                                },
                                color = SameBeatColors.PrimaryText,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = if (loadingProvider == LyricsProvider.AUTO) {
                                    "Checking LRCLIB, NetEase, Built-in & Captions"
                                } else {
                                    "Matching track duration & timestamps"
                                },
                                color = SameBeatColors.SecondaryText,
                                fontSize = 12.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 24.dp)
                            )
                        }
                    }

                    lyricsState is LyricsUiState.NotFound -> {
                        val providerLabel = lyricsState.provider.label
                        EmptyLyricsPlaceholder(
                            title = if (lyricsState.provider == LyricsProvider.AUTO) {
                                "No lyrics found for this track"
                            } else {
                                "No lyrics on $providerLabel"
                            },
                            subtitle = if (lyricsState.provider == LyricsProvider.AUTO) {
                                "You can paste plain text or .lrc synced lyrics and save them locally for this song."
                            } else {
                                "Try switching to Auto or another provider above, or paste your own lyrics."
                            },
                            showActions = true,
                            onPasteClick = {
                                manualDraft = ""
                                isEditingManual = true
                            },
                            onRetryClick = onRetryFetch
                        )
                    }

                    lyricsState is LyricsUiState.Found -> {
                        val lyrics = lyricsState.lyrics
                        if (lyrics.isSynced) {
                            val displayLines = remember(lyrics, isRomanized) {
                                if (isRomanized) {
                                    LyricsRomanizer.romanizeSyncedLines(lyrics.syncedLines)
                                } else {
                                    lyrics.syncedLines
                                }
                            }
                            SyncedLyricsReader(
                                videoId = lyrics.videoId,
                                lines = displayLines,
                                positionMs = positionMs,
                                syncOffsetMs = lyrics.syncOffsetMs,
                                isPlaying = isPlaying,
                                isBuffering = isBuffering,
                                fontScale = lyricsFontScale,
                                accentColor = accentColor,
                                karaokeEnabled = karaokeSweepEnabled,
                                reducedMotion = reducedMotion,
                                onSeek = { lineTimeMs ->
                                    onSeek((lineTimeMs - lyrics.syncOffsetMs).coerceAtLeast(0L))
                                }
                            )
                        } else {
                            val displayPlainText = remember(lyrics, isRomanized) {
                                if (isRomanized) {
                                    lyrics.plainText
                                        .lines()
                                        .joinToString("\n") { line -> LyricsRomanizer.romanizeText(line) }
                                } else {
                                    lyrics.plainText
                                }
                            }
                            PlainLyricsReader(
                                plainText = displayPlainText,
                                fontScale = lyricsFontScale
                            )
                        }
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(if (isLandscapeTablet) 0.88f else 0.86f)
                .let { mod ->
                    if (themeTokens.isGlassStyle) mod.sameBeatAppBackdrop(themeTokens) else mod
                }
        ) {
            if (themeTokens.isGlassStyle) {
                LiquidGlassAlbumBackdrop(
                    artworkUrl = track?.thumbUrl,
                    imageLoader = imageLoader,
                    scrimAlpha = 0.72f
                )
            }
            if (isLandscapeTablet) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .weight(0.36f)
                            .fillMaxHeight()
                            .let { mod ->
                                if (themeTokens.isGlassStyle) {
                                    mod
                                        .sameBeatCardSurface(
                                            shape = RoundedCornerShape(18.dp),
                                            tokens = themeTokens,
                                            elevated = true
                                        )
                                        .padding(14.dp)
                                } else {
                                    mod.padding(vertical = 4.dp)
                                }
                            }
                            .verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        SameBeatArtwork(
                            url = track?.thumbUrl,
                            contentDescription = track?.title ?: "Lyrics",
                            imageLoader = imageLoader,
                            cornerRadius = 16.dp,
                            modifier = Modifier
                                .size(136.dp)
                                .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(16.dp))
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = track?.title ?: "Lyrics",
                            color = SameBeatColors.PrimaryText,
                            fontSize = 16.5.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = track?.artist?.ifBlank { "Unknown Artist" } ?: "",
                            color = SameBeatColors.SecondaryText,
                            fontSize = 12.5.sp,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (lyricsState is LyricsUiState.Found) {
                            Spacer(modifier = Modifier.height(8.dp))
                            LyricsSourceBadge(lyrics = lyricsState.lyrics)
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (hasNonLatinScript && !isEditingManual) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(
                                            if (isRomanized) SameBeatColors.AuroraCyan.copy(alpha = 0.2f)
                                            else SameBeatColors.ElevatedSurface
                                        )
                                        .border(
                                            width = 1.dp,
                                            color = if (isRomanized) SameBeatColors.AuroraCyan else SameBeatColors.BorderSubtle,
                                            shape = RoundedCornerShape(999.dp)
                                        )
                                        .clickable { onToggleRomanized() }
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "Aa",
                                        color = if (isRomanized) SameBeatColors.AuroraCyan else SameBeatColors.PrimaryText,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                            if (track != null) {
                                IconButton(
                                    onClick = {
                                        if (!isEditingManual && lyricsState is LyricsUiState.Found) {
                                            manualDraft = if (lyricsState.lyrics.isSynced) {
                                                LyricsParser.serializeToLrc(lyricsState.lyrics.syncedLines)
                                            } else {
                                                lyricsState.lyrics.plainText
                                            }
                                        }
                                        isEditingManual = !isEditingManual
                                    },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.EditNote,
                                        contentDescription = "Paste or edit lyrics",
                                        tint = if (isEditingManual) SameBeatColors.AuroraCyan else SameBeatColors.SecondaryText
                                    )
                                }
                            }
                            IconButton(
                                onClick = onDismiss,
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Close lyrics",
                                    tint = SameBeatColors.SecondaryText
                                )
                            }
                        }
                        providerAndOffsetControls()
                    }
                    lyricsBodyBox(
                        Modifier
                            .weight(0.64f)
                            .fillMaxHeight()
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = 18.dp, vertical = 6.dp)
                ) {
                    // Header: Mini album art + Track info + Aa Romanize chip + Paste/Edit & Close actions
                    // Frosted elevated container in Liquid Glass prevents any background text bleed-through.
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .let { mod ->
                                if (themeTokens.isGlassStyle) {
                                    mod
                                        .sameBeatCardSurface(
                                            shape = RoundedCornerShape(18.dp),
                                            tokens = themeTokens,
                                            elevated = true
                                        )
                                        .padding(horizontal = 10.dp, vertical = 8.dp)
                                } else {
                                    mod
                                }
                            },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SameBeatArtwork(
                            url = track?.thumbUrl,
                            contentDescription = track?.title ?: "Lyrics",
                            imageLoader = imageLoader,
                            cornerRadius = 10.dp,
                            modifier = Modifier
                                .size(44.dp)
                                .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(10.dp))
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = track?.title ?: "Lyrics",
                                color = SameBeatColors.PrimaryText,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = track?.artist?.ifBlank { "Unknown Artist" } ?: "",
                                    color = SameBeatColors.SecondaryText,
                                    fontSize = 12.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (lyricsState is LyricsUiState.Found) {
                                    LyricsSourceBadge(lyrics = lyricsState.lyrics)
                                }
                            }
                        }
                        if (hasNonLatinScript && !isEditingManual) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(
                                        if (isRomanized) SameBeatColors.AuroraCyan.copy(alpha = 0.2f)
                                        else SameBeatColors.ElevatedSurface
                                    )
                                    .border(
                                        width = 1.dp,
                                        color = if (isRomanized) SameBeatColors.AuroraCyan else SameBeatColors.BorderSubtle,
                                        shape = RoundedCornerShape(999.dp)
                                    )
                                    .clickable { onToggleRomanized() }
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "Aa",
                                    color = if (isRomanized) SameBeatColors.AuroraCyan else SameBeatColors.PrimaryText,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                        if (track != null) {
                            IconButton(
                                onClick = {
                                    if (!isEditingManual && lyricsState is LyricsUiState.Found) {
                                        manualDraft = if (lyricsState.lyrics.isSynced) {
                                            LyricsParser.serializeToLrc(lyricsState.lyrics.syncedLines)
                                        } else {
                                            lyricsState.lyrics.plainText
                                        }
                                    }
                                    isEditingManual = !isEditingManual
                                },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.EditNote,
                                    contentDescription = "Paste or edit lyrics",
                                    tint = if (isEditingManual) SameBeatColors.AuroraCyan else SameBeatColors.SecondaryText
                                )
                            }
                        }
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Close lyrics",
                                tint = SameBeatColors.SecondaryText
                            )
                        }
                    }

                    providerAndOffsetControls()

                    Spacer(modifier = Modifier.height(10.dp))

                    lyricsBodyBox(
                        Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )

                    Spacer(modifier = Modifier.height(12.dp))
                }
            }
        }
    }
}

@Composable
private fun LyricsSyncOffsetStrip(
    offsetMs: Long,
    onStepBack: () -> Unit,
    onReset: () -> Unit,
    onStepForward: () -> Unit
) {
    val offsetSec = offsetMs / 1000.0
    val formattedOffset = when {
        offsetMs > 0L -> String.format(Locale.US, "+%.1fs", offsetSec)
        offsetMs < 0L -> String.format(Locale.US, "%.1fs", offsetSec)
        else -> "0.0s"
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = "Lyrics timing",
            color = SameBeatColors.SecondaryText,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OffsetChipButton(label = "-0.5s", highlighted = false, onClick = onStepBack)
            OffsetChipButton(
                label = formattedOffset,
                highlighted = offsetMs != 0L,
                onClick = onReset
            )
            OffsetChipButton(label = "+0.5s", highlighted = false, onClick = onStepForward)
        }
    }
}

@Composable
private fun OffsetChipButton(
    label: String,
    highlighted: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(
                if (highlighted) SameBeatColors.AuroraEmerald.copy(alpha = 0.16f)
                else SameBeatColors.ElevatedSurface
            )
            .border(
                width = 1.dp,
                color = if (highlighted) SameBeatColors.AuroraEmerald else SameBeatColors.BorderSubtle,
                shape = RoundedCornerShape(999.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (highlighted) SameBeatColors.AuroraEmerald else SameBeatColors.PrimaryText,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun LyricsSourceBadge(lyrics: TrackLyrics) {
    val label = if (lyrics.isSynced) {
        "${lyrics.source.label} • Synced"
    } else {
        "${lyrics.source.label} • Plain (Unsynced)"
    }
    val tint = if (lyrics.isSynced) SameBeatColors.AuroraCyan else SameBeatColors.AuroraLavender
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(tint.copy(alpha = 0.14f))
            .border(1.dp, tint.copy(alpha = 0.42f), RoundedCornerShape(999.dp))
            .padding(horizontal = 8.dp, vertical = 2.dp)
    ) {
        Text(
            text = label,
            color = tint,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
fun KaraokeLineText(
    line: LyricLine,
    nextLineStartMs: Long?,
    positionMs: Long,
    syncOffsetMs: Long = 0L,
    isPlaying: Boolean = true,
    isBuffering: Boolean = false,
    accentColor: Color,
    karaokeEnabled: Boolean,
    reducedMotion: Boolean,
    fontSize: androidx.compose.ui.unit.TextUnit,
    lineHeight: androidx.compose.ui.unit.TextUnit = androidx.compose.ui.unit.TextUnit.Unspecified,
    maxLines: Int = Int.MAX_VALUE,
    textAlign: TextAlign? = null,
    modifier: Modifier = Modifier
) {
    val baseStyle = androidx.compose.material3.LocalTextStyle.current.copy(
        fontSize = fontSize,
        lineHeight = lineHeight,
        fontWeight = FontWeight.Bold,
        textAlign = textAlign ?: TextAlign.Unspecified
    )
    // Avoid expensive shadow blur filters on Android < 12 (API < 31) for smooth 60fps on low-end GPUs.
    val highlightStyle = remember(baseStyle, accentColor) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            baseStyle.copy(
                shadow = Shadow(
                    color = accentColor.copy(alpha = 0.30f),
                    offset = Offset.Zero,
                    blurRadius = 6f
                )
            )
        } else {
            baseStyle
        }
    }

    val safeText = line.text.ifBlank { "♪" }
    // Use real word-level timestamps ONLY (NetEase YRC, Enhanced LRC <mm:ss.xx>, YouTube SRV3).
    // Line-only lyrics (standard YT Music timedLyricsData / plain LRC) stay in clean whole-line highlight mode.
    val words = remember(line, nextLineStartMs, safeText, karaokeEnabled, reducedMotion) {
        if (!karaokeEnabled || reducedMotion || line.text.isBlank()) {
            emptyList()
        } else {
            KaraokeTimingEngine.resolveTrueWordTimings(
                line = line,
                nextLineStartMs = nextLineStartMs,
                displayText = safeText
            )
        }
    }

    if (words.isEmpty()) {
        val wholeLineColor = lerp(SameBeatColors.PrimaryText, accentColor, 0.16f)
        Text(
            text = safeText,
            color = wholeLineColor,
            style = highlightStyle,
            softWrap = true,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = modifier
        )
        return
    }

    // Draw-phase-only FloatState: never read during composition so withFrameNanos
    // triggers zero recompositions and zero text re-layouts per frame.
    val sweepProgressState = remember(line.timeMs, safeText) { mutableFloatStateOf(0f) }
    val anchorHolder = remember(line.timeMs, safeText) {
        object {
            var anchor = KaraokeTimingEngine.KaraokeClockAnchor(
                anchorPositionMs = positionMs,
                anchorRealtimeMs = SystemClock.elapsedRealtime(),
                isPlaying = isPlaying,
                isBuffering = isBuffering
            )
        }
    }

    // Re-anchor immediately on every position tick, seek, pause/resume, buffering change, or sync offset nudge.
    SideEffect {
        val nowMs = SystemClock.elapsedRealtime()
        val updated = KaraokeTimingEngine.KaraokeClockAnchor(
            anchorPositionMs = positionMs,
            anchorRealtimeMs = nowMs,
            isPlaying = isPlaying,
            isBuffering = isBuffering
        )
        anchorHolder.anchor = updated
        val snappedPos = KaraokeTimingEngine.computeLivePositionMs(
            anchor = updated,
            nowRealtimeMs = nowMs,
            syncOffsetMs = syncOffsetMs
        )
        sweepProgressState.floatValue = KaraokeTimingEngine.computeLineSweepProgress(
            words = words,
            adjustedPositionMs = snappedPos,
            totalCharCount = safeText.length
        )
    }

    // Advance continuously with the real audio clock ONLY while actively playing (not paused/buffering).
    LaunchedEffect(isPlaying, isBuffering, words, safeText, syncOffsetMs) {
        if (!isPlaying || isBuffering) return@LaunchedEffect
        while (true) {
            withFrameNanos {
                val livePos = KaraokeTimingEngine.computeLivePositionMs(
                    anchor = anchorHolder.anchor,
                    nowRealtimeMs = SystemClock.elapsedRealtime(),
                    syncOffsetMs = syncOffsetMs
                )
                sweepProgressState.floatValue = KaraokeTimingEngine.computeLineSweepProgress(
                    words = words,
                    adjustedPositionMs = livePos,
                    totalCharCount = safeText.length
                )
            }
        }
    }

    var textLayoutResult by remember(safeText, baseStyle, maxLines) {
        mutableStateOf<TextLayoutResult?>(null)
    }

    val unsungColor = SameBeatColors.PrimaryText.copy(alpha = 0.38f)
    val highlightColor = lerp(SameBeatColors.PrimaryText, accentColor, 0.32f)

    Box(modifier = modifier) {
        // Layer 1 (base): full line rendered once in dimmed text style (exact same layout style as Layer 2)
        Text(
            text = safeText,
            color = unsungColor,
            style = baseStyle,
            softWrap = true,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth()
        )
        // Layer 2 (highlight): exact same line & TextStyle clipped per visual line in the draw phase
        Text(
            text = safeText,
            color = highlightColor,
            style = highlightStyle,
            softWrap = true,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { textLayoutResult = it },
            modifier = Modifier
                .fillMaxWidth()
                .drawWithContent {
                    val progress = sweepProgressState.floatValue
                    if (progress <= 0f) return@drawWithContent
                    if (progress >= 1f) {
                        drawContent()
                        return@drawWithContent
                    }
                    val layout = textLayoutResult
                    if (layout == null) {
                        clipRect(left = 0f, top = 0f, right = size.width * progress, bottom = size.height) {
                            this@drawWithContent.drawContent()
                        }
                    } else if (layout.lineCount <= 1) {
                        val left = layout.getLineLeft(0)
                        val right = layout.getLineRight(0)
                        val top = layout.getLineTop(0)
                        val bottom = layout.getLineBottom(0)
                        val sweepRight = left + (right - left) * progress
                        clipRect(left = left, top = top, right = sweepRight, bottom = bottom) {
                            this@drawWithContent.drawContent()
                        }
                    } else {
                        val totalChars = safeText.length
                        for (lineIdx in 0 until layout.lineCount) {
                            val lineFrac = KaraokeTimingEngine.computeWrappedLineSweepFraction(
                                overallProgress = progress,
                                totalCharCount = totalChars,
                                lineStartChar = layout.getLineStart(lineIdx),
                                lineEndChar = layout.getLineEnd(lineIdx)
                            )
                            if (lineFrac <= 0f) continue
                            val left = layout.getLineLeft(lineIdx)
                            val right = layout.getLineRight(lineIdx)
                            val top = layout.getLineTop(lineIdx)
                            val bottom = layout.getLineBottom(lineIdx)
                            val sweepRight = left + (right - left) * lineFrac
                            clipRect(left = left, top = top, right = sweepRight, bottom = bottom) {
                                this@drawWithContent.drawContent()
                            }
                        }
                    }
                }
        )
    }
}

@Composable
private fun SyncedLyricsReader(
    videoId: String,
    lines: List<LyricLine>,
    positionMs: Long,
    syncOffsetMs: Long = 0L,
    isPlaying: Boolean = true,
    isBuffering: Boolean = false,
    fontScale: Float,
    accentColor: Color,
    karaokeEnabled: Boolean,
    reducedMotion: Boolean,
    onSeek: (Long) -> Unit
) {
    val activeFontSp = com.listen.samebeat.data.model.LyricsFontScaleUtils.activeFontSp(fontScale).sp
    val inactiveFontSp = com.listen.samebeat.data.model.LyricsFontScaleUtils.inactiveFontSp(fontScale).sp
    val activeLineHeightSp = com.listen.samebeat.data.model.LyricsFontScaleUtils.activeLineHeightSp(fontScale).sp
    val inactiveLineHeightSp = com.listen.samebeat.data.model.LyricsFontScaleUtils.inactiveLineHeightSp(fontScale).sp
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    val isDragged by listState.interactionSource.collectIsDraggedAsState()
    var isAutoScrollPaused by remember(videoId) { mutableStateOf(false) }

    val adjustedPositionMs = (positionMs + syncOffsetMs).coerceAtLeast(0L)
    val activeIndex = remember(lines, adjustedPositionMs) {
        LyricsParser.findActiveLineIndex(lines, adjustedPositionMs)
    }

    // Pause auto-scroll whenever the user drags manually
    LaunchedEffect(isDragged) {
        if (isDragged) {
            isAutoScrollPaused = true
        }
    }

    // Smooth auto-scroll driven strictly by exoPlayer.currentPosition
    LaunchedEffect(activeIndex, isAutoScrollPaused) {
        if (!isAutoScrollPaused && activeIndex >= 0) {
            val target = (activeIndex - 2).coerceAtLeast(0)
            runCatching { listState.animateScrollToItem(target) }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 26.dp, bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            itemsIndexed(
                items = lines,
                key = { idx, line -> "${idx}_${line.timeMs}" }
            ) { index, line ->
                val isActive = index == activeIndex
                val textColor by animateColorAsState(
                    targetValue = if (isActive) SameBeatColors.PrimaryText else DimmedLyricColor,
                    animationSpec = tween(durationMillis = 220),
                    label = "lyricTextColor"
                )
                val bgColor by animateColorAsState(
                    targetValue = if (isActive) accentColor.copy(alpha = 0.13f) else Color.Transparent,
                    animationSpec = tween(durationMillis = 220),
                    label = "lyricBgColor"
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(bgColor)
                        .then(
                            if (isActive) {
                                Modifier.border(1.dp, accentColor.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                            } else {
                                Modifier
                            }
                        )
                        .clickable {
                            isAutoScrollPaused = false
                            onSeek(line.timeMs)
                        }
                        .padding(horizontal = 12.dp, vertical = if (isActive) 11.dp else 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isActive) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height(22.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(
                                    Brush.verticalGradient(
                                        listOf(
                                            accentColor,
                                            SameBeatColors.AuroraEmerald
                                        )
                                    )
                                )
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        KaraokeLineText(
                            line = line,
                            nextLineStartMs = lines.getOrNull(index + 1)?.timeMs,
                            positionMs = positionMs,
                            syncOffsetMs = syncOffsetMs,
                            isPlaying = isPlaying,
                            isBuffering = isBuffering,
                            accentColor = accentColor,
                            karaokeEnabled = karaokeEnabled,
                            reducedMotion = reducedMotion,
                            fontSize = activeFontSp,
                            lineHeight = activeLineHeightSp,
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        Text(
                            text = line.text,
                            color = textColor,
                            fontSize = inactiveFontSp,
                            lineHeight = inactiveLineHeightSp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // Floating "Sync" pill when the user scrolled manually
        AnimatedVisibility(
            visible = isAutoScrollPaused && activeIndex >= 0,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(180)),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(14.dp)
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(SameBeatColors.SurfaceCard.copy(alpha = 0.95f))
                    .border(1.dp, SameBeatColors.AuroraCyan, RoundedCornerShape(999.dp))
                    .clickable {
                        isAutoScrollPaused = false
                        coroutineScope.launch {
                            val target = (activeIndex - 2).coerceAtLeast(0)
                            runCatching { listState.animateScrollToItem(target) }
                        }
                    }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.MyLocation,
                    contentDescription = "Snap back to active lyric",
                    tint = SameBeatColors.AuroraCyan,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "Sync",
                    color = SameBeatColors.PrimaryText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
private fun PlainLyricsReader(
    plainText: String,
    fontScale: Float
) {
    val fontSizeSp = com.listen.samebeat.data.model.LyricsFontScaleUtils.inactiveFontSp(fontScale).sp
    val lineHeightSp = com.listen.samebeat.data.model.LyricsFontScaleUtils.plainLineHeightSp(fontScale).sp
    val lines = remember(plainText) {
        plainText.lines()
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        itemsIndexed(lines) { _, line ->
            if (line.isBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
            } else {
                Text(
                    text = line,
                    color = SameBeatColors.PrimaryText,
                    fontSize = fontSizeSp,
                    lineHeight = lineHeightSp,
                    fontWeight = FontWeight.Normal
                )
            }
        }
    }
}

@Composable
private fun EmptyLyricsPlaceholder(
    title: String,
    subtitle: String,
    showActions: Boolean,
    onPasteClick: () -> Unit,
    onRetryClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(SameBeatColors.ElevatedSurface)
                .border(1.dp, SameBeatColors.CyanBorder, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Lyrics,
                contentDescription = null,
                tint = SameBeatColors.AuroraCyan,
                modifier = Modifier.size(26.dp)
            )
        }
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = title,
            color = SameBeatColors.PrimaryText,
            fontSize = 16.5.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = subtitle,
            color = SameBeatColors.SecondaryText,
            fontSize = 13.sp,
            lineHeight = 19.sp,
            textAlign = TextAlign.Center
        )
        if (showActions) {
            Spacer(modifier = Modifier.height(18.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val pasteTextColor = if (LocalSameBeatTheme.current.isMinimalStyle) {
                    SameBeatColors.Background
                } else {
                    SameBeatColors.PrimaryText
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(SameBeatColors.AuroraGlassFill)
                        .border(1.dp, SameBeatColors.AuroraBorderGradient, RoundedCornerShape(999.dp))
                        .clickable(onClick = onPasteClick)
                        .padding(horizontal = 18.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = "Paste lyrics",
                        color = pasteTextColor,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(SameBeatColors.ElevatedSurface)
                        .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(999.dp))
                        .clickable(onClick = onRetryClick)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Retry",
                        tint = SameBeatColors.SecondaryText,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Retry",
                        color = SameBeatColors.SecondaryText,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

@Composable
private fun ManualLyricsPasteView(
    draft: String,
    onDraftChange: (String) -> Unit,
    onCancel: () -> Unit,
    onSave: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Text(
            text = "Paste lyrics (plain text or .lrc)",
            color = SameBeatColors.PrimaryText,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "Tip: lines with [mm:ss.xx] timestamps automatically become synced & tappable.",
            color = SameBeatColors.SecondaryText,
            fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(10.dp))
        OutlinedTextField(
            value = draft,
            onValueChange = onDraftChange,
            placeholder = {
                Text(
                    text = "[00:12.40] Paste synced .lrc or plain lyrics here...",
                    color = SameBeatColors.SecondaryText.copy(alpha = 0.65f),
                    fontSize = 13.5.sp
                )
            },
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = SameBeatColors.PrimaryText,
                unfocusedTextColor = SameBeatColors.PrimaryText,
                focusedBorderColor = SameBeatColors.AuroraCyan,
                unfocusedBorderColor = SameBeatColors.BorderSubtle,
                cursorColor = SameBeatColors.AuroraCyan,
                focusedContainerColor = SameBeatColors.SurfaceCard,
                unfocusedContainerColor = SameBeatColors.SurfaceCard
            ),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        )
        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onCancel,
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = "Cancel",
                    color = SameBeatColors.SecondaryText,
                    maxLines = 1,
                    softWrap = false
                )
            }
            Button(
                onClick = onSave,
                enabled = draft.isNotBlank(),
                shape = RoundedCornerShape(999.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = SameBeatColors.AuroraCyan,
                    contentColor = Color.Black,
                    disabledContainerColor = SameBeatColors.BorderSubtle,
                    disabledContentColor = SameBeatColors.SecondaryText
                ),
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = "Save lyrics",
                    color = if (draft.isNotBlank()) Color.Black else SameBeatColors.SecondaryText,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}
