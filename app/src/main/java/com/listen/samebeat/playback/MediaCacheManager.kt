package com.listen.samebeat.playback

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import com.listen.samebeat.data.download.OfflineDownloadChunkHelper
import java.io.BufferedOutputStream
import java.io.File
import java.io.OutputStream

data class CachedAudioCopyResult(
    val bytesCopied: Long,
    val detectedMimeType: String
)

/**
 * Process-wide 150 MB LRU disk cache for Media3 audio/video streams.
 * Wraps [ChunkedRangeHttpDataSource.Factory] with [CacheDataSource.Factory] so backward seeks,
 * looping, and replaying "Listen again" tracks hit local disk cache with zero re-buffering.
 */
@OptIn(UnstableApi::class)
object MediaCacheManager {
    private const val CACHE_DIR_NAME = "samebeat_media_stream_cache"
    private const val MAX_CACHE_SIZE_BYTES = 150L * 1024L * 1024L // 150 MB LRU

    @Volatile
    private var simpleCache: SimpleCache? = null

    fun getCache(context: Context): SimpleCache {
        return simpleCache ?: synchronized(this) {
            simpleCache ?: run {
                val cacheDir = File(context.applicationContext.cacheDir, CACHE_DIR_NAME)
                val evictor = LeastRecentlyUsedCacheEvictor(MAX_CACHE_SIZE_BYTES)
                val dbProvider = StandaloneDatabaseProvider(context.applicationContext)
                SimpleCache(cacheDir, evictor, dbProvider).also { simpleCache = it }
            }
        }
    }

    fun wrapWithCache(
        context: Context,
        upstreamFactory: DataSource.Factory
    ): DataSource.Factory {
        return runCatching {
            val cache = getCache(context)
            CacheDataSource.Factory()
                .setCache(cache)
                .setUpstreamDataSourceFactory(upstreamFactory)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        }.getOrElse {
            upstreamFactory
        }
    }

    /**
     * Checks whether [cacheKey] (e.g. `"${videoId}_a"`) holds a complete, contiguous cached stream
     * inside [SimpleCache] and, if so, detects its container MIME type from the first bytes / redirect URI.
     * Never hits the network and returns `null` on partial/missing entries.
     */
    fun inspectCompleteCachedMime(context: Context, cacheKey: String): String? {
        if (cacheKey.isBlank()) return null
        return runCatching {
            val cache = getCache(context)
            val meta = cache.getContentMetadata(cacheKey)
            val totalLen = ContentMetadata.getContentLength(meta)
            if (totalLen <= 0L) return@runCatching null
            val spans = cache.getCachedSpans(cacheKey)
                .filter { it.isCached && it.file != null && it.length > 0L }
                .mapNotNull { span ->
                    val f = span.file ?: return@mapNotNull null
                    if (!f.exists() || !f.canRead()) return@mapNotNull null
                    OfflineDownloadChunkHelper.CacheSpanSlice(
                        position = span.position,
                        length = minOf(span.length, f.length()),
                        tag = f.absolutePath
                    )
                }
            val plan = OfflineDownloadChunkHelper.selectContiguousCacheSpans(spans, totalLen)
                ?: return@runCatching null
            val firstSlice = plan.firstOrNull() ?: return@runCatching null
            val header = ByteArray(16)
            val read = File(firstSlice.tag).inputStream().use { input ->
                if (firstSlice.skipBytes > 0L) input.skip(firstSlice.skipBytes)
                input.read(header)
            }
            val redirectHint = meta.get(ContentMetadata.KEY_REDIRECTED_URI, "").orEmpty()
            val trimmedHeader = if (read > 0) header.copyOf(read) else ByteArray(0)
            OfflineDownloadChunkHelper.detectAudioMimeFromHeader(trimmedHeader, redirectHint)
        }.getOrNull()
    }

    /**
     * Copies a complete, contiguous cached track from [SimpleCache] into [outputStream] using a
     * 64 KB [BufferedOutputStream]. Returns `null` if the entry is missing, partial, or evicted mid-copy.
     */
    fun tryCopyCompleteCachedTrack(
        context: Context,
        cacheKey: String,
        outputStream: OutputStream,
        onCancelCheck: () -> Boolean = { false }
    ): CachedAudioCopyResult? {
        if (cacheKey.isBlank()) return null
        return runCatching {
            val cache = getCache(context)
            val meta = cache.getContentMetadata(cacheKey)
            val totalLen = ContentMetadata.getContentLength(meta)
            if (totalLen <= 0L) return@runCatching null
            val spans = cache.getCachedSpans(cacheKey)
                .filter { it.isCached && it.file != null && it.length > 0L }
                .mapNotNull { span ->
                    val f = span.file ?: return@mapNotNull null
                    if (!f.exists() || !f.canRead()) return@mapNotNull null
                    OfflineDownloadChunkHelper.CacheSpanSlice(
                        position = span.position,
                        length = minOf(span.length, f.length()),
                        tag = f.absolutePath
                    )
                }
            val plan = OfflineDownloadChunkHelper.selectContiguousCacheSpans(spans, totalLen)
                ?: return@runCatching null

            val buffered = BufferedOutputStream(outputStream, OfflineDownloadChunkHelper.IO_BUFFER_SIZE_BYTES)
            val buffer = ByteArray(OfflineDownloadChunkHelper.IO_BUFFER_SIZE_BYTES)
            val headerProbe = ByteArray(16)
            var headerFilled = 0
            var totalWritten = 0L

            for (slice in plan) {
                if (onCancelCheck()) return@runCatching null
                val file = File(slice.tag)
                if (!file.exists() || !file.canRead()) return@runCatching null
                file.inputStream().use { input ->
                    var toSkip = slice.skipBytes
                    while (toSkip > 0L) {
                        val skipped = input.skip(toSkip)
                        if (skipped <= 0L) return@runCatching null
                        toSkip -= skipped
                    }
                    var remaining = slice.copyBytes
                    while (remaining > 0L) {
                        if (onCancelCheck()) return@runCatching null
                        val maxRead = minOf(buffer.size.toLong(), remaining).toInt()
                        val read = input.read(buffer, 0, maxRead)
                        if (read <= 0) return@runCatching null
                        if (headerFilled < headerProbe.size) {
                            val copyLen = minOf(read, headerProbe.size - headerFilled)
                            System.arraycopy(buffer, 0, headerProbe, headerFilled, copyLen)
                            headerFilled += copyLen
                        }
                        buffered.write(buffer, 0, read)
                        totalWritten += read
                        remaining -= read
                    }
                }
            }
            buffered.flush()
            if (totalWritten != totalLen) return@runCatching null

            val redirectHint = meta.get(ContentMetadata.KEY_REDIRECTED_URI, "").orEmpty()
            val mime = OfflineDownloadChunkHelper.detectAudioMimeFromHeader(
                header = headerProbe.copyOf(headerFilled),
                uriOrMimeHint = redirectHint
            )
            CachedAudioCopyResult(bytesCopied = totalWritten, detectedMimeType = mime)
        }.getOrNull()
    }

    /**
     * Evicts any partial or corrupt cached spans for [cacheKey] (e.g., `"${videoId}_a"`)
     * so mid-song 403/EOF retries never re-read a truncated ~0:32 cached entry.
     */
    fun evictCacheKey(context: Context, cacheKey: String) {
        if (cacheKey.isBlank()) return
        runCatching {
            val cache = getCache(context)
            cache.removeResource(cacheKey)
        }
    }
}
