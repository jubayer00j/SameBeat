package com.listen.samebeat.data.remote

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.listen.samebeat.data.local.LikedSongDao
import com.listen.samebeat.data.local.LikedSongEntity
import com.listen.samebeat.data.local.ListenAgainDao
import com.listen.samebeat.data.local.ListenAgainEntity
import com.listen.samebeat.data.local.SecureCookieStore
import com.listen.samebeat.data.model.PlaylistSummary
import com.listen.samebeat.data.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class DiscoverCatalog(
    val likedSongs: List<Track>,
    val playlists: List<PlaylistSummary>,
    val listenAgain: List<Track>,
    val isFromYouTubeMusic: Boolean
)

/**
 * In-app YouTube Music InnerTube API client using strictly on-device encrypted cookies
 * and SAPISIDHASH authentication headers (no OAuth verification or YTM app required).
 */
class InnerTubeClient(
    private val cookieStore: SecureCookieStore,
    private val likedSongDao: LikedSongDao,
    private val listenAgainDao: ListenAgainDao
) {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun syncYouTubeMusicLibrary(): Result<DiscoverCatalog> = withContext(Dispatchers.IO) {
        val creds = cookieStore.getCredentials()
            ?: return@withContext Result.success(defaultFallbackCatalog())

        try {
            val liked = browseTracks(browseId = "FEmusic_liked_videos", cookieHeader = creds.rawCookieHeader, sapisid = creds.sapisid)
            val playlists = browsePlaylists(cookieHeader = creds.rawCookieHeader, sapisid = creds.sapisid)
            val listenAgain = browseTracks(browseId = "FEmusic_home", cookieHeader = creds.rawCookieHeader, sapisid = creds.sapisid)

            if (liked.isNotEmpty()) {
                likedSongDao.upsertAll(liked.map {
                    LikedSongEntity(it.id, it.title, it.artist, it.thumbUrl, it.durationMs)
                })
            }
            if (listenAgain.isNotEmpty()) {
                listenAgainDao.upsertAll(listenAgain.take(18).map {
                    ListenAgainEntity(it.id, it.title, it.artist, it.thumbUrl, it.durationMs)
                })
            }

            Result.success(
                DiscoverCatalog(
                    likedSongs = liked.ifEmpty { SampleCatalog.likedSongs },
                    playlists = playlists.ifEmpty { SampleCatalog.playlists },
                    listenAgain = listenAgain.ifEmpty { SampleCatalog.listenAgain },
                    isFromYouTubeMusic = liked.isNotEmpty() || playlists.isNotEmpty() || listenAgain.isNotEmpty()
                )
            )
        } catch (e: AuthExpiredException) {
            cookieStore.markExpired()
            Result.failure(e)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun searchSongs(query: String): List<Track> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isEmpty()) return@withContext emptyList()

        val creds = cookieStore.getCredentials()
        val payload = JsonObject().apply {
            add("context", buildInnerTubeContext())
            addProperty("query", clean)
            // Song filter parameter for YouTube Music InnerTube search
            addProperty("params", "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D")
        }

        try {
            val responseJson = postInnerTube(
                endpoint = "https://music.youtube.com/youtubei/v1/search?prettyPrint=false",
                payload = payload,
                cookieHeader = creds?.rawCookieHeader,
                sapisid = creds?.sapisid
            )
            val parsed = extractTracksFromJson(responseJson)
            if (parsed.isNotEmpty()) parsed
            else filterFallbackCatalog(clean)
        } catch (e: AuthExpiredException) {
            cookieStore.markExpired()
            filterFallbackCatalog(clean)
        } catch (_: Exception) {
            filterFallbackCatalog(clean)
        }
    }

    fun defaultFallbackCatalog(): DiscoverCatalog = DiscoverCatalog(
        likedSongs = SampleCatalog.likedSongs,
        playlists = SampleCatalog.playlists,
        listenAgain = SampleCatalog.listenAgain,
        isFromYouTubeMusic = false
    )

    private fun browseTracks(browseId: String, cookieHeader: String, sapisid: String): List<Track> {
        val payload = JsonObject().apply {
            add("context", buildInnerTubeContext())
            addProperty("browseId", browseId)
        }
        val json = postInnerTube(
            endpoint = "https://music.youtube.com/youtubei/v1/browse?prettyPrint=false",
            payload = payload,
            cookieHeader = cookieHeader,
            sapisid = sapisid
        )
        return extractTracksFromJson(json).distinctBy { it.id }
    }

    private fun browsePlaylists(cookieHeader: String, sapisid: String): List<PlaylistSummary> {
        val payload = JsonObject().apply {
            add("context", buildInnerTubeContext())
            addProperty("browseId", "FEmusic_liked_playlists")
        }
        val json = postInnerTube(
            endpoint = "https://music.youtube.com/youtubei/v1/browse?prettyPrint=false",
            payload = payload,
            cookieHeader = cookieHeader,
            sapisid = sapisid
        )
        return extractPlaylistsFromJson(json).distinctBy { it.id }
    }

    private fun postInnerTube(
        endpoint: String,
        payload: JsonObject,
        cookieHeader: String?,
        sapisid: String?
    ): JsonObject {
        val requestBuilder = Request.Builder()
            .url(endpoint)
            .post(payload.toString().toRequestBody(jsonMediaType))
            .header("User-Agent", WEB_USER_AGENT)
            .header("Origin", ORIGIN)
            .header("Referer", "$ORIGIN/")
            .header("X-Origin", ORIGIN)
            .header("X-YouTube-Client-Name", "67")
            .header("X-YouTube-Client-Version", CLIENT_VERSION)

        if (!cookieHeader.isNullOrBlank() && !sapisid.isNullOrBlank()) {
            requestBuilder
                .header("Cookie", cookieHeader)
                .header("Authorization", buildSapisidHashHeader(sapisid))
                .header("X-Goog-AuthUser", "0")
        }

        httpClient.newCall(requestBuilder.build()).execute().use { response ->
            val bodyStr = response.body?.string().orEmpty()
            if (response.code == 401 || response.code == 403) {
                throw AuthExpiredException("YouTube Music session expired (${response.code}).")
            }
            if (!response.isSuccessful) {
                throw IllegalStateException("InnerTube request failed: HTTP ${response.code}")
            }
            val parsed = JsonParser.parseString(bodyStr).asJsonObject
            val errorObj = parsed.getAsJsonObject("error")
            if (errorObj != null) {
                val status = errorObj.get("status")?.asString.orEmpty()
                if (status == "UNAUTHENTICATED" || status == "PERMISSION_DENIED") {
                    throw AuthExpiredException("YouTube Music cookies expired.")
                }
            }
            return parsed
        }
    }

    private fun buildInnerTubeContext(): JsonObject = JsonObject().apply {
        add("client", JsonObject().apply {
            addProperty("clientName", "WEB_REMIX")
            addProperty("clientVersion", CLIENT_VERSION)
            addProperty("hl", "en")
            addProperty("gl", "US")
        })
    }

    private fun extractTracksFromJson(root: JsonElement): List<Track> {
        val results = mutableListOf<Track>()
        walkJson(root) { obj ->
            val listItem = obj.getAsJsonObject("musicResponsiveListItemRenderer")
            if (listItem != null) {
                parseResponsiveTrack(listItem)?.let { results.add(it) }
            }
            val twoRow = obj.getAsJsonObject("musicTwoRowItemRenderer")
            if (twoRow != null) {
                parseTwoRowTrack(twoRow)?.let { results.add(it) }
            }
        }
        return results
    }

    private fun extractPlaylistsFromJson(root: JsonElement): List<PlaylistSummary> {
        val results = mutableListOf<PlaylistSummary>()
        walkJson(root) { obj ->
            val twoRow = obj.getAsJsonObject("musicTwoRowItemRenderer") ?: return@walkJson
            val browseId = twoRow.getAsJsonObject("navigationEndpoint")
                ?.getAsJsonObject("browseEndpoint")
                ?.get("browseId")?.asString ?: return@walkJson
            if (!browseId.startsWith("VL") && !browseId.startsWith("FE")) return@walkJson
            val title = readRunsText(twoRow.getAsJsonObject("title")) ?: return@walkJson
            val subtitle = readRunsText(twoRow.getAsJsonObject("subtitle")).orEmpty()
            val thumb = readThumbnailUrl(twoRow)
            val count = Regex("(\\d+)").find(subtitle)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 12
            results.add(PlaylistSummary(id = browseId, title = title, trackCount = count, thumbUrl = thumb))
        }
        return results
    }

    private fun parseResponsiveTrack(item: JsonObject): Track? {
        val videoId = item.getAsJsonObject("playlistItemData")?.get("videoId")?.asString
            ?: item.getAsJsonObject("overlay")
                ?.getAsJsonObject("musicItemThumbnailOverlayRenderer")
                ?.getAsJsonObject("content")
                ?.getAsJsonObject("musicPlayButtonRenderer")
                ?.getAsJsonObject("playNavigationEndpoint")
                ?.getAsJsonObject("watchEndpoint")
                ?.get("videoId")?.asString
            ?: return null

        val flexColumns = item.getAsJsonArray("flexColumns") ?: return null
        val title = flexColumns.getOrNull(0)?.asJsonObject
            ?.getAsJsonObject("musicResponsiveListItemFlexColumnRenderer")
            ?.getAsJsonObject("text")?.let { readRunsText(it) } ?: return null

        val subtitleRaw = flexColumns.getOrNull(1)?.asJsonObject
            ?.getAsJsonObject("musicResponsiveListItemFlexColumnRenderer")
            ?.getAsJsonObject("text")?.let { readRunsText(it) }.orEmpty()

        val parts = subtitleRaw.split("•").map { it.trim() }.filter { it.isNotBlank() }
        val artist = parts.firstOrNull { !it.contains(":") && !it.equals("Song", true) && !it.equals("Video", true) }
            ?: "Unknown Artist"
        val durationStr = parts.lastOrNull { it.contains(":") }
            ?: item.getAsJsonArray("fixedColumns")?.getOrNull(0)?.asJsonObject
                ?.getAsJsonObject("musicResponsiveListItemFixedColumnRenderer")
                ?.getAsJsonObject("text")?.let { readRunsText(it) }
        val durationMs = parseDurationMs(durationStr)
        val thumbUrl = readThumbnailUrl(item)

        return Track(
            id = videoId,
            title = title,
            artist = artist,
            thumbUrl = thumbUrl,
            durationMs = if (durationMs > 0L) durationMs else 210_000L
        )
    }

    private fun parseTwoRowTrack(item: JsonObject): Track? {
        val videoId = item.getAsJsonObject("navigationEndpoint")
            ?.getAsJsonObject("watchEndpoint")
            ?.get("videoId")?.asString ?: return null
        val title = readRunsText(item.getAsJsonObject("title")) ?: return null
        val artist = readRunsText(item.getAsJsonObject("subtitle"))
            ?.split("•")?.firstOrNull()?.trim()?.ifBlank { "YouTube Music" } ?: "YouTube Music"
        val thumbUrl = readThumbnailUrl(item)
        return Track(
            id = videoId,
            title = title,
            artist = artist,
            thumbUrl = thumbUrl,
            durationMs = 215_000L
        )
    }

    private fun readRunsText(obj: JsonObject?): String? {
        val runs = obj?.getAsJsonArray("runs") ?: return null
        return buildString {
            runs.forEach { el ->
                el.asJsonObject.get("text")?.asString?.let { append(it) }
            }
        }.trim().takeIf { it.isNotEmpty() }
    }

    private fun readThumbnailUrl(item: JsonObject): String {
        val thumbs = item.getAsJsonObject("thumbnail")
            ?.getAsJsonObject("musicThumbnailRenderer")
            ?.getAsJsonObject("thumbnail")
            ?.getAsJsonArray("thumbnails")
            ?: item.getAsJsonObject("thumbnailRenderer")
                ?.getAsJsonObject("musicThumbnailRenderer")
                ?.getAsJsonObject("thumbnail")
                ?.getAsJsonArray("thumbnails")
        return thumbs?.lastOrNull()?.asJsonObject?.get("url")?.asString.orEmpty()
    }

    private fun walkJson(element: JsonElement, onObject: (JsonObject) -> Unit) {
        when {
            element.isJsonObject -> {
                val obj = element.asJsonObject
                onObject(obj)
                obj.entrySet().forEach { (_, value) -> walkJson(value, onObject) }
            }
            element.isJsonArray -> {
                element.asJsonArray.forEach { walkJson(it, onObject) }
            }
        }
    }

    private fun filterFallbackCatalog(query: String): List<Track> {
        val all = (SampleCatalog.likedSongs + SampleCatalog.listenAgain).distinctBy { it.id }
        val filtered = all.filter {
            it.title.contains(query, ignoreCase = true) || it.artist.contains(query, ignoreCase = true)
        }
        return filtered.ifEmpty {
            listOf(
                Track(
                    id = "search_${query.lowercase().replace(" ", "_")}",
                    title = query,
                    artist = "Search Result",
                    thumbUrl = "https://images.unsplash.com/photo-1511671782779-c97d3d27a1d4?w=400&q=80",
                    durationMs = 204_000L
                )
            )
        }
    }

    private fun parseDurationMs(raw: String?): Long {
        if (raw.isNullOrBlank()) return 0L
        val parts = raw.trim().split(":").mapNotNull { it.toLongOrNull() }
        return when (parts.size) {
            2 -> (parts[0] * 60 + parts[1]) * 1000L
            3 -> (parts[0] * 3600 + parts[1] * 60 + parts[2]) * 1000L
            else -> 0L
        }
    }

    private fun com.google.gson.JsonArray.getOrNull(index: Int): JsonElement? =
        if (index in 0 until size()) get(index) else null

    class AuthExpiredException(message: String) : Exception(message)

    companion object {
        private const val ORIGIN = "https://music.youtube.com"
        private const val CLIENT_VERSION = "1.20250115.01.00"
        private const val WEB_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        fun buildSapisidHashHeader(
            sapisid: String,
            timestampSec: Long = System.currentTimeMillis() / 1000L,
            origin: String = ORIGIN
        ): String {
            val input = "$timestampSec $sapisid $origin"
            val digest = MessageDigest.getInstance("SHA-1").digest(input.toByteArray(Charsets.UTF_8))
            val hex = digest.joinToString("") { "%02x".format(it) }
            return "SAPISIDHASH ${timestampSec}_$hex"
        }
    }
}

object SampleCatalog {
    val likedSongs = listOf(
        Track(
            id = "demo_midnight_reflection",
            title = "Midnight Reflection",
            artist = "Luna Echo",
            thumbUrl = "https://images.unsplash.com/photo-1514525253161-7a46d19cd819?w=500&q=80",
            durationMs = 225_000L
        ),
        Track(
            id = "demo_neon_pulse",
            title = "Neon Pulse",
            artist = "Synth Horizon",
            thumbUrl = "https://images.unsplash.com/photo-1511671782779-c97d3d27a1d4?w=500&q=80",
            durationMs = 136_000L
        ),
        Track(
            id = "demo_velvet_dusk",
            title = "Velvet Dusk",
            artist = "Amber Lo-Fi",
            thumbUrl = "https://images.unsplash.com/photo-1507838153414-b4b713384a76?w=500&q=80",
            durationMs = 166_000L
        ),
        Track(
            id = "demo_acoustic_drift",
            title = "Acoustic Drift",
            artist = "Warm Vinyl Club",
            thumbUrl = "https://images.unsplash.com/photo-1459749411175-04bf5292ceea?w=500&q=80",
            durationMs = 165_000L
        ),
        Track(
            id = "demo_espresso_rain",
            title = "Espresso Rain",
            artist = "Koto & Tape",
            thumbUrl = "https://images.unsplash.com/photo-1470225620780-dba8ba36b745?w=500&q=80",
            durationMs = 198_000L
        )
    )

    val playlists = listOf(
        PlaylistSummary(
            id = "pl_late_night",
            title = "Late Night Vinyl",
            trackCount = 24,
            thumbUrl = "https://images.unsplash.com/photo-1483412033650-1015ddeb83d1?w=500&q=80",
            tracks = likedSongs
        ),
        PlaylistSummary(
            id = "pl_sunset_drive",
            title = "Sunset Rooftop",
            trackCount = 18,
            thumbUrl = "https://images.unsplash.com/photo-1493225457124-a3eb161ffa5f?w=500&q=80",
            tracks = likedSongs.reversed()
        ),
        PlaylistSummary(
            id = "pl_focus_beats",
            title = "Warm Study Beats",
            trackCount = 31,
            thumbUrl = "https://images.unsplash.com/photo-1518609878373-06d740f60d8b?w=500&q=80",
            tracks = likedSongs
        )
    )

    val listenAgain = listOf(
        Track("la_1", "Golden Hour Static", "Analog Bloom", "https://images.unsplash.com/photo-1487180144351-b8472da7d491?w=400&q=80", 192_000L),
        Track("la_2", "Tokyo 2AM", "Mellow Cassette", "https://images.unsplash.com/photo-1508700115892-45ecd05ae2ad?w=400&q=80", 174_000L),
        Track("la_3", "Amber Echoes", "Luna Echo", "https://images.unsplash.com/photo-1446057032654-9d8885db76c6?w=400&q=80", 210_000L),
        Track("la_4", "Coral Horizon", "Tidepool", "https://images.unsplash.com/photo-1460723237483-7a6dc9d0b212?w=400&q=80", 185_000L),
        Track("la_5", "Slow Grooves", "Velvet Needle", "https://images.unsplash.com/photo-1510915361894-db8b60106cb1?w=400&q=80", 232_000L),
        Track("la_6", "Rain on Glass", "Dusk Ensemble", "https://images.unsplash.com/photo-1505740420928-5e560c06d30e?w=400&q=80", 160_000L)
    )
}
