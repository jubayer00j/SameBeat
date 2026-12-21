package com.listen.samebeat.playback

import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.okhttp.OkHttpDataSource
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Protocol
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Shared pooled HTTP/2 OkHttpClient for ExoPlayer playback.
 * Reuses TLS sessions and persistent keep-alive connections across chunked Range requests,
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
 * Chunked Range-request DataSource wrapper around Media3 [OkHttpDataSource].
 *
 * Uses a fast 512 KB initial Range chunk for instant audio start, followed by bounded 2 MB
 * `Range: bytes=start-end` chunks over pooled HTTP/2 keep-alive connections. This prevents
 * YouTube's CDN from throttling or returning HTTP 403 on long streams while keeping chunk
 * transitions virtually latency-free.
 */
@OptIn(UnstableApi::class)
class ChunkedRangeHttpDataSource(
    private val upstream: DataSource,
    private val initialChunkSizeBytes: Long = INITIAL_CHUNK_SIZE_BYTES,
    private val chunkSizeBytes: Long = DEFAULT_CHUNK_SIZE_BYTES
) : DataSource {

    private var rootSpec: DataSpec? = null
    private var nextPosition: Long = 0L
    private var remainingRequested: Long = C.LENGTH_UNSET.toLong()
    private var totalContentLength: Long = C.LENGTH_UNSET.toLong()
    private var currentChunkRemaining: Long = 0L
    private var chunkedModeEnabled: Boolean = true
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
        totalContentLength = C.LENGTH_UNSET.toLong()
        currentChunkRemaining = 0L
        chunkedModeEnabled = shouldChunk(dataSpec)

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

    private fun shouldChunk(dataSpec: DataSpec): Boolean {
        val scheme = dataSpec.uri.scheme?.lowercase() ?: return false
        if (scheme != "http" && scheme != "https") return false
        // Skip chunking if caller already requested a small bounded range <= initialChunkSizeBytes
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

        var desiredChunkLen = if (isInitialOpen && nextPosition == 0L) {
            initialChunkSizeBytes
        } else {
            chunkSizeBytes
        }
        if (remainingRequested != C.LENGTH_UNSET.toLong()) {
            desiredChunkLen = minOf(desiredChunkLen, remainingRequested)
        }
        if (totalContentLength != C.LENGTH_UNSET.toLong()) {
            val remainingInFile = (totalContentLength - nextPosition).coerceAtLeast(0L)
            if (remainingInFile == 0L) return false
            desiredChunkLen = minOf(desiredChunkLen, remainingInFile)
        }

        val chunkSpec = base.buildUpon()
            .setPosition(nextPosition)
            .setLength(desiredChunkLen)
            .build()

        val openedLen = upstream.open(chunkSpec)

        // Discover total stream length from HTTP 206 Content-Range header (e.g. "bytes 0-524287/9450120")
        val parsedTotal = parseTotalLengthFromHeaders(upstream.responseHeaders)
        if (parsedTotal != C.LENGTH_UNSET.toLong()) {
            totalContentLength = parsedTotal
        } else if (isInitialOpen && openedLen != C.LENGTH_UNSET.toLong() && openedLen > desiredChunkLen) {
            // Server ignored Range and returned 200 OK full content; disable chunking cleanly
            chunkedModeEnabled = false
            totalContentLength = nextPosition + openedLen
            return true
        } else if (openedLen != C.LENGTH_UNSET.toLong() && openedLen < desiredChunkLen) {
            // Short response without Content-Range means the stream ends after this chunk
            totalContentLength = nextPosition + openedLen
        }

        currentChunkRemaining = when {
            openedLen != C.LENGTH_UNSET.toLong() -> openedLen
            else -> desiredChunkLen
        }

        if (isInitialOpen) {
            runCatching {
                Log.d(
                    TAG,
                    "Opened HTTP/2 chunked stream pos=$nextPosition chunk=$desiredChunkLen total=$totalContentLength"
                )
            }
        }
        return currentChunkRemaining > 0L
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
        private val initialChunkSizeBytes: Long = INITIAL_CHUNK_SIZE_BYTES,
        private val chunkSizeBytes: Long = DEFAULT_CHUNK_SIZE_BYTES,
        private val okHttpClient: OkHttpClient = PlaybackHttpClient.shared
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource {
            val okHttpFactory = OkHttpDataSource.Factory(okHttpClient)
                .setUserAgent(userAgent)
            val filteredHeaders = headers.filterKeys {
                !it.equals("User-Agent", ignoreCase = true) && !it.equals("Range", ignoreCase = true)
            }
            if (filteredHeaders.isNotEmpty()) {
                okHttpFactory.setDefaultRequestProperties(filteredHeaders)
            }
            return ChunkedRangeHttpDataSource(
                upstream = okHttpFactory.createDataSource(),
                initialChunkSizeBytes = initialChunkSizeBytes,
                chunkSizeBytes = chunkSizeBytes
            )
        }
    }

    companion object {
        private const val TAG = "SameBeatChunkedDS"
        const val INITIAL_CHUNK_SIZE_BYTES = 512L * 1024L      // 512 KB fast initial chunk for instant start
        const val DEFAULT_CHUNK_SIZE_BYTES = 2L * 1024L * 1024L // 2 MB pooled HTTP/2 Range chunks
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
