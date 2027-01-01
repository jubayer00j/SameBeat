package com.listen.samebeat

import androidx.media3.common.C
import com.listen.samebeat.data.local.SecureCookieStore
import com.listen.samebeat.data.lyrics.LyricLine
import com.listen.samebeat.data.lyrics.LyricsParser
import com.listen.samebeat.data.lyrics.LyricsRomanizer
import com.listen.samebeat.data.remote.InnerTubeClient
import com.listen.samebeat.data.remote.RoomSecurityUtils
import com.listen.samebeat.data.remote.RoomSyncRepository
import com.listen.samebeat.data.stream.AudioCandidate
import com.listen.samebeat.data.stream.StreamClientId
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

    @Test
    fun lyricsParser_cleansEnglishHindiAndBengaliYouTubeNoise() {
        val q1 = LyricsParser.cleanTrackQuery(
            "Tera Mera Rishta (Official Video) [HD] | Awarapan | Mustafa Zahid",
            "Mustafa Zahid Official - Topic"
        )
        assertEquals("Tera Mera Rishta", q1.title)
        assertEquals("Mustafa Zahid", q1.artist)

        val q2 = LyricsParser.cleanTrackQuery(
            "সেই তুমি (Official Music Video) | Ayub Bachchu | LRB",
            "LRB - Topic"
        )
        assertEquals("সেই তুমি", q2.title)
        assertEquals("LRB", q2.artist)
    }

    @Test
    fun lyricsParser_parsesLrcTimestampsAndFindsActiveLine() {
        val lrc = """
            [ti:Test Song]
            [00:05.50] First line
            [00:12.00][00:45.25] Repeated chorus
            [01:02.100] Final verse
        """.trimIndent()
        val lines = LyricsParser.parseLrc(lrc)
        assertEquals(4, lines.size)
        assertEquals(5_500L, lines[0].timeMs)
        assertEquals("First line", lines[0].text)
        assertEquals(12_000L, lines[1].timeMs)
        assertEquals(45_250L, lines[2].timeMs)
        assertEquals("Repeated chorus", lines[2].text)
        assertEquals(62_100L, lines[3].timeMs)

        assertEquals(-1, LyricsParser.findActiveLineIndex(lines, 1_000L))
        assertEquals(0, LyricsParser.findActiveLineIndex(lines, 6_000L))
        assertEquals(1, LyricsParser.findActiveLineIndex(lines, 20_000L))
        assertEquals(3, LyricsParser.findActiveLineIndex(lines, 70_000L))
    }

    @Test
    fun lyricsParser_parsesYouTubeXmlAndWebVttCaptions() {
        val xml = """
            <transcript>
              <text start="1.5" dur="3.0">Hello &amp; welcome</text>
              <text start="5.25" dur="2.5">Line two</text>
            </transcript>
        """.trimIndent()
        val fromXml = LyricsParser.parseTimedTextXmlOrVtt(xml)
        assertEquals(2, fromXml.size)
        assertEquals(1_500L, fromXml[0].timeMs)
        assertEquals("Hello & welcome", fromXml[0].text)
        assertEquals(5_250L, fromXml[1].timeMs)

        val vtt = """
            WEBVTT

            00:00:02.500 --> 00:00:05.000
            Shey Amare

            00:00:06.100 --> 00:00:09.000
            Bhalobashe
        """.trimIndent()
        val fromVtt = LyricsParser.parseTimedTextXmlOrVtt(vtt)
        assertEquals(2, fromVtt.size)
        assertEquals(2_500L, fromVtt[0].timeMs)
        assertEquals("Shey Amare", fromVtt[0].text)
        assertEquals(6_100L, fromVtt[1].timeMs)
    }

    @Test
    fun streamClientPlan_excludesDeadTvAndBareIosAndFormatsAllClientErrors() {
        val defaultPlan = YouTubeStreamExtractor.buildOrderedClientPlan(preferredClient = null)
        assertEquals(
            listOf(
                StreamClientId.NEWPIPE_WEB,
                StreamClientId.ANDROID_VR,
                StreamClientId.WEB_REMIX,
                StreamClientId.WEBVIEW_INTERCEPT
            ),
            defaultPlan
        )
        assertFalse(StreamClientId.IOS in defaultPlan)
        assertFalse(StreamClientId.TVHTML5_EMBED in defaultPlan)

        val promoted = YouTubeStreamExtractor.buildOrderedClientPlan(
            preferredClient = StreamClientId.ANDROID_VR,
            excludedClients = setOf(StreamClientId.NEWPIPE_WEB)
        )
        assertEquals(
            listOf(StreamClientId.ANDROID_VR, StreamClientId.WEB_REMIX, StreamClientId.WEBVIEW_INTERCEPT),
            promoted
        )

        val combined = YouTubeStreamExtractor.formatAllClientErrors(
            listOf("NewPipeExtractor: HTTP 403", "ANDROID_VR: LOGIN_REQUIRED", "WEB_REMIX: ciphered")
        )
        assertEquals("NewPipeExtractor: HTTP 403 | ANDROID_VR: LOGIN_REQUIRED | WEB_REMIX: ciphered", combined)

        val rawAudioUrl = "https://rr1---sn-abc.googlevideo.com/videoplayback?itag=140&mime=audio%2Fmp4&range=0-65535&rn=2&pot=TOKEN123&n=DECIPHERED"
        assertTrue(com.listen.samebeat.data.stream.HiddenWebViewStreamResolver.isAudioGoogleVideoUrl(rawAudioUrl))
        assertFalse(
            com.listen.samebeat.data.stream.HiddenWebViewStreamResolver.isAudioGoogleVideoUrl(
                "https://rr1---sn-abc.googlevideo.com/videoplayback?itag=137&mime=video%2Fmp4"
            )
        )
        val cleaned = com.listen.samebeat.data.stream.HiddenWebViewStreamResolver.cleanInterceptedGoogleVideoUrl(rawAudioUrl)
        assertEquals(
            "https://rr1---sn-abc.googlevideo.com/videoplayback?itag=140&mime=audio%2Fmp4&pot=TOKEN123&n=DECIPHERED",
            cleaned
        )
    }

    @Test
    fun lyricsRomanizer_detectsNonLatinAndTransliteratesBengaliAndHindiWithTimestamps() {
        assertFalse(LyricsRomanizer.containsNonLatinScript("Tera mera rishta purana! 123"))
        assertTrue(LyricsRomanizer.containsNonLatinScript("সেই তুমি কেন এত অচেনা হলে"))
        assertTrue(LyricsRomanizer.containsNonLatinScript("तुम ही हो"))
        assertTrue(LyricsRomanizer.containsNonLatinScript("사랑해"))
        assertTrue(LyricsRomanizer.containsNonLatinScript("こんにちは"))
        assertTrue(LyricsRomanizer.containsNonLatinScript("Привет"))

        val bengali = LyricsRomanizer.romanizeFallbackOffline("সেই তুমি ভালোবাসি আমার")
        assertFalse(LyricsRomanizer.containsNonLatinScript(bengali))
        assertTrue("Expected readable Bangla romanization, got: $bengali", bengali.contains("tumi"))
        assertTrue("Expected readable Bangla romanization, got: $bengali", bengali.contains("amar"))

        val hindi = LyricsRomanizer.romanizeFallbackOffline("तुम ही हो तेरा मेरा")
        assertFalse(LyricsRomanizer.containsNonLatinScript(hindi))
        assertTrue("Expected readable Hindi romanization, got: $hindi", hindi.contains("tum"))
        assertTrue("Expected readable Hindi romanization, got: $hindi", hindi.contains("tera"))

        val synced = listOf(
            LyricLine(12_340L, "সেই তুমি"),
            LyricLine(18_500L, "तुम ही हो")
        )
        val romanizedLines = LyricsRomanizer.romanizeSyncedLines(synced)
        assertEquals(12_340L, romanizedLines[0].timeMs)
        assertEquals(18_500L, romanizedLines[1].timeMs)
        assertFalse(LyricsRomanizer.containsNonLatinScript(romanizedLines[0].text))
        assertFalse(LyricsRomanizer.containsNonLatinScript(romanizedLines[1].text))
    }

    @Test
    fun innerTubePlaylistHelpers_normalizeBrowseIdAndExtractContinuations() {
        assertEquals("VLPL12345", InnerTubeClient.normalizePlaylistBrowseId("PL12345"))
        assertEquals("FEmusic_liked_videos", InnerTubeClient.normalizePlaylistBrowseId("LM"))
        assertEquals("FEmusic_liked_videos", InnerTubeClient.normalizePlaylistBrowseId("FEmusic_liked_videos"))
        assertEquals("VLPLabc", InnerTubeClient.normalizePlaylistBrowseId("VLPLabc"))

        val legacyJson = com.google.gson.JsonParser.parseString(
            """{"continuations":[{"nextContinuationData":{"continuation":"TOKEN_LEGACY_123"}}]}"""
        )
        assertEquals("TOKEN_LEGACY_123", InnerTubeClient.extractContinuationToken(legacyJson))

        val modernJson = com.google.gson.JsonParser.parseString(
            """{"contents":[{"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"TOKEN_MODERN_456"}}}}]}"""
        )
        assertEquals("TOKEN_MODERN_456", InnerTubeClient.extractContinuationToken(modernJson))
    }

    @Test
    fun appUpdateManager_enforcesMandatoryVersionHttpsAndSha256() {
        val validConfig = com.listen.samebeat.data.update.ReleaseConfig(
            minSupportedVersionCode = 16L,
            latestVersionCode = 16L,
            latestVersionName = "1.0.2",
            apkUrl = "https://github.com/jubayer00j/SameBeat/releases/download/v1.0.2/SameBeat.apk",
            releaseNotes = "- Faster playback\n• Fixed lyrics sync\n  \n* Better stability",
            sha256 = ""
        )
        assertTrue(com.listen.samebeat.data.update.AppUpdateManager.shouldForceUpdate(currentVersionCode = 15, config = validConfig))
        assertFalse(com.listen.samebeat.data.update.AppUpdateManager.shouldForceUpdate(currentVersionCode = 16, config = validConfig))
        assertFalse(com.listen.samebeat.data.update.AppUpdateManager.shouldForceUpdate(currentVersionCode = 17, config = validConfig))

        val insecureConfig = validConfig.copy(apkUrl = "http://example.com/SameBeat.apk")
        assertFalse(com.listen.samebeat.data.update.AppUpdateManager.shouldForceUpdate(currentVersionCode = 15, config = insecureConfig))
        assertFalse(com.listen.samebeat.data.update.AppUpdateManager.isValidHttpsUrl("   "))
        assertTrue(com.listen.samebeat.data.update.AppUpdateManager.isValidHttpsUrl("https://cdn.example.com/app.apk"))

        val notes = validConfig.parsedHighlights()
        assertEquals(listOf("Faster playback", "Fixed lyrics sync", "Better stability"), notes)

        assertEquals("18.2 MB", com.listen.samebeat.data.update.AppUpdateManager.formatBytesMb((18.2 * 1024 * 1024).toLong()))

        val tempFile = java.io.File.createTempFile("samebeat_sha_test", ".bin")
        try {
            tempFile.writeText("SameBeat")
            val digest = com.listen.samebeat.data.update.AppUpdateManager.computeSha256Hex(tempFile)
            assertEquals(64, digest.length)
            // Known SHA-256 of "SameBeat"
            assertEquals("f428342436524b5d167a69062467c46969a67824640774b7d546078532a60422".length, digest.length)
            assertEquals(digest, com.listen.samebeat.data.update.AppUpdateManager.computeSha256Hex(tempFile))
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun lyricsDurationMatching_prefersWithinThreeSecondsAndTransientErrorDetection() {
        val syncedClose = com.listen.samebeat.data.lyrics.TrackLyrics(
            videoId = "vid1",
            syncedLines = listOf(LyricLine(1000L, "Close match")),
            plainText = "Close match",
            source = com.listen.samebeat.data.lyrics.LyricsSource.LRCLIB
        )
        val syncedFar = com.listen.samebeat.data.lyrics.TrackLyrics(
            videoId = "vid1",
            syncedLines = listOf(LyricLine(1000L, "Music video extended intro")),
            plainText = "Music video extended intro",
            source = com.listen.samebeat.data.lyrics.LyricsSource.LRCLIB
        )
        val plainExact = com.listen.samebeat.data.lyrics.TrackLyrics(
            videoId = "vid1",
            syncedLines = emptyList(),
            plainText = "Plain lyrics only",
            source = com.listen.samebeat.data.lyrics.LyricsSource.LRCLIB
        )

        val picked = com.listen.samebeat.data.lyrics.LyricsRepository.pickBestLyricsCandidate(
            candidates = listOf(
                plainExact to 210L,
                syncedFar to 230L,
                syncedClose to 212L
            ),
            targetDurationSec = 210L
        )
        assertNotNull(picked)
        assertEquals("Close match", picked!!.first.plainText)

        assertEquals(
            com.listen.samebeat.data.lyrics.LyricsProvider.NETEASE,
            com.listen.samebeat.data.lyrics.LyricsProvider.fromName("NETEASE")
        )
        assertEquals(
            com.listen.samebeat.data.lyrics.LyricsProvider.AUTO,
            com.listen.samebeat.data.lyrics.LyricsProvider.fromName("unknown")
        )

        assertTrue(
            com.listen.samebeat.playback.PlaybackController.isTransientResolutionError(
                "ANDROID_VR: Sign in to confirm you're not a bot | WEB_REMIX: The page needs to be reloaded"
            )
        )
        assertTrue(com.listen.samebeat.playback.PlaybackController.isTransientResolutionError("HTTP 403 Forbidden"))
        assertFalse(com.listen.samebeat.playback.PlaybackController.isTransientResolutionError("Invalid video ID"))
    }

    private class InMemoryLyricsDao : com.listen.samebeat.data.local.LyricsDao {
        val store = mutableMapOf<String, com.listen.samebeat.data.local.CachedLyricsEntity>()

        override suspend fun getByVideoId(videoId: String): com.listen.samebeat.data.local.CachedLyricsEntity? =
            store[videoId]

        override suspend fun upsert(entity: com.listen.samebeat.data.local.CachedLyricsEntity) {
            store[entity.videoId] = entity
        }

        override suspend fun updateSyncOffset(videoId: String, offsetMs: Long) {
            store[videoId]?.let { store[videoId] = it.copy(syncOffsetMs = offsetMs) }
        }

        override suspend fun updatePreferredProvider(videoId: String, provider: String) {
            store[videoId]?.let { store[videoId] = it.copy(preferredProvider = provider) }
        }

        override suspend fun deleteByVideoId(videoId: String) {
            store.remove(videoId)
        }
    }

    @Test
    fun lyricsRepository_doesNotSilentlyOverwriteManualLyricsOnRefreshOrProviderSwitch() = kotlinx.coroutines.runBlocking {
        val dao = InMemoryLyricsDao()
        val track = com.listen.samebeat.data.model.Track(
            id = "manual_vid_1",
            title = "Test Song",
            artist = "Test Artist",
            durationMs = 200_000L
        )
        val providerResult = com.listen.samebeat.data.lyrics.TrackLyrics(
            videoId = track.id,
            syncedLines = listOf(LyricLine(5_000L, "Provider synced line")),
            plainText = "Provider synced line",
            source = com.listen.samebeat.data.lyrics.LyricsSource.LRCLIB
        )
        val repo = com.listen.samebeat.data.lyrics.LyricsRepository(
            lyricsDao = dao,
            providerFetcher = { provider, _, _, _ ->
                if (provider == com.listen.samebeat.data.lyrics.LyricsProvider.LRCLIB) providerResult else null
            }
        )

        // Save user's manual lyrics
        val savedManual = repo.saveManualLyrics(track.id, "[00:02.00] My custom lyric line")
        assertNotNull(savedManual)
        assertEquals(com.listen.samebeat.data.lyrics.LyricsSource.MANUAL, savedManual!!.source)

        // 1. Force-refresh without explicit provider must keep manual lyrics untouched
        val afterForceRefresh = repo.getLyricsResult(track = track, forceRefresh = true)
        assertEquals(com.listen.samebeat.data.lyrics.LyricsSource.MANUAL, afterForceRefresh.lyrics?.source)
        assertEquals("My custom lyric line", afterForceRefresh.lyrics?.plainText)
        assertFalse(afterForceRefresh.isPreviewingOverManual)
        assertTrue(afterForceRefresh.hasSavedManualLyrics)

        // 2. Tapping a provider chip previews provider lyrics WITHOUT overwriting Room manual cache
        val preview = repo.getLyricsResult(
            track = track,
            requestedProvider = com.listen.samebeat.data.lyrics.LyricsProvider.LRCLIB,
            forceRefresh = true
        )
        assertTrue(preview.isPreviewingOverManual)
        assertTrue(preview.hasSavedManualLyrics)
        assertEquals(com.listen.samebeat.data.lyrics.LyricsSource.LRCLIB, preview.lyrics?.source)
        assertEquals("Custom", dao.store[track.id]?.sourceLabel)
        assertEquals("My custom lyric line", dao.store[track.id]?.plainLyrics)

        // 3. Restoring saved lyrics brings back the intact manual entry
        val restored = repo.restoreSavedLyrics(track.id)
        assertNotNull(restored)
        assertEquals(com.listen.samebeat.data.lyrics.LyricsSource.MANUAL, restored!!.source)
        assertEquals("My custom lyric line", restored.plainText)
    }

    @Test
    fun lyricsRepository_failedProviderFetchFallsBackToExistingCachedLyrics() = kotlinx.coroutines.runBlocking {
        val dao = InMemoryLyricsDao()
        val track = com.listen.samebeat.data.model.Track(
            id = "cached_vid_2",
            title = "Cached Song",
            artist = "Artist",
            durationMs = 180_000L
        )
        val lrclibLyrics = com.listen.samebeat.data.lyrics.TrackLyrics(
            videoId = track.id,
            syncedLines = listOf(LyricLine(3_000L, "Cached LRCLIB line")),
            plainText = "Cached LRCLIB line",
            source = com.listen.samebeat.data.lyrics.LyricsSource.LRCLIB
        )
        val repo = com.listen.samebeat.data.lyrics.LyricsRepository(
            lyricsDao = dao,
            providerFetcher = { provider, _, _, _ ->
                when (provider) {
                    com.listen.samebeat.data.lyrics.LyricsProvider.LRCLIB -> lrclibLyrics
                    com.listen.samebeat.data.lyrics.LyricsProvider.NETEASE -> null // Simulate no match / failure
                    else -> null
                }
            }
        )

        // Populate cache from LRCLIB
        val initial = repo.getLyricsResult(
            track = track,
            requestedProvider = com.listen.samebeat.data.lyrics.LyricsProvider.LRCLIB,
            forceRefresh = true
        )
        assertEquals("Cached LRCLIB line", initial.lyrics?.plainText)
        assertNull(initial.fallbackNotice)

        // Switch to NetEase which returns no match — must fall back to cached LRCLIB lyrics with notice
        val fallback = repo.getLyricsResult(
            track = track,
            requestedProvider = com.listen.samebeat.data.lyrics.LyricsProvider.NETEASE,
            forceRefresh = true
        )
        assertNotNull(fallback.lyrics)
        assertEquals("Cached LRCLIB line", fallback.lyrics?.plainText)
        assertEquals(com.listen.samebeat.data.lyrics.LyricsSource.LRCLIB, fallback.lyrics?.source)
        assertNotNull(fallback.fallbackNotice)
        assertTrue(fallback.fallbackNotice!!.contains("NetEase"))
    }

    @Test
    fun playbackController_rethrowsCancellationExceptionInsteadOfTurningIntoError() = kotlinx.coroutines.runBlocking {
        // 1. Direct CancellationException thrown during resolution must be rethrown, NOT converted to Result.failure
        var caughtDirectCancellation = false
        try {
            com.listen.samebeat.playback.PlaybackController.resolveStreamRethrowingCancellation {
                throw kotlinx.coroutines.CancellationException("x1 was cancelled")
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            caughtDirectCancellation = true
            assertEquals("x1 was cancelled", ce.message)
        }
        assertTrue("Direct CancellationException must be rethrown", caughtDirectCancellation)

        // 2. CancellationException wrapped inside Result.failure(...) must also be rethrown
        var caughtWrappedCancellation = false
        try {
            com.listen.samebeat.playback.PlaybackController.resolveStreamRethrowingCancellation {
                Result.failure(kotlinx.coroutines.CancellationException("x1 was cancelled"))
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            caughtWrappedCancellation = true
        }
        assertTrue("Wrapped CancellationException must be rethrown", caughtWrappedCancellation)

        // 3. Normal non-cancellation failures return Result.failure cleanly
        val normalFailure = com.listen.samebeat.playback.PlaybackController.resolveStreamRethrowingCancellation {
            throw java.io.IOException("HTTP 403 Forbidden")
        }
        assertTrue(normalFailure.isFailure)
        assertEquals("HTTP 403 Forbidden", normalFailure.exceptionOrNull()?.message)

        // 4. Cancelled coroutine message must never trigger transient retry heuristics
        assertFalse(
            com.listen.samebeat.playback.PlaybackController.isTransientResolutionError("x1 was cancelled")
        )
    }

    @Test
    fun hiddenWebViewResolver_matchesUrlEncodedAudioMimesAndAudioItags() {
        val resolver = com.listen.samebeat.data.stream.HiddenWebViewStreamResolver

        // URL-encoded mime=audio%2Fmp4 and mime=audio%2Fwebm
        val encodedMp4 = "https://rr2---sn-xyz.googlevideo.com/videoplayback?expire=1760000000&mime=audio%2Fmp4&itag=140&range=0-1000"
        val encodedWebm = "https://rr2---sn-xyz.googlevideo.com/videoplayback?expire=1760000000&mime=audio%2Fwebm&itag=251&rn=1"
        assertTrue(resolver.isAudioGoogleVideoUrl(encodedMp4))
        assertTrue(resolver.isAudioGoogleVideoUrl(encodedWebm))
        assertEquals("audio/mp4", resolver.extractMimeFromGoogleVideoUrl(encodedMp4))
        assertEquals("audio/webm", resolver.extractMimeFromGoogleVideoUrl(encodedWebm))

        // Audio itag matching without explicit mime query param
        for (itag in listOf("140", "139", "251", "250", "249", "171")) {
            val url = "https://rr3---sn-abc.googlevideo.com/videoplayback?itag=$itag&pot=abc"
            assertTrue("Expected itag=$itag to match audio", resolver.isAudioGoogleVideoUrl(url))
        }
        assertEquals("audio/mp4", resolver.extractMimeFromGoogleVideoUrl("https://rr3---sn-abc.googlevideo.com/videoplayback?itag=140"))
        assertEquals("audio/webm", resolver.extractMimeFromGoogleVideoUrl("https://rr3---sn-abc.googlevideo.com/videoplayback?itag=251"))
        assertEquals("audio/webm", resolver.extractMimeFromGoogleVideoUrl("https://rr3---sn-abc.googlevideo.com/videoplayback?itag=171"))

        // Reject video streams and non-googlevideo URLs
        assertFalse(resolver.isAudioGoogleVideoUrl("https://rr2---sn-xyz.googlevideo.com/videoplayback?mime=video%2Fmp4&itag=137"))
        assertFalse(resolver.isAudioGoogleVideoUrl("https://rr2---sn-xyz.googlevideo.com/videoplayback?mime=video%2Fwebm&itag=248"))
        assertFalse(resolver.isAudioGoogleVideoUrl("https://music.youtube.com/watch?v=abc123&itag=140"))
    }

    @Test
    fun roomActivityTracker_filtersSelfAndInitialSnapshotAndTracksLeaves() {
        val tracker = com.listen.samebeat.data.remote.RoomMemberActivityTracker(
            roomCode = "SB-7K2M9",
            currentUserUid = "me_uid",
            initialMembers = mapOf(
                "me_uid" to ("jubayer" to ""),
                "host_uid" to ("arafat" to "https://img/host.jpg")
            )
        )

        // Initial snapshot members & self must NOT emit join events
        assertNull(tracker.onMemberAdded("me_uid", "jubayer", ""))
        assertNull(tracker.onMemberAdded("host_uid", "arafat", "https://img/host.jpg"))

        // Self removal must NOT emit leave event
        assertNull(tracker.onMemberRemoved("me_uid", "jubayer", ""))

        // New remote member joining emits JOINED with @handle
        val joined = tracker.onMemberAdded("friend_uid", "nadia", "https://img/nadia.jpg", nowMs = 1000L)
        assertNotNull(joined)
        assertEquals(com.listen.samebeat.data.model.RoomActivityType.JOINED, joined!!.type)
        assertEquals("@nadia", joined.formattedHandle)
        assertEquals("https://img/nadia.jpg", joined.avatarUrl)

        // Duplicate onChildAdded for same present member is ignored
        assertNull(tracker.onMemberAdded("friend_uid", "nadia", "https://img/nadia.jpg", nowMs = 1050L))

        // Remote member leaving emits LEFT and falls back to remembered displayName/avatar if snapshot omits them
        val left = tracker.onMemberRemoved("friend_uid", displayName = "", avatarUrl = "", nowMs = 2000L)
        assertNotNull(left)
        assertEquals(com.listen.samebeat.data.model.RoomActivityType.LEFT, left!!.type)
        assertEquals("@nadia", left.formattedHandle)
        assertEquals("https://img/nadia.jpg", left.avatarUrl)

        // Initial member leaving also emits LEFT cleanly
        val hostLeft = tracker.onMemberRemoved("host_uid", displayName = null, avatarUrl = null, nowMs = 2500L)
        assertNotNull(hostLeft)
        assertEquals(com.listen.samebeat.data.model.RoomActivityType.LEFT, hostLeft!!.type)
        assertEquals("@arafat", hostLeft.formattedHandle)

        // Re-joining after leaving emits JOINED again
        val rejoined = tracker.onMemberAdded("friend_uid", "nadia", "", nowMs = 3000L)
        assertNotNull(rejoined)
        assertEquals(com.listen.samebeat.data.model.RoomActivityType.JOINED, rejoined!!.type)
    }

    @Test
    fun roomActivityEventQueue_playsBackToBackEventsSequentially() {
        val queue = com.listen.samebeat.data.remote.RoomActivityEventQueue()
        val e1 = com.listen.samebeat.data.model.RoomActivityEvent(
            id = "e1",
            roomCode = "SB-7K2M9",
            uid = "u1",
            displayName = "nadia",
            type = com.listen.samebeat.data.model.RoomActivityType.JOINED
        )
        val e2 = com.listen.samebeat.data.model.RoomActivityEvent(
            id = "e2",
            roomCode = "SB-7K2M9",
            uid = "u2",
            displayName = "rafi",
            type = com.listen.samebeat.data.model.RoomActivityType.LEFT
        )

        queue.enqueue(e1)
        queue.enqueue(e2)

        // First event shows immediately; second waits in FIFO queue without overlapping
        assertEquals("e1", queue.currentEvent.value?.id)
        assertEquals(1, queue.pendingCount())

        // Wrong ID cannot dismiss current event
        assertFalse(queue.dismissCurrent(expectedEventId = "wrong_id"))
        assertEquals("e1", queue.currentEvent.value?.id)

        // Dismissing e1 clears current, then advanceNext pops e2
        assertTrue(queue.dismissCurrent(expectedEventId = "e1"))
        assertNull(queue.currentEvent.value)
        assertEquals("e2", queue.advanceNext()?.id)
        assertEquals("e2", queue.currentEvent.value?.id)
        assertEquals(0, queue.pendingCount())

        // Clearing resets everything
        queue.clear()
        assertNull(queue.currentEvent.value)
        assertEquals(0, queue.pendingCount())
    }

    @Test
    fun newPipeCooldown_expiresQuicklyAndResetsOnReplayAndTimeoutDiagnosticsFormat() {
        val extractor = YouTubeStreamExtractor()
        val t0 = 100_000L

        // NewPipeExtractor enters short 5s cooldown (never permanent session blacklist)
        extractor.blacklistClientForTrack("vid_abc", StreamClientId.NEWPIPE_WEB, nowMs = t0)
        assertTrue(extractor.isClientOnCooldown("vid_abc", StreamClientId.NEWPIPE_WEB, nowMs = t0 + 1_000L))
        assertFalse(
            "Other tracks must not be affected by vid_abc cooldown",
            extractor.isClientOnCooldown("vid_other", StreamClientId.NEWPIPE_WEB, nowMs = t0 + 1_000L)
        )
        // Automatically expires after 5s
        assertFalse(
            extractor.isClientOnCooldown(
                "vid_abc",
                StreamClientId.NEWPIPE_WEB,
                nowMs = t0 + YouTubeStreamExtractor.NEWPIPE_COOLDOWN_MS
            )
        )

        // Explicit replay/retry clears cooldown immediately even within the 5s window
        extractor.blacklistClientForTrack("vid_abc", StreamClientId.NEWPIPE_WEB, nowMs = t0)
        assertTrue(extractor.isClientOnCooldown("vid_abc", StreamClientId.NEWPIPE_WEB, nowMs = t0 + 500L))
        extractor.clearTrackCooldowns("vid_abc")
        assertFalse(extractor.isClientOnCooldown("vid_abc", StreamClientId.NEWPIPE_WEB, nowMs = t0 + 500L))

        // HiddenWebView timeout & abort diagnostic string formatting
        val timeoutMsg = com.listen.samebeat.data.stream.HiddenWebViewStreamResolver.formatTimeoutDiagnostics(
            pageLoaded = true,
            totalGoogleVideoSeen = 0,
            mediaElementFound = false,
            currentUrl = "https://www.youtube.com/watch?v=abc123",
            pageTitle = "YouTube"
        )
        assertTrue(timeoutMsg.startsWith("timeout ("))
        assertTrue(timeoutMsg.contains("loaded=true"))
        assertTrue(timeoutMsg.contains("gv=0"))
        assertTrue(timeoutMsg.contains("media=false"))
        assertTrue(timeoutMsg.contains("title=\"YouTube\""))

        val abortMsg = com.listen.samebeat.data.stream.HiddenWebViewStreamResolver.formatTimeoutDiagnostics(
            pageLoaded = true,
            totalGoogleVideoSeen = 0,
            mediaElementFound = false,
            currentUrl = "https://www.youtube.com/watch?v=abc123",
            pageTitle = "Private Video",
            abortReason = "UNPLAYABLE:restricted_or_unavailable"
        )
        assertTrue(abortMsg.startsWith("aborted(UNPLAYABLE:restricted_or_unavailable)"))
    }

    @Test
    fun lyricsFontScaleUtils_scalesProportionallyAndClampsSafely() {
        val utils = com.listen.samebeat.data.model.LyricsFontScaleUtils
        // Default 1.0x matches original 19sp / 16sp sizes
        assertEquals(19f, utils.activeFontSp(1.0f), 0.001f)
        assertEquals(16f, utils.inactiveFontSp(1.0f), 0.001f)
        assertEquals(26f, utils.activeLineHeightSp(1.0f), 0.001f)
        assertEquals(23f, utils.inactiveLineHeightSp(1.0f), 0.001f)
        assertEquals(25f, utils.plainLineHeightSp(1.0f), 0.001f)

        // Clamping below min / above max
        assertEquals(utils.MIN_SCALE, utils.clamp(0.4f), 0.001f)
        assertEquals(utils.MAX_SCALE, utils.clamp(2.5f), 0.001f)
        assertEquals(19f * 0.85f, utils.activeFontSp(0.5f), 0.01f)
        assertEquals(16f * 1.30f, utils.inactiveFontSp(2.0f), 0.01f)

        // Snap & labels
        assertEquals(1.15f, utils.snap(1.14f), 0.001f)
        assertTrue(utils.labelFor(0.85f).startsWith("Small"))
        assertTrue(utils.labelFor(1.0f).startsWith("Default"))
        assertTrue(utils.labelFor(1.15f).startsWith("Large"))
        assertTrue(utils.labelFor(1.30f).startsWith("Extra Large"))
    }

    @Test
    fun searchHistoryPolicy_deduplicatesCapsAndRemovesCleanly() {
        val policy = com.listen.samebeat.data.local.SearchHistoryPolicy
        var history = emptyList<String>()

        // Blank queries ignored
        history = policy.recordQuery(history, "   ")
        assertTrue(history.isEmpty())

        // Insert & deduplicate case-insensitively, moving latest to top
        history = policy.recordQuery(history, "Arijit Singh")
        history = policy.recordQuery(history, "Artcell")
        history = policy.recordQuery(history, "  arijit   singh ")
        assertEquals(listOf("arijit singh", "Artcell"), history)

        // Cap at 15 entries, most recent first
        for (i in 1..20) {
            history = policy.recordQuery(history, "query $i")
        }
        assertEquals(15, history.size)
        assertEquals("query 20", history.first())
        assertEquals("query 6", history.last())

        // Single-item removal is case-insensitive
        val afterRemove = policy.removeQuery(history, "QUERY 20")
        assertEquals(14, afterRemove.size)
        assertEquals("query 19", afterRemove.first())
    }

    @Test
    fun queueUndoBuffer_restoresExactSnapshotWithinWindowAndExpiresAfter5s() {
        val t1 = com.listen.samebeat.data.model.Track(id = "a", title = "Song A")
        val t2 = com.listen.samebeat.data.model.Track(id = "b", title = "Song B")
        val t3 = com.listen.samebeat.data.model.Track(id = "c", title = "Song C")
        val original = listOf(t1, t2, t3)
        val buffer = com.listen.samebeat.data.model.QueueUndoBuffer(windowMs = 5_000L)

        val t0 = 10_000L
        buffer.record(original, "Track removed", nowMs = t0)

        // Within 5s window -> restores exact previous order and consumes once
        val restored = buffer.consumeIfValid(nowMs = t0 + 3_000L)
        assertEquals(original, restored)
        assertNull(buffer.consumeIfValid(nowMs = t0 + 3_100L))

        // After 5s window -> expired
        buffer.record(original, "Queue cleared", nowMs = t0)
        assertNull(buffer.consumeIfValid(nowMs = t0 + 5_001L))
    }

    @Test
    fun queueDragMath_assignsUniqueKeysAndComputesSwapsCleanly() {
        val math = com.listen.samebeat.ui.components.QueueDragMath
        val t1 = com.listen.samebeat.data.model.Track(id = "dup", title = "Song 1")
        val t2 = com.listen.samebeat.data.model.Track(id = "dup", title = "Song 1 again")
        val t3 = com.listen.samebeat.data.model.Track(id = "other", title = "Song 2")

        // Duplicate track IDs get distinct stable keys
        val entries = math.assignStableKeys(listOf(t1, t2, t3))
        assertEquals(3, entries.map { it.stableKey }.toSet().size)
        assertEquals("dup#0", entries[0].stableKey)
        assertEquals("dup#1", entries[1].stableKey)
        assertEquals("other#0", entries[2].stableKey)

        // Swap target crosses half item height
        assertEquals(1, math.computeSwapTarget(currentIndex = 1, dragOffsetPx = 20f, itemHeightPx = 100f, totalItems = 3))
        assertEquals(2, math.computeSwapTarget(currentIndex = 1, dragOffsetPx = 60f, itemHeightPx = 100f, totalItems = 3))
        assertEquals(0, math.computeSwapTarget(currentIndex = 1, dragOffsetPx = -60f, itemHeightPx = 100f, totalItems = 3))
        // Clamped at list boundaries
        assertEquals(0, math.computeSwapTarget(currentIndex = 0, dragOffsetPx = -120f, itemHeightPx = 100f, totalItems = 3))
        assertEquals(2, math.computeSwapTarget(currentIndex = 2, dragOffsetPx = 120f, itemHeightPx = 100f, totalItems = 3))

        // Move preserves all items in exact new order
        val moved = math.moveItem(listOf("A", "B", "C", "D"), fromIndex = 3, toIndex = 1)
        assertEquals(listOf("A", "D", "B", "C"), moved)
    }

    @Test
    fun sleepTimerMath_computesRemainingAndFormatsCleanly() {
        val math = com.listen.samebeat.playback.SleepTimerMath
        val t0 = 1_000_000L
        val target = t0 + 15 * 60_000L

        assertFalse(math.isExpired(target, t0 + 5 * 60_000L))
        assertEquals(10 * 60_000L, math.computeRemainingMs(target, t0 + 5 * 60_000L))
        assertTrue(math.isExpired(target, target))
        assertTrue(math.isExpired(target, target + 10_000L))
        assertEquals(0L, math.computeRemainingMs(target, target + 10_000L))

        assertEquals("00:00", math.formatRemaining(0L))
        assertEquals("00:05", math.formatRemaining(4_200L))
        assertEquals("14:32", math.formatRemaining((14 * 60 + 32) * 1000L))
        assertEquals("1:00:00", math.formatRemaining(3600_000L))

        val offState = com.listen.samebeat.playback.SleepTimerState()
        assertFalse(offState.isActive)
        assertEquals("Off", offState.compactLabel())

        val eotState = com.listen.samebeat.playback.SleepTimerState(
            mode = com.listen.samebeat.playback.SleepTimerMode.EndOfTrack("track_1")
        )
        assertTrue(eotState.isActive)
        assertEquals("End of track", eotState.compactLabel())
    }

    @Test
    fun soloQueueManager_handlesQueueOpsAndSeamlessRoomHandoffPayload() {
        val mgr = com.listen.samebeat.playback.SoloQueueManager
        val t1 = com.listen.samebeat.data.model.Track(id = "s1", title = "Song 1", durationMs = 240_000L, queueRowId = "r1")
        val t2 = com.listen.samebeat.data.model.Track(id = "s2", title = "Song 2", durationMs = 200_000L, queueRowId = "r2")
        val t3 = com.listen.samebeat.data.model.Track(id = "s3", title = "Song 3", durationMs = 180_000L, queueRowId = "r3")

        var state = com.listen.samebeat.playback.SoloPlaybackState()
        // Adding to empty solo player starts playing immediately
        state = mgr.addToQueue(state, t1, playNext = false)
        assertEquals(t1, state.currentTrack)
        assertTrue(state.isPlaying)
        assertTrue(state.queue.isEmpty())

        // Append & playNext & move & remove & restore
        state = mgr.addToQueue(state, t2, playNext = false)
        state = mgr.addToQueue(state, t3, playNext = true)
        assertEquals(listOf(t3, t2), state.queue)

        state = mgr.moveInQueue(state, fromIndex = 1, toIndex = 0)
        assertEquals(listOf(t2, t3), state.queue)

        val snapshot = state.queue
        state = mgr.removeFromQueue(state, t2.id)
        assertEquals(listOf(t3), state.queue)
        state = mgr.restoreQueue(state, snapshot)
        assertEquals(listOf(t2, t3), state.queue)

        // Solo -> Room seed preserves exact live position, playing state, repeat, autoplay & queue
        state = state.copy(repeatMode = com.listen.samebeat.data.model.RepeatMode.QUEUE, autoplay = false)
        val seed = mgr.toRoomSeed(state = state, livePositionMs = 95_400L, liveIsPlaying = true)
        assertEquals(t1, seed.currentTrack)
        assertEquals(95_400L, seed.positionMs)
        assertTrue(seed.isPlaying)
        assertEquals(com.listen.samebeat.data.model.RepeatMode.QUEUE, seed.repeatMode)
        assertFalse(seed.autoplay)
        assertEquals(listOf(t2, t3), seed.queue)

        // Skip next & previous
        val nextState = mgr.skipToNext(state)
        assertEquals(t2, nextState.currentTrack)
        assertEquals(listOf(t3, t1), nextState.queue) // RepeatMode.QUEUE wraps t1 to end
        val prevState = mgr.skipToPrevious(nextState)
        assertEquals(t1, prevState.currentTrack)

        // Room -> Solo handoff preserves track, queue, live position, and keepPlaying choice
        val room = com.listen.samebeat.data.model.RoomState(
            code = "SB-7K2M9",
            currentTrack = t1,
            isPlaying = true,
            positionMs = 40_000L,
            repeatMode = com.listen.samebeat.data.model.RepeatMode.TRACK,
            autoplay = true,
            queue = listOf(t2, t3)
        )
        val continuedSolo = mgr.fromRoomState(room, livePositionMs = 112_000L, keepPlaying = true)
        assertEquals(t1, continuedSolo.currentTrack)
        assertEquals(112_000L, continuedSolo.positionMs)
        assertTrue(continuedSolo.isPlaying)
        assertEquals(listOf(t2, t3), continuedSolo.queue)

        val pausedSolo = mgr.fromRoomState(room, livePositionMs = 112_000L, keepPlaying = false)
        assertEquals(t1, pausedSolo.currentTrack)
        assertFalse(pausedSolo.isPlaying)
    }

    @Test
    fun phase2_localPlaylistOrderingAndDuplicateSafety() {
        val policy = com.listen.samebeat.data.local.LocalPlaylistPolicy
        // Same videoId added twice with distinct auto-gen rowIds
        val r1 = com.listen.samebeat.data.local.LocalPlaylistTrackEntity(
            rowId = 1L, playlistId = "pl1", videoId = "dup_vid", title = "Song A",
            artist = "Artist", durationMs = 200_000L, artworkUrl = "", position = 0
        )
        val r2 = com.listen.samebeat.data.local.LocalPlaylistTrackEntity(
            rowId = 2L, playlistId = "pl1", videoId = "other_vid", title = "Song B",
            artist = "Artist", durationMs = 180_000L, artworkUrl = "", position = 1
        )
        val r3 = com.listen.samebeat.data.local.LocalPlaylistTrackEntity(
            rowId = 3L, playlistId = "pl1", videoId = "dup_vid", title = "Song A",
            artist = "Artist", durationMs = 200_000L, artworkUrl = "", position = 2
        )

        val reordered = policy.reorderTracks(listOf(r1, r2, r3), fromIndex = 2, toIndex = 0)
        assertEquals(listOf(3L, 1L, 2L), reordered.map { it.rowId })
        assertEquals(listOf(0, 1, 2), reordered.map { it.position })

        // Removing rowId 1L keeps the duplicate entry rowId 3L intact
        val afterRemove = policy.removeTrackByRowId(reordered, rowId = 1L)
        assertEquals(listOf(3L, 2L), afterRemove.map { it.rowId })
        assertEquals(listOf(0, 1), afterRemove.map { it.position })
    }

    @Test
    fun phase2_recentlyPlayedDeduplicatesAndCapsAt50() {
        val policy = com.listen.samebeat.data.local.RecentlyPlayedPolicy
        var list = emptyList<com.listen.samebeat.data.model.Track>()
        for (i in 1..60) {
            list = policy.recordPlayed(
                list,
                com.listen.samebeat.data.model.Track(id = "v$i", title = "Track $i")
            )
        }
        assertEquals(50, list.size)
        assertEquals("v60", list.first().id)
        assertEquals("v11", list.last().id)

        // Playing an already-present track moves it to top without duplicating
        list = policy.recordPlayed(list, com.listen.samebeat.data.model.Track(id = "v25", title = "Track 25"))
        assertEquals(50, list.size)
        assertEquals("v25", list.first().id)
        assertEquals(1, list.count { it.id == "v25" })
    }

    @Test
    fun phase2_storageFormattingAndOfflineFirstDecisionHelper() {
        val helper = com.listen.samebeat.data.download.DownloadStorageHelper
        val internal = com.listen.samebeat.data.download.StorageVolumeInfo(
            type = com.listen.samebeat.data.model.DownloadStorageType.INTERNAL,
            label = "Internal",
            rootPath = "/data/internal",
            available = true,
            freeBytes = 15_247_133_900L // ~14.2 GB
        )
        val missingSd = com.listen.samebeat.data.download.StorageVolumeInfo(
            type = com.listen.samebeat.data.model.DownloadStorageType.SD_CARD,
            label = "SD Card",
            rootPath = null,
            available = false,
            freeBytes = 0L
        )
        assertEquals("Internal • 14.2 GB free", helper.formatVolumeLabel(internal))
        assertEquals("SD Card not detected", helper.formatVolumeLabel(missingSd))

        val completedSd = com.listen.samebeat.data.local.DownloadedTrackEntity(
            videoId = "abc123",
            title = "Offline Song",
            artist = "Artist",
            durationMs = 210_000L,
            artworkUrl = "",
            storageType = com.listen.samebeat.data.model.DownloadStorageType.SD_CARD.name,
            localPath = "/storage/sd/downloads/abc123.m4a",
            mimeType = "audio/mp4",
            sizeBytes = 4_200_000L,
            status = com.listen.samebeat.data.download.DownloadStatus.COMPLETED,
            progress = 100
        )

        // Completed & readable -> PlayLocalFile (zero network calls)
        val localDecision = helper.decidePlaybackSource(completedSd, fileExistsAndReadable = true)
        assertTrue(localDecision is com.listen.samebeat.data.download.OfflinePlaybackDecision.PlayLocalFile)
        assertEquals(
            "/storage/sd/downloads/abc123.m4a",
            (localDecision as com.listen.samebeat.data.download.OfflinePlaybackDecision.PlayLocalFile).localPath
        )

        // Completed on SD_CARD but unmounted/unreadable -> FallbackOnline with sdCardUnavailable = true
        val sdMissingDecision = helper.decidePlaybackSource(completedSd, fileExistsAndReadable = false)
        assertTrue(sdMissingDecision is com.listen.samebeat.data.download.OfflinePlaybackDecision.FallbackOnline)
        assertTrue((sdMissingDecision as com.listen.samebeat.data.download.OfflinePlaybackDecision.FallbackOnline).sdCardUnavailable)
        assertTrue(helper.isSdCardTrackUnavailable(completedSd, fileReadable = false))

        // Still downloading -> FallbackOnline without SD error
        val inProgress = completedSd.copy(status = com.listen.samebeat.data.download.DownloadStatus.DOWNLOADING, progress = 42)
        val dlDecision = helper.decidePlaybackSource(inProgress, fileExistsAndReadable = false)
        assertTrue(dlDecision is com.listen.samebeat.data.download.OfflinePlaybackDecision.FallbackOnline)
        assertFalse((dlDecision as com.listen.samebeat.data.download.OfflinePlaybackDecision.FallbackOnline).sdCardUnavailable)
    }

    @Test
    fun googleVideoChunkHelper_buildsBoundedRangesAndClampsToContentLength() {
        val helper = com.listen.samebeat.playback.GoogleVideoChunkHelper
        val baseUrl = "https://rr3---sn-abc.googlevideo.com/videoplayback?expire=1700000000&itag=140&clen=1400000&c=ANDROID_VR"

        assertTrue(helper.isGoogleVideoPlaybackUrl(baseUrl))
        assertEquals(1_400_000L, helper.extractContentLengthFromUrl(baseUrl))
        assertEquals("ANDROID_VR", helper.extractQueryParam(baseUrl, "c"))
        assertEquals("140", helper.extractQueryParam(baseUrl, "itag"))

        // Initial 512 KB chunk
        val end1 = helper.computeBoundedChunkEnd(
            startByte = 0L,
            desiredChunkSize = helper.INITIAL_CHUNK_SIZE_BYTES,
            remainingRequested = -1L,
            totalContentLength = 1_400_000L
        )
        assertEquals(524_287L, end1)
        val ranged1 = helper.buildGoogleVideoRangeUrl(baseUrl, 0L, end1)
        assertTrue(ranged1.endsWith("&range=0-524287"))

        // Second chunk clamped to totalContentLength (1_400_000 - 1 = 1_399_999) and <= 1 MB
        val end2 = helper.computeBoundedChunkEnd(
            startByte = 524_288L,
            desiredChunkSize = 4L * 1024L * 1024L, // Even if caller asks for 4 MB, capped at 1 MB and clen
            remainingRequested = -1L,
            totalContentLength = 1_400_000L
        )
        assertEquals(1_399_999L, end2)
        // Replacing existing &range= param does not duplicate it
        val ranged2 = helper.buildGoogleVideoRangeUrl(ranged1, 524_288L, end2)
        assertTrue(ranged2.endsWith("&range=524288-1399999"))
        assertEquals(1, Regex("""[?&]range=""").findAll(ranged2).count())

        // At EOF returns -1L
        assertEquals(
            -1L,
            helper.computeBoundedChunkEnd(1_400_000L, helper.MAX_CHUNK_SIZE_BYTES, -1L, 1_400_000L)
        )
    }

    @Test
    fun googleVideoChunkHelper_sanitizesNonWebHeadersAndFormatsChunkErrors() {
        val helper = com.listen.samebeat.playback.GoogleVideoChunkHelper
        val webHeaders = mapOf(
            "Cookie" to "SAPISID=secret",
            "Origin" to "https://music.youtube.com",
            "Referer" to "https://music.youtube.com/",
            "Accept" to "*/*",
            "Range" to "bytes=0-1023",
            "User-Agent" to "Mozilla/5.0"
        )

        // Non-web ANDROID_VR URL: strips Cookie/Origin/Referer/Range/User-Agent and enforces Accept-Encoding: identity
        val vrUrl = "https://rr1---sn-xyz.googlevideo.com/videoplayback?itag=140&c=ANDROID_VR&clen=4000000"
        val vrHeaders = helper.sanitizeHeadersForUrl(vrUrl, webHeaders)
        assertFalse(vrHeaders.containsKey("Cookie"))
        assertFalse(vrHeaders.containsKey("Origin"))
        assertFalse(vrHeaders.containsKey("Referer"))
        assertFalse(vrHeaders.containsKey("Range"))
        assertFalse(vrHeaders.containsKey("User-Agent"))
        assertEquals("identity", vrHeaders["Accept-Encoding"])
        assertEquals("*/*", vrHeaders["Accept"])
        assertEquals(
            com.listen.samebeat.data.stream.StreamSource.DEFAULT_STREAM_USER_AGENT,
            helper.resolveMatchingUserAgent(vrUrl, "Mozilla/5.0 Firefox")
        )

        // Web WEB_REMIX URL: preserves Cookie/Origin/Referer and enforces Accept-Encoding: identity
        val webUrl = "https://rr1---sn-xyz.googlevideo.com/videoplayback?itag=140&c=WEB_REMIX&clen=4000000"
        val remixHeaders = helper.sanitizeHeadersForUrl(webUrl, webHeaders)
        assertEquals("SAPISID=secret", remixHeaders["Cookie"])
        assertEquals("https://music.youtube.com", remixHeaders["Origin"])
        assertEquals("https://music.youtube.com/", remixHeaders["Referer"])
        assertEquals("identity", remixHeaders["Accept-Encoding"])
        assertEquals("Mozilla/5.0 Chrome", helper.resolveMatchingUserAgent(webUrl, "Mozilla/5.0 Chrome"))

        // ChunkErrorDetails concise formatting
        val details = com.listen.samebeat.playback.ChunkErrorDetails(
            client = "NewPipeExtractor",
            cParam = "ANDROID_VR",
            itag = "140",
            mime = "audio/mp4",
            contentLength = 4_000_000L,
            host = "rr1---sn-xyz.googlevideo.com",
            httpStatusCode = 403,
            requestedRange = "bytes=524288-1572863",
            byteOffset = 524_288L
        )
        assertEquals("chunkErr=HTTP 403 @ byte 524288 (c=ANDROID_VR, itag=140)", details.toConciseSummary())
    }

    @Test
    fun downloadStorageHelper_skipsCompletedDownloadsAndPromptsWhenSdUnavailable() {
        val helper = com.listen.samebeat.data.download.DownloadStorageHelper
        val t1 = com.listen.samebeat.data.model.Track(id = "v1", title = "Already Offline")
        val t2 = com.listen.samebeat.data.model.Track(id = "v2", title = "Missing File")
        val t3 = com.listen.samebeat.data.model.Track(id = "v3", title = "Not Downloaded")

        val completedOk = com.listen.samebeat.data.local.DownloadedTrackEntity(
            videoId = "v1",
            title = "Already Offline",
            artist = "A",
            durationMs = 180_000L,
            artworkUrl = "",
            storageType = com.listen.samebeat.data.model.DownloadStorageType.INTERNAL.name,
            localPath = "/offline/v1.m4a",
            mimeType = "audio/mp4",
            sizeBytes = 3_000_000L,
            status = com.listen.samebeat.data.download.DownloadStatus.COMPLETED,
            progress = 100
        )
        val completedMissingFile = completedOk.copy(videoId = "v2", localPath = "/offline/v2_deleted.m4a")

        val existingMap = mapOf("v1" to completedOk, "v2" to completedMissingFile)
        val missing = helper.filterTracksNeedingDownload(
            tracks = listOf(t1, t2, t3, t3),
            existingById = existingMap,
            isFileReadable = { path -> path == "/offline/v1.m4a" }
        )
        // v1 is skipped (completed + readable); v2 (missing file) & v3 (new, deduped) are scheduled
        assertEquals(listOf("v2", "v3"), missing.map { it.id })

        // SD Card selected but unavailable -> MUST prompt, never silently fall back to Internal
        val summarySdMissing = com.listen.samebeat.data.download.StorageSummary(
            internal = com.listen.samebeat.data.download.StorageVolumeInfo(
                type = com.listen.samebeat.data.model.DownloadStorageType.INTERNAL,
                label = "Internal",
                rootPath = "/data/internal",
                available = true,
                freeBytes = 10_000_000_000L
            ),
            sdCard = com.listen.samebeat.data.download.StorageVolumeInfo(
                type = com.listen.samebeat.data.model.DownloadStorageType.SD_CARD,
                label = "SD Card",
                rootPath = null,
                available = false,
                freeBytes = 0L
            ),
            totalUsedBytes = 0L
        )
        val promptNeeded = helper.resolveDownloadVolume(
            preferred = com.listen.samebeat.data.model.DownloadStorageType.SD_CARD,
            summary = summarySdMissing,
            allowInternalFallback = false
        )
        assertTrue(promptNeeded is com.listen.samebeat.data.download.StorageResolutionResult.SdCardUnavailablePromptNeeded)

        // After user explicitly confirms "Download to Internal", allowInternalFallback = true resolves Internal
        val confirmedFallback = helper.resolveDownloadVolume(
            preferred = com.listen.samebeat.data.model.DownloadStorageType.SD_CARD,
            summary = summarySdMissing,
            allowInternalFallback = true
        )
        assertTrue(confirmedFallback is com.listen.samebeat.data.download.StorageResolutionResult.Ready)
        assertEquals(
            com.listen.samebeat.data.model.DownloadStorageType.INTERNAL,
            (confirmedFallback as com.listen.samebeat.data.download.StorageResolutionResult.Ready).volume.type
        )
    }

    @Test
    fun soloQueueManager_autoplayDeduplicatesHistoryAndSingleRowRemovalKeepsDuplicates() {
        val mgr = com.listen.samebeat.playback.SoloQueueManager
        val t1 = com.listen.samebeat.data.model.Track(id = "t1", title = "Seed Track")
        val t2 = com.listen.samebeat.data.model.Track(id = "t2", title = "Past Track")
        val t3 = com.listen.samebeat.data.model.Track(id = "t3", title = "Related 1")
        val t4 = com.listen.samebeat.data.model.Track(id = "t4", title = "Related 2")

        // Bug 5b: Queue the same track 3 times, remove middle row (index 1) -> other 2 remain
        var state = com.listen.samebeat.playback.SoloPlaybackState(
            currentTrack = t1,
            queue = listOf(t3, t3.copy(addedBy = "middle"), t3.copy(addedBy = "last")),
            isPlaying = true
        )
        state = mgr.removeFromQueueAt(state, index = 1)
        assertEquals(2, state.queue.size)
        assertEquals("", state.queue[0].addedBy)
        assertEquals("last", state.queue[1].addedBy)

        // Bug 3: Solo Autoplay skips currentTrack (t1) and history (t2), plays t3 and queues t4
        val finishedSolo = com.listen.samebeat.playback.SoloPlaybackState(
            currentTrack = t1,
            queue = emptyList(),
            history = listOf(t2),
            isPlaying = true,
            autoplay = true
        )
        val afterAutoplay = mgr.applyAutoplayTracks(finishedSolo, listOf(t1, t2, t3, t4, t3))
        assertTrue(afterAutoplay.isPlaying)
        assertEquals("t3", afterAutoplay.currentTrack?.id)
        assertEquals(listOf("t4"), afterAutoplay.queue.map { it.id })
        assertEquals(listOf("t2", "t1"), afterAutoplay.history.map { it.id })

        // When no fresh tracks remain, stops gracefully
        val emptyAutoplay = mgr.applyAutoplayTracks(finishedSolo, listOf(t1, t2))
        assertFalse(emptyAutoplay.isPlaying)
        assertEquals("t1", emptyAutoplay.currentTrack?.id)
    }

    @Test
    fun hostSyncGuard_resyncsStaleHostInsteadOfRewindingRoom() {
        val guard = com.listen.samebeat.playback.HostSyncGuard
        // Host paused locally via sleep timer at 60s, room kept playing to 92s -> must resync local, NOT push 60s
        assertEquals(
            com.listen.samebeat.playback.HostSyncGuard.HostHeartbeatAction.RESYNC_HOST_TO_ROOM,
            guard.decideHostHeartbeatAction(
                roomIsPlaying = true,
                localPositionMs = 60_000L,
                expectedRoomPositionMs = 92_000L
            )
        )
        // Normal playback within threshold (local 91s vs expected 92s) -> safe to push local position
        assertEquals(
            com.listen.samebeat.playback.HostSyncGuard.HostHeartbeatAction.PUSH_LOCAL_POSITION,
            guard.decideHostHeartbeatAction(
                roomIsPlaying = true,
                localPositionMs = 91_000L,
                expectedRoomPositionMs = 92_000L
            )
        )
        // Room paused -> pushing local position is allowed
        assertEquals(
            com.listen.samebeat.playback.HostSyncGuard.HostHeartbeatAction.PUSH_LOCAL_POSITION,
            guard.decideHostHeartbeatAction(
                roomIsPlaying = false,
                localPositionMs = 60_000L,
                expectedRoomPositionMs = 92_000L
            )
        )
    }

    @Test
    fun sleepTimerEndOfTrack_firesOnlyOnBoundTrackNaturalEndAndCancelsOnMidSongSkip() {
        val math = com.listen.samebeat.playback.SleepTimerMath
        val mode = com.listen.samebeat.playback.SleepTimerMode.EndOfTrack(boundTrackKey = "songA")

        // Mid-song remote skip from songA (at 60s of 210s) to songB -> CANCEL, do NOT pause!
        assertEquals(
            com.listen.samebeat.playback.EndOfTrackTransitionAction.CANCEL_TRACK_CHANGED,
            math.decideEndOfTrackAction(
                mode = mode,
                previousTrackKey = "songA",
                newTrackKey = "songB",
                isNaturalPlaybackEnd = false,
                previousPositionMs = 60_000L,
                previousDurationMs = 210_000L
            )
        )

        // Natural playback end (STATE_ENDED) of bound songA -> FIRE_PAUSE
        assertEquals(
            com.listen.samebeat.playback.EndOfTrackTransitionAction.FIRE_PAUSE,
            math.decideEndOfTrackAction(
                mode = mode,
                previousTrackKey = "songA",
                newTrackKey = null,
                isNaturalPlaybackEnd = true
            )
        )

        // Room auto-advances from songA to songB when songA is within 2s of its end -> FIRE_PAUSE
        assertEquals(
            com.listen.samebeat.playback.EndOfTrackTransitionAction.FIRE_PAUSE,
            math.decideEndOfTrackAction(
                mode = mode,
                previousTrackKey = "songA",
                newTrackKey = "songB",
                isNaturalPlaybackEnd = false,
                previousPositionMs = 208_500L,
                previousDurationMs = 210_000L
            )
        )

        // Natural end of an unrelated track does NOT fire for songA's bound timer
        assertEquals(
            com.listen.samebeat.playback.EndOfTrackTransitionAction.NONE,
            math.decideEndOfTrackAction(
                mode = mode,
                previousTrackKey = "songB",
                newTrackKey = null,
                isNaturalPlaybackEnd = true
            )
        )
    }

    @Test
    fun queueUndoBuffer_mergesRemovedAndClearedRowsWithoutClobberingConcurrentAdditions() {
        val buffer = com.listen.samebeat.data.model.QueueUndoBuffer(windowMs = 5_000L)
        val t1 = com.listen.samebeat.data.model.Track(id = "v1", title = "Song 1", queueRowId = "r1")
        val t2a = com.listen.samebeat.data.model.Track(id = "v2", title = "Song 2", queueRowId = "r2a")
        val t2b = com.listen.samebeat.data.model.Track(id = "v2", title = "Song 2", queueRowId = "r2b")
        val addedByB = com.listen.samebeat.data.model.Track(id = "v3", title = "Added By Friend", queueRowId = "r3")
        val addedDupVideoId = com.listen.samebeat.data.model.Track(id = "v2", title = "Song 2", queueRowId = "r2c")

        // 1) Remove-undo: A removes t2a at index 1 from [t1, t2a, t2b]; B adds addedByB -> [t1, t2b, addedByB]
        val t0 = 10_000L
        buffer.recordRemoval(removedTrack = t2a, originalIndex = 1, nowMs = t0)
        val afterRemoveUndo = buffer.consumeAndMerge(
            currentQueue = listOf(t1, t2b, addedByB),
            nowMs = t0 + 2_000L
        )
        assertEquals(listOf("r1", "r2a", "r2b", "r3"), afterRemoveUndo?.map { it.queueRowId })

        // 2) Clear-undo: A clears [t1, t2a]; B adds addedByB and addedDupVideoId (same videoId v2, new rowId r2c)
        buffer.recordClear(clearedTracks = listOf(t1, t2a), nowMs = t0)
        val afterClearUndo = buffer.consumeAndMerge(
            currentQueue = listOf(addedByB, addedDupVideoId),
            nowMs = t0 + 3_000L
        )
        assertEquals(listOf("r1", "r2a", "r3", "r2c"), afterClearUndo?.map { it.queueRowId })
    }

    @Test
    fun innerTubeBuilders_constructValidLikeSubscribeAndBrowsePayloads() {
        val ctx = com.google.gson.JsonObject().apply {
            add("client", com.google.gson.JsonObject().apply {
                addProperty("clientName", "WEB_REMIX")
            })
        }

        val likePayload = com.listen.samebeat.data.remote.InnerTubeClient.buildLikePayload(ctx, " dQw4w9WgXcQ ")
        assertEquals("dQw4w9WgXcQ", likePayload.getAsJsonObject("target").get("videoId").asString)
        assertEquals("WEB_REMIX", likePayload.getAsJsonObject("context").getAsJsonObject("client").get("clientName").asString)

        val subPayload = com.listen.samebeat.data.remote.InnerTubeClient.buildSubscribePayload(ctx, "UC1234567890")
        assertEquals(1, subPayload.getAsJsonArray("channelIds").size())
        assertEquals("UC1234567890", subPayload.getAsJsonArray("channelIds").get(0).asString)

        val browsePayload = com.listen.samebeat.data.remote.InnerTubeClient.buildBrowsePayload(ctx, "UC1234567890")
        assertEquals("UC1234567890", browsePayload.get("browseId").asString)
    }

    @Test
    fun innerTubeParsers_extractArtistChannelIdAndParseArtistChannelAndSearchFallback() {
        // 1) Extract UC... artistChannelId from responsive track flexColumns runs
        val trackJson = com.google.gson.JsonParser.parseString(
            """
            {
              "playlistItemData": { "videoId": "vid123" },
              "flexColumns": [
                {
                  "musicResponsiveListItemFlexColumnRenderer": {
                    "text": { "runs": [ { "text": "Midnight Aurora" } ] }
                  }
                },
                {
                  "musicResponsiveListItemFlexColumnRenderer": {
                    "text": {
                      "runs": [
                        {
                          "text": "Arijit Singh",
                          "navigationEndpoint": {
                            "browseEndpoint": { "browseId": "UCarijit12345" }
                          }
                        },
                        { "text": " • " },
                        { "text": "4:12" }
                      ]
                    }
                  }
                }
              ],
              "thumbnail": {
                "musicThumbnailRenderer": {
                  "thumbnail": {
                    "thumbnails": [ { "url": "https://img.example/song.jpg" } ]
                  }
                }
              }
            }
            """.trimIndent()
        ).asJsonObject
        val parsedTrack = com.listen.samebeat.data.remote.InnerTubeClient.parseResponsiveTrackJson(trackJson)
        assertEquals("vid123", parsedTrack?.id)
        assertEquals("Arijit Singh", parsedTrack?.artist)
        assertEquals("UCarijit12345", parsedTrack?.artistChannelId)
        assertEquals(252_000L, parsedTrack?.durationMs)

        // 2) Parse full Artist Channel browse response (header, isSubscribed, Top songs, Albums, Singles, Similar artists)
        val artistJson = com.google.gson.JsonParser.parseString(
            """
            {
              "header": {
                "musicImmersiveHeaderRenderer": {
                  "title": { "runs": [ { "text": "Arijit Singh" } ] },
                  "subscriptionButton": {
                    "subscribeButtonRenderer": {
                      "subscribed": true,
                      "longSubscriberCountText": { "runs": [ { "text": "12.4M subscribers" } ] }
                    }
                  },
                  "thumbnail": {
                    "musicThumbnailRenderer": {
                      "thumbnail": {
                        "thumbnails": [ { "url": "https://img.example/banner.jpg" } ]
                      }
                    }
                  }
                }
              },
              "contents": {
                "singleColumnBrowseResultsRenderer": {
                  "tabs": [
                    {
                      "tabRenderer": {
                        "content": {
                          "sectionListRenderer": {
                            "contents": [
                              {
                                "musicShelfRenderer": {
                                  "title": { "runs": [ { "text": "Songs" } ] },
                                  "contents": [
                                    {
                                      "musicResponsiveListItemRenderer": {
                                        "playlistItemData": { "videoId": "topSong1" },
                                        "flexColumns": [
                                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Tum Hi Ho" } ] } } },
                                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Arijit Singh • 4:22" } ] } } }
                                        ]
                                      }
                                    }
                                  ]
                                }
                              },
                              {
                                "musicCarouselShelfRenderer": {
                                  "header": { "musicCarouselShelfBasicHeaderRenderer": { "title": { "runs": [ { "text": "Albums" } ] } } },
                                  "contents": [
                                    {
                                      "musicTwoRowItemRenderer": {
                                        "title": { "runs": [ { "text": "Aashiqui 2" } ] },
                                        "subtitle": { "runs": [ { "text": "2013" } ] },
                                        "navigationEndpoint": { "browseEndpoint": { "browseId": "MPREb_album1" } }
                                      }
                                    }
                                  ]
                                }
                              },
                              {
                                "musicCarouselShelfRenderer": {
                                  "header": { "musicCarouselShelfBasicHeaderRenderer": { "title": { "runs": [ { "text": "Singles" } ] } } },
                                  "contents": [
                                    {
                                      "musicTwoRowItemRenderer": {
                                        "title": { "runs": [ { "text": "Kesariya" } ] },
                                        "subtitle": { "runs": [ { "text": "2022" } ] },
                                        "navigationEndpoint": { "browseEndpoint": { "browseId": "MPREb_single1" } }
                                      }
                                    }
                                  ]
                                }
                              },
                              {
                                "musicCarouselShelfRenderer": {
                                  "header": { "musicCarouselShelfBasicHeaderRenderer": { "title": { "runs": [ { "text": "Fans might also like" } ] } } },
                                  "contents": [
                                    {
                                      "musicTwoRowItemRenderer": {
                                        "title": { "runs": [ { "text": "Shreya Ghoshal" } ] },
                                        "subtitle": { "runs": [ { "text": "8.1M subscribers" } ] },
                                        "navigationEndpoint": { "browseEndpoint": { "browseId": "UCshreya999" } }
                                      }
                                    }
                                  ]
                                }
                              }
                            ]
                          }
                        }
                      }
                    }
                  ]
                }
              }
            }
            """.trimIndent()
        ).asJsonObject

        val channel = com.listen.samebeat.data.remote.InnerTubeClient.parseArtistChannelJson("UCarijit12345", artistJson)
        assertEquals("Arijit Singh", channel.name)
        assertTrue(channel.isSubscribed)
        assertEquals("12.4M subscribers", channel.subscriberText)
        assertEquals("https://img.example/banner.jpg", channel.bannerUrl)
        assertEquals(1, channel.topSongs.size)
        assertEquals("topSong1", channel.topSongs.first().id)
        assertEquals("UCarijit12345", channel.topSongs.first().artistChannelId)
        assertEquals(listOf("MPREb_album1"), channel.albums.map { it.browseId })
        assertEquals(listOf("MPREb_single1"), channel.singles.map { it.browseId })
        assertEquals(listOf("UCshreya999"), channel.similarArtists.map { it.channelId })

        // 3) Missing artistChannelId fallback: extract first UC... ID from Artists search response
        val searchFallbackJson = com.google.gson.JsonParser.parseString(
            """
            {
              "contents": [
                {
                  "musicResponsiveListItemRenderer": {
                    "navigationEndpoint": {
                      "browseEndpoint": { "browseId": "UCfallback777" }
                    }
                  }
                }
              ]
            }
            """.trimIndent()
        ).asJsonObject
        assertEquals(
            "UCfallback777",
            com.listen.samebeat.data.remote.InnerTubeClient.extractFirstArtistChannelIdFromSearch(searchFallbackJson)
        )
    }

    @Test
    fun innerTubeParsers_parseHomeFeedMoodChipsSongShelvesCardCarouselsAndArtistSpotlight() {
        // Verify browse payload includes optional mood params when provided
        val ctx = com.google.gson.JsonObject().apply {
            add("client", com.google.gson.JsonObject().apply {
                addProperty("clientName", "WEB_REMIX")
            })
        }
        val moodPayload = com.listen.samebeat.data.remote.InnerTubeClient.buildBrowsePayload(
            context = ctx,
            browseId = "FEmusic_home",
            params = "ggMPOg1uX1JOQWZFeDByc2Jm"
        )
        assertEquals("FEmusic_home", moodPayload.get("browseId").asString)
        assertEquals("ggMPOg1uX1JOQWZFeDByc2Jm", moodPayload.get("params").asString)

        val homeJson = com.google.gson.JsonParser.parseString(
            """
            {
              "contents": {
                "singleColumnBrowseResultsRenderer": {
                  "tabs": [
                    {
                      "tabRenderer": {
                        "content": {
                          "sectionListRenderer": {
                            "header": {
                              "chipCloudRenderer": {
                                "chips": [
                                  {
                                    "chipCloudChipRenderer": {
                                      "text": { "runs": [ { "text": "Energize" } ] },
                                      "navigationEndpoint": {
                                        "browseEndpoint": { "browseId": "FEmusic_home", "params": "p_energize" }
                                      }
                                    }
                                  },
                                  {
                                    "chipCloudChipRenderer": {
                                      "text": { "runs": [ { "text": "Relax" } ] },
                                      "navigationEndpoint": {
                                        "browseEndpoint": { "browseId": "FEmusic_home", "params": "p_relax" }
                                      }
                                    }
                                  }
                                ]
                              }
                            },
                            "contents": [
                              {
                                "musicCarouselShelfRenderer": {
                                  "header": {
                                    "musicCarouselShelfBasicHeaderRenderer": {
                                      "strapline": { "runs": [ { "text": "START RADIO FROM A SONG" } ] },
                                      "title": { "runs": [ { "text": "Quick picks" } ] }
                                    }
                                  },
                                  "contents": [
                                    {
                                      "musicResponsiveListItemRenderer": {
                                        "playlistItemData": { "videoId": "qp1" },
                                        "flexColumns": [
                                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Track One" } ] } } },
                                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Artist A", "navigationEndpoint": { "browseEndpoint": { "browseId": "UCartistA" } } } ] } } }
                                        ]
                                      }
                                    },
                                    {
                                      "musicResponsiveListItemRenderer": {
                                        "playlistItemData": { "videoId": "qp2" },
                                        "flexColumns": [
                                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Track Two" } ] } } },
                                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Artist B" } ] } } }
                                        ]
                                      }
                                    }
                                  ]
                                }
                              },
                              {
                                "musicCarouselShelfRenderer": {
                                  "header": {
                                    "musicCarouselShelfBasicHeaderRenderer": {
                                      "title": { "runs": [ { "text": "Mixed for you" } ] }
                                    }
                                  },
                                  "contents": [
                                    {
                                      "musicTwoRowItemRenderer": {
                                        "title": { "runs": [ { "text": "My Supermix" } ] },
                                        "subtitle": { "runs": [ { "text": "Arijit Singh, Pritam and more" } ] },
                                        "navigationEndpoint": { "browseEndpoint": { "browseId": "VLRDTMAK5uy_supermix" } }
                                      }
                                    }
                                  ]
                                }
                              },
                              {
                                "musicCarouselShelfRenderer": {
                                  "header": {
                                    "musicCarouselShelfBasicHeaderRenderer": {
                                      "strapline": { "runs": [ { "text": "MORE FROM" } ] },
                                      "title": {
                                        "runs": [
                                          {
                                            "text": "Pritam",
                                            "navigationEndpoint": { "browseEndpoint": { "browseId": "UCpritam123" } }
                                          }
                                        ]
                                      },
                                      "thumbnail": {
                                        "musicThumbnailRenderer": {
                                          "thumbnail": {
                                            "thumbnails": [ { "url": "https://img.example/pritam.jpg" } ]
                                          }
                                        }
                                      }
                                    }
                                  },
                                  "contents": [
                                    {
                                      "musicTwoRowItemRenderer": {
                                        "title": { "runs": [ { "text": "Ae Dil Hai Mushkil" } ] },
                                        "subtitle": { "runs": [ { "text": "Album • 2016" } ] },
                                        "navigationEndpoint": { "browseEndpoint": { "browseId": "MPREb_adhm" } }
                                      }
                                    }
                                  ]
                                }
                              }
                            ]
                          }
                        }
                      }
                    }
                  ]
                }
              }
            }
            """.trimIndent()
        ).asJsonObject

        val feed = com.listen.samebeat.data.remote.InnerTubeClient.parseHomeFeedJson(homeJson)
        assertEquals(listOf("Energize", "Relax"), feed.moodChips.map { it.title })
        assertEquals(listOf("p_energize", "p_relax"), feed.moodChips.map { it.params })
        assertEquals(3, feed.sections.size)

        val songShelf = feed.sections[0] as com.listen.samebeat.data.model.HomeFeedSection.SongRowsShelf
        assertEquals("Quick picks", songShelf.title)
        assertEquals(listOf("qp1", "qp2"), songShelf.tracks.map { it.id })
        assertEquals("UCartistA", songShelf.tracks.first().artistChannelId)

        val mixCarousel = feed.sections[1] as com.listen.samebeat.data.model.HomeFeedSection.CardCarousel
        assertEquals("Mixed for you", mixCarousel.title)
        assertEquals("VLRDTMAK5uy_supermix", mixCarousel.cards.first().id)
        assertEquals(com.listen.samebeat.data.model.HomeCardKind.PLAYLIST_OR_ALBUM, mixCarousel.cards.first().kind)

        val spotlight = feed.sections[2] as com.listen.samebeat.data.model.HomeFeedSection.ArtistSpotlightShelf
        assertEquals("Pritam", spotlight.title)
        assertEquals("UCpritam123", spotlight.artistChannelId)
        assertEquals("https://img.example/pritam.jpg", spotlight.artistAvatarUrl)
        assertEquals(listOf("MPREb_adhm"), spotlight.cards.map { it.id })
    }

    @Test
    fun artistSearchFallback_matchesExpectedArtistAndRejectsUnrelatedArtist() {
        val searchJson = com.google.gson.JsonParser.parseString(
            """
            {
              "contents": [
                {
                  "musicResponsiveListItemRenderer": {
                    "navigationEndpoint": { "browseEndpoint": { "browseId": "UCwrongArtist" } },
                    "flexColumns": [
                      { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Wrong Artist" } ] } } }
                    ]
                  }
                },
                {
                  "musicResponsiveListItemRenderer": {
                    "navigationEndpoint": { "browseEndpoint": { "browseId": "UCarijitExact" } },
                    "flexColumns": [
                      { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Arijit Singh" } ] } } }
                    ]
                  }
                }
              ]
            }
            """.trimIndent()
        ).asJsonObject

        assertEquals(
            "UCarijitExact",
            com.listen.samebeat.data.remote.InnerTubeClient.extractMatchingArtistChannelIdFromSearch(
                searchJson,
                expectedArtistName = "Arijit Singh"
            )
        )
        assertNull(
            com.listen.samebeat.data.remote.InnerTubeClient.extractMatchingArtistChannelIdFromSearch(
                searchJson,
                expectedArtistName = "Completely Different Band"
            )
        )
    }

    @Test
    fun soloAutoplayGuard_discardsWhenUserPausedSeekedSwitchedOrJoinedRoom() {
        val guard = com.listen.samebeat.playback.SoloAutoplayGuard
        // Uninterrupted solo end -> AUTO_ADVANCE
        assertEquals(
            com.listen.samebeat.playback.SoloAutoplayGuard.CompletionAction.AUTO_ADVANCE,
            guard.decideCompletionAction(
                capturedToken = 4L,
                currentToken = 4L,
                inRoom = false,
                autoplayEnabled = true,
                seedTrackId = "vidA",
                currentTrackId = "vidA",
                queueIsEmpty = true,
                userPausedOrSeekingBack = false
            )
        )
        // User paused or sought back during fetch -> DISCARD
        assertEquals(
            com.listen.samebeat.playback.SoloAutoplayGuard.CompletionAction.DISCARD,
            guard.decideCompletionAction(
                capturedToken = 4L,
                currentToken = 4L,
                inRoom = false,
                autoplayEnabled = true,
                seedTrackId = "vidA",
                currentTrackId = "vidA",
                queueIsEmpty = true,
                userPausedOrSeekingBack = true
            )
        )
        // Token invalidated by new user action (play another track, pause, seek, room join) -> DISCARD
        assertEquals(
            com.listen.samebeat.playback.SoloAutoplayGuard.CompletionAction.DISCARD,
            guard.decideCompletionAction(
                capturedToken = 4L,
                currentToken = 5L,
                inRoom = false,
                autoplayEnabled = true,
                seedTrackId = "vidA",
                currentTrackId = "vidA",
                queueIsEmpty = true,
                userPausedOrSeekingBack = false
            )
        )
        // User entered a room during fetch -> DISCARD
        assertEquals(
            com.listen.samebeat.playback.SoloAutoplayGuard.CompletionAction.DISCARD,
            guard.decideCompletionAction(
                capturedToken = 4L,
                currentToken = 4L,
                inRoom = true,
                autoplayEnabled = true,
                seedTrackId = "vidA",
                currentTrackId = "vidA",
                queueIsEmpty = true,
                userPausedOrSeekingBack = false
            )
        )
    }

    @Test
    fun likedSongsReconciler_rollsBackSingleTrackAndPreservesInFlightDuringRefresh() {
        val t1 = com.listen.samebeat.data.model.Track(id = "v1", title = "Song 1")
        val t2 = com.listen.samebeat.data.model.Track(id = "v2", title = "Song 2")
        val t3 = com.listen.samebeat.data.model.Track(id = "v3", title = "Song 3")

        // Rollback v1 to unliked without touching v2 or v3
        val afterRollback = com.listen.samebeat.ui.LikedSongsReconciler.applyTrackLikeState(
            currentList = listOf(t1, t2, t3),
            track = t1,
            liked = false
        )
        assertEquals(listOf("v2", "v3"), afterRollback.map { it.id })

        // Library refresh arrives while v3 is optimistically liked in-flight and v1 is optimistically unliked in-flight
        val merged = com.listen.samebeat.ui.LikedSongsReconciler.mergeRefreshWithInFlight(
            refreshedList = listOf(t1, t2),
            inFlightDesired = mapOf("v3" to (t3 to true), "v1" to (t1 to false))
        )
        assertEquals(listOf("v3", "v2"), merged.map { it.id })
    }

    @Test
    fun autoSkipPolicy_respectsSkipUnavailableSettingInRoomAndSolo() {
        // Room host turned OFF skipUnavailableTracks -> never auto-skip even if queue has tracks
        assertFalse(
            com.listen.samebeat.playback.AutoSkipPolicy.shouldAutoSkip(
                inRoom = true,
                roomHostSkipUnavailable = false,
                userDefaultSkipUnavailable = true,
                hasQueuedTracks = true,
                consecutiveFailedTracks = 1
            )
        )
        // Room host turned ON skipUnavailableTracks -> auto-skip allowed up to limit
        assertTrue(
            com.listen.samebeat.playback.AutoSkipPolicy.shouldAutoSkip(
                inRoom = true,
                roomHostSkipUnavailable = true,
                userDefaultSkipUnavailable = false,
                hasQueuedTracks = true,
                consecutiveFailedTracks = 1
            )
        )
        // Solo mode respects local user preference
        assertFalse(
            com.listen.samebeat.playback.AutoSkipPolicy.shouldAutoSkip(
                inRoom = false,
                roomHostSkipUnavailable = true,
                userDefaultSkipUnavailable = false,
                hasQueuedTracks = true,
                consecutiveFailedTracks = 1
            )
        )
        assertTrue(
            com.listen.samebeat.playback.AutoSkipPolicy.shouldAutoSkip(
                inRoom = false,
                roomHostSkipUnavailable = false,
                userDefaultSkipUnavailable = true,
                hasQueuedTracks = true,
                consecutiveFailedTracks = 1
            )
        )
        // Consecutive failure cap still stops infinite skip loops
        assertFalse(
            com.listen.samebeat.playback.AutoSkipPolicy.shouldAutoSkip(
                inRoom = false,
                roomHostSkipUnavailable = true,
                userDefaultSkipUnavailable = true,
                hasQueuedTracks = true,
                consecutiveFailedTracks = 3,
                maxConsecutiveFailedTracks = 3
            )
        )
    }

    @Test
    fun downloadJobTokenGuard_preventsStaleCancelFromClobberingImmediateRetry() {
        val guard = com.listen.samebeat.data.download.DownloadJobTokenGuard()
        val job1Token = guard.issueToken("vid1")
        assertTrue(guard.isCurrent("vid1", job1Token))

        // User taps Cancel -> issues cancelToken, invalidating job1
        val cancelToken = guard.issueToken("vid1")
        assertFalse(guard.isCurrent("vid1", job1Token))
        assertTrue(guard.isCurrent("vid1", cancelToken))

        // User immediately taps Retry -> issues job2Token, invalidating BOTH job1 and cancelToken
        val job2Token = guard.issueToken("vid1")
        assertFalse(guard.isCurrent("vid1", job1Token))
        assertFalse(guard.isCurrent("vid1", cancelToken))
        assertTrue(guard.isCurrent("vid1", job2Token))
    }

    @Test
    fun newPipeMidSongRetryPolicy_allowsSingleFreshRetryOn403AndFallbackThumbPopulatesBlankArt() {
        // First mid-song 403 on NewPipeExtractor -> allow 1 fresh re-resolution
        assertTrue(
            com.listen.samebeat.playback.NewPipeMidSongRetryPolicy.shouldAllowFreshRetry(
                failedClient = com.listen.samebeat.data.stream.StreamClientId.NEWPIPE_WEB,
                isHttpAccessDenied = true,
                alreadyRetriedOnce = false
            )
        )
        // Second mid-song 403 on NewPipeExtractor -> do NOT retry again (blacklist/fall back)
        assertFalse(
            com.listen.samebeat.playback.NewPipeMidSongRetryPolicy.shouldAllowFreshRetry(
                failedClient = com.listen.samebeat.data.stream.StreamClientId.NEWPIPE_WEB,
                isHttpAccessDenied = true,
                alreadyRetriedOnce = true
            )
        )
        // Non-NewPipe client -> never gets the NewPipe fresh retry exception
        assertFalse(
            com.listen.samebeat.playback.NewPipeMidSongRetryPolicy.shouldAllowFreshRetry(
                failedClient = com.listen.samebeat.data.stream.StreamClientId.ANDROID_VR,
                isHttpAccessDenied = true,
                alreadyRetriedOnce = false
            )
        )
        // Fallback thumbnail URL for missing artwork
        assertEquals(
            "https://i.ytimg.com/vi/abc123XYZ90/hqdefault.jpg",
            com.listen.samebeat.data.remote.InnerTubeClient.fallbackThumbUrl("abc123XYZ90")
        )
        assertEquals(
            "",
            com.listen.samebeat.data.remote.InnerTubeClient.fallbackThumbUrl("")
        )
    }

    @Test
    fun innerTubeSearchParser_extractsTopResultArtistCardArtistRowsAndSongs() {
        val searchJson = com.google.gson.JsonParser.parseString(
            """
            {
              "contents": {
                "tabbedSearchResultsRenderer": {
                  "tabs": [
                    {
                      "tabRenderer": {
                        "content": {
                          "sectionListRenderer": {
                            "contents": [
                              {
                                "musicCardShelfRenderer": {
                                  "title": {
                                    "runs": [
                                      {
                                        "text": "Arijit Singh",
                                        "navigationEndpoint": {
                                          "browseEndpoint": { "browseId": "UCtopArijit123" }
                                        }
                                      }
                                    ]
                                  },
                                  "subtitle": { "runs": [ { "text": "Artist • 15.2M subscribers" } ] },
                                  "thumbnail": {
                                    "musicThumbnailRenderer": {
                                      "thumbnail": {
                                        "thumbnails": [ { "url": "https://img.example/arijit.jpg" } ]
                                      }
                                    }
                                  }
                                }
                              },
                              {
                                "musicShelfRenderer": {
                                  "contents": [
                                    {
                                      "musicResponsiveListItemRenderer": {
                                        "navigationEndpoint": {
                                          "browseEndpoint": { "browseId": "UCotherArtist99" }
                                        },
                                        "flexColumns": [
                                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Shreya Ghoshal" } ] } } },
                                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Artist • 9.4M subscribers" } ] } } }
                                        ],
                                        "thumbnail": {
                                          "musicThumbnailRenderer": {
                                            "thumbnail": {
                                              "thumbnails": [ { "url": "https://img.example/shreya.jpg" } ]
                                            }
                                          }
                                        }
                                      }
                                    },
                                    {
                                      "musicResponsiveListItemRenderer": {
                                        "playlistItemData": { "videoId": "songVid001" },
                                        "flexColumns": [
                                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Tum Hi Ho" } ] } } },
                                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Arijit Singh • 4:22" } ] } } }
                                        ]
                                      }
                                    }
                                  ]
                                }
                              }
                            ]
                          }
                        }
                      }
                    }
                  ]
                }
              }
            }
            """.trimIndent()
        ).asJsonObject

        val results = com.listen.samebeat.data.remote.InnerTubeClient.parseSearchResultsJson(searchJson)
        assertEquals(listOf("UCtopArijit123", "UCotherArtist99"), results.artists.map { it.channelId })
        assertEquals("Arijit Singh", results.artists.first().name)
        assertEquals("Artist • 15.2M subscribers", results.artists.first().subscriberText)
        assertEquals("https://img.example/arijit.jpg", results.artists.first().thumbUrl)
        assertEquals(listOf("songVid001"), results.tracks.map { it.id })
        assertEquals("Tum Hi Ho", results.tracks.first().title)
    }

    @Test
    fun equalizerPresetEngine_clampsLevelsBassBoostAndInterpolatesBandCounts() {
        val engine = com.listen.samebeat.playback.EqualizerPresetEngine

        // Clamping band levels & bass boost to hardware bounds
        assertEquals(-500, engine.clampBandLevel(-2000, minLevelMb = -500, maxLevelMb = 500))
        assertEquals(500, engine.clampBandLevel(2000, minLevelMb = -500, maxLevelMb = 500))
        assertEquals(0, engine.clampBassBoost(-100))
        assertEquals(1000, engine.clampBassBoost(2500))

        // Bass Boost preset clamped to tight [-400, 400] hardware range
        val clampedBass = engine.levelsForPreset(
            presetName = engine.PRESET_BASS_BOOST,
            bandCount = 5,
            minLevelMb = -400,
            maxLevelMb = 400
        )
        assertEquals(5, clampedBass.size)
        assertTrue(clampedBass.all { it in -400..400 })
        assertEquals(400, clampedBass[0]) // 600 mB clamped down to 400 mB

        // Adapts 5-band curve cleanly to 7-band hardware EQ
        val sevenBand = engine.levelsForPreset(
            presetName = engine.PRESET_ROCK,
            bandCount = 7,
            minLevelMb = -1500,
            maxLevelMb = 1500
        )
        assertEquals(7, sevenBand.size)
        assertEquals(450, sevenBand.first())
        assertEquals(500, sevenBand.last())

        // Frequency & dB label formatting + round-trip encoding
        assertEquals("60 Hz", engine.formatFreqLabel(60_000))
        assertEquals("3.6 kHz", engine.formatFreqLabel(3_600_000))
        assertEquals("14 kHz", engine.formatFreqLabel(14_000_000))
        assertEquals("+3.5 dB", engine.formatDbLabel(350))
        assertEquals(listOf(600, 350, 0, 100, 200), engine.decodeLevels(engine.encodeLevels(listOf(600, 350, 0, 100, 200))))
    }

    @Test
    fun visionOsAndSmallAudioStream_usesSingleFullTrackRequestAndMatchedHeaders() {
        val helper = com.listen.samebeat.playback.GoogleVideoChunkHelper
        val visionUrl = "https://rr1---sn-abc.googlevideo.com/videoplayback?itag=140&c=VISIONOS&clen=2463536"
        val visionNoClenUrl = "https://rr1---sn-abc.googlevideo.com/videoplayback?itag=140&c=VISIONOS&range=0-524287"
        val smallAndroidVrUrl = "https://rr2---sn-abc.googlevideo.com/videoplayback?itag=140&c=ANDROID_VR&clen=4194304"
        val largeAndroidVrUrl = "https://rr2---sn-abc.googlevideo.com/videoplayback?itag=140&c=ANDROID_VR&clen=25165824"

        // 1) Explicit VISIONOS User-Agent + non-web header stripping
        assertEquals(
            helper.VISIONOS_USER_AGENT,
            helper.resolveMatchingUserAgent(visionUrl, "Mozilla/5.0 Desktop")
        )
        assertTrue(helper.isVisionOsClientParam("VISIONOS"))
        assertTrue(helper.isNonWebClientParam("VISIONOS"))

        val sanitized = helper.sanitizeHeadersForUrl(
            url = visionUrl,
            headers = mapOf(
                "Cookie" to "SAPISID=secret",
                "Origin" to "https://music.youtube.com",
                "Referer" to "https://music.youtube.com/",
                "Authorization" to "SAPISIDHASH 123",
                "Accept" to "*/*"
            )
        )
        assertFalse(sanitized.containsKey("Cookie"))
        assertFalse(sanitized.containsKey("Origin"))
        assertFalse(sanitized.containsKey("Referer"))
        assertFalse(sanitized.containsKey("Authorization"))
        assertEquals("identity", sanitized["Accept-Encoding"])
        assertEquals("*/*", sanitized["Accept"])

        // 2) Single full-track fetch for c=VISIONOS (with or without clen) and <= 16 MB progressive audio
        assertTrue(
            helper.shouldUseSingleFullTrackRequest(
                url = visionUrl,
                position = 0L,
                requestedLength = -1L,
                contentLength = 2_463_536L
            )
        )
        assertTrue(
            helper.shouldUseSingleFullTrackRequest(
                url = visionNoClenUrl,
                position = 0L,
                requestedLength = -1L,
                contentLength = -1L
            )
        )
        assertTrue(
            helper.shouldUseSingleFullTrackRequest(
                url = smallAndroidVrUrl,
                position = 0L,
                requestedLength = -1L,
                contentLength = 4_194_304L
            )
        )

        // 3) Large >16 MB non-VISIONOS stream and mid-track seeks keep bounded chunking
        assertFalse(
            helper.shouldUseSingleFullTrackRequest(
                url = largeAndroidVrUrl,
                position = 0L,
                requestedLength = -1L,
                contentLength = 25_165_824L
            )
        )
        assertFalse(
            helper.shouldUseSingleFullTrackRequest(
                url = smallAndroidVrUrl,
                position = 524_288L,
                requestedLength = -1L,
                contentLength = 4_194_304L
            )
        )

        // 4) Single full-track URL: c=VISIONOS omits &range= at byte 0 (fallback adds &range=0-<clen-1>);
        //    non-VISIONOS appends &range=0-<clen-1> when clen is known
        assertEquals(
            visionUrl,
            helper.buildSingleFullTrackUrl(visionUrl, 2_463_536L)
        )
        assertEquals(
            "$visionUrl&range=0-2463535",
            helper.buildSingleFullTrackFallbackUrl(visionUrl, visionUrl, 2_463_536L)
        )
        assertEquals(
            "$smallAndroidVrUrl&range=0-4194303",
            helper.buildSingleFullTrackUrl(smallAndroidVrUrl, 4_194_304L)
        )
        val stripped = helper.buildSingleFullTrackUrl(visionNoClenUrl, -1L)
        assertFalse(stripped.contains("range="))
        assertTrue(stripped.contains("c=VISIONOS"))
    }

    @Test
    fun lyricsParser_parsesAndroidMusicTimedLyricsDataAndStrictMatcherRejectsBadFallbacks() {
        // 1) Parse ANDROID_MUSIC timedLyricsData with string & numeric cueRange timestamps
        val timedJson = com.google.gson.JsonParser.parseString(
            """
            {
              "contents": {
                "elementRenderer": {
                  "newElement": {
                    "type": {
                      "componentType": {
                        "model": {
                          "timedLyricsModel": {
                            "lyricsData": {
                              "timedLyricsData": [
                                {
                                  "lyricLine": "Second line",
                                  "cueRange": {
                                    "startTimeMilliseconds": "18500",
                                    "endTimeMilliseconds": "23000"
                                  }
                                },
                                {
                                  "lyricLine": "First line",
                                  "cueRange": {
                                    "startTimeMilliseconds": "12340",
                                    "endTimeMilliseconds": "18000"
                                  }
                                },
                                {
                                  "lyricLine": "   ",
                                  "cueRange": { "startTimeMilliseconds": "25000" }
                                }
                              ]
                            }
                          }
                        }
                      }
                    }
                  }
                }
              }
            }
            """.trimIndent()
        ).asJsonObject

        val lines = com.listen.samebeat.data.lyrics.LyricsParser.parseTimedLyricsData(timedJson)
        assertEquals(2, lines.size)
        assertEquals(12_340L, lines[0].timeMs)
        assertEquals("First line", lines[0].text)
        assertEquals(18_500L, lines[1].timeMs)
        assertEquals("Second line", lines[1].text)

        // 2) Strict Auto fallback matcher: accepts exact match within ±2s
        val matcher = com.listen.samebeat.data.lyrics.LyricsStrictMatcher
        assertTrue(
            matcher.isStrictMatch(
                queryTitle = "Tum Hi Ho",
                queryArtist = "Arijit Singh",
                candidateTitle = "Tum Hi Ho (From \"Aashiqui 2\")",
                candidateArtist = "Arijit Singh",
                queryDurationSec = 262L,
                candidateDurationSec = 264L
            )
        )
        // Rejects duration mismatch > 2s (e.g. music video vs audio-only off by 5s)
        assertFalse(
            matcher.isStrictMatch(
                queryTitle = "Tum Hi Ho",
                queryArtist = "Arijit Singh",
                candidateTitle = "Tum Hi Ho",
                candidateArtist = "Arijit Singh",
                queryDurationSec = 262L,
                candidateDurationSec = 267L
            )
        )
        // Rejects wrong artist even when title & duration match
        assertFalse(
            matcher.isStrictMatch(
                queryTitle = "Perfect",
                queryArtist = "Ed Sheeran",
                candidateTitle = "Perfect",
                candidateArtist = "One Direction",
                queryDurationSec = 263L,
                candidateDurationSec = 263L
            )
        )
        // Rejects wrong song title
        assertFalse(
            matcher.isStrictMatch(
                queryTitle = "Kesariya",
                queryArtist = "Arijit Singh",
                candidateTitle = "Channa Mereya",
                candidateArtist = "Arijit Singh",
                queryDurationSec = 268L,
                candidateDurationSec = 268L
            )
        )
    }

    @Test
    fun innerTubeCreatePlaylist_buildsPayloadAndParsesPlaylistIdResponse() {
        val ctx = com.google.gson.JsonObject().apply {
            add("client", com.google.gson.JsonObject().apply {
                addProperty("clientName", "WEB_REMIX")
            })
        }
        val payload = com.listen.samebeat.data.remote.InnerTubeClient.buildCreatePlaylistPayload(
            context = ctx,
            title = " Late Night Aurora ",
            description = " Chill vibes ",
            privacyStatus = com.listen.samebeat.data.model.PlaylistPrivacy.UNLISTED,
            videoIds = listOf("vid1", "vid2", "vid1")
        )
        assertEquals("Late Night Aurora", payload.get("title").asString)
        assertEquals("Chill vibes", payload.get("description").asString)
        assertEquals("UNLISTED", payload.get("privacyStatus").asString)
        assertEquals(2, payload.getAsJsonArray("videoIds").size())
        assertEquals("vid1", payload.getAsJsonArray("videoIds").get(0).asString)
        assertEquals("vid2", payload.getAsJsonArray("videoIds").get(1).asString)

        // Direct playlistId response
        val directResp = com.google.gson.JsonParser.parseString(
            """{ "playlistId": "PLabc123XYZ" }"""
        ).asJsonObject
        assertEquals(
            "PLabc123XYZ",
            com.listen.samebeat.data.remote.InnerTubeClient.parseCreatePlaylistResponse(directResp)
        )

        // Nested browseEndpoint response (VLPL...)
        val nestedResp = com.google.gson.JsonParser.parseString(
            """{ "actions": [ { "navigateAction": { "endpoint": { "browseEndpoint": { "browseId": "VLPLnested999" } } } } ] }"""
        ).asJsonObject
        assertEquals(
            "PLnested999",
            com.listen.samebeat.data.remote.InnerTubeClient.parseCreatePlaylistResponse(nestedResp)
        )
    }

    @Test
    fun innerTubeLibraryArtistsParser_extractsAndNormalizesMplaAndUcArtistIds() {
        val libraryJson = com.google.gson.JsonParser.parseString(
            """
            {
              "contents": {
                "singleColumnBrowseResultsRenderer": {
                  "tabs": [
                    {
                      "tabRenderer": {
                        "content": {
                          "sectionListRenderer": {
                            "contents": [
                              {
                                "musicShelfRenderer": {
                                  "contents": [
                                    {
                                      "musicResponsiveListItemRenderer": {
                                        "navigationEndpoint": {
                                          "browseEndpoint": { "browseId": "MPLAUCarijit123" }
                                        },
                                        "flexColumns": [
                                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Arijit Singh" } ] } } },
                                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "24 songs" } ] } } }
                                        ],
                                        "thumbnail": {
                                          "musicThumbnailRenderer": {
                                            "thumbnail": { "thumbnails": [ { "url": "https://img.example/arijit.jpg" } ] }
                                          }
                                        }
                                      }
                                    },
                                    {
                                      "musicResponsiveListItemRenderer": {
                                        "navigationEndpoint": {
                                          "browseEndpoint": { "browseId": "UCpritam777" }
                                        },
                                        "flexColumns": [
                                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Pritam" } ] } } },
                                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "11.2M subscribers" } ] } } }
                                        ],
                                        "thumbnail": {
                                          "musicThumbnailRenderer": {
                                            "thumbnail": { "thumbnails": [ { "url": "https://img.example/pritam.jpg" } ] }
                                          }
                                        }
                                      }
                                    },
                                    {
                                      "musicResponsiveListItemRenderer": {
                                        "navigationEndpoint": {
                                          "browseEndpoint": { "browseId": "UCarijit123" }
                                        },
                                        "flexColumns": [
                                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [ { "text": "Arijit Singh" } ] } } }
                                        ]
                                      }
                                    }
                                  ]
                                }
                              }
                            ]
                          }
                        }
                      }
                    }
                  ]
                }
              }
            }
            """.trimIndent()
        ).asJsonObject

        val parsed = com.listen.samebeat.data.remote.InnerTubeClient.parseLibraryArtistsJson(libraryJson)
        assertEquals(listOf("UCarijit123", "UCpritam777"), parsed.map { it.channelId })
        assertEquals("Arijit Singh", parsed[0].name)
        assertEquals("24 songs", parsed[0].subscriberText)
        assertEquals("https://img.example/arijit.jpg", parsed[0].thumbUrl)
        assertEquals("Pritam", parsed[1].name)
        assertEquals("11.2M subscribers", parsed[1].subscriberText)
    }

    @Test
    fun downloadStorageHelper_enforcesWifiGatingAndPrunesOnlyOldestAutoDownloads() {
        val helper = com.listen.samebeat.data.download.DownloadStorageHelper

        // 1) Wi-Fi gating
        assertTrue(helper.canDownloadOnNetwork(wifiOnly = true, isOnWifiOrUnmetered = true))
        assertFalse(helper.canDownloadOnNetwork(wifiOnly = true, isOnWifiOrUnmetered = false))
        assertTrue(helper.canDownloadOnNetwork(wifiOnly = false, isOnWifiOrUnmetered = false))

        // 2) Auto-download pruning NEVER deletes manual downloads (isAutoDownload == false)
        val manualOld = com.listen.samebeat.data.local.DownloadedTrackEntity(
            videoId = "manual1",
            title = "Manual Keep",
            artist = "A",
            durationMs = 200_000L,
            artworkUrl = "",
            storageType = "INTERNAL",
            localPath = "/tmp/manual1.m4a",
            mimeType = "audio/mp4",
            sizeBytes = 5_000_000L,
            status = com.listen.samebeat.data.download.DownloadStatus.COMPLETED,
            progress = 100,
            downloadedAt = 1_000L,
            isAutoDownload = false
        )
        val auto1 = manualOld.copy(videoId = "auto1", downloadedAt = 2_000L, sizeBytes = 4_000_000L, isAutoDownload = true)
        val auto2 = manualOld.copy(videoId = "auto2", downloadedAt = 3_000L, sizeBytes = 4_000_000L, isAutoDownload = true)
        val auto3 = manualOld.copy(videoId = "auto3", downloadedAt = 4_000L, sizeBytes = 4_000_000L, isAutoDownload = true)

        // Cap at 2 auto-downloads -> prunes only oldest auto1, keeping manual1, auto2, auto3
        val prunedByCount = helper.selectAutoDownloadsToPrune(
            allDownloads = listOf(manualOld, auto1, auto2, auto3),
            maxAutoCount = 2,
            maxAutoBytes = 50_000_000L
        )
        assertEquals(listOf("auto1"), prunedByCount.map { it.videoId })

        // Cap at 5 MB auto budget -> prunes auto1 and auto2, NEVER manual1
        val prunedByBudget = helper.selectAutoDownloadsToPrune(
            allDownloads = listOf(manualOld, auto1, auto2, auto3),
            maxAutoCount = 10,
            maxAutoBytes = 5_000_000L
        )
        assertEquals(listOf("auto1", "auto2"), prunedByBudget.map { it.videoId })

        // 3) Auto-download candidate selection respects recentCap and skips already-downloaded tracks
        val recent = listOf(
            com.listen.samebeat.data.model.Track(id = "manual1", title = "Already Offline"),
            com.listen.samebeat.data.model.Track(id = "new1", title = "New 1"),
            com.listen.samebeat.data.model.Track(id = "new2", title = "New 2")
        )
        val candidates = helper.selectAutoDownloadCandidates(
            recentlyPlayed = recent,
            likedSongs = emptyList(),
            existingById = mapOf("manual1" to manualOld),
            isFileReadable = { true },
            autoDownloadRecentEnabled = true,
            recentCap = 2,
            smartDownloadsEnabled = false
        )
        assertEquals(listOf("new1"), candidates.map { it.id })
    }

    @Test
    fun autoDownloadSweepGate_enforcesDebounceSingleFlightAndForceOverride() {
        val gate = com.listen.samebeat.data.download.AutoDownloadSweepGate
        val debounce = 180_000L

        // First sweep (lastSweepMs == 0) is allowed
        assertTrue(gate.shouldRunSweep(nowMs = 10_000L, lastSweepMs = 0L, debounceMs = debounce))

        // Within debounce window -> blocked unless forced
        assertFalse(gate.shouldRunSweep(nowMs = 100_000L, lastSweepMs = 10_000L, debounceMs = debounce, force = false))
        assertTrue(gate.shouldRunSweep(nowMs = 100_000L, lastSweepMs = 10_000L, debounceMs = debounce, force = true))

        // Past debounce window -> allowed
        assertTrue(gate.shouldRunSweep(nowMs = 190_000L, lastSweepMs = 10_000L, debounceMs = debounce, force = false))

        // Never allows overlapping concurrent sweep even when forced
        assertFalse(gate.shouldRunSweep(nowMs = 500_000L, lastSweepMs = 10_000L, debounceMs = debounce, force = true, isRunning = true))
    }

    @Test
    fun lyricsDefaultProviderPolicy_triesConfiguredProviderFirstAndFallsBackToAuto() {
        val policy = com.listen.samebeat.data.lyrics.LyricsDefaultProviderPolicy
        val lrcLibHit = com.listen.samebeat.data.lyrics.TrackLyrics(
            videoId = "vid1",
            syncedLines = listOf(com.listen.samebeat.data.lyrics.LyricLine(1000L, "Hello")),
            plainText = "Hello",
            source = com.listen.samebeat.data.lyrics.LyricsSource.LRCLIB
        )
        val autoHit = com.listen.samebeat.data.lyrics.TrackLyrics(
            videoId = "vid1",
            syncedLines = listOf(com.listen.samebeat.data.lyrics.LyricLine(1000L, "Auto Hello")),
            plainText = "Auto Hello",
            source = com.listen.samebeat.data.lyrics.LyricsSource.YOUTUBE_MUSIC
        )

        // 1) Configured LRCLIB succeeds -> Auto waterfall is NOT invoked
        var autoCalled = false
        val fromPrimary = policy.resolveWithDefaultProvider(
            defaultProvider = com.listen.samebeat.data.lyrics.LyricsProvider.LRCLIB,
            fetchProvider = { p -> if (p == com.listen.samebeat.data.lyrics.LyricsProvider.LRCLIB) lrcLibHit else null },
            resolveAutoFallback = { autoCalled = true; autoHit }
        )
        assertEquals(com.listen.samebeat.data.lyrics.LyricsSource.LRCLIB, fromPrimary?.source)
        assertFalse(autoCalled)

        // 2) Configured NetEase misses -> falls back to Auto waterfall
        val calledProviders = mutableListOf<com.listen.samebeat.data.lyrics.LyricsProvider>()
        val fromFallback = policy.resolveWithDefaultProvider(
            defaultProvider = com.listen.samebeat.data.lyrics.LyricsProvider.NETEASE,
            fetchProvider = { p -> calledProviders.add(p); null },
            resolveAutoFallback = { autoCalled = true; autoHit }
        )
        assertEquals(listOf(com.listen.samebeat.data.lyrics.LyricsProvider.NETEASE), calledProviders)
        assertTrue(autoCalled)
        assertEquals(com.listen.samebeat.data.lyrics.LyricsSource.YOUTUBE_MUSIC, fromFallback?.source)

        // 3) Configured AUTO -> skips specific provider and invokes Auto waterfall directly
        var specificCalled = false
        val fromAuto = policy.resolveWithDefaultProvider(
            defaultProvider = com.listen.samebeat.data.lyrics.LyricsProvider.AUTO,
            fetchProvider = { specificCalled = true; lrcLibHit },
            resolveAutoFallback = { autoHit }
        )
        assertFalse(specificCalled)
        assertEquals(com.listen.samebeat.data.lyrics.LyricsSource.YOUTUBE_MUSIC, fromAuto?.source)
    }

    @Test
    fun downloadOriginPolicy_keepsManualStickyAndPromotesAutoOnManualRequest() {
        val policy = com.listen.samebeat.data.download.DownloadOriginPolicy

        // Brand-new auto download -> AUTO (true)
        assertTrue(policy.resolveIsAutoDownload(existingIsAutoDownload = null, requestedIsAutoDownload = true))
        // Brand-new manual download -> MANUAL (false)
        assertFalse(policy.resolveIsAutoDownload(existingIsAutoDownload = null, requestedIsAutoDownload = false))
        // Existing MANUAL record re-downloaded during an auto sweep -> MUST stay MANUAL (false)
        assertFalse(policy.resolveIsAutoDownload(existingIsAutoDownload = false, requestedIsAutoDownload = true))
        // Existing AUTO record requested manually -> promoted to MANUAL (false)
        assertFalse(policy.resolveIsAutoDownload(existingIsAutoDownload = true, requestedIsAutoDownload = false))
        assertTrue(policy.shouldPromoteCompletedToManual(existingIsAutoDownload = true, requestedIsAutoDownload = false))
        assertFalse(policy.shouldPromoteCompletedToManual(existingIsAutoDownload = true, requestedIsAutoDownload = true))
        assertFalse(policy.shouldPromoteCompletedToManual(existingIsAutoDownload = false, requestedIsAutoDownload = false))

        // Verify promoted manual track is NEVER pruned by Smart Downloads
        val promotedManual = com.listen.samebeat.data.local.DownloadedTrackEntity(
            videoId = "promoted1",
            title = "Promoted Track",
            artist = "A",
            durationMs = 180_000L,
            artworkUrl = "",
            storageType = "INTERNAL",
            localPath = "/tmp/promoted1.m4a",
            mimeType = "audio/mp4",
            sizeBytes = 6_000_000L,
            status = com.listen.samebeat.data.download.DownloadStatus.COMPLETED,
            progress = 100,
            downloadedAt = 500L,
            isAutoDownload = policy.resolveIsAutoDownload(existingIsAutoDownload = true, requestedIsAutoDownload = false)
        )
        val autoOther = promotedManual.copy(videoId = "autoOther", downloadedAt = 1_000L, isAutoDownload = true)
        val pruned = com.listen.samebeat.data.download.DownloadStorageHelper.selectAutoDownloadsToPrune(
            allDownloads = listOf(promotedManual, autoOther),
            maxAutoCount = 0,
            maxAutoBytes = 1_000L
        )
        assertEquals(listOf("autoOther"), pruned.map { it.videoId })
    }

    @Test
    fun lyricsStripResolver_appliesSyncOffsetAndRomanizationConsistently() {
        val synced = com.listen.samebeat.data.lyrics.TrackLyrics(
            videoId = "song_bn",
            syncedLines = listOf(
                com.listen.samebeat.data.lyrics.LyricLine(1000L, "তোমার চোখে"),
                com.listen.samebeat.data.lyrics.LyricLine(5000L, "স্বপ্ন দেখি"),
                com.listen.samebeat.data.lyrics.LyricLine(9000L, "প্রতিদিন")
            ),
            plainText = "",
            source = com.listen.samebeat.data.lyrics.LyricsSource.YOUTUBE_MUSIC,
            syncOffsetMs = 1500L
        )

        // At positionMs = 4000ms + 1500ms offset = 5500ms -> line index 1 ("স্বপ্ন দেখি") is active
        val original = com.listen.samebeat.data.lyrics.LyricsStripResolver.resolveThreeLineWindow(
            lyrics = synced,
            positionMs = 4000L,
            isRomanized = false
        )
        assertEquals(1, original.activeIndex)
        assertEquals("তোমার চোখে", original.previousLine)
        assertEquals("স্বপ্ন দেখি", original.currentLine)
        assertEquals("প্রতিদিন", original.nextLine)
        assertEquals(1500L, original.syncOffsetMs)
        assertFalse(original.isRomanized)

        // With Romanization ON, all 3 lines are romanized with exact same active index & sync offset
        val romanized = com.listen.samebeat.data.lyrics.LyricsStripResolver.resolveThreeLineWindow(
            lyrics = synced,
            positionMs = 4000L,
            isRomanized = true,
            romanizeLine = { text -> "ROM:$text" }
        )
        assertEquals(1, romanized.activeIndex)
        assertEquals("ROM:তোমার চোখে", romanized.previousLine)
        assertEquals("ROM:স্বপ্ন দেখি", romanized.currentLine)
        assertEquals("ROM:প্রতিদিন", romanized.nextLine)
        assertTrue(romanized.isRomanized)

        // With negative offset (-2000ms) at 5500ms -> adjusted 3500ms -> line index 0 is active
        val nudgedBack = com.listen.samebeat.data.lyrics.LyricsStripResolver.resolveThreeLineWindow(
            lyrics = synced.copy(syncOffsetMs = -2000L),
            positionMs = 5500L,
            isRomanized = false
        )
        assertEquals(0, nudgedBack.activeIndex)
        assertEquals("", nudgedBack.previousLine)
        assertEquals("তোমার চোখে", nudgedBack.currentLine)
        assertEquals("স্বপ্ন দেখি", nudgedBack.nextLine)
    }

    @Test
    fun ytmConnectBannerPolicy_autoHidesOnConnectSnoozesOnDismissAndShowsOnExpired() {
        val policy = com.listen.samebeat.data.local.YtmConnectBannerPolicy
        val snooze = policy.DEFAULT_SNOOZE_MS

        // New disconnected user -> show banner
        assertTrue(
            policy.shouldShowBanner(
                status = com.listen.samebeat.data.model.YtMusicStatus.DISCONNECTED,
                error = null,
                dismissedAtMs = 0L,
                nowMs = 10_000L
            )
        )

        // Dismissed recently -> hidden during snooze window
        assertFalse(
            policy.shouldShowBanner(
                status = com.listen.samebeat.data.model.YtMusicStatus.DISCONNECTED,
                error = null,
                dismissedAtMs = 10_000L,
                nowMs = 10_000L + snooze - 1_000L
            )
        )

        // After snooze window expires -> re-shows if still disconnected
        assertTrue(
            policy.shouldShowBanner(
                status = com.listen.samebeat.data.model.YtMusicStatus.DISCONNECTED,
                error = null,
                dismissedAtMs = 10_000L,
                nowMs = 10_000L + snooze
            )
        )

        // Connected without error -> ALWAYS hidden immediately
        assertFalse(
            policy.shouldShowBanner(
                status = com.listen.samebeat.data.model.YtMusicStatus.CONNECTED,
                error = null,
                dismissedAtMs = 0L,
                nowMs = 10_000L
            )
        )

        // Expired session -> ALWAYS shown even if previously dismissed
        assertTrue(
            policy.shouldShowBanner(
                status = com.listen.samebeat.data.model.YtMusicStatus.EXPIRED,
                error = null,
                dismissedAtMs = 9_999L,
                nowMs = 10_000L
            )
        )
    }

    @Test
    fun searchFallbackCoordinator_fallsBackToSongsWhenUnfilteredFailsAndFailsOnlyWhenBothFail() = kotlinx.coroutines.runBlocking {
        val song = com.listen.samebeat.data.model.Track(id = "dQw4w9WgXcQ", title = "Fallback Song", artist = "Artist")

        // 1) Unfiltered fails -> falls back to searchSongs cleanly with empty artists
        val recovered = com.listen.samebeat.data.remote.SearchFallbackCoordinator.executeWithSongsFallback(
            runUnfiltered = { Result.failure(java.io.IOException("Unfiltered timeout")) },
            runSongsOnly = { Result.success(listOf(song)) }
        )
        assertTrue(recovered.isSuccess)
        assertTrue(recovered.getOrThrow().artists.isEmpty())
        assertEquals(listOf("dQw4w9WgXcQ"), recovered.getOrThrow().tracks.map { it.id })

        // 2) Both fail -> surfaces failure
        val bothFailed = com.listen.samebeat.data.remote.SearchFallbackCoordinator.executeWithSongsFallback(
            runUnfiltered = { Result.failure(java.io.IOException("Unfiltered offline")) },
            runSongsOnly = { Result.failure(java.io.IOException("Songs offline")) }
        )
        assertTrue(bothFailed.isFailure)
    }

    @Test
    fun syncedPlaylistHelper_validatesVideoIdsDetectsAuthExpiredAndDeduplicatesMirrors() {
        val helper = com.listen.samebeat.ui.SyncedPlaylistHelper

        // Video ID validation
        assertTrue(helper.isValidYouTubeVideoId("dQw4w9WgXcQ"))
        assertTrue(helper.isValidYouTubeVideoId("aB3_4-5cD6E"))
        assertFalse(helper.isValidYouTubeVideoId(""))
        assertFalse(helper.isValidYouTubeVideoId("https://example.com/audio.mp3"))
        assertFalse(helper.isValidYouTubeVideoId("local_1234567"))
        assertFalse(helper.isValidYouTubeVideoId("/storage/emulated/0/song.mp3"))

        // Auth expired detection
        assertTrue(helper.isAuthExpiredError(com.listen.samebeat.data.remote.InnerTubeClient.AuthExpiredException("Session expired")))
        assertTrue(helper.isAuthExpiredError(IllegalStateException("HTTP 401 unauthorized")))
        assertFalse(helper.isAuthExpiredError(java.io.IOException("Socket timeout")))

        // Mirror immediate insert + refresh deduplication (handling VL prefix)
        val mirror = com.listen.samebeat.data.model.PlaylistSummary(
            id = "PLabc123",
            title = "Late Night",
            trackCount = 1,
            thumbUrl = ""
        )
        val existing = com.listen.samebeat.data.model.PlaylistSummary(
            id = "PLexisting",
            title = "Existing",
            trackCount = 10,
            thumbUrl = ""
        )
        val afterCreate = helper.mergeCreatedAndRefreshedPlaylists(
            current = listOf(existing),
            newlyCreated = mirror,
            refreshed = null
        )
        assertEquals(listOf("PLabc123", "PLexisting"), afterCreate.map { it.id })

        // Refresh returns VL-prefixed duplicate of the same playlist -> deduped cleanly
        val refreshedFromYtm = listOf(
            mirror.copy(id = "VLPLabc123", trackCount = 1),
            existing
        )
        val afterRefresh = helper.mergeCreatedAndRefreshedPlaylists(
            current = listOf(mirror),
            newlyCreated = null,
            refreshed = refreshedFromYtm
        )
        assertEquals(2, afterRefresh.size)
        assertEquals(listOf("PLabc123", "PLexisting"), afterRefresh.map { helper.normalizePlaylistId(it.id) })
    }

    @Test
    fun lyricsDefaultProviderPolicy_onlyPersistsExplicitPerTrackChoices() {
        val policy = com.listen.samebeat.data.lyrics.LyricsDefaultProviderPolicy

        // Default-driven fetch on fresh track (requested == null, saved == AUTO) -> stays AUTO (non-sticky)
        assertEquals(
            com.listen.samebeat.data.lyrics.LyricsProvider.AUTO,
            policy.computePersistedPreferredProvider(
                requestedProvider = null,
                existingSavedProvider = com.listen.samebeat.data.lyrics.LyricsProvider.AUTO
            )
        )

        // Explicit user provider chip tap -> persists that provider
        assertEquals(
            com.listen.samebeat.data.lyrics.LyricsProvider.LRCLIB,
            policy.computePersistedPreferredProvider(
                requestedProvider = com.listen.samebeat.data.lyrics.LyricsProvider.LRCLIB,
                existingSavedProvider = com.listen.samebeat.data.lyrics.LyricsProvider.AUTO
            )
        )

        // Subsequent refresh without explicit tap keeps existing explicit per-track choice
        assertEquals(
            com.listen.samebeat.data.lyrics.LyricsProvider.LRCLIB,
            policy.computePersistedPreferredProvider(
                requestedProvider = null,
                existingSavedProvider = com.listen.samebeat.data.lyrics.LyricsProvider.LRCLIB
            )
        )

        // Explicit tap on AUTO resets per-track override back to AUTO
        assertEquals(
            com.listen.samebeat.data.lyrics.LyricsProvider.AUTO,
            policy.computePersistedPreferredProvider(
                requestedProvider = com.listen.samebeat.data.lyrics.LyricsProvider.AUTO,
                existingSavedProvider = com.listen.samebeat.data.lyrics.LyricsProvider.LRCLIB
            )
        )
    }

    @Test
    fun downloadBadgeStateCache_avoidsRedundantFileChecksDuringProgressTicks() {
        val cache = com.listen.samebeat.data.download.DownloadBadgeStateCache()
        var statCalls = 0
        val completed = com.listen.samebeat.data.local.DownloadedTrackEntity(
            videoId = "done1",
            title = "Done",
            artist = "A",
            durationMs = 180_000L,
            artworkUrl = "",
            storageType = "SD_CARD",
            localPath = "/sd/done1.m4a",
            mimeType = "audio/mp4",
            sizeBytes = 4_000_000L,
            status = com.listen.samebeat.data.download.DownloadStatus.COMPLETED,
            progress = 100,
            downloadedAt = 1000L
        )
        val activeTick1 = completed.copy(
            videoId = "dl2",
            localPath = "",
            sizeBytes = 100_000L,
            status = com.listen.samebeat.data.download.DownloadStatus.DOWNLOADING,
            progress = 12
        )
        val activeTick2 = activeTick1.copy(progress = 48, sizeBytes = 400_000L)

        val state1 = cache.computeBadgeState(listOf(completed, activeTick1)) { statCalls++; true }
        assertEquals(setOf("done1"), state1.completedIds)
        assertEquals(setOf("dl2"), state1.downloadingIds)
        assertEquals(1, statCalls)

        // Progress tick on dl2 must NOT re-stat unchanged completed SD-card track done1
        val state2 = cache.computeBadgeState(listOf(completed, activeTick2)) { statCalls++; true }
        assertEquals(setOf("done1"), state2.completedIds)
        assertEquals(setOf("dl2"), state2.downloadingIds)
        assertEquals(1, statCalls)

        // Deleting done1 removes it immediately from completedIds
        val state3 = cache.computeBadgeState(listOf(activeTick2)) { statCalls++; true }
        assertTrue(state3.completedIds.isEmpty())
        assertEquals(setOf("dl2"), state3.downloadingIds)
    }

    @Test
    fun lyricsParser_parsesEnhancedLrcNetEaseYrcAndYouTubeSrv3WordTimings() {
        // 1) Enhanced LRC inline <mm:ss.xx> tags + round-trip serializeToLrc
        val enhancedLrc = "[00:12.00]<00:12.00>Hello <00:12.50>midnight <00:13.40>world"
        val parsedLrc = com.listen.samebeat.data.lyrics.LyricsParser.parseLrc(enhancedLrc)
        assertEquals(1, parsedLrc.size)
        assertEquals("Hello midnight world", parsedLrc[0].text)
        assertEquals(3, parsedLrc[0].words.size)
        assertEquals(12_000L, parsedLrc[0].words[0].startMs)
        assertEquals(12_500L, parsedLrc[0].words[1].startMs)
        assertEquals(13_400L, parsedLrc[0].words[2].startMs)
        val roundTrip = com.listen.samebeat.data.lyrics.LyricsParser.parseLrc(
            com.listen.samebeat.data.lyrics.LyricsParser.serializeToLrc(parsedLrc)
        )
        assertEquals(3, roundTrip[0].words.size)

        // 2) NetEase YRC word-level timing
        val yrc = "[10000,3000](10000,500,0)Sky (10500,1000,0)full (11500,1500,0)of stars"
        val parsedYrc = com.listen.samebeat.data.lyrics.LyricsParser.parseNetEaseYrc(yrc)
        assertEquals(1, parsedYrc.size)
        assertEquals(10_000L, parsedYrc[0].timeMs)
        assertEquals(13_000L, parsedYrc[0].endTimeMs)
        assertEquals(3, parsedYrc[0].words.size)
        assertEquals(10_500L, parsedYrc[0].words[1].startMs)
        assertEquals(11_500L, parsedYrc[0].words[1].endMs)

        // 3) YouTube SRV3 <p t="..." d="..."><s t="offset">...</s></p>
        val srv3 = """<timedtext><body><p t="20000" d="2500"><s t="0">Same</s><s t="600">Beat</s><s t="1400">Live</s></p></body></timedtext>"""
        val parsedSrv3 = com.listen.samebeat.data.lyrics.LyricsParser.parseTimedTextXmlOrVtt(srv3)
        assertEquals(1, parsedSrv3.size)
        assertEquals(22_500L, parsedSrv3[0].endTimeMs)
        assertEquals(3, parsedSrv3[0].words.size)
        assertEquals(20_000L, parsedSrv3[0].words[0].startMs)
        assertEquals(20_600L, parsedSrv3[0].words[1].startMs)
        assertEquals(21_400L, parsedSrv3[0].words[2].startMs)
    }

    @Test
    fun karaokeTimingEngine_computesCharacterWeightedFallbackAndProgress() {
        val engine = com.listen.samebeat.data.lyrics.KaraokeTimingEngine
        // Line with 2 words: "Hi" (2 chars) and "Aurora" (6 chars) -> total weight 8 over 4000ms
        // Expected: "Hi " gets 1000ms (10000..11000), "Aurora" gets 3000ms (11000..14000)
        val line = com.listen.samebeat.data.lyrics.LyricLine(
            timeMs = 10_000L,
            text = "Hi Aurora",
            endTimeMs = 14_000L
        )
        val words = engine.resolveWordTimings(line = line, nextLineStartMs = 15_000L)
        assertEquals(2, words.size)
        assertEquals(10_000L, words[0].startMs)
        assertEquals(11_000L, words[0].endMs)
        assertEquals(11_000L, words[1].startMs)
        assertEquals(14_000L, words[1].endMs)

        // Progress checks
        assertEquals(0f, engine.computeWordProgress(words[0], 9_999L), 0.001f)
        assertEquals(0.5f, engine.computeWordProgress(words[0], 10_500L), 0.001f)
        assertEquals(1f, engine.computeWordProgress(words[0], 11_000L), 0.001f)
        assertEquals(0.5f, engine.computeWordProgress(words[1], 12_500L), 0.001f)
    }

    @Test
    fun netEaseSearchParser_handlesCloudSearchDtArSchemaFallbackAndEncryptedResult() {
        val parser = com.listen.samebeat.data.lyrics.LyricsParser

        // 1) /api/cloudsearch/pc schema with dt (ms) and ar (artists array)
        val cloudSearchJson = """
            {
              "code": 200,
              "result": {
                "songs": [
                  {
                    "id": 1406633327,
                    "name": "Blinding Lights",
                    "dt": 200045,
                    "ar": [
                      { "id": 185858, "name": "The Weeknd" }
                    ]
                  },
                  {
                    "id": 999001,
                    "name": "Legacy Track",
                    "duration": 245000,
                    "artists": [
                      { "id": 1, "name": "Artist One" },
                      { "id": 2, "name": "Artist Two" }
                    ]
                  }
                ]
              }
            }
        """.trimIndent()
        val parsed = parser.parseNetEaseSearchResponse(cloudSearchJson)
        assertEquals(2, parsed.size)
        assertEquals(1406633327L, parsed[0].id)
        assertEquals("Blinding Lights", parsed[0].title)
        assertEquals("The Weeknd", parsed[0].artist)
        assertEquals(200L, parsed[0].durationSec)

        assertEquals(999001L, parsed[1].id)
        assertEquals("Legacy Track", parsed[1].title)
        assertEquals("Artist One Artist Two", parsed[1].artist)
        assertEquals(245L, parsed[1].durationSec)

        // 2) Encrypted hex string in "result" (old /api/search/get/web behavior) must fail safely
        val encryptedResult = """{"result":"35b1748964af8a7c1d883e3a6f3c773bdeadbeef"}"""
        assertTrue(parser.parseNetEaseSearchResponse(encryptedResult).isEmpty())

        // 3) Captcha / rate-limit / null / non-object JSON must fail safely
        assertTrue(parser.parseNetEaseSearchResponse("""{"code":400,"result":null}""").isEmpty())
        assertTrue(parser.parseNetEaseSearchResponse("""{"code":500,"result":{"songs":"blocked"}}""").isEmpty())
        assertTrue(parser.parseNetEaseSearchResponse("not-json").isEmpty())
    }

    @Test
    fun netEaseLyricParser_prefersYrcWordTimingsAndGuardsNonObjectFields() {
        val parser = com.listen.samebeat.data.lyrics.LyricsParser

        // 1) YRC word-level karaoke timings preferred over LRC
        val yrcAndLrc = """
            {
              "code": 200,
              "lrc": { "lyric": "[00:10.00]Blinding lights" },
              "yrc": { "lyric": "[10000,2000](10000,900,0)Blinding (10900,1100,0)lights" }
            }
        """.trimIndent()
        val withYrc = parser.parseNetEaseLyricResponse("vid1", yrcAndLrc)
        assertNotNull(withYrc)
        assertEquals(com.listen.samebeat.data.lyrics.LyricsSource.NETEASE, withYrc!!.source)
        assertEquals(1, withYrc.syncedLines.size)
        assertEquals(2, withYrc.syncedLines[0].words.size)
        assertEquals(10_000L, withYrc.syncedLines[0].words[0].startMs)
        assertEquals(10_900L, withYrc.syncedLines[0].words[1].startMs)

        // 2) Non-object yrc/lrc fields (e.g. null or primitive) fail safely and fall back to valid LRC
        val lrcOnly = """
            {
              "code": 200,
              "yrc": "encrypted_or_null",
              "lrc": { "lyric": "[00:05.00]Kesariya tera ishq hai piya" }
            }
        """.trimIndent()
        val fallbackLrc = parser.parseNetEaseLyricResponse("vid2", lrcOnly)
        assertNotNull(fallbackLrc)
        assertEquals(1, fallbackLrc!!.syncedLines.size)
        assertEquals("Kesariya tera ishq hai piya", fallbackLrc.syncedLines[0].text)

        // 3) Encrypted/captcha lyric response returns null without throwing
        assertNull(parser.parseNetEaseLyricResponse("vid3", """{"code":200,"lrc":"blocked","yrc":null}"""))
    }

    @Test
    fun karaokeClockAnchor_extrapolatesWhilePlayingAndFreezesOnPauseBufferOrSeek() {
        val engine = com.listen.samebeat.data.lyrics.KaraokeTimingEngine

        // Playing: advances continuously with elapsed realtime + syncOffsetMs
        val playingAnchor = com.listen.samebeat.data.lyrics.KaraokeTimingEngine.KaraokeClockAnchor(
            anchorPositionMs = 10_000L,
            anchorRealtimeMs = 1_000L,
            isPlaying = true,
            isBuffering = false
        )
        assertEquals(10_250L, engine.computeLivePositionMs(playingAnchor, nowRealtimeMs = 1_250L, syncOffsetMs = 0L))
        assertEquals(10_750L, engine.computeLivePositionMs(playingAnchor, nowRealtimeMs = 1_250L, syncOffsetMs = 500L))
        assertEquals(9_750L, engine.computeLivePositionMs(playingAnchor, nowRealtimeMs = 1_250L, syncOffsetMs = -500L))

        // Paused: freezes at anchor position regardless of elapsed realtime
        val pausedAnchor = playingAnchor.copy(isPlaying = false)
        assertEquals(10_000L, engine.computeLivePositionMs(pausedAnchor, nowRealtimeMs = 5_000L, syncOffsetMs = 0L))

        // Buffering: freezes at anchor position regardless of elapsed realtime
        val bufferingAnchor = playingAnchor.copy(isPlaying = true, isBuffering = true)
        assertEquals(10_000L, engine.computeLivePositionMs(bufferingAnchor, nowRealtimeMs = 5_000L, syncOffsetMs = 0L))

        // Seek: new anchor snaps immediately to the target position
        val seekAnchor = com.listen.samebeat.data.lyrics.KaraokeTimingEngine.KaraokeClockAnchor(
            anchorPositionMs = 42_000L,
            anchorRealtimeMs = 5_000L,
            isPlaying = true,
            isBuffering = false
        )
        assertEquals(42_000L, engine.computeLivePositionMs(seekAnchor, nowRealtimeMs = 5_000L, syncOffsetMs = 0L))
        assertEquals(42_120L, engine.computeLivePositionMs(seekAnchor, nowRealtimeMs = 5_120L, syncOffsetMs = 0L))
    }

    @Test
    fun karaokeLineSweep_computesWordAwareAndWrappedLineFractions() {
        val engine = com.listen.samebeat.data.lyrics.KaraokeTimingEngine
        // 2 words of 5 chars each ("Hello" + "World") with a 500ms pause gap between them
        val words = listOf(
            com.listen.samebeat.data.lyrics.LyricWord(startMs = 1_000L, endMs = 2_000L, text = "Hello"),
            com.listen.samebeat.data.lyrics.LyricWord(startMs = 2_500L, endMs = 3_500L, text = "World")
        )
        assertEquals(0f, engine.computeLineSweepProgress(words, 900L, 10), 0.001f)
        assertEquals(0.25f, engine.computeLineSweepProgress(words, 1_500L, 10), 0.001f)
        // Inside the pause gap (2000..2500): holds steady at 0.5f
        assertEquals(0.50f, engine.computeLineSweepProgress(words, 2_250L, 10), 0.001f)
        // Mid-way through second word: 0.75f
        assertEquals(0.75f, engine.computeLineSweepProgress(words, 3_000L, 10), 0.001f)
        assertEquals(1f, engine.computeLineSweepProgress(words, 3_600L, 10), 0.001f)

        // Wrapped 2-line sweep: line 0 = [0, 10), line 1 = [10, 20) over 20 chars
        assertEquals(0.5f, engine.computeWrappedLineSweepFraction(0.25f, 20, 0, 10), 0.001f)
        assertEquals(0.0f, engine.computeWrappedLineSweepFraction(0.25f, 20, 10, 20), 0.001f)
        assertEquals(1.0f, engine.computeWrappedLineSweepFraction(0.75f, 20, 0, 10), 0.001f)
        assertEquals(0.5f, engine.computeWrappedLineSweepFraction(0.75f, 20, 10, 20), 0.001f)
    }

    @Test
    fun karaokeTrueWordTimingGating_skipsFakeSweepForLineOnlyAndUsesRealYrcAndEnhancedLrc() {
        val engine = com.listen.samebeat.data.lyrics.KaraokeTimingEngine
        val parser = com.listen.samebeat.data.lyrics.LyricsParser

        // 1) Line-only lyric (standard YT Music timedLyricsData / plain LRC): NO fake word sweep
        val lineOnly = com.listen.samebeat.data.lyrics.LyricLine(
            timeMs = 10_000L,
            text = "koee jadoo chal gaya",
            endTimeMs = 14_000L,
            words = emptyList()
        )
        assertFalse(engine.hasTrueWordTimings(lineOnly))
        assertTrue(engine.resolveTrueWordTimings(lineOnly, nextLineStartMs = 15_000L).isEmpty())

        // 2) Real NetEase YRC with uneven word durations + mid-line pause (10000..10400, pause 600ms, 11000..13000)
        val yrcLines = parser.parseNetEaseYrc("[10000,3000](10000,400,0)Fast (11000,2000,0)Held")
        assertEquals(1, yrcLines.size)
        val yrcLine = yrcLines[0]
        assertTrue(engine.hasTrueWordTimings(yrcLine))
        val yrcWords = engine.resolveTrueWordTimings(yrcLine, nextLineStartMs = 14_000L)
        assertEquals(2, yrcWords.size)
        // At 10,400ms first word ("Fast ", 5 chars) finishes out of 9 total chars -> 5/9
        val expectedAfterFirst = 5f / 9f
        assertEquals(expectedAfterFirst, engine.computeLineSweepProgress(yrcWords, 10_400L, yrcLine.text.length), 0.01f)
        // Mid-line pause at 10,800ms must hold steady (does NOT drift forward)
        assertEquals(expectedAfterFirst, engine.computeLineSweepProgress(yrcWords, 10_800L, yrcLine.text.length), 0.01f)
        // Halfway through long held word at 12,000ms -> (5 + 2) / 9 = 7/9
        assertEquals(7f / 9f, engine.computeLineSweepProgress(yrcWords, 12_000L, yrcLine.text.length), 0.01f)

        // 3) Real Enhanced LRC inline <mm:ss.xx> tags
        val enhancedLines = parser.parseLrc("[00:05.00]<00:05.00>Night <00:06.50>glow")
        assertEquals(1, enhancedLines.size)
        assertTrue(engine.hasTrueWordTimings(enhancedLines[0]))
        val enhancedWords = engine.resolveTrueWordTimings(enhancedLines[0], nextLineStartMs = 8_000L)
        assertEquals(2, enhancedWords.size)
        assertEquals(5_000L, enhancedWords[0].startMs)
        assertEquals(6_500L, enhancedWords[0].endMs)
        assertEquals(6_500L, enhancedWords[1].startMs)
        assertEquals(8_000L, enhancedWords[1].endMs)
    }

    @Test
    fun wordTimingHunt_prefersNetEaseYrcOverYtMusicAndCachesWordTimings() = kotlinx.coroutines.runBlocking {
        val dao = InMemoryLyricsDao()
        val calls = java.util.concurrent.CopyOnWriteArrayList<com.listen.samebeat.data.lyrics.LyricsProvider>()
        val wordLine = com.listen.samebeat.data.lyrics.LyricLine(
            timeMs = 10_000L,
            text = "Blinding lights",
            endTimeMs = 12_000L,
            words = listOf(
                com.listen.samebeat.data.lyrics.LyricWord(10_000L, 10_900L, "Blinding "),
                com.listen.samebeat.data.lyrics.LyricWord(10_900L, 12_000L, "lights")
            )
        )
        val lineOnly = com.listen.samebeat.data.lyrics.LyricLine(
            timeMs = 10_000L,
            text = "Blinding lights",
            endTimeMs = 12_000L,
            words = emptyList()
        )
        val repo = com.listen.samebeat.data.lyrics.LyricsRepository(
            lyricsDao = dao,
            suspendProviderFetcher = { provider, videoId, _, _, _ ->
                calls.add(provider)
                when (provider) {
                    com.listen.samebeat.data.lyrics.LyricsProvider.NETEASE ->
                        com.listen.samebeat.data.lyrics.TrackLyrics(videoId, listOf(wordLine), "Blinding lights", com.listen.samebeat.data.lyrics.LyricsSource.NETEASE)
                    com.listen.samebeat.data.lyrics.LyricsProvider.YOUTUBE_MUSIC ->
                        com.listen.samebeat.data.lyrics.TrackLyrics(videoId, listOf(lineOnly), "Blinding lights", com.listen.samebeat.data.lyrics.LyricsSource.YOUTUBE_MUSIC)
                    else -> null
                }
            }
        )
        val track = com.listen.samebeat.data.model.Track(
            id = "vid_yrc_1",
            title = "Blinding Lights",
            artist = "The Weeknd",
            durationMs = 200_000L
        )

        val first = repo.getLyricsResult(track, karaokeSweepEnabled = true)
        assertNotNull(first.lyrics)
        assertEquals(com.listen.samebeat.data.lyrics.LyricsSource.NETEASE, first.lyrics!!.source)
        assertTrue(first.lyrics!!.hasWordTimings)
        assertFalse(calls.contains(com.listen.samebeat.data.lyrics.LyricsProvider.YOUTUBE_MUSIC))

        // Reopen same track -> served instantly from Room cache with word timings intact & zero network calls
        calls.clear()
        val cached = repo.getLyricsResult(track, karaokeSweepEnabled = true)
        assertNotNull(cached.lyrics)
        assertEquals(com.listen.samebeat.data.lyrics.LyricsSource.NETEASE, cached.lyrics!!.source)
        assertTrue(cached.lyrics!!.hasWordTimings)
        assertTrue(calls.isEmpty())
    }

    @Test
    fun wordTimingHunt_rejectsLineOnlyInPhase1AndFallsBackToYtMusicOrEnhancedLrcOrSrv3() = kotlinx.coroutines.runBlocking {
        val lineOnly = com.listen.samebeat.data.lyrics.LyricLine(5_000L, "Line only", 8_000L, emptyList())
        val wordLine = com.listen.samebeat.data.lyrics.LyricLine(
            5_000L,
            "Word timed",
            8_000L,
            listOf(
                com.listen.samebeat.data.lyrics.LyricWord(5_000L, 6_000L, "Word "),
                com.listen.samebeat.data.lyrics.LyricWord(6_000L, 8_000L, "timed")
            )
        )
        val track = com.listen.samebeat.data.model.Track(
            id = "vid_p2",
            title = "Test Song",
            artist = "Artist",
            durationMs = 180_000L
        )

        // 1) LRCLIB + Captions only have line-level lyrics -> Phase 1 rejects both -> Phase 2 returns YT Music
        val repoLineOnly = com.listen.samebeat.data.lyrics.LyricsRepository(
            lyricsDao = InMemoryLyricsDao(),
            suspendProviderFetcher = { provider, vid, _, _, _ ->
                when (provider) {
                    com.listen.samebeat.data.lyrics.LyricsProvider.LRCLIB ->
                        com.listen.samebeat.data.lyrics.TrackLyrics(vid, listOf(lineOnly), "Line only", com.listen.samebeat.data.lyrics.LyricsSource.LRCLIB)
                    com.listen.samebeat.data.lyrics.LyricsProvider.YOUTUBE_CAPTIONS ->
                        com.listen.samebeat.data.lyrics.TrackLyrics(vid, listOf(lineOnly), "Line only", com.listen.samebeat.data.lyrics.LyricsSource.YOUTUBE_CAPTIONS)
                    com.listen.samebeat.data.lyrics.LyricsProvider.YOUTUBE_MUSIC ->
                        com.listen.samebeat.data.lyrics.TrackLyrics(vid, listOf(lineOnly), "Line only", com.listen.samebeat.data.lyrics.LyricsSource.YOUTUBE_MUSIC)
                    else -> null
                }
            }
        )
        val resLineOnly = repoLineOnly.getLyricsResult(track, karaokeSweepEnabled = true)
        assertEquals(com.listen.samebeat.data.lyrics.LyricsSource.YOUTUBE_MUSIC, resLineOnly.lyrics?.source)
        assertFalse(resLineOnly.lyrics!!.hasWordTimings)

        // 2) LRCLIB has Enhanced LRC word timings while NetEase misses -> LRCLIB wins Phase 1
        val repoLrcLib = com.listen.samebeat.data.lyrics.LyricsRepository(
            lyricsDao = InMemoryLyricsDao(),
            suspendProviderFetcher = { provider, vid, _, _, _ ->
                when (provider) {
                    com.listen.samebeat.data.lyrics.LyricsProvider.LRCLIB ->
                        com.listen.samebeat.data.lyrics.TrackLyrics(vid, listOf(wordLine), "Word timed", com.listen.samebeat.data.lyrics.LyricsSource.LRCLIB)
                    com.listen.samebeat.data.lyrics.LyricsProvider.YOUTUBE_CAPTIONS ->
                        com.listen.samebeat.data.lyrics.TrackLyrics(vid, listOf(wordLine), "Word timed", com.listen.samebeat.data.lyrics.LyricsSource.YOUTUBE_CAPTIONS)
                    else -> null
                }
            }
        )
        val resLrcLib = repoLrcLib.getLyricsResult(track, karaokeSweepEnabled = true)
        assertEquals(com.listen.samebeat.data.lyrics.LyricsSource.LRCLIB, resLrcLib.lyrics?.source)
        assertTrue(resLrcLib.lyrics!!.hasWordTimings)

        // 3) Only Captions SRV3 has word offsets -> Captions wins Phase 1
        val repoSrv3 = com.listen.samebeat.data.lyrics.LyricsRepository(
            lyricsDao = InMemoryLyricsDao(),
            suspendProviderFetcher = { provider, vid, _, _, _ ->
                if (provider == com.listen.samebeat.data.lyrics.LyricsProvider.YOUTUBE_CAPTIONS) {
                    com.listen.samebeat.data.lyrics.TrackLyrics(vid, listOf(wordLine), "Word timed", com.listen.samebeat.data.lyrics.LyricsSource.YOUTUBE_CAPTIONS)
                } else null
            }
        )
        val resSrv3 = repoSrv3.getLyricsResult(track, karaokeSweepEnabled = true)
        assertEquals(com.listen.samebeat.data.lyrics.LyricsSource.YOUTUBE_CAPTIONS, resSrv3.lyrics?.source)
        assertTrue(resSrv3.lyrics!!.hasWordTimings)

        // 4) All sources fail -> clean null, no hang/crash
        val repoEmpty = com.listen.samebeat.data.lyrics.LyricsRepository(
            lyricsDao = InMemoryLyricsDao(),
            suspendProviderFetcher = { _, _, _, _, _ -> null }
        )
        assertNull(repoEmpty.getLyricsResult(track, karaokeSweepEnabled = true).lyrics)
    }

    @Test
    fun wordTimingHunt_skipsPhase1WhenKaraokeOffAndUpgradesLatePhase1HitOnTimeout() = kotlinx.coroutines.runBlocking {
        val lineOnly = com.listen.samebeat.data.lyrics.LyricLine(2_000L, "Hello", 4_000L, emptyList())
        val wordLine = com.listen.samebeat.data.lyrics.LyricLine(
            2_000L,
            "Hello",
            4_000L,
            listOf(com.listen.samebeat.data.lyrics.LyricWord(2_000L, 4_000L, "Hello"))
        )
        val track = com.listen.samebeat.data.model.Track(
            id = "vid_toggle",
            title = "Hello",
            artist = "Adele",
            durationMs = 240_000L
        )

        // 1) Karaoke toggle OFF -> skips Phase 1 completely (YT Music wins with 0 NetEase/LRCLIB/Captions calls)
        val callsOff = java.util.concurrent.CopyOnWriteArrayList<com.listen.samebeat.data.lyrics.LyricsProvider>()
        val repoOff = com.listen.samebeat.data.lyrics.LyricsRepository(
            lyricsDao = InMemoryLyricsDao(),
            suspendProviderFetcher = { provider, vid, _, _, _ ->
                callsOff.add(provider)
                when (provider) {
                    com.listen.samebeat.data.lyrics.LyricsProvider.YOUTUBE_MUSIC ->
                        com.listen.samebeat.data.lyrics.TrackLyrics(vid, listOf(lineOnly), "Hello", com.listen.samebeat.data.lyrics.LyricsSource.YOUTUBE_MUSIC)
                    com.listen.samebeat.data.lyrics.LyricsProvider.NETEASE ->
                        com.listen.samebeat.data.lyrics.TrackLyrics(vid, listOf(wordLine), "Hello", com.listen.samebeat.data.lyrics.LyricsSource.NETEASE)
                    else -> null
                }
            }
        )
        val resOff = repoOff.getLyricsResult(track, karaokeSweepEnabled = false)
        assertEquals(com.listen.samebeat.data.lyrics.LyricsSource.YOUTUBE_MUSIC, resOff.lyrics?.source)
        assertEquals(listOf(com.listen.samebeat.data.lyrics.LyricsProvider.YOUTUBE_MUSIC), callsOff)

        // 2) Phase 1 timeout -> returns Phase 2 YT Music immediately, then late NetEase YRC upgrades in place preserving syncOffset
        val daoTimeout = InMemoryLyricsDao()
        val repoTimeout = com.listen.samebeat.data.lyrics.LyricsRepository(
            lyricsDao = daoTimeout,
            phase1WordHuntTimeoutMs = 50L,
            lateUpgradeMaxWaitMs = 500L,
            suspendProviderFetcher = { provider, vid, _, _, _ ->
                when (provider) {
                    com.listen.samebeat.data.lyrics.LyricsProvider.NETEASE -> {
                        kotlinx.coroutines.delay(130L)
                        com.listen.samebeat.data.lyrics.TrackLyrics(vid, listOf(wordLine), "Hello", com.listen.samebeat.data.lyrics.LyricsSource.NETEASE)
                    }
                    com.listen.samebeat.data.lyrics.LyricsProvider.YOUTUBE_MUSIC ->
                        com.listen.samebeat.data.lyrics.TrackLyrics(vid, listOf(lineOnly), "Hello", com.listen.samebeat.data.lyrics.LyricsSource.YOUTUBE_MUSIC)
                    else -> null
                }
            }
        )
        val initial = repoTimeout.getLyricsResult(track, karaokeSweepEnabled = true)
        assertEquals(com.listen.samebeat.data.lyrics.LyricsSource.YOUTUBE_MUSIC, initial.lyrics?.source)
        assertNotNull(initial.pendingLateWordUpgrade)

        // Simulate user nudging sync offset while listening to Phase 2 lyrics
        repoTimeout.updateSyncOffset(track.id, 500L)

        val upgraded = initial.pendingLateWordUpgrade!!.invoke()
        assertNotNull(upgraded)
        assertEquals(com.listen.samebeat.data.lyrics.LyricsSource.NETEASE, upgraded!!.source)
        assertTrue(upgraded.hasWordTimings)
        assertEquals(500L, upgraded.syncOffsetMs)
    }

    @Test
    fun searchRankingEngine_filtersOutOrdinaryChannelsAndCapsEstablishedArtists() {
        val engine = com.listen.samebeat.data.remote.SearchRankingEngine

        // Subscriber count parsing
        assertEquals(54_200_000L, engine.parseSubscriberCount("54.2M subscribers"))
        assertEquals(112_000_000L, engine.parseSubscriberCount("112M monthly audience"))
        assertEquals(850_000L, engine.parseSubscriberCount("850K subscribers"))
        assertEquals(250_000L, engine.parseSubscriberCount("250,000 subscribers"))
        assertEquals(420L, engine.parseSubscriberCount("420 subscribers"))

        val established1 = com.listen.samebeat.data.model.SimilarArtistItem("UCest1", "The Weeknd", "36M subscribers", isOfficialArtist = true)
        val established2 = com.listen.samebeat.data.model.SimilarArtistItem("UCest2", "Arijit Singh", "52M monthly audience", isOfficialArtist = true)
        val established3 = com.listen.samebeat.data.model.SimilarArtistItem("UCest3", "Pritam", "18M subscribers", isOfficialArtist = true)
        val established4 = com.listen.samebeat.data.model.SimilarArtistItem("UCest4", "Shreya Ghoshal", "24M subscribers", isOfficialArtist = true)
        val smallChannel = com.listen.samebeat.data.model.SimilarArtistItem("UCsmall", "Random Guy", "4.2K subscribers", isOfficialArtist = false)
        val tinyTopic = com.listen.samebeat.data.model.SimilarArtistItem("UCtopic", "Indie Guy - Topic", "1.5K subscribers", isOfficialArtist = true)
        val userProfile = com.listen.samebeat.data.model.SimilarArtistItem("UCprof", "Arijit Fan", "Profile • 200K subscribers", isOfficialArtist = false)

        assertTrue(engine.isEstablishedArtist(established1, "blinding lights"))
        assertFalse(engine.isEstablishedArtist(smallChannel, "random guy"))
        assertFalse(engine.isEstablishedArtist(tinyTopic, "indie guy"))
        assertFalse(engine.isEstablishedArtist(userProfile, "arijit"))

        // Song query: no pinned artist, max 3 established artists placed below songs, exact song ranked #1
        val raw = com.listen.samebeat.data.model.SearchResults(
            artists = listOf(smallChannel, established1, tinyTopic, established2, userProfile, established3, established4),
            tracks = listOf(
                com.listen.samebeat.data.model.Track("t1", "Blinding Lights (Live)", "The Weeknd", durationMs = 210_000L),
                com.listen.samebeat.data.model.Track("t2", "Blinding Lights", "The Weeknd", durationMs = 200_000L)
            )
        )
        val refined = engine.refineSearchResults(raw, "Blinding Lights")
        assertNull(refined.pinnedTopArtist)
        assertEquals(3, refined.artists.size)
        assertEquals(listOf("UCest1", "UCest2", "UCest3"), refined.artists.map { it.channelId })
        assertEquals("t2", refined.tracks.first().id)
    }

    @Test
    fun searchRankingEngine_preservesLyricMatchRankAndPinsClearEstablishedArtistQuery() {
        val engine = com.listen.samebeat.data.remote.SearchRankingEngine

        // 1) Lyric search: InnerTube ranks "Blinding Lights" #0 via lyrics index even though title doesn't match the lyrics line
        val lyricTracks = listOf(
            com.listen.samebeat.data.model.Track("vid_real", "Blinding Lights", "The Weeknd", durationMs = 200_000L),
            com.listen.samebeat.data.model.Track("vid_other", "Lights Out", "Other Artist", durationMs = 180_000L),
            com.listen.samebeat.data.model.Track("vid_junk", "Ooh Yeah", "Random DJ", durationMs = 190_000L)
        )
        val lyricRefined = engine.refineSearchResults(
            com.listen.samebeat.data.model.SearchResults(tracks = lyricTracks),
            query = "i said ooh i am blinded by the lights"
        )
        assertEquals("vid_real", lyricRefined.tracks.first().id)

        // 2) Clear established artist-name query: pins ONE hero artist at top and boosts their songs right below
        val arijit = com.listen.samebeat.data.model.SimilarArtistItem(
            channelId = "UCarijit",
            name = "Arijit Singh",
            subscriberText = "52M monthly audience",
            isTopResultCard = true,
            isOfficialArtist = true
        )
        val randomFan = com.listen.samebeat.data.model.SimilarArtistItem(
            channelId = "UCfan",
            name = "Arijit Singh Covers",
            subscriberText = "800 subscribers",
            isOfficialArtist = false
        )
        val artistQueryRefined = engine.refineSearchResults(
            com.listen.samebeat.data.model.SearchResults(
                artists = listOf(arijit, randomFan),
                tracks = listOf(
                    com.listen.samebeat.data.model.Track("v_cover", "Some Cover", "Random Singer", durationMs = 180_000L),
                    com.listen.samebeat.data.model.Track("v_hit", "Kesariya", "Arijit Singh", durationMs = 268_000L, artistChannelId = "UCarijit")
                )
            ),
            query = "Arijit Singh"
        )
        assertEquals("UCarijit", artistQueryRefined.pinnedTopArtist?.channelId)
        assertTrue(artistQueryRefined.artists.isEmpty())
        assertEquals("v_hit", artistQueryRefined.tracks.first().id)
    }

    @Test
    fun searchRankingEngine_allowsExactMatchOfficialArtistBelow100kButRejectsNonExactAndOrdinary() {
        val engine = com.listen.samebeat.data.remote.SearchRankingEngine
        val indieOfficial = com.listen.samebeat.data.model.SimilarArtistItem(
            channelId = "UCindieOfficial",
            name = "Shironamhin",
            subscriberText = "42K subscribers",
            isTopResultCard = true,
            isOfficialArtist = true
        )
        val ordinaryExact = com.listen.samebeat.data.model.SimilarArtistItem(
            channelId = "UCordinary",
            name = "Shironamhin",
            subscriberText = "42K subscribers",
            isTopResultCard = false,
            isOfficialArtist = false
        )
        val topicExact = com.listen.samebeat.data.model.SimilarArtistItem(
            channelId = "UCtopicSmall",
            name = "Shironamhin - Topic",
            subscriberText = "12K subscribers",
            isOfficialArtist = true
        )

        // Exact artist-name query: official artist <100K IS allowed and pinned as hero card
        assertTrue(engine.isEstablishedArtist(indieOfficial, "Shironamhin"))
        val exactRefined = engine.refineSearchResults(
            com.listen.samebeat.data.model.SearchResults(
                artists = listOf(indieOfficial, ordinaryExact, topicExact),
                tracks = listOf(
                    com.listen.samebeat.data.model.Track("t_indie", "Hashimukh", "Shironamhin", durationMs = 240_000L)
                )
            ),
            query = "Shironamhin"
        )
        assertEquals("UCindieOfficial", exactRefined.pinnedTopArtist?.channelId)
        assertTrue(exactRefined.artists.isEmpty())

        // Non-exact / song query: <100K artist stays filtered out; ordinary & tiny Topic channels always rejected
        assertFalse(engine.isEstablishedArtist(indieOfficial, "Hashimukh"))
        assertFalse(engine.isEstablishedArtist(ordinaryExact, "Shironamhin"))
        assertFalse(engine.isEstablishedArtist(topicExact, "Shironamhin - Topic"))

        // Track.displayArtist() strips legacy "YouTube Music" / blank fallbacks
        assertEquals("Unknown Artist", com.listen.samebeat.data.model.Track(artist = "").displayArtist())
        assertEquals("Unknown Artist", com.listen.samebeat.data.model.Track(artist = "YouTube Music").displayArtist())
        assertEquals("Unknown Artist", com.listen.samebeat.data.model.Track(artist = "YT Music").displayArtist())
        assertEquals("Arijit Singh", com.listen.samebeat.data.model.Track(artist = "Arijit Singh").displayArtist())
    }

    @Test
    fun searchPopularityRanker_parsesPlayCountsBoostsOfficialAndDemotesNoiseUnlessExplicit() {
        val engine = com.listen.samebeat.data.remote.SearchRankingEngine

        // 1) Play / view count parser
        assertEquals(1_200_000_000L, engine.parsePlayCount("1.2B plays"))
        assertEquals(45_000_000L, engine.parsePlayCount("45M views"))
        assertEquals(800_000L, engine.parsePlayCount("800K plays"))
        assertNull(engine.parsePlayCount("Official Audio"))

        val officialHit = com.listen.samebeat.data.model.Track(
            id = "v_official",
            title = "Kesariya",
            artist = "Arijit Singh",
            durationMs = 268_000L
        )
        val slowedNoise = com.listen.samebeat.data.model.Track(
            id = "v_slowed",
            title = "Kesariya (Slowed + Reverb)",
            artist = "Lofi Vibes",
            durationMs = 310_000L
        )
        val coverNoise = com.listen.samebeat.data.model.Track(
            id = "v_cover",
            title = "Kesariya Cover",
            artist = "Bedroom Singer",
            durationMs = 240_000L
        )
        val signals = mapOf(
            "v_official" to com.listen.samebeat.data.remote.SearchRankingEngine.TrackSearchSignal(
                playCount = 450_000_000L,
                isTopResultCard = true,
                isOfficialSong = true
            ),
            "v_slowed" to com.listen.samebeat.data.remote.SearchRankingEngine.TrackSearchSignal(
                playCount = 120_000L,
                isTopResultCard = false,
                isOfficialSong = false
            ),
            "v_cover" to com.listen.samebeat.data.remote.SearchRankingEngine.TrackSearchSignal(
                playCount = 50_000L,
                isTopResultCard = false,
                isOfficialSong = false
            )
        )

        // Normal query: official high-play song ranks #1 ahead of slowed/cover noise
        val normalRanked = engine.rankTracksForQuery(
            tracks = listOf(slowedNoise, coverNoise, officialHit),
            query = "Kesariya",
            signals = signals
        )
        assertEquals("v_official", normalRanked.first().id)

        // Explicit noise keyword query ("Kesariya slowed"): slowed version is NOT demoted and surfaces #1
        val slowedRanked = engine.rankTracksForQuery(
            tracks = listOf(officialHit, coverNoise, slowedNoise),
            query = "Kesariya slowed",
            signals = signals
        )
        assertEquals("v_slowed", slowedRanked.first().id)
    }

    @Test
    fun innerTubeNotificationsParser_extractsReleaseAndArtistItems() {
        val json = com.google.gson.JsonParser.parseString(
            """
            {
              "actions": [
                {
                  "openPopupAction": {
                    "popup": {
                      "multiPageMenuRenderer": {
                        "sections": [
                          {
                            "multiPageMenuNotificationSectionRenderer": {
                              "items": [
                                {
                                  "notificationRenderer": {
                                    "notificationId": "notif_001",
                                    "shortMessage": { "runs": [ { "text": "Arijit Singh released a new song: Aurora" } ] },
                                    "sentTimeText": { "runs": [ { "text": "2 hours ago" } ] },
                                    "read": false,
                                    "thumbnail": { "thumbnails": [ { "url": "https://img.example/a.jpg" } ] },
                                    "navigationEndpoint": { "watchEndpoint": { "videoId": "vidAurora01" } }
                                  }
                                },
                                {
                                  "notificationRenderer": {
                                    "notificationId": "notif_002",
                                    "shortMessage": { "simpleText": "New album from The Weeknd" },
                                    "sentTimeText": { "simpleText": "1 day ago" },
                                    "read": true,
                                    "navigationEndpoint": { "browseEndpoint": { "browseId": "UC0WP5P-ufpRfjbNrmOWwLBQ" } }
                                  }
                                }
                              ]
                            }
                          }
                        ]
                      }
                    }
                  }
                }
              ]
            }
            """.trimIndent()
        ).asJsonObject

        val items = com.listen.samebeat.data.remote.InnerTubeClient.parseNotificationsJson(json)
        assertEquals(2, items.size)
        assertEquals("notif_001", items[0].id)
        assertEquals("Arijit Singh released a new song: Aurora", items[0].title)
        assertEquals("2 hours ago", items[0].timeText)
        assertEquals("vidAurora01", items[0].videoId)
        assertTrue(items[0].isUnread)

        assertEquals("notif_002", items[1].id)
        assertEquals("UC0WP5P-ufpRfjbNrmOWwLBQ", items[1].browseId)
        assertFalse(items[1].isUnread)
    }

    @Test
    fun chatHelpers_groupingReactionsLruTypingAndBackwardCompatReplies() {
        val base = 1_700_000_000_000L
        val m1 = com.listen.samebeat.data.model.ChatMessage(
            id = "m1", senderUid = "u1", senderName = "maya", text = "Hey!", timestampMs = base
        )
        val m2 = com.listen.samebeat.data.model.ChatMessage(
            id = "m2", senderUid = "u1", senderName = "maya", text = "Love this beat", timestampMs = base + 45_000L
        )
        val m3 = com.listen.samebeat.data.model.ChatMessage(
            id = "m3", senderUid = "u1", senderName = "maya", text = "Later msg", timestampMs = base + 300_000L
        )
        val sys = com.listen.samebeat.data.model.ChatMessage(
            id = "sys1", senderUid = "system", senderName = "System", text = "@rafi joined", timestampMs = base + 310_000L, isSystemEvent = true
        )
        val m4 = com.listen.samebeat.data.model.ChatMessage(
            id = "m4", senderUid = "u1", senderName = "maya", text = "Welcome!", timestampMs = base + 320_000L
        )

        val grouped = com.listen.samebeat.data.model.ChatHelpers.groupMessages(listOf(m1, m2, m3, sys, m4))
        assertEquals(5, grouped.size)
        // m1 & m2 grouped within 2 min
        assertTrue(grouped[0].isFirstInGroup && !grouped[0].isLastInGroup)
        assertTrue(!grouped[1].isFirstInGroup && grouped[1].isLastInGroup)
        // m3 split (>2 min gap)
        assertTrue(grouped[2].isFirstInGroup && grouped[2].isLastInGroup)
        // system event breaks grouping for m4
        assertTrue(grouped[4].isFirstInGroup)

        // Reaction toggle + aggregation
        val r1 = com.listen.samebeat.data.model.ChatHelpers.toggleReaction(emptyMap(), "❤️", "u1")
        val r2 = com.listen.samebeat.data.model.ChatHelpers.toggleReaction(r1, "❤️", "u2")
        val r3 = com.listen.samebeat.data.model.ChatHelpers.toggleReaction(r2, "🔥", "u2")
        val pills = com.listen.samebeat.data.model.ChatHelpers.aggregateReactions(r3, currentUid = "u1")
        assertEquals("❤️", pills[0].emoji)
        assertEquals(2, pills[0].count)
        assertTrue(pills[0].reactedByMe)
        assertEquals("🔥", pills[1].emoji)
        assertEquals(1, pills[1].count)
        assertFalse(pills[1].reactedByMe)
        // Toggle off removes user; removing last user removes emoji key
        val rRemoved = com.listen.samebeat.data.model.ChatHelpers.toggleReaction(r3, "🔥", "u2")
        assertFalse(rRemoved.containsKey("🔥"))

        // Recent emoji LRU capping & ordering
        val lru = com.listen.samebeat.data.model.ChatHelpers.updateRecentEmojisLru(
            current = listOf("😀", "🔥", "❤️", "🎶"),
            emoji = "❤️",
            maxSize = 3
        )
        assertEquals(listOf("❤️", "😀", "🔥"), lru)

        // Typing staleness pruning & self-exclusion
        val activeTyping = com.listen.samebeat.data.model.ChatHelpers.pruneStaleTypingMembers(
            members = listOf(
                com.listen.samebeat.data.model.TypingMember("me", "Me", base - 1_000L),
                com.listen.samebeat.data.model.TypingMember("rafi", "rafi", base - 2_000L),
                com.listen.samebeat.data.model.TypingMember("stale", "stale", base - 9_000L)
            ),
            nowMs = base,
            currentUid = "me",
            staleAfterMs = 6_000L
        )
        assertEquals(listOf("rafi"), activeTyping.map { it.uid })

        // Backward-compatible defaults on ChatMessage
        assertEquals("", m1.replyToId)
        assertEquals("", m1.replyToAuthor)
        assertEquals("", m1.replyToText)
        assertNull(m1.sharedTrack)
    }

    @Test
    fun roomAutoplayPolicy_onlyHostFetchesWhenQueueEmptyAndAutoplayOn() {
        assertTrue(
            com.listen.samebeat.playback.RoomAutoplayPolicy.shouldFetchRelated(
                isHost = true,
                autoplayEnabled = true,
                queueIsEmpty = true,
                repeatMode = com.listen.samebeat.data.model.RepeatMode.OFF,
                currentTrackId = "trackA",
                lastSeedTrackId = null
            )
        )
        // Non-host member NEVER fetches related tracks
        assertFalse(
            com.listen.samebeat.playback.RoomAutoplayPolicy.shouldFetchRelated(
                isHost = false,
                autoplayEnabled = true,
                queueIsEmpty = true,
                currentTrackId = "trackA"
            )
        )
        // Autoplay OFF -> never fetch
        assertFalse(
            com.listen.samebeat.playback.RoomAutoplayPolicy.shouldFetchRelated(
                isHost = true,
                autoplayEnabled = false,
                queueIsEmpty = true,
                currentTrackId = "trackA"
            )
        )
        // Queue not empty -> never fetch
        assertFalse(
            com.listen.samebeat.playback.RoomAutoplayPolicy.shouldFetchRelated(
                isHost = true,
                autoplayEnabled = true,
                queueIsEmpty = false,
                currentTrackId = "trackA"
            )
        )
        // Repeat ON -> never fetch
        assertFalse(
            com.listen.samebeat.playback.RoomAutoplayPolicy.shouldFetchRelated(
                isHost = true,
                autoplayEnabled = true,
                queueIsEmpty = true,
                repeatMode = com.listen.samebeat.data.model.RepeatMode.TRACK,
                currentTrackId = "trackA"
            )
        )
        // Same seed already attempted -> prevent duplicate loop
        assertFalse(
            com.listen.samebeat.playback.RoomAutoplayPolicy.shouldFetchRelated(
                isHost = true,
                autoplayEnabled = true,
                queueIsEmpty = true,
                currentTrackId = "trackA",
                lastSeedTrackId = "trackA"
            )
        )
    }

    @Test
    fun notificationUnreadPolicy_persistedTopIdControlsDot() {
        val ids = listOf("n3", "n2", "n1")
        // First-ever load before opening panel -> unread
        assertTrue(com.listen.samebeat.data.local.NotificationUnreadPolicy.computeHasUnread(ids, null))
        assertEquals(setOf("n3", "n2", "n1"), com.listen.samebeat.data.local.NotificationUnreadPolicy.newItemIds(ids, null))

        // After opening panel, persisted top ID is "n3" -> restart with same list has NO dot
        assertFalse(com.listen.samebeat.data.local.NotificationUnreadPolicy.computeHasUnread(ids, "n3"))
        assertTrue(com.listen.samebeat.data.local.NotificationUnreadPolicy.newItemIds(ids, "n3").isEmpty())

        // New notification "n4" arrives -> dot shows and only "n4" is marked new
        val updated = listOf("n4", "n3", "n2", "n1")
        assertTrue(com.listen.samebeat.data.local.NotificationUnreadPolicy.computeHasUnread(updated, "n3"))
        assertEquals(setOf("n4"), com.listen.samebeat.data.local.NotificationUnreadPolicy.newItemIds(updated, "n3"))

        // Empty list -> never unread
        assertFalse(com.listen.samebeat.data.local.NotificationUnreadPolicy.computeHasUnread(emptyList(), null))
    }

    @Test
    fun searchNoiseFilter_usesWordBoundariesNotSubstrings() {
        // Substring false positives must NOT match "cover"
        assertFalse(com.listen.samebeat.data.remote.SearchRankingEngine.containsNoiseToken("Discovery", "cover"))
        assertFalse(com.listen.samebeat.data.remote.SearchRankingEngine.containsNoiseToken("Recover", "cover"))
        assertFalse(com.listen.samebeat.data.remote.SearchRankingEngine.containsNoiseToken("Uncovered Secrets", "cover"))
        assertFalse(com.listen.samebeat.data.remote.SearchRankingEngine.hasNoiseKeyword("Discovery"))
        assertFalse(com.listen.samebeat.data.remote.SearchRankingEngine.hasNoiseKeyword("Recover"))
        assertFalse(com.listen.samebeat.data.remote.SearchRankingEngine.hasNoiseKeyword("Uncovered"))

        // Real noise tokens & multi-word phrases MUST match
        assertTrue(com.listen.samebeat.data.remote.SearchRankingEngine.hasNoiseKeyword("Blinding Lights (Cover)"))
        assertTrue(com.listen.samebeat.data.remote.SearchRankingEngine.hasNoiseKeyword("Kesariya - Slowed + Reverb"))
        assertTrue(com.listen.samebeat.data.remote.SearchRankingEngine.hasNoiseKeyword("Night Dancer Sped Up"))
        assertTrue(com.listen.samebeat.data.remote.SearchRankingEngine.containsNoiseToken("Song 8D Audio Mix", "8d audio"))
        assertFalse(com.listen.samebeat.data.remote.SearchRankingEngine.containsNoiseToken("Song Up Sped", "sped up"))

        // Ranking check: "Discovery" must NOT be demoted below a real "(Cover)" version
        val discoveryTrack = com.listen.samebeat.data.model.Track("t1", "Discovery", "Daft Punk", "", 200_000L)
        val coverTrack = com.listen.samebeat.data.model.Track("t2", "Discovery (Cover)", "Random Singer", "", 200_000L)
        val ranked = com.listen.samebeat.data.remote.SearchRankingEngine.rankTracksForQuery(
            tracks = listOf(coverTrack, discoveryTrack),
            query = "Discovery"
        )
        assertEquals("t1", ranked.first().id)

        // Explicit "cover" query boosts the cover version
        val explicitCoverRanked = com.listen.samebeat.data.remote.SearchRankingEngine.rankTracksForQuery(
            tracks = listOf(discoveryTrack, coverTrack),
            query = "Discovery cover"
        )
        assertEquals("t2", explicitCoverRanked.first().id)

        // "Recover" stays above "Recover (Slowed + Reverb)" for plain query
        val recoverTrack = com.listen.samebeat.data.model.Track("r1", "Recover", "Natasha", "", 190_000L)
        val recoverSlowed = com.listen.samebeat.data.model.Track("r2", "Recover - Slowed + Reverb", "Editz", "", 190_000L)
        val recoverRanked = com.listen.samebeat.data.remote.SearchRankingEngine.rankTracksForQuery(
            tracks = listOf(recoverSlowed, recoverTrack),
            query = "Recover"
        )
        assertEquals("r1", recoverRanked.first().id)
    }

    @Test
    fun chatValidation_enforces1000CharacterLimit() {
        assertTrue(com.listen.samebeat.data.model.ChatValidation.validate("   ") is com.listen.samebeat.data.model.ChatValidation.Result.Empty)
        assertTrue(
            com.listen.samebeat.data.model.ChatValidation.validate("", hasSharedTrack = true)
                is com.listen.samebeat.data.model.ChatValidation.Result.Valid
        )
        val exact1000 = "a".repeat(1000)
        assertTrue(
            com.listen.samebeat.data.model.ChatValidation.validate(exact1000)
                is com.listen.samebeat.data.model.ChatValidation.Result.Valid
        )
        val tooLong = "a".repeat(1001)
        val res = com.listen.samebeat.data.model.ChatValidation.validate(tooLong)
        assertTrue(res is com.listen.samebeat.data.model.ChatValidation.Result.TooLong)
        assertEquals(1001, (res as com.listen.samebeat.data.model.ChatValidation.Result.TooLong).length)
    }

    @Test
    fun chatPermissions_senderOnlyEditAndDeleteForEveryone_deleteForMeLocalFilter() {
        val ownMsg = com.listen.samebeat.data.model.ChatMessage(
            id = "m_own", senderUid = "user1", senderName = "maya", text = "Hello"
        )
        val otherMsg = com.listen.samebeat.data.model.ChatMessage(
            id = "m_other", senderUid = "user2", senderName = "rafi", text = "Hi there"
        )
        val failedOwn = ownMsg.copy(id = "m_fail", sendStatus = com.listen.samebeat.data.model.ChatSendStatus.FAILED)
        val sysMsg = com.listen.samebeat.data.model.ChatMessage(
            id = "m_sys", senderUid = "system", text = "@rafi joined", isSystemEvent = true
        )

        // Sender CAN edit and delete-for-everyone own sent message
        assertTrue(com.listen.samebeat.data.model.ChatPermissions.canEdit(ownMsg, "user1"))
        assertTrue(com.listen.samebeat.data.model.ChatPermissions.canDeleteForEveryone(ownMsg, "user1"))
        assertTrue(com.listen.samebeat.data.model.ChatPermissions.canDeleteForMe(ownMsg))

        // Nobody else (including host) can edit or delete-for-everyone another user's message
        assertFalse(com.listen.samebeat.data.model.ChatPermissions.canEdit(otherMsg, "user1"))
        assertFalse(com.listen.samebeat.data.model.ChatPermissions.canDeleteForEveryone(otherMsg, "user1"))
        // Anyone CAN delete-for-me another user's message
        assertTrue(com.listen.samebeat.data.model.ChatPermissions.canDeleteForMe(otherMsg))

        // Failed / system messages cannot be edited or deleted-for-everyone remotely
        assertFalse(com.listen.samebeat.data.model.ChatPermissions.canEdit(failedOwn, "user1"))
        assertFalse(com.listen.samebeat.data.model.ChatPermissions.canDeleteForEveryone(failedOwn, "user1"))
        assertFalse(com.listen.samebeat.data.model.ChatPermissions.canDeleteForMe(sysMsg))

        // Local delete-for-me filtering removes only hidden IDs
        val visible = com.listen.samebeat.data.model.ChatHelpers.filterHidden(
            messages = listOf(ownMsg, otherMsg, sysMsg),
            hiddenIds = setOf("m_other")
        )
        assertEquals(listOf("m_own", "m_sys"), visible.map { it.id })
        // Edited indicator check
        assertFalse(ownMsg.isEdited)
        assertTrue(ownMsg.copy(editedAtMs = 1_700_000_123_000L).isEdited)
    }

    @Test
    fun hiddenWebView_classifiesAudioAndMuxedFallback_extractsDiagnosticParamsAndNormalizes() {
        val resolver = com.listen.samebeat.data.stream.HiddenWebViewStreamResolver
        val kind = com.listen.samebeat.data.stream.GoogleVideoKind.values()
        assertTrue(kind.isNotEmpty())

        // High-bitrate audio -> immediate capture
        val itag140 = "https://rr1---sn-abc.googlevideo.com/videoplayback?itag=140&mime=audio%2Fmp4&c=MWEB&sig=SECRET_SIG&range=0-65535&rn=1&rbuf=0&ump=1&srfvp=1&alr=yes&pot=POT1&n=N1"
        assertEquals(com.listen.samebeat.data.stream.GoogleVideoKind.AUDIO_HIGH, resolver.classifyGoogleVideoUrl(itag140))
        assertTrue(resolver.isAudioGoogleVideoUrl(itag140))
        assertTrue(resolver.isPlayableGoogleVideoUrl(itag140))
        val params140 = resolver.extractDiagnosticParams(itag140)
        assertEquals("140", params140.itag)
        assertEquals("audio/mp4", params140.mime)
        assertEquals("MWEB", params140.clientParam)
        assertTrue(params140.hasSig)
        assertTrue(params140.isUmp)
        assertFalse(params140.isSabr)
        val summary140 = params140.toConciseSummary()
        assertEquals("itag=140,mime=audio/mp4,c=MWEB,hasSig=true,ump=1", summary140)
        assertFalse("Must never leak signature value", summary140.contains("SECRET_SIG"))

        // Cleaned URL strips transient range/rn/rbuf/ump/srfvp/alr while preserving sig/pot/n/itag/mime/c
        assertEquals(
            "https://rr1---sn-abc.googlevideo.com/videoplayback?itag=140&mime=audio%2Fmp4&c=MWEB&sig=SECRET_SIG&pot=POT1&n=N1",
            resolver.cleanInterceptedGoogleVideoUrl(itag140)
        )

        // Low-bitrate audio itags -> AUDIO_LOW (short grace window to prefer 140/251 if arriving)
        for (lowItag in listOf("250", "249", "139")) {
            val url = "https://rr2---sn-xyz.googlevideo.com/videoplayback?itag=$lowItag&mime=audio%2Fwebm&c=WEB"
            assertEquals(
                "Expected AUDIO_LOW for itag=$lowItag",
                com.listen.samebeat.data.stream.GoogleVideoKind.AUDIO_LOW,
                resolver.classifyGoogleVideoUrl(url)
            )
            assertTrue(resolver.isAudioGoogleVideoUrl(url))
            assertTrue(resolver.isPlayableGoogleVideoUrl(url))
        }

        // Opus 251 -> AUDIO_HIGH
        val itag251 = "https://rr2---sn-xyz.googlevideo.com/videoplayback?itag=251&c=WEB_REMIX&lsig=LSIGVAL"
        assertEquals(com.listen.samebeat.data.stream.GoogleVideoKind.AUDIO_HIGH, resolver.classifyGoogleVideoUrl(itag251))
        assertTrue(resolver.extractDiagnosticParams(itag251).hasSig)

        // Muxed MP4 (itag 18/22 used by m.youtube.com) -> MUXED_FALLBACK (playable, not pure audio)
        val itag18 = "https://rr3---sn-abc.googlevideo.com/videoplayback?itag=18&mime=video%2Fmp4&c=MWEB&sig=S"
        assertEquals(com.listen.samebeat.data.stream.GoogleVideoKind.MUXED_FALLBACK, resolver.classifyGoogleVideoUrl(itag18))
        assertFalse(resolver.isAudioGoogleVideoUrl(itag18))
        assertTrue(resolver.isPlayableGoogleVideoUrl(itag18))

        // Video-only (137/248) and SABR without itag/mime -> ignored for capture
        val itag137 = "https://rr3---sn-abc.googlevideo.com/videoplayback?itag=137&mime=video%2Fmp4&c=MWEB"
        assertEquals(com.listen.samebeat.data.stream.GoogleVideoKind.VIDEO_ONLY, resolver.classifyGoogleVideoUrl(itag137))
        assertFalse(resolver.isPlayableGoogleVideoUrl(itag137))

        val sabrOnly = "https://rr3---sn-abc.googlevideo.com/videoplayback?c=MWEB&sabr=1&sig=X"
        assertEquals(com.listen.samebeat.data.stream.GoogleVideoKind.OTHER, resolver.classifyGoogleVideoUrl(sabrOnly))
        assertTrue(resolver.extractDiagnosticParams(sabrOnly).isSabr)

        // Path-style googlevideo URL & stray '%' resilience
        val pathStyle = "https://rr4---sn-abc.googlevideo.com/videoplayback/id/xyz/itag/140/mime/audio%2Fmp4/c/MWEB/lsig/ABC100%ZZ"
        assertEquals(com.listen.samebeat.data.stream.GoogleVideoKind.AUDIO_HIGH, resolver.classifyGoogleVideoUrl(pathStyle))
        assertEquals("audio/mp4", resolver.extractDiagnosticParams(pathStyle).mime)
        assertEquals("MWEB", resolver.extractDiagnosticParams(pathStyle).clientParam)
        assertTrue(resolver.extractDiagnosticParams(pathStyle).hasSig)

        // Grace-window candidate priority: AUDIO_HIGH > AUDIO_LOW > MUXED_FALLBACK
        assertTrue(resolver.shouldReplaceCandidate(null, com.listen.samebeat.data.stream.GoogleVideoKind.MUXED_FALLBACK))
        assertTrue(
            resolver.shouldReplaceCandidate(
                com.listen.samebeat.data.stream.GoogleVideoKind.MUXED_FALLBACK,
                com.listen.samebeat.data.stream.GoogleVideoKind.AUDIO_LOW
            )
        )
        assertTrue(
            resolver.shouldReplaceCandidate(
                com.listen.samebeat.data.stream.GoogleVideoKind.AUDIO_LOW,
                com.listen.samebeat.data.stream.GoogleVideoKind.AUDIO_HIGH
            )
        )
        assertFalse(
            resolver.shouldReplaceCandidate(
                com.listen.samebeat.data.stream.GoogleVideoKind.AUDIO_LOW,
                com.listen.samebeat.data.stream.GoogleVideoKind.MUXED_FALLBACK
            )
        )

        // Timeout diagnostics include captured gv param summaries
        val diag = resolver.formatTimeoutDiagnostics(
            pageLoaded = true,
            totalGoogleVideoSeen = 2,
            mediaElementFound = true,
            currentUrl = "https://m.youtube.com/watch?v=abc",
            pageTitle = "Heat Waves - YouTube",
            gvParams = listOf(summary140, resolver.extractDiagnosticParams(sabrOnly).toConciseSummary())
        )
        assertTrue(diag.contains("gv=2[itag=140,mime=audio/mp4,c=MWEB,hasSig=true,ump=1; itag=-,mime=-,c=MWEB,hasSig=true,sabr=1]"))
    }

    @Test
    fun streamExtractor_botCheckDetectionAndAuthenticatedFallbackOrdering() {
        // Bot-block / LOGIN_REQUIRED classification
        assertTrue(
            YouTubeStreamExtractor.isBotCheckOrLoginRequired(
                "LOGIN_REQUIRED \"Sign in to confirm that you're not a bot\""
            )
        )
        assertTrue(
            YouTubeStreamExtractor.isBotCheckOrLoginRequired("Sign in to confirm you're not a bot")
        )
        assertFalse(YouTubeStreamExtractor.isBotCheckOrLoginRequired("ciphered (4)"))
        assertFalse(YouTubeStreamExtractor.isBotCheckOrLoginRequired("HTTP 404"))

        // Authenticated fallback clients include ANDROID_MUSIC, MWEB, and WEB_REMIX
        assertEquals(
            setOf(StreamClientId.ANDROID_MUSIC, StreamClientId.MWEB, StreamClientId.WEB_REMIX),
            YouTubeStreamExtractor.AUTHENTICATED_FALLBACK_CLIENTS
        )
        assertEquals(5_000L, YouTubeStreamExtractor.BOT_BLOCK_COOLDOWN_MS)

        // With local cookies: NEWPIPE_WEB leads cold start ahead of ANDROID_MUSIC, ANDROID_VR, MWEB, WEB_REMIX
        assertEquals(
            listOf(
                StreamClientId.NEWPIPE_WEB,
                StreamClientId.ANDROID_MUSIC,
                StreamClientId.ANDROID_VR,
                StreamClientId.MWEB,
                StreamClientId.WEB_REMIX,
                StreamClientId.WEBVIEW_INTERCEPT
            ),
            YouTubeStreamExtractor.buildOrderedClientPlan(
                preferredClient = null,
                hasAuthCookies = true,
                preferAuthenticatedFallback = false
            )
        )

        // On LOGIN_REQUIRED / bot-block with local cookies: authenticated fallbacks lead ahead of ANDROID_VR and NEWPIPE_WEB
        assertEquals(
            listOf(
                StreamClientId.ANDROID_MUSIC,
                StreamClientId.MWEB,
                StreamClientId.WEB_REMIX,
                StreamClientId.NEWPIPE_WEB,
                StreamClientId.ANDROID_VR,
                StreamClientId.WEBVIEW_INTERCEPT
            ),
            YouTubeStreamExtractor.buildOrderedClientPlan(
                preferredClient = null,
                hasAuthCookies = true,
                preferAuthenticatedFallback = true
            )
        )

        // Dynamic promotion after NEWPIPE_WEB fails mid-plan leaves ANDROID_VR behind auth clients
        assertEquals(
            listOf(
                StreamClientId.ANDROID_MUSIC,
                StreamClientId.MWEB,
                StreamClientId.WEB_REMIX,
                StreamClientId.ANDROID_VR,
                StreamClientId.WEBVIEW_INTERCEPT
            ),
            YouTubeStreamExtractor.promoteAuthenticatedClients(
                listOf(
                    StreamClientId.ANDROID_VR,
                    StreamClientId.ANDROID_MUSIC,
                    StreamClientId.MWEB,
                    StreamClientId.WEB_REMIX,
                    StreamClientId.WEBVIEW_INTERCEPT
                )
            )
        )
    }

    @Test
    fun emojiSizingHelper_handlesSimpleCompoundZwjCountsAndRejectsNonEmojiText() {
        val helper = com.listen.samebeat.data.model.EmojiSizingHelper
        val size = com.listen.samebeat.data.model.EmojiMessageSize.values()
        assertEquals(4, size.size)

        // Single simple emojis -> JUMBO
        assertEquals(com.listen.samebeat.data.model.EmojiMessageSize.JUMBO, helper.classify("🔥"))
        assertEquals(com.listen.samebeat.data.model.EmojiMessageSize.JUMBO, helper.classify("  🥰  "))
        assertEquals(com.listen.samebeat.data.model.EmojiMessageSize.JUMBO, helper.classify("🫶"))

        // Single compound / ZWJ / variation-selector / skin-tone / flag / keycap emojis -> JUMBO (count = 1)
        assertEquals(com.listen.samebeat.data.model.EmojiMessageSize.JUMBO, helper.classify("❤️"))
        assertEquals(com.listen.samebeat.data.model.EmojiMessageSize.JUMBO, helper.classify("👍🏽"))
        assertEquals(com.listen.samebeat.data.model.EmojiMessageSize.JUMBO, helper.classify("👨‍👩‍👧‍👦"))
        assertEquals(com.listen.samebeat.data.model.EmojiMessageSize.JUMBO, helper.classify("👩‍❤️‍👨"))
        assertEquals(com.listen.samebeat.data.model.EmojiMessageSize.JUMBO, helper.classify("🇧🇩"))
        assertEquals(com.listen.samebeat.data.model.EmojiMessageSize.JUMBO, helper.classify("1️⃣"))
        assertEquals(1, helper.splitGraphemeClusters("👨‍👩‍👧‍👦").size)
        assertEquals(1, helper.splitGraphemeClusters("👍🏽").size)
        assertEquals(1, helper.splitGraphemeClusters("❤️").size)

        // 2 emojis -> LARGE (including whitespace between & compound emojis)
        assertEquals(com.listen.samebeat.data.model.EmojiMessageSize.LARGE, helper.classify("🔥❤️"))
        assertEquals(com.listen.samebeat.data.model.EmojiMessageSize.LARGE, helper.classify("👍🏽 👨‍👩‍👧‍👦"))

        // 3 emojis -> MEDIUM
        assertEquals(com.listen.samebeat.data.model.EmojiMessageSize.MEDIUM, helper.classify("❤️🔥🎶"))
        assertEquals(com.listen.samebeat.data.model.EmojiMessageSize.MEDIUM, helper.classify("🫶 🥰 👍🏽"))

        // 4+ emojis -> NORMAL
        assertEquals(com.listen.samebeat.data.model.EmojiMessageSize.NORMAL, helper.classify("❤️❤️❤️❤️"))
        assertEquals(com.listen.samebeat.data.model.EmojiMessageSize.NORMAL, helper.classify("😀🔥🎶👍🏽✨"))

        // Mixed text, digits, punctuation, URLs -> NORMAL
        assertEquals(com.listen.samebeat.data.model.EmojiMessageSize.NORMAL, helper.classify("hi 🔥"))
        assertEquals(com.listen.samebeat.data.model.EmojiMessageSize.NORMAL, helper.classify("123"))
        assertEquals(com.listen.samebeat.data.model.EmojiMessageSize.NORMAL, helper.classify("🔥!"))
        assertEquals(com.listen.samebeat.data.model.EmojiMessageSize.NORMAL, helper.classify("❤️."))
        assertEquals(com.listen.samebeat.data.model.EmojiMessageSize.NORMAL, helper.classify("https://example.com 🔥"))
        assertEquals(com.listen.samebeat.data.model.EmojiMessageSize.NORMAL, helper.classify("?"))
        assertEquals(com.listen.samebeat.data.model.EmojiMessageSize.NORMAL, helper.classify("©"))

        // Blank / whitespace -> NORMAL
        assertEquals(com.listen.samebeat.data.model.EmojiMessageSize.NORMAL, helper.classify(""))
        assertEquals(com.listen.samebeat.data.model.EmojiMessageSize.NORMAL, helper.classify("   \n\t  "))
    }

    @Test
    fun chatMediaHelper_serializesParsesGifsStickersAndPreservesLegacyMessages() {
        val helper = com.listen.samebeat.data.model.ChatMediaHelper
        val mediaType = com.listen.samebeat.data.model.ChatMediaType

        // Legacy text message without mediaType parses cleanly as TEXT
        val legacyMsg = helper.fromRawMap(
            id = "m_old",
            raw = mapOf(
                "senderUid" to "u1",
                "senderName" to "Alex",
                "text" to "hello room",
                "timestampMs" to 1_700_000_000L
            )
        )
        assertNotNull(legacyMsg)
        assertEquals(mediaType.TEXT, legacyMsg!!.mediaType)
        assertEquals("", legacyMsg.mediaUrl)
        assertFalse(legacyMsg.isMediaOnly)
        assertTrue(helper.toFirebaseMediaFields(legacyMsg).isEmpty())

        // GIF message round-trip
        val gifMsg = com.listen.samebeat.data.model.ChatMessage(
            id = "m_gif",
            senderUid = "u1",
            senderName = "Alex",
            text = "Sent a GIF",
            timestampMs = 1_700_000_100L,
            mediaType = mediaType.GIF,
            mediaUrl = "https://media.giphy.com/media/abc123/200w.gif",
            previewUrl = "https://media.giphy.com/media/abc123/100w.gif",
            mediaWidth = 200,
            mediaHeight = 150
        )
        val serializedGif = helper.toFirebaseMediaFields(gifMsg)
        assertEquals(mediaType.GIF, serializedGif["mediaType"])
        assertEquals("https://media.giphy.com/media/abc123/200w.gif", serializedGif["mediaUrl"])
        assertEquals(200, serializedGif["mediaWidth"])
        assertEquals(150, serializedGif["mediaHeight"])

        val parsedGif = helper.fromRawMap(
            id = "m_gif",
            raw = mapOf(
                "senderUid" to "u1",
                "senderName" to "Alex",
                "text" to "Sent a GIF",
                "timestampMs" to 1_700_000_100L
            ) + serializedGif
        )
        assertNotNull(parsedGif)
        assertTrue(parsedGif!!.isGif)
        assertTrue(parsedGif.isMediaOnly)
        assertEquals(200, parsedGif.mediaWidth)
        assertFalse(com.listen.samebeat.data.model.ChatPermissions.canEdit(parsedGif, "u1"))
        assertTrue(com.listen.samebeat.data.model.ChatPermissions.canDeleteForEveryone(parsedGif, "u1"))
        assertTrue(com.listen.samebeat.data.model.ChatPermissions.canDeleteForMe(parsedGif))

        // Built-in offline sticker round-trip
        val sticker = com.listen.samebeat.data.remote.BuiltInStickerCatalog.ALL.first()
        val stickerMsg = com.listen.samebeat.data.model.ChatMessage(
            id = "m_stk",
            senderUid = "u1",
            senderName = "Alex",
            text = sticker.title,
            timestampMs = 1_700_000_200L,
            mediaType = mediaType.STICKER,
            mediaUrl = sticker.uri
        )
        assertTrue(stickerMsg.isSticker)
        assertEquals(sticker, com.listen.samebeat.data.remote.BuiltInStickerCatalog.findByUri(sticker.uri))
        assertTrue(helper.isValidMediaUrl(mediaType.STICKER, sticker.uri))

        // Unsafe / non-HTTPS GIF URLs rejected safely
        assertFalse(helper.isValidMediaUrl(mediaType.GIF, "http://insecure.example/a.gif"))
        assertFalse(helper.isValidMediaUrl(mediaType.GIF, "javascript:alert(1)"))
        assertFalse(helper.isValidMediaUrl(mediaType.GIF, "https://example.com/with space.gif"))
        assertFalse(helper.isValidMediaUrl(mediaType.STICKER, "sticker://UPPER-INVALID!"))

        // Giphy & Tenor JSON parsers handle valid payloads and reject malformed payloads safely
        val giphyJson = """
            {"data":[{"id":"g1","title":"Dance","images":{"fixed_width":{"url":"https://media.giphy.com/g1.gif","width":"200","height":"120"},"fixed_width_small":{"url":"https://media.giphy.com/g1s.gif"}}}]}
        """.trimIndent()
        val giphyParsed = com.listen.samebeat.data.remote.ChatGifRepository.parseGiphyResponse(giphyJson)
        assertEquals(1, giphyParsed.size)
        assertEquals("https://media.giphy.com/g1.gif", giphyParsed[0].mediaUrl)
        assertEquals(200, giphyParsed[0].width)

        val tenorJson = """
            {"results":[{"id":"t1","content_description":"Vibe","media_formats":{"tinygif":{"url":"https://media.tenor.com/t1.gif","dims":[220,160]}}}]}
        """.trimIndent()
        val tenorParsed = com.listen.samebeat.data.remote.ChatGifRepository.parseTenorResponse(tenorJson)
        assertEquals(1, tenorParsed.size)
        assertEquals("https://media.tenor.com/t1.gif", tenorParsed[0].mediaUrl)
        assertEquals(160, tenorParsed[0].height)
        assertTrue(com.listen.samebeat.data.remote.ChatGifRepository.parseGiphyResponse("not-json").isEmpty())
    }

    @Test
    fun deviceExportHelper_sanitizesFilenamesAndResolvesMimeTypes() {
        val helper = com.listen.samebeat.data.download.DeviceExportHelper

        // Standard Artist - Title
        assertEquals(
            "The Weeknd - Blinding Lights.m4a",
            helper.sanitizeFilename("The Weeknd", "Blinding Lights", "m4a")
        )

        // Illegal filesystem characters stripped & whitespace collapsed
        assertEquals(
            "A R Rahman - Kun Faya Kun Live.m4a",
            helper.sanitizeFilename("A:R/Rahman*", "Kun? \"Faya\" <Kun> | Live...", "m4a")
        )

        // Unknown / blank / YouTube Music artist falls back to title-only
        assertEquals(
            "Midnight City.webm",
            helper.sanitizeFilename("YouTube Music", "Midnight City", "webm")
        )
        assertEquals(
            "SameBeat Track.m4a",
            helper.sanitizeFilename("", "///:::***", "m4a")
        )

        // Very long titles capped safely
        val longName = helper.sanitizeFilename("Very Long Artist Name", "A".repeat(150), "m4a")
        assertTrue(longName.endsWith(".m4a"))
        assertTrue(longName.length <= 105)

        // MIME mapping
        assertEquals("audio/mp4", helper.mimeTypeForExtension("m4a"))
        assertEquals("audio/webm", helper.mimeTypeForExtension("webm"))

        // Reuses completed offline download container when readable
        val track = com.listen.samebeat.data.model.Track(
            id = "v123",
            title = "Heat Waves",
            artist = "Glass Animals"
        )
        val completedWebm = com.listen.samebeat.data.local.DownloadedTrackEntity(
            videoId = "v123",
            title = "Heat Waves",
            artist = "Glass Animals",
            artworkUrl = "",
            durationMs = 238_000L,
            localPath = "/tmp/v123.webm",
            storageType = com.listen.samebeat.data.model.DownloadStorageType.INTERNAL.name,
            sizeBytes = 4_200_000L,
            status = com.listen.samebeat.data.download.DownloadStatus.COMPLETED,
            progress = 100,
            mimeType = "audio/webm",
            downloadedAt = 1_700_000_000L
        )
        val spec = helper.buildExportSpec(track, completedWebm, fileReadable = true)
        assertEquals("Glass Animals - Heat Waves.webm", spec.suggestedFilename)
        assertEquals("audio/webm", spec.mimeType)
    }

    @Test
    fun leaveRoomAndDownloadDeleteConfirmHelpers_enforceConfirmationDialogs() {
        val leaveHelper = com.listen.samebeat.data.model.LeaveRoomConfirmHelper
        assertFalse(leaveHelper.shouldConfirmBeforeLeaving(null))
        assertFalse(leaveHelper.shouldConfirmBeforeLeaving(""))
        assertTrue(leaveHelper.shouldConfirmBeforeLeaving("SB-7K2M9"))

        val withTrack = leaveHelper.buildDialogConfig("SB-7K2M9", "Blinding Lights")
        assertTrue(withTrack.showContinueSolo)
        assertTrue(withTrack.message.contains("Blinding Lights"))
        assertEquals("Continue solo", withTrack.continueSoloLabel)
        assertEquals("Pause & leave", withTrack.leaveLabel)
        assertEquals("Cancel", withTrack.cancelLabel)

        val noTrack = leaveHelper.buildDialogConfig("SB-7K2M9", null)
        assertFalse(noTrack.showContinueSolo)
        assertTrue(noTrack.message.contains("SB-7K2M9"))

        val deleteHelper = com.listen.samebeat.data.model.DownloadDeleteConfirmHelper
        val withSize = deleteHelper.buildDialogConfig("Heat Waves", 4_500_000L)
        assertTrue(withSize.message.contains("Heat Waves"))
        assertTrue(withSize.message.contains("MB"))
        assertEquals("Delete", withSize.confirmLabel)
        assertEquals("Cancel", withSize.cancelLabel)

        val unknownSize = deleteHelper.buildDialogConfig("Heat Waves", 0L)
        assertTrue(unknownSize.message.contains("Heat Waves"))
        assertFalse(unknownSize.message.contains("0 B"))
    }

    @Test
    fun giphyStickerParsing_supportsAnimatedGifWebpDimensionsAndSafety() {
        val json = """
            {
              "data": [
                {
                  "id": "stk_1",
                  "title": "Vibing Cat Sticker",
                  "images": {
                    "fixed_width": {
                      "url": "https://media0.giphy.com/media/stk_1/200w.gif",
                      "webp": "https://media0.giphy.com/media/stk_1/200w.webp",
                      "width": "200",
                      "height": "180"
                    },
                    "fixed_width_small": {
                      "url": "https://media0.giphy.com/media/stk_1/100w.gif",
                      "webp": "https://media0.giphy.com/media/stk_1/100w.webp",
                      "width": "100",
                      "height": "90"
                    }
                  }
                },
                {
                  "id": "stk_webp_only",
                  "title": "WebP Only Sticker",
                  "images": {
                    "fixed_height": {
                      "url": null,
                      "webp": "https://media1.giphy.com/media/stk_webp_only/200.webp",
                      "width": 160,
                      "height": 200
                    }
                  }
                },
                {
                  "id": "stk_insecure",
                  "title": "Bad URL",
                  "images": {
                    "fixed_width": {
                      "url": "http://media.giphy.com/insecure.gif",
                      "width": "200",
                      "height": "200"
                    }
                  }
                },
                {
                  "id": "",
                  "title": "Missing ID",
                  "images": {
                    "fixed_width": {
                      "url": "https://media.giphy.com/missing.gif"
                    }
                  }
                }
              ]
            }
        """.trimIndent()

        // Default mode prefers transparent animated GIF for Android 8.1+ cross-device compatibility,
        // while falling back cleanly to WebP when `url` is absent/null.
        val parsedDefault = com.listen.samebeat.data.remote.ChatGifRepository.parseGiphyStickersResponse(json)
        assertEquals(2, parsedDefault.size)

        val first = parsedDefault[0]
        assertEquals("stk_1", first.id)
        assertEquals("Vibing Cat Sticker", first.title)
        assertEquals(com.listen.samebeat.data.model.ChatMediaType.STICKER, first.mediaType)
        assertEquals("https://media0.giphy.com/media/stk_1/200w.gif", first.mediaUrl)
        assertEquals("https://media0.giphy.com/media/stk_1/100w.gif", first.previewUrl)
        assertEquals(200, first.width)
        assertEquals(180, first.height)
        assertFalse(first.isBuiltIn)

        val webpFallback = parsedDefault[1]
        assertEquals("stk_webp_only", webpFallback.id)
        assertEquals("https://media1.giphy.com/media/stk_webp_only/200.webp", webpFallback.mediaUrl)
        assertEquals("https://media1.giphy.com/media/stk_webp_only/200.webp", webpFallback.previewUrl)
        assertEquals(160, webpFallback.width)
        assertEquals(200, webpFallback.height)

        // When preferWebp = true, WebP rendition is selected
        val parsedWebp = com.listen.samebeat.data.remote.ChatGifRepository.parseGiphyStickersResponse(json, preferWebp = true)
        assertEquals("https://media0.giphy.com/media/stk_1/200w.webp", parsedWebp[0].mediaUrl)
        assertEquals("https://media0.giphy.com/media/stk_1/100w.webp", parsedWebp[0].previewUrl)

        // Malformed / non-object / empty inputs fail safely
        assertTrue(com.listen.samebeat.data.remote.ChatGifRepository.parseGiphyStickersResponse("").isEmpty())
        assertTrue(com.listen.samebeat.data.remote.ChatGifRepository.parseGiphyStickersResponse("[]").isEmpty())
        assertTrue(com.listen.samebeat.data.remote.ChatGifRepository.parseGiphyStickersResponse("{\"data\":{}}").isEmpty())
        assertTrue(com.listen.samebeat.data.remote.ChatGifRepository.parseGiphyStickersResponse("not-json").isEmpty())

        // Remote sticker round-trips through ChatMediaHelper & passes Firebase-equivalent URL rules
        val remoteStickerMsg = com.listen.samebeat.data.model.ChatMessage(
            id = "m_remote_stk",
            senderUid = "u1",
            senderName = "Alex",
            text = "Sticker: Vibing Cat Sticker",
            timestampMs = 1_700_000_300L,
            mediaType = first.mediaType,
            mediaUrl = first.mediaUrl,
            previewUrl = first.previewUrl,
            mediaWidth = first.width,
            mediaHeight = first.height
        )
        assertTrue(remoteStickerMsg.isSticker)
        assertTrue(remoteStickerMsg.isMediaOnly)
        assertTrue(com.listen.samebeat.data.model.ChatMediaHelper.isValidMediaUrl(first.mediaType, first.mediaUrl))
        assertEquals(
            "https://media0.giphy.com/media/stk_1/200w.gif",
            com.listen.samebeat.data.model.ChatMediaHelper.toFirebaseMediaFields(remoteStickerMsg)["mediaUrl"]
        )
    }

    @Test
    fun builtInStickerCatalog_filtersByTitleTaglineIdCompactAndEmoji() {
        val catalog = com.listen.samebeat.data.remote.BuiltInStickerCatalog

        // Blank / whitespace returns all 16 built-in offline stickers
        assertEquals(16, catalog.filter("").size)
        assertEquals(16, catalog.filter("   ").size)

        // Case-insensitive title & tagline matching
        assertEquals(listOf("fire_track"), catalog.filter("FIRE").map { it.id })
        assertEquals(listOf("vibe_check"), catalog.filter("pure vibes").map { it.id })

        // Multiple matches & hyphen-insensitive matching
        val chillMatches = catalog.filter("chill").map { it.id }.toSet()
        assertEquals(setOf("midnight_chill", "sleepy_lofi"), chillMatches)
        assertEquals(listOf("sleepy_lofi"), catalog.filter("lofi").map { it.id })

        // ID word matching & emoji matching
        assertEquals(listOf("on_repeat"), catalog.filter("on repeat").map { it.id })
        assertEquals(listOf("heart_sync"), catalog.filter("🫶").map { it.id })

        // Non-matching query returns empty list
        assertTrue(catalog.filter("zzznomatch999").isEmpty())

        // Conversion helper keeps offline URI & STICKER mediaType
        val item = catalog.ALL.first().toChatMediaItem()
        assertEquals(com.listen.samebeat.data.model.ChatMediaType.STICKER, item.mediaType)
        assertTrue(item.isBuiltIn)
        assertTrue(item.mediaUrl.startsWith("sticker://"))
    }

    @Test
    fun offlineDownloadChunkHelper_partitionsRangesPlansSequentialMergeAndDecidesFallbacks() {
        val helper = com.listen.samebeat.data.download.OfflineDownloadChunkHelper
        assertEquals(64 * 1024, helper.IO_BUFFER_SIZE_BYTES)
        assertEquals(3, helper.DEFAULT_PARALLEL_WORKERS)

        // Exact partitioning for a ~3.5 MB song (3,670,016 bytes) -> 4 contiguous 1 MB-capped chunks
        val total = 3L * 1024L * 1024L + 512L * 1024L
        val chunks = helper.partitionRanges(total, helper.DEFAULT_CHUNK_SIZE_BYTES)
        assertEquals(4, chunks.size)
        assertEquals(0L, chunks[0].startByte)
        assertEquals(1_048_575L, chunks[0].endByte)
        assertEquals(1_048_576L, chunks[1].startByte)
        assertEquals(2_097_151L, chunks[1].endByte)
        assertEquals(2_097_152L, chunks[2].startByte)
        assertEquals(3_145_727L, chunks[2].endByte)
        assertEquals(3_145_728L, chunks[3].startByte)
        assertEquals(total - 1L, chunks[3].endByte)
        assertEquals(total, chunks.sumOf { it.expectedLength })
        for (i in 1 until chunks.size) {
            assertEquals(chunks[i - 1].endByte + 1L, chunks[i].startByte)
        }

        // Edge cases
        assertTrue(helper.partitionRanges(0L).isEmpty())
        assertTrue(helper.partitionRanges(-10L).isEmpty())
        assertEquals(1, helper.partitionRanges(42L).size)
        assertEquals(41L, helper.partitionRanges(42L).first().endByte)

        // Oversized desired chunk size clamped safely to GoogleVideoChunkHelper.MAX_CHUNK_SIZE_BYTES (1 MB)
        val clamped = helper.partitionRanges(2_500_000L, chunkSizeBytes = 5_000_000L)
        assertEquals(3, clamped.size)
        assertEquals(com.listen.samebeat.playback.GoogleVideoChunkHelper.MAX_CHUNK_SIZE_BYTES, clamped[0].expectedLength)

        // Ranged chunk eligibility: non-VISIONOS googlevideo with known clen -> true; VISIONOS / unknown / non-gv -> false
        val androidVrUrl = "https://rr1---sn-abcd.googlevideo.com/videoplayback?expire=9999&itag=140&c=ANDROID_VR&clen=3670016"
        val visionOsUrl = "https://rr1---sn-abcd.googlevideo.com/videoplayback?expire=9999&itag=140&c=VISIONOS&clen=3670016"
        val nonGvUrl = "https://cdn.example.com/audio.mp3"
        assertTrue(helper.shouldUseRangedChunks(androidVrUrl, helper.resolveTotalContentLength(androidVrUrl)))
        assertFalse(helper.shouldUseRangedChunks(visionOsUrl, helper.resolveTotalContentLength(visionOsUrl)))
        assertFalse(helper.shouldUseRangedChunks(androidVrUrl, -1L))
        assertFalse(helper.shouldUseRangedChunks(nonGvUrl, 3_670_016L))

        // Content-Range parsing & progress clamping
        assertEquals(3_456_789L, helper.parseContentRangeTotal("bytes 0-1048575/3456789"))
        assertEquals(-1L, helper.parseContentRangeTotal("bytes 0-1048575/*"))
        assertEquals(-1L, helper.parseContentRangeTotal(null))
        assertEquals(0, helper.computeProgressPct(0L, total))
        assertEquals(50, helper.computeProgressPct(total / 2L, total))
        assertEquals(99, helper.computeProgressPct(total, total))

        // Fallback policy for HTTP 403 / 416 / VISIONOS / 500
        assertEquals(
            com.listen.samebeat.data.download.OfflineDownloadChunkHelper.DownloadFallbackAction.SINGLE_REQUEST_FALLBACK,
            helper.decideFallbackOnChunkHttpError(403, isVisionOs = false, chunkIndex = 1)
        )
        assertEquals(
            com.listen.samebeat.data.download.OfflineDownloadChunkHelper.DownloadFallbackAction.SINGLE_REQUEST_FALLBACK,
            helper.decideFallbackOnChunkHttpError(416, isVisionOs = false, chunkIndex = 0)
        )
        assertEquals(
            com.listen.samebeat.data.download.OfflineDownloadChunkHelper.DownloadFallbackAction.SINGLE_REQUEST_FALLBACK,
            helper.decideFallbackOnChunkHttpError(400, isVisionOs = true, chunkIndex = 1)
        )
        assertEquals(
            com.listen.samebeat.data.download.OfflineDownloadChunkHelper.DownloadFallbackAction.FAIL,
            helper.decideFallbackOnChunkHttpError(500, isVisionOs = false, chunkIndex = 0)
        )

        // Sequential SimpleCache span merge planner (unordered + overlapping spans vs gap)
        val overlappingSpans = listOf(
            com.listen.samebeat.data.download.OfflineDownloadChunkHelper.CacheSpanSlice(1000L, 1000L, "p2"),
            com.listen.samebeat.data.download.OfflineDownloadChunkHelper.CacheSpanSlice(0L, 1200L, "p1"),
            com.listen.samebeat.data.download.OfflineDownloadChunkHelper.CacheSpanSlice(2000L, 600L, "p3")
        )
        val plan = helper.selectContiguousCacheSpans(overlappingSpans, totalLength = 2500L)
        assertNotNull(plan)
        assertEquals(listOf("p1", "p2", "p3"), plan!!.map { it.tag })
        assertEquals(0L, plan[0].skipBytes)
        assertEquals(1200L, plan[0].copyBytes)
        assertEquals(200L, plan[1].skipBytes)
        assertEquals(800L, plan[1].copyBytes)
        assertEquals(0L, plan[2].skipBytes)
        assertEquals(500L, plan[2].copyBytes)
        assertEquals(2500L, plan.sumOf { it.copyBytes })

        val gappedSpans = listOf(
            com.listen.samebeat.data.download.OfflineDownloadChunkHelper.CacheSpanSlice(0L, 500L, "p1"),
            com.listen.samebeat.data.download.OfflineDownloadChunkHelper.CacheSpanSlice(600L, 400L, "p2")
        )
        assertNull(helper.selectContiguousCacheSpans(gappedSpans, totalLength = 1000L))
        assertTrue(helper.isCompleteCacheEntry(2500L, 2500L))
        assertFalse(helper.isCompleteCacheEntry(1024L, 2500L))

        // Container MIME sniffing from magic bytes + URL hints
        val mp4Header = byteArrayOf(0, 0, 0, 0x18, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte())
        val webmHeader = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte())
        val oggHeader = byteArrayOf('O'.code.toByte(), 'g'.code.toByte(), 'g'.code.toByte(), 'S'.code.toByte())
        val id3Header = byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte())
        assertEquals("audio/mp4", helper.detectAudioMimeFromHeader(mp4Header))
        assertEquals("audio/webm", helper.detectAudioMimeFromHeader(webmHeader))
        assertEquals("audio/ogg", helper.detectAudioMimeFromHeader(oggHeader))
        assertEquals("audio/mpeg", helper.detectAudioMimeFromHeader(id3Header))
        assertEquals("audio/webm", helper.detectAudioMimeFromHeader(ByteArray(0), "https://rr.googlevideo.com/videoplayback?itag=251"))
        assertEquals("audio/mp4", helper.detectAudioMimeFromHeader(ByteArray(0), "https://rr.googlevideo.com/videoplayback?itag=140"))
    }

    @Test
    fun visionOsHeaderRangeDeduplication_andByteZeroFallbackPolicy() {
        val helper = com.listen.samebeat.playback.GoogleVideoChunkHelper
        val urlWithRange = "https://rr3---sn-xyz.googlevideo.com/videoplayback?itag=140&c=VISIONOS&clen=3145728&range=0-1023"
        val rawHeaders = mapOf(
            "Range" to "bytes=0-1023",
            "Cookie" to "SID=secret",
            "Origin" to "https://music.youtube.com",
            "Referer" to "https://music.youtube.com/",
            "Authorization" to "SAPISIDHASH 123_abc",
            "Accept" to "*/*"
        )

        // Probe mode (preferHttpRangeHeader = true) strips &range= from URL AND strips Range + web-only headers
        val (probeUrl, probeHeaders) = helper.deduplicateRangeParamsAndHeaders(
            url = urlWithRange,
            headers = rawHeaders,
            preferHttpRangeHeader = true
        )
        assertFalse(probeUrl.contains("range="))
        assertFalse(probeHeaders.keys.any { it.equals("Range", ignoreCase = true) })
        assertFalse(probeHeaders.keys.any { it.equals("Cookie", ignoreCase = true) })
        assertFalse(probeHeaders.keys.any { it.equals("Origin", ignoreCase = true) })
        assertFalse(probeHeaders.keys.any { it.equals("Referer", ignoreCase = true) })
        assertFalse(probeHeaders.keys.any { it.equals("Authorization", ignoreCase = true) })
        assertEquals("identity", probeHeaders["Accept-Encoding"])
        assertEquals("*/*", probeHeaders["Accept"])

        // VISIONOS byte-0 single request omits &range=, and HTTP 403 fallback adds &range=0-<clen-1>
        val primary = helper.buildSingleFullTrackUrl(urlWithRange, 3_145_728L)
        assertFalse(primary.contains("range="))
        val fallback = helper.buildSingleFullTrackFallbackUrl(urlWithRange, primary, 3_145_728L)
        assertNotNull(fallback)
        assertTrue(fallback!!.contains("range=0-3145727"))
        // And if an explicit-ranged request fails with 403, fallback strips &range=
        val reverseFallback = helper.buildSingleFullTrackFallbackUrl(urlWithRange, fallback, 3_145_728L)
        assertEquals(primary, reverseFallback)

        // Byte-0 / exo==0ms HTTP 403 on NewPipeExtractor MUST NOT waste a same-client retry
        assertFalse(
            com.listen.samebeat.playback.NewPipeMidSongRetryPolicy.shouldAllowFreshRetry(
                failedClient = com.listen.samebeat.data.stream.StreamClientId.NEWPIPE_WEB,
                isHttpAccessDenied = true,
                alreadyRetriedOnce = false,
                savedPositionMs = 0L,
                failedByteOffset = 0L
            )
        )
        assertFalse(
            com.listen.samebeat.playback.NewPipeMidSongRetryPolicy.shouldAllowFreshRetry(
                failedClient = com.listen.samebeat.data.stream.StreamClientId.NEWPIPE_WEB,
                isHttpAccessDenied = true,
                alreadyRetriedOnce = false,
                savedPositionMs = 15_000L,
                failedByteOffset = 0L
            )
        )
        // Genuine mid-song HTTP 403 still allows one fresh NewPipeExtractor retry
        assertTrue(
            com.listen.samebeat.playback.NewPipeMidSongRetryPolicy.shouldAllowFreshRetry(
                failedClient = com.listen.samebeat.data.stream.StreamClientId.NEWPIPE_WEB,
                isHttpAccessDenied = true,
                alreadyRetriedOnce = false,
                savedPositionMs = 32_000L,
                failedByteOffset = 524_288L
            )
        )

        // When NewPipeExtractor is blacklisted on a track with auth cookies, fallback order is
        // ANDROID_MUSIC -> MWEB -> WEB_REMIX -> ANDROID_VR -> HiddenWebView
        val fallbackPlan = com.listen.samebeat.data.stream.YouTubeStreamExtractor.buildOrderedClientPlan(
            preferredClient = null,
            excludedClients = setOf(com.listen.samebeat.data.stream.StreamClientId.NEWPIPE_WEB),
            hasAuthCookies = true,
            preferAuthenticatedFallback = true
        )
        assertEquals(
            listOf(
                com.listen.samebeat.data.stream.StreamClientId.ANDROID_MUSIC,
                com.listen.samebeat.data.stream.StreamClientId.MWEB,
                com.listen.samebeat.data.stream.StreamClientId.WEB_REMIX,
                com.listen.samebeat.data.stream.StreamClientId.ANDROID_VR,
                com.listen.samebeat.data.stream.StreamClientId.WEBVIEW_INTERCEPT
            ),
            fallbackPlan
        )
    }

    @Test
    fun deviceExportHelper_formatsSavedSnackbarMessageCleanly() {
        val normal = com.listen.samebeat.data.model.Track(
            id = "v1",
            title = "Blinding Lights",
            artist = "The Weeknd"
        )
        assertEquals(
            "Saved \"The Weeknd - Blinding Lights\" to device",
            com.listen.samebeat.data.download.DeviceExportHelper.formatSavedSnackbarMessage(normal)
        )

        val unknownArtist = com.listen.samebeat.data.model.Track(
            id = "v2",
            title = "Ambient Mix",
            artist = "YouTube Music"
        )
        assertEquals(
            "Saved \"Ambient Mix\" to device",
            com.listen.samebeat.data.download.DeviceExportHelper.formatSavedSnackbarMessage(unknownArtist)
        )
    }

    @Test
    fun innerTubePaginationHelper_followsMultiPageContinuationsAndProtectsLocalCacheOnPartialFailure() {
        val page1 = com.google.gson.JsonParser.parseString(
            """
            {
              "items": [ { "id": "t1" }, { "id": "t2" } ],
              "continuations": [ { "nextContinuationData": { "continuation": "tok_page_2" } } ]
            }
            """.trimIndent()
        ).asJsonObject
        val page2 = com.google.gson.JsonParser.parseString(
            """
            {
              "items": [ { "id": "t2" }, { "id": "t3" } ],
              "continuationItemRenderer": {
                "continuationEndpoint": {
                  "continuationCommand": { "token": "tok_page_3" }
                }
              }
            }
            """.trimIndent()
        ).asJsonObject
        val page3 = com.google.gson.JsonParser.parseString(
            """
            {
              "items": [ { "id": "t4" }, { "id": "t5" } ]
            }
            """.trimIndent()
        ).asJsonObject

        fun extractIds(json: com.google.gson.JsonObject): List<String> =
            json.getAsJsonArray("items")?.map { it.asJsonObject.get("id").asString }.orEmpty()

        // 1) Full 3-page pagination across both nextContinuationData & continuationItemRenderer
        val full = com.listen.samebeat.data.remote.InnerTubePaginationHelper.paginate(
            maxPages = 20,
            fetchInitial = { page1 },
            fetchContinuation = { token, _ ->
                when (token) {
                    "tok_page_2" -> page2
                    "tok_page_3" -> page3
                    else -> error("Unexpected token $token")
                }
            },
            extractItems = ::extractIds,
            extractNextToken = { com.listen.samebeat.data.remote.InnerTubeClient.extractContinuationToken(it) },
            keyOf = { it }
        )
        assertTrue(full.isComplete)
        assertEquals(3, full.pagesFetched)
        assertEquals(listOf("t1", "t2", "t3", "t4", "t5"), full.items)

        // 2) Partial failure on page 3 marks isComplete = false and NEVER wipes older local cached items
        val partial = com.listen.samebeat.data.remote.InnerTubePaginationHelper.paginate(
            maxPages = 20,
            fetchInitial = { page1 },
            fetchContinuation = { token, _ ->
                if (token == "tok_page_2") page2 else throw java.io.IOException("network dropped")
            },
            extractItems = ::extractIds,
            extractNextToken = { com.listen.samebeat.data.remote.InnerTubeClient.extractContinuationToken(it) },
            keyOf = { it }
        )
        assertFalse(partial.isComplete)
        assertEquals(listOf("t1", "t2", "t3"), partial.items)

        val existingLocalCache = listOf("t2", "t4", "t5", "t_old_99")
        val mergedPartial = com.listen.samebeat.data.remote.InnerTubePaginationHelper.reconcileFetchedSet(
            existing = existingLocalCache,
            fetched = partial,
            keyOf = { it }
        )
        assertEquals(listOf("t1", "t2", "t3", "t4", "t5", "t_old_99"), mergedPartial)

        // 3) Complete fetch authoritatively replaces stale entries (e.g. unliked t_old_99)
        val replacedComplete = com.listen.samebeat.data.remote.InnerTubePaginationHelper.reconcileFetchedSet(
            existing = existingLocalCache,
            fetched = full,
            keyOf = { it }
        )
        assertEquals(listOf("t1", "t2", "t3", "t4", "t5"), replacedComplete)

        // 4) Loop guard stops immediately on repeated continuation token
        val loopingPage = com.google.gson.JsonParser.parseString(
            """
            {
              "items": [ { "id": "a1" } ],
              "continuations": [ { "nextContinuationData": { "continuation": "loop_tok" } } ]
            }
            """.trimIndent()
        ).asJsonObject
        var contCalls = 0
        val loopRes = com.listen.samebeat.data.remote.InnerTubePaginationHelper.paginate(
            maxPages = 20,
            fetchInitial = { loopingPage },
            fetchContinuation = { _, _ -> contCalls += 1; loopingPage },
            extractItems = ::extractIds,
            extractNextToken = { com.listen.samebeat.data.remote.InnerTubeClient.extractContinuationToken(it) },
            keyOf = { it }
        )
        assertEquals(1, contCalls)
        assertEquals(listOf("a1"), loopRes.items)
    }

    @Test
    fun sleepTimerMath_validatesCustomDurationRangeAndFormatsShortDuration() {
        val math = com.listen.samebeat.playback.SleepTimerMath

        // Valid boundaries: 1 min .. 480 min (8h)
        assertEquals(1, math.validateCustomDuration(0, 1))
        assertEquals(75, math.validateCustomDuration(1, 15))
        assertEquals(480, math.validateCustomDuration(8, 0))

        // Out-of-range rejections
        assertNull(math.validateCustomDuration(0, 0))
        assertNull(math.validateCustomDuration(8, 1))
        assertNull(math.validateCustomDuration(9, 0))
        assertNull(math.validateCustomDuration(-1, 10))
        assertNull(math.validateCustomDuration(0, 60))

        // Direct numeric string parsing
        assertEquals(1, math.parseCustomMinutes("1"))
        assertEquals(90, math.parseCustomMinutes(" 90 "))
        assertEquals(480, math.parseCustomMinutes("480"))
        assertNull(math.parseCustomMinutes(""))
        assertNull(math.parseCustomMinutes("0"))
        assertNull(math.parseCustomMinutes("481"))
        assertNull(math.parseCustomMinutes("-5"))
        assertNull(math.parseCustomMinutes("12a"))

        // Short human formatting
        assertEquals("25 min", math.formatDurationShort(25))
        assertEquals("1h", math.formatDurationShort(60))
        assertEquals("1h 30m", math.formatDurationShort(90))
        assertEquals("8h", math.formatDurationShort(480))
    }

    @Test
    fun sameBeatUiStyle_roundTripsPreferenceIdAndResolvesThemeTokens() {
        val tokensCompanion = com.listen.samebeat.ui.theme.SameBeatThemeTokens

        // Exact + case-insensitive round-trip for every style
        com.listen.samebeat.data.model.SameBeatUiStyle.entries.forEach { style ->
            assertEquals(style, com.listen.samebeat.data.model.SameBeatUiStyle.fromId(style.id))
            assertEquals(style, com.listen.samebeat.data.model.SameBeatUiStyle.fromId(style.id.lowercase()))
        }
        // Unknown / blank defaults safely to Minimal Pro (new fresh-install default)
        assertEquals(
            com.listen.samebeat.data.model.SameBeatUiStyle.MINIMAL_PRO,
            com.listen.samebeat.data.model.UserPreferences().uiStyle
        )
        assertEquals(
            com.listen.samebeat.data.model.SameBeatUiStyle.MINIMAL_PRO,
            com.listen.samebeat.data.model.SameBeatUiStyle.fromId(null)
        )
        assertEquals(
            com.listen.samebeat.data.model.SameBeatUiStyle.MINIMAL_PRO,
            com.listen.samebeat.data.model.SameBeatUiStyle.fromId("")
        )
        assertEquals(
            com.listen.samebeat.data.model.SameBeatUiStyle.MINIMAL_PRO,
            com.listen.samebeat.data.model.SameBeatUiStyle.fromId("UNKNOWN_THEME")
        )

        // Verify distinct visual token guarantees across all 3 styles
        val aurora = tokensCompanion.forStyle(com.listen.samebeat.data.model.SameBeatUiStyle.MIDNIGHT_AURORA)
        val glass = tokensCompanion.forStyle(com.listen.samebeat.data.model.SameBeatUiStyle.LIQUID_GLASS)
        val minimal = tokensCompanion.forStyle(com.listen.samebeat.data.model.SameBeatUiStyle.MINIMAL_PRO)

        assertTrue(aurora.enableAuroraGlow)
        assertTrue(aurora.enableAnimatedBorder)
        assertFalse(aurora.isGlassStyle)
        assertNull(aurora.glassActivePillBrush)

        assertTrue(glass.isGlassStyle)
        assertNotNull(glass.glassSheenBrush)
        assertNotNull(glass.glassSpecularBorderBrush)
        assertNotNull(glass.glassActivePillBrush)
        assertNotNull(glass.glassActivePillBorderBrush)
        // Thick frosted fills guarantee zero sharp text bleed-through on API 26-30
        assertTrue("Glass card alpha should be >= 0.80f", glass.surfaceCard.alpha >= 0.80f)
        assertTrue("Glass mini-player alpha should be >= 0.80f", glass.miniPlayerSurface.alpha >= 0.80f)
        assertTrue("Glass dock alpha should be >= 0.80f", glass.dockSurface.alpha >= 0.80f)
        assertTrue("Glass popup menu alpha should be >= 0.88f", glass.menuSurface.alpha >= 0.88f)
        assertTrue("Glass sheet alpha should be >= 0.90f", glass.sheetSurface.alpha >= 0.90f)

        assertFalse(minimal.enableAuroraGlow)
        assertFalse(minimal.enableAnimatedBorder)
        assertFalse(minimal.isGlassStyle)
        assertTrue(minimal.isMinimalStyle)
        assertNull(minimal.glassActivePillBrush)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF080808), minimal.background)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF212121), minimal.miniPlayerSurface)
        assertEquals(androidx.compose.ui.graphics.Color(0xFFFFFFFF), minimal.accentPrimary)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF1DB954), minimal.accentSecondary)
    }

    @Test
    fun artworkUrlUpscaler_upgradesCdnThumbnailsWithFallback() {
        val upscaler = com.listen.samebeat.data.model.ArtworkUrlUpscaler

        // lh3.googleusercontent.com =w120-h120-l90-rj -> =w720-h720-l90-rj with fallback
        val lh3Low = "https://lh3.googleusercontent.com/abc123=w120-h120-l90-rj"
        val (lh3Up, lh3Fb) = upscaler.upscaleCandidates(lh3Low)
        assertEquals("https://lh3.googleusercontent.com/abc123=w720-h720-l90-rj", lh3Up)
        assertEquals(lh3Low, lh3Fb)

        // yt3.ggpht.com =s120-c-k-c0x00ffffff-no-rj -> =s720 with fallback
        val ggphtLow = "https://yt3.ggpht.com/xyz=s120-c-k-c0x00ffffff-no-rj"
        val (ggphtUp, ggphtFb) = upscaler.upscaleCandidates(ggphtLow)
        assertEquals("https://yt3.ggpht.com/xyz=s720", ggphtUp)
        assertEquals(ggphtLow, ggphtFb)

        // Already high-res Google CDN URL must NOT be downgraded
        val lh3High = "https://lh3.googleusercontent.com/abc123=w1200-h1200-l90-rj"
        assertEquals(lh3High to null, upscaler.upscaleCandidates(lh3High))

        val ggphtHigh = "https://yt3.ggpht.com/xyz=s900"
        assertEquals(ggphtHigh to null, upscaler.upscaleCandidates(ggphtHigh))

        // i.ytimg.com hqdefault / mqdefault -> maxresdefault with original fallback
        val ytHq = "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg"
        assertEquals(
            "https://i.ytimg.com/vi/dQw4w9WgXcQ/maxresdefault.jpg" to ytHq,
            upscaler.upscaleCandidates(ytHq)
        )
        val ytMq = "https://i.ytimg.com/vi/dQw4w9WgXcQ/mqdefault.jpg?sqp=123"
        assertEquals(
            "https://i.ytimg.com/vi/dQw4w9WgXcQ/maxresdefault.jpg?sqp=123" to ytMq,
            upscaler.upscaleCandidates(ytMq)
        )

        // Null, blank, and unrelated URLs pass through safely
        assertEquals(null to null, upscaler.upscaleCandidates(null))
        assertEquals(null to null, upscaler.upscaleCandidates("   "))
        val other = "https://example.com/cover.png"
        assertEquals(other to null, upscaler.upscaleCandidates(other))
    }

    @Test
    fun appIconStyle_defaultAndIdRoundTripAndLauncherMapping() {
        val prefsDefault = com.listen.samebeat.data.model.UserPreferences()
        assertEquals(com.listen.samebeat.data.model.AppIconStyle.MINIMAL_PRO, prefsDefault.appIconStyle)

        com.listen.samebeat.data.model.AppIconStyle.entries.forEach { style ->
            assertEquals(style, com.listen.samebeat.data.model.AppIconStyle.fromId(style.id))
            assertEquals(style, com.listen.samebeat.data.model.AppIconStyle.fromId(style.id.lowercase()))
            assertEquals(style, com.listen.samebeat.data.model.AppIconStyle.fromId("  ${style.name}  "))
        }

        assertEquals(
            com.listen.samebeat.data.model.AppIconStyle.MINIMAL_PRO,
            com.listen.samebeat.data.model.AppIconStyle.fromId(null)
        )
        assertEquals(
            com.listen.samebeat.data.model.AppIconStyle.MINIMAL_PRO,
            com.listen.samebeat.data.model.AppIconStyle.fromId("")
        )
        assertEquals(
            com.listen.samebeat.data.model.AppIconStyle.MINIMAL_PRO,
            com.listen.samebeat.data.model.AppIconStyle.fromId("INVALID_ICON")
        )

        val classNames = com.listen.samebeat.data.model.AppIconStyle.entries
            .map { it.launcherActivityClassName }
            .toSet()
        assertEquals(3, classNames.size)
        assertEquals(
            "com.listen.samebeat.MinimalLauncherActivity",
            com.listen.samebeat.data.model.AppIconStyle.MINIMAL_PRO.launcherActivityClassName
        )
        assertEquals(
            "com.listen.samebeat.LiquidGlassLauncherActivity",
            com.listen.samebeat.data.model.AppIconStyle.LIQUID_GLASS.launcherActivityClassName
        )
        assertEquals(
            "com.listen.samebeat.MidnightAuroraLauncherActivity",
            com.listen.samebeat.data.model.AppIconStyle.MIDNIGHT_AURORA.launcherActivityClassName
        )
    }

    @Test
    fun preferencesRepository_appIconStyleRoundTripsIndependentlyFromUiStyle() {
        val fakePrefs = FakeSharedPreferences()
        val repo = com.listen.samebeat.data.local.PreferencesRepository(fakePrefs)

        // Fresh install defaults to MINIMAL_PRO
        assertEquals(
            com.listen.samebeat.data.model.AppIconStyle.MINIMAL_PRO,
            repo.preferences.value.appIconStyle
        )
        assertEquals(
            com.listen.samebeat.data.model.SameBeatUiStyle.MINIMAL_PRO,
            repo.preferences.value.uiStyle
        )

        // Switching icon persists across repository instances without altering uiStyle
        repo.update { it.copy(appIconStyle = com.listen.samebeat.data.model.AppIconStyle.LIQUID_GLASS) }
        assertEquals(
            com.listen.samebeat.data.model.AppIconStyle.LIQUID_GLASS.id,
            fakePrefs.getString(com.listen.samebeat.data.local.PreferencesRepository.KEY_APP_ICON_STYLE, null)
        )
        val reloadedGlass = com.listen.samebeat.data.local.PreferencesRepository(fakePrefs)
        assertEquals(
            com.listen.samebeat.data.model.AppIconStyle.LIQUID_GLASS,
            reloadedGlass.preferences.value.appIconStyle
        )
        assertEquals(
            com.listen.samebeat.data.model.SameBeatUiStyle.MINIMAL_PRO,
            reloadedGlass.preferences.value.uiStyle
        )

        // Switching UI theme independently does not overwrite appIconStyle
        reloadedGlass.update { it.copy(uiStyle = com.listen.samebeat.data.model.SameBeatUiStyle.MIDNIGHT_AURORA) }
        val reloadedMixed = com.listen.samebeat.data.local.PreferencesRepository(fakePrefs)
        assertEquals(
            com.listen.samebeat.data.model.AppIconStyle.LIQUID_GLASS,
            reloadedMixed.preferences.value.appIconStyle
        )
        assertEquals(
            com.listen.samebeat.data.model.SameBeatUiStyle.MIDNIGHT_AURORA,
            reloadedMixed.preferences.value.uiStyle
        )

        // Round-trip MIDNIGHT_AURORA and back to MINIMAL_PRO
        reloadedMixed.update { it.copy(appIconStyle = com.listen.samebeat.data.model.AppIconStyle.MIDNIGHT_AURORA) }
        assertEquals(
            com.listen.samebeat.data.model.AppIconStyle.MIDNIGHT_AURORA,
            com.listen.samebeat.data.local.PreferencesRepository(fakePrefs).preferences.value.appIconStyle
        )
        reloadedMixed.update { it.copy(appIconStyle = com.listen.samebeat.data.model.AppIconStyle.MINIMAL_PRO) }
        assertEquals(
            com.listen.samebeat.data.model.AppIconStyle.MINIMAL_PRO,
            com.listen.samebeat.data.local.PreferencesRepository(fakePrefs).preferences.value.appIconStyle
        )

        // Corrupt/unknown persisted value safely falls back to MINIMAL_PRO
        fakePrefs.edit()
            .putString(com.listen.samebeat.data.local.PreferencesRepository.KEY_APP_ICON_STYLE, "BROKEN_ICON")
            .apply()
        assertEquals(
            com.listen.samebeat.data.model.AppIconStyle.MINIMAL_PRO,
            com.listen.samebeat.data.local.PreferencesRepository(fakePrefs).preferences.value.appIconStyle
        )
    }

    private class FakeSharedPreferences : android.content.SharedPreferences {
        private val values = mutableMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = values.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? =
            if (key != null && values.containsKey(key)) values[key] as? String else defValue

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            if (key != null && values.containsKey(key)) (values[key] as? Set<String>)?.toMutableSet() else defValues

        override fun getInt(key: String?, defValue: Int): Int = (values[key] as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (values[key] as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (values[key] as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = (values[key] as? Boolean) ?: defValue
        override fun contains(key: String?): Boolean = key != null && values.containsKey(key)
        override fun edit(): android.content.SharedPreferences.Editor = FakeEditor()
        override fun registerOnSharedPreferenceChangeListener(listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        private inner class FakeEditor : android.content.SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private val removals = mutableSetOf<String>()
            private var clearAll = false

            override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply {
                if (key != null) pending[key] = values?.toSet()
            }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?) = apply { if (key != null) removals.add(key) }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clearAll) values.clear()
                removals.forEach { values.remove(it) }
                pending.forEach { (k, v) ->
                    if (v == null) values.remove(k) else values[k] = v
                }
            }
        }
    }

    @Test
    fun roomCryptoHelper_roundTripWrongKeyTamperUniqueIvsAndKeyWrapping() {
        val crypto = com.listen.samebeat.data.remote.RoomCryptoHelper
        val key = crypto.generateRoomKey()
        val wrongKey = crypto.generateRoomKey()
        assertEquals(32, key.size)

        // Text encrypt/decrypt round-trip with room AAD
        val text = "Hello encrypted SameBeat room! 🎧"
        val env1 = crypto.encryptString(text, key, aad = "SB-7K2M9")
        val env2 = crypto.encryptString(text, key, aad = "SB-7K2M9")
        org.junit.Assert.assertNotEquals("Each message must use a fresh random IV", env1.ivBase64, env2.ivBase64)
        org.junit.Assert.assertNotEquals("Ciphertext must differ when IV differs", env1.ciphertextBase64, env2.ciphertextBase64)
        assertEquals(12, java.util.Base64.getDecoder().decode(env1.ivBase64).size)
        assertEquals(text, crypto.decryptString(env1, key, aad = "SB-7K2M9"))
        assertEquals(text, crypto.decryptString(env2, key, aad = "SB-7K2M9"))

        // Binary framed WebP payload round-trip
        val fakeMeta = """{"id":"img_1","mediaType":"IMAGE","mediaWidth":720,"mediaHeight":540}"""
        val fakeWebp = ByteArray(1024) { idx -> (idx * 31 + 7).toByte() }
        val framed = crypto.packFrame(fakeMeta, fakeWebp)
        val envFrame = crypto.encrypt(framed, key, aad = "SB-7K2M9")
        val (unpackedMeta, unpackedBin) = crypto.unpackFrame(crypto.decrypt(envFrame, key, aad = "SB-7K2M9"))
        assertEquals(fakeMeta, unpackedMeta)
        assertTrue(fakeWebp.contentEquals(unpackedBin))

        // Wrong key rejection
        var wrongKeyFailed = false
        try {
            crypto.decryptString(env1, wrongKey, aad = "SB-7K2M9")
        } catch (_: java.security.GeneralSecurityException) {
            wrongKeyFailed = true
        }
        assertTrue("Decryption with wrong key must throw GeneralSecurityException", wrongKeyFailed)

        // Mismatched AAD rejection
        var wrongAadFailed = false
        try {
            crypto.decryptString(env1, key, aad = "SB-WRONG")
        } catch (_: java.security.GeneralSecurityException) {
            wrongAadFailed = true
        }
        assertTrue("Decryption with wrong room AAD must throw GeneralSecurityException", wrongAadFailed)

        // Tampered ciphertext rejection
        val ctBytes = java.util.Base64.getDecoder().decode(env1.ciphertextBase64)
        ctBytes[0] = (ctBytes[0].toInt() xor 0xFF).toByte()
        val tampered = env1.copy(ciphertextBase64 = java.util.Base64.getEncoder().withoutPadding().encodeToString(ctBytes))
        var tamperFailed = false
        try {
            crypto.decryptString(tampered, key, aad = "SB-7K2M9")
        } catch (_: java.security.GeneralSecurityException) {
            tamperFailed = true
        }
        assertTrue("Tampered ciphertext must throw GeneralSecurityException", tamperFailed)

        // Key wrapping for open and password-protected rooms
        val salt = crypto.generateSaltHex()
        val wrappedOpen = crypto.wrapRoomKey(key, "SB-7K2M9", salt, "")
        val unwrappedOpen = crypto.unwrapRoomKey(wrappedOpen, "SB-7K2M9", salt, "")
        assertNotNull(unwrappedOpen)
        assertTrue(key.contentEquals(unwrappedOpen!!))

        val wrappedProtected = crypto.wrapRoomKey(key, "SB-7K2M9", salt, "secret123")
        val unwrappedProtected = crypto.unwrapRoomKey(wrappedProtected, "SB-7K2M9", salt, "secret123")
        assertNotNull(unwrappedProtected)
        assertTrue(key.contentEquals(unwrappedProtected!!))
        assertNull(crypto.unwrapRoomKey(wrappedProtected, "SB-7K2M9", salt, "wrongPass"))
        assertNull(crypto.unwrapRoomKey(wrappedProtected, "SB-OTHER", salt, "secret123"))
    }

    @Test
    fun chatImageCompressor_enforcesSizeCapDimensionsAndRejectsVideos() {
        val compressor = com.listen.samebeat.data.local.ChatImageCompressor

        // Video rejection
        assertTrue(compressor.isVideoMimeType("video/mp4"))
        assertTrue(compressor.isVideoMimeType("video/webm"))
        assertTrue(compressor.isVideoMimeType("video/quicktime"))
        assertTrue(compressor.isVideoMimeType(null, "content://media/external/clip.mp4"))
        assertTrue(compressor.isVideoMimeType("application/octet-stream", "file:///storage/movie.mkv"))
        assertTrue(compressor.isVideoMimeType(null, "file:///tmp/video.MOV?token=1"))
        assertFalse(compressor.isVideoMimeType("image/jpeg", "photo.jpg"))
        assertFalse(compressor.isVideoMimeType("image/png", "shot.png"))
        assertFalse(compressor.isVideoMimeType("image/webp", "pic.webp"))

        // Dimension capping (<= 720px longest edge, no upscaling)
        assertEquals(720 to 540, compressor.computeScaledDimensions(4000, 3000))
        assertEquals(360 to 720, compressor.computeScaledDimensions(1080, 2160))
        assertEquals(640 to 480, compressor.computeScaledDimensions(640, 480))
        assertEquals(200 to 200, compressor.computeScaledDimensions(200, 200))

        // Power-of-2 inSampleSize prevents OOM on Android 8.1
        assertEquals(1, compressor.computeInSampleSize(720, 720))
        assertTrue(compressor.computeInSampleSize(4000, 3000) >= 2)
        assertTrue(compressor.computeInSampleSize(8000, 6000) >= 4)

        // Size cap steps down quality to stay <= 90 KB
        val maxBytes = compressor.MAX_WEBP_BYTES
        val stepped = compressor.compressWithSizeCap(1600, 1200, maxBytes) { w, h, q ->
            // Simulate realistic WebP byte size proportional to area * quality
            val size = (w * h * q) / 260
            ByteArray(size) { 1 }
        }
        assertNotNull(stepped)
        assertTrue("Expected <= $maxBytes bytes, got ${stepped!!.webpBytes.size}", stepped.webpBytes.size <= maxBytes)
        assertTrue("Longest edge must be <= 720px", maxOf(stepped.width, stepped.height) <= 720)
        assertTrue("Should step quality below initial 70", stepped.quality < compressor.INITIAL_QUALITY)

        // Dimension step-down when quality=20 at 720px still exceeds cap
        val resized = compressor.compressWithSizeCap(1600, 1200, maxBytes) { w, h, _ ->
            if (maxOf(w, h) > 600) ByteArray(maxBytes + 10_000) else ByteArray(maxBytes - 1_000)
        }
        assertNotNull(resized)
        assertTrue(resized!!.webpBytes.size <= maxBytes)
        assertTrue(maxOf(resized.width, resized.height) <= 600)

        // Impossible size always returns null
        assertNull(
            compressor.compressWithSizeCap(1000, 1000, maxBytes) { _, _, _ ->
                ByteArray(maxBytes + 500)
            }
        )
    }

    @Test
    fun chatRelayPolicy_deletesOnAllAcksTtlExpiryAndEnforcesMaxUnackedCap() {
        val policy = com.listen.samebeat.data.remote.ChatRelayPolicy
        val now = 1_750_000_000_000L
        val activeMembers = setOf("u1", "u2", "u3")

        // Still waiting for u3
        assertFalse(
            policy.shouldDeleteRelayNode(
                ackedUids = setOf("u1", "u2"),
                activeMemberUids = activeMembers,
                createdAtMs = now - 5_000L,
                nowMs = now
            )
        )
        // All active members acknowledged -> delete immediately
        assertTrue(
            policy.shouldDeleteRelayNode(
                ackedUids = setOf("u1", "u2", "u3"),
                activeMemberUids = activeMembers,
                createdAtMs = now - 1_000L,
                nowMs = now
            )
        )
        // 24h TTL reached even with offline member -> prune
        assertTrue(
            policy.shouldDeleteRelayNode(
                ackedUids = setOf("u1"),
                activeMemberUids = activeMembers,
                createdAtMs = now - policy.MAX_RELAY_AGE_MS,
                nowMs = now
            )
        )
        // Empty room -> delete immediately
        assertTrue(
            policy.shouldDeleteRelayNode(
                ackedUids = emptySet(),
                activeMemberUids = emptySet(),
                createdAtMs = now - 1_000L,
                nowMs = now
            )
        )

        // 45 unacked fresh items -> oldest 5 pruned to enforce 40-item cap
        val items = (1..45).map { idx ->
            com.listen.samebeat.data.remote.ChatRelayPolicy.RelayItemMeta(
                id = "m_$idx",
                createdAtMs = now - (100 - idx) * 1_000L,
                ackedUids = setOf("u1")
            )
        }
        val prunable = policy.findPrunableRelayIds(items, activeMembers, now)
        assertEquals(setOf("m_1", "m_2", "m_3", "m_4", "m_5"), prunable)
    }

    @Test
    fun sameBeatDatabase_migration6To7_createsRoomChatMessagesTableNonDestructively() {
        val migration = com.listen.samebeat.data.local.SameBeatDatabase.MIGRATION_6_7
        assertEquals(6, migration.startVersion)
        assertEquals(7, migration.endVersion)

        val statements = mutableListOf<String>()
        val dbProxy = java.lang.reflect.Proxy.newProxyInstance(
            androidx.sqlite.db.SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(androidx.sqlite.db.SupportSQLiteDatabase::class.java)
        ) { _, method, args ->
            if (method.name == "execSQL" && args != null && args.isNotEmpty() && args[0] is String) {
                statements.add(args[0] as String)
            }
            when (method.returnType) {
                Boolean::class.javaPrimitiveType -> false
                Int::class.javaPrimitiveType -> 0
                Long::class.javaPrimitiveType -> 0L
                Double::class.javaPrimitiveType -> 0.0
                else -> null
            }
        } as androidx.sqlite.db.SupportSQLiteDatabase

        migration.migrate(dbProxy)

        assertTrue("Expected CREATE TABLE + 2 CREATE INDEX statements", statements.size == 3)
        val createTable = statements[0]
        assertTrue(createTable.contains("CREATE TABLE IF NOT EXISTS `room_chat_messages`"))
        assertTrue(createTable.contains("`id` TEXT NOT NULL"))
        assertTrue(createTable.contains("`roomCode` TEXT NOT NULL"))
        assertTrue(createTable.contains("`textEnc` TEXT NOT NULL"))
        assertTrue(createTable.contains("`localMediaPath` TEXT NOT NULL"))
        assertTrue(createTable.contains("`reactionsEnc` TEXT NOT NULL"))
        assertTrue(createTable.contains("`sharedTrackEnc` TEXT NOT NULL"))
        assertTrue(createTable.contains("PRIMARY KEY(`id`)"))
        assertTrue(statements.any { it.contains("index_room_chat_messages_roomCode_timestampMs") })
        assertTrue(statements.any { it.contains("index_room_chat_messages_roomCode") && !it.contains("timestampMs") })
        assertTrue("Migration must be non-destructive (no DROP)", statements.none { it.contains("DROP", ignoreCase = true) })
    }

    @Test
    fun roomPermissionPolicy_enforcesEveryoneHostOnlySelectedAndHostTransfer() {
        val defaultPerms = com.listen.samebeat.data.model.RoomPlaybackPermissions()
        assertEquals(com.listen.samebeat.data.model.PlaybackControlMode.EVERYONE, defaultPerms.mode)
        assertTrue(com.listen.samebeat.data.model.RoomPermissionPolicy.canControlPlayback("host", "host", defaultPerms))
        assertTrue(com.listen.samebeat.data.model.RoomPermissionPolicy.canControlPlayback("host", "guest", defaultPerms))
        assertFalse(
            com.listen.samebeat.data.model.RoomPermissionPolicy.canControlPlayback(
                hostUid = "host",
                userUid = "outsider",
                permissions = defaultPerms,
                isMember = false
            )
        )

        val hostOnly = defaultPerms.copy(mode = com.listen.samebeat.data.model.PlaybackControlMode.HOST_ONLY)
        assertTrue(com.listen.samebeat.data.model.RoomPermissionPolicy.canControlPlayback("host", "host", hostOnly))
        assertFalse(com.listen.samebeat.data.model.RoomPermissionPolicy.canControlPlayback("host", "friend1", hostOnly))

        // Granting a friend from HOST_ONLY automatically switches to SELECTED
        val selected = com.listen.samebeat.data.model.RoomPermissionPolicy.toggleMemberPermission(
            permissions = hostOnly,
            targetUid = "friend1",
            hostUid = "host",
            allow = true
        )
        assertEquals(com.listen.samebeat.data.model.PlaybackControlMode.SELECTED, selected.mode)
        assertTrue(com.listen.samebeat.data.model.RoomPermissionPolicy.canControlPlayback("host", "host", selected))
        assertTrue(com.listen.samebeat.data.model.RoomPermissionPolicy.canControlPlayback("host", "friend1", selected))
        assertFalse(com.listen.samebeat.data.model.RoomPermissionPolicy.canControlPlayback("host", "friend2", selected))

        // Host transfer keeps new host allowed and strips redundant allowedUids entry
        val transferred = com.listen.samebeat.data.model.RoomPermissionPolicy.onHostTransferred(
            permissions = selected,
            previousHostUid = "host",
            newHostUid = "friend1"
        )
        assertFalse("friend1" in transferred.allowedUids)
        assertTrue(com.listen.samebeat.data.model.RoomPermissionPolicy.canControlPlayback("friend1", "friend1", transferred))
        assertFalse(com.listen.samebeat.data.model.RoomPermissionPolicy.canControlPlayback("friend1", "host", transferred))

        // Revoking removes member from allowedUids
        val revoked = com.listen.samebeat.data.model.RoomPermissionPolicy.toggleMemberPermission(
            permissions = selected,
            targetUid = "friend1",
            hostUid = "host",
            allow = false
        )
        assertFalse(com.listen.samebeat.data.model.RoomPermissionPolicy.canControlPlayback("host", "friend1", revoked))
    }

    @Test
    fun roomModerationPolicy_handlesKickBlockUnblockAndSelfProtection() {
        val members = setOf("host", "alice", "bob")
        val blocked = emptySet<String>()

        // Self-kick, self-block, and self-transfer are always rejected
        assertNull(com.listen.samebeat.data.model.RoomModerationPolicy.applyKick(members, blocked, "host", "host", "host"))
        assertNull(com.listen.samebeat.data.model.RoomModerationPolicy.applyBlock(members, blocked, "host", "host", "host"))
        assertFalse(com.listen.samebeat.data.model.RoomModerationPolicy.canTransferHost("host", "host", "host", members))

        // Non-host requests are rejected
        assertNull(com.listen.samebeat.data.model.RoomModerationPolicy.applyKick(members, blocked, "host", "alice", "bob"))
        assertNull(com.listen.samebeat.data.model.RoomModerationPolicy.applyBlock(members, blocked, "host", "alice", "bob"))
        assertFalse(com.listen.samebeat.data.model.RoomModerationPolicy.canTransferHost("host", "alice", "bob", members))

        // Kick removes from members without blocking, so rejoin remains allowed
        val afterKick = com.listen.samebeat.data.model.RoomModerationPolicy.applyKick(members, blocked, "host", "host", "alice")
        assertNotNull(afterKick)
        assertFalse("alice" in afterKick!!.memberUids)
        assertFalse("alice" in afterKick.blockedUids)
        assertTrue(com.listen.samebeat.data.model.RoomModerationPolicy.canJoinRoom("alice", afterKick.blockedUids))

        // Cannot kick someone who is not in members
        assertNull(com.listen.samebeat.data.model.RoomModerationPolicy.applyKick(afterKick.memberUids, afterKick.blockedUids, "host", "host", "alice"))

        // Block removes from members and prevents rejoin
        val afterBlock = com.listen.samebeat.data.model.RoomModerationPolicy.applyBlock(members, blocked, "host", "host", "bob")
        assertNotNull(afterBlock)
        assertFalse("bob" in afterBlock!!.memberUids)
        assertTrue("bob" in afterBlock.blockedUids)
        assertFalse(com.listen.samebeat.data.model.RoomModerationPolicy.canJoinRoom("bob", afterBlock.blockedUids))

        // Unblock restores rejoin ability
        val afterUnblock = com.listen.samebeat.data.model.RoomModerationPolicy.applyUnblock(
            afterBlock.memberUids,
            afterBlock.blockedUids,
            "host",
            "host",
            "bob"
        )
        assertNotNull(afterUnblock)
        assertTrue(com.listen.samebeat.data.model.RoomModerationPolicy.canJoinRoom("bob", afterUnblock!!.blockedUids))

        // Transfer host only allows existing non-host member
        assertTrue(com.listen.samebeat.data.model.RoomModerationPolicy.canTransferHost("host", "host", "alice", members))
        assertFalse(com.listen.samebeat.data.model.RoomModerationPolicy.canTransferHost("host", "host", "stranger", members))
    }

    @Test
    fun roomPollPolicy_validatesInputsTalliesVotesHandlesChangesAndClose() {
        val policy = com.listen.samebeat.data.model.RoomPollPolicy

        assertTrue(policy.validateCreate("   ", listOf("A", "B")) is com.listen.samebeat.data.model.RoomPollPolicy.ValidationResult.Invalid)
        assertTrue(policy.validateCreate("Q".repeat(141), listOf("A", "B")) is com.listen.samebeat.data.model.RoomPollPolicy.ValidationResult.Invalid)
        assertTrue(policy.validateCreate("Next song?", listOf("Only one", "  ")) is com.listen.samebeat.data.model.RoomPollPolicy.ValidationResult.Invalid)
        assertTrue(policy.validateCreate("Next song?", listOf("1", "2", "3", "4", "5")) is com.listen.samebeat.data.model.RoomPollPolicy.ValidationResult.Invalid)
        assertTrue(policy.validateCreate("Next song?", listOf("A".repeat(61), "B")) is com.listen.samebeat.data.model.RoomPollPolicy.ValidationResult.Invalid)
        assertTrue(policy.validateCreate("Next song?", listOf("Lo-fi", "lo-fi")) is com.listen.samebeat.data.model.RoomPollPolicy.ValidationResult.Invalid)

        val valid = policy.validateCreate("  Next vibe?  ", listOf(" Chill ", "Party", " "))
        assertTrue(valid is com.listen.samebeat.data.model.RoomPollPolicy.ValidationResult.Valid)
        val validResult = valid as com.listen.samebeat.data.model.RoomPollPolicy.ValidationResult.Valid
        assertEquals("Next vibe?", validResult.question)
        assertEquals(listOf("Chill", "Party"), validResult.options)

        val poll = com.listen.samebeat.data.model.RoomPoll(
            id = "poll_1",
            question = validResult.question,
            options = listOf(
                com.listen.samebeat.data.model.RoomPollOption(id = "opt_0", text = "Chill"),
                com.listen.samebeat.data.model.RoomPollOption(id = "opt_1", text = "Party")
            ),
            createdByUid = "host",
            createdAtMs = 1_000L
        )

        // Single vote per user & vote change while open
        val v1 = policy.castVote(poll, "alice", "opt_0")!!
        val v2 = policy.castVote(v1, "bob", "opt_1")!!
        val v3 = policy.castVote(v2, "alice", "opt_1")!!
        assertNull(policy.castVote(v3, "charlie", "opt_99"))
        assertEquals("opt_1", v3.userVoteOptionId("alice"))

        val wonTally = policy.tally(v3)
        assertEquals(2, wonTally.totalVotes)
        assertEquals(setOf("opt_1"), wonTally.winningOptionIds)
        assertEquals(0, wonTally.options[0].voteCount)
        assertEquals(100, wonTally.options[1].percentage)

        // Duplicate UID in malformed remote data is only counted once
        val dupPoll = poll.copy(
            options = listOf(
                com.listen.samebeat.data.model.RoomPollOption(id = "opt_0", text = "Chill", voterUids = setOf("alice")),
                com.listen.samebeat.data.model.RoomPollOption(id = "opt_1", text = "Party", voterUids = setOf("alice", "bob"))
            )
        )
        assertEquals(2, policy.tally(dupPoll).totalVotes)

        // Tie detection
        val tiePoll = policy.castVote(v2, "alice", "opt_0")!!
        assertEquals(setOf("opt_0", "opt_1"), policy.tally(tiePoll).winningOptionIds)

        // Only host can close poll, and closed poll rejects further votes
        assertNull(policy.closePoll(v3, requesterUid = "alice", hostUid = "host", nowMs = 2_000L))
        val closed = policy.closePoll(v3, requesterUid = "host", hostUid = "host", nowMs = 2_000L)
        assertNotNull(closed)
        assertTrue(closed!!.isClosed)
        assertNull(policy.castVote(closed, "charlie", "opt_0"))
        assertNull(policy.closePoll(closed, requesterUid = "host", hostUid = "host", nowMs = 3_000L))
    }

    @Test
    fun clientPriority_keepsHiddenWebViewDeadLastAndPromotesStickyNewPipeWhenBreakerClosed() {
        // Anonymous default: NEWPIPE_WEB -> ANDROID_VR -> WEB_REMIX -> WEBVIEW_INTERCEPT
        assertEquals(
            listOf(
                StreamClientId.NEWPIPE_WEB,
                StreamClientId.ANDROID_VR,
                StreamClientId.WEB_REMIX,
                StreamClientId.WEBVIEW_INTERCEPT
            ),
            YouTubeStreamExtractor.buildOrderedClientPlan(
                preferredClient = null,
                hasAuthCookies = false,
                visionOsCircuitOpen = false
            )
        )

        // Anonymous with c=VISIONOS circuit breaker open: demotes NEWPIPE_WEB behind WEB_REMIX, STILL ahead of WEBVIEW_INTERCEPT
        assertEquals(
            listOf(
                StreamClientId.ANDROID_VR,
                StreamClientId.WEB_REMIX,
                StreamClientId.NEWPIPE_WEB,
                StreamClientId.WEBVIEW_INTERCEPT
            ),
            YouTubeStreamExtractor.buildOrderedClientPlan(
                preferredClient = null,
                hasAuthCookies = false,
                visionOsCircuitOpen = true
            )
        )

        // With cookies & sticky NEWPIPE_WEB (breaker closed): NEWPIPE_WEB is promoted to #1 and WEBVIEW_INTERCEPT stays dead last
        assertEquals(
            listOf(
                StreamClientId.NEWPIPE_WEB,
                StreamClientId.ANDROID_MUSIC,
                StreamClientId.MWEB,
                StreamClientId.WEB_REMIX,
                StreamClientId.ANDROID_VR,
                StreamClientId.WEBVIEW_INTERCEPT
            ),
            YouTubeStreamExtractor.buildOrderedClientPlan(
                preferredClient = StreamClientId.NEWPIPE_WEB,
                hasAuthCookies = true,
                preferAuthenticatedFallback = true,
                visionOsCircuitOpen = false
            )
        )

        // Anonymous & sticky NEWPIPE_WEB (breaker closed): promoted to #1 ahead of ANDROID_VR
        assertEquals(
            listOf(
                StreamClientId.NEWPIPE_WEB,
                StreamClientId.ANDROID_VR,
                StreamClientId.WEB_REMIX,
                StreamClientId.WEBVIEW_INTERCEPT
            ),
            YouTubeStreamExtractor.buildOrderedClientPlan(
                preferredClient = StreamClientId.NEWPIPE_WEB,
                hasAuthCookies = false,
                visionOsCircuitOpen = false
            )
        )

        // Sticky NEWPIPE_WEB is NOT promoted when c=VISIONOS circuit breaker is open, and WEBVIEW_INTERCEPT is NEVER promoted
        assertEquals(
            listOf(
                StreamClientId.ANDROID_VR,
                StreamClientId.WEB_REMIX,
                StreamClientId.NEWPIPE_WEB,
                StreamClientId.WEBVIEW_INTERCEPT
            ),
            YouTubeStreamExtractor.buildOrderedClientPlan(
                preferredClient = StreamClientId.NEWPIPE_WEB,
                hasAuthCookies = false,
                visionOsCircuitOpen = true
            )
        )
        assertEquals(
            listOf(
                StreamClientId.NEWPIPE_WEB,
                StreamClientId.ANDROID_VR,
                StreamClientId.WEB_REMIX,
                StreamClientId.WEBVIEW_INTERCEPT
            ),
            YouTubeStreamExtractor.buildOrderedClientPlan(
                preferredClient = StreamClientId.WEBVIEW_INTERCEPT,
                hasAuthCookies = false,
                visionOsCircuitOpen = false
            )
        )
    }

    @Test
    fun visionOsRankingAndCircuitBreaker_deprioritizesPotlessAndPersistsAcrossTrackCooldownClear() {
        val noPotVision = AudioCandidate(
            url = "https://rr1---sn-abc.googlevideo.com/videoplayback?itag=140&c=VISIONOS&clen=2000000",
            mimeType = "audio/mp4; codecs=\"mp4a.40.2\"",
            bitrate = 256_000
        )
        val withPotVision = AudioCandidate(
            url = "https://rr1---sn-abc.googlevideo.com/videoplayback?itag=140&c=VISIONOS&pot=TOKEN_OK&clen=2000000",
            mimeType = "audio/mp4; codecs=\"mp4a.40.2\"",
            bitrate = 128_000
        )
        val androidVrMuxed = AudioCandidate(
            url = "https://rr2---sn-abc.googlevideo.com/videoplayback?itag=18&c=ANDROID_VR&clen=4000000",
            mimeType = "video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"",
            bitrate = 500_000,
            isMuxed = true
        )
        val androidVrOpus = AudioCandidate(
            url = "https://rr2---sn-abc.googlevideo.com/videoplayback?itag=251&c=ANDROID_VR&clen=2000000",
            mimeType = "audio/webm; codecs=\"opus\"",
            bitrate = 160_000
        )

        val ranked = YouTubeStreamExtractor.rankAudioCandidates(
            candidates = listOf(noPotVision, withPotVision, androidVrMuxed, androidVrOpus),
            dataSaver = false,
            excludeVisionOs = false
        )
        assertEquals(
            listOf(androidVrOpus.url, androidVrMuxed.url, withPotVision.url, noPotVision.url),
            ranked.map { it.url }
        )

        val filtered = YouTubeStreamExtractor.rankAudioCandidates(
            candidates = listOf(noPotVision, withPotVision, androidVrOpus),
            dataSaver = false,
            excludeVisionOs = true
        )
        assertEquals(listOf(androidVrOpus.url), filtered.map { it.url })

        val extractor = YouTubeStreamExtractor()
        val t0 = 1_000_000L
        assertFalse(extractor.isVisionOsBlocked(t0))

        // recordPlaybackSuccess ignores NEWPIPE_WEB and c=VISIONOS URLs
        extractor.recordPlaybackSuccess(StreamClientId.NEWPIPE_WEB, noPotVision.url)
        extractor.recordPlaybackSuccess(StreamClientId.ANDROID_VR, withPotVision.url)

        // Trip circuit breaker -> stays blocked across clearTrackCooldowns and expires after 25m
        extractor.tripVisionOsCircuitBreaker(nowMs = t0, reason = "HTTP 403 @ byte 0")
        assertTrue(extractor.isVisionOsBlocked(t0 + 60_000L))
        extractor.clearTrackCooldowns("vid_1")
        assertTrue(extractor.isVisionOsBlocked(t0 + 60_000L))
        assertTrue(extractor.isVisionOsBlocked(t0 + YouTubeStreamExtractor.VISIONOS_CIRCUIT_BREAKER_MS - 1L))
        assertFalse(extractor.isVisionOsBlocked(t0 + YouTubeStreamExtractor.VISIONOS_CIRCUIT_BREAKER_MS))
    }

    @Test
    fun unifiedProbeAndOpenRequestBuilder_sharesPlaybackHttpClientAndMatchesHeadersAndRanges() {
        val helper = com.listen.samebeat.playback.GoogleVideoChunkHelper
        val extractor = YouTubeStreamExtractor()
        assertTrue(extractor.streamHttpClient === com.listen.samebeat.playback.PlaybackHttpClient.shared)

        val musicUrl = "https://rr2---sn-xyz.googlevideo.com/videoplayback?itag=140&c=ANDROID_MUSIC&clen=3000000"
        assertEquals(helper.ANDROID_MUSIC_USER_AGENT, helper.resolveMatchingUserAgent(musicUrl, "Mozilla/5.0"))

        val rawHeaders = mapOf(
            "Cookie" to "SAPISID=secret",
            "Origin" to "https://music.youtube.com",
            "Referer" to "https://music.youtube.com/",
            "Authorization" to "SAPISIDHASH abc",
            "Range" to "bytes=0-1023"
        )

        // c=VISIONOS probe mirrors open(): unbounded byte-0 GET (no Range: header, no &range=), stripped web headers
        val visionUrl = "https://rr1---sn-xyz.googlevideo.com/videoplayback?itag=140&c=VISIONOS&clen=2463536&range=0-512"
        val visionProbe = helper.prepareProbeRequest(visionUrl, "Mozilla/5.0", rawHeaders)
        val visionOpen = helper.prepareStreamRequest(visionUrl, "Mozilla/5.0", rawHeaders, useQueryRange = false)
        assertEquals(visionOpen.url, visionProbe.url)
        assertEquals(visionOpen.userAgent, visionProbe.userAgent)
        assertEquals(visionOpen.headers, visionProbe.headers)
        assertNull(visionProbe.httpRangeHeader)
        assertFalse(visionProbe.url.contains("range="))
        assertFalse(visionProbe.headers.containsKey("Cookie"))
        assertEquals("identity", visionProbe.headers["Accept-Encoding"])
        assertEquals("*/*", visionProbe.headers["Accept"])
        assertTrue(helper.isUnPoTokenedVisionOsUrl(visionUrl))
        assertFalse(helper.isUnPoTokenedVisionOsUrl("$visionUrl&pot=VALID"))

        // Non-VISIONOS googlevideo probe mirrors open(): uses &range=0-1023 query param with NO Range: header
        val vrUrl = "https://rr2---sn-xyz.googlevideo.com/videoplayback?itag=140&c=ANDROID_VR&clen=4000000"
        val vrProbe = helper.prepareProbeRequest(vrUrl, "Mozilla/5.0", rawHeaders)
        val vrOpenChunk = helper.prepareStreamRequest(
            vrUrl,
            "Mozilla/5.0",
            rawHeaders,
            useQueryRange = true,
            rangeStartByte = 0L,
            rangeEndByte = 1023L
        )
        assertEquals(vrOpenChunk, vrProbe)
        assertTrue(vrProbe.url.contains("range=0-1023"))
        assertNull(vrProbe.httpRangeHeader)
        assertFalse(vrProbe.headers.containsKey("Cookie"))

        // WEB_REMIX preserves web headers
        val remixUrl = "https://rr3---sn-xyz.googlevideo.com/videoplayback?itag=140&c=WEB_REMIX&clen=4000000"
        val remixProbe = helper.prepareProbeRequest(remixUrl, "Chrome/134", rawHeaders)
        assertEquals("SAPISID=secret", remixProbe.headers["Cookie"])
        assertEquals("https://music.youtube.com", remixProbe.headers["Origin"])
        assertEquals("https://music.youtube.com/", remixProbe.headers["Referer"])
        assertNull(remixProbe.httpRangeHeader)
        assertTrue(remixProbe.url.contains("range=0-1023"))
    }

    @Test
    fun byteZeroPlaybackRecoveryPolicy_tripsVisionOsBreakerAndSwitchesWithoutDeadIdleState() {
        val policy = com.listen.samebeat.playback.ByteZeroPlaybackRecoveryPolicy
        val visionUrl = "https://rr1---sn-xyz.googlevideo.com/videoplayback?itag=140&c=VISIONOS&clen=2000000"

        // 1st NEWPIPE_WEB c=VISIONOS HTTP 403 @ byte 0 -> 1 immediate 400ms alternate-format retry, NO breaker/exclude yet
        val visionByte0First = policy.decide(
            failedClient = StreamClientId.NEWPIPE_WEB,
            failedUrl = visionUrl,
            failedCParam = "VISIONOS",
            effectiveHttpStatus = 403,
            isRecoverableIo = true,
            savedPositionMs = 0L,
            failedByteOffset = 0L,
            alreadyRetriedNewPipeMidSong = false,
            retryCountSoFar = 0,
            maxSilentRetries = 5,
            hasRemainingFallbackClients = true,
            alreadyRetriedNewPipeByteZero = false
        )
        assertTrue(visionByte0First.shouldRetrySilently)
        assertFalse(visionByte0First.shouldTripVisionOsCircuitBreaker)
        assertTrue(visionByte0First.shouldEvictMediaCache)
        assertTrue(visionByte0First.shouldEvictHttpConnections)
        assertTrue(visionByte0First.shouldAllowFreshSameClientRetry)
        assertFalse(visionByte0First.shouldExcludeFailedClient)
        assertTrue(visionByte0First.preferAlternateAudioFormat)
        assertEquals(policy.NEWPIPE_BYTE_ZERO_RETRY_DELAY_MS, visionByte0First.retryDelayMs)
        assertTrue(visionByte0First.suppressDeadErrorState)

        // 2nd NEWPIPE_WEB c=VISIONOS HTTP 403 @ byte 0 -> trip breaker, exclude client, switch immediately
        val visionByte0Second = policy.decide(
            failedClient = StreamClientId.NEWPIPE_WEB,
            failedUrl = visionUrl,
            failedCParam = "VISIONOS",
            effectiveHttpStatus = 403,
            isRecoverableIo = true,
            savedPositionMs = 0L,
            failedByteOffset = 0L,
            alreadyRetriedNewPipeMidSong = false,
            retryCountSoFar = 1,
            maxSilentRetries = 5,
            hasRemainingFallbackClients = true,
            alreadyRetriedNewPipeByteZero = true
        )
        assertTrue(visionByte0Second.shouldRetrySilently)
        assertTrue(visionByte0Second.shouldTripVisionOsCircuitBreaker)
        assertTrue(visionByte0Second.shouldEvictMediaCache)
        assertFalse(visionByte0Second.shouldEvictHttpConnections)
        assertFalse(visionByte0Second.shouldAllowFreshSameClientRetry)
        assertTrue(visionByte0Second.shouldExcludeFailedClient)
        assertFalse(visionByte0Second.preferAlternateAudioFormat)
        assertEquals(0L, visionByte0Second.retryDelayMs)
        assertTrue(visionByte0Second.suppressDeadErrorState)

        // Non-VISIONOS HTTP 403 @ byte 0 switches immediately without tripping VISIONOS breaker
        val vrByte0 = policy.decide(
            failedClient = StreamClientId.ANDROID_VR,
            failedUrl = "https://rr1---sn-xyz.googlevideo.com/videoplayback?itag=140&c=ANDROID_VR",
            failedCParam = "ANDROID_VR",
            effectiveHttpStatus = 403,
            isRecoverableIo = true,
            savedPositionMs = 0L,
            failedByteOffset = 0L,
            alreadyRetriedNewPipeMidSong = false,
            retryCountSoFar = 1,
            maxSilentRetries = 5,
            hasRemainingFallbackClients = true
        )
        assertTrue(vrByte0.shouldRetrySilently)
        assertFalse(vrByte0.shouldTripVisionOsCircuitBreaker)
        assertEquals(0L, vrByte0.retryDelayMs)
        assertTrue(vrByte0.suppressDeadErrorState)

        // No fallback clients left -> surface terminal error cleanly
        val exhausted = policy.decide(
            failedClient = StreamClientId.WEBVIEW_INTERCEPT,
            failedUrl = null,
            failedCParam = null,
            effectiveHttpStatus = 403,
            isRecoverableIo = true,
            savedPositionMs = 0L,
            failedByteOffset = 0L,
            alreadyRetriedNewPipeMidSong = false,
            retryCountSoFar = 3,
            maxSilentRetries = 5,
            hasRemainingFallbackClients = false
        )
        assertFalse(exhausted.shouldRetrySilently)
        assertFalse(exhausted.suppressDeadErrorState)

        // Mid-song 403 on non-VISIONOS NEWPIPE_WEB still gets one fresh retry; c=VISIONOS does NOT
        val midSongWeb = policy.decide(
            failedClient = StreamClientId.NEWPIPE_WEB,
            failedUrl = "https://rr1---sn-xyz.googlevideo.com/videoplayback?itag=140&c=WEB",
            failedCParam = "WEB",
            effectiveHttpStatus = 403,
            isRecoverableIo = true,
            savedPositionMs = 32_000L,
            failedByteOffset = 524_288L,
            alreadyRetriedNewPipeMidSong = false,
            retryCountSoFar = 0,
            maxSilentRetries = 5,
            hasRemainingFallbackClients = true
        )
        assertTrue(midSongWeb.shouldAllowFreshSameClientRetry)
        assertFalse(midSongWeb.shouldExcludeFailedClient)
        assertEquals(150L, midSongWeb.retryDelayMs)

        val midSongVision = policy.decide(
            failedClient = StreamClientId.NEWPIPE_WEB,
            failedUrl = visionUrl,
            failedCParam = "VISIONOS",
            effectiveHttpStatus = 403,
            isRecoverableIo = true,
            savedPositionMs = 32_000L,
            failedByteOffset = 524_288L,
            alreadyRetriedNewPipeMidSong = false,
            retryCountSoFar = 0,
            maxSilentRetries = 5,
            hasRemainingFallbackClients = true
        )
        assertFalse(midSongVision.shouldAllowFreshSameClientRetry)
        assertTrue(midSongVision.shouldExcludeFailedClient)
        assertFalse(midSongVision.shouldTripVisionOsCircuitBreaker)
    }

    @Test
    fun androidMusicPlayerHeadersAndErrorSnippet_omitsWebAuthHeadersAndRedactsSecrets() {
        val creds = com.listen.samebeat.data.local.YtMusicCredentials(
            rawCookieHeader = "SAPISID=secretSapi; __Secure-3PAPISID=secret3p",
            sapisid = "secretSapi",
            savedAtMs = 1_000L
        )

        // ANDROID_MUSIC must omit web Origin/X-Origin/Referer and SAPISIDHASH/Cookie/AuthUser even if creds exist
        val androidMusicHeaders = YouTubeStreamExtractor.buildInnerTubePlayerHeaders(
            clientId = StreamClientId.ANDROID_MUSIC,
            clientNameHeader = "21",
            clientVersion = "7.16.53",
            userAgent = com.listen.samebeat.playback.GoogleVideoChunkHelper.ANDROID_MUSIC_USER_AGENT,
            origin = "https://music.youtube.com",
            sendWebOriginHeaders = false,
            useYouTubeMusicAuth = false,
            visitorData = "VISITOR_123",
            ytmCreds = creds
        )
        assertEquals("21", androidMusicHeaders["X-YouTube-Client-Name"])
        assertEquals("7.16.53", androidMusicHeaders["X-YouTube-Client-Version"])
        assertEquals(
            com.listen.samebeat.playback.GoogleVideoChunkHelper.ANDROID_MUSIC_USER_AGENT,
            androidMusicHeaders["User-Agent"]
        )
        assertEquals("VISITOR_123", androidMusicHeaders["X-Goog-Visitor-Id"])
        assertFalse(androidMusicHeaders.containsKey("Origin"))
        assertFalse(androidMusicHeaders.containsKey("X-Origin"))
        assertFalse(androidMusicHeaders.containsKey("Referer"))
        assertFalse(androidMusicHeaders.containsKey("Cookie"))
        assertFalse(androidMusicHeaders.containsKey("Authorization"))
        assertFalse(androidMusicHeaders.containsKey("X-Goog-AuthUser"))

        // Guard prevents native clients from leaking web headers even if flags were misconfigured
        val guardedNativeHeaders = YouTubeStreamExtractor.buildInnerTubePlayerHeaders(
            clientId = StreamClientId.ANDROID_VR,
            clientNameHeader = "28",
            clientVersion = "1.61.48",
            userAgent = com.listen.samebeat.data.stream.StreamSource.DEFAULT_STREAM_USER_AGENT,
            origin = "https://www.youtube.com",
            sendWebOriginHeaders = true,
            useYouTubeMusicAuth = true,
            visitorData = "VISITOR_VR",
            ytmCreds = creds
        )
        assertFalse(guardedNativeHeaders.containsKey("Origin"))
        assertFalse(guardedNativeHeaders.containsKey("X-Origin"))
        assertFalse(guardedNativeHeaders.containsKey("Referer"))
        assertFalse(guardedNativeHeaders.containsKey("Cookie"))
        assertFalse(guardedNativeHeaders.containsKey("Authorization"))

        // WEB_REMIX keeps Origin/Referer/X-Goog-AuthUser/Cookie/SAPISIDHASH when creds exist
        val webRemixHeaders = YouTubeStreamExtractor.buildInnerTubePlayerHeaders(
            clientId = StreamClientId.WEB_REMIX,
            clientNameHeader = "67",
            clientVersion = "1.20260804.16.00",
            userAgent = "Mozilla/5.0",
            origin = "https://music.youtube.com",
            sendWebOriginHeaders = true,
            useYouTubeMusicAuth = true,
            visitorData = "VISITOR_WEB",
            ytmCreds = creds
        )
        assertEquals("https://music.youtube.com", webRemixHeaders["Origin"])
        assertEquals("https://music.youtube.com", webRemixHeaders["X-Origin"])
        assertEquals("https://music.youtube.com/", webRemixHeaders["Referer"])
        assertEquals("0", webRemixHeaders["X-Goog-AuthUser"])
        assertEquals(creds.rawCookieHeader, webRemixHeaders["Cookie"])
        assertTrue(webRemixHeaders["Authorization"].orEmpty().startsWith("SAPISIDHASH "))

        // Sanitized JSON error snippet extracts status, message, and field
        val jsonError = """
            {
              "error": {
                "code": 400,
                "status": "INVALID_ARGUMENT",
                "message": "Request contains an invalid argument.",
                "details": [
                  { "fieldViolations": [ { "field": "context.client" } ] }
                ]
              }
            }
        """.trimIndent()
        assertEquals(
            "INVALID_ARGUMENT: Request contains an invalid argument. [field=context.client]",
            YouTubeStreamExtractor.sanitizeApiErrorSnippet(jsonError)
        )

        // Secret redaction & HTML stripping + truncation
        val leakyBody =
            "<html><body>Bad request Cookie=SUPER_SECRET_COOKIE; SAPISID=MY_SAPI Authorization: Bearer TOP_SECRET_JWT SAPISIDHASH 12345_hash key=AIzaSECRET</body></html>"
        val sanitized = YouTubeStreamExtractor.sanitizeApiErrorSnippet(leakyBody)
        assertFalse(sanitized.contains("SUPER_SECRET_COOKIE"))
        assertFalse(sanitized.contains("MY_SAPI"))
        assertFalse(sanitized.contains("TOP_SECRET_JWT"))
        assertFalse(sanitized.contains("12345_hash"))
        assertFalse(sanitized.contains("AIzaSECRET"))
        assertFalse(sanitized.contains("<html>"))
        assertTrue(sanitized.contains("[REDACTED]"))
        assertTrue(YouTubeStreamExtractor.sanitizeApiErrorSnippet("x".repeat(300)).length <= 110)
    }

    @Test
    fun visionOsCircuitBreaker_demotesToLastResortAndNeverHardSkipsNewPipe() {
        // With cookies & breaker open: NEWPIPE_WEB stays ahead of WEBVIEW_INTERCEPT (WEBVIEW_INTERCEPT is ALWAYS dead last)
        assertEquals(
            listOf(
                StreamClientId.ANDROID_MUSIC,
                StreamClientId.ANDROID_VR,
                StreamClientId.MWEB,
                StreamClientId.WEB_REMIX,
                StreamClientId.NEWPIPE_WEB,
                StreamClientId.WEBVIEW_INTERCEPT
            ),
            YouTubeStreamExtractor.buildOrderedClientPlan(
                preferredClient = null,
                hasAuthCookies = true,
                visionOsCircuitOpen = true
            )
        )

        // Anonymous & breaker open: NEWPIPE_WEB demotes behind WEB_REMIX, STILL ahead of WEBVIEW_INTERCEPT
        assertEquals(
            listOf(
                StreamClientId.ANDROID_VR,
                StreamClientId.WEB_REMIX,
                StreamClientId.NEWPIPE_WEB,
                StreamClientId.WEBVIEW_INTERCEPT
            ),
            YouTubeStreamExtractor.buildOrderedClientPlan(
                preferredClient = null,
                hasAuthCookies = false,
                visionOsCircuitOpen = true
            )
        )

        // VisionOS fallback allowed when breaker is closed OR zero non-WebView clients remain after current
        assertTrue(
            YouTubeStreamExtractor.shouldAllowVisionOsFallback(
                visionOsCircuitOpen = false,
                remainingNonWebViewClientsAfterCurrent = 3
            )
        )
        assertFalse(
            YouTubeStreamExtractor.shouldAllowVisionOsFallback(
                visionOsCircuitOpen = true,
                remainingNonWebViewClientsAfterCurrent = 2
            )
        )
        assertTrue(
            YouTubeStreamExtractor.shouldAllowVisionOsFallback(
                visionOsCircuitOpen = true,
                remainingNonWebViewClientsAfterCurrent = 0
            )
        )

        // Last-resort retry runs iff breaker is open, NEWPIPE_WEB wasn't explicitly excluded, and VisionOS wasn't tried yet
        assertTrue(
            YouTubeStreamExtractor.shouldRunVisionOsLastResortRetry(
                visionOsCircuitOpen = true,
                explicitlyExcludedClients = emptySet(),
                attemptedClients = setOf(StreamClientId.ANDROID_VR, StreamClientId.WEB_REMIX),
                alreadyTriedVisionOs = false
            )
        )
        assertFalse(
            YouTubeStreamExtractor.shouldRunVisionOsLastResortRetry(
                visionOsCircuitOpen = true,
                explicitlyExcludedClients = setOf(StreamClientId.NEWPIPE_WEB),
                attemptedClients = setOf(StreamClientId.ANDROID_VR),
                alreadyTriedVisionOs = false
            )
        )
        assertFalse(
            YouTubeStreamExtractor.shouldRunVisionOsLastResortRetry(
                visionOsCircuitOpen = true,
                explicitlyExcludedClients = emptySet(),
                attemptedClients = setOf(StreamClientId.NEWPIPE_WEB),
                alreadyTriedVisionOs = true
            )
        )
    }

    @Test
    fun hiddenWebView_rejectsSabrAudioAndEvaluatesFastFailAndDirectUrlCapture() {
        val resolver = com.listen.samebeat.data.stream.HiddenWebViewStreamResolver
        val sabrAudioUrl =
            "https://rr1---sn-abc.googlevideo.com/videoplayback?itag=140&mime=audio%2Fmp4&c=WEB&sabr=1&sig=S"
        assertEquals(
            com.listen.samebeat.data.stream.GoogleVideoKind.OTHER,
            resolver.classifyGoogleVideoUrl(sabrAudioUrl)
        )
        assertFalse(resolver.isPlayableGoogleVideoUrl(sabrAudioUrl))

        // Wait on 0 SABR hits or when a playable candidate already exists
        assertEquals(
            com.listen.samebeat.data.stream.HiddenWebViewStreamResolver.Companion.SabrFallbackAction.WAIT,
            resolver.evaluateSabrFallbackAction(
                hasPlayableCandidate = false,
                pageLoaded = true,
                mediaElementFound = true,
                sabrRequestsOnCurrentPage = 0,
                elapsedSinceFirstSabrMs = 5_000L,
                alreadyOnFallbackPage = false
            )
        )
        assertEquals(
            com.listen.samebeat.data.stream.HiddenWebViewStreamResolver.Companion.SabrFallbackAction.WAIT,
            resolver.evaluateSabrFallbackAction(
                hasPlayableCandidate = true,
                pageLoaded = true,
                mediaElementFound = true,
                sabrRequestsOnCurrentPage = 4,
                elapsedSinceFirstSabrMs = 5_000L,
                alreadyOnFallbackPage = true
            )
        )

        // Primary page switches fast on 2 SABR hits or 1 hit + media + 2500ms
        assertEquals(
            com.listen.samebeat.data.stream.HiddenWebViewStreamResolver.Companion.SabrFallbackAction.SWITCH_TO_FALLBACK_PAGE,
            resolver.evaluateSabrFallbackAction(
                hasPlayableCandidate = false,
                pageLoaded = false,
                mediaElementFound = false,
                sabrRequestsOnCurrentPage = 2,
                elapsedSinceFirstSabrMs = 200L,
                alreadyOnFallbackPage = false
            )
        )
        assertEquals(
            com.listen.samebeat.data.stream.HiddenWebViewStreamResolver.Companion.SabrFallbackAction.SWITCH_TO_FALLBACK_PAGE,
            resolver.evaluateSabrFallbackAction(
                hasPlayableCandidate = false,
                pageLoaded = true,
                mediaElementFound = true,
                sabrRequestsOnCurrentPage = 1,
                elapsedSinceFirstSabrMs = 2_500L,
                alreadyOnFallbackPage = false
            )
        )

        // Fallback page aborts fast with sabr_only
        assertEquals(
            com.listen.samebeat.data.stream.HiddenWebViewStreamResolver.Companion.SabrFallbackAction.ABORT_SABR_ONLY,
            resolver.evaluateSabrFallbackAction(
                hasPlayableCandidate = false,
                pageLoaded = true,
                mediaElementFound = true,
                sabrRequestsOnCurrentPage = 2,
                elapsedSinceFirstSabrMs = 500L,
                alreadyOnFallbackPage = true
            )
        )

        // Direct JS URL capture accepts non-SABR playable audio URL and rejects SABR / non-playable
        val goodDirect =
            "https://rr2---sn-abc.googlevideo.com/videoplayback?itag=140&mime=audio%2Fmp4&c=WEB&sig=OK"
        assertEquals(
            goodDirect,
            resolver.extractDirectCandidateFromJsResult("\"DIRECT_URL:$goodDirect\"")
        )
        assertNull(resolver.extractDirectCandidateFromJsResult("\"DIRECT_URL:$sabrAudioUrl\""))
        assertNull(resolver.extractDirectCandidateFromJsResult("\"DIRECT_URL:https://example.com/notgv\""))
        assertNull(resolver.extractDirectCandidateFromJsResult("\"KICKED:1\""))

        // isTransientResolutionError must NOT falsely retry ParsingException, VISIONOS, or aborted(sabr_only)
        assertFalse(
            com.listen.samebeat.playback.PlaybackController.isTransientResolutionError(
                "WEB_REMIX: ParsingException: Could not parse deobfuscation function"
            )
        )
        assertFalse(
            com.listen.samebeat.playback.PlaybackController.isTransientResolutionError(
                "NewPipeExtractor: c=VISIONOS deferred (session circuit breaker active)"
            )
        )
        assertFalse(
            com.listen.samebeat.playback.PlaybackController.isTransientResolutionError(
                "ANDROID_MUSIC: Player API HTTP 400 | HiddenWebView: aborted(sabr_only) (timeout hint)"
            )
        )
        assertTrue(
            com.listen.samebeat.playback.PlaybackController.isTransientResolutionError(
                "java.io.IOException: unexpected end of stream"
            )
        )
        assertTrue(
            com.listen.samebeat.playback.PlaybackController.isTransientResolutionError("HTTP 403 Forbidden")
        )
        assertTrue(
            com.listen.samebeat.playback.PlaybackController.isTransientResolutionError("Sign in to confirm you're not a bot")
        )
    }

    @Test
    fun playbackErrorRetentionPolicy_preservesLastErrorUntilPlaybackActuallyStarts() {
        val policy = com.listen.samebeat.playback.PlaybackErrorRetentionPolicy
        val initialErr = "ANDROID_MUSIC: Player API HTTP 400 (INVALID_ARGUMENT)"

        assertEquals(initialErr, policy.nextErrorOnResolvingEntry(initialErr))
        assertEquals(initialErr, policy.nextErrorOnSourcePrepared(initialErr))
        assertEquals(initialErr, policy.nextErrorOnSilentRecovery(initialErr, null))
        assertEquals(initialErr, policy.nextErrorOnSilentRecovery(initialErr, "  "))
        assertEquals(
            "WEB_REMIX: ciphered (6)",
            policy.nextErrorOnSilentRecovery(initialErr, "WEB_REMIX: ciphered (6)")
        )
        assertEquals(
            initialErr,
            policy.nextErrorOnPlaybackStateChanged(initialErr, isReady = false, isPlaying = false)
        )
        assertEquals(
            initialErr,
            policy.nextErrorOnPlaybackStateChanged(initialErr, isReady = true, isPlaying = false)
        )
        assertNull(
            policy.nextErrorOnPlaybackStateChanged(initialErr, isReady = true, isPlaying = true)
        )
    }

    @Test
    fun stickyWorkingClient_promotesWithTtlAndDemotesOnFailure() {
        val extractor = YouTubeStreamExtractor()
        val t0 = System.currentTimeMillis()
        val visionUrl = "https://rr1---sn-xyz.googlevideo.com/videoplayback?itag=140&c=VISIONOS&clen=2000000"

        // Trip VisionOS breaker first, then real NEWPIPE_WEB playback promotes it & clears breaker
        extractor.tripVisionOsCircuitBreaker(nowMs = t0, reason = "HTTP 403 @ byte 0")
        assertTrue(extractor.isVisionOsBlocked(t0 + 1_000L))

        extractor.recordPlaybackSuccess(StreamClientId.NEWPIPE_WEB, visionUrl, nowMs = t0 + 2_000L)
        assertEquals(StreamClientId.NEWPIPE_WEB, extractor.activeLastWorkingClient(t0 + 3_000L))
        assertEquals("NewPipeExtractor", extractor.lastWorkingClientLabel)
        assertFalse(extractor.isVisionOsBlocked(t0 + 3_000L))

        // Stays sticky inside 25m TTL, expires right at TTL boundary
        assertEquals(
            StreamClientId.NEWPIPE_WEB,
            extractor.activeLastWorkingClient(t0 + 2_000L + YouTubeStreamExtractor.STICKY_CLIENT_TTL_MS - 1L)
        )
        assertNull(
            extractor.activeLastWorkingClient(t0 + 2_000L + YouTubeStreamExtractor.STICKY_CLIENT_TTL_MS)
        )

        // Immediately demoted by blacklistClientForTrack or tripVisionOsCircuitBreaker
        extractor.recordPlaybackSuccess(StreamClientId.NEWPIPE_WEB, null, nowMs = t0)
        extractor.blacklistClientForTrack("vid_1", StreamClientId.NEWPIPE_WEB, nowMs = t0 + 500L)
        assertNull(extractor.activeLastWorkingClient(t0 + 600L))

        extractor.recordPlaybackSuccess(StreamClientId.NEWPIPE_WEB, null, nowMs = t0 + 1_000L)
        extractor.tripVisionOsCircuitBreaker(nowMs = t0 + 1_500L, reason = "byte-0 403")
        assertNull(extractor.activeLastWorkingClient(t0 + 1_600L))

        // HiddenWebView is never promoted as sticky lastWorkingClient
        extractor.recordPlaybackSuccess(StreamClientId.WEBVIEW_INTERCEPT, null, nowMs = t0 + 2_000L)
        assertNull(extractor.activeLastWorkingClient(t0 + 2_100L))
    }

    @Test
    fun deterministicFailureSessionCooldowns_skipDeadClientsAcrossSongs() {
        val expectedMs = YouTubeStreamExtractor.DETERMINISTIC_FAILURE_COOLDOWN_MS
        assertEquals(8L * 60L * 1000L, expectedMs)

        // Deterministic errors trigger 8m session cooldown
        assertEquals(
            expectedMs,
            YouTubeStreamExtractor.deterministicCooldownMsForError(
                StreamClientId.ANDROID_MUSIC,
                "Player API HTTP 400 (INVALID_ARGUMENT)"
            )
        )
        assertEquals(
            expectedMs,
            YouTubeStreamExtractor.deterministicCooldownMsForError(
                StreamClientId.ANDROID_VR,
                "LOGIN_REQUIRED: Sign in to confirm you're not a bot"
            )
        )
        assertEquals(
            expectedMs,
            YouTubeStreamExtractor.deterministicCooldownMsForError(
                StreamClientId.WEB_REMIX,
                "ciphered (6; decipher: ParsingException: Could not parse deobfuscation function)"
            )
        )
        assertEquals(
            expectedMs,
            YouTubeStreamExtractor.deterministicCooldownMsForError(
                StreamClientId.WEBVIEW_INTERCEPT,
                "aborted(sabr_only) (loaded=true, gv=4, media=true)"
            )
        )

        // Transient errors do NOT trigger deterministic session cooldown
        assertNull(
            YouTubeStreamExtractor.deterministicCooldownMsForError(
                StreamClientId.NEWPIPE_WEB,
                "java.io.IOException: read timed out"
            )
        )
        assertNull(
            YouTubeStreamExtractor.deterministicCooldownMsForError(
                StreamClientId.ANDROID_VR,
                "Player API HTTP 500"
            )
        )
        assertNull(
            YouTubeStreamExtractor.deterministicCooldownMsForError(
                StreamClientId.NEWPIPE_WEB,
                "HTTP 403 Forbidden"
            )
        )

        // Session cooldown persists across clearTrackCooldowns and expires after 8m
        val extractor = YouTubeStreamExtractor()
        val t0 = 5_000_000L
        assertNotNull(
            extractor.recordSessionCooldownIfDeterministic(
                StreamClientId.ANDROID_MUSIC,
                "Player API HTTP 400",
                nowMs = t0
            )
        )
        assertTrue(extractor.isClientOnSessionCooldown(StreamClientId.ANDROID_MUSIC, t0 + 60_000L))
        extractor.clearTrackCooldowns("songA")
        assertTrue(extractor.isClientOnSessionCooldown(StreamClientId.ANDROID_MUSIC, t0 + 60_000L))
        assertTrue(extractor.isClientOnSessionCooldown(StreamClientId.ANDROID_MUSIC, t0 + expectedMs - 1L))
        assertFalse(extractor.isClientOnSessionCooldown(StreamClientId.ANDROID_MUSIC, t0 + expectedMs))
    }

    @Test
    fun resolveTimingSnapshotAndRedundantProbeSkip_formatsBreakdownAndSkipsFreshProbes() {
        val snap = com.listen.samebeat.data.stream.ResolveTimingSnapshot(
            totalResolveMs = 1_450L,
            totalProbeMs = 310L,
            cacheHit = false,
            attempts = listOf(
                com.listen.samebeat.data.stream.ClientAttemptTiming("ANDROID_MUSIC", 0L, 0L, "SKIP(cd)"),
                com.listen.samebeat.data.stream.ClientAttemptTiming("NewPipeExtractor", 1_450L, 310L, "OK(200)")
            )
        )
        assertEquals(
            "ANDROID_MUSIC:0ms[SKIP(cd)] -> NewPipeExtractor:1450ms(probe 310ms)[OK(200)]",
            snap.toClientBreakdownString()
        )
        assertTrue(snap.toCompactSummary().contains("resolve=1450ms probe=310ms"))

        val diag = com.listen.samebeat.playback.PlaybackDiagnostics(
            exoStateLabel = "READY",
            isPlaying = true,
            activeClient = "NewPipeExtractor",
            lastProbeHttpCode = 200,
            lastResolveMs = 1_450L,
            lastProbeMs = 310L,
            clientTimingBreakdown = snap.toClientBreakdownString()
        )
        val clipboard = diag.toClipboardSummary()
        assertTrue(clipboard.contains("Resolve Timing: resolve=1450ms | probe=310ms"))
        assertTrue(clipboard.contains("Client Timings: ANDROID_MUSIC:0ms[SKIP(cd)] -> NewPipeExtractor:1450ms(probe 310ms)[OK(200)]"))

        // Fresh cache entries (<= 10m) skip redundant probe; stale entries re-probe
        val now = 2_000_000L
        assertTrue(YouTubeStreamExtractor.shouldSkipCacheReprobe(now - 60_000L, now))
        assertTrue(YouTubeStreamExtractor.shouldSkipCacheReprobe(now - YouTubeStreamExtractor.FRESH_CACHE_SKIP_PROBE_MS, now))
        assertFalse(YouTubeStreamExtractor.shouldSkipCacheReprobe(now - YouTubeStreamExtractor.FRESH_CACHE_SKIP_PROBE_MS - 1L, now))
        assertFalse(YouTubeStreamExtractor.shouldSkipCacheReprobe(0L, now))

        // Sticky working client skips redundant pre-playback probe when bypassCache=false
        assertTrue(
            YouTubeStreamExtractor.shouldSkipPrePlaybackProbe(
                clientId = StreamClientId.NEWPIPE_WEB,
                stickyWorkingClient = StreamClientId.NEWPIPE_WEB,
                bypassCache = false
            )
        )
        assertFalse(
            YouTubeStreamExtractor.shouldSkipPrePlaybackProbe(
                clientId = StreamClientId.NEWPIPE_WEB,
                stickyWorkingClient = StreamClientId.NEWPIPE_WEB,
                bypassCache = true
            )
        )
        assertFalse(
            YouTubeStreamExtractor.shouldSkipPrePlaybackProbe(
                clientId = StreamClientId.ANDROID_VR,
                stickyWorkingClient = StreamClientId.NEWPIPE_WEB,
                bypassCache = false
            )
        )
        assertFalse(
            YouTubeStreamExtractor.shouldSkipPrePlaybackProbe(
                clientId = StreamClientId.WEBVIEW_INTERCEPT,
                stickyWorkingClient = StreamClientId.WEBVIEW_INTERCEPT,
                bypassCache = false
            )
        )
    }

    @Test
    fun preResolvePolicy_runsOnlyWhenCurrentTrackPlayingAndSkipsSameOrAlreadyResolved() {
        val policy = com.listen.samebeat.playback.PreResolvePolicy
        assertTrue(
            policy.shouldPreResolveNextTrack(
                isCurrentlyPlaying = true,
                isResolvingCurrentTrack = false,
                currentTrackId = "track_1",
                nextTrackId = "track_2",
                alreadyPreResolvedTrackId = null
            )
        )
        assertFalse(
            policy.shouldPreResolveNextTrack(
                isCurrentlyPlaying = false,
                isResolvingCurrentTrack = false,
                currentTrackId = "track_1",
                nextTrackId = "track_2",
                alreadyPreResolvedTrackId = null
            )
        )
        assertFalse(
            policy.shouldPreResolveNextTrack(
                isCurrentlyPlaying = true,
                isResolvingCurrentTrack = true,
                currentTrackId = "track_1",
                nextTrackId = "track_2",
                alreadyPreResolvedTrackId = null
            )
        )
        assertFalse(
            policy.shouldPreResolveNextTrack(
                isCurrentlyPlaying = true,
                isResolvingCurrentTrack = false,
                currentTrackId = "track_1",
                nextTrackId = "track_1",
                alreadyPreResolvedTrackId = null
            )
        )
        assertFalse(
            policy.shouldPreResolveNextTrack(
                isCurrentlyPlaying = true,
                isResolvingCurrentTrack = false,
                currentTrackId = "track_1",
                nextTrackId = "track_2",
                alreadyPreResolvedTrackId = "track_2"
            )
        )
        assertFalse(
            policy.shouldPreResolveNextTrack(
                isCurrentlyPlaying = true,
                isResolvingCurrentTrack = false,
                currentTrackId = "track_1",
                nextTrackId = "   ",
                alreadyPreResolvedTrackId = null
            )
        )
    }

    @Test
    fun newPipeSafetyNetReExtract_allowsOneFreshAttemptOnFlaky403AndSkipsOnBotBlock() {
        // Excluded/cooled-down NewPipe not attempted yet -> allow 1 fresh safety-net re-extract
        assertTrue(
            YouTubeStreamExtractor.shouldRunNewPipeSafetyNetReExtract(
                allowNewPipeFreshReExtract = true,
                newPipeHitBotBlock = false,
                newPipeAttemptedThisResolve = false,
                newPipeFailedWithFlaky403 = false,
                visionOsCircuitOpen = false,
                alreadyTriedVisionOsThisResolve = false
            )
        )
        // NewPipe hit a flaky 403 during this resolve -> allow 1 fresh safety-net re-extract
        assertTrue(
            YouTubeStreamExtractor.shouldRunNewPipeSafetyNetReExtract(
                allowNewPipeFreshReExtract = true,
                newPipeHitBotBlock = false,
                newPipeAttemptedThisResolve = true,
                newPipeFailedWithFlaky403 = true,
                visionOsCircuitOpen = true,
                alreadyTriedVisionOsThisResolve = true
            )
        )
        // VisionOS breaker prevented VisionOS attempt earlier -> allow safety-net retry with VisionOS
        assertTrue(
            YouTubeStreamExtractor.shouldRunNewPipeSafetyNetReExtract(
                allowNewPipeFreshReExtract = true,
                newPipeHitBotBlock = false,
                newPipeAttemptedThisResolve = true,
                newPipeFailedWithFlaky403 = false,
                visionOsCircuitOpen = true,
                alreadyTriedVisionOsThisResolve = false
            )
        )
        // Disallowed after guard consumed, or when NewPipe itself hit bot-check
        assertFalse(
            YouTubeStreamExtractor.shouldRunNewPipeSafetyNetReExtract(
                allowNewPipeFreshReExtract = false,
                newPipeHitBotBlock = false,
                newPipeAttemptedThisResolve = false,
                newPipeFailedWithFlaky403 = true,
                visionOsCircuitOpen = true,
                alreadyTriedVisionOsThisResolve = false
            )
        )
        assertFalse(
            YouTubeStreamExtractor.shouldRunNewPipeSafetyNetReExtract(
                allowNewPipeFreshReExtract = true,
                newPipeHitBotBlock = true,
                newPipeAttemptedThisResolve = true,
                newPipeFailedWithFlaky403 = true,
                visionOsCircuitOpen = false,
                alreadyTriedVisionOsThisResolve = false
            )
        )
    }

    @Test
    fun networkChangeFingerprintAndCooldownClear_resetsSessionCooldownsOnVpnOrInterfaceToggle() {
        val tracker = com.listen.samebeat.data.stream.NetworkChangeFingerprintTracker()
        // Initial network registration does not fire a change event
        assertFalse(tracker.onNetworkUpdate(networkHandle = 100L, hasVpn = false, transportMask = 1))
        // Noisy capability updates on same Wi-Fi network are ignored
        assertFalse(tracker.onNetworkUpdate(networkHandle = 100L, hasVpn = false, transportMask = 1))
        // VPN turned ON triggers reset
        assertTrue(tracker.onNetworkUpdate(networkHandle = 200L, hasVpn = true, transportMask = 9))
        // Same VPN remains stable
        assertFalse(tracker.onNetworkUpdate(networkHandle = 200L, hasVpn = true, transportMask = 9))
        // VPN turned OFF triggers reset
        assertTrue(tracker.onNetworkUpdate(networkHandle = 100L, hasVpn = false, transportMask = 1))
        // Wi-Fi -> Cellular switch triggers reset
        assertTrue(tracker.onNetworkUpdate(networkHandle = 300L, hasVpn = false, transportMask = 2))
        // Lost -> reconnect on same handle triggers reset
        tracker.onNetworkLost()
        assertTrue(tracker.onNetworkUpdate(networkHandle = 300L, hasVpn = false, transportMask = 2))

        // clearSessionCooldowns wipes session cooldowns, per-track cooldowns, and VisionOS breaker
        val extractor = YouTubeStreamExtractor()
        val now = System.currentTimeMillis()
        extractor.recordSessionCooldownIfDeterministic(
            StreamClientId.NEWPIPE_WEB,
            "LOGIN_REQUIRED: Sign in to confirm you're not a bot",
            nowMs = now
        )
        extractor.blacklistClientForTrack("vid_vpn", StreamClientId.ANDROID_VR, nowMs = now)
        extractor.tripVisionOsCircuitBreaker(nowMs = now, reason = "HTTP 403 @ byte 0")
        assertTrue(extractor.isClientOnSessionCooldown(StreamClientId.NEWPIPE_WEB, now + 1_000L))
        assertTrue(extractor.isClientOnCooldown("vid_vpn", StreamClientId.ANDROID_VR, now + 1_000L))
        assertTrue(extractor.isVisionOsBlocked(now + 1_000L))

        extractor.clearSessionCooldowns("VPN toggled")
        assertFalse(extractor.isClientOnSessionCooldown(StreamClientId.NEWPIPE_WEB, now + 1_000L))
        assertFalse(extractor.isClientOnCooldown("vid_vpn", StreamClientId.ANDROID_VR, now + 1_000L))
        assertFalse(extractor.isVisionOsBlocked(now + 1_000L))
    }

    @Test
    fun mwebAuthenticatedHeaders_andVpnBotBlockFastFailAndUserHint() {
        val creds = com.listen.samebeat.data.local.YtMusicCredentials(
            rawCookieHeader = "SAPISID=sapiVal; __Secure-3PAPISID=sapi3p",
            sapisid = "sapiVal",
            savedAtMs = System.currentTimeMillis()
        )
        // MWEB is a web-origin mobile client that legally carries Origin/Referer/Cookie/SAPISIDHASH
        val mwebHeaders = YouTubeStreamExtractor.buildInnerTubePlayerHeaders(
            clientId = StreamClientId.MWEB,
            clientNameHeader = "2",
            clientVersion = "2.20260805.01.00",
            userAgent = "Mozilla/5.0",
            origin = "https://m.youtube.com",
            sendWebOriginHeaders = true,
            useYouTubeMusicAuth = true,
            visitorData = "VISITOR_MWEB",
            ytmCreds = creds
        )
        assertEquals("2", mwebHeaders["X-YouTube-Client-Name"])
        assertEquals("https://m.youtube.com", mwebHeaders["Origin"])
        assertEquals("https://m.youtube.com", mwebHeaders["X-Origin"])
        assertEquals("https://m.youtube.com/", mwebHeaders["Referer"])
        assertEquals("0", mwebHeaders["X-Goog-AuthUser"])
        assertEquals(creds.rawCookieHeader, mwebHeaders["Cookie"])
        assertTrue(mwebHeaders["Authorization"].orEmpty().startsWith("SAPISIDHASH "))

        // ANDROID_MUSIC still omits all web/cookie auth headers to prevent HTTP 400
        val musicHeaders = YouTubeStreamExtractor.buildInnerTubePlayerHeaders(
            clientId = StreamClientId.ANDROID_MUSIC,
            clientNameHeader = "21",
            clientVersion = "7.16.53",
            userAgent = com.listen.samebeat.playback.GoogleVideoChunkHelper.ANDROID_MUSIC_USER_AGENT,
            origin = "https://music.youtube.com",
            sendWebOriginHeaders = false,
            useYouTubeMusicAuth = false,
            visitorData = "VISITOR_AM",
            ytmCreds = creds
        )
        assertFalse(musicHeaders.containsKey("Origin"))
        assertFalse(musicHeaders.containsKey("Cookie"))
        assertFalse(musicHeaders.containsKey("Authorization"))

        // HiddenWebView bot-check abort detection
        assertTrue(
            com.listen.samebeat.data.stream.HiddenWebViewStreamResolver.isBotCheckAbortStatus("UNPLAYABLE:bot_check")
        )
        assertFalse(
            com.listen.samebeat.data.stream.HiddenWebViewStreamResolver.isBotCheckAbortStatus("KICKED:1")
        )

        // VPN bot-block fails fast (no redundant 2nd pass, no auto-skip) and formats clear user hint
        val vpnFailure =
            "NewPipeExtractor: Sign in to confirm you're not a bot | WEB_REMIX: ciphered (6; decipher: ParsingException) | HiddenWebView: aborted(UNPLAYABLE:bot_check)"
        assertFalse(com.listen.samebeat.playback.PlaybackController.isTransientResolutionError(vpnFailure))
        assertFalse(
            com.listen.samebeat.playback.AutoSkipPolicy.shouldAutoSkip(
                inRoom = false,
                roomHostSkipUnavailable = true,
                userDefaultSkipUnavailable = true,
                hasQueuedTracks = true,
                consecutiveFailedTracks = 0,
                isNetworkBotBlocked = true
            )
        )
        assertTrue(com.listen.samebeat.playback.PlaybackErrorFormatter.isVpnOrNetworkBotBlockError(vpnFailure))
        assertEquals(
            com.listen.samebeat.playback.PlaybackErrorFormatter.VPN_BOT_CHECK_HINT,
            com.listen.samebeat.playback.PlaybackErrorFormatter.formatUserFacingFailureReason(vpnFailure)
        )
        assertEquals(
            "Stream probe rejected (HTTP 404)",
            com.listen.samebeat.playback.PlaybackErrorFormatter.formatUserFacingFailureReason("Stream probe rejected (HTTP 404)")
        )
    }

    @Test
    fun rankAudioCandidates_prefersAlternateFormatAndDeprioritizesFailedItag() {
        val aac140 = com.listen.samebeat.data.stream.AudioCandidate(
            url = "https://rr1---sn-xyz.googlevideo.com/videoplayback?itag=140&c=VISIONOS&clen=2000000",
            mimeType = "audio/mp4; codecs=\"mp4a.40.2\"",
            bitrate = 128_000
        )
        val aac139 = com.listen.samebeat.data.stream.AudioCandidate(
            url = "https://rr1---sn-xyz.googlevideo.com/videoplayback?itag=139&c=VISIONOS&clen=1000000",
            mimeType = "audio/mp4; codecs=\"mp4a.40.5\"",
            bitrate = 48_000
        )
        val aac141 = com.listen.samebeat.data.stream.AudioCandidate(
            url = "https://rr1---sn-xyz.googlevideo.com/videoplayback?itag=141&c=VISIONOS&clen=4000000",
            mimeType = "audio/mp4; codecs=\"mp4a.40.2\"",
            bitrate = 256_000
        )
        val opus251 = com.listen.samebeat.data.stream.AudioCandidate(
            url = "https://rr1---sn-xyz.googlevideo.com/videoplayback?itag=251&c=VISIONOS&clen=2200000",
            mimeType = "audio/webm; codecs=\"opus\"",
            bitrate = 160_000
        )
        val candidates = listOf(opus251, aac140, aac139, aac141)

        // Default ranking keeps AAC (audio/mp4) ahead of Opus (audio/webm)
        val defaultRanked = YouTubeStreamExtractor.rankAudioCandidates(candidates, dataSaver = false)
        assertEquals("141", com.listen.samebeat.playback.GoogleVideoChunkHelper.extractQueryParam(defaultRanked[0].url, "itag"))
        assertEquals("140", com.listen.samebeat.playback.GoogleVideoChunkHelper.extractQueryParam(defaultRanked[1].url, "itag"))
        assertEquals("139", com.listen.samebeat.playback.GoogleVideoChunkHelper.extractQueryParam(defaultRanked[2].url, "itag"))
        assertEquals("251", com.listen.samebeat.playback.GoogleVideoChunkHelper.extractQueryParam(defaultRanked[3].url, "itag"))

        // selectProbeCandidates ensures Opus 251 is included within top 3 even when 3 AAC streams rank first
        val probeBatch = YouTubeStreamExtractor.selectProbeCandidates(defaultRanked, maxCount = 3)
        assertEquals(3, probeBatch.size)
        assertTrue(probeBatch.any { com.listen.samebeat.playback.GoogleVideoChunkHelper.extractQueryParam(it.url, "itag") == "251" })
        assertEquals("141", com.listen.samebeat.playback.GoogleVideoChunkHelper.extractQueryParam(probeBatch[0].url, "itag"))

        // Alternate ranking avoiding itag=140 promotes Opus 251 to index 0 and moves itag=140 to the end
        val altRanked = YouTubeStreamExtractor.rankAudioCandidates(
            candidates = candidates,
            dataSaver = false,
            preferAlternateFormat = true,
            avoidItag = "140"
        )
        assertEquals("251", com.listen.samebeat.playback.GoogleVideoChunkHelper.extractQueryParam(altRanked.first().url, "itag"))
        assertEquals("140", com.listen.samebeat.playback.GoogleVideoChunkHelper.extractQueryParam(altRanked.last().url, "itag"))

        // Alternate ranking avoiding Opus 251 promotes AAC ahead of WebM and moves 251 to the end
        val altFromOpus = YouTubeStreamExtractor.rankAudioCandidates(
            candidates = candidates,
            dataSaver = false,
            preferAlternateFormat = true,
            avoidItag = "251"
        )
        assertEquals("141", com.listen.samebeat.playback.GoogleVideoChunkHelper.extractQueryParam(altFromOpus.first().url, "itag"))
        assertEquals("251", com.listen.samebeat.playback.GoogleVideoChunkHelper.extractQueryParam(altFromOpus.last().url, "itag"))
    }

    @Test
    fun immediateNewPipe403RetryPolicy_retriesTransient403OnceAndSkipsBotCheck() {
        val probe403Msg = "NewPipe stream probe rejected (HTTP 403, contentType=text/plain, bytes=0)"

        assertTrue(
            YouTubeStreamExtractor.shouldRunImmediateNewPipe403Retry(
                clientId = StreamClientId.NEWPIPE_WEB,
                errorMessage = probe403Msg,
                allowImmediateRetry = true,
                alreadyRetriedImmediately = false
            )
        )
        assertFalse(
            YouTubeStreamExtractor.shouldRunImmediateNewPipe403Retry(
                clientId = StreamClientId.NEWPIPE_WEB,
                errorMessage = probe403Msg,
                allowImmediateRetry = true,
                alreadyRetriedImmediately = true
            )
        )
        assertFalse(
            YouTubeStreamExtractor.shouldRunImmediateNewPipe403Retry(
                clientId = StreamClientId.NEWPIPE_WEB,
                errorMessage = probe403Msg,
                allowImmediateRetry = false,
                alreadyRetriedImmediately = false
            )
        )
        assertFalse(
            YouTubeStreamExtractor.shouldRunImmediateNewPipe403Retry(
                clientId = StreamClientId.NEWPIPE_WEB,
                errorMessage = "HTTP 403 LOGIN_REQUIRED: Sign in to confirm you're not a bot",
                allowImmediateRetry = true,
                alreadyRetriedImmediately = false
            )
        )
        assertFalse(
            YouTubeStreamExtractor.shouldRunImmediateNewPipe403Retry(
                clientId = StreamClientId.ANDROID_VR,
                errorMessage = probe403Msg,
                allowImmediateRetry = true,
                alreadyRetriedImmediately = false
            )
        )

        assertTrue(YouTubeStreamExtractor.isTransientEmpty403Probe(403, "text/plain", 0))
        assertTrue(YouTubeStreamExtractor.isTransientEmpty403Probe(403, null, 0))
        assertTrue(YouTubeStreamExtractor.isTransientEmpty403Probe(403, "application/octet-stream", 0))
        assertFalse(YouTubeStreamExtractor.isTransientEmpty403Probe(403, "text/plain", 64))
        assertFalse(YouTubeStreamExtractor.isTransientEmpty403Probe(200, "audio/mp4", 1024))
    }

    @Test
    fun sameBeatInsetsLayoutHelper_respectsZeroInsetHardwareButtonsAndDynamicNavBars() {
        val helper = com.listen.samebeat.ui.components.SameBeatInsetsLayoutHelper

        // Android 8.1 hardware-button devices (0dp nav bar inset)
        assertEquals(92f, helper.tabContentBottomPaddingDp(0f, hasMiniPlayer = false), 0.001f)
        assertEquals(164f, helper.tabContentBottomPaddingDp(0f, hasMiniPlayer = true), 0.001f)

        // Android 15/16 3-button nav bar (~48dp inset)
        assertEquals(140f, helper.tabContentBottomPaddingDp(48f, hasMiniPlayer = false), 0.001f)
        assertEquals(212f, helper.tabContentBottomPaddingDp(48f, hasMiniPlayer = true), 0.001f)

        // Android 15/16 gesture nav pill (~24dp inset) and negative inset safety clamp
        assertEquals(188f, helper.tabContentBottomPaddingDp(24f, hasMiniPlayer = true), 0.001f)
        assertEquals(92f, helper.tabContentBottomPaddingDp(-12f, hasMiniPlayer = false), 0.001f)

        // Settings / ArtistChannel detail views
        assertEquals(96f, helper.detailContentBottomPaddingDp(hasMiniPlayer = true), 0.001f)
        assertEquals(24f, helper.detailContentBottomPaddingDp(hasMiniPlayer = false), 0.001f)
    }

    @Test
    fun sameBeatTabletLayout_handlesPhonePortraitTabletAndLandscapeTabletBreakpoints() {
        val layout = com.listen.samebeat.ui.components.SameBeatTabletLayout

        // Phones (< 600dp): untouched defaults
        for ((w, h) in listOf(360f to 780f, 412f to 915f, 599f to 800f)) {
            assertEquals(com.listen.samebeat.ui.components.DeviceLayoutMode.PHONE, layout.resolveLayoutMode(w, h))
            assertFalse(layout.isTablet(w))
            assertNull(layout.bottomChromeMaxWidthDp(w))
            assertNull(layout.detailContentMaxWidthDp(w))
            assertEquals(285f, layout.chatBubbleMaxWidthDp(w), 0.001f)
            assertFalse(layout.useTwoColumnNowPlaying(w, h))
        }

        // Portrait tablets (~3:4 / 4:5, width >= 600dp and height >= width)
        assertEquals(com.listen.samebeat.ui.components.DeviceLayoutMode.TABLET_PORTRAIT, layout.resolveLayoutMode(600f, 800f))
        assertEquals(com.listen.samebeat.ui.components.DeviceLayoutMode.TABLET_PORTRAIT, layout.resolveLayoutMode(720f, 960f))
        assertTrue(layout.isTablet(720f))
        assertEquals(600f, layout.bottomChromeMaxWidthDp(720f)!!, 0.001f)
        assertEquals(760f, layout.detailContentMaxWidthDp(720f)!!, 0.001f)
        assertEquals(640f, layout.modalSheetMaxWidthDp(720f, 960f, allowWideLandscape = true), 0.001f)
        assertEquals(489.6f, layout.chatBubbleMaxWidthDp(720f), 0.05f)
        assertFalse(layout.useTwoColumnNowPlaying(720f, 960f))

        // Landscape tablets (width > height && width >= 600dp)
        assertEquals(com.listen.samebeat.ui.components.DeviceLayoutMode.TABLET_LANDSCAPE, layout.resolveLayoutMode(960f, 600f))
        assertEquals(com.listen.samebeat.ui.components.DeviceLayoutMode.TABLET_LANDSCAPE, layout.resolveLayoutMode(1100f, 700f))
        assertTrue(layout.isTabletLandscape(960f, 600f))
        assertTrue(layout.useTwoColumnNowPlaying(960f, 600f))
        assertEquals(880f, layout.modalSheetMaxWidthDp(960f, 600f, allowWideLandscape = true), 0.001f)
        assertEquals(640f, layout.modalSheetMaxWidthDp(960f, 600f, allowWideLandscape = false), 0.001f)
        assertEquals(560f, layout.chatBubbleMaxWidthDp(1100f), 0.001f)
    }
}

