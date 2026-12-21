package com.listen.samebeat

import com.listen.samebeat.data.local.SecureCookieStore
import com.listen.samebeat.data.remote.InnerTubeClient
import com.listen.samebeat.data.remote.RoomSecurityUtils
import com.listen.samebeat.emoji.EmojiTextUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
        assertEquals(2, styled.spanStyles.size)
        assertEquals("🔥", styled.text.substring(styled.spanStyles[0].start, styled.spanStyles[0].end))
        assertEquals("❤️", styled.text.substring(styled.spanStyles[1].start, styled.spanStyles[1].end))
    }

    @Test
    fun roomPasswordHashing_verifiesSaltedSha256Cleanly() {
        val salt = RoomSecurityUtils.generateSaltHex()
        assertEquals(32, salt.length)
        val hash = RoomSecurityUtils.hashRoomPassword(salt, "aurora_secret_99")
        assertEquals(64, hash.length)
        assertTrue(RoomSecurityUtils.verifyRoomPassword(salt, hash, "aurora_secret_99"))
        assertFalse(RoomSecurityUtils.verifyRoomPassword(salt, hash, "wrong_password"))
    }

    @Test
    fun usernameValidation_enforcesAllowedCharactersAndLength() {
        assertNull(RoomSecurityUtils.validateUsername("Midnight_Beat99"))
        assertEquals("midnight_beat99", RoomSecurityUtils.normalizeUsername("  Midnight_Beat99 "))
        assertNotNull(RoomSecurityUtils.validateUsername("ab"))
        assertNotNull(RoomSecurityUtils.validateUsername("this_username_is_way_too_long_21"))
        assertNotNull(RoomSecurityUtils.validateUsername("bad-name!"))
    }

    @Test
    fun sapisidHashHeader_matchesExpectedFormat() {
        val header = InnerTubeClient.buildSapisidHashHeader(
            sapisid = "test_sapisid_value",
            timestampSec = 1700000000L
        )
        assertTrue(header.startsWith("SAPISIDHASH 1700000000_"))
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
