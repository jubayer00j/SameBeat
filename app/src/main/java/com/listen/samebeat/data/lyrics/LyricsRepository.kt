package com.listen.samebeat.data.lyrics

import android.util.Log
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.listen.samebeat.data.local.CachedLyricsEntity
import com.listen.samebeat.data.local.LyricsDao
import com.listen.samebeat.data.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request as NpRequest
import org.schabi.newpipe.extractor.downloader.Response as NpResponse
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.SubtitlesStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.math.abs

enum class LyricsSource(val label: String) {
    LRCLIB("LRCLIB"),
    NETEASE("NetEase"),
    YOUTUBE_MUSIC("YouTube Music"),
    YOUTUBE_CAPTIONS("YouTube Captions"),
    MANUAL("Custom");

    companion object {
        fun fromLabel(label: String): LyricsSource =
            entries.firstOrNull { it.label.equals(label, ignoreCase = true) } ?: MANUAL
    }
}

data class LyricLine(
    val timeMs: Long,
    val text: String
)

data class TrackLyrics(
    val videoId: String,
    val syncedLines: List<LyricLine>,
    val plainText: String,
    val source: LyricsSource
) {
    val isSynced: Boolean get() = syncedLines.isNotEmpty()
    val hasContent: Boolean get() = syncedLines.isNotEmpty() || plainText.isNotBlank()
}

sealed class LyricsUiState {
    data object Idle : LyricsUiState()
    data class Loading(val videoId: String) : LyricsUiState()
    data class Found(val lyrics: TrackLyrics) : LyricsUiState()
    data class NotFound(val videoId: String) : LyricsUiState()
}

data class CleanedTrackQuery(
    val title: String,
    val artist: String
)

/**
 * Pure Kotlin parser & sanitizer for LRC timestamps, YouTube XML/TTML/VTT captions,
 * and YouTube title noise stripping (supporting English, Banglish, Hindi, and Bengali script).
 */
object LyricsParser {

    private val BRACKET_NOISE_REGEX = Regex(
        """[\(\[\{]\s*(?:official\s*(?:music\s*)?(?:video|audio|lyric(?:s)?(?:\s*video)?|visualizer)?|lyric(?:s)?(?:\s*video)?|audio|full\s*(?:song|video|audio)|video\s*song|hd|4k|uhd|hq|mv|ost|reprise|slowed(?:\s*\+\s*reverb)?|sped\s*up|feat\.?[^)\]}]*|ft\.?[^)\]}]*|prod\.?[^)\]}]*|from\s*["'“”]?[^)\]}]*)\s*[\)\]\}]""",
        RegexOption.IGNORE_CASE
    )
    private val TRAILING_NOISE_REGEX = Regex(
        """\s*[-–—]\s*(?:official\s*(?:music\s*)?(?:video|audio|lyric(?:s)?(?:\s*video)?)|lyric(?:s)?(?:\s*video)?|full\s*(?:song|video)|hd|4k).*$""",
        RegexOption.IGNORE_CASE
    )
    private val FEAT_SUFFIX_REGEX = Regex("""\s+(?:feat\.?|ft\.?|featuring)\s+.*$""", RegexOption.IGNORE_CASE)
    private val LRC_TAG_REGEX = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val LRC_META_LINE_REGEX = Regex("""^\[(?:ar|ti|al|by|offset|re|ve|length):.*]$""", RegexOption.IGNORE_CASE)

    private val XML_TEXT_REGEX = Regex(
        """<text\b[^>]*\bstart="([\d.]+)"[^>]*>(.*?)</text>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val SRV3_P_REGEX = Regex(
        """<p\b[^>]*\bt="(\d+)"[^>]*>(.*?)</p>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val TTML_P_REGEX = Regex(
        """<p\b[^>]*\bbegin="([\d:.]+)"[^>]*>(.*?)</p>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val VTT_CUE_REGEX = Regex(
        """(?:(\d{1,2}):)?(\d{2}):(\d{2})[.,](\d{3})\s*-->\s*(?:\d{1,2}:)?\d{2}:\d{2}[.,]\d{3}[^\n]*\n(.*?)(?=\n\s*\n|\z)""",
        setOf(RegexOption.DOT_MATCHES_ALL)
    )
    private val HTML_TAG_REGEX = Regex("""<[^>]+>""")

    fun cleanTrackQuery(rawTitle: String, rawArtist: String): CleanedTrackQuery {
        var title = rawTitle.trim()
        // Drop everything after pipe separators commonly used in South Asian / indie YouTube uploads
        if (title.contains("|")) {
            title = title.substringBefore("|").trim()
        }
        title = BRACKET_NOISE_REGEX.replace(title, " ")
        title = TRAILING_NOISE_REGEX.replace(title, "")
        title = FEAT_SUFFIX_REGEX.replace(title, "")
        title = title.replace(Regex("""\s{2,}"""), " ").trim(' ', '-', '–', '—', '"', '\'')

        var artist = rawArtist.trim()
            .removeSuffix(" - Topic")
            .removeSuffix(" - topic")
            .removeSuffix("VEVO")
            .removeSuffix("Official")
            .trim()
        if (artist.equals("YouTube Music", ignoreCase = true) || artist.equals("Unknown Artist", ignoreCase = true)) {
            artist = ""
        }
        // If title contains "Artist - Song" and artist is missing, split cleanly
        if (artist.isBlank() && title.contains(" - ")) {
            val parts = title.split(" - ", limit = 2)
            if (parts.size == 2 && parts[0].length in 2..40 && parts[1].length >= 2) {
                artist = parts[0].trim()
                title = parts[1].trim()
            }
        }
        // Keep primary artist for cleaner LRCLIB/NetEase matching
        if (artist.contains(",")) {
            artist = artist.substringBefore(",").trim()
        }
        if (artist.contains("&")) {
            artist = artist.substringBefore("&").trim()
        }
        artist = FEAT_SUFFIX_REGEX.replace(artist, "").trim()

        return CleanedTrackQuery(
            title = title.ifBlank { rawTitle.trim() },
            artist = artist
        )
    }

    fun parseLrc(raw: String): List<LyricLine> {
        if (raw.isBlank()) return emptyList()
        val result = mutableListOf<LyricLine>()
        raw.lines().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty() || LRC_META_LINE_REGEX.matches(trimmed)) return@forEach
            val matches = LRC_TAG_REGEX.findAll(trimmed).toList()
            if (matches.isEmpty()) return@forEach
            val lyricText = LRC_TAG_REGEX.replace(trimmed, "").trim()
            if (lyricText.isEmpty()) return@forEach

            matches.forEach { m ->
                val mins = m.groupValues[1].toLongOrNull() ?: 0L
                val secs = m.groupValues[2].toLongOrNull() ?: 0L
                val fracRaw = m.groupValues[3]
                val fracMs = when (fracRaw.length) {
                    0 -> 0L
                    1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
                    2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
                    else -> fracRaw.take(3).toLongOrNull() ?: 0L
                }
                val timeMs = mins * 60_000L + secs * 1_000L + fracMs
                result.add(LyricLine(timeMs = timeMs, text = lyricText))
            }
        }
        return result.sortedBy { it.timeMs }
    }

    fun serializeToLrc(lines: List<LyricLine>): String {
        return lines.joinToString("\n") { line ->
            val safe = line.timeMs.coerceAtLeast(0L)
            val mins = safe / 60_000L
            val secs = (safe % 60_000L) / 1_000L
            val centis = (safe % 1_000L) / 10L
            "[%02d:%02d.%02d]%s".format(mins, secs, centis, line.text)
        }
    }

    fun parseTimedTextXmlOrVtt(raw: String): List<LyricLine> {
        if (raw.isBlank()) return emptyList()
        val trimmed = raw.trim()
        val parsed = mutableListOf<LyricLine>()

        when {
            trimmed.contains("<text ", ignoreCase = true) -> {
                XML_TEXT_REGEX.findAll(trimmed).forEach { m ->
                    val startSec = m.groupValues[1].toDoubleOrNull() ?: return@forEach
                    val clean = cleanCaptionText(m.groupValues[2])
                    if (clean.isNotBlank()) {
                        parsed.add(LyricLine((startSec * 1000.0).toLong(), clean))
                    }
                }
            }
            trimmed.contains("<p ", ignoreCase = true) && trimmed.contains(" t=\"", ignoreCase = true) -> {
                SRV3_P_REGEX.findAll(trimmed).forEach { m ->
                    val startMs = m.groupValues[1].toLongOrNull() ?: return@forEach
                    val clean = cleanCaptionText(m.groupValues[2])
                    if (clean.isNotBlank()) {
                        parsed.add(LyricLine(startMs, clean))
                    }
                }
            }
            trimmed.contains("<p ", ignoreCase = true) && trimmed.contains("begin=\"", ignoreCase = true) -> {
                TTML_P_REGEX.findAll(trimmed).forEach { m ->
                    val startMs = parseClockTimestampMs(m.groupValues[1]) ?: return@forEach
                    val clean = cleanCaptionText(m.groupValues[2])
                    if (clean.isNotBlank()) {
                        parsed.add(LyricLine(startMs, clean))
                    }
                }
            }
            trimmed.contains("-->") -> {
                VTT_CUE_REGEX.findAll(trimmed).forEach { m ->
                    val hrs = m.groupValues[1].toLongOrNull() ?: 0L
                    val mins = m.groupValues[2].toLongOrNull() ?: 0L
                    val secs = m.groupValues[3].toLongOrNull() ?: 0L
                    val ms = m.groupValues[4].toLongOrNull() ?: 0L
                    val startMs = hrs * 3_600_000L + mins * 60_000L + secs * 1_000L + ms
                    val clean = cleanCaptionText(m.groupValues[5])
                    if (clean.isNotBlank()) {
                        parsed.add(LyricLine(startMs, clean))
                    }
                }
            }
        }

        // Deduplicate consecutive identical lines often produced by YouTube rolling captions
        val deduped = mutableListOf<LyricLine>()
        for (line in parsed.sortedBy { it.timeMs }) {
            val prev = deduped.lastOrNull()
            if (prev != null && prev.text.equals(line.text, ignoreCase = true)) continue
            deduped.add(line)
        }
        return deduped
    }

    fun findActiveLineIndex(lines: List<LyricLine>, positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        val adjusted = positionMs + 150L
        var low = 0
        var high = lines.lastIndex
        var active = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (lines[mid].timeMs <= adjusted) {
                active = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return active
    }

    private fun parseClockTimestampMs(raw: String): Long? {
        val parts = raw.trim().split(":")
        return when (parts.size) {
            3 -> {
                val h = parts[0].toLongOrNull() ?: return null
                val m = parts[1].toLongOrNull() ?: return null
                val s = parts[2].toDoubleOrNull() ?: return null
                h * 3_600_000L + m * 60_000L + (s * 1000.0).toLong()
            }
            2 -> {
                val m = parts[0].toLongOrNull() ?: return null
                val s = parts[1].toDoubleOrNull() ?: return null
                m * 60_000L + (s * 1000.0).toLong()
            }
            else -> raw.removeSuffix("s").toDoubleOrNull()?.let { (it * 1000.0).toLong() }
        }
    }

    private fun cleanCaptionText(raw: String): String {
        val noTags = HTML_TAG_REGEX.replace(raw, " ")
        return noTags
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }
}

/**
 * 4-Tier Free Lyrics Engine (no API keys required) + Room DB per-videoId cache + Manual Paste:
 *   1) LRCLIB (`https://lrclib.net` /api/get -> /api/search)
 *   2) NetEase Cloud Music (Public Search -> Lyric API, strong Hindi/Punjabi/regional synced coverage)
 *   3) YouTube Music InnerTube (`/youtubei/v1/next` -> `/youtubei/v1/browse` WEB_REMIX)
 *   4) YouTube Closed Captions / Subtitles via `NewPipeExtractor` (catches Bengali & indie YouTube songs)
 */
class LyricsRepository(
    private val lyricsDao: LyricsDao
) {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun getLyrics(track: Track, knownDurationMs: Long = 0L): TrackLyrics? = withContext(Dispatchers.IO) {
        val videoId = track.id.trim()
        if (videoId.isBlank()) return@withContext null

        // 0. Instant Room DB cache hit
        val cached = runCatching { lyricsDao.getByVideoId(videoId) }.getOrNull()
        if (cached != null) {
            val parsed = cached.toTrackLyrics()
            if (parsed.hasContent) return@withContext parsed
        }

        val cleaned = LyricsParser.cleanTrackQuery(track.title, track.artist)
        val durationSec = ((knownDurationMs.takeIf { it > 0L } ?: track.durationMs) / 1000L).coerceAtLeast(0L)

        // Tier 1: LRCLIB
        val lrclib = runCatching { fetchFromLrcLib(videoId, cleaned, durationSec) }.getOrNull()
        if (lrclib != null && lrclib.hasContent) {
            cacheLyrics(lrclib)
            return@withContext lrclib
        }

        // Tier 2: NetEase Cloud Music (Public Search -> Lyric API)
        val netease = runCatching { fetchFromNetEase(videoId, cleaned, durationSec) }.getOrNull()
        if (netease != null && netease.hasContent) {
            cacheLyrics(netease)
            return@withContext netease
        }

        // Tier 3: YouTube Music InnerTube Lyrics (/next -> /browse)
        if (!videoId.startsWith("http")) {
            val ytm = runCatching { fetchFromYouTubeMusic(videoId) }.getOrNull()
            if (ytm != null && ytm.hasContent) {
                cacheLyrics(ytm)
                return@withContext ytm
            }

            // Tier 4: YouTube Closed Captions / Subtitles via NewPipeExtractor
            val captions = runCatching { fetchFromYouTubeCaptions(videoId) }.getOrNull()
            if (captions != null && captions.hasContent) {
                cacheLyrics(captions)
                return@withContext captions
            }
        }

        null
    }

    suspend fun saveManualLyrics(videoId: String, rawInput: String): TrackLyrics? = withContext(Dispatchers.IO) {
        val cleanId = videoId.trim()
        val trimmed = rawInput.trim()
        if (cleanId.isBlank() || trimmed.isBlank()) return@withContext null

        val synced = LyricsParser.parseLrc(trimmed)
        val lyrics = TrackLyrics(
            videoId = cleanId,
            syncedLines = synced,
            plainText = if (synced.isEmpty()) trimmed else synced.joinToString("\n") { it.text },
            source = LyricsSource.MANUAL
        )
        cacheLyrics(lyrics)
        lyrics
    }

    private suspend fun cacheLyrics(lyrics: TrackLyrics) {
        runCatching {
            lyricsDao.upsert(
                CachedLyricsEntity(
                    videoId = lyrics.videoId,
                    sourceLabel = lyrics.source.label,
                    syncedLrc = if (lyrics.isSynced) LyricsParser.serializeToLrc(lyrics.syncedLines) else "",
                    plainLyrics = lyrics.plainText,
                    cachedAtMs = System.currentTimeMillis()
                )
            )
        }
    }

    // --- Tier 1: LRCLIB ---
    private fun fetchFromLrcLib(
        videoId: String,
        query: CleanedTrackQuery,
        durationSec: Long
    ): TrackLyrics? {
        // 1a. Exact /api/get when artist is known
        if (query.artist.isNotBlank()) {
            val urlBuilder = "https://lrclib.net/api/get".toHttpUrl().newBuilder()
                .addQueryParameter("track_name", query.title)
                .addQueryParameter("artist_name", query.artist)
            if (durationSec > 0L) {
                urlBuilder.addQueryParameter("duration", durationSec.toString())
            }
            val req = Request.Builder()
                .url(urlBuilder.build())
                .header("User-Agent", LRCLIB_USER_AGENT)
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty()
                    val obj = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull()
                    val parsed = obj?.let { parseLrcLibObject(videoId, it) }
                    if (parsed != null && parsed.hasContent) return parsed
                }
            }
        }

        // 1b. Search fallback /api/search?q=<cleanTitle> <cleanArtist>
        val searchQueries = buildList {
            val combined = listOf(query.title, query.artist).filter { it.isNotBlank() }.joinToString(" ")
            if (combined.isNotBlank()) add(combined)
            if (query.artist.isNotBlank() && query.title.isNotBlank() && query.title != combined) {
                add(query.title)
            }
        }

        for (q in searchQueries) {
            val url = "https://lrclib.net/api/search".toHttpUrl().newBuilder()
                .addQueryParameter("q", q)
                .build()
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", LRCLIB_USER_AGENT)
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use
                val body = resp.body?.string().orEmpty()
                val arr = runCatching { JsonParser.parseString(body).asJsonArray }.getOrNull() ?: return@use
                val candidates = arr.mapNotNull { el ->
                    if (!el.isJsonObject) return@mapNotNull null
                    val obj = el.asJsonObject
                    val lyrics = parseLrcLibObject(videoId, obj) ?: return@mapNotNull null
                    if (!lyrics.hasContent) return@mapNotNull null
                    val dur = obj.get("duration")?.takeIf { !it.isJsonNull }?.asDouble?.toLong() ?: 0L
                    lyrics to dur
                }
                if (candidates.isEmpty()) return@use

                // Prioritize syncedLyrics, then closest duration
                val best = candidates.minWithOrNull(
                    compareBy<Pair<TrackLyrics, Long>> { if (it.first.isSynced) 0 else 1 }
                        .thenBy { if (durationSec > 0L && it.second > 0L) abs(it.second - durationSec) else 0L }
                )?.first
                if (best != null) return best
            }
        }
        return null
    }

    private fun parseLrcLibObject(videoId: String, obj: JsonObject): TrackLyrics? {
        val syncedRaw = obj.get("syncedLyrics")?.takeIf { !it.isJsonNull }?.asString.orEmpty().trim()
        val plainRaw = obj.get("plainLyrics")?.takeIf { !it.isJsonNull }?.asString.orEmpty().trim()
        val syncedLines = LyricsParser.parseLrc(syncedRaw)
        if (syncedLines.isEmpty() && plainRaw.isBlank()) return null
        return TrackLyrics(
            videoId = videoId,
            syncedLines = syncedLines,
            plainText = plainRaw.ifBlank { syncedLines.joinToString("\n") { it.text } },
            source = LyricsSource.LRCLIB
        )
    }

    // --- Tier 2: NetEase Cloud Music (Public Search -> Lyric API, No Key) ---
    private fun fetchFromNetEase(
        videoId: String,
        query: CleanedTrackQuery,
        durationSec: Long
    ): TrackLyrics? {
        val searchTerm = listOf(query.title, query.artist).filter { it.isNotBlank() }.joinToString(" ")
        if (searchTerm.isBlank()) return null

        val form = FormBody.Builder()
            .add("s", searchTerm)
            .add("type", "1")
            .add("limit", "6")
            .add("offset", "0")
            .build()

        val searchReq = Request.Builder()
            .url("https://music.163.com/api/search/get/web?csrf_token=")
            .post(form)
            .header("User-Agent", WEB_USER_AGENT)
            .header("Referer", "https://music.163.com/")
            .build()

        val songIds = httpClient.newCall(searchReq).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body?.string().orEmpty()
            val root = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull() ?: return null
            val songs = root.getAsJsonObject("result")?.getAsJsonArray("songs") ?: return null
            songs.mapNotNull { el ->
                val obj = el.asJsonObject
                val id = obj.get("id")?.asLong ?: return@mapNotNull null
                val durSec = (obj.get("duration")?.asLong ?: 0L) / 1000L
                id to durSec
            }.sortedBy { (_, durSec) ->
                if (durationSec > 0L && durSec > 0L) abs(durSec - durationSec) else 0L
            }.map { it.first }
        }

        for (songId in songIds.take(3)) {
            val lyricReq = Request.Builder()
                .url("https://music.163.com/api/song/lyric?id=$songId&lv=1&kv=1&tv=-1")
                .header("User-Agent", WEB_USER_AGENT)
                .header("Referer", "https://music.163.com/")
                .get()
                .build()

            httpClient.newCall(lyricReq).execute().use { resp ->
                if (!resp.isSuccessful) return@use
                val body = resp.body?.string().orEmpty()
                val root = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull() ?: return@use
                val rawLrc = root.getAsJsonObject("lrc")?.get("lyric")?.takeIf { !it.isJsonNull }?.asString.orEmpty().trim()
                if (rawLrc.isBlank()) return@use
                val synced = LyricsParser.parseLrc(rawLrc)
                if (synced.isNotEmpty()) {
                    return TrackLyrics(
                        videoId = videoId,
                        syncedLines = synced,
                        plainText = synced.joinToString("\n") { it.text },
                        source = LyricsSource.NETEASE
                    )
                }
            }
        }
        return null
    }

    // --- Tier 3: YouTube Music InnerTube Lyrics (/next -> /browse WEB_REMIX) ---
    private fun fetchFromYouTubeMusic(videoId: String): TrackLyrics? {
        val nextPayload = JsonObject().apply {
            add("context", buildWebRemixContext())
            addProperty("videoId", videoId)
            addProperty("isAudioOnly", true)
        }

        val nextReq = Request.Builder()
            .url("https://music.youtube.com/youtubei/v1/next?prettyPrint=false")
            .post(nextPayload.toString().toRequestBody(jsonMediaType))
            .header("Content-Type", "application/json")
            .header("Origin", "https://music.youtube.com")
            .header("Referer", "https://music.youtube.com/")
            .header("X-YouTube-Client-Name", "67")
            .header("X-YouTube-Client-Version", YTM_CLIENT_VERSION)
            .header("User-Agent", WEB_USER_AGENT)
            .build()

        val lyricsBrowseId = httpClient.newCall(nextReq).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body?.string().orEmpty()
            val root = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull() ?: return null
            findLyricsBrowseId(root)
        } ?: return null

        val browsePayload = JsonObject().apply {
            add("context", buildWebRemixContext())
            addProperty("browseId", lyricsBrowseId)
        }

        val browseReq = Request.Builder()
            .url("https://music.youtube.com/youtubei/v1/browse?prettyPrint=false")
            .post(browsePayload.toString().toRequestBody(jsonMediaType))
            .header("Content-Type", "application/json")
            .header("Origin", "https://music.youtube.com")
            .header("Referer", "https://music.youtube.com/")
            .header("X-YouTube-Client-Name", "67")
            .header("X-YouTube-Client-Version", YTM_CLIENT_VERSION)
            .header("User-Agent", WEB_USER_AGENT)
            .build()

        httpClient.newCall(browseReq).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body?.string().orEmpty()
            val root = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull() ?: return null
            val plain = extractYouTubeMusicLyricsText(root)?.trim().orEmpty()
            if (plain.isBlank()) return null
            return TrackLyrics(
                videoId = videoId,
                syncedLines = emptyList(),
                plainText = plain,
                source = LyricsSource.YOUTUBE_MUSIC
            )
        }
    }

    // --- Tier 4: YouTube Closed Captions / Subtitles via NewPipeExtractor ---
    private fun fetchFromYouTubeCaptions(videoId: String): TrackLyrics? {
        ensureNewPipeInitialized()
        val info = StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=$videoId")
        val subtitles = info.subtitles.filter { !it.content.isNullOrBlank() }
        if (subtitles.isEmpty()) return null

        val ranked = subtitles.sortedWith(
            compareBy<SubtitlesStream> { if (it.isAutoGenerated) 1 else 0 }
                .thenBy { subtitleLanguageRank(it.languageTag) }
        )

        for (sub in ranked.take(3)) {
            val req = Request.Builder()
                .url(sub.content)
                .header("User-Agent", WEB_USER_AGENT)
                .get()
                .build()
            val raw = runCatching {
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
                }
            }.getOrDefault("")

            val lines = LyricsParser.parseTimedTextXmlOrVtt(raw)
            if (lines.size >= 3) {
                return TrackLyrics(
                    videoId = videoId,
                    syncedLines = lines,
                    plainText = lines.joinToString("\n") { it.text },
                    source = LyricsSource.YOUTUBE_CAPTIONS
                )
            }
        }
        return null
    }

    private fun subtitleLanguageRank(tag: String?): Int {
        val code = tag?.lowercase()?.substringBefore("-").orEmpty()
        return when (code) {
            "en" -> 0
            "bn" -> 1
            "hi" -> 2
            else -> 3
        }
    }

    private fun ensureNewPipeInitialized() {
        runCatching {
            if (NewPipe.getDownloader() == null) {
                NewPipe.init(object : Downloader() {
                    @Throws(IOException::class, ReCaptchaException::class)
                    override fun execute(request: NpRequest): NpResponse {
                        val reqBuilder = Request.Builder()
                            .url(request.url())
                            .header("User-Agent", WEB_USER_AGENT)
                        request.headers().forEach { (k, vals) ->
                            if (!k.equals("User-Agent", ignoreCase = true)) {
                                vals.forEach { v -> reqBuilder.addHeader(k, v) }
                            }
                        }
                        when (request.httpMethod().uppercase()) {
                            "POST" -> reqBuilder.post((request.dataToSend() ?: ByteArray(0)).toRequestBody(null))
                            "HEAD" -> reqBuilder.head()
                            else -> reqBuilder.get()
                        }
                        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                            if (resp.code == 429) throw ReCaptchaException("Rate limited", request.url())
                            return NpResponse(
                                resp.code,
                                resp.message,
                                resp.headers.toMultimap(),
                                resp.body?.string().orEmpty(),
                                resp.request.url.toString()
                            )
                        }
                    }
                })
            }
        }
    }

    private fun buildWebRemixContext(): JsonObject = JsonObject().apply {
        add("client", JsonObject().apply {
            addProperty("clientName", "WEB_REMIX")
            addProperty("clientVersion", YTM_CLIENT_VERSION)
            addProperty("hl", "en")
            addProperty("gl", "US")
        })
    }

    private fun findLyricsBrowseId(el: JsonElement): String? {
        if (el.isJsonObject) {
            val obj = el.asJsonObject
            val browseId = obj.get("browseId")?.takeIf { it.isJsonPrimitive }?.asString
            if (!browseId.isNullOrBlank() && browseId.startsWith("MPLYt")) {
                return browseId
            }
            for ((_, value) in obj.entrySet()) {
                val found = findLyricsBrowseId(value)
                if (found != null) return found
            }
        } else if (el.isJsonArray) {
            for (item in el.asJsonArray) {
                val found = findLyricsBrowseId(item)
                if (found != null) return found
            }
        }
        return null
    }

    private fun extractYouTubeMusicLyricsText(el: JsonElement): String? {
        if (el.isJsonObject) {
            val obj = el.asJsonObject
            val shelf = obj.getAsJsonObject("musicDescriptionShelfRenderer")
            if (shelf != null) {
                val runs = shelf.getAsJsonObject("description")?.getAsJsonArray("runs")
                if (runs != null) {
                    val text = buildString {
                        runs.forEach { r ->
                            r.asJsonObject.get("text")?.asString?.let { append(it) }
                        }
                    }.trim()
                    if (text.isNotBlank()) return text
                }
            }
            for ((_, value) in obj.entrySet()) {
                val found = extractYouTubeMusicLyricsText(value)
                if (found != null) return found
            }
        } else if (el.isJsonArray) {
            for (item in el.asJsonArray) {
                val found = extractYouTubeMusicLyricsText(item)
                if (found != null) return found
            }
        }
        return null
    }

    private fun CachedLyricsEntity.toTrackLyrics(): TrackLyrics {
        val synced = LyricsParser.parseLrc(syncedLrc)
        return TrackLyrics(
            videoId = videoId,
            syncedLines = synced,
            plainText = plainLyrics,
            source = LyricsSource.fromLabel(sourceLabel)
        )
    }

    companion object {
        private const val TAG = "SameBeatLyrics"
        private const val LRCLIB_USER_AGENT = "SameBeat/1.0 (https://github.com/jubayer00j/SameBeat)"
        private const val YTM_CLIENT_VERSION = "1.20250310.01.00"
        private const val WEB_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36"
    }
}
