package com.listen.samebeat.data.remote

import android.util.Log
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
    val isFromYouTubeMusic: Boolean,
    val sectionErrors: Map<String, String> = emptyMap(),
    val authExpired: Boolean = false
)

/**
 * Strictly private per-user YouTube Music InnerTube client.
 *
 * Fixes:
 *  - Dynamically fetches current INNERTUBE_CLIENT_VERSION and VISITOR_DATA from music.youtube.com
 *    so X-YouTube-Client-Version always matches context.client.clientVersion.
 *  - Sends all required WEB_REMIX headers (Content-Type: application/json, Origin, X-Origin,
 *    X-YouTube-Client-Name: 67, X-YouTube-Client-Version, X-Goog-AuthUser: 0, X-Goog-Visitor-Id,
 *    Authorization: SAPISIDHASH ..., and full Cookie header).
 *  - Fails each library section independently (Liked songs, Playlists, Listen again) so one
 *    bad browse call never wipes already-loaded sections or triggers a blocking banner.
 *  - Parses and surfaces exact failing browseId + JSON error message on HTTP 400+.
 */
class InnerTubeClient(
    private val cookieStore: SecureCookieStore,
    private val likedSongDao: LikedSongDao,
    private val listenAgainDao: ListenAgainDao
) {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    @Volatile
    private var cachedClientVersion: String = FALLBACK_CLIENT_VERSION

    @Volatile
    private var cachedVisitorData: String? = null

    @Volatile
    private var lastBootstrapMs: Long = 0L

    suspend fun syncYouTubeMusicLibrary(): Result<DiscoverCatalog> = withContext(Dispatchers.IO) {
        val creds = cookieStore.getCredentials()
            ?: return@withContext Result.success(
                DiscoverCatalog(emptyList(), emptyList(), emptyList(), isFromYouTubeMusic = false)
            )

        // Ensure fresh dynamic WEB_REMIX clientVersion + visitorData from music.youtube.com HTML
        ensureWebRemixBootstrap(creds.rawCookieHeader)

        val sectionErrors = linkedMapOf<String, String>()
        var authExpired = false

        // 1. Liked songs (independent)
        val liked: List<Track> = runCatching {
            browseTracks("FEmusic_liked_videos", creds.rawCookieHeader, creds.sapisid)
        }.onFailure { err ->
            Log.w(TAG, "Liked songs sync failed: ${err.message}", err)
            if (err is AuthExpiredException) authExpired = true
            else sectionErrors["liked"] = err.message ?: "Liked songs failed"
        }.getOrDefault(emptyList())

        // 2. User playlists (independent, with fallback browseId if FEmusic_library_playlists returns 400)
        val playlists: List<PlaylistSummary> = runCatching {
            browsePlaylists("FEmusic_library_playlists", creds.rawCookieHeader, creds.sapisid)
        }.recoverCatching { firstErr ->
            if (firstErr is AuthExpiredException) throw firstErr
            Log.w(TAG, "FEmusic_library_playlists failed (${firstErr.message}); trying FEmusic_liked_playlists")
            browsePlaylists("FEmusic_liked_playlists", creds.rawCookieHeader, creds.sapisid)
        }.onFailure { err ->
            Log.w(TAG, "Playlists sync failed: ${err.message}", err)
            if (err is AuthExpiredException) authExpired = true
            else sectionErrors["playlists"] = err.message ?: "Playlists failed"
        }.getOrDefault(emptyList())

        // 3. History / Listen again (independent, with fallback to FEmusic_home if FEmusic_history fails)
        val history: List<Track> = runCatching {
            browseTracks("FEmusic_history", creds.rawCookieHeader, creds.sapisid)
        }.recoverCatching { firstErr ->
            if (firstErr is AuthExpiredException) throw firstErr
            Log.w(TAG, "FEmusic_history failed (${firstErr.message}); trying FEmusic_home")
            browseTracks("FEmusic_home", creds.rawCookieHeader, creds.sapisid)
        }.onFailure { err ->
            Log.w(TAG, "History sync failed: ${err.message}", err)
            if (err is AuthExpiredException) authExpired = true
            else sectionErrors["history"] = err.message ?: "Listen again failed"
        }.getOrDefault(emptyList())

        if (liked.isNotEmpty()) {
            runCatching {
                likedSongDao.clearAll()
                likedSongDao.upsertAll(
                    liked.map { LikedSongEntity(it.id, it.title, it.artist, it.thumbUrl, it.durationMs) }
                )
            }
        }
        if (history.isNotEmpty()) {
            runCatching {
                listenAgainDao.upsertAll(
                    history.take(24).map { ListenAgainEntity(it.id, it.title, it.artist, it.thumbUrl, it.durationMs) }
                )
            }
        }

        val loadedAnything = liked.isNotEmpty() || playlists.isNotEmpty() || history.isNotEmpty()
        if (authExpired && !loadedAnything) {
            cookieStore.markExpired()
            return@withContext Result.failure(
                AuthExpiredException("YouTube Music session expired. Tap Reconnect.")
            )
        }

        Result.success(
            DiscoverCatalog(
                likedSongs = liked,
                playlists = playlists,
                listenAgain = history,
                isFromYouTubeMusic = true,
                sectionErrors = sectionErrors,
                authExpired = authExpired && !loadedAnything
            )
        )
    }

    suspend fun fetchPlaylistTracks(browseId: String): Result<List<Track>> = withContext(Dispatchers.IO) {
        val creds = cookieStore.getCredentials()
            ?: return@withContext Result.failure(AuthExpiredException("Connect YouTube Music to open playlists."))
        ensureWebRemixBootstrap(creds.rawCookieHeader)
        try {
            val normalizedBrowseId = normalizePlaylistBrowseId(browseId)
            var tracks = browseTracksWithContinuations(normalizedBrowseId, creds.rawCookieHeader, creds.sapisid)
            // Fallback for Liked Music if VLLM returns empty
            if (tracks.isEmpty() && (browseId == "VLLM" || browseId == "LM")) {
                tracks = browseTracksWithContinuations("FEmusic_liked_videos", creds.rawCookieHeader, creds.sapisid)
            }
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
        ensureWebRemixBootstrap(creds?.rawCookieHeader)

        val payload = JsonObject().apply {
            add("context", buildInnerTubeContext())
            addProperty("query", clean)
            addProperty("params", "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D")
        }

        try {
            val responseJson = postInnerTube(
                endpoint = "https://music.youtube.com/youtubei/v1/search?prettyPrint=false",
                operationLabel = "search($clean)",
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

    /**
     * Fetches related / up-next radio tracks for [videoId] via InnerTube `/youtubei/v1/next`
     * (`RDAMVM<videoId>`), working both signed-in and anonymously for Solo Autoplay.
     */
    suspend fun fetchRelatedTracks(videoId: String): Result<List<Track>> = withContext(Dispatchers.IO) {
        val cleanId = videoId.trim()
        if (cleanId.isEmpty()) return@withContext Result.success(emptyList())

        val creds = cookieStore.getCredentials()
        ensureWebRemixBootstrap(creds?.rawCookieHeader)

        val payload = JsonObject().apply {
            add("context", buildInnerTubeContext())
            addProperty("videoId", cleanId)
            addProperty("playlistId", "RDAMVM$cleanId")
            addProperty("isAudioOnly", true)
            addProperty("enablePersistentPlaylistPanel", true)
            addProperty("tunerSettingValue", "AUTOMIX_SETTING_NORMAL")
        }

        try {
            val responseJson = postInnerTube(
                endpoint = "https://music.youtube.com/youtubei/v1/next?prettyPrint=false",
                operationLabel = "next($cleanId)",
                payload = payload,
                cookieHeader = creds?.rawCookieHeader,
                sapisid = creds?.sapisid,
                requireAuthenticated = false
            )
            val panelTracks = extractPlaylistPanelTracks(responseJson)
            val combined = (panelTracks + extractTracksFromJson(responseJson))
                .filter { it.id.isNotBlank() && it.id != cleanId }
                .distinctBy { it.id }
            Result.success(combined)
        } catch (e: AuthExpiredException) {
            cookieStore.markExpired()
            Result.failure(e)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Fetches music.youtube.com HTML once per hour to keep INNERTUBE_CLIENT_VERSION and VISITOR_DATA
     * completely up-to-date for WEB_REMIX calls (prevents HTTP 400 invalid client version errors).
     */
    private fun ensureWebRemixBootstrap(cookieHeader: String?) {
        val now = System.currentTimeMillis()
        if (now - lastBootstrapMs < 60 * 60 * 1000L && !cachedVisitorData.isNullOrBlank()) return
        runCatching {
            val reqBuilder = Request.Builder()
                .url("$ORIGIN/")
                .get()
                .header("User-Agent", WEB_USER_AGENT)
                .header("Accept-Language", "${Locale.getDefault().language},en;q=0.9")
            if (!cookieHeader.isNullOrBlank()) {
                reqBuilder.header("Cookie", cookieHeader)
            }
            httpClient.newCall(reqBuilder.build()).execute().use { response ->
                val html = response.body?.string().orEmpty()
                if (html.isNotEmpty()) {
                    CLIENT_VERSION_REGEX.find(html)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }?.let {
                        cachedClientVersion = it
                    }
                    VISITOR_DATA_REGEX.find(html)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }?.let {
                        cachedVisitorData = it
                    }
                    lastBootstrapMs = now
                    Log.d(TAG, "Bootstrapped WEB_REMIX clientVersion=$cachedClientVersion hasVisitor=${!cachedVisitorData.isNullOrBlank()}")
                }
            }
        }
    }

    private fun browseTracks(browseId: String, cookieHeader: String, sapisid: String): List<Track> {
        val payload = JsonObject().apply {
            add("context", buildInnerTubeContext())
            addProperty("browseId", browseId)
        }
        val json = postInnerTube(
            endpoint = "https://music.youtube.com/youtubei/v1/browse?prettyPrint=false",
            operationLabel = browseId,
            payload = payload,
            cookieHeader = cookieHeader,
            sapisid = sapisid,
            requireAuthenticated = true
        )
        return extractTracksFromJson(json).distinctBy { it.id }
    }

    /**
     * Loads a playlist's first page plus any InnerTube `continuation` pages (up to [MAX_PLAYLIST_PAGES])
     * so long playlists display all tracks cleanly without failing if a trailing continuation fails.
     */
    private fun browseTracksWithContinuations(
        browseId: String,
        cookieHeader: String,
        sapisid: String
    ): List<Track> {
        val initialPayload = JsonObject().apply {
            add("context", buildInnerTubeContext())
            addProperty("browseId", browseId)
        }
        val firstJson = postInnerTube(
            endpoint = "https://music.youtube.com/youtubei/v1/browse?prettyPrint=false",
            operationLabel = browseId,
            payload = initialPayload,
            cookieHeader = cookieHeader,
            sapisid = sapisid,
            requireAuthenticated = true
        )

        val collected = LinkedHashMap<String, Track>()
        extractTracksFromJson(firstJson).forEach { collected.putIfAbsent(it.id, it) }

        val seenTokens = HashSet<String>()
        var nextToken = extractContinuationToken(firstJson)
        var page = 1

        while (!nextToken.isNullOrBlank() && page < MAX_PLAYLIST_PAGES && seenTokens.add(nextToken)) {
            val contPayload = JsonObject().apply {
                add("context", buildInnerTubeContext())
                addProperty("continuation", nextToken)
            }
            val contJson = runCatching {
                postInnerTube(
                    endpoint = "https://music.youtube.com/youtubei/v1/browse?prettyPrint=false&ctoken=$nextToken&continuation=$nextToken&type=next",
                    operationLabel = "$browseId#p$page",
                    payload = contPayload,
                    cookieHeader = cookieHeader,
                    sapisid = sapisid,
                    requireAuthenticated = true
                )
            }.onFailure { err ->
                Log.w(TAG, "Playlist continuation page $page failed for $browseId: ${err.message}")
            }.getOrNull() ?: break

            val beforeSize = collected.size
            extractTracksFromJson(contJson).forEach { collected.putIfAbsent(it.id, it) }
            nextToken = extractContinuationToken(contJson)
            page += 1
            if (collected.size == beforeSize) break
        }

        return collected.values.toList()
    }

    private fun browsePlaylists(browseId: String, cookieHeader: String, sapisid: String): List<PlaylistSummary> {
        val payload = JsonObject().apply {
            add("context", buildInnerTubeContext())
            addProperty("browseId", browseId)
        }
        val json = postInnerTube(
            endpoint = "https://music.youtube.com/youtubei/v1/browse?prettyPrint=false",
            operationLabel = browseId,
            payload = payload,
            cookieHeader = cookieHeader,
            sapisid = sapisid,
            requireAuthenticated = true
        )
        return extractPlaylistsFromJson(json).distinctBy { it.id }
    }

    private fun postInnerTube(
        endpoint: String,
        operationLabel: String,
        payload: JsonObject,
        cookieHeader: String?,
        sapisid: String?,
        requireAuthenticated: Boolean
    ): JsonObject {
        val activeClientVersion = cachedClientVersion
        val visitor = cachedVisitorData

        val requestBuilder = Request.Builder()
            .url(endpoint)
            .post(payload.toString().toRequestBody(jsonMediaType))
            .header("Content-Type", "application/json")
            .header("User-Agent", WEB_USER_AGENT)
            .header("Accept", "*/*")
            .header("Accept-Language", "${Locale.getDefault().language},en;q=0.9")
            .header("Origin", ORIGIN)
            .header("X-Origin", ORIGIN)
            .header("Referer", "$ORIGIN/")
            .header("X-YouTube-Client-Name", "67")
            .header("X-YouTube-Client-Version", activeClientVersion)
            .header("X-Goog-AuthUser", "0")

        if (!visitor.isNullOrBlank()) {
            requestBuilder.header("X-Goog-Visitor-Id", visitor)
        }
        if (!cookieHeader.isNullOrBlank() && !sapisid.isNullOrBlank()) {
            requestBuilder
                .header("Cookie", cookieHeader)
                .header("Authorization", buildSapisidHashHeader(sapisid))
        }

        httpClient.newCall(requestBuilder.build()).execute().use { response ->
            val bodyStr = response.body?.string().orEmpty()
            val parsedErrorMsg = extractErrorMessage(bodyStr)

            if (response.code == 401 || response.code == 403) {
                val detail = "[$operationLabel] HTTP ${response.code}: ${parsedErrorMsg ?: "Session expired"}"
                Log.w(TAG, detail)
                throw AuthExpiredException(detail)
            }
            if (!response.isSuccessful) {
                val detail = "[$operationLabel] HTTP ${response.code}: ${parsedErrorMsg ?: bodyStr.take(180)}"
                Log.w(TAG, detail)
                throw InnerTubeBrowseException(operationLabel, response.code, parsedErrorMsg ?: "HTTP ${response.code}")
            }

            val parsed = runCatching { JsonParser.parseString(bodyStr).asJsonObject }
                .getOrElse { throw IllegalStateException("[$operationLabel] Invalid JSON from YouTube Music.") }

            // Refresh visitorData if InnerTube returned a fresher one
            parsed.getAsJsonObject("responseContext")?.get("visitorData")?.asString?.takeIf { it.isNotBlank() }?.let {
                cachedVisitorData = it
            }

            val errorObj = parsed.getAsJsonObject("error")
            if (errorObj != null) {
                val status = errorObj.get("status")?.asString.orEmpty()
                val code = errorObj.get("code")?.asInt ?: 0
                val msg = errorObj.get("message")?.asString ?: status
                if (code == 401 || code == 403 || status == "UNAUTHENTICATED" || status == "PERMISSION_DENIED") {
                    throw AuthExpiredException("[$operationLabel] $msg")
                }
                throw InnerTubeBrowseException(operationLabel, code, msg)
            }

            if (requireAuthenticated && isLoggedOutResponse(parsed)) {
                throw AuthExpiredException("[$operationLabel] YouTube Music session logged out. Tap Reconnect.")
            }

            return parsed
        }
    }

    private fun extractErrorMessage(bodyStr: String): String? {
        if (bodyStr.isBlank()) return null
        return runCatching {
            val obj = JsonParser.parseString(bodyStr).asJsonObject
            val err = obj.getAsJsonObject("error") ?: return null
            val status = err.get("status")?.asString
            val message = err.get("message")?.asString
            listOfNotNull(status, message).joinToString(" - ").takeIf { it.isNotBlank() }
        }.getOrNull()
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
                addProperty("clientVersion", cachedClientVersion)
                addProperty("hl", hl)
                addProperty("gl", gl)
                cachedVisitorData?.takeIf { it.isNotBlank() }?.let {
                    addProperty("visitorData", it)
                }
            })
        }
    }

    private fun extractPlaylistPanelTracks(root: JsonElement): List<Track> {
        val results = mutableListOf<Track>()
        walkJson(root) { obj ->
            obj.getAsJsonObject("playlistPanelVideoRenderer")?.let { item ->
                parsePlaylistPanelTrack(item)?.let { results.add(it) }
            }
        }
        return results
    }

    private fun parsePlaylistPanelTrack(item: JsonObject): Track? {
        val videoId = item.get("videoId")?.asString?.takeIf { it.isNotBlank() } ?: return null
        val title = readRunsText(item.getAsJsonObject("title"))?.takeIf { it.isNotBlank() } ?: return null
        val rawArtist = readRunsText(item.getAsJsonObject("longBylineText"))
            ?: readRunsText(item.getAsJsonObject("shortBylineText"))
            ?: ""
        val artist = rawArtist.split("•").firstOrNull()?.trim().orEmpty().ifBlank { "YouTube Music" }
        val durationText = readRunsText(item.getAsJsonObject("lengthText"))
        val durationMs = parseDurationMs(durationText)
        val thumb = readThumbnailUrl(item)
        return Track(
            id = videoId,
            title = title,
            artist = artist,
            thumbUrl = thumb,
            durationMs = durationMs
        )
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
                if (browseId == "FEmusic_library_playlists" || browseId == "FEmusic_liked_playlists") return@let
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
            durationMs = durationMs.coerceAtLeast(0L)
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
            durationMs = 0L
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

    class InnerTubeBrowseException(
        val browseId: String,
        val httpCode: Int,
        val detail: String
    ) : Exception("[$browseId] HTTP $httpCode: $detail")

    companion object {
        private const val TAG = "SameBeatInnerTube"
        private const val ORIGIN = "https://music.youtube.com"
        private const val FALLBACK_CLIENT_VERSION = "1.20250317.01.00"
        private const val MAX_PLAYLIST_PAGES = 10
        private const val WEB_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36"

        private val CLIENT_VERSION_REGEX = Regex(""""INNERTUBE_CLIENT_VERSION"\s*:\s*"([^"]+)"""")
        private val VISITOR_DATA_REGEX = Regex(""""VISITOR_DATA"\s*:\s*"([^"]+)"""")

        fun normalizePlaylistBrowseId(rawBrowseId: String): String {
            val clean = rawBrowseId.trim()
            return when {
                clean.equals("LM", ignoreCase = true) -> "FEmusic_liked_videos"
                clean.startsWith("PL") || clean.startsWith("RD") || clean.startsWith("OL") -> "VL$clean"
                else -> clean
            }
        }

        /**
         * Extracts the next InnerTube pagination continuation token from either legacy
         * `nextContinuationData.continuation` or modern `continuationItemRenderer.continuationEndpoint.continuationCommand.token`.
         */
        fun extractContinuationToken(root: JsonElement): String? {
            var found: String? = null
            fun search(el: JsonElement) {
                if (found != null) return
                when {
                    el.isJsonObject -> {
                        val obj = el.asJsonObject
                        obj.getAsJsonObject("nextContinuationData")
                            ?.get("continuation")?.asString
                            ?.takeIf { it.isNotBlank() }
                            ?.let { found = it; return }
                        obj.getAsJsonObject("continuationItemRenderer")
                            ?.getAsJsonObject("continuationEndpoint")
                            ?.getAsJsonObject("continuationCommand")
                            ?.get("token")?.asString
                            ?.takeIf { it.isNotBlank() }
                            ?.let { found = it; return }
                        obj.entrySet().forEach { (_, v) ->
                            if (found == null) search(v)
                        }
                    }
                    el.isJsonArray -> {
                        el.asJsonArray.forEach { child ->
                            if (found == null) search(child)
                        }
                    }
                }
            }
            search(root)
            return found
        }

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
