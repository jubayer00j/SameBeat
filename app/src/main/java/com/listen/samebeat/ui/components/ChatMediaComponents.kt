package com.listen.samebeat.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BrokenImage
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GifBox
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SentimentSatisfiedAlt
import androidx.compose.material.icons.rounded.Style
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.ImageLoader
import coil3.compose.SubcomposeAsyncImage
import java.io.File
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.listen.samebeat.data.remote.BuiltInSticker
import com.listen.samebeat.data.remote.BuiltInStickerCatalog
import com.listen.samebeat.data.remote.ChatGifRepository
import com.listen.samebeat.data.remote.ChatMediaItem
import com.listen.samebeat.data.remote.GifItem
import com.listen.samebeat.ui.theme.LocalSameBeatTheme
import com.listen.samebeat.ui.theme.SameBeatColors
import com.listen.samebeat.ui.theme.sameBeatCardSurface
import kotlinx.coroutines.delay

enum class ComposerMediaTab {
    NONE,
    EMOJI,
    GIF,
    STICKER
}

/**
 * Docked inline composer panel (Emoji | GIF | Stickers) rendered directly beneath
 * [ChatComposerPill] so the composer TextField stays 100% visible, focused/scrollable,
 * and never covered or double-insetted on Android 8.1+.
 */
@Composable
fun DockedComposerMediaPanel(
    activeTab: ComposerMediaTab,
    recentEmojis: List<String>,
    imageLoader: ImageLoader,
    gifRepository: ChatGifRepository?,
    onSelectTab: (ComposerMediaTab) -> Unit,
    onSelectEmoji: (String) -> Unit,
    onSelectGif: (GifItem) -> Unit,
    onSelectSticker: (BuiltInSticker) -> Unit,
    onSelectRemoteSticker: (ChatMediaItem) -> Unit = {},
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (activeTab == ComposerMediaTab.NONE) return
    val panelTokens = LocalSameBeatTheme.current
    val panelShape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .height(276.dp)
            .sameBeatCardSurface(shape = panelShape, tokens = panelTokens, elevated = true)
            .padding(top = 8.dp, start = 12.dp, end = 12.dp, bottom = 6.dp)
    ) {
        // Top switcher bar: Emoji | GIF | Stickers + Close button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            MediaTabChip(
                label = "Emoji",
                icon = Icons.Rounded.SentimentSatisfiedAlt,
                selected = activeTab == ComposerMediaTab.EMOJI,
                onClick = { onSelectTab(ComposerMediaTab.EMOJI) }
            )
            MediaTabChip(
                label = "GIF",
                icon = Icons.Rounded.GifBox,
                selected = activeTab == ComposerMediaTab.GIF,
                onClick = { onSelectTab(ComposerMediaTab.GIF) }
            )
            MediaTabChip(
                label = "Stickers",
                icon = Icons.Rounded.Style,
                selected = activeTab == ComposerMediaTab.STICKER,
                onClick = { onSelectTab(ComposerMediaTab.STICKER) }
            )
            Spacer(modifier = Modifier.weight(1f))
            IconButton(
                onClick = onClose,
                modifier = Modifier.size(30.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Close picker",
                    tint = SameBeatColors.SecondaryText,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        when (activeTab) {
            ComposerMediaTab.EMOJI -> InlineEmojiGrid(
                recentEmojis = recentEmojis,
                onSelectEmoji = onSelectEmoji,
                modifier = Modifier.weight(1f)
            )
            ComposerMediaTab.GIF -> InlineGifPicker(
                gifRepository = gifRepository,
                imageLoader = imageLoader,
                onSelectGif = onSelectGif,
                modifier = Modifier.weight(1f)
            )
            ComposerMediaTab.STICKER -> InlineStickerPicker(
                gifRepository = gifRepository,
                imageLoader = imageLoader,
                onSelectBuiltInSticker = onSelectSticker,
                onSelectRemoteSticker = onSelectRemoteSticker,
                modifier = Modifier.weight(1f)
            )
            ComposerMediaTab.NONE -> Unit
        }
    }
}

@Composable
private fun MediaTabChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(
                if (selected) SameBeatColors.AuroraCyan.copy(alpha = 0.18f)
                else SameBeatColors.ElevatedSurface
            )
            .border(
                1.dp,
                if (selected) SameBeatColors.AuroraCyan.copy(alpha = 0.65f)
                else SameBeatColors.BorderSubtle,
                RoundedCornerShape(999.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) SameBeatColors.AuroraCyan else SameBeatColors.SecondaryText,
            modifier = Modifier.size(15.dp)
        )
        Text(
            text = label,
            color = if (selected) SameBeatColors.AuroraCyan else SameBeatColors.SecondaryText,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1
        )
    }
}

@Composable
private fun MediaSearchBar(
    query: String,
    placeholder: String,
    clearDescription: String,
    onQueryChange: (String) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(SameBeatColors.ElevatedSurface)
            .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = Icons.Rounded.Search,
            contentDescription = null,
            tint = SameBeatColors.SecondaryText,
            modifier = Modifier.size(16.dp)
        )
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) {
                Text(
                    text = placeholder,
                    color = SameBeatColors.SecondaryText.copy(alpha = 0.7f),
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            BasicTextField(
                value = query,
                onValueChange = { onQueryChange(it.take(60)) },
                singleLine = true,
                textStyle = TextStyle(
                    color = SameBeatColors.PrimaryText,
                    fontSize = 13.sp
                ),
                cursorBrush = SolidColor(SameBeatColors.AuroraCyan),
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (query.isNotEmpty()) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = clearDescription,
                tint = SameBeatColors.SecondaryText,
                modifier = Modifier
                    .size(16.dp)
                    .clickable { onQueryChange("") }
            )
        }
    }
}

@Composable
private fun MediaSectionLabel(text: String) {
    Text(
        text = text,
        color = SameBeatColors.SecondaryText,
        fontSize = 11.5.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.2.sp,
        maxLines = 1,
        modifier = Modifier.padding(top = 4.dp, bottom = 2.dp, start = 2.dp)
    )
}

@Composable
private fun InlineEmojiGrid(
    recentEmojis: List<String>,
    onSelectEmoji: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val categories = remember(recentEmojis) {
        val recentCat = if (recentEmojis.isNotEmpty()) {
            listOf(
                EmojiCategory(
                    id = "recent",
                    label = "Recent",
                    icon = "🕒",
                    emojis = recentEmojis
                )
            )
        } else {
            emptyList()
        }
        recentCat + NativeEmojiCatalog.CATEGORIES
    }
    var selectedTabIndex by remember(categories.size) { mutableIntStateOf(0) }
    val activeCategory = categories.getOrElse(selectedTabIndex) { categories.first() }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            categories.forEachIndexed { idx, cat ->
                val selected = idx == selectedTabIndex
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(
                            if (selected) SameBeatColors.AuroraCyan.copy(alpha = 0.16f)
                            else SameBeatColors.ElevatedSurface
                        )
                        .border(
                            1.dp,
                            if (selected) SameBeatColors.AuroraCyan.copy(alpha = 0.55f)
                            else SameBeatColors.BorderSubtle,
                            RoundedCornerShape(999.dp)
                        )
                        .clickable { selectedTabIndex = idx }
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(text = cat.icon, fontSize = 13.sp)
                    Text(
                        text = cat.label,
                        color = if (selected) SameBeatColors.AuroraCyan else SameBeatColors.SecondaryText,
                        fontSize = 11.5.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 44.dp),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            items(
                items = activeCategory.emojis,
                key = { "${activeCategory.id}_$it" }
            ) { emoji ->
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onSelectEmoji(emoji) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(text = emoji, fontSize = 23.sp)
                }
            }
        }
    }
}

@Composable
private fun InlineStickerPicker(
    gifRepository: ChatGifRepository?,
    imageLoader: ImageLoader,
    onSelectBuiltInSticker: (BuiltInSticker) -> Unit,
    onSelectRemoteSticker: (ChatMediaItem) -> Unit,
    modifier: Modifier = Modifier
) {
    val liveStickersEnabled = gifRepository?.isGiphyConfigured == true
    var query by remember { mutableStateOf("") }
    var remoteStickers by remember { mutableStateOf<List<ChatMediaItem>>(emptyList()) }
    var isLoadingRemote by remember { mutableStateOf(false) }
    var remoteError by remember { mutableStateOf<String?>(null) }

    val matchingBuiltIn = remember(query) {
        BuiltInStickerCatalog.filter(query)
    }
    val isBlankQuery = query.isBlank()

    LaunchedEffect(query, gifRepository, liveStickersEnabled) {
        if (!liveStickersEnabled || gifRepository == null) {
            remoteStickers = emptyList()
            isLoadingRemote = false
            remoteError = null
            return@LaunchedEffect
        }
        val trimmed = query.trim()
        if (trimmed.isNotEmpty()) delay(320L)
        isLoadingRemote = true
        remoteError = null
        val result = if (trimmed.isEmpty()) {
            gifRepository.fetchTrendingStickers(24)
        } else {
            gifRepository.searchStickers(trimmed, 24)
        }
        result.onSuccess { list ->
            remoteStickers = list
        }.onFailure { err ->
            remoteStickers = emptyList()
            remoteError = err.localizedMessage ?: "Couldn't load live stickers"
        }
        isLoadingRemote = false
    }

    val context = LocalContext.current
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        MediaSearchBar(
            query = query,
            placeholder = if (liveStickersEnabled) "Search GIPHY & built-in stickers..." else "Search built-in stickers...",
            clearDescription = "Clear sticker search",
            onQueryChange = { query = it }
        )

        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (isBlankQuery) {
                // Blank query: 16 built-in offline Midnight Aurora stickers first
                item(
                    key = "hdr_builtin_all",
                    span = { GridItemSpan(maxLineSpan) }
                ) {
                    MediaSectionLabel("Built-in Stickers")
                }
                items(
                    items = BuiltInStickerCatalog.ALL,
                    key = { "builtin_${it.id}" }
                ) { sticker ->
                    BuiltInStickerCard(
                        sticker = sticker,
                        size = 92.dp,
                        compact = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectBuiltInSticker(sticker) }
                    )
                }

                // Followed by live Trending Stickers from GIPHY
                if (liveStickersEnabled) {
                    item(
                        key = "hdr_trending_stickers",
                        span = { GridItemSpan(maxLineSpan) }
                    ) {
                        MediaSectionLabel("Trending Stickers")
                    }
                    when {
                        isLoadingRemote && remoteStickers.isEmpty() -> {
                            item(
                                key = "loading_trending_stickers",
                                span = { GridItemSpan(maxLineSpan) }
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 18.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CircularProgressIndicator(
                                        color = SameBeatColors.AuroraCyan,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                        }
                        remoteError != null && remoteStickers.isEmpty() -> {
                            item(
                                key = "err_trending_stickers",
                                span = { GridItemSpan(maxLineSpan) }
                            ) {
                                Text(
                                    text = "Couldn't load live stickers — built-in stickers still work offline.",
                                    color = SameBeatColors.SecondaryText,
                                    fontSize = 11.5.sp,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 12.dp, horizontal = 8.dp)
                                )
                            }
                        }
                        remoteStickers.isNotEmpty() -> {
                            items(
                                items = remoteStickers,
                                key = { "remote_trend_${it.id}" }
                            ) { item ->
                                RemoteStickerPickerCell(
                                    item = item,
                                    imageLoader = imageLoader,
                                    context = context,
                                    onClick = { onSelectRemoteSticker(item) }
                                )
                            }
                        }
                    }
                }
            } else {
                // Non-blank query: live matching GIPHY stickers first, then matching built-in stickers
                if (liveStickersEnabled) {
                    item(
                        key = "hdr_remote_results",
                        span = { GridItemSpan(maxLineSpan) }
                    ) {
                        MediaSectionLabel("GIPHY Stickers")
                    }
                    when {
                        isLoadingRemote && remoteStickers.isEmpty() -> {
                            item(
                                key = "loading_search_stickers",
                                span = { GridItemSpan(maxLineSpan) }
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 16.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CircularProgressIndicator(
                                        color = SameBeatColors.AuroraCyan,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                        }
                        remoteError != null && remoteStickers.isEmpty() -> {
                            item(
                                key = "err_search_stickers",
                                span = { GridItemSpan(maxLineSpan) }
                            ) {
                                Text(
                                    text = remoteError ?: "Couldn't search live stickers",
                                    color = SameBeatColors.SecondaryText,
                                    fontSize = 11.5.sp,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 10.dp)
                                )
                            }
                        }
                        remoteStickers.isNotEmpty() -> {
                            items(
                                items = remoteStickers,
                                key = { "remote_search_${it.id}" }
                            ) { item ->
                                RemoteStickerPickerCell(
                                    item = item,
                                    imageLoader = imageLoader,
                                    context = context,
                                    onClick = { onSelectRemoteSticker(item) }
                                )
                            }
                        }
                        matchingBuiltIn.isNotEmpty() -> {
                            item(
                                key = "empty_remote_matches_only_builtin",
                                span = { GridItemSpan(maxLineSpan) }
                            ) {
                                Text(
                                    text = "No live sticker matches",
                                    color = SameBeatColors.SecondaryText,
                                    fontSize = 11.5.sp,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 6.dp)
                                )
                            }
                        }
                    }
                }

                if (matchingBuiltIn.isNotEmpty()) {
                    item(
                        key = "hdr_builtin_matches",
                        span = { GridItemSpan(maxLineSpan) }
                    ) {
                        MediaSectionLabel("Built-in Matches")
                    }
                    items(
                        items = matchingBuiltIn,
                        key = { "builtin_search_${it.id}" }
                    ) { sticker ->
                        BuiltInStickerCard(
                            sticker = sticker,
                            size = 92.dp,
                            compact = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectBuiltInSticker(sticker) }
                        )
                    }
                }

                if (!isLoadingRemote && remoteStickers.isEmpty() && matchingBuiltIn.isEmpty() && remoteError == null) {
                    item(
                        key = "empty_all_stickers",
                        span = { GridItemSpan(maxLineSpan) }
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "No stickers found",
                                color = SameBeatColors.SecondaryText,
                                fontSize = 12.5.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RemoteStickerPickerCell(
    item: ChatMediaItem,
    imageLoader: ImageLoader,
    context: android.content.Context,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(88.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(SameBeatColors.ElevatedSurface.copy(alpha = 0.36f))
            .clickable(onClick = onClick)
            .padding(6.dp),
        contentAlignment = Alignment.Center
    ) {
        SubcomposeAsyncImage(
            model = ImageRequest.Builder(context)
                .data(item.previewUrl.ifBlank { item.mediaUrl })
                .crossfade(true)
                .build(),
            imageLoader = imageLoader,
            contentDescription = item.title.ifBlank { "Sticker" },
            contentScale = ContentScale.Fit,
            loading = { FrostedShimmerPlaceholder(Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp))) },
            modifier = Modifier.fillMaxSize()
        )
    }
}

@Composable
private fun InlineGifPicker(
    gifRepository: ChatGifRepository?,
    imageLoader: ImageLoader,
    onSelectGif: (GifItem) -> Unit,
    modifier: Modifier = Modifier
) {
    if (gifRepository == null || !gifRepository.isConfigured) {
        Box(
            modifier = modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(horizontal = 20.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.GifBox,
                    contentDescription = null,
                    tint = SameBeatColors.AuroraCyan.copy(alpha = 0.7f),
                    modifier = Modifier.size(30.dp)
                )
                Text(
                    text = "GIF search isn't enabled in this build",
                    color = SameBeatColors.PrimaryText,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = "Add a free GIPHY or Tenor API key in GitHub Secrets or local.properties to browse GIFs. Built-in Stickers work offline anytime.",
                    color = SameBeatColors.SecondaryText,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    textAlign = TextAlign.Center
                )
            }
        }
        return
    }

    var query by remember { mutableStateOf("") }
    var gifs by remember { mutableStateOf<List<GifItem>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(query, gifRepository) {
        if (query.isNotBlank()) delay(320L)
        isLoading = true
        errorText = null
        val result = if (query.isBlank()) {
            gifRepository.fetchTrending(24)
        } else {
            gifRepository.search(query, 24)
        }
        result.onSuccess { list ->
            gifs = list
        }.onFailure { err ->
            errorText = err.localizedMessage ?: "Couldn't load GIFs"
        }
        isLoading = false
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        MediaSearchBar(
            query = query,
            placeholder = "Search ${gifRepository.providerLabel} GIFs...",
            clearDescription = "Clear GIF search",
            onQueryChange = { query = it }
        )

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                isLoading && gifs.isEmpty() -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(
                            color = SameBeatColors.AuroraCyan,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
                errorText != null && gifs.isEmpty() -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = errorText ?: "Couldn't load GIFs",
                            color = SameBeatColors.SecondaryText,
                            fontSize = 12.5.sp
                        )
                    }
                }
                gifs.isEmpty() -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = "No GIFs found",
                            color = SameBeatColors.SecondaryText,
                            fontSize = 12.5.sp
                        )
                    }
                }
                else -> {
                    val context = LocalContext.current
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(gifs, key = { it.id }) { gif ->
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(82.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(SameBeatColors.ElevatedSurface)
                                    .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(10.dp))
                                    .clickable { onSelectGif(gif) }
                            ) {
                                SubcomposeAsyncImage(
                                    model = ImageRequest.Builder(context)
                                        .data(gif.previewUrl.ifBlank { gif.mediaUrl })
                                        .crossfade(true)
                                        .build(),
                                    imageLoader = imageLoader,
                                    contentDescription = gif.title.ifBlank { "GIF" },
                                    contentScale = ContentScale.Crop,
                                    loading = { FrostedShimmerPlaceholder(Modifier.fillMaxSize()) },
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Renders a built-in Midnight Aurora offline sticker cleanly in chat or picker.
 */
@Composable
fun BuiltInStickerCard(
    sticker: BuiltInSticker,
    size: Dp = 132.dp,
    compact: Boolean = false,
    modifier: Modifier = Modifier
) {
    val startColor = Color(sticker.accentStart)
    val endColor = Color(sticker.accentEnd)
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(if (compact) 16.dp else 22.dp))
            .background(
                Brush.linearGradient(
                    listOf(
                        startColor.copy(alpha = 0.22f),
                        SameBeatColors.SurfaceCard,
                        endColor.copy(alpha = 0.22f)
                    )
                )
            )
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    listOf(startColor.copy(alpha = 0.55f), endColor.copy(alpha = 0.55f))
                ),
                shape = RoundedCornerShape(if (compact) 16.dp else 22.dp)
            )
            .padding(if (compact) 6.dp else 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp)
        ) {
            Text(
                text = sticker.emoji,
                fontSize = if (compact) 34.sp else 48.sp
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color.Black.copy(alpha = 0.45f))
                    .border(0.75.dp, startColor.copy(alpha = 0.5f), RoundedCornerShape(999.dp))
                    .padding(horizontal = if (compact) 6.dp else 9.dp, vertical = 2.dp)
            ) {
                Text(
                    text = sticker.tagline,
                    color = SameBeatColors.PrimaryText,
                    fontSize = if (compact) 8.5.sp else 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.6.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Renders a remote transparent/animated sticker floating directly in chat with zero bubble
 * background, border, or badge clutter.
 */
@Composable
fun ChatRemoteStickerView(
    mediaUrl: String,
    width: Int,
    height: Int,
    contentDescription: String,
    imageLoader: ImageLoader,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val aspect = remember(width, height) {
        if (width > 0 && height > 0) (width.toFloat() / height.toFloat()).coerceIn(0.65f, 1.6f)
        else 1f
    }
    Box(
        modifier = modifier
            .widthIn(min = 104.dp, max = 152.dp)
            .heightIn(min = 96.dp, max = 152.dp)
            .aspectRatio(aspect)
            .background(Color.Transparent),
        contentAlignment = Alignment.Center
    ) {
        SubcomposeAsyncImage(
            model = ImageRequest.Builder(context)
                .data(mediaUrl)
                .crossfade(true)
                .build(),
            imageLoader = imageLoader,
            contentDescription = contentDescription,
            contentScale = ContentScale.Fit,
            loading = {
                FrostedShimmerPlaceholder(
                    Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(18.dp))
                )
            },
            error = {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(SameBeatColors.SurfaceCard.copy(alpha = 0.85f))
                        .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(999.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Sticker unavailable",
                        color = SameBeatColors.SecondaryText,
                        fontSize = 11.5.sp
                    )
                }
            },
            modifier = Modifier.fillMaxSize()
        )
    }
}

/**
 * Renders an animated GIF message cleanly in chat with rounded corners, bounded aspect ratio,
 * and subtle frosted loading shimmer (no bubble clutter).
 */
@Composable
fun ChatGifMediaView(
    mediaUrl: String,
    width: Int,
    height: Int,
    contentDescription: String,
    imageLoader: ImageLoader,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val aspect = remember(width, height) {
        if (width > 0 && height > 0) (width.toFloat() / height.toFloat()).coerceIn(0.65f, 1.9f)
        else 1.33f
    }
    Box(
        modifier = modifier
            .widthIn(min = 160.dp, max = 232.dp)
            .aspectRatio(aspect)
            .clip(RoundedCornerShape(16.dp))
            .background(SameBeatColors.SurfaceCard)
            .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(16.dp))
    ) {
        SubcomposeAsyncImage(
            model = ImageRequest.Builder(context)
                .data(mediaUrl)
                .crossfade(true)
                .build(),
            imageLoader = imageLoader,
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            loading = { FrostedShimmerPlaceholder(Modifier.fillMaxSize()) },
            error = {
                Box(
                    modifier = Modifier.fillMaxSize().background(SameBeatColors.ElevatedSurface),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "GIF unavailable",
                        color = SameBeatColors.SecondaryText,
                        fontSize = 11.5.sp
                    )
                }
            },
            modifier = Modifier.fillMaxSize()
        )
        // Subtle "GIF" badge in top-left
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(7.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color.Black.copy(alpha = 0.62f))
                .padding(horizontal = 5.dp, vertical = 1.5.dp)
        ) {
            Text(
                text = "GIF",
                color = SameBeatColors.AuroraCyan,
                fontSize = 9.sp,
                fontWeight = FontWeight.ExtraBold
            )
        }
    }
}

@Composable
private fun FrostedShimmerPlaceholder(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "gifShimmer")
    val alpha by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.75f,
        animationSpec = infiniteRepeatable(
            animation = tween(750, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "shimmerAlpha"
    )
    Box(
        modifier = modifier
            .alpha(alpha)
            .background(
                Brush.linearGradient(
                    listOf(
                        SameBeatColors.SurfaceCard,
                        SameBeatColors.ElevatedSurface,
                        SameBeatColors.SurfaceCard
                    )
                )
            )
    )
}

/**
 * Renders a locally decrypted WebP image stored strictly inside private app cache
 * (`cacheDir/room_media/{roomCode}/{msgId}.webp`) with theme-matched borders and crisp loading/error states.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatImageMediaView(
    localPath: String,
    width: Int,
    height: Int,
    contentDescription: String,
    imageLoader: ImageLoader,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onDoubleClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val tokens = com.listen.samebeat.ui.theme.LocalSameBeatTheme.current
    val aspect = remember(width, height) {
        if (width > 0 && height > 0) (width.toFloat() / height.toFloat()).coerceIn(0.65f, 1.85f)
        else 1.25f
    }
    val shape = RoundedCornerShape(16.dp)
    val borderMod = if (tokens.isGlassStyle && tokens.glassSpecularBorderBrush != null) {
        Modifier.border(1.dp, tokens.glassSpecularBorderBrush, shape)
    } else {
        Modifier.border(1.dp, SameBeatColors.BorderSubtle, shape)
    }
    val imageFile = remember(localPath) {
        localPath.takeIf { it.isNotBlank() }?.let(::File)
    }
    Box(
        modifier = modifier
            .widthIn(min = 150.dp, max = 236.dp)
            .aspectRatio(aspect)
            .clip(shape)
            .background(SameBeatColors.SurfaceCard)
            .then(borderMod)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
                onDoubleClick = onDoubleClick
            )
    ) {
        if (imageFile == null) {
            ImageUnavailableFallback()
        } else {
            SubcomposeAsyncImage(
                model = ImageRequest.Builder(context)
                    .data(imageFile)
                    .crossfade(true)
                    .build(),
                imageLoader = imageLoader,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                loading = { FrostedShimmerPlaceholder(Modifier.fillMaxSize()) },
                error = { ImageUnavailableFallback() },
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
private fun ImageUnavailableFallback() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(SameBeatColors.ElevatedSurface),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Rounded.BrokenImage,
            contentDescription = null,
            tint = SameBeatColors.SecondaryText.copy(alpha = 0.7f),
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "Image unavailable",
            color = SameBeatColors.SecondaryText,
            fontSize = 11.5.sp
        )
    }
}

/**
 * Fullscreen private image preview dialog with pinch-to-zoom and double-tap zoom toggle.
 */
@Composable
fun ChatImageFullscreenDialog(
    localPath: String,
    senderName: String,
    timestampText: String,
    imageLoader: ImageLoader,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val imageFile = remember(localPath) {
        localPath.takeIf { it.isNotBlank() }?.let(::File)
    }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val transformState = rememberTransformableState { zoomChange, panChange, _ ->
        val nextScale = (scale * zoomChange).coerceIn(1f, 3.5f)
        scale = nextScale
        offset = if (nextScale > 1f) offset + panChange else Offset.Zero
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        ForceDarkDialogSystemBars()
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.96f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onDoubleTap = {
                                if (scale > 1.05f) {
                                    scale = 1f
                                    offset = Offset.Zero
                                } else {
                                    scale = 2.25f
                                }
                            },
                            onTap = { onDismiss() }
                        )
                    }
                    .transformable(state = transformState),
                contentAlignment = Alignment.Center
            ) {
                if (imageFile == null) {
                    ImageUnavailableFallback()
                } else {
                    SubcomposeAsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(imageFile)
                            .crossfade(true)
                            .build(),
                        imageLoader = imageLoader,
                        contentDescription = "Photo from $senderName",
                        contentScale = ContentScale.Fit,
                        loading = {
                            CircularProgressIndicator(
                                color = SameBeatColors.AuroraCyan,
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(32.dp)
                            )
                        },
                        error = { ImageUnavailableFallback() },
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer(
                                scaleX = scale,
                                scaleY = scale,
                                translationX = offset.x,
                                translationY = offset.y
                            )
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = senderName.trimStart('@'),
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (timestampText.isNotBlank()) {
                        Text(
                            text = timestampText,
                            color = Color.White.copy(alpha = 0.72f),
                            fontSize = 12.sp
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.6f))
                        .border(1.dp, Color.White.copy(alpha = 0.2f), CircleShape)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close preview",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

