package com.listen.samebeat

import androidx.media3.common.C
import com.listen.samebeat.data.local.SecureCookieStore
import com.listen.samebeat.data.remote.InnerTubeClient
import com.listen.samebeat.data.remote.RoomSecurityUtils
import com.listen.samebeat.data.remote.RoomSyncRepository
import com.listen.samebeat.data.stream.AudioCandidate
import com.listen.samebeat.data.stream.YouTubeStreamExtractor
import com.listen.samebeat.emoji.EmojiTextUtils
import com.listen.samebeat.playback.ChunkedRangeHttpDataSource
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
    fun emojiGraphemeDetection_handlesMultiCodepointWithoutAffectingPlainChars() {
        assertTrue(EmojiTextUtils.isEmojiGrapheme("🔥"))
        assertTrue(EmojiTextUtils.isEmojiGrapheme("👍🏽"))
        assertTrue(EmojiTextUtils.isEmojiGrapheme("1️⃣"))
        assertTrue(EmojiTextUtils.isEmojiGrapheme("❤️"))
        assertFalse(EmojiTextUtils.isEmojiGrapheme("1"))
        assertFalse(EmojiTextUtils.isEmojiGrapheme("#"))
        assertFalse(EmojiTextUtils.isEmojiGrapheme("A"))
    }

    @Test
    fun roomCodeGenerator_createsSevenCharFormatExcludingAmbiguousCharacters() {
        val ambiguous = setOf('0', 'O', '1', 'I')
        repeat(50) {
            val code = RoomSyncRepository.generateRoomCode()
            assertTrue("Expected SB-XXXXX format, got $code", code.matches(Regex("^SB-[A-Z0-9]{5}$")))
            val suffix = code.removePrefix("SB-")
            assertEquals(5, suffix.length)
            assertTrue("Suffix $suffix must not contain ambiguous chars", suffix.none { it in ambiguous })
        }
    }

    @Test
    fun roomCodeNormalizer_acceptsWithOrWithoutPrefixAndLinks() {
        assertEquals("SB-7K2M9", RoomSyncRepository.normalizeRoomCode("sb-7k2m9"))
        assertEquals("SB-7K2M9", RoomSyncRepository.normalizeRoomCode("7k2m9"))
        assertEquals("SB-7K2M9", RoomSyncRepository.normalizeRoomCode("  SB7K2M9  "))
        assertEquals("SB-7K2M9", RoomSyncRepository.normalizeRoomCode("samebeat://room/sb-7k2m9"))
    }

    @Test
    fun streamSelector_prefersStereoAacAndRejectsDolbySurround() {
        val candidates = listOf(
            AudioCandidate("https://cdn/ec3", "audio/mp4; codecs=\"ec-3\"", bitrate = 384_000, audioChannels = 6),
            AudioCandidate("https://cdn/ac3", "audio/mp4; codecs=\"ac-3\"", bitrate = 384_000, audioChannels = 2),
            AudioCandidate("https://cdn/aac51", "audio/mp4; codecs=\"mp4a.40.2\"", bitrate = 384_000, audioChannels = 6),
            AudioCandidate("https://cdn/opus", "audio/webm; codecs=\"opus\"", bitrate = 160_000, audioChannels = 2),
            AudioCandidate("https://cdn/aac128", "audio/mp4; codecs=\"mp4a.40.2\"", bitrate = 128_000, audioChannels = 2),
            AudioCandidate("https://cdn/muxed", "video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"", bitrate = 500_000, audioChannels = 2, isMuxed = true)
        )
        val ranked = YouTubeStreamExtractor.rankAudioCandidates(candidates, dataSaver = false)
        assertEquals(3, ranked.size)
        assertEquals("https://cdn/aac128", ranked[0].url)
        assertEquals("https://cdn/opus", ranked[1].url)
        assertEquals("https://cdn/muxed", ranked[2].url)
    }

    @Test
    fun streamProbeValidator_acceptsAudio206AndRejectsHtmlOr403() {
        assertTrue(YouTubeStreamExtractor.isValidProbeResponse(206, "audio/mp4", 1024))
        assertTrue(YouTubeStreamExtractor.isValidProbeResponse(200, "audio/webm; codecs=opus", 512))
        assertTrue(YouTubeStreamExtractor.isValidProbeResponse(206, "video/mp4", 1024))
        assertFalse(YouTubeStreamExtractor.isValidProbeResponse(403, "audio/mp4", 1024))
        assertFalse(YouTubeStreamExtractor.isValidProbeResponse(200, "text/html; charset=utf-8", 1024))
        assertFalse(YouTubeStreamExtractor.isValidProbeResponse(206, "audio/mp4", 0))
    }

    @Test
    fun chunkedRangeDataSource_parsesTotalLengthFromContentRange() {
        val total = ChunkedRangeHttpDataSource.parseTotalLengthFromHeaders(
            mapOf("Content-Range" to listOf("bytes 0-3145727/12582912"))
        )
        assertEquals(12582912L, total)

        val lowerCaseKey = ChunkedRangeHttpDataSource.parseTotalLengthFromHeaders(
            mapOf("content-range" to listOf("bytes 3145728-6291455/9876543"))
        )
        assertEquals(9876543L, lowerCaseKey)

        val missing = ChunkedRangeHttpDataSource.parseTotalLengthFromHeaders(emptyMap())
        assertEquals(C.LENGTH_UNSET.toLong(), missing)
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
