package com.listen.samebeat.playback

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File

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
}
