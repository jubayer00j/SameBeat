package com.listen.samebeat

import com.listen.samebeat.data.local.SecureCookieStore
import com.listen.samebeat.data.remote.InnerTubeClient
import com.listen.samebeat.emoji.EmojiTextUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SameBeatCoreTest {

    @Test
    fun deleteLastGrapheme_preservesMultiCodepointEmojis() {
        val text = "Vibes 👍🏽👨‍👩‍👧‍👦"
        val afterFirstDelete = EmojiTextUtils.deleteLastGrapheme(text)
        assertEquals("Vibes 👍🏽", afterFirstDelete)

        val afterSecondDelete = EmojiTextUtils.deleteLastGrapheme(afterFirstDelete)
        assertEquals("Vibes ", afterSecondDelete)
    }

    @Test
    fun isJumboEmojiMessage_detectsEmojiOnlyMessages() {
        assertTrue(EmojiTextUtils.isJumboEmojiMessage("🎶💃🔥❤️"))
        assertFalse(EmojiTextUtils.isJumboEmojiMessage("Who added this track? 🔥"))
        assertFalse(EmojiTextUtils.isJumboEmojiMessage("   "))
    }

    @Test
    fun emojiSpanStyling_targetsEmojisWithoutAffectingPlainDigits() {
        assertTrue(EmojiTextUtils.isEmojiGrapheme("🔥"))
        assertTrue(EmojiTextUtils.isEmojiGrapheme("👍🏽"))
        assertTrue(EmojiTextUtils.isEmojiGrapheme("1️⃣"))
        assertFalse(EmojiTextUtils.isEmojiGrapheme("1"))
        assertFalse(EmojiTextUtils.isEmojiGrapheme("#"))
        assertFalse(EmojiTextUtils.isEmojiGrapheme("A"))

        val styled = EmojiTextUtils.buildEmojiAnnotatedString(
            text = "Track #1 at 2:14 🔥❤️",
            emojiFontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
        )
        // Exactly 2 emoji spans (🔥 and ❤️); #1 and 2:14 stay in the base sans-serif font
        assertEquals(2, styled.spanStyles.size)
        assertEquals("🔥", styled.text.substring(styled.spanStyles[0].start, styled.spanStyles[0].end))
        assertEquals("❤️", styled.text.substring(styled.spanStyles[1].start, styled.spanStyles[1].end))
    }

    @Test
    fun sapisidHashHeader_matchesExpectedFormat() {
        val header = InnerTubeClient.buildSapisidHashHeader(
            sapisid = "test_sapisid_value",
            timestampSec = 1700000000L
        )
        assertTrue(header.startsWith("SAPISIDHASH 1700000000_"))
        // SHA-1 hex digest is always 40 hex chars
        val hashPart = header.substringAfter("_")
        assertEquals(40, hashPart.length)
    }

    @Test
    fun cookieParser_extractsAuthCookiesCleanly() {
        val parsed = SecureCookieStore.parseCookies("HSID=abc123; SID=def456; SAPISID=xyz789/foo")
        assertEquals("abc123", parsed["HSID"])
        assertEquals("def456", parsed["SID"])
        assertEquals("xyz789/foo", parsed["SAPISID"])
    }
}
