package com.listen.samebeat.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.listen.samebeat.ui.theme.SameBeatColors

data class EmojiCategory(
    val id: String,
    val label: String,
    val icon: String,
    val emojis: List<String>
)

/**
 * Curated native Android system emoji catalog (zero bundled font assets, fast on Android 8.1 / 3GB RAM).
 */
object NativeEmojiCatalog {
    val QUICK_REACTIONS = listOf("❤️", "🔥", "😂", "👍", "😮", "🎶")

    val CATEGORIES: List<EmojiCategory> = listOf(
        EmojiCategory(
            id = "smileys",
            label = "Smileys",
            icon = "😀",
            emojis = listOf(
                "😀", "😃", "😄", "😁", "😆", "😅", "🤣", "😂", "🙂", "🙃",
                "😉", "😊", "😇", "🥰", "😍", "🤩", "😘", "😗", "😚", "😙",
                "😋", "😛", "😜", "🤪", "😝", "🤑", "🤗", "🤭", "🤫", "🤔",
                "🤐", "🤨", "😐", "😑", "😶", "😏", "😒", "🙄", "😬", "🤥",
                "😌", "😔", "😪", "🤤", "😴", "😷", "🤒", "🤕", "🤢", "🤮",
                "🤧", "🥵", "🥶", "🥴", "😵", "🤯", "🤠", "🥳", "😎", "🤓",
                "🧐", "😕", "😟", "🙁", "😮", "😯", "😲", "😳", "🥺", "😦",
                "😧", "😨", "😰", "😥", "😢", "😭", "😱", "😖", "😣", "😞",
                "😓", "😩", "😫", "🥱", "😤", "😡", "😠", "🤬", "😈", "👿"
            )
        ),
        EmojiCategory(
            id = "hearts",
            label = "Hearts & Love",
            icon = "❤️",
            emojis = listOf(
                "❤️", "🧡", "💛", "💚", "💙", "💜", "🖤", "🤍", "🤎", "💔",
                "❣️", "💕", "💞", "💓", "💗", "💖", "💘", "💝", "💟", "❤️‍🔥",
                "❤️‍🩹", "💋", "💌", "💐", "🌹", "🥀", "🌺", "🌸", "🌷", "✨",
                "💫", "⭐", "🌟", "🫶", "💑", "👩‍❤️‍👨", "🫂", "🥰", "😍", "😘"
            )
        ),
        EmojiCategory(
            id = "gestures",
            label = "Reactions & Gestures",
            icon = "👍",
            emojis = listOf(
                "👍", "👎", "👌", "✌️", "🤞", "🤟", "🤘", "🤙", "👈", "👉",
                "👆", "👇", "☝️", "✋", "🤚", "🖐️", "🖖", "👋", "👏", "🙌",
                "👐", "🤲", "🤝", "🙏", "💪", "🫡", "🫶", "👀", "👁️", "🧠",
                "🔥", "💯", "💢", "💥", "💦", "💨", "💬", "💭", "💤", "👑"
            )
        ),
        EmojiCategory(
            id = "music",
            label = "Music & Vibes",
            icon = "🎶",
            emojis = listOf(
                "🎶", "🎵", "🎼", "🎤", "🎧", "📻", "🎷", "🎸", "🎹", "🎺",
                "🎻", "🥁", "🪘", "🪩", "🎚️", "🎛️", "🎙️", "🔊", "🔉", "🔈",
                "🔔", "🔕", "💃", "🕺", "🌙", "🌌", "🌃", "🌆", "🌇", "🌊",
                "⚡", "🌈", "☄️", "🪐", "✨", "🌟", "🔥", "💜", "🩵", "💚"
            )
        ),
        EmojiCategory(
            id = "party",
            label = "Party & Celebration",
            icon = "🎉",
            emojis = listOf(
                "🎉", "🎊", "🎈", "🎁", "🎀", "🎂", "🍰", "🧁", "🥂", "🍾",
                "🍻", "🍺", "🍸", "🍹", "🥤", "☕", "🧋", "🍕", "🍔", "🍟",
                "🍿", "🍩", "🍪", "🍫", "🍬", "🎆", "🎇", "🧨", "✨", "🏆",
                "🥇", "🥈", "🥉", "🏅", "🎖️", "🎯", "🎮", "🎲", "🃏", "🎪"
            )
        ),
        EmojiCategory(
            id = "fun",
            label = "Fun & Objects",
            icon = "🚀",
            emojis = listOf(
                "🚀", "🛸", "✈️", "🚗", "🏎️", "🚲", "⛵", "🏝️", "🏔️", "🏕️",
                "📱", "💻", "⌨️", "🖥️", "📸", "🎬", "📺", "⏰", "⏳", "💡",
                "🔋", "🔌", "💎", "🔑", "🔒", "🔓", "📌", "📍", "📎", "✏️",
                "🐶", "🐱", "🐼", "🦊", "🦁", "🐸", "🦋", "🐝", "🦄", "🐉"
            )
        )
    )
}

/**
 * Reusable categorized Midnight Aurora Emoji Picker Bottom Sheet.
 * Used for both composer emoji insertion and full reaction picking ("+").
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EmojiPickerBottomSheet(
    title: String = "Choose emoji",
    recentEmojis: List<String>,
    onSelectEmoji: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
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
                .navigationBarsPadding()
                .padding(horizontal = 14.dp, vertical = 4.dp)
        ) {
            Text(
                text = title,
                color = SameBeatColors.PrimaryText,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
            )

            Spacer(modifier = Modifier.height(6.dp))

            // Horizontal category tabs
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
                                if (selected) SameBeatColors.AuroraCyan.copy(alpha = 0.18f)
                                else SameBeatColors.ElevatedSurface
                            )
                            .border(
                                1.dp,
                                if (selected) SameBeatColors.AuroraCyan.copy(alpha = 0.65f)
                                else SameBeatColors.BorderSubtle,
                                RoundedCornerShape(999.dp)
                            )
                            .clickable { selectedTabIndex = idx }
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Text(text = cat.icon, fontSize = 14.sp)
                        Text(
                            text = cat.label,
                            color = if (selected) SameBeatColors.AuroraCyan else SameBeatColors.SecondaryText,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 46.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(280.dp),
                contentPadding = PaddingValues(bottom = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(
                    items = activeCategory.emojis,
                    key = { "${activeCategory.id}_$it" }
                ) { emoji ->
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                onSelectEmoji(emoji)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = emoji,
                            fontSize = 24.sp
                        )
                    }
                }
            }
        }
    }
}
