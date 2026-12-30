package com.listen.samebeat.data.stream

import android.net.Uri
import android.util.Log
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.listen.samebeat.data.local.SecureCookieStore
import com.listen.samebeat.data.model.Track
import com.listen.samebeat.data.remote.InnerTubeClient
import com.listen.samebeat.playback.GoogleVideoChunkHelper
import com.listen.samebeat.playback.PlaybackHttpClient
import com.listen.samebeat.playback.PreparedStreamRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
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
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.VideoStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

enum class StreamClientId(val label: String) {
    ANDROID_VR("ANDROID_VR"),
    ANDROID_MUSIC("ANDROID_MUSIC"),
    MWEB("MWEB"),
    IOS("IOS"),
    TVHTML5_EMBED("TVHTML5_SIMPLY_EMBEDDED_PLAYER"),
    NEWPIPE_WEB("NewPipeExtractor"),
    WEB_REMIX("WEB_REMIX"),
    WEBVIEW_INTERCEPT("HiddenWebView"),
    DIRECT_URL("DIRECT_URL")
}

data class ClientAttemptTiming(
    val clientLabel: String,
    val elapsedMs: Long,
    val probeMs: Long = 0L,
    val outcome: String
) {
    fun toCompactString(): String = buildString {
        append(clientLabel).append(":").append(elapsedMs).append("ms")
        if (probeMs > 0L) append("(probe ").append(probeMs).append("ms)")
        append("[").append(outcome).append("]")
    }
}

data class ResolveTimingSnapshot(
    val totalResolveMs: Long = 0L,
    val totalProbeMs: Long = 0L,
    val cacheHit: Boolean = false,
    val attempts: List<ClientAttemptTiming> = emptyList()
) {
    fun toClientBreakdownString(): String = attempts.joinToString(" -> ") { it.toCompactString() }

    fun toCompactSummary(): String = buildString {
        append("resolve=").append(totalResolveMs).append("ms")
        append(" probe=").append(totalProbeMs).append("ms")
        if (cacheHit) append(" (cache)")
        if (attempts.isNotEmpty()) {
            append(" | ").append(toClientBreakdownString())
        }
    }
}

data class StreamSource(
    val trackId: String,
    val audioUri: Uri,
    val userAgent: String = DEFAULT_STREAM_USER_AGENT,
    val headers: Map<String, String> = emptyMap(),
    val durationMs: Long = 0L,
    val clientId: StreamClientId = StreamClientId.NEWPIPE_WEB,
    val mimeType: String = "",
    val probeHttpCode: Int? = null,
    val expiresAtMs: Long = System.currentTimeMillis() + DEFAULT_TTL_MS,
    val verifiedAtMs: Long = System.currentTimeMillis(),
    val timingSnapshot: ResolveTimingSnapshot? = null
) {
    fun isExpired(nowMs: Long = System.currentTimeMillis()): Boolean = nowMs >= expiresAtMs

    companion object {
        const val DEFAULT_TTL_MS = 25L * 60L * 1000L // Conservative 25-minute cache TTL
        const val DEFAULT_STREAM_USER_AGENT =
            "com.google.android.apps.youtube.vr.oculus/1.61.48 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
    }
}

data class AudioCandidate(
    val url: String,
    val mimeType: String,
    val bitrate: Int,
    val audioChannels: Int = 2,
    val isMuxed: Boolean = false
)

data class ProbeResult(
    val isPlayable: Boolean,
    val httpCode: Int?,
    val contentType: String?,
    val bytesRead: Int,
    val failureReason: String? = null
)

interface StreamExtractor {
    val lastProbeHttpCode: Int?
    val lastProbeError: String?
    val lastResolveTiming: ResolveTimingSnapshot? get() = null
    val lastWorkingClientLabel: String? get() = null

    suspend fun resolve(
        track: Track,
        dataSaver: Boolean,
        excludedClients: Set<StreamClientId> = emptySet(),
        bypassCache: Boolean = false,
        allowWebView: Boolean = true,
        recordDiagnostics: Boolean = true,
        allowNewPipeFreshReExtract: Boolean = true,
        preferAlternateAudioFormat: Boolean = false,
        avoidAudioItag: String? = null
    ): Result<StreamSource>

    fun invalidateCache(trackId: String)

    fun resetDiagnostics()

    fun blacklistClientForTrack(trackId: String, clientId: StreamClientId)

    fun clearTrackCooldowns(trackId: String)

    fun clearSessionCooldowns(reason: String = "network change") {}

    fun recordPlaybackSuccess(clientId: StreamClientId)

    fun recordPlaybackSuccess(clientId: StreamClientId, streamUrl: String?) {
        recordPlaybackSuccess(clientId)
    }

    fun hasAuthCookies(): Boolean = false

    fun tripVisionOsCircuitBreaker(reason: String = "HTTP 403 @ byte 0") {}

    fun isVisionOsBlocked(nowMs: Long = System.currentTimeMillis()): Boolean = false
}

/**
 * Pure Audio-Only multi-client YouTube / YouTube Music stream resolver:
 * Ordered fallback chain (dead TVHTML5_SIMPLY_EMBEDDED_PLAYER & bare IOS removed; HiddenWebView always dead last):
 *   - With local cookies: ANDROID_MUSIC -> WEB_REMIX -> ANDROID_VR -> NewPipeExtractor -> HiddenWebView
 *   - Anonymous: ANDROID_VR -> NewPipeExtractor -> WEB_REMIX -> HiddenWebView
 *
 * Adaptive fast-start & 403 immunity:
 *  - Promotes the winning playback client (`lastWorkingClient`, including `NewPipeExtractor`) to #1 for
 *    25 minutes after real ExoPlayer `STATE_READY && isPlaying` playback, and automatically demotes it on failure.
 *  - Applies 8-minute session cooldowns for deterministic failures (HTTP 400, bot-check, JS decipher ParsingException,
 *    and `aborted(sabr_only)`) so new songs skip dead clients in 0ms.
 *  - Always keeps `HiddenWebView` dead last, even when the `c=VISIONOS` circuit breaker is active.
 *  - Uses the exact same [PlaybackHttpClient.shared] OkHttpClient and [GoogleVideoChunkHelper]
 *    request builder as [com.listen.samebeat.playback.ChunkedRangeHttpDataSource].
 *  - Records per-client elapsed ms, total `resolveMs`, and `probeMs` for Diagnostics.
 */
class YouTubeStreamExtractor(
    private val cookieStore: SecureCookieStore? = null,
    private val webViewResolver: HiddenWebViewStreamResolver? = null,
    internal val streamHttpClient: OkHttpClient = PlaybackHttpClient.shared
) : StreamExtractor {

    private val innerTubeHttpClient = OkHttpClient.Builder()
        .connectTimeout(3_500L, TimeUnit.MILLISECONDS)
        .readTimeout(3_500L, TimeUnit.MILLISECONDS)
        .callTimeout(4_000L, TimeUnit.MILLISECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val newPipeHttpClient = OkHttpClient.Builder()
        .connectTimeout(6_000L, TimeUnit.MILLISECONDS)
        .readTimeout(10_000L, TimeUnit.MILLISECONDS)
        .callTimeout(12_000L, TimeUnit.MILLISECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val streamCache = ConcurrentHashMap<String, StreamSource>()
    private val clientCooldownUntilMs = ConcurrentHashMap<String, Long>()
    private val sessionClientCooldownUntilMs = ConcurrentHashMap<StreamClientId, Long>()

    @Volatile
    private var stickyWorkingClient: StreamClientId? = null

    @Volatile
    private var stickyWorkingClientUntilMs: Long = 0L

    @Volatile
    private var visionOsBlockedUntilMs: Long = 0L

    @Volatile
    private var lastNewPipeReturnedOnlyVisionOs: Boolean = false

    @Volatile
    private var cachedVisitorData: String? = null

    @Volatile
    private var cachedWebRemixVersion: String = FALLBACK_WEB_REMIX_VERSION

    @Volatile
    private var cachedSignatureTimestamp: Int? = null

    @Volatile
    private var lastVisitorBootstrapMs: Long = 0L

    @Volatile
    private var newPipeInitialized = false

    @Volatile
    override var lastProbeHttpCode: Int? = null
        private set

    @Volatile
    override var lastProbeError: String? = null
        private set

    @Volatile
    override var lastResolveTiming: ResolveTimingSnapshot? = null
        private set

    override val lastWorkingClientLabel: String?
        get() = activeLastWorkingClient()?.label

    override fun resetDiagnostics() {
        lastProbeHttpCode = null
        lastProbeError = null
        lastResolveTiming = null
    }

    override fun hasAuthCookies(): Boolean {
        val creds = cookieStore?.getCredentials()
        return creds != null && creds.rawCookieHeader.isNotBlank() && creds.sapisid.isNotBlank()
    }

    internal fun activeLastWorkingClient(nowMs: Long = System.currentTimeMillis()): StreamClientId? {
        val client = stickyWorkingClient ?: return null
        if (nowMs >= stickyWorkingClientUntilMs) {
            stickyWorkingClient = null
            stickyWorkingClientUntilMs = 0L
            return null
        }
        return client
    }

    internal fun demoteLastWorkingClient(clientId: StreamClientId) {
        if (stickyWorkingClient == clientId) {
            stickyWorkingClient = null
            stickyWorkingClientUntilMs = 0L
            runCatching {
                Log.i(TAG, "[SameBeatPlayback] Demoted sticky lastWorkingClient (${clientId.label})")
            }
        }
    }

    internal fun isClientOnSessionCooldown(
        clientId: StreamClientId,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val until = sessionClientCooldownUntilMs[clientId] ?: return false
        if (nowMs >= until) {
            sessionClientCooldownUntilMs.remove(clientId, until)
            return false
        }
        return true
    }

    internal fun recordSessionCooldownIfDeterministic(
        clientId: StreamClientId,
        errorMessage: String?,
        nowMs: Long = System.currentTimeMillis()
    ): Long? {
        val cooldownMs = deterministicCooldownMsForError(clientId, errorMessage) ?: return null
        sessionClientCooldownUntilMs[clientId] = nowMs + cooldownMs
        runCatching {
            Log.w(
                TAG,
                "[SameBeatPlayback] Session cooldown ${cooldownMs / 60_000}m for ${clientId.label} (deterministic failure: ${errorMessage?.take(80)})"
            )
        }
        return cooldownMs
    }

    override fun tripVisionOsCircuitBreaker(reason: String) {
        tripVisionOsCircuitBreaker(System.currentTimeMillis(), reason)
    }

    internal fun tripVisionOsCircuitBreaker(nowMs: Long, reason: String = "HTTP 403 @ byte 0") {
        val nextUntil = maxOf(visionOsBlockedUntilMs, nowMs + VISIONOS_CIRCUIT_BREAKER_MS)
        visionOsBlockedUntilMs = nextUntil
        streamCache.entries.removeIf { entry ->
            val uriString = runCatching { entry.value.audioUri.toString() }.getOrDefault("")
            uriString.isNotBlank() && GoogleVideoChunkHelper.isVisionOsUrl(uriString)
        }
        demoteLastWorkingClient(StreamClientId.NEWPIPE_WEB)
        runCatching {
            Log.w(
                TAG,
                "[SameBeatPlayback] Tripped c=VISIONOS circuit breaker for ${VISIONOS_CIRCUIT_BREAKER_MS / 60_000}m ($reason)"
            )
        }
    }

    override fun isVisionOsBlocked(nowMs: Long): Boolean {
        return visionOsBlockedUntilMs > 0L && nowMs < visionOsBlockedUntilMs
    }

    private fun cacheKey(trackId: String, dataSaver: Boolean): String =
        "$trackId|${if (dataSaver) "DS" else "HQ"}"

    private fun cooldownKey(trackId: String, clientId: StreamClientId): String =
        "$trackId|${clientId.name}"

    internal fun isClientOnCooldown(
        trackId: String,
        clientId: StreamClientId,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val key = cooldownKey(trackId.trim(), clientId)
        val until = clientCooldownUntilMs[key] ?: return false
        if (nowMs >= until) {
            clientCooldownUntilMs.remove(key, until)
            return false
        }
        return true
    }

    override fun invalidateCache(trackId: String) {
        val prefix = "$trackId|"
        streamCache.keys.filter { it.startsWith(prefix) }.forEach { streamCache.remove(it) }
        runCatching { Log.d(TAG, "Invalidated stream cache for track=$trackId") }
    }

    override fun blacklistClientForTrack(trackId: String, clientId: StreamClientId) {
        blacklistClientForTrack(trackId, clientId, System.currentTimeMillis())
    }

    internal fun blacklistClientForTrack(
        trackId: String,
        clientId: StreamClientId,
        nowMs: Long,
        overrideCooldownMs: Long? = null
    ) {
        val cleanId = trackId.trim()
        if (cleanId.isBlank() || clientId == StreamClientId.DIRECT_URL) return
        val cooldownMs = overrideCooldownMs ?: when {
            clientId == StreamClientId.NEWPIPE_WEB -> NEWPIPE_COOLDOWN_MS
            else -> OTHER_CLIENT_COOLDOWN_MS
        }
        clientCooldownUntilMs[cooldownKey(cleanId, clientId)] = nowMs + cooldownMs
        invalidateCache(cleanId)
        demoteLastWorkingClient(clientId)
        runCatching {
            Log.w(
                TAG,
                "[SameBeatPlayback] Cooldown ${cooldownMs / 1000}s for ($cleanId, ${clientId.label})"
            )
        }
    }

    override fun clearTrackCooldowns(trackId: String) {
        val cleanId = trackId.trim()
        if (cleanId.isBlank()) return
        val prefix = "$cleanId|"
        clientCooldownUntilMs.keys.filter { it.startsWith(prefix) }.forEach { clientCooldownUntilMs.remove(it) }
    }

    override fun clearSessionCooldowns(reason: String) {
        sessionClientCooldownUntilMs.clear()
        clientCooldownUntilMs.clear()
        visionOsBlockedUntilMs = 0L
        streamCache.clear()
        cachedVisitorData = null
        lastVisitorBootstrapMs = 0L
        PlaybackHttpClient.evictAllConnections()
        runCatching { newPipeHttpClient.connectionPool.evictAll() }
        runCatching {
            Log.i(
                TAG,
                "[SameBeatPlayback] Cleared session cooldowns, VisionOS breaker, connection pools, and IP-bound cache ($reason)"
            )
        }
    }

    override fun recordPlaybackSuccess(clientId: StreamClientId) {
        recordPlaybackSuccess(clientId, null)
    }

    override fun recordPlaybackSuccess(clientId: StreamClientId, streamUrl: String?) {
        recordPlaybackSuccess(clientId, streamUrl, System.currentTimeMillis())
    }

    internal fun recordPlaybackSuccess(
        clientId: StreamClientId,
        streamUrl: String?,
        nowMs: Long
    ) {
        if (clientId == StreamClientId.DIRECT_URL ||
            clientId == StreamClientId.IOS ||
            clientId == StreamClientId.TVHTML5_EMBED ||
            clientId == StreamClientId.WEBVIEW_INTERCEPT
        ) return
        val changed = stickyWorkingClient != clientId
        stickyWorkingClient = clientId
        stickyWorkingClientUntilMs = nowMs + STICKY_CLIENT_TTL_MS
        sessionClientCooldownUntilMs.remove(clientId)
        if (clientId == StreamClientId.NEWPIPE_WEB) {
            visionOsBlockedUntilMs = 0L
        }
        if (changed) {
            runCatching {
                Log.i(
                    TAG,
                    "[SameBeatPlayback] Promoted sticky lastWorkingClient -> ${clientId.label} (TTL ${STICKY_CLIENT_TTL_MS / 60_000}m)"
                )
            }
        }
    }

    private fun ensureNewPipeInitialized() {
        if (newPipeInitialized) return
        synchronized(this) {
            if (!newPipeInitialized) {
                NewPipe.init(OkHttpNewPipeDownloader(newPipeHttpClient))
                newPipeInitialized = true
            }
        }
    }

    override suspend fun resolve(
        track: Track,
        dataSaver: Boolean,
        excludedClients: Set<StreamClientId>,
        bypassCache: Boolean,
        allowWebView: Boolean,
        recordDiagnostics: Boolean,
        allowNewPipeFreshReExtract: Boolean,
        preferAlternateAudioFormat: Boolean,
        avoidAudioItag: String?
    ): Result<StreamSource> = withContext(Dispatchers.IO) {
        val totalStartNs = System.nanoTime()
        val totalProbeMsAcc = java.util.concurrent.atomic.AtomicLong(0L)
        val attemptTimings = mutableListOf<ClientAttemptTiming>()

        if (recordDiagnostics) {
            resetDiagnostics()
        }
        val rawId = track.id.trim()
        if (rawId.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Track has an empty ID."))
        }

        // Direct http(s) media URL passthrough (still probed!)
        if (rawId.startsWith("http://") || rawId.startsWith("https://")) {
            val probeStartNs = System.nanoTime()
            val probe = probeStreamUrl(
                url = rawId,
                userAgent = StreamSource.DEFAULT_STREAM_USER_AGENT,
                headers = emptyMap(),
                recordDiagnostics = recordDiagnostics
            )
            val probeMs = ((System.nanoTime() - probeStartNs) / 1_000_000L).coerceAtLeast(0L)
            val totalMs = ((System.nanoTime() - totalStartNs) / 1_000_000L).coerceAtLeast(0L)
            val snap = ResolveTimingSnapshot(
                totalResolveMs = totalMs,
                totalProbeMs = probeMs,
                cacheHit = false,
                attempts = listOf(
                    ClientAttemptTiming(
                        clientLabel = StreamClientId.DIRECT_URL.label,
                        elapsedMs = totalMs,
                        probeMs = probeMs,
                        outcome = if (probe.isPlayable) "OK(${probe.httpCode})" else "FAIL"
                    )
                )
            )
            if (recordDiagnostics) lastResolveTiming = snap
            if (!probe.isPlayable) {
                return@withContext Result.failure(
                    IllegalStateException("Direct URL probe failed (${probe.failureReason})")
                )
            }
            val uri = Uri.parse(rawId)
            return@withContext Result.success(
                StreamSource(
                    trackId = rawId,
                    audioUri = uri,
                    durationMs = track.durationMs,
                    clientId = StreamClientId.DIRECT_URL,
                    mimeType = probe.contentType.orEmpty(),
                    probeHttpCode = probe.httpCode,
                    verifiedAtMs = System.currentTimeMillis(),
                    timingSnapshot = snap
                )
            )
        }

        val ytmCreds = cookieStore?.getCredentials()
        val hasAuthCookies = ytmCreds != null &&
            ytmCreds.rawCookieHeader.isNotBlank() &&
            ytmCreds.sapisid.isNotBlank()

        val nowMs = System.currentTimeMillis()
        val visionOsBlocked = isVisionOsBlocked(nowMs)
        val activeSticky = activeLastWorkingClient(nowMs)
        val allKnownClients = buildList {
            addAll(DEFAULT_CLIENT_ORDER)
            if (hasAuthCookies && StreamClientId.ANDROID_MUSIC !in this) {
                add(StreamClientId.ANDROID_MUSIC)
            }
            if (hasAuthCookies && StreamClientId.MWEB !in this) {
                add(StreamClientId.MWEB)
            }
        }
        val sessionCooledDown = allKnownClients.filter {
            it !in excludedClients && isClientOnSessionCooldown(it, nowMs)
        }.toSet()
        val trackAndCallerExcluded = buildSet {
            addAll(excludedClients)
            add(StreamClientId.IOS) // Bare un-PO-tokened IOS returns 206 on probes then 403 on real playback
            add(StreamClientId.TVHTML5_EMBED) // Broadly 403-blocked by YouTube
            if (!allowWebView) {
                add(StreamClientId.WEBVIEW_INTERCEPT)
            }
            allKnownClients.forEach { clientId ->
                // NEVER let a per-track cooldown block authenticated fallback clients when local cookies exist.
                if (hasAuthCookies && clientId in AUTHENTICATED_FALLBACK_CLIENTS) {
                    return@forEach
                }
                if (isClientOnCooldown(rawId, clientId, nowMs)) {
                    add(clientId)
                }
            }
        }
        val effectiveExcluded = trackAndCallerExcluded + sessionCooledDown

        val key = cacheKey(rawId, dataSaver)
        if (!bypassCache) {
            val cached = streamCache[key]
            val cachedUrl = cached?.let { runCatching { it.audioUri.toString() }.getOrDefault("") }.orEmpty()
            if (cached != null && visionOsBlocked && activeSticky != StreamClientId.NEWPIPE_WEB && GoogleVideoChunkHelper.isVisionOsUrl(cachedUrl)) {
                streamCache.remove(key)
            } else if (cached != null && !cached.isExpired(nowMs) && cached.clientId !in trackAndCallerExcluded) {
                if (shouldSkipCacheReprobe(cached.verifiedAtMs, nowMs)) {
                    val elapsedMs = ((System.nanoTime() - totalStartNs) / 1_000_000L).coerceAtLeast(0L)
                    val snap = ResolveTimingSnapshot(
                        totalResolveMs = elapsedMs,
                        totalProbeMs = 0L,
                        cacheHit = true,
                        attempts = listOf(ClientAttemptTiming(cached.clientId.label, elapsedMs, 0L, "CACHE"))
                    )
                    val refreshed = cached.copy(timingSnapshot = snap)
                    if (recordDiagnostics) {
                        lastProbeHttpCode = refreshed.probeHttpCode
                        lastProbeError = null
                        lastResolveTiming = snap
                    }
                    runCatching {
                        Log.i(
                            TAG,
                            "[SameBeatPlayback] Fresh cache hit track=$rawId ${snap.toCompactSummary()}"
                        )
                    }
                    return@withContext Result.success(refreshed)
                }
                val probeStartNs = System.nanoTime()
                val quickProbe = probeStreamUrl(
                    url = cachedUrl,
                    userAgent = cached.userAgent,
                    headers = cached.headers,
                    recordDiagnostics = recordDiagnostics
                )
                val probeMs = ((System.nanoTime() - probeStartNs) / 1_000_000L).coerceAtLeast(0L)
                totalProbeMsAcc.addAndGet(probeMs)
                if (quickProbe.isPlayable) {
                    val elapsedMs = ((System.nanoTime() - totalStartNs) / 1_000_000L).coerceAtLeast(0L)
                    val snap = ResolveTimingSnapshot(
                        totalResolveMs = elapsedMs,
                        totalProbeMs = totalProbeMsAcc.get(),
                        cacheHit = true,
                        attempts = listOf(
                            ClientAttemptTiming(
                                clientLabel = cached.clientId.label,
                                elapsedMs = elapsedMs,
                                probeMs = probeMs,
                                outcome = "CACHE(${quickProbe.httpCode})"
                            )
                        )
                    )
                    val refreshed = cached.copy(
                        probeHttpCode = quickProbe.httpCode,
                        verifiedAtMs = System.currentTimeMillis(),
                        timingSnapshot = snap
                    )
                    streamCache[key] = refreshed
                    if (recordDiagnostics) {
                        lastProbeError = null
                        lastResolveTiming = snap
                    }
                    runCatching {
                        Log.i(
                            TAG,
                            "[SameBeatPlayback] Cache hit verified track=$rawId ${snap.toCompactSummary()}"
                        )
                    }
                    return@withContext Result.success(refreshed)
                } else {
                    streamCache.remove(key)
                    attemptTimings.add(
                        ClientAttemptTiming(
                            clientLabel = "${cached.clientId.label}(cache)",
                            elapsedMs = probeMs,
                            probeMs = probeMs,
                            outcome = "STALE"
                        )
                    )
                    runCatching {
                        Log.w(
                            TAG,
                            "[SameBeatPlayback] Cached stream stale for $rawId (${quickProbe.failureReason}); re-resolving"
                        )
                    }
                }
            }
        }

        val errors = mutableListOf<String>()

        val innerTubeConfigs = mapOf(
            StreamClientId.ANDROID_VR to PlayerClientConfig(
                id = StreamClientId.ANDROID_VR,
                name = "ANDROID_VR",
                version = "1.61.48",
                userAgent = "com.google.android.apps.youtube.vr.oculus/1.61.48 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
                clientNameHeader = "28",
                endpointUrl = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false",
                origin = "https://www.youtube.com",
                extraFields = mapOf(
                    "androidSdkVersion" to 32,
                    "deviceMake" to "Oculus",
                    "deviceModel" to "Quest 3",
                    "osName" to "Android",
                    "osVersion" to "12L"
                ),
                sendWebOriginHeaders = false,
                sendWebOriginOnStream = false,
                useYouTubeMusicAuth = false,
                includeSignatureTimestamp = false
            ),
            StreamClientId.ANDROID_MUSIC to PlayerClientConfig(
                id = StreamClientId.ANDROID_MUSIC,
                name = "ANDROID_MUSIC",
                version = ANDROID_MUSIC_CLIENT_VERSION,
                userAgent = GoogleVideoChunkHelper.ANDROID_MUSIC_USER_AGENT,
                clientNameHeader = "21",
                endpointUrl = "https://music.youtube.com/youtubei/v1/player?prettyPrint=false",
                origin = "https://music.youtube.com",
                extraFields = mapOf(
                    "androidSdkVersion" to 34,
                    "deviceMake" to "Google",
                    "deviceModel" to "Pixel 8",
                    "osName" to "Android",
                    "osVersion" to "14"
                ),
                sendWebOriginHeaders = false,
                sendWebOriginOnStream = false,
                useYouTubeMusicAuth = false,
                includeSignatureTimestamp = false
            ),
            StreamClientId.MWEB to PlayerClientConfig(
                id = StreamClientId.MWEB,
                name = "MWEB",
                version = FALLBACK_MWEB_VERSION,
                userAgent = WEB_REMIX_USER_AGENT,
                clientNameHeader = "2",
                endpointUrl = "https://m.youtube.com/youtubei/v1/player?prettyPrint=false",
                origin = "https://m.youtube.com",
                extraFields = mapOf("platform" to "MOBILE"),
                sendWebOriginHeaders = true,
                sendWebOriginOnStream = true,
                useYouTubeMusicAuth = true,
                includeSignatureTimestamp = true
            ),
            StreamClientId.WEB_REMIX to PlayerClientConfig(
                id = StreamClientId.WEB_REMIX,
                name = "WEB_REMIX",
                version = cachedWebRemixVersion,
                userAgent = WEB_REMIX_USER_AGENT,
                clientNameHeader = "67",
                endpointUrl = "https://music.youtube.com/youtubei/v1/player?prettyPrint=false",
                origin = "https://music.youtube.com",
                extraFields = emptyMap(),
                sendWebOriginHeaders = true,
                sendWebOriginOnStream = true,
                useYouTubeMusicAuth = true,
                includeSignatureTimestamp = true
            )
        )

        // Only demote NewPipe behind authenticated fallbacks when NewPipe itself is excluded/cooled-down.
        val newPipeBlockedOnTrack = hasAuthCookies && (
            StreamClientId.NEWPIPE_WEB in effectiveExcluded ||
                isClientOnCooldown(rawId, StreamClientId.NEWPIPE_WEB, nowMs)
            )
        val initialPlan = buildOrderedClientPlan(
            preferredClient = activeSticky,
            excludedClients = effectiveExcluded,
            hasAuthCookies = hasAuthCookies,
            preferAuthenticatedFallback = newPipeBlockedOnTrack,
            visionOsCircuitOpen = visionOsBlocked
        )

        // Include any default client skipped due to cooldown/exclusion in diagnostics & timing summary
        allKnownClients.forEach { defaultClient ->
            if (defaultClient !in initialPlan) {
                val (reason, skipTag) = when {
                    defaultClient == StreamClientId.WEBVIEW_INTERCEPT && !allowWebView ->
                        "skipped (disabled for background pre-resolve)" to "SKIP(no-wv)"
                    defaultClient in sessionCooledDown ->
                        "skipped (8m cooldown after deterministic failure)" to "SKIP(cd)"
                    isClientOnCooldown(rawId, defaultClient, nowMs) ->
                        "skipped (short cooldown after prior 403/bot-block)" to "SKIP(track-cd)"
                    else ->
                        "skipped (excluded for current retry)" to "SKIP(excl)"
                }
                errors.add("${defaultClient.label}: $reason")
                attemptTimings.add(ClientAttemptTiming(defaultClient.label, 0L, 0L, skipTag))
            }
        }

        val attemptedClients = mutableSetOf<StreamClientId>()
        var triedVisionOs = false
        var newPipeAttemptedThisResolve = false
        var newPipeImmediate403RetryUsed = false
        var newPipeHitBotBlock = false
        var newPipeFailedWithFlaky403 = false
        var anyApiClientHitBotBlock = false
        var botBlockDetected = false

        suspend fun runClientPass(clientsToRun: MutableList<StreamClientId>): StreamSource? {
            while (clientsToRun.isNotEmpty()) {
                ensureActive()
                val clientId = clientsToRun.removeAt(0)
                attemptedClients.add(clientId)
                val remainingNonWebView = clientsToRun.count { it != StreamClientId.WEBVIEW_INTERCEPT }
                val allowVisionOs = (clientId == activeSticky) || shouldAllowVisionOsFallback(
                    visionOsCircuitOpen = visionOsBlocked,
                    remainingNonWebViewClientsAfterCurrent = remainingNonWebView
                )
                val skipProbe = shouldSkipPrePlaybackProbe(
                    clientId = clientId,
                    stickyWorkingClient = activeSticky,
                    bypassCache = bypassCache
                )
                val failedItagRef = if (clientId == StreamClientId.NEWPIPE_WEB) {
                    java.util.concurrent.atomic.AtomicReference<String?>(null)
                } else {
                    null
                }
                if (clientId == StreamClientId.NEWPIPE_WEB) {
                    newPipeAttemptedThisResolve = true
                    if (allowVisionOs) {
                        triedVisionOs = true
                    }
                }
                val attemptStartNs = System.nanoTime()
                val attemptProbeMsAcc = java.util.concurrent.atomic.AtomicLong(0L)
                val res = when (clientId) {
                    StreamClientId.NEWPIPE_WEB -> resolveViaNewPipe(
                        videoId = rawId,
                        dataSaver = dataSaver,
                        allowVisionOs = allowVisionOs,
                        skipProbe = skipProbe,
                        probeTimeAccMs = attemptProbeMsAcc,
                        recordDiagnostics = recordDiagnostics,
                        preferAlternateFormat = preferAlternateAudioFormat,
                        avoidItag = avoidAudioItag,
                        useFreshConnectionForProbe = bypassCache,
                        tripVisionOsBreakerOn403 = false,
                        failedItagOut = failedItagRef
                    )
                    StreamClientId.WEBVIEW_INTERCEPT -> resolveViaHiddenWebView(
                        videoId = rawId,
                        fallbackDurationMs = track.durationMs,
                        allowVisionOs = allowVisionOs,
                        probeTimeAccMs = attemptProbeMsAcc,
                        recordDiagnostics = recordDiagnostics,
                        fastBotBlockTimeout = anyApiClientHitBotBlock
                    )
                    else -> {
                        val cfg = innerTubeConfigs[clientId] ?: continue
                        resolveViaInnerTubePlayer(
                            videoId = rawId,
                            cfg = cfg,
                            dataSaver = dataSaver,
                            ytmCreds = ytmCreds,
                            allowVisionOs = allowVisionOs,
                            skipProbe = skipProbe,
                            probeTimeAccMs = attemptProbeMsAcc,
                            recordDiagnostics = recordDiagnostics
                        )
                    }
                }
                val attemptElapsedMs = ((System.nanoTime() - attemptStartNs) / 1_000_000L).coerceAtLeast(0L)
                val attemptProbeMs = attemptProbeMsAcc.get()
                totalProbeMsAcc.addAndGet(attemptProbeMs)
                val failure = res.exceptionOrNull()
                if (failure is CancellationException) {
                    throw failure
                }
                if (res.isSuccess) {
                    val source = res.getOrThrow()
                    val outcomeLabel = when {
                        skipProbe -> "OK(skip-probe)"
                        source.probeHttpCode != null -> "OK(${source.probeHttpCode})"
                        else -> "OK"
                    }
                    attemptTimings.add(ClientAttemptTiming(clientId.label, attemptElapsedMs, attemptProbeMs, outcomeLabel))
                    val totalResolveMs = ((System.nanoTime() - totalStartNs) / 1_000_000L).coerceAtLeast(0L)
                    val snap = ResolveTimingSnapshot(
                        totalResolveMs = totalResolveMs,
                        totalProbeMs = totalProbeMsAcc.get(),
                        cacheHit = false,
                        attempts = attemptTimings.toList()
                    )
                    val stamped = source.copy(
                        verifiedAtMs = System.currentTimeMillis(),
                        timingSnapshot = snap
                    )
                    streamCache[key] = stamped
                    if (recordDiagnostics) {
                        lastProbeError = null
                        lastResolveTiming = snap
                    }
                    runCatching {
                        Log.i(
                            TAG,
                            "[SameBeatPlayback] Resolved track=$rawId client=${clientId.label} " +
                                "mime=${stamped.mimeType} http=${stamped.probeHttpCode} ${snap.toCompactSummary()}"
                        )
                    }
                    return stamped
                } else {
                    var msg = failure?.message ?: "failed"
                    attemptTimings.add(
                        ClientAttemptTiming(
                            clientLabel = clientId.label,
                            elapsedMs = attemptElapsedMs,
                            probeMs = attemptProbeMs,
                            outcome = classifyTimingFailureTag(msg)
                        )
                    )
                    if (shouldRunImmediateNewPipe403Retry(
                            clientId = clientId,
                            errorMessage = msg,
                            allowImmediateRetry = allowNewPipeFreshReExtract,
                            alreadyRetriedImmediately = newPipeImmediate403RetryUsed
                        )
                    ) {
                        newPipeImmediate403RetryUsed = true
                        runCatching {
                            Log.w(TAG, "[SameBeatPlayback] Client ${clientId.label} failed for $rawId (${attemptElapsedMs}ms): $msg")
                        }
                        errors.add("${clientId.label}: $msg")
                        streamCache.remove(key)
                        PlaybackHttpClient.evictAllConnections()
                        runCatching { newPipeHttpClient.connectionPool.evictAll() }
                        runCatching {
                            org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager.clearAllCaches()
                        }
                        val nextAvoidItag = failedItagRef?.get() ?: avoidAudioItag
                        runCatching {
                            Log.i(
                                TAG,
                                "[SameBeatPlayback] NewPipeExtractor hit transient 403 for $rawId " +
                                    "(avoidItag=${nextAvoidItag.orEmpty()}); waiting ${NEWPIPE_IMMEDIATE_403_RETRY_DELAY_MS}ms for immediate fresh re-extract"
                            )
                        }
                        delay(NEWPIPE_IMMEDIATE_403_RETRY_DELAY_MS)
                        ensureActive()
                        val retryStartNs = System.nanoTime()
                        val retryProbeMsAcc = java.util.concurrent.atomic.AtomicLong(0L)
                        val retryRes = resolveViaNewPipe(
                            videoId = rawId,
                            dataSaver = dataSaver,
                            allowVisionOs = allowVisionOs,
                            skipProbe = false,
                            probeTimeAccMs = retryProbeMsAcc,
                            recordDiagnostics = recordDiagnostics,
                            preferAlternateFormat = true,
                            avoidItag = nextAvoidItag,
                            useFreshConnectionForProbe = true,
                            tripVisionOsBreakerOn403 = false
                        )
                        val retryElapsedMs = ((System.nanoTime() - retryStartNs) / 1_000_000L).coerceAtLeast(0L)
                        val retryProbeMs = retryProbeMsAcc.get()
                        totalProbeMsAcc.addAndGet(retryProbeMs)
                        val retryFailure = retryRes.exceptionOrNull()
                        if (retryFailure is CancellationException) {
                            throw retryFailure
                        }
                        if (retryRes.isSuccess) {
                            val retrySource = retryRes.getOrThrow()
                            val retryOutcome = retrySource.probeHttpCode?.let { "OK($it)" } ?: "OK"
                            attemptTimings.add(
                                ClientAttemptTiming("NewPipeExtractor(retry)", retryElapsedMs, retryProbeMs, retryOutcome)
                            )
                            val totalResolveMs = ((System.nanoTime() - totalStartNs) / 1_000_000L).coerceAtLeast(0L)
                            val snap = ResolveTimingSnapshot(
                                totalResolveMs = totalResolveMs,
                                totalProbeMs = totalProbeMsAcc.get(),
                                cacheHit = false,
                                attempts = attemptTimings.toList()
                            )
                            val stamped = retrySource.copy(
                                verifiedAtMs = System.currentTimeMillis(),
                                timingSnapshot = snap
                            )
                            streamCache[key] = stamped
                            if (recordDiagnostics) {
                                lastProbeError = null
                                lastResolveTiming = snap
                            }
                            runCatching {
                                Log.i(
                                    TAG,
                                    "[SameBeatPlayback] Immediate NewPipeExtractor retry succeeded track=$rawId " +
                                        "mime=${stamped.mimeType} http=${stamped.probeHttpCode} ${snap.toCompactSummary()}"
                                )
                            }
                            return stamped
                        }
                        val retryMsg = retryFailure?.message ?: "failed"
                        attemptTimings.add(
                            ClientAttemptTiming(
                                clientLabel = "NewPipeExtractor(retry)",
                                elapsedMs = retryElapsedMs,
                                probeMs = retryProbeMs,
                                outcome = classifyTimingFailureTag(retryMsg)
                            )
                        )
                        runCatching {
                            Log.w(TAG, "[SameBeatPlayback] Immediate NewPipeExtractor retry failed for $rawId (${retryElapsedMs}ms): $retryMsg")
                        }
                        errors.add("NewPipeExtractor(retry): $retryMsg")
                        msg = retryMsg
                        if (msg.contains("403", ignoreCase = true) && lastNewPipeReturnedOnlyVisionOs) {
                            tripVisionOsCircuitBreaker(
                                System.currentTimeMillis(),
                                "probe HTTP 403 after immediate retry (c=VISIONOS)"
                            )
                        }
                    } else {
                        runCatching { Log.w(TAG, "[SameBeatPlayback] Client ${clientId.label} failed for $rawId (${attemptElapsedMs}ms): $msg") }
                        errors.add("${clientId.label}: $msg")
                        if (clientId == StreamClientId.NEWPIPE_WEB &&
                            msg.contains("403", ignoreCase = true) &&
                            lastNewPipeReturnedOnlyVisionOs
                        ) {
                            tripVisionOsCircuitBreaker(
                                System.currentTimeMillis(),
                                "probe HTTP 403 (c=VISIONOS)"
                            )
                        }
                    }
                    demoteLastWorkingClient(clientId)
                    recordSessionCooldownIfDeterministic(clientId, msg, System.currentTimeMillis())
                    val hitBotCheck = isBotCheckOrLoginRequired(msg)
                    if (clientId == StreamClientId.NEWPIPE_WEB) {
                        if (hitBotCheck) {
                            newPipeHitBotBlock = true
                        }
                        if (msg.contains("403", ignoreCase = true) || msg.contains("410", ignoreCase = true)) {
                            newPipeFailedWithFlaky403 = true
                        }
                    }
                    if (hitBotCheck && clientId != StreamClientId.WEBVIEW_INTERCEPT) {
                        anyApiClientHitBotBlock = true
                    }
                    if (hitBotCheck && clientId !in AUTHENTICATED_FALLBACK_CLIENTS && clientId != StreamClientId.WEBVIEW_INTERCEPT) {
                        blacklistClientForTrack(
                            trackId = rawId,
                            clientId = clientId,
                            nowMs = System.currentTimeMillis(),
                            overrideCooldownMs = BOT_BLOCK_COOLDOWN_MS
                        )
                        if (hasAuthCookies && !botBlockDetected) {
                            botBlockDetected = true
                            val reordered = promoteAuthenticatedClients(clientsToRun)
                            clientsToRun.clear()
                            clientsToRun.addAll(reordered)
                            runCatching {
                                Log.i(
                                    TAG,
                                    "[SameBeatPlayback] Bot-check hit on ${clientId.label}; promoting authenticated fallbacks -> ${clientsToRun.map { it.label }}"
                                )
                            }
                        }
                    }
                }
            }
            return null
        }

        runClientPass(initialPlan.toMutableList())?.let {
            return@withContext Result.success(it)
        }

        // Safety net: if all primary clients failed and we haven't hit a VPN bot-block,
        // retry cooled-down API clients once (never re-running cooled-down HiddenWebView).
        if (!anyApiClientHitBotBlock) {
            val cooledDownRetryPlan = buildOrderedClientPlan(
                preferredClient = null,
                excludedClients = trackAndCallerExcluded + attemptedClients + StreamClientId.WEBVIEW_INTERCEPT,
                hasAuthCookies = hasAuthCookies,
                preferAuthenticatedFallback = newPipeBlockedOnTrack,
                visionOsCircuitOpen = visionOsBlocked
            )
            if (cooledDownRetryPlan.isNotEmpty()) {
                runCatching {
                    Log.i(
                        TAG,
                        "[SameBeatPlayback] Primary clients exhausted for $rawId; retrying cooled-down clients -> ${cooledDownRetryPlan.map { it.label }}"
                    )
                }
                runClientPass(cooledDownRetryPlan.toMutableList())?.let {
                    return@withContext Result.success(it)
                }
            }
        }

        // Safety-net re-extract: never lock out NewPipeExtractor on a single flaky c=VISIONOS 403.
        if (shouldRunNewPipeSafetyNetReExtract(
                allowNewPipeFreshReExtract = allowNewPipeFreshReExtract && !newPipeImmediate403RetryUsed,
                newPipeHitBotBlock = newPipeHitBotBlock,
                newPipeAttemptedThisResolve = newPipeAttemptedThisResolve,
                newPipeFailedWithFlaky403 = newPipeFailedWithFlaky403,
                visionOsCircuitOpen = visionOsBlocked,
                alreadyTriedVisionOsThisResolve = triedVisionOs
            )
        ) {
            ensureActive()
            runCatching {
                Log.i(
                    TAG,
                    "[SameBeatPlayback] Running single fresh NewPipeExtractor safety-net re-extract for $rawId (ignoring 403 cooldown)"
                )
            }
            val lrStartNs = System.nanoTime()
            val lrProbeMsAcc = java.util.concurrent.atomic.AtomicLong(0L)
            val lastResortRes = resolveViaNewPipe(
                videoId = rawId,
                dataSaver = dataSaver,
                allowVisionOs = true,
                skipProbe = false,
                probeTimeAccMs = lrProbeMsAcc,
                recordDiagnostics = recordDiagnostics
            )
            val lrElapsedMs = ((System.nanoTime() - lrStartNs) / 1_000_000L).coerceAtLeast(0L)
            val lrProbeMs = lrProbeMsAcc.get()
            totalProbeMsAcc.addAndGet(lrProbeMs)
            val lrFailure = lastResortRes.exceptionOrNull()
            if (lrFailure is CancellationException) {
                throw lrFailure
            }
            if (lastResortRes.isSuccess) {
                val source = lastResortRes.getOrThrow()
                attemptTimings.add(
                    ClientAttemptTiming("NewPipeExtractor(LR)", lrElapsedMs, lrProbeMs, "OK(${source.probeHttpCode ?: 200})")
                )
                val totalResolveMs = ((System.nanoTime() - totalStartNs) / 1_000_000L).coerceAtLeast(0L)
                val snap = ResolveTimingSnapshot(
                    totalResolveMs = totalResolveMs,
                    totalProbeMs = totalProbeMsAcc.get(),
                    cacheHit = false,
                    attempts = attemptTimings.toList()
                )
                val stamped = source.copy(verifiedAtMs = System.currentTimeMillis(), timingSnapshot = snap)
                streamCache[key] = stamped
                if (recordDiagnostics) {
                    lastProbeError = null
                    lastResolveTiming = snap
                }
                runCatching {
                    Log.i(
                        TAG,
                        "[SameBeatPlayback] Safety-net NewPipeExtractor succeeded track=$rawId ${snap.toCompactSummary()}"
                    )
                }
                return@withContext Result.success(stamped)
            } else {
                val msg = lrFailure?.message ?: "failed"
                attemptTimings.add(ClientAttemptTiming("NewPipeExtractor(LR)", lrElapsedMs, lrProbeMs, classifyTimingFailureTag(msg)))
                runCatching {
                    Log.w(TAG, "[SameBeatPlayback] Safety-net NewPipeExtractor failed for $rawId (${lrElapsedMs}ms): $msg")
                }
                errors.add("NewPipeExtractor(last-resort): $msg")
                recordSessionCooldownIfDeterministic(StreamClientId.NEWPIPE_WEB, msg, System.currentTimeMillis())
            }
        }

        ensureActive()
        val totalResolveMs = ((System.nanoTime() - totalStartNs) / 1_000_000L).coerceAtLeast(0L)
        val snap = ResolveTimingSnapshot(
            totalResolveMs = totalResolveMs,
            totalProbeMs = totalProbeMsAcc.get(),
            cacheHit = false,
            attempts = attemptTimings.toList()
        )
        val combinedErrors = formatAllClientErrors(errors)
        if (recordDiagnostics) {
            lastResolveTiming = snap
            lastProbeError = combinedErrors
        }
        runCatching {
            Log.w(TAG, "[SameBeatPlayback] All clients failed track=$rawId ${snap.toCompactSummary()}")
        }
        Result.failure(IllegalStateException(combinedErrors))
    }

    private suspend fun resolveViaHiddenWebView(
        videoId: String,
        fallbackDurationMs: Long,
        allowVisionOs: Boolean,
        probeTimeAccMs: java.util.concurrent.atomic.AtomicLong? = null,
        recordDiagnostics: Boolean = true,
        fastBotBlockTimeout: Boolean = false
    ): Result<StreamSource> {
        val resolver = webViewResolver
            ?: return Result.failure(IllegalStateException("HiddenWebView unavailable"))
        return try {
            val outcome = if (fastBotBlockTimeout) {
                resolver.interceptAudioStreamWithDiagnostics(
                    videoId = videoId,
                    timeoutMs = HiddenWebViewStreamResolver.BOT_BLOCKED_TIMEOUT_MS,
                    fallbackSwitchDelayMs = HiddenWebViewStreamResolver.BOT_BLOCKED_FALLBACK_SWITCH_DELAY_MS
                )
            } else {
                resolver.interceptAudioStreamWithDiagnostics(videoId)
            }
            val intercepted = outcome.stream
                ?: throw IllegalStateException(outcome.failureReason ?: "Timed out intercepting audio stream")
            if (!allowVisionOs && GoogleVideoChunkHelper.isVisionOsUrl(intercepted.cleanUrl)) {
                throw IllegalStateException("Intercepted c=VISIONOS stream deferred (session circuit breaker active)")
            }
            val prepared = GoogleVideoChunkHelper.prepareStreamRequest(
                url = intercepted.cleanUrl,
                fallbackUserAgent = intercepted.userAgent,
                rawHeaders = intercepted.headers
            )
            val probeStartNs = System.nanoTime()
            val probe = probeStreamUrl(
                url = intercepted.cleanUrl,
                userAgent = prepared.userAgent,
                headers = prepared.headers,
                recordDiagnostics = recordDiagnostics
            )
            probeTimeAccMs?.addAndGet(((System.nanoTime() - probeStartNs) / 1_000_000L).coerceAtLeast(0L))
            if (!probe.isPlayable) {
                val diagSuffix = intercepted.diagnosticParams.takeIf { it.isNotBlank() }?.let { " [$it]" }.orEmpty()
                throw IllegalStateException("Intercepted URL probe rejected (${probe.failureReason})$diagSuffix")
            }
            Result.success(
                StreamSource(
                    trackId = videoId,
                    audioUri = Uri.parse(intercepted.cleanUrl),
                    userAgent = prepared.userAgent,
                    headers = prepared.headers,
                    durationMs = fallbackDurationMs,
                    clientId = StreamClientId.WEBVIEW_INTERCEPT,
                    mimeType = intercepted.mimeType.ifBlank { probe.contentType.orEmpty() },
                    probeHttpCode = probe.httpCode,
                    expiresAtMs = System.currentTimeMillis() + StreamSource.DEFAULT_TTL_MS,
                    verifiedAtMs = System.currentTimeMillis()
                )
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Fetches and caches a valid `visitorData` token, active `WEB_REMIX` client version, and active
     * player JS `signatureTimestamp` (`sts`) from `music.youtube.com` HTML + `base.js` (falling back
     * to `/youtubei/v1/visitor_id`), preventing "The page needs to be reloaded" and bot 403 blocks.
     */
    private fun ensureVisitorDataBootstrap(cookieHeader: String?) {
        val now = System.currentTimeMillis()
        if (now - lastVisitorBootstrapMs < 45L * 60L * 1000L &&
            !cachedVisitorData.isNullOrBlank() &&
            cachedSignatureTimestamp != null
        ) {
            return
        }

        var discoveredPlayerJsPath: String? = null
        runCatching {
            val reqBuilder = Request.Builder()
                .url("https://music.youtube.com/")
                .get()
                .header("User-Agent", WEB_REMIX_USER_AGENT)
                .header("Accept-Language", "en-US,en;q=0.9")
            if (!cookieHeader.isNullOrBlank()) {
                reqBuilder.header("Cookie", cookieHeader)
            }
            innerTubeHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                val html = resp.body?.string().orEmpty()
                if (html.isNotEmpty()) {
                    WEB_REMIX_VERSION_REGEX.find(html)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }?.let {
                        cachedWebRemixVersion = it
                    }
                    VISITOR_DATA_REGEX.find(html)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }?.let {
                        cachedVisitorData = it
                    }
                    STS_HTML_REGEX.find(html)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let {
                        cachedSignatureTimestamp = it
                    }
                    discoveredPlayerJsPath = PLAYER_JS_URL_REGEX.find(html)?.groupValues?.getOrNull(1)
                }
            }
        }

        // Extract signatureTimestamp from active base.js if not directly embedded in HTML
        if (cachedSignatureTimestamp == null && !discoveredPlayerJsPath.isNullOrBlank()) {
            runCatching {
                val jsUrl = if (discoveredPlayerJsPath!!.startsWith("http")) {
                    discoveredPlayerJsPath!!
                } else {
                    "https://music.youtube.com$discoveredPlayerJsPath"
                }
                val jsReq = Request.Builder()
                    .url(jsUrl)
                    .get()
                    .header("User-Agent", WEB_REMIX_USER_AGENT)
                    .build()
                innerTubeHttpClient.newCall(jsReq).execute().use { resp ->
                    val jsBody = resp.body?.string().orEmpty()
                    STS_JS_REGEX.find(jsBody)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let {
                        cachedSignatureTimestamp = it
                    }
                }
            }
        }

        if (cachedVisitorData.isNullOrBlank()) {
            runCatching {
                val payload = JsonObject().apply {
                    add("context", JsonObject().apply {
                        add("client", JsonObject().apply {
                            addProperty("clientName", "ANDROID_VR")
                            addProperty("clientVersion", "1.61.48")
                            addProperty("hl", "en")
                            addProperty("gl", "US")
                        })
                    })
                }
                val req = Request.Builder()
                    .url("https://www.youtube.com/youtubei/v1/visitor_id?prettyPrint=false")
                    .post(payload.toString().toRequestBody(jsonMediaType))
                    .header("Content-Type", "application/json")
                    .header("User-Agent", StreamSource.DEFAULT_STREAM_USER_AGENT)
                    .build()
                innerTubeHttpClient.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (resp.isSuccessful && body.isNotBlank()) {
                        val json = JsonParser.parseString(body).asJsonObject
                        json.getAsJsonObject("responseContext")
                            ?.get("visitorData")?.asString
                            ?.takeIf { it.isNotBlank() }
                            ?.let { cachedVisitorData = it }
                    }
                }
            }
        }

        if (!cachedVisitorData.isNullOrBlank()) {
            lastVisitorBootstrapMs = now
        }
    }

    private fun resolveViaInnerTubePlayer(
        videoId: String,
        cfg: PlayerClientConfig,
        dataSaver: Boolean,
        ytmCreds: com.listen.samebeat.data.local.YtMusicCredentials?,
        allowVisionOs: Boolean,
        skipProbe: Boolean = false,
        probeTimeAccMs: java.util.concurrent.atomic.AtomicLong? = null,
        recordDiagnostics: Boolean = true
    ): Result<StreamSource> = runCatching {
        ensureVisitorDataBootstrap(ytmCreds?.rawCookieHeader)
        val visitor = cachedVisitorData
        val clientObj = JsonObject().apply {
            addProperty("clientName", cfg.name)
            addProperty("clientVersion", cfg.version)
            addProperty("hl", "en")
            addProperty("gl", "US")
            if (!visitor.isNullOrBlank()) {
                addProperty("visitorData", visitor)
            }
            cfg.extraFields.forEach { (k, v) ->
                when (v) {
                    is Number -> addProperty(k, v)
                    is Boolean -> addProperty(k, v)
                    else -> addProperty(k, v.toString())
                }
            }
        }
        val contextObj = JsonObject().apply {
            add("client", clientObj)
        }
        val payload = JsonObject().apply {
            add("context", contextObj)
            addProperty("videoId", videoId)
            addProperty("contentCheckOk", true)
            addProperty("racyCheckOk", true)
            val sts = if (cfg.includeSignatureTimestamp) {
                runCatching {
                    ensureNewPipeInitialized()
                    org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager
                        .getSignatureTimestamp(videoId)
                }.getOrNull() ?: cachedSignatureTimestamp
            } else {
                null
            }
            if (cfg.includeSignatureTimestamp && sts != null) {
                add("playbackContext", JsonObject().apply {
                    add("contentPlaybackContext", JsonObject().apply {
                        addProperty("signatureTimestamp", sts)
                    })
                })
            }
        }

        val playerHeaders = buildInnerTubePlayerHeaders(
            clientId = cfg.id,
            clientNameHeader = cfg.clientNameHeader,
            clientVersion = cfg.version,
            userAgent = cfg.userAgent,
            origin = cfg.origin,
            sendWebOriginHeaders = cfg.sendWebOriginHeaders,
            useYouTubeMusicAuth = cfg.useYouTubeMusicAuth,
            visitorData = visitor,
            ytmCreds = ytmCreds
        )
        val reqBuilder = Request.Builder()
            .url(cfg.endpointUrl)
            .post(payload.toString().toRequestBody(jsonMediaType))
        playerHeaders.forEach { (k, v) ->
            reqBuilder.header(k, v)
        }

        innerTubeHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val snippet = sanitizeApiErrorSnippet(body)
                val detail = if (snippet.isNotBlank()) " ($snippet)" else ""
                throw IllegalStateException("Player API HTTP ${resp.code}$detail")
            }
            val json = JsonParser.parseString(body).asJsonObject
            json.getAsJsonObject("responseContext")?.get("visitorData")?.asString
                ?.takeIf { it.isNotBlank() }?.let { cachedVisitorData = it }

            val statusObj = json.getAsJsonObject("playabilityStatus")
            val status = statusObj?.get("status")?.asString.orEmpty()
            if (status != "OK") {
                val reason = statusObj?.get("reason")?.asString ?: status.ifBlank { "UNPLAYABLE" }
                throw IllegalStateException(reason)
            }

            val streamingData = json.getAsJsonObject("streamingData")
                ?: throw IllegalStateException("Missing streamingData")

            val allAudioCandidates = mutableListOf<AudioCandidate>()
            val cipheredMuxedObjects = mutableListOf<JsonObject>()
            var cipheredAudioCount = 0
            var decipheredAudioCount = 0
            var directAudioCount = 0
            var directMuxedCount = 0
            var lastDecipherError: String? = null
            var clearedPlayerJsCache = false
            var decipherEngineFailed = false

            fun tryDecipher(obj: JsonObject): InnerTubeFormat? {
                if (decipherEngineFailed) return null
                val first = decipherSignatureCipherFormat(videoId, obj, allowCacheReset = !clearedPlayerJsCache)
                if (first.didResetCache) clearedPlayerJsCache = true
                if (first.format != null) return first.format
                if (!first.error.isNullOrBlank()) lastDecipherError = first.error
                if (first.isUnrecoverableJsError && clearedPlayerJsCache) {
                    decipherEngineFailed = true
                }
                return null
            }

            streamingData.getAsJsonArray("adaptiveFormats")?.forEach { el ->
                val obj = el.asJsonObject
                val rawMime = obj.get("mimeType")?.asString.orEmpty()
                if (obj.has("signatureCipher") || obj.has("cipher")) {
                    if (rawMime.startsWith("audio/", ignoreCase = true)) {
                        cipheredAudioCount += 1
                        val deciphered = tryDecipher(obj)
                        if (deciphered != null) {
                            decipheredAudioCount += 1
                            allAudioCandidates.add(
                                AudioCandidate(
                                    url = deciphered.url,
                                    mimeType = deciphered.mimeType,
                                    bitrate = deciphered.bitrate,
                                    audioChannels = deciphered.audioChannels,
                                    isMuxed = false
                                )
                            )
                        }
                    }
                    return@forEach
                }
                val f = parseDirectFormat(obj) ?: return@forEach
                if (f.mimeType.startsWith("audio/", ignoreCase = true)) {
                    directAudioCount += 1
                    allAudioCandidates.add(
                        AudioCandidate(
                            url = f.url,
                            mimeType = f.mimeType,
                            bitrate = f.bitrate,
                            audioChannels = f.audioChannels,
                            isMuxed = false
                        )
                    )
                }
            }
            streamingData.getAsJsonArray("formats")?.forEach { el ->
                val obj = el.asJsonObject
                val rawMime = obj.get("mimeType")?.asString.orEmpty()
                if (obj.has("signatureCipher") || obj.has("cipher")) {
                    if (rawMime.startsWith("video/mp4", ignoreCase = true)) {
                        cipheredMuxedObjects.add(obj)
                    }
                    return@forEach
                }
                val f = parseDirectFormat(obj) ?: return@forEach
                if (f.mimeType.startsWith("video/", ignoreCase = true)) {
                    directMuxedCount += 1
                    allAudioCandidates.add(
                        AudioCandidate(
                            url = f.url,
                            mimeType = f.mimeType,
                            bitrate = f.bitrate,
                            audioChannels = f.audioChannels,
                            isMuxed = true
                        )
                    )
                }
            }
            // Only attempt deciphering muxed MP4 if adaptive audio formats produced zero candidates
            if (allAudioCandidates.isEmpty() && cipheredMuxedObjects.isNotEmpty() && !decipherEngineFailed) {
                cipheredMuxedObjects.forEach { obj ->
                    val deciphered = tryDecipher(obj)
                    if (deciphered != null) {
                        directMuxedCount += 1
                        allAudioCandidates.add(
                            AudioCandidate(
                                url = deciphered.url,
                                mimeType = deciphered.mimeType,
                                bitrate = deciphered.bitrate,
                                audioChannels = deciphered.audioChannels,
                                isMuxed = true
                            )
                        )
                    }
                }
            }

            val rankedAudio = rankAudioCandidates(
                candidates = allAudioCandidates,
                dataSaver = dataSaver,
                excludeVisionOs = !allowVisionOs
            )
            if (rankedAudio.isEmpty()) {
                val detail = when {
                    cipheredAudioCount > 0 && decipheredAudioCount == 0 && directAudioCount == 0 && directMuxedCount == 0 -> {
                        val errSuffix = lastDecipherError?.takeIf { it.isNotBlank() }?.let { "; $it" }.orEmpty()
                        "ciphered ($cipheredAudioCount$errSuffix)"
                    }
                    directAudioCount > 0 || decipheredAudioCount > 0 ->
                        "codec filtered (${directAudioCount + decipheredAudioCount})"
                    else ->
                        "no audio"
                }
                runCatching {
                    Log.w(TAG, "[SameBeatPlayback] ${cfg.name} format filter for $videoId: $detail")
                }
                throw IllegalStateException(detail)
            }

            val baseStreamHeaders = buildMap {
                put("Accept", "*/*")
                if (cfg.sendWebOriginOnStream) {
                    put("Origin", cfg.origin)
                    put("Referer", "${cfg.origin}/")
                }
                if (cfg.useYouTubeMusicAuth && ytmCreds != null) {
                    put("Cookie", ytmCreds.rawCookieHeader)
                }
            }

            // Probe top ranked stereo candidates (preferring non-VISIONOS audio/mp4 AAC first) until one passes,
            // or skip the extra round-trip when retrying the sticky winning client.
            var verifiedCandidate: AudioCandidate? = null
            var verifiedProbe: ProbeResult? = null
            var verifiedUserAgent = cfg.userAgent
            var verifiedHeaders = baseStreamHeaders
            var lastFailure = "Probe failed"

            if (skipProbe) {
                val top = rankedAudio.firstOrNull { allowVisionOs || !GoogleVideoChunkHelper.isVisionOsUrl(it.url) }
                if (top != null) {
                    val prepared = GoogleVideoChunkHelper.prepareStreamRequest(
                        url = top.url,
                        fallbackUserAgent = cfg.userAgent,
                        rawHeaders = baseStreamHeaders
                    )
                    verifiedCandidate = top
                    verifiedUserAgent = prepared.userAgent
                    verifiedHeaders = prepared.headers
                }
            } else {
                for (candidate in rankedAudio.take(3)) {
                    if (!allowVisionOs && GoogleVideoChunkHelper.isVisionOsUrl(candidate.url)) {
                        lastFailure = "c=VISIONOS deferred (session circuit breaker active)"
                        continue
                    }
                    val prepared = GoogleVideoChunkHelper.prepareStreamRequest(
                        url = candidate.url,
                        fallbackUserAgent = cfg.userAgent,
                        rawHeaders = baseStreamHeaders
                    )
                    val probeStartNs = System.nanoTime()
                    val probe = probeStreamUrl(
                        url = candidate.url,
                        userAgent = prepared.userAgent,
                        headers = prepared.headers,
                        recordDiagnostics = recordDiagnostics
                    )
                    probeTimeAccMs?.addAndGet(((System.nanoTime() - probeStartNs) / 1_000_000L).coerceAtLeast(0L))
                    if (probe.isPlayable) {
                        verifiedCandidate = candidate
                        verifiedProbe = probe
                        verifiedUserAgent = prepared.userAgent
                        verifiedHeaders = prepared.headers
                        break
                    } else {
                        lastFailure = probe.failureReason ?: "HTTP ${probe.httpCode}"
                    }
                }
            }

            val chosenAudio = verifiedCandidate
                ?: throw IllegalStateException("Stream probe rejected (${lastFailure})")

            val durationSec = json.getAsJsonObject("videoDetails")
                ?.get("lengthSeconds")?.asString?.toLongOrNull() ?: 0L

            val finalMime = chosenAudio.mimeType.ifBlank { verifiedProbe?.contentType.orEmpty() }

            StreamSource(
                trackId = videoId,
                audioUri = Uri.parse(chosenAudio.url),
                userAgent = verifiedUserAgent,
                headers = verifiedHeaders,
                durationMs = durationSec * 1000L,
                clientId = cfg.id,
                mimeType = finalMime,
                probeHttpCode = verifiedProbe?.httpCode,
                expiresAtMs = System.currentTimeMillis() + StreamSource.DEFAULT_TTL_MS,
                verifiedAtMs = System.currentTimeMillis()
            )
        }
    }

    private fun resolveViaNewPipe(
        videoId: String,
        dataSaver: Boolean,
        allowVisionOs: Boolean,
        skipProbe: Boolean = false,
        probeTimeAccMs: java.util.concurrent.atomic.AtomicLong? = null,
        recordDiagnostics: Boolean = true,
        preferAlternateFormat: Boolean = false,
        avoidItag: String? = null,
        useFreshConnectionForProbe: Boolean = false,
        tripVisionOsBreakerOn403: Boolean = false,
        failedItagOut: java.util.concurrent.atomic.AtomicReference<String?>? = null
    ): Result<StreamSource> = runCatching {
        ensureNewPipeInitialized()
        val url = "https://www.youtube.com/watch?v=$videoId"
        val info = StreamInfo.getInfo(ServiceList.YouTube, url)

        val candidates = mutableListOf<AudioCandidate>()
        info.audioStreams
            .filter { !it.content.isNullOrBlank() }
            .forEach { s: AudioStream ->
                val mime = buildString {
                    append(s.format?.mimeType.orEmpty())
                    val codec = s.codec.orEmpty()
                    if (codec.isNotBlank() && !s.format?.mimeType.orEmpty().contains("codecs", ignoreCase = true)) {
                        append("; codecs=\"$codec\"")
                    }
                }
                candidates.add(
                    AudioCandidate(
                        url = s.content,
                        mimeType = mime,
                        bitrate = (s.averageBitrate.takeIf { it > 0 } ?: 128) * 1000,
                        audioChannels = 2,
                        isMuxed = false
                    )
                )
            }
        info.videoStreams
            .filter { !it.content.isNullOrBlank() && it.format?.mimeType?.contains("mp4", true) == true }
            .forEach { v: VideoStream ->
                candidates.add(
                    AudioCandidate(
                        url = v.content,
                        mimeType = v.format?.mimeType ?: "video/mp4",
                        bitrate = 128_000,
                        audioChannels = 2,
                        isMuxed = true
                    )
                )
            }

        val supportedRaw = candidates.filter { isSupportedAndroidAudioCodec(it.mimeType, it.audioChannels) }
        lastNewPipeReturnedOnlyVisionOs = supportedRaw.isNotEmpty() &&
            supportedRaw.all { GoogleVideoChunkHelper.isVisionOsUrl(it.url) }

        val rankedAudio = rankAudioCandidates(
            candidates = candidates,
            dataSaver = dataSaver,
            excludeVisionOs = !allowVisionOs,
            preferAlternateFormat = preferAlternateFormat,
            avoidItag = avoidItag
        )
        if (rankedAudio.isEmpty()) {
            if (!allowVisionOs && supportedRaw.isNotEmpty()) {
                throw IllegalStateException("c=VISIONOS deferred (session circuit breaker active)")
            }
            throw IllegalStateException("No playable Android audio streams returned by NewPipe")
        }

        val baseWebHeaders = mapOf(
            "Origin" to "https://www.youtube.com",
            "Referer" to "https://www.youtube.com/",
            "Accept" to "*/*"
        )

        var chosenAudio: AudioCandidate? = null
        var chosenProbe: ProbeResult? = null
        var chosenUserAgent = OkHttpNewPipeDownloader.USER_AGENT
        var chosenHeaders = baseWebHeaders
        var lastFailure = "Probe failed"

        if (skipProbe) {
            val top = rankedAudio.firstOrNull { allowVisionOs || !GoogleVideoChunkHelper.isVisionOsUrl(it.url) }
            if (top != null) {
                val prepared = GoogleVideoChunkHelper.prepareStreamRequest(
                    url = top.url,
                    fallbackUserAgent = OkHttpNewPipeDownloader.USER_AGENT,
                    rawHeaders = baseWebHeaders
                )
                chosenAudio = top
                chosenUserAgent = prepared.userAgent
                chosenHeaders = prepared.headers
            }
        } else {
            val probeBatch = selectProbeCandidates(rankedAudio, maxCount = 3)
            for (candidate in probeBatch) {
                if (!allowVisionOs && GoogleVideoChunkHelper.isVisionOsUrl(candidate.url)) {
                    lastFailure = "c=VISIONOS deferred (session circuit breaker active)"
                    continue
                }
                val prepared = GoogleVideoChunkHelper.prepareStreamRequest(
                    url = candidate.url,
                    fallbackUserAgent = OkHttpNewPipeDownloader.USER_AGENT,
                    rawHeaders = baseWebHeaders
                )
                val probeStartNs = System.nanoTime()
                val probe = probeStreamUrl(
                    url = candidate.url,
                    userAgent = prepared.userAgent,
                    headers = prepared.headers,
                    recordDiagnostics = recordDiagnostics,
                    tripVisionOsBreakerOn403 = tripVisionOsBreakerOn403,
                    useFreshConnection = useFreshConnectionForProbe
                )
                probeTimeAccMs?.addAndGet(((System.nanoTime() - probeStartNs) / 1_000_000L).coerceAtLeast(0L))
                if (probe.isPlayable) {
                    chosenAudio = candidate
                    chosenProbe = probe
                    chosenUserAgent = prepared.userAgent
                    chosenHeaders = prepared.headers
                    break
                } else {
                    if (probe.httpCode == 403) {
                        val failedItag = GoogleVideoChunkHelper.extractQueryParam(candidate.url, "itag")
                            ?.takeIf { it.isNotBlank() }
                        if (failedItag != null) {
                            failedItagOut?.compareAndSet(null, failedItag)
                        }
                    }
                    lastFailure = probe.failureReason ?: "HTTP ${probe.httpCode}"
                }
            }
        }

        val verifiedAudio = chosenAudio
            ?: throw IllegalStateException("NewPipe stream probe rejected ($lastFailure)")

        val durationMs = if (info.duration > 0L) info.duration * 1000L else 0L
        StreamSource(
            trackId = videoId,
            audioUri = Uri.parse(verifiedAudio.url),
            userAgent = chosenUserAgent,
            headers = chosenHeaders,
            durationMs = durationMs,
            clientId = StreamClientId.NEWPIPE_WEB,
            mimeType = verifiedAudio.mimeType.ifBlank { chosenProbe?.contentType.orEmpty() },
            probeHttpCode = chosenProbe?.httpCode,
            expiresAtMs = System.currentTimeMillis() + StreamSource.DEFAULT_TTL_MS,
            verifiedAtMs = System.currentTimeMillis()
        )
    }

    private fun executeProbeRequest(
        prepared: PreparedStreamRequest,
        client: OkHttpClient,
        forceConnectionClose: Boolean
    ): ProbeResult {
        val reqBuilder = Request.Builder()
            .url(prepared.url)
            .get()
            .header("User-Agent", prepared.userAgent)
        prepared.headers.forEach { (k, v) ->
            if (!k.equals("User-Agent", ignoreCase = true) &&
                !k.equals("Range", ignoreCase = true) &&
                !(forceConnectionClose && k.equals("Connection", ignoreCase = true))
            ) {
                reqBuilder.header(k, v)
            }
        }
        if (forceConnectionClose) {
            reqBuilder.header("Connection", "close")
        }
        prepared.httpRangeHeader?.let { reqBuilder.header("Range", it) }

        val isUnbounded = prepared.httpRangeHeader == null &&
            GoogleVideoChunkHelper.extractQueryParam(prepared.url, "range") == null
        val call = client.newCall(reqBuilder.build())
        call.timeout().timeout(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        return call.execute().use { resp ->
            val code = resp.code
            val contentType = resp.header("Content-Type")
            val buf = ByteArray(1024)
            val bytesRead = if (code == 200 || code == 206) {
                runCatching { resp.body?.byteStream()?.read(buf) ?: 0 }.getOrDefault(0)
            } else 0
            if (isUnbounded) {
                runCatching { call.cancel() }
            }
            val playable = isValidProbeResponse(code, contentType, bytesRead)
            val reason = if (playable) null else {
                "HTTP $code, contentType=${contentType ?: "none"}, bytes=$bytesRead"
            }
            ProbeResult(
                isPlayable = playable,
                httpCode = code,
                contentType = contentType,
                bytesRead = bytesRead,
                failureReason = reason
            )
        }
    }

    /**
     * Probes the resolved URL using the exact same [PlaybackHttpClient.shared] OkHttpClient and
     * [GoogleVideoChunkHelper.prepareProbeRequest] strategy used by ExoPlayer playback so
     * `c=VISIONOS` streams never pass a synthetic HTTP 206 `Range:` probe only to 403 at byte 0.
     * Retries empty HTTP 403 responses once over a fresh HTTP/1.1 connection to rule out stale
     * pooled HTTP/2 streams.
     */
    private fun probeStreamUrl(
        url: String,
        userAgent: String,
        headers: Map<String, String>,
        recordDiagnostics: Boolean = true,
        tripVisionOsBreakerOn403: Boolean = true,
        useFreshConnection: Boolean = false
    ): ProbeResult {
        return try {
            val prepared = GoogleVideoChunkHelper.prepareProbeRequest(
                url = url,
                fallbackUserAgent = userAgent,
                rawHeaders = headers
            )
            val primaryClient = if (useFreshConnection) {
                PlaybackHttpClient.freshHttp1Client
            } else {
                streamHttpClient
            }
            val primary = executeProbeRequest(
                prepared = prepared,
                client = primaryClient,
                forceConnectionClose = useFreshConnection
            )
            val finalProbe = if (!useFreshConnection &&
                primary.httpCode == 403 &&
                primary.bytesRead == 0 &&
                streamHttpClient === PlaybackHttpClient.shared
            ) {
                PlaybackHttpClient.evictAllConnections()
                val retried = try {
                    executeProbeRequest(
                        prepared = prepared,
                        client = PlaybackHttpClient.freshHttp1Client,
                        forceConnectionClose = true
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Exception) {
                    primary
                }
                if (retried.isPlayable) {
                    runCatching {
                        Log.i(
                            TAG,
                            "[SameBeatPlayback] Probe rescued cold-start HTTP 403 via fresh HTTP/1.1 connection"
                        )
                    }
                }
                retried
            } else {
                primary
            }

            if (tripVisionOsBreakerOn403 &&
                finalProbe.httpCode == 403 &&
                GoogleVideoChunkHelper.isVisionOsUrl(url)
            ) {
                tripVisionOsCircuitBreaker(
                    nowMs = System.currentTimeMillis(),
                    reason = "probe HTTP 403 @ byte 0 (c=VISIONOS)"
                )
            }
            if (recordDiagnostics) {
                lastProbeHttpCode = finalProbe.httpCode
                lastProbeError = finalProbe.failureReason
            }
            finalProbe
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val msg = e.localizedMessage ?: e.javaClass.simpleName
            if (recordDiagnostics) {
                lastProbeHttpCode = null
                lastProbeError = msg
            }
            ProbeResult(
                isPlayable = false,
                httpCode = null,
                contentType = null,
                bytesRead = 0,
                failureReason = msg
            )
        }
    }

    private data class DecipherResult(
        val format: InnerTubeFormat? = null,
        val error: String? = null,
        val didResetCache: Boolean = false,
        val isUnrecoverableJsError: Boolean = false
    )

    /**
     * Deciphers a `signatureCipher` / `cipher` format using NewPipeExtractor's
     * [org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager]
     * (deobfuscating both the signature and the `n` throttling parameter).
     * Retries once after clearing poisoned static player-JS caches if deciphering throws.
     */
    private fun decipherSignatureCipherFormat(
        videoId: String,
        obj: JsonObject,
        allowCacheReset: Boolean = false
    ): DecipherResult {
        val rawCipher = obj.get("signatureCipher")?.asString?.takeIf { it.isNotBlank() }
            ?: obj.get("cipher")?.asString?.takeIf { it.isNotBlank() }
            ?: return DecipherResult(error = "missing cipher field")
        var didResetCache = false
        return try {
            val params = rawCipher.split('&').mapNotNull { part ->
                val eq = part.indexOf('=')
                if (eq <= 0) null else {
                    val k = java.net.URLDecoder.decode(part.substring(0, eq), "UTF-8")
                    val v = java.net.URLDecoder.decode(part.substring(eq + 1), "UTF-8")
                    k to v
                }
            }.toMap()
            val baseUrl = params["url"]?.takeIf { it.startsWith("http") }
                ?: return DecipherResult(error = "cipher missing url")
            val obfuscatedSig = params["s"]?.takeIf { it.isNotBlank() }
            val sigParam = params["sp"]?.takeIf { it.isNotBlank() } ?: "signature"

            ensureNewPipeInitialized()
            val signedUrl = if (obfuscatedSig == null) {
                baseUrl
            } else {
                val decipheredSig = try {
                    org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager
                        .deobfuscateSignature(videoId, obfuscatedSig)
                } catch (e: Exception) {
                    if (!allowCacheReset) throw e
                    didResetCache = true
                    runCatching {
                        Log.w(TAG, "[SameBeatPlayback] Clearing NewPipe JS cache and retrying decipher for $videoId: ${e.message}")
                        org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager.clearAllCaches()
                    }
                    org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager
                        .deobfuscateSignature(videoId, obfuscatedSig)
                }
                val sep = if (baseUrl.contains("?")) "&" else "?"
                "$baseUrl$sep$sigParam=${java.net.URLEncoder.encode(decipheredSig, "UTF-8")}"
            }
            val unthrottledUrl = runCatching {
                org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager
                    .getUrlWithThrottlingParameterDeobfuscated(videoId, signedUrl)
            }.onFailure { err ->
                runCatching {
                    Log.w(TAG, "[SameBeatPlayback] n-param deobfuscation skipped for $videoId: ${err.message}")
                }
            }.getOrDefault(signedUrl)

            DecipherResult(
                format = InnerTubeFormat(
                    url = unthrottledUrl,
                    mimeType = obj.get("mimeType")?.asString.orEmpty(),
                    bitrate = obj.get("bitrate")?.asInt ?: 0,
                    height = obj.get("height")?.asInt ?: 0,
                    audioChannels = obj.get("audioChannels")?.asInt ?: 2
                ),
                didResetCache = didResetCache
            )
        } catch (e: Exception) {
            val rootMsg = e.cause?.message?.takeIf { it.isNotBlank() && it != e.message } ?: e.message.orEmpty()
            val shortErr = "${e.javaClass.simpleName}: ${rootMsg.take(72)}"
            val lowerCombined = "${e.message.orEmpty()} ${e.cause?.message.orEmpty()}".lowercase()
            val isUnrecoverable = e is org.schabi.newpipe.extractor.exceptions.ParsingException ||
                lowerCombined.contains("deobfuscat") ||
                lowerCombined.contains("signature") ||
                lowerCombined.contains("player js") ||
                lowerCombined.contains("base.js")
            runCatching {
                Log.w(TAG, "[SameBeatPlayback] signatureCipher decipher failed for $videoId: $shortErr")
            }
            DecipherResult(
                error = "decipher: $shortErr",
                didResetCache = didResetCache,
                isUnrecoverableJsError = isUnrecoverable
            )
        }
    }

    /**
     * Parses only direct unencrypted format URLs (skips signatureCipher/cipher formats cleanly).
     */
    private fun parseDirectFormat(obj: JsonObject): InnerTubeFormat? {
        if (obj.has("signatureCipher") || obj.has("cipher")) return null
        val url = obj.get("url")?.asString?.takeIf { it.startsWith("http") } ?: return null
        val mime = obj.get("mimeType")?.asString.orEmpty()
        val bitrate = obj.get("bitrate")?.asInt ?: 0
        val height = obj.get("height")?.asInt ?: 0
        val audioChannels = obj.get("audioChannels")?.asInt ?: 2
        return InnerTubeFormat(
            url = url,
            mimeType = mime,
            bitrate = bitrate,
            height = height,
            audioChannels = audioChannels
        )
    }

    private data class InnerTubeFormat(
        val url: String,
        val mimeType: String,
        val bitrate: Int,
        val height: Int,
        val audioChannels: Int
    )

    private data class PlayerClientConfig(
        val id: StreamClientId,
        val name: String,
        val version: String,
        val userAgent: String,
        val clientNameHeader: String,
        val endpointUrl: String,
        val origin: String,
        val extraFields: Map<String, Any>,
        val sendWebOriginHeaders: Boolean = false,
        val sendWebOriginOnStream: Boolean = false,
        val useYouTubeMusicAuth: Boolean = false,
        val includeSignatureTimestamp: Boolean = false
    )

    private class OkHttpNewPipeDownloader(
        private val client: OkHttpClient
    ) : Downloader() {
        @Throws(IOException::class, ReCaptchaException::class)
        override fun execute(request: NpRequest): NpResponse {
            val reqBuilder = Request.Builder()
                .url(request.url())
                .header("User-Agent", USER_AGENT)

            request.headers().forEach { (key, values) ->
                if (!key.equals("User-Agent", ignoreCase = true)) {
                    values.forEach { v -> reqBuilder.addHeader(key, v) }
                }
            }

            val dataToSend = request.dataToSend()
            when (request.httpMethod().uppercase()) {
                "POST" -> {
                    val body = (dataToSend ?: ByteArray(0)).toRequestBody(null)
                    reqBuilder.post(body)
                }
                "HEAD" -> reqBuilder.head()
                else -> reqBuilder.get()
            }

            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.code == 429) {
                    throw ReCaptchaException("reCaptcha Challenge requested", request.url())
                }
                val bodyString = resp.body?.string().orEmpty()
                return NpResponse(
                    resp.code,
                    resp.message,
                    resp.headers.toMultimap(),
                    bodyString,
                    resp.request.url.toString()
                )
            }
        }

        companion object {
            const val USER_AGENT =
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:136.0) Gecko/20100101 Firefox/136.0"
        }
    }

    companion object {
        private const val TAG = "SameBeatStreamExtractor"
        const val NEWPIPE_COOLDOWN_MS = 5_000L
        const val NEWPIPE_IMMEDIATE_403_RETRY_DELAY_MS = 400L
        const val BOT_BLOCK_COOLDOWN_MS = 5_000L
        const val OTHER_CLIENT_COOLDOWN_MS = 60_000L
        const val STICKY_CLIENT_TTL_MS = 25L * 60L * 1000L
        const val DETERMINISTIC_FAILURE_COOLDOWN_MS = 8L * 60L * 1000L
        const val FRESH_CACHE_SKIP_PROBE_MS = 10L * 60L * 1000L
        const val VISIONOS_CIRCUIT_BREAKER_MS = 25L * 60L * 1000L

        fun isTransientEmpty403Probe(httpCode: Int?, contentType: String?, bytesRead: Int): Boolean {
            if (httpCode != 403 || bytesRead > 0) return false
            val ct = contentType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
            return ct.isEmpty() || ct.startsWith("text/") || ct == "application/octet-stream"
        }

        fun shouldRunImmediateNewPipe403Retry(
            clientId: StreamClientId,
            errorMessage: String?,
            allowImmediateRetry: Boolean,
            alreadyRetriedImmediately: Boolean
        ): Boolean {
            if (clientId != StreamClientId.NEWPIPE_WEB) return false
            if (!allowImmediateRetry || alreadyRetriedImmediately) return false
            if (errorMessage.isNullOrBlank()) return false
            if (isBotCheckOrLoginRequired(errorMessage)) return false
            return errorMessage.contains("403", ignoreCase = true)
        }
        private const val PROBE_TIMEOUT_SECONDS = 4L
        private const val ANDROID_MUSIC_CLIENT_VERSION = "7.16.53"
        private const val FALLBACK_WEB_REMIX_VERSION = "1.20260804.16.00"
        private const val FALLBACK_MWEB_VERSION = "2.20260805.01.00"
        private const val WEB_REMIX_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36"

        private val WEB_REMIX_VERSION_REGEX = Regex(""""INNERTUBE_CLIENT_VERSION"\s*:\s*"([^"]+)"""")
        private val VISITOR_DATA_REGEX = Regex(""""VISITOR_DATA"\s*:\s*"([^"]+)"""")
        private val STS_HTML_REGEX = Regex(""""STS"\s*:\s*(\d+)""")
        private val STS_JS_REGEX = Regex("""signatureTimestamp\s*:\s*(\d+)""")
        private val PLAYER_JS_URL_REGEX = Regex(""""(?:jsUrl|PLAYER_JS_URL)"\s*:\s*"([^"]+)"""")
        private val HTML_TAG_REGEX = Regex("<[^>]+>")
        private val WHITESPACE_REGEX = Regex("\\s+")
        private val SAPISIDHASH_STANDALONE_REGEX = Regex("""(?i)\bSAPISIDHASH\s+\S+""")
        private val BEARER_STANDALONE_REGEX = Regex("""(?i)\bBearer\s+\S+""")
        private val SECRET_KV_REGEX = Regex(
            """(?i)\b(cookie|authorization|sapisidhash|sapisid|__secure-[a-z0-9_-]+|bearer|api[_-]?key|key|token|sig|lsig|pot)\s*[:=]\s*[^\s,;"'&}]+"""
        )

        val DEFAULT_CLIENT_ORDER: List<StreamClientId> = listOf(
            StreamClientId.NEWPIPE_WEB,
            StreamClientId.ANDROID_VR,
            StreamClientId.WEB_REMIX,
            StreamClientId.WEBVIEW_INTERCEPT
        )

        val AUTHENTICATED_FALLBACK_CLIENTS: Set<StreamClientId> = setOf(
            StreamClientId.ANDROID_MUSIC,
            StreamClientId.MWEB,
            StreamClientId.WEB_REMIX
        )

        fun shouldSkipCacheReprobe(
            verifiedAtMs: Long,
            nowMs: Long,
            maxFreshAgeMs: Long = FRESH_CACHE_SKIP_PROBE_MS
        ): Boolean = verifiedAtMs > 0L && (nowMs - verifiedAtMs) in 0L..maxFreshAgeMs

        fun shouldSkipPrePlaybackProbe(
            clientId: StreamClientId,
            stickyWorkingClient: StreamClientId?,
            bypassCache: Boolean
        ): Boolean = !bypassCache &&
            stickyWorkingClient != null &&
            clientId == stickyWorkingClient &&
            clientId != StreamClientId.WEBVIEW_INTERCEPT &&
            clientId != StreamClientId.DIRECT_URL

        /**
         * Returns an 8-minute session cooldown for deterministic client failures (HTTP 400,
         * bot-check/LOGIN_REQUIRED, JS decipher ParsingException, or `aborted(sabr_only)`),
         * or `null` for transient errors that should be retried normally.
         */
        fun deterministicCooldownMsForError(
            clientId: StreamClientId,
            errorMessage: String?
        ): Long? {
            if (clientId == StreamClientId.DIRECT_URL || errorMessage.isNullOrBlank()) return null
            val lower = errorMessage.lowercase()
            val isDeterministic = lower.contains("http 400") ||
                lower.contains("player api http 400") ||
                isBotCheckOrLoginRequired(errorMessage) ||
                lower.contains("parsingexception") ||
                (lower.contains("ciphered (") && lower.contains("decipher:")) ||
                lower.contains("aborted(sabr_only)") ||
                lower.contains("sabr_only")
            return if (isDeterministic) DETERMINISTIC_FAILURE_COOLDOWN_MS else null
        }

        internal fun classifyTimingFailureTag(errorMessage: String?): String {
            val lower = errorMessage?.lowercase().orEmpty()
            return when {
                lower.contains("http 400") -> "400"
                lower.contains("http 403") -> "403"
                lower.contains("http 410") -> "410"
                lower.contains("http 429") -> "429"
                lower.contains("sabr_only") -> "SABR"
                isBotCheckOrLoginRequired(errorMessage) -> "BOT"
                lower.contains("parsingexception") || lower.contains("decipher:") -> "DECIPHER"
                lower.contains("timed out") || lower.contains("timeout") -> "TIMEOUT"
                lower.contains("visionos deferred") -> "DEFER(V)"
                else -> "FAIL"
            }
        }

        /**
         * Builds `/youtubei/v1/player` request headers without leaking web browser Origin/Referer
         * or `SAPISIDHASH` cookie auth onto native Android clients (`ANDROID_MUSIC`, `ANDROID_VR`).
         */
        internal fun buildInnerTubePlayerHeaders(
            clientId: StreamClientId,
            clientNameHeader: String,
            clientVersion: String,
            userAgent: String,
            origin: String,
            sendWebOriginHeaders: Boolean,
            useYouTubeMusicAuth: Boolean,
            visitorData: String?,
            ytmCreds: com.listen.samebeat.data.local.YtMusicCredentials?
        ): Map<String, String> = buildMap {
            val isNativeAndroid = clientId == StreamClientId.ANDROID_MUSIC ||
                clientId == StreamClientId.ANDROID_VR ||
                clientId == StreamClientId.IOS
            put("Content-Type", "application/json")
            put("User-Agent", userAgent)
            put("X-YouTube-Client-Name", clientNameHeader)
            put("X-YouTube-Client-Version", clientVersion)
            if (sendWebOriginHeaders && !isNativeAndroid) {
                put("Origin", origin)
                put("X-Origin", origin)
                put("Referer", "$origin/")
            }
            if (!visitorData.isNullOrBlank()) {
                put("X-Goog-Visitor-Id", visitorData)
            }
            if (useYouTubeMusicAuth && !isNativeAndroid && ytmCreds != null) {
                put("X-Goog-AuthUser", "0")
                put("Cookie", ytmCreds.rawCookieHeader)
                put("Authorization", InnerTubeClient.buildSapisidHashHeader(ytmCreds.sapisid, origin = origin))
            }
        }

        /**
         * Extracts a short, secret-redacted snippet from a non-2xx InnerTube response body so HTTP 400
         * diagnostics expose the rejected status/field without ever leaking cookies, tokens, or auth headers.
         */
        fun sanitizeApiErrorSnippet(rawBody: String?): String {
            if (rawBody.isNullOrBlank()) return ""
            val extracted = runCatching {
                val parsed = JsonParser.parseString(rawBody)
                if (parsed.isJsonObject) {
                    val errObj = parsed.asJsonObject.getAsJsonObject("error")
                    if (errObj != null) {
                        val status = errObj.get("status")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
                        val message = errObj.get("message")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
                        val reason = errObj.getAsJsonArray("errors")
                            ?.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
                            ?.get("reason")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
                        val field = errObj.getAsJsonArray("details")
                            ?.mapNotNull { it.takeIf { d -> d.isJsonObject }?.asJsonObject }
                            ?.flatMap { d -> d.getAsJsonArray("fieldViolations")?.toList().orEmpty() }
                            ?.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
                            ?.get("field")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
                        buildString {
                            if (status.isNotBlank() && message.isNotBlank()) {
                                append(status).append(": ").append(message)
                            } else if (status.isNotBlank()) {
                                append(status)
                            } else if (message.isNotBlank()) {
                                append(message)
                            }
                            if (field.isNotBlank()) {
                                if (isNotEmpty()) append(" ")
                                append("[field=").append(field).append("]")
                            } else if (reason.isNotBlank() && !contains(reason, ignoreCase = true)) {
                                if (isNotEmpty()) append(" ")
                                append("[").append(reason).append("]")
                            }
                        }
                    } else {
                        ""
                    }
                } else {
                    ""
                }
            }.getOrDefault("")
            val baseText = extracted.ifBlank {
                rawBody.replace(HTML_TAG_REGEX, " ")
            }
            val redacted = baseText
                .replace(SAPISIDHASH_STANDALONE_REGEX, "[REDACTED]")
                .replace(BEARER_STANDALONE_REGEX, "[REDACTED]")
                .replace(SECRET_KV_REGEX, "$1=[REDACTED]")
                .replace(WHITESPACE_REGEX, " ")
                .trim()
            return redacted.take(110)
        }

        fun shouldAllowVisionOsFallback(
            visionOsCircuitOpen: Boolean,
            remainingNonWebViewClientsAfterCurrent: Int
        ): Boolean = !visionOsCircuitOpen || remainingNonWebViewClientsAfterCurrent == 0

        fun shouldRunVisionOsLastResortRetry(
            visionOsCircuitOpen: Boolean,
            explicitlyExcludedClients: Set<StreamClientId>,
            attemptedClients: Set<StreamClientId>,
            alreadyTriedVisionOs: Boolean
        ): Boolean = visionOsCircuitOpen &&
            StreamClientId.NEWPIPE_WEB !in explicitlyExcludedClients &&
            !alreadyTriedVisionOs

        fun shouldRunNewPipeSafetyNetReExtract(
            allowNewPipeFreshReExtract: Boolean,
            newPipeHitBotBlock: Boolean,
            newPipeAttemptedThisResolve: Boolean,
            newPipeFailedWithFlaky403: Boolean,
            visionOsCircuitOpen: Boolean,
            alreadyTriedVisionOsThisResolve: Boolean
        ): Boolean {
            if (!allowNewPipeFreshReExtract || newPipeHitBotBlock) return false
            return !newPipeAttemptedThisResolve ||
                newPipeFailedWithFlaky403 ||
                (visionOsCircuitOpen && !alreadyTriedVisionOsThisResolve)
        }

        fun isBotCheckOrLoginRequired(errorMessage: String?): Boolean {
            if (errorMessage.isNullOrBlank()) return false
            val lower = errorMessage.lowercase()
            return lower.contains("login_required") ||
                lower.contains("not a bot") ||
                lower.contains("sign in to confirm") ||
                (lower.contains("sign in") && lower.contains("bot"))
        }

        /** Moves authenticated InnerTube fallback clients (ANDROID_MUSIC, MWEB, WEB_REMIX) ahead of remaining anonymous clients. */
        fun promoteAuthenticatedClients(remaining: List<StreamClientId>): List<StreamClientId> {
            val authOrder = listOf(
                StreamClientId.ANDROID_MUSIC,
                StreamClientId.MWEB,
                StreamClientId.WEB_REMIX
            )
            val authClients = authOrder.filter { it in remaining }
            val rest = remaining.filterNot { it in authClients }
            return authClients + rest
        }

        fun formatAllClientErrors(errors: List<String>): String {
            if (errors.isEmpty()) return "No playable audio source found"
            return errors.joinToString(" | ")
        }

        /**
         * Builds the ordered client plan for a track:
         *  - ALWAYS keeps [StreamClientId.NEWPIPE_WEB] default #1 on cold start (auth & anonymous)
         *    when [visionOsCircuitOpen] is false, and ALWAYS keeps [StreamClientId.WEBVIEW_INTERCEPT] dead last.
         *  - With local auth cookies: NewPipeExtractor -> ANDROID_MUSIC -> ANDROID_VR -> MWEB -> WEB_REMIX -> HiddenWebView
         *    (or ANDROID_MUSIC -> ANDROID_VR -> MWEB -> WEB_REMIX -> NewPipeExtractor -> HiddenWebView when [visionOsCircuitOpen] is true)
         *  - Anonymous: NewPipeExtractor -> ANDROID_VR -> WEB_REMIX -> HiddenWebView
         *    (or ANDROID_VR -> WEB_REMIX -> NewPipeExtractor -> HiddenWebView when [visionOsCircuitOpen] is true)
         *  - Promotes sticky [preferredClient] (including [StreamClientId.NEWPIPE_WEB] when
         *    [visionOsCircuitOpen] is false) to index 0; never promotes [StreamClientId.WEBVIEW_INTERCEPT].
         */
        fun buildOrderedClientPlan(
            preferredClient: StreamClientId?,
            excludedClients: Set<StreamClientId> = emptySet(),
            hasAuthCookies: Boolean = false,
            preferAuthenticatedFallback: Boolean = false,
            visionOsCircuitOpen: Boolean = false
        ): List<StreamClientId> {
            val baseOrder = when {
                hasAuthCookies && visionOsCircuitOpen -> listOf(
                    StreamClientId.ANDROID_MUSIC,
                    StreamClientId.ANDROID_VR,
                    StreamClientId.MWEB,
                    StreamClientId.WEB_REMIX,
                    StreamClientId.NEWPIPE_WEB,
                    StreamClientId.WEBVIEW_INTERCEPT
                )
                hasAuthCookies -> listOf(
                    StreamClientId.NEWPIPE_WEB,
                    StreamClientId.ANDROID_MUSIC,
                    StreamClientId.ANDROID_VR,
                    StreamClientId.MWEB,
                    StreamClientId.WEB_REMIX,
                    StreamClientId.WEBVIEW_INTERCEPT
                )
                visionOsCircuitOpen -> listOf(
                    StreamClientId.ANDROID_VR,
                    StreamClientId.WEB_REMIX,
                    StreamClientId.NEWPIPE_WEB,
                    StreamClientId.WEBVIEW_INTERCEPT
                )
                else -> DEFAULT_CLIENT_ORDER
            }
            val ordered = mutableListOf<StreamClientId>()
            val canPromotePreferred = preferredClient != null &&
                preferredClient != StreamClientId.WEBVIEW_INTERCEPT &&
                !(preferredClient == StreamClientId.NEWPIPE_WEB && visionOsCircuitOpen) &&
                preferredClient in baseOrder &&
                preferredClient !in excludedClients
            if (canPromotePreferred) {
                ordered.add(preferredClient!!)
            }
            baseOrder.forEach { client ->
                if (client !in excludedClients && client !in ordered) {
                    ordered.add(client)
                }
            }
            return if (preferAuthenticatedFallback && hasAuthCookies) {
                if (canPromotePreferred) {
                    listOf(ordered.first()) + promoteAuthenticatedClients(ordered.drop(1))
                } else {
                    promoteAuthenticatedClients(ordered)
                }
            } else {
                ordered
            }
        }

        private val UNSUPPORTED_CODEC_TOKENS = listOf(
            "ec-3", "ac-3", "eac3", "dtse", "dts", "iamf", "alac", "flac"
        )

        /**
         * Returns true only for stereo audio codecs natively decodable on Android 8.1+ (API 27+).
         * Explicitly rejects surround/spatial codecs (`ec-3`, `ac-3`, `dts`, `iamf`, >2 channels)
         * that cause ExoPlayer to silently advance with no audio output.
         */
        fun isSupportedAndroidAudioCodec(mimeType: String, audioChannels: Int = 2): Boolean {
            if (audioChannels > 2) return false
            val m = mimeType.lowercase().trim()
            if (m.isBlank()) return false
            if (UNSUPPORTED_CODEC_TOKENS.any { m.contains(it) }) return false
            return m.startsWith("audio/mp4") ||
                m.startsWith("audio/m4a") ||
                m.startsWith("audio/aac") ||
                m.startsWith("audio/webm") ||
                m.startsWith("audio/ogg") ||
                m.startsWith("audio/mpeg") ||
                m.startsWith("video/mp4")
        }

        /**
         * Ranks playable audio candidates, strictly preferring non-`VISIONOS` streams over
         * `c=VISIONOS` (and `c=VISIONOS` with `pot=` over `c=VISIONOS` without `pot=`):
         *  0) Non-VISIONOS stereo AAC `audio/mp4` / `audio/m4a` / `audio/aac`
         *  1) Non-VISIONOS stereo `audio/webm` / `audio/ogg` / `audio/mpeg`
         *  2) Non-VISIONOS muxed `video/mp4`
         *  3) `c=VISIONOS` WITH `pot=` non-muxed mp4
         *  4) `c=VISIONOS` WITH `pot=` webm/ogg/mpeg or muxed
         *  5) `c=VISIONOS` WITHOUT `pot=` non-muxed mp4
         *  6) `c=VISIONOS` WITHOUT `pot=` webm/ogg/mpeg or muxed
         */
        fun rankAudioCandidates(
            candidates: List<AudioCandidate>,
            dataSaver: Boolean,
            excludeVisionOs: Boolean = false,
            preferAlternateFormat: Boolean = false,
            avoidItag: String? = null
        ): List<AudioCandidate> {
            val supported = candidates.filter {
                isSupportedAndroidAudioCodec(it.mimeType, it.audioChannels) &&
                    (!excludeVisionOs || !GoogleVideoChunkHelper.isVisionOsUrl(it.url))
            }
            if (supported.isEmpty()) return emptyList()

            val avoidNormalized = avoidItag?.trim()?.takeIf { it.isNotEmpty() }
            val useAlternateOrder = preferAlternateFormat || avoidNormalized != null
            val preferWebmFirst = if (useAlternateOrder) {
                when (avoidNormalized) {
                    "251", "250", "249", "171" -> false
                    "140", "139", "141", "18" -> true
                    else -> true
                }
            } else {
                false
            }

            fun tierOf(c: AudioCandidate): Int {
                val m = c.mimeType.lowercase()
                val isMp4Audio = !c.isMuxed &&
                    (m.startsWith("audio/mp4") || m.startsWith("audio/m4a") || m.startsWith("audio/aac"))
                val isOtherAudio = !c.isMuxed &&
                    (m.startsWith("audio/webm") || m.startsWith("audio/ogg") || m.startsWith("audio/mpeg"))
                val isVision = GoogleVideoChunkHelper.isVisionOsUrl(c.url)
                val hasPot = GoogleVideoChunkHelper.hasPoToken(c.url)
                val baseTier = when {
                    !isVision && !preferWebmFirst && isMp4Audio -> 0
                    !isVision && !preferWebmFirst && isOtherAudio -> 1
                    !isVision && preferWebmFirst && isOtherAudio -> 0
                    !isVision && preferWebmFirst && isMp4Audio -> 1
                    !isVision -> 2
                    isVision && hasPot && !preferWebmFirst && isMp4Audio -> 3
                    isVision && hasPot && !preferWebmFirst && isOtherAudio -> 4
                    isVision && hasPot && preferWebmFirst && isOtherAudio -> 3
                    isVision && hasPot && preferWebmFirst && isMp4Audio -> 4
                    isVision && hasPot -> 5
                    isVision && !preferWebmFirst && isMp4Audio -> 6
                    isVision && !preferWebmFirst && isOtherAudio -> 7
                    isVision && preferWebmFirst && isOtherAudio -> 6
                    isVision && preferWebmFirst && isMp4Audio -> 7
                    else -> 8
                }
                val isAvoided = avoidNormalized != null &&
                    GoogleVideoChunkHelper.extractQueryParam(c.url, "itag")
                        .equals(avoidNormalized, ignoreCase = true)
                return if (isAvoided) baseTier + 20 else baseTier
            }

            return supported
                .groupBy { tierOf(it) }
                .toSortedMap()
                .values
                .flatMap { tierList ->
                    if (dataSaver) {
                        val validLow = tierList.filter { it.bitrate >= 48_000 }.sortedBy { it.bitrate }
                        val rest = tierList.filter { it.bitrate < 48_000 }.sortedByDescending { it.bitrate }
                        validLow + rest
                    } else {
                        tierList.sortedByDescending { it.bitrate }
                    }
                }
        }

        /**
         * Selects up to [maxCount] candidates to probe, keeping index 0 as the top-ranked stream
         * while prioritizing at least one alternate container/itag family (e.g. Opus `audio/webm`
         * alongside AAC `audio/mp4`) so a single StreamInfo doesn't burn all probe slots on
         * identical container variants.
         */
        fun selectProbeCandidates(
            rankedAudio: List<AudioCandidate>,
            maxCount: Int = 3
        ): List<AudioCandidate> {
            if (rankedAudio.size <= 1 || maxCount <= 1) return rankedAudio.take(maxCount.coerceAtLeast(0))
            val result = mutableListOf<AudioCandidate>()
            val first = rankedAudio.first()
            result.add(first)

            fun containerFamily(c: AudioCandidate): String {
                val m = c.mimeType.lowercase()
                return when {
                    m.startsWith("audio/mp4") || m.startsWith("audio/m4a") || m.startsWith("audio/aac") -> "mp4"
                    m.startsWith("audio/webm") || m.startsWith("audio/ogg") -> "webm"
                    m.startsWith("audio/mpeg") -> "mpeg"
                    else -> "other"
                }
            }

            val firstFamily = containerFamily(first)
            val firstItag = GoogleVideoChunkHelper.extractQueryParam(first.url, "itag")
            val altCandidate = rankedAudio.drop(1).firstOrNull { containerFamily(it) != firstFamily }
                ?: rankedAudio.drop(1).firstOrNull {
                    val itag = GoogleVideoChunkHelper.extractQueryParam(it.url, "itag")
                    !itag.isNullOrBlank() && !itag.equals(firstItag, ignoreCase = true)
                }
            if (altCandidate != null && result.size < maxCount) {
                result.add(altCandidate)
            }
            for (candidate in rankedAudio) {
                if (result.size >= maxCount) break
                if (candidate !in result) {
                    result.add(candidate)
                }
            }
            return result
        }

        /**
         * Validates a byte-range probe response:
         * requires HTTP 200 or 206, >0 payload bytes, and an `audio/` or `video/` Content-Type
         * (rejecting `text/html`, `application/json`, `403`, etc.).
         */
        fun isValidProbeResponse(httpCode: Int, contentType: String?, bytesRead: Int): Boolean {
            if (httpCode != 200 && httpCode != 206) return false
            if (bytesRead <= 0) return false
            val ct = contentType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
            return ct.startsWith("audio/") || ct.startsWith("video/")
        }
    }
}

/**
 * Pure, unit-testable tracker that detects genuine network/VPN interface transitions
 * while ignoring noisy capability updates on the same active network (e.g. Wi-Fi RSSI changes).
 */
class NetworkChangeFingerprintTracker {
    private data class Fingerprint(val networkHandle: Long, val hasVpn: Boolean, val transportMask: Int)

    private var lastFingerprint: Fingerprint? = null
    private var lostPending: Boolean = false

    @Synchronized
    fun onNetworkLost() {
        if (lastFingerprint != null) {
            lostPending = true
        }
    }

    @Synchronized
    fun onNetworkUpdate(networkHandle: Long, hasVpn: Boolean, transportMask: Int): Boolean {
        val next = Fingerprint(networkHandle, hasVpn, transportMask)
        val prev = lastFingerprint
        lastFingerprint = next
        if (prev == null) {
            lostPending = false
            return false
        }
        val changed = lostPending || prev != next
        lostPending = false
        return changed
    }
}
