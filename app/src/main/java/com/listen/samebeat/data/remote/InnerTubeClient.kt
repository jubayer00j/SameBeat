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
import com.listen.samebeat.data.model.ArtistAlbumItem
import com.listen.samebeat.data.model.ArtistChannelDetails
import com.listen.samebeat.data.model.HomeCardItem
import com.listen.samebeat.data.model.HomeCardKind
import com.listen.samebeat.data.model.HomeFeedData
import com.listen.samebeat.data.model.HomeFeedSection
import com.listen.samebeat.data.model.HomeMoodChip
import com.listen.samebeat.data.model.PlaylistSummary
import com.listen.samebeat.data.model.SimilarArtistItem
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
    val authExpired: Boolean = false,
    val likedSyncComplete: Boolean = true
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

        // 1. Liked songs (independent, paginated across all pages up to MAX_PAGINATION_PAGES)
        val likedFetch: InnerTubePaginationHelper.PaginatedFetchResult<Track> = runCatching {
            val primary = browseTracksPaginated(
                browseId = "FEmusic_liked_videos",
                cookieHeader = creds.rawCookieHeader,
                sapisid = creds.sapisid,
                maxPages = MAX_PAGINATION_PAGES
            )
            if (primary.items.isNotEmpty()) {
                primary
            } else {
                browseTracksPaginated(
                    browseId = "VLLM",
                    cookieHeader = creds.rawCookieHeader,
                    sapisid = creds.sapisid,
                    maxPages = MAX_PAGINATION_PAGES
                )
            }
        }.onFailure { err ->
            Log.w(TAG, "Liked songs sync failed: ${err.message}", err)
            if (err is AuthExpiredException) authExpired = true
            else sectionErrors["liked"] = err.message ?: "Liked songs failed"
        }.getOrDefault(InnerTubePaginationHelper.PaginatedFetchResult(emptyList(), 0, isComplete = false))
        val liked = likedFetch.items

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
                val baseTs = System.currentTimeMillis()
                val entities = liked.mapIndexed { idx, track ->
                    LikedSongEntity(
                        id = track.id,
                        title = track.title,
                        artist = track.artist,
                        thumbUrl = track.thumbUrl,
                        durationMs = track.durationMs,
                        cachedAtMs = baseTs - idx
                    )
                }
                // Only clear & replace local cache when ALL continuation pages completed cleanly;
                // on a partial fetch, upsert fetched pages without wiping older cached likes.
                if (likedFetch.isComplete) {
                    likedSongDao.clearAll()
                }
                likedSongDao.upsertAll(entities)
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
                AuthExpiredException("Music account session expired. Tap Reconnect.")
            )
        }

        Result.success(
            DiscoverCatalog(
                likedSongs = liked,
                playlists = playlists,
                listenAgain = history,
                isFromYouTubeMusic = true,
                sectionErrors = sectionErrors,
                authExpired = authExpired && !loadedAnything,
                likedSyncComplete = likedFetch.isComplete
            )
        )
    }

    /**
     * Fetches the signed-in user's full Liked Songs playlist (`FEmusic_liked_videos` / `VLLM`),
     * following InnerTube continuation tokens across up to [maxPages] pages.
     */
    suspend fun fetchLikedSongs(
        maxPages: Int = MAX_PAGINATION_PAGES
    ): Result<InnerTubePaginationHelper.PaginatedFetchResult<Track>> = withContext(Dispatchers.IO) {
        val creds = cookieStore.getCredentials()
            ?: return@withContext Result.failure(AuthExpiredException("Connect your music account to sync liked songs."))
        ensureWebRemixBootstrap(creds.rawCookieHeader)
        try {
            val primary = browseTracksPaginated("FEmusic_liked_videos", creds.rawCookieHeader, creds.sapisid, maxPages)
            val result = if (primary.items.isNotEmpty()) {
                primary
            } else {
                browseTracksPaginated("VLLM", creds.rawCookieHeader, creds.sapisid, maxPages)
            }
            Result.success(result)
        } catch (e: AuthExpiredException) {
            cookieStore.markExpired()
            Result.failure(e)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun fetchPlaylistTracks(browseId: String): Result<List<Track>> = withContext(Dispatchers.IO) {
        val creds = cookieStore.getCredentials()
            ?: return@withContext Result.failure(AuthExpiredException("Connect your music account to open playlists."))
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

    /**
     * Unfiltered YouTube Music search returning both Artist Channel cards (`UC...`)
     * from `musicCardShelfRenderer` / artist shelves AND matching tracks.
     * Automatically falls back to `searchSongs` if the unfiltered request fails or returns zero tracks.
     * Only fails if BOTH requests fail.
     */
    suspend fun search(query: String): Result<com.listen.samebeat.data.model.SearchResults> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isEmpty()) {
            return@withContext Result.success(com.listen.samebeat.data.model.SearchResults())
        }

        val creds = cookieStore.getCredentials()
        ensureWebRemixBootstrap(creds?.rawCookieHeader)

        val payload = JsonObject().apply {
            add("context", buildInnerTubeContext())
            addProperty("query", clean)
        }

        SearchFallbackCoordinator.executeWithSongsFallback(
            runUnfiltered = {
                try {
                    val responseJson = postInnerTube(
                        endpoint = "https://music.youtube.com/youtubei/v1/search?prettyPrint=false",
                        operationLabel = "searchAll($clean)",
                        payload = payload,
                        cookieHeader = creds?.rawCookieHeader,
                        sapisid = creds?.sapisid,
                        requireAuthenticated = false
                    )
                    Result.success(parseSearchResultsJson(responseJson, query = clean))
                } catch (ce: kotlinx.coroutines.CancellationException) {
                    throw ce
                } catch (e: AuthExpiredException) {
                    cookieStore.markExpired()
                    Result.failure(e)
                } catch (e: Exception) {
                    Result.failure(e)
                }
            },
            runSongsOnly = { searchSongs(clean) }
        )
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
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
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
     * Likes a song on the signed-in user's YouTube Music account (`POST youtubei/v1/like/like`).
     */
    suspend fun likeTrack(videoId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val cleanId = videoId.trim()
        if (cleanId.isEmpty()) return@withContext Result.failure(IllegalArgumentException("Empty videoId"))
        val creds = cookieStore.getCredentials()
            ?: return@withContext Result.failure(AuthExpiredException("Connect your music account in Settings to like songs."))
        ensureWebRemixBootstrap(creds.rawCookieHeader)
        try {
            val payload = buildLikePayload(buildInnerTubeContext(), cleanId)
            postInnerTube(
                endpoint = "https://music.youtube.com/youtubei/v1/like/like?prettyPrint=false",
                operationLabel = "like($cleanId)",
                payload = payload,
                cookieHeader = creds.rawCookieHeader,
                sapisid = creds.sapisid,
                requireAuthenticated = true
            )
            Result.success(Unit)
        } catch (e: AuthExpiredException) {
            cookieStore.markExpired()
            Result.failure(e)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Creates a new YouTube Music playlist via InnerTube `WEB_REMIX` `playlist/create`
     * using the user's private on-device cookies + `SAPISIDHASH`.
     */
    suspend fun createPlaylist(
        title: String,
        description: String = "",
        privacyStatus: com.listen.samebeat.data.model.PlaylistPrivacy = com.listen.samebeat.data.model.PlaylistPrivacy.PRIVATE,
        videoIds: List<String> = emptyList()
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Playlist title cannot be empty"))
        }
        val creds = cookieStore.getCredentials()
            ?: return@withContext Result.failure(AuthExpiredException("Connect your music account in Settings first."))
        ensureWebRemixBootstrap(creds.rawCookieHeader)
        try {
            val payload = buildCreatePlaylistPayload(
                context = buildInnerTubeContext(),
                title = cleanTitle,
                description = description.trim(),
                privacyStatus = privacyStatus,
                videoIds = videoIds
            )
            val responseJson = postInnerTube(
                endpoint = "https://music.youtube.com/youtubei/v1/playlist/create?prettyPrint=false",
                operationLabel = "playlist/create($cleanTitle)",
                payload = payload,
                cookieHeader = creds.rawCookieHeader,
                sapisid = creds.sapisid,
                requireAuthenticated = true
            )
            val playlistId = parseCreatePlaylistResponse(responseJson)
                ?: return@withContext Result.failure(
                    IllegalStateException("Music library did not return a playlist ID.")
                )
            Result.success(playlistId)
        } catch (e: AuthExpiredException) {
            cookieStore.markExpired()
            Result.failure(e)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Fetches ALL of the signed-in user's subscribed / library artists via InnerTube `WEB_REMIX`
     * (`FEmusic_library_corpus_artists` -> `FEmusic_library_corpus_track_artists` -> `FEmusic_liked_artists`),
     * following InnerTube continuation tokens across up to [maxPages] pages.
     */
    suspend fun fetchSubscribedArtistsPaginated(
        maxPages: Int = MAX_PAGINATION_PAGES
    ): Result<InnerTubePaginationHelper.PaginatedFetchResult<SimilarArtistItem>> = withContext(Dispatchers.IO) {
        val creds = cookieStore.getCredentials()
            ?: return@withContext Result.success(
                InnerTubePaginationHelper.PaginatedFetchResult(emptyList(), 0, isComplete = false)
            )
        ensureWebRemixBootstrap(creds.rawCookieHeader)

        val browseIds = listOf(
            "FEmusic_library_corpus_artists",
            "FEmusic_library_corpus_track_artists",
            "FEmusic_liked_artists"
        )
        var lastError: Exception? = null
        var anySucceeded = false
        for (browseId in browseIds) {
            try {
                val pageResult = InnerTubePaginationHelper.paginate(
                    maxPages = maxPages,
                    maxItems = MAX_PAGINATION_ITEMS,
                    fetchInitial = {
                        val payload = buildBrowsePayload(buildInnerTubeContext(), browseId)
                        postInnerTube(
                            endpoint = "https://music.youtube.com/youtubei/v1/browse?prettyPrint=false",
                            operationLabel = "browse($browseId)",
                            payload = payload,
                            cookieHeader = creds.rawCookieHeader,
                            sapisid = creds.sapisid,
                            requireAuthenticated = true
                        )
                    },
                    fetchContinuation = { token, pageIndex ->
                        postBrowseContinuation(
                            browseId = browseId,
                            continuationToken = token,
                            pageIndex = pageIndex,
                            cookieHeader = creds.rawCookieHeader,
                            sapisid = creds.sapisid
                        )
                    },
                    extractItems = { json -> parseLibraryArtistsJson(json) },
                    extractNextToken = { json -> extractContinuationToken(json) },
                    keyOf = { it.channelId }
                )
                anySucceeded = true
                if (pageResult.items.isNotEmpty()) {
                    return@withContext Result.success(pageResult)
                }
            } catch (e: AuthExpiredException) {
                cookieStore.markExpired()
                return@withContext Result.failure(e)
            } catch (e: Exception) {
                lastError = e
            }
        }
        if (lastError != null && !anySucceeded) {
            Result.failure(lastError)
        } else {
            Result.success(InnerTubePaginationHelper.PaginatedFetchResult(emptyList(), 1, isComplete = anySucceeded))
        }
    }

    suspend fun fetchSubscribedArtists(): Result<List<SimilarArtistItem>> =
        fetchSubscribedArtistsPaginated().map { it.items }

    /**
     * Removes a like on the signed-in user's YouTube Music account (`POST youtubei/v1/like/removelike`).
     */
    suspend fun unlikeTrack(videoId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val cleanId = videoId.trim()
        if (cleanId.isEmpty()) return@withContext Result.failure(IllegalArgumentException("Empty videoId"))
        val creds = cookieStore.getCredentials()
            ?: return@withContext Result.failure(AuthExpiredException("Connect your music account in Settings to unlike songs."))
        ensureWebRemixBootstrap(creds.rawCookieHeader)
        try {
            val payload = buildLikePayload(buildInnerTubeContext(), cleanId)
            postInnerTube(
                endpoint = "https://music.youtube.com/youtubei/v1/like/removelike?prettyPrint=false",
                operationLabel = "removelike($cleanId)",
                payload = payload,
                cookieHeader = creds.rawCookieHeader,
                sapisid = creds.sapisid,
                requireAuthenticated = true
            )
            Result.success(Unit)
        } catch (e: AuthExpiredException) {
            cookieStore.markExpired()
            Result.failure(e)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Fetches an Artist Channel page (`UC...` browseId) including avatar/banner, subscriber text,
     * subscription state, Top songs, Albums, Singles, and Similar artists.
     */
    suspend fun getArtistChannel(channelId: String): Result<ArtistChannelDetails> = withContext(Dispatchers.IO) {
        val cleanId = channelId.trim()
        if (!cleanId.startsWith("UC")) {
            return@withContext Result.failure(IllegalArgumentException("Invalid artist channel ID"))
        }
        val creds = cookieStore.getCredentials()
        ensureWebRemixBootstrap(creds?.rawCookieHeader)
        try {
            val payload = buildBrowsePayload(buildInnerTubeContext(), cleanId)
            val json = postInnerTube(
                endpoint = "https://music.youtube.com/youtubei/v1/browse?prettyPrint=false",
                operationLabel = cleanId,
                payload = payload,
                cookieHeader = creds?.rawCookieHeader,
                sapisid = creds?.sapisid,
                requireAuthenticated = false
            )
            Result.success(parseArtistChannelJson(cleanId, json))
        } catch (e: AuthExpiredException) {
            cookieStore.markExpired()
            Result.failure(e)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Fetches the personalized YouTube Music Home Feed (`browseId = "FEmusic_home"`),
     * optionally filtered by a mood chip's [params] token.
     */
    suspend fun getHomeFeed(params: String? = null): Result<HomeFeedData> = withContext(Dispatchers.IO) {
        val creds = cookieStore.getCredentials()
        ensureWebRemixBootstrap(creds?.rawCookieHeader)
        try {
            val payload = buildBrowsePayload(
                context = buildInnerTubeContext(),
                browseId = "FEmusic_home",
                params = params
            )
            val json = postInnerTube(
                endpoint = "https://music.youtube.com/youtubei/v1/browse?prettyPrint=false",
                operationLabel = if (params.isNullOrBlank()) "FEmusic_home" else "FEmusic_home(mood)",
                payload = payload,
                cookieHeader = creds?.rawCookieHeader,
                sapisid = creds?.sapisid,
                requireAuthenticated = false
            )
            Result.success(parseHomeFeedJson(json))
        } catch (e: AuthExpiredException) {
            cookieStore.markExpired()
            Result.failure(e)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Fetches the signed-in user's activity notifications inbox using private on-device cookies
     * (`POST youtubei/v1/notification/get_notification_menu`).
     */
    suspend fun getNotifications(): Result<List<com.listen.samebeat.data.model.MusicNotificationItem>> = withContext(Dispatchers.IO) {
        val creds = cookieStore.getCredentials()
            ?: return@withContext Result.failure(AuthExpiredException("Connect your music account to view notifications."))
        ensureWebRemixBootstrap(creds.rawCookieHeader)
        try {
            val payload = JsonObject().apply {
                add("context", buildInnerTubeContext())
                addProperty("notificationsMenuRequestType", "NOTIFICATIONS_MENU_REQUEST_TYPE_INBOX")
            }
            val responseJson = postInnerTube(
                endpoint = "https://music.youtube.com/youtubei/v1/notification/get_notification_menu?prettyPrint=false",
                operationLabel = "notificationsInbox",
                payload = payload,
                cookieHeader = creds.rawCookieHeader,
                sapisid = creds.sapisid,
                requireAuthenticated = true
            )
            Result.success(parseNotificationsJson(responseJson))
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (e: AuthExpiredException) {
            cookieStore.markExpired()
            Result.failure(e)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Subscribes the signed-in user to an artist channel (`POST youtubei/v1/subscription/subscribe`).
     */
    suspend fun subscribeArtist(channelId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val cleanId = channelId.trim()
        if (!cleanId.startsWith("UC")) {
            return@withContext Result.failure(IllegalArgumentException("Invalid artist channel ID"))
        }
        val creds = cookieStore.getCredentials()
            ?: return@withContext Result.failure(AuthExpiredException("Connect your music account in Settings to subscribe."))
        ensureWebRemixBootstrap(creds.rawCookieHeader)
        try {
            val payload = buildSubscribePayload(buildInnerTubeContext(), cleanId)
            postInnerTube(
                endpoint = "https://music.youtube.com/youtubei/v1/subscription/subscribe?prettyPrint=false",
                operationLabel = "subscribe($cleanId)",
                payload = payload,
                cookieHeader = creds.rawCookieHeader,
                sapisid = creds.sapisid,
                requireAuthenticated = true
            )
            Result.success(Unit)
        } catch (e: AuthExpiredException) {
            cookieStore.markExpired()
            Result.failure(e)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Unsubscribes the signed-in user from an artist channel (`POST youtubei/v1/subscription/unsubscribe`).
     */
    suspend fun unsubscribeArtist(channelId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val cleanId = channelId.trim()
        if (!cleanId.startsWith("UC")) {
            return@withContext Result.failure(IllegalArgumentException("Invalid artist channel ID"))
        }
        val creds = cookieStore.getCredentials()
            ?: return@withContext Result.failure(AuthExpiredException("Connect your music account in Settings to unsubscribe."))
        ensureWebRemixBootstrap(creds.rawCookieHeader)
        try {
            val payload = buildSubscribePayload(buildInnerTubeContext(), cleanId)
            postInnerTube(
                endpoint = "https://music.youtube.com/youtubei/v1/subscription/unsubscribe?prettyPrint=false",
                operationLabel = "unsubscribe($cleanId)",
                payload = payload,
                cookieHeader = creds.rawCookieHeader,
                sapisid = creds.sapisid,
                requireAuthenticated = true
            )
            Result.success(Unit)
        } catch (e: AuthExpiredException) {
            cookieStore.markExpired()
            Result.failure(e)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Resolves an artist's `UC...` channel ID for a track when `track.artistChannelId` is missing:
     * 1) Uses `track.artistChannelId` directly if present.
     * 2) Looks up `/youtubei/v1/next` for `track.id` and inspects the track's byline runs.
     * 3) Falls back to an InnerTube Artists search for `track.artist`.
     */
    suspend fun resolveArtistChannelId(track: Track): Result<String> = withContext(Dispatchers.IO) {
        if (track.artistChannelId.startsWith("UC")) {
            return@withContext Result.success(track.artistChannelId)
        }
        val creds = cookieStore.getCredentials()
        ensureWebRemixBootstrap(creds?.rawCookieHeader)

        // Attempt 1: /youtubei/v1/next lookup by videoId
        val cleanVideoId = track.id.trim()
        if (cleanVideoId.isNotEmpty()) {
            runCatching {
                val nextPayload = JsonObject().apply {
                    add("context", buildInnerTubeContext())
                    addProperty("videoId", cleanVideoId)
                    addProperty("isAudioOnly", true)
                }
                val nextJson = postInnerTube(
                    endpoint = "https://music.youtube.com/youtubei/v1/next?prettyPrint=false",
                    operationLabel = "nextArtist($cleanVideoId)",
                    payload = nextPayload,
                    cookieHeader = creds?.rawCookieHeader,
                    sapisid = creds?.sapisid,
                    requireAuthenticated = false
                )
                val matched = extractPlaylistPanelTracks(nextJson)
                    .firstOrNull { it.id == cleanVideoId && it.artistChannelId.startsWith("UC") }
                if (matched != null && matched.artistChannelId.startsWith("UC")) {
                    return@withContext Result.success(matched.artistChannelId)
                }
            }
        }

        // Attempt 2: InnerTube Artists search by artist name (must match artist name confidently)
        val artistQuery = track.artist.trim()
            .substringBefore(",")
            .substringBefore("&")
            .substringBefore("feat.")
            .trim()
        if (artistQuery.isNotEmpty() && !artistQuery.equals("YouTube Music", ignoreCase = true) &&
            !artistQuery.equals("Unknown Artist", ignoreCase = true)
        ) {
            try {
                val searchPayload = JsonObject().apply {
                    add("context", buildInnerTubeContext())
                    addProperty("query", artistQuery)
                    // Artists filter on YouTube Music
                    addProperty("params", "EgWKAQIgAWoKEAkQBRAKEAMQBA%3D%3D")
                }
                val searchJson = postInnerTube(
                    endpoint = "https://music.youtube.com/youtubei/v1/search?prettyPrint=false",
                    operationLabel = "searchArtist($artistQuery)",
                    payload = searchPayload,
                    cookieHeader = creds?.rawCookieHeader,
                    sapisid = creds?.sapisid,
                    requireAuthenticated = false
                )
                extractMatchingArtistChannelIdFromSearch(searchJson, artistQuery)?.let { ucId ->
                    return@withContext Result.success(ucId)
                }
            } catch (e: Exception) {
                return@withContext Result.failure(e)
            }
        }

        Result.failure(IllegalStateException("Couldn't verify artist channel for \"${track.artist.ifBlank { track.title }}\""))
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

    private fun postBrowseContinuation(
        browseId: String,
        continuationToken: String,
        pageIndex: Int,
        cookieHeader: String,
        sapisid: String
    ): JsonObject {
        val contPayload = JsonObject().apply {
            add("context", buildInnerTubeContext())
            addProperty("continuation", continuationToken)
        }
        val encoded = java.net.URLEncoder.encode(continuationToken, "UTF-8")
        return postInnerTube(
            endpoint = "https://music.youtube.com/youtubei/v1/browse?prettyPrint=false&ctoken=$encoded&continuation=$encoded&type=next",
            operationLabel = "$browseId#p$pageIndex",
            payload = contPayload,
            cookieHeader = cookieHeader,
            sapisid = sapisid,
            requireAuthenticated = true
        )
    }

    /**
     * Loads a playlist/liked feed's first page plus ALL InnerTube `continuation` pages
     * (up to [maxPages] / [MAX_PAGINATION_ITEMS]) and reports whether pagination completed cleanly.
     */
    private fun browseTracksPaginated(
        browseId: String,
        cookieHeader: String,
        sapisid: String,
        maxPages: Int = MAX_PAGINATION_PAGES
    ): InnerTubePaginationHelper.PaginatedFetchResult<Track> {
        return InnerTubePaginationHelper.paginate(
            maxPages = maxPages,
            maxItems = MAX_PAGINATION_ITEMS,
            fetchInitial = {
                val initialPayload = JsonObject().apply {
                    add("context", buildInnerTubeContext())
                    addProperty("browseId", browseId)
                }
                postInnerTube(
                    endpoint = "https://music.youtube.com/youtubei/v1/browse?prettyPrint=false",
                    operationLabel = browseId,
                    payload = initialPayload,
                    cookieHeader = cookieHeader,
                    sapisid = sapisid,
                    requireAuthenticated = true
                )
            },
            fetchContinuation = { token, pageIndex ->
                postBrowseContinuation(
                    browseId = browseId,
                    continuationToken = token,
                    pageIndex = pageIndex,
                    cookieHeader = cookieHeader,
                    sapisid = sapisid
                )
            },
            extractItems = { json -> extractTracksFromJson(json) },
            extractNextToken = { json -> extractContinuationToken(json) },
            keyOf = { it.id },
            onContinuationError = { pageIndex, err ->
                Log.w(TAG, "Continuation page $pageIndex failed for $browseId: ${err.message}")
            }
        )
    }

    /**
     * Loads a playlist's first page plus any InnerTube `continuation` pages (up to [MAX_PAGINATION_PAGES])
     * so long playlists display all tracks cleanly without failing if a trailing continuation fails.
     */
    private fun browseTracksWithContinuations(
        browseId: String,
        cookieHeader: String,
        sapisid: String
    ): List<Track> = browseTracksPaginated(browseId, cookieHeader, sapisid, MAX_PAGINATION_PAGES).items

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
                .getOrElse { throw IllegalStateException("[$operationLabel] Invalid response from music service.") }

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
                throw AuthExpiredException("[$operationLabel] Music account session expired. Tap Reconnect.")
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
        val longByline = item.getAsJsonObject("longBylineText")
        val shortByline = item.getAsJsonObject("shortBylineText")
        val rawArtist = readRunsText(longByline) ?: readRunsText(shortByline) ?: ""
        val artist = rawArtist.split("•").firstOrNull()?.trim().orEmpty().ifBlank { "Unknown Artist" }
        val artistChannelId = extractArtistChannelIdFromRuns(longByline)
            .ifBlank { extractArtistChannelIdFromRuns(shortByline) }
        val durationText = readRunsText(item.getAsJsonObject("lengthText"))
        val durationMs = parseDurationMs(durationText)
        val thumb = readThumbnailUrl(item).ifBlank { fallbackThumbUrl(videoId) }
        return Track(
            id = videoId,
            title = title,
            artist = artist,
            thumbUrl = thumb,
            durationMs = durationMs,
            artistChannelId = artistChannelId
        )
    }

    private fun extractTracksFromJson(root: JsonElement): List<Track> {
        val results = mutableListOf<Track>()
        walkJson(root) { obj ->
            obj.getAsJsonObject("musicResponsiveListItemRenderer")?.let { item ->
                parseResponsiveTrackJson(item)?.let { results.add(it) }
            }
            obj.getAsJsonObject("musicTwoRowItemRenderer")?.let { item ->
                parseTwoRowTrackJson(item)?.let { results.add(it) }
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
        private const val MAX_PAGINATION_PAGES = 20
        private const val MAX_PAGINATION_ITEMS = 2000
        private const val WEB_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36"

        private val CLIENT_VERSION_REGEX = Regex(""""INNERTUBE_CLIENT_VERSION"\s*:\s*"([^"]+)"""")
        private val VISITOR_DATA_REGEX = Regex(""""VISITOR_DATA"\s*:\s*"([^"]+)"""")

        fun buildLikePayload(context: JsonObject, videoId: String): JsonObject =
            JsonObject().apply {
                add("context", context)
                add("target", JsonObject().apply {
                    addProperty("videoId", videoId.trim())
                })
            }

        fun buildSubscribePayload(context: JsonObject, channelId: String): JsonObject =
            JsonObject().apply {
                add("context", context)
                add("channelIds", com.google.gson.JsonArray().apply {
                    add(channelId.trim())
                })
            }

        fun buildBrowsePayload(
            context: JsonObject,
            browseId: String,
            params: String? = null
        ): JsonObject =
            JsonObject().apply {
                add("context", context)
                addProperty("browseId", browseId.trim())
                params?.trim()?.takeIf { it.isNotEmpty() }?.let {
                    addProperty("params", it)
                }
            }

        /**
         * Parses an InnerTube `FEmusic_home` browse response into typed mood chips and Home shelves:
         * - Mood chips (`chipCloudRenderer`)
         * - Song rows shelves (4-row paged columns)
         * - Speed dial / compact 3x3 grids
         * - Card carousels (mixes, playlists, albums, new releases)
         * - Artist spotlight shelves (header with `UC...` channel browseId + circular avatar)
         */
        fun parseHomeFeedJson(root: JsonObject): HomeFeedData {
            val moodChips = mutableListOf<HomeMoodChip>()
            val sections = mutableListOf<HomeFeedSection>()
            var sectionIndex = 0

            walkJson(root) { obj ->
                // 1) Mood filter chips (`chipCloudRenderer`)
                obj.getAsJsonObject("chipCloudRenderer")?.getAsJsonArray("chips")?.forEach { chipEl ->
                    val renderer = chipEl.takeIf { it.isJsonObject }?.asJsonObject
                        ?.getAsJsonObject("chipCloudChipRenderer") ?: return@forEach
                    val title = readRunsText(renderer.getAsJsonObject("text")) ?: return@forEach
                    val params = renderer.getAsJsonObject("navigationEndpoint")
                        ?.getAsJsonObject("browseEndpoint")
                        ?.get("params")?.asString
                        ?.takeIf { it.isNotBlank() } ?: return@forEach
                    moodChips.add(HomeMoodChip(title = title, params = params))
                }

                // 2) Carousel shelves (`musicCarouselShelfRenderer`)
                obj.getAsJsonObject("musicCarouselShelfRenderer")?.let { carousel ->
                    val header = carousel.getAsJsonObject("header")
                        ?.getAsJsonObject("musicCarouselShelfBasicHeaderRenderer")
                    val titleObj = header?.getAsJsonObject("title")
                    val title = readRunsText(titleObj).orEmpty()
                    val strapline = readRunsText(header?.getAsJsonObject("strapline")).orEmpty()
                    val headerAvatar = header?.let { readThumbnailUrl(it) }.orEmpty()

                    val headerArtistChannelId = extractArtistChannelIdFromRuns(titleObj).ifBlank {
                        header?.getAsJsonObject("moreContentButton")
                            ?.getAsJsonObject("buttonRenderer")
                            ?.getAsJsonObject("navigationEndpoint")
                            ?.getAsJsonObject("browseEndpoint")
                            ?.get("browseId")?.asString
                            ?.takeIf { it.startsWith("UC") }
                            .orEmpty()
                    }

                    val tracks = mutableListOf<Track>()
                    val cards = mutableListOf<HomeCardItem>()

                    carousel.getAsJsonArray("contents")?.forEach { itemEl ->
                        val itemObj = itemEl.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
                        itemObj.getAsJsonObject("musicResponsiveListItemRenderer")?.let { row ->
                            parseResponsiveTrackJson(row)?.let { tracks.add(it) }
                        }
                        itemObj.getAsJsonObject("musicTwoRowItemRenderer")?.let { twoRow ->
                            parseHomeTwoRowCard(twoRow)?.let { cards.add(it) }
                        }
                    }

                    val dedupTracks = tracks.distinctBy { it.id }
                    val dedupCards = cards.distinctBy { "${it.kind}_${it.id}" }
                    if (dedupTracks.isEmpty() && dedupCards.isEmpty()) return@let

                    val secId = "home_sec_${sectionIndex++}_${title.lowercase(Locale.ROOT).take(20)}"
                    when {
                        headerArtistChannelId.startsWith("UC") -> {
                            val enrichedTracks = dedupTracks.map { t ->
                                if (t.artistChannelId.isBlank()) t.copy(artistChannelId = headerArtistChannelId) else t
                            }
                            sections.add(
                                HomeFeedSection.ArtistSpotlightShelf(
                                    id = secId,
                                    title = title.ifBlank { "Artist spotlight" },
                                    strapline = strapline,
                                    artistChannelId = headerArtistChannelId,
                                    artistAvatarUrl = headerAvatar,
                                    tracks = enrichedTracks,
                                    cards = dedupCards
                                )
                            )
                        }
                        dedupTracks.isNotEmpty() -> {
                            sections.add(
                                HomeFeedSection.SongRowsShelf(
                                    id = secId,
                                    title = title.ifBlank { "Quick picks" },
                                    strapline = strapline,
                                    tracks = dedupTracks
                                )
                            )
                        }
                        (title.contains("speed dial", ignoreCase = true) ||
                            strapline.contains("speed dial", ignoreCase = true)) && dedupCards.isNotEmpty() -> {
                            sections.add(
                                HomeFeedSection.SpeedDialGrid(
                                    id = secId,
                                    title = title.ifBlank { "Speed dial" },
                                    strapline = strapline,
                                    items = dedupCards.take(9)
                                )
                            )
                        }
                        dedupCards.isNotEmpty() -> {
                            sections.add(
                                HomeFeedSection.CardCarousel(
                                    id = secId,
                                    title = title.ifBlank { "Mixed for you" },
                                    strapline = strapline,
                                    cards = dedupCards
                                )
                            )
                        }
                    }
                }

                // 3) Standard vertical shelves (`musicShelfRenderer`)
                obj.getAsJsonObject("musicShelfRenderer")?.let { shelf ->
                    val title = readRunsText(shelf.getAsJsonObject("title")).orEmpty()
                    val tracks = mutableListOf<Track>()
                    shelf.getAsJsonArray("contents")?.forEach { itemEl ->
                        val row = itemEl.takeIf { it.isJsonObject }?.asJsonObject
                            ?.getAsJsonObject("musicResponsiveListItemRenderer") ?: return@forEach
                        parseResponsiveTrackJson(row)?.let { tracks.add(it) }
                    }
                    val dedupTracks = tracks.distinctBy { it.id }
                    if (dedupTracks.isNotEmpty()) {
                        val secId = "home_shelf_${sectionIndex++}_${title.lowercase(Locale.ROOT).take(20)}"
                        sections.add(
                            HomeFeedSection.SongRowsShelf(
                                id = secId,
                                title = title.ifBlank { "Recommended songs" },
                                tracks = dedupTracks
                            )
                        )
                    }
                }
            }

            return HomeFeedData(
                moodChips = moodChips.distinctBy { it.params },
                sections = sections
            )
        }

        private fun parseHomeTwoRowCard(twoRow: JsonObject): HomeCardItem? {
            val title = readRunsText(twoRow.getAsJsonObject("title")) ?: return null
            val subtitleObj = twoRow.getAsJsonObject("subtitle")
            val subtitle = readRunsText(subtitleObj).orEmpty()
            val thumb = readThumbnailUrl(twoRow)
            val navEndpoint = twoRow.getAsJsonObject("navigationEndpoint")

            val watchVideoId = navEndpoint?.getAsJsonObject("watchEndpoint")?.get("videoId")?.asString
                ?.takeIf { it.isNotBlank() }
            if (watchVideoId != null) {
                val artistChannelId = extractArtistChannelIdFromRuns(subtitleObj)
                return HomeCardItem(
                    id = watchVideoId,
                    title = title,
                    subtitle = subtitle,
                    thumbUrl = thumb,
                    kind = HomeCardKind.TRACK,
                    artistChannelId = artistChannelId
                )
            }

            val browseId = navEndpoint?.getAsJsonObject("browseEndpoint")?.get("browseId")?.asString
                ?.takeIf { it.isNotBlank() }
                ?: navEndpoint?.getAsJsonObject("watchPlaylistEndpoint")?.get("playlistId")?.asString
                    ?.takeIf { it.isNotBlank() }
                ?: return null

            val kind = if (browseId.startsWith("UC")) HomeCardKind.ARTIST else HomeCardKind.PLAYLIST_OR_ALBUM
            return HomeCardItem(
                id = browseId,
                title = title,
                subtitle = subtitle,
                thumbUrl = thumb,
                kind = kind,
                artistChannelId = if (kind == HomeCardKind.ARTIST) browseId else ""
            )
        }

        /**
         * Extracts the first `UC...` artist channel browseId from an InnerTube `runs` text object.
         */
        fun extractArtistChannelIdFromRuns(textObj: JsonObject?): String {
            val runs = textObj?.getAsJsonArray("runs") ?: return ""
            for (i in 0 until runs.size()) {
                val run = runs.get(i)?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                val browseId = run.getAsJsonObject("navigationEndpoint")
                    ?.getAsJsonObject("browseEndpoint")
                    ?.get("browseId")?.asString.orEmpty()
                if (browseId.startsWith("UC")) return browseId
            }
            return ""
        }

        /**
         * Extracts the first `UC...` artist channel ID from an InnerTube Artists search response
         * whose rendered artist title matches [expectedArtistName] (case-insensitive normalized).
         * Returns null instead of a mismatched artist when no confident match exists.
         */
        fun extractMatchingArtistChannelIdFromSearch(
            root: JsonElement,
            expectedArtistName: String
        ): String? {
            val expected = expectedArtistName.trim().lowercase(Locale.ROOT)
            if (expected.isBlank()) return null
            var found: String? = null
            walkJson(root) { obj ->
                if (found != null) return@walkJson
                val renderer = obj.getAsJsonObject("musicResponsiveListItemRenderer") ?: return@walkJson
                val browseId = renderer.getAsJsonObject("navigationEndpoint")
                    ?.getAsJsonObject("browseEndpoint")
                    ?.get("browseId")?.asString.orEmpty()
                if (!browseId.startsWith("UC")) return@walkJson
                val candidateName = renderer.getAsJsonArray("flexColumns")?.getOrNull(0)?.asJsonObject
                    ?.getAsJsonObject("musicResponsiveListItemFlexColumnRenderer")
                    ?.getAsJsonObject("text")?.let { readRunsText(it) }
                    ?.trim()?.lowercase(Locale.ROOT).orEmpty()
                if (candidateName.isNotBlank() &&
                    (candidateName == expected || candidateName.contains(expected) || expected.contains(candidateName))
                ) {
                    found = browseId
                }
            }
            return found
        }

        /**
         * Extracts the first `UC...` artist channel ID from an InnerTube Artists search response.
         */
        fun extractFirstArtistChannelIdFromSearch(root: JsonElement): String? {
            var found: String? = null
            walkJson(root) { obj ->
                if (found != null) return@walkJson
                val browseId = obj.getAsJsonObject("navigationEndpoint")
                    ?.getAsJsonObject("browseEndpoint")
                    ?.get("browseId")?.asString.orEmpty()
                if (browseId.startsWith("UC")) {
                    found = browseId
                }
            }
            return found
        }

        fun buildCreatePlaylistPayload(
            context: JsonObject,
            title: String,
            description: String = "",
            privacyStatus: com.listen.samebeat.data.model.PlaylistPrivacy = com.listen.samebeat.data.model.PlaylistPrivacy.PRIVATE,
            videoIds: List<String> = emptyList()
        ): JsonObject = JsonObject().apply {
            add("context", context)
            addProperty("title", title.trim())
            addProperty("privacyStatus", privacyStatus.apiValue)
            if (description.isNotBlank()) {
                addProperty("description", description.trim())
            }
            val cleanIds = videoIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            if (cleanIds.isNotEmpty()) {
                add("videoIds", com.google.gson.JsonArray().apply {
                    cleanIds.forEach { add(it) }
                })
            }
        }

        fun parseCreatePlaylistResponse(root: JsonObject): String? {
            val direct = root.get("playlistId")?.takeIf { it.isJsonPrimitive }?.asString?.trim()
            if (!direct.isNullOrBlank()) return direct
            var found: String? = null
            walkJson(root) { obj ->
                if (found != null) return@walkJson
                val pid = obj.get("playlistId")?.takeIf { it.isJsonPrimitive }?.asString?.trim()
                if (!pid.isNullOrBlank()) {
                    found = pid
                    return@walkJson
                }
                val browseId = obj.getAsJsonObject("browseEndpoint")?.get("browseId")
                    ?.takeIf { it.isJsonPrimitive }?.asString?.trim()
                if (!browseId.isNullOrBlank() && (browseId.startsWith("VLPL") || browseId.startsWith("PL"))) {
                    found = browseId.removePrefix("VL")
                }
            }
            return found
        }

        /**
         * Parses an InnerTube `FEmusic_library_corpus_artists` / `FEmusic_liked_artists` browse response
         * into deduplicated [SimilarArtistItem]s, normalizing `MPLAUC...` library artist IDs to `UC...`.
         */
        fun parseLibraryArtistsJson(root: JsonObject): List<SimilarArtistItem> {
            val artists = mutableListOf<SimilarArtistItem>()
            fun normalizeChannelId(raw: String?): String? {
                val trimmed = raw?.trim().orEmpty()
                return when {
                    trimmed.startsWith("UC") -> trimmed
                    trimmed.startsWith("MPLAUC") -> trimmed.removePrefix("MPLA")
                    else -> null
                }
            }

            walkJson(root) { obj ->
                obj.getAsJsonObject("musicResponsiveListItemRenderer")?.let { item ->
                    val rawBrowse = item.getAsJsonObject("navigationEndpoint")
                        ?.getAsJsonObject("browseEndpoint")
                        ?.get("browseId")?.asString
                    val channelId = normalizeChannelId(rawBrowse) ?: return@let
                    val flexColumns = item.getAsJsonArray("flexColumns")
                    val name = flexColumns?.getOrNull(0)?.asJsonObject
                        ?.getAsJsonObject("musicResponsiveListItemFlexColumnRenderer")
                        ?.getAsJsonObject("text")?.let { readRunsText(it) }.orEmpty()
                    val subtitle = flexColumns?.getOrNull(1)?.asJsonObject
                        ?.getAsJsonObject("musicResponsiveListItemFlexColumnRenderer")
                        ?.getAsJsonObject("text")?.let { readRunsText(it) }.orEmpty()
                    if (name.isNotBlank()) {
                        artists.add(
                            SimilarArtistItem(
                                channelId = channelId,
                                name = name,
                                subscriberText = subtitle,
                                thumbUrl = readThumbnailUrl(item)
                            )
                        )
                    }
                }
                obj.getAsJsonObject("musicTwoRowItemRenderer")?.let { item ->
                    val rawBrowse = item.getAsJsonObject("navigationEndpoint")
                        ?.getAsJsonObject("browseEndpoint")
                        ?.get("browseId")?.asString
                    val channelId = normalizeChannelId(rawBrowse) ?: return@let
                    val name = readRunsText(item.getAsJsonObject("title")).orEmpty()
                    val subtitle = readRunsText(item.getAsJsonObject("subtitle")).orEmpty()
                    if (name.isNotBlank()) {
                        artists.add(
                            SimilarArtistItem(
                                channelId = channelId,
                                name = name,
                                subscriberText = subtitle,
                                thumbUrl = readThumbnailUrl(item)
                            )
                        )
                    }
                }
            }
            return artists.distinctBy { it.channelId }
        }

        fun parseResponsiveTrackJson(item: JsonObject): Track? {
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

            val subtitleTextObj = flexColumns.getOrNull(1)?.asJsonObject
                ?.getAsJsonObject("musicResponsiveListItemFlexColumnRenderer")
                ?.getAsJsonObject("text")
            val subtitleRaw = readRunsText(subtitleTextObj).orEmpty()

            val parts = subtitleRaw.split("•").map { it.trim() }.filter { it.isNotBlank() }
            val artist = parts.firstOrNull {
                !it.contains(":") && !it.equals("Song", true) && !it.equals("Video", true) && !it.endsWith("plays", true)
            } ?: "Unknown Artist"

            var artistChannelId = extractArtistChannelIdFromRuns(subtitleTextObj)
            if (artistChannelId.isBlank()) {
                for (i in 0 until flexColumns.size()) {
                    val colText = flexColumns.getOrNull(i)?.asJsonObject
                        ?.getAsJsonObject("musicResponsiveListItemFlexColumnRenderer")
                        ?.getAsJsonObject("text")
                    val candidate = extractArtistChannelIdFromRuns(colText)
                    if (candidate.isNotBlank()) {
                        artistChannelId = candidate
                        break
                    }
                }
            }

            val durationStr = parts.lastOrNull { it.contains(":") }
                ?: item.getAsJsonArray("fixedColumns")?.getOrNull(0)?.asJsonObject
                    ?.getAsJsonObject("musicResponsiveListItemFixedColumnRenderer")
                    ?.getAsJsonObject("text")?.let { readRunsText(it) }
            val durationMs = parseDurationMs(durationStr)
            val thumbUrl = readThumbnailUrl(item).ifBlank { fallbackThumbUrl(videoId) }

            return Track(
                id = videoId,
                title = title,
                artist = artist,
                thumbUrl = thumbUrl,
                durationMs = durationMs.coerceAtLeast(0L),
                artistChannelId = artistChannelId
            )
        }

        fun parseTwoRowTrackJson(item: JsonObject): Track? {
            val videoId = item.getAsJsonObject("navigationEndpoint")
                ?.getAsJsonObject("watchEndpoint")
                ?.get("videoId")?.asString ?: return null
            val title = readRunsText(item.getAsJsonObject("title")) ?: return null
            val subtitleObj = item.getAsJsonObject("subtitle")
            val artist = readRunsText(subtitleObj)
                ?.split("•")?.firstOrNull()?.trim()?.ifBlank { "Unknown Artist" } ?: "Unknown Artist"
            val artistChannelId = extractArtistChannelIdFromRuns(subtitleObj)
            val thumbUrl = readThumbnailUrl(item).ifBlank { fallbackThumbUrl(videoId) }
            return Track(
                id = videoId,
                title = title,
                artist = artist,
                thumbUrl = thumbUrl,
                durationMs = 0L,
                artistChannelId = artistChannelId
            )
        }

        /**
         * Parses an InnerTube `browse` response for an artist channel (`UC...`) into
         * [ArtistChannelDetails], extracting header metadata, subscription state, Top songs,
         * Albums, Singles, and Similar artists.
         */
        fun parseArtistChannelJson(channelId: String, root: JsonObject): ArtistChannelDetails {
            val header = root.getAsJsonObject("header")
            val headerRenderer = header?.getAsJsonObject("musicImmersiveHeaderRenderer")
                ?: header?.getAsJsonObject("musicVisualHeaderRenderer")
                ?: header?.getAsJsonObject("c4TabbedHeaderRenderer")

            val name = readRunsText(headerRenderer?.getAsJsonObject("title"))
                ?: headerRenderer?.get("title")?.takeIf { it.isJsonPrimitive }?.asString
                ?: "Artist"
            val description = readRunsText(headerRenderer?.getAsJsonObject("description")).orEmpty()

            val bannerUrl = headerRenderer?.let { readThumbnailUrl(it) }.orEmpty()
            val avatarUrl = headerRenderer?.getAsJsonObject("foregroundThumbnail")
                ?.getAsJsonObject("musicThumbnailRenderer")
                ?.getAsJsonObject("thumbnail")
                ?.getAsJsonArray("thumbnails")
                ?.lastOrNull()?.asJsonObject?.get("url")?.asString
                ?.takeIf { it.isNotBlank() }
                ?: bannerUrl

            val subBtn = headerRenderer?.getAsJsonObject("subscriptionButton")
                ?.getAsJsonObject("subscribeButtonRenderer")
            val isSubscribed = subBtn?.get("subscribed")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false
            val subscriberText = readRunsText(subBtn?.getAsJsonObject("longSubscriberCountText"))
                ?: readRunsText(subBtn?.getAsJsonObject("shortSubscriberCountText"))
                ?: readRunsText(headerRenderer?.getAsJsonObject("monthlyListenerCount"))
                ?: readRunsText(headerRenderer?.getAsJsonObject("subtitle"))
                ?: ""

            val topSongs = mutableListOf<Track>()
            val albums = mutableListOf<ArtistAlbumItem>()
            val singles = mutableListOf<ArtistAlbumItem>()
            val similarArtists = mutableListOf<SimilarArtistItem>()

            walkJson(root) { obj ->
                // 1) Top songs shelf (`musicShelfRenderer`)
                obj.getAsJsonObject("musicShelfRenderer")?.let { shelf ->
                    val shelfTitle = readRunsText(shelf.getAsJsonObject("title")).orEmpty().lowercase(Locale.ROOT)
                    if (shelfTitle.contains("song") || shelfTitle.isBlank()) {
                        shelf.getAsJsonArray("contents")?.forEach { el ->
                            val row = el.takeIf { it.isJsonObject }?.asJsonObject
                                ?.getAsJsonObject("musicResponsiveListItemRenderer") ?: return@forEach
                            parseResponsiveTrackJson(row)?.let { parsed ->
                                val enriched = parsed.copy(
                                    artist = parsed.artist.ifBlank { name },
                                    artistChannelId = parsed.artistChannelId.ifBlank { channelId }
                                )
                                topSongs.add(enriched)
                            }
                        }
                    }
                }

                // 2) Carousel shelves (`musicCarouselShelfRenderer`): Albums, Singles, Similar artists
                obj.getAsJsonObject("musicCarouselShelfRenderer")?.let { carousel ->
                    val carouselTitle = carousel.getAsJsonObject("header")
                        ?.getAsJsonObject("musicCarouselShelfBasicHeaderRenderer")
                        ?.getAsJsonObject("title")
                        ?.let { readRunsText(it) }
                        .orEmpty()
                        .lowercase(Locale.ROOT)

                    carousel.getAsJsonArray("contents")?.forEach { el ->
                        val twoRow = el.takeIf { it.isJsonObject }?.asJsonObject
                            ?.getAsJsonObject("musicTwoRowItemRenderer") ?: return@forEach
                        val browseId = twoRow.getAsJsonObject("navigationEndpoint")
                            ?.getAsJsonObject("browseEndpoint")
                            ?.get("browseId")?.asString.orEmpty()
                        val itemTitle = readRunsText(twoRow.getAsJsonObject("title")) ?: return@forEach
                        val itemSubtitle = readRunsText(twoRow.getAsJsonObject("subtitle")).orEmpty()
                        val itemThumb = readThumbnailUrl(twoRow)

                        when {
                            browseId.startsWith("UC") && browseId != channelId -> {
                                similarArtists.add(
                                    SimilarArtistItem(
                                        channelId = browseId,
                                        name = itemTitle,
                                        subscriberText = itemSubtitle,
                                        thumbUrl = itemThumb
                                    )
                                )
                            }
                            browseId.isNotBlank() && (carouselTitle.contains("single") || carouselTitle.contains("ep")) -> {
                                singles.add(
                                    ArtistAlbumItem(
                                        browseId = browseId,
                                        title = itemTitle,
                                        subtitle = itemSubtitle,
                                        thumbUrl = itemThumb
                                    )
                                )
                            }
                            browseId.isNotBlank() && (carouselTitle.contains("album") || browseId.startsWith("MPRE")) -> {
                                albums.add(
                                    ArtistAlbumItem(
                                        browseId = browseId,
                                        title = itemTitle,
                                        subtitle = itemSubtitle,
                                        thumbUrl = itemThumb
                                    )
                                )
                            }
                        }
                    }
                }
            }

            return ArtistChannelDetails(
                channelId = channelId,
                name = name,
                subscriberText = subscriberText,
                description = description,
                avatarUrl = avatarUrl,
                bannerUrl = bannerUrl,
                isSubscribed = isSubscribed,
                topSongs = topSongs.distinctBy { it.id },
                albums = albums.distinctBy { it.browseId },
                singles = singles.distinctBy { it.browseId },
                similarArtists = similarArtists.distinctBy { it.channelId }
            )
        }

        /**
         * Parses an unfiltered InnerTube `/youtubei/v1/search` response into both Artist Channel
         * results (`UC...` from `musicCardShelfRenderer` top-result cards and artist rows/shelves)
         * and matching songs/tracks.
         */
        fun parseSearchResultsJson(
            root: JsonObject,
            query: String = ""
        ): com.listen.samebeat.data.model.SearchResults {
            val topArtists = mutableListOf<SimilarArtistItem>()
            val shelfArtists = mutableListOf<SimilarArtistItem>()
            val tracks = mutableListOf<Track>()
            val trackSignals = mutableMapOf<String, SearchRankingEngine.TrackSearchSignal>()

            walkJson(root) { obj ->
                obj.getAsJsonObject("musicCardShelfRenderer")?.let { card ->
                    val titleObj = card.getAsJsonObject("title")
                    val browseId = extractArtistChannelIdFromRuns(titleObj)
                        .ifBlank {
                            card.getAsJsonObject("onTap")
                                ?.getAsJsonObject("browseEndpoint")
                                ?.get("browseId")?.asString
                                ?.takeIf { it.startsWith("UC") }.orEmpty()
                        }
                    if (browseId.startsWith("UC")) {
                        val name = readRunsText(titleObj).orEmpty()
                        if (name.isNotBlank()) {
                            val subtitle = readRunsText(card.getAsJsonObject("subtitle")).orEmpty()
                            val thumb = readThumbnailUrl(card)
                            topArtists.add(
                                SimilarArtistItem(
                                    channelId = browseId,
                                    name = name,
                                    subscriberText = subtitle,
                                    thumbUrl = thumb,
                                    isTopResultCard = true,
                                    isOfficialArtist = hasOfficialArtistSignal(card, subtitle)
                                )
                            )
                        }
                    } else {
                        val videoId = card.getAsJsonObject("onTap")
                            ?.getAsJsonObject("watchEndpoint")
                            ?.get("videoId")?.asString
                            ?: titleObj?.getAsJsonArray("runs")?.firstOrNull()?.asJsonObject
                                ?.getAsJsonObject("navigationEndpoint")
                                ?.getAsJsonObject("watchEndpoint")
                                ?.get("videoId")?.asString
                        val title = readRunsText(titleObj)
                        if (!videoId.isNullOrBlank() && !title.isNullOrBlank()) {
                            val subtitleObj = card.getAsJsonObject("subtitle")
                            val subtitleRaw = readRunsText(subtitleObj).orEmpty()
                            val subtitleParts = subtitleRaw
                                .split("•").map { it.trim() }.filter { it.isNotEmpty() }
                            val artist = subtitleParts.firstOrNull {
                                !it.equals("Song", ignoreCase = true) && !it.equals("Video", ignoreCase = true)
                            }.orEmpty().ifBlank { "Unknown Artist" }
                            val durationMs = parseDurationMs(subtitleParts.lastOrNull { it.contains(":") })
                            val playCount = SearchRankingEngine.parsePlayCount(subtitleRaw) ?: 0L
                            val isOfficialSong = subtitleParts.any { it.equals("Song", ignoreCase = true) }
                            tracks.add(
                                Track(
                                    id = videoId,
                                    title = title,
                                    artist = artist,
                                    thumbUrl = readThumbnailUrl(card).ifBlank { fallbackThumbUrl(videoId) },
                                    durationMs = durationMs,
                                    artistChannelId = extractArtistChannelIdFromRuns(subtitleObj)
                                )
                            )
                            trackSignals[videoId] = SearchRankingEngine.TrackSearchSignal(
                                playCount = playCount,
                                isTopResultCard = true,
                                isOfficialSong = isOfficialSong
                            )
                        }
                    }
                }

                obj.getAsJsonObject("musicResponsiveListItemRenderer")?.let { item ->
                    val browseId = item.getAsJsonObject("navigationEndpoint")
                        ?.getAsJsonObject("browseEndpoint")
                        ?.get("browseId")?.asString
                    if (!browseId.isNullOrBlank() && browseId.startsWith("UC")) {
                        val flexColumns = item.getAsJsonArray("flexColumns")
                        val name = flexColumns?.getOrNull(0)?.asJsonObject
                            ?.getAsJsonObject("musicResponsiveListItemFlexColumnRenderer")
                            ?.getAsJsonObject("text")?.let { readRunsText(it) }.orEmpty()
                        val subtitle = flexColumns?.getOrNull(1)?.asJsonObject
                            ?.getAsJsonObject("musicResponsiveListItemFlexColumnRenderer")
                            ?.getAsJsonObject("text")?.let { readRunsText(it) }.orEmpty()
                        if (name.isNotBlank()) {
                            shelfArtists.add(
                                SimilarArtistItem(
                                    channelId = browseId,
                                    name = name,
                                    subscriberText = subtitle,
                                    thumbUrl = readThumbnailUrl(item),
                                    isTopResultCard = false,
                                    isOfficialArtist = hasOfficialArtistSignal(item, subtitle)
                                )
                            )
                        }
                    } else {
                        parseResponsiveTrackJson(item)?.let { track ->
                            tracks.add(track)
                            val flexCols = item.getAsJsonArray("flexColumns")
                            val subtitleRaw = buildString {
                                flexCols?.forEachIndexed { idx, col ->
                                    if (idx >= 1 && col.isJsonObject) {
                                        val txt = col.asJsonObject
                                            .getAsJsonObject("musicResponsiveListItemFlexColumnRenderer")
                                            ?.getAsJsonObject("text")
                                            ?.let { readRunsText(it) }
                                        if (!txt.isNullOrBlank()) {
                                            if (isNotEmpty()) append(" • ")
                                            append(txt)
                                        }
                                    }
                                }
                            }
                            val playCount = SearchRankingEngine.parsePlayCount(subtitleRaw) ?: 0L
                            val isOfficialSong = subtitleRaw.contains("Song", ignoreCase = true) ||
                                (!subtitleRaw.contains("Video", ignoreCase = true) && playCount > 0L)
                            val prev = trackSignals[track.id]
                            trackSignals[track.id] = SearchRankingEngine.TrackSearchSignal(
                                playCount = maxOf(prev?.playCount ?: 0L, playCount),
                                isTopResultCard = prev?.isTopResultCard == true,
                                isOfficialSong = (prev?.isOfficialSong == true) || isOfficialSong
                            )
                        }
                    }
                }

                obj.getAsJsonObject("musicTwoRowItemRenderer")?.let { item ->
                    val browseId = item.getAsJsonObject("navigationEndpoint")
                        ?.getAsJsonObject("browseEndpoint")
                        ?.get("browseId")?.asString
                    if (!browseId.isNullOrBlank() && browseId.startsWith("UC")) {
                        val name = readRunsText(item.getAsJsonObject("title")).orEmpty()
                        val subtitle = readRunsText(item.getAsJsonObject("subtitle")).orEmpty()
                        if (name.isNotBlank()) {
                            shelfArtists.add(
                                SimilarArtistItem(
                                    channelId = browseId,
                                    name = name,
                                    subscriberText = subtitle,
                                    thumbUrl = readThumbnailUrl(item),
                                    isTopResultCard = false,
                                    isOfficialArtist = hasOfficialArtistSignal(item, subtitle)
                                )
                            )
                        }
                    } else {
                        parseTwoRowTrackJson(item)?.let { track ->
                            tracks.add(track)
                            val sub = readRunsText(item.getAsJsonObject("subtitle")).orEmpty()
                            val playCount = SearchRankingEngine.parsePlayCount(sub) ?: 0L
                            if (playCount > 0L) {
                                val prev = trackSignals[track.id]
                                trackSignals[track.id] = SearchRankingEngine.TrackSearchSignal(
                                    playCount = maxOf(prev?.playCount ?: 0L, playCount),
                                    isTopResultCard = prev?.isTopResultCard == true,
                                    isOfficialSong = (prev?.isOfficialSong == true) || sub.contains("Song", ignoreCase = true)
                                )
                            }
                        }
                    }
                }
            }

            val rawResults = com.listen.samebeat.data.model.SearchResults(
                artists = (topArtists + shelfArtists).distinctBy { it.channelId },
                tracks = tracks.distinctBy { it.id }
            )
            return if (query.isNotBlank()) {
                SearchRankingEngine.refineSearchResults(rawResults, query, trackSignals)
            } else {
                rawResults.copy(artists = rawResults.artists.take(5))
            }
        }

        /**
         * Pure parser for InnerTube `/youtubei/v1/notification/get_notification_menu` responses.
         */
        fun parseNotificationsJson(root: JsonObject): List<com.listen.samebeat.data.model.MusicNotificationItem> {
            val items = mutableListOf<com.listen.samebeat.data.model.MusicNotificationItem>()
            walkJson(root) { obj ->
                obj.getAsJsonObject("notificationRenderer")?.let { notif ->
                    val notifId = notif.get("notificationId")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                    val shortMsg = notif.getAsJsonObject("shortMessage")?.let {
                        readRunsText(it) ?: it.get("simpleText")?.takeIf { p -> p.isJsonPrimitive }?.asString
                    }.orEmpty().trim()
                    if (shortMsg.isBlank()) return@let

                    val timeText = notif.getAsJsonObject("sentTimeText")?.let {
                        readRunsText(it) ?: it.get("simpleText")?.takeIf { p -> p.isJsonPrimitive }?.asString
                    }.orEmpty().trim()
                    val read = notif.get("read")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: true

                    val thumbUrl = readSimpleThumbnailUrl(notif.getAsJsonObject("videoThumbnail"))
                        .ifBlank { readSimpleThumbnailUrl(notif.getAsJsonObject("thumbnail")) }

                    val nav = notif.getAsJsonObject("navigationEndpoint")
                    val videoId = nav?.getAsJsonObject("watchEndpoint")
                        ?.get("videoId")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                    val browseId = nav?.getAsJsonObject("browseEndpoint")
                        ?.get("browseId")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()

                    items.add(
                        com.listen.samebeat.data.model.MusicNotificationItem(
                            id = notifId.ifBlank { "${shortMsg.hashCode()}_${timeText.hashCode()}" },
                            title = shortMsg,
                            subtitle = "",
                            timeText = timeText,
                            thumbUrl = thumbUrl,
                            videoId = videoId,
                            browseId = browseId,
                            isUnread = !read
                        )
                    )
                }
            }
            return items.distinctBy { it.id }
        }

        private fun readSimpleThumbnailUrl(thumbObj: JsonObject?): String {
            val arr = thumbObj?.getAsJsonArray("thumbnails") ?: return ""
            return arr.lastOrNull()?.asJsonObject?.get("url")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
        }

        private fun hasOfficialArtistSignal(item: JsonObject, subtitle: String): Boolean {
            val lowerSub = subtitle.lowercase()
            if (lowerSub.contains("profile") || (lowerSub.contains("channel") && !lowerSub.contains("artist"))) {
                return false
            }
            if (lowerSub.contains("monthly audience") || lowerSub.contains("monthly listener")) {
                return true
            }
            val badges = item.getAsJsonArray("badges") ?: item.getAsJsonArray("subtitleBadges")
            if (badges != null) {
                for (badge in badges) {
                    val raw = badge.toString().uppercase()
                    if (raw.contains("OFFICIAL_ARTIST") || raw.contains("CHECK_CIRCLE") || raw.contains("BADGE_STYLE_TYPE_VERIFIED")) {
                        return true
                    }
                }
            }
            return lowerSub.startsWith("artist")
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

        fun fallbackThumbUrl(videoId: String): String {
            val clean = videoId.trim()
            if (clean.isBlank() || clean.startsWith("http", ignoreCase = true)) return ""
            return "https://i.ytimg.com/vi/$clean/hqdefault.jpg"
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
                ?: item.getAsJsonObject("thumbnail")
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

/**
 * Pure search fallback coordinator (unit-tested independently):
 * runs unfiltered search first (artists + songs); if it fails or returns zero tracks,
 * automatically falls back to songs-only search and only surfaces failure when BOTH fail.
 */
object SearchFallbackCoordinator {
    suspend fun executeWithSongsFallback(
        runUnfiltered: suspend () -> Result<com.listen.samebeat.data.model.SearchResults>,
        runSongsOnly: suspend () -> Result<List<Track>>
    ): Result<com.listen.samebeat.data.model.SearchResults> {
        val primary = runUnfiltered()
        if (primary.isSuccess) {
            val parsed = primary.getOrThrow()
            if (parsed.tracks.isNotEmpty()) {
                return Result.success(parsed)
            }
            val fallback = runSongsOnly()
            return if (fallback.isSuccess) {
                Result.success(parsed.copy(tracks = fallback.getOrDefault(emptyList())))
            } else {
                Result.success(parsed)
            }
        }
        val fallback = runSongsOnly()
        return if (fallback.isSuccess) {
            Result.success(
                com.listen.samebeat.data.model.SearchResults(
                    artists = emptyList(),
                    tracks = fallback.getOrDefault(emptyList())
                )
            )
        } else {
            Result.failure(
                fallback.exceptionOrNull()
                    ?: primary.exceptionOrNull()
                    ?: IllegalStateException("Search failed")
            )
        }
    }
}

/**
 * Pure song-first search ranking & established-artist filtering engine (unit-tested independently):
 * - Keeps Songs FIRST and ranked by relevance while preserving high-ranked InnerTube lyric matches
 *   (tracks whose title doesn't contain the query but ranked high by YouTube Music's lyrics index).
 * - Filters Artists to established/official channels only (>= 100K subscribers/monthly audience,
 *   or official artist badge / top artist match) and rejects ordinary/user/small topic channels.
 * - Caps artists to [MAX_ESTABLISHED_ARTISTS] (3) and only pins a single hero artist above songs
 *   when the query is clearly an established artist name.
 */
object SearchRankingEngine {
    const val MIN_ESTABLISHED_SUBSCRIBERS = 100_000L
    const val MAX_ESTABLISHED_ARTISTS = 3

    data class TrackSearchSignal(
        val playCount: Long = 0L,
        val isTopResultCard: Boolean = false,
        val isOfficialSong: Boolean = false
    )

    private val NON_ALNUM_REGEX = Regex("""[^\p{L}\p{N}\s]+""")
    private val MULTI_SPACE_REGEX = Regex("""\s+""")
    private val SUBSCRIBER_COUNT_REGEX = Regex(
        """(\d+(?:[.,]\d+)?)\s*([KMB])?(?=\s*(?:subscribers?|monthly\s+audience|monthly\s+listeners?|\b))""",
        RegexOption.IGNORE_CASE
    )
    private val PLAY_COUNT_REGEX = Regex(
        """(\d+(?:[.,]\d+)?)\s*([KMB])?\s*(?:plays?|views?|streams?)""",
        RegexOption.IGNORE_CASE
    )
    private val NOISE_KEYWORDS = listOf(
        "cover", "slowed", "reverb", "status", "ringtone",
        "remix", "sped up", "karaoke", "8d audio", "lofi"
    )

    fun normalizeQuery(raw: String): String {
        return raw.lowercase()
            .replace(NON_ALNUM_REGEX, " ")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
    }

    /**
     * Word-boundary noise matcher: [keyword] (single word or multi-word phrase such as
     * "sped up" / "8d audio") must appear as whole token(s), contiguous and in order.
     * Prevents "Discovery", "Recover", "Uncovered" from matching "cover".
     * Inputs may be raw or normalized; both are normalized before tokenizing.
     */
    fun containsNoiseToken(text: String, keyword: String): Boolean {
        val textTokens = normalizeQuery(text).split(' ').filter { it.isNotEmpty() }
        val kwTokens = normalizeQuery(keyword).split(' ').filter { it.isNotEmpty() }
        if (kwTokens.isEmpty() || textTokens.size < kwTokens.size) return false
        for (start in 0..(textTokens.size - kwTokens.size)) {
            var allMatch = true
            for (k in kwTokens.indices) {
                if (textTokens[start + k] != kwTokens[k]) { allMatch = false; break }
            }
            if (allMatch) return true
        }
        return false
    }

    /** True when [title] contains any noise keyword as a whole word / phrase. */
    fun hasNoiseKeyword(title: String): Boolean = NOISE_KEYWORDS.any { containsNoiseToken(title, it) }

    /**
     * Parses human-readable play/view counts such as "1.2B plays", "45M views",
     * "800K plays", or "250,000 views".
     */
    fun parsePlayCount(text: String): Long? {
        if (text.isBlank()) return null
        val cleaned = text.replace(",", "")
        val match = PLAY_COUNT_REGEX.find(cleaned) ?: return null
        val num = match.groupValues[1].toDoubleOrNull() ?: return null
        val suffix = match.groupValues[2].uppercase()
        val multiplier = when (suffix) {
            "B" -> 1_000_000_000.0
            "M" -> 1_000_000.0
            "K" -> 1_000.0
            else -> 1.0
        }
        return (num * multiplier).toLong()
    }

    /**
     * Parses human-readable counts such as "54.2M subscribers", "112M monthly audience",
     * "850K subscribers", "1.2B", or "250,000 subscribers".
     */
    fun parseSubscriberCount(text: String): Long? {
        if (text.isBlank()) return null
        val cleaned = text.replace(",", "")
        val match = SUBSCRIBER_COUNT_REGEX.find(cleaned) ?: return null
        val num = match.groupValues[1].toDoubleOrNull() ?: return null
        val suffix = match.groupValues[2].uppercase()
        val multiplier = when (suffix) {
            "B" -> 1_000_000_000.0
            "M" -> 1_000_000.0
            "K" -> 1_000.0
            else -> 1.0
        }
        return (num * multiplier).toLong()
    }

    fun isEstablishedArtist(artist: SimilarArtistItem, query: String): Boolean {
        val lowerName = artist.name.trim().lowercase()
        val lowerSub = artist.subscriberText.trim().lowercase()
        if (lowerName.isBlank()) return false

        // Reject ordinary user profiles/channels explicitly labeled as non-artists
        if (lowerSub.contains("profile") || (lowerSub.contains("channel") && !lowerSub.contains("artist"))) {
            return false
        }

        val subCount = parseSubscriberCount(artist.subscriberText)

        // Auto-generated "- Topic" channels must have a substantial following to appear
        if (lowerName.endsWith("- topic") || lowerName.endsWith("– topic")) {
            return subCount != null && subCount >= MIN_ESTABLISHED_SUBSCRIBERS
        }

        val normQuery = normalizeQuery(query)
        val normName = normalizeQuery(artist.name)
        val isExactNameMatch = normQuery.isNotBlank() && normName == normQuery

        if (subCount != null) {
            if (subCount >= MIN_ESTABLISHED_SUBSCRIBERS) return true
            // Allow smaller official artists (< 100K) ONLY on an exact artist-name match
            return artist.isOfficialArtist && isExactNameMatch
        }

        // No explicit subscriber count in subtitle: require official artist indicator AND
        // either top-result prominence or strong query match.
        if (!artist.isOfficialArtist) return false
        return artist.isTopResultCard ||
            isExactNameMatch ||
            (normQuery.length >= 4 && normName.startsWith(normQuery))
    }

    fun isClearArtistNameQuery(
        query: String,
        topArtist: SimilarArtistItem,
        tracks: List<Track>
    ): Boolean {
        if (!isEstablishedArtist(topArtist, query)) return false
        val normQuery = normalizeQuery(query)
        val normArtist = normalizeQuery(topArtist.name)
        if (normQuery.isBlank() || normArtist.isBlank()) return false

        if (normArtist == normQuery) return true

        // Allow strong prefix match (e.g. "arijit" -> "arijit singh") ONLY if no top song
        // has an exact title match for the query.
        if (normQuery.length >= 4 && normArtist.startsWith(normQuery)) {
            val hasExactTopSong = tracks.take(3).any { normalizeQuery(it.title) == normQuery }
            if (!hasExactTopSong) return true
        }
        return false
    }

    /**
     * Ranks tracks by relevance + popularity while preserving InnerTube's high-ranked lyric matches:
     * - Boosts Top result card, official Songs, exact/prefix title matches, and high play/view counts.
     * - Gently demotes non-official noise ("cover", "slowed", "reverb", "status", "ringtone",
     *   "remix", "sped up", "karaoke") UNLESS the user explicitly typed that keyword in [query].
     */
    fun rankTracksForQuery(
        tracks: List<Track>,
        query: String,
        pinnedArtist: SimilarArtistItem? = null,
        signals: Map<String, TrackSearchSignal> = emptyMap()
    ): List<Track> {
        val normQuery = normalizeQuery(query)
        if (tracks.size <= 1 || normQuery.isBlank()) return tracks

        val queryTokens = normQuery.split(" ").filter { it.length >= 2 }
        val pinnedArtistNorm = pinnedArtist?.name?.let(::normalizeQuery).orEmpty()
        val pinnedChannelId = pinnedArtist?.channelId.orEmpty()

        return tracks.mapIndexed { index, track ->
            val normTitle = normalizeQuery(track.title)
            val normArtist = normalizeQuery(track.artist)
            val combined = "$normTitle $normArtist"
            val signal = signals[track.id]

            // Strong base score from InnerTube's own popularity + lyrics-indexed ranking
            var score = (60 - index * 4).coerceAtLeast(0)

            // Prioritize InnerTube Top result card & official Song shelf items
            if (signal?.isTopResultCard == true) score += 16
            if (signal?.isOfficialSong == true) score += 8

            // Log-tier popularity boost from parsed play/view counts
            val plays = signal?.playCount ?: 0L
            score += when {
                plays >= 100_000_000L -> 24
                plays >= 10_000_000L -> 18
                plays >= 1_000_000L -> 12
                plays >= 100_000L -> 6
                else -> 0
            }

            // Exact / strong title match bonuses (without penalizing lyric-matched tracks)
            if (normTitle == normQuery) {
                score += 45
            } else if (normQuery.length >= 3 && normTitle.startsWith(normQuery)) {
                score += 18
            } else if (normQuery.length >= 3 && normTitle.contains(normQuery)) {
                score += 12
            } else if (queryTokens.size >= 2 && queryTokens.all { combined.contains(it) }) {
                score += 10
            }

            // Demote non-official noise UNLESS the user explicitly asked for that keyword;
            // if the user DID explicitly ask for a variant (e.g. "slowed", "cover", "lofi"), boost matching tracks!
            val requestedVariantMatched = NOISE_KEYWORDS.any { kw ->
                containsNoiseToken(normQuery, kw) && containsNoiseToken(normTitle, kw)
            }
            if (requestedVariantMatched) {
                score += 36
            }
            val hasUnrequestedNoise = !requestedVariantMatched && NOISE_KEYWORDS.any { kw ->
                containsNoiseToken(normTitle, kw) && !containsNoiseToken(normQuery, kw)
            }
            if (hasUnrequestedNoise) {
                score -= 26
            }

            // For clear artist-name queries, gently prioritize that established artist's tracks
            if (pinnedArtist != null) {
                val matchesArtist = (pinnedChannelId.isNotBlank() && track.artistChannelId == pinnedChannelId) ||
                    (pinnedArtistNorm.isNotBlank() && normArtist.contains(pinnedArtistNorm))
                if (matchesArtist) {
                    score += 22
                }
            }

            Triple(track, score, index)
        }.sortedWith(
            compareByDescending<Triple<Track, Int, Int>> { it.second }
                .thenBy { it.third }
        ).map { it.first }
    }

    fun refineSearchResults(
        raw: com.listen.samebeat.data.model.SearchResults,
        query: String,
        signals: Map<String, TrackSearchSignal> = emptyMap()
    ): com.listen.samebeat.data.model.SearchResults {
        val establishedArtists = raw.artists
            .distinctBy { it.channelId }
            .filter { isEstablishedArtist(it, query) }
            .take(MAX_ESTABLISHED_ARTISTS)

        val topCandidate = establishedArtists.firstOrNull()
        val pinnedArtist = topCandidate?.takeIf {
            isClearArtistNameQuery(query = query, topArtist = it, tracks = raw.tracks)
        }
        val belowArtists = if (pinnedArtist != null) {
            establishedArtists.filterNot { it.channelId == pinnedArtist.channelId }
        } else {
            establishedArtists
        }
        val rankedTracks = rankTracksForQuery(
            tracks = raw.tracks.distinctBy { it.id },
            query = query,
            pinnedArtist = pinnedArtist,
            signals = signals
        )

        return com.listen.samebeat.data.model.SearchResults(
            artists = belowArtists,
            tracks = rankedTracks,
            pinnedTopArtist = pinnedArtist
        )
    }
}

/**
 * Pure, unit-testable InnerTube continuation pagination & reconciliation helper.
 *
 * Guarantees:
 *  - Traverses `continuationItemRenderer` / `nextContinuationData` across all pages up to
 *    [DEFAULT_MAX_PAGES] (20) and [DEFAULT_MAX_ITEMS] (2000), guarding against duplicate tokens.
 *  - Tracks [PaginatedFetchResult.isComplete]: `true` only when pagination terminates cleanly
 *    without a mid-stream error.
 *  - [reconcileFetchedSet] NEVER wipes existing cached items on a partial/failed fetch — it
 *    only replaces the full set after a complete fetch, and merges fetched pages on partial failure.
 */
object InnerTubePaginationHelper {
    const val DEFAULT_MAX_PAGES = 20
    const val DEFAULT_MAX_ITEMS = 2000

    data class PaginatedFetchResult<T>(
        val items: List<T>,
        val pagesFetched: Int,
        val isComplete: Boolean
    )

    fun <T> paginate(
        maxPages: Int = DEFAULT_MAX_PAGES,
        maxItems: Int = DEFAULT_MAX_ITEMS,
        fetchInitial: () -> JsonObject,
        fetchContinuation: (token: String, pageIndex: Int) -> JsonObject,
        extractItems: (JsonObject) -> List<T>,
        extractNextToken: (JsonObject) -> String?,
        keyOf: (T) -> String,
        onContinuationError: ((pageIndex: Int, error: Throwable) -> Unit)? = null
    ): PaginatedFetchResult<T> {
        val safeMaxPages = maxPages.coerceAtLeast(1)
        val safeMaxItems = maxItems.coerceAtLeast(1)
        val firstJson = fetchInitial()

        val collected = LinkedHashMap<String, T>()
        extractItems(firstJson).forEach { item ->
            val key = keyOf(item).trim()
            if (key.isNotEmpty() && collected.size < safeMaxItems) {
                collected.putIfAbsent(key, item)
            }
        }

        val seenTokens = HashSet<String>()
        var nextToken = extractNextToken(firstJson)?.takeIf { it.isNotBlank() }
        var pagesFetched = 1
        var isComplete = true

        while (!nextToken.isNullOrBlank() &&
            pagesFetched < safeMaxPages &&
            collected.size < safeMaxItems &&
            seenTokens.add(nextToken)
        ) {
            val contJson = try {
                fetchContinuation(nextToken, pagesFetched)
            } catch (auth: InnerTubeClient.AuthExpiredException) {
                throw auth
            } catch (t: Throwable) {
                isComplete = false
                onContinuationError?.invoke(pagesFetched, t)
                break
            }

            val beforeSize = collected.size
            extractItems(contJson).forEach { item ->
                val key = keyOf(item).trim()
                if (key.isNotEmpty() && collected.size < safeMaxItems) {
                    collected.putIfAbsent(key, item)
                }
            }
            pagesFetched += 1
            nextToken = extractNextToken(contJson)?.takeIf { it.isNotBlank() }
            if (collected.size == beforeSize && nextToken == null) break
            if (collected.size == beforeSize) break
        }

        return PaginatedFetchResult(
            items = collected.values.toList(),
            pagesFetched = pagesFetched,
            isComplete = isComplete
        )
    }

    /**
     * Safely reconciles [existing] cached items with a paginated [fetched] result:
     *  - Complete non-empty fetch -> authoritative replacement with [fetched.items].
     *  - Complete empty fetch -> keeps [existing] unless [allowEmptyReplacement] is true.
     *  - Partial/incomplete fetch -> merges [fetched.items] ahead of [existing] without dropping
     *    unreached cached items.
     */
    fun <T> reconcileFetchedSet(
        existing: List<T>,
        fetched: PaginatedFetchResult<T>,
        keyOf: (T) -> String,
        allowEmptyReplacement: Boolean = false
    ): List<T> {
        if (fetched.isComplete) {
            if (fetched.items.isNotEmpty() || allowEmptyReplacement || existing.isEmpty()) {
                return fetched.items
            }
            return existing
        }
        if (fetched.items.isEmpty()) {
            return existing
        }
        val merged = LinkedHashMap<String, T>(fetched.items.size + existing.size)
        fetched.items.forEach { item ->
            val key = keyOf(item).trim()
            if (key.isNotEmpty()) merged.putIfAbsent(key, item)
        }
        existing.forEach { item ->
            val key = keyOf(item).trim()
            if (key.isNotEmpty()) merged.putIfAbsent(key, item)
        }
        return merged.values.toList()
    }
}

