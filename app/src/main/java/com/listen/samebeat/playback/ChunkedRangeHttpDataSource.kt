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
}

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
    const val INITIAL_CHUNK_SIZE_BYTES = 512L * 1024L // 512 KB instant-start chunk
    const val MAX_CHUNK_SIZE_BYTES = 1024L * 1024L    // 1 MB hard ceiling per HTTP request

    const val ANDROID_USER_AGENT =
        "com.google.android.youtube/19.29.37 (Linux; U; Android 14) gzip"
    const val IOS_USER_AGENT =
        "com.google.ios.youtube/19.29.1 (iPhone16,2; U; CPU iOS 17_5_1 like Mac OS X;)"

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
     * belongs to a non-web client (e.g. `ANDROID_VR`, `ANDROID`, `IOS`, `TVHTML5`).
     */
    fun isNonWebClientParam(cParam: String?): Boolean {
        val normalized = cParam?.trim()?.uppercase().orEmpty()
        if (normalized.isBlank()) return false
        return normalized !in WEB_CLIENT_NAMES
    }

    /**
     * Ensures `Accept-Encoding: identity` on `googlevideo.com` audio requests and strips
     * `Cookie` / `Origin` / `Referer` / `X-Origin` / `Authorization` whenever the URL's `c=`
     * parameter belongs to a non-web client (`ANDROID_VR`, `ANDROID`, `IOS`, etc.).
     */
    fun sanitizeHeadersForUrl(
        url: String,
        headers: Map<String, String>
    ): Map<String, String> {
        val isGoogleVideo = isGoogleVideoPlaybackUrl(url)
        val stripWebHeaders = isGoogleVideo && isNonWebClientParam(extractQueryParam(url, "c"))
        val sanitized = LinkedHashMap<String, String>()
        headers.forEach { (k, v) ->
            val lower = k.lowercase()
            if (lower == "user-agent" || lower == "range" || lower == "accept-encoding") {
                return@forEach
            }
            if (stripWebHeaders && lower in WEB_ONLY_HEADERS) {
                return@forEach
            }
            sanitized[k] = v
        }
        if (isGoogleVideo) {
            sanitized["Accept-Encoding"] = "identity"
        }
        return sanitized
    }

    /**
     * Picks a User-Agent consistent with the `googlevideo.com` URL's `c=` parameter so
     * non-web URLs (e.g. `ANDROID_VR` extracted via NewPipeExtractor) never send a desktop browser UA.
     */
    fun resolveMatchingUserAgent(url: String, fallbackUserAgent: String): String {
        if (!isGoogleVideoPlaybackUrl(url)) {
            return fallbackUserAgent.ifBlank { StreamSource.DEFAULT_STREAM_USER_AGENT }
        }
        return when (extractQueryParam(url, "c")?.uppercase()) {
            "ANDROID_VR" -> StreamSource.DEFAULT_STREAM_USER_AGENT
            "ANDROID", "ANDROID_MUSIC", "ANDROID_TESTSUITE" -> ANDROID_USER_AGENT
            "IOS", "IOS_MUSIC" -> IOS_USER_AGENT
            else -> fallbackUserAgent.ifBlank { StreamSource.DEFAULT_STREAM_USER_AGENT }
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
    private val onChunkError: ((ChunkErrorDetails) -> Unit)? = null
) : DataSource {

    private var rootSpec: DataSpec? = null
    private var nextPosition: Long = 0L
    private var remainingRequested: Long = C.LENGTH_UNSET.toLong()
    private var totalContentLength: Long = C.LENGTH_UNSET.toLong()
    private var currentChunkRemaining: Long = 0L
    private var chunkedModeEnabled: Boolean = true
    private var isGoogleVideoStream: Boolean = false
    private var isOpen: Boolean = false

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    @Throws(IOException::class)
    override fun open(dataSpec: DataSpec): Long {
        closeQuietly()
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

        chunkedModeEnabled = shouldChunk(dataSpec, isGoogleVideoStream)

        if (!chunkedModeEnabled) {
            val len = upstream.open(dataSpec)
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
            return upstream.read(buffer, offset, length)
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

            val bytesRead = upstream.read(buffer, offset, maxToRead)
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

    override fun getUri(): Uri? = upstream.uri ?: rootSpec?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    @Throws(IOException::class)
    override fun close() {
        isOpen = false
        rootSpec = null
        currentChunkRemaining = 0L
        upstream.close()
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
            val rangedUrl = GoogleVideoChunkHelper.buildGoogleVideoRangeUrl(
                url = baseUrl,
                startByte = nextPosition,
                endByte = endByte
            )
            // Position=0 & LENGTH_UNSET prevents OkHttpDataSource from sending a conflicting HTTP Range header
            base.buildUpon()
                .setUri(Uri.parse(rangedUrl))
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
            upstream.open(chunkSpec)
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
            val parsedTotal = parseTotalLengthFromHeaders(upstream.responseHeaders)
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
        runCatching { upstream.close() }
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
            val effectiveUserAgent = if (!targetUrl.isNullOrBlank()) {
                GoogleVideoChunkHelper.resolveMatchingUserAgent(targetUrl, userAgent)
            } else {
                userAgent.ifBlank { StreamSource.DEFAULT_STREAM_USER_AGENT }
            }
            val effectiveHeaders = if (!targetUrl.isNullOrBlank()) {
                GoogleVideoChunkHelper.sanitizeHeadersForUrl(targetUrl, headers)
            } else {
                headers.filterKeys {
                    !it.equals("User-Agent", ignoreCase = true) &&
                        !it.equals("Range", ignoreCase = true) &&
                        !it.equals("Accept-Encoding", ignoreCase = true)
                } + ("Accept-Encoding" to "identity")
            }

            val okHttpFactory = OkHttpDataSource.Factory(okHttpClient)
                .setUserAgent(effectiveUserAgent)
            if (effectiveHeaders.isNotEmpty()) {
                okHttpFactory.setDefaultRequestProperties(effectiveHeaders)
            }
            return ChunkedRangeHttpDataSource(
                upstream = okHttpFactory.createDataSource(),
                initialChunkSizeBytes = initialChunkSizeBytes,
                chunkSizeBytes = chunkSizeBytes,
                streamClientLabel = streamClientLabel,
                streamMimeType = streamMimeType,
                onChunkError = onChunkError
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
