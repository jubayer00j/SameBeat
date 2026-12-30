package com.listen.samebeat.playback

import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.listen.samebeat.data.stream.StreamSource
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Protocol
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Shared pooled HTTP/2 OkHttpClient for ExoPlayer playback.
 * Reuses TLS sessions and persistent keep-alive connections across chunked requests,
 * eliminating per-chunk TCP/TLS handshake latency.
 */
object PlaybackHttpClient {
    val shared: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectionPool(ConnectionPool(8, 5, TimeUnit.MINUTES))
            .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    /**
     * Shares [shared]'s dispatcher (zero extra thread pools) while forcing a fresh HTTP/1.1
     * socket with no pooled connection reuse, bypassing stale HTTP/2 streams on cold-start 403s.
     */
    val freshHttp1Client: OkHttpClient by lazy {
        shared.newBuilder()
            .protocols(listOf(Protocol.HTTP_1_1))
            .connectionPool(ConnectionPool(0, 1, TimeUnit.MILLISECONDS))
            .build()
    }

    fun evictAllConnections() {
        runCatching { shared.connectionPool.evictAll() }
    }
}

/**
 * Unified, sanitized request specification shared by [com.listen.samebeat.data.stream.YouTubeStreamExtractor]
 * probing and [ChunkedRangeHttpDataSource] playback so headers, User-Agent, and range strategy never diverge.
 */
data class PreparedStreamRequest(
    val url: String,
    val userAgent: String,
    val headers: Map<String, String>,
    val httpRangeHeader: String? = null
)

/**
 * Structured diagnostics for a failing HTTP chunk request (e.g., googlevideo.com 403 at ~0:32).
 */
data class ChunkErrorDetails(
    val client: String,
    val cParam: String,
    val itag: String,
    val mime: String,
    val contentLength: Long,
    val host: String,
    val httpStatusCode: Int?,
    val requestedRange: String,
    val byteOffset: Long
) {
    fun toConciseSummary(): String = GoogleVideoChunkHelper.formatChunkError(this)
}

/**
 * Pure, unit-testable helper for `googlevideo.com/videoplayback` bounded chunking,
 * client-matched header sanitization, and concise chunk error formatting.
 */
object GoogleVideoChunkHelper {
    const val INITIAL_CHUNK_SIZE_BYTES = 512L * 1024L       // 512 KB instant-start chunk (large >16 MB streams)
    const val MAX_CHUNK_SIZE_BYTES = 1024L * 1024L          // 1 MB hard ceiling per HTTP chunk request
    const val SINGLE_REQUEST_MAX_BYTES = 16L * 1024L * 1024L // 16 MB ceiling for single full-track audio fetch
    const val PROBE_RANGE_END_BYTE = 1023L

    const val ANDROID_USER_AGENT =
        "com.google.android.youtube/19.29.37 (Linux; U; Android 14) gzip"
    const val ANDROID_MUSIC_USER_AGENT =
        "com.google.android.apps.youtube.music/7.16.53 (Linux; U; Android 14) gzip"
    const val IOS_USER_AGENT =
        "com.google.ios.youtube/19.29.1 (iPhone16,2; U; CPU iOS 17_5_1 like Mac OS X;)"
    const val VISIONOS_USER_AGENT =
        "com.google.visionos.youtube/1.04(RealityDevice17,1; U; CPU visionOS 26_6_0)"

    private val WEB_CLIENT_NAMES = setOf(
        "WEB",
        "WEB_REMIX",
        "WEB_EMBEDDED_PLAYER",
        "WEB_CREATOR",
        "WEB_SAFARI",
        "MWEB"
    )

    private val WEB_ONLY_HEADERS = setOf(
        "cookie",
        "origin",
        "referer",
        "x-origin",
        "authorization"
    )

    fun isGoogleVideoPlaybackUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains("googlevideo.com/") && lower.contains("/videoplayback")
    }

    fun extractHost(url: String): String {
        val afterScheme = url.substringAfter("://", url)
        return afterScheme.substringBefore('/').substringBefore('?')
    }

    fun extractQueryParam(url: String, key: String): String? {
        val query = url.substringAfter('?', "").substringBefore('#')
        if (query.isEmpty()) return null
        for (part in query.split('&')) {
            val eq = part.indexOf('=')
            if (eq > 0) {
                val k = part.substring(0, eq)
                if (k.equals(key, ignoreCase = true)) {
                    return part.substring(eq + 1).takeIf { it.isNotBlank() }
                }
            }
        }
        return null
    }

    fun extractContentLengthFromUrl(url: String): Long {
        return extractQueryParam(url, "clen")?.toLongOrNull()?.takeIf { it > 0L } ?: -1L
    }

    /**
     * Returns true when the `c=` client query parameter on a `googlevideo.com` URL
     * belongs to `VISIONOS` (Apple Vision Pro client), which rejects split second-chunk
     * range requests with HTTP 403.
     */
    fun isVisionOsClientParam(cParam: String?): Boolean {
        return cParam?.trim()?.equals("VISIONOS", ignoreCase = true) == true
    }

    fun isVisionOsUrl(url: String): Boolean {
        return isGoogleVideoPlaybackUrl(url) && isVisionOsClientParam(extractQueryParam(url, "c"))
    }

    fun hasPoToken(url: String): Boolean {
        return !extractQueryParam(url, "pot").isNullOrBlank()
    }

    fun isUnPoTokenedVisionOsUrl(url: String): Boolean {
        return isVisionOsUrl(url) && !hasPoToken(url)
    }

    /**
     * Returns true when the `c=` client query parameter on a `googlevideo.com` URL
     * belongs to a non-web client (e.g. `ANDROID_VR`, `ANDROID`, `IOS`, `VISIONOS`, `TVHTML5`).
     */
    fun isNonWebClientParam(cParam: String?): Boolean {
        val normalized = cParam?.trim()?.uppercase().orEmpty()
        if (normalized.isBlank()) return false
        return normalized !in WEB_CLIENT_NAMES
    }

    /**
     * Ensures `Accept-Encoding: identity` (and default `Accept: *&#47;*`) on `googlevideo.com` audio requests and strips
     * `Cookie` / `Origin` / `Referer` / `X-Origin` / `Authorization` whenever the URL's `c=`
     * parameter belongs to a non-web client (`ANDROID_VR`, `ANDROID`, `IOS`, `VISIONOS`, etc.).
     */
    fun sanitizeHeadersForUrl(
        url: String,
        headers: Map<String, String>
    ): Map<String, String> {
        val isGoogleVideo = isGoogleVideoPlaybackUrl(url)
        val stripWebHeaders = isGoogleVideo && isNonWebClientParam(extractQueryParam(url, "c"))
        val sanitized = LinkedHashMap<String, String>()
        var hasAccept = false
        headers.forEach { (k, v) ->
            val lower = k.lowercase()
            if (lower == "user-agent" || lower == "range" || lower == "accept-encoding") {
                return@forEach
            }
            if (stripWebHeaders && lower in WEB_ONLY_HEADERS) {
                return@forEach
            }
            if (lower == "accept") {
                hasAccept = true
            }
            sanitized[k] = v
        }
        if (isGoogleVideo) {
            sanitized["Accept-Encoding"] = "identity"
            if (!hasAccept) {
                sanitized["Accept"] = "*/*"
            }
        }
        return sanitized
    }

    /**
     * Picks a User-Agent consistent with the `googlevideo.com` URL's `c=` parameter so
     * non-web URLs (e.g. `ANDROID_VR`, `ANDROID_MUSIC`, or `VISIONOS`)
     * never send a mismatched User-Agent.
     */
    fun resolveMatchingUserAgent(url: String, fallbackUserAgent: String): String {
        if (!isGoogleVideoPlaybackUrl(url)) {
            return fallbackUserAgent.ifBlank { StreamSource.DEFAULT_STREAM_USER_AGENT }
        }
        return when (extractQueryParam(url, "c")?.uppercase()) {
            "VISIONOS" -> VISIONOS_USER_AGENT
            "ANDROID_VR" -> StreamSource.DEFAULT_STREAM_USER_AGENT
            "ANDROID_MUSIC" -> ANDROID_MUSIC_USER_AGENT
            "ANDROID", "ANDROID_TESTSUITE" -> ANDROID_USER_AGENT
            "IOS", "IOS_MUSIC" -> IOS_USER_AGENT
            else -> fallbackUserAgent.ifBlank { StreamSource.DEFAULT_STREAM_USER_AGENT }
        }
    }

    /**
     * Single source of truth for preparing URL, User-Agent, sanitized headers, and range encoding
     * for both HTTP probes and ExoPlayer `ChunkedRangeHttpDataSource` requests.
     */
    fun prepareStreamRequest(
        url: String,
        fallbackUserAgent: String,
        rawHeaders: Map<String, String>,
        useQueryRange: Boolean = false,
        rangeStartByte: Long? = null,
        rangeEndByte: Long? = null
    ): PreparedStreamRequest {
        val isGv = isGoogleVideoPlaybackUrl(url)
        val effectiveUa = resolveMatchingUserAgent(url, fallbackUserAgent)
        val cleanHeaders = sanitizeHeadersForUrl(url, rawHeaders)
        val hasValidRange = rangeStartByte != null &&
            rangeEndByte != null &&
            rangeStartByte >= 0L &&
            rangeEndByte >= rangeStartByte
        val (effectiveUrl, httpRangeHeader) = if (isGv) {
            when {
                useQueryRange && hasValidRange ->
                    buildGoogleVideoRangeUrl(url, rangeStartByte, rangeEndByte) to null
                !useQueryRange && hasValidRange ->
                    stripRangeQueryParam(url) to "bytes=$rangeStartByte-$rangeEndByte"
                else ->
                    stripRangeQueryParam(url) to null
            }
        } else {
            val rangeHeader = if (hasValidRange) "bytes=$rangeStartByte-$rangeEndByte" else null
            url to rangeHeader
        }
        return PreparedStreamRequest(
            url = effectiveUrl,
            userAgent = effectiveUa,
            headers = cleanHeaders,
            httpRangeHeader = httpRangeHeader
        )
    }

    /**
     * Builds a probe request that mirrors [ChunkedRangeHttpDataSource.open] exactly:
     *  - `c=VISIONOS`: unbounded byte-0 GET (no `Range:` header, no `&range=`) so false-206 probes
     *    never slip through URLs that fail with HTTP 403 at byte 0 during real playback.
     *  - Non-VISIONOS `googlevideo.com`: `&range=0-<end>` query parameter (no `Range:` header).
     *  - Non-googlevideo URLs: HTTP `Range: bytes=0-1023` header.
     */
    fun prepareProbeRequest(
        url: String,
        fallbackUserAgent: String,
        rawHeaders: Map<String, String>
    ): PreparedStreamRequest {
        return if (isGoogleVideoPlaybackUrl(url)) {
            if (isVisionOsUrl(url)) {
                prepareStreamRequest(
                    url = url,
                    fallbackUserAgent = fallbackUserAgent,
                    rawHeaders = rawHeaders,
                    useQueryRange = false
                )
            } else {
                val clen = extractContentLengthFromUrl(url)
                val endByte = if (clen in 1L..PROBE_RANGE_END_BYTE) clen - 1L else PROBE_RANGE_END_BYTE
                prepareStreamRequest(
                    url = url,
                    fallbackUserAgent = fallbackUserAgent,
                    rawHeaders = rawHeaders,
                    useQueryRange = true,
                    rangeStartByte = 0L,
                    rangeEndByte = endByte
                )
            }
        } else {
            prepareStreamRequest(
                url = url,
                fallbackUserAgent = fallbackUserAgent,
                rawHeaders = rawHeaders,
                useQueryRange = false,
                rangeStartByte = 0L,
                rangeEndByte = PROBE_RANGE_END_BYTE
            )
        }
    }

    /**
     * Returns true when a `googlevideo.com/videoplayback` stream should be fetched as a
     * single unsplit request instead of forcing the 512 KB chunk split:
     *  - Always for `c=VISIONOS` when starting at `position == 0L` (prevents HTTP 403 at byte 524288)
     *  - Always for progressive audio streams with known `clen <= 16 MB` when `position == 0L`
     * Keeps bounded chunking for non-VISIONOS streams larger than 16 MB (or unknown length / seeks).
     */
    fun shouldUseSingleFullTrackRequest(
        url: String,
        position: Long,
        requestedLength: Long,
        contentLength: Long
    ): Boolean {
        if (!isGoogleVideoPlaybackUrl(url)) return false
        if (position != 0L) return false
        val isOpenEndedOrFull = requestedLength < 0L || (contentLength > 0L && requestedLength >= contentLength)
        if (!isOpenEndedOrFull) return false

        val isVisionOs = isVisionOsClientParam(extractQueryParam(url, "c"))
        if (isVisionOs) return true

        val effectiveClen = if (contentLength > 0L) contentLength else extractContentLengthFromUrl(url)
        return effectiveClen in 1L..SINGLE_REQUEST_MAX_BYTES
    }

    /**
     * Builds the URL for a single full-track `googlevideo.com/videoplayback` request:
     *  - For `c=VISIONOS` at byte 0: omits `&range=` cleanly (matching standard full-file fetch
     *    and avoiding intermittent HTTP 403 @ byte 0 on explicit `&range=0-<clen-1>`).
     *  - For other clients when [contentLength] is known (> 0): sets `&range=0-<clen-1>`.
     *  - When [contentLength] is unknown (<= 0): omits `&range=` cleanly.
     */
    fun buildSingleFullTrackUrl(url: String, contentLength: Long): String {
        val isVisionOs = isVisionOsClientParam(extractQueryParam(url, "c"))
        if (isVisionOs) {
            return stripRangeQueryParam(url)
        }
        if (contentLength > 0L) {
            return buildGoogleVideoRangeUrl(url, 0L, contentLength - 1L)
        }
        return stripRangeQueryParam(url)
    }

    /**
     * Computes an alternate byte-0 URL when a single full-track `googlevideo.com` request fails
     * with HTTP 403:
     *  - If [failedUrl] omitted `&range=` and [contentLength] > 0 -> falls back to `&range=0-<clen-1>`.
     *  - If [failedUrl] included `&range=` -> falls back to omitting `&range=`.
     * Returns `null` when no distinct fallback URL exists.
     */
    fun buildSingleFullTrackFallbackUrl(
        originalUrl: String,
        failedUrl: String,
        contentLength: Long
    ): String? {
        if (!isGoogleVideoPlaybackUrl(originalUrl)) return null
        val failedHasRange = extractQueryParam(failedUrl, "range") != null
        val candidate = if (failedHasRange) {
            stripRangeQueryParam(originalUrl)
        } else if (contentLength > 0L) {
            buildGoogleVideoRangeUrl(originalUrl, 0L, contentLength - 1L)
        } else {
            return null
        }
        return candidate.takeIf { it != failedUrl }
    }

    /**
     * Guarantees a `googlevideo.com/videoplayback` request NEVER sends BOTH an HTTP `Range:` header
     * and a `&range=` query parameter together:
     *  - If [preferHttpRangeHeader] is true (e.g. HTTP 206 probe), strips `&range=` from [url].
     *  - Otherwise (DataSource / chunked requests), strips any `Range` HTTP header from [headers].
     * Also enforces matching non-web header stripping (`Cookie`/`Origin`/`Referer`/`Authorization`).
     */
    fun deduplicateRangeParamsAndHeaders(
        url: String,
        headers: Map<String, String>,
        preferHttpRangeHeader: Boolean = false
    ): Pair<String, Map<String, String>> {
        val cleanHeaders = sanitizeHeadersForUrl(url, headers)
        if (!isGoogleVideoPlaybackUrl(url)) {
            return url to cleanHeaders
        }
        val effectiveUrl = if (preferHttpRangeHeader) {
            stripRangeQueryParam(url)
        } else {
            url
        }
        return effectiveUrl to cleanHeaders
    }

    fun stripRangeQueryParam(url: String): String {
        val hashIndex = url.indexOf('#')
        val baseWithoutFragment = if (hashIndex >= 0) url.substring(0, hashIndex) else url
        val fragment = if (hashIndex >= 0) url.substring(hashIndex) else ""

        val queryIndex = baseWithoutFragment.indexOf('?')
        if (queryIndex < 0) return url
        val pathPart = baseWithoutFragment.substring(0, queryIndex)
        val queryPart = baseWithoutFragment.substring(queryIndex + 1)
        val filteredParams = queryPart.split('&')
            .filter { it.isNotEmpty() && !it.substringBefore('=').equals("range", ignoreCase = true) }
        return if (filteredParams.isEmpty()) {
            "$pathPart$fragment"
        } else {
            "$pathPart?${filteredParams.joinToString("&")}$fragment"
        }
    }

    /**
     * Computes the inclusive end byte for a bounded chunk request (capped at [MAX_CHUNK_SIZE_BYTES]
     * and clamped to [remainingRequested] and [totalContentLength] when known).
     * Returns `-1L` when [startByte] is already at or past EOF.
     */
    fun computeBoundedChunkEnd(
        startByte: Long,
        desiredChunkSize: Long,
        remainingRequested: Long,
        totalContentLength: Long
    ): Long {
        if (startByte < 0L) return -1L
        var len = desiredChunkSize.coerceIn(1L, MAX_CHUNK_SIZE_BYTES)
        if (remainingRequested >= 0L) {
            if (remainingRequested == 0L) return -1L
            len = minOf(len, remainingRequested)
        }
        if (totalContentLength > 0L) {
            val remainingInFile = totalContentLength - startByte
            if (remainingInFile <= 0L) return -1L
            len = minOf(len, remainingInFile)
        }
        return startByte + len - 1L
    }

    /**
     * Appends or replaces `&range=startByte-endByte` on a `googlevideo.com/videoplayback` URL,
     * avoiding YouTube CDN throttling / HTTP 403 cutoffs on open-ended progressive requests.
     */
    fun buildGoogleVideoRangeUrl(url: String, startByte: Long, endByte: Long): String {
        val hashIndex = url.indexOf('#')
        val baseWithoutFragment = if (hashIndex >= 0) url.substring(0, hashIndex) else url
        val fragment = if (hashIndex >= 0) url.substring(hashIndex) else ""

        val queryIndex = baseWithoutFragment.indexOf('?')
        if (queryIndex < 0) {
            return "$baseWithoutFragment?range=$startByte-$endByte$fragment"
        }
        val pathPart = baseWithoutFragment.substring(0, queryIndex)
        val queryPart = baseWithoutFragment.substring(queryIndex + 1)
        val filteredParams = queryPart.split('&')
            .filter { it.isNotEmpty() && !it.substringBefore('=').equals("range", ignoreCase = true) }
        val newQuery = (filteredParams + "range=$startByte-$endByte").joinToString("&")
        return "$pathPart?$newQuery$fragment"
    }

    fun formatChunkError(details: ChunkErrorDetails): String {
        val statusPart = details.httpStatusCode?.let { "HTTP $it" } ?: "IO"
        val cPart = details.cParam.ifBlank { details.client.ifBlank { "unknown" } }
        val itagSuffix = details.itag.takeIf { it.isNotBlank() }?.let { ", itag=$it" }.orEmpty()
        return "chunkErr=$statusPart @ byte ${details.byteOffset} (c=$cPart$itagSuffix)"
    }
}

/**
 * Bounded chunked DataSource wrapper around Media3 [OkHttpDataSource].
 *
 * For `googlevideo.com/videoplayback` URLs:
 *  - Uses a 512 KB initial chunk for instant start followed by bounded <= 1 MB `&range=start-end`
 *    query-param chunks (respecting `clen=` / known content length), eliminating the ~0:32 / 1 MB
 *    HTTP 403 cutoff on progressive range requests.
 *  - Always enforces `Accept-Encoding: identity` and strips web `Cookie`/`Origin`/`Referer`
 *    headers when `c=` is a non-web client (`ANDROID_VR`, `IOS`, `ANDROID`).
 *  - Logs and reports exact failing chunk details (`client`, `itag`, `mime`, `contentLength`,
 *    host, `c=`, HTTP status, requested `Range`) for Playback Diagnostics.
 */
@OptIn(UnstableApi::class)
class ChunkedRangeHttpDataSource(
    private val upstream: DataSource,
    private val initialChunkSizeBytes: Long = INITIAL_CHUNK_SIZE_BYTES,
    private val chunkSizeBytes: Long = DEFAULT_CHUNK_SIZE_BYTES,
    private val streamClientLabel: String = "unknown",
    private val streamMimeType: String = "",
    private val onChunkError: ((ChunkErrorDetails) -> Unit)? = null,
    private val baseUserAgent: String = StreamSource.DEFAULT_STREAM_USER_AGENT,
    private val baseRequestHeaders: Map<String, String> = emptyMap(),
    private val freshConnectionUpstreamFactory: (() -> DataSource)? = null
) : DataSource {

    private var activeUpstream: DataSource = upstream
    private val transferListeners = mutableListOf<TransferListener>()
    private var rootSpec: DataSpec? = null
    private var nextPosition: Long = 0L
    private var remainingRequested: Long = C.LENGTH_UNSET.toLong()
    private var totalContentLength: Long = C.LENGTH_UNSET.toLong()
    private var currentChunkRemaining: Long = 0L
    private var chunkedModeEnabled: Boolean = true
    private var isGoogleVideoStream: Boolean = false
    private var isOpen: Boolean = false

    private fun switchToFreshUpstream(): DataSource? {
        val factory = freshConnectionUpstreamFactory ?: return null
        val fresh = factory.invoke()
        transferListeners.forEach { fresh.addTransferListener(it) }
        closeUpstreamOnly()
        activeUpstream = fresh
        return fresh
    }

    private fun mergedHeaders(spec: DataSpec): Map<String, String> {
        if (baseRequestHeaders.isEmpty()) return spec.httpRequestHeaders
        if (spec.httpRequestHeaders.isEmpty()) return baseRequestHeaders
        val combined = LinkedHashMap<String, String>(baseRequestHeaders.size + spec.httpRequestHeaders.size)
        combined.putAll(baseRequestHeaders)
        combined.putAll(spec.httpRequestHeaders)
        return combined
    }

    override fun addTransferListener(transferListener: TransferListener) {
        transferListeners.add(transferListener)
        upstream.addTransferListener(transferListener)
    }

    @Throws(IOException::class)
    override fun open(dataSpec: DataSpec): Long {
        closeQuietly()
        activeUpstream = upstream
        rootSpec = dataSpec
        nextPosition = dataSpec.position.coerceAtLeast(0L)
        remainingRequested = dataSpec.length
        currentChunkRemaining = 0L

        val urlString = dataSpec.uri.toString()
        isGoogleVideoStream = GoogleVideoChunkHelper.isGoogleVideoPlaybackUrl(urlString)
        totalContentLength = if (isGoogleVideoStream) {
            val clen = GoogleVideoChunkHelper.extractContentLengthFromUrl(urlString)
            if (clen > 0L) clen else C.LENGTH_UNSET.toLong()
        } else {
            C.LENGTH_UNSET.toLong()
        }

        val useSingleFullTrack = GoogleVideoChunkHelper.shouldUseSingleFullTrackRequest(
            url = urlString,
            position = nextPosition,
            requestedLength = dataSpec.length,
            contentLength = totalContentLength
        )
        if (useSingleFullTrack) {
            chunkedModeEnabled = false
            val rawHeaders = mergedHeaders(dataSpec)
            val useQueryRange = !GoogleVideoChunkHelper.isVisionOsUrl(urlString) && totalContentLength > 0L
            val primaryPrepared = GoogleVideoChunkHelper.prepareStreamRequest(
                url = urlString,
                fallbackUserAgent = baseUserAgent,
                rawHeaders = rawHeaders,
                useQueryRange = useQueryRange,
                rangeStartByte = if (useQueryRange) 0L else null,
                rangeEndByte = if (useQueryRange) totalContentLength - 1L else null
            )
            val singleSpec = dataSpec.buildUpon()
                .setUri(Uri.parse(primaryPrepared.url))
                .setHttpRequestHeaders(primaryPrepared.headers)
                .setPosition(0L)
                .setLength(C.LENGTH_UNSET.toLong())
                .setKey(null)
                .build()
            var activeUrl = primaryPrepared.url
            val openedLen = try {
                activeUpstream.open(singleSpec)
            } catch (e: IOException) {
                val httpStatus = extractHttpStatusCode(e)
                var freshConnAttempted = false
                var freshConnErr: IOException? = null
                var recoveredLen: Long? = null
                if (httpStatus == 403 && freshConnectionUpstreamFactory != null) {
                    freshConnAttempted = true
                    PlaybackHttpClient.evictAllConnections()
                    val freshUpstream = switchToFreshUpstream()
                    if (freshUpstream != null) {
                        val freshHeaders = LinkedHashMap<String, String>(primaryPrepared.headers.size + 1).apply {
                            putAll(primaryPrepared.headers)
                            put("Connection", "close")
                        }
                        val freshSpec = singleSpec.buildUpon()
                            .setHttpRequestHeaders(freshHeaders)
                            .build()
                        try {
                            recoveredLen = freshUpstream.open(freshSpec)
                            runCatching {
                                val cParam = GoogleVideoChunkHelper.extractQueryParam(urlString, "c").orEmpty()
                                val itag = GoogleVideoChunkHelper.extractQueryParam(urlString, "itag").orEmpty()
                                Log.i(
                                    TAG,
                                    "[SameBeatChunkedDS] Recovered byte-0 HTTP 403 via fresh HTTP/1.1 connection " +
                                        "client=$streamClientLabel c=$cParam itag=$itag"
                                )
                            }
                        } catch (retryErr: IOException) {
                            freshConnErr = retryErr
                        }
                    }
                }
                if (recoveredLen != null) {
                    recoveredLen
                } else {
                    val effectiveErr = freshConnErr ?: e
                    val effectiveStatus = extractHttpStatusCode(effectiveErr)
                    val fallbackUrl = if (effectiveStatus == 403) {
                        GoogleVideoChunkHelper.buildSingleFullTrackFallbackUrl(
                            originalUrl = urlString,
                            failedUrl = primaryPrepared.url,
                            contentLength = totalContentLength
                        )
                    } else {
                        null
                    }
                    if (fallbackUrl != null) {
                        closeUpstreamOnly()
                        val fallbackHasRange = GoogleVideoChunkHelper.extractQueryParam(fallbackUrl, "range") != null &&
                            totalContentLength > 0L
                        val fallbackPrepared = GoogleVideoChunkHelper.prepareStreamRequest(
                            url = urlString,
                            fallbackUserAgent = baseUserAgent,
                            rawHeaders = rawHeaders,
                            useQueryRange = fallbackHasRange,
                            rangeStartByte = if (fallbackHasRange) 0L else null,
                            rangeEndByte = if (fallbackHasRange) totalContentLength - 1L else null
                        )
                        val fallbackHeaders = if (freshConnAttempted) {
                            LinkedHashMap<String, String>(fallbackPrepared.headers.size + 1).apply {
                                putAll(fallbackPrepared.headers)
                                put("Connection", "close")
                            }
                        } else {
                            fallbackPrepared.headers
                        }
                        val fallbackSpec = dataSpec.buildUpon()
                            .setUri(Uri.parse(fallbackPrepared.url))
                            .setHttpRequestHeaders(fallbackHeaders)
                            .setPosition(0L)
                            .setLength(C.LENGTH_UNSET.toLong())
                            .setKey(null)
                            .build()
                        try {
                            activeUrl = fallbackPrepared.url
                            activeUpstream.open(fallbackSpec)
                        } catch (fallbackErr: IOException) {
                            val endByte = if (totalContentLength > 0L) totalContentLength - 1L else -1L
                            reportChunkFailure(
                                url = urlString,
                                startByte = 0L,
                                endByte = endByte,
                                exception = fallbackErr
                            )
                            throw fallbackErr
                        }
                    } else {
                        val endByte = if (totalContentLength > 0L) totalContentLength - 1L else -1L
                        reportChunkFailure(
                            url = urlString,
                            startByte = 0L,
                            endByte = endByte,
                            exception = effectiveErr
                        )
                        throw effectiveErr
                    }
                }
            }
            isOpen = true
            runCatching {
                val cParam = GoogleVideoChunkHelper.extractQueryParam(urlString, "c").orEmpty()
                val itag = GoogleVideoChunkHelper.extractQueryParam(urlString, "itag").orEmpty()
                val hasRange = GoogleVideoChunkHelper.extractQueryParam(activeUrl, "range") != null
                Log.d(
                    TAG,
                    "Opened single full-track HTTP/2 stream client=$streamClientLabel c=$cParam " +
                        "itag=$itag clen=$totalContentLength hasRange=$hasRange openedLen=$openedLen"
                )
            }
            return when {
                openedLen != C.LENGTH_UNSET.toLong() -> openedLen
                totalContentLength != C.LENGTH_UNSET.toLong() -> totalContentLength
                else -> C.LENGTH_UNSET.toLong()
            }
        }

        val isVisionOsSeek = isGoogleVideoStream &&
            nextPosition > 0L &&
            GoogleVideoChunkHelper.isVisionOsClientParam(GoogleVideoChunkHelper.extractQueryParam(urlString, "c")) &&
            totalContentLength != C.LENGTH_UNSET.toLong() &&
            nextPosition < totalContentLength
        if (isVisionOsSeek) {
            chunkedModeEnabled = false
            val endByte = if (remainingRequested != C.LENGTH_UNSET.toLong() && remainingRequested > 0L) {
                minOf(nextPosition + remainingRequested - 1L, totalContentLength - 1L)
            } else {
                totalContentLength - 1L
            }
            val seekPrepared = GoogleVideoChunkHelper.prepareStreamRequest(
                url = urlString,
                fallbackUserAgent = baseUserAgent,
                rawHeaders = mergedHeaders(dataSpec),
                useQueryRange = true,
                rangeStartByte = nextPosition,
                rangeEndByte = endByte
            )
            val seekSpec = dataSpec.buildUpon()
                .setUri(Uri.parse(seekPrepared.url))
                .setHttpRequestHeaders(seekPrepared.headers)
                .setPosition(0L)
                .setLength(C.LENGTH_UNSET.toLong())
                .setKey(null)
                .build()
            val openedLen = try {
                activeUpstream.open(seekSpec)
            } catch (e: IOException) {
                reportChunkFailure(
                    url = urlString,
                    startByte = nextPosition,
                    endByte = endByte,
                    exception = e
                )
                throw e
            }
            isOpen = true
            return if (openedLen != C.LENGTH_UNSET.toLong()) openedLen else (endByte - nextPosition + 1L)
        }

        chunkedModeEnabled = shouldChunk(dataSpec, isGoogleVideoStream)

        if (!chunkedModeEnabled) {
            val sanitizedSpec = if (isGoogleVideoStream) {
                val (cleanUrl, cleanHeaders) = GoogleVideoChunkHelper.deduplicateRangeParamsAndHeaders(
                    url = urlString,
                    headers = mergedHeaders(dataSpec),
                    preferHttpRangeHeader = dataSpec.position > 0L || dataSpec.length != C.LENGTH_UNSET.toLong()
                )
                dataSpec.buildUpon()
                    .setUri(Uri.parse(cleanUrl))
                    .setHttpRequestHeaders(cleanHeaders)
                    .build()
            } else {
                dataSpec
            }
            val len = activeUpstream.open(sanitizedSpec)
            isOpen = true
            return len
        }

        openNextChunk(isInitialOpen = true)
        isOpen = true

        return when {
            remainingRequested != C.LENGTH_UNSET.toLong() -> remainingRequested
            totalContentLength != C.LENGTH_UNSET.toLong() ->
                (totalContentLength - dataSpec.position).coerceAtLeast(0L)
            else -> C.LENGTH_UNSET.toLong()
        }
    }

    @Throws(IOException::class)
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (!chunkedModeEnabled) {
            return activeUpstream.read(buffer, offset, length)
        }
        if (remainingRequested == 0L) return C.RESULT_END_OF_INPUT

        while (true) {
            if (currentChunkRemaining == 0L) {
                if (isAtEndOfStream()) {
                    return C.RESULT_END_OF_INPUT
                }
                closeUpstreamOnly()
                val opened = openNextChunk(isInitialOpen = false)
                if (!opened) return C.RESULT_END_OF_INPUT
            }

            val maxToRead = if (currentChunkRemaining > 0L) {
                minOf(length.toLong(), currentChunkRemaining).toInt()
            } else {
                length
            }

            val bytesRead = activeUpstream.read(buffer, offset, maxToRead)
            if (bytesRead == C.RESULT_END_OF_INPUT) {
                // Chunk completed cleanly; advance to next chunk if more content remains
                currentChunkRemaining = 0L
                if (isAtEndOfStream()) {
                    return C.RESULT_END_OF_INPUT
                }
                continue
            }

            if (bytesRead > 0) {
                nextPosition += bytesRead
                if (currentChunkRemaining > 0L) {
                    currentChunkRemaining = (currentChunkRemaining - bytesRead).coerceAtLeast(0L)
                }
                if (remainingRequested != C.LENGTH_UNSET.toLong()) {
                    remainingRequested = (remainingRequested - bytesRead).coerceAtLeast(0L)
                }
            }
            return bytesRead
        }
    }

    override fun getUri(): Uri? = activeUpstream.uri ?: rootSpec?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = activeUpstream.responseHeaders

    @Throws(IOException::class)
    override fun close() {
        isOpen = false
        rootSpec = null
        currentChunkRemaining = 0L
        activeUpstream.close()
    }

    private fun shouldChunk(dataSpec: DataSpec, isGoogleVideo: Boolean): Boolean {
        val scheme = dataSpec.uri.scheme?.lowercase() ?: return false
        if (scheme != "http" && scheme != "https") return false
        // Always route googlevideo.com/videoplayback through bounded &range=start-end chunks
        if (isGoogleVideo) return true
        // Skip chunking for non-googlevideo URLs if caller already requested a small bounded range
        if (dataSpec.length != C.LENGTH_UNSET.toLong() && dataSpec.length <= initialChunkSizeBytes) {
            return false
        }
        return true
    }

    private fun isAtEndOfStream(): Boolean {
        if (remainingRequested == 0L) return true
        if (totalContentLength != C.LENGTH_UNSET.toLong() && nextPosition >= totalContentLength) {
            return true
        }
        return false
    }

    @Throws(IOException::class)
    private fun openNextChunk(isInitialOpen: Boolean): Boolean {
        val base = rootSpec ?: return false
        if (isAtEndOfStream()) return false

        val rawDesired = if (isInitialOpen && nextPosition == 0L) {
            initialChunkSizeBytes
        } else {
            chunkSizeBytes
        }
        val remArg = if (remainingRequested != C.LENGTH_UNSET.toLong()) remainingRequested else -1L
        val totalArg = if (totalContentLength != C.LENGTH_UNSET.toLong()) totalContentLength else -1L
        val endByte = GoogleVideoChunkHelper.computeBoundedChunkEnd(
            startByte = nextPosition,
            desiredChunkSize = rawDesired,
            remainingRequested = remArg,
            totalContentLength = totalArg
        )
        if (endByte < nextPosition) return false
        val effectiveChunkLen = endByte - nextPosition + 1L

        val baseUrl = base.uri.toString()
        val chunkSpec = if (isGoogleVideoStream) {
            val chunkPrepared = GoogleVideoChunkHelper.prepareStreamRequest(
                url = baseUrl,
                fallbackUserAgent = baseUserAgent,
                rawHeaders = mergedHeaders(base),
                useQueryRange = true,
                rangeStartByte = nextPosition,
                rangeEndByte = endByte
            )
            // Position=0, LENGTH_UNSET, and sanitized headers ensure OkHttpDataSource NEVER sends a conflicting HTTP Range header alongside &range=
            base.buildUpon()
                .setUri(Uri.parse(chunkPrepared.url))
                .setHttpRequestHeaders(chunkPrepared.headers)
                .setPosition(0L)
                .setLength(C.LENGTH_UNSET.toLong())
                .setKey(null)
                .build()
        } else {
            base.buildUpon()
                .setPosition(nextPosition)
                .setLength(effectiveChunkLen)
                .build()
        }

        val openedLen = try {
            activeUpstream.open(chunkSpec)
        } catch (e: IOException) {
            reportChunkFailure(
                url = baseUrl,
                startByte = nextPosition,
                endByte = endByte,
                exception = e
            )
            throw e
        }

        if (!isGoogleVideoStream) {
            // Discover total stream length from HTTP 206 Content-Range header (e.g. "bytes 0-524287/9450120")
            val parsedTotal = parseTotalLengthFromHeaders(activeUpstream.responseHeaders)
            if (parsedTotal != C.LENGTH_UNSET.toLong()) {
                totalContentLength = parsedTotal
            } else if (isInitialOpen && openedLen != C.LENGTH_UNSET.toLong() && openedLen > effectiveChunkLen) {
                // Server ignored Range and returned 200 OK full content; disable chunking cleanly
                chunkedModeEnabled = false
                totalContentLength = nextPosition + openedLen
                return true
            } else if (openedLen != C.LENGTH_UNSET.toLong() && openedLen < effectiveChunkLen) {
                totalContentLength = nextPosition + openedLen
            }
        } else {
            // For googlevideo.com &range=start-end, HTTP 200 returns the exact requested slice.
            if (totalContentLength == C.LENGTH_UNSET.toLong() &&
                openedLen != C.LENGTH_UNSET.toLong() &&
                openedLen < effectiveChunkLen
            ) {
                totalContentLength = nextPosition + openedLen
            }
        }

        currentChunkRemaining = when {
            openedLen != C.LENGTH_UNSET.toLong() -> openedLen
            else -> effectiveChunkLen
        }

        if (isInitialOpen) {
            runCatching {
                val cParam = GoogleVideoChunkHelper.extractQueryParam(baseUrl, "c").orEmpty()
                val itag = GoogleVideoChunkHelper.extractQueryParam(baseUrl, "itag").orEmpty()
                Log.d(
                    TAG,
                    "Opened HTTP/2 chunked stream client=$streamClientLabel c=$cParam itag=$itag " +
                        "pos=$nextPosition chunk=$effectiveChunkLen total=$totalContentLength gv=$isGoogleVideoStream"
                )
            }
        }
        return currentChunkRemaining > 0L
    }

    private fun reportChunkFailure(
        url: String,
        startByte: Long,
        endByte: Long,
        exception: IOException
    ) {
        val httpStatus = extractHttpStatusCode(exception)
        val cParam = GoogleVideoChunkHelper.extractQueryParam(url, "c").orEmpty()
        val itag = GoogleVideoChunkHelper.extractQueryParam(url, "itag").orEmpty()
        val host = GoogleVideoChunkHelper.extractHost(url)
        val rangeStr = "bytes=$startByte-$endByte"
        val details = ChunkErrorDetails(
            client = streamClientLabel,
            cParam = cParam,
            itag = itag,
            mime = streamMimeType,
            contentLength = totalContentLength,
            host = host,
            httpStatusCode = httpStatus,
            requestedRange = rangeStr,
            byteOffset = startByte
        )
        runCatching {
            Log.w(
                TAG,
                "[SameBeatChunkErr] ${details.toConciseSummary()} | client=$streamClientLabel " +
                    "c=$cParam itag=$itag mime=$streamMimeType clen=$totalContentLength " +
                    "host=$host range=$rangeStr http=$httpStatus err=${exception.message}"
            )
        }
        runCatching { onChunkError?.invoke(details) }
    }

    private fun extractHttpStatusCode(throwable: Throwable?): Int? {
        var cursor: Throwable? = throwable
        while (cursor != null) {
            if (cursor is HttpDataSource.InvalidResponseCodeException) {
                return cursor.responseCode
            }
            cursor = cursor.cause
        }
        return null
    }

    private fun closeUpstreamOnly() {
        runCatching { activeUpstream.close() }
    }

    private fun closeQuietly() {
        if (isOpen) {
            runCatching { close() }
        }
    }

    class Factory(
        private val userAgent: String,
        private val headers: Map<String, String> = emptyMap(),
        private val targetUrl: String? = null,
        private val streamClientLabel: String = "unknown",
        private val streamMimeType: String = "",
        private val initialChunkSizeBytes: Long = INITIAL_CHUNK_SIZE_BYTES,
        private val chunkSizeBytes: Long = DEFAULT_CHUNK_SIZE_BYTES,
        private val okHttpClient: OkHttpClient = PlaybackHttpClient.shared,
        private val onChunkError: ((ChunkErrorDetails) -> Unit)? = null
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource {
            val prepared = if (!targetUrl.isNullOrBlank()) {
                GoogleVideoChunkHelper.prepareStreamRequest(
                    url = targetUrl,
                    fallbackUserAgent = userAgent,
                    rawHeaders = headers
                )
            } else {
                PreparedStreamRequest(
                    url = "",
                    userAgent = userAgent.ifBlank { StreamSource.DEFAULT_STREAM_USER_AGENT },
                    headers = GoogleVideoChunkHelper.sanitizeHeadersForUrl("", headers) +
                        ("Accept-Encoding" to "identity")
                )
            }

            val okHttpFactory = OkHttpDataSource.Factory(okHttpClient)
                .setUserAgent(prepared.userAgent)
            if (prepared.headers.isNotEmpty()) {
                okHttpFactory.setDefaultRequestProperties(prepared.headers)
            }
            val freshFactory: (() -> DataSource)? = if (okHttpClient === PlaybackHttpClient.shared) {
                {
                    val f = OkHttpDataSource.Factory(PlaybackHttpClient.freshHttp1Client)
                        .setUserAgent(prepared.userAgent)
                    if (prepared.headers.isNotEmpty()) {
                        f.setDefaultRequestProperties(prepared.headers)
                    }
                    f.createDataSource()
                }
            } else {
                null
            }
            return ChunkedRangeHttpDataSource(
                upstream = okHttpFactory.createDataSource(),
                initialChunkSizeBytes = initialChunkSizeBytes,
                chunkSizeBytes = chunkSizeBytes,
                streamClientLabel = streamClientLabel,
                streamMimeType = streamMimeType,
                onChunkError = onChunkError,
                baseUserAgent = prepared.userAgent,
                baseRequestHeaders = prepared.headers,
                freshConnectionUpstreamFactory = freshFactory
            )
        }
    }

    companion object {
        private const val TAG = "SameBeatChunkedDS"
        const val INITIAL_CHUNK_SIZE_BYTES = GoogleVideoChunkHelper.INITIAL_CHUNK_SIZE_BYTES // 512 KB fast start
        const val DEFAULT_CHUNK_SIZE_BYTES = GoogleVideoChunkHelper.MAX_CHUNK_SIZE_BYTES     // 1 MB max per request
        private val CONTENT_RANGE_REGEX = Regex("""bytes\s+\d+-\d+/(\d+)""", RegexOption.IGNORE_CASE)

        fun parseTotalLengthFromHeaders(headers: Map<String, List<String>>): Long {
            val headerVal = headers.entries
                .firstOrNull { it.key.equals("Content-Range", ignoreCase = true) }
                ?.value
                ?.firstOrNull()
                ?: return C.LENGTH_UNSET.toLong()
            return CONTENT_RANGE_REGEX.find(headerVal)
                ?.groupValues
                ?.getOrNull(1)
                ?.toLongOrNull()
                ?: C.LENGTH_UNSET.toLong()
        }
    }
}
