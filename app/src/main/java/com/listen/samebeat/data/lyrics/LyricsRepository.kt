package com.listen.samebeat.data.lyrics

import android.util.Log
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.listen.samebeat.data.local.CachedLyricsEntity
import com.listen.samebeat.data.local.LyricsDao
import com.listen.samebeat.data.model.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.coroutineContext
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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

enum class LyricsSource(val label: String) {
    LRCLIB("LRCLIB"),
    NETEASE("NetEase"),
    YOUTUBE_MUSIC("Built-in"),
    YOUTUBE_CAPTIONS("Captions"),
    MANUAL("Custom");

    companion object {
        fun fromLabel(label: String): LyricsSource =
            entries.firstOrNull { it.label.equals(label, ignoreCase = true) }
                ?: when (label.trim().lowercase()) {
                    "youtube music", "yt music", "built-in" -> YOUTUBE_MUSIC
                    "youtube captions" -> YOUTUBE_CAPTIONS
                    else -> MANUAL
                }
    }
}

enum class LyricsProvider(val label: String) {
    AUTO("Auto"),
    LRCLIB("LRCLIB"),
    NETEASE("NetEase"),
    YOUTUBE_MUSIC("Built-in"),
    YOUTUBE_CAPTIONS("Captions");

    companion object {
        fun fromName(raw: String?): LyricsProvider =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: AUTO
    }
}

data class LyricWord(
    val startMs: Long,
    val endMs: Long,
    val text: String
)

data class LyricLine(
    val timeMs: Long,
    val text: String,
    val endTimeMs: Long = 0L,
    val words: List<LyricWord> = emptyList()
)

data class TrackLyrics(
    val videoId: String,
    val syncedLines: List<LyricLine>,
    val plainText: String,
    val source: LyricsSource,
    val preferredProvider: LyricsProvider = LyricsProvider.AUTO,
    val syncOffsetMs: Long = 0L
) {
    val isSynced: Boolean get() = syncedLines.isNotEmpty()
    val hasWordTimings: Boolean get() = syncedLines.any { it.words.isNotEmpty() }
    val hasContent: Boolean get() = syncedLines.isNotEmpty() || plainText.isNotBlank()
}

data class LyricsFetchResult(
    val lyrics: TrackLyrics?,
    val isPreviewingOverManual: Boolean = false,
    val hasSavedManualLyrics: Boolean = false,
    val fallbackNotice: String? = null,
    val pendingLateWordUpgrade: (suspend () -> TrackLyrics?)? = null
)

sealed class LyricsUiState {
    data object Idle : LyricsUiState()
    data class Loading(
        val videoId: String,
        val provider: LyricsProvider = LyricsProvider.AUTO
    ) : LyricsUiState()
    data class Found(
        val lyrics: TrackLyrics,
        val isPreviewingOverManual: Boolean = false,
        val hasSavedManualLyrics: Boolean = false,
        val notice: String? = null
    ) : LyricsUiState()
    data class NotFound(
        val videoId: String,
        val provider: LyricsProvider = LyricsProvider.AUTO
    ) : LyricsUiState()
}

data class CleanedTrackQuery(
    val title: String,
    val artist: String
)

/**
 * Pure policy for applying the user's "Default lyrics provider" setting:
 * - [LyricsProvider.AUTO]: runs the two-phase Auto pipeline (Phase 1 concurrent word-timing hunt
 *   across NetEase YRC, LRCLIB Enhanced LRC, and YouTube Captions SRV3 when karaoke sweep is ON,
 *   followed by Phase 2 default fallback waterfall if no real word timings are found).
 * - Specific default provider (LRCLIB, NetEase, YT Music, Captions): tries that provider FIRST
 *   as configured by the user; if it returns nothing, falls back to the Auto pipeline (including
 *   Phase 1 word-timing hunt when karaoke sweep is ON).
 * - Explicit per-track overrides (user tapped a provider chip) bypass this policy and query
 *   only the requested provider directly.
 */
object LyricsDefaultProviderPolicy {
    inline fun resolveWithDefaultProvider(
        defaultProvider: LyricsProvider,
        fetchProvider: (LyricsProvider) -> TrackLyrics?,
        resolveAutoFallback: () -> TrackLyrics?
    ): TrackLyrics? {
        if (defaultProvider == LyricsProvider.AUTO) {
            return resolveAutoFallback()
        }
        val primary = fetchProvider(defaultProvider)
        if (primary != null && primary.hasContent) {
            return primary
        }
        return resolveAutoFallback()
    }

    /**
     * Determines what [LyricsProvider] should be persisted in Room for a track.
     * ONLY explicit per-track user selections ([requestedProvider] != null) overwrite
     * the stored preference. Fetches driven by the global Default setting keep [existingSavedProvider]
     * (i.e. [LyricsProvider.AUTO] for tracks without an explicit override) so changing Default
     * later affects future fetches/refreshes.
     */
    fun computePersistedPreferredProvider(
        requestedProvider: LyricsProvider?,
        existingSavedProvider: LyricsProvider
    ): LyricsProvider = requestedProvider ?: existingSavedProvider
}

/**
 * Shared effective 3-line lyrics window mirrored between LyricsSheet and ThreeLineLyricsStripCard.
 */
data class EffectiveThreeLineLyrics(
    val activeIndex: Int,
    val previousLine: String,
    val currentLine: String,
    val nextLine: String,
    val isSynced: Boolean,
    val isRomanized: Boolean,
    val syncOffsetMs: Long,
    val activeLine: LyricLine? = null,
    val nextLineStartMs: Long? = null
)

/**
 * Pure helper (unit-tested independently) that computes the active 3-line lyrics window
 * consistently applying saved per-track syncOffsetMs and Romanization ("Aa") toggle.
 */
object LyricsStripResolver {
    fun resolveThreeLineWindow(
        lyrics: TrackLyrics,
        positionMs: Long,
        isRomanized: Boolean,
        romanizeLine: (String) -> String = LyricsRomanizer::romanizeText
    ): EffectiveThreeLineLyrics {
        if (lyrics.isSynced) {
            val adjustedPos = (positionMs + lyrics.syncOffsetMs).coerceAtLeast(0L)
            val activeIdx = LyricsParser.findActiveLineIndex(lyrics.syncedLines, adjustedPos)
            val safeIdx = if (activeIdx >= 0) activeIdx else 0
            val rawPrev = lyrics.syncedLines.getOrNull(safeIdx - 1)?.text.orEmpty()
            val currObj = lyrics.syncedLines.getOrNull(safeIdx)
            val rawCurr = currObj?.text.orEmpty()
            val nextObj = lyrics.syncedLines.getOrNull(safeIdx + 1)
            val rawNext = nextObj?.text.orEmpty()
            val effectiveCurrText = if (isRomanized && rawCurr.isNotBlank()) romanizeLine(rawCurr) else rawCurr
            val effectiveActiveLine = currObj?.let { line ->
                if (isRomanized) {
                    line.copy(
                        text = effectiveCurrText,
                        words = line.words.map { w -> w.copy(text = romanizeLine(w.text)) }
                    )
                } else {
                    line
                }
            }
            return EffectiveThreeLineLyrics(
                activeIndex = safeIdx,
                previousLine = if (isRomanized && rawPrev.isNotBlank()) romanizeLine(rawPrev) else rawPrev,
                currentLine = effectiveCurrText,
                nextLine = if (isRomanized && rawNext.isNotBlank()) romanizeLine(rawNext) else rawNext,
                isSynced = true,
                isRomanized = isRomanized,
                syncOffsetMs = lyrics.syncOffsetMs,
                activeLine = effectiveActiveLine,
                nextLineStartMs = nextObj?.timeMs
            )
        } else {
            val nonEmpty = lyrics.plainText.lines().map { it.trim() }.filter { it.isNotEmpty() }.take(3)
            val mapped = if (isRomanized) nonEmpty.map { romanizeLine(it) } else nonEmpty
            return EffectiveThreeLineLyrics(
                activeIndex = 0,
                previousLine = mapped.getOrNull(0).orEmpty(),
                currentLine = mapped.getOrNull(1).orEmpty(),
                nextLine = mapped.getOrNull(2).orEmpty(),
                isSynced = false,
                isRomanized = isRomanized,
                syncOffsetMs = lyrics.syncOffsetMs
            )
        }
    }
}

/**
 * Pure karaoke word-timing resolver (unit-tested independently):
 * - Uses real word-level timestamps when present (Enhanced LRC `<mm:ss.xx>`, NetEase YRC, YouTube SRV3).
 * - Falls back to a lightweight character-length-weighted per-word sweep across the line's duration
 *   when only line-level timestamps exist (standard LRC / YT Music `timedLyricsData`).
 */
object KaraokeTimingEngine {
    private const val DEFAULT_LINE_DURATION_MS = 3_500L
    private const val MIN_LINE_DURATION_MS = 700L
    private const val MAX_FALLBACK_LINE_DURATION_MS = 9_500L
    private val WORD_TOKEN_REGEX = Regex("""\S+\s*""")

    /**
     * Returns true ONLY when the line carries real word-level timestamps
     * (e.g. NetEase YRC, Enhanced LRC `<mm:ss.xx>`, or YouTube SRV3 word offsets).
     * Line-only lyrics (standard YT Music `timedLyricsData` / plain LRC) return false
     * so the UI renders a clean whole-line highlight instead of faking a constant-speed sweep.
     */
    fun hasTrueWordTimings(
        line: LyricLine,
        displayText: String = line.text
    ): Boolean {
        return displayText.isNotBlank() && line.words.isNotEmpty() && displayText == line.text
    }

    /**
     * Resolves normalized word timings ONLY when real word-level timestamps exist.
     * Returns an empty list for line-only lyrics (signaling clean whole-line highlight mode).
     */
    fun resolveTrueWordTimings(
        line: LyricLine,
        nextLineStartMs: Long?,
        displayText: String = line.text
    ): List<LyricWord> {
        if (!hasTrueWordTimings(line, displayText)) return emptyList()
        val lineStart = line.timeMs.coerceAtLeast(0L)
        val rawEnd = when {
            line.endTimeMs > lineStart -> line.endTimeMs
            nextLineStartMs != null && nextLineStartMs > lineStart -> nextLineStartMs
            else -> lineStart + DEFAULT_LINE_DURATION_MS
        }
        return line.words.mapIndexed { idx, word ->
            val start = word.startMs.coerceAtLeast(lineStart)
            val nextWordStart = line.words.getOrNull(idx + 1)?.startMs
            val end = when {
                word.endMs > start -> word.endMs
                nextWordStart != null && nextWordStart > start -> nextWordStart
                rawEnd > start -> rawEnd
                else -> start + 350L
            }
            word.copy(startMs = start, endMs = end)
        }
    }

    fun resolveWordTimings(
        line: LyricLine,
        nextLineStartMs: Long?,
        displayText: String = line.text
    ): List<LyricWord> {
        val cleanDisplay = displayText.ifBlank { return emptyList() }
        val trueWords = resolveTrueWordTimings(line, nextLineStartMs, cleanDisplay)
        if (trueWords.isNotEmpty()) return trueWords

        val lineStart = line.timeMs.coerceAtLeast(0L)
        val rawEnd = when {
            line.endTimeMs > lineStart -> line.endTimeMs
            nextLineStartMs != null && nextLineStartMs > lineStart -> nextLineStartMs
            else -> lineStart + DEFAULT_LINE_DURATION_MS
        }

        // Weighted fallback across line duration (weighted by trimmed word character length)
        val durationMs = (rawEnd - lineStart).coerceIn(MIN_LINE_DURATION_MS, MAX_FALLBACK_LINE_DURATION_MS)
        val tokens = WORD_TOKEN_REGEX.findAll(cleanDisplay).map { it.value }.toList()
        if (tokens.isEmpty()) return emptyList()

        val weights = tokens.map { token -> token.trim().length.coerceAtLeast(1) }
        val totalWeight = weights.sum().coerceAtLeast(1)

        val result = ArrayList<LyricWord>(tokens.size)
        var accumulatedWeight = 0
        for (i in tokens.indices) {
            val wStart = lineStart + (durationMs * accumulatedWeight) / totalWeight
            accumulatedWeight += weights[i]
            val wEnd = if (i == tokens.lastIndex) {
                lineStart + durationMs
            } else {
                lineStart + (durationMs * accumulatedWeight) / totalWeight
            }
            result.add(
                LyricWord(
                    startMs = wStart,
                    endMs = wEnd.coerceAtLeast(wStart + 1L),
                    text = tokens[i]
                )
            )
        }
        return result
    }

    fun computeWordProgress(word: LyricWord, adjustedPositionMs: Long): Float {
        if (adjustedPositionMs <= word.startMs) return 0f
        if (adjustedPositionMs >= word.endMs) return 1f
        val span = (word.endMs - word.startMs).coerceAtLeast(1L)
        return ((adjustedPositionMs - word.startMs).toFloat() / span.toFloat()).coerceIn(0f, 1f)
    }

    /**
     * Lightweight audio-clock anchor recorded on each playback position update, seek,
     * pause/resume, buffering change, or track switch. Used by the active karaoke line
     * inside `withFrameNanos` / draw phase so the sweep glides with the real audio clock
     * without waiting for coarse polling ticks or triggering parent recomposition.
     */
    data class KaraokeClockAnchor(
        val anchorPositionMs: Long,
        val anchorRealtimeMs: Long,
        val isPlaying: Boolean,
        val isBuffering: Boolean
    )

    fun computeLivePositionMs(
        anchor: KaraokeClockAnchor,
        nowRealtimeMs: Long,
        syncOffsetMs: Long = 0L
    ): Long {
        val elapsed = if (anchor.isPlaying && !anchor.isBuffering) {
            (nowRealtimeMs - anchor.anchorRealtimeMs).coerceAtLeast(0L)
        } else {
            0L
        }
        return (anchor.anchorPositionMs + elapsed + syncOffsetMs).coerceAtLeast(0L)
    }

    /**
     * Maps the resolved word timings (real YRC / Enhanced LRC / SRV3 or character-weighted
     * fallback) onto an overall `[0f..1f]` character-space sweep progress for GPU `clipRect`
     * rendering without rebuilding `AnnotatedString` per frame.
     */
    fun computeLineSweepProgress(
        words: List<LyricWord>,
        adjustedPositionMs: Long,
        totalCharCount: Int
    ): Float {
        if (words.isEmpty() || totalCharCount <= 0) return 0f
        if (adjustedPositionMs <= words.first().startMs) return 0f
        if (adjustedPositionMs >= words.last().endMs) return 1f

        val wordCharsTotal = words.sumOf { it.text.length }.coerceAtLeast(1)
        var charsBefore = 0
        for (word in words) {
            val len = word.text.length
            when {
                adjustedPositionMs >= word.endMs -> {
                    charsBefore += len
                }
                adjustedPositionMs <= word.startMs -> {
                    return (charsBefore.toFloat() / wordCharsTotal.toFloat()).coerceIn(0f, 1f)
                }
                else -> {
                    val wordFrac = computeWordProgress(word, adjustedPositionMs)
                    val posChars = charsBefore.toFloat() + len.toFloat() * wordFrac
                    return (posChars / wordCharsTotal.toFloat()).coerceIn(0f, 1f)
                }
            }
        }
        return 1f
    }

    /**
     * Converts overall line sweep progress `[0f..1f]` into the `[0f..1f]` horizontal clip
     * fraction for a single visual wrapped line spanning `[lineStartChar, lineEndChar)`.
     */
    fun computeWrappedLineSweepFraction(
        overallProgress: Float,
        totalCharCount: Int,
        lineStartChar: Int,
        lineEndChar: Int
    ): Float {
        if (totalCharCount <= 0) return 0f
        val clampedOverall = overallProgress.coerceIn(0f, 1f)
        val safeStart = lineStartChar.coerceIn(0, totalCharCount)
        val safeEnd = lineEndChar.coerceIn(safeStart, totalCharCount)
        val lineLen = safeEnd - safeStart
        if (lineLen <= 0) return if (clampedOverall >= 1f) 1f else 0f
        val currentCharPos = clampedOverall * totalCharCount.toFloat()
        return ((currentCharPos - safeStart.toFloat()) / lineLen.toFloat()).coerceIn(0f, 1f)
    }
}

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

    private val ENHANCED_LRC_WORD_REGEX = Regex("""<(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?>""")
    private val YRC_LINE_REGEX = Regex("""^\[(\d+),(\d+)](.+)$""")
    private val YRC_WORD_REGEX = Regex("""\((\d+),(\d+),\d+\)([^(]*)""")
    private val SRV3_P_FULL_REGEX = Regex(
        """<p\b([^>]*)>(.*?)</p>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val SRV3_ATTR_T_REGEX = Regex("""\bt="(\d+)"""")
    private val SRV3_ATTR_D_REGEX = Regex("""\bd="(\d+)"""")
    private val SRV3_S_SPAN_REGEX = Regex(
        """<s\b([^>]*)>(.*?)</s>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )

    private fun parseLrcTagToMs(minsRaw: String, secsRaw: String, fracRaw: String): Long {
        val mins = minsRaw.toLongOrNull() ?: 0L
        val secs = secsRaw.toLongOrNull() ?: 0L
        val fracMs = when (fracRaw.length) {
            0 -> 0L
            1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
            2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
            else -> fracRaw.take(3).toLongOrNull() ?: 0L
        }
        return mins * 60_000L + secs * 1_000L + fracMs
    }

    private fun formatTimestampParts(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val mins = safe / 60_000L
        val secs = (safe % 60_000L) / 1_000L
        val centis = (safe % 1_000L) / 10L
        return "%02d:%02d.%02d".format(mins, secs, centis)
    }

    fun parseLrc(raw: String): List<LyricLine> {
        if (raw.isBlank()) return emptyList()
        val result = mutableListOf<LyricLine>()
        raw.lines().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty() || LRC_META_LINE_REGEX.matches(trimmed)) return@forEach
            val matches = LRC_TAG_REGEX.findAll(trimmed).toList()
            if (matches.isEmpty()) return@forEach
            val bodyWithInline = LRC_TAG_REGEX.replace(trimmed, "").trim()
            if (bodyWithInline.isEmpty()) return@forEach

            val inlineWordTags = ENHANCED_LRC_WORD_REGEX.findAll(bodyWithInline).toList()
            val parsedWords = if (inlineWordTags.isNotEmpty()) {
                val words = mutableListOf<LyricWord>()
                for (i in inlineWordTags.indices) {
                    val tag = inlineWordTags[i]
                    val startMs = parseLrcTagToMs(tag.groupValues[1], tag.groupValues[2], tag.groupValues[3])
                    val textStart = tag.range.last + 1
                    val textEnd = inlineWordTags.getOrNull(i + 1)?.range?.first ?: bodyWithInline.length
                    val token = bodyWithInline.substring(textStart, textEnd)
                    if (token.isNotBlank()) {
                        val nextStart = inlineWordTags.getOrNull(i + 1)?.let { nt ->
                            parseLrcTagToMs(nt.groupValues[1], nt.groupValues[2], nt.groupValues[3])
                        } ?: 0L
                        words.add(LyricWord(startMs = startMs, endMs = nextStart, text = token))
                    }
                }
                words
            } else {
                emptyList()
            }

            val cleanText = if (inlineWordTags.isNotEmpty()) {
                ENHANCED_LRC_WORD_REGEX.replace(bodyWithInline, "").replace(Regex("""\s{2,}"""), " ").trim()
            } else {
                bodyWithInline
            }
            if (cleanText.isEmpty()) return@forEach

            matches.forEach { m ->
                val timeMs = parseLrcTagToMs(m.groupValues[1], m.groupValues[2], m.groupValues[3])
                result.add(
                    LyricLine(
                        timeMs = timeMs,
                        text = cleanText,
                        words = if (matches.size == 1) parsedWords else emptyList()
                    )
                )
            }
        }
        return result.sortedBy { it.timeMs }
    }

    /**
     * Parses NetEase YRC word-level lyrics (`[lineStart,lineDur](wordStart,wordDur,0)word...`).
     */
    fun parseNetEaseYrc(raw: String): List<LyricLine> {
        if (raw.isBlank()) return emptyList()
        val lines = mutableListOf<LyricLine>()
        raw.lines().forEach { rawLine ->
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("{")) return@forEach
            val lineMatch = YRC_LINE_REGEX.matchEntire(trimmed) ?: return@forEach
            val lineStart = lineMatch.groupValues[1].toLongOrNull() ?: return@forEach
            val lineDur = lineMatch.groupValues[2].toLongOrNull() ?: 0L
            val content = lineMatch.groupValues[3]
            val words = mutableListOf<LyricWord>()
            val textBuilder = StringBuilder()
            YRC_WORD_REGEX.findAll(content).forEach { wm ->
                val wStart = wm.groupValues[1].toLongOrNull() ?: lineStart
                val wDur = wm.groupValues[2].toLongOrNull() ?: 0L
                val wText = wm.groupValues[3]
                if (wText.isNotEmpty()) {
                    words.add(
                        LyricWord(
                            startMs = wStart,
                            endMs = if (wDur > 0L) wStart + wDur else 0L,
                            text = wText
                        )
                    )
                    textBuilder.append(wText)
                }
            }
            val cleanText = textBuilder.toString().trim()
            if (cleanText.isNotEmpty()) {
                lines.add(
                    LyricLine(
                        timeMs = lineStart,
                        text = cleanText,
                        endTimeMs = if (lineDur > 0L) lineStart + lineDur else 0L,
                        words = words
                    )
                )
            }
        }
        return lines.sortedBy { it.timeMs }
    }

    data class NetEaseSearchCandidate(
        val id: Long,
        val title: String,
        val artist: String,
        val durationSec: Long
    )

    fun parseNetEaseSearchResponse(body: String): List<NetEaseSearchCandidate> {
        if (body.isBlank()) return emptyList()
        val root = runCatching { JsonParser.parseString(body) }
            .getOrNull()
            ?.takeIf { it.isJsonObject }
            ?.asJsonObject
            ?: return emptyList()
        val resultObj = root.get("result")?.takeIf { it.isJsonObject }?.asJsonObject ?: return emptyList()
        val songs = resultObj.get("songs")?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
        return songs.mapNotNull { el ->
            val obj = el?.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            val id = obj.get("id")?.takeIf { it.isJsonPrimitive }?.let { runCatching { it.asLong }.getOrNull() }
                ?: return@mapNotNull null
            val durationMs = (obj.get("dt") ?: obj.get("duration"))
                ?.takeIf { it.isJsonPrimitive }
                ?.let { runCatching { it.asLong }.getOrNull() }
                ?: 0L
            val durSec = durationMs / 1000L
            val candTitle = obj.get("name")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
            val artistsArr = (obj.get("ar") ?: obj.get("artists"))
                ?.takeIf { it.isJsonArray }
                ?.asJsonArray
            val candArtist = artistsArr
                ?.mapNotNull { a ->
                    a?.takeIf { it.isJsonObject }
                        ?.asJsonObject
                        ?.get("name")
                        ?.takeIf { it.isJsonPrimitive }
                        ?.asString
                }
                ?.joinToString(" ")
                .orEmpty()
            NetEaseSearchCandidate(
                id = id,
                title = candTitle,
                artist = candArtist,
                durationSec = durSec
            )
        }
    }

    fun parseNetEaseLyricResponse(
        videoId: String,
        body: String,
        strictMode: Boolean = false
    ): TrackLyrics? {
        if (body.isBlank()) return null
        val root = runCatching { JsonParser.parseString(body) }
            .getOrNull()
            ?.takeIf { it.isJsonObject }
            ?.asJsonObject
            ?: return null
        val rawYrc = root.get("yrc")
            ?.takeIf { it.isJsonObject }
            ?.asJsonObject
            ?.get("lyric")
            ?.takeIf { it.isJsonPrimitive }
            ?.asString
            .orEmpty()
            .trim()
        val rawLrc = root.get("lrc")
            ?.takeIf { it.isJsonObject }
            ?.asJsonObject
            ?.get("lyric")
            ?.takeIf { it.isJsonPrimitive }
            ?.asString
            .orEmpty()
            .trim()
        if (rawYrc.isBlank() && rawLrc.isBlank()) return null
        val synced = parseNetEaseYrc(rawYrc).ifEmpty { parseLrc(rawLrc) }
        if (strictMode && synced.isEmpty()) return null
        return if (synced.isNotEmpty()) {
            TrackLyrics(
                videoId = videoId,
                syncedLines = synced,
                plainText = synced.joinToString("\n") { it.text },
                source = LyricsSource.NETEASE
            )
        } else {
            TrackLyrics(
                videoId = videoId,
                syncedLines = emptyList(),
                plainText = rawLrc,
                source = LyricsSource.NETEASE
            )
        }
    }

    fun serializeToLrc(lines: List<LyricLine>): String {
        return lines.joinToString("\n") { line ->
            val prefix = "[${formatTimestampParts(line.timeMs)}]"
            if (line.words.isNotEmpty()) {
                val wordPart = line.words.joinToString("") { w ->
                    "<${formatTimestampParts(w.startMs)}>${w.text}"
                }
                "$prefix$wordPart"
            } else {
                "$prefix${line.text}"
            }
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
                SRV3_P_FULL_REGEX.findAll(trimmed).forEach { m ->
                    val attrs = m.groupValues[1]
                    val inner = m.groupValues[2]
                    val startMs = SRV3_ATTR_T_REGEX.find(attrs)?.groupValues?.get(1)?.toLongOrNull()
                        ?: return@forEach
                    val durMs = SRV3_ATTR_D_REGEX.find(attrs)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                    val endMs = if (durMs > 0L) startMs + durMs else 0L

                    val spanMatches = SRV3_S_SPAN_REGEX.findAll(inner).toList()
                    val words = if (spanMatches.isNotEmpty()) {
                        val list = mutableListOf<LyricWord>()
                        for (i in spanMatches.indices) {
                            val sm = spanMatches[i]
                            val offsetMs = SRV3_ATTR_T_REGEX.find(sm.groupValues[1])?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                            val token = cleanCaptionText(sm.groupValues[2])
                            if (token.isNotBlank()) {
                                val wStart = startMs + offsetMs
                                val nextOffset = spanMatches.getOrNull(i + 1)?.let { ns ->
                                    SRV3_ATTR_T_REGEX.find(ns.groupValues[1])?.groupValues?.get(1)?.toLongOrNull()
                                }
                                val wEnd = when {
                                    nextOffset != null -> startMs + nextOffset
                                    endMs > wStart -> endMs
                                    else -> 0L
                                }
                                val spaced = if (i < spanMatches.lastIndex) "$token " else token
                                list.add(LyricWord(startMs = wStart, endMs = wEnd, text = spaced))
                            }
                        }
                        list
                    } else {
                        emptyList()
                    }

                    val clean = cleanCaptionText(inner)
                    if (clean.isNotBlank()) {
                        parsed.add(LyricLine(timeMs = startMs, text = clean, endTimeMs = endMs, words = words))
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

    /**
     * Parses YouTube Music `ANDROID_MUSIC` `/browse` `timedLyricsData` JSON arrays
     * (`lyricLine` + `cueRange.startTimeMilliseconds` / `endTimeMilliseconds`) into synced [LyricLine]s.
     */
    fun parseTimedLyricsData(root: JsonElement): List<LyricLine> {
        val lines = mutableListOf<LyricLine>()
        fun walk(el: JsonElement) {
            if (el.isJsonObject) {
                val obj = el.asJsonObject
                val timedArr = obj.get("timedLyricsData")?.takeIf { it.isJsonArray }?.asJsonArray
                if (timedArr != null) {
                    for (entry in timedArr) {
                        if (!entry.isJsonObject) continue
                        val item = entry.asJsonObject
                        val text = item.get("lyricLine")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
                        if (text.isBlank()) continue
                        val cueRange = item.get("cueRange")?.takeIf { it.isJsonObject }?.asJsonObject
                        val startMs = cueRange?.get("startTimeMilliseconds")?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive?.let { p ->
                            if (p.isNumber) p.asLong else p.asString.toLongOrNull()
                        } ?: continue
                        val endMs = cueRange.get("endTimeMilliseconds")?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive?.let { p ->
                            if (p.isNumber) p.asLong else p.asString.toLongOrNull()
                        } ?: 0L
                        lines.add(
                            LyricLine(
                                timeMs = startMs.coerceAtLeast(0L),
                                text = text,
                                endTimeMs = endMs.coerceAtLeast(0L)
                            )
                        )
                    }
                }
                for ((_, value) in obj.entrySet()) {
                    walk(value)
                }
            } else if (el.isJsonArray) {
                for (item in el.asJsonArray) {
                    walk(item)
                }
            }
        }
        walk(root)
        return lines
            .sortedBy { it.timeMs }
            .distinctBy { it.timeMs to it.text }
    }
}

/**
 * Pure strict matching guard for Auto-mode LRCLIB / NetEase fallback so wrong songs
 * or poorly-synced duration mismatches are rejected in favor of accurate YouTube Music lyrics.
 */
object LyricsStrictMatcher {
    const val STRICT_DURATION_TOLERANCE_SEC = 2L
    private val NON_WORD_REGEX = Regex("""[^\p{L}\p{N}\s]+""")
    private val MULTI_SPACE_REGEX = Regex("""\s+""")

    fun normalizeForMatch(raw: String): String {
        val cleaned = LyricsParser.cleanTrackQuery(raw, "").title
        return MULTI_SPACE_REGEX.replace(
            NON_WORD_REGEX.replace(cleaned.lowercase(), " "),
            " "
        ).trim()
    }

    fun isStrictMatch(
        queryTitle: String,
        queryArtist: String,
        candidateTitle: String,
        candidateArtist: String,
        queryDurationSec: Long,
        candidateDurationSec: Long
    ): Boolean {
        // 1) Duration MUST match within ±2s when query duration is known
        if (queryDurationSec > 0L) {
            if (candidateDurationSec <= 0L) return false
            if (abs(candidateDurationSec - queryDurationSec) > STRICT_DURATION_TOLERANCE_SEC) {
                return false
            }
        }

        // 2) Normalized title match
        val qTitle = normalizeForMatch(queryTitle)
        val cTitle = normalizeForMatch(candidateTitle)
        if (qTitle.isBlank() || cTitle.isBlank()) return false
        val titleMatches = if (qTitle == cTitle) {
            true
        } else if (qTitle.length >= 4 && cTitle.length >= 4 && (cTitle.contains(qTitle) || qTitle.contains(cTitle))) {
            true
        } else {
            val qTokens = qTitle.split(" ").filter { it.length >= 2 }.toSet()
            val cTokens = cTitle.split(" ").filter { it.length >= 2 }.toSet()
            if (qTokens.isEmpty() || cTokens.isEmpty()) false
            else {
                val overlap = qTokens.intersect(cTokens).size
                overlap.toDouble() / qTokens.size.toDouble() >= 0.8
            }
        }
        if (!titleMatches) return false

        // 3) Normalized artist match (when queryArtist is known)
        val qArtist = normalizeForMatch(queryArtist)
        if (qArtist.isBlank()) return true
        val cArtist = normalizeForMatch(candidateArtist)
        if (cArtist.isBlank()) return false
        if (qArtist == cArtist || cArtist.contains(qArtist) || qArtist.contains(cArtist)) {
            return true
        }
        val qArtistTokens = qArtist.split(" ").filter { it.length >= 2 }.toSet()
        val cArtistTokens = cArtist.split(" ").filter { it.length >= 2 }.toSet()
        return qArtistTokens.intersect(cArtistTokens).isNotEmpty()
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
    private val lyricsDao: LyricsDao,
    private val providerFetcher: ((LyricsProvider, String, CleanedTrackQuery, Long) -> TrackLyrics?)? = null,
    private val suspendProviderFetcher: (suspend (LyricsProvider, String, CleanedTrackQuery, Long, Boolean) -> TrackLyrics?)? = null,
    private val phase1WordHuntTimeoutMs: Long = PHASE1_WORD_HUNT_TIMEOUT_MS,
    private val lateUpgradeMaxWaitMs: Long = LATE_UPGRADE_MAX_WAIT_MS
) {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private data class AutoResolveOutcome(
        val lyrics: TrackLyrics?,
        val pendingLateWordUpgrade: (suspend () -> TrackLyrics?)? = null
    )

    suspend fun getLyrics(
        track: Track,
        knownDurationMs: Long = 0L,
        requestedProvider: LyricsProvider? = null,
        forceRefresh: Boolean = false,
        allowOverwriteManual: Boolean = false,
        defaultProvider: LyricsProvider = LyricsProvider.AUTO,
        karaokeSweepEnabled: Boolean = true
    ): TrackLyrics? = getLyricsResult(
        track = track,
        knownDurationMs = knownDurationMs,
        requestedProvider = requestedProvider,
        forceRefresh = forceRefresh,
        allowOverwriteManual = allowOverwriteManual,
        defaultProvider = defaultProvider,
        karaokeSweepEnabled = karaokeSweepEnabled
    ).lyrics

    suspend fun getLyricsResult(
        track: Track,
        knownDurationMs: Long = 0L,
        requestedProvider: LyricsProvider? = null,
        forceRefresh: Boolean = false,
        allowOverwriteManual: Boolean = false,
        defaultProvider: LyricsProvider = LyricsProvider.AUTO,
        karaokeSweepEnabled: Boolean = true
    ): LyricsFetchResult = withContext(Dispatchers.IO) {
        val videoId = track.id.trim()
        if (videoId.isBlank()) return@withContext LyricsFetchResult(lyrics = null)

        val cached = runCatching { lyricsDao.getByVideoId(videoId) }.getOrNull()
        val cachedLyrics = cached?.toTrackLyrics()?.takeIf { it.hasContent }
        val isCachedManual = cachedLyrics?.source == LyricsSource.MANUAL
        val savedOffsetMs = cached?.syncOffsetMs ?: 0L
        val savedProvider = LyricsProvider.fromName(cached?.preferredProvider)
        val hasPerTrackOverride = cached != null && savedProvider != LyricsProvider.AUTO
        val effectiveProvider = requestedProvider ?: if (hasPerTrackOverride) savedProvider else defaultProvider

        // 1. Protect manual/custom lyrics from automatic fetches and force-refreshes
        if (isCachedManual && cachedLyrics != null) {
            if (requestedProvider == null) {
                return@withContext LyricsFetchResult(
                    lyrics = cachedLyrics,
                    isPreviewingOverManual = false,
                    hasSavedManualLyrics = true
                )
            }
            // User explicitly tapped a provider chip while manual lyrics exist:
            // fetch as a non-destructive preview unless allowOverwriteManual == true.
            val cleaned = LyricsParser.cleanTrackQuery(track.title, track.artist)
            val durationSec = ((knownDurationMs.takeIf { it > 0L } ?: track.durationMs) / 1000L).coerceAtLeast(0L)
            val outcome = fetchByProvider(
                provider = requestedProvider,
                videoId = videoId,
                cleaned = cleaned,
                durationSec = durationSec,
                karaokeSweepEnabled = karaokeSweepEnabled,
                storedProvider = requestedProvider
            )
            val resolved = outcome.lyrics

            if (resolved != null && resolved.hasContent) {
                val enriched = resolved.copy(
                    preferredProvider = requestedProvider,
                    syncOffsetMs = savedOffsetMs
                )
                if (allowOverwriteManual) {
                    cacheLyrics(enriched)
                    return@withContext LyricsFetchResult(
                        lyrics = enriched,
                        isPreviewingOverManual = false,
                        hasSavedManualLyrics = false
                    )
                }
                return@withContext LyricsFetchResult(
                    lyrics = enriched,
                    isPreviewingOverManual = true,
                    hasSavedManualLyrics = true
                )
            }

            // Provider fetch failed — fall back to saved manual lyrics with inline notice
            return@withContext LyricsFetchResult(
                lyrics = cachedLyrics,
                isPreviewingOverManual = false,
                hasSavedManualLyrics = true,
                fallbackNotice = "No lyrics on ${requestedProvider.label} — showing your custom lyrics"
            )
        }

        // 2. Instant Room DB cache hit when not forcing a fresh provider fetch
        if (!forceRefresh && cachedLyrics != null) {
            val providerMatches = requestedProvider == null ||
                requestedProvider == savedProvider ||
                (requestedProvider != LyricsProvider.AUTO && cachedLyrics.source.matchesProvider(requestedProvider))
            if (providerMatches) {
                if (requestedProvider != null && requestedProvider != savedProvider) {
                    runCatching { lyricsDao.updatePreferredProvider(videoId, requestedProvider.name) }
                    return@withContext LyricsFetchResult(lyrics = cachedLyrics.copy(preferredProvider = requestedProvider))
                }
                return@withContext LyricsFetchResult(lyrics = cachedLyrics)
            }
        }

        val cleaned = LyricsParser.cleanTrackQuery(track.title, track.artist)
        val durationSec = ((knownDurationMs.takeIf { it > 0L } ?: track.durationMs) / 1000L).coerceAtLeast(0L)
        val storedProvider = LyricsDefaultProviderPolicy.computePersistedPreferredProvider(
            requestedProvider = requestedProvider,
            existingSavedProvider = savedProvider
        )
        var pendingLateUpgrade: (suspend () -> TrackLyrics?)? = null

        val resolved = if (requestedProvider == null && !hasPerTrackOverride) {
            LyricsDefaultProviderPolicy.resolveWithDefaultProvider(
                defaultProvider = defaultProvider,
                fetchProvider = { provider ->
                    fetchByProvider(
                        provider = provider,
                        videoId = videoId,
                        cleaned = cleaned,
                        durationSec = durationSec,
                        karaokeSweepEnabled = karaokeSweepEnabled,
                        storedProvider = storedProvider
                    ).lyrics
                },
                resolveAutoFallback = {
                    val outcome = resolveAuto(
                        videoId = videoId,
                        cleaned = cleaned,
                        durationSec = durationSec,
                        karaokeSweepEnabled = karaokeSweepEnabled,
                        storedProvider = storedProvider
                    )
                    pendingLateUpgrade = outcome.pendingLateWordUpgrade
                    outcome.lyrics
                }
            )
        } else {
            val outcome = fetchByProvider(
                provider = effectiveProvider,
                videoId = videoId,
                cleaned = cleaned,
                durationSec = durationSec,
                karaokeSweepEnabled = karaokeSweepEnabled,
                storedProvider = storedProvider
            )
            pendingLateUpgrade = outcome.pendingLateWordUpgrade
            outcome.lyrics
        }

        if (resolved != null && resolved.hasContent) {
            val enriched = resolved.copy(
                preferredProvider = storedProvider,
                syncOffsetMs = savedOffsetMs
            )
            cacheLyrics(enriched)
            return@withContext LyricsFetchResult(
                lyrics = enriched,
                pendingLateWordUpgrade = pendingLateUpgrade
            )
        }

        // 3. Fallback: if fetch failed/timed out/no match, keep displaying existing cached lyrics
        if (cachedLyrics != null) {
            val providerLabel = (requestedProvider ?: effectiveProvider).label
            return@withContext LyricsFetchResult(
                lyrics = cachedLyrics,
                fallbackNotice = "No lyrics on $providerLabel — showing saved lyrics",
                pendingLateWordUpgrade = pendingLateUpgrade
            )
        }

        LyricsFetchResult(
            lyrics = null,
            pendingLateWordUpgrade = pendingLateUpgrade
        )
    }

    suspend fun restoreSavedLyrics(videoId: String): TrackLyrics? = withContext(Dispatchers.IO) {
        val cleanId = videoId.trim()
        if (cleanId.isBlank()) return@withContext null
        runCatching { lyricsDao.getByVideoId(cleanId)?.toTrackLyrics()?.takeIf { it.hasContent } }.getOrNull()
    }

    suspend fun replaceSavedLyrics(lyrics: TrackLyrics): TrackLyrics = withContext(Dispatchers.IO) {
        cacheLyrics(lyrics)
        lyrics
    }

    private suspend fun fetchSingleProvider(
        provider: LyricsProvider,
        videoId: String,
        cleaned: CleanedTrackQuery,
        durationSec: Long,
        strictMode: Boolean = false
    ): TrackLyrics? {
        suspendProviderFetcher?.let { custom ->
            return try {
                custom(provider, videoId, cleaned, durationSec, strictMode)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
        }
        providerFetcher?.let { custom ->
            return try {
                custom(provider, videoId, cleaned, durationSec)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
        }
        return when (provider) {
            LyricsProvider.AUTO -> null
            LyricsProvider.LRCLIB -> try {
                fetchFromLrcLib(videoId, cleaned, durationSec, strictMode = strictMode)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
            LyricsProvider.NETEASE -> try {
                fetchFromNetEase(videoId, cleaned, durationSec, strictMode = strictMode)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
            LyricsProvider.YOUTUBE_MUSIC -> if (!videoId.startsWith("http")) {
                try {
                    fetchFromYouTubeMusic(videoId)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    null
                }
            } else null
            LyricsProvider.YOUTUBE_CAPTIONS -> if (!videoId.startsWith("http")) {
                try {
                    fetchFromYouTubeCaptions(videoId)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    null
                }
            } else null
        }
    }

    private suspend fun fetchByProvider(
        provider: LyricsProvider,
        videoId: String,
        cleaned: CleanedTrackQuery,
        durationSec: Long,
        karaokeSweepEnabled: Boolean,
        storedProvider: LyricsProvider
    ): AutoResolveOutcome {
        if (provider == LyricsProvider.AUTO) {
            // Preserve legacy providerFetcher tests that intercept LyricsProvider.AUTO directly
            providerFetcher?.let { custom ->
                val result = try {
                    custom(LyricsProvider.AUTO, videoId, cleaned, durationSec)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    null
                }
                return AutoResolveOutcome(lyrics = result)
            }
            return resolveAuto(
                videoId = videoId,
                cleaned = cleaned,
                durationSec = durationSec,
                karaokeSweepEnabled = karaokeSweepEnabled,
                storedProvider = storedProvider
            )
        }
        return AutoResolveOutcome(
            lyrics = fetchSingleProvider(
                provider = provider,
                videoId = videoId,
                cleaned = cleaned,
                durationSec = durationSec,
                strictMode = false
            )
        )
    }

    /**
     * Two-phase Auto lyrics resolution:
     *
     * Phase 1 — Concurrent Word-Timing Hunt (ONLY when [karaokeSweepEnabled] is ON):
     *   Queries every source that can provide REAL word-level timestamps concurrently with a
     *   bounded timeout ([phase1WordHuntTimeoutMs]):
     *     1) NetEase YRC (`yv=1`, strict title + artist + duration ±2s match) — priority 0
     *     2) LRCLIB Enhanced LRC (`<mm:ss.xx>` word tags, strict match) — priority 1
     *     3) YouTube Captions SRV3 (`<s t="offset">` word offsets) — priority 2
     *   Line-only results do NOT count as Phase 1 hits, but are memoized for Phase 2 so no
     *   duplicate network calls occur.
     *
     * Phase 2 — Default Fallback Waterfall (when Phase 1 finds nothing or karaoke toggle is OFF):
     *   YT Music timed lyrics -> LRCLIB/NetEase strict line match -> YT Music plain -> Captions.
     *   If Phase 1 timed out while 1+ Phase 1 tasks are still in-flight, attaches a bounded
     *   [AutoResolveOutcome.pendingLateWordUpgrade] hook so a late word-timed result can upgrade
     *   the displayed lyrics in place without resetting scroll, sync offset, or romanization.
     */
    private suspend fun resolveAuto(
        videoId: String,
        cleaned: CleanedTrackQuery,
        durationSec: Long,
        karaokeSweepEnabled: Boolean,
        storedProvider: LyricsProvider
    ): AutoResolveOutcome {
        if (!karaokeSweepEnabled) {
            return AutoResolveOutcome(
                lyrics = resolveAutoPhase2Fallback(
                    videoId = videoId,
                    cleaned = cleaned,
                    durationSec = durationSec,
                    memoizedStrictLrcLib = null,
                    memoizedStrictNetEase = null,
                    memoizedCaptions = null,
                    lrcLibAlreadyTried = false,
                    netEaseAlreadyTried = false,
                    captionsAlreadyTried = false
                )
            )
        }

        val canQueryCaptions = !videoId.startsWith("http")
        val totalSources = if (canQueryCaptions) 3 else 2
        val parentJob = coroutineContext[Job]
        // Use an independent SupervisorJob so withContext(Dispatchers.IO) can return Phase 2
        // immediately on Phase 1 timeout, while still cancelling immediately if parentJob cancels.
        val huntJob = SupervisorJob()
        val parentCancelHandle = parentJob?.invokeOnCompletion { cause ->
            if (cause != null) {
                huntJob.cancel(CancellationException("Parent lyrics job cancelled", cause))
            }
        }
        val huntScope = CoroutineScope(Dispatchers.IO + huntJob)
        val resultsChannel = Channel<Pair<Int, TrackLyrics?>>(capacity = totalSources)

        fun cleanupHunt() {
            parentCancelHandle?.dispose()
            huntScope.cancel()
            resultsChannel.close()
        }

        // Track Phase 1 raw outcomes so Phase 2 can reuse already-fetched line-only results
        val netEaseRaw = AtomicReference<TrackLyrics?>(null)
        val lrcLibRaw = AtomicReference<TrackLyrics?>(null)
        val captionsRaw = AtomicReference<TrackLyrics?>(null)
        val netEaseDone = AtomicBoolean(false)

        huntScope.async {
            val res = fetchSingleProvider(LyricsProvider.NETEASE, videoId, cleaned, durationSec, strictMode = true)
            netEaseRaw.set(res)
            netEaseDone.set(true)
            resultsChannel.trySend(0 to res?.takeIf { it.hasWordTimings })
        }
        huntScope.async {
            val res = fetchSingleProvider(LyricsProvider.LRCLIB, videoId, cleaned, durationSec, strictMode = true)
            lrcLibRaw.set(res)
            resultsChannel.trySend(1 to res?.takeIf { it.hasWordTimings })
        }
        if (canQueryCaptions) {
            huntScope.async {
                val res = fetchSingleProvider(LyricsProvider.YOUTUBE_CAPTIONS, videoId, cleaned, durationSec, strictMode = true)
                captionsRaw.set(res)
                resultsChannel.trySend(2 to res?.takeIf { it.hasWordTimings })
            }
        }

        var bestPriority = Int.MAX_VALUE
        var bestWinner: TrackLyrics? = null
        var receivedCount = 0

        try {
            withTimeoutOrNull(phase1WordHuntTimeoutMs) {
                while (receivedCount < totalSources) {
                    val (priority, candidate) = resultsChannel.receive()
                    receivedCount++
                    if (candidate != null && priority < bestPriority) {
                        bestPriority = priority
                        bestWinner = candidate
                    }
                    // Early exit as soon as the highest possible priority is decided:
                    // - NetEase YRC (priority 0) can never be beaten.
                    // - LRCLIB Enhanced LRC (priority 1) can only be beaten by NetEase; if NetEase finished, return now.
                    if (bestPriority == 0) break
                    if (bestPriority == 1 && netEaseDone.get()) break
                }
            }
        } catch (e: CancellationException) {
            cleanupHunt()
            throw e
        }

        if (bestWinner != null) {
            cleanupHunt()
            return AutoResolveOutcome(lyrics = bestWinner)
        }

        val allFinished = receivedCount >= totalSources
        if (allFinished) {
            cleanupHunt()
        }

        // Phase 2: Default fallback waterfall (reusing any Phase 1 results that already completed
        // without duplicating requests that are still in-flight after a Phase 1 timeout)
        val phase2Lyrics = try {
            resolveAutoPhase2Fallback(
                videoId = videoId,
                cleaned = cleaned,
                durationSec = durationSec,
                memoizedStrictLrcLib = lrcLibRaw.get(),
                memoizedStrictNetEase = netEaseRaw.get(),
                memoizedCaptions = captionsRaw.get(),
                lrcLibAlreadyTried = true,
                netEaseAlreadyTried = true,
                captionsAlreadyTried = canQueryCaptions
            )
        } catch (e: CancellationException) {
            cleanupHunt()
            throw e
        }

        if (allFinished) {
            return AutoResolveOutcome(lyrics = phase2Lyrics)
        }

        // Phase 1 timed out while 1+ tasks are still running: allow a bounded late in-place upgrade
        // if a real word-timed result arrives shortly after Phase 2 is displayed.
        val lateUpgrade: suspend () -> TrackLyrics? = {
            try {
                var lateBestPriority = Int.MAX_VALUE
                var lateWinner: TrackLyrics? = null
                var count = receivedCount
                withTimeoutOrNull(lateUpgradeMaxWaitMs) {
                    while (count < totalSources) {
                        val (priority, candidate) = resultsChannel.receive()
                        count++
                        if (candidate != null && priority < lateBestPriority) {
                            lateBestPriority = priority
                            lateWinner = candidate
                        }
                        if (lateBestPriority == 0) break
                        if (lateBestPriority == 1 && netEaseDone.get()) break
                    }
                }
                lateWinner?.let { winner ->
                    // Never overwrite if the user saved manual lyrics or picked an explicit provider meanwhile
                    val latestCached = runCatching { lyricsDao.getByVideoId(videoId) }.getOrNull()
                    val latestSource = latestCached?.sourceLabel?.let(LyricsSource::fromLabel)
                    val latestProvider = LyricsProvider.fromName(latestCached?.preferredProvider)
                    if (latestSource == LyricsSource.MANUAL) {
                        null
                    } else if (latestCached != null && latestProvider != LyricsProvider.AUTO && latestProvider != storedProvider) {
                        null
                    } else {
                        val latestOffset = latestCached?.syncOffsetMs ?: 0L
                        val enriched = winner.copy(
                            preferredProvider = storedProvider,
                            syncOffsetMs = latestOffset
                        )
                        cacheLyrics(enriched)
                        enriched
                    }
                }
            } finally {
                cleanupHunt()
            }
        }

        return AutoResolveOutcome(
            lyrics = phase2Lyrics,
            pendingLateWordUpgrade = lateUpgrade
        )
    }

    private suspend fun resolveAutoPhase2Fallback(
        videoId: String,
        cleaned: CleanedTrackQuery,
        durationSec: Long,
        memoizedStrictLrcLib: TrackLyrics?,
        memoizedStrictNetEase: TrackLyrics?,
        memoizedCaptions: TrackLyrics?,
        lrcLibAlreadyTried: Boolean,
        netEaseAlreadyTried: Boolean,
        captionsAlreadyTried: Boolean
    ): TrackLyrics? {
        // 1) YouTube Music synced/timed lyrics (ANDROID_MUSIC timedLyricsData)
        val ytm = if (!videoId.startsWith("http")) {
            fetchSingleProvider(LyricsProvider.YOUTUBE_MUSIC, videoId, cleaned, durationSec, strictMode = false)
        } else null
        if (ytm != null && ytm.isSynced) return ytm

        // 2) LRCLIB or NetEase ONLY if it passes strict matching (title + artist + duration within ±2s)
        val strictLrcLib = if (lrcLibAlreadyTried) {
            memoizedStrictLrcLib
        } else {
            fetchSingleProvider(LyricsProvider.LRCLIB, videoId, cleaned, durationSec, strictMode = true)
        }
        if (strictLrcLib != null && strictLrcLib.isSynced) return strictLrcLib

        val strictNetEase = if (netEaseAlreadyTried) {
            memoizedStrictNetEase
        } else {
            fetchSingleProvider(LyricsProvider.NETEASE, videoId, cleaned, durationSec, strictMode = true)
        }
        if (strictNetEase != null && strictNetEase.isSynced) return strictNetEase

        // 3) YouTube Music unsynced lyrics (right lyrics beats wrong synced lyrics)
        if (ytm != null && ytm.hasContent) return ytm

        // 4) YouTube Closed Captions fallback
        if (!videoId.startsWith("http")) {
            val captions = if (captionsAlreadyTried) {
                memoizedCaptions
            } else {
                fetchSingleProvider(LyricsProvider.YOUTUBE_CAPTIONS, videoId, cleaned, durationSec, strictMode = false)
            }
            if (captions != null && captions.hasContent) return captions
        }
        return null
    }

    suspend fun updateSyncOffset(videoId: String, offsetMs: Long): Long = withContext(Dispatchers.IO) {
        val cleanId = videoId.trim()
        val clamped = offsetMs.coerceIn(MIN_SYNC_OFFSET_MS, MAX_SYNC_OFFSET_MS)
        if (cleanId.isNotBlank()) {
            runCatching { lyricsDao.updateSyncOffset(cleanId, clamped) }
        }
        clamped
    }

    suspend fun saveManualLyrics(videoId: String, rawInput: String): TrackLyrics? = withContext(Dispatchers.IO) {
        val cleanId = videoId.trim()
        val trimmed = rawInput.trim()
        if (cleanId.isBlank() || trimmed.isBlank()) return@withContext null

        val existing = runCatching { lyricsDao.getByVideoId(cleanId) }.getOrNull()
        val synced = LyricsParser.parseLrc(trimmed)
        val lyrics = TrackLyrics(
            videoId = cleanId,
            syncedLines = synced,
            plainText = if (synced.isEmpty()) trimmed else synced.joinToString("\n") { it.text },
            source = LyricsSource.MANUAL,
            preferredProvider = LyricsProvider.fromName(existing?.preferredProvider),
            syncOffsetMs = existing?.syncOffsetMs ?: 0L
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
                    preferredProvider = lyrics.preferredProvider.name,
                    syncOffsetMs = lyrics.syncOffsetMs,
                    cachedAtMs = System.currentTimeMillis()
                )
            )
        }
    }

    private fun LyricsSource.matchesProvider(provider: LyricsProvider): Boolean = when (provider) {
        LyricsProvider.AUTO -> true
        LyricsProvider.LRCLIB -> this == LyricsSource.LRCLIB
        LyricsProvider.NETEASE -> this == LyricsSource.NETEASE
        LyricsProvider.YOUTUBE_MUSIC -> this == LyricsSource.YOUTUBE_MUSIC
        LyricsProvider.YOUTUBE_CAPTIONS -> this == LyricsSource.YOUTUBE_CAPTIONS
    }

    // --- Tier 2a: LRCLIB ---
    private fun fetchFromLrcLib(
        videoId: String,
        query: CleanedTrackQuery,
        durationSec: Long,
        strictMode: Boolean = false
    ): TrackLyrics? {
        var exactFallback: Pair<TrackLyrics, Long>? = null
        val tolSec = if (strictMode) LyricsStrictMatcher.STRICT_DURATION_TOLERANCE_SEC else DURATION_MATCH_TOLERANCE_SEC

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
                    if (parsed != null && parsed.hasContent) {
                        val dur = obj.get("duration")?.takeIf { !it.isJsonNull }?.asDouble?.toLong() ?: 0L
                        val candTitle = obj.get("trackName")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                        val candArtist = obj.get("artistName")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                        val passesStrict = !strictMode || (
                            parsed.isSynced && LyricsStrictMatcher.isStrictMatch(
                                queryTitle = query.title,
                                queryArtist = query.artist,
                                candidateTitle = candTitle,
                                candidateArtist = candArtist,
                                queryDurationSec = durationSec,
                                candidateDurationSec = dur
                            )
                        )
                        if (passesStrict) {
                            val withinTolerance = durationSec <= 0L || dur <= 0L || abs(dur - durationSec) <= tolSec
                            if (parsed.isSynced && withinTolerance) {
                                return parsed
                            }
                            if (!strictMode) {
                                exactFallback = parsed to dur
                            }
                        }
                    }
                }
            }
        }

        // 1b. Search fallback /api/search?q=<cleanTitle> <cleanArtist>
        val searchQueries = buildList {
            val combined = listOf(query.title, query.artist).filter { it.isNotBlank() }.joinToString(" ")
            if (combined.isNotBlank()) add(combined)
            if (!strictMode && query.artist.isNotBlank() && query.title.isNotBlank() && query.title != combined) {
                add(query.title)
            }
        }

        val collected = mutableListOf<Pair<TrackLyrics, Long>>()
        exactFallback?.let { collected.add(it) }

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
                    if (strictMode) {
                        if (!lyrics.isSynced) return@mapNotNull null
                        val candTitle = obj.get("trackName")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                        val candArtist = obj.get("artistName")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                        if (!LyricsStrictMatcher.isStrictMatch(
                                queryTitle = query.title,
                                queryArtist = query.artist,
                                candidateTitle = candTitle,
                                candidateArtist = candArtist,
                                queryDurationSec = durationSec,
                                candidateDurationSec = dur
                            )
                        ) {
                            return@mapNotNull null
                        }
                    }
                    lyrics to dur
                }
                collected.addAll(candidates)
                val bestSoFar = pickBestLyricsCandidate(collected, durationSec, toleranceSec = tolSec)
                if (bestSoFar != null && bestSoFar.first.isSynced &&
                    (durationSec <= 0L || (bestSoFar.second > 0L && abs(bestSoFar.second - durationSec) <= tolSec))
                ) {
                    return bestSoFar.first
                }
            }
        }
        return pickBestLyricsCandidate(collected, durationSec, toleranceSec = tolSec)?.first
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

    // --- Tier 2b: NetEase Cloud Music (Public Search -> Lyric API, No Key) ---
    private fun fetchFromNetEase(
        videoId: String,
        query: CleanedTrackQuery,
        durationSec: Long,
        strictMode: Boolean = false
    ): TrackLyrics? {
        val searchTerm = listOf(query.title, query.artist).filter { it.isNotBlank() }.joinToString(" ")
        if (searchTerm.isBlank()) return null
        val tolSec = if (strictMode) LyricsStrictMatcher.STRICT_DURATION_TOLERANCE_SEC else DURATION_MATCH_TOLERANCE_SEC

        val form = FormBody.Builder()
            .add("s", searchTerm)
            .add("type", "1")
            .add("limit", "8")
            .add("offset", "0")
            .build()

        val searchReq = Request.Builder()
            .url("https://music.163.com/api/cloudsearch/pc")
            .post(form)
            .header("User-Agent", WEB_USER_AGENT)
            .header("Referer", "https://music.163.com/")
            .build()

        val rankedSongs = httpClient.newCall(searchReq).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body?.string().orEmpty()
            LyricsParser.parseNetEaseSearchResponse(body).mapNotNull { cand ->
                if (strictMode && !LyricsStrictMatcher.isStrictMatch(
                        queryTitle = query.title,
                        queryArtist = query.artist,
                        candidateTitle = cand.title,
                        candidateArtist = cand.artist,
                        queryDurationSec = durationSec,
                        candidateDurationSec = cand.durationSec
                    )
                ) {
                    return@mapNotNull null
                }
                cand.id to cand.durationSec
            }.sortedWith(
                compareBy<Pair<Long, Long>> { (_, durSec) ->
                    if (durationSec > 0L && durSec > 0L && abs(durSec - durationSec) <= tolSec) 0 else 1
                }.thenBy { (_, durSec) ->
                    if (durationSec > 0L && durSec > 0L) abs(durSec - durationSec) else Long.MAX_VALUE / 2
                }
            )
        }

        val candidates = mutableListOf<Pair<TrackLyrics, Long>>()
        for ((songId, durSec) in rankedSongs.take(4)) {
            val lyricReq = Request.Builder()
                .url("https://music.163.com/api/song/lyric?id=$songId&lv=1&kv=1&yv=1&tv=-1")
                .header("User-Agent", WEB_USER_AGENT)
                .header("Referer", "https://music.163.com/")
                .get()
                .build()

            httpClient.newCall(lyricReq).execute().use { resp ->
                if (!resp.isSuccessful) return@use
                val body = resp.body?.string().orEmpty()
                val lyrics = LyricsParser.parseNetEaseLyricResponse(
                    videoId = videoId,
                    body = body,
                    strictMode = strictMode
                ) ?: return@use
                if (lyrics.isSynced && (durationSec <= 0L || (durSec > 0L && abs(durSec - durationSec) <= tolSec))) {
                    return lyrics
                }
                candidates.add(lyrics to durSec)
            }
        }
        return pickBestLyricsCandidate(candidates, durationSec, toleranceSec = tolSec)?.first
    }

    // --- Tier 1 (Default): YouTube Music InnerTube Synced & Plain Lyrics (/next -> /browse ANDROID_MUSIC + WEB_REMIX) ---
    private fun fetchFromYouTubeMusic(videoId: String): TrackLyrics? {
        val lyricsBrowseId = fetchYouTubeMusicLyricsBrowseId(videoId, useAndroidMusic = true)
            ?: fetchYouTubeMusicLyricsBrowseId(videoId, useAndroidMusic = false)
            ?: return null

        // 1) Request timed/synced lyrics via ANDROID_MUSIC client (timedLyricsData + cueRange)
        val androidBrowsePayload = JsonObject().apply {
            add("context", buildAndroidMusicContext())
            addProperty("browseId", lyricsBrowseId)
        }
        val androidBrowseReq = Request.Builder()
            .url("https://music.youtube.com/youtubei/v1/browse?prettyPrint=false")
            .post(androidBrowsePayload.toString().toRequestBody(jsonMediaType))
            .header("Content-Type", "application/json")
            .header("X-YouTube-Client-Name", "21")
            .header("X-YouTube-Client-Version", ANDROID_MUSIC_CLIENT_VERSION)
            .header("User-Agent", ANDROID_MUSIC_USER_AGENT)
            .build()

        var plainFromAndroid: String? = null
        runCatching {
            httpClient.newCall(androidBrowseReq).execute().use { resp ->
                if (!resp.isSuccessful) return@use
                val body = resp.body?.string().orEmpty()
                val root = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull() ?: return@use
                val timedLines = LyricsParser.parseTimedLyricsData(root)
                if (timedLines.isNotEmpty()) {
                    return TrackLyrics(
                        videoId = videoId,
                        syncedLines = timedLines,
                        plainText = timedLines.joinToString("\n") { it.text },
                        source = LyricsSource.YOUTUBE_MUSIC
                    )
                }
                plainFromAndroid = extractYouTubeMusicLyricsText(root)?.trim()?.takeIf { it.isNotBlank() }
            }
        }

        if (!plainFromAndroid.isNullOrBlank()) {
            return TrackLyrics(
                videoId = videoId,
                syncedLines = emptyList(),
                plainText = plainFromAndroid!!,
                source = LyricsSource.YOUTUBE_MUSIC
            )
        }

        // 2) Fallback to WEB_REMIX /browse for plain lyrics
        val webBrowsePayload = JsonObject().apply {
            add("context", buildWebRemixContext())
            addProperty("browseId", lyricsBrowseId)
        }
        val webBrowseReq = Request.Builder()
            .url("https://music.youtube.com/youtubei/v1/browse?prettyPrint=false")
            .post(webBrowsePayload.toString().toRequestBody(jsonMediaType))
            .header("Content-Type", "application/json")
            .header("Origin", "https://music.youtube.com")
            .header("Referer", "https://music.youtube.com/")
            .header("X-YouTube-Client-Name", "67")
            .header("X-YouTube-Client-Version", YTM_CLIENT_VERSION)
            .header("User-Agent", WEB_USER_AGENT)
            .build()

        httpClient.newCall(webBrowseReq).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body?.string().orEmpty()
            val root = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull() ?: return null
            val timedLines = LyricsParser.parseTimedLyricsData(root)
            if (timedLines.isNotEmpty()) {
                return TrackLyrics(
                    videoId = videoId,
                    syncedLines = timedLines,
                    plainText = timedLines.joinToString("\n") { it.text },
                    source = LyricsSource.YOUTUBE_MUSIC
                )
            }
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

    private fun fetchYouTubeMusicLyricsBrowseId(videoId: String, useAndroidMusic: Boolean): String? {
        val nextPayload = JsonObject().apply {
            add("context", if (useAndroidMusic) buildAndroidMusicContext() else buildWebRemixContext())
            addProperty("videoId", videoId)
            addProperty("isAudioOnly", true)
        }
        val reqBuilder = Request.Builder()
            .url("https://music.youtube.com/youtubei/v1/next?prettyPrint=false")
            .post(nextPayload.toString().toRequestBody(jsonMediaType))
            .header("Content-Type", "application/json")
        if (useAndroidMusic) {
            reqBuilder
                .header("X-YouTube-Client-Name", "21")
                .header("X-YouTube-Client-Version", ANDROID_MUSIC_CLIENT_VERSION)
                .header("User-Agent", ANDROID_MUSIC_USER_AGENT)
        } else {
            reqBuilder
                .header("Origin", "https://music.youtube.com")
                .header("Referer", "https://music.youtube.com/")
                .header("X-YouTube-Client-Name", "67")
                .header("X-YouTube-Client-Version", YTM_CLIENT_VERSION)
                .header("User-Agent", WEB_USER_AGENT)
        }
        return runCatching {
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty()
                val root = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull() ?: return@use null
                findLyricsBrowseId(root)
            }
        }.getOrNull()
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

    private fun buildAndroidMusicContext(): JsonObject = JsonObject().apply {
        add("client", JsonObject().apply {
            addProperty("clientName", "ANDROID_MUSIC")
            addProperty("clientVersion", ANDROID_MUSIC_CLIENT_VERSION)
            addProperty("androidSdkVersion", 34)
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
            source = LyricsSource.fromLabel(sourceLabel),
            preferredProvider = LyricsProvider.fromName(preferredProvider),
            syncOffsetMs = syncOffsetMs
        )
    }

    companion object {
        private const val TAG = "SameBeatLyrics"
        private const val LRCLIB_USER_AGENT = "SameBeat/1.0 (https://github.com/jubayer00j/SameBeat)"
        private const val YTM_CLIENT_VERSION = "1.20250310.01.00"
        private const val ANDROID_MUSIC_CLIENT_VERSION = "7.16.53"
        private const val ANDROID_MUSIC_USER_AGENT =
            "com.google.android.apps.youtube.music/7.16.53 (Linux; U; Android 14) gzip"
        private const val WEB_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36"
        const val DURATION_MATCH_TOLERANCE_SEC = 3L
        const val MIN_SYNC_OFFSET_MS = -15_000L
        const val MAX_SYNC_OFFSET_MS = 15_000L
        const val PHASE1_WORD_HUNT_TIMEOUT_MS = 4_000L
        const val LATE_UPGRADE_MAX_WAIT_MS = 6_000L

        /**
         * Prefers synced candidates whose duration is within ±3s of [targetDurationSec],
         * then closest duration synced, then plain within ±3s, then closest plain.
         */
        fun pickBestLyricsCandidate(
            candidates: List<Pair<TrackLyrics, Long>>,
            targetDurationSec: Long,
            toleranceSec: Long = DURATION_MATCH_TOLERANCE_SEC
        ): Pair<TrackLyrics, Long>? {
            if (candidates.isEmpty()) return null
            return candidates.minWithOrNull(
                compareBy<Pair<TrackLyrics, Long>> { (lyrics, durSec) ->
                    val withinTol = targetDurationSec <= 0L ||
                        (durSec > 0L && abs(durSec - targetDurationSec) <= toleranceSec)
                    when {
                        lyrics.isSynced && withinTol -> 0
                        lyrics.isSynced -> 1
                        withinTol -> 2
                        else -> 3
                    }
                }.thenBy { (_, durSec) ->
                    if (targetDurationSec > 0L && durSec > 0L) abs(durSec - targetDurationSec) else Long.MAX_VALUE / 2
                }
            )
        }
    }
}
