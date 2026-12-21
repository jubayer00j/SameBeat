package com.listen.samebeat.emoji

enum class EmojiCategory(val label: String, val icon: String, val emojis: List<String>) {
    RECENT("Recent", "🕒", emptyList()),
    SMILEYS(
        "Smileys",
        "😊",
        listOf(
            "😂", "🥹", "😍", "🥰", "😎", "🤩", "🥳", "😌",
            "😭", "😤", "🤯", "🫠", "🫶", "🙌", "👏", "🔥",
            "✨", "💯", "👍", "👍🏽", "🤙", "✌️", "💃", "🕺"
        )
    ),
    HEARTS(
        "Hearts",
        "❤️",
        listOf(
            "❤️", "🧡", "💛", "💚", "💙", "💜", "🤎", "🖤",
            "🤍", "❤️‍🔥", "💖", "💘", "💝", "💞", "💓", "💗",
            "🫂", "🌹", "🌙", "⭐", "💫", "⚡", "☁️", "🌈"
        )
    ),
    MUSIC_PARTY(
        "Music",
        "🎧",
        listOf(
            "🎵", "🎶", "🎧", "🎤", "🎸", "🎹", "🥁", "🎷",
            "🎺", "🎻", "📻", "💿", "📀", "🔊", "🎙️", "🪩",
            "🎉", "🎊", "🥂", "☕", "🌃", "🌇", "🚗", "🛸"
        )
    )
}

/**
 * Deterministic Unicode grapheme cluster utilities for native system emojis so
 * multi-codepoint emojis (ZWJ sequences, skin tones, variation selectors, flags, keycaps)
 * are never sliced mid-character across Android 8.1+ and JDK 17+.
 */
object EmojiTextUtils {

    fun graphemeRanges(text: String): List<IntRange> {
        if (text.isEmpty()) return emptyList()
        val ranges = mutableListOf<IntRange>()
        var i = 0
        val len = text.length
        while (i < len) {
            val start = i
            val firstCp = text.codePointAt(i)
            i += Character.charCount(firstCp)

            if (isRegionalIndicator(firstCp) && i < len && isRegionalIndicator(text.codePointAt(i))) {
                i += Character.charCount(text.codePointAt(i))
            }

            while (i < len) {
                val cp = text.codePointAt(i)
                when {
                    cp == 0x200D -> {
                        i += Character.charCount(cp)
                        if (i < len) {
                            val nextCp = text.codePointAt(i)
                            i += Character.charCount(nextCp)
                        }
                    }
                    isEmojiExtension(cp) -> {
                        i += Character.charCount(cp)
                    }
                    else -> break
                }
            }
            ranges.add(start until i)
        }
        return ranges
    }

    private fun isRegionalIndicator(cp: Int): Boolean = cp in 0x1F1E6..0x1F1FF

    private fun isEmojiExtension(cp: Int): Boolean =
        cp == 0xFE0E ||
            cp == 0xFE0F ||
            cp == 0x20E3 ||
            cp in 0x1F3FB..0x1F3FF ||
            cp in 0xE0020..0xE007F ||
            Character.getType(cp) == Character.NON_SPACING_MARK.toInt() ||
            Character.getType(cp) == Character.ENCLOSING_MARK.toInt()

    fun splitGraphemes(text: String): List<String> =
        graphemeRanges(text).map { range -> text.substring(range.first, range.last + 1) }

    fun deleteLastGrapheme(text: String): String {
        val ranges = graphemeRanges(text)
        if (ranges.isEmpty()) return ""
        return text.substring(0, ranges.last().first)
    }

    fun isEmojiGrapheme(cluster: String): Boolean {
        if (cluster.isBlank()) return false
        var hasVariationSelector16 = false
        var hasCombiningEnclosingKeycap = false
        var hasEmojiBlockCodePoint = false

        var i = 0
        while (i < cluster.length) {
            val cp = cluster.codePointAt(i)
            i += Character.charCount(cp)
            when {
                cp == 0xFE0F -> hasVariationSelector16 = true
                cp == 0x20E3 -> hasCombiningEnclosingKeycap = true
                cp >= 0x1F000 -> hasEmojiBlockCodePoint = true
                cp in 0x2600..0x27BF -> hasEmojiBlockCodePoint = true
                cp in 0x2300..0x23FF -> hasEmojiBlockCodePoint = true
                cp == 0x00A9 || cp == 0x00AE || cp == 0x203C || cp == 0x2049 ||
                    cp == 0x2122 || cp == 0x2139 || cp in 0x2194..0x21AA ||
                    cp == 0x2B05 || cp == 0x2B06 || cp == 0x2B07 ||
                    cp == 0x2B1B || cp == 0x2B1C || cp == 0x2B50 || cp == 0x2B55 ||
                    cp == 0x3030 || cp == 0x303D || cp == 0x3297 || cp == 0x3299 -> {
                    hasEmojiBlockCodePoint = true
                }
            }
        }
        return hasEmojiBlockCodePoint || hasCombiningEnclosingKeycap || hasVariationSelector16
    }

    fun isJumboEmojiMessage(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        val clusters = splitGraphemes(trimmed).filter { it.isNotBlank() }
        if (clusters.isEmpty() || clusters.size > 6) return false
        return clusters.all { isEmojiGrapheme(it) }
    }

    val quickReactions = listOf("🔥", "❤️", "🎶", "😂", "🙌", "✨")
}
