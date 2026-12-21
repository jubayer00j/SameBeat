package com.listen.samebeat.emoji

import android.content.Context
import android.graphics.Typeface
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.core.content.res.ResourcesCompat
import java.text.BreakIterator

/**
 * Loads the bundled WhatsApp emoji .ttf font from:
 *   1) app/src/main/res/font/whatsapp_emoji.ttf
 *   2) app/src/main/assets/fonts/whatsapp_emoji.ttf
 * Falls back cleanly to the system default emoji font without crashing when absent.
 */
class EmojiFontProvider(context: Context) {

    val androidTypeface: Typeface?
    val composeFontFamily: FontFamily
    val isCustomWhatsAppFontLoaded: Boolean

    init {
        val resId = resolveResFontId(context)
        val resTypeface = if (resId != 0) loadFromResFont(context, resId) else null
        val assetTypeface = if (resTypeface == null) loadFromAssets(context) else null

        androidTypeface = resTypeface ?: assetTypeface
        isCustomWhatsAppFontLoaded = androidTypeface != null
        composeFontFamily = when {
            resId != 0 && resTypeface != null -> FontFamily(Font(resId))
            assetTypeface != null -> FontFamily(assetTypeface)
            else -> FontFamily.Default
        }
    }

    private fun resolveResFontId(context: Context): Int {
        return try {
            context.resources.getIdentifier("whatsapp_emoji", "font", context.packageName)
        } catch (_: Exception) {
            0
        }
    }

    private fun loadFromResFont(context: Context, resId: Int): Typeface? {
        return try {
            ResourcesCompat.getFont(context, resId)
        } catch (_: Exception) {
            null
        }
    }

    private fun loadFromAssets(context: Context): Typeface? {
        return try {
            val assetList = context.assets.list("fonts").orEmpty()
            if (assetList.contains("whatsapp_emoji.ttf")) {
                Typeface.createFromAsset(context.assets, "fonts/whatsapp_emoji.ttf")
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }
}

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
 * Grapheme-cluster-safe Unicode emoji utilities so multi-codepoint emojis
 * (ZWJ sequences, skin tones, variation selectors, flags, keycaps) are never sliced mid-character
 * and only emoji clusters receive the WhatsApp CBDT emoji font while normal text & digits
 * remain crisp in the app's sans-serif font.
 */
object EmojiTextUtils {

    fun splitGraphemes(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        val iterator = BreakIterator.getCharacterInstance()
        iterator.setText(text)
        val result = mutableListOf<String>()
        var start = iterator.first()
        var end = iterator.next()
        while (end != BreakIterator.DONE) {
            result.add(text.substring(start, end))
            start = end
            end = iterator.next()
        }
        return result
    }

    fun deleteLastGrapheme(text: String): String {
        if (text.isEmpty()) return text
        val iterator = BreakIterator.getCharacterInstance()
        iterator.setText(text)
        val end = iterator.last()
        val prev = iterator.previous()
        return if (prev != BreakIterator.DONE && prev >= 0 && prev <= end) {
            text.substring(0, prev)
        } else {
            ""
        }
    }

    fun truncateGraphemes(text: String, maxGraphemes: Int): String {
        val graphemes = splitGraphemes(text)
        return if (graphemes.size <= maxGraphemes) text
        else graphemes.take(maxGraphemes).joinToString("")
    }

    /**
     * Identifies whether a single grapheme cluster is an emoji (including ZWJ sequences,
     * skin tones, flags, variation-selector-16 emojis, and keycap sequences like 1️⃣),
     * while returning false for plain ASCII letters, punctuation, and bare digits 0-9 / # / *.
     */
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

    /**
     * Applies [emojiFontFamily] exclusively to emoji grapheme clusters inside mixed text,
     * keeping Latin text and standalone digits (0-9, #, *) cleanly in the base sans-serif font.
     */
    fun buildEmojiAnnotatedString(
        text: String,
        emojiFontFamily: FontFamily
    ): AnnotatedString {
        if (text.isEmpty() || emojiFontFamily == FontFamily.Default) {
            return AnnotatedString(text)
        }
        return buildAnnotatedString {
            append(text)
            val iterator = BreakIterator.getCharacterInstance()
            iterator.setText(text)
            var start = iterator.first()
            var end = iterator.next()
            while (end != BreakIterator.DONE) {
                val cluster = text.substring(start, end)
                if (isEmojiGrapheme(cluster)) {
                    addStyle(
                        style = SpanStyle(fontFamily = emojiFontFamily),
                        start = start,
                        end = end
                    )
                }
                start = end
                end = iterator.next()
            }
        }
    }

    /**
     * Returns true when a chat message contains only emojis & whitespace (1..6 clusters),
     * matching the oversized emoji reaction display in the UI mockup.
     */
    fun isJumboEmojiMessage(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        val clusters = splitGraphemes(trimmed).filter { it.isNotBlank() }
        if (clusters.isEmpty() || clusters.size > 6) return false
        return clusters.all { isEmojiGrapheme(it) }
    }

    val quickReactions = listOf("🔥", "❤️", "🎶", "😂", "🙌", "✨")
}

/**
 * Live VisualTransformation for the Chat composer BasicTextField so emojis render
 * with the bundled WhatsApp emoji font as the user types while preserving exact cursor indices.
 */
class EmojiVisualTransformation(
    private val emojiFontFamily: FontFamily
) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val styled = EmojiTextUtils.buildEmojiAnnotatedString(text.text, emojiFontFamily)
        return TransformedText(styled, OffsetMapping.Identity)
    }
}
