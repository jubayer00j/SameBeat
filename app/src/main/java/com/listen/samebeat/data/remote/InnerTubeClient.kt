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
import java.util.Locale
import java.util.concurrent.TimeUnit

data class DiscoverCatalog(
    val likedSongs: List<Track>,
    val playlists: List<PlaylistSummary>,
    val listenAgain: List<Track>,
    val isFromYouTubeMusic: Boolean
)

/**
 * Strictly private per-user YouTube Music InnerTube client.
 * Reads encrypted local cookies from [SecureCookieStore] and computes exact
 * SAPISIDHASH authorization headers to browse:
 *   - Liked songs: FEmusic_liked_videos
 *   - User playlists: FEmusic_library_playlists
 *   - History / Listen again: FEmusic_history
 * Never uploads cookies or personal library data to Firebase.
 */
class InnerTubeClient(
    private val cookieStore: SecureCookieStore,
    private val likedSongDao: LikedSongDao,
    private val listenAgainDao: ListenAgainDao
) {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun syncYouTubeMusicLibrary(): Result<DiscoverCatalog> = withContext(Dispatchers.IO) {
        val creds = cookieStore.getCredentials()
            ?: return@withContext Result.success(
                DiscoverCatalog(emptyList(), emptyList(), emptyList(), isFromYouTubeMusic = false)
            )

        try {
            val liked = browseTracks("FEmusic_liked_videos", creds.rawCookieHeader, creds.sapisid)
            val playlists = browsePlaylists(creds.rawCookieHeader, creds.sapisid)
            val history = browseTracks("FEmusic_history", creds.rawCookieHeader, creds.sapisid)

            if (liked.isNotEmpty()) {
                likedSongDao.clearAll()
                likedSongDao.upsertAll(
                    liked.map { LikedSongEntity(it.id, it.title, it.artist, it.thumbUrl, it.durationMs) }
                )
            }
            if (history.isNotEmpty()) {
                listenAgainDao.upsertAll(
                    history.take(24).map { ListenAgainEntity(it.id, it.title, it.artist, it.thumbUrl, it.durationMs) }
                )
            }

            Result.success(
                DiscoverCatalog(
                    likedSongs = liked,
                    playlists = playlists,
                    listenAgain = history,
                    isFromYouTubeMusic = true
                )
            )
        } catch (e: AuthExpiredException) {
            cookieStore.markExpired()
            Result.failure(e)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun fetchPlaylistTracks(browseId: String): Result<List<Track>> = withContext(Dispatchers.IO) {
        val creds = cookieStore.getCredentials()
            ?: return@withContext Result.failure(AuthExpiredException("Connect YouTube Music to open playlists."))
        try {
            val tracks = browseTracks(browseId, creds.rawCookieHeader, creds.sapisid)
            Result.success(tracks)
        } catch (e: AuthExpiredException) {
            cookieStore.markExpired()
            Result.failure(e)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun searchSongs(query: String): Result<List<Track>> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isEmpty()) return@withContext Result.success(emptyList())

        val creds = cookieStore.getCredentials()
        val payload = JsonObject().apply {
            add("context", buildInnerTubeContext())
            addProperty("query", clean)
            // Song filter parameter on YouTube Music InnerTube search
            addProperty("params", "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D")
        }

        try {
            val responseJson = postInnerTube(
                endpoint = "https://music.youtube.com/youtubei/v1/search?prettyPrint=false",
                payload = payload,
                cookieHeader = creds?.rawCookieHeader,
                sapisid = creds?.sapisid,
                requireAuthenticated = false
            )
            Result.success(extractTracksFromJson(responseJson).distinctBy { it.id })
        } catch (e: AuthExpiredException) {
            cookieStore.markExpired()
            Result.failure(e)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun browseTracks(browseId: String, cookieHeader: String, sapisid: String): List<Track> {
        val payload = JsonObject().apply {
            add("context", buildInnerTubeContext())
            addProperty("browseId", browseId)
        }
        val json = postInnerTube(
            endpoint = "https://music.youtube.com/youtubei/v1/browse?prettyPrint=false",
            payload = payload,
            cookieHeader = cookieHeader,
            sapisid = sapisid,
            requireAuthenticated = true
        )
        return extractTracksFromJson(json).distinctBy { it.id }
    }

    private fun browsePlaylists(cookieHeader: String, sapisid: String): List<PlaylistSummary> {
        val payload = JsonObject().apply {
            add("context", buildInnerTubeContext())
            addProperty("browseId", "FEmusic_library_playlists")
        }
        val json = postInnerTube(
            endpoint = "https://music.youtube.com/youtubei/v1/browse?prettyPrint=false",
            payload = payload,
            cookieHeader = cookieHeader,
            sapisid = sapisid,
            requireAuthenticated = true
        )
        return extractPlaylistsFromJson(json).distinctBy { it.id }
    }

    private fun postInnerTube(
        endpoint: String,
        payload: JsonObject,
        cookieHeader: String?,
        sapisid: String?,
        requireAuthenticated: Boolean
    ): JsonObject {
        val requestBuilder = Request.Builder()
            .url(endpoint)
            .post(payload.toString().toRequestBody(jsonMediaType))
            .header("User-Agent", WEB_USER_AGENT)
            .header("Accept", "*/*")
            .header("Accept-Language", "${Locale.getDefault().language},en;q=0.9")
            .header("Origin", ORIGIN)
            .header("X-Origin", ORIGIN)
            .header("Referer", "$ORIGIN/")
            .header("X-Goog-AuthUser", "0")
            .header("X-YouTube-Client-Name", "67")
            .header("X-YouTube-Client-Version", CLIENT_VERSION)

        if (!cookieHeader.isNullOrBlank() && !sapisid.isNullOrBlank()) {
            requestBuilder
                .header("Cookie", cookieHeader)
                .header("Authorization", buildSapisidHashHeader(sapisid))
        }

        httpClient.newCall(requestBuilder.build()).execute().use { response ->
            val bodyStr = response.body?.string().orEmpty()
            if (response.code == 401 || response.code == 403) {
                throw AuthExpiredException("YouTube Music session expired (HTTP ${response.code}). Tap Reconnect.")
            }
            if (!response.isSuccessful) {
                throw IllegalStateException("YouTube Music request failed (HTTP ${response.code}).")
            }
            val parsed = runCatching { JsonParser.parseString(bodyStr).asJsonObject }
                .getOrElse { throw IllegalStateException("Invalid response received from YouTube Music.") }

            val errorObj = parsed.getAsJsonObject("error")
            if (errorObj != null) {
                val status = errorObj.get("status")?.asString.orEmpty()
                val code = errorObj.get("code")?.asInt ?: 0
                if (code == 401 || code == 403 || status == "UNAUTHENTICATED" || status == "PERMISSION_DENIED") {
                    throw AuthExpiredException("YouTube Music authentication expired. Tap Reconnect.")
                }
                val msg = errorObj.get("message")?.asString ?: "YouTube Music error ($status)"
                throw IllegalStateException(msg)
            }

            if (requireAuthenticated && isLoggedOutResponse(parsed)) {
                throw AuthExpiredException("YouTube Music sign-in session expired. Tap Reconnect.")
            }

            return parsed
        }
    }

    private fun isLoggedOutResponse(json: JsonObject): Boolean {
        var loggedOut = false
        val serviceParams = json.getAsJsonObject("responseContext")
            ?.getAsJsonArray("serviceTrackingParams")
        serviceParams?.forEach { serviceEl ->
            val params = serviceEl.asJsonObject.getAsJsonArray("params") ?: return@forEach
            params.forEach { p ->
                val obj = p.asJsonObject
                val key = obj.get("key")?.asString
                val value = obj.get("value")?.asString
                if (key == "logged_in" && value == "0") {
                    loggedOut = true
                }
            }
        }
        return loggedOut
    }

    private fun buildInnerTubeContext(): JsonObject {
        val locale = Locale.getDefault()
        val hl = locale.language.ifBlank { "en" }
        val gl = locale.country.ifBlank { "US" }
        return JsonObject().apply {
            add("client", JsonObject().apply {
                addProperty("clientName", "WEB_REMIX")
                addProperty("clientVersion", CLIENT_VERSION)
                addProperty("hl", hl)
                addProperty("gl", gl)
            })
        }
    }

    private fun extractTracksFromJson(root: JsonElement): List<Track> {
        val results = mutableListOf<Track>()
        walkJson(root) { obj ->
            obj.getAsJsonObject("musicResponsiveListItemRenderer")?.let { item ->
                parseResponsiveTrack(item)?.let { results.add(it) }
            }
            obj.getAsJsonObject("musicTwoRowItemRenderer")?.let { item ->
                parseTwoRowTrack(item)?.let { results.add(it) }
            }
        }
        return results
    }

    private fun extractPlaylistsFromJson(root: JsonElement): List<PlaylistSummary> {
        val results = mutableListOf<PlaylistSummary>()
        walkJson(root) { obj ->
            obj.getAsJsonObject("musicTwoRowItemRenderer")?.let { twoRow ->
                val browseId = twoRow.getAsJsonObject("navigationEndpoint")
                    ?.getAsJsonObject("browseEndpoint")
                    ?.get("browseId")?.asString ?: return@let
                if (!browseId.startsWith("VL") && !browseId.startsWith("FE") && !browseId.startsWith("MPRE")) return@let
                if (browseId == "FEmusic_library_playlists") return@let
                val title = readRunsText(twoRow.getAsJsonObject("title")) ?: return@let
                val subtitle = readRunsText(twoRow.getAsJsonObject("subtitle")).orEmpty()
                val thumb = readThumbnailUrl(twoRow)
                val count = Regex("(\\d+)").find(subtitle)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                results.add(PlaylistSummary(id = browseId, title = title, trackCount = count, thumbUrl = thumb))
            }
            obj.getAsJsonObject("musicResponsiveListItemRenderer")?.let { row ->
                val browseId = row.getAsJsonObject("navigationEndpoint")
                    ?.getAsJsonObject("browseEndpoint")
                    ?.get("browseId")?.asString ?: return@let
                if (!browseId.startsWith("VL") && !browseId.startsWith("FE")) return@let
                val flexColumns = row.getAsJsonArray("flexColumns") ?: return@let
                val title = flexColumns.getOrNull(0)?.asJsonObject
                    ?.getAsJsonObject("musicResponsiveListItemFlexColumnRenderer")
                    ?.getAsJsonObject("text")?.let { readRunsText(it) } ?: return@let
                val subtitle = flexColumns.getOrNull(1)?.asJsonObject
                    ?.getAsJsonObject("musicResponsiveListItemFlexColumnRenderer")
                    ?.getAsJsonObject("text")?.let { readRunsText(it) }.orEmpty()
                val thumb = readThumbnailUrl(row)
                val count = Regex("(\\d+)").find(subtitle)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                results.add(PlaylistSummary(id = browseId, title = title, trackCount = count, thumbUrl = thumb))
            }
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
            ?: item.getAsJsonArray("flexColumns")?.getOrNull(0)?.asJsonObject
                ?.getAsJsonObject("musicResponsiveListItemFlexColumnRenderer")
                ?.getAsJsonObject("text")
                ?.getAsJsonArray("runs")?.getOrNull(0)?.asJsonObject
                ?.getAsJsonObject("navigationEndpoint")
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
        val artist = parts.firstOrNull {
            !it.contains(":") && !it.equals("Song", true) && !it.equals("Video", true) && !it.endsWith("plays", true)
        } ?: "YouTube Music"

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
            durationMs = 210_000L
        )
    }

    private fun readRunsText(obj: JsonObject?): String? {
        val runs = obj?.getAsJsonArray("runs") ?: return null
        return buildString {
            runs.forEach { el ->
                if (el.isJsonObject) {
                    el.asJsonObject.get("text")?.asString?.let { append(it) }
                }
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
        private const val CLIENT_VERSION = "1.20260401.01.00"
        private const val WEB_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36"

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
